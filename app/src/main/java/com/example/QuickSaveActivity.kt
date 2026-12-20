package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.util.LinkValidator
import com.example.domain.util.UrlExtractor
import com.example.service.MetadataAnalysisManager
import com.example.ui.theme.BaixaJaTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import javax.inject.Inject

/**
 * Janelinha flutuante (Dialog translucent) aberta via menu Partilhar.
 * Envia o(s) link(s) diretamente para análise em segundo plano sem sair do YouTube/TikTok/Instagram.
 */
@AndroidEntryPoint
class QuickSaveActivity : ComponentActivity() {

    @Inject
    lateinit var analysisManager: MetadataAnalysisManager

    private var quickState by mutableStateOf<QuickAnalyzeState>(QuickAnalyzeState.Starting)

    sealed interface QuickAnalyzeState {
        data object Starting : QuickAnalyzeState
        data class Queued(val url: String, val label: String) : QuickAnalyzeState
        data class Invalid(val message: String) : QuickAnalyzeState
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedText = if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        } else {
            ""
        }

        val extractedUrls = LinkValidator.extractAllSavableUrls(sharedText)
        if (extractedUrls.isEmpty()) {
            quickState = QuickAnalyzeState.Invalid("Nenhum link válido encontrado para analisar.")
        } else {
            analysisManager.startBatchAnalysis(extractedUrls)
            val firstPlatform = UrlExtractor.extractFromText(extractedUrls.first())
                .links.firstOrNull()?.platform?.displayName ?: "Web"
            val label = if (extractedUrls.size > 1) {
                "${extractedUrls.size} links na fila"
            } else {
                firstPlatform
            }
            quickState = QuickAnalyzeState.Queued(
                url = if (extractedUrls.size > 1) "${extractedUrls.size} links selecionados" else extractedUrls.first(),
                label = label,
            )
        }

        setContent {
            BaixaJaTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val state = quickState
                    LaunchedEffect(state) {
                        if (state is QuickAnalyzeState.Queued) {
                            delay(2_000L)
                            finish()
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        tonalElevation = 8.dp,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when (state) {
                                QuickAnalyzeState.Starting -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                        Text(
                                            text = "Enviando para análise…",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    }
                                }

                                is QuickAnalyzeState.Queued -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(30.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Analisando em 2º plano (${state.label})",
                                                style = MaterialTheme.typography.titleMedium,
                                            )
                                            Text(
                                                text = state.url,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                    ) {
                                        TextButton(
                                            onClick = { finish() },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text("Voltar ao vídeo")
                                        }
                                        Button(
                                            onClick = {
                                                startActivity(
                                                    Intent(this@QuickSaveActivity, MainActivity::class.java).apply {
                                                        putExtra(EXTRA_OPEN_ANALYSES, true)
                                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                    },
                                                )
                                                finish()
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text("Ver Análises")
                                        }
                                    }
                                }

                                is QuickAnalyzeState.Invalid -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                        Text(state.message, style = MaterialTheme.typography.bodyMedium)
                                    }
                                    Spacer(modifier = Modifier.size(2.dp))
                                    Button(
                                        onClick = { finish() },
                                        modifier = Modifier.align(Alignment.End),
                                    ) {
                                        Text("Fechar")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_ANALYSES = "extra_open_analyses"
        const val EXTRA_OPEN_URL_TO_ANALYZE = "extra_open_url_to_analyze"
    }
}
