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
import androidx.compose.material.icons.rounded.BookmarkAdded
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
import androidx.lifecycle.lifecycleScope
import com.example.data.repository.SavedLinksRepository
import com.example.domain.util.UrlExtractor
import com.example.ui.theme.BaixaJaTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Janelinha flutuante (Dialog translucent) aberta via "Partilhar → Guardar no Coletor".
 * Permite salvar links do YouTube, TikTok, Instagram etc. sem sair do app de origem
 * e sem exigir a permissão burocrática SYSTEM_ALERT_WINDOW.
 */
@AndroidEntryPoint
class QuickSaveActivity : ComponentActivity() {

    @Inject
    lateinit var savedLinksRepository: SavedLinksRepository

    private var saveState by mutableStateOf<QuickSaveState>(QuickSaveState.Saving)

    sealed interface QuickSaveState {
        data object Saving : QuickSaveState
        data class Saved(val url: String, val platform: String) : QuickSaveState
        data class Invalid(val message: String) : QuickSaveState
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedText = if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        } else {
            ""
        }

        val extractedUrls = com.example.domain.util.LinkValidator.extractAllSavableUrls(sharedText)
        if (extractedUrls.isEmpty()) {
            saveState = QuickSaveState.Invalid("Nenhum link válido encontrado para guardar.")
        } else {
            lifecycleScope.launch {
                val res = savedLinksRepository.saveLinksDetailed(extractedUrls, fetchMetadataAsync = true)
                val firstPlatform = UrlExtractor.extractFromText(extractedUrls.first())
                    .links.firstOrNull()?.platform?.displayName ?: "Web"
                val label = when {
                    res.addedCount > 1 -> "${res.addedCount} links (total: ${res.totalSavedCount})"
                    res.addedCount == 1 -> "$firstPlatform • total: ${res.totalSavedCount}"
                    else -> "Já salvo • total: ${res.totalSavedCount}"
                }
                saveState = QuickSaveState.Saved(
                    url = if (extractedUrls.size > 1) "${extractedUrls.size} links selecionados" else extractedUrls.first(),
                    platform = label,
                )
            }
        }

        setContent {
            BaixaJaTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val state = saveState
                    LaunchedEffect(state) {
                        if (state is QuickSaveState.Saved) {
                            delay(2_200L)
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
                                QuickSaveState.Saving -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                                        Text(
                                            text = "Guardando no Coletor BaixaJá…",
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    }
                                }

                                is QuickSaveState.Saved -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.BookmarkAdded,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.size(30.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Salvo no Coletor (${state.platform})",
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
                                                        putExtra(EXTRA_OPEN_SAVED_TAB, true)
                                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                    },
                                                )
                                                finish()
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp),
                                        ) {
                                            Text("Ver Salvos")
                                        }
                                    }
                                }

                                is QuickSaveState.Invalid -> {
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
        const val EXTRA_OPEN_SAVED_TAB = "extra_open_saved_tab"
    }
}
