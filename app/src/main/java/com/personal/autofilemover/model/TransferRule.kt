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

data class MissingDirectories(
    val sourceMissing: Boolean,
    val destinationMissing: Boolean
) {
    val anyMissing: Boolean get() = sourceMissing || destinationMissing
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

    fun validate(
        allowedRoots: List<String> = DEFAULT_ALLOWED_ROOTS,
        forbiddenPaths: List<String> = emptyList()
    ): String? {
        val src = sourceDir.trim()
        val dst = destinationDir.trim()
        if (src.isBlank()) return "Source folder is required."
        if (dst.isBlank()) return "Destination folder is required."
        if (extensions.isEmpty()) return "Specify at least one file type (e.g. pdf, jpg, or *)."

        validateFolderPath(src, "Source folder", allowedRoots, forbiddenPaths)?.let { return it }
        validateFolderPath(dst, "Destination folder", allowedRoots, forbiddenPaths)?.let { return it }

        val canonicalSrc = canonicalizePath(src)
        val canonicalDst = canonicalizePath(dst)
        if (canonicalSrc.equals(canonicalDst, ignoreCase = true)) {
            return "Source and destination folders must be different."
        }
        if (autoDeleteEnabled && retentionValue <= 0) {
            return "Retention period must be greater than 0."
        }
        return null
    }

    fun checkMissingDirectories(): MissingDirectories {
        val src = File(sourceDir)
        val dst = File(destinationDir)
        return MissingDirectories(
            sourceMissing = !src.exists() || !src.isDirectory,
            destinationMissing = !dst.exists() || !dst.isDirectory
        )
    }

    /**
     * Safely creates any missing source or destination directories after re-validating
     * both paths against [allowedRoots] and [forbiddenPaths].
     */
    fun createMissingDirectories(
        allowedRoots: List<String> = DEFAULT_ALLOWED_ROOTS,
        forbiddenPaths: List<String> = emptyList()
    ): Result<Unit> {
        val validationError = validate(allowedRoots = allowedRoots, forbiddenPaths = forbiddenPaths)
        if (validationError != null) {
            return Result.failure(IllegalArgumentException(validationError))
        }
        val status = checkMissingDirectories()
        if (status.sourceMissing) {
            val src = File(sourceDir)
            if (!src.mkdirs() && !src.isDirectory) {
                return Result.failure(IllegalStateException("Could not create source folder: ${src.absolutePath}"))
            }
        }
        if (status.destinationMissing) {
            val dst = File(destinationDir)
            if (!dst.mkdirs() && !dst.isDirectory) {
                return Result.failure(IllegalStateException("Could not create destination folder: ${dst.absolutePath}"))
            }
        }
        return Result.success(Unit)
    }

    companion object {
        val DEFAULT_ALLOWED_ROOTS = listOf("/storage/emulated/0", "/storage")

        private val PROTECTED_SUBPATHS = listOf(
            "Android/data",
            "Android/obb"
        )

        fun canonicalizePath(path: String): String {
            return runCatching { File(path).canonicalPath }
                .getOrDefault(path)
                .replace('\\', '/')
                .trimEnd('/')
        }

        private fun normalizeRaw(path: String): String = path.replace('\\', '/').trimEnd('/')

        fun validateFolderPath(
            rawPath: String,
            label: String,
            allowedRoots: List<String> = DEFAULT_ALLOWED_ROOTS,
            forbiddenPaths: List<String> = emptyList()
        ): String? {
            if (rawPath.contains('\u0000')) {
                return "$label contains an invalid character."
            }
            val segments = rawPath.replace('\\', '/').split('/')
            if (segments.any { it == ".." }) {
                return "$label must not contain parent directory traversal ('..')."
            }

            val canonical = canonicalizePath(rawPath)
            val normalizedRaw = normalizeRaw(rawPath)

            // Reject explicitly forbidden paths (e.g. app private filesDir)
            for (forbidden in forbiddenPaths) {
                val canonicalForbidden = canonicalizePath(forbidden)
                if (canonicalForbidden.isNotEmpty() && isSameOrChild(canonical, canonicalForbidden)) {
                    return "$label cannot point to a protected app directory."
                }
            }

            // Enforce allowed storage roots if provided
            if (allowedRoots.isNotEmpty()) {
                val matchedRoot = allowedRoots.firstOrNull { root ->
                    val canonicalRoot = canonicalizePath(root)
                    val rawRoot = normalizeRaw(root)
                    isSameOrChild(canonical, canonicalRoot) || isSameOrChild(normalizedRaw, rawRoot)
                } ?: return "$label must be inside external storage."

                val canonicalRoot = canonicalizePath(matchedRoot)
                if (canonical.equals(canonicalRoot, ignoreCase = true)) {
                    return "$label cannot be the storage root itself. Choose a specific subfolder."
                }

                // Also disallow /storage/emulated or /storage/<volume> root directly
                if (normalizedRaw.equals("/storage/emulated", ignoreCase = true) ||
                    normalizedRaw.equals("/storage/emulated/0", ignoreCase = true) ||
                    normalizedRaw.equals("/storage", ignoreCase = true)
                ) {
                    return "$label cannot be the storage root itself. Choose a specific subfolder."
                }

                // Disallow protected Android app-data directories
                for (sub in PROTECTED_SUBPATHS) {
                    val protectedPath = "$canonicalRoot/$sub"
                    if (isSameOrChild(canonical, protectedPath)) {
                        return "$label cannot target protected system folder ($sub)."
                    }
                }
            }

            return null
        }

        private fun isSameOrChild(path: String, parent: String): Boolean {
            if (path.equals(parent, ignoreCase = true)) return true
            return path.startsWith("$parent/", ignoreCase = true)
        }

        /**
         * Returns true if adding/updating [candidate] alongside [existingRules] creates a
         * directed transfer cycle (e.g., A -> B and B -> A) for overlapping file extensions.
         */
        fun wouldCreateCycle(
            candidate: TransferRule,
            existingRules: List<TransferRule>
        ): Boolean {
            val allRules = existingRules.filterNot { it.id == candidate.id } + candidate
            val targetSrc = canonicalizePath(candidate.sourceDir).lowercase()
            val startDst = canonicalizePath(candidate.destinationDir).lowercase()

            if (startDst == targetSrc) return true

            val adjacency = allRules.groupBy { canonicalizePath(it.sourceDir).lowercase() }

            // DFS carrying the set of extensions that could still flow from candidate
            val visited = mutableSetOf<Pair<String, Set<String>>>()
            val stack = ArrayDeque<Pair<String, Set<String>>>()
            val initialExts = candidate.extensions.map { it.lowercase() }.toSet()
            stack.addLast(startDst to initialExts)

            while (stack.isNotEmpty()) {
                val (currentDir, activeExts) = stack.removeLast()
                if (activeExts.isEmpty()) continue
                if (!visited.add(currentDir to activeExts)) continue

                val outgoing = adjacency[currentDir].orEmpty()
                for (edge in outgoing) {
                    val overlap = intersectExtensions(activeExts, edge.extensions)
                    if (overlap.isEmpty()) continue
                    val nextDir = canonicalizePath(edge.destinationDir).lowercase()
                    if (nextDir == targetSrc) return true
                    stack.addLast(nextDir to overlap)
                }
            }
            return false
        }

        private fun intersectExtensions(a: Set<String>, bList: List<String>): Set<String> {
            val b = bList.map { it.lowercase() }.toSet()
            if (a.isEmpty() || b.isEmpty()) return emptySet()
            return when {
                "*" in a && "*" in b -> setOf("*")
                "*" in a -> b
                "*" in b -> a
                else -> a intersect b
            }
        }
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
