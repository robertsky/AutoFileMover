package com.personal.autofilemover.engine

import java.io.ByteArrayOutputStream

/**
 * Converts Android Storage Access Framework (SAF) tree URIs such as:
 *   content://com.android.externalstorage.documents/tree/primary%3ADownload%2FInvoices
 * into real filesystem paths:
 *   /storage/emulated/0/Download/Invoices
 *
 * Enforces strict authority, percent-decoding, volume naming, and path-traversal checks.
 */
object SafPathResolver {
    private const val EXPECTED_PREFIX = "content://com.android.externalstorage.documents/tree/"
    private val VALID_VOLUME_REGEX = Regex("^[A-Za-z0-9_-]+$")

    fun resolveTreeUriString(
        uriString: String,
        primaryStorageRoot: String = "/storage/emulated/0"
    ): String? {
        if (!uriString.startsWith(EXPECTED_PREFIX)) return null

        var docId = uriString.substring(EXPECTED_PREFIX.length)
        val documentSegment = docId.indexOf("/document/")
        if (documentSegment >= 0) {
            docId = docId.substring(0, documentSegment)
        }
        val queryIdx = docId.indexOf('?')
        if (queryIdx >= 0) {
            docId = docId.substring(0, queryIdx)
        }
        val fragmentIdx = docId.indexOf('#')
        if (fragmentIdx >= 0) {
            docId = docId.substring(0, fragmentIdx)
        }

        val decoded = percentDecodeUtf8(docId) ?: return null
        if (decoded.contains('\u0000') || decoded.contains('\\')) return null

        val colonIdx = decoded.indexOf(':')
        if (colonIdx <= 0) return null

        val volume = decoded.substring(0, colonIdx)
        if (!VALID_VOLUME_REGEX.matches(volume)) return null
        if (volume.equals("emulated", ignoreCase = true) || volume.equals("self", ignoreCase = true)) {
            return null
        }

        val rawRelative = decoded.substring(colonIdx + 1)
        val safeRelative = sanitizeRelativePath(rawRelative) ?: return null

        val cleanPrimary = primaryStorageRoot.trimEnd('/')
        if (cleanPrimary.isEmpty() || cleanPrimary.contains('\u0000')) return null

        return when {
            volume.equals("primary", ignoreCase = true) -> {
                if (safeRelative.isEmpty()) cleanPrimary else "$cleanPrimary/$safeRelative"
            }
            volume.equals("home", ignoreCase = true) -> {
                if (safeRelative.isEmpty()) "$cleanPrimary/Documents" else "$cleanPrimary/Documents/$safeRelative"
            }
            else -> {
                if (safeRelative.isEmpty()) "/storage/$volume" else "/storage/$volume/$safeRelative"
            }
        }
    }

    /**
     * Strict RFC 3986 percent-decoding (UTF-8) that preserves '+' literally
     * instead of turning it into a space like URLDecoder does.
     */
    internal fun percentDecodeUtf8(input: String): String? {
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%') {
                if (i + 2 >= input.length) return null
                val hi = Character.digit(input[i + 1], 16)
                val lo = Character.digit(input[i + 2], 16)
                if (hi < 0 || lo < 0) return null
                out.write((hi shl 4) or lo)
                i += 3
            } else {
                val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                out.write(bytes)
                i++
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun sanitizeRelativePath(rawRelative: String): String? {
        if (rawRelative.isEmpty()) return ""
        val segments = rawRelative.split('/')
        val cleanSegments = mutableListOf<String>()
        for (segment in segments) {
            if (segment.isEmpty()) continue
            if (segment == "." || segment == "..") return null
            if (segment.contains('\\') || segment.contains('\u0000')) return null
            cleanSegments.add(segment)
        }
        return cleanSegments.joinToString("/")
    }
}
