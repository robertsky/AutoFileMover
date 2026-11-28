package com.personal.autofilemover.engine

object FileMatcher {
    private val TEMP_SUFFIXES = listOf(".tmp", ".part", ".crdownload", ".download", ".partial")

    fun parseExtensions(rawInput: String): List<String> {
        return rawInput
            .split(',', ';', ' ', '\n', '\t')
            .map { it.trim().trimStart('.').lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun isTemporaryOrHidden(fileName: String): Boolean {
        if (fileName.isBlank()) return true
        if (fileName.startsWith(".")) return true
        val lower = fileName.lowercase()
        return TEMP_SUFFIXES.any { lower.endsWith(it) }
    }

    fun matches(fileName: String, extensions: List<String>): Boolean {
        if (extensions.isEmpty()) return false
        if (isTemporaryOrHidden(fileName)) return false
        if (extensions.any { it == "*" }) return true

        val dotIndex = fileName.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == fileName.length - 1) return false
        val ext = fileName.substring(dotIndex + 1).lowercase()
        return extensions.any { it.trimStart('.').lowercase() == ext }
    }
}
