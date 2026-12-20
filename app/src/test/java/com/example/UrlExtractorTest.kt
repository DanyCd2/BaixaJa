package com.example

import com.example.domain.model.SupportedPlatform
import com.example.domain.util.UrlExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlExtractorTest {

    private val userYouTubeLink = "https://youtu.be/PGJCIcdGavk"

    @Test
    fun `extracts user youtube short link correctly`() {
        val result = UrlExtractor.extractFromText(userYouTubeLink)
        assertEquals(1, result.links.size)
        assertEquals(0, result.ignoredLinesCount)
        val link = result.links.first()
        assertEquals(userYouTubeLink, link.normalizedUrl)
        assertEquals(SupportedPlatform.YOUTUBE, link.platform)
        assertFalse(link.isPlaylistHint)
    }

    @Test
    fun `extracts youtube link embedded in shared text with punctuation`() {
        val shared = "Veja esse vídeo incrível: $userYouTubeLink!"
        val result = UrlExtractor.extractFromText(shared)
        assertEquals(1, result.links.size)
        assertEquals(userYouTubeLink, result.links.first().normalizedUrl)
        assertEquals(SupportedPlatform.YOUTUBE, result.links.first().platform)
    }

    @Test
    fun `extracts multiple links across platforms and counts ignored lines`() {
        val input = """
            $userYouTubeLink
            linha sem link aqui
            https://www.instagram.com/reel/Cx12345/
            https://vm.tiktok.com/ZMabcde/
            https://t.me/canalteste/123
            https://x.com/usuario/status/999999
            https://www.reddit.com/r/androiddev/comments/xyz/
            https://vimeo.com/123456789
            https://www.facebook.com/watch/?v=55555
            https://www.youtube.com/playlist?list=PL12345
        """.trimIndent()

        val result = UrlExtractor.extractFromText(input)
        assertEquals(9, result.links.size)
        assertEquals(1, result.ignoredLinesCount)

        val telegram = result.links.first { it.platform == SupportedPlatform.TELEGRAM }
        assertTrue(telegram.isTelegramPublic)

        val playlist = result.links.first { it.isPlaylistHint }
        assertEquals(SupportedPlatform.YOUTUBE, playlist.platform)
    }

    @Test
    fun `deduplicates repeated urls`() {
        val input = "$userYouTubeLink\n$userYouTubeLink\n"
        val result = UrlExtractor.extractFromText(input)
        assertEquals(1, result.links.size)
    }

    @Test
    fun `rejects invalid non-http text`() {
        val result = UrlExtractor.extractFromText("apenas texto sem url\nftp://servidor/arquivo")
        assertTrue(result.links.isEmpty())
        assertEquals(2, result.ignoredLinesCount)
    }
}
