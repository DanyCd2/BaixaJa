package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.engine.EngineState
import com.example.data.local.AppDatabase
import com.example.data.local.entity.DataUsageEntity
import com.example.data.local.entity.DownloadEntity
import com.example.data.local.entity.SavedLinkEntity
import com.example.domain.model.DownloadStatus
import com.example.domain.model.ThemeMode
import com.example.domain.util.UrlExtractor
import com.example.ui.home.PasteLinkScreen
import com.example.ui.home.PasteLinkUiState
import com.example.ui.navigation.MetadataRoute
import com.example.ui.navigation.PlayerRoute
import com.example.ui.theme.BaixaJaTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class BaixaJaRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val userYouTubeLink = "https://youtu.be/PGJCIcdGavk"

    @Test
    fun `room v2 persists downloads saved links and data usage`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()

        try {
            val savedId = db.savedLinkDao().insert(
                SavedLinkEntity(url = userYouTubeLink, platform = "YouTube", title = "Teste"),
            )
            val saved = db.savedLinkDao().getById(savedId)
            assertNotNull(saved)
            assertEquals(userYouTubeLink, saved?.url)
            db.savedLinkDao().insert(
                SavedLinkEntity(url = "https://www.instagram.com/reel/Cx123/", platform = "Instagram", title = "Reel"),
            )
            assertEquals(2, db.savedLinkDao().getCountNow())
            assertEquals(2, db.savedLinkDao().observeCount().first())

            val dlId = db.downloadDao().insert(
                DownloadEntity(
                    url = userYouTubeLink,
                    title = "Teste YouTube",
                    formatLabel = "720p",
                    status = DownloadStatus.QUEUED.name,
                ),
            )
            db.downloadDao().updateProgress(
                id = dlId,
                progress = 55f,
                downloadedBytes = 5_000_000L,
                speedText = "2.4 MiB/s",
                etaSeconds = 12L,
                status = DownloadStatus.DOWNLOADING.name,
            )
            val active = db.downloadDao().getById(dlId)
            assertEquals(55f, active?.progressPercent)
            assertEquals("2.4 MiB/s", active?.speedText)

            db.downloadDao().markCompleted(dlId, "content://media/video/1", 10_000_000L)
            assertEquals(1, db.downloadDao().observeHistory().first().size)

            db.dataUsageDao().upsert(DataUsageEntity("2026-12-19", 10_000_000L))
            assertEquals(10_000_000L, db.dataUsageDao().getBytesForDay("2026-12-19"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `navigation routes serialize and deserialize urls cleanly`() {
        val metaRoute = MetadataRoute(userYouTubeLink)
        val encodedMeta = Json.encodeToString(metaRoute)
        val decodedMeta = Json.decodeFromString<MetadataRoute>(encodedMeta)
        assertEquals(userYouTubeLink, decodedMeta.url)

        val playerRoute = PlayerRoute("content://media/external/video/media/42", "Vídeo")
        val encodedPlayer = Json.encodeToString(playerRoute)
        val decodedPlayer = Json.decodeFromString<PlayerRoute>(encodedPlayer)
        assertEquals(playerRoute, decodedPlayer)
    }

    @Test
    fun `paste link screen enables analyze button when user youtube link is entered`() {
        var analyzedUrl = ""
        val extracted = UrlExtractor.extractFromText(userYouTubeLink).links
        val stateHolder = androidx.compose.runtime.mutableStateOf(
            PasteLinkUiState(
                inputText = "",
                detectedLinks = emptyList(),
                engineState = EngineState.Ready("2026.12.01", true),
            ),
        )
        val savedCountHolder = androidx.compose.runtime.mutableIntStateOf(0)

        composeTestRule.setContent {
            BaixaJaTheme(themeMode = ThemeMode.LIGHT) {
                PasteLinkScreen(
                    uiState = stateHolder.value,
                    themeMode = ThemeMode.LIGHT,
                    savedLinksCount = savedCountHolder.intValue,
                    onInputChanged = { text ->
                        val parsed = UrlExtractor.extractFromText(text)
                        stateHolder.value = stateHolder.value.copy(
                            inputText = text,
                            detectedLinks = parsed.links,
                            validationFeedback = com.example.domain.util.LinkValidator.validate(text),
                        )
                    },
                    onPasteFromClipboard = {},
                    onUseSuggestedClipboard = {},
                    onDismissClipboardSuggestion = {},
                    onRemoveLink = {},
                    onClearInput = {},
                    onAnalyzeSingleUrl = { analyzedUrl = it },
                    onSaveMultipleToCollector = {},
                    onOpenSavedTab = {},
                    onToggleQuickTheme = {},
                    onUserMessageShown = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("analyze_video_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("link_input_field").performTextInput(userYouTubeLink)
        composeTestRule.runOnIdle {
            stateHolder.value = PasteLinkUiState(
                inputText = userYouTubeLink,
                detectedLinks = extracted,
                validationFeedback = com.example.domain.util.LinkValidator.validate(userYouTubeLink),
                engineState = EngineState.Ready("2026.12.01", true),
            )
            savedCountHolder.intValue = 2
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("analyze_video_button").assertIsEnabled()
        composeTestRule.onNodeWithTag("link_validation_banner").assertExists()
        composeTestRule.onNodeWithText("Link válido • YouTube").assertExists()
        composeTestRule.onNodeWithTag("home_saved_shortcut").assertExists()
        composeTestRule.onNodeWithTag("analyze_video_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(userYouTubeLink, analyzedUrl)
    }

    @Test
    fun `paste link screen shows instant validation banner and fix scheme button`() {
        var fixClicked = false
        val missingScheme = "youtu.be/PGJCIcdGavk"
        val feedback = com.example.domain.util.LinkValidator.validate(missingScheme)

        composeTestRule.setContent {
            BaixaJaTheme(themeMode = ThemeMode.LIGHT) {
                PasteLinkScreen(
                    uiState = PasteLinkUiState(
                        inputText = missingScheme,
                        detectedLinks = emptyList(),
                        validationFeedback = feedback,
                        engineState = EngineState.Ready("2026.12.01", true),
                    ),
                    themeMode = ThemeMode.LIGHT,
                    savedLinksCount = 0,
                    onInputChanged = {},
                    onPasteFromClipboard = {},
                    onUseSuggestedClipboard = {},
                    onDismissClipboardSuggestion = {},
                    onRemoveLink = {},
                    onClearInput = {},
                    onAnalyzeSingleUrl = {},
                    onSaveMultipleToCollector = {},
                    onOpenSavedTab = {},
                    onToggleQuickTheme = {},
                    onUserMessageShown = {},
                    onApplySuggestedLinkFix = { fixClicked = true },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("link_validation_banner").assertExists()
        composeTestRule.onNodeWithTag("fix_link_scheme_button").assertExists()
        composeTestRule.onNodeWithTag("fix_link_scheme_button").performClick()
        assertEquals(true, fixClicked)
    }
}
