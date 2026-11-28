package com.personal.autofilemover.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileMatcherTest {
    @Test
    fun parseExtensions_normalizesSeparatorsDotsAndCase() {
        val parsed = FileMatcher.parseExtensions(" .PDF, jpg ; PNG  .pdf ")
        assertEquals(listOf("pdf", "jpg", "png"), parsed)
    }

    @Test
    fun matches_handlesCaseInsensitivityAndWildcard() {
        assertTrue(FileMatcher.matches("Receipt.PDF", listOf("pdf", "jpg")))
        assertTrue(FileMatcher.matches("photo.jpg", listOf("pdf", "jpg")))
        assertFalse(FileMatcher.matches("notes.txt", listOf("pdf", "jpg")))
        assertTrue(FileMatcher.matches("notes.txt", listOf("*")))
    }

    @Test
    fun matches_ignoresHiddenAndTemporaryFiles() {
        assertFalse(FileMatcher.matches(".pending-1234-photo.jpg", listOf("jpg", "*")))
        assertFalse(FileMatcher.matches("download.pdf.crdownload", listOf("pdf", "*")))
        assertFalse(FileMatcher.matches("file.tmp", listOf("tmp", "*")))
        assertFalse(FileMatcher.matches("archive.part", listOf("*")))
    }
}
