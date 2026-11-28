package com.personal.autofilemover.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.personal.autofilemover.AutoFileMoverApp
import com.personal.autofilemover.engine.FileMatcher
import com.personal.autofilemover.engine.SafPathResolver
import com.personal.autofilemover.model.ActivityLogEntry
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.model.MissingDirectories
import com.personal.autofilemover.model.RetentionUnit
import com.personal.autofilemover.model.TransferRule
import com.personal.autofilemover.service.FileWatcherService
import com.personal.autofilemover.worker.MaintenanceWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val permissionRefreshTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val app = application as AutoFileMoverApp

        setContent {
            MaterialTheme {
                val refreshTick by permissionRefreshTick
                MainScreen(
                    app = app,
                    refreshTick = refreshTick,
                    onRequestAllFilesAccess = { openAllFilesAccessSettings() },
                    onRequestBatteryExemption = { openBatteryOptimizationSettings() },
                    isIgnoringBatteryOptimizations = { isBatteryOptimizationIgnored() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        permissionRefreshTick.intValue++
    }

    private fun openAllFilesAccessSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    private fun openBatteryOptimizationSettings() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        return pm?.isIgnoringBatteryOptimizations(packageName) == true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(
    app: AutoFileMoverApp,
    refreshTick: Int,
    onRequestAllFilesAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    isIgnoringBatteryOptimizations: () -> Boolean
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    val config by app.ruleRepository.config.collectAsState()
    val logs by app.activityLogRepository.entries.collectAsState()

    val hasAllFilesAccess = remember(refreshTick) { Environment.isExternalStorageManager() }
    val hasNotificationPermission = remember(refreshTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val batteryIgnored = remember(refreshTick) { isIgnoringBatteryOptimizations() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // onResume / state check handles UI refresh
    }

    var editingRule by remember { mutableStateOf<TransferRule?>(null) }
    var showRuleDialog by remember { mutableStateOf(false) }
    var dirCheckTick by remember { mutableIntStateOf(0) }
    var restorePending by remember(refreshTick) { mutableStateOf(app.isRestorePending()) }
    var missingDirPrompt by remember { mutableStateOf<Pair<TransferRule, Boolean>?>(null) }
    val allowedRoots = app.allowedRoots
    val forbiddenPaths = app.forbiddenPaths

    val missingDirMap = remember(config.rules, hasAllFilesAccess, refreshTick, dirCheckTick) {
        if (!hasAllFilesAccess) {
            emptyMap()
        } else {
            config.rules.associate { it.id to it.checkMissingDirectories() }
        }
    }
    val rulesWithMissingDirs = config.rules.filter { missingDirMap[it.id]?.anyMissing == true }

    fun syncService(monitoringEnabled: Boolean) {
        if (monitoringEnabled && Environment.isExternalStorageManager()) {
            FileWatcherService.startOrReload(context)
        } else {
            FileWatcherService.stop(context)
            MaintenanceWorker.cancel(context)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AutoFileMover") },
                actions = {
                    TextButton(
                        enabled = hasAllFilesAccess && config.rules.isNotEmpty(),
                        onClick = {
                            scope.launch {
                                val moved = withContext(Dispatchers.IO) {
                                    app.transferEngine.scanAndTransferAll(
                                        config.rules,
                                        forceIncludeExisting = true
                                    )
                                }
                                Toast.makeText(
                                    context,
                                    "Scan complete: $moved file(s) moved",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ) {
                        Text("Scan")
                    }
                    TextButton(
                        enabled = hasAllFilesAccess && config.rules.isNotEmpty(),
                        onClick = {
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) {
                                    app.retentionCleaner.cleanExpiredFiles(config.rules)
                                }
                                Toast.makeText(
                                    context,
                                    "Cleanup complete: $deleted file(s) deleted",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    ) {
                        Text("Clean")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    editingRule = null
                    showRuleDialog = true
                }
            ) {
                Text("+", style = MaterialTheme.typography.headlineSmall)
            }
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!hasAllFilesAccess || !hasNotificationPermission || !batteryIgnored) {
                item {
                    PermissionsCard(
                        hasAllFilesAccess = hasAllFilesAccess,
                        hasNotificationPermission = hasNotificationPermission,
                        batteryIgnored = batteryIgnored,
                        onGrantAllFiles = onRequestAllFilesAccess,
                        onGrantNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onIgnoreBattery = onRequestBatteryExemption
                    )
                }
            }

            if (restorePending) {
                item {
                    RestoreReviewCard(
                        hasAllFilesAccess = hasAllFilesAccess,
                        missingRuleCount = rulesWithMissingDirs.size,
                        onReviewFirstMissing = {
                            rulesWithMissingDirs.firstOrNull()?.let { rule ->
                                missingDirPrompt = rule to false
                            }
                        },
                        onCreateAllMissing = {
                            var createdCount = 0
                            var failedCount = 0
                            for (rule in rulesWithMissingDirs) {
                                val res = rule.createMissingDirectories(
                                    allowedRoots = allowedRoots,
                                    forbiddenPaths = forbiddenPaths
                                )
                                if (res.isSuccess) createdCount++ else failedCount++
                            }
                            dirCheckTick++
                            val msg = if (failedCount == 0) {
                                "Created missing folder(s) for $createdCount rule(s)"
                            } else {
                                "Created for $createdCount rule(s); $failedCount failed"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        },
                        onDismiss = {
                            app.clearRestorePending()
                            restorePending = false
                        }
                    )
                }
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Background Monitoring",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            val enabledCount = config.rules.count { it.enabled }
                            val subtitle = when {
                                !hasAllFilesAccess -> "Grant All Files Access first"
                                config.monitoringEnabled -> "Active • $enabledCount enabled rule(s)"
                                else -> "Paused"
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = config.monitoringEnabled,
                            enabled = hasAllFilesAccess,
                            onCheckedChange = { enabled ->
                                app.ruleRepository.setMonitoringEnabled(enabled)
                                syncService(enabled)
                            }
                        )
                    }
                }
            }

            item {
                Text(
                    text = "Transfer Rules (${config.rules.size})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            if (config.rules.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Text(
                            text = "No rules yet. Tap + to specify a source folder, file types, destination folder, and optional auto-delete retention.",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            } else {
                items(config.rules, key = { it.id }) { rule ->
                    val missingDirs = missingDirMap[rule.id] ?: MissingDirectories(false, false)
                    RuleCard(
                        rule = rule,
                        missingDirs = missingDirs,
                        canTransferExisting = hasAllFilesAccess && !missingDirs.anyMissing,
                        onToggle = { enabled ->
                            if (enabled && hasAllFilesAccess && rule.checkMissingDirectories().anyMissing) {
                                missingDirPrompt = rule to true
                            } else {
                                val updated = app.ruleRepository.toggleRuleEnabled(rule.id, enabled)
                                if (updated.monitoringEnabled) syncService(true)
                            }
                        },
                        onFixDirectories = {
                            missingDirPrompt = rule to false
                        },
                        onTransferExisting = {
                            scope.launch {
                                val moved = withContext(Dispatchers.IO) {
                                    app.transferEngine.scanAndTransferRule(
                                        rule,
                                        forceIncludeExisting = true,
                                        ignoreDisabled = true
                                    )
                                }
                                Toast.makeText(
                                    context,
                                    "Transferred $moved existing file(s)",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onEdit = {
                            editingRule = rule
                            showRuleDialog = true
                        },
                        onDelete = {
                            val updated = app.ruleRepository.deleteRule(rule.id)
                            if (updated.monitoringEnabled) syncService(true)
                        }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent Activity",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (logs.isNotEmpty()) {
                        TextButton(onClick = { app.activityLogRepository.clear() }) {
                            Text("Clear")
                        }
                    }
                }
            }

            if (logs.isEmpty()) {
                item {
                    Text(
                        text = "No activity recorded yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 80.dp)
                    )
                }
            } else {
                items(logs.take(25)) { entry ->
                    ActivityLogRow(entry)
                }
                item {
                    Spacer(modifier = Modifier.height(80.dp))
                }
            }
        }
    }

    if (showRuleDialog) {
        RuleEditorDialog(
            initialRule = editingRule,
            existingRules = config.rules,
            allowedRoots = allowedRoots,
            forbiddenPaths = forbiddenPaths,
            onDismiss = { showRuleDialog = false },
            onSave = { rule ->
                val result = runCatching { app.ruleRepository.upsertRule(rule) }
                val updated = result.getOrElse { err ->
                    return@RuleEditorDialog err.message ?: "Failed to save rule."
                }
                if (updated.monitoringEnabled) {
                    syncService(true)
                }
                if (rule.transferExistingFiles && hasAllFilesAccess) {
                    scope.launch {
                        val moved = withContext(Dispatchers.IO) {
                            app.transferEngine.scanAndTransferRule(
                                rule,
                                forceIncludeExisting = true,
                                ignoreDisabled = true
                            )
                        }
                        if (moved > 0) {
                            Toast.makeText(
                                context,
                                "Transferred $moved existing file(s)",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                showRuleDialog = false
                dirCheckTick++
                null
            }
        )
    }

    missingDirPrompt?.let { (rule, enableAfterCreate) ->
        val missingDirs = rule.checkMissingDirectories()
        MissingDirectoriesDialog(
            rule = rule,
            missingDirs = missingDirs,
            onCreateDirectories = {
                val result = rule.createMissingDirectories(
                    allowedRoots = allowedRoots,
                    forbiddenPaths = forbiddenPaths
                )
                if (result.isSuccess) {
                    dirCheckTick++
                    if (enableAfterCreate) {
                        val updated = app.ruleRepository.toggleRuleEnabled(rule.id, true)
                        if (updated.monitoringEnabled) syncService(true)
                    }
                    Toast.makeText(context, "Missing folder(s) created", Toast.LENGTH_SHORT).show()
                    missingDirPrompt = null
                } else {
                    Toast.makeText(
                        context,
                        result.exceptionOrNull()?.message ?: "Failed to create folder(s)",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onEditRule = {
                missingDirPrompt = null
                editingRule = rule
                showRuleDialog = true
            },
            onDismiss = { missingDirPrompt = null }
        )
    }
}

@Composable
private fun PermissionsCard(
    hasAllFilesAccess: Boolean,
    hasNotificationPermission: Boolean,
    batteryIgnored: Boolean,
    onGrantAllFiles: () -> Unit,
    onGrantNotifications: () -> Unit,
    onIgnoreBattery: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Setup Required",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (!hasAllFilesAccess) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "All Files Access (required to watch & move files)",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = onGrantAllFiles) { Text("Grant") }
                }
            }
            if (!hasNotificationPermission) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Notifications (shows active monitoring status)",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(onClick = onGrantNotifications) { Text("Allow") }
                }
            }
            if (!batteryIgnored) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Unrestricted Battery (recommended so Pixel keeps watching)",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(onClick = onIgnoreBattery) { Text("Allow") }
                }
            }
        }
    }
}

@Composable
private fun RestoreReviewCard(
    hasAllFilesAccess: Boolean,
    missingRuleCount: Int,
    onReviewFirstMissing: () -> Unit,
    onCreateAllMissing: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Backup Restored — Rules Paused",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            val description = when {
                !hasAllFilesAccess ->
                    "Your rules were restored and disabled for safety. Grant All Files Access to check whether the folders exist on this device."
                missingRuleCount > 0 ->
                    "Your rules were restored and disabled for safety. $missingRuleCount rule(s) reference missing folders — update or create them before enabling."
                else ->
                    "Your rules were restored and disabled for safety. All referenced folders exist; re-enable your rules and monitoring when ready."
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (hasAllFilesAccess && missingRuleCount > 0) {
                    TextButton(onClick = onReviewFirstMissing) { Text("Review") }
                    TextButton(onClick = onCreateAllMissing) { Text("Create All") }
                }
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun MissingDirectoriesDialog(
    rule: TransferRule,
    missingDirs: MissingDirectories,
    onCreateDirectories: () -> Unit,
    onEditRule: () -> Unit,
    onDismiss: () -> Unit
) {
    val missingDetails = buildList {
        if (missingDirs.sourceMissing) add("Source: ${rule.sourceDir}")
        if (missingDirs.destinationMissing) add("Destination: ${rule.destinationDir}")
    }.joinToString("\n")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Missing Folder(s)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "The rule \"${rule.displayTitle()}\" points to folder(s) that do not exist on this device:",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = missingDetails,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = "Would you like to create the missing folder(s) or update the rule paths?",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = {
            Button(onClick = onCreateDirectories) {
                Text("Create Folder(s)")
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onEditRule) { Text("Update Rule") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun RuleCard(
    rule: TransferRule,
    missingDirs: MissingDirectories,
    canTransferExisting: Boolean,
    onToggle: (Boolean) -> Unit,
    onFixDirectories: () -> Unit,
    onTransferExisting: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = rule.displayTitle(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = rule.enabled,
                    onCheckedChange = onToggle
                )
            }

            val extDisplay = rule.extensions.joinToString(", ") {
                if (it == "*") "All files (*)" else ".$it"
            }
            Text("Types: $extDisplay", style = MaterialTheme.typography.bodySmall)
            Text("From: ${rule.sourceDir}", style = MaterialTheme.typography.bodySmall)
            Text("To: ${rule.destinationDir}", style = MaterialTheme.typography.bodySmall)
            Text(
                text = if (rule.transferExistingFiles) {
                    "Scope: Existing + new files"
                } else {
                    "Scope: New files only"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val retentionText = if (rule.autoDeleteEnabled) {
                "Auto-delete in destination: After ${rule.retentionValue} ${rule.retentionUnit.label.lowercase()}"
            } else {
                "Auto-delete in destination: Off"
            }
            Text(
                text = retentionText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (missingDirs.anyMissing) {
                val missingLabel = when {
                    missingDirs.sourceMissing && missingDirs.destinationMissing ->
                        "Missing source and destination folders"
                    missingDirs.sourceMissing ->
                        "Missing source folder"
                    else ->
                        "Missing destination folder"
                }
                Text(
                    text = "⚠ $missingLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (missingDirs.anyMissing) {
                    TextButton(onClick = onFixDirectories) {
                        Text("Fix Folders")
                    }
                }
                TextButton(
                    enabled = canTransferExisting,
                    onClick = onTransferExisting
                ) {
                    Text("Move Existing")
                }
                TextButton(onClick = onEdit) { Text("Edit") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun ActivityLogRow(entry: ActivityLogEntry) {
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    val timeText = formatter.format(Date(entry.timestampMillis))
    val tag = when (entry.type) {
        LogType.MOVED -> "[MOVED]"
        LogType.DELETED -> "[DELETED]"
        LogType.ERROR -> "[ERROR]"
        LogType.INFO -> "[INFO]"
    }
    Text(
        text = "$timeText $tag ${entry.message}",
        style = MaterialTheme.typography.bodySmall,
        color = if (entry.type == LogType.ERROR) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    )
}

@Composable
private fun RuleEditorDialog(
    initialRule: TransferRule?,
    existingRules: List<TransferRule>,
    allowedRoots: List<String>,
    forbiddenPaths: List<String>,
    onDismiss: () -> Unit,
    onSave: (TransferRule) -> String?
) {
    val primaryRoot = remember { Environment.getExternalStorageDirectory().absolutePath }

    var name by remember { mutableStateOf(initialRule?.name ?: "") }
    var sourceDir by remember { mutableStateOf(initialRule?.sourceDir ?: "$primaryRoot/Download") }
    var destDir by remember { mutableStateOf(initialRule?.destinationDir ?: "$primaryRoot/Documents") }
    var extensionsRaw by remember {
        mutableStateOf(initialRule?.extensions?.joinToString(", ") ?: "pdf")
    }
    var transferExistingFiles by remember {
        mutableStateOf(initialRule?.transferExistingFiles ?: false)
    }
    var autoDeleteEnabled by remember { mutableStateOf(initialRule?.autoDeleteEnabled ?: false) }
    var retentionValueText by remember {
        mutableStateOf((initialRule?.retentionValue ?: 7).toString())
    }
    var retentionUnit by remember { mutableStateOf(initialRule?.retentionUnit ?: RetentionUnit.DAYS) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val sourcePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val resolved = SafPathResolver.resolveTreeUriString(uri.toString(), primaryRoot)
            if (resolved != null) {
                sourceDir = resolved
                errorMessage = null
            } else {
                errorMessage = "Could not resolve picked folder path. Please enter path manually."
            }
        }
    }

    val destPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val resolved = SafPathResolver.resolveTreeUriString(uri.toString(), primaryRoot)
            if (resolved != null) {
                destDir = resolved
                errorMessage = null
            } else {
                errorMessage = "Could not resolve picked folder path. Please enter path manually."
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialRule == null) "New Transfer Rule" else "Edit Transfer Rule") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(TransferRule.MAX_NAME_LENGTH) },
                    label = { Text("Rule Name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = sourceDir,
                        onValueChange = { sourceDir = it },
                        label = { Text("Source (Target) Folder") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    OutlinedButton(onClick = { sourcePicker.launch(null) }) {
                        Text("Pick")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = destDir,
                        onValueChange = { destDir = it },
                        label = { Text("Destination Folder") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    OutlinedButton(onClick = { destPicker.launch(null) }) {
                        Text("Pick")
                    }
                }

                OutlinedTextField(
                    value = extensionsRaw,
                    onValueChange = { extensionsRaw = it },
                    label = { Text("File Types (e.g. pdf, jpg, png or *)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Transfer existing files",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Also move matching files already in source folder",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = transferExistingFiles,
                        onCheckedChange = { transferExistingFiles = it }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Auto-delete in destination",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Switch(
                        checked = autoDeleteEnabled,
                        onCheckedChange = { autoDeleteEnabled = it }
                    )
                }

                if (autoDeleteEnabled) {
                    OutlinedTextField(
                        value = retentionValueText,
                        onValueChange = { input ->
                            retentionValueText = input.filter { it.isDigit() }
                        },
                        label = { Text("Delete after") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RetentionUnit.entries.forEach { unit ->
                            FilterChip(
                                selected = retentionUnit == unit,
                                onClick = { retentionUnit = unit },
                                label = { Text(unit.label) }
                            )
                        }
                    }
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedExtensions = FileMatcher.parseExtensions(extensionsRaw)
                    val retentionValue = retentionValueText.toIntOrNull() ?: 0
                    val candidate = TransferRule(
                        id = initialRule?.id ?: java.util.UUID.randomUUID().toString(),
                        name = name.trim(),
                        sourceDir = sourceDir.trim(),
                        destinationDir = destDir.trim(),
                        extensions = parsedExtensions,
                        transferExistingFiles = transferExistingFiles,
                        autoDeleteEnabled = autoDeleteEnabled,
                        retentionValue = if (autoDeleteEnabled) retentionValue else (initialRule?.retentionValue ?: 7),
                        retentionUnit = retentionUnit,
                        enabled = initialRule?.enabled ?: true,
                        createdAtMillis = initialRule?.createdAtMillis ?: System.currentTimeMillis()
                    )
                    val validationError = candidate.validate(
                        allowedRoots = allowedRoots,
                        forbiddenPaths = forbiddenPaths
                    )
                    if (validationError != null) {
                        errorMessage = validationError
                    } else if (TransferRule.wouldCreateCycle(candidate, existingRules)) {
                        errorMessage = "This rule would create a transfer loop with existing rules."
                    } else {
                        val saveError = onSave(candidate)
                        if (saveError != null) {
                            errorMessage = saveError
                        }
                    }
                }
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
