package com.personal.autofilemover.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.personal.autofilemover.AutoFileMoverApp
import com.personal.autofilemover.R
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.ui.MainActivity
import com.personal.autofilemover.worker.MaintenanceWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class FileWatcherService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var watcherManager: FolderWatcherManager
    private var periodicCleanupJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as AutoFileMoverApp
        watcherManager = FolderWatcherManager(
            scope = serviceScope,
            transferEngine = app.transferEngine,
            logRepository = app.activityLogRepository
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_OR_RELOAD
        val app = application as AutoFileMoverApp

        if (action == ACTION_STOP) {
            stopMonitoringInternal()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Environment.isExternalStorageManager()) {
            app.activityLogRepository.append(
                LogType.ERROR,
                "All Files Access permission missing; monitoring paused."
            )
            stopSelf()
            return START_NOT_STICKY
        }

        val config = app.ruleRepository.reload()
        if (!config.monitoringEnabled) {
            stopMonitoringInternal()
            stopSelf()
            return START_NOT_STICKY
        }

        val enabledRules = config.rules.filter { it.enabled }
        val activeFolders = watcherManager.updateRules(config.rules)
        val statusText = if (activeFolders == 0) {
            "Active • No enabled folders to watch"
        } else {
            val folderWord = if (activeFolders == 1) "folder" else "folders"
            val ruleWord = if (enabledRules.size == 1) "rule" else "rules"
            "Watching $activeFolders $folderWord (${enabledRules.size} $ruleWord)"
        }

        startForegroundCompat(buildNotification(statusText))
        MaintenanceWorker.schedule(this)

        // Immediate catch-up scan and cleanup
        serviceScope.launch {
            app.transferEngine.scanAndTransferAll(config.rules)
            app.retentionCleaner.cleanExpiredFiles(config.rules)
        }

        startPeriodicCleanupLoop()
        return START_STICKY
    }

    private fun startPeriodicCleanupLoop() {
        periodicCleanupJob?.cancel()
        periodicCleanupJob = serviceScope.launch {
            val app = application as AutoFileMoverApp
            while (isActive) {
                delay(60_000L)
                if (!Environment.isExternalStorageManager()) continue
                val rules = app.ruleRepository.getConfig().rules
                app.retentionCleaner.cleanExpiredFiles(rules)
            }
        }
    }

    private fun stopMonitoringInternal() {
        periodicCleanupJob?.cancel()
        periodicCleanupJob = null
        watcherManager.stopAll()
        MaintenanceWorker.cancel(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, AutoFileMoverApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("AutoFileMover")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    override fun onDestroy() {
        periodicCleanupJob?.cancel()
        watcherManager.stopAll()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START_OR_RELOAD = "com.personal.autofilemover.ACTION_START_OR_RELOAD"
        const val ACTION_STOP = "com.personal.autofilemover.ACTION_STOP"
        private const val NOTIFICATION_ID = 1001

        fun startOrReload(context: Context) {
            val intent = Intent(context, FileWatcherService::class.java).apply {
                action = ACTION_START_OR_RELOAD
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, FileWatcherService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
