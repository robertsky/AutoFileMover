package com.personal.autofilemover.engine

import java.net.URLDecoder

/**
 * Converts Android Storage Access Framework (SAF) tree URIs such as:
 *   content://com.android.externalstorage.documents/tree/primary%3ADownload%2FInvoices
 * into real filesystem paths:
 *   /storage/emulated/0/Download/Invoices
 */
object SafPathResolver {
    fun resolveTreeUriString(
        uriString: String,
        primaryStorageRoot: String = "/storage/emulated/0"
    ): String? {
        val marker = "/tree/"
        val idx = uriString.indexOf(marker)
        if (idx < 0) return null

        var docId = uriString.substring(idx + marker.length)
        val documentSegment = docId.indexOf("/document/")
        if (documentSegment >= 0) {
            docId = docId.substring(0, documentSegment)
        }
        val queryIdx = docId.indexOf('?')
        if (queryIdx >= 0) {
            docId = docId.substring(0, queryIdx)
        }

        val decoded = runCatching { URLDecoder.decode(docId, "UTF-8") }.getOrNull() ?: return null
        val colonIdx = decoded.indexOf(':')
        if (colonIdx < 0) return null

        val volume = decoded.substring(0, colonIdx)
        val relativePath = decoded.substring(colonIdx + 1).trimStart('/')
        val cleanPrimary = primaryStorageRoot.trimEnd('/')

        return when {
            volume.equals("primary", ignoreCase = true) -> {
                if (relativePath.isEmpty()) cleanPrimary else "$cleanPrimary/$relativePath"
            }
            volume.equals("home", ignoreCase = true) -> {
                if (relativePath.isEmpty()) "$cleanPrimary/Documents" else "$cleanPrimary/Documents/$relativePath"
            }
            volume.isNotBlank() -> {
                if (relativePath.isEmpty()) "/storage/$volume" else "/storage/$volume/$relativePath"
            }
            else -> null
        }
    }
}
