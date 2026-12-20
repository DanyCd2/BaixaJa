package com.example

import com.example.domain.model.ConsumptionTag
import com.example.domain.util.MetadataParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MetadataParserTest {

    private val userYouTubeLink = "https://youtu.be/PGJCIcdGavk"

    @Test
    fun `parses realistic youtube json with real qualities and sums video plus audio`() {
        val sampleJson = """
            {
              "id": "PGJCIcdGavk",
              "title": "Vídeo de Exemplo YouTube",
              "description": "Descrição completa de teste",
              "uploader": "Canal Exemplo",
              "extractor_key": "Youtube",
              "webpage_url": "$userYouTubeLink",
              "thumbnail": "https://i.ytimg.com/vi/PGJCIcdGavk/hqdefault.jpg",
              "duration": 200,
              "upload_date": "20261219",
              "view_count": 15430,
              "like_count": 980,
              "formats": [
                {"format_id": "140", "ext": "m4a", "vcodec": "none", "acodec": "mp4a.40.2", "filesize": 3200000, "abr": 128},
                {"format_id": "18", "ext": "mp4", "vcodec": "avc1", "acodec": "mp4a.40.2", "height": 360, "fps": 30, "filesize": 8000000, "tbr": 320},
                {"format_id": "135", "ext": "mp4", "vcodec": "avc1", "acodec": "none", "height": 480, "fps": 30, "filesize": 12000000, "tbr": 480},
                {"format_id": "136", "ext": "mp4", "vcodec": "avc1", "acodec": "none", "height": 720, "fps": 60, "filesize": null, "tbr": 1500},
                {"format_id": "sb0", "ext": "mhtml", "vcodec": "none", "acodec": "none"}
              ]
            }
        """.trimIndent()

        val meta = MetadataParser.parseJson(userYouTubeLink, sampleJson)
        assertEquals("Vídeo de Exemplo YouTube", meta.title)
        assertEquals("Canal Exemplo", meta.author)
        assertEquals("Youtube", meta.sourceSite)
        assertEquals("19/12/2026", meta.uploadDate)
        assertEquals(15430L, meta.viewCount)
        assertEquals(980L, meta.likeCount)
        assertFalse(meta.isDrmProtected)
        assertFalse(meta.isPlaylist)

        val realFormats = meta.formatOptions.filterNot { it.isSpecialPreset }
        val presets = meta.formatOptions.filter { it.isSpecialPreset }
        // Only 3 real video resolutions exist in this fixture: 720p 60fps, 480p, 360p
        assertEquals(3, realFormats.size)
        assertEquals(3, presets.size)

        val hd720 = realFormats[0]
        assertEquals("720p 60fps", hd720.resolutionLabel)
        assertEquals("136+bestaudio/best", hd720.formatSelector)
        assertTrue(hd720.isApproximateSize)
        assertEquals(ConsumptionTag.BALANCED, hd720.consumptionTag)

        val sd480 = realFormats[1]
        assertEquals("480p", sd480.resolutionLabel)
        assertEquals(12_000_000L + 3_200_000L, sd480.estimatedBytes)
        assertFalse(sd480.isApproximateSize)
        assertEquals(ConsumptionTag.DATA_SAVER, sd480.consumptionTag)

        val sd360 = realFormats[2]
        assertEquals("360p", sd360.resolutionLabel)
        assertEquals("18/best", sd360.formatSelector)
        assertEquals(8_000_000L, sd360.estimatedBytes)
    }

    @Test
    fun `handles null json fields without outputting literal null string`() {
        val json = """
            {
              "title": null,
              "description": null,
              "uploader": null,
              "channel": null,
              "extractor_key": null,
              "duration": null,
              "upload_date": null,
              "formats": []
            }
        """.trimIndent()

        val meta = MetadataParser.parseJson(userYouTubeLink, json)
        assertEquals("Vídeo sem título", meta.title)
        assertEquals("", meta.description)
        assertEquals("Desconhecido", meta.author)
        assertEquals("Web", meta.sourceSite)
        assertEquals("", meta.uploadDate)
        assertEquals(3, meta.formatOptions.size) // 3 presets always included
    }

    @Test
    fun `detects playlist and drm flags`() {
        val drmJson = """{"title":"Filme","is_drm":true,"formats":[]}"""
        assertTrue(MetadataParser.parseJson(userYouTubeLink, drmJson).isDrmProtected)

        val playlistJson = """
            {
              "_type": "playlist",
              "title": "Minha Playlist",
              "entries": [
                {"id": "PGJCIcdGavk", "title": "Item 1", "duration": 100},
                {"id": "abcdef12345", "title": "Item 2", "duration": 200}
              ]
            }
        """.trimIndent()
        val pl = MetadataParser.parseJson("https://youtube.com/playlist?list=PL1", playlistJson)
        assertTrue(pl.isPlaylist)
        assertEquals(2, pl.playlistEntries.size)
        assertEquals("https://www.youtube.com/watch?v=PGJCIcdGavk", pl.playlistEntries[0].url)
    }

    @Test
    fun `classifies errors into clear Portuguese messages`() {
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "Video has DRM").contains("DRM"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "Private video. Sign in").contains("privado"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "Unable to resolve host").contains("conexão"))
        assertTrue(MetadataParser.classifyError("https://t.me/canal/123", "Unsupported URL").contains("Telegram"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "Sign in to confirm you're not a bot").contains("Cookies"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "Join this channel to get access to members-only content").contains("membros"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "Sign in to confirm your age").contains("idade"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "Video unavailable in your country").contains("país"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "HTTP Error 429: Too Many Requests").contains("requisições"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "HTTP Error 403: Forbidden").contains("403"))
        assertTrue(MetadataParser.classifyError(userYouTubeLink, "SSL: CERTIFICATE_VERIFY_FAILED").contains("SSL"))
    }
}
