package com.example.notifications

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

import org.json.JSONArray
import java.util.Locale

data class BackgroundSyncState(
    val lastSyncAtMs: Long = 0L,
    val lastSyncSource: String = "",
    val lastNewCount: Int = 0,
    val lastSuccess: Boolean = true,
    val smartPowerGuardEnabled: Boolean = true,
    val lastPauseReason: String = "",
    val sexMexNotificationsEnabled: Boolean = false,
    val pornhubNotificationsEnabled: Boolean = false,
    val enabledPornhubCatalogueIds: Set<String> = emptySet(),
    val xhamsterNotificationsEnabled: Boolean = false,
    val enabledXhamsterCatalogueIds: Set<String> = emptySet(),
    val onlyhavenNotificationsEnabled: Boolean = false
)

object NotificationSyncMetadata {
    private const val PREFS_NAME = "background_notif_sync_prefs"
    private const val KEY_LAST_SYNC_AT_MS = "last_sync_at_ms"
    private const val KEY_LAST_SYNC_SOURCE = "last_sync_source"
    private const val KEY_LAST_NEW_COUNT = "last_new_count"
    private const val KEY_LAST_SUCCESS = "last_success"
    private const val KEY_SMART_POWER_GUARD = "smart_power_guard_enabled"
    private const val KEY_LAST_PAUSE_REASON = "last_pause_reason"
    private const val KEY_SEXMEX_NOTIF_ENABLED = "web_notif_sexmex_enabled"
    private const val KEY_PORNHUB_NOTIF_ENABLED = "web_notif_pornhub_enabled"
    private const val KEY_PORNHUB_NOTIF_CATALOG_IDS = "web_notif_pornhub_catalog_ids_json"
    private const val KEY_XHAMSTER_NOTIF_ENABLED = "web_notif_xhamster_enabled"
    private const val KEY_XHAMSTER_NOTIF_CATALOG_IDS = "web_notif_xhamster_catalog_ids_json"
    private const val KEY_ONLYHAVEN_NOTIF_ENABLED = "web_notif_onlyhaven_enabled"
    private const val LOW_BATTERY_THRESHOLD_PCT = 15

    private val _state = MutableStateFlow(BackgroundSyncState())
    val state: StateFlow<BackgroundSyncState> = _state.asStateFlow()

    @Volatile
    private var initialized = false

    private fun normalizeCatalogId(id: String): String = id.trim().lowercase(Locale.US)

    private fun decodeIdSet(rawJson: String?): Set<String> {
        if (rawJson.isNullOrBlank()) return emptySet()
        return runCatching {
            val arr = JSONArray(rawJson)
            buildSet(arr.length()) {
                for (i in 0 until arr.length()) {
                    val v = normalizeCatalogId(arr.optString(i))
                    if (v.isNotEmpty()) add(v)
                }
            }
        }.getOrDefault(emptySet())
    }

    private fun encodeIdSet(ids: Set<String>): String {
        val arr = JSONArray()
        ids.asSequence()
            .map { normalizeCatalogId(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
            .forEach { arr.put(it) }
        return arr.toString()
    }

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            _state.value = BackgroundSyncState(
                lastSyncAtMs = prefs.getLong(KEY_LAST_SYNC_AT_MS, 0L),
                lastSyncSource = prefs.getString(KEY_LAST_SYNC_SOURCE, "").orEmpty(),
                lastNewCount = prefs.getInt(KEY_LAST_NEW_COUNT, 0),
                lastSuccess = prefs.getBoolean(KEY_LAST_SUCCESS, true),
                smartPowerGuardEnabled = prefs.getBoolean(KEY_SMART_POWER_GUARD, true),
                lastPauseReason = prefs.getString(KEY_LAST_PAUSE_REASON, "").orEmpty(),
                sexMexNotificationsEnabled = prefs.getBoolean(KEY_SEXMEX_NOTIF_ENABLED, false),
                pornhubNotificationsEnabled = prefs.getBoolean(KEY_PORNHUB_NOTIF_ENABLED, false),
                enabledPornhubCatalogueIds = decodeIdSet(prefs.getString(KEY_PORNHUB_NOTIF_CATALOG_IDS, null)),
                xhamsterNotificationsEnabled = prefs.getBoolean(KEY_XHAMSTER_NOTIF_ENABLED, false),
                enabledXhamsterCatalogueIds = decodeIdSet(prefs.getString(KEY_XHAMSTER_NOTIF_CATALOG_IDS, null)),
                onlyhavenNotificationsEnabled = prefs.getBoolean(KEY_ONLYHAVEN_NOTIF_ENABLED, false)
            )
            initialized = true
        }
    }

