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
}
