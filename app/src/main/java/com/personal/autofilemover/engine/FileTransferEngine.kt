package com.personal.autofilemover.engine

import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.data.TransferLedger
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.model.TransferRule
import java.io.File
import java.io.IOException

sealed class TransferResult {
    data class Moved(val source: File, val destination: File) : TransferResult()
    data class Skipped(val reason: String) : TransferResult()
    data class Failed(val reason: String, val cause: Throwable? = null) : TransferResult()
}

class FileTransferEngine(
    private val ledger: TransferLedger,
    private val logRepository: ActivityLogRepository? = null,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
    private val onFileMoved: (source: File, destination: File) -> Unit = { _, _ -> }
) {
    private val lock = Any()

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
        if (!sourceDir.exists() || !sourceDir.isDirectory) return 0

        val includeExisting = forceIncludeExisting || rule.transferExistingFiles
        val files = sourceDir.listFiles() ?: return 0
        var moved = 0
        for (file in files) {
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
    ): TransferResult = synchronized(lock) {
        if (!ignoreDisabled && !rule.enabled) {
            return TransferResult.Skipped("Rule disabled")
        }
        if (!sourceFile.exists() || !sourceFile.isFile) {
            return TransferResult.Skipped("Source file does not exist")
        }
        if (!FileMatcher.matches(sourceFile.name, rule.extensions)) {
            return TransferResult.Skipped("File type does not match rule")
        }

        val destDir = File(rule.destinationDir)
        val canonicalSourceParent = runCatching { sourceFile.parentFile?.canonicalPath }.getOrNull()
        val canonicalDestDir = runCatching { destDir.canonicalPath }.getOrNull()
        if (canonicalSourceParent != null && canonicalSourceParent.equals(canonicalDestDir, ignoreCase = true)) {
            return TransferResult.Skipped("Source and destination are the same folder")
        }

        if (!destDir.exists() && !destDir.mkdirs()) {
            val msg = "Failed to create destination folder: ${destDir.absolutePath}"
            logRepository?.append(LogType.ERROR, msg, nowProvider())
            return TransferResult.Failed(msg)
        }

        val destinationFile = resolveUniqueDestination(destDir, sourceFile.name)

        return try {
            moveFileSafely(sourceFile, destinationFile)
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
        if (!candidate.exists()) return candidate

        val dotIndex = fileName.lastIndexOf('.')
        val baseName = if (dotIndex > 0) fileName.substring(0, dotIndex) else fileName
        val extension = if (dotIndex > 0) fileName.substring(dotIndex) else ""

        var counter = 1
        while (candidate.exists()) {
            candidate = File(destDir, "$baseName ($counter)$extension")
            counter++
        }
        return candidate
    }

    private fun moveFileSafely(source: File, destination: File) {
        if (source.renameTo(destination)) {
            return
        }

        // Cross-filesystem fallback: copy to hidden temp file, verify size, rename, then delete source
        val expectedSize = source.length()
        val tempDest = File(destination.parentFile, ".afm_tmp_${System.nanoTime()}_${destination.name}")
        try {
            source.inputStream().use { input ->
                tempDest.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            }
            if (tempDest.length() != expectedSize) {
                throw IOException("Copied file size mismatch (expected $expectedSize, got ${tempDest.length()})")
            }
            if (!tempDest.renameTo(destination)) {
                throw IOException("Could not finalize destination file ${destination.name}")
            }
            if (!source.delete()) {
                throw IOException("Copied to destination but failed to delete source ${source.name}")
            }
        } catch (e: Exception) {
            if (tempDest.exists()) {
                tempDest.delete()
            }
            throw e
        }
    }
}
