package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.example.network.MediaUrlValidator
import java.io.File

@OptIn(UnstableApi::class)
object PlayerFactory {

    const val DEFAULT_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    @Volatile
    private var simpleCache: SimpleCache? = null

    @Synchronized
    private fun getCache(context: Context): SimpleCache {
        return simpleCache ?: run {
            val cacheDir = File(context.applicationContext.cacheDir, "exoplayer_media_cache")
            val evictor = LeastRecentlyUsedCacheEvictor(64L * 1024L * 1024L) // 64MB LRU ring cache
            val databaseProvider = StandaloneDatabaseProvider(context.applicationContext)
            SimpleCache(cacheDir, evictor, databaseProvider).also { simpleCache = it }
        }
    }

    /**
     * Pre-warms the MediaCodec decoder registry (H.264, H.265/HEVC, AAC),
     * renderer factory metadata, and local media cache provider on a background
     * thread during app launch to eliminate first-playback MediaCodec lookup stalls.
     */
    fun prewarmPlayerPipeline(context: Context) {
        try {
            getCache(context)
            runCatching {
                androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(
                    MimeTypes.VIDEO_H264,
                    /* secure = */ false,
                    /* tunneling = */ false
                )
            }
            runCatching {
                androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(
                    MimeTypes.VIDEO_H265,
                    /* secure = */ false,
                    /* tunneling = */ false
                )
            }
            runCatching {
                androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getDecoderInfos(
                    MimeTypes.AUDIO_AAC,
                    /* secure = */ false,
                    /* tunneling = */ false
                )
            }
        } catch (_: Exception) {}
    }

    fun purgeUrlFromCache(context: Context, rawUrl: String?) {
        val cleanUrl = rawUrl?.trim()?.substringBefore("#res=").orEmpty()
        if (cleanUrl.isBlank()) return
        try {
            val cache = simpleCache ?: getCache(context)
            cache.removeResource(cleanUrl)
        } catch (_: Exception) {}
    }

