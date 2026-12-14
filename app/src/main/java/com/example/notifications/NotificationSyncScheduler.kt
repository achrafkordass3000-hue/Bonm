package com.example.notifications

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

object NotificationSyncScheduler {
    private const val TAG = "NotificationSyncSched"
    const val UNIQUE_PERIODIC_WORK_NAME = "goony_periodic_scene_monitor"
    const val PERIODIC_INTERVAL_MINUTES = 45L
    private const val PERIODIC_FLEX_MINUTES = 15L

    fun ensurePeriodicSyncScheduled(context: Context, updateExisting: Boolean = false) {
        runCatching {
            NotificationSyncMetadata.initialize(context)
            val usePowerGuard = NotificationSyncMetadata.state.value.smartPowerGuardEnabled
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresBatteryNotLow(usePowerGuard)
                .build()

            val periodicRequest = PeriodicWorkRequestBuilder<NotificationSyncWorker>(
                PERIODIC_INTERVAL_MINUTES,
                TimeUnit.MINUTES,
                PERIODIC_FLEX_MINUTES,
                TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5L, TimeUnit.MINUTES)
                .setInputData(
                    workDataOf(
                        NotificationSyncWorker.KEY_TRIGGER_SOURCE to NotificationSyncWorker.SOURCE_PERIODIC
                    )
                )
                .addTag(UNIQUE_PERIODIC_WORK_NAME)
                .build()

            val policy = if (updateExisting) {
                ExistingPeriodicWorkPolicy.UPDATE
            } else {
                ExistingPeriodicWorkPolicy.KEEP
            }
            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK_NAME,
                policy,
                periodicRequest
            )
        }.onFailure { err ->
            Log.e(TAG, "Failed to enqueue periodic notification sync", err)
        }
    }
}
