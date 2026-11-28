package com.personal.autofilemover.engine

import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.model.TransferRule
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.BasicFileAttributes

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

                // Require complete metadata for TOCTOU verification; refuse legacy/incomplete entries
                val expectedSize = entry.sizeBytes
                val expectedModTime = entry.lastModifiedMillis
                if (expectedSize == null || expectedModTime == null) {
                    ledger.remove(file.absolutePath)
                    logRepository?.append(
                        LogType.INFO,
                        "Skipped auto-delete for ${file.name} in ${destDir.name} (incomplete ledger metadata)",
                        now
                    )
                    continue
                }

                // TOCTOU protection: verify the file was not replaced/modified since transfer
                val attrs = runCatching {
                    Files.readAttributes(
                        file.toPath(),
                        BasicFileAttributes::class.java,
                        LinkOption.NOFOLLOW_LINKS
                    )
                }.getOrNull() ?: continue
                if (!attrs.isRegularFile || attrs.isSymbolicLink) continue

                val sizeMismatch = attrs.size() != expectedSize
                val modTimeMismatch = attrs.lastModifiedTime().toMillis() != expectedModTime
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
                    if (deleteFileSafely(destDir, file, expectedSize, expectedModTime)) {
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

    private fun deleteFileSafely(
        destDir: File,
        file: File,
        expectedSize: Long,
        expectedModTime: Long
    ): Boolean {
        // Verify parent directory has not been swapped for a symlink before opening
        if (hasUnsafeSymlink(destDir)) return false

        // Prefer directory-FD-relative attribute verification and deletion when supported
        val secureResult = runCatching {
            Files.newDirectoryStream(destDir.toPath()).use { dirStream ->
                if (dirStream is SecureDirectoryStream<Path>) {
                    runCatching {
                        val fileName = file.toPath().fileName
                        val view = dirStream.getFileAttributeView(
                            fileName,
                            BasicFileAttributeView::class.java,
                            LinkOption.NOFOLLOW_LINKS
                        ) ?: return@runCatching false
                        val attrsNow = view.readAttributes()
                        if (!attrsNow.isRegularFile ||
                            attrsNow.isSymbolicLink ||
                            attrsNow.size() != expectedSize ||
                            attrsNow.lastModifiedTime().toMillis() != expectedModTime
                        ) {
                            return@runCatching false
                        }
                        dirStream.deleteFile(fileName)
                        true
                    }.getOrDefault(false)
                } else {
                    null
                }
            }
        }.getOrNull()
        if (secureResult != null) return secureResult

        // Fallback on filesystems without SecureDirectoryStream (e.g. Windows/FUSE)
        if (hasUnsafeSymlink(destDir)) return false
        val attrsNow = runCatching {
            Files.readAttributes(
                file.toPath(),
                BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS
            )
        }.getOrNull() ?: return false
        if (!attrsNow.isRegularFile ||
            attrsNow.isSymbolicLink ||
            attrsNow.size() != expectedSize ||
            attrsNow.lastModifiedTime().toMillis() != expectedModTime
        ) {
            return false
        }
        if (hasUnsafeSymlink(destDir)) return false
        return runCatching { Files.deleteIfExists(file.toPath()) }.getOrDefault(false)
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
