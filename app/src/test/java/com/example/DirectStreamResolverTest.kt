package com.example

import com.example.data.engine.DirectStreamPlan
import com.example.data.engine.DirectStreamResolver
import com.example.data.preferences.UserPreferences
import com.example.domain.model.RemoteServerMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DirectStreamResolverTest {

    private val sampleYouTubeJson = """
        {
          "title": "Demo Long Video",
          "duration": 600,
          "http_headers": {
            "User-Agent": "CustomAgent/1.0",
            "Accept-Encoding": "gzip, deflate"
          },
          "formats": [
            {
              "format_id": "18",
              "url": "https://cdn.example.com/v360.mp4",
              "ext": "mp4",
              "protocol": "https",
              "vcodec": "avc1",
              "acodec": "mp4a.40.2",
              "height": 360,
              "filesize": 15000000,
              "tbr": 200
            },
            {
              "format_id": "137",
              "url": "https://cdn.example.com/v1080.mp4",
              "ext": "mp4",
              "protocol": "https",
              "vcodec": "avc1.640028",
              "acodec": "none",
              "height": 1080,
              "filesize": 180000000,
              "tbr": 2400,
              "http_headers": {
                "Referer": "https://www.youtube.com/"
              }
            },
            {
              "format_id": "140",
              "url": "https://cdn.example.com/audio.m4a",
              "ext": "m4a",
              "protocol": "https",
              "vcodec": "none",
              "acodec": "mp4a.40.2",
              "filesize": 9000000,
              "abr": 128
            },
            {
              "format_id": "251",
              "url": "https://cdn.example.com/audio.webm",
              "ext": "webm",
              "protocol": "https",
              "vcodec": "none",
              "acodec": "opus",
              "filesize": 11000000,
              "abr": 160
            },
            {
              "format_id": "999",
              "url": "https://cdn.example.com/live/master.m3u8",
              "ext": "mp4",
              "protocol": "m3u8_native",
              "vcodec": "avc1",
              "acodec": "mp4a.40.2",
              "height": 1080
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `default remote server mode is hybrid`() {
        assertEquals(RemoteServerMode.HYBRID, UserPreferences().remoteServerMode)
    }

    @Test
    fun `combined selector resolves to single direct stream with headers`() {
        val plan = DirectStreamResolver.resolve(sampleYouTubeJson, "18/best", isAudioOnly = false)
        assertTrue(plan is DirectStreamPlan.Single)
        val single = plan as DirectStreamPlan.Single
        assertEquals("18", single.target.formatId)
        assertEquals("https://cdn.example.com/v360.mp4", single.target.url)
        assertEquals("CustomAgent/1.0", single.target.headers["User-Agent"])
        assertEquals(null, single.target.headers["Accept-Encoding"])
    }

    @Test
    fun `separate 1080p selector pairs with mp4-compatible m4a audio and keeps combined fallback`() {
        val plan = DirectStreamResolver.resolve(sampleYouTubeJson, "137+bestaudio/best", isAudioOnly = false)
        assertTrue(plan is DirectStreamPlan.Muxed)
        val muxed = plan as DirectStreamPlan.Muxed
        assertEquals("137", muxed.video.formatId)
        assertEquals("140", muxed.audio.formatId)
        assertEquals("mp4", muxed.outputExt)
        assertEquals("https://www.youtube.com/", muxed.video.headers["Referer"])
        assertEquals("CustomAgent/1.0", muxed.video.headers["User-Agent"])
        assertNotNull(muxed.combinedFallback)
        assertEquals("18", muxed.combinedFallback?.formatId)
    }

    @Test
    fun `bestaudio selector resolves to single direct audio stream`() {
        val plan = DirectStreamResolver.resolve(sampleYouTubeJson, "bestaudio/best", isAudioOnly = true)
        assertTrue(plan is DirectStreamPlan.Single)
        val single = plan as DirectStreamPlan.Single
        assertEquals("140", single.target.formatId)
        assertEquals("m4a", single.target.ext)
    }

    @Test
    fun `bestvideo+bestaudio upgrades past 360p combined to 1080p muxed`() {
        val plan = DirectStreamResolver.resolve(sampleYouTubeJson, "bestvideo+bestaudio/best", isAudioOnly = false)
        assertTrue(plan is DirectStreamPlan.Muxed)
        val muxed = plan as DirectStreamPlan.Muxed
        assertEquals("137", muxed.video.formatId)
        assertEquals("140", muxed.audio.formatId)
    }

    @Test
    fun `worst selector picks smallest combined stream without needing FFmpeg`() {
        val plan = DirectStreamResolver.resolve(sampleYouTubeJson, "worstvideo+worstaudio/worst", isAudioOnly = false)
        assertTrue(plan is DirectStreamPlan.Single)
        assertEquals("18", (plan as DirectStreamPlan.Single).target.formatId)
    }

    @Test
    fun `hls m3u8 only json returns Unsupported for clean fallback`() {
        val hlsOnlyJson = """
            {
              "formats": [
                {
                  "format_id": "hls-1080",
                  "url": "https://cdn.example.com/playlist.m3u8",
                  "ext": "mp4",
                  "protocol": "m3u8_native",
                  "vcodec": "avc1",
                  "acodec": "mp4a.40.2",
                  "height": 1080
                }
              ]
            }
        """.trimIndent()
        val plan = DirectStreamResolver.resolve(hlsOnlyJson, "bestvideo+bestaudio/best", isAudioOnly = false)
        assertTrue(plan is DirectStreamPlan.Unsupported)
    }

    @Test
    fun `bestvideo+bestaudio returns Unsupported instead of 360p when higher quality is HLS`() {
        val mixedJson = """
            {
              "formats": [
                {
                  "format_id": "18",
                  "url": "https://cdn.example.com/v360.mp4",
                  "ext": "mp4",
                  "protocol": "https",
                  "vcodec": "avc1",
                  "acodec": "mp4a.40.2",
                  "height": 360
                },
                {
                  "format_id": "96",
                  "url": "https://cdn.example.com/1080.m3u8",
                  "ext": "mp4",
                  "protocol": "m3u8_native",
                  "vcodec": "avc1",
                  "acodec": "mp4a.40.2",
                  "height": 1080
                }
              ]
            }
        """.trimIndent()
        val bestPlan = DirectStreamResolver.resolve(mixedJson, "bestvideo+bestaudio/best", isAudioOnly = false)
        assertTrue(bestPlan is DirectStreamPlan.Unsupported)

        val explicitPlan = DirectStreamResolver.resolve(mixedJson, "96/best", isAudioOnly = false)
        assertTrue(explicitPlan is DirectStreamPlan.Unsupported)
    }

    @Test
    fun `explicit video-only selector without direct audio returns Unsupported instead of 360p`() {
        val noAudioJson = """
            {
              "formats": [
                {
                  "format_id": "18",
                  "url": "https://cdn.example.com/v360.mp4",
                  "ext": "mp4",
                  "protocol": "https",
                  "vcodec": "avc1",
                  "acodec": "mp4a.40.2",
                  "height": 360
                },
                {
                  "format_id": "137",
                  "url": "https://cdn.example.com/v1080.mp4",
                  "ext": "mp4",
                  "protocol": "https",
                  "vcodec": "avc1",
                  "acodec": "none",
                  "height": 1080
                }
              ]
            }
        """.trimIndent()
        val plan = DirectStreamResolver.resolve(noAudioJson, "137+bestaudio/best", isAudioOnly = false)
        assertTrue(plan is DirectStreamPlan.Unsupported)
    }

    @Test
    fun `innertube HLS master playlist parser extracts 360p 720p and 1080p options`() {
        val manifest = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Default",URI="https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/140/index.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=600000,RESOLUTION=640x360,FRAME-RATE=30,CODECS="avc1.4d401e",AUDIO="aud"
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/134/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720,FRAME-RATE=30,CODECS="avc1.4d401f",AUDIO="aud"
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/136/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=3500000,RESOLUTION=1920x1080,FRAME-RATE=60,CODECS="avc1.64002a",AUDIO="aud"
            https://manifest.googlevideo.com/api/manifest/hls_playlist/itag/299/index.m3u8
        """.trimIndent()

        val fallback = com.example.data.engine.YouTubeInnertubeFallback()
        val formats = fallback.parseHlsMasterPlaylist(manifest, "TestAgent/1.0")
        val heights = formats.mapNotNull { it.optInt("height", 0).takeIf { h -> h > 0 } }
        assertTrue(heights.containsAll(listOf(360, 720, 1080)))
        assertTrue(formats.any { it.optString("format_id") == "140" && it.optString("vcodec") == "none" })
    }

    @Test
    fun `facebook metadata preserves sd hd and dash qualities when vcodec and height are null`() {
        val fbJson = """
            {
              "title": "Facebook Clip",
              "extractor_key": "Facebook",
              "duration": 117,
              "formats": [
                {
                  "format_id": "sd",
                  "url": "https://video.fbcdn.net/sd.mp4",
                  "ext": "mp4",
                  "protocol": "https",
                  "vcodec": null,
                  "acodec": null,
                  "height": null,
                  "format_note": "SD"
                },
                {
                  "format_id": "hd",
                  "url": "https://video.fbcdn.net/hd.mp4",
                  "ext": "mp4",
                  "protocol": "https",
                  "vcodec": null,
                  "acodec": null,
                  "height": null,
                  "format_note": "HD"
                },
                {
                  "format_id": "dash_v720",
                  "url": "https://video.fbcdn.net/dash720.mp4",
                  "ext": "mp4",
                  "vcodec": "avc1.4d401f",
                  "acodec": "none",
                  "height": 720,
                  "tbr": 1500
                },
                {
                  "format_id": "dash_a",
                  "url": "https://video.fbcdn.net/dash_a.m4a",
                  "ext": "m4a",
                  "vcodec": "none",
                  "acodec": "mp4a.40.2",
                  "abr": 128
                }
              ]
            }
        """.trimIndent()

        val meta = com.example.domain.util.MetadataParser.parseJson("https://www.facebook.com/watch/?v=123", fbJson)
        val realOptions = meta.formatOptions.filter { !it.isSpecialPreset }
        val labels = realOptions.map { it.resolutionLabel }
        assertEquals(3, realOptions.size)
        assertTrue(labels.containsAll(listOf("HD", "720p", "SD")))
        assertEquals("hd/best", realOptions.first { it.id == "hd" }.formatSelector)
        assertEquals("sd/best", realOptions.first { it.id == "sd" }.formatSelector)
        assertEquals("dash_v720+bestaudio/best", realOptions.first { it.id == "dash_v720" }.formatSelector)

        val hdPlan = DirectStreamResolver.resolve(fbJson, "hd/best", isAudioOnly = false)
        assertTrue(hdPlan is DirectStreamPlan.Single)
        assertEquals("https://video.fbcdn.net/hd.mp4", (hdPlan as DirectStreamPlan.Single).target.url)
    }

    @Test
    fun `instagram and tiktok metadata infer height from resolution when height and vcodec are missing`() {
        val socialJson = """
            {
              "title": "Reel",
              "extractor_key": "Instagram",
              "duration": 30,
              "formats": [
                {
                  "format_id": "mp4_576",
                  "url": "https://cdn.insta.example/576.mp4",
                  "ext": "mp4",
                  "resolution": "576x1024"
                },
                {
                  "format_id": "mp4_720",
                  "url": "https://cdn.insta.example/720.mp4",
                  "ext": "mp4",
                  "resolution": "720x1280"
                }
              ]
            }
        """.trimIndent()

        val meta = com.example.domain.util.MetadataParser.parseJson("https://www.instagram.com/reel/abc/", socialJson)
        val realOptions = meta.formatOptions.filter { !it.isSpecialPreset }
        assertEquals(listOf("1280p", "1024p"), realOptions.map { it.resolutionLabel })
    }

    @Test
    fun `format size prober parses Content-Length and Content-Range totals and skips HLS`() {
        assertEquals(
            14_500_000L,
            com.example.data.engine.FormatSizeProber.parseTotalBytes("14500000", null),
        )
        assertEquals(
            22_123_456L,
            com.example.data.engine.FormatSizeProber.parseTotalBytes("1", "bytes 0-0/22123456"),
        )
        assertEquals(
            0L,
            com.example.data.engine.FormatSizeProber.parseTotalBytes(null, "bytes 0-0/*"),
        )
        assertEquals(
            true,
            com.example.data.engine.FormatSizeProber.isProbeableHttpUrl("https://video.fbcdn.net/sd.mp4", "https"),
        )
        assertEquals(
            false,
            com.example.data.engine.FormatSizeProber.isProbeableHttpUrl("https://cdn.example.com/live.m3u8", "m3u8_native"),
        )
    }

    @Test
    fun `innertube fast mode accepts HD or multiple resolutions and rejects single 360p`() {
        assertEquals(false, com.example.data.engine.YouTubeInnertubeFallback.isAcceptableFastResult(0, 0))
        assertEquals(false, com.example.data.engine.YouTubeInnertubeFallback.isAcceptableFastResult(1, 360))
        assertEquals(false, com.example.data.engine.YouTubeInnertubeFallback.isAcceptableFastResult(1, 240))
        assertEquals(true, com.example.data.engine.YouTubeInnertubeFallback.isAcceptableFastResult(1, 720))
        assertEquals(true, com.example.data.engine.YouTubeInnertubeFallback.isAcceptableFastResult(2, 360))
        assertEquals(true, com.example.data.engine.YouTubeInnertubeFallback.isAcceptableFastResult(3, 1080))
    }
}
