package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.util.SceneNotificationHelper

/**
 * Restores periodic background notification monitoring after device reboots
 * or app updates so closed-app alerts continue automatically without needing
 * the user to reopen the app.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val supported = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        if (!supported) return

        NotificationSyncMetadata.initialize(context)
        SceneNotificationHelper.ensureChannelCreated(context)
        NotificationSyncScheduler.ensurePeriodicSyncScheduled(context)
    }
}
