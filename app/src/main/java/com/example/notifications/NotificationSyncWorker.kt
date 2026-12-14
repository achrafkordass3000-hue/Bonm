package com.example.notifications

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.util.SceneNotificationHelper
import kotlinx.coroutines.CancellationException

class NotificationSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val triggerSource = inputData.getString(KEY_TRIGGER_SOURCE) ?: SOURCE_PERIODIC
        return try {
            NotificationSyncMetadata.initialize(applicationContext)
            SceneNotificationHelper.ensureChannelCreated(applicationContext)

            if (triggerSource == SOURCE_PERIODIC) {
                val pauseReason = NotificationSyncMetadata.getPowerOrDataSaverBlockReason(applicationContext)
                if (pauseReason != null) {
                    NotificationSyncMetadata.recordSyncPaused(
                        context = applicationContext,
                        source = triggerSource,
                        reason = pauseReason
                    )
                    return Result.success()
                }
            }

            if (!NotificationSyncEngine.hasAnyMonitoredSources(applicationContext)) {
                NotificationSyncMetadata.recordSyncCompleted(
                    context = applicationContext,
                    source = triggerSource,
                    newCount = 0,
                    success = true
                )
                return Result.success()
            }

            val result = NotificationSyncEngine.runFullSync(
                context = applicationContext,
                triggerSource = triggerSource,
                force = triggerSource == SOURCE_MANUAL
            )
            if (result.success) {
                Result.success()
            } else if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                Result.failure()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Background notification sync failed (attempt=$runAttemptCount)", e)
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) {
                Result.retry()
            } else {
                NotificationSyncMetadata.recordSyncCompleted(
                    context = applicationContext,
                    source = triggerSource,
                    newCount = 0,
                    success = false
                )
                Result.failure()
            }
        }
    }

    companion object {
        private const val TAG = "NotificationSyncWorker"
        private const val MAX_RETRY_ATTEMPTS = 3
        const val KEY_TRIGGER_SOURCE = "trigger_source"
        const val SOURCE_PERIODIC = "BACKGROUND"
        const val SOURCE_MANUAL = "MANUAL"
    }
}
