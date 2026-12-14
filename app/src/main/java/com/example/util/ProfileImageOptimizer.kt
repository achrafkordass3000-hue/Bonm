package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.os.Build
import coil.Coil
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.data.util.ActorPhotoFraming
import com.example.network.NetworkClient
import com.example.network.SupabaseSyncService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class OptimizedProfileImage(
    val sourceUrl: String,
    val localFile: File,
    val width: Int,
    val height: Int,
    val compressedBytes: Long
)

/**
 * Memory-safe image downloader, downsampler, and local compressor for Account Profile/Background
 * and Saved Actor Photos:
 * - Enforces a strict 20 MB streaming download ceiling (no giant in-memory byte arrays)
 * - Uses two-pass BitmapFactory / BitmapRegionDecoder decoding (inJustDecodeBounds + power-of-2 inSampleSize)
 * - Saved Actor photos: crops only the selected Adjust Photo framing (expanded horizontally to 16:9
 *   up to 1920x1080 Full HD), deletes the uncropped original download & Coil cache immediately, and
 *   exposes an ephemeral remote preview request for re-adjusting later.
 */
object ProfileImageOptimizer {

    private const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L // 20 MB ceiling
    private const val PROFILE_MAX_EDGE = 512
    private const val BACKGROUND_MAX_WIDTH = 1280
    private const val BACKGROUND_MAX_HEIGHT = 720
    private const val ACTOR_CROP_MAX_WIDTH = ActorPhotoFraming.ACTOR_CROP_MAX_WIDTH
    private const val ACTOR_CROP_MAX_HEIGHT = ActorPhotoFraming.ACTOR_CROP_MAX_HEIGHT
    private const val JPEG_QUALITY = 84
    private const val ACTOR_JPEG_QUALITY = 88
    private const val MAX_CACHED_FILES = 16
    private const val ACTOR_MAX_CACHED_FILES = 300
    private const val ACTOR_MAX_TOTAL_BYTES = 60L * 1024L * 1024L
    private const val CACHE_DIR_NAME = "profile_media"
    private const val ACTOR_CACHE_DIR_NAME = "actor_media"
    private const val EPHEMERAL_PREVIEW_MEM_PREFIX = "ephemeral_actor_orig_"

    private data class CachedActorEntry(
        val file: File,
        val residualBiasX: Float = 0f,
        val residualBiasY: Float = 0f
    )

    data class ResolvedActorImageDisplay(
        val request: ImageRequest,
        val isCroppedLocalCache: Boolean,
        val zoom: Float,
        val biasX: Float,
        val biasY: Float
    )

    private val actorCacheIndex = ConcurrentHashMap<String, CachedActorEntry>()
    private val actorInFlightKeys = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var isActorIndexWarmed = false
    private val _actorMediaVersion = MutableStateFlow(0)
    val actorMediaVersion: StateFlow<Int> = _actorMediaVersion.asStateFlow()

    private fun mediaDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun actorMediaDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, ACTOR_CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    fun actorFramingKey(
        rawUrl: String,
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM
    ): String? {
        val cleanUrl = SupabaseSyncService.sanitizeAvatarUrl(rawUrl) ?: return null
        return sha256Short(
            ActorPhotoFraming.framingCacheSignature(
                cleanUrl = cleanUrl,
                posX = posX,
                posY = posY,
                zoom = zoom
            )
        )
    }

    private fun readResidualBiasMeta(dir: File, key: String): Pair<Float, Float> {
        val metaFile = File(dir, "act_${key}.meta")
        if (!metaFile.exists() || metaFile.length() == 0L) return 0f to 0f
        return runCatching {
            val parts = metaFile.readText(Charsets.UTF_8).trim().split(',')
            val bx = parts.getOrNull(0)?.toFloatOrNull()?.coerceIn(-1f, 1f) ?: 0f
            val by = parts.getOrNull(1)?.toFloatOrNull()?.coerceIn(-1f, 1f) ?: 0f
            bx to by
        }.getOrDefault(0f to 0f)
    }

    private fun writeResidualBiasMeta(dir: File, key: String, biasX: Float, biasY: Float) {
        val metaFile = File(dir, "act_${key}.meta")
        runCatching {
            metaFile.writeText(
                "${biasX.coerceIn(-1f, 1f)},${biasY.coerceIn(-1f, 1f)}",
                Charsets.UTF_8
            )
        }
    }

