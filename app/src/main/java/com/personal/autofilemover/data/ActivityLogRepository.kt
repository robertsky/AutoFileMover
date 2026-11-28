package com.personal.autofilemover.data

import com.personal.autofilemover.model.ActivityLogEntry
import com.personal.autofilemover.model.LogType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ActivityLogRepository(
    private val storageFile: File,
    private val maxEntries: Int = 100,
    private val codec: StorageCodec = PlaintextStorageCodec
) {
    private val lock = Any()
    private val _entries = MutableStateFlow(loadInternal())
    val entries: StateFlow<List<ActivityLogEntry>> = _entries.asStateFlow()

    fun append(type: LogType, message: String, timestampMillis: Long = System.currentTimeMillis()) =
        synchronized(lock) {
            val updated = (listOf(ActivityLogEntry(timestampMillis, type, message)) + _entries.value)
                .take(maxEntries)
            _entries.value = updated
            saveInternal(updated)
        }

    fun clear() = synchronized(lock) {
        _entries.value = emptyList()
        saveInternal(emptyList())
    }

    private fun loadInternal(): List<ActivityLogEntry> {
        if (!storageFile.exists() || storageFile.length() > MAX_LOG_BYTES) return emptyList()
        var migratedFromLegacy = false
        val loaded = runCatching {
            val rawBytes = storageFile.readBytes()
            val rawText = codec.decode(rawBytes)
            migratedFromLegacy = codec.needsReencode(rawBytes)
            val arr = JSONArray(rawText)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val type = runCatching { LogType.valueOf(obj.getString("type")) }
                        .getOrDefault(LogType.INFO)
                    add(
                        ActivityLogEntry(
                            timestampMillis = obj.getLong("timestampMillis"),
                            type = type,
                            message = obj.getString("message")
                        )
                    )
                }
            }
        }.getOrElse { return emptyList() }
        if (migratedFromLegacy) {
            runCatching { saveInternal(loaded) }
        }
        return loaded
    }

    private fun saveInternal(list: List<ActivityLogEntry>) {
        storageFile.parentFile?.mkdirs()
        val arr = JSONArray()
        for (entry in list) {
            arr.put(
                JSONObject().apply {
                    put("timestampMillis", entry.timestampMillis)
                    put("type", entry.type.name)
                    put("message", entry.message)
                }
            )
        }
        val encoded = codec.encode(arr.toString())
        val tmpFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmpFile.writeBytes(encoded)
        if (!tmpFile.renameTo(storageFile)) {
            storageFile.writeBytes(encoded)
            tmpFile.delete()
        }
    }

    companion object {
        private const val MAX_LOG_BYTES = 2L * 1024 * 1024
    }
}
