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

    @Test
    fun `metadata info cache stores retrieves and invalidates entries`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cache = com.example.data.engine.MetadataInfoCache(context)
        val url = "https://youtu.be/cacheTest123"
        val json = """{"id":"cacheTest123","title":"Cache Test"}"""

        cache.invalidate(url)
        assertEquals(null, cache.getFresh(url))

        cache.put(url, json, "youtube:player_client=android_vr,android")
        val entry = cache.getFresh(url)
        assertNotNull(entry)
        assertEquals(json, entry?.infoJsonFile?.readText(Charsets.UTF_8))
        assertEquals("youtube:player_client=android_vr,android", entry?.extractorArgs)

        cache.invalidate(url)
        assertEquals(null, cache.getFresh(url))
    }

    @Test
    fun `destination display names and background analyses tray work cleanly`() {
        assertEquals(
            "Movies/BaixaJá",
            com.example.data.util.SafFolderHelper.destinationDisplayName(
                com.example.domain.model.DownloadDestinationMode.MOVIES,
                "",
            ),
        )
        assertEquals(
            "Download/BaixaJá",
            com.example.data.util.SafFolderHelper.destinationDisplayName(
                com.example.domain.model.DownloadDestinationMode.DOWNLOADS,
                "",
            ),
        )
        assertEquals(
            "Cartão SD/Filmes",
            com.example.data.util.SafFolderHelper.destinationDisplayName(
                com.example.domain.model.DownloadDestinationMode.CUSTOM_FOLDER,
                "Cartão SD/Filmes",
            ),
        )

        var openedUrl = ""
        val task1 = com.example.service.AnalysisTask(
            id = "t1",
            url = userYouTubeLink,
            status = com.example.service.AnalysisStatus.Analyzing,
        )
        val task2 = com.example.service.AnalysisTask(
            id = "t2",
            url = "https://www.instagram.com/reel/abc/",
            status = com.example.service.AnalysisStatus.Ready(
                com.example.domain.model.VideoMetadata(
                    url = "https://www.instagram.com/reel/abc/",
                    title = "Reel Pronto",
                    author = "Canal",
                    sourceSite = "Instagram",
                    description = "",
                    thumbnailUrl = "",
                    durationSeconds = 30L,
                    uploadDate = "",
                    viewCount = null,
                    likeCount = null,
                    isDrmProtected = false,
                    formatOptions = emptyList(),
                ),
            ),
        )

        composeTestRule.setContent {
            BaixaJaTheme(themeMode = ThemeMode.LIGHT) {
                PasteLinkScreen(
                    uiState = PasteLinkUiState(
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
                    backgroundAnalyses = listOf(task1, task2),
                    onOpenAnalysisTask = { openedUrl = it.url },
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("background_analyses_tray").assertExists()
        composeTestRule.onNodeWithText("Reel Pronto").assertExists()
        composeTestRule.onNodeWithTag("analysis_task_row_t2").performScrollTo().performClick()
        assertEquals("https://www.instagram.com/reel/abc/", openedUrl)
    }

    @Test
    fun `room v3 persists custom download destination fields`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val id = db.downloadDao().insert(
                DownloadEntity(
                    url = userYouTubeLink,
                    title = "Custom Dest",
                    destinationMode = com.example.domain.model.DownloadDestinationMode.CUSTOM_FOLDER.name,
                    customTreeUri = "content://com.android.externalstorage.documents/tree/primary%3AVideos",
                    customFolderLabel = "Videos",
                ),
            )
            val saved = db.downloadDao().getById(id)
            assertEquals("CUSTOM_FOLDER", saved?.destinationMode)
            assertEquals("Videos", saved?.customFolderLabel)
            assertNotNull(saved?.customTreeUri)
        } finally {
            db.close()
        }
    }

    @Test
    fun `room v4 persists analyzed videos and marks interrupted as paused`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.analyzedVideoDao()
            val metadata = com.example.domain.model.VideoMetadata(
                url = userYouTubeLink,
                title = "Video Salvo na Analise",
                author = "Canal Teste",
                sourceSite = "YouTube",
                description = "",
                thumbnailUrl = "",
                durationSeconds = 95L,
                uploadDate = "",
                viewCount = null,
                likeCount = null,
                isDrmProtected = false,
                formatOptions = emptyList(),
            )
            val json = Json.encodeToString(metadata)

            dao.upsert(
                com.example.data.local.entity.AnalyzedVideoEntity(
                    id = "a1",
                    url = userYouTubeLink,
                    status = "READY",
                    title = metadata.title,
                    author = metadata.author,
                    sourceSite = metadata.sourceSite,
                    metadataJson = json,
                ),
            )
            dao.upsert(
                com.example.data.local.entity.AnalyzedVideoEntity(
                    id = "a2",
                    url = "https://www.instagram.com/reel/p2/",
                    status = "ANALYZING",
                ),
            )
            dao.upsert(
                com.example.data.local.entity.AnalyzedVideoEntity(
                    id = "a3",
                    url = "https://www.tiktok.com/@u/video/123",
                    status = "QUEUED",
                ),
            )

            val interrupted = dao.markInterruptedAsPaused(
                message = "Análise interrompida ao sair — toque em Retomar",
                updatedAtMs = 1_000L,
            )
            assertEquals(2, interrupted)

            val all = dao.observeAll().first()
            assertEquals(3, all.size)
            assertEquals("READY", dao.getById("a1")?.status)
            assertEquals("Video Salvo na Analise", Json.decodeFromString<com.example.domain.model.VideoMetadata>(dao.getById("a1")!!.metadataJson!!).title)
            assertEquals("PAUSED", dao.getById("a2")?.status)
            assertEquals("PAUSED", dao.getById("a3")?.status)

            dao.deleteById("a3")
            assertEquals(2, dao.observeAll().first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `analyses screen displays all statuses and filters correctly`() {
        var resumedAll = false
        var openedId = ""
        val readyMeta = com.example.domain.model.VideoMetadata(
            url = userYouTubeLink,
            title = "Pronto Para Baixar",
            author = "Canal",
            sourceSite = "YouTube",
            description = "",
            thumbnailUrl = "",
            durationSeconds = 42L,
            uploadDate = "",
            viewCount = null,
            likeCount = null,
            isDrmProtected = false,
            formatOptions = emptyList(),
        )
        val tasks = listOf(
            com.example.service.AnalysisTask(
                id = "r1",
                url = userYouTubeLink,
                status = com.example.service.AnalysisStatus.Ready(readyMeta),
            ),
            com.example.service.AnalysisTask(
                id = "p1",
                url = "https://www.instagram.com/reel/paused/",
                status = com.example.service.AnalysisStatus.Paused("Análise interrompida ao sair — toque em Retomar"),
            ),
            com.example.service.AnalysisTask(
                id = "q1",
                url = "https://www.tiktok.com/@a/video/1",
                status = com.example.service.AnalysisStatus.Analyzing,
            ),
        )

        composeTestRule.setContent {
            BaixaJaTheme(themeMode = ThemeMode.LIGHT) {
                com.example.ui.analyses.AnalysesScreen(
                    analyses = tasks,
                    onBack = {},
                    onOpenTask = { openedId = it.id },
                    onAnalyzeUrl = {},
                    onPauseTask = {},
                    onRetryTask = {},
                    onResumeAllStopped = { resumedAll = true },
                    onRemoveTask = {},
                    onClearErrors = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Pronto Para Baixar").assertExists()
        composeTestRule.onNodeWithTag("analyses_resume_all_button").performClick()
        assertEquals(true, resumedAll)

        composeTestRule.onNodeWithTag("filter_ready").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Pronto Para Baixar").assertExists()
        composeTestRule.onNodeWithTag("unified_analysis_card_r1").performClick()
        assertEquals("r1", openedId)

        composeTestRule.onNodeWithTag("filter_stopped").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("unified_analysis_card_p1").assertExists()
    }

    @Test
    fun `youtube attempt chain prioritizes cookieless clients without forcing ipv4`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = com.example.data.engine.YoutubeDlEngine(
            context = context,
            cookieStoreHelper = com.example.data.util.CookieStoreHelper(context),
            metadataInfoCache = com.example.data.engine.MetadataInfoCache(context),
        )

        val chainNoCookies = engine.buildYouTubeAttemptChain(hasCookies = false)
        assertEquals("youtube:player_client=android_vr", chainNoCookies.first().extractorArgs)
        assertEquals(true, chainNoCookies.none { it.useCookies })
        assertEquals(true, chainNoCookies.none { it.forceIpv4 })

        val chainWithCookies = engine.buildYouTubeAttemptChain(hasCookies = true)
        assertEquals(false, chainWithCookies.first().useCookies)
        assertEquals(true, chainWithCookies.last().useCookies)
        assertEquals(null, chainWithCookies.last().extractorArgs)

        assertEquals(false, engine.isDedicatedPlaylistUrl("https://www.youtube.com/watch?v=abc123&list=RDabc123"))
        assertEquals(false, engine.isDedicatedPlaylistUrl("https://youtu.be/abc123?list=PL123"))
        assertEquals(true, engine.isDedicatedPlaylistUrl("https://www.youtube.com/playlist?list=PL123"))
    }

    @Test
    fun `remote server url normalization validates schemes and trims slashes`() {
        assertEquals(
            "https://baixaja-server.onrender.com",
            com.example.data.engine.RemoteServerClient.normalizeBaseUrl("https://baixaja-server.onrender.com/"),
        )
        assertEquals(
            "https://baixaja-server.onrender.com",
            com.example.data.engine.RemoteServerClient.normalizeBaseUrl("baixaja-server.onrender.com///"),
        )
        assertEquals(
            "http://192.168.1.50:8000",
            com.example.data.engine.RemoteServerClient.normalizeBaseUrl("http://192.168.1.50:8000/"),
        )
        assertEquals(null, com.example.data.engine.RemoteServerClient.normalizeBaseUrl("   "))
        assertEquals(null, com.example.data.engine.RemoteServerClient.normalizeBaseUrl("ftp://example.com"))
    }
}