    fun warmActorIndexAsync(context: Context, forceReload: Boolean = false) {
        if (isActorIndexWarmed && !forceReload) return
        if (forceReload) {
            actorCacheIndex.clear()
        }
        runCatching {
            val dir = File(context.applicationContext.filesDir, ACTOR_CACHE_DIR_NAME)
            if (dir.exists()) {
                dir.listFiles { f -> f.isFile && f.name.startsWith("act_") && f.name.endsWith(".img") && f.length() > 0L }
                    ?.forEach { file ->
                        val key = file.name.removePrefix("act_").removeSuffix(".img")
                        if (key.isNotEmpty()) {
                            val (bx, by) = readResidualBiasMeta(dir, key)
                            actorCacheIndex[key] = CachedActorEntry(
                                file = file,
                                residualBiasX = bx,
                                residualBiasY = by
                            )
                        }
                    }
            }
            isActorIndexWarmed = true
        }
    }

    private fun getCachedActorEntry(
        context: Context,
        rawUrl: String,
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM
    ): CachedActorEntry? {
        val key = actorFramingKey(rawUrl, posX, posY, zoom) ?: return null
        actorCacheIndex[key]?.let { indexed ->
            if (indexed.file.exists() && indexed.file.length() > 0L) return indexed
            actorCacheIndex.remove(key)
        }
        if (isActorIndexWarmed) return null
        val dir = actorMediaDir(context)
        val file = File(dir, "act_${key}.img")
        return if (file.exists() && file.length() > 0L) {
            val (bx, by) = readResidualBiasMeta(dir, key)
            val entry = CachedActorEntry(file = file, residualBiasX = bx, residualBiasY = by)
            actorCacheIndex[key] = entry
            entry
        } else null
    }

    fun getCachedActorFile(
        context: Context,
        rawUrl: String,
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM
    ): File? = getCachedActorEntry(context, rawUrl, posX, posY, zoom)?.file

    fun hasCachedActorImage(
        context: Context,
        rawUrl: String,
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM
    ): Boolean = getCachedActorFile(context, rawUrl, posX, posY, zoom) != null

    fun resolveActorModel(
        context: Context,
        rawUrl: String,
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM
    ): Any {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return getCachedActorFile(context, trimmed, posX, posY, zoom) ?: trimmed
    }

    fun resolveActorDisplay(
        context: Context,
        rawUrl: String,
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM,
        sizePx: Int = 256,
        crossfadeMs: Int = 0,
        memoryKeySuffix: String = "",
        useLocalCache: Boolean = true
    ): ResolvedActorImageDisplay {
        val cleanUrl = rawUrl.trim()
        val cachedEntry = if (useLocalCache && cleanUrl.isNotEmpty()) {
            getCachedActorEntry(context, cleanUrl, posX, posY, zoom)
        } else null
        val model: Any = cachedEntry?.file ?: cleanUrl
        val request = ImageRequest.Builder(context)
            .data(model)
            .size(sizePx, sizePx)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .allowHardware(true)
            .apply {
                if (model is File) {
                    // Local cropped 1920x1080 copy already lives in filesDir/actor_media — avoid duplicating in Coil disk cache
                    diskCachePolicy(CachePolicy.DISABLED)
                    memoryCacheKey("${model.absolutePath}_${model.length()}_$memoryKeySuffix")
                } else {
                    diskCachePolicy(CachePolicy.ENABLED)
                    diskCacheKey(cleanUrl)
                    memoryCacheKey(if (memoryKeySuffix.isNotEmpty()) "${cleanUrl}_$memoryKeySuffix" else cleanUrl)
                }
                if (crossfadeMs > 0) crossfade(crossfadeMs) else crossfade(false)
            }
            .build()

        return if (cachedEntry != null) {
            ResolvedActorImageDisplay(
                request = request,
                isCroppedLocalCache = true,
                zoom = ActorPhotoFraming.DEFAULT_ZOOM,
                biasX = cachedEntry.residualBiasX,
                biasY = cachedEntry.residualBiasY
            )
        } else {
            val clampedX = posX.coerceIn(0f, 100f)
            val clampedY = posY.coerceIn(0f, 100f)
            ResolvedActorImageDisplay(
                request = request,
                isCroppedLocalCache = false,
                zoom = zoom.coerceIn(1.0f, 3.0f),
                biasX = (clampedX - 50f) / 50f,
                biasY = (clampedY - 50f) / 50f
            )
        }
    }

