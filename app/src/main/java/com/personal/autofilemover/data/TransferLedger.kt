package com.personal.autofilemover.data

import org.json.JSONObject
import java.io.File

/**
 * Tracks when transferred files arrived in their destination folder so
 * retention cleanup measures time spent in the destination folder even
 * if the file's original lastModified timestamp is older.
 */
class TransferLedger(
    private val storageFile: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES
) {
    private val lock = Any()
    @Volatile
    var isCorrupted: Boolean = false
        private set

    private val entries: MutableMap<String, Long> = loadInternal()

    fun recordTransfer(destinationPath: String, timestampMillis: Long) = synchronized(lock) {
        val key = normalizePath(destinationPath)
        entries[key] = timestampMillis
        if (entries.size > maxEntries) {
            pruneMissingLocked()
            while (entries.size > maxEntries) {
                val oldestKey = entries.entries.minByOrNull { it.value }?.key ?: break
                entries.remove(oldestKey)
            }
        }
        saveInternal()
    }

    fun getArrivalTime(destinationPath: String): Long? = synchronized(lock) {
        entries[normalizePath(destinationPath)]
    }

    fun contains(destinationPath: String): Boolean = synchronized(lock) {
        entries.containsKey(normalizePath(destinationPath))
    }

    fun remove(destinationPath: String) = synchronized(lock) {
        if (entries.remove(normalizePath(destinationPath)) != null) {
            saveInternal()
        }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    fun pruneMissingFiles() = synchronized(lock) {
        if (pruneMissingLocked()) {
            saveInternal()
        }
    }

    private fun pruneMissingLocked(): Boolean {
        val iterator = entries.entries.iterator()
        var changed = false
        while (iterator.hasNext()) {
            val (path, _) = iterator.next()
            if (!File(path).exists()) {
                iterator.remove()
                changed = true
            }
        }
        return changed
    }

    private fun normalizePath(path: String): String {
        return runCatching { File(path).canonicalPath }.getOrDefault(path)
    }

    private fun loadInternal(): MutableMap<String, Long> {
        val map = mutableMapOf<String, Long>()
        if (!storageFile.exists()) return map
        val result = runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = root.getLong(key)
            }
        }
        if (result.isFailure) {
            isCorrupted = true
            runCatching {
                val backup = File(storageFile.parentFile, "${storageFile.name}.corrupt")
                if (!backup.exists()) {
                    storageFile.copyTo(backup, overwrite = false)
                }
            }
        }
        return map
    }

    private fun saveInternal() {
        storageFile.parentFile?.mkdirs()
        val root = JSONObject()
        for ((path, ts) in entries) {
            root.put(path, ts)
        }
        val tmpFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmpFile.writeText(root.toString(), Charsets.UTF_8)
        if (!tmpFile.renameTo(storageFile)) {
            storageFile.writeText(root.toString(), Charsets.UTF_8)
            tmpFile.delete()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 10_000
    }
}
