package com.example.core.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.engine.OtaEngine
import com.example.core.persistence.OtaStateStore
import java.util.concurrent.TimeUnit

class OtaCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            val channel = OtaStateStore.getSavedChannel(applicationContext)
            val result = OtaEngine.checkForUpdates(applicationContext, channel = channel)
            if (result is OtaEngine.CheckResult.UpdateFound) {
                OtaEngine.showUpdateAvailableNotification(applicationContext, result.release)
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "PowerOsPeriodicOtaCheck"

        fun schedulePeriodicCheck(context: Context, intervalMinutes: Int = 15, enabled: Boolean = true) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }

            val safeInterval = intervalMinutes.coerceAtLeast(15).toLong()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val periodicRequest = PeriodicWorkRequestBuilder<OtaCheckWorker>(
                safeInterval, TimeUnit.MINUTES,
                5, TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .build()

            wm.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                periodicRequest
            )
        }
    }
}
