package com.personal.autofilemover.engine

import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.model.TransferRule
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes

sealed class TransferResult {
    data class Moved(val source: File, val destination: File) : TransferResult()
    data class Skipped(val reason: String) : TransferResult()
    data class Failed(val reason: String, val cause: Throwable? = null) : TransferResult()
}

class FileTransferEngine(
    private val ledger: TransferLedger,
    private val logRepository: ActivityLogRepository? = null,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val ioLock: Any = Any(),
    private val allowedRoots: List<String> = emptyList(),
    private val forbiddenPaths: List<String> = emptyList(),
    private val onFileMoved: (source: File, destination: File) -> Unit = { _, _ -> }
) {
    fun scanAndTransferAll(
        rules: List<TransferRule>,
        forceIncludeExisting: Boolean = false
    ): Int {
        var movedCount = 0
        for (rule in rules) {
            if (!rule.enabled) continue
            movedCount += scanAndTransferRule(rule, forceIncludeExisting = forceIncludeExisting)
        }
        return movedCount
    }

    fun scanAndTransferRule(
        rule: TransferRule,
        forceIncludeExisting: Boolean = false,
        ignoreDisabled: Boolean = false
    ): Int {
        if (!ignoreDisabled && !rule.enabled) return 0
        if (!isPathAllowedAtRuntime(rule.sourceDir, "Source folder")) return 0
        if (!isPathAllowedAtRuntime(rule.destinationDir, "Destination folder")) return 0

        val sourceDir = File(rule.sourceDir)
        if (!sourceDir.exists() || !sourceDir.isDirectory || hasUnsafeSymlink(sourceDir)) {
            return 0
        }

        val includeExisting = forceIncludeExisting || rule.transferExistingFiles
        val files = sourceDir.listFiles() ?: return 0
        var moved = 0
        for (file in files) {
            if (Files.isSymbolicLink(file.toPath())) continue
            if (!file.isFile) continue
            if (!FileMatcher.matches(file.name, rule.extensions)) continue
            if (!includeExisting && file.lastModified() < rule.createdAtMillis) continue
            if (transferFile(file, rule, ignoreDisabled = ignoreDisabled) is TransferResult.Moved) {
                moved++
            }
        }
        return moved
    }

    fun transferFile(
        sourceFile: File,
        rule: TransferRule,
        ignoreDisabled: Boolean = false
    ): TransferResult = synchronized(ioLock) {
        if (!ignoreDisabled && !rule.enabled) {
            return TransferResult.Skipped("Rule disabled")
        }
        if (!isPathAllowedAtRuntime(rule.sourceDir, "Source folder") ||
            !isPathAllowedAtRuntime(rule.destinationDir, "Destination folder")
        ) {
            val msg = "Rule paths failed security validation"
            logRepository?.append(LogType.ERROR, msg, nowProvider())
            return TransferResult.Failed(msg)
        }
        if (Files.isSymbolicLink(sourceFile.toPath())) {
            return TransferResult.Skipped("Symbolic links are not supported")
        }
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return TransferResult.Skipped("Source file does not exist")
        }
        if (!FileMatcher.matches(sourceFile.name, rule.extensions)) {
            return TransferResult.Skipped("File type does not match rule")
        }

        val expectedSourceDir = File(rule.sourceDir)
        if (hasUnsafeSymlink(expectedSourceDir)) {
            val msg = "Source folder cannot traverse symbolic links: ${expectedSourceDir.absolutePath}"
            logRepository?.append(LogType.ERROR, msg, nowProvider())
            return TransferResult.Failed(msg)
        }

        val canonicalRuleSource = TransferRule.canonicalizePathOrNull(expectedSourceDir.path)
            ?: return TransferResult.Failed("Could not resolve source directory safely")
        val canonicalSourceParent = sourceFile.parentFile?.let { TransferRule.canonicalizePathOrNull(it.path) }
            ?: return TransferResult.Failed("Could not resolve source file parent safely")
        if (!canonicalSourceParent.equals(canonicalRuleSource, ignoreCase = true)) {
            return TransferResult.Skipped("Source file is outside rule source directory")
        }

        val destDir = File(rule.destinationDir)
        if (hasUnsafeSymlink(destDir)) {
            val msg = "Destination folder cannot traverse symbolic links: ${destDir.absolutePath}"
            logRepository?.append(LogType.ERROR, msg, nowProvider())
            return TransferResult.Failed(msg)
        }

        val canonicalDestDir = TransferRule.canonicalizePathOrNull(destDir.path)
            ?: return TransferResult.Failed("Could not resolve destination directory safely")
        if (canonicalSourceParent.equals(canonicalDestDir, ignoreCase = true)) {
            return TransferResult.Skipped("Source and destination are the same folder")
        }

        if (!destDir.exists() && !destDir.mkdirs()) {
            val msg = "Failed to create destination folder: ${destDir.absolutePath}"
            logRepository?.append(LogType.ERROR, msg, nowProvider())
            return TransferResult.Failed(msg)
        }

        return try {
            val destinationFile = moveWithCollisionRetry(sourceFile, destDir)
            val now = nowProvider()
            val destAttrs = runCatching {
                Files.readAttributes(
                    destinationFile.toPath(),
                    BasicFileAttributes::class.java,
                    LinkOption.NOFOLLOW_LINKS
                )
            }.getOrNull()
            val destSha256 = TransferLedger.computeSha256(destinationFile.toPath())
            ledger.recordTransfer(
                destinationPath = destinationFile.absolutePath,
                timestampMillis = now,
                sizeBytes = destAttrs?.size() ?: destinationFile.length(),
                lastModifiedMillis = destAttrs?.lastModifiedTime()?.toMillis() ?: destinationFile.lastModified(),
                ruleId = rule.id,
                sha256 = destSha256
            )
            logRepository?.append(
                LogType.MOVED,
                "Moved ${sourceFile.name} -> ${destDir.name}/${destinationFile.name}",
                now
            )
            onFileMoved(sourceFile, destinationFile)
            TransferResult.Moved(sourceFile, destinationFile)
        } catch (e: Exception) {
            val msg = "Failed to move ${sourceFile.name}: ${e.message ?: e.javaClass.simpleName}"
            logRepository?.append(LogType.ERROR, msg, nowProvider())
            TransferResult.Failed(msg, e)
        }
    }

    private fun isPathAllowedAtRuntime(path: String, label: String): Boolean {
        if (allowedRoots.isEmpty() && forbiddenPaths.isEmpty()) return true
        return TransferRule.validateFolderPath(
            rawPath = path,
            label = label,
            allowedRoots = allowedRoots,
            forbiddenPaths = forbiddenPaths
        ) == null
    }

    private fun hasUnsafeSymlink(dir: File): Boolean {
        val boundary = findBoundaryFor(dir)
        return TransferRule.hasSymlinkComponent(dir, boundary)
    }

    private fun findBoundaryFor(dir: File): File? {
        if (allowedRoots.isEmpty()) return dir.parentFile?.parentFile
        val canonicalDir = TransferRule.canonicalizePathOrNull(dir.path) ?: return null
        val matched = allowedRoots.firstOrNull { root ->
            val canonicalRoot = TransferRule.canonicalizePathOrNull(root) ?: return@firstOrNull false
            canonicalDir.equals(canonicalRoot, ignoreCase = true) ||
                canonicalDir.startsWith("$canonicalRoot/", ignoreCase = true)
        } ?: return null
        return File(matched)
    }

    internal fun resolveUniqueDestination(destDir: File, fileName: String): File {
        var candidate = File(destDir, fileName)
        if (!Files.exists(candidate.toPath(), LinkOption.NOFOLLOW_LINKS)) return candidate

        val dotIndex = fileName.lastIndexOf('.')
        val baseName = if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
        val extension = if (dotIndex > 0) fileName.substring(dotIndex) else ""

        var counter = 1
        while (Files.exists(candidate.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            if (counter > MAX_COLLISION_ATTEMPTS) {
                throw IOException("Too many filename collisions for $fileName in ${destDir.name}")
            }
            candidate = File(destDir, "$baseName ($counter)$extension")
            counter++
        }
        return candidate
    }

    private fun moveWithCollisionRetry(source: File, destDir: File): File {
        var lastError: FileAlreadyExistsException? = null
        repeat(MAX_RACE_RETRIES) {
            val candidate = resolveUniqueDestination(destDir, source.name)
            try {
                moveFileSafely(source, candidate)
                return candidate
            } catch (e: FileAlreadyExistsException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Could not find a unique destination for ${source.name}")
    }

    private fun moveFileSafely(source: File, destination: File) {
        if (Files.isSymbolicLink(source.toPath())) {
            throw IOException("Refusing to move symbolic link: ${source.name}")
        }
        val sourceParent = source.parentFile
        val destParent = destination.parentFile
        if ((sourceParent != null && hasUnsafeSymlink(sourceParent)) ||
            (destParent != null && hasUnsafeSymlink(destParent))
        ) {
            throw IOException("Refusing to move through symbolic link directory")
        }

        // First try NIO move without REPLACE_EXISTING to prevent silent TOCTOU overwrites
        try {
            Files.move(source.toPath(), destination.toPath())
            return
        } catch (e: FileAlreadyExistsException) {
            throw e
        } catch (_: IOException) {
            // Fall through to explicit copy-verify-move fallback (e.g., cross-filesystem quirks)
        }

        val sourceAttrsBefore = Files.readAttributes(
            source.toPath(),
            BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS
        )
        if (!sourceAttrsBefore.isRegularFile || sourceAttrsBefore.isSymbolicLink) {
            throw IOException("Refusing to copy non-regular file: ${source.name}")
        }
        val expectedSize = sourceAttrsBefore.size()
        val tempDest = File(destination.parentFile, ".afm_tmp_${System.nanoTime()}_${destination.name}")
        var destinationFinalized = false
        try {
            val copiedBytes = Files.newInputStream(source.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
                Files.newOutputStream(
                    tempDest.toPath(),
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE
                ).use { output ->
                    val count = input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                    count
                }
            }
            if (copiedBytes != expectedSize || tempDest.length() != expectedSize) {
                throw IOException("Copied file size mismatch (expected $expectedSize, got ${tempDest.length()})")
            }

            // Re-verify source did not change or become a symlink during copy (TOCTOU guard)
            val sourceAttrsAfter = Files.readAttributes(
                source.toPath(),
                BasicFileAttributes::class.java,
                LinkOption.NOFOLLOW_LINKS
            )
            if (!sourceAttrsAfter.isRegularFile ||
                sourceAttrsAfter.isSymbolicLink ||
                sourceAttrsAfter.size() != sourceAttrsBefore.size() ||
                sourceAttrsAfter.lastModifiedTime() != sourceAttrsBefore.lastModifiedTime() ||
                (sourceAttrsBefore.fileKey() != null && sourceAttrsAfter.fileKey() != sourceAttrsBefore.fileKey())
            ) {
                throw IOException("Source file changed during transfer: ${source.name}")
            }

            if ((sourceParent != null && hasUnsafeSymlink(sourceParent)) ||
                (destParent != null && hasUnsafeSymlink(destParent))
            ) {
                throw IOException("Directory became a symbolic link during transfer: ${source.name}")
            }

            Files.move(tempDest.toPath(), destination.toPath())
            destinationFinalized = true

            if (sourceParent != null && hasUnsafeSymlink(sourceParent)) {
                runCatching { Files.deleteIfExists(destination.toPath()) }
                throw IOException("Source directory became a symbolic link before delete: ${source.name}")
            }
            if (!source.delete()) {
                // Roll back copied destination so repeated scans do not create endless duplicates
                runCatching { Files.deleteIfExists(destination.toPath()) }
                throw IOException("Copied to destination but failed to delete source ${source.name}")
            }
        } catch (e: Exception) {
            if (!destinationFinalized && Files.exists(tempDest.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                tempDest.delete()
            }
            throw e
        }
    }

    companion object {
        private const val MAX_COLLISION_ATTEMPTS = 10_000
        private const val MAX_RACE_RETRIES = 10
    }
}
