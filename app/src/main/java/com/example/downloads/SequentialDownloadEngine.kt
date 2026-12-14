package com.example.downloads

import android.content.Context
import android.util.Log
import com.example.data.local.AppDatabase
import com.example.data.local.dao.DownloadDao
import com.example.data.local.entity.DownloadEntity
import com.example.data.local.entity.DownloadSourceType
import com.example.data.local.entity.DownloadStatus
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.toStashScene
import com.example.network.GofileScraper
import com.example.network.HosterSourceInspector
import com.example.network.NetworkClient
import com.example.network.PixeldrainScraper
import com.example.network.StashDbApiService
import com.example.network.StreamQuality
import com.example.network.VideoResolvers
import com.example.network.debrid.DebridManager
import com.example.network.debrid.DebridOrder
import com.example.network.debrid.DebridResult
import com.example.network.torrent.DatePatterns
import com.example.network.torrent.MagnetParser
import com.example.network.torrent.QueryBuilder
import com.example.network.torrent.TorrentScraper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Shared strictly-sequential download engine executed by [SequentialDownloadService]
 * (primary Foreground Service) and [SequentialDownloadWorker] (background fallback).
 *
 * Stability guarantees:
 * 1. Processes strictly ONE download at a time in FIFO order (queueOrder ASC, createdAt ASC).
 * 2. NEVER uses pre-extracted temporary Debrid links: resolves a fresh CDN link Just-In-Time
 *    only when an item reaches the head of the queue.
 * 3. Supports both Cached (instant) and Uncached (cloud-downloading) Debrid torrents by polling
 *    cleanly until the Debrid cloud finishes without marking the item failed prematurely.
 * 4. Streams to a `.part` file with HTTP Range resume (64KB buffer) and automatic link refresh
 *    if a temporary CDN URL expires mid-transfer (HTTP 401/403/404/410/429/416 or socket drop).
 * 5. Commits atomically into app-private `.nomedia` storage after pre-flight free-space checks.
 */
