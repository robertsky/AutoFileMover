package com.personal.autofilemover.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafPathResolverTest {
    @Test
    fun resolveTreeUriString_handlesPrimaryHomeAndExternalVolumes() {
        assertEquals(
            "/storage/emulated/0/Download/Invoices",
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FInvoices"
            )
        )
        assertEquals(
            "/storage/emulated/0/Documents/Temp Folder",
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/home%3ATemp%20Folder"
            )
        )
        assertEquals(
            "/storage/1234-5678/DCIM",
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/1234-5678%3ADCIM"
            )
        )
        assertNull(SafPathResolver.resolveTreeUriString("content://invalid/uri"))
    }

    @Test
    fun resolveTreeUriString_preservesPlusSignLiterally() {
        assertEquals(
            "/storage/emulated/0/Download/A+B",
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FA+B"
            )
        )
    }

    @Test
    fun resolveTreeUriString_rejectsUntrustedAuthorityAndTraversal() {
        assertNull(
            SafPathResolver.resolveTreeUriString(
                "content://com.evil.provider/tree/primary%3ADownload"
            )
        )
        assertNull(
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/primary%3ADownload%2F..%2F..%2Fdata"
            )
        )
        assertNull(
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/..%2Fetc%3Afoo"
            )
        )
        assertNull(
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/primary%3ADownload%00evil"
            )
        )
        assertNull(
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/primary%3A%ZZ"
            )
        )
        assertNull(
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/emulated%3A0%2FDownload"
            )
        )
        assertNull(
            SafPathResolver.resolveTreeUriString(
                "content://com.android.externalstorage.documents/tree/self%3Aprimary%2FDownload"
            )
        )
    }
}
