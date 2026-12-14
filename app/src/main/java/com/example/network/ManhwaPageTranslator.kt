package com.example.network

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class ManhwaTranslationProvider(val id: String, val displayName: String) {
    GOOGLE("GOOGLE", "Google Translate"),
    AI("AI", "AI (Gemini)");

    companion object {
        fun fromId(raw: String?): ManhwaTranslationProvider {
            return if (raw.equals("AI", ignoreCase = true)) AI else GOOGLE
        }
    }
}

sealed interface ManhwaPageInput {
    val pageKey: String
    data class LocalFile(val file: File) : ManhwaPageInput {
        override val pageKey: String get() = file.absolutePath
    }
    data class RemoteUrl(val url: String) : ManhwaPageInput {
        override val pageKey: String get() = url
    }
}

data class ManhwaChapterTranslationSummary(
    val translatedPageFiles: Map<Int, File>,
    val scannedPageCount: Int,
    val translatedBubbleCount: Int,
    val failedPageCount: Int = 0,
    val usedGoogleFallbackForAi: Boolean = false
)

/**
 * High-speed parallel Manhwa OCR + translation + clean inpainting pipeline.
 * Supports tiled high-res webtoon OCR, scroll-priority ordering, chapter phrase caching,
 * and unified Google Translate Online / Gemini AI execution.
 */
object ManhwaPageTranslator {
    private const val TAG = "ManhwaPageTranslator"
    private const val CACHE_DIR_NAME = "manhwa_translated_pages_v2"
    private const val MAX_WEBTOON_WIDTH = 1600
    private const val MAX_DECODE_PIXELS = 14_000_000L
    private const val OCR_TILE_HEIGHT = 1800
    private const val OCR_TILE_OVERLAP = 260
    private const val PAGE_WORKERS = 3
    private const val TRANSLATE_CONCURRENCY = 2

    private fun getChapterCacheDir(
        context: Context,
        chapterUrl: String,
        targetLang: String,
        provider: ManhwaTranslationProvider
    ): File {
        val cleanLang = targetLang.trim().lowercase(Locale.ROOT).ifBlank { "ar" }
        val keyHash = sha256("${chapterUrl.trim().trimEnd('/')}|$cleanLang|${provider.id}").take(24)
        return File(context.applicationContext.cacheDir, "$CACHE_DIR_NAME/$keyHash").apply {
            if (!exists()) mkdirs()
        }
    }

    private fun getCachedPageFile(
        chapterCacheDir: File,
        pageIndex: Int,
        pageKey: String
    ): File {
        val pageHash = sha256(pageKey).take(10)
        return File(chapterCacheDir, "page_${pageIndex}_$pageHash.jpg")
    }

    private fun getDoneMarkerFile(chapterCacheDir: File): File =
        File(chapterCacheDir, ".chapter_scan_done")

    fun getCachedChapterTranslations(
        context: Context,
        chapterUrl: String,
        pageKeys: List<String>,
        targetLang: String,
        provider: ManhwaTranslationProvider
    ): Map<Int, File> {
        val dir = getChapterCacheDir(context, chapterUrl, targetLang, provider)
        if (!dir.exists()) return emptyMap()
        val result = LinkedHashMap<Int, File>()
        pageKeys.forEachIndexed { idx, key ->
            val f = getCachedPageFile(dir, idx, key)
            if (f.exists() && f.length() > 512L) {
                result[idx] = f
            }
        }
        return result
    }

    fun isChapterScanCached(
        context: Context,
        chapterUrl: String,
        targetLang: String,
        provider: ManhwaTranslationProvider
    ): Boolean {
        val dir = getChapterCacheDir(context, chapterUrl, targetLang, provider)
        return getDoneMarkerFile(dir).exists()
    }

    fun clearCachedChapterTranslations(
        context: Context,
        chapterUrl: String,
        targetLang: String,
        provider: ManhwaTranslationProvider
    ) {
        val dir = getChapterCacheDir(context, chapterUrl, targetLang, provider)
        if (dir.exists()) {
            runCatching { dir.deleteRecursively() }
        }
    }

