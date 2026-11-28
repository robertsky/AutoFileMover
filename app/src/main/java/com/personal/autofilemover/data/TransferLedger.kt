package com.personal.autofilemover.data

import org.json.JSONObject
import java.io.File

/**
 * Tracks when transferred files arrived in their destination folder so
 * retention cleanup measures time spent in the destination folder even
 * if the file's original lastModified timestamp is older.
 */
class TransferLedger(private val storageFile: File) {
    private val lock = Any()
    private val entries: MutableMap<String, Long> = loadInternal()

    fun recordTransfer(destinationPath: String, timestampMillis: Long) = synchronized(lock) {
        entries[normalizePath(destinationPath)] = timestampMillis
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

    fun pruneMissingFiles() = synchronized(lock) {
        val iterator = entries.entries.iterator()
        var changed = false
        while (iterator.hasNext()) {
            val (path, _) = iterator.next()
            if (!File(path).exists()) {
                iterator.remove()
                changed = true
            }
        }
        if (changed) {
            saveInternal()
        }
    }

    private fun normalizePath(path: String): String {
        return runCatching { File(path).canonicalPath }.getOrDefault(path)
    }

    private fun loadInternal(): MutableMap<String, Long> {
        val map = mutableMapOf<String, Long>()
        if (!storageFile.exists()) return map
        runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = root.getLong(key)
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
}
