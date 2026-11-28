package com.personal.autofilemover.data

import com.personal.autofilemover.model.RetentionUnit
import com.personal.autofilemover.model.TransferRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RuleRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun roundTripPersistence_preservesRulesAndMonitoringFlag() {
        val file = File(tempFolder.root, "config.json")
        val repo = RuleRepository(file)

        val rule = TransferRule(
            id = "rule-1",
            name = "PDFs",
            sourceDir = "/storage/emulated/0/Download",
            destinationDir = "/storage/emulated/0/Documents/PDFs",
            extensions = listOf("pdf"),
            transferExistingFiles = true,
            autoDeleteEnabled = true,
            retentionValue = 14,
            retentionUnit = RetentionUnit.DAYS,
            enabled = true,
            createdAtMillis = 1_700_000_000_000L
        )

        repo.setMonitoringEnabled(true)
        repo.upsertRule(rule)

        val reloaded = RuleRepository(file).getConfig()
        assertTrue(reloaded.monitoringEnabled)
        assertEquals(1, reloaded.rules.size)
        assertEquals(rule, reloaded.rules.first())

        repo.toggleRuleEnabled("rule-1", false)
        assertFalse(RuleRepository(file).getConfig().rules.first().enabled)

        repo.deleteRule("rule-1")
        assertTrue(RuleRepository(file).getConfig().rules.isEmpty())
    }

    @Test
    fun loadInternal_skipsMalformedOrUnsafeRulesWithoutDroppingValidOnes() {
        val file = File(tempFolder.root, "mixed_config.json")
        file.writeText(
            """
            {
              "monitoringEnabled": true,
              "rules": [
                {
                  "id": "valid-1",
                  "sourceDir": "/storage/emulated/0/Download",
                  "destinationDir": "/storage/emulated/0/Documents/PDFs",
                  "extensions": ["pdf"]
                },
                {
                  "id": "unsafe-traversal",
                  "sourceDir": "/storage/emulated/0/Download/../etc",
                  "destinationDir": "/storage/emulated/0/Documents/PDFs",
                  "extensions": ["pdf"]
                },
                {
                  "missingRequiredFields": true
                }
              ]
            }
            """.trimIndent()
        )

        val repo = RuleRepository(file)
        val loaded = repo.getConfig()
        assertTrue(loaded.monitoringEnabled)
        assertEquals(1, loaded.rules.size)
        assertEquals("valid-1", loaded.rules.first().id)
    }

    @Test
    fun disableAllForRestore_disablesMonitoringAndAllRules() {
        val file = File(tempFolder.root, "restored_config.json")
        val repo = RuleRepository(file)
        repo.setMonitoringEnabled(true)
        repo.upsertRule(
            TransferRule(
                id = "r1",
                sourceDir = "/storage/emulated/0/Download",
                destinationDir = "/storage/emulated/0/Documents/PDFs",
                extensions = listOf("pdf"),
                enabled = true
            )
        )
        repo.upsertRule(
            TransferRule(
                id = "r2",
                sourceDir = "/storage/emulated/0/Pictures",
                destinationDir = "/storage/emulated/0/Documents/Pics",
                extensions = listOf("jpg"),
                enabled = true
            )
        )

        val disabled = repo.disableAllForRestore()
        assertFalse(disabled.monitoringEnabled)
        assertEquals(2, disabled.rules.size)
        assertTrue(disabled.rules.none { it.enabled })

        // Verify persisted on disk
        val reloaded = RuleRepository(file).getConfig()
        assertFalse(reloaded.monitoringEnabled)
        assertTrue(reloaded.rules.none { it.enabled })
    }
}
