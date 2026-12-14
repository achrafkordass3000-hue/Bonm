package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.network.NetworkClient
import com.example.network.SexMexScraper
import com.example.network.StashScene
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * On-device bounded thumbnail cache for SexMex scenes whose remote cover URLs carry
 * short-lived signed tokens (`contentthumbs` / CDN expiry).
 *
 * - Never uploaded to Supabase (kept purely local inside `filesDir/sexmex_cover_cache`).
 * - Provides instant, zero-flicker offline fallback while a background refresh updates
 *   any expired remote cover URL via [SexMexScraper.fetchFreshCoverUrl].
 * - Automatically caps total cached items & disk usage using LRU eviction.
 */
object SexMexCoverCache {

    private const val TAG = "SexMexCoverCache"
    private const val CACHE_DIR_NAME = "sexmex_cover_cache"
    private const val MAX_WIDTH_PX = 720
    private const val JPEG_QUALITY = 82
    private const val MAX_CACHED_FILES = 240
    private const val MAX_TOTAL_BYTES = 12L * 1024L * 1024L // 12 MB ceiling
    private const val MIN_VALID_IMAGE_BYTES = 1024

    private val inFlightTasks = ConcurrentHashMap<String, CompletableDeferred<File?>>()
    private val cacheSemaphore = Semaphore(4)
    private val cachedFileIndex = ConcurrentHashMap<String, File>()
    private val hashMemo = android.util.LruCache<String, String>(512)
    @Volatile
    private var isIndexWarmed = false

    fun warmIndexAsync(context: Context) {
        if (isIndexWarmed) return
        val appCtx = context.applicationContext
        try {
            val dir = File(appCtx.filesDir, CACHE_DIR_NAME)
            if (dir.exists()) {
                val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") && f.length() >= MIN_VALID_IMAGE_BYTES }
                files?.forEach { file ->
                    val key = file.name.removeSuffix(".jpg")
                    if (key.isNotEmpty()) {
                        cachedFileIndex[key] = file
                    }
                }
            }
            isIndexWarmed = true
        } catch (_: Exception) {}
    }

    fun isSexMexScene(scene: StashScene): Boolean {
        val studioIdLower = scene.studioId?.trim()?.lowercase(Locale.US).orEmpty()
        if (studioIdLower == "sexmex") return true
        val studioNameLower = scene.studioName?.trim()?.lowercase(Locale.US).orEmpty()
        if (studioNameLower == "sexmex") return true
        val idLower = scene.id.trim().lowercase(Locale.US)
        if (idLower.contains("sexmex") || idLower.startsWith("sexmex:")) return true
        val suLower = scene.studioUrl?.trim()?.lowercase(Locale.US).orEmpty()
        if (suLower.contains("sexmex.xxx")) return true
        if (scene.coverUrl?.contains("sexmex", ignoreCase = true) == true) return true
        if (scene.coverUrl?.contains("contentthumbs", ignoreCase = true) == true) return true
        if (scene.fallbackCoverUrl?.contains("sexmex", ignoreCase = true) == true) return true
        return scene.sceneUrls.any { it.url.contains("sexmex.xxx", ignoreCase = true) }
    }

    fun isTemporarySexMexCoverUrl(url: String?): Boolean {
        val lower = url?.trim()?.lowercase(Locale.US).orEmpty()
        if (lower.isEmpty()) return false
        return lower.contains("sexmex.xxx") ||
            lower.contains("contentthumbs") ||
            lower.contains("sexmex")
    }

