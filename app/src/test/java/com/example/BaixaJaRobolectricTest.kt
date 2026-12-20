package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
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

        composeTestRule.setContent {
            BaixaJaTheme(themeMode = ThemeMode.LIGHT) {
                PasteLinkScreen(
                    uiState = stateHolder.value,
                    themeMode = ThemeMode.LIGHT,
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
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("analyze_video_button").assertIsEnabled()
        composeTestRule.onNodeWithTag("link_validation_banner").assertExists()
        composeTestRule.onNodeWithText("Link válido • YouTube").assertExists()
        composeTestRule.onNodeWithTag("home_saved_shortcut").assertDoesNotExist()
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
                    onInputChanged = {},
                    onPasteFromClipboard = {},
                    onUseSuggestedClipboard = {},
                    onDismissClipboardSuggestion = {},
                    onRemoveLink = {},
                    onClearInput = {},
                    onAnalyzeSingleUrl = {},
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
                    onInputChanged = {},
                    onPasteFromClipboard = {},
                    onUseSuggestedClipboard = {},
                    onDismissClipboardSuggestion = {},
                    onRemoveLink = {},
                    onClearInput = {},
                    onAnalyzeSingleUrl = {},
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
        val defaultIdx = chainNoCookies.indexOfFirst { it.extractorArgs == null }
        val iosIdx = chainNoCookies.indexOfFirst { it.extractorArgs == "youtube:player_client=ios" }
        val sdklessIdx = chainNoCookies.indexOfFirst { it.extractorArgs == "youtube:player_client=android_sdkless" }
        assertEquals(true, defaultIdx in 1 until sdklessIdx)
        assertEquals(true, iosIdx in 1 until sdklessIdx)

        val chainWithCookies = engine.buildYouTubeAttemptChain(hasCookies = true)
        assertEquals(false, chainWithCookies.first().useCookies)
        assertEquals(true, chainWithCookies.any { it.useCookies && it.extractorArgs == null })
        assertEquals(true, chainWithCookies.any { it.useCookies && it.extractorArgs == "youtube:player_client=web_safari,mweb,web" })
        assertEquals("youtube:player_client=android_sdkless", chainWithCookies.last().extractorArgs)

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

    @Test
    fun `settings screen hides placeholders and shows connected card with disconnect when connected`() {
        var disconnectedClicked = false
        val prefsHolder = androidx.compose.runtime.mutableStateOf(
            com.example.data.preferences.UserPreferences(
                remoteServerConnected = false,
                remoteServerUrl = "",
            ),
        )

        composeTestRule.setContent {
            BaixaJaTheme(themeMode = ThemeMode.LIGHT) {
                com.example.ui.settings.SettingsScreen(
                    preferences = prefsHolder.value,
                    dataUsage = com.example.domain.model.DataUsageSummary(),
                    engineState = EngineState.Ready("2026.12.01", true),
                    isUpdatingEngine = false,
                    feedback = com.example.ui.settings.SettingsFeedback(freeStorageLabel = "12 GB"),
                    onOpenWhatsAppStatus = {},
                    onOpenBrowser = {},
                    onSetThemeMode = {},
                    onSetWifiOnly = {},
                    onSetRememberQuality = {},
                    onSetDefaultQuality = {},
                    onSetMaxConcurrentDownloads = {},
                    onSetConcurrentFragments = {},
                    onDisconnectRemoteServer = { disconnectedClicked = true },
                    onUpdateEngineClicked = {},
                    onRefreshStorage = {},
                    onMessageShown = {},
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_list").performScrollToKey("remote_server_section")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("remote_server_url_field").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("remote_server_apikey_field").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("remote_server_test_button").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("remote_server_connected_card").assertDoesNotExist()

        composeTestRule.runOnIdle {
            prefsHolder.value = com.example.data.preferences.UserPreferences(
                useRemoteServer = true,
                remoteServerConnected = true,
                remoteServerUrl = "https://baixaja-server.onrender.com",
                remoteServerApiKey = "secret123",
                remoteServerInfo = "yt-dlp 2025.03.31 • FFmpeg OK",
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_list").performScrollToKey("remote_server_section")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("remote_server_url_field").assertDoesNotExist()
        composeTestRule.onNodeWithTag("remote_server_apikey_field").assertDoesNotExist()
        composeTestRule.onNodeWithTag("remote_server_test_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("remote_server_connected_card").performScrollTo().assertExists()
        composeTestRule.onNodeWithText("Conectado").assertExists()
        composeTestRule.onNodeWithText("https://baixaja-server.onrender.com").assertExists()
        composeTestRule.onNodeWithText("yt-dlp 2025.03.31 • FFmpeg OK").assertExists()
        composeTestRule.onNodeWithTag("remote_server_retest_button").performScrollTo().assertExists()
        composeTestRule.onNodeWithTag("remote_server_disconnect_button").performScrollTo().performClick()
        assertEquals(true, disconnectedClicked)
    }

    @Test
    fun `user preferences repository persists remote server connection state`() = runTest {
        val tempFile = java.io.File.createTempFile("baixaja_prefs_test", ".preferences_pb")
        tempFile.deleteOnExit()
        val dataStore = androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
            scope = backgroundScope,
            produceFile = { tempFile },
        )
        val repo = com.example.data.preferences.UserPreferencesRepository(dataStore)

        repo.saveRemoteServerConnected(
            url = "https://baixaja-server.onrender.com",
            apiKey = "chave-teste",
            info = "yt-dlp 2025.03.31 • FFmpeg OK",
        )
        val connectedPrefs = repo.preferencesFlow.first()
        assertEquals(true, connectedPrefs.remoteServerConnected)
        assertEquals(true, connectedPrefs.useRemoteServer)
        assertEquals("https://baixaja-server.onrender.com", connectedPrefs.remoteServerUrl)
        assertEquals("chave-teste", connectedPrefs.remoteServerApiKey)
        assertEquals("yt-dlp 2025.03.31 • FFmpeg OK", connectedPrefs.remoteServerInfo)

        repo.disconnectRemoteServer()
        val disconnectedPrefs = repo.preferencesFlow.first()
        assertEquals(false, disconnectedPrefs.remoteServerConnected)
        assertEquals(false, disconnectedPrefs.useRemoteServer)
        assertEquals("", disconnectedPrefs.remoteServerInfo)
        assertEquals("https://baixaja-server.onrender.com", disconnectedPrefs.remoteServerUrl)
    }

    @Test
    fun `youtube innertube fallback extracts ids and converts player json into playable formats`() {
        val fallback = com.example.data.engine.YouTubeInnertubeFallback()
        assertEquals(
            "SzYmBv5-E0s",
            com.example.data.engine.YouTubeInnertubeFallback.extractVideoId("https://youtu.be/SzYmBv5-E0s?si=HivOqu53kgzrX8Dt"),
        )
        assertEquals(
            "PGJCIcdGavk",
            com.example.data.engine.YouTubeInnertubeFallback.extractVideoId("https://www.youtube.com/shorts/PGJCIcdGavk"),
        )

        val playerJson = org.json.JSONObject(
            """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {
                "videoId": "SzYmBv5-E0s",
                "title": "Video Teste Innertube",
                "author": "Canal Teste",
                "lengthSeconds": "125",
                "viewCount": "4500",
                "thumbnail": {"thumbnails": [{"url": "https://i.ytimg.com/vi/SzYmBv5-E0s/hqdefault.jpg", "width": 480}]}
              },
              "streamingData": {
                "formats": [
                  {
                    "itag": 18,
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=18",
                    "mimeType": "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"",
                    "width": 640,
                    "height": 360,
                    "fps": 30,
                    "bitrate": 520000,
                    "contentLength": "8000000"
                  }
                ],
                "adaptiveFormats": [
                  {
                    "itag": 136,
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=136",
                    "mimeType": "video/mp4; codecs=\"avc1.4d401f\"",
                    "width": 1280,
                    "height": 720,
                    "fps": 30,
                    "bitrate": 1800000,
                    "contentLength": "22000000"
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1---sn.googlevideo.com/videoplayback?itag=140",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 128000,
                    "contentLength": "2000000"
                  }
                ]
              }
            }
            """.trimIndent(),
        )

        val rawObj = fallback.buildYtDlpCompatibleJson(
            requestedUrl = "https://youtu.be/SzYmBv5-E0s",
            videoId = "SzYmBv5-E0s",
            playerJson = playerJson,
            userAgent = "TestAgent/1.0",
        )
        assertNotNull(rawObj)
        val rawStr = rawObj!!.toString()
        val meta = com.example.domain.util.MetadataParser.parseJson("https://youtu.be/SzYmBv5-E0s", rawStr)
        assertEquals("Video Teste Innertube", meta.title)
        assertEquals(125L, meta.durationSeconds)
        assertEquals(true, meta.formatOptions.any { it.height == 720 })

        val plan = com.example.data.engine.DirectStreamResolver.resolve(
            rawJson = rawStr,
            formatSelector = "136+bestaudio/best",
            isAudioOnly = false,
        )
        assertEquals(true, plan is com.example.data.engine.DirectStreamPlan.Muxed)
    }

    @Test
    fun `remote server doh parser extracts ipv4 addresses and ignores cname or empty`() {
        val dohJson = """
            {
              "Status": 0,
              "Answer": [
                {"name": "baixaja.onrender.com.", "type": 5, "data": "onrender.com."},
                {"name": "baixaja.onrender.com.", "type": 1, "data": "216.24.57.4"},
                {"name": "baixaja.onrender.com.", "type": 1, "data": "216.24.57.252"}
              ]
            }
        """.trimIndent()
        val addrs = com.example.data.engine.RemoteServerClient.parseDohIpv4Addresses(
            hostname = "baixaja.onrender.com",
            jsonBody = dohJson,
        )
        assertEquals(2, addrs.size)
        assertEquals("216.24.57.4", addrs[0].hostAddress)
        assertEquals("baixaja.onrender.com", addrs[0].hostName)
        assertEquals(
            0,
            com.example.data.engine.RemoteServerClient.parseDohIpv4Addresses("baixaja.onrender.com", """{"Status":3}""").size,
        )
    }
}
