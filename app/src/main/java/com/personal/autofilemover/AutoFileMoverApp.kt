package com.personal.autofilemover

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.MediaScannerConnection
import com.personal.autofilemover.backup.RuleBackupAgent
import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.RuleRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.engine.FileTransferEngine
import com.personal.autofilemover.engine.RetentionCleaner
import java.io.File

class AutoFileMoverApp : Application() {
    lateinit var ruleRepository: RuleRepository
        private set
    lateinit var transferLedger: TransferLedger
        private set
    lateinit var activityLogRepository: ActivityLogRepository
        private set
    lateinit var transferEngine: FileTransferEngine
        private set
    lateinit var retentionCleaner: RetentionCleaner
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        ruleRepository = RuleRepository(
            storageFile = File(filesDir, "config.json"),
            forbiddenPaths = listOf(filesDir.canonicalPath)
        )
        transferLedger = TransferLedger(File(filesDir, "transfer_ledger.json"))
        activityLogRepository = ActivityLogRepository(File(filesDir, "activity_log.json"))

        val sharedFileLock = Any()

        transferEngine = FileTransferEngine(
            ledger = transferLedger,
            logRepository = activityLogRepository,
            ioLock = sharedFileLock,
            onFileMoved = { source, destination ->
                MediaScannerConnection.scanFile(
                    this,
                    arrayOf(source.absolutePath, destination.absolutePath),
                    null,
                    null
                )
            }
        )

        retentionCleaner = RetentionCleaner(
            ledger = transferLedger,
            logRepository = activityLogRepository,
            ioLock = sharedFileLock,
            onFileDeleted = { deletedFile ->
                MediaScannerConnection.scanFile(
                    this,
                    arrayOf(deletedFile.absolutePath),
                    null,
                    null
                )
            }
        )
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Folder Monitoring",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps automatic file monitoring active in the background"
            setShowBadge(false)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    fun isRestorePending(): Boolean {
        return File(filesDir, RuleBackupAgent.RESTORE_PENDING_FLAG).exists()
    }

    fun clearRestorePending() {
        runCatching {
            File(filesDir, RuleBackupAgent.RESTORE_PENDING_FLAG).delete()
        }
    }

    companion object {
        const val CHANNEL_ID = "file_watcher_channel"
    }
}
