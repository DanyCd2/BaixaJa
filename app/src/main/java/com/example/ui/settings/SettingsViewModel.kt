package com.example.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.backup.BackupManager
import com.example.data.engine.EngineState
import com.example.data.engine.EngineUpdateResult
import com.example.data.engine.RemoteServerClient
import com.example.data.engine.YoutubeDlEngine
import com.example.data.preferences.UserPreferences
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.repository.DataUsageRepository
import com.example.data.util.CookieStoreHelper
import com.example.data.util.DiagnosticLogger
import com.example.data.util.NetworkMonitor
import com.example.data.util.StorageHelper
import com.example.domain.model.DataUsageSummary
import com.example.domain.model.DefaultQualityMode
import com.example.domain.model.RemoteServerMode
import com.example.domain.model.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsFeedback(
    val message: String? = null,
    val freeStorageLabel: String = "",
    val isTestingRemoteServer: Boolean = false,
    val remoteServerStatus: String = "",
    val isProcessingBackup: Boolean = false,
    val storedCookiesCount: Int = 0,
    val logEntryCount: Int = 0,
    val recentLogText: String = "",
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository,
    private val youtubeDlEngine: YoutubeDlEngine,
    private val remoteServerClient: RemoteServerClient,
    private val storageHelper: StorageHelper,
    private val backupManager: BackupManager,
    private val diagnosticLogger: DiagnosticLogger,
    private val networkMonitor: NetworkMonitor,
    dataUsageRepository: DataUsageRepository,
    val cookieStoreHelper: CookieStoreHelper,
) : ViewModel() {

    val preferences: StateFlow<UserPreferences> = preferencesRepository.preferencesFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = UserPreferences(),
        )

    val dataUsage: StateFlow<DataUsageSummary> = dataUsageRepository.summaryFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DataUsageSummary(),
        )

    val engineState: StateFlow<EngineState> = youtubeDlEngine.engineState
    val isUpdatingEngine: StateFlow<Boolean> = youtubeDlEngine.isUpdating

    private val _feedback = MutableStateFlow(
        SettingsFeedback(
            freeStorageLabel = storageHelper.formatBytes(storageHelper.getAvailableBytes()),
            storedCookiesCount = cookieStoreHelper.getStoredCookiesCount(),
            logEntryCount = diagnosticLogger.getEntryCount(),
            recentLogText = diagnosticLogger.getRecentText(maxLines = 120),
        ),
    )
    val feedback: StateFlow<SettingsFeedback> = _feedback.asStateFlow()

    fun refreshStorage() {
        _feedback.update {
            it.copy(
                freeStorageLabel = storageHelper.formatBytes(storageHelper.getAvailableBytes()),
                storedCookiesCount = cookieStoreHelper.getStoredCookiesCount(),
                logEntryCount = diagnosticLogger.getEntryCount(),
                recentLogText = diagnosticLogger.getRecentText(maxLines = 120),
            )
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferencesRepository.setThemeMode(mode) }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setWifiOnly(enabled) }
    }

    fun setRememberQualityChoice(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setRememberQualityChoice(enabled) }
    }

    fun setDefaultQualityMode(mode: DefaultQualityMode) {
        viewModelScope.launch { preferencesRepository.setDefaultQualityMode(mode) }
    }

    fun setMaxConcurrentDownloads(count: Int) {
        viewModelScope.launch { preferencesRepository.setMaxConcurrentDownloads(count) }
    }

    fun setConcurrentFragments(count: Int) {
        viewModelScope.launch { preferencesRepository.setConcurrentFragments(count) }
    }

    fun setDownloadDestinationMode(mode: com.example.domain.model.DownloadDestinationMode) {
        viewModelScope.launch {
            preferencesRepository.setDownloadDestination(mode = mode)
            val label = com.example.data.util.SafFolderHelper.destinationDisplayName(
                mode = mode,
                customFolderLabel = preferences.value.customDownloadFolderLabel,
            )
            _feedback.update { it.copy(message = "Destino atualizado: $label") }
        }
    }

    fun setCustomDownloadFolder(treeUri: String, label: String) {
        viewModelScope.launch {
            preferencesRepository.setDownloadDestination(
                mode = com.example.domain.model.DownloadDestinationMode.CUSTOM_FOLDER,
                customTreeUri = treeUri,
                customFolderLabel = label,
            )
            _feedback.update { it.copy(message = "Destino atualizado: $label") }
        }
    }

    fun setUseRemoteServer(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepository.setUseRemoteServer(enabled)
            _feedback.update {
                it.copy(
                    message = if (enabled) {
                        "Modo servidor externo ativado"
                    } else {
                        "Modo motor interno (celular) ativado"
                    },
                )
            }
        }
    }

    fun setRemoteServerMode(mode: RemoteServerMode) {
        viewModelScope.launch {
            preferencesRepository.setRemoteServerMode(mode)
            _feedback.update {
                it.copy(
                    message = if (mode == RemoteServerMode.HYBRID) {
                        "Modo híbrido: analisa na nuvem e baixa direto no celular"
                    } else {
                        "Modo completo: analisa e baixa pelo servidor"
                    },
                )
            }
        }
    }

    fun disconnectRemoteServer() {
        viewModelScope.launch {
            preferencesRepository.disconnectRemoteServer()
            _feedback.update {
                it.copy(
                    isTestingRemoteServer = false,
                    remoteServerStatus = "",
                    message = "Servidor desconectado. Usando motor do celular.",
                )
            }
        }
    }

    fun saveAndTestRemoteServer(url: String, apiKey: String) {
        val normalized = RemoteServerClient.normalizeBaseUrl(url)
        if (normalized == null) {
            _feedback.update {
                it.copy(
                    remoteServerStatus = "URL inválida. Ex.: https://seu-servidor.onrender.com",
                    message = "Informe uma URL válida do servidor",
                )
            }
            return
        }
        viewModelScope.launch {
            _feedback.update {
                it.copy(
                    isTestingRemoteServer = true,
                    remoteServerStatus = "Conectando ao servidor (pode acordar o Render)…",
                )
            }
            val result = remoteServerClient.checkHealth(normalized, apiKey)
            result.fold(
                onSuccess = { info ->
                    val ffmpegText = if (info.hasFfmpeg) "FFmpeg OK" else "sem FFmpeg"
                    val statusMsg = "yt-dlp ${info.ytDlpVersion} • $ffmpegText"
                    preferencesRepository.saveRemoteServerConnected(
                        url = normalized,
                        apiKey = apiKey,
                        info = statusMsg,
                    )
                    _feedback.update {
                        it.copy(
                            isTestingRemoteServer = false,
                            remoteServerStatus = "Online • $statusMsg",
                            message = "Servidor conectado e salvo!",
                        )
                    }
                },
                onFailure = { err ->
                    val reason = err.localizedMessage ?: "Falha ao conectar"
                    _feedback.update {
                        it.copy(
                            isTestingRemoteServer = false,
                            remoteServerStatus = "Erro: $reason",
                            message = "Não foi possível conectar ao servidor",
                        )
                    }
                },
            )
        }
    }

    fun updateYoutubeDlNow() {
        viewModelScope.launch {
            val message = when (val result = youtubeDlEngine.updateYoutubeDl()) {
                is EngineUpdateResult.Updated -> "yt-dlp atualizado para ${result.version}"
                is EngineUpdateResult.AlreadyUpToDate -> "Já está na versão mais recente (${result.version})"
                is EngineUpdateResult.Failed -> "Falha ao atualizar: ${result.reason}"
            }
            _feedback.update { it.copy(message = message) }
        }
    }

    fun exportBackup(uri: Uri, includeSecrets: Boolean) {
        viewModelScope.launch {
            _feedback.update { it.copy(isProcessingBackup = true) }
            val result = backupManager.exportToUri(uri, includeSecrets)
            val updatedCookies = cookieStoreHelper.getStoredCookiesCount()
            result.fold(
                onSuccess = { summary ->
                    val sizeLabel = storageHelper.formatBytes(summary.bytesWritten.toLong())
                    val details = buildList {
                        add("preferências")
                        if (summary.includesSecrets && summary.cookiesCount > 0) {
                            add("${summary.cookiesCount} cookies")
                        }
                        if (summary.savedLinksCount > 0) {
                            add("${summary.savedLinksCount} salvos")
                        }
                        if (summary.historyCount > 0) {
                            add("${summary.historyCount} histórico")
                        }
                    }.joinToString(", ")
                    _feedback.update {
                        it.copy(
                            isProcessingBackup = false,
                            storedCookiesCount = updatedCookies,
                            message = "Backup salvo ($sizeLabel): $details",
                        )
                    }
                },
                onFailure = { err ->
                    _feedback.update {
                        it.copy(
                            isProcessingBackup = false,
                            storedCookiesCount = updatedCookies,
                            message = "Falha ao exportar: ${err.localizedMessage ?: "erro"}",
                        )
                    }
                },
            )
        }
    }

    fun importBackup(uri: Uri) {
        viewModelScope.launch {
            _feedback.update { it.copy(isProcessingBackup = true) }
            val result = backupManager.importFromUri(uri)
            val updatedCookies = cookieStoreHelper.getStoredCookiesCount()
            result.fold(
                onSuccess = { summary ->
                    val msg = if (summary.wasCookiesOnlyFile) {
                        "${summary.cookiesImported} cookies importados para o app e navegador!"
                    } else {
                        val parts = buildList {
                            if (summary.preferencesRestored) add("preferências")
                            if (summary.cookiesImported > 0) add("${summary.cookiesImported} cookies")
                            if (summary.savedLinksImported > 0) add("${summary.savedLinksImported} salvos")
                            if (summary.historyImported > 0) add("${summary.historyImported} histórico")
                            if (summary.dataUsageImported > 0) add("consumo")
                        }
                        if (parts.isEmpty()) {
                            "Backup lido (nenhum dado novo para importar)"
                        } else {
                            "Restaurado: ${parts.joinToString(", ")}"
                        }
                    }
                    _feedback.update {
                        it.copy(
                            isProcessingBackup = false,
                            storedCookiesCount = updatedCookies,
                            message = msg,
                        )
                    }
                },
                onFailure = { err ->
                    _feedback.update {
                        it.copy(
                            isProcessingBackup = false,
                            storedCookiesCount = updatedCookies,
                            message = "Falha ao importar: ${err.localizedMessage ?: "arquivo inválido"}",
                        )
                    }
                },
            )
        }
    }

    fun exportReport(uri: Uri) {
        viewModelScope.launch {
            val prefs = preferences.value
            val engineVer = (engineState.value as? EngineState.Ready)?.version.orEmpty()
            val netLabel = when {
                !networkMonitor.isConnected() -> "Sem conexão"
                networkMonitor.isWifi() -> "Wi-Fi"
                else -> "Dados móveis"
            }
            val result = diagnosticLogger.exportReportToUri(
                uri = uri,
                engineVersion = engineVer,
                cookiesCount = cookieStoreHelper.getStoredCookiesCount(),
                remoteEnabled = prefs.useRemoteServer,
                remoteUrl = prefs.remoteServerUrl,
                remoteMode = prefs.remoteServerMode.name,
                networkLabel = netLabel,
            )
            result.fold(
                onSuccess = { bytes ->
                    val sizeLabel = storageHelper.formatBytes(bytes.toLong())
                    _feedback.update {
                        it.copy(
                            logEntryCount = diagnosticLogger.getEntryCount(),
                            recentLogText = diagnosticLogger.getRecentText(maxLines = 120),
                            message = "Relatório salvo ($sizeLabel)!",
                        )
                    }
                },
                onFailure = { err ->
                    _feedback.update {
                        it.copy(message = "Erro ao salvar relatório: ${err.localizedMessage ?: "falha"}")
                    }
                },
            )
        }
    }

    fun clearLogs() {
        diagnosticLogger.clear()
        _feedback.update {
            it.copy(
                logEntryCount = 0,
                recentLogText = "",
                message = "Relatório limpo.",
            )
        }
    }

    fun clearMessage() {
        _feedback.update { it.copy(message = null) }
    }
}
