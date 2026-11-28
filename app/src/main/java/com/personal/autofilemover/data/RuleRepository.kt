package com.personal.autofilemover.data

import com.personal.autofilemover.model.AppConfig
import com.personal.autofilemover.model.RetentionUnit
import com.personal.autofilemover.model.TransferRule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class RuleRepository(
    private val storageFile: File,
    private val allowedRoots: List<String> = TransferRule.DEFAULT_ALLOWED_ROOTS,
    private val forbiddenPaths: List<String> = emptyList()
) {
    private val lock = Any()
    private val _config = MutableStateFlow(loadInternal())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    fun getConfig(): AppConfig = _config.value

    fun setMonitoringEnabled(enabled: Boolean): AppConfig = synchronized(lock) {
        val updated = _config.value.copy(monitoringEnabled = enabled)
        saveInternal(updated)
        _config.value = updated
        updated
    }

    fun upsertRule(rule: TransferRule): AppConfig = synchronized(lock) {
        val current = _config.value.rules.toMutableList()
        val index = current.indexOfFirst { it.id == rule.id }
        if (index >= 0) {
            current[index] = rule
        } else {
            current.add(rule)
        }
        val updated = _config.value.copy(rules = current)
        saveInternal(updated)
        _config.value = updated
        updated
    }

    fun deleteRule(ruleId: String): AppConfig = synchronized(lock) {
        val updated = _config.value.copy(rules = _config.value.rules.filterNot { it.id == ruleId })
        saveInternal(updated)
        _config.value = updated
        updated
    }

    fun toggleRuleEnabled(ruleId: String, enabled: Boolean): AppConfig = synchronized(lock) {
        val updatedRules = _config.value.rules.map {
            if (it.id == ruleId) it.copy(enabled = enabled) else it
        }
        val updated = _config.value.copy(rules = updatedRules)
        saveInternal(updated)
        _config.value = updated
        updated
    }

    fun reload(): AppConfig = synchronized(lock) {
        val loaded = loadInternal()
        _config.value = loaded
        loaded
    }

    /**
     * Disables monitoring and every rule in config.json after a backup restore
     * so nothing runs until the user reviews rules and verifies directories.
     */
    fun disableAllForRestore(): AppConfig = synchronized(lock) {
        val loaded = loadInternal()
        val disabled = loaded.copy(
            monitoringEnabled = false,
            rules = loaded.rules.map { it.copy(enabled = false) }
        )
        saveInternal(disabled)
        _config.value = disabled
        disabled
    }

    private fun loadInternal(): AppConfig {
        if (!storageFile.exists()) return AppConfig()
        return runCatching {
            val root = JSONObject(storageFile.readText(Charsets.UTF_8))
            val monitoringEnabled = root.optBoolean("monitoringEnabled", false)
            val rulesJson = root.optJSONArray("rules") ?: JSONArray()
            val rules = buildList {
                for (i in 0 until rulesJson.length()) {
                    val parsed = runCatching {
                        val obj = rulesJson.getJSONObject(i)
                        val extArray = obj.optJSONArray("extensions") ?: JSONArray()
                        val extensions = buildList {
                            for (j in 0 until extArray.length()) {
                                val ext = extArray.optString(j).trim()
                                if (ext.isNotEmpty()) add(ext)
                            }
                        }
                        TransferRule(
                            id = obj.getString("id"),
                            name = obj.optString("name", ""),
                            sourceDir = obj.getString("sourceDir"),
                            destinationDir = obj.getString("destinationDir"),
                            extensions = extensions,
                            transferExistingFiles = obj.optBoolean("transferExistingFiles", false),
                            autoDeleteEnabled = obj.optBoolean("autoDeleteEnabled", false),
                            retentionValue = obj.optInt("retentionValue", 7),
                            retentionUnit = RetentionUnit.fromName(obj.optString("retentionUnit", "DAYS")),
                            enabled = obj.optBoolean("enabled", true),
                            createdAtMillis = obj.optLong("createdAtMillis", 0L)
                        )
                    }.getOrNull() ?: continue

                    if (parsed.validate(allowedRoots = allowedRoots, forbiddenPaths = forbiddenPaths) == null) {
                        add(parsed)
                    }
                }
            }
            AppConfig(monitoringEnabled = monitoringEnabled, rules = rules)
        }.getOrElse { AppConfig() }
    }

    private fun saveInternal(config: AppConfig) {
        storageFile.parentFile?.mkdirs()
        val root = JSONObject().apply {
            put("monitoringEnabled", config.monitoringEnabled)
            val rulesArray = JSONArray()
            for (rule in config.rules) {
                rulesArray.put(
                    JSONObject().apply {
                        put("id", rule.id)
                        put("name", rule.name)
                        put("sourceDir", rule.sourceDir)
                        put("destinationDir", rule.destinationDir)
                        put("extensions", JSONArray(rule.extensions))
                        put("transferExistingFiles", rule.transferExistingFiles)
                        put("autoDeleteEnabled", rule.autoDeleteEnabled)
                        put("retentionValue", rule.retentionValue)
                        put("retentionUnit", rule.retentionUnit.name)
                        put("enabled", rule.enabled)
                        put("createdAtMillis", rule.createdAtMillis)
                    }
                )
            }
            put("rules", rulesArray)
        }
        val serialized = root.toString(2)
        if (storageFile.exists()) {
            runCatching {
                val backupFile = File(storageFile.parentFile, "${storageFile.name}.bak")
                storageFile.copyTo(backupFile, overwrite = true)
            }
        }
        val tmpFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmpFile.writeText(serialized, Charsets.UTF_8)
        if (!tmpFile.renameTo(storageFile)) {
            storageFile.writeText(serialized, Charsets.UTF_8)
            tmpFile.delete()
        }
    }
}
