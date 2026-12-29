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

    @Test
    fun `telegram public post ref accepts public channels and topics and rejects private links`() {
        assertEquals(
            com.example.data.engine.SocialDirectFallback.TelegramPostRef("meu_canal", "123"),
            com.example.data.engine.SocialDirectFallback.parseTelegramPostRef("https://t.me/meu_canal/123?single"),
        )
        assertEquals(
            com.example.data.engine.SocialDirectFallback.TelegramPostRef("meu_canal", "456"),
            com.example.data.engine.SocialDirectFallback.parseTelegramPostRef("https://t.me/s/meu_canal/456"),
        )
        assertEquals(
            com.example.data.engine.SocialDirectFallback.TelegramPostRef("grupo_publico", "45"),
            com.example.data.engine.SocialDirectFallback.parseTelegramPostRef("https://t.me/grupo_publico/10/45"),
        )
        assertEquals(
            null,
            com.example.data.engine.SocialDirectFallback.parseTelegramPostRef("https://t.me/c/123456789/10"),
        )
        assertEquals(
            null,
            com.example.data.engine.SocialDirectFallback.parseTelegramPostRef("https://t.me/+abcdef12345"),
        )
        assertEquals(
            null,
            com.example.data.engine.SocialDirectFallback.parseTelegramPostRef("https://t.me/joinchat/abcdef"),
        )
    }

    @Test
    fun `telegram embed parser extracts telesco pe video url title owner thumb and duration`() {
        val html = """
            <div class="tgme_widget_message_owner_name"><a href="https://t.me/canal_demo">Canal Demo</a></div>
            <div class="tgme_widget_message_video_thumb" style="background-image:url('https://cdn4.telesco.pe/file/thumb.jpg')"></div>
            <span class="message_video_duration">1:25</span>
            <video src="https://cdn4.telesco.pe/file/video123.mp4?token=abc&amp;v=1" playsinline></video>
            <div class="tgme_widget_message_text">Video de teste &amp; demo</div>
        """.trimIndent()

        val fallback = com.example.data.engine.SocialDirectFallback()
        val parsed = fallback.parseTelegramEmbedHtml(
            requestedUrl = "https://t.me/canal_demo/77",
            channel = "canal_demo",
            postId = "77",
            html = html,
        )
        assertNotNull(parsed)
        val raw = parsed!!.toString()
        val meta = com.example.domain.util.MetadataParser.parseJson("https://t.me/canal_demo/77", raw)
        assertEquals("Video de teste & demo", meta.title)
        assertEquals(85L, meta.durationSeconds)
        val real = meta.formatOptions.filter { !it.isSpecialPreset }
        assertEquals(1, real.size)

        val plan = DirectStreamResolver.resolve(raw, real.first().formatSelector, isAudioOnly = false)
        assertTrue(plan is DirectStreamPlan.Single)
        assertEquals("https://cdn4.telesco.pe/file/video123.mp4?token=abc&v=1", (plan as DirectStreamPlan.Single).target.url)
        assertEquals("https://t.me/", plan.target.headers["Referer"])
    }

    @Test
    fun `tiktok tikwm response parser extracts hd sd and audio options without watermark`() {
        val tikwmJson = """
            {
              "code": 0,
              "data": {
                "id": "7350000000",
                "title": "Danca legal",
                "duration": 22,
                "hdplay": "https://cdn.tikwm.example/hd.mp4",
                "hd_size": 8500000,
                "play": "https://cdn.tikwm.example/sd.mp4",
                "size": 3200000,
                "music": "https://cdn.tikwm.example/audio.mp3",
                "cover": "https://cdn.tikwm.example/cover.jpg",
                "author": { "nickname": "Criador TT" }
              }
            }
        """.trimIndent()

        val fallback = com.example.data.engine.SocialDirectFallback()
        val parsed = fallback.parseTikWmResponse("https://vt.tiktok.com/ZSNabc123/", tikwmJson)
        assertNotNull(parsed)
        val raw = parsed!!.toString()
        val meta = com.example.domain.util.MetadataParser.parseJson("https://vt.tiktok.com/ZSNabc123/", raw)
        assertEquals("Danca legal", meta.title)
        assertEquals("Criador TT", meta.author)
        val real = meta.formatOptions.filter { !it.isSpecialPreset }
        assertEquals(2, real.size)
        assertEquals("hd/best", real.first { it.id == "hd" }.formatSelector)
        assertEquals("HD sem marca", real.first { it.id == "hd" }.resolutionLabel)
        assertEquals(0, real.first { it.id == "hd" }.height)
        assertEquals(8_500_000L, real.first { it.id == "hd" }.estimatedBytes)
        assertEquals("sd/best", real.first { it.id == "sd" }.formatSelector)
        assertEquals("Padrão sem marca", real.first { it.id == "sd" }.resolutionLabel)

        val audioPlan = DirectStreamResolver.resolve(raw, "bestaudio/best", isAudioOnly = true)
        assertTrue(audioPlan is DirectStreamPlan.Single)
        assertEquals("https://cdn.tikwm.example/audio.mp3", (audioPlan as DirectStreamPlan.Single).target.url)
    }

    @Test
    fun `tiktok tikwm deduplicates equal-size hd and sd and includes watermark option`() {
        val tikwmJson = """
            {
              "code": 0,
              "data": {
                "id": "7350000001",
                "title": "Mesmo tamanho",
                "duration": 15,
                "hdplay": "https://cdn.tikwm.example/hd.mp4",
                "hd_size": 5000000,
                "play": "https://cdn.tikwm.example/sd.mp4",
                "size": 5000000,
                "wmplay": "https://cdn.tikwm.example/wm.mp4",
                "wm_size": 5200000,
                "author": { "nickname": "Criador" }
              }
            }
        """.trimIndent()

        val fallback = com.example.data.engine.SocialDirectFallback()
        val parsed = fallback.parseTikWmResponse("https://www.tiktok.com/@c/video/7350000001", tikwmJson)
        assertNotNull(parsed)
        val meta = com.example.domain.util.MetadataParser.parseJson(
            "https://www.tiktok.com/@c/video/7350000001",
            parsed!!.toString(),
        )
        val real = meta.formatOptions.filter { !it.isSpecialPreset }
        assertEquals(2, real.size)
        assertTrue(real.any { it.id == "sd" && it.resolutionLabel == "Padrão sem marca" })
        assertTrue(real.any { it.id == "wm" && it.resolutionLabel == "Com marca d'água" })
    }

    @Test
    fun `telegram login error message does not prompt in-app browser login`() {
        val msg = com.example.domain.util.MetadataParser.classifyError(
            "https://t.me/canal_demo/77",
            "ERROR: This channel requires login",
        )
        assertTrue(msg.contains("t.me/canal/123"))
        assertTrue(!msg.contains("Navegador interno"))
    }

    @Test
    fun `telegram too-big web limit error message is preserved clearly`() {
        val raw = "O Telegram bloqueia na web vídeos grandes (>20 MB), mesmo em canais públicos (duração: 2:02:41). Sites que baixam esse arquivo usam a API oficial do Telegram (MTProto)."
        val msg = com.example.domain.util.MetadataParser.classifyError(
            "https://t.me/minidramastv/57712",
            raw,
        )
        assertTrue(msg.contains(">20 MB"))
        assertTrue(msg.contains("2:02:41"))
        assertTrue(msg.contains("MTProto"))
    }

    @Test
    fun `tiktok rehydration preserves both normal and lower-data variants at same resolution`() {
        val html = """
            <html><head></head><body>
            <script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">
            {
              "__DEFAULT_SCOPE__": {
                "webapp.video-detail": {
                  "itemInfo": {
                    "itemStruct": {
                      "id": "7661183611416218887",
                      "desc": "Mini Drama",
                      "author": {"nickname": "doramas.dk"},
                      "video": {
                        "duration": 565,
                        "width": 576,
                        "height": 1024,
                        "playAddr": "https://cdn.example.com/normal.mp4",
                        "bitrateInfo": [
                          {
                            "GearName": "normal_540_0",
                            "PlayAddr": {
                              "Width": 576,
                              "Height": 1024,
                              "DataSize": 73092093,
                              "UrlList": ["https://cdn.example.com/normal.mp4"]
                            }
                          },
                          {
                            "GearName": "lowest_540_0",
                            "PlayAddr": {
                              "Width": 576,
                              "Height": 1024,
                              "DataSize": 31593359,
                              "UrlList": ["https://cdn.example.com/lowest.mp4"]
                            }
                          }
                        ]
                      }
                    }
                  }
                }
              }
            }
            </script>
            </body></html>
        """.trimIndent()

        val fallback = com.example.data.engine.SocialDirectFallback()
        val parsed = fallback.parseTikTokRehydrationHtml("https://www.tiktok.com/@doramas.dk/video/7661183611416218887", html)
        assertNotNull(parsed)
        val meta = com.example.domain.util.MetadataParser.parseJson(
            "https://www.tiktok.com/@doramas.dk/video/7661183611416218887",
            parsed!!.toString(),
        )
        val real = meta.formatOptions.filter { !it.isSpecialPreset }
        assertEquals(2, real.size)
        assertTrue(real.any { it.id == "normal_540_0" && it.resolutionLabel == "540p Normal" })
        assertTrue(real.any { it.id == "lowest_540_0" && it.resolutionLabel == "540p Econômica" })
    }

    @Test
    fun `transient network detector classifies dropped connections for auto-pause`() {
        assertTrue(com.example.data.engine.DirectStreamDownloader.isTransientNetworkError(java.net.SocketTimeoutException("timeout")))
        assertTrue(com.example.data.engine.DirectStreamDownloader.isTransientNetworkError(java.net.UnknownHostException("host")))
        assertTrue(com.example.data.engine.DirectStreamDownloader.isTransientNetworkError(java.io.IOException("Connection reset by peer")))
        assertTrue(!com.example.data.engine.DirectStreamDownloader.isTransientNetworkError(IllegalStateException("Este vídeo possui proteção DRM")))
    }
}