    fun buildActorImageRequest(
        context: Context,
        rawUrl: String,
        sizePx: Int = 256,
        crossfadeMs: Int = 0,
        memoryKeySuffix: String = "",
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM
    ): ImageRequest = resolveActorDisplay(
        context = context,
        rawUrl = rawUrl,
        posX = posX,
        posY = posY,
        zoom = zoom,
        sizePx = sizePx,
        crossfadeMs = crossfadeMs,
        memoryKeySuffix = memoryKeySuffix
    ).request

    /**
     * Ephemeral preview request used ONLY inside Adjust Photo to fetch the uncropped original
     * image transiently into volatile memory without writing persistent uncropped files to disk.
     */
    fun buildActorOriginalPreviewRequest(
        context: Context,
        rawUrl: String,
        sizePx: Int = 1024
    ): ImageRequest {
        val trimmed = rawUrl.trim()
        val cleanUrl = SupabaseSyncService.sanitizeAvatarUrl(trimmed) ?: trimmed
        return ImageRequest.Builder(context)
            .data(cleanUrl)
            .size(sizePx, sizePx)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .allowHardware(true)
            .diskCachePolicy(CachePolicy.DISABLED)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .memoryCacheKey("$EPHEMERAL_PREVIEW_MEM_PREFIX$cleanUrl")
            .crossfade(false)
            .build()
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun evictEphemeralActorPreviewCache(context: Context, rawUrls: Collection<String>) {
        if (rawUrls.isEmpty()) return
        runCatching {
            val loader = Coil.imageLoader(context.applicationContext)
            rawUrls.forEach { raw ->
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty()) {
                    val clean = SupabaseSyncService.sanitizeAvatarUrl(trimmed) ?: trimmed
                    loader.memoryCache?.remove(MemoryCache.Key("$EPHEMERAL_PREVIEW_MEM_PREFIX$clean"))
                    loader.memoryCache?.remove(MemoryCache.Key(clean))
                    loader.diskCache?.remove(clean)
                }
            }
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun evictCoilCacheForUrl(context: Context, rawUrl: String?) {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return
        runCatching {
            val loader = Coil.imageLoader(context.applicationContext)
            loader.diskCache?.remove(trimmed)
            loader.memoryCache?.apply {
                remove(MemoryCache.Key(trimmed))
                remove(MemoryCache.Key("${trimmed}_200"))
                remove(MemoryCache.Key("${trimmed}_256"))
                remove(MemoryCache.Key("$EPHEMERAL_PREVIEW_MEM_PREFIX$trimmed"))
            }
        }
    }

    fun deleteCachedActorImage(
        context: Context,
        rawUrl: String?,
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM
    ) {
        val key = rawUrl?.let { actorFramingKey(it, posX, posY, zoom) }
        if (key != null) {
            val removed = actorCacheIndex.remove(key)
            runCatching {
                removed?.file?.delete()
                val dir = actorMediaDir(context)
                File(dir, "act_${key}.img").takeIf { it.exists() }?.delete()
                File(dir, "act_${key}.meta").takeIf { it.exists() }?.delete()
            }
        }
        evictCoilCacheForUrl(context, rawUrl)
        _actorMediaVersion.update { it + 1 }
    }

    fun pruneOrphanedActorCache(context: Context, activeFramingKeys: Set<String>) {
        val dir = actorMediaDir(context)
        var changed = false
        runCatching {
            val files = dir.listFiles { f -> f.isFile && f.name.startsWith("act_") } ?: return
            for (file in files) {
                val key = when {
                    file.name.endsWith(".img") -> file.name.removePrefix("act_").removeSuffix(".img")
                    file.name.endsWith(".meta") -> file.name.removePrefix("act_").removeSuffix(".meta")
                    else -> null
                } ?: continue
                if (key !in activeFramingKeys) {
                    actorCacheIndex.remove(key)
                    if (file.delete()) {
                        changed = true
                    }
                }
            }
        }
        if (changed) {
            _actorMediaVersion.update { it + 1 }
        }
    }

    fun getCachedFile(context: Context, rawUrl: String, isBackground: Boolean): File? {
        val cleanUrl = SupabaseSyncService.sanitizeAvatarUrl(rawUrl) ?: return null
        val prefix = if (isBackground) "bg" else "pf"
        val file = File(mediaDir(context), "${prefix}_${sha256Short(cleanUrl)}.jpg")
        return if (file.exists() && file.length() > 0L) file else null
    }

    /**
     * Returns the locally compressed File when available for instant zero-jank Coil loading,
     * falling back safely to the sanitized remote URL.
     */
    fun resolveModel(context: Context, rawUrl: String, isBackground: Boolean): Any {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return getCachedFile(context, trimmed, isBackground) ?: trimmed
    }

    suspend fun ensureActorImageCached(
        context: Context,
        rawUrl: String,
        posX: Float = ActorPhotoFraming.DEFAULT_POS_X,
        posY: Float = ActorPhotoFraming.DEFAULT_POS_Y,
        zoom: Float = ActorPhotoFraming.DEFAULT_ZOOM
    ): File? = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!isActorIndexWarmed) warmActorIndexAsync(appContext)
        val cleanUrl = SupabaseSyncService.sanitizeAvatarUrl(rawUrl) ?: return@withContext null
        getCachedActorFile(appContext, cleanUrl, posX, posY, zoom)?.let { return@withContext it }

        val key = actorFramingKey(cleanUrl, posX, posY, zoom) ?: return@withContext null
        if (!actorInFlightKeys.add(key)) {
            return@withContext getCachedActorFile(appContext, cleanUrl, posX, posY, zoom)
        }

        val dir = actorMediaDir(appContext)
        val targetFile = File(dir, "act_${key}.img")
        val tmpDownload = File(appContext.cacheDir, "act_dl_${System.nanoTime()}.tmp")
        val tmpOutput = File(dir, "act_${key}.tmp")

        try {
            val request = Request.Builder()
                .url(cleanUrl)
                .header("Accept", "image/*,*/*;q=0.8")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                )
                .get()
                .build()

            var contentType = ""
            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotEmpty() &&
                    !contentType.startsWith("image/") &&
                    !contentType.contains("octet-stream")
                ) {
                    return@withContext null
                }
                val declaredLength = response.body?.contentLength() ?: -1L
                if (declaredLength > MAX_DOWNLOAD_BYTES) return@withContext null
                val bodyStream = response.body?.byteStream() ?: return@withContext null
                var totalRead = 0L
                FileOutputStream(tmpDownload).use { out ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = bodyStream.read(buffer)
                        if (read == -1) break
                        totalRead += read
                        if (totalRead > MAX_DOWNLOAD_BYTES) return@withContext null
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
            }

