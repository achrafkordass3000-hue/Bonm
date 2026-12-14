package com.example.downloads

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import com.example.data.local.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Dedicated Android Foreground Service (`foregroundServiceType="dataSync"`)
 * executing [SequentialDownloadEngine] strictly 1 download at a time in FIFO order.
 *
 * Unlike WorkManager-only scheduling, this service starts immediately when the user
 * queues a scene, maintains a live ongoing notification, avoids WorkManager retry-chain
 * stalls, and shuts itself down cleanly as soon as the queue drains.
 */
class SequentialDownloadService : Service() {

    companion object {
        private const val TAG = "SequentialDownloadSvc"
        const val ACTION_START_OR_KICK = "com.example.downloads.ACTION_START_OR_KICK"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isProcessing = AtomicBoolean(false)
    private val needsRescan = AtomicBoolean(false)
    private val isShuttingDown = AtomicBoolean(false)
    private val isInForeground = AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        promoteToForegroundImmediate(
            title = "Preparing downloads...",
            subtitle = "Starting download service"
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 12/14/15 requires startForeground() promptly after startForegroundService()
        promoteToForegroundImmediate(
            title = "Scene Downloads",
            subtitle = "Checking download queue..."
        )
        kickQueueProcessing()
        return START_NOT_STICKY
    }

    private fun promoteToForegroundImmediate(title: String, subtitle: String) {
        if (isInForeground.get()) return
        runCatching {
            val notification = DownloadNotificationHelper.buildForegroundNotification(
                context = applicationContext,
                title = title,
                subtitle = subtitle,
                progressPercent = 0,
                indeterminate = true
            )
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                DownloadNotificationHelper.FOREGROUND_NOTIFICATION_ID,
                notification,
                serviceType
            )
            isInForeground.set(true)
        }.onFailure { err ->
            Log.e(TAG, "Failed to promote SequentialDownloadService to foreground: ${err.message}", err)
        }
    }

    private fun kickQueueProcessing() {
        needsRescan.set(true)
        if (!isProcessing.compareAndSet(false, true)) {
            // Already running the sequential FIFO loop; needsRescan ensures newly queued items are picked up
            return
        }

        serviceScope.launch {
            val engine = SequentialDownloadEngine(
                context = applicationContext,
                isStopped = { isShuttingDown.get() },
                onNotificationUpdate = { title, subtitle, progress, indeterminate ->
                    DownloadNotificationHelper.updateOngoingNotification(
                        context = applicationContext,
                        title = title,
                        subtitle = subtitle,
                        progressPercent = progress,
                        indeterminate = indeterminate
                    )
                }
            )

            try {
                while (!isShuttingDown.get()) {
                    needsRescan.set(false)
                    engine.runSequentialQueueLoop()

                    // Double-check if another scene was enqueued right as the loop drained
                    val pending = AppDatabase.getInstance(applicationContext)
                        .downloadDao()
                        .getNextQueuedOnce()
                    if (pending == null && !needsRescan.get()) {
                        break
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "Unexpected error in SequentialDownloadService loop: ${t.message}", t)
                runCatching {
                    AppDatabase.getInstance(applicationContext).downloadDao().recoverInterruptedDownloads()
                }
            } finally {
                isProcessing.set(false)
                // Final race guard: if a new item arrived after loop exited, restart loop instead of stopping
                val stillHasWork = !isShuttingDown.get() && runCatching {
                    AppDatabase.getInstance(applicationContext).downloadDao().getNextQueuedOnce() != null
                }.getOrDefault(false)

                if (stillHasWork) {
                    kickQueueProcessing()
                } else {
                    stopSelfGracefully()
                }
            }
        }
    }

    private fun stopSelfGracefully() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            isInForeground.set(false)
            DownloadNotificationHelper.cancelOngoingNotification(applicationContext)
        }
        stopSelf()
    }

    override fun onDestroy() {
        isShuttingDown.set(true)
        DownloadQueueController.abortAllActiveDownloads()
        serviceScope.cancel()
        // Recover any in-flight item cleanly via process-managed appScope (no orphan CoroutineScope)
        val appCtx = applicationContext
        com.example.GoonyApplication.appScope.launch {
            runCatching {
                AppDatabase.getInstance(appCtx).downloadDao().recoverInterruptedDownloads()
            }
        }
        super.onDestroy()
    }
}
