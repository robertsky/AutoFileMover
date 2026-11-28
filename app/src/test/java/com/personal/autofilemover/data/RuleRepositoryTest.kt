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
}
