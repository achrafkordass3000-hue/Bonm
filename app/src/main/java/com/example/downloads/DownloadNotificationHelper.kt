package com.example.downloads

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ForegroundInfo
import com.example.MainActivity
import com.example.R

object DownloadNotificationHelper {

    const val CHANNEL_ID = "goony_scene_downloads_channel"
    const val FOREGROUND_NOTIFICATION_ID = 4401
    private const val COMPLETED_NOTIFICATION_BASE_ID = 4500

    fun ensureChannelCreated(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Scene Downloads",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows progress for sequential background scene downloads"
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun buildForegroundNotification(
        context: Context,
        title: String,
        subtitle: String,
        progressPercent: Int,
        indeterminate: Boolean
    ): android.app.Notification {
        ensureChannelCreated(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            FOREGROUND_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title.ifBlank { "Downloading scene..." })
            .setContentText(subtitle.ifBlank { "Preparing download..." })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .build()
    }

    fun updateOngoingNotification(
        context: Context,
        title: String,
        subtitle: String,
        progressPercent: Int,
        indeterminate: Boolean
    ) {
        runCatching {
            val notification = buildForegroundNotification(
                context = context,
                title = title,
                subtitle = subtitle,
                progressPercent = progressPercent,
                indeterminate = indeterminate
            )
            NotificationManagerCompat.from(context).notify(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    fun buildForegroundInfo(
        context: Context,
        title: String,
        subtitle: String,
        progressPercent: Int,
        indeterminate: Boolean
    ): ForegroundInfo {
        val notification = buildForegroundNotification(
            context = context,
            title = title,
            subtitle = subtitle,
            progressPercent = progressPercent,
            indeterminate = indeterminate
        )

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                FOREGROUND_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(FOREGROUND_NOTIFICATION_ID, notification)
        }
    }

    fun showCompletedNotification(
        context: Context,
        downloadId: String,
        title: String,
        sizeBytes: Long
    ) {
        ensureChannelCreated(context)
        runCatching {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                downloadId.hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_download)
                .setContentTitle("Download completed")
                .setContentText("${title.ifBlank { "Scene" }} • ${DownloadStorage.formatBytes(sizeBytes)}")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(context)
                .notify(downloadId, COMPLETED_NOTIFICATION_BASE_ID, notification)
        }
    }

    fun cancelCompletedNotification(context: Context, downloadId: String) {
        if (downloadId.isBlank()) return
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            manager.cancel(downloadId, COMPLETED_NOTIFICATION_BASE_ID)
            manager.cancel(COMPLETED_NOTIFICATION_BASE_ID + (downloadId.hashCode() and 0x3FF))
        }
    }

    fun cancelOngoingNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(FOREGROUND_NOTIFICATION_ID)
        }
    }
}
