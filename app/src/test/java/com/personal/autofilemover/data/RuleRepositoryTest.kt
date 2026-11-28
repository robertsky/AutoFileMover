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

    @Test
    fun loadInternal_dropsCyclicRulesAndUpsertRejectsCycles() {
        val file = File(tempFolder.root, "cyclic_config.json")
        file.writeText(
            """
            {
              "monitoringEnabled": true,
              "rules": [
                {
                  "id": "r1",
                  "sourceDir": "/storage/emulated/0/A",
                  "destinationDir": "/storage/emulated/0/B",
                  "extensions": ["pdf"]
                },
                {
                  "id": "r2",
                  "sourceDir": "/storage/emulated/0/B",
                  "destinationDir": "/storage/emulated/0/A",
                  "extensions": ["pdf"]
                }
              ]
            }
            """.trimIndent()
        )

        val repo = RuleRepository(file)
        assertEquals(1, repo.getConfig().rules.size)
        assertEquals("r1", repo.getConfig().rules.first().id)

        var threw = false
        try {
            repo.upsertRule(
                TransferRule(
                    id = "r2",
                    sourceDir = "/storage/emulated/0/B",
                    destinationDir = "/storage/emulated/0/A",
                    extensions = listOf("pdf")
                )
            )
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun loadInternal_fallsBackToBackupWhenPrimaryConfigCorrupted() {
        val file = File(tempFolder.root, "fallback_config.json")
        val repo = RuleRepository(file)
        val r1 = TransferRule(
            id = "r1",
            sourceDir = "/storage/emulated/0/Download",
            destinationDir = "/storage/emulated/0/Documents/PDFs",
            extensions = listOf("pdf")
        )
        val r2 = TransferRule(
            id = "r2",
            sourceDir = "/storage/emulated/0/Pictures",
            destinationDir = "/storage/emulated/0/Documents/Pics",
            extensions = listOf("jpg")
        )
        repo.upsertRule(r1)
        repo.upsertRule(r2) // Creates fallback_config.json.bak containing r1

        // Corrupt primary config
        file.writeText("{corrupted json")

        val recovered = RuleRepository(file)
        assertEquals(1, recovered.getConfig().rules.size)
        assertEquals("r1", recovered.getConfig().rules.first().id)
    }

    @Test
    fun integrityMac_detectsLocalTamperingAndFallsBackToVerifiedBackup() {
        val testMac = object : IntegrityMac {
            override fun computeTag(data: ByteArray): ByteArray {
                val md = java.security.MessageDigest.getInstance("SHA-256")
                md.update("test-secret".toByteArray())
                return md.digest(data)
            }
        }
        val file = File(tempFolder.root, "mac_config.json")
        val repo = RuleRepository(file, integrityMac = testMac)
        val r1 = TransferRule(
            id = "r1",
            sourceDir = "/storage/emulated/0/Download",
            destinationDir = "/storage/emulated/0/Documents/PDFs",
            extensions = listOf("pdf")
        )
        val r2 = TransferRule(
            id = "r2",
            sourceDir = "/storage/emulated/0/Pictures",
            destinationDir = "/storage/emulated/0/Documents/Pics",
            extensions = listOf("jpg")
        )
        repo.upsertRule(r1)
        repo.upsertRule(r2) // Writes mac_config.json + .mac and .bak + .bak.mac

        // Tamper with primary config.json without updating .mac
        file.writeText(file.readText().replace("Documents/PDFs", "Documents/Tampered"))

        val reloaded = RuleRepository(file, integrityMac = testMac)
        // Must reject tampered primary and fall back to verified backup containing r1 only
        assertEquals(1, reloaded.getConfig().rules.size)
        assertEquals("r1", reloaded.getConfig().rules.first().id)
        assertEquals("/storage/emulated/0/Documents/PDFs", reloaded.getConfig().rules.first().destinationDir)
    }
}
