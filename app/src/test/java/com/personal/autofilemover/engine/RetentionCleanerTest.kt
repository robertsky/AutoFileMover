package com.personal.autofilemover.engine

import com.personal.autofilemover.data.KeyStoreAeadStorageCodec
import com.personal.autofilemover.data.StorageCodec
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
import java.io.IOException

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
        ledger.recordTransfer(expiredPdf.absolutePath, baseTime, ruleId = rule.id)

        val freshPdf = File(dstDir, "fresh.pdf").apply { writeText("fresh") }
        ledger.recordTransfer(freshPdf.absolutePath, baseTime + oneHour, ruleId = rule.id)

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
        ledger.recordTransfer(pdf.absolutePath, 1_000L, ruleId = rule.id)

        assertEquals(0, cleaner.cleanExpiredFiles(listOf(rule)))
        assertTrue(pdf.exists())
    }

    @Test
    fun cleanExpiredFiles_doesNotDeleteUntrackedMatchingFiles() {
        val srcDir = tempFolder.newFolder("src3")
        val dstDir = tempFolder.newFolder("dst3")
        val ledger = TransferLedger(File(tempFolder.root, "ledger3.json"))
        val baseTime = 2_000_000_000_000L
        val oneHour = 3_600_000L
        val cleaner = RetentionCleaner(ledger, nowProvider = { baseTime + 24 * oneHour })

        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            autoDeleteEnabled = true,
            retentionValue = 1,
            retentionUnit = RetentionUnit.HOURS
        )

        val preExistingPdf = File(dstDir, "important_existing.pdf").apply {
            writeText("do not delete")
            setLastModified(baseTime - 48 * oneHour)
        }

        assertEquals(0, cleaner.cleanExpiredFiles(listOf(rule)))
        assertTrue(preExistingPdf.exists())
    }

    @Test
    fun cleanExpiredFiles_pausesWhenLedgerIsCorrupted() {
        val srcDir = tempFolder.newFolder("src4")
        val dstDir = tempFolder.newFolder("dst4")
        val ledgerFile = File(tempFolder.root, "corrupt_ledger.json").apply {
            writeText("{not valid json")
        }
        val ledger = TransferLedger(ledgerFile)
        assertTrue(ledger.isCorrupted)
        assertTrue(File(tempFolder.root, "corrupt_ledger.json.corrupt").exists())

        val cleaner = RetentionCleaner(ledger, nowProvider = { 9_000_000_000_000L })
        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("*"),
            autoDeleteEnabled = true,
            retentionValue = 1,
            retentionUnit = RetentionUnit.MINUTES
        )
        val pdf = File(dstDir, "stay.pdf").apply {
            writeText("stay")
            setLastModified(1_000L)
        }

        assertEquals(0, cleaner.cleanExpiredFiles(listOf(rule)))
        assertTrue(pdf.exists())

        // Recording a transfer while corrupted must NOT overwrite the corrupted ledger file
        ledger.recordTransfer(pdf.absolutePath, 2_000L)
        assertEquals("{not valid json", ledgerFile.readText())
    }

    @Test
    fun cleanExpiredFiles_skipsFileModifiedOrReplacedAfterTransfer() {
        val srcDir = tempFolder.newFolder("src5")
        val dstDir = tempFolder.newFolder("dst5")
        val ledger = TransferLedger(File(tempFolder.root, "ledger5.json"))
        val baseTime = 2_000_000_000_000L
        val oneHour = 3_600_000L
        val cleaner = RetentionCleaner(ledger, nowProvider = { baseTime + 5 * oneHour })

        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            autoDeleteEnabled = true,
            retentionValue = 1,
            retentionUnit = RetentionUnit.HOURS
        )

        val pdf = File(dstDir, "report.pdf").apply { writeText("original content") }
        ledger.recordTransfer(pdf.absolutePath, baseTime, ruleId = rule.id)

        // Simulate user or another app replacing the file with different content
        pdf.writeText("replaced with much longer important content")

        assertEquals(0, cleaner.cleanExpiredFiles(listOf(rule)))
        assertTrue(pdf.exists())
        assertFalse(ledger.contains(pdf.absolutePath))
    }

    @Test
    fun cleanExpiredFiles_skipsLegacyLedgerEntryMissingSizeAndModTimeMetadata() {
        val srcDir = tempFolder.newFolder("src6")
        val dstDir = tempFolder.newFolder("dst6")
        val pdf = File(dstDir, "legacy.pdf").apply { writeText("important") }
        val baseTime = 2_000_000_000_000L
        val oneHour = 3_600_000L

        val ledgerFile = File(tempFolder.root, "legacy_ledger.json").apply {
            val escapedPath = pdf.canonicalPath.replace("\\", "\\\\")
            writeText("""{"$escapedPath": $baseTime}""")
        }
        val ledger = TransferLedger(ledgerFile)
        val cleaner = RetentionCleaner(ledger, nowProvider = { baseTime + 5 * oneHour })
        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            autoDeleteEnabled = true,
            retentionValue = 1,
            retentionUnit = RetentionUnit.HOURS
        )

        assertEquals(0, cleaner.cleanExpiredFiles(listOf(rule)))
        assertTrue(pdf.exists())
        assertFalse(ledger.contains(pdf.absolutePath))
    }

    @Test
    fun keyStoreAeadStorageCodec_rejectsPlaintextWhenKeyAlreadyExists() {
        val sealedCodec = KeyStoreAeadStorageCodec(
            allowLegacyPlaintextMigration = true,
            keyExistsProvider = { true }
        )
        var threw = false
        try {
            sealedCodec.decode("""{"/storage/emulated/0/Documents/a.pdf": 1000}""".toByteArray(Charsets.UTF_8))
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun transferLedger_reencodesLegacyPlaintextOnLoadAndPausesOnTamperedPlaintextOnceSealed() {
        val dstDir = tempFolder.newFolder("dst7")
        val pdf = File(dstDir, "doc.pdf").apply { writeText("content") }
        val escapedPath = pdf.canonicalPath.replace("\\", "\\\\")
        val legacyJson = """{"$escapedPath": {"arrivalTimeMillis": 1000, "sizeBytes": ${pdf.length()}, "lastModifiedMillis": ${pdf.lastModified()}}}"""

        val ledgerFile = File(tempFolder.root, "migrating_ledger.json").apply {
            writeText(legacyJson)
        }

        // Stub codec with "ENC:" envelope that allows one-time legacy migration until sealed
        var sealed = false
        val stubCodec = object : StorageCodec {
            override fun encode(plaintext: String): ByteArray = "ENC:$plaintext".toByteArray(Charsets.UTF_8)
            override fun needsReencode(bytes: ByteArray): Boolean = !bytes.toString(Charsets.UTF_8).startsWith("ENC:")
            override fun decode(bytes: ByteArray): String {
                val text = bytes.toString(Charsets.UTF_8)
                if (text.startsWith("ENC:")) return text.removePrefix("ENC:")
                if (!sealed && text.trimStart().startsWith("{")) return text
                throw IOException("Plaintext rejected after migration")
            }
        }

        // First load migrates legacy plaintext and immediately re-encodes on disk
        val migratedLedger = TransferLedger(ledgerFile, codec = stubCodec)
        assertFalse(migratedLedger.isCorrupted)
        assertTrue(ledgerFile.readText().startsWith("ENC:"))

        // Once sealed, injecting plaintext JSON must fail closed and mark ledger corrupted
        sealed = true
        ledgerFile.writeText(legacyJson)
        val tamperedLedger = TransferLedger(ledgerFile, codec = stubCodec)
        assertTrue(tamperedLedger.isCorrupted)
    }

    @Test
    fun cleanExpiredFiles_doesNotDeleteFilesMovedByDifferentRuleSharingDestination() {
        val srcA = tempFolder.newFolder("srcA")
        val srcB = tempFolder.newFolder("srcB")
        val sharedDst = tempFolder.newFolder("sharedDst")
        val ledger = TransferLedger(File(tempFolder.root, "shared_ledger.json"))
        val baseTime = 2_000_000_000_000L
        val oneHour = 3_600_000L
        val cleaner = RetentionCleaner(ledger, nowProvider = { baseTime + 2 * oneHour })

        val ruleKeepPdfs = TransferRule(
            id = "rule-keep-pdf",
            sourceDir = srcA.absolutePath,
            destinationDir = sharedDst.absolutePath,
            extensions = listOf("pdf"),
            autoDeleteEnabled = false
        )
        val ruleExpireAll = TransferRule(
            id = "rule-expire-all",
            sourceDir = srcB.absolutePath,
            destinationDir = sharedDst.absolutePath,
            extensions = listOf("*"),
            autoDeleteEnabled = true,
            retentionValue = 1,
            retentionUnit = RetentionUnit.HOURS
        )

        val pdfFromRuleA = File(sharedDst, "invoice.pdf").apply { writeText("keep me") }
        val jpgFromRuleB = File(sharedDst, "temp.jpg").apply { writeText("delete me") }
        ledger.recordTransfer(pdfFromRuleA.absolutePath, baseTime, ruleId = ruleKeepPdfs.id)
        ledger.recordTransfer(jpgFromRuleB.absolutePath, baseTime, ruleId = ruleExpireAll.id)

        val deleted = cleaner.cleanExpiredFiles(listOf(ruleKeepPdfs, ruleExpireAll))
        assertEquals(1, deleted)
        assertTrue(pdfFromRuleA.exists())
        assertTrue(ledger.contains(pdfFromRuleA.absolutePath))
        assertFalse(jpgFromRuleB.exists())
        assertFalse(ledger.contains(jpgFromRuleB.absolutePath))
    }

    @Test
    fun cleanExpiredFiles_skipsFileReplacedWithSameSizeAndPreservedMtime() {
        val srcDir = tempFolder.newFolder("src8")
        val dstDir = tempFolder.newFolder("dst8")
        val ledger = TransferLedger(File(tempFolder.root, "sha_ledger.json"))
        val baseTime = 2_000_000_000_000L
        val oneHour = 3_600_000L
        val cleaner = RetentionCleaner(ledger, nowProvider = { baseTime + 5 * oneHour })

        val rule = TransferRule(
            id = "rule-sha",
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            autoDeleteEnabled = true,
            retentionValue = 1,
            retentionUnit = RetentionUnit.HOURS
        )

        val pdf = File(dstDir, "same_size.pdf").apply { writeText("AAAA1111") }
        val originalMtime = pdf.lastModified()
        ledger.recordTransfer(pdf.absolutePath, baseTime, ruleId = rule.id)

        // Replace with identical length and forged/preserved mtime, but different content
        pdf.writeText("BBBB2222")
        assertTrue(pdf.setLastModified(originalMtime))
        assertEquals(8L, pdf.length())

        assertEquals(0, cleaner.cleanExpiredFiles(listOf(rule)))
        assertTrue(pdf.exists())
        assertFalse(ledger.contains(pdf.absolutePath))
    }

    @Test
    fun cleanExpiredFiles_skipsEntryMissingRuleIdOrSha256() {
        val srcDir = tempFolder.newFolder("src9")
        val dstDir = tempFolder.newFolder("dst9")
        val ledger = TransferLedger(File(tempFolder.root, "unscoped_ledger.json"))
        val baseTime = 2_000_000_000_000L
        val oneHour = 3_600_000L
        val cleaner = RetentionCleaner(ledger, nowProvider = { baseTime + 5 * oneHour })

        val rule = TransferRule(
            id = "rule-scoped",
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            autoDeleteEnabled = true,
            retentionValue = 1,
            retentionUnit = RetentionUnit.HOURS
        )

        val pdf = File(dstDir, "unscoped.pdf").apply { writeText("legacy entry") }
        // Omit ruleId to simulate pre-D20 ledger entry
        ledger.recordTransfer(pdf.absolutePath, baseTime, ruleId = null)

        assertEquals(0, cleaner.cleanExpiredFiles(listOf(rule)))
        assertTrue(pdf.exists())
        assertFalse(ledger.contains(pdf.absolutePath))
    }
}