    fun resolveScenePageUrl(scene: StashScene): String? {
        val idTrim = scene.id.trim()
        if (idTrim.startsWith("http://", ignoreCase = true) || idTrim.startsWith("https://", ignoreCase = true)) {
            if (idTrim.contains("sexmex.xxx", ignoreCase = true)) {
                return SexMexScraper.canonicalizeSceneUrl(idTrim)
            }
        }
        val studioUrl = scene.studioUrl?.trim().orEmpty()
        if (studioUrl.contains("sexmex.xxx", ignoreCase = true)) {
            return SexMexScraper.canonicalizeSceneUrl(studioUrl)
        }
        val linkUrl = scene.sceneUrls.firstOrNull {
            it.url.contains("sexmex.xxx", ignoreCase = true)
        }?.url
        if (!linkUrl.isNullOrBlank()) {
            return SexMexScraper.canonicalizeSceneUrl(linkUrl)
        }
        if (idTrim.startsWith("sexmex:", ignoreCase = true)) {
            val slug = idTrim.substringAfter(":").trim().trimStart('/')
            if (slug.isNotEmpty()) {
                val path = if (slug.endsWith(".html", ignoreCase = true)) slug else "$slug.html"
                return "https://sexmex.xxx/tour/updates/$path"
            }
        }
        return null
    }

