package com.personal.autofilemover.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Environment
import com.personal.autofilemover.AutoFileMoverApp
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
            FileWatcherService.startOrReload(context)
            MaintenanceWorker.schedule(context)
        }
    }
}
