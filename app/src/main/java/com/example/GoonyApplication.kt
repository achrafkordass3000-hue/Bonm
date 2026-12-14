package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import coil.Coil
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.data.util.SceneNotificationHelper
import com.example.network.NetworkClient
import com.example.network.StashDbApiService
import com.example.notifications.NotificationSyncMetadata
import com.example.notifications.NotificationSyncScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Lightweight process-wide memory pressure monitor driven by [Application.onTrimMemory].
 * Post-launch idle warmup loops observe [isMemoryConstrained] to pause and yield cleanly
 * whenever Android signals memory pressure or background eviction.
 */
object AppMemoryGuard {
    private val _isMemoryConstrained = MutableStateFlow(false)
    val isMemoryConstrained: StateFlow<Boolean> = _isMemoryConstrained.asStateFlow()

    fun onMemoryTrim(level: Int) {
        @Suppress("DEPRECATION")
        val constrained = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE ||
            level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (constrained) {
            _isMemoryConstrained.value = true
        }
    }

    fun onForegroundResumed() {
        _isMemoryConstrained.value = false
    }
}

class GoonyApplication : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        StashDbApiService.initialize(this)
        NotificationSyncMetadata.initialize(this)
        com.example.network.ManhwaReadScraper.initialize(this)
        com.example.util.CentralCacheRegistry.registerClearable {
            com.example.ui.components.StudioLogoContrastAnalyzer.clearMemoryCache()
            NetworkClient.clearTransientCaches()
        }
        appScope.launch {
            runCatching {
                // One-time cleanup of legacy pre-v2 Coil cache folder (avoids touching disk on every cold start)
                val prefs = getSharedPreferences("startup_prefs_v1", Context.MODE_PRIVATE)
                if (!prefs.getBoolean(KEY_LEGACY_IMAGE_CACHE_PURGED, false)) {
                    val legacyDir = applicationContext.cacheDir.resolve("image_cache")
                    if (legacyDir.exists()) {
                        legacyDir.deleteRecursively()
                    }
                    prefs.edit().putBoolean(KEY_LEGACY_IMAGE_CACHE_PURGED, true).apply()
                }
                // Warm SexMexCoverCache, PornhubCoverCache & Actor media directory indexes once off the main thread
                com.example.util.SexMexCoverCache.warmIndexAsync(applicationContext)
                com.example.util.PornhubCoverCache.warmIndexAsync(applicationContext)
                com.example.util.ProfileImageOptimizer.warmActorIndexAsync(applicationContext)
                // Lightweight idle maintenance for stale orphaned .part files & oversized WebView cache (AUD-030)
                runCatching {
                    val webViewCacheDir = java.io.File(applicationContext.dataDir, "app_webview/Default/Cache")
                    if (webViewCacheDir.exists()) {
                        val sizeBytes = webViewCacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                        if (sizeBytes > 50L * 1024L * 1024L) {
                            webViewCacheDir.deleteRecursively()
                        }
                    }
                }
                SceneNotificationHelper.ensureChannelCreated(this@GoonyApplication)
                NotificationSyncScheduler.ensurePeriodicSyncScheduled(this@GoonyApplication)
                com.example.downloads.DownloadNotificationHelper.ensureChannelCreated(this@GoonyApplication)
                com.example.downloads.DownloadQueueController.recoverInterruptedDownloadsOnLaunch(this@GoonyApplication)
                com.example.downloads.ManhwaDownloadManager.initialize(this@GoonyApplication)
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AppMemoryGuard.onMemoryTrim(level)
        com.example.util.CentralCacheRegistry.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        ) {
            runCatching {
                Coil.imageLoader(this).memoryCache?.trimMemory(level)
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        AppMemoryGuard.onMemoryTrim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        com.example.util.CentralCacheRegistry.clearAll()
        runCatching {
            Coil.imageLoader(this).memoryCache?.clear()
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(applicationContext)
            .okHttpClient(NetworkClient.okHttpClient)
            .memoryCache {
                MemoryCache.Builder(applicationContext)
                    .maxSizePercent(0.18)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(applicationContext.cacheDir.resolve("image_cache_v2"))
                    .maxSizeBytes(150L * 1024L * 1024L)
                    .build()
            }
            .allowRgb565(true)
            .allowHardware(true)
            .respectCacheHeaders(false)
            .bitmapFactoryMaxParallelism(4)
            .components {
                add(HeifAvifGuardDecoderFactory())
                add(SvgDecoder.Factory())
            }
            .build()
    }

    companion object {
        private const val KEY_LEGACY_IMAGE_CACHE_PURGED = "legacy_image_cache_purged_v1"

        val appScope: kotlinx.coroutines.CoroutineScope = kotlinx.coroutines.CoroutineScope(
            kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
        )
    }
}
