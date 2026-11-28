package com.personal.autofilemover.engine

import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.model.TransferRule
import java.io.File
import java.nio.file.Files

class RetentionCleaner(
    private val ledger: TransferLedger,
    private val logRepository: ActivityLogRepository? = null,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val ioLock: Any = Any(),
    private val onFileDeleted: (deletedFile: File) -> Unit = {}
) {
    fun cleanExpiredFiles(rules: List<TransferRule>): Int = synchronized(ioLock) {
        val now = nowProvider()
        if (ledger.isCorrupted) {
            logRepository?.append(
                LogType.ERROR,
                "Auto-delete paused: transfer ledger is corrupted.",
                now
            )
            return 0
        }

        var deletedCount = 0

        for (rule in rules) {
            if (!rule.enabled) continue
            val retentionMillis = rule.retentionMillis() ?: continue
            val destDir = File(rule.destinationDir)
            if (!destDir.exists() || !destDir.isDirectory || Files.isSymbolicLink(destDir.toPath())) {
                continue
            }

            val files = destDir.listFiles() ?: continue
            for (file in files) {
                if (Files.isSymbolicLink(file.toPath())) continue
                if (!file.isFile) continue
                if (FileMatcher.isTemporaryOrHidden(file.name)) continue

                // Only auto-delete files explicitly tracked in TransferLedger
                val arrivalTime = ledger.getArrivalTime(file.absolutePath) ?: continue
                if (now - arrivalTime >= retentionMillis) {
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
