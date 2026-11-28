package com.personal.autofilemover.engine

import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.model.RetentionUnit
import com.personal.autofilemover.model.TransferRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RetentionCleanerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun cleanExpiredFiles_deletesOnlyExpiredMatchingOrTrackedFiles() {
        val srcDir = tempFolder.newFolder("src")
        val dstDir = tempFolder.newFolder("dst")
        val ledger = TransferLedger(File(tempFolder.root, "ledger.json"))

        val baseTime = 2_000_000_000_000L
        val oneHour = 3_600_000L
        var currentTime = baseTime

        val cleaner = RetentionCleaner(ledger, nowProvider = { currentTime })

        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            autoDeleteEnabled = true,
            retentionValue = 2,
            retentionUnit = RetentionUnit.HOURS
        )

        val expiredPdf = File(dstDir, "old.pdf").apply { writeText("old") }
        ledger.recordTransfer(expiredPdf.absolutePath, baseTime)

        val freshPdf = File(dstDir, "fresh.pdf").apply { writeText("fresh") }
        ledger.recordTransfer(freshPdf.absolutePath, baseTime + oneHour)

        val unrelatedTxt = File(dstDir, "keep.txt").apply {
            writeText("unrelated")
            setLastModified(baseTime - 10 * oneHour)
        }

        // Advance clock by 2 hours from baseTime: old.pdf is expired, fresh.pdf is only 1h old
        currentTime = baseTime + 2 * oneHour

        val deleted = cleaner.cleanExpiredFiles(listOf(rule))
        assertEquals(1, deleted)
        assertFalse(expiredPdf.exists())
        assertTrue(freshPdf.exists())
        assertTrue(unrelatedTxt.exists())
        assertFalse(ledger.contains(expiredPdf.absolutePath))
    }

    @Test
    fun cleanExpiredFiles_doesNothingWhenAutoDeleteDisabled() {
        val srcDir = tempFolder.newFolder("src2")
        val dstDir = tempFolder.newFolder("dst2")
        val ledger = TransferLedger(File(tempFolder.root, "ledger2.json"))
        val cleaner = RetentionCleaner(ledger, nowProvider = { 9_000_000_000_000L })

        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            autoDeleteEnabled = false,
            retentionValue = 1,
            retentionUnit = RetentionUnit.MINUTES
        )

        val pdf = File(dstDir, "stay.pdf").apply { writeText("stay") }
        ledger.recordTransfer(pdf.absolutePath, 1_000L)

        assertEquals(0, cleaner.cleanExpiredFiles(listOf(rule)))
        assertTrue(pdf.exists())
    }
}