            if (contentType.contains("svg")) {
                moveTempIntoTarget(tmpDownload, targetFile)
                finalizeActorCacheEntry(appContext, dir, key, cleanUrl, targetFile, 0f, 0f)
                return@withContext targetFile
            }

            val cropResult = cropAndCompressActorFile(
                sourceFile = tmpDownload,
                outputFile = tmpOutput,
                posX = posX,
                posY = posY,
                zoom = zoom
            ) ?: return@withContext null

            moveTempIntoTarget(tmpOutput, targetFile)
            finalizeActorCacheEntry(
                appContext = appContext,
                dir = dir,
                key = key,
                cleanUrl = cleanUrl,
                targetFile = targetFile,
                residualBiasX = cropResult.residualBiasX,
                residualBiasY = cropResult.residualBiasY
            )
            return@withContext targetFile
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            return@withContext null
        } catch (_: Exception) {
            return@withContext null
        } finally {
            actorInFlightKeys.remove(key)
            // Always delete original downloaded temp file & any unfinished temp output
            runCatching { if (tmpDownload.exists()) tmpDownload.delete() }
            runCatching { if (tmpOutput.exists()) tmpOutput.delete() }
        }
    }

    /**
     * Crops [sourceFile] strictly to the Adjust Photo selection expanded to 16:9 (up to 1920x1080 Full HD)
     * and writes the compressed JPEG/WebP output to [outputFile].
     */
    internal fun cropAndCompressActorFile(
        sourceFile: File,
        outputFile: File,
        posX: Float,
        posY: Float,
        zoom: Float
    ): ActorPhotoFraming.ActorCropRect? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(sourceFile.absolutePath, boundsOpts)
        val rawW = boundsOpts.outWidth
        val rawH = boundsOpts.outHeight
        if (rawW <= 0 || rawH <= 0) return null

        val exifOrientation = readExifOrientation(sourceFile)
        val isSwapped = isExifDimensionsSwapped(exifOrientation)
        val effW = if (isSwapped) rawH else rawW
        val effH = if (isSwapped) rawW else rawH

        val cropRect = ActorPhotoFraming.computeFullHdCropRect(
            sourceWidth = effW,
            sourceHeight = effH,
            posX = posX,
            posY = posY,
            zoom = zoom,
            maxWidth = ACTOR_CROP_MAX_WIDTH,
            maxHeight = ACTOR_CROP_MAX_HEIGHT
        )

        val mimeLower = boundsOpts.outMimeType?.lowercase().orEmpty()
        val isHeifOrAvif = mimeLower.contains("heif") || mimeLower.contains("heic") || mimeLower.contains("avif")
        var finalBitmap = decodeCroppedActorBitmap(
            file = sourceFile,
            rawW = rawW,
            rawH = rawH,
            exifOrientation = exifOrientation,
            cropRect = cropRect,
            isHeifOrAvif = isHeifOrAvif
        ) ?: return null

        try {
            FileOutputStream(outputFile).use { out ->
                val compressed = if (finalBitmap.hasAlpha()) {
                    @Suppress("DEPRECATION")
                    val webpFmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        Bitmap.CompressFormat.WEBP
                    }
                    finalBitmap.compress(webpFmt, ACTOR_JPEG_QUALITY, out)
                } else {
                    finalBitmap.compress(Bitmap.CompressFormat.JPEG, ACTOR_JPEG_QUALITY, out)
                }
                if (!compressed) return null
                out.flush()
            }
            return cropRect
        } finally {
            if (!finalBitmap.isRecycled) finalBitmap.recycle()
        }
    }

    private fun finalizeActorCacheEntry(
        appContext: Context,
        dir: File,
        key: String,
        cleanUrl: String,
        targetFile: File,
        residualBiasX: Float,
        residualBiasY: Float
    ) {
        targetFile.setLastModified(System.currentTimeMillis())
        writeResidualBiasMeta(dir, key, residualBiasX, residualBiasY)
        actorCacheIndex[key] = CachedActorEntry(
            file = targetFile,
            residualBiasX = residualBiasX,
            residualBiasY = residualBiasY
        )
        // Delete any previously cached uncompressed original copy held by Coil
        evictCoilCacheForUrl(appContext, cleanUrl)
        pruneActorCache(dir)
        _actorMediaVersion.update { it + 1 }
    }

    private fun moveTempIntoTarget(src: File, dst: File) {
        if (dst.exists()) dst.delete()
        if (!src.renameTo(dst)) {
            src.copyTo(dst, overwrite = true)
            src.delete()
        }
    }

    private fun readExifOrientation(file: File): Int = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun isExifDimensionsSwapped(exifOrientation: Int): Boolean =
        exifOrientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            exifOrientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            exifOrientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            exifOrientation == ExifInterface.ORIENTATION_TRANSVERSE

    private fun buildExifMatrix(exifOrientation: Int): Matrix = Matrix().apply {
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
        }
    }

    private fun mapOrientedRectToRaw(
        orientedLeft: Int,
        orientedTop: Int,
        orientedWidth: Int,
        orientedHeight: Int,
        rawW: Int,
        rawH: Int,
        exifOrientation: Int
    ): Rect {
        val l = orientedLeft
        val t = orientedTop
        val r = orientedLeft + orientedWidth
        val b = orientedTop + orientedHeight
        val rawRect = when (exifOrientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> Rect(rawW - r, t, rawW - l, b)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> Rect(l, rawH - b, r, rawH - t)
            ExifInterface.ORIENTATION_ROTATE_180 -> Rect(rawW - r, rawH - b, rawW - l, rawH - t)
            ExifInterface.ORIENTATION_ROTATE_90 -> Rect(t, rawH - r, b, rawH - l)
            ExifInterface.ORIENTATION_ROTATE_270 -> Rect(rawW - b, l, rawW - t, r)
            ExifInterface.ORIENTATION_TRANSPOSE -> Rect(t, l, b, r)
            ExifInterface.ORIENTATION_TRANSVERSE -> Rect(rawW - b, rawH - r, rawW - t, rawH - l)
            else -> Rect(l, t, r, b)
        }
        return Rect(
            rawRect.left.coerceIn(0, max(0, rawW - 1)),
            rawRect.top.coerceIn(0, max(0, rawH - 1)),
            rawRect.right.coerceIn(1, rawW),
            rawRect.bottom.coerceIn(1, rawH)
        )
    }

    private fun decodeCroppedActorBitmap(
        file: File,
        rawW: Int,
        rawH: Int,
        exifOrientation: Int,
        cropRect: ActorPhotoFraming.ActorCropRect,
        isHeifOrAvif: Boolean
    ): Bitmap? {
        val sampleSize = calculatePowerOfTwoSampleSize(
            srcWidth = cropRect.width,
            srcHeight = cropRect.height,
            maxWidth = cropRect.targetWidth,
            maxHeight = cropRect.targetHeight
        )

        if (isHeifOrAvif && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val decoded = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, _, _ ->
                    decoder.setTargetSampleSize(sampleSize)
                    decoder.crop = Rect(
                        cropRect.left,
                        cropRect.top,
                        cropRect.left + cropRect.width,
                        cropRect.top + cropRect.height
                    )
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()
            if (decoded != null) {
                return scaleToExactTargetIfNeeded(decoded, cropRect.targetWidth, cropRect.targetHeight)
            }
        }

        // Fast OOM-safe partial region decode
        val rawCropRect = mapOrientedRectToRaw(
            orientedLeft = cropRect.left,
            orientedTop = cropRect.top,
            orientedWidth = cropRect.width,
            orientedHeight = cropRect.height,
            rawW = rawW,
            rawH = rawH,
            exifOrientation = exifOrientation
        )
        if (rawCropRect.width() > 0 && rawCropRect.height() > 0) {
            val regionBitmap = runCatching {
                @Suppress("DEPRECATION")
                val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(file.absolutePath)
                } else {
                    BitmapRegionDecoder.newInstance(file.absolutePath, false)
                }
                decoder?.let { regionDecoder ->
                    try {
                        val opts = BitmapFactory.Options().apply {
                            inSampleSize = sampleSize
                            inScaled = false
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                            inDither = true
                        }
                        regionDecoder.decodeRegion(rawCropRect, opts)
                    } finally {
                        regionDecoder.recycle()
                    }
                }
            }.getOrNull()
            if (regionBitmap != null) {
                val oriented = applyExifOrientation(regionBitmap, exifOrientation)
                return scaleToExactTargetIfNeeded(oriented, cropRect.targetWidth, cropRect.targetHeight)
            }
        }

        // Fallback full decode + exact oriented crop (e.g., formats without region decoder support)
        val effW = if (isExifDimensionsSwapped(exifOrientation)) rawH else rawW
        val effH = if (isExifDimensionsSwapped(exifOrientation)) rawW else rawH
        val fallbackScale = min(
            1f,
            max(
                (ACTOR_CROP_MAX_WIDTH * 2f) / max(1, effW).toFloat(),
                (ACTOR_CROP_MAX_HEIGHT * 2f) / max(1, effH).toFloat()
            )
        )
        val fallbackSample = if (fallbackScale < 1f) {
            calculatePowerOfTwoSampleSize(rawW, rawH, max(1, (rawW * fallbackScale).roundToInt()), max(1, (rawH * fallbackScale).roundToInt()))
        } else {
            1
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = fallbackSample
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inDither = true
        }
        val decodedFull = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return null
        val orientedFull = applyExifOrientation(decodedFull, exifOrientation)
        val scaleX = orientedFull.width.toFloat() / max(1, effW).toFloat()
        val scaleY = orientedFull.height.toFloat() / max(1, effH).toFloat()
        val subLeft = (cropRect.left * scaleX).roundToInt().coerceIn(0, max(0, orientedFull.width - 1))
        val subTop = (cropRect.top * scaleY).roundToInt().coerceIn(0, max(0, orientedFull.height - 1))
        val subW = (cropRect.width * scaleX).roundToInt().coerceIn(1, orientedFull.width - subLeft)
        val subH = (cropRect.height * scaleY).roundToInt().coerceIn(1, orientedFull.height - subTop)
        val cropped = if (subLeft == 0 && subTop == 0 && subW == orientedFull.width && subH == orientedFull.height) {
            orientedFull
        } else {
            Bitmap.createBitmap(orientedFull, subLeft, subTop, subW, subH).also {
                if (it !== orientedFull) orientedFull.recycle()
            }
        }
        return scaleToExactTargetIfNeeded(cropped, cropRect.targetWidth, cropRect.targetHeight)
    }

    private fun applyExifOrientation(bitmap: Bitmap, exifOrientation: Int): Bitmap {
        val matrix = buildExifMatrix(exifOrientation)
        if (matrix.isIdentity) return bitmap
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) {
            bitmap.recycle()
        }
        return rotated
    }

    private fun scaleToExactTargetIfNeeded(bitmap: Bitmap, targetWidth: Int, targetHeight: Int): Bitmap {
        if (bitmap.width <= targetWidth && bitmap.height <= targetHeight) return bitmap
        val scale = min(
            targetWidth.toFloat() / max(1, bitmap.width).toFloat(),
            targetHeight.toFloat() / max(1, bitmap.height).toFloat()
        )
        val dstW = max(1, (bitmap.width * scale).roundToInt())
        val dstH = max(1, (bitmap.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
        if (scaled !== bitmap) {
            bitmap.recycle()
        }
        return scaled
    }

    private fun pruneActorCache(dir: File) {
        runCatching {
            val files = dir.listFiles { f -> f.isFile && f.name.startsWith("act_") && f.name.endsWith(".img") } ?: return
            var totalBytes = files.sumOf { it.length() }
            if (files.size <= ACTOR_MAX_CACHED_FILES && totalBytes <= ACTOR_MAX_TOTAL_BYTES) return
            val sortedOldestFirst = files.sortedBy { it.lastModified() }
            var remainingCount = files.size
            for (file in sortedOldestFirst) {
                if (remainingCount <= ACTOR_MAX_CACHED_FILES && totalBytes <= ACTOR_MAX_TOTAL_BYTES) break
                val size = file.length()
                val key = file.name.removePrefix("act_").removeSuffix(".img")
                if (file.delete()) {
                    actorCacheIndex.remove(key)
                    File(dir, "act_${key}.meta").takeIf { it.exists() }?.delete()
                    totalBytes -= size
                    remainingCount--
                }
            }
        }
    }

    suspend fun validateAndOptimizeImage(
        context: Context,
        rawUrl: String,
        isBackground: Boolean
    ): Result<OptimizedProfileImage> = withContext(Dispatchers.IO) {
        val cleanUrl = SupabaseSyncService.sanitizeAvatarUrl(rawUrl)
            ?: return@withContext Result.failure(
                IllegalArgumentException("URL must start with https:// or http:// (local files and base64 are disabled).")
            )

        val appContext = context.applicationContext
        val dir = mediaDir(appContext)
        val prefix = if (isBackground) "bg" else "pf"
        val targetFile = File(dir, "${prefix}_${sha256Short(cleanUrl)}.jpg")

        // Fast path: already downloaded, downsampled, and compressed locally
        if (targetFile.exists() && targetFile.length() > 0L) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(targetFile.absolutePath, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                targetFile.setLastModified(System.currentTimeMillis())
                return@withContext Result.success(
                    OptimizedProfileImage(
                        sourceUrl = cleanUrl,
                        localFile = targetFile,
                        width = bounds.outWidth,
                        height = bounds.outHeight,
                        compressedBytes = targetFile.length()
                    )
                )
            } else {
                targetFile.delete()
            }
        }

        val tmpDownload = File(appContext.cacheDir, "pm_dl_${System.nanoTime()}.tmp")
        val tmpOutput = File(dir, "${prefix}_${sha256Short(cleanUrl)}.tmp")

        try {
            val request = Request.Builder()
                .url(cleanUrl)
                .header("Accept", "image/*,*/*;q=0.8")
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
                )
                .get()
                .build()

            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Could not load image (HTTP ${response.code}). Check the link and try again.")
                    )
                }

                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotEmpty() &&
                    !contentType.startsWith("image/") &&
                    !contentType.contains("octet-stream")
                ) {
                    return@withContext Result.failure(
                        IllegalArgumentException("This link does not point to a direct image file.")
                    )
                }

                val declaredLength = response.body?.contentLength() ?: -1L
                if (declaredLength > MAX_DOWNLOAD_BYTES) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Image is too large (max 20 MB). Please use a smaller image link.")
                    )
                }

                val bodyStream = response.body?.byteStream()
                    ?: return@withContext Result.failure(
                        IllegalStateException("Empty image response from server.")
                    )

                var totalRead = 0L
                FileOutputStream(tmpDownload).use { out ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = bodyStream.read(buffer)
                        if (read == -1) break
                        totalRead += read
                        if (totalRead > MAX_DOWNLOAD_BYTES) {
                            return@withContext Result.failure(
                                IllegalArgumentException("Image exceeds the 20 MB limit. Please use a smaller image link.")
                            )
                        }
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
            }

            // Pass 1: Read original dimensions without allocating pixels
            val boundsOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeFile(tmpDownload.absolutePath, boundsOpts)
            val srcWidth = boundsOpts.outWidth
            val srcHeight = boundsOpts.outHeight
            if (srcWidth <= 0 || srcHeight <= 0) {
                return@withContext Result.failure(
                    IllegalArgumentException("Could not decode an image from this URL. Check the link and try again.")
                )
            }

            val reqMaxWidth = if (isBackground) BACKGROUND_MAX_WIDTH else PROFILE_MAX_EDGE
            val reqMaxHeight = if (isBackground) BACKGROUND_MAX_HEIGHT else PROFILE_MAX_EDGE

            val sampleSize = calculatePowerOfTwoSampleSize(
                srcWidth = srcWidth,
                srcHeight = srcHeight,
                maxWidth = reqMaxWidth,
                maxHeight = reqMaxHeight
            )

            // Pass 2: Decode downsampled bitmap safely
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = if (isBackground) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                inDither = true
            }
            val decoded = BitmapFactory.decodeFile(tmpDownload.absolutePath, decodeOpts)
                ?: return@withContext Result.failure(
                    IllegalStateException("Unsupported or corrupted image format.")
                )

            var finalBitmap = decoded
            try {
                // Exact downscale pass if still larger than bounded target
                if (decoded.width > reqMaxWidth || decoded.height > reqMaxHeight) {
                    val scale = min(
                        reqMaxWidth.toFloat() / decoded.width.toFloat(),
                        reqMaxHeight.toFloat() / decoded.height.toFloat()
                    )
                    val dstW = max(1, (decoded.width * scale).roundToInt())
                    val dstH = max(1, (decoded.height * scale).roundToInt())
                    val scaled = Bitmap.createScaledBitmap(decoded, dstW, dstH, true)
                    if (scaled !== decoded) {
                        decoded.recycle()
                        finalBitmap = scaled
                    }
                }

                // Atomic compressed JPEG write
                FileOutputStream(tmpOutput).use { out ->
                    val ok = finalBitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    if (!ok) {
                        return@withContext Result.failure(
                            IllegalStateException("Failed to optimize image.")
                        )
                    }
                    out.flush()
                }

                moveTempIntoTarget(tmpOutput, targetFile)
                targetFile.setLastModified(System.currentTimeMillis())

                val outW = finalBitmap.width
                val outH = finalBitmap.height
                pruneCache(dir)

                Result.success(
                    OptimizedProfileImage(
                        sourceUrl = cleanUrl,
                        localFile = targetFile,
                        width = outW,
                        height = outH,
                        compressedBytes = targetFile.length()
                    )
                )
            } finally {
                if (!finalBitmap.isRecycled) {
                    finalBitmap.recycle()
                }
            }
        } catch (e: OutOfMemoryError) {
            Result.failure(
                IllegalStateException("Image resolution is too large for device memory. Try a smaller image URL.")
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(
                IllegalStateException(e.message?.takeIf { it.isNotBlank() } ?: "Could not load image from this URL.")
            )
        } finally {
            runCatching { if (tmpDownload.exists()) tmpDownload.delete() }
            runCatching { if (tmpOutput.exists()) tmpOutput.delete() }
        }
    }

    /**
     * Silently optimizes a synced remote URL into the local cache if not already cached.
     */
    suspend fun ensureCachedInBackground(
        context: Context,
        rawUrl: String,
        isBackground: Boolean
    ): File? {
        val clean = SupabaseSyncService.sanitizeAvatarUrl(rawUrl) ?: return null
        getCachedFile(context, clean, isBackground)?.let { return it }
        return validateAndOptimizeImage(context, clean, isBackground).getOrNull()?.localFile
    }

    private fun calculatePowerOfTwoSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        maxWidth: Int,
        maxHeight: Int
    ): Int {
        var inSampleSize = 1
        // Keep at least 1x target so Bitmap.createScaledBitmap produces crisp filtered edges
        while ((srcWidth / (inSampleSize * 2)) >= maxWidth ||
            (srcHeight / (inSampleSize * 2)) >= maxHeight
        ) {
            inSampleSize *= 2
        }
        return max(1, inSampleSize)
    }

    private fun pruneCache(dir: File) {
        runCatching {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") } ?: return
            if (files.size <= MAX_CACHED_FILES) return
            files.sortedByDescending { it.lastModified() }
                .drop(MAX_CACHED_FILES)
                .forEach { it.delete() }
        }
    }
}
