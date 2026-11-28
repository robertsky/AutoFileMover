package com.personal.autofilemover.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TransferRuleSecurityTest {
    @get:Rule
    val tempFolder = TemporaryFolder()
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

        // Protected Android/data, Android/obb, Android/media, Android root, and .android_secure
        assertNotNull(
            validRule.copy(destinationDir = "/storage/emulated/0/Android/data/com.example").validate()
        )
        assertNotNull(
            validRule.copy(destinationDir = "/storage/emulated/0/Android/media/com.whatsapp").validate()
        )
        assertNotNull(
            validRule.copy(destinationDir = "/storage/emulated/0/Android").validate()
        )
        assertNotNull(
            validRule.copy(destinationDir = "/storage/emulated/0/.android_secure/data").validate()
        )

        // Path traversal segment
        assertNotNull(
            validRule.copy(destinationDir = "/storage/emulated/0/Download/../../etc").validate()
        )

        // Removable volume Android/data, Android/obb, and Android/media bypasses
        assertNotNull(
            validRule.copy(destinationDir = "/storage/1234-5678/Android/data/com.example").validate()
        )
        assertNotNull(
            validRule.copy(destinationDir = "/storage/1234-5678/Android/obb/com.example").validate()
        )
        assertNotNull(
            validRule.copy(destinationDir = "/storage/1234-5678/Android/media/com.example").validate()
        )

        // Removable volume root, secondary user root/subfolder, and /storage/self alias
        assertNotNull(
            validRule.copy(sourceDir = "/storage/1234-5678").validate()
        )
        assertNotNull(
            validRule.copy(sourceDir = "/storage/emulated/10").validate()
        )
        assertNotNull(
            validRule.copy(sourceDir = "/storage/emulated/10/Download").validate()
        )
        assertNotNull(
            validRule.copy(sourceDir = "/storage/self/primary/Download").validate()
        )

        // Input length and extension count bounds
        assertNotNull(
            validRule.copy(name = "a".repeat(TransferRule.MAX_NAME_LENGTH + 1)).validate()
        )
        assertNotNull(
            validRule.copy(extensions = (1..TransferRule.MAX_EXTENSIONS + 1).map { "e$it" }).validate()
        )
        assertNotNull(
            validRule.copy(extensions = listOf("x".repeat(TransferRule.MAX_EXTENSION_LENGTH + 1))).validate()
        )

        // Valid removable volume subfolder should still be accepted
        assertNull(
            validRule.copy(destinationDir = "/storage/1234-5678/Documents/Archive").validate()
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

    @Test
    fun wouldCreateCycle_handlesDenseDiamondExtensionGraphInPolynomialTime() {
        // 18-layer diamond DAG with 20 extensions would explode under subset-carrying DFS (2^18+ states)
        val allExts = (1..20).map { "ext$it" }
        val rules = mutableListOf<TransferRule>()
        for (i in 0 until 18) {
            val from = "/storage/emulated/0/Node$i"
            val to = "/storage/emulated/0/Node${i + 1}"
            rules.add(
                TransferRule(
                    id = "edge-${i}-a",
                    sourceDir = from,
                    destinationDir = to,
                    extensions = allExts.filterIndexed { idx, _ -> idx != i }
                )
            )
            rules.add(
                TransferRule(
                    id = "edge-${i}-b",
                    sourceDir = from,
                    destinationDir = to,
                    extensions = allExts.filterIndexed { idx, _ -> idx != (i + 1) % allExts.size }
                )
            )
        }
        val closingRule = TransferRule(
            id = "close",
            sourceDir = "/storage/emulated/0/Node18",
            destinationDir = "/storage/emulated/0/Node0",
            extensions = allExts
        )
        assertTrue(TransferRule.wouldCreateCycle(closingRule, rules))

        val nonClosingRule = TransferRule(
            id = "non-close",
            sourceDir = "/storage/emulated/0/Node18",
            destinationDir = "/storage/emulated/0/Node19",
            extensions = allExts
        )
        assertFalse(TransferRule.wouldCreateCycle(nonClosingRule, rules))
    }

    @Test
    fun checkAndCreateMissingDirectories_detectsAndSafelyCreatesWithinAllowedRoot() {
        val allowedRoot = tempFolder.newFolder("storage_root")
        val existingSrc = File(allowedRoot, "Download").apply { mkdirs() }
        val missingDst = File(allowedRoot, "Documents/Invoices")

        val rule = TransferRule(
            sourceDir = existingSrc.absolutePath,
            destinationDir = missingDst.absolutePath,
            extensions = listOf("pdf")
        )

        val before = rule.checkMissingDirectories()
        assertFalse(before.sourceMissing)
        assertTrue(before.destinationMissing)
        assertTrue(before.anyMissing)

        // Creating inside allowed root succeeds
        val result = rule.createMissingDirectories(allowedRoots = listOf(allowedRoot.absolutePath))
        assertTrue(result.isSuccess)
        assertTrue(missingDst.exists() && missingDst.isDirectory)
        assertFalse(rule.checkMissingDirectories().anyMissing)

        // Creating outside allowed root is rejected
        val outsideDir = File(tempFolder.root, "outside_folder")
        val unsafeRule = rule.copy(destinationDir = outsideDir.absolutePath)
        val blocked = unsafeRule.createMissingDirectories(allowedRoots = listOf(allowedRoot.absolutePath))
        assertTrue(blocked.isFailure)
        assertFalse(outsideDir.exists())
    }
}
