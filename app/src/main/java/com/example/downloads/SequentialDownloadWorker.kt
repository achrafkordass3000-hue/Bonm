package com.example.downloads

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.local.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Fallback WorkManager wrapper around [SequentialDownloadEngine].
 * Used only if Android 12+ restricts starting [SequentialDownloadService] directly from a background state.
 */
class SequentialDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "SequentialDownloadWrk"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val db = AppDatabase.getInstance(applicationContext)
        val downloadDao = db.downloadDao()

        runCatching {
            setForeground(
                DownloadNotificationHelper.buildForegroundInfo(
                    context = applicationContext,
                    title = "Preparing downloads...",
                    subtitle = "Checking download queue",
                    progressPercent = 0,
                    indeterminate = true
                )
            )
        }.onFailure { err ->
            Log.w(TAG, "Worker foreground promotion warning: ${err.message}")
        }

        val engine = SequentialDownloadEngine(
            context = applicationContext,
            isStopped = { isStopped },
            onNotificationUpdate = { title, subtitle, progress, indeterminate ->
                runCatching {
                    setForeground(
                        DownloadNotificationHelper.buildForegroundInfo(
                            context = applicationContext,
                            title = title,
                            subtitle = subtitle,
                            progressPercent = progress,
                            indeterminate = indeterminate
                        )
                    )
                }.onFailure {
                    DownloadNotificationHelper.updateOngoingNotification(
                        context = applicationContext,
                        title = title,
                        subtitle = subtitle,
                        progressPercent = progress,
                        indeterminate = indeterminate
                    )
                }
            }
        )

        try {
            engine.runSequentialQueueLoop()
            Result.success()
        } catch (ce: CancellationException) {
            DownloadQueueController.abortAllActiveDownloads()
            withContext(NonCancellable) {
                downloadDao.recoverInterruptedDownloads()
            }
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected sequential worker failure: ${t.message}", t)
            withContext(NonCancellable) {
                downloadDao.recoverInterruptedDownloads()
            }
            Result.retry()
        }
    }
}
