package com.personal.autofilemover.engine

import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.model.TransferRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileTransferEngineTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun transferFile_movesMatchingFileAndRecordsLedger() {
        val srcDir = tempFolder.newFolder("source")
        val dstDir = tempFolder.newFolder("dest")
        val ledgerFile = File(tempFolder.root, "ledger.json")
        val logFile = File(tempFolder.root, "log.json")

        val ledger = TransferLedger(ledgerFile)
        val logs = ActivityLogRepository(logFile)
        val fixedNow = 1_700_000_000_000L
        val engine = FileTransferEngine(ledger, logs, nowProvider = { fixedNow })

        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            transferExistingFiles = true
        )

        val pdf = File(srcDir, "invoice.pdf").apply { writeText("hello pdf") }
        val txt = File(srcDir, "ignore.txt").apply { writeText("ignore me") }

        val movedCount = engine.scanAndTransferRule(rule)

        assertEquals(1, movedCount)
        assertFalse(pdf.exists())
        assertTrue(txt.exists())
        val movedFile = File(dstDir, "invoice.pdf")
        assertTrue(movedFile.exists())
        assertEquals("hello pdf", movedFile.readText())
        assertEquals(fixedNow, ledger.getArrivalTime(movedFile.absolutePath))
    }

    @Test
    fun transferFile_renamesOnCollisionInsteadOfOverwriting() {
        val srcDir = tempFolder.newFolder("source2")
        val dstDir = tempFolder.newFolder("dest2")
        val ledger = TransferLedger(File(tempFolder.root, "ledger2.json"))
        val engine = FileTransferEngine(ledger)

        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("jpg")
        )

        File(dstDir, "pic.jpg").writeText("existing")
        val incoming = File(srcDir, "pic.jpg").apply { writeText("new image") }

        val result = engine.transferFile(incoming, rule)
        assertTrue(result is TransferResult.Moved)
        val moved = (result as TransferResult.Moved).destination
        assertEquals("pic (1).jpg", moved.name)
        assertEquals("existing", File(dstDir, "pic.jpg").readText())
        assertEquals("new image", moved.readText())
    }

    @Test
    fun scanAndTransferRule_respectsTransferExistingFilesOptionAndForceFlag() {
        val srcDir = tempFolder.newFolder("source3")
        val dstDir = tempFolder.newFolder("dest3")
        val ledger = TransferLedger(File(tempFolder.root, "ledger3.json"))
        val engine = FileTransferEngine(ledger)

        val ruleCreatedAt = 1_700_000_000_000L
        val oldPdf = File(srcDir, "old.pdf").apply {
            writeText("old")
            setLastModified(ruleCreatedAt - 60_000L)
        }
        val newPdf = File(srcDir, "new.pdf").apply {
            writeText("new")
            setLastModified(ruleCreatedAt + 60_000L)
        }

        val newOnlyRule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf"),
            transferExistingFiles = false,
            createdAtMillis = ruleCreatedAt
        )

        // Automatic scan with transferExistingFiles = false moves only files created after rule creation
        assertEquals(1, engine.scanAndTransferRule(newOnlyRule))
        assertTrue(oldPdf.exists())
        assertFalse(newPdf.exists())
        assertTrue(File(dstDir, "new.pdf").exists())

        // Explicit forceIncludeExisting = true moves pre-existing files as well
        assertEquals(1, engine.scanAndTransferRule(newOnlyRule, forceIncludeExisting = true))
        assertFalse(oldPdf.exists())
        assertTrue(File(dstDir, "old.pdf").exists())
    }

    @Test
    fun transferFile_rejectsFileOutsideRuleSourceDir() {
        val srcDir = tempFolder.newFolder("source4")
        val otherDir = tempFolder.newFolder("other4")
        val dstDir = tempFolder.newFolder("dest4")
        val ledger = TransferLedger(File(tempFolder.root, "ledger4.json"))
        val engine = FileTransferEngine(ledger)

        val rule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = dstDir.absolutePath,
            extensions = listOf("pdf")
        )
        val outsideFile = File(otherDir, "secret.pdf").apply { writeText("secret") }

        val result = engine.transferFile(outsideFile, rule)
        assertTrue(result is TransferResult.Skipped)
        assertTrue(outsideFile.exists())
        assertFalse(File(dstDir, "secret.pdf").exists())
    }

    @Test
    fun transferFile_enforcesRuntimeAllowedRoots() {
        val allowedRoot = tempFolder.newFolder("allowed_storage")
        val srcDir = File(allowedRoot, "Download").apply { mkdirs() }
        val outsideDst = tempFolder.newFolder("outside_dest")
        val ledger = TransferLedger(File(tempFolder.root, "ledger5.json"))
        val engine = FileTransferEngine(
            ledger = ledger,
            allowedRoots = listOf(allowedRoot.absolutePath)
        )

        val unsafeRule = TransferRule(
            sourceDir = srcDir.absolutePath,
            destinationDir = outsideDst.absolutePath,
            extensions = listOf("pdf")
        )
        val pdf = File(srcDir, "invoice.pdf").apply { writeText("data") }

        val result = engine.transferFile(pdf, unsafeRule)
        assertTrue(result is TransferResult.Failed)
        assertTrue(pdf.exists())
        assertFalse(File(outsideDst, "invoice.pdf").exists())
    }
}
