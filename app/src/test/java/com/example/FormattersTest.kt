package com.example

import com.example.domain.util.Formatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormattersTest {

    @Test
    fun `formatDuration handles minutes and hours`() {
        assertEquals("--:--", Formatters.formatDuration(0L))
        assertEquals("03:45", Formatters.formatDuration(225L))
        assertEquals("1:05:10", Formatters.formatDuration(3910L))
    }

    @Test
    fun `formatBytes formats KB MB and GB`() {
        assertEquals("Desconhecido", Formatters.formatBytes(0L))
        assertEquals("512 KB", Formatters.formatBytes(512L * 1024L))
        assertEquals("10,0 MB", Formatters.formatBytes(10L * 1024L * 1024L))
        assertEquals("1,50 GB", Formatters.formatBytes((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun `formatUploadDate converts ISO basic date`() {
        assertEquals("19/12/2026", Formatters.formatUploadDate("20261219"))
        assertEquals("invalido", Formatters.formatUploadDate("invalido"))
    }

    @Test
    fun `formatCount formats large counts`() {
        assertNull(Formatters.formatCount(null))
        assertEquals("850", Formatters.formatCount(850L))
        assertEquals("12,5 mil", Formatters.formatCount(12_500L))
        assertEquals("2,4 mi", Formatters.formatCount(2_400_000L))
    }

    @Test
    fun `formatEta returns Portuguese remaining text`() {
        assertEquals("", Formatters.formatEta(-1L))
        assertEquals("45s restantes", Formatters.formatEta(45L))
        assertEquals("2m 5s", Formatters.formatEta(125L))
    }
}
