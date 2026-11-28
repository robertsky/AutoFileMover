package com.personal.autofilemover.service

import android.os.FileObserver
import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.engine.FileMatcher
import com.personal.autofilemover.engine.FileTransferEngine
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.model.TransferRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

class FolderWatcherManager(
    private val scope: CoroutineScope,
    private val transferEngine: FileTransferEngine,
    private val logRepository: ActivityLogRepository,
    private val allowedRoots: List<String> = emptyList(),
    private val forbiddenPaths: List<String> = emptyList()
) {
    private data class PendingEvent(
        val targetFile: File,
        val canonicalDir: String,
        val dirRules: List<TransferRule>,
        val dedupKey: String
    )

    private val lock = Any()
    private val observers = mutableListOf<FileObserver>()
    private val inFlightPaths = ConcurrentHashMap.newKeySet<String>()
    private val workerJobs = mutableListOf<Job>()
    private var eventChannel: Channel<PendingEvent>? = null

    fun updateRules(rules: List<TransferRule>): Int = synchronized(lock) {
        stopAllLocked()

        val enabledRules = rules.filter { it.enabled }
        val groupedBySource = enabledRules.groupBy { rule ->
            TransferRule.canonicalizePathOrNull(rule.sourceDir) ?: rule.sourceDir
        }

        val channel = Channel<PendingEvent>(
            capacity = MAX_QUEUED_EVENTS,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { dropped -> inFlightPaths.remove(dropped.dedupKey) }
        )
        eventChannel = channel

        repeat(MAX_CONCURRENT_TRANSFERS) {
            workerJobs.add(
                scope.launch {
                    for (event in channel) {
                        try {
                            // Brief settle delay so writers finish closing/flushing metadata
                            delay(350L)
                            val targetFile = event.targetFile
                            if (Files.isSymbolicLink(targetFile.toPath())) continue
                            if (!targetFile.exists() || !targetFile.isFile) continue
                            val canonicalParent = targetFile.parentFile?.let {
                                TransferRule.canonicalizePathOrNull(it.path)
                            } ?: continue
                            if (!canonicalParent.equals(event.canonicalDir, ignoreCase = true)) continue

                            for (rule in event.dirRules) {
                                if (FileMatcher.matches(targetFile.name, rule.extensions)) {
                                    transferEngine.transferFile(targetFile, rule)
                                    break
                                }
                            }
                        } finally {
                            inFlightPaths.remove(event.dedupKey)
                        }
                    }
                }
            )
        }

        var activeFolderCount = 0
        for ((canonicalDir, dirRules) in groupedBySource) {
            val safeRules = dirRules.filter { isWatchDirectoryAllowed(it.sourceDir) }
            val dir = File(canonicalDir)
            if (safeRules.isEmpty() || !dir.exists() || !dir.isDirectory || !isWatchDirectoryAllowed(dir.path)) {
                logRepository.append(
                    LogType.INFO,
                    "Skipped watching missing or invalid folder: $canonicalDir"
                )
                continue
            }

            val observer = object : FileObserver(dir, CLOSE_WRITE or MOVED_TO or DELETE_SELF or MOVE_SELF) {
                override fun onEvent(event: Int, path: String?) {
                    val maskedEvent = event and ALL_EVENTS
                    if ((maskedEvent and (DELETE_SELF or MOVE_SELF)) != 0) {
                        runCatching { stopWatching() }
                        logRepository.append(
                            LogType.INFO,
                            "Stopped watching moved or deleted folder: ${dir.name}"
                        )
                        return
                    }
                    if (path.isNullOrBlank()) return
                    if (path == "." || path == ".." || path.contains('/') || path.contains('\\') || path.contains('\u0000')) {
                        return
                    }
                    if (FileMatcher.isTemporaryOrHidden(path)) return

                    val targetFile = File(dir, path)
                    val dedupKey = targetFile.absolutePath
                    if (!inFlightPaths.add(dedupKey)) return

                    val result = channel.trySend(PendingEvent(targetFile, canonicalDir, safeRules, dedupKey))
                    if (result.isFailure) {
                        inFlightPaths.remove(dedupKey)
                    }
                }
            }
            observer.startWatching()
            observers.add(observer)
            activeFolderCount++
        }

        activeFolderCount
    }

    fun stopAll() = synchronized(lock) {
        stopAllLocked()
    }

    internal fun isWatchDirectoryAllowed(rawPath: String): Boolean {
        if (allowedRoots.isNotEmpty() || forbiddenPaths.isNotEmpty()) {
            if (TransferRule.validateFolderPath(
                    rawPath = rawPath,
                    label = "Source folder",
                    allowedRoots = allowedRoots,
                    forbiddenPaths = forbiddenPaths
                ) != null
            ) {
                return false
            }
        }
        val dir = File(rawPath)
        val boundary = findBoundaryFor(dir)
        return !TransferRule.hasSymlinkComponent(dir, boundary)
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

    private fun stopAllLocked() {
        for (observer in observers) {
            runCatching { observer.stopWatching() }
        }
        observers.clear()
        eventChannel?.close()
        eventChannel = null
        for (job in workerJobs) {
            job.cancel()
        }
        workerJobs.clear()
        inFlightPaths.clear()
    }

    companion object {
        private const val MAX_CONCURRENT_TRANSFERS = 16
        private const val MAX_QUEUED_EVENTS = 512
    }
}
