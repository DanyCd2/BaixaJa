package com.example

import com.example.domain.util.LinkValidator
import com.example.domain.util.ValidationSeverity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkValidatorTest {

    @Test
    fun `validates empty input`() {
        val result = LinkValidator.validate("   ")
        assertEquals(ValidationSeverity.EMPTY, result.severity)
        assertEquals("", result.message)
    }

    @Test
    fun `validates user youtube short link`() {
        val result = LinkValidator.validate("https://youtu.be/PGJCIcdGavk")
        assertEquals(ValidationSeverity.VALID, result.severity)
        assertTrue(result.message.contains("YouTube"))
        assertNull(result.suggestedFixUrl)
    }

    @Test
    fun `detects playlist hint`() {
        val result = LinkValidator.validate("https://www.youtube.com/playlist?list=PL123456")
        assertEquals(ValidationSeverity.VALID, result.severity)
        assertTrue(result.message.contains("Playlist"))
    }

    @Test
    fun `suggests https fix when scheme is missing`() {
        val result = LinkValidator.validate("youtu.be/PGJCIcdGavk")
        assertEquals(ValidationSeverity.MISSING_SCHEME, result.severity)
        assertEquals("https://youtu.be/PGJCIcdGavk", result.suggestedFixUrl)
        assertTrue(result.message.contains("YouTube"))
    }

    @Test
    fun `warns on private telegram link`() {
        val result = LinkValidator.validate("https://t.me/c/123456789/42")
        assertEquals(ValidationSeverity.WARNING, result.severity)
        assertTrue(result.message.contains("Telegram"))
    }

    @Test
    fun `warns on drm prone streaming site`() {
        val result = LinkValidator.validate("https://www.netflix.com/watch/123456")
        assertEquals(ValidationSeverity.WARNING, result.severity)
        assertTrue(result.message.contains("DRM"))
    }

    @Test
    fun `rejects non http schemes and plain text`() {
        assertEquals(ValidationSeverity.INVALID, LinkValidator.validate("ftp://server/file.mp4").severity)
        assertEquals(ValidationSeverity.INVALID, LinkValidator.validate("quero baixar um video").severity)
    }

    @Test
    fun `summarizes multiple valid links`() {
        val multi = "https://youtu.be/PGJCIcdGavk\nhttps://www.instagram.com/reel/Cx123/"
        val result = LinkValidator.validate(multi)
        assertEquals(ValidationSeverity.VALID, result.severity)
        assertTrue(result.message.contains("2 links"))
    }

    @Test
    fun `extracts all savable urls including missing scheme and deduplicates`() {
        val mixed = """
            https://youtu.be/PGJCIcdGavk
            youtu.be/PGJCIcdGavk
            www.instagram.com/reel/Cx123/
            tiktok.com/@user/video/999
            texto qualquer ignorado
        """.trimIndent()
        val urls = LinkValidator.extractAllSavableUrls(mixed)
        assertEquals(
            listOf(
                "https://youtu.be/PGJCIcdGavk",
                "https://www.instagram.com/reel/Cx123/",
                "https://tiktok.com/@user/video/999",
            ),
            urls,
        )
    }
}
