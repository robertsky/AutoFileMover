package com.personal.autofilemover

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.MediaScannerConnection
import android.os.Environment
import com.personal.autofilemover.backup.RuleBackupAgent
import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.KeyStoreAeadStorageCodec
import com.personal.autofilemover.data.KeyStoreHmacIntegrity
import com.personal.autofilemover.data.RuleRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.engine.FileTransferEngine
import com.personal.autofilemover.engine.RetentionCleaner
import com.personal.autofilemover.model.TransferRule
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
    lateinit var allowedRoots: List<String>
        private set
    lateinit var forbiddenPaths: List<String>
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()

        allowedRoots = resolveAllowedRoots()
        forbiddenPaths = buildList {
            runCatching { filesDir.canonicalPath }.getOrNull()?.let { add(it) }
            applicationInfo?.dataDir?.let { dataDir ->
                runCatching { File(dataDir).canonicalPath }.getOrNull()?.let { add(it) }
            }
        }.distinct()

        val localAeadCodec = KeyStoreAeadStorageCodec()
        val configIntegrityMac = KeyStoreHmacIntegrity()

        ruleRepository = RuleRepository(
            storageFile = File(filesDir, "config.json"),
            allowedRoots = allowedRoots,
            forbiddenPaths = forbiddenPaths,
            integrityMac = configIntegrityMac,
            requireIntegrityMac = configIntegrityMac.hasExistingKey()
        )
        transferLedger = TransferLedger(
            storageFile = File(filesDir, "transfer_ledger.json"),
            codec = localAeadCodec
        )
        activityLogRepository = ActivityLogRepository(
            storageFile = File(filesDir, "activity_log.json"),
            codec = localAeadCodec
        )
        localAeadCodec.sealLegacyMigration()

        val sharedFileLock = Any()

        transferEngine = FileTransferEngine(
            ledger = transferLedger,
            logRepository = activityLogRepository,
            ioLock = sharedFileLock,
            allowedRoots = allowedRoots,
            forbiddenPaths = forbiddenPaths,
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
            allowedRoots = allowedRoots,
            forbiddenPaths = forbiddenPaths,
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

        fun resolveAllowedRoots(): List<String> {
            val primary = runCatching { Environment.getExternalStorageDirectory().canonicalPath }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
            return buildList {
                if (primary != null) add(primary) else addAll(TransferRule.DEFAULT_ALLOWED_ROOTS)
                add("/storage")
            }.distinct()
        }
    }
}
