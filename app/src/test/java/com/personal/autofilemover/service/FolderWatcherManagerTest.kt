package com.personal.autofilemover.service

import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.engine.FileTransferEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FolderWatcherManagerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun isWatchDirectoryAllowed_enforcesAllowedRootsAndForbiddenPaths() {
        val allowedRoot = tempFolder.newFolder("external")
        val validSubdir = File(allowedRoot, "Download").apply { mkdirs() }
        val forbiddenDir = File(allowedRoot, "app_private").apply { mkdirs() }
        val outsideDir = tempFolder.newFolder("outside")

        val ledger = TransferLedger(File(tempFolder.root, "ledger.json"))
        val logs = ActivityLogRepository(File(tempFolder.root, "log.json"))
        val engine = FileTransferEngine(ledger, logs)
        val manager = FolderWatcherManager(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            transferEngine = engine,
            logRepository = logs,
            allowedRoots = listOf(allowedRoot.absolutePath),
            forbiddenPaths = listOf(forbiddenDir.absolutePath)
        )

        assertTrue(manager.isWatchDirectoryAllowed(validSubdir.absolutePath))
        assertFalse(manager.isWatchDirectoryAllowed(allowedRoot.absolutePath))
        assertFalse(manager.isWatchDirectoryAllowed(forbiddenDir.absolutePath))
        assertFalse(manager.isWatchDirectoryAllowed(outsideDir.absolutePath))
    }
}
