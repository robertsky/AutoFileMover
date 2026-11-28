package com.personal.autofilemover.service

import android.os.FileObserver
import com.personal.autofilemover.data.ActivityLogRepository
import com.personal.autofilemover.engine.FileMatcher
import com.personal.autofilemover.engine.FileTransferEngine
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.model.TransferRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

class FolderWatcherManager(
    private val scope: CoroutineScope,
    private val transferEngine: FileTransferEngine,
    private val logRepository: ActivityLogRepository
) {
    private val lock = Any()
    private val observers = mutableListOf<FileObserver>()
    private val inFlightPaths = ConcurrentHashMap.newKeySet<String>()
    private val concurrencyLimiter = Semaphore(MAX_CONCURRENT_TRANSFERS)

    fun updateRules(rules: List<TransferRule>): Int = synchronized(lock) {
        stopAllLocked()

        val enabledRules = rules.filter { it.enabled }
        val groupedBySource = enabledRules.groupBy { rule ->
            runCatching { File(rule.sourceDir).canonicalPath }.getOrDefault(rule.sourceDir)
        }

        var activeFolderCount = 0
        for ((canonicalDir, dirRules) in groupedBySource) {
            val dir = File(canonicalDir)
            if (!dir.exists() || !dir.isDirectory || Files.isSymbolicLink(dir.toPath())) {
                logRepository.append(
                    LogType.INFO,
                    "Skipped watching missing or invalid folder: $canonicalDir"
                )
                continue
            }

            val observer = object : FileObserver(dir, CLOSE_WRITE or MOVED_TO) {
                override fun onEvent(event: Int, path: String?) {
                    if (path.isNullOrBlank()) return
                    if (path == "." || path == ".." || path.contains('/') || path.contains('\\') || path.contains('\u0000')) {
                        return
                    }
                    if (FileMatcher.isTemporaryOrHidden(path)) return

                    val targetFile = File(dir, path)
                    val dedupKey = targetFile.absolutePath
                    if (!inFlightPaths.add(dedupKey)) return

                    scope.launch {
                        try {
                            concurrencyLimiter.withPermit {
                                // Brief settle delay so writers finish closing/flushing metadata
                                delay(350L)
                                if (Files.isSymbolicLink(targetFile.toPath())) return@withPermit
                                if (!targetFile.exists() || !targetFile.isFile) return@withPermit
                                val canonicalParent = runCatching { targetFile.canonicalFile.parentFile?.canonicalPath }.getOrNull()
                                if (canonicalParent != canonicalDir) return@withPermit

                                for (rule in dirRules) {
                                    if (FileMatcher.matches(targetFile.name, rule.extensions)) {
                                        transferEngine.transferFile(targetFile, rule)
                                        break
                                    }
                                }
                            }
                        } finally {
                            inFlightPaths.remove(dedupKey)
                        }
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

    private fun stopAllLocked() {
        for (observer in observers) {
            runCatching { observer.stopWatching() }
        }
        observers.clear()
        inFlightPaths.clear()
    }

    companion object {
        private const val MAX_CONCURRENT_TRANSFERS = 16
    }
}
