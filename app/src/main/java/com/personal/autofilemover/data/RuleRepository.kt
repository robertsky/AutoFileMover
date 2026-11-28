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
    private val forbiddenPaths: List<String> = emptyList(),
    private val integrityMac: IntegrityMac? = null,
    requireIntegrityMac: Boolean = (integrityMac != null)
) {
    private val lock = Any()
    @Volatile
    private var primaryFileCorrupted: Boolean = false
    @Volatile
    private var enforceIntegrityMac: Boolean = requireIntegrityMac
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
        val validationError = rule.validate(allowedRoots = allowedRoots, forbiddenPaths = forbiddenPaths)
        require(validationError == null) { validationError ?: "Invalid transfer rule." }

        val current = _config.value.rules.toMutableList()
        require(!TransferRule.wouldCreateCycle(rule, current)) {
            "This rule would create a transfer loop with existing rules."
        }

        val index = current.indexOfFirst { it.id == rule.id }
        if (index >= 0) {
            current[index] = rule
        } else {
            require(current.size < MAX_RULES) { "Maximum number of rules ($MAX_RULES) reached." }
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
        val backupFile = File(storageFile.parentFile, "${storageFile.name}.bak")
        if (storageFile.exists()) {
            val primary = parseConfigFile(storageFile)
            if (primary != null) {
                primaryFileCorrupted = false
                val mac = integrityMac
                if (mac != null && !macFileFor(storageFile).exists()) {
                    runCatching {
                        writeMacSidecar(storageFile, storageFile.readBytes(), mac)
                        enforceIntegrityMac = true
                    }
                }
                return primary
            }
            primaryFileCorrupted = true
            // Fall back to last known good backup if primary config is corrupted
            if (backupFile.exists()) {
                parseConfigFile(backupFile)?.let { return it }
            }
            return AppConfig()
        }
        primaryFileCorrupted = false
        if (backupFile.exists()) {
            parseConfigFile(backupFile)?.let { return it }
        }
        return AppConfig()
    }

    private fun macFileFor(file: File): File = File(file.parentFile, "${file.name}.mac")

    private fun writeMacSidecar(targetFile: File, data: ByteArray, mac: IntegrityMac) {
        val tag = mac.computeTag(data)
        val macFile = macFileFor(targetFile)
        val tmpMac = File(targetFile.parentFile, "${macFile.name}.tmp")
        tmpMac.writeBytes(tag)
        if (!tmpMac.renameTo(macFile)) {
            macFile.writeBytes(tag)
            tmpMac.delete()
        }
    }

    private fun parseConfigFile(file: File): AppConfig? {
        if (!file.exists() || file.length() > MAX_CONFIG_BYTES) return null
        return runCatching {
            val bytes = file.readBytes()
            val mac = integrityMac
            if (mac != null) {
                val sidecar = macFileFor(file)
                if (!sidecar.exists()) {
                    if (enforceIntegrityMac) {
                        return null
                    }
                } else {
                    val expectedTag = sidecar.readBytes()
                    if (!mac.verifyTag(bytes, expectedTag)) {
                        return null
                    }
                }
            }
            val root = JSONObject(bytes.toString(Charsets.UTF_8))
            val monitoringEnabled = root.optBoolean("monitoringEnabled", false)
            val rulesJson = root.optJSONArray("rules") ?: JSONArray()
            val rules = mutableListOf<TransferRule>()
            val count = minOf(rulesJson.length(), MAX_RULES)
            for (i in 0 until count) {
                val parsed = runCatching {
                    val obj = rulesJson.getJSONObject(i)
                    val extArray = obj.optJSONArray("extensions") ?: JSONArray()
                    val extensions = buildList {
                        val extCount = minOf(extArray.length(), MAX_EXTENSIONS_PER_RULE)
                        for (j in 0 until extCount) {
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

                if (parsed.validate(allowedRoots = allowedRoots, forbiddenPaths = forbiddenPaths) == null &&
                    !TransferRule.wouldCreateCycle(parsed, rules)
                ) {
                    rules.add(parsed)
                }
            }
            AppConfig(monitoringEnabled = monitoringEnabled, rules = rules)
        }.getOrNull()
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
        val serializedBytes = serialized.toByteArray(Charsets.UTF_8)
        // Compute MAC before mutating storageFile so MAC failures never leave config.json unsigned
        val computedTag = integrityMac?.computeTag(serializedBytes)

        if (storageFile.exists() && !primaryFileCorrupted) {
            runCatching {
                val backupFile = File(storageFile.parentFile, "${storageFile.name}.bak")
                storageFile.copyTo(backupFile, overwrite = true)
                val primaryMac = macFileFor(storageFile)
                if (primaryMac.exists()) {
                    primaryMac.copyTo(macFileFor(backupFile), overwrite = true)
                }
            }
        }
        val tmpFile = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmpFile.writeBytes(serializedBytes)
        if (!tmpFile.renameTo(storageFile)) {
            storageFile.writeBytes(serializedBytes)
            tmpFile.delete()
        }
        if (computedTag != null) {
            val macFile = macFileFor(storageFile)
            val tmpMac = File(storageFile.parentFile, "${macFile.name}.tmp")
            tmpMac.writeBytes(computedTag)
            if (!tmpMac.renameTo(macFile)) {
                macFile.writeBytes(computedTag)
                tmpMac.delete()
            }
            enforceIntegrityMac = true
        }
        primaryFileCorrupted = false
    }

    companion object {
        private const val MAX_CONFIG_BYTES = 2L * 1024 * 1024
        private const val MAX_RULES = 200
        private const val MAX_EXTENSIONS_PER_RULE = 100
    }
}
