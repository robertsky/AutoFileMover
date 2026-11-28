package com.personal.autofilemover.model

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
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
        if (name.trim().length > MAX_NAME_LENGTH) {
            return "Rule name must be at most $MAX_NAME_LENGTH characters."
        }
        if (src.isBlank()) return "Source folder is required."
        if (dst.isBlank()) return "Destination folder is required."
        if (extensions.isEmpty()) return "Specify at least one file type (e.g. pdf, jpg, or *)."
        if (extensions.size > MAX_EXTENSIONS) {
            return "Specify at most $MAX_EXTENSIONS file types per rule."
        }
        if (extensions.any { it.length > MAX_EXTENSION_LENGTH }) {
            return "Each file type must be at most $MAX_EXTENSION_LENGTH characters."
        }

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
        const val MAX_NAME_LENGTH = 128
        const val MAX_EXTENSIONS = 100
        const val MAX_EXTENSION_LENGTH = 32

        val DEFAULT_ALLOWED_ROOTS = listOf("/storage/emulated/0", "/storage")

        private val PROTECTED_SUBPATHS = listOf(
            "Android",
            "Android/data",
            "Android/obb",
            "Android/media",
            ".android_secure"
        )

        fun canonicalizePathOrNull(path: String): String? {
            return runCatching { File(path).canonicalPath }
                .getOrNull()
                ?.replace('\\', '/')
                ?.trimEnd('/')
        }

        fun canonicalizePath(path: String): String {
            return canonicalizePathOrNull(path)
                ?: path.replace('\\', '/').trimEnd('/')
        }

        private fun normalizeRaw(path: String): String = path.replace('\\', '/').trimEnd('/')

        /**
         * Returns true if [target] or any existing ancestor strictly below [boundary]
         * (or up to filesystem root if [boundary] is null) is a symbolic link.
         */
        fun hasSymlinkComponent(target: File, boundary: File? = null): Boolean {
            val boundaryNormalized = boundary?.let { normalizeRaw(it.absolutePath) }
            var current: File? = target.absoluteFile
            while (current != null) {
                val currentNormalized = normalizeRaw(current.absolutePath)
                if (boundaryNormalized != null && currentNormalized.equals(boundaryNormalized, ignoreCase = true)) {
                    break
                }
                val path = current.toPath()
                if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(path)) {
                    return true
                }
                current = current.parentFile
            }
            return false
        }

        fun validateFolderPath(
            rawPath: String,
            label: String,
            allowedRoots: List<String> = DEFAULT_ALLOWED_ROOTS,
            forbiddenPaths: List<String> = emptyList()
        ): String? {
            if (rawPath.contains('\u0000')) {
                return "$label contains an invalid character."
            }
            val normalizedRaw = normalizeRaw(rawPath)
            val segments = normalizedRaw.split('/')
            if (segments.any { it == ".." }) {
                return "$label must not contain parent directory traversal ('..')."
            }

            // Reject /storage/self alias paths explicitly
            if (isSameOrChild(normalizedRaw, "/storage/self")) {
                return "$label cannot use /storage/self alias paths."
            }

            val canonical = canonicalizePathOrNull(rawPath)
                ?: return "$label could not be resolved safely."

            // Reject explicitly forbidden paths (e.g. app private dataDir / filesDir)
            for (forbidden in forbiddenPaths) {
                val canonicalForbidden = canonicalizePathOrNull(forbidden) ?: continue
                if (canonicalForbidden.isNotEmpty() && isSameOrChild(canonical, canonicalForbidden)) {
                    return "$label cannot point to a protected app directory."
                }
            }

            // Enforce allowed storage roots if provided
            if (allowedRoots.isNotEmpty()) {
                val matchedRoot = allowedRoots.firstOrNull { root ->
                    val canonicalRoot = canonicalizePathOrNull(root) ?: return@firstOrNull false
                    isSameOrChild(canonical, canonicalRoot)
                } ?: return "$label must be inside external storage."

                val canonicalRoot = canonicalizePathOrNull(matchedRoot)
                    ?: return "$label could not be resolved safely."
                val rawRoot = normalizeRaw(matchedRoot)

                if (hasSymlinkComponent(File(rawPath), File(matchedRoot))) {
                    return "$label cannot traverse symbolic links."
                }

                if (canonical.equals(canonicalRoot, ignoreCase = true)) {
                    return "$label cannot be the storage root itself. Choose a specific subfolder."
                }

                val relativeFromRoot = canonical.substring(canonicalRoot.length).trimStart('/')
                val relSegments = relativeFromRoot.split('/').filter { it.isNotEmpty() }

                val volumeRelativePath = if (rawRoot.equals("/storage", ignoreCase = true)) {
                    when {
                        relSegments.isEmpty() -> {
                            return "$label cannot be the storage root itself. Choose a specific subfolder."
                        }
                        relSegments[0].equals("self", ignoreCase = true) -> {
                            return "$label cannot use /storage/self alias paths."
                        }
                        relSegments[0].equals("emulated", ignoreCase = true) -> {
                            if (relSegments.size <= 2) {
                                return "$label cannot be the storage root itself. Choose a specific subfolder."
                            }
                            val allowedEmulatedUsers = allowedRoots.mapNotNull { root ->
                                val parts = normalizeRaw(root).trimStart('/').split('/')
                                if (parts.size == 3 &&
                                    parts[0].equals("storage", ignoreCase = true) &&
                                    parts[1].equals("emulated", ignoreCase = true)
                                ) {
                                    parts[2]
                                } else {
                                    null
                                }
                            }
                            if (allowedEmulatedUsers.isNotEmpty() &&
                                allowedEmulatedUsers.none { it.equals(relSegments[1], ignoreCase = true) }
                            ) {
                                return "$label cannot target another user's emulated storage."
                            }
                            relSegments.drop(2).joinToString("/")
                        }
                        else -> {
                            // Removable volume: /storage/<volume-id>/<subfolder>...
                            if (relSegments.size <= 1) {
                                return "$label cannot be the storage root itself. Choose a specific subfolder."
                            }
                            relSegments.drop(1).joinToString("/")
                        }
                    }
                } else {
                    if (relSegments.isEmpty()) {
                        return "$label cannot be the storage root itself. Choose a specific subfolder."
                    }
                    relativeFromRoot
                }

                // Disallow protected Android app-data directories on primary and removable volumes
                for (sub in PROTECTED_SUBPATHS) {
                    if (isSameOrChild(volumeRelativePath, sub)) {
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
         *
         * Evaluates reachability independently per extension to guarantee polynomial time
         * O(K * (V + E)) rather than exponential subset exploration.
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
            val candidateExts = candidate.extensions.map { it.lowercase() }.distinct()
            if (candidateExts.isEmpty()) return false

            val extsToCheck = if ("*" in candidateExts) {
                buildSet {
                    add("*")
                    for (rule in allRules) {
                        for (ext in rule.extensions) {
                            add(ext.lowercase())
                        }
                    }
                }
            } else {
                candidateExts
            }

            for (ext in extsToCheck) {
                val visited = mutableSetOf<String>()
                val stack = ArrayDeque<String>()
                stack.addLast(startDst)

                while (stack.isNotEmpty()) {
                    val currentDir = stack.removeLast()
                    if (!visited.add(currentDir)) continue

                    val outgoing = adjacency[currentDir].orEmpty()
                    for (edge in outgoing) {
                        val edgeMatches = edge.extensions.any {
                            val lower = it.lowercase()
                            lower == "*" || lower == ext
                        }
                        if (!edgeMatches) continue
                        val nextDir = canonicalizePath(edge.destinationDir).lowercase()
                        if (nextDir == targetSrc) return true
                        if (nextDir !in visited) {
                            stack.addLast(nextDir)
                        }
                    }
                }
            }
            return false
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
