package com.personal.autofilemover.receiver

import android.app.ForegroundServiceStartNotAllowedException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import com.personal.autofilemover.AutoFileMoverApp
import com.personal.autofilemover.model.LogType
import com.personal.autofilemover.service.FileWatcherService
import com.personal.autofilemover.worker.MaintenanceWorker

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val app = context.applicationContext as? AutoFileMoverApp ?: return
        val config = app.ruleRepository.reload()
        if (config.monitoringEnabled && Environment.isExternalStorageManager()) {
            MaintenanceWorker.schedule(context)
            try {
                FileWatcherService.startOrReload(context)
            } catch (e: Exception) {
                val blockedByFgsRestriction = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                val reason = if (blockedByFgsRestriction) {
                    "Android blocked starting the watcher service on boot (grant Unrestricted Battery or open the app to resume instant watching; periodic scans remain scheduled)."
                } else {
                    "Could not start watcher service on boot: ${e.message ?: e.javaClass.simpleName}"
                }
                app.activityLogRepository.append(LogType.ERROR, reason)
            }
        }
    }
}
