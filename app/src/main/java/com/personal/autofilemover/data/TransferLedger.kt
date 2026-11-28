package com.personal.autofilemover.data

import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest

data class LedgerEntry(
    val arrivalTimeMillis: Long,
    val sizeBytes: Long? = null,
    val lastModifiedMillis: Long? = null,
    val ruleId: String? = null,
    val sha256: String? = null
)

/**
 * Tracks when transferred files arrived in their destination folder (and their metadata) so
 * retention cleanup measures time spent in the destination folder and verifies the file has
 * not been replaced by an unrelated file of the same name.
 */
class TransferLedger(
    private val storageFile: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val codec: StorageCodec = PlaintextStorageCodec
) {
    private val lock = Any()
    @Volatile
    var isCorrupted: Boolean = false
        private set

    private val entries: MutableMap<String, LedgerEntry> = loadInternal()

    fun recordTransfer(
        destinationPath: String,
        timestampMillis: Long,
        sizeBytes: Long? = null,
        lastModifiedMillis: Long? = null,
        ruleId: String? = null,
        sha256: String? = null
    ) = synchronized(lock) {
        val file = File(destinationPath)
        val isRegular = file.exists() && file.isFile && !Files.isSymbolicLink(file.toPath())
        val resolvedSize = sizeBytes ?: if (isRegular) file.length() else null
        val resolvedModified = lastModifiedMillis ?: if (isRegular) file.lastModified() else null
        val resolvedSha256 = sha256 ?: if (isRegular) computeSha256(file.toPath()) else null

        val key = normalizePath(destinationPath)
        entries[key] = LedgerEntry(
            arrivalTimeMillis = timestampMillis,
            sizeBytes = resolvedSize,
            lastModifiedMillis = resolvedModified,
            ruleId = ruleId,
            sha256 = resolvedSha256
        )
        if (entries.size > maxEntries) {
            pruneMissingLocked()
            while (entries.size > maxEntries) {
                val oldestKey = entries.entries.minByOrNull { it.value.arrivalTimeMillis }?.key ?: break
                entries.remove(oldestKey)
            }
        }
        if (!isCorrupted) {
            saveInternal()
        }
    }

    fun getEntry(destinationPath: String): LedgerEntry? = synchronized(lock) {
        entries[normalizePath(destinationPath)]
    }

    fun getArrivalTime(destinationPath: String): Long? = synchronized(lock) {
        entries[normalizePath(destinationPath)]?.arrivalTimeMillis
    }

    fun contains(destinationPath: String): Boolean = synchronized(lock) {
        entries.containsKey(normalizePath(destinationPath))
    }

    fun remove(destinationPath: String) = synchronized(lock) {
        if (entries.remove(normalizePath(destinationPath)) != null && !isCorrupted) {
            saveInternal()
        }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    fun pruneMissingFiles() = synchronized(lock) {
        if (pruneMissingLocked() && !isCorrupted) {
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

    private fun loadInternal(): MutableMap<String, LedgerEntry> {
        val map = mutableMapOf<String, LedgerEntry>()
        if (!storageFile.exists()) return map
        if (storageFile.length() > MAX_LEDGER_BYTES) {
            isCorrupted = true
            return map
        }
        var migratedFromLegacy = false
        val result = runCatching {
            val rawBytes = storageFile.readBytes()
            val rawText = codec.decode(rawBytes)
            migratedFromLegacy = codec.needsReencode(rawBytes)
            val root = JSONObject(rawText)
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val raw = root.get(key)
                when (raw) {
                    is JSONObject -> {
                        val arrival = raw.getLong("arrivalTimeMillis")
                        val size = if (raw.has("sizeBytes") && !raw.isNull("sizeBytes")) {
                            raw.getLong("sizeBytes")
                        } else {
                            null
                        }
                        val lastMod = if (raw.has("lastModifiedMillis") && !raw.isNull("lastModifiedMillis")) {
                            raw.getLong("lastModifiedMillis")
                        } else {
                            null
                        }
                        val ruleId = if (raw.has("ruleId") && !raw.isNull("ruleId")) {
                            raw.getString("ruleId").takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        val sha256 = if (raw.has("sha256") && !raw.isNull("sha256")) {
                            raw.getString("sha256").takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        map[key] = LedgerEntry(
                            arrivalTimeMillis = arrival,
                            sizeBytes = size,
                            lastModifiedMillis = lastMod,
                            ruleId = ruleId,
                            sha256 = sha256
                        )
                    }
                    is Number -> {
                        map[key] = LedgerEntry(arrivalTimeMillis = raw.toLong())
                    }
                    else -> throw IllegalArgumentException("Invalid ledger entry for key: $key")
                }
            }
        }
        if (result.isFailure) {
            isCorrupted = true
            map.clear()
            runCatching {
                val backup = File(storageFile.parentFile, "${storageFile.name}.corrupt")
                if (!backup.exists()) {
                    storageFile.copyTo(backup, overwrite = false)
                }
            }
        } else if (migratedFromLegacy) {
            runCatching { saveMap(map) }
        }
        return map
    }

    private fun saveInternal() {
        saveMap(entries)
    }

    private fun saveMap(mapToSave: Map<String, LedgerEntry>) {
        storageFile.parentFile?.mkdirs()
        val root = JSONObject()
        for ((path, entry) in mapToSave) {
            val obj = JSONObject().apply {
                put("arrivalTimeMillis", entry.arrivalTimeMillis)
                entry.sizeBytes?.let { put("sizeBytes", it) }
                entry.lastModifiedMillis?.let { put("lastModifiedMillis", it) }
                entry.ruleId?.let { put("ruleId", it) }
                entry.sha256?.let { put("sha256", it) }
            }
            root.put(path, obj)
        }
        val encoded = codec.encode(root.toString())
        val tmpFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmpFile.writeBytes(encoded)
        if (!tmpFile.renameTo(storageFile)) {
            storageFile.writeBytes(encoded)
            tmpFile.delete()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 10_000
        private const val MAX_LEDGER_BYTES = 10L * 1024 * 1024
        private const val HASH_BUFFER_SIZE = 64 * 1024

        fun computeSha256(path: Path): String? {
            return runCatching {
                Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(HASH_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        digest.update(buffer, 0, read)
                    }
                    toHex(digest.digest())
                }
            }.getOrNull()
        }

        fun computeSha256(channel: SeekableByteChannel): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteBuffer.allocate(HASH_BUFFER_SIZE)
            while (true) {
                buffer.clear()
                val read = channel.read(buffer)
                if (read <= 0) break
                buffer.flip()
                digest.update(buffer)
            }
            return toHex(digest.digest())
        }

        private fun toHex(bytes: ByteArray): String {
            val chars = CharArray(bytes.size * 2)
            val hex = "0123456789abcdef"
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                chars[i * 2] = hex[v ushr 4]
                chars[i * 2 + 1] = hex[v and 0x0F]
            }
            return String(chars)
        }
    }
}
