package com.personal.autofilemover.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.os.ParcelFileDescriptor
import com.personal.autofilemover.AutoFileMoverApp
import com.personal.autofilemover.data.KeyStoreHmacIntegrity
import com.personal.autofilemover.data.RuleRepository
import java.io.File

/**
 * Handles post-restore hardening when config.json is restored via Android Auto Backup
 * or device-to-device transfer: disables monitoring and all restored rules, and records
 * a local-only flag so the UI prompts the user to review and verify directories.
 */
class RuleBackupAgent : BackupAgent() {
    override fun onBackup(
        oldState: ParcelFileDescriptor?,
        data: BackupDataOutput?,
        newState: ParcelFileDescriptor?
    ) {
        // Full-backup XML rules handle config.json; key-value backup is unused.
    }

    override fun onRestore(
        data: BackupDataInput?,
        appVersionCode: Int,
        newState: ParcelFileDescriptor?
    ) {
        // Full-backup XML rules handle config.json; key-value restore is unused.
    }

    override fun onRestoreFinished() {
        super.onRestoreFinished()
        val configFile = File(filesDir, "config.json")
        if (configFile.exists()) {
            val forbidden = buildList {
                runCatching { filesDir.canonicalPath }.getOrNull()?.let { add(it) }
                applicationInfo?.dataDir?.let { dataDir ->
                    runCatching { File(dataDir).canonicalPath }.getOrNull()?.let { add(it) }
                }
            }.distinct()
            val repo = RuleRepository(
                storageFile = configFile,
                allowedRoots = AutoFileMoverApp.resolveAllowedRoots(),
                forbiddenPaths = forbidden,
                integrityMac = KeyStoreHmacIntegrity(),
                requireIntegrityMac = false
            )
            val disabled = repo.disableAllForRestore()
            if (disabled.rules.isNotEmpty()) {
                runCatching {
                    File(filesDir, RESTORE_PENDING_FLAG).writeText("1", Charsets.UTF_8)
                }
            }
        }
    }

    companion object {
        const val RESTORE_PENDING_FLAG = "restore_pending.flag"
    }
}