    fun createPreviewLoadControl(): DefaultLoadControl {
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 1_000,
                /* maxBufferMs = */ 8_000,
                /* bufferForPlaybackMs = */ 250,
                /* bufferForPlaybackAfterRebufferMs = */ 500
            )
            .setTargetBufferBytes(8 * 1024 * 1024) // Strict 8MB cap for inline trailers & previews
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
    }

    fun createAdaptiveLoadControl(context: Context): DefaultLoadControl {
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val isLowRam = am?.isLowRamDevice == true
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        val targetBytes = when {
            isLowRam || maxHeapMb <= 256L -> 16 * 1024 * 1024
            maxHeapMb <= 512L -> 32 * 1024 * 1024
            else -> 48 * 1024 * 1024
        }
        val maxBufferMs = if (isLowRam) 18_000 else 30_000
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 3_000,
                /* maxBufferMs = */ maxBufferMs,
                /* bufferForPlaybackMs = */ 500, // Instant 0.5s click-to-play startup
                /* bufferForPlaybackAfterRebufferMs = */ 1_000
            )
            .setTargetBufferBytes(targetBytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
    }

    fun createPlayer(context: Context, isPreviewOrTrailer: Boolean = false): ExoPlayer {
        val loadControl = if (isPreviewOrTrailer) {
            createPreviewLoadControl()
        } else {
            createAdaptiveLoadControl(context)
        }

        val renderersFactory = DefaultRenderersFactory(context.applicationContext)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
            .setAllowedVideoJoiningTimeMs(6000)

        // Codec and track selector with VR / 4K / 8K support (no artificial size constraints & exceed capabilities enabled for high-res VR/4096p)
        val trackSelector = DefaultTrackSelector(context.applicationContext).apply {
            parameters = buildUponParameters()
                .clearVideoSizeConstraints()
                .setExceedRendererCapabilitiesIfNecessary(true)
                .setExceedVideoConstraintsIfNecessary(true)
                .setAllowVideoMixedMimeTypeAdaptiveness(true)
                .setAllowVideoNonSeamlessAdaptiveness(true)
                .setAllowMultipleAdaptiveSelections(true)
                .build()
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(androidx.media3.common.C.USAGE_MEDIA)
            .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
            .setAllowedCapturePolicy(androidx.media3.common.C.ALLOW_CAPTURE_BY_ALL)
            .build()

        return ExoPlayer.Builder(context.applicationContext, renderersFactory)
            .setTrackSelector(trackSelector)
            .setAudioAttributes(audioAttributes, !isPreviewOrTrailer)
            .setLoadControl(loadControl)
            .setSeekParameters(if (isPreviewOrTrailer) SeekParameters.CLOSEST_SYNC else SeekParameters.EXACT)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build().apply {
                playWhenReady = true
            }
    }

    fun buildMediaSource(
        context: Context,
        rawUrl: String,
        headers: Map<String, String> = emptyMap(),
        formatHint: String? = null,
        subtitles: List<com.example.network.SubtitleTrack> = emptyList(),
        defaultSubtitleIndex: Int = 0
    ): MediaSource {
        val url = rawUrl.trim().substringBefore("#res=")
        val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value ?: DEFAULT_UA

        val httpFactory = OkHttpMediaDataSource.Factory(com.example.network.NetworkClient.mediaHttpClient)
            .setUserAgent(userAgent)

        val customHeaders = HashMap<String, String>()
        headers.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true)) customHeaders[k] = v
        }

        val isLocalUri = url.startsWith("content://", ignoreCase = true) ||
            url.startsWith("file://", ignoreCase = true) ||
            url.startsWith("android.resource://", ignoreCase = true)

        val isPornhubCdn = OkHttpMediaDataSource.isPornhubCdnHost(url)

        // Bridge session cookies from NetworkClient.inMemoryCookieJar into ExoPlayer requests
        // (skip for Pornhub CDN hosts where cross-domain pornhub.com cookies cause HTTP 403/400)
        val hasExplicitCookie = customHeaders.keys.any { it.equals("Cookie", ignoreCase = true) }
        if (!isLocalUri && !isPornhubCdn && !hasExplicitCookie) {
            val jarCookies = com.example.network.NetworkClient.getCookieHeader(url)
            if (!jarCookies.isNullOrBlank()) {
                customHeaders["Cookie"] = jarCookies
            }
        }

        if (customHeaders.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(customHeaders)
        }

        val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)

        // For local files, large cloud debrid, live HLS, and direct file-hoster/CDN streams with custom headers, stream directly via upstream factory
        // to preserve session cookies/headers across Range requests and prevent thrashing the 64MB LRU disk cache.
        val isDebridOrDirectCdn = isLocalUri ||
            url.contains("mmcdn.com", ignoreCase = true) ||
            url.contains("llhls.m3u8", ignoreCase = true) ||
            url.contains("real-debrid.com", ignoreCase = true) ||
            url.contains("rdeb.io", ignoreCase = true) ||
            url.contains("rdb.so", ignoreCase = true) ||
            url.contains("torbox.app", ignoreCase = true) ||
            url.contains("tb-cdn.st", ignoreCase = true) ||
            url.contains("torbox.io", ignoreCase = true) ||
            url.contains("gofile.io", ignoreCase = true) ||
            url.contains("cyberfile.me", ignoreCase = true) ||
            url.contains("phncdn.com", ignoreCase = true) ||
            url.contains("xhcdn.com", ignoreCase = true) ||
            url.contains("eporner.com", ignoreCase = true) ||
            url.contains("dmm.co.jp", ignoreCase = true) ||
            url.contains("r18.com", ignoreCase = true) ||
            url.contains("r18.dev", ignoreCase = true) ||
            url.contains("delivery-", ignoreCase = true) ||
            url.contains("bunkr", ignoreCase = true) ||
            url.contains("filester", ignoreCase = true) ||
            url.contains("pixeldrain.com", ignoreCase = true) ||
            url.contains("cdn.cr", ignoreCase = true) ||
            customHeaders.keys.any {
                it.equals("Cookie", ignoreCase = true) ||
                    it.equals("Authorization", ignoreCase = true) ||
                    it.equals("Referer", ignoreCase = true) ||
                    it.equals("Origin", ignoreCase = true)
            }

        val dataSourceFactory: DataSource.Factory = if (isDebridOrDirectCdn) {
            upstreamFactory
        } else {
            val cache = getCache(context)
            CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        }

        val extractorsFactory = androidx.media3.extractor.DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setMp4ExtractorFlags(androidx.media3.extractor.mp4.Mp4Extractor.FLAG_WORKAROUND_IGNORE_EDIT_LISTS)

        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
        val mediaItemBuilder = MediaItem.Builder().setUri(Uri.parse(url))

        if (url.contains("llhls.m3u8", ignoreCase = true) ||
            url.contains("mmcdn.com", ignoreCase = true) ||
            url.contains("cb_live_", ignoreCase = true)
        ) {
            mediaItemBuilder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(4000L)
                    .setMinOffsetMs(1500L)
                    .setMaxOffsetMs(30_000L)
                    .setMinPlaybackSpeed(0.95f)
                    .setMaxPlaybackSpeed(1.05f)
                    .build()
            )
        }

        val ext = if (isLocalUri && !url.endsWith(".m3u8", ignoreCase = true)) "" else MediaUrlValidator.mediaExtensionOf(url)
        val resolvedFormat = formatHint?.uppercase()?.trim()

        // Always set APPLICATION_M3U8 for .m3u8 / HLS (including local session-bound .m3u8 manifests and format=m3u8-* ISM manifests)
        if (ext == "m3u8" || url.contains(".m3u8", ignoreCase = true) || url.contains("format=m3u8", ignoreCase = true) || resolvedFormat == "HLS") {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        } else if (!isLocalUri) {
            when {
                ext == "mpd" || url.contains(".mpd", ignoreCase = true) || resolvedFormat == "DASH" ->
                    mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
                ext == "mkv" || url.contains(".mkv", ignoreCase = true) || resolvedFormat == "MKV" ->
                    mediaItemBuilder.setMimeType(MimeTypes.VIDEO_MATROSKA)
                ext == "webm" || url.contains(".webm", ignoreCase = true) || resolvedFormat == "WEBM" ->
                    mediaItemBuilder.setMimeType(MimeTypes.VIDEO_WEBM)
                ext == "ts" || ext == "m2ts" || resolvedFormat == "TS" ->
                    mediaItemBuilder.setMimeType(MimeTypes.VIDEO_MP2T)
                ext == "mp4" || ext == "m4v" ->
                    mediaItemBuilder.setMimeType(MimeTypes.VIDEO_MP4)
            }
        }

        if (subtitles.isNotEmpty()) {
            val activeDefaultIdx = if (defaultSubtitleIndex in subtitles.indices) defaultSubtitleIndex else 0
            val subtitleConfigs = subtitles.mapIndexed { index, track ->
                val cleanTrackPath = track.url.substringBefore("?").trim()
                val mimeType = when {
                    cleanTrackPath.endsWith(".ass", ignoreCase = true) || cleanTrackPath.endsWith(".ssa", ignoreCase = true) -> MimeTypes.TEXT_SSA
                    cleanTrackPath.endsWith(".vtt", ignoreCase = true) -> MimeTypes.TEXT_VTT
                    cleanTrackPath.endsWith(".ttml", ignoreCase = true) -> MimeTypes.APPLICATION_TTML
                    else -> MimeTypes.APPLICATION_SUBRIP
                }
                val langCode = track.language.ifEmpty { "en" }
                val selectionFlags = if (index == activeDefaultIdx) {
                    androidx.media3.common.C.SELECTION_FLAG_DEFAULT or androidx.media3.common.C.SELECTION_FLAG_AUTOSELECT
                } else 0
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.url))
                    .setId("sub_${index}_${langCode}")
                    .setMimeType(mimeType)
                    .setLanguage(langCode)
                    .setLabel(track.label.ifEmpty { "English" })
                    .setRoleFlags(androidx.media3.common.C.ROLE_FLAG_SUBTITLE)
                    .setSelectionFlags(selectionFlags)
                    .build()
            }
            mediaItemBuilder.setSubtitleConfigurations(subtitleConfigs)
        }

        return mediaSourceFactory.createMediaSource(mediaItemBuilder.build())
    }

    fun openInExternalPlayer(context: Context, url: String, title: String? = null, headers: Map<String, String> = emptyMap()) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            Toast.makeText(context, "No stream URL available", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(trimmed), "video/*")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION

                if (!title.isNullOrBlank()) {
                    putExtra("title", title)
                    putExtra(Intent.EXTRA_TITLE, title)
                }

                if (headers.isNotEmpty()) {
                    val bundle = Bundle()
                    headers.forEach { (k, v) -> bundle.putString(k, v) }
                    putExtra("headers", bundle)
                    putExtra("android.media.intent.extra.HTTP_HEADERS", bundle)
                }
            }
            context.startActivity(Intent.createChooser(intent, "Play with external player..."))
        } catch (e: Exception) {
            Toast.makeText(context, "Failed to open external player: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
}
