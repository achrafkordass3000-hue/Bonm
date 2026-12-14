package com.example.downloads

import android.content.Context
import android.util.Log
import com.example.network.ManhwaChapterItem
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.network.NetworkClient
import com.example.network.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

object ManhwaChapterDownloadStatus {
    const val QUEUED = "QUEUED"
    const val FETCHING_PAGES = "FETCHING_PAGES"
    const val DOWNLOADING = "DOWNLOADING"
    const val PAUSED = "PAUSED"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"

    fun isInFlight(status: String): Boolean =
        status == FETCHING_PAGES || status == DOWNLOADING

    fun isPendingOrActive(status: String): Boolean =
        status == QUEUED || isInFlight(status)
}

data class ManhwaChapterDownload(
    val id: String,
    val seriesId: String,
    val seriesTitle: String,
    val seriesUrl: String,
    val coverUrl: String = "",
    val localCoverPath: String = "",
    val chapterNumber: Double = 0.0,
    val numberLabel: String = "",
    val chapterTitle: String,
    val chapterUrl: String,
    val chapterDirPath: String = "",
    val localPagePaths: List<String> = emptyList(),
    val totalPages: Int = 0,
    val downloadedPages: Int = 0,
    val downloadedBytes: Long = 0L,
    val status: String = ManhwaChapterDownloadStatus.QUEUED,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long = 0L
) {
    val progressFraction: Float
        get() = when {
            status == ManhwaChapterDownloadStatus.COMPLETED -> 1f
            totalPages > 0 -> (downloadedPages.toFloat() / totalPages.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    fun toSeriesItem(): ManhwaMediaItem = ManhwaMediaItem(
        id = seriesId,
        title = seriesTitle,
        posterUrl = localCoverPath.takeIf { it.isNotBlank() && File(it).exists() } ?: coverUrl,
        seriesUrl = seriesUrl,
        latestChapter = numberLabel.ifBlank { chapterTitle }
    )

    fun toChapterItem(): ManhwaChapterItem = ManhwaChapterItem(
        id = id,
        chapterNumber = chapterNumber,
        numberLabel = numberLabel,
        title = chapterTitle,
        chapterUrl = chapterUrl
    )
}

/**
 * Dedicated offline storage and sequential chapter-image download queue for Manhwa chapters.
 * Stores all page images inside app-private hidden storage (`vault_offline_manhwa/.nomedia`)
 * so Android system galleries never index chapter pages, and keeps chapters ready for instant offline reading.
 */
object ManhwaDownloadManager {
    private const val TAG = "ManhwaDownloadMgr"
    private const val FOLDER_NAME = "vault_offline_manhwa"
    private const val PREFS_NAME = "manhwa_downloads_manifest_v1"
    private const val KEY_ITEMS_JSON = "downloads_json"
    private const val PAGE_CONCURRENCY = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val diskLock = Any()
    private val queueMutex = Mutex()
    private val activeChapterJobs = ConcurrentHashMap<String, Job>()

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var isInitialized = false
    @Volatile
    private var queueLoopJob: Job? = null

    private val _downloads = MutableStateFlow<List<ManhwaChapterDownload>>(emptyList())
    val downloads: StateFlow<List<ManhwaChapterDownload>> = _downloads.asStateFlow()

    private val _activeCount = MutableStateFlow(0)
    val activeCount: StateFlow<Int> = _activeCount.asStateFlow()

    fun buildDownloadId(seriesKey: String, chapterUrl: String): String {
        val cleanSeries = sanitizeToken(seriesKey, 48)
        val cleanChap = sanitizeToken(
            chapterUrl.trim().trimEnd('/').lowercase(Locale.US).substringAfter("://", chapterUrl),
            72
        )
        return "${cleanSeries}__${cleanChap}"
    }

    fun initialize(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (isInitialized) return
        synchronized(stateLock) {
            if (isInitialized) return
            val loaded = loadManifestSync(ctx).map { entry ->
                if (ManhwaChapterDownloadStatus.isInFlight(entry.status)) {
                    entry.copy(status = ManhwaChapterDownloadStatus.QUEUED)
                } else if (entry.status == ManhwaChapterDownloadStatus.COMPLETED) {
                    val existingPages = entry.localPagePaths.filter { File(it).exists() }
                    if (existingPages.isEmpty()) {
                        entry.copy(
                            status = ManhwaChapterDownloadStatus.FAILED,
                            errorMessage = "Offline chapter files missing"
                        )
                    } else {
                        entry
                    }
                } else {
                    entry
                }
            }
            _downloads.value = loaded
            recomputeActiveCountLocked(loaded)
            isInitialized = true
            persistManifestSync(ctx, loaded)
        }
        if (_downloads.value.any { it.status == ManhwaChapterDownloadStatus.QUEUED }) {
            ensureQueueRunning(ctx)
        }
    }

    fun getRootDir(context: Context): File {
        val external = context.getExternalFilesDir(FOLDER_NAME)
        val base = if (external != null && (external.exists() || external.mkdirs())) {
            external
        } else {
            File(context.filesDir, FOLDER_NAME).apply {
                if (!exists()) mkdirs()
            }
        }
        val noMedia = File(base, ".nomedia")
        if (!noMedia.exists()) {
            runCatching { noMedia.createNewFile() }
        }
        return base
    }

    fun getSeriesDir(context: Context, seriesKey: String): File {
        val dir = File(getRootDir(context), "series_${sanitizeToken(seriesKey, 48)}")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getChapterDir(context: Context, seriesKey: String, chapterUrl: String): File {
        val chapToken = sanitizeToken(
            chapterUrl.trim().trimEnd('/').lowercase(Locale.US).substringAfterLast('/', chapterUrl),
            48
        )
        val hashSuffix = Integer.toHexString(chapterUrl.trimEnd('/').lowercase(Locale.US).hashCode())
        val dir = File(getSeriesDir(context, seriesKey), "chap_${chapToken}_$hashSuffix")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getCompletedLocalPages(seriesKey: String, chapterUrl: String): List<File>? {
        val targetId = buildDownloadId(seriesKey, chapterUrl)
        val entry = _downloads.value.firstOrNull {
            it.id == targetId || it.chapterUrl.trimEnd('/').equals(chapterUrl.trimEnd('/'), ignoreCase = true)
        } ?: return null
        if (entry.status != ManhwaChapterDownloadStatus.COMPLETED) return null
        val files = entry.localPagePaths.map { File(it) }.filter { it.exists() && it.length() > 0L }
        return files.takeIf { it.isNotEmpty() }
    }

    fun getDownloadByChapterUrl(seriesKey: String, chapterUrl: String): ManhwaChapterDownload? {
        val targetId = buildDownloadId(seriesKey, chapterUrl)
        return _downloads.value.firstOrNull {
            it.id == targetId || it.chapterUrl.trimEnd('/').equals(chapterUrl.trimEnd('/'), ignoreCase = true)
        }
    }

    fun computeTotalOfflineBytes(): Long {
        return _downloads.value.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
    }

    fun enqueueChapter(
        context: Context,
        series: ManhwaMediaItem,
        chapter: ManhwaChapterItem
    ): ManhwaChapterDownload {
        initialize(context)
        val ctx = context.applicationContext
        val seriesKey = ManhwaReadScraper.normalizeSeriesKey(series)
        val id = buildDownloadId(seriesKey, chapter.chapterUrl)
        val chapDir = getChapterDir(ctx, seriesKey, chapter.chapterUrl)
        val now = System.currentTimeMillis()

        val resultItem: ManhwaChapterDownload = synchronized(stateLock) {
            val current = _downloads.value.toMutableList()
            val existingIdx = current.indexOfFirst { it.id == id }
            if (existingIdx >= 0) {
                val existing = current[existingIdx]
                if (existing.status == ManhwaChapterDownloadStatus.COMPLETED &&
                    existing.localPagePaths.all { File(it).exists() }
                ) {
                    return existing
                }
                val refreshed = existing.copy(
                    seriesTitle = series.title.ifBlank { existing.seriesTitle },
                    coverUrl = series.posterUrl.ifBlank { existing.coverUrl },
                    status = ManhwaChapterDownloadStatus.QUEUED,
                    errorMessage = null,
                    updatedAt = now
                )
                current[existingIdx] = refreshed
                _downloads.value = current
                recomputeActiveCountLocked(current)
                persistManifestSync(ctx, current)
                refreshed
            } else {
                val created = ManhwaChapterDownload(
                    id = id,
                    seriesId = seriesKey,
                    seriesTitle = series.title,
                    seriesUrl = series.seriesUrl,
                    coverUrl = series.posterUrl,
                    chapterNumber = chapter.chapterNumber,
                    numberLabel = chapter.numberLabel,
                    chapterTitle = chapter.title,
                    chapterUrl = chapter.chapterUrl,
                    chapterDirPath = chapDir.absolutePath,
                    status = ManhwaChapterDownloadStatus.QUEUED,
                    createdAt = now,
                    updatedAt = now
                )
                val updated = listOf(created) + current
                _downloads.value = updated
                recomputeActiveCountLocked(updated)
                persistManifestSync(ctx, updated)
                created
            }
        }
        ensureQueueRunning(ctx)
        return resultItem
    }

    fun enqueueChapters(
        context: Context,
        series: ManhwaMediaItem,
        chapters: List<ManhwaChapterItem>
    ): Int {
        initialize(context)
        if (chapters.isEmpty()) return 0
        val ctx = context.applicationContext
        val seriesKey = ManhwaReadScraper.normalizeSeriesKey(series)
        val now = System.currentTimeMillis()
        var queuedCount = 0

        synchronized(stateLock) {
            val current = _downloads.value.toMutableList()
            // Preserve natural reading order when queueing multiple chapters
            val sorted = chapters.sortedBy { it.chapterNumber }
            for ((offset, chap) in sorted.withIndex()) {
                val id = buildDownloadId(seriesKey, chap.chapterUrl)
                val existingIdx = current.indexOfFirst { it.id == id }
                if (existingIdx >= 0) {
                    val existing = current[existingIdx]
                    val filesReady = existing.status == ManhwaChapterDownloadStatus.COMPLETED &&
                        existing.localPagePaths.isNotEmpty() &&
                        existing.localPagePaths.all { File(it).exists() }
                    if (!filesReady && !ManhwaChapterDownloadStatus.isPendingOrActive(existing.status)) {
                        current[existingIdx] = existing.copy(
                            status = ManhwaChapterDownloadStatus.QUEUED,
                            errorMessage = null,
                            updatedAt = now + offset
                        )
                        queuedCount++
                    }
                } else {
                    val chapDir = getChapterDir(ctx, seriesKey, chap.chapterUrl)
                    current.add(
                        0,
                        ManhwaChapterDownload(
                            id = id,
                            seriesId = seriesKey,
                            seriesTitle = series.title,
                            seriesUrl = series.seriesUrl,
                            coverUrl = series.posterUrl,
                            chapterNumber = chap.chapterNumber,
                            numberLabel = chap.numberLabel,
                            chapterTitle = chap.title,
                            chapterUrl = chap.chapterUrl,
                            chapterDirPath = chapDir.absolutePath,
                            status = ManhwaChapterDownloadStatus.QUEUED,
                            createdAt = now + offset,
                            updatedAt = now + offset
                        )
                    )
                    queuedCount++
                }
            }
            _downloads.value = current
            recomputeActiveCountLocked(current)
            persistManifestSync(ctx, current)
        }
        if (queuedCount > 0) {
            ensureQueueRunning(ctx)
        }
        return queuedCount
    }

    fun pauseChapter(context: Context, downloadId: String) {
        initialize(context)
        synchronized(stateLock) {
            activeChapterJobs.remove(downloadId)?.cancel()
            val ctx = context.applicationContext
            val current = _downloads.value.toMutableList()
            val idx = current.indexOfFirst { it.id == downloadId }
            if (idx >= 0 && ManhwaChapterDownloadStatus.isPendingOrActive(current[idx].status)) {
                current[idx] = current[idx].copy(
                    status = ManhwaChapterDownloadStatus.PAUSED,
                    updatedAt = System.currentTimeMillis()
                )
                _downloads.value = current
                recomputeActiveCountLocked(current)
                persistManifestSync(ctx, current)
            }
        }
    }

    fun resumeOrRetryChapter(context: Context, downloadId: String) {
        initialize(context)
        val ctx = context.applicationContext
        updateEntry(ctx, downloadId) { entry ->
            entry.copy(
                status = ManhwaChapterDownloadStatus.QUEUED,
                errorMessage = null,
                updatedAt = System.currentTimeMillis()
            )
        }
        ensureQueueRunning(ctx)
    }

    fun deleteChapter(context: Context, downloadId: String) {
        initialize(context)
        val ctx = context.applicationContext
        activeChapterJobs.remove(downloadId)?.cancel()
        var removedDir: String? = null
        synchronized(stateLock) {
            val current = _downloads.value
            val target = current.firstOrNull { it.id == downloadId }
            removedDir = target?.chapterDirPath
            val updated = current.filterNot { it.id == downloadId }
            _downloads.value = updated
            recomputeActiveCountLocked(updated)
            persistManifestSync(ctx, updated)
        }
        if (!removedDir.isNullOrBlank()) {
            scope.launch {
                runCatching { File(removedDir!!).deleteRecursively() }
            }
        }
    }

    fun deleteSeriesDownloads(context: Context, seriesId: String) {
        initialize(context)
        val ctx = context.applicationContext
        val dirsToDelete = mutableListOf<String>()
        synchronized(stateLock) {
            val current = _downloads.value
            val matching = current.filter { it.seriesId == seriesId }
            matching.forEach { item ->
                activeChapterJobs.remove(item.id)?.cancel()
                if (item.chapterDirPath.isNotBlank()) {
                    dirsToDelete.add(item.chapterDirPath)
                }
            }
            val updated = current.filterNot { it.seriesId == seriesId }
            _downloads.value = updated
            recomputeActiveCountLocked(updated)
            persistManifestSync(ctx, updated)
        }
        scope.launch {
            dirsToDelete.forEach { path -> runCatching { File(path).deleteRecursively() } }
            runCatching { getSeriesDir(ctx, seriesId).deleteRecursively() }
        }
    }

    fun clearCompleted(context: Context) {
        initialize(context)
        val ctx = context.applicationContext
        val dirs = mutableListOf<String>()
        synchronized(stateLock) {
            val current = _downloads.value
            current.filter { it.status == ManhwaChapterDownloadStatus.COMPLETED }.forEach {
                if (it.chapterDirPath.isNotBlank()) dirs.add(it.chapterDirPath)
            }
            val updated = current.filterNot { it.status == ManhwaChapterDownloadStatus.COMPLETED }
            _downloads.value = updated
            recomputeActiveCountLocked(updated)
            persistManifestSync(ctx, updated)
        }
        scope.launch {
            dirs.forEach { runCatching { File(it).deleteRecursively() } }
        }
    }

    fun clearAll(context: Context) {
        initialize(context)
        val ctx = context.applicationContext
        synchronized(stateLock) {
            _downloads.value.forEach { activeChapterJobs.remove(it.id)?.cancel() }
            _downloads.value = emptyList()
            _activeCount.value = 0
            persistManifestSync(ctx, emptyList())
        }
        scope.launch {
            runCatching { getRootDir(ctx).deleteRecursively() }
            runCatching { getRootDir(ctx) }
        }
    }

    private fun ensureQueueRunning(context: Context) {
        scope.launch {
            queueMutex.withLock {
                if (queueLoopJob?.isActive == true) return@withLock
                queueLoopJob = scope.launch {
                    try {
                        while (true) {
                            val candidate = synchronized(stateLock) {
                                val next = _downloads.value
                                    .filter { it.status == ManhwaChapterDownloadStatus.QUEUED }
                                    .minByOrNull { it.createdAt }
                                if (next != null) {
                                    val job = scope.launch(start = CoroutineStart.LAZY) {
                                        downloadSingleChapter(context.applicationContext, next)
                                    }
                                    activeChapterJobs[next.id] = job
                                    val currentList = _downloads.value.toMutableList()
                                    val idx = currentList.indexOfFirst { it.id == next.id }
                                    if (idx >= 0) {
                                        currentList[idx] = currentList[idx].copy(
                                            status = ManhwaChapterDownloadStatus.FETCHING_PAGES,
                                            errorMessage = null,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                        _downloads.value = currentList
                                        recomputeActiveCountLocked(currentList)
                                        persistManifestSync(context.applicationContext, currentList)
                                    }
                                    next.id to job
                                } else {
                                    null
                                }
                            } ?: break

                            val (pickedId, job) = candidate
                            try {
                                job.start()
                                job.join()
                            } finally {
                                activeChapterJobs.remove(pickedId, job)
                            }
                        }
                    } finally {
                        queueLoopJob = null
                    }
                }
            }
        }
    }

    private suspend fun downloadSingleChapter(
        context: Context,
        initial: ManhwaChapterDownload
    ) {
        val currentStatus = synchronized(stateLock) {
            _downloads.value.firstOrNull { it.id == initial.id }?.status
        }
        if (currentStatus != ManhwaChapterDownloadStatus.FETCHING_PAGES &&
            currentStatus != ManhwaChapterDownloadStatus.QUEUED
        ) {
            return
        }

        try {
            // 1. Cache series cover offline so thumbnails remain crisp without internet
            val localCoverPath = cacheSeriesCoverIfPossible(
                context = context,
                seriesId = initial.seriesId,
                coverUrl = initial.coverUrl
            ).orEmpty()

            // 2. Scrape ordered chapter page image URLs
            val pagesResult = ManhwaReadScraper.getChapterPages(
                chapterUrl = initial.chapterUrl,
                seriesUrl = initial.seriesUrl,
                context = context
            )
            val imageUrls = pagesResult.imageUrls
            if (imageUrls.isEmpty()) {
                throw Exception("No chapter images found on page")
            }

            val chapDir = initial.chapterDirPath
                .takeIf { it.isNotBlank() }
                ?.let { File(it).apply { mkdirs() } }
                ?: getChapterDir(context, initial.seriesId, initial.chapterUrl)

            updateEntry(context, initial.id) {
                if (it.status == ManhwaChapterDownloadStatus.PAUSED) {
                    it
                } else {
                    it.copy(
                        status = ManhwaChapterDownloadStatus.DOWNLOADING,
                        chapterDirPath = chapDir.absolutePath,
                        localCoverPath = localCoverPath.ifBlank { it.localCoverPath },
                        totalPages = imageUrls.size,
                        downloadedPages = 0,
                        downloadedBytes = 0L,
                        updatedAt = System.currentTimeMillis()
                    )
                }
            }

            val completedPagesCounter = AtomicInteger(0)
            val totalBytesCounter = AtomicLong(0L)
            val pageSemaphore = Semaphore(PAGE_CONCURRENCY)

            val savedPagePaths: List<String> = coroutineScope {
                imageUrls.mapIndexed { idx, imgUrl ->
                    async(Dispatchers.IO) {
                        pageSemaphore.withPermit {
                            val pageFile = downloadImageToDir(
                                targetDir = chapDir,
                                baseName = String.format(Locale.US, "page_%03d", idx + 1),
                                imageUrl = imgUrl,
                                referer = initial.chapterUrl
                            )
                            val pageCount = completedPagesCounter.incrementAndGet()
                            val bytesSoFar = totalBytesCounter.addAndGet(pageFile.length())
                            updateEntry(context, initial.id, persist = (pageCount % 3 == 0 || pageCount == imageUrls.size)) {
                                it.copy(
                                    downloadedPages = pageCount,
                                    downloadedBytes = bytesSoFar,
                                    updatedAt = System.currentTimeMillis()
                                )
                            }
                            pageFile.absolutePath
                        }
                    }
                }.awaitAll()
            }

            val finalNow = System.currentTimeMillis()
            updateEntry(context, initial.id) {
                if (it.status == ManhwaChapterDownloadStatus.PAUSED) {
                    it
                } else {
                    it.copy(
                        status = ManhwaChapterDownloadStatus.COMPLETED,
                        localCoverPath = localCoverPath.ifBlank { it.localCoverPath },
                        localPagePaths = savedPagePaths,
                        totalPages = savedPagePaths.size,
                        downloadedPages = savedPagePaths.size,
                        downloadedBytes = totalBytesCounter.get(),
                        errorMessage = null,
                        updatedAt = finalNow,
                        completedAt = finalNow
                    )
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) {
                // Pause/cancel handled by caller; do not mark FAILED unless still marked active
                return
            }
            Log.w(TAG, "Chapter download failed for ${initial.chapterTitle}: ${e.message}")
            updateEntry(context, initial.id) {
                if (it.status == ManhwaChapterDownloadStatus.PAUSED) {
                    it
                } else {
                    it.copy(
                        status = ManhwaChapterDownloadStatus.FAILED,
                        errorMessage = e.message ?: "Download failed",
                        updatedAt = System.currentTimeMillis()
                    )
                }
            }
        }
    }

    private suspend fun cacheSeriesCoverIfPossible(
        context: Context,
        seriesId: String,
        coverUrl: String
    ): String? {
        if (coverUrl.isBlank()) return null
        val seriesDir = getSeriesDir(context, seriesId)
        val existingCover = seriesDir.listFiles()?.firstOrNull {
            it.isFile && it.name.startsWith("cover.") && it.length() > 0L
        }
        if (existingCover != null) return existingCover.absolutePath
        return runCatching {
            downloadImageToDir(
                targetDir = seriesDir,
                baseName = "cover",
                imageUrl = coverUrl,
                referer = "${ManhwaReadScraper.BASE_URL}/"
            ).absolutePath
        }.getOrNull()
    }

    private suspend fun downloadImageToDir(
        targetDir: File,
        baseName: String,
        imageUrl: String,
        referer: String
    ): File = withContext(Dispatchers.IO) {
        if (!targetDir.exists()) targetDir.mkdirs()

        // Reuse already committed file when retrying a partially downloaded chapter
        val existing = targetDir.listFiles()?.firstOrNull {
            it.isFile && it.nameWithoutExtension == baseName && it.length() > 128L
        }
        if (existing != null) return@withContext existing

        val request = Request.Builder()
            .url(imageUrl)
            .header("Referer", referer)
            .header("User-Agent", ManhwaReadScraper.effectiveUserAgent())
            .build()

        val tmpFile = File(targetDir, "$baseName.tmp")
        NetworkClient.okHttpClient.newCall(request).await().use { response ->
            if (!response.isSuccessful) {
                throw Exception("Image HTTP ${response.code}")
            }
            val body = response.body ?: throw Exception("Empty image response")
            val contentType = response.header("Content-Type")
            val ext = detectImageExtension(imageUrl, contentType)
            val finalFile = File(targetDir, "$baseName.$ext")

            body.byteStream().use { input ->
                tmpFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 32 * 1024)
                }
            }
            if (!tmpFile.exists() || tmpFile.length() <= 0L) {
                tmpFile.delete()
                throw Exception("Downloaded empty image")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
            finalFile
        }
    }

    internal fun detectImageExtension(url: String, mimeType: String?): String {
        val cleanPath = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        when {
            cleanPath.endsWith(".webp") -> return "webp"
            cleanPath.endsWith(".png") -> return "png"
            cleanPath.endsWith(".gif") -> return "gif"
            cleanPath.endsWith(".jpeg") -> return "jpeg"
            cleanPath.endsWith(".jpg") -> return "jpg"
        }
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        return when {
            mime.contains("webp") -> "webp"
            mime.contains("png") -> "png"
            mime.contains("gif") -> "gif"
            else -> "jpg"
        }
    }

    private fun updateEntry(
        context: Context,
        id: String,
        persist: Boolean = true,
        transform: (ManhwaChapterDownload) -> ManhwaChapterDownload
    ) {
        synchronized(stateLock) {
            val current = _downloads.value
            val idx = current.indexOfFirst { it.id == id }
            if (idx < 0) return
            val updatedList = current.toMutableList()
            updatedList[idx] = transform(updatedList[idx])
            _downloads.value = updatedList
            recomputeActiveCountLocked(updatedList)
            if (persist) {
                persistManifestSync(context, updatedList)
            }
        }
    }

    private fun recomputeActiveCountLocked(list: List<ManhwaChapterDownload>) {
        _activeCount.value = list.count { ManhwaChapterDownloadStatus.isPendingOrActive(it.status) }
    }

    private fun loadManifestSync(context: Context): List<ManhwaChapterDownload> {
        synchronized(diskLock) {
            return runCatching {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val raw = prefs.getString(KEY_ITEMS_JSON, null) ?: return@runCatching emptyList()
                parseManifestJson(raw)
            }.getOrDefault(emptyList())
        }
    }

    private fun persistManifestSync(context: Context, list: List<ManhwaChapterDownload>) {
        synchronized(diskLock) {
            runCatching {
                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().putString(KEY_ITEMS_JSON, serializeManifestJson(list)).apply()
            }
        }
    }

    internal fun parseManifestJson(rawJson: String): List<ManhwaChapterDownload> {
        if (rawJson.isBlank()) return emptyList()
        val arr = JSONArray(rawJson)
        val out = ArrayList<ManhwaChapterDownload>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val chapterUrl = obj.optString("chapterUrl", "").trim()
            if (id.isEmpty() || chapterUrl.isEmpty()) continue
            val pagesArr = obj.optJSONArray("localPagePaths")
            val pagePaths = buildList {
                if (pagesArr != null) {
                    for (j in 0 until pagesArr.length()) {
                        val p = pagesArr.optString(j, "").trim()
                        if (p.isNotEmpty()) add(p)
                    }
                }
            }
            out.add(
                ManhwaChapterDownload(
                    id = id,
                    seriesId = obj.optString("seriesId", "").trim(),
                    seriesTitle = obj.optString("seriesTitle", "").trim(),
                    seriesUrl = obj.optString("seriesUrl", "").trim(),
                    coverUrl = obj.optString("coverUrl", "").trim(),
                    localCoverPath = obj.optString("localCoverPath", "").trim(),
                    chapterNumber = obj.optDouble("chapterNumber", 0.0),
                    numberLabel = obj.optString("numberLabel", "").trim(),
                    chapterTitle = obj.optString("chapterTitle", "").trim(),
                    chapterUrl = chapterUrl,
                    chapterDirPath = obj.optString("chapterDirPath", "").trim(),
                    localPagePaths = pagePaths,
                    totalPages = obj.optInt("totalPages", 0),
                    downloadedPages = obj.optInt("downloadedPages", 0),
                    downloadedBytes = obj.optLong("downloadedBytes", 0L),
                    status = obj.optString("status", ManhwaChapterDownloadStatus.QUEUED),
                    errorMessage = obj.optString("errorMessage", "").takeIf { it.isNotBlank() },
                    createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                    completedAt = obj.optLong("completedAt", 0L)
                )
            )
        }
        return out
    }

    internal fun serializeManifestJson(list: List<ManhwaChapterDownload>): String {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("seriesId", item.seriesId)
                    put("seriesTitle", item.seriesTitle)
                    put("seriesUrl", item.seriesUrl)
                    put("coverUrl", item.coverUrl)
                    put("localCoverPath", item.localCoverPath)
                    put("chapterNumber", item.chapterNumber)
                    put("numberLabel", item.numberLabel)
                    put("chapterTitle", item.chapterTitle)
                    put("chapterUrl", item.chapterUrl)
                    put("chapterDirPath", item.chapterDirPath)
                    put("localPagePaths", JSONArray(item.localPagePaths))
                    put("totalPages", item.totalPages)
                    put("downloadedPages", item.downloadedPages)
                    put("downloadedBytes", item.downloadedBytes)
                    put("status", item.status)
                    item.errorMessage?.let { put("errorMessage", it) }
                    put("createdAt", item.createdAt)
                    put("updatedAt", item.updatedAt)
                    put("completedAt", item.completedAt)
                }
            )
        }
        return arr.toString()
    }

    private fun sanitizeToken(raw: String, maxLen: Int): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return cleaned.take(maxLen).ifBlank { "item" }
    }
}
