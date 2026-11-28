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
    private val allowedRoots: List<String> = emptyList(),
    private val forbiddenPaths: List<String> = emptyList(),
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
            if (!isPathAllowedAtRuntime(rule.destinationDir)) continue

            val destDir = File(rule.destinationDir)
            if (!destDir.exists() || !destDir.isDirectory || hasUnsafeSymlink(destDir)) {
                continue
            }

            val files = destDir.listFiles() ?: continue
            for (file in files) {
                if (Files.isSymbolicLink(file.toPath())) continue
                if (!file.isFile) continue
                if (FileMatcher.isTemporaryOrHidden(file.name)) continue

                // Only auto-delete files explicitly tracked in TransferLedger
                val entry = ledger.getEntry(file.absolutePath) ?: continue

                // TOCTOU protection: verify the file was not replaced/modified since transfer
                val sizeMismatch = entry.sizeBytes != null && file.length() != entry.sizeBytes
                val modTimeMismatch = entry.lastModifiedMillis != null && file.lastModified() != entry.lastModifiedMillis
                if (sizeMismatch || modTimeMismatch) {
                    ledger.remove(file.absolutePath)
                    logRepository?.append(
                        LogType.INFO,
                        "Skipped auto-delete for modified/replaced file ${file.name} in ${destDir.name}",
                        now
                    )
                    continue
                }

                if (now - entry.arrivalTimeMillis >= retentionMillis) {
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

    private fun isPathAllowedAtRuntime(path: String): Boolean {
        if (allowedRoots.isEmpty() && forbiddenPaths.isEmpty()) return true
        return TransferRule.validateFolderPath(
            rawPath = path,
            label = "Destination folder",
            allowedRoots = allowedRoots,
            forbiddenPaths = forbiddenPaths
        ) == null
    }

    private fun hasUnsafeSymlink(dir: File): Boolean {
        val boundary = if (allowedRoots.isEmpty()) {
            dir.parentFile?.parentFile
        } else {
            val canonicalDir = TransferRule.canonicalizePathOrNull(dir.path) ?: return true
            allowedRoots.firstOrNull { root ->
                val canonicalRoot = TransferRule.canonicalizePathOrNull(root) ?: return@firstOrNull false
                canonicalDir.equals(canonicalRoot, ignoreCase = true) ||
                    canonicalDir.startsWith("$canonicalRoot/", ignoreCase = true)
            }?.let { File(it) }
        }
        return TransferRule.hasSymlinkComponent(dir, boundary)
    }
}
