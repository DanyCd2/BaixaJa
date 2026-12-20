package com.example.service

import com.example.data.engine.YoutubeDlEngine
import com.example.domain.model.VideoMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AnalysisStatus {
    data object Queued : AnalysisStatus
    data object Analyzing : AnalysisStatus
    data class Ready(val metadata: VideoMetadata) : AnalysisStatus
    data class Error(val message: String) : AnalysisStatus
}

data class AnalysisTask(
    val id: String,
    val url: String,
    val status: AnalysisStatus = AnalysisStatus.Queued,
    val startedAtMs: Long = System.currentTimeMillis(),
    val finishedAtMs: Long? = null,
) {
    val isActive: Boolean
        get() = status is AnalysisStatus.Queued || status is AnalysisStatus.Analyzing

    val isFinished: Boolean
        get() = status is AnalysisStatus.Ready || status is AnalysisStatus.Error

    val displayTitle: String
        get() = when (val s = status) {
            is AnalysisStatus.Ready -> s.metadata.title.ifBlank { url }
            else -> url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
        }
}

@Singleton
class MetadataAnalysisManager @Inject constructor(
    private val youtubeDlEngine: YoutubeDlEngine,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Allows many queued analyses simultaneously while keeping memory safe on budget devices (e.g. Redmi A5).
    private val concurrencySemaphore = Semaphore(permits = MAX_PARALLEL_ANALYSES)
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _analyses = MutableStateFlow<List<AnalysisTask>>(emptyList())
    val analyses: StateFlow<List<AnalysisTask>> = _analyses.asStateFlow()

    fun startAnalysis(url: String, forceReload: Boolean = false): String {
        val cleanUrl = url.trim()
        require(cleanUrl.isNotBlank()) { "URL vazia" }

        if (!forceReload) {
            val existing = _analyses.value.firstOrNull {
                it.url == cleanUrl && (it.isActive || it.status is AnalysisStatus.Ready)
            }
            if (existing != null) return existing.id
        }

        val id = UUID.randomUUID().toString()
        val task = AnalysisTask(
            id = id,
            url = cleanUrl,
            status = AnalysisStatus.Queued,
        )
        _analyses.update { listOf(task) + it.filterNot { item -> item.id == id } }
        launchTask(id, cleanUrl)
        return id
    }

    fun startBatchAnalysis(urls: List<String>): List<String> {
        return urls
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .map { startAnalysis(it, forceReload = false) }
    }

    fun retryAnalysis(id: String) {
        val existing = _analyses.value.firstOrNull { it.id == id } ?: return
        cancelJobOnly(id)
        updateTask(id) {
            it.copy(
                status = AnalysisStatus.Queued,
                startedAtMs = System.currentTimeMillis(),
                finishedAtMs = null,
            )
        }
        launchTask(id, existing.url)
    }

    fun cancelAnalysis(id: String) {
        cancelJobOnly(id)
        _analyses.update { list -> list.filterNot { it.id == id } }
    }

    fun dismissAnalysis(id: String) {
        val existing = _analyses.value.firstOrNull { it.id == id }
        if (existing?.isActive == true) {
            cancelJobOnly(id)
        }
        _analyses.update { list -> list.filterNot { it.id == id } }
    }

    fun clearFinished() {
        _analyses.update { list -> list.filter { it.isActive } }
    }

    fun getTask(id: String): AnalysisTask? = _analyses.value.firstOrNull { it.id == id }

    fun observeTask(id: String): Flow<AnalysisTask?> = _analyses
        .map { list -> list.firstOrNull { it.id == id } }
        .distinctUntilChanged()

    private fun launchTask(id: String, url: String) {
        val processId = processIdFor(id)
        val job = scope.launch {
            try {
                concurrencySemaphore.withPermit {
                    updateTask(id) { it.copy(status = AnalysisStatus.Analyzing) }
                    val result = youtubeDlEngine.fetchMetadata(url = url, processId = processId)
                    result.fold(
                        onSuccess = { metadata ->
                            updateTask(id) {
                                it.copy(
                                    status = AnalysisStatus.Ready(metadata),
                                    finishedAtMs = System.currentTimeMillis(),
                                )
                            }
                        },
                        onFailure = { err ->
                            updateTask(id) {
                                it.copy(
                                    status = AnalysisStatus.Error(
                                        err.localizedMessage ?: "Falha ao analisar este vídeo.",
                                    ),
                                    finishedAtMs = System.currentTimeMillis(),
                                )
                            }
                        },
                    )
                }
            } catch (_: CancellationException) {
                youtubeDlEngine.destroyProcess(processId)
            } finally {
                activeJobs.remove(id)
            }
        }
        activeJobs[id] = job
    }

    private fun cancelJobOnly(id: String) {
        activeJobs.remove(id)?.cancel()
        youtubeDlEngine.destroyProcess(processIdFor(id))
    }

    private fun updateTask(id: String, transform: (AnalysisTask) -> AnalysisTask) {
        _analyses.update { list ->
            list.map { item -> if (item.id == id) transform(item) else item }
        }
    }

    private fun processIdFor(id: String): String = "meta_$id"

    companion object {
        const val MAX_PARALLEL_ANALYSES = 6
    }
}
