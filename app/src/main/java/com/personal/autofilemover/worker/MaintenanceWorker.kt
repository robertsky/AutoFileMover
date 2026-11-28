package com.personal.autofilemover.worker

import android.content.Context
import android.os.Environment
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.personal.autofilemover.AutoFileMoverApp
import java.util.concurrent.TimeUnit

class MaintenanceWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        if (!Environment.isExternalStorageManager()) {
            return Result.success()
        }
        val app = applicationContext as AutoFileMoverApp
        val config = app.ruleRepository.reload()
        if (!config.monitoringEnabled) {
            return Result.success()
        }

        app.transferEngine.scanAndTransferAll(config.rules)
        app.retentionCleaner.cleanExpiredFiles(config.rules)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "auto_file_mover_maintenance"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<MaintenanceWorker>(
                15,
                TimeUnit.MINUTES
            ).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
