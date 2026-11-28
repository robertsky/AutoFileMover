package com.personal.autofilemover.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferRuleSecurityTest {
    @Test
    fun validate_rejectsProtectedAndOutOfBoundsPaths() {
        val validRule = TransferRule(
            sourceDir = "/storage/emulated/0/Download",
            destinationDir = "/storage/emulated/0/Documents/Invoices",
            extensions = listOf("pdf")
        )
        assertNull(validRule.validate())

        // Storage root itself
        assertNotNull(
            validRule.copy(sourceDir = "/storage/emulated/0").validate()
        )

        // App private directory / outside external storage
        assertNotNull(
            validRule.copy(sourceDir = "/data/user/0/com.personal.autofilemover/files").validate()
        )

        // Protected Android/data folder
        assertNotNull(
            validRule.copy(destinationDir = "/storage/emulated/0/Android/data/com.example").validate()
        )

        // Path traversal segment
        assertNotNull(
            validRule.copy(destinationDir = "/storage/emulated/0/Download/../../etc").validate()
        )
    }

    @Test
    fun wouldCreateCycle_detectsDirectAndTransitiveLoops() {
        val ruleAB = TransferRule(
            id = "1",
            sourceDir = "/storage/emulated/0/A",
            destinationDir = "/storage/emulated/0/B",
            extensions = listOf("pdf")
        )
        val ruleBC = TransferRule(
            id = "2",
            sourceDir = "/storage/emulated/0/B",
            destinationDir = "/storage/emulated/0/C",
            extensions = listOf("*")
        )

        // Direct loop B -> A for pdf
        val directLoop = TransferRule(
            id = "3",
            sourceDir = "/storage/emulated/0/B",
            destinationDir = "/storage/emulated/0/A",
            extensions = listOf("pdf")
        )
        assertTrue(TransferRule.wouldCreateCycle(directLoop, listOf(ruleAB)))

        // Transitive loop C -> A for pdf (A -> B [pdf] -> C [*] -> A [pdf])
        val transitiveLoop = TransferRule(
            id = "4",
            sourceDir = "/storage/emulated/0/C",
            destinationDir = "/storage/emulated/0/A",
            extensions = listOf("pdf")
        )
        assertTrue(TransferRule.wouldCreateCycle(transitiveLoop, listOf(ruleAB, ruleBC)))

        // Disjoint extensions B -> A for jpg should NOT be a cycle with A -> B for pdf
        val disjoint = TransferRule(
            id = "5",
            sourceDir = "/storage/emulated/0/B",
            destinationDir = "/storage/emulated/0/A",
            extensions = listOf("jpg")
        )
        assertFalse(TransferRule.wouldCreateCycle(disjoint, listOf(ruleAB)))
    }
}
