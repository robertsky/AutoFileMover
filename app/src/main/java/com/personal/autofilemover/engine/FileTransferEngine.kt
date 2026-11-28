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
        val sourceDir = File(rule.sourceDir)
        if (!sourceDir.exists() || !sourceDir.isDirectory || Files.isSymbolicLink(sourceDir.toPath())) {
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
        val canonicalRuleSource = runCatching { expectedSourceDir.canonicalPath }.getOrNull()
        val canonicalSourceParent = runCatching { sourceFile.parentFile?.canonicalPath }.getOrNull()
        if (canonicalRuleSource != null && canonicalSourceParent != null &&
            !canonicalSourceParent.equals(canonicalRuleSource, ignoreCase = true)
        ) {
            return TransferResult.Skipped("Source file is outside rule source directory")
        }

        val destDir = File(rule.destinationDir)
        if (destDir.exists() && Files.isSymbolicLink(destDir.toPath())) {
            val msg = "Destination folder cannot be a symbolic link: ${destDir.absolutePath}"
            logRepository?.append(LogType.ERROR, msg, nowProvider())
            return TransferResult.Failed(msg)
        }

        val canonicalDestDir = runCatching { destDir.canonicalPath }.getOrNull()
        if (canonicalSourceParent != null && canonicalSourceParent.equals(canonicalDestDir, ignoreCase = true)) {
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
            ledger.recordTransfer(destinationFile.absolutePath, now)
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

        // First try NIO move without REPLACE_EXISTING to prevent silent TOCTOU overwrites
        try {
            Files.move(source.toPath(), destination.toPath())
            return
        } catch (e: FileAlreadyExistsException) {
            throw e
        } catch (_: IOException) {
            // Fall through to explicit copy-verify-move fallback (e.g., cross-filesystem quirks)
        }

        val expectedSize = source.length()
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

            Files.move(tempDest.toPath(), destination.toPath())
            destinationFinalized = true
            // Record in ledger before deleting source so the destination file is never orphaned
            ledger.recordTransfer(destination.absolutePath, nowProvider())

            if (!source.delete()) {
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
