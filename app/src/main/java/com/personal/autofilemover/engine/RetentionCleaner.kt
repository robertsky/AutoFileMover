package com.personal.autofilemover.engine

import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.model.TransferRule
import java.io.File

class RetentionCleaner(
    private val ledger: TransferLedger,
    private val logRepository: ActivityLogRepository? = null,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val onFileDeleted: (deletedFile: File) -> Unit = {}
) {
    private val lock = Any()

    fun cleanExpiredFiles(rules: List<TransferRule>): Int = synchronized(lock) {
        var deletedCount = 0
        val now = nowProvider()

        for (rule in rules) {
            if (!rule.enabled) continue
            val retentionMillis = rule.retentionMillis() ?: continue
            val destDir = File(rule.destinationDir)
            if (!destDir.exists() || !destDir.isDirectory) continue

            val files = destDir.listFiles() ?: continue
            for (file in files) {
                if (!file.isFile) continue
                if (FileMatcher.isTemporaryOrHidden(file.name)) continue

                val trackedInLedger = ledger.contains(file.absolutePath)
                if (!trackedInLedger && !FileMatcher.matches(file.name, rule.extensions)) {
                    continue
                }

                val referenceTime = ledger.getArrivalTime(file.absolutePath) ?: file.lastModified()
                if (now - referenceTime >= retentionMillis) {
                    if (file.delete()) {
                        ledger.remove(file.absolutePath)
                        deletedCount++
                        logRepository?.append(
                            LogType.DELETED,
                            "Auto-deleted ${file.name} from ${destDir.name}",
                            now
                        )
                        onFileDeleted(file)
                    } else {
                        logRepository?.append(
                            LogType.ERROR,
                            "Failed to auto-delete ${file.name} from ${destDir.name}",
                            now
                        )
                    }
                }
            }
        }

        ledger.pruneMissingFiles()
        deletedCount
    }
}