    /**
     * Orders pages radiating outward from [priorityIndex] so the visible viewport page
     * translates immediately before off-screen pages.
     */
    internal fun buildPriorityPageOrder(totalPages: Int, priorityIndex: Int): List<Int> {
        if (totalPages <= 0) return emptyList()
        val anchor = priorityIndex.coerceIn(0, totalPages - 1)
        val order = ArrayList<Int>(totalPages)
        order.add(anchor)
        var offset = 1
        while (order.size < totalPages) {
            val forward = anchor + offset
            if (forward < totalPages) order.add(forward)
            val backward = anchor - offset
            if (backward >= 0) order.add(backward)
            offset++
        }
        return order
    }

    suspend fun translateChapterPages(
        context: Context,
        chapterUrl: String,
        pages: List<ManhwaPageInput>,
        targetLang: String,
        provider: ManhwaTranslationProvider,
        priorityPageIndex: Int = 0,
        onPageTranslated: (pageIndex: Int, outputFile: File) -> Unit,
        onProgress: (completedPages: Int, totalPages: Int) -> Unit
    ): ManhwaChapterTranslationSummary = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) {
            return@withContext ManhwaChapterTranslationSummary(emptyMap(), 0, 0)
        }

        val cleanLang = targetLang.trim().lowercase(Locale.ROOT).ifBlank { "ar" }
        val apiKey = if (provider == ManhwaTranslationProvider.AI) {
            SubtitleTranslator.resolveApiKey(context).also { resolved ->
                if (resolved.isBlank()) {
                    throw ManhwaGeminiTranslator.MissingOrInvalidGeminiKeyException(
                        "Add a Gemini API key in Settings -> Integrations, or switch Manhwa Engine to Google Translate in Settings -> Captions."
                    )
                }
            }
        } else {
            ""
        }

        val cacheDir = getChapterCacheDir(context, chapterUrl, cleanLang, provider)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val outFiles = Collections.synchronizedMap(LinkedHashMap<Int, File>())
        val phraseCache = ConcurrentHashMap<String, String>()
        val totalBubbles = AtomicInteger(0)
        val failedPages = AtomicInteger(0)
        val completedPages = AtomicInteger(0)
        val usedAiFallback = AtomicInteger(0)

        val pageSemaphore = Semaphore(PAGE_WORKERS)
        val translateSemaphore = Semaphore(TRANSLATE_CONCURRENCY)
        val orderedIndices = buildPriorityPageOrder(pages.size, priorityPageIndex)
        val total = pages.size

        try {
            coroutineScope {
                orderedIndices.map { idx ->
                    async(Dispatchers.IO) {
                        val pageInput = pages[idx]
                        pageSemaphore.withPermit {
                            val cachedFile = getCachedPageFile(cacheDir, idx, pageInput.pageKey)
                            if (cachedFile.exists() && cachedFile.length() > 512L) {
                                outFiles[idx] = cachedFile
                                onPageTranslated(idx, cachedFile)
                                onProgress(completedPages.incrementAndGet(), total)
                                return@async
                            }

                            val bitmap = loadPageBitmap(context, pageInput)
                            if (bitmap == null) {
                                failedPages.incrementAndGet()
                                onProgress(completedPages.incrementAndGet(), total)
                                return@async
                            }

                            try {
                                val rawBlocks = extractBlocksWithTiling(recognizer, bitmap)
                                var regions = ManhwaBubbleRenderer.mergeAdjacentTextBlocks(rawBlocks, bitmap)
                                var renderedBitmap: Bitmap? = null

                                val shouldRunVision = provider == ManhwaTranslationProvider.AI &&
                                    apiKey.isNotBlank() &&
                                    (regions.isEmpty() || (regions.sumOf { it.text.length } < 10 && bitmap.height > 1100))

                                if (regions.isNotEmpty() && !shouldRunVision) {
                                    val batchResult = translateSemaphore.withPermit {
                                        translateBatchUnified(
                                            texts = regions.map { it.text },
                                            targetLang = cleanLang,
                                            provider = provider,
                                            apiKey = apiKey,
                                            phraseCache = phraseCache
                                        )
                                    }
                                    if (batchResult.usedFallback) usedAiFallback.incrementAndGet()
                                    if (batchResult.translatedCount > 0) {
                                        totalBubbles.addAndGet(regions.size)
                                        renderedBitmap = ManhwaBubbleRenderer.renderTranslatedPageBitmap(
                                            sourceBitmap = bitmap,
                                            regions = regions,
                                            translations = batchResult.translations,
                                            targetLang = cleanLang
                                        )
                                    } else if (batchResult.hadErrors) {
                                        failedPages.incrementAndGet()
                                    }
                                } else if (shouldRunVision) {
                                    val visionBubbles = translateSemaphore.withPermit {
                                        ManhwaGeminiTranslator.detectAndTranslateWithGeminiVisionTiled(
                                            bitmap = bitmap,
                                            targetLang = cleanLang,
                                            apiKey = apiKey
                                        )
                                    }
                                    if (visionBubbles.isNotEmpty()) {
                                        regions = visionBubbles.map { it.first }
                                        totalBubbles.addAndGet(regions.size)
                                        renderedBitmap = ManhwaBubbleRenderer.renderTranslatedPageBitmap(
                                            sourceBitmap = bitmap,
                                            regions = regions,
                                            translations = visionBubbles.map { it.second },
                                            targetLang = cleanLang
                                        )
                                    } else if (regions.isNotEmpty()) {
                                        // Still translate the sparse Latin text if Vision found nothing additional
                                        val batchResult = translateSemaphore.withPermit {
                                            translateBatchUnified(
                                                texts = regions.map { it.text },
                                                targetLang = cleanLang,
                                                provider = provider,
                                                apiKey = apiKey,
                                                phraseCache = phraseCache
                                            )
                                        }
                                        if (batchResult.translatedCount > 0) {
                                            totalBubbles.addAndGet(regions.size)
                                            renderedBitmap = ManhwaBubbleRenderer.renderTranslatedPageBitmap(
                                                sourceBitmap = bitmap,
                                                regions = regions,
                                                translations = batchResult.translations,
                                                targetLang = cleanLang
                                            )
                                        }
                                    }
                                }

                                if (renderedBitmap != null) {
                                    try {
                                        val tempFile = File(cacheDir, "${cachedFile.name}.tmp")
                                        tempFile.outputStream().use { fos ->
                                            renderedBitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                                        }
                                        if (tempFile.exists() && tempFile.length() > 512L) {
                                            if (cachedFile.exists()) cachedFile.delete()
                                            if (!tempFile.renameTo(cachedFile)) {
                                                tempFile.copyTo(cachedFile, overwrite = true)
                                                tempFile.delete()
                                            }
                                            outFiles[idx] = cachedFile
                                            onPageTranslated(idx, cachedFile)
                                        }
                                    } finally {
                                        if (!renderedBitmap.isRecycled) renderedBitmap.recycle()
                                    }
                                }
                            } finally {
                                if (!bitmap.isRecycled) bitmap.recycle()
                            }
                            onProgress(completedPages.incrementAndGet(), total)
                        }
                    }
                }.awaitAll()
            }

            if (failedPages.get() == 0) {
                runCatching {
                    getDoneMarkerFile(cacheDir).writeText(System.currentTimeMillis().toString())
                }
            }

            val orderedOut = LinkedHashMap<Int, File>(outFiles.size)
            outFiles.entries.sortedBy { it.key }.forEach { (k, v) -> orderedOut[k] = v }

            ManhwaChapterTranslationSummary(
                translatedPageFiles = orderedOut,
                scannedPageCount = pages.size,
                translatedBubbleCount = totalBubbles.get(),
                failedPageCount = failedPages.get(),
                usedGoogleFallbackForAi = usedAiFallback.get() > 0
            )
        } finally {
            runCatching { recognizer.close() }
        }
    }

    /**
     * Scans tall webtoon strips in overlapping horizontal tiles so dialogue font sizes remain crisp
     * instead of getting squashed by single-bitmap downsampling.
     */
    private suspend fun extractBlocksWithTiling(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        bitmap: Bitmap
    ): List<ManhwaBubbleRenderer.RawTextBlock> {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return emptyList()

        if (h <= OCR_TILE_HEIGHT + 300) {
            val visionText = runCatching {
                recognizer.process(InputImage.fromBitmap(bitmap, 0)).awaitTask()
            }.getOrNull() ?: return emptyList()
            return extractRawBlocksFromText(visionText, offsetY = 0)
        }

        val allBlocks = ArrayList<ManhwaBubbleRenderer.RawTextBlock>()
        val step = (OCR_TILE_HEIGHT - OCR_TILE_OVERLAP).coerceAtLeast(600)
        var y = 0
        while (y < h) {
            val tileH = min(OCR_TILE_HEIGHT, h - y)
            val tile = Bitmap.createBitmap(bitmap, 0, y, w, tileH)
            try {
                val visionText = runCatching {
                    recognizer.process(InputImage.fromBitmap(tile, 0)).awaitTask()
                }.getOrNull()
                if (visionText != null) {
                    allBlocks.addAll(extractRawBlocksFromText(visionText, offsetY = y))
                }
            } finally {
                if (!tile.isRecycled) tile.recycle()
            }
            if (y + tileH >= h) break
            y += step
        }
        return ManhwaBubbleRenderer.deduplicateTileBlocks(allBlocks)
    }

    /**
     * Extracts text blocks while splitting any ML Kit TextBlock that accidentally merges
     * horizontally disparate columns or unusually distant stacked speech bubbles.
     */
    private fun extractRawBlocksFromText(
        visionText: Text,
        offsetY: Int
    ): List<ManhwaBubbleRenderer.RawTextBlock> {
        val list = ArrayList<ManhwaBubbleRenderer.RawTextBlock>(visionText.textBlocks.size * 2)
        for (block in visionText.textBlocks) {
            val blockBox = block.boundingBox ?: continue
            val lines = block.lines.filter { it.boundingBox != null && it.text.isNotBlank() }
            if (lines.size <= 1) {
                val cleaned = block.text.replace(Regex("""\s+"""), " ").trim()
                if (cleaned.isNotEmpty()) {
                    list.add(
                        ManhwaBubbleRenderer.RawTextBlock(
                            left = blockBox.left,
                            top = blockBox.top + offsetY,
                            right = blockBox.right,
                            bottom = blockBox.bottom + offsetY,
                            text = cleaned,
                            avgLineHeight = blockBox.height().toFloat().coerceAtLeast(10f)
                        )
                    )
                }
                continue
            }

            // Sub-group lines inside an ML Kit block if vertical/horizontal breaks suggest separate bubbles
            val sortedLines = lines.sortedWith(compareBy<Text.Line> { it.boundingBox!!.top }.thenBy { it.boundingBox!!.left })
            var grpLeft = sortedLines[0].boundingBox!!.left
            var grpTop = sortedLines[0].boundingBox!!.top
            var grpRight = sortedLines[0].boundingBox!!.right
            var grpBottom = sortedLines[0].boundingBox!!.bottom
            val grpTexts = mutableListOf(sortedLines[0].text.trim())
            val grpHeights = mutableListOf(sortedLines[0].boundingBox!!.height().toFloat().coerceAtLeast(10f))

            for (i in 1 until sortedLines.size) {
                val line = sortedLines[i]
                val lb = line.boundingBox!!
                val lineH = lb.height().toFloat().coerceAtLeast(10f)
                val avgH = grpHeights.average().toFloat().coerceAtLeast(10f)
                val vGap = max(0, lb.top - grpBottom)
                val grpCenter = (grpLeft + grpRight) / 2f
                val lineCenter = (lb.left + lb.right) / 2f
                val maxW = max(grpRight - grpLeft, lb.width()).coerceAtLeast(1)
                val horizOverlap = max(0, min(grpRight, lb.right) - max(grpLeft, lb.left))
                val sameBubbleLine = vGap <= max(avgH * 1.65f, 24f) &&
                    (horizOverlap > 0 || abs(grpCenter - lineCenter) <= maxW * 0.45f)

                if (sameBubbleLine) {
                    grpLeft = min(grpLeft, lb.left)
                    grpTop = min(grpTop, lb.top)
                    grpRight = max(grpRight, lb.right)
                    grpBottom = max(grpBottom, lb.bottom)
                    grpTexts.add(line.text.trim())
                    grpHeights.add(lineH)
                } else {
                    val joined = grpTexts.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
                    if (joined.isNotEmpty()) {
                        list.add(
                            ManhwaBubbleRenderer.RawTextBlock(
                                left = grpLeft,
                                top = grpTop + offsetY,
                                right = grpRight,
                                bottom = grpBottom + offsetY,
                                text = joined,
                                avgLineHeight = avgH
                            )
                        )
                    }
                    grpLeft = lb.left
                    grpTop = lb.top
                    grpRight = lb.right
                    grpBottom = lb.bottom
                    grpTexts.clear()
                    grpTexts.add(line.text.trim())
                    grpHeights.clear()
                    grpHeights.add(lineH)
                }
            }
            val tailJoined = grpTexts.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
            if (tailJoined.isNotEmpty()) {
                list.add(
                    ManhwaBubbleRenderer.RawTextBlock(
                        left = grpLeft,
                        top = grpTop + offsetY,
                        right = grpRight,
                        bottom = grpBottom + offsetY,
                        text = tailJoined,
                        avgLineHeight = grpHeights.average().toFloat().coerceAtLeast(10f)
                    )
                )
            }
        }
        return list
    }

    @OptIn(ExperimentalCoilApi::class)
    private suspend fun loadPageBitmap(
        context: Context,
        input: ManhwaPageInput
    ): Bitmap? = withContext(Dispatchers.IO) {
        when (input) {
            is ManhwaPageInput.LocalFile -> decodeWebtoonBitmapFromFile(input.file)
            is ManhwaPageInput.RemoteUrl -> {
                runCatching {
                    context.imageLoader.diskCache?.openSnapshot(input.url)?.use { snapshot ->
                        decodeWebtoonBitmapFromFile(snapshot.data.toFile())
                    }
                }.getOrNull()?.let { return@withContext it }

                val req = Request.Builder()
                    .url(input.url)
                    .header("Referer", "${ManhwaReadScraper.BASE_URL}/")
                    .header("User-Agent", ManhwaReadScraper.effectiveUserAgent())
                    .build()

                runCatching {
                    NetworkClient.okHttpClient.newCall(req).await().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val bytes = resp.body?.bytes() ?: return@use null
                        decodeWebtoonBitmapFromBytes(bytes)
                    }
                }.getOrNull()
            }
        }
    }

    private fun decodeWebtoonBitmapFromFile(file: File): Bitmap? {
        if (!file.exists() || file.length() <= 0L) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        val sample = computeWebtoonInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
    }

    private fun decodeWebtoonBitmapFromBytes(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        val sample = computeWebtoonInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    /**
     * Preserves crisp horizontal text detail on tall webtoon strips (`800 x 8000`) by sampling
     * based on width and total pixel budget instead of penalizing tall vertical height.
     */
    internal fun computeWebtoonInSampleSize(width: Int, height: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w > MAX_WEBTOON_WIDTH || (w.toLong() * h.toLong()) > MAX_DECODE_PIXELS) {
            sample *= 2
            w /= 2
            h /= 2
        }
        return sample.coerceAtLeast(1)
    }

    private data class UnifiedTranslationResult(
        val translations: List<String>,
        val translatedCount: Int,
        val usedFallback: Boolean,
        val hadErrors: Boolean
    )

    private suspend fun translateBatchUnified(
        texts: List<String>,
        targetLang: String,
        provider: ManhwaTranslationProvider,
        apiKey: String,
        phraseCache: ConcurrentHashMap<String, String>
    ): UnifiedTranslationResult {
        if (texts.isEmpty()) return UnifiedTranslationResult(emptyList(), 0, false, false)

        val resolved = HashMap<Int, String>(texts.size)
        val pending = ArrayList<Pair<Int, String>>(texts.size)
        for (i in texts.indices) {
            val normalized = ManhwaBubbleRenderer.normalizeOcrTextForTranslation(texts[i])
            val cached = phraseCache[normalized.lowercase(Locale.ROOT)]
            if (!cached.isNullOrBlank()) {
                resolved[i] = cached
            } else {
                pending.add(i to normalized)
            }
        }

        var usedFallback = false
        var hadErrors = false

        if (pending.isNotEmpty()) {
            val engineMap: Map<Int, String> = when (provider) {
                ManhwaTranslationProvider.AI -> {
                    val geminiMap = ManhwaGeminiTranslator.translateBatchWithGemini(pending, targetLang, apiKey)
                    val missed = pending.filter { (id, _) -> geminiMap[id].isNullOrBlank() }
                    if (missed.isNotEmpty()) {
                        usedFallback = true
                        val fallbackMap = translateBatchWithGoogle(missed, targetLang)
                        geminiMap + fallbackMap
                    } else {
                        geminiMap
                    }
                }
                ManhwaTranslationProvider.GOOGLE -> translateBatchWithGoogle(pending, targetLang)
            }

            for ((id, normSrc) in pending) {
                val tr = engineMap[id]?.trim()
                if (!tr.isNullOrBlank()) {
                    resolved[id] = tr
                    phraseCache[normSrc.lowercase(Locale.ROOT)] = tr
                } else {
                    hadErrors = true
                }
            }
        }

        val finalTranslations = texts.indices.map { idx ->
            resolved[idx]?.takeIf { it.isNotBlank() } ?: texts[idx]
        }
        return UnifiedTranslationResult(
            translations = finalTranslations,
            translatedCount = resolved.size,
            usedFallback = usedFallback,
            hadErrors = hadErrors
        )
    }

    private suspend fun translateBatchWithGoogle(
        batch: List<Pair<Int, String>>,
        targetLang: String
    ): Map<Int, String> {
        val out = LinkedHashMap<Int, String>(batch.size)
        // Pack chunks by both count (<=10) and character budget (<=900) so GET/POST batches stay reliable
        val chunks = ArrayList<List<Pair<Int, String>>>()
        var current = ArrayList<Pair<Int, String>>()
        var charBudget = 0
        for (item in batch) {
            val len = item.second.length + 8
            if (current.isNotEmpty() && (current.size >= 10 || charBudget + len > 900)) {
                chunks.add(current)
                current = ArrayList()
                charBudget = 0
            }
            current.add(item)
            charBudget += len
        }
        if (current.isNotEmpty()) chunks.add(current)

        for (chunk in chunks) {
            val combined = chunk.joinToString("\n") { (idx, txt) ->
                "[$idx] ${txt.replace("\n", " ").trim()}"
            }
            val batchResp = GoogleTranslateService.translateOnline(combined, targetLang).getOrNull()
            if (!batchResp.isNullOrBlank()) {
                out.putAll(parseIndexedLines(batchResp, chunk.map { it.first }.toSet()))
            }
        }

        val missing = batch.filter { (idx, _) -> out[idx].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            val sem = Semaphore(4)
            coroutineScope {
                missing.map { (idx, txt) ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            val single = GoogleTranslateService.translateOnline(txt, targetLang).getOrNull()
                            if (!single.isNullOrBlank()) {
                                synchronized(out) { out[idx] = single }
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        return out
    }

    /**
     * Parses `[0] text`, `[٠] text`, `0) text`, or inline `[0] ... [1] ...` responses cleanly,
     * normalizing Arabic-Indic digits so merged Google Translate lines never drop bubbles.
     */
    internal fun parseIndexedLines(
        responseText: String,
        expectedIds: Set<Int>
    ): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        val normalizedText = normalizeArabicIndicDigits(responseText.replace("**", ""))
            // Split inline multi-ID tags (e.g. "[0] foo [1] bar") onto separate lines
            .replace(Regex("""(?<=[^\n])\s+(?=[\[\(]\s*\d+\s*[\]\)])"""), "\n")

        val bracketRegex = Regex("""^\s*[\u200E\u200F]*[\[\(]\s*(\d+)\s*[\]\)]\s*[:\-–]?\s*(.+)$""")
        val numberedRegex = Regex("""^\s*[\u200E\u200F]*(\d+)\s*[\.\):\-]\s*(.+)$""")

        var lastMatchedId: Int? = null
        for (rawLine in normalizedText.lines()) {
            val cleaned = rawLine.trim()
            if (cleaned.isEmpty()) continue

            val m1 = bracketRegex.find(cleaned)
            if (m1 != null) {
                val id = m1.groupValues[1].toIntOrNull()
                val text = m1.groupValues[2].trim()
                if (id != null && (expectedIds.isEmpty() || id in expectedIds) && text.isNotEmpty()) {
                    out[id] = text
                    lastMatchedId = id
                    continue
                }
            }

            val m2 = numberedRegex.find(cleaned)
            if (m2 != null) {
                val id = m2.groupValues[1].toIntOrNull()
                val text = m2.groupValues[2].trim()
                if (id != null && (expectedIds.isEmpty() || id in expectedIds) && text.isNotEmpty()) {
                    out[id] = text
                    lastMatchedId = id
                    continue
                }
            }

            if (lastMatchedId != null && !cleaned.startsWith("```")) {
                out[lastMatchedId] = "${out[lastMatchedId]} $cleaned".replace(Regex("""\s+"""), " ").trim()
            }
        }
        return out
    }

    private fun normalizeArabicIndicDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '\u0660'..'\u0669' -> sb.append(('0'.code + (ch.code - '\u0660'.code)).toChar())
                in '\u06F0'..'\u06F9' -> sb.append(('0'.code + (ch.code - '\u06F0'.code)).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exc ->
            if (cont.isActive) cont.resumeWithException(exc)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