class SequentialDownloadEngine(
    private val context: Context,
    private val isStopped: () -> Boolean,
    private val onNotificationUpdate: suspend (
        title: String,
        subtitle: String,
        progressPercent: Int,
        indeterminate: Boolean
    ) -> Unit
) {

    companion object {
        private const val TAG = "SequentialDownloadEng"
        private const val BUFFER_SIZE = 64 * 1024
        private const val PROGRESS_DB_SYNC_INTERVAL_MS = 1800L
        private const val NOTIFICATION_SYNC_INTERVAL_MS = 1200L
        private const val STATUS_POLL_INTERVAL_MS = 900L
        private const val MAX_DEBRID_REFRESH_ATTEMPTS = 4
        private const val MAX_CLOUD_WAIT_CYCLES = 120 // ~20 minutes max for uncached Debrid cloud transfers
        private const val CLOUD_POLL_INTERVAL_SECONDS = 10
        private val XXXCLUB_DIRECT_URL_REGEX = Regex(
            """https?://(?:www\.)?xxxclub\.to/torrents/details/[^\s"'<>]+""",
            RegexOption.IGNORE_CASE
        )

        private val downloadHttpClient: OkHttpClient by lazy {
            NetworkClient.okHttpClient.newBuilder()
                .connectTimeout(25, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .callTimeout(0, TimeUnit.SECONDS) // Allow multi-gigabyte streaming transfers
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build()
        }
    }

    private data class ResolvedTransferTarget(
        val url: String,
        val headers: Map<String, String>,
        val suggestedFilename: String?,
        val expectedSizeBytes: Long?,
        val qualityLabel: String,
        val isHlsPlaylist: Boolean
    )

    private sealed class TransferOutcome {
        data class Completed(val finalFile: File, val finalBytes: Long, val mimeType: String) : TransferOutcome()
        object PausedOrRemoved : TransferOutcome()
        data class ExpiredLinkRetry(val reason: String) : TransferOutcome()
        data class Failed(val message: String) : TransferOutcome()
    }

    private val activeCallRef = AtomicReference<Call?>(null)

    suspend fun runSequentialQueueLoop() = withContext(Dispatchers.IO) {
        DownloadQueueController.queueExecutionMutex.withLock {
            val db = AppDatabase.getInstance(context.applicationContext)
            val downloadDao = db.downloadDao()

            // Recover any previously in-flight download interrupted by process death or reboot
            downloadDao.recoverInterruptedDownloads()

            onNotificationUpdate(
                "Preparing downloads...",
                "Checking download queue",
                0,
                true
            )

            try {
                while (!isStopped()) {
                    val nextItem = downloadDao.getNextQueuedOnce() ?: break
                    processSingleDownload(
                        item = nextItem,
                        downloadDao = downloadDao,
                        settingsProvider = { db.settingsDao().getSettingsOnce() ?: SettingsEntity() }
                    )
                }
            } catch (ce: CancellationException) {
                activeCallRef.getAndSet(null)?.cancel()
                withContext(NonCancellable) {
                    downloadDao.recoverInterruptedDownloads()
                }
                throw ce
            }
        }
    }

    private suspend fun processSingleDownload(
        item: DownloadEntity,
        downloadDao: DownloadDao,
        settingsProvider: suspend () -> SettingsEntity
    ) {
        val abortToken = DownloadQueueController.registerActiveTransfer(item.id) {
            activeCallRef.getAndSet(null)?.cancel()
        }
        try {
            processSingleDownloadInternal(
                item = item,
                downloadDao = downloadDao,
                settingsProvider = settingsProvider
            )
        } finally {
            DownloadQueueController.clearActiveTransfer(abortToken)
            activeCallRef.getAndSet(null)?.cancel()
        }
    }

    private suspend fun processSingleDownloadInternal(
        item: DownloadEntity,
        downloadDao: DownloadDao,
        settingsProvider: suspend () -> SettingsEntity
    ) {
        val displayTitle = resolveDisplayTitle(item)
        var currentItem = item

        if (!isStillRunnable(downloadDao, currentItem.id)) return

        // Phase 1: Ensure we have a durable source URI (magnet or direct page/file URL)
        if (currentItem.durableSourceUri.isBlank()) {
            if (downloadDao.updateInFlightStatus(
                    id = currentItem.id,
                    status = DownloadStatus.RESOLVING_SOURCE,
                    statusDetail = "Finding torrent source..."
                ) == 0
            ) {
                return
            }
            onNotificationUpdate(
                displayTitle,
                "Finding torrent source...",
                currentItem.progressPercent,
                true
            )

            val discovered = discoverDurableTorrentForScene(currentItem)
            if (!isStillRunnable(downloadDao, currentItem.id)) return

            if (discovered == null) {
                downloadDao.markFailedIfActive(
                    id = currentItem.id,
                    errorMessage = "No downloadable torrent or stream source found for this scene."
                )
                return
            }

            downloadDao.updateResolvedSource(
                id = currentItem.id,
                durableSourceUri = discovered.first,
                backupSourceUri = discovered.second,
                sourceType = if (MagnetParser.parseHash(discovered.first) != null) {
                    DownloadSourceType.DEBRID_MAGNET
                } else {
                    DownloadSourceType.DIRECT_URL
                },
                resolvedQualityLabel = discovered.third
            )
            currentItem = downloadDao.getById(currentItem.id) ?: return
            if (!isStillRunnable(downloadDao, currentItem.id)) return
        }

        // Phase 2 + 3: Just-In-Time Debrid/Direct resolution + Resumable Transfer with Expiry Recovery
        var attempt = 0
        var useBackupSource = false

        while (attempt < MAX_DEBRID_REFRESH_ATTEMPTS && !isStopped()) {
            if (!isStillRunnable(downloadDao, currentItem.id)) return
            attempt++

            var sourceUri = if (useBackupSource && currentItem.backupSourceUri.isNotBlank()) {
                currentItem.backupSourceUri.trim()
            } else {
                currentItem.durableSourceUri.trim()
            }

            if (sourceUri.isBlank()) {
                downloadDao.markFailedIfActive(currentItem.id, "Missing source link for download.")
                return
            }

            // If the durable source is an xxxclub.to details page URL, extract its real magnet URI first
            if (sourceUri.contains("xxxclub.to/torrents/details/", ignoreCase = true) &&
                MagnetParser.parseHash(sourceUri) == null
            ) {
                if (downloadDao.updateInFlightStatus(
                        id = currentItem.id,
                        status = DownloadStatus.RESOLVING_SOURCE,
                        statusDetail = "Extracting magnet from torrent page..."
                    ) == 0
                ) {
                    return
                }
                onNotificationUpdate(
                    displayTitle,
                    "Extracting magnet...",
                    currentItem.progressPercent,
                    true
                )
                val extractedMagnet = resolveXxxClubDetailsToMagnet(sourceUri, currentItem.preferredQuality)
                if (!isStillRunnable(downloadDao, currentItem.id)) return
                if (!extractedMagnet.isNullOrBlank()) {
                    sourceUri = extractedMagnet
                    if (!useBackupSource) {
                        downloadDao.updateResolvedSource(
                            id = currentItem.id,
                            durableSourceUri = sourceUri,
                            backupSourceUri = currentItem.backupSourceUri,
                            sourceType = DownloadSourceType.DEBRID_MAGNET,
                            resolvedQualityLabel = currentItem.resolvedQualityLabel
                        )
                        currentItem = downloadDao.getById(currentItem.id) ?: return
                    }
                } else {
                    if (!useBackupSource && currentItem.backupSourceUri.isNotBlank()) {
                        useBackupSource = true
                        continue
                    }
                    downloadDao.markFailedIfActive(currentItem.id, "Could not extract magnet link from torrent details page.")
                    return
                }
            }

            val isDebridSource = currentItem.sourceType == DownloadSourceType.DEBRID_MAGNET ||
                MagnetParser.parseHash(sourceUri) != null ||
                VideoResolvers.isHosterUrl(sourceUri)
            val detectedHoster = if (isDebridSource) null else HosterSourceInspector.detectHoster(sourceUri)
            val hosterLabel = detectedHoster?.displayName ?: "Debrid"

            val resolvingDetail = if (attempt == 1) {
                if (isDebridSource) {
                    "Extracting fresh Debrid link..."
                } else {
                    when (detectedHoster) {
                        HosterSourceInspector.SupportedHoster.PIXELDRAIN -> "Preparing Pixeldrain stream..."
                        HosterSourceInspector.SupportedHoster.BUNKR -> "Signing fresh Bunkr link..."
                        HosterSourceInspector.SupportedHoster.GOFILE -> "Acquiring fresh Gofile session..."
                        HosterSourceInspector.SupportedHoster.FILESTER -> "Minting fresh Filester token..."
                        HosterSourceInspector.SupportedHoster.CYBERFILE -> "Extracting fresh CyberFile link..."
                        HosterSourceInspector.SupportedHoster.DIRECT -> "Preparing direct stream..."
                        else -> "Extracting fresh $hosterLabel link..."
                    }
                }
            } else {
                "Refreshing expired $hosterLabel link ($attempt/$MAX_DEBRID_REFRESH_ATTEMPTS)..."
            }

            if (downloadDao.updateInFlightStatus(
                    id = currentItem.id,
                    status = DownloadStatus.RESOLVING_DEBRID,
                    statusDetail = resolvingDetail
                ) == 0
            ) {
                return
            }
            onNotificationUpdate(
                displayTitle,
                resolvingDetail,
                currentItem.progressPercent,
                true
            )

            if (attempt > 1) {
                DebridManager.invalidateCache(sourceUri)
            }

            val settings = settingsProvider()
            val resolvedResult = resolveFreshTransferTargetWithCloudPolling(
                item = currentItem,
                displayTitle = displayTitle,
                sourceUri = sourceUri,
                settings = settings,
                downloadDao = downloadDao,
                forceRefresh = attempt > 1
            )

            if (!isStillRunnable(downloadDao, currentItem.id) || isStopped()) return

            if (resolvedResult.isFailure) {
                val errMsg = resolvedResult.exceptionOrNull()?.message ?: "Failed to extract download link."
                // Try backup quality (e.g., 4K <-> 1080p) once if available
                if (!useBackupSource && currentItem.backupSourceUri.isNotBlank()) {
                    useBackupSource = true
                    continue
                }
                if (attempt < MAX_DEBRID_REFRESH_ATTEMPTS && isTransientResolveError(errMsg)) {
                    delay(2000L * attempt)
                    continue
                }
                downloadDao.markFailedIfActive(currentItem.id, errMsg)
                return
            }

            val target = resolvedResult.getOrThrow()

            // Switch to DOWNLOADING state atomically (returns 0 if concurrently paused/deleted)
            if (downloadDao.updateInFlightStatus(
                    id = currentItem.id,
                    status = DownloadStatus.DOWNLOADING,
                    statusDetail = "Connecting..."
                ) == 0
            ) {
                return
            }
            onNotificationUpdate(
                displayTitle,
                "Connecting...",
                currentItem.progressPercent,
                currentItem.totalBytes <= 0L
            )

            val outcome = if (target.isHlsPlaylist) {
                downloadHlsStreamToLocalFile(
                    item = currentItem,
                    displayTitle = displayTitle,
                    target = target,
                    downloadDao = downloadDao
                )
            } else {
                downloadProgressiveWithResume(
                    item = currentItem,
                    displayTitle = displayTitle,
                    target = target,
                    downloadDao = downloadDao
                )
            }

            when (outcome) {
                is TransferOutcome.Completed -> {
                    val updatedRows = downloadDao.markCompletedIfActive(
                        id = currentItem.id,
                        localFilePath = outcome.finalFile.absolutePath,
                        finalSizeBytes = outcome.finalBytes,
                        mimeType = outcome.mimeType
                    )
                    if (updatedRows > 0) {
                        DownloadNotificationHelper.showCompletedNotification(
                            context = context.applicationContext,
                            downloadId = currentItem.id,
                            title = displayTitle,
                            sizeBytes = outcome.finalBytes
                        )
                    } else if (downloadDao.getStatusById(currentItem.id) == null) {
                        // Row was deleted right as file finalized; clean up orphan file
                        runCatching { outcome.finalFile.delete() }
                    }
                    return
                }

                TransferOutcome.PausedOrRemoved -> {
                    return
                }

                is TransferOutcome.ExpiredLinkRetry -> {
                    if (isStopped() || !isStillRunnable(downloadDao, currentItem.id)) {
                        return
                    }
                    Log.w(TAG, "Refreshing expired/interrupted link for ${currentItem.id}: ${outcome.reason}")
                    DebridManager.invalidateCache(sourceUri)
                    DebridManager.invalidateCache(target.url)
                    if (attempt >= MAX_DEBRID_REFRESH_ATTEMPTS) {
                        downloadDao.markFailedIfActive(
                            currentItem.id,
                            "Download interrupted after $MAX_DEBRID_REFRESH_ATTEMPTS refreshes: ${outcome.reason}"
                        )
                        return
                    }
                    val backoffMs = if (outcome.reason.contains("429")) 3500L * attempt else 1500L * attempt
                    delay(backoffMs)
                    currentItem = downloadDao.getById(currentItem.id) ?: return
                }

                is TransferOutcome.Failed -> {
                    downloadDao.markFailedIfActive(currentItem.id, outcome.message)
                    return
                }
            }
        }
    }

    private suspend fun resolveXxxClubDetailsToMagnet(
        detailsUrl: String,
        preferredQuality: String
    ): String? {
        val cleanUrl = XXXCLUB_DIRECT_URL_REGEX.find(detailsUrl)?.value ?: detailsUrl
        val result = runCatching {
            TorrentScraper.directExtract(cleanUrl, context.applicationContext)
        }.getOrNull() ?: return null

        return when (preferredQuality.uppercase(Locale.US)) {
            "4K", "2160P" -> result.magnet2160p ?: result.magnet1080p ?: result.magnetVR
            "VR" -> result.magnetVR ?: result.magnet2160p ?: result.magnet1080p
            else -> result.magnet1080p ?: result.magnet2160p ?: result.magnetVR
        }?.takeIf { it.isNotBlank() }
    }

    private suspend fun discoverDurableTorrentForScene(item: DownloadEntity): Triple<String, String, String>? {
        val scene = item.toStashScene()
        val effectiveCode = item.javCode?.takeIf { it.isNotBlank() }
            ?: StashDbApiService.extractJavCode(scene.code, scene.title)
        val searchTitle = if (!effectiveCode.isNullOrBlank() && !scene.title.contains(effectiveCode, ignoreCase = true)) {
            "$effectiveCode ${scene.title}".trim()
        } else {
            scene.title
        }

        val directExtractCandidate = listOf(searchTitle, scene.studioUrl.orEmpty())
            .firstOrNull { it.contains("xxxclub.to/torrents/details/", ignoreCase = true) }

        val torrentResult = when {
            directExtractCandidate != null -> {
                val matched = XXXCLUB_DIRECT_URL_REGEX.find(directExtractCandidate)?.value ?: directExtractCandidate
                TorrentScraper.directExtract(matched, context.applicationContext)
            }

            QueryBuilder.extractJavMatch(searchTitle) != null -> {
                val javMatch = QueryBuilder.extractJavMatch(searchTitle)!!
                TorrentScraper.searchSukebei(javMatch, context.applicationContext).takeIf { it.hasResult }
            }

            else -> {
                val performers = (scene.femalePerformers.ifEmpty { scene.allPerformers })
                    .map { it.name.trim() }
                    .filter { it.isNotEmpty() }
                val studios = listOfNotNull(scene.studioName?.trim()?.takeIf { it.isNotEmpty() })
                val parsedDate = StashDbApiService.parseDateToMillis(scene.date)
                val dateStr = DatePatterns.formatDateStr(parsedDate)
                val datePatterns = DatePatterns.generatePatterns(
                    dateStr = dateStr,
                    targetDateMs = parsedDate
                )
                val queries = QueryBuilder.buildCascadeQueries(
                    title = searchTitle,
                    actors = performers,
                    studios = studios,
                    dateStr = dateStr,
                    extraSearchText = ""
                )
                TorrentScraper.executeQueriesLoop(
                    queries = queries,
                    datePatterns = datePatterns,
                    studios = studios,
                    actors = performers,
                    context = context.applicationContext
                )?.takeIf { it.hasResult }
            }
        } ?: return null

        val hdTarget = torrentResult.magnet1080p?.takeIf { it.isNotBlank() }
            ?: torrentResult.url1080p?.takeIf { it.isNotBlank() }
        val fourKTarget = torrentResult.magnet2160p?.takeIf { it.isNotBlank() }
            ?: torrentResult.url2160p?.takeIf { it.isNotBlank() }
        val vrTarget = torrentResult.magnetVR?.takeIf { it.isNotBlank() }
            ?: torrentResult.urlVR?.takeIf { it.isNotBlank() }

        val (primary, backup, qualityLabel) = when (item.preferredQuality.uppercase(Locale.US)) {
            "4K", "2160P" -> Triple(
                fourKTarget ?: hdTarget ?: vrTarget.orEmpty(),
                (hdTarget ?: vrTarget).takeIf { it != (fourKTarget ?: hdTarget ?: vrTarget) }.orEmpty(),
                when {
                    !fourKTarget.isNullOrBlank() -> "4K"
                    !hdTarget.isNullOrBlank() -> "1080p"
                    !vrTarget.isNullOrBlank() -> "VR"
                    else -> "1080p"
                }
            )
            "VR" -> Triple(
                vrTarget ?: fourKTarget ?: hdTarget.orEmpty(),
                (fourKTarget ?: hdTarget).takeIf { it != (vrTarget ?: fourKTarget ?: hdTarget) }.orEmpty(),
                when {
                    !vrTarget.isNullOrBlank() -> "VR"
                    !fourKTarget.isNullOrBlank() -> "4K"
                    else -> "1080p"
                }
            )
            else -> Triple(
                hdTarget ?: fourKTarget ?: vrTarget.orEmpty(),
                (fourKTarget ?: vrTarget).takeIf { it != (hdTarget ?: fourKTarget ?: vrTarget) }.orEmpty(),
                when {
                    !hdTarget.isNullOrBlank() -> "1080p"
                    !fourKTarget.isNullOrBlank() -> "4K"
                    !vrTarget.isNullOrBlank() -> "VR"
                    else -> "1080p"
                }
            )
        }

        if (primary.isBlank()) return null
        return Triple(primary, backup, qualityLabel)
    }

    /**
     * Resolves a fresh temporary download link Just-In-Time.
     * For uncached magnets, cleanly polls Debrid cloud progress until the torrent finishes caching
     * on Debrid servers instead of failing after the initial 38-second streaming timeout.
     */
    private suspend fun resolveFreshTransferTargetWithCloudPolling(
        item: DownloadEntity,
        displayTitle: String,
        sourceUri: String,
        settings: SettingsEntity,
        downloadDao: DownloadDao,
        forceRefresh: Boolean = false
    ): kotlin.Result<ResolvedTransferTarget> = coroutineScope {
        val orderEnum = when (settings.debridOrder) {
            "REAL_DEBRID_FIRST" -> DebridOrder.REAL_DEBRID_FIRST
            "TORBOX_FIRST" -> DebridOrder.TORBOX_FIRST
            else -> DebridOrder.AUTO
        }

        val lastLiveStatusPushMs = AtomicLong(0L)
        val resolutionFinished = AtomicBoolean(false)
        val livePushJobRef = AtomicReference<Job?>(null)
        fun pushLiveDebridStatus(msg: String) {
            if (resolutionFinished.get() || isStopped()) return
            val clean = msg.trim()
            if (clean.isEmpty()) return
            val now = System.currentTimeMillis()
            val prev = lastLiveStatusPushMs.get()
            if (now - prev >= 700L && lastLiveStatusPushMs.compareAndSet(prev, now)) {
                val job = launch(Dispatchers.IO) {
                    if (!resolutionFinished.get() && !isStopped()) {
                        val updated = downloadDao.updateDebridStatusDetailIfResolving(
                            id = item.id,
                            statusDetail = clean
                        )
                        if (updated > 0 && !resolutionFinished.get()) {
                            onNotificationUpdate(displayTitle, clean, item.progressPercent, true)
                        }
                    }
                }
                livePushJobRef.getAndSet(job)?.cancel()
            }
        }

        val isMagnet = MagnetParser.parseHash(sourceUri) != null
        if (isMagnet) {
            val debridManager = DebridManager(
                torboxKeyProvider = { settings.torboxApiKey },
                realDebridKeyProvider = { settings.realDebridApiKey },
                debridOrderProvider = { orderEnum }
            )

            var cloudCycle = 0
            while (cloudCycle < MAX_CLOUD_WAIT_CYCLES && !isStopped()) {
                if (!isStillRunnable(downloadDao, item.id)) {
                    resolutionFinished.set(true)
                    livePushJobRef.getAndSet(null)?.cancel()
                    return@coroutineScope kotlin.Result.failure(CancellationException("Paused or removed"))
                }

                // Pass episodeHint = null for single-scene torrents so VideoFilePicker picks the main video file
                val result = debridManager.resolve(
                    queryOrMagnet = sourceUri,
                    episodeHint = null,
                    onProgressUpdate = { statusMsg -> pushLiveDebridStatus(statusMsg) }
                )

                when (result) {
                    is DebridResult.Success -> {
                        resolutionFinished.set(true)
                        livePushJobRef.getAndSet(null)?.cancel()
                        val url = result.streamUrl.trim()
                        if (url.isBlank()) {
                            return@coroutineScope kotlin.Result.failure(IOException("Debrid returned an empty download URL."))
                        }
                        val inferredFromFile = inferQualityFromName(
                            filename = result.filename ?: sourceUri,
                            preferredQuality = item.preferredQuality,
                            existingLabel = item.resolvedQualityLabel
                        )
                        val quality = inferredFromFile.ifBlank { item.resolvedQualityLabel }
                        return@coroutineScope kotlin.Result.success(
                            ResolvedTransferTarget(
                                url = url,
                                headers = result.headers,
                                suggestedFilename = result.filename,
                                expectedSizeBytes = result.sizeBytes,
                                qualityLabel = quality,
                                isHlsPlaylist = url.contains(".m3u8", ignoreCase = true)
                            )
                        )
                    }

                    is DebridResult.Error -> {
                        if (isCloudDownloadingMessage(result.message)) {
                            cloudCycle++
                            val compactStatus = extractCompactCloudStatus(result.message)
                            downloadDao.updateDebridStatusDetailIfResolving(
                                id = item.id,
                                statusDetail = compactStatus
                            )
                            onNotificationUpdate(displayTitle, compactStatus, item.progressPercent, true)

                            // Interruptible wait between polls so Pause / Delete reacts within 1s
                            for (sec in 0 until CLOUD_POLL_INTERVAL_SECONDS) {
                                if (isStopped() || !isStillRunnable(downloadDao, item.id)) {
                                    resolutionFinished.set(true)
                                    livePushJobRef.getAndSet(null)?.cancel()
                                    return@coroutineScope kotlin.Result.failure(CancellationException("Paused or removed"))
                                }
                                delay(1000L)
                            }
                            continue
                        }
                        resolutionFinished.set(true)
                        livePushJobRef.getAndSet(null)?.cancel()
                        return@coroutineScope kotlin.Result.failure(IOException(result.message))
                    }
                }
            }

            return@coroutineScope kotlin.Result.failure(
                IOException("Debrid cloud download timed out waiting for seeders. Tap Retry later to resume.")
            )
        }

        // Supported stream hosters & direct video URLs — extracted Just-In-Time right now!
        return@coroutineScope runCatching {
            // Specialized Just-In-Time path for Gofile (supports gofile-clip:// targeted folder items + fresh Bearer token)
            if (GofileScraper.isGofileUrl(sourceUri)) {
                val clipTarget = GofileScraper.parseClipDurableUri(sourceUri)
                val streams = GofileScraper.extractStreams(
                    url = sourceUri,
                    targetFileId = clipTarget?.fileId,
                    forceRefreshSession = forceRefresh
                )
                val chosen = streams.firstOrNull { it.isDefault } ?: streams.firstOrNull()
                    ?: throw IOException("No downloadable video file found on Gofile.")
                val suggestedName = clipTarget?.nameHint ?: chosen.quality.takeIf { it.contains(".") }
                val label = item.resolvedQualityLabel.ifBlank { "Gofile" }
                return@runCatching ResolvedTransferTarget(
                    url = chosen.url.trim(),
                    headers = chosen.headers,
                    suggestedFilename = suggestedName,
                    expectedSizeBytes = item.totalBytes.takeIf { it > 0L },
                    qualityLabel = label,
                    isHlsPlaylist = isHlsQuality(chosen)
                )
            }

            // Specialized Just-In-Time path for Pixeldrain (canonical /api/file/{id} + Referer + metadata size/name)
            if (PixeldrainScraper.isPixeldrainUrl(sourceUri)) {
                val fileId = PixeldrainScraper.parseFileId(sourceUri)
                if (!fileId.isNullOrBlank()) {
                    val info = PixeldrainScraper.inspectFileInfo(fileId)
                    if (info != null && !info.isAvailable) {
                        throw IOException("Pixeldrain file is unavailable or has been removed.")
                    }
                    val streamUrl = "https://pixeldrain.com/api/file/$fileId"
                    val headers = mapOf(
                        "User-Agent" to NetworkClient.DEFAULT_BROWSER_UA,
                        "Referer" to "https://pixeldrain.com/"
                    )
                    val label = item.resolvedQualityLabel.ifBlank {
                        inferQualityFromName(info?.name, item.preferredQuality)
                    }
                    return@runCatching ResolvedTransferTarget(
                        url = streamUrl,
                        headers = headers,
                        suggestedFilename = info?.name,
                        expectedSizeBytes = info?.sizeBytes ?: item.totalBytes.takeIf { it > 0L },
                        qualityLabel = label,
                        isHlsPlaylist = false
                    )
                }
            }

            // All other supported hosters (Bunkr, Filester, CyberFile, PornHub, xHamster, Eporner, PornTrex, Debrid hosters, Direct)
            val resolved = VideoResolvers.resolve(
                rawUrl = sourceUri,
                torboxApiKey = settings.torboxApiKey,
                realDebridApiKey = settings.realDebridApiKey,
                debridOrder = orderEnum,
                episodeHint = null,
                forceRefresh = forceRefresh,
                onProgressUpdate = { statusMsg -> pushLiveDebridStatus(statusMsg) }
            )

            val allCandidates = buildList {
                resolved.qualities.forEach { q ->
                    add(q)
                    addAll(q.fallbackCandidates)
                }
            }.filter { it.url.isNotBlank() }

            if (allCandidates.isEmpty()) {
                throw IOException("No downloadable video streams were returned.")
            }

            // Strongly prefer direct progressive MP4/MKV/WEBM over HLS for exact Range resume & fast download
            val progressiveCandidates = allCandidates.filter { !isHlsQuality(it) }
            val chosen = if (progressiveCandidates.isNotEmpty()) {
                pickBestQuality(progressiveCandidates, item.preferredQuality)
            } else {
                pickBestQuality(allCandidates, item.preferredQuality)
            }

            val mergedHeaders = LinkedHashMap<String, String>().apply {
                putAll(resolved.headers)
                putAll(chosen.headers)
            }

            val suggestedName = chosen.quality.takeIf { it.contains(".") }
                ?: resolved.title.takeIf { it.isNotBlank() && !it.equals("Media Stream", ignoreCase = true) }

            val qualityLabel = item.resolvedQualityLabel.ifBlank {
                chosen.quality.takeIf {
                    it.isNotBlank() && !it.equals("Direct Stream", ignoreCase = true) && it.length <= 18
                } ?: HosterSourceInspector.detectHosterLabel(sourceUri) ?: "HD"
            }

            downloadDao.updateDebridStatusDetailIfResolving(
                id = item.id,
                statusDetail = "Starting transfer ($qualityLabel)..."
            )
            resolutionFinished.set(true)
            livePushJobRef.getAndSet(null)?.cancel()
            ResolvedTransferTarget(
                url = chosen.url.trim(),
                headers = mergedHeaders,
                suggestedFilename = suggestedName,
                expectedSizeBytes = item.totalBytes.takeIf { it > 0L },
                qualityLabel = qualityLabel,
                isHlsPlaylist = isHlsQuality(chosen)
            )
        }.also {
            resolutionFinished.set(true)
            livePushJobRef.getAndSet(null)?.cancel()
        }
    }

    private fun isCloudDownloadingMessage(message: String): Boolean {
        val lower = message.lowercase(Locale.US)
        return lower.contains("cloud download") ||
            lower.contains("download queue") ||
            lower.contains("continuing in the background")
    }

    private fun extractCompactCloudStatus(rawMessage: String): String {
        val firstSentence = rawMessage.substringBefore(".").trim()
        return if (firstSentence.isNotBlank()) {
            "$firstSentence — waiting..."
        } else {
            "Cloud downloading on Debrid..."
        }
    }

    private suspend fun downloadProgressiveWithResume(
        item: DownloadEntity,
        displayTitle: String,
        target: ResolvedTransferTarget,
        downloadDao: DownloadDao
    ): TransferOutcome {
        val partFile = if (item.tempFilePath.isNotBlank()) {
            File(item.tempFilePath)
        } else {
            DownloadStorage.getPartFile(context.applicationContext, item.id)
        }
        partFile.parentFile?.mkdirs()

        var existingBytes = if (partFile.exists()) partFile.length() else 0L

        val reqBuilder = Request.Builder()
            .url(target.url)
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "*/*")
            .header("Accept-Encoding", "identity")

        target.headers.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) && !k.equals("Accept-Encoding", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val call = downloadHttpClient.newCall(reqBuilder.build())
        activeCallRef.set(call)

        return try {
            call.execute().use { response ->
                val code = response.code

                // Expired temporary Debrid/CDN URL -> trigger instant fresh link extraction & resume!
                if (code == 401 || code == 403 || code == 404 || code == 410 || code == 429) {
                    return TransferOutcome.ExpiredLinkRetry("HTTP $code")
                }

                // 416 Range Not Satisfiable: check if file is already 100% downloaded, else restart cleanly
                if (code == 416) {
                    val contentRangeTotal = parseTotalFromContentRange(response.header("Content-Range"))
                    if (contentRangeTotal != null && existingBytes >= contentRangeTotal && existingBytes > 0L) {
                        val liveStatus = downloadDao.getStatusById(item.id)
                        if (isStopped() || liveStatus == null || liveStatus == DownloadStatus.PAUSED) {
                            if (liveStatus == null) partFile.delete()
                            return TransferOutcome.PausedOrRemoved
                        }
                        val ext = DownloadStorage.detectExtension(target.suggestedFilename, target.url, response.header("Content-Type"))
                        val finalFile = DownloadStorage.getFinalFile(context.applicationContext, item.id, ext)
                        if (DownloadStorage.commitPartToFinal(partFile, finalFile)) {
                            return TransferOutcome.Completed(
                                finalFile = finalFile,
                                finalBytes = finalFile.length(),
                                mimeType = DownloadStorage.mimeTypeForExtension(ext)
                            )
                        }
                    }
                    partFile.delete()
                    return TransferOutcome.ExpiredLinkRetry("Range reset (HTTP 416)")
                }

                if (!response.isSuccessful) {
                    return TransferOutcome.Failed("Server returned HTTP $code")
                }

                val contentType = response.header("Content-Type").orEmpty()
                if (contentType.contains("text/html", ignoreCase = true)) {
                    return TransferOutcome.ExpiredLinkRetry("Received HTML instead of video stream")
                }

                val body = response.body ?: return TransferOutcome.ExpiredLinkRetry("Empty response body")
                val isResuming = code == 206 && existingBytes > 0L
                val contentLength = body.contentLength().takeIf { it > 0L } ?: -1L

                val totalBytes = when {
                    isResuming -> parseTotalFromContentRange(response.header("Content-Range"))
                        ?: if (contentLength > 0L) existingBytes + contentLength else (target.expectedSizeBytes ?: 0L)
                    contentLength > 0L -> contentLength
                    else -> target.expectedSizeBytes ?: 0L
                }

                if (!isResuming && existingBytes > 0L) {
                    existingBytes = 0L
                }

                val remainingNeeded = if (totalBytes > existingBytes) totalBytes - existingBytes else 0L
                if (!DownloadStorage.hasEnoughDiskSpace(context.applicationContext, remainingNeeded)) {
                    return TransferOutcome.Failed("Not enough free storage space on device.")
                }

                val ext = DownloadStorage.detectExtension(target.suggestedFilename, target.url, contentType)
                val mimeType = DownloadStorage.mimeTypeForExtension(ext)

                var downloaded = existingBytes
                var lastDbSyncTime = 0L
                var lastNotifSyncTime = 0L
                var lastStatusCheckTime = 0L
                var lastSpeedSampleTime = System.currentTimeMillis()
                var bytesSinceLastSample = 0L
                var smoothedSpeed = 0L

                val buffer = ByteArray(BUFFER_SIZE)
                body.byteStream().use { input ->
                    FileOutputStream(partFile, isResuming).use { output ->
                        while (true) {
                            if (isStopped()) {
                                output.flush()
                                return TransferOutcome.PausedOrRemoved
                            }

                            val read = input.read(buffer)
                            if (read == -1) break

                            output.write(buffer, 0, read)
                            downloaded += read
                            bytesSinceLastSample += read

                            val now = System.currentTimeMillis()
                            if (now - lastStatusCheckTime >= STATUS_POLL_INTERVAL_MS) {
                                lastStatusCheckTime = now
                                val liveStatus = downloadDao.getStatusById(item.id)
                                if (liveStatus == null || liveStatus == DownloadStatus.PAUSED) {
                                    output.flush()
                                    if (liveStatus == null) {
                                        partFile.delete()
                                    }
                                    return TransferOutcome.PausedOrRemoved
                                }
                            }

                            val dbDue = (now - lastDbSyncTime) >= PROGRESS_DB_SYNC_INTERVAL_MS
                            val notifDue = (now - lastNotifSyncTime) >= NOTIFICATION_SYNC_INTERVAL_MS
                            if (dbDue || notifDue) {
                                val percent = if (totalBytes > 0L) {
                                    ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                } else {
                                    0
                                }
                                val sampleElapsedMs = (now - lastSpeedSampleTime).coerceAtLeast(1L)
                                val instantSpeed = (bytesSinceLastSample * 1000L) / sampleElapsedMs
                                smoothedSpeed = if (smoothedSpeed == 0L) {
                                    instantSpeed
                                } else {
                                    ((smoothedSpeed * 7L) + (instantSpeed * 3L)) / 10L
                                }
                                lastSpeedSampleTime = now
                                bytesSinceLastSample = 0L

                                val detail = buildProgressSubtitle(downloaded, totalBytes, smoothedSpeed)
                                if (dbDue) {
                                    lastDbSyncTime = now
                                    downloadDao.updateProgress(
                                        id = item.id,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes,
                                        progressPercent = percent,
                                        speedBytesPerSec = smoothedSpeed,
                                        tempFilePath = partFile.absolutePath,
                                        resolvedQualityLabel = target.qualityLabel,
                                        statusDetail = detail
                                    )
                                }
                                if (notifDue) {
                                    lastNotifSyncTime = now
                                    onNotificationUpdate(
                                        displayTitle,
                                        detail,
                                        percent,
                                        totalBytes <= 0L
                                    )
                                }
                            }
                        }
                        output.flush()
                    }
                }

                val liveStatusBeforeCommit = downloadDao.getStatusById(item.id)
                if (isStopped() || liveStatusBeforeCommit == null || liveStatusBeforeCommit == DownloadStatus.PAUSED) {
                    if (liveStatusBeforeCommit == null) {
                        partFile.delete()
                    }
                    return TransferOutcome.PausedOrRemoved
                }

                if (totalBytes > 0L && downloaded < totalBytes) {
                    return TransferOutcome.ExpiredLinkRetry(
                        "Connection closed early (${DownloadStorage.formatBytes(downloaded)} / ${DownloadStorage.formatBytes(totalBytes)})"
                    )
                }

                if (downloaded <= 0L) {
                    return TransferOutcome.ExpiredLinkRetry("Zero bytes downloaded")
                }

                val finalFile = DownloadStorage.getFinalFile(context.applicationContext, item.id, ext)
                if (!DownloadStorage.commitPartToFinal(partFile, finalFile)) {
                    return TransferOutcome.Failed("Failed to save completed video file to storage.")
                }

                TransferOutcome.Completed(
                    finalFile = finalFile,
                    finalBytes = finalFile.length(),
                    mimeType = mimeType
                )
            }
        } catch (ce: CancellationException) {
            call.cancel()
            throw ce
        } catch (io: IOException) {
            val liveStatus = runCatching { downloadDao.getStatusById(item.id) }.getOrNull()
            if (isStopped() || liveStatus == null || liveStatus == DownloadStatus.PAUSED) {
                if (liveStatus == null) {
                    runCatching { partFile.delete() }
                }
                TransferOutcome.PausedOrRemoved
            } else {
                TransferOutcome.ExpiredLinkRetry(io.message ?: "Network interrupted")
            }
        } finally {
            activeCallRef.compareAndSet(call, null)
        }
    }

    private suspend fun downloadHlsStreamToLocalFile(
        item: DownloadEntity,
        displayTitle: String,
        target: ResolvedTransferTarget,
        downloadDao: DownloadDao
    ): TransferOutcome {
        val partFile = DownloadStorage.getPartFile(context.applicationContext, item.id)
        return try {
            val playlistText = fetchText(target.url, target.headers)
                ?: return TransferOutcome.ExpiredLinkRetry("Could not load HLS playlist")

            val mediaPlaylistUrl: String
            val mediaPlaylistText: String
            if (playlistText.contains("#EXT-X-STREAM-INF", ignoreCase = true)) {
                val variantUrl = pickBestHlsVariantUrl(target.url, playlistText)
                    ?: return TransferOutcome.Failed("No playable HLS variant found.")
                mediaPlaylistUrl = variantUrl
                mediaPlaylistText = fetchText(variantUrl, target.headers)
                    ?: return TransferOutcome.ExpiredLinkRetry("Could not load HLS media playlist")
            } else {
                mediaPlaylistUrl = target.url
                mediaPlaylistText = playlistText
            }

            if (mediaPlaylistText.contains("#EXT-X-KEY", ignoreCase = true) &&
                !mediaPlaylistText.contains("METHOD=NONE", ignoreCase = true)
            ) {
                return TransferOutcome.Failed("Encrypted HLS streams are not supported for offline download.")
            }

            val initMapUrl = extractHlsInitMapUri(mediaPlaylistText)?.let {
                resolveRelativeUrl(mediaPlaylistUrl, it)
            }
            val segments = mediaPlaylistText
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .map { resolveRelativeUrl(mediaPlaylistUrl, it) }
                .toList()

            if (segments.isEmpty()) {
                return TransferOutcome.Failed("HLS playlist contained no downloadable segments.")
            }

            val transferUrls = if (initMapUrl != null) {
                listOf(initMapUrl) + segments
            } else {
                segments
            }

            if (!DownloadStorage.hasEnoughDiskSpace(context.applicationContext, 0L)) {
                return TransferOutcome.Failed("Not enough free storage space on device.")
            }

            partFile.parentFile?.mkdirs()

            var downloadedBytes = 0L
            var lastDbSyncTime = 0L
            var lastNotifSyncTime = 0L
            var lastStatusCheckTime = 0L
            var lastSpeedSampleTime = System.currentTimeMillis()
            var bytesSinceSample = 0L
            var smoothedSpeed = 0L
            val buffer = ByteArray(BUFFER_SIZE)

            FileOutputStream(partFile, false).use { output ->
                for ((idx, segUrl) in transferUrls.withIndex()) {
                    if (isStopped()) {
                        output.flush()
                        return TransferOutcome.PausedOrRemoved
                    }
                    val checkNow = System.currentTimeMillis()
                    if (checkNow - lastStatusCheckTime >= STATUS_POLL_INTERVAL_MS) {
                        lastStatusCheckTime = checkNow
                        val liveStatus = downloadDao.getStatusById(item.id)
                        if (liveStatus == null || liveStatus == DownloadStatus.PAUSED) {
                            output.flush()
                            if (liveStatus == null) partFile.delete()
                            return TransferOutcome.PausedOrRemoved
                        }
                    }

                    val reqBuilder = Request.Builder()
                        .url(segUrl)
                        .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
                    target.headers.forEach { (k, v) -> reqBuilder.header(k, v) }

                    val segCall = downloadHttpClient.newCall(reqBuilder.build())
                    activeCallRef.set(segCall)
                    try {
                        segCall.execute().use { resp ->
                            if (resp.code in listOf(401, 403, 404, 410, 429)) {
                                return TransferOutcome.ExpiredLinkRetry("HLS segment HTTP ${resp.code}")
                            }
                            if (!resp.isSuccessful) {
                                return TransferOutcome.Failed("HLS segment failed (HTTP ${resp.code})")
                            }
                            val body = resp.body ?: return TransferOutcome.ExpiredLinkRetry("Empty HLS segment")
                            body.byteStream().use { input ->
                                while (true) {
                                    if (isStopped()) {
                                        output.flush()
                                        return TransferOutcome.PausedOrRemoved
                                    }
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    output.write(buffer, 0, read)
                                    downloadedBytes += read
                                    bytesSinceSample += read

                                    val innerNow = System.currentTimeMillis()
                                    if (innerNow - lastStatusCheckTime >= STATUS_POLL_INTERVAL_MS) {
                                        lastStatusCheckTime = innerNow
                                        val liveStatus = downloadDao.getStatusById(item.id)
                                        if (liveStatus == null || liveStatus == DownloadStatus.PAUSED) {
                                            output.flush()
                                            if (liveStatus == null) partFile.delete()
                                            return TransferOutcome.PausedOrRemoved
                                        }
                                    }
                                }
                            }
                        }
                    } finally {
                        activeCallRef.compareAndSet(segCall, null)
                    }

                    val now = System.currentTimeMillis()
                    val isLast = idx == transferUrls.lastIndex
                    val dbDue = isLast || (now - lastDbSyncTime >= PROGRESS_DB_SYNC_INTERVAL_MS)
                    val notifDue = isLast || (now - lastNotifSyncTime >= NOTIFICATION_SYNC_INTERVAL_MS)
                    if (dbDue || notifDue) {
                        val percent = (((idx + 1) * 100L) / transferUrls.size).toInt().coerceIn(0, 99)
                        val elapsed = (now - lastSpeedSampleTime).coerceAtLeast(1L)
                        val instantSpeed = (bytesSinceSample * 1000L) / elapsed
                        smoothedSpeed = if (smoothedSpeed == 0L) instantSpeed else ((smoothedSpeed * 7L) + (instantSpeed * 3L)) / 10L
                        lastSpeedSampleTime = now
                        bytesSinceSample = 0L

                        val speedStr = DownloadStorage.formatSpeed(smoothedSpeed)
                        val detail = buildString {
                            append(DownloadStorage.formatBytes(downloadedBytes))
                            if (speedStr.isNotEmpty()) append(" • $speedStr")
                        }
                        if (dbDue) {
                            lastDbSyncTime = now
                            downloadDao.updateProgress(
                                id = item.id,
                                downloadedBytes = downloadedBytes,
                                totalBytes = 0L,
                                progressPercent = percent,
                                speedBytesPerSec = smoothedSpeed,
                                tempFilePath = partFile.absolutePath,
                                resolvedQualityLabel = target.qualityLabel,
                                statusDetail = detail
                            )
                        }
                        if (notifDue) {
                            lastNotifSyncTime = now
                            onNotificationUpdate(
                                displayTitle,
                                detail,
                                percent,
                                false
                            )
                        }
                    }
                }
                output.flush()
            }

            val liveStatusBeforeCommit = downloadDao.getStatusById(item.id)
            if (isStopped() || liveStatusBeforeCommit == null || liveStatusBeforeCommit == DownloadStatus.PAUSED) {
                if (liveStatusBeforeCommit == null) partFile.delete()
                return TransferOutcome.PausedOrRemoved
            }

            val outputExt = if (initMapUrl != null) "mp4" else "ts"
            val finalFile = DownloadStorage.getFinalFile(context.applicationContext, item.id, outputExt)
            if (!DownloadStorage.commitPartToFinal(partFile, finalFile)) {
                return TransferOutcome.Failed("Failed to save completed HLS video file.")
            }

            TransferOutcome.Completed(
                finalFile = finalFile,
                finalBytes = finalFile.length(),
                mimeType = DownloadStorage.mimeTypeForExtension(outputExt)
            )
        } catch (ce: CancellationException) {
            activeCallRef.getAndSet(null)?.cancel()
            throw ce
        } catch (io: IOException) {
            val liveStatus = runCatching { downloadDao.getStatusById(item.id) }.getOrNull()
            if (isStopped() || liveStatus == null || liveStatus == DownloadStatus.PAUSED) {
                if (liveStatus == null) {
                    runCatching { partFile.delete() }
                }
                TransferOutcome.PausedOrRemoved
            } else {
                TransferOutcome.ExpiredLinkRetry(io.message ?: "HLS download interrupted")
            }
        }
    }

    private fun extractHlsInitMapUri(playlistText: String): String? {
        for (rawLine in playlistText.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("#EXT-X-MAP", ignoreCase = true)) {
                val quoted = Regex("""URI="([^"]+)"""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)
                if (!quoted.isNullOrBlank()) return quoted.trim()
                val unquoted = Regex("""URI=([^,\s]+)""", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)
                if (!unquoted.isNullOrBlank()) return unquoted.trim()
            }
        }
        return null
    }

    private fun fetchText(url: String, headers: Map<String, String>): String? {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val call = downloadHttpClient.newCall(reqBuilder.build())
        activeCallRef.set(call)
        return try {
            runCatching {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.string()
                }
            }.getOrNull()
        } finally {
            activeCallRef.compareAndSet(call, null)
        }
    }

    private fun pickBestHlsVariantUrl(masterUrl: String, masterPlaylist: String): String? {
        val lines = masterPlaylist.lines().map { it.trim() }
        var bestBandwidth = -1L
        var bestUrl: String? = null
        var pendingBandwidth = 0L
        val bwRegex = Regex("""BANDWIDTH=(\d+)""", RegexOption.IGNORE_CASE)
        for (line in lines) {
            if (line.startsWith("#EXT-X-STREAM-INF", ignoreCase = true)) {
                pendingBandwidth = bwRegex.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
            } else if (line.isNotEmpty() && !line.startsWith("#")) {
                if (pendingBandwidth >= bestBandwidth) {
                    bestBandwidth = pendingBandwidth
                    bestUrl = resolveRelativeUrl(masterUrl, line)
                }
                pendingBandwidth = 0L
            }
        }
        return bestUrl
    }

    private fun resolveRelativeUrl(baseUrl: String, relative: String): String {
        if (relative.startsWith("http://", ignoreCase = true) || relative.startsWith("https://", ignoreCase = true)) {
            return relative
        }
        return runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
    }

    private suspend fun isStillRunnable(downloadDao: DownloadDao, id: String): Boolean {
        val status = downloadDao.getStatusById(id) ?: return false
        return status != DownloadStatus.PAUSED && status != DownloadStatus.COMPLETED
    }

    private fun resolveDisplayTitle(item: DownloadEntity): String {
        return if (item.isJavStash) {
            item.javCode?.takeIf { it.isNotBlank() } ?: item.title
        } else {
            item.title
        }.ifBlank { "Scene Download" }
    }

    private fun buildProgressSubtitle(downloaded: Long, total: Long, speed: Long): String {
        val dlText = DownloadStorage.formatBytes(downloaded)
        val speedText = DownloadStorage.formatSpeed(speed)
        return buildString {
            append(dlText)
            if (total > 0L) {
                append(" / ")
                append(DownloadStorage.formatBytes(total))
            }
            if (speedText.isNotEmpty()) {
                append(" • ")
                append(speedText)
            }
        }
    }

    private fun parseTotalFromContentRange(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val slash = header.substringAfter('/', "").trim()
        if (slash.isEmpty() || slash == "*") return null
        return slash.toLongOrNull()?.takeIf { it > 0L }
    }

    private fun isHlsQuality(q: StreamQuality): Boolean {
        return q.format.equals("HLS", ignoreCase = true) ||
            q.url.contains(".m3u8", ignoreCase = true)
    }

    private fun pickBestQuality(candidates: List<StreamQuality>, preferredQuality: String): StreamQuality {
        if (candidates.size == 1) return candidates.first()
        val pref = preferredQuality.uppercase(Locale.US)
        if (pref == "4K" || pref == "2160P") {
            candidates.firstOrNull { it.quality.contains("4k", ignoreCase = true) || it.quality.contains("2160") }
                ?.let { return it }
        }
        return candidates.maxByOrNull { q ->
            val label = q.quality.lowercase(Locale.US)
            when {
                label.contains("2160") || label.contains("4k") -> if (pref == "4K") 5000 else 1800
                label.contains("1440") -> 1440
                label.contains("1080") -> 2200
                label.contains("720") -> 720
                label.contains("480") -> 480
                q.isDefault -> 1500
                else -> 600
            }
        } ?: candidates.first()
    }

    private fun inferQualityFromName(
        filename: String?,
        preferredQuality: String,
        existingLabel: String = ""
    ): String {
        val decodedName = runCatching {
            java.net.URLDecoder.decode(filename.orEmpty(), "UTF-8")
        }.getOrDefault(filename.orEmpty())
        val combined = "$decodedName $preferredQuality $existingLabel"
        val lower = combined.lowercase(Locale.US)

        val isVr = preferredQuality.contains("vr", ignoreCase = true) ||
            existingLabel.contains("vr", ignoreCase = true) ||
            Regex("""(?i)(\bvr\b|vr180|vr360|virtualreality|\bsbs\b|sidebyside|3630p|4096p|5400p|2880p|3600p|2700p)""").containsMatchIn(decodedName)

        if (isVr) {
            val resMatch = Regex("""(?i)\b(5400|4320|4096|3840|3630|3600|3200|3000|2880|2700|2160|1920|1440|1080)\s*p\b""")
                .find(combined)
                ?.groupValues
                ?.getOrNull(1)
                ?: Regex("""(?i)\b\d{4,5}\s*x\s*(5400|4320|4096|3840|3630|3600|3200|3000|2880|2700|2160|1920)\b""")
                    .find(combined)
                    ?.groupValues
                    ?.getOrNull(1)
            return if (!resMatch.isNullOrBlank()) "${resMatch}p VR" else "VR"
        }

        return when {
            lower.contains("2160") || lower.contains("4k") || lower.contains("uhd") -> "2160p"
            lower.contains("1080") || lower.contains("fhd") || lower.contains("fullhd") -> "1080p"
            existingLabel.isNotBlank() -> existingLabel
            else -> ""
        }
    }

    private fun isTransientResolveError(message: String): Boolean {
        val lower = message.lowercase(Locale.US)
        return lower.contains("timeout") ||
            lower.contains("network") ||
            lower.contains("temporarily") ||
            lower.contains("rate limit") ||
            lower.contains("502") ||
            lower.contains("503") ||
            lower.contains("504")
    }
}
