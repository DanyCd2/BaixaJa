package com.example

import com.example.data.backup.BackupManager
import com.example.data.backup.BackupPayload
import com.example.data.local.entity.DataUsageEntity
import com.example.data.local.entity.DownloadEntity
import com.example.data.local.entity.SavedLinkEntity
import com.example.data.preferences.UserPreferences
import com.example.data.util.CookieStoreHelper
import com.example.domain.model.DefaultQualityMode
import com.example.domain.model.DownloadDestinationMode
import com.example.domain.model.DownloadStatus
import com.example.domain.model.RemoteServerMode
import com.example.domain.model.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupManagerTest {

    @Test
    fun `roundTrip preserves preferences cookies savedLinks history and usage`() {
        val sampleCookies = """
            # Netscape HTTP Cookie File
            .youtube.com	TRUE	/	TRUE	1893456000	SID	abc123
            .tiktok.com	TRUE	/	TRUE	1893456000	sessionid	xyz789
        """.trimIndent()

        val payload = BackupPayload(
            createdAtMs = 1700000000000L,
            includesSecrets = true,
            preferences = UserPreferences(
                themeMode = ThemeMode.DARK,
                wifiOnly = true,
                rememberQualityChoice = false,
                defaultQualityMode = DefaultQualityMode.SMALLEST,
                lastSelectedQualityHeight = 720,
                lastSelectedAudioOnly = false,
                maxConcurrentDownloads = 3,
                concurrentFragments = 5,
                downloadDestinationMode = DownloadDestinationMode.DOWNLOADS,
                useRemoteServer = true,
                remoteServerUrl = "https://baixaja.onrender.com",
                remoteServerApiKey = "secret-key-123",
                remoteServerMode = RemoteServerMode.FULL_REMOTE,
                remoteServerConnected = true,
                remoteServerInfo = "yt-dlp OK",
            ),
            cookiesText = sampleCookies,
            savedLinks = listOf(
                SavedLinkEntity(
                    url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    platform = "YOUTUBE",
                    title = "Test Video",
                    author = "Channel",
                    durationSeconds = 212L,
                    createdAt = 12345L,
                ),
            ),
            history = listOf(
                DownloadEntity(
                    url = "https://t.me/canal/42",
                    title = "Public TG Video",
                    author = "Canal",
                    sourceSite = "Telegram",
                    durationSeconds = 95L,
                    downloadedBytes = 4_000_000L,
                    status = DownloadStatus.COMPLETED.name,
                    createdAt = 99999L,
                    updatedAt = 100000L,
                ),
            ),
            dataUsage = listOf(
                DataUsageEntity(dateKey = "2026-12-23", bytesDownloaded = 12_345_678L),
            ),
        )

        val json = BackupManager.serializePayload(payload)
        val parsed = BackupManager.parsePayload(json)

        assertTrue(parsed.includesSecrets)
        val prefs = parsed.preferences
        assertNotNull(prefs)
        assertEquals(ThemeMode.DARK, prefs!!.themeMode)
        assertTrue(prefs.wifiOnly)
        assertFalse(prefs.rememberQualityChoice)
        assertEquals(DefaultQualityMode.SMALLEST, prefs.defaultQualityMode)
        assertEquals(720, prefs.lastSelectedQualityHeight)
        assertEquals(3, prefs.maxConcurrentDownloads)
        assertEquals(5, prefs.concurrentFragments)
        assertEquals(DownloadDestinationMode.DOWNLOADS, prefs.downloadDestinationMode)
        assertTrue(prefs.useRemoteServer)
        assertEquals("https://baixaja.onrender.com", prefs.remoteServerUrl)
        assertEquals("secret-key-123", prefs.remoteServerApiKey)
        assertEquals(RemoteServerMode.FULL_REMOTE, prefs.remoteServerMode)
        assertTrue(prefs.remoteServerConnected)
        assertEquals(sampleCookies, parsed.cookiesText)
        assertEquals(1, parsed.savedLinks.size)
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", parsed.savedLinks[0].url)
        assertEquals(1, parsed.history.size)
        assertEquals(DownloadStatus.COMPLETED.name, parsed.history[0].status)
        assertEquals(1, parsed.dataUsage.size)
        assertEquals(12_345_678L, parsed.dataUsage[0].bytesDownloaded)
    }

    @Test
    fun `export without secrets omits cookies and apiKey`() {
        val payload = BackupPayload(
            includesSecrets = false,
            preferences = UserPreferences(
                themeMode = ThemeMode.LIGHT,
                remoteServerUrl = "https://baixaja.onrender.com",
                remoteServerApiKey = "must-not-leak",
                useRemoteServer = true,
                remoteServerConnected = true,
            ),
            cookiesText = ".google.com\tTRUE\t/\tTRUE\t1893456000\tSID\tsecretcookie",
        )

        val json = BackupManager.serializePayload(payload)
        assertFalse(json.contains("must-not-leak"))
        assertFalse(json.contains("secretcookie"))

        val parsed = BackupManager.parsePayload(json)
        assertFalse(parsed.includesSecrets)
        assertEquals("", parsed.cookiesText)
        assertEquals("", parsed.preferences?.remoteServerApiKey)
        assertEquals("https://baixaja.onrender.com", parsed.preferences?.remoteServerUrl)
    }

    @Test
    fun `parsePayload sanitizes invalid server schemes bounds enums and non-http links`() {
        val rawJson = """
            {
              "app": "BaixaJa",
              "schemaVersion": 1,
              "includesSecrets": true,
              "preferences": {
                "themeMode": "INVALID_ENUM",
                "defaultQualityMode": "NOPE",
                "maxConcurrentDownloads": 99,
                "concurrentFragments": 0,
                "remoteServerUrl": "javascript:alert(1)",
                "remoteServerApiKey": "should-be-dropped",
                "useRemoteServer": true,
                "remoteServerConnected": true
              },
              "savedLinks": [
                {"url": "file:///etc/passwd", "platform": "WEB"},
                {"url": "https://example.com/ok", "platform": "WEB"}
              ],
              "history": [
                {"url": "javascript:void(0)", "title": "Bad"},
                {"url": "https://example.com/video", "title": "Good"}
              ]
            }
        """.trimIndent()

        val parsed = BackupManager.parsePayload(rawJson)
        val prefs = parsed.preferences!!
        assertEquals(ThemeMode.SYSTEM, prefs.themeMode)
        assertEquals(DefaultQualityMode.ALWAYS_ASK, prefs.defaultQualityMode)
        assertEquals(4, prefs.maxConcurrentDownloads)
        assertEquals(1, prefs.concurrentFragments)
        assertEquals("", prefs.remoteServerUrl)
        assertEquals("", prefs.remoteServerApiKey)
        assertFalse(prefs.useRemoteServer)
        assertFalse(prefs.remoteServerConnected)
        assertEquals(1, parsed.savedLinks.size)
        assertEquals("https://example.com/ok", parsed.savedLinks[0].url)
        assertEquals(1, parsed.history.size)
        assertEquals("https://example.com/video", parsed.history[0].url)
    }

    @Test
    fun `parseNetscapeCookies parses valid cookies and skips comments or invalid rows`() {
        val raw = """
            # Netscape HTTP Cookie File
            
            not a valid line
            invalid_domain	TRUE	/	TRUE	1893456000	foo	bar
            .youtube.com	TRUE	/	TRUE	1893456000	SAPISID	val_1;extra=2
            .tiktok.com	TRUE	/	TRUE	0	tt_chain_token	tok_abc
        """.trimIndent()

        val cookies = CookieStoreHelper.parseNetscapeCookies(raw)
        assertEquals(2, cookies.size)
        assertEquals(".youtube.com", cookies[0].domain)
        assertEquals("SAPISID", cookies[0].name)
        assertEquals("val_1;extra=2", cookies[0].value)
        assertEquals(".tiktok.com", cookies[1].domain)
        assertEquals("tt_chain_token", cookies[1].name)
        assertTrue(cookies[1].expiryEpochSeconds > 0L)
    }

    @Test
    fun `diagnostic logger redacts cookies api keys and query tokens`() {
        val raw = "GET https://example.com/v?token=abc123&sig=xyz Cookie: SID=secret99 X-API-Key: mykey42"
        val cleaned = com.example.data.util.DiagnosticLogger.redactSensitive(raw)
        assertFalse(cleaned.contains("abc123"))
        assertFalse(cleaned.contains("xyz"))
        assertFalse(cleaned.contains("secret99"))
        assertFalse(cleaned.contains("mykey42"))
        assertTrue(cleaned.contains("[ocultado]"))
    }
}
