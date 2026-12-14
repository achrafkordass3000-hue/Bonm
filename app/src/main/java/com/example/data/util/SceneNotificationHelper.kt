package com.example.data.util

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.entity.NotificationEntity
import com.example.network.NetworkClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import kotlin.math.max
import kotlin.math.min

import com.example.network.PornhubScraper
import com.example.network.SexMexScraper
import com.example.network.XhamsterCatalogScraper
import com.example.notifications.NotificationSyncEngine

data class PendingSystemNotification(
    val notification: NotificationEntity,
    val actorPositionX: Float = 50f,
    val actorPositionY: Float = 0f,
    val actorZoom: Float = 1.0f,
    val studioBgColorHex: String? = null
)

internal data class SystemNotificationDisplaySpec(
    val isActorSource: Boolean,
    val isOnlyhavenCreatorSource: Boolean,
    val isCatalogueSource: Boolean,
    val isPornhubCatalogue: Boolean,
    val isXhamsterCatalogue: Boolean,
    val isSexMexCatalogue: Boolean,
    val isSexMexStudioAvatarFallback: Boolean,
    val usePortraitAvatar: Boolean,
    val avatarUrl: String,
    val displaySourceName: String,
    val sourceLabel: String,
    val titleText: String,
    val bodyText: String,
    val summaryLine: String,
    val defaultStudioBgColorHex: String?
)

object SceneNotificationHelper {
    const val CHANNEL_ID = "new_scenes_channel"
    const val CHANNEL_NAME = "New Actor & Studio Scenes"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    const val EXTRA_NOTIFICATION_SCENE_ID = "extra_notification_scene_id"
    const val EXTRA_OPEN_NOTIFICATIONS_INBOX = "extra_open_notifications_inbox"
    private const val GROUP_KEY_SCENE_ALERTS = "com.example.GOONY_SCENE_ALERTS"
    internal const val SUMMARY_NOTIFICATION_ID = 900_001
    private const val PREFS_NAME = "scene_notif_helper_prefs"
    private const val KEY_RUNTIME_PERM_REQUESTED = "runtime_post_notif_requested"