    private fun cacheDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, CACHE_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    private fun hashKey(sceneKey: String): String {
        hashMemo.get(sceneKey)?.let { return it }
        val canonical = (SexMexScraper.canonicalizeSceneUrl(sceneKey.trim()) ?: sceneKey.trim()).lowercase(Locale.US)
        val digest = MessageDigest.getInstance("SHA-1").digest(canonical.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.US, "%02x", b))
        }
        val hashed = sb.toString()
        hashMemo.put(sceneKey, hashed)
        return hashed
    }

    /**
     * Strictly non-blocking UI-safe lookup using only the in-memory index.
     * Never hits disk or creates directories on the Main Thread.
     */
    fun getCachedCoverFileInMemory(context: Context, sceneId: String): File? {
        val trimmed = sceneId.trim()
        if (trimmed.isEmpty()) return null
        val key = hashKey(trimmed)
        cachedFileIndex[key]?.let { return it }
        if (!isIndexWarmed) {
            val appCtx = context.applicationContext
            com.example.GoonyApplication.appScope.launch(Dispatchers.IO) {
                warmIndexAsync(appCtx)
            }
        }
        return null
    }

    suspend fun resolveCachedCoverFile(context: Context, sceneId: String): File? {
        getCachedCoverFileInMemory(context, sceneId)?.let { mem ->
            return mem
        }
        return withContext(Dispatchers.IO) {
            getCachedCoverFile(context, sceneId)
        }
    }

    fun getCachedCoverFile(context: Context, sceneId: String): File? {
        val trimmed = sceneId.trim()
        if (trimmed.isEmpty()) return null
        val key = hashKey(trimmed)
        cachedFileIndex[key]?.let {
            if (it.exists() && it.length() >= MIN_VALID_IMAGE_BYTES) return it
            cachedFileIndex.remove(key, it)
        }
        val diskFile = File(cacheDir(context), "$key.jpg")
        if (diskFile.exists() && diskFile.length() >= MIN_VALID_IMAGE_BYTES) {
            cachedFileIndex[key] = diskFile
            return diskFile
        }
        if (!isIndexWarmed) {
            val appCtx = context.applicationContext
            com.example.GoonyApplication.appScope.launch(Dispatchers.IO) {
                warmIndexAsync(appCtx)
            }
        }
        return null
    }

    fun evictCover(context: Context, sceneId: String) {
        val trimmed = sceneId.trim()
        if (trimmed.isEmpty()) return
        val key = hashKey(trimmed)
        cachedFileIndex.remove(key)
        try {
            val file = File(cacheDir(context), "$key.jpg")
            if (file.exists()) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    suspend fun cacheCoverFromUrl(
        context: Context,
        sceneId: String,
        coverUrl: String,
        forceOverwrite: Boolean = false
    ): File? = withContext(Dispatchers.IO) {
        val cleanId = sceneId.trim()
        val cleanUrl = coverUrl.trim()
        if (cleanId.isEmpty() || !cleanUrl.startsWith("http", ignoreCase = true)) return@withContext null

        val key = hashKey(cleanId)
        val dir = cacheDir(context)
        val targetFile = File(dir, "$key.jpg")
        if (!forceOverwrite && targetFile.isFile && targetFile.length() >= MIN_VALID_IMAGE_BYTES) {
            cachedFileIndex[key] = targetFile
            return@withContext targetFile
        }

        if (!forceOverwrite) {
            inFlightTasks[key]?.let { existing ->
                return@withContext existing.await()
            }
        }

        val deferred = CompletableDeferred<File?>()
        val prev = inFlightTasks.putIfAbsent(key, deferred)
        if (prev != null && !forceOverwrite) {
            return@withContext prev.await()
        }

        try {
            val resultFile = cacheSemaphore.withPermit {
                if (!forceOverwrite && targetFile.isFile && targetFile.length() >= MIN_VALID_IMAGE_BYTES) {
                    cachedFileIndex[key] = targetFile
                    return@withPermit targetFile
                }

                val request = Request.Builder()
                    .url(cleanUrl)
                    .header("Referer", "https://sexmex.xxx/")
                    .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                    .build()

                val bytes = NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withPermit null
                    val bodyBytes = response.body?.bytes() ?: return@withPermit null
                    if (bodyBytes.size < MIN_VALID_IMAGE_BYTES) return@withPermit null
                    bodyBytes
                } ?: return@withPermit null

                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val srcW = bounds.outWidth
                val srcH = bounds.outHeight
                if (srcW <= 0 || srcH <= 0) return@withPermit null

                var sampleSize = 1
                while ((srcW / sampleSize) > MAX_WIDTH_PX * 2) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    ?: return@withPermit null

                val finalBitmap = if (decoded.width > MAX_WIDTH_PX) {
                    val targetH = ((decoded.height.toFloat() / decoded.width.toFloat()) * MAX_WIDTH_PX)
                        .toInt()
                        .coerceAtLeast(1)
                    val scaled = Bitmap.createScaledBitmap(decoded, MAX_WIDTH_PX, targetH, true)
                    if (scaled !== decoded) decoded.recycle()
                    scaled
                } else {
                    decoded
                }

                val tmpFile = File(dir, "$key.tmp")
                try {
                    FileOutputStream(tmpFile).use { fos ->
                        finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
                        fos.flush()
                    }
                } finally {
                    finalBitmap.recycle()
                }

                if (tmpFile.length() >= MIN_VALID_IMAGE_BYTES) {
                    if (targetFile.exists()) targetFile.delete()
                    if (!tmpFile.renameTo(targetFile)) {
                        tmpFile.copyTo(targetFile, overwrite = true)
                        tmpFile.delete()
                    }
                    cachedFileIndex[key] = targetFile
                    trimCacheIfNeeded(dir)
                    targetFile
                } else {
                    tmpFile.delete()
                    null
                }
            }
            deferred.complete(resultFile)
            resultFile
        } catch (e: Exception) {
            deferred.complete(null)
            Log.d(TAG, "Failed to cache SexMex cover for $cleanId: ${e.message}")
            null
        } finally {
            inFlightTasks.remove(key, deferred)
        }
    }

    private fun trimCacheIfNeeded(dir: File) {
        try {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") } ?: return
            var totalBytes = files.sumOf { it.length() }
            if (files.size <= MAX_CACHED_FILES && totalBytes <= MAX_TOTAL_BYTES) return

            val oldestFirst = files.sortedBy { it.lastModified() }
            var remainingCount = files.size
            for (file in oldestFirst) {
                if (remainingCount <= MAX_CACHED_FILES && totalBytes <= MAX_TOTAL_BYTES) break
                val len = file.length()
                if (file.delete()) {
                    cachedFileIndex.remove(file.name.removeSuffix(".jpg"))
                    remainingCount--
                    totalBytes -= len
                }
            }
        } catch (_: Exception) {
        }
    }
}
