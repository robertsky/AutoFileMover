package com.personal.autofilemover.model

import java.io.File
import java.util.UUID

enum class RetentionUnit(val label: String, val millisPerUnit: Long) {
    MINUTES("Minutes", 60_000L),
    HOURS("Hours", 3_600_000L),
    DAYS("Days", 86_400_000L);

    fun toMillis(value: Int): Long = value.toLong() * millisPerUnit

    companion object {
        fun fromName(name: String?): RetentionUnit {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: DAYS
        }
    }
}

data class TransferRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val sourceDir: String,
    val destinationDir: String,
    val extensions: List<String>,
    val transferExistingFiles: Boolean = false,
    val autoDeleteEnabled: Boolean = false,
    val retentionValue: Int = 7,
    val retentionUnit: RetentionUnit = RetentionUnit.DAYS,
    val enabled: Boolean = true,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun retentionMillis(): Long? {
        if (!autoDeleteEnabled || retentionValue <= 0) return null
        return retentionUnit.toMillis(retentionValue)
    }

    fun displayTitle(): String {
        if (name.isNotBlank()) return name.trim()
        val extSummary = extensions.joinToString(", ") { if (it == "*") "All files" else ".$it" }
        return "$extSummary transfer"
    }

    fun validate(): String? {
        val src = sourceDir.trim()
        val dst = destinationDir.trim()
        if (src.isBlank()) return "Source folder is required."
        if (dst.isBlank()) return "Destination folder is required."
        if (extensions.isEmpty()) return "Specify at least one file type (e.g. pdf, jpg, or *)."
        val canonicalSrc = runCatching { File(src).canonicalPath }.getOrDefault(src)
        val canonicalDst = runCatching { File(dst).canonicalPath }.getOrDefault(dst)
        if (canonicalSrc.equals(canonicalDst, ignoreCase = true)) {
            return "Source and destination folders must be different."
        }
        if (autoDeleteEnabled && retentionValue <= 0) {
            return "Retention period must be greater than 0."
        }
        return null
    }
}

data class AppConfig(
    val monitoringEnabled: Boolean = false,
    val rules: List<TransferRule> = emptyList()
)

enum class LogType {
    MOVED,
    DELETED,
    ERROR,
    INFO
}

data class ActivityLogEntry(
    val timestampMillis: Long,
    val type: LogType,
    val message: String
)