    fun setSexMexNotificationsEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        val appContext = context.applicationContext
        _state.update { it.copy(sexMexNotificationsEnabled = enabled) }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SEXMEX_NOTIF_ENABLED, enabled)
            .apply()
        if (enabled) {
            NotificationSyncScheduler.ensurePeriodicSyncScheduled(appContext)
        }
    }

    fun setPornhubNotificationsEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        val appContext = context.applicationContext
        _state.update { it.copy(pornhubNotificationsEnabled = enabled) }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PORNHUB_NOTIF_ENABLED, enabled)
            .apply()
        if (enabled) {
            NotificationSyncScheduler.ensurePeriodicSyncScheduled(appContext)
        }
    }

    fun setPornhubCatalogueNotificationEnabled(
        context: Context,
        catalogueId: String,
        enabled: Boolean
    ) {
        val key = normalizeCatalogId(catalogueId)
        if (key.isEmpty()) return
        initialize(context)
        val appContext = context.applicationContext
        var updatedSet: Set<String> = emptySet()
        _state.update { current ->
            updatedSet = if (enabled) {
                current.enabledPornhubCatalogueIds + key
            } else {
                current.enabledPornhubCatalogueIds - key
            }
            current.copy(enabledPornhubCatalogueIds = updatedSet)
        }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PORNHUB_NOTIF_CATALOG_IDS, encodeIdSet(updatedSet))
            .apply()
        if (enabled && _state.value.pornhubNotificationsEnabled) {
            NotificationSyncScheduler.ensurePeriodicSyncScheduled(appContext)
        }
    }

    fun setXhamsterNotificationsEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        val appContext = context.applicationContext
        _state.update { it.copy(xhamsterNotificationsEnabled = enabled) }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_XHAMSTER_NOTIF_ENABLED, enabled)
            .apply()
        if (enabled) {
            NotificationSyncScheduler.ensurePeriodicSyncScheduled(appContext)
        }
    }

    fun setXhamsterCatalogueNotificationEnabled(
        context: Context,
        catalogueId: String,
        enabled: Boolean
    ) {
        val key = normalizeCatalogId(catalogueId)
        if (key.isEmpty()) return
        initialize(context)
        val appContext = context.applicationContext
        var updatedSet: Set<String> = emptySet()
        _state.update { current ->
            updatedSet = if (enabled) {
                current.enabledXhamsterCatalogueIds + key
            } else {
                current.enabledXhamsterCatalogueIds - key
            }
            current.copy(enabledXhamsterCatalogueIds = updatedSet)
        }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_XHAMSTER_NOTIF_CATALOG_IDS, encodeIdSet(updatedSet))
            .apply()
        if (enabled && _state.value.xhamsterNotificationsEnabled) {
            NotificationSyncScheduler.ensurePeriodicSyncScheduled(appContext)
        }
    }

    fun setOnlyhavenNotificationsEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        val appContext = context.applicationContext
        _state.update { it.copy(onlyhavenNotificationsEnabled = enabled) }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ONLYHAVEN_NOTIF_ENABLED, enabled)
            .apply()
        if (enabled) {
            NotificationSyncScheduler.ensurePeriodicSyncScheduled(appContext)
        }
    }

    fun removeDeletedCatalogueNotificationSelection(context: Context, catalogueId: String) {
        val key = normalizeCatalogId(catalogueId)
        if (key.isEmpty()) return
        initialize(context)
        val appContext = context.applicationContext
        val current = _state.value
        val removeFromPh = key in current.enabledPornhubCatalogueIds
        val removeFromXh = key in current.enabledXhamsterCatalogueIds
        val disableSexMex = key.equals(NotificationSyncEngine.SEXMEX_CATALOG_ID, ignoreCase = true) &&
            current.sexMexNotificationsEnabled
        if (!removeFromPh && !removeFromXh && !disableSexMex) return

        var nextPh = current.enabledPornhubCatalogueIds
        var nextXh = current.enabledXhamsterCatalogueIds
        _state.update { state ->
            nextPh = if (removeFromPh) state.enabledPornhubCatalogueIds - key else state.enabledPornhubCatalogueIds
            nextXh = if (removeFromXh) state.enabledXhamsterCatalogueIds - key else state.enabledXhamsterCatalogueIds
            state.copy(
                sexMexNotificationsEnabled = if (disableSexMex) false else state.sexMexNotificationsEnabled,
                enabledPornhubCatalogueIds = nextPh,
                enabledXhamsterCatalogueIds = nextXh
            )
        }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .apply {
                if (removeFromPh) putString(KEY_PORNHUB_NOTIF_CATALOG_IDS, encodeIdSet(nextPh))
                if (removeFromXh) putString(KEY_XHAMSTER_NOTIF_CATALOG_IDS, encodeIdSet(nextXh))
                if (disableSexMex) putBoolean(KEY_SEXMEX_NOTIF_ENABLED, false)
            }
            .apply()
    }

    fun isSexMexNotificationEnabled(context: Context, deletedCatalogIds: Set<String>): Boolean {
        initialize(context)
        if (!_state.value.sexMexNotificationsEnabled) return false
        return deletedCatalogIds.none {
            it.equals(NotificationSyncEngine.SEXMEX_CATALOG_ID, ignoreCase = true)
        }
    }

    fun isPornhubCatalogueNotificationEnabled(
        context: Context,
        catalogueId: String,
        deletedCatalogIds: Set<String>
    ): Boolean {
        val key = normalizeCatalogId(catalogueId)
        if (key.isEmpty()) return false
        initialize(context)
        val current = _state.value
        if (!current.pornhubNotificationsEnabled) return false
        if (key !in current.enabledPornhubCatalogueIds) return false
        return deletedCatalogIds.none { it.equals(key, ignoreCase = true) }
    }

    fun isXhamsterCatalogueNotificationEnabled(
        context: Context,
        catalogueId: String,
        deletedCatalogIds: Set<String>
    ): Boolean {
        val key = normalizeCatalogId(catalogueId)
        if (key.isEmpty()) return false
        initialize(context)
        val current = _state.value
        if (!current.xhamsterNotificationsEnabled) return false
        if (key !in current.enabledXhamsterCatalogueIds) return false
        return deletedCatalogIds.none { it.equals(key, ignoreCase = true) }
    }

    fun isOnlyhavenNotificationEnabled(context: Context): Boolean {
        initialize(context)
        return _state.value.onlyhavenNotificationsEnabled
    }

    fun setSmartPowerGuardEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        val appContext = context.applicationContext
        _state.update { current ->
            current.copy(
                smartPowerGuardEnabled = enabled,
                lastPauseReason = if (enabled) current.lastPauseReason else ""
            )
        }
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SMART_POWER_GUARD, enabled)
            .apply {
                if (!enabled) putString(KEY_LAST_PAUSE_REASON, "")
            }
            .apply()
        NotificationSyncScheduler.ensurePeriodicSyncScheduled(appContext, updateExisting = true)
    }

    fun recordSyncCompleted(
        context: Context,
        source: String,
        newCount: Int,
        success: Boolean,
        timestampMs: Long = System.currentTimeMillis()
    ) {
        initialize(context)
        _state.update { current ->
            current.copy(
                lastSyncAtMs = timestampMs,
                lastSyncSource = source,
                lastNewCount = newCount,
                lastSuccess = success,
                lastPauseReason = ""
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_SYNC_AT_MS, timestampMs)
            .putString(KEY_LAST_SYNC_SOURCE, source)
            .putInt(KEY_LAST_NEW_COUNT, newCount)
            .putBoolean(KEY_LAST_SUCCESS, success)
            .putString(KEY_LAST_PAUSE_REASON, "")
            .apply()
    }

    fun recordSyncPaused(
        context: Context,
        source: String,
        reason: String
    ) {
        initialize(context)
        _state.update { current ->
            current.copy(
                lastSyncSource = source,
                lastSuccess = true,
                lastPauseReason = reason
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_SYNC_SOURCE, source)
            .putBoolean(KEY_LAST_SUCCESS, true)
            .putString(KEY_LAST_PAUSE_REASON, reason)
            .apply()
    }

    fun getPowerOrDataSaverBlockReason(context: Context): String? {
        initialize(context)
        if (!_state.value.smartPowerGuardEnabled) return null
        val appContext = context.applicationContext

        val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)) {
            return "Battery Saver active"
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val restrictStatus = runCatching { cm?.restrictBackgroundStatus }.getOrNull()
            if (restrictStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) {
                return "Data Saver active"
            }
        }

        val batteryIntent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        if (batteryIntent != null) {
            val plugged = batteryIntent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            val isCharging = plugged != 0
            val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val batteryLowFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                batteryIntent.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false)
            } else {
                false
            }
            if (!isCharging && (batteryLowFlag || (level >= 0 && scale > 0 && (level * 100 / scale) <= LOW_BATTERY_THRESHOLD_PCT))) {
                return "Low battery"
            }
        } else {
            val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val isCharging = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                runCatching { bm?.isCharging == true }.getOrDefault(false)
            } else {
                false
            }
            val pct = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1 }.getOrDefault(-1)
            if (!isCharging && pct in 0..LOW_BATTERY_THRESHOLD_PCT) {
                return "Low battery"
            }
        }

        return null
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    /**
     * Opens the app's own system battery/power configuration screen directly:
     * 1. OEM per-app power/battery screens (e.g. Xiaomi/Redmi/POCO HyperOS & MIUI HiddenAppsConfigActivity)
     * 2. Standard Android App Details pre-focused on the Battery section via fragment args
     * 3. Fallback to system Battery Optimization list
     */
    fun openBatteryOptimizationSettings(context: Context) {
        val pkg = context.packageName
        val appLabel = runCatching {
            val ai = context.applicationInfo
            context.packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault("App")
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()

        val directPowerIntents = buildList {
            if (manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco")) {
                add(
                    Intent().apply {
                        component = android.content.ComponentName(
                            "com.miui.powerkeeper",
                            "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
                        )
                        putExtra("package_name", pkg)
                        putExtra("package_label", appLabel)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }

            // AOSP / Pixel / Samsung App Details with Battery preference highlighted directly
            add(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", pkg, null)
                    val fragmentArgs = android.os.Bundle().apply {
                        putString(":settings:fragment_args_key", "battery")
                    }
                    putExtra(":settings:fragment_args_key", "battery")
                    putExtra(":settings:show_fragment_args", fragmentArgs)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            // Clean universal App Details fallback
            add(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", pkg, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                add(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            }
        }

        for (intent in directPowerIntents) {
            val launched = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return
        }
    }
}
