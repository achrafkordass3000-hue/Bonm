package com.example.downloads

import android.content.Context
import android.os.StatFs
import java.io.File
import java.util.Locale

/**
 * Manages app-private hidden offline storage for downloaded scenes.
 * Places a `.nomedia` file inside the directory so Android media scanners
 * and system gallery apps completely ignore all downloaded videos.
 */
object DownloadStorage {

    private const val FOLDER_NAME = "vault_offline_scenes"
    private const val MIN_FREE_MARGIN_BYTES = 150L * 1024L * 1024L // 150 MB safety headroom

    fun getDownloadsDir(context: Context): File {
        val base = context.getExternalFilesDir(FOLDER_NAME)
            ?: File(context.filesDir, FOLDER_NAME)
        if (!base.exists()) {
            base.mkdirs()
        }
        val noMedia = File(base, ".nomedia")
        if (!noMedia.exists()) {
            runCatching { noMedia.createNewFile() }
        }
        return base
    }

    fun getPartFile(context: Context, downloadId: String): File {
        val safeId = sanitizeToken(downloadId)
        return File(getDownloadsDir(context), "scene_${safeId}.part")
    }

    fun getFinalFile(context: Context, downloadId: String, extension: String): File {
        val safeId = sanitizeToken(downloadId)
        val cleanExt = extension.trim().trimStart('.').lowercase(Locale.US)
            .takeIf { it in setOf("mp4", "mkv", "webm", "mov", "ts", "m4v") }
            ?: "mp4"
        return File(getDownloadsDir(context), "scene_${safeId}.$cleanExt")
    }

    fun detectExtension(filename: String?, url: String?, mimeType: String?): String {
        val candidates = listOfNotNull(filename, url?.substringBefore('?')?.substringBefore('#'))
        for (candidate in candidates) {
            val lower = candidate.lowercase(Locale.US)
            when {
                lower.endsWith(".mkv") -> return "mkv"
                lower.endsWith(".webm") -> return "webm"
                lower.endsWith(".mov") -> return "mov"
                lower.endsWith(".m4v") -> return "m4v"
                lower.endsWith(".ts") -> return "ts"
                lower.endsWith(".mp4") -> return "mp4"
            }
        }
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        return when {
            mime.contains("matroska") || mime.contains("mkv") -> "mkv"
            mime.contains("webm") -> "webm"
            mime.contains("mp2t") -> "ts"
            else -> "mp4"
        }
    }

    fun mimeTypeForExtension(ext: String): String = when (ext.lowercase(Locale.US)) {
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "ts" -> "video/mp2t"
        else -> "video/mp4"
    }

    fun getAvailableBytes(context: Context): Long {
        return runCatching {
            val dir = getDownloadsDir(context)
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes
        }.getOrDefault(Long.MAX_VALUE)
    }

    fun hasEnoughDiskSpace(context: Context, remainingBytesNeeded: Long): Boolean {
        if (remainingBytesNeeded <= 0L) {
            return getAvailableBytes(context) > MIN_FREE_MARGIN_BYTES
        }
        return getAvailableBytes(context) >= (remainingBytesNeeded + MIN_FREE_MARGIN_BYTES)
    }

    fun commitPartToFinal(partFile: File, finalFile: File): Boolean {
        if (!partFile.exists() || partFile.length() <= 0L) return false
        if (finalFile.exists()) {
            finalFile.delete()
        }
        if (partFile.renameTo(finalFile)) {
            return true
        }
        // Fallback copy+delete if rename across mounts ever occurs
        return runCatching {
            partFile.inputStream().use { input ->
                finalFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            partFile.delete()
            finalFile.exists() && finalFile.length() > 0L
        }.getOrDefault(false)
    }

    fun deleteFilesForPaths(localFilePath: String?, tempFilePath: String?) {
        listOfNotNull(localFilePath, tempFilePath)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .forEach { path ->
                runCatching {
                    val file = File(path)
                    if (file.exists()) {
                        file.delete()
                    }
                }
            }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return ""
        return "${formatBytes(bytesPerSec)}/s"
    }

    private fun sanitizeToken(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return cleaned.take(48).ifBlank { "item" }
    }
}

/**
 * Shared in-memory + SharedPreferences cache for probed offline download video durations.
 * Caches negative probe sentinel (-1) in memory so unprobeable containers are not re-probed
 * repeatedly when rows re-enter LazyColumn composition, and supports eviction on delete/clear.
 */
object DownloadDurationCache {
    private const val PREFS_NAME = "downloads_duration_cache_v1"
    private const val NEGATIVE_PROBE_SENTINEL = -1
    private val memoryCache = java.util.concurrent.ConcurrentHashMap<String, Int>()
    @Volatile
    private var prefsLoaded = false

    private fun ensureLoaded(context: Context) {
        if (prefsLoaded) return
        synchronized(this) {
            if (prefsLoaded) return
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.all.forEach { (k, v) ->
                    val secs = (v as? Int) ?: return@forEach
                    if (secs > 0) {
                        memoryCache[k] = secs
                    }
                }
            }
            prefsLoaded = true
        }
    }

    fun getPositiveCachedOrNull(downloadId: String): Int? {
        return memoryCache[downloadId]?.takeIf { it > 0 }
    }

    fun hasAttemptedProbe(downloadId: String): Boolean {
        return memoryCache.containsKey(downloadId)
    }

    fun getOrLoadPositive(context: Context, downloadId: String): Int? {
        memoryCache[downloadId]?.let { cached ->
            return cached.takeIf { it > 0 }
        }
        ensureLoaded(context)
        return memoryCache[downloadId]?.takeIf { it > 0 }
    }

    fun recordProbeResult(downloadId: String, seconds: Int, context: Context? = null) {
        if (seconds > 0) {
            memoryCache[downloadId] = seconds
            context?.let { ctx ->
                runCatching {
                    ctx.applicationContext
                        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putInt(downloadId, seconds)
                        .apply()
                }
            }
        } else {
            memoryCache[downloadId] = NEGATIVE_PROBE_SENTINEL
        }
    }

    fun remove(context: Context, downloadId: String) {
        memoryCache.remove(downloadId)
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(downloadId)
                .apply()
        }
    }

    fun removeAll(context: Context, downloadIds: Collection<String>) {
        if (downloadIds.isEmpty()) return
        downloadIds.forEach { memoryCache.remove(it) }
        runCatching {
            val editor = context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
            downloadIds.forEach { editor.remove(it) }
            editor.apply()
        }
    }
}