    fun ensureChannelCreated(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val sceneChannel = NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Alerts when saved Actors, Studios, or Catalogues release a new scene"
                    enableVibration(true)
                    lockscreenVisibility = Notification.VISIBILITY_PRIVATE
                }
                manager.createNotificationChannel(sceneChannel)
            }
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun hasRequestedRuntimePermission(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RUNTIME_PERM_REQUESTED, false)

    fun markRuntimePermissionRequested(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RUNTIME_PERM_REQUESTED, true)
            .apply()
    }

    /**
     * Returns true when tapping an "Enable/Allow" notifications CTA should jump directly
     * to Android System Notification Settings instead of calling RequestPermission (which
     * silently no-ops after permanent denial on Android 13+ or below API 33).
     */
    fun shouldOpenSettingsForPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        val grantedRuntime = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (grantedRuntime) {
            // Runtime permission is granted, so notifications are disabled at the channel/app level in OS Settings
            return true
        }
        if (!hasRequestedRuntimePermission(context)) return false
        val activity = findHostActivity(context) ?: return true
        return !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.POST_NOTIFICATIONS
        )
    }

    private fun findHostActivity(context: Context): android.app.Activity? {
        var current: Context? = context
        while (current is android.content.ContextWrapper) {
            if (current is android.app.Activity) return current
            current = current.baseContext
        }
        return null
    }

    /**
     * Opens this app's system notification settings screen with a safe fallback to
     * Application Details settings on devices whose OEM skins omit the notification screen.
     */
    fun openAppNotificationSettings(context: Context) {
        val notifSettingsIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val opened = runCatching {
            context.startActivity(notifSettingsIntent)
            true
        }.getOrDefault(false)

        if (!opened) {
            runCatching {
                val fallbackIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallbackIntent)
            }
        }
    }

    /**
     * Deterministic, non-zero Android notification ID guaranteed never to collide with
     * [SUMMARY_NOTIFICATION_ID].
     */
    internal fun notificationIdFor(notificationId: String): Int {
        val positiveHash = notificationId.hashCode() and 0x7FFFFFFF
        val candidate = if (positiveHash == 0) 1 else positiveHash
        return if (candidate == SUMMARY_NOTIFICATION_ID) candidate + 1 else candidate
    }

    fun cancelSystemNotification(context: Context, notificationId: String) {
        if (notificationId.isBlank()) return
        runCatching {
            val compatManager = NotificationManagerCompat.from(context)
            compatManager.cancel(notificationIdFor(notificationId))
            pruneOrphanedGroupSummary(context, compatManager)
        }
    }

    fun cancelSystemNotifications(context: Context, notificationIds: Collection<String>) {
        if (notificationIds.isEmpty()) return
        runCatching {
            val compatManager = NotificationManagerCompat.from(context)
            notificationIds.forEach { id ->
                if (id.isNotBlank()) {
                    compatManager.cancel(notificationIdFor(id))
                }
            }
            pruneOrphanedGroupSummary(context, compatManager)
        }
    }

    fun cancelAllSystemNotifications(context: Context) {
        runCatching {
            val compatManager = NotificationManagerCompat.from(context)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val systemManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val activeAlerts = systemManager?.activeNotifications?.filter { sbn ->
                    sbn.notification.group == GROUP_KEY_SCENE_ALERTS ||
                        sbn.id == SUMMARY_NOTIFICATION_ID ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && sbn.notification.channelId == CHANNEL_ID)
                }.orEmpty()
                if (activeAlerts.isNotEmpty()) {
                    activeAlerts.forEach { sbn -> compatManager.cancel(sbn.id) }
                } else {
                    compatManager.cancel(SUMMARY_NOTIFICATION_ID)
                }
            } else {
                compatManager.cancelAll()
            }
        }
    }

    private fun pruneOrphanedGroupSummary(context: Context, compatManager: NotificationManagerCompat) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val systemManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val activeGroupItems = systemManager.activeNotifications.filter { sbn ->
            sbn.notification.group == GROUP_KEY_SCENE_ALERTS
        }
        val remainingChildren = activeGroupItems.count { it.id != SUMMARY_NOTIFICATION_ID }
        if (remainingChildren == 0 && activeGroupItems.any { it.id == SUMMARY_NOTIFICATION_ID }) {
            compatManager.cancel(SUMMARY_NOTIFICATION_ID)
        }
    }

    internal fun isSystemNotificationActive(context: Context, notificationId: String): Boolean {
        if (notificationId.isBlank()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return false
        return runCatching {
            val targetId = notificationIdFor(notificationId)
            val systemManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return@runCatching false
            systemManager.activeNotifications.any { it.id == targetId }
        }.getOrDefault(false)
    }

    suspend fun postNewSceneSystemNotification(
        context: Context,
        notification: NotificationEntity,
        hidePreviewImage: Boolean = false,
        redactLockScreen: Boolean = false,
        actorPositionX: Float = 50f,
        actorPositionY: Float = 0f,
        actorZoom: Float = 1.0f,
        studioBgColorHex: String? = null,
        silent: Boolean = false
    ) {
        postNotificationBatch(
            context = context,
            items = listOf(
                PendingSystemNotification(
                    notification = notification,
                    actorPositionX = actorPositionX,
                    actorPositionY = actorPositionY,
                    actorZoom = actorZoom,
                    studioBgColorHex = studioBgColorHex
                )
            ),
            hidePreviewImage = hidePreviewImage,
            redactLockScreen = redactLockScreen,
            silent = silent
        )
    }

    suspend fun postNotificationBatch(
        context: Context,
        items: List<PendingSystemNotification>,
        hidePreviewImage: Boolean = false,
        redactLockScreen: Boolean = false,
        silent: Boolean = false
    ) {
        if (items.isEmpty()) return
        ensureChannelCreated(context)
        if (!hasNotificationPermission(context)) return

        val manager = NotificationManagerCompat.from(context)
        val useGroupSummary = items.size > 1
        val childAlertBehavior = if (useGroupSummary) {
            NotificationCompat.GROUP_ALERT_SUMMARY
        } else {
            NotificationCompat.GROUP_ALERT_ALL
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

        val builtSpecs = ArrayList<Pair<PendingSystemNotification, SystemNotificationDisplaySpec>>(items.size)
        for (item in items) {
            val notification = item.notification
            val spec = buildSystemNotificationDisplaySpec(notification)
            builtSpecs.add(item to spec)

            // Load only the lightweight Actor/Studio/Catalogue thumbnail (never the full 16:9 scene cover)
            val avatarBitmap = if (!hidePreviewImage && (spec.avatarUrl.isNotBlank() || spec.isSexMexStudioAvatarFallback)) {
                loadStyledSourceAvatarBitmap(
                    context = context,
                    url = spec.avatarUrl,
                    isActor = spec.usePortraitAvatar,
                    actorPositionX = item.actorPositionX,
                    actorPositionY = item.actorPositionY,
                    actorZoom = item.actorZoom,
                    studioBgColorHex = item.studioBgColorHex ?: spec.defaultStudioBgColorHex,
                    fallbackDrawableRes = if (spec.isSexMexStudioAvatarFallback) R.drawable.ic_sexmex else null
                )
            } else {
                null
            }

            val osNotificationId = notificationIdFor(notification.id)
            val tapIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_NOTIFICATION_ID, notification.id)
                putExtra(EXTRA_NOTIFICATION_SCENE_ID, notification.sceneId)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                osNotificationId,
                tapIntent,
                pendingFlags
            )

            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_bell)
                .setContentTitle(spec.titleText)
                .setContentText(spec.bodyText)
                .setSubText(spec.sourceLabel)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setGroup(GROUP_KEY_SCENE_ALERTS)
                .setGroupAlertBehavior(childAlertBehavior)
                .setStyle(
                    NotificationCompat.BigTextStyle()
                        .setBigContentTitle(spec.titleText)
                        .bigText(spec.bodyText)
                        .setSummaryText(spec.sourceLabel)
                )
                .setSilent(silent)

            if (redactLockScreen) {
                builder.setPublicVersion(
                    NotificationCompat.Builder(context, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_notification_bell)
                        .setContentTitle("New Update")
                        .setContentText("Unlock to view notification details")
                        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                        .build()
                )
            }

            if (avatarBitmap != null) {
                builder.setLargeIcon(avatarBitmap)
            }

            try {
                manager.notify(osNotificationId, builder.build())
            } catch (_: SecurityException) {
                return
            }
        }

        if (useGroupSummary) {
            val summaryTapIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_NOTIFICATIONS_INBOX, true)
            }
            val summaryPendingIntent = PendingIntent.getActivity(
                context,
                SUMMARY_NOTIFICATION_ID,
                summaryTapIntent,
                pendingFlags
            )

            val inboxStyle = NotificationCompat.InboxStyle()
                .setBigContentTitle("${items.size} new alerts")
            builtSpecs.takeLast(5).reversed().forEach { (_, spec) ->
                inboxStyle.addLine(spec.summaryLine)
            }
            if (items.size > 5) {
                inboxStyle.setSummaryText("+${items.size - 5} more alerts")
            }

            val summaryBuilder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_bell)
                .setContentTitle("${items.size} new alerts")
                .setContentText(builtSpecs.joinToString(", ") { it.second.displaySourceName })
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(summaryPendingIntent)
                .setGroup(GROUP_KEY_SCENE_ALERTS)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
                .setStyle(inboxStyle)
                .setSilent(silent)

            if (redactLockScreen) {
                summaryBuilder.setPublicVersion(
                    NotificationCompat.Builder(context, CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_notification_bell)
                        .setContentTitle("${items.size} new updates")
                        .setContentText("Unlock to view details")
                        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                        .build()
                )
            }

            try {
                manager.notify(SUMMARY_NOTIFICATION_ID, summaryBuilder.build())
            } catch (_: SecurityException) {
                // Ignored if permission was revoked at runtime
            }
        }
    }

    private suspend fun decodeUrlToBitmapViaCoilOrOkHttp(
        context: Context,
        rawUrl: String
    ): Bitmap? = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return@withContext null

        val isLocalFile = trimmed.startsWith("file://", ignoreCase = true) || trimmed.startsWith("/")
        val cleanUrl = if (isLocalFile) trimmed else trimmed.replace("http://", "https://")

        // 1. Primary path: Use global Coil ImageLoader (supports SVG studio logos via SvgDecoder, AVIF/HEIF guard, file:// URIs, and disk cache)
        try {
            val request = coil.request.ImageRequest.Builder(context)
                .data(cleanUrl)
                .size(240, 240)
                .allowHardware(false)
                .build()
            val result = coil.Coil.imageLoader(context).execute(request)
            val drawable = result.drawable
            if (drawable != null) {
                if (drawable is android.graphics.drawable.BitmapDrawable && drawable.bitmap != null) {
                    return@withContext drawable.bitmap
                }
                val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 200
                val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 200
                val bmp = Bitmap.createBitmap(w.coerceIn(64, 512), h.coerceIn(64, 512), Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                drawable.setBounds(0, 0, c.width, c.height)
                drawable.draw(c)
                return@withContext bmp
            }
        } catch (_: Exception) {
            // Fallback below
        }

        // 2a. Local file fallback: decode directly from disk without passing file:// to OkHttp
        if (isLocalFile) {
            return@withContext runCatching {
                val path = if (cleanUrl.startsWith("file://", ignoreCase = true)) {
                    Uri.parse(cleanUrl).path
                } else {
                    cleanUrl
                } ?: return@runCatching null
                val file = File(path)
                if (!file.exists()) return@runCatching null
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
                var sampleSize = 1
                val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
                while (maxDim / (sampleSize * 2) >= 192) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
            }.getOrNull()
        }

        // 2b. Network fallback path: Direct OkHttp + BitmapFactory
        try {
            val request = Request.Builder()
                .url(cleanUrl)
                .header("Accept", "image/jpeg,image/png,image/webp;q=0.9,*/*;q=0.8")
                .build()
            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val bytes = response.body?.bytes() ?: return@withContext null
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
                var sampleSize = 1
                val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
                while (maxDim / (sampleSize * 2) >= 192) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun buildSystemNotificationDisplaySpec(
        notification: NotificationEntity
    ): SystemNotificationDisplaySpec {
        val isActorSource = notification.sourceType.equals("ACTOR", ignoreCase = true)
        val isOnlyhavenCreatorSource = notification.sourceType.equals("ONLYHAVEN_CREATOR", ignoreCase = true)
        val isCatalogueSource = notification.sourceType.equals("CATALOGUE", ignoreCase = true)
        val isPornhubCatalogue = isCatalogueSource &&
            notification.sourceId.startsWith(PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX, ignoreCase = true)
        val isXhamsterCatalogue = isCatalogueSource &&
            notification.sourceId.startsWith(XhamsterCatalogScraper.CUSTOM_CATALOGUE_ID_PREFIX, ignoreCase = true)
        val isSexMexCatalogue = isCatalogueSource &&
            notification.sourceId.equals(NotificationSyncEngine.SEXMEX_CATALOG_ID, ignoreCase = true)
        val isSexMexNotification = isSexMexCatalogue ||
            (isActorSource && SexMexScraper.isSexMexActorId(notification.sourceId)) ||
            notification.studioId.equals("sexmex", ignoreCase = true) ||
            notification.studioName.equals("SexMex", ignoreCase = true)

        val usePortraitAvatar = isActorSource || isOnlyhavenCreatorSource || isPornhubCatalogue || isXhamsterCatalogue
        val isSexMexStudioAvatarFallback = isSexMexNotification && !usePortraitAvatar

        val displaySourceName = when {
            isActorSource -> {
                val stripped = SexMexScraper.stripSexMexCatalogSuffix(notification.sourceName)
                if (isSexMexNotification) {
                    NotificationSyncEngine.normalizeSexMexPerformerNameForDisplay(stripped)
                        .ifBlank { stripped.trim() }
                } else {
                    stripped.trim()
                }.ifBlank { notification.sourceName }
            }
            isSexMexCatalogue -> "SexMex"
            else -> notification.sourceName
        }

        val avatarUrl = notification.sourceImageUrl.ifBlank {
            if (!usePortraitAvatar) {
                notification.studioLogo.orEmpty().ifBlank {
                    if (isSexMexStudioAvatarFallback) SexMexScraper.SEXMEX_LOGO_URL else ""
                }
            } else {
                ""
            }
        }

        val sexMexPerformerNames = if (isSexMexNotification && !isActorSource) {
            NotificationSyncEngine.extractCleanSexMexPerformerNames(
                sceneJson = notification.sceneJson,
                fallbackSourceType = notification.sourceType,
                fallbackSourceName = notification.sourceName
            )
        } else {
            emptyList()
        }

        val sourceLabel = when {
            isActorSource -> "Saved Actor"
            isOnlyhavenCreatorSource -> "Saved Onlyhaven Model"
            isSexMexCatalogue -> "SexMex Catalogue"
            isPornhubCatalogue -> "PornHub Catalogue"
            isXhamsterCatalogue -> "xHamster Catalogue"
            isCatalogueSource -> "Catalogue"
            else -> "Saved Studio"
        }

        val titleText = if (isOnlyhavenCreatorSource) {
            "New Post • $displaySourceName"
        } else {
            "New Scene • $displaySourceName"
        }

        val baseSceneBody = buildString {
            append(notification.sceneTitle)
            if (!notification.sceneDate.isNullOrBlank()) {
                append(" (")
                append(notification.sceneDate)
                append(")")
            }
        }
        val bodyText = if (sexMexPerformerNames.isNotEmpty()) {
            "${sexMexPerformerNames.joinToString(", ")} — $baseSceneBody"
        } else {
            baseSceneBody
        }

        val summaryLine = if (sexMexPerformerNames.isNotEmpty()) {
            "$displaySourceName (${sexMexPerformerNames.joinToString(", ")}): ${notification.sceneTitle}"
        } else {
            "$displaySourceName: ${notification.sceneTitle}"
        }

        return SystemNotificationDisplaySpec(
            isActorSource = isActorSource,
            isOnlyhavenCreatorSource = isOnlyhavenCreatorSource,
            isCatalogueSource = isCatalogueSource,
            isPornhubCatalogue = isPornhubCatalogue,
            isXhamsterCatalogue = isXhamsterCatalogue,
            isSexMexCatalogue = isSexMexCatalogue,
            isSexMexStudioAvatarFallback = isSexMexStudioAvatarFallback,
            usePortraitAvatar = usePortraitAvatar,
            avatarUrl = avatarUrl,
            displaySourceName = displaySourceName,
            sourceLabel = sourceLabel,
            titleText = titleText,
            bodyText = bodyText,
            summaryLine = summaryLine,
            defaultStudioBgColorHex = if (isSexMexStudioAvatarFallback) "#000000" else null
        )
    }

    private fun decodeResourceDrawableBitmap(context: Context, drawableRes: Int): Bitmap? {
        return runCatching {
            val drawable = ContextCompat.getDrawable(context, drawableRes) ?: return@runCatching null
            if (drawable is android.graphics.drawable.BitmapDrawable && drawable.bitmap != null) {
                return@runCatching drawable.bitmap
            }
            val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 160
            val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 160
            val bmp = Bitmap.createBitmap(w.coerceIn(64, 512), h.coerceIn(64, 512), Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            drawable.setBounds(0, 0, c.width, c.height)
            drawable.draw(c)
            bmp
        }.getOrNull()
    }

    private suspend fun loadStyledSourceAvatarBitmap(
        context: Context,
        url: String,
        isActor: Boolean,
        actorPositionX: Float,
        actorPositionY: Float,
        actorZoom: Float,
        studioBgColorHex: String?,
        fallbackDrawableRes: Int? = null
    ): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val rawBitmap = (if (url.isNotBlank()) decodeUrlToBitmapViaCoilOrOkHttp(context, url) else null)
                ?: fallbackDrawableRes?.let { decodeResourceDrawableBitmap(context, it) }
                ?: return@withContext null

            val targetSize = 160
            val outBitmap = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(outBitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

            if (isActor) {
                val srcW = rawBitmap.width.toFloat().coerceAtLeast(1f)
                val srcH = rawBitmap.height.toFloat().coerceAtLeast(1f)
                val z = actorZoom.coerceIn(1f, 3f)
                val biasX = (actorPositionX.coerceIn(0f, 100f) - 50f) / 50f
                val biasY = (actorPositionY.coerceIn(0f, 100f) - 50f) / 50f

                // ContentScale.Crop + BiasAlignment(biasX, biasY) + zoom around center with bias translation
                val baseScale = max(targetSize / srcW, targetSize / srcH)
                val scaledW = srcW * baseScale
                val scaledH = srcH * baseScale
                val baseLeft = (targetSize - scaledW) / 2f * (1f + biasX)
                val baseTop = (targetSize - scaledH) / 2f * (1f + biasY)

                val matrix = Matrix().apply {
                    postScale(baseScale, baseScale)
                    postTranslate(baseLeft, baseTop)
                    if (z > 1.02f) {
                        val center = targetSize / 2f
                        postScale(z, z, center, center)
                        val maxX = targetSize * (z - 1f) / 2f
                        val maxY = targetSize * (z - 1f) / 2f
                        postTranslate(-biasX * maxX, -biasY * maxY)
                    }
                }
                canvas.drawBitmap(rawBitmap, matrix, paint)
            } else {
                val bgColorInt = parseAndroidHexColor(studioBgColorHex, android.graphics.Color.BLACK)
                canvas.drawColor(bgColorInt)
                val padding = targetSize * 0.12f
                val avail = targetSize - padding * 2f
                val srcW = rawBitmap.width.toFloat().coerceAtLeast(1f)
                val srcH = rawBitmap.height.toFloat().coerceAtLeast(1f)
                val fitScale = min(avail / srcW, avail / srcH)
                val drawW = srcW * fitScale
                val drawH = srcH * fitScale
                val left = (targetSize - drawW) / 2f
                val top = (targetSize - drawH) / 2f
                canvas.drawBitmap(rawBitmap, null, RectF(left, top, left + drawW, top + drawH), paint)
            }
            outBitmap
        } catch (_: Exception) {
            null
        }
    }

    private fun parseAndroidHexColor(hex: String?, fallback: Int): Int {
        if (hex.isNullOrBlank()) return fallback
        return try {
            val clean = if (hex.startsWith("#")) hex else "#$hex"
            android.graphics.Color.parseColor(clean)
        } catch (_: Exception) {
            fallback
        }
    }
}
