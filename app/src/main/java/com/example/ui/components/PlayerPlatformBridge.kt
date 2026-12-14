package com.example.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.network.StreamQuality
import kotlinx.coroutines.delay

/**
 * Context extension to resolve the hosting Activity
 */
fun Context.findActivity(): Activity? {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * Platform bridge for launching external media players (VLC, MX Player, etc.)
 */
fun openExternalVideoPlayer(
    context: Context,
    streamUrl: String?,
    title: String,
    headers: Map<String, String>
) {
    if (!streamUrl.isNullOrBlank()) {
        PlayerFactory.openInExternalPlayer(context, streamUrl, title, headers)
    } else {
        Toast.makeText(context, "No video stream URL available", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Picture-in-Picture bridge with intelligent aspect ratio calculation
 */
@OptIn(UnstableApi::class)
fun triggerPipMode(
    context: Context,
    activity: Activity?,
    player: ExoPlayer?,
    currentPos: Long,
    onCustomPip: ((Long) -> Unit)?,
    onBeforeEnter: () -> Unit
) {
    if (onCustomPip != null) {
        onCustomPip(currentPos)
        return
    }
    if (activity != null) {
        try {
            onBeforeEnter()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val format = player?.videoFormat
                val rational = if (format != null && format.width > 0 && format.height > 0) {
                    val w = format.width
                    val h = format.height
                    val ratio = w.toFloat() / h.toFloat()
                    if (ratio in 0.42f..2.38f) android.util.Rational(w, h) else android.util.Rational(16, 9)
                } else {
                    android.util.Rational(16, 9)
                }
                val params = android.app.PictureInPictureParams.Builder().setAspectRatio(rational).build()
                activity.enterPictureInPictureMode(params)
            } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                @Suppress("DEPRECATION")
                activity.enterPictureInPictureMode()
            }
        } catch (_: Throwable) {
            Toast.makeText(context, "Picture-in-Picture unavailable", Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Toggles device orientation between Portrait and Sensor Landscape
 */
fun toggleScreenOrientation(activity: Activity?, isLandscape: Boolean) {
    activity?.let { act ->
        if (isLandscape) {
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
}

/**
 * Check if the active video stream is actual HDR (BT.2020 / ST2084 / HLG)
 */
@OptIn(UnstableApi::class)
fun checkIsVideoRealHdr(player: ExoPlayer): Boolean {
    val format = player.videoFormat
    val colorInfo = format?.colorInfo
    return colorInfo != null && (
        colorInfo.colorSpace == C.COLOR_SPACE_BT2020 ||
        colorInfo.colorTransfer == C.COLOR_TRANSFER_ST2084 ||
        colorInfo.colorTransfer == C.COLOR_TRANSFER_HLG
    )
}

/**
 * Fullscreen system bars, screen brightness, and dynamic color mode pipeline
 */
@Composable
fun ManageFullscreenWindowEffects(
    activity: Activity?,
    isFullscreen: Boolean,
    isRealHdrStream: Boolean,
    lockInlinePortrait: Boolean = true
) {
    // Fullscreen system bars and brightness save/restore (MainAppShell owns resting/inline orientation)
    DisposableEffect(activity, isFullscreen, lockInlinePortrait) {
        val originalBrightness = activity?.window?.attributes?.screenBrightness ?: -1f
        val originalColorMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            activity?.window?.colorMode ?: ActivityInfo.COLOR_MODE_DEFAULT
        } else ActivityInfo.COLOR_MODE_DEFAULT

        if (isFullscreen) {
            activity?.let { act ->
                val windowInsetsController = WindowCompat.getInsetsController(act.window, act.window.decorView)
                windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
            }
        }

        onDispose {
            activity?.let { act ->
                if (isFullscreen) {
                    val windowInsetsController = WindowCompat.getInsetsController(act.window, act.window.decorView)
                    windowInsetsController.show(WindowInsetsCompat.Type.systemBars())
                }
                val lp = act.window.attributes
                lp.screenBrightness = originalBrightness
                act.window.attributes = lp
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    act.window.colorMode = originalColorMode
                }
            }
        }
    }

    // Dynamic wide color gamut / HDR mode for full-screen playback
    LaunchedEffect(activity, isFullscreen, isRealHdrStream) {
        if (activity != null && isFullscreen && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.display
            } else {
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay
            }
            val hasHdrDisplay = display?.isHdr == true

            val targetColorMode = when {
                !isRealHdrStream -> ActivityInfo.COLOR_MODE_DEFAULT
                hasHdrDisplay -> ActivityInfo.COLOR_MODE_HDR
                else -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            }

            try {
                if (activity.window.colorMode != targetColorMode) {
                    activity.window.colorMode = targetColorMode
                }
            } catch (_: Exception) {
                try {
                    activity.window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
                } catch (_: Exception) {}
            }
        }
    }
}

/**
 * Lifecycle observer ensuring player pauses on background and resumes on foreground (preserving PiP playback)
 */
@Composable
fun BindPlayerLifecycle(
    lifecycleOwner: LifecycleOwner,
    player: ExoPlayer,
    activity: Activity? = null
) {
    DisposableEffect(lifecycleOwner, player, activity) {
        var wasPlayingBeforePause = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    val inPip = activity?.isInPictureInPictureMode == true
                    if (!inPip) {
                        wasPlayingBeforePause = player.isPlaying
                        player.pause()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (wasPlayingBeforePause) player.play()
                }
                Lifecycle.Event.ON_STOP -> {
                    val inPip = activity?.isInPictureInPictureMode == true
                    if (!inPip) {
                        player.pause()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Extracts the HTTP status code from a Media3 PlaybackException cause chain when an
 * InvalidResponseCodeException (ERROR_CODE_IO_BAD_HTTP_STATUS) occurred.
 */
@OptIn(UnstableApi::class)
fun extractBadHttpStatusCode(error: Throwable?): Int? {
    var cur = error
    while (cur != null) {
        if (cur is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
            return cur.responseCode
        }
        cur = cur.cause
    }
    return null
}

/**
 * Creates and attaches an ExoPlayer state & error listener
 */
@OptIn(UnstableApi::class)
@Composable
fun BindPlayerStateListener(
    player: ExoPlayer,
    onStateChanged: (isBuffering: Boolean, isPlaying: Boolean, duration: Long) -> Unit,
    onFormatChanged: () -> Unit,
    onError: (title: String, details: String) -> Unit,
    onClearError: () -> Unit,
    onHttpBadStatus: ((httpStatusCode: Int, error: PlaybackException) -> Boolean)? = null
) {
    val currentOnStateChanged by androidx.compose.runtime.rememberUpdatedState(onStateChanged)
    val currentOnFormatChanged by androidx.compose.runtime.rememberUpdatedState(onFormatChanged)
    val currentOnError by androidx.compose.runtime.rememberUpdatedState(onError)
    val currentOnClearError by androidx.compose.runtime.rememberUpdatedState(onClearError)
    val currentOnHttpBadStatus by androidx.compose.runtime.rememberUpdatedState(onHttpBadStatus)

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            private fun dispatchStateUpdate() {
                val d = player.duration
                val dur = if (d > 0 && d != C.TIME_UNSET) d else 0L
                val state = player.playbackState
                val isBuffering = state == Player.STATE_BUFFERING ||
                    (player.playWhenReady && !player.isPlaying && state != Player.STATE_ENDED && state != Player.STATE_IDLE)
                val isPlaying = player.isPlaying

                if (state == Player.STATE_READY) {
                    currentOnClearError()
                }
                currentOnStateChanged(isBuffering, isPlaying, dur)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                dispatchStateUpdate()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                dispatchStateUpdate()
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                dispatchStateUpdate()
            }

            override fun onTracksChanged(tracks: Tracks) {
                dispatchStateUpdate()
                currentOnFormatChanged()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                currentOnFormatChanged()
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                dispatchStateUpdate()
            }

            private fun isBehindLiveWindow(error: Throwable?): Boolean {
                var cur = error
                while (cur != null) {
                    if (cur is androidx.media3.exoplayer.source.BehindLiveWindowException) return true
                    if (cur is PlaybackException && cur.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) return true
                    if (cur.message?.contains("BehindLiveWindowException", ignoreCase = true) == true) return true
                    cur = cur.cause
                }
                return false
            }

            override fun onPlayerError(error: PlaybackException) {
                if (isBehindLiveWindow(error)) {
                    android.util.Log.w("PlayerPlatformBridge", "Behind live window detected, seeking to live edge...")
                    currentOnClearError()
                    currentOnStateChanged(true, false, 0L)
                    player.seekToDefaultPosition()
                    player.prepare()
                    player.play()
                    return
                }

                val badHttpStatus = extractBadHttpStatusCode(error)
                if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS || badHttpStatus != null) {
                    val statusCode = badHttpStatus ?: 0
                    android.util.Log.w("PlayerPlatformBridge", "HTTP bad status detected (HTTP $statusCode): ${error.message}")
                    if (currentOnHttpBadStatus?.invoke(statusCode, error) == true) {
                        currentOnClearError()
                        currentOnStateChanged(true, false, 0L)
                        return
                    }
                    val statusLabel = if (statusCode > 0) "HTTP $statusCode" else error.errorCodeName
                    val detailText = if (statusCode > 0) {
                        "Server returned HTTP $statusCode while loading media stream. Tap Retry to refresh the stream link."
                    } else {
                        error.message ?: "Server rejected media stream request."
                    }
                    currentOnError("Playback Error ($statusLabel)", detailText)
                    return
                }

                val exoEx = error as? androidx.media3.exoplayer.ExoPlaybackException
                val format = exoEx?.rendererFormat ?: player.videoFormat
                val width = format?.width ?: 0
                val height = format?.height ?: 0
                val resString = if (width > 0 && height > 0) " (${width}×${height})" else ""

                if (error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.message?.contains("NO_EXCEEDS_CAPABILITIES", ignoreCase = true) == true ||
                    error.message?.contains("DECODER_INIT_FAILED", ignoreCase = true) == true
                ) {
                    val is8kOrUltra = width >= 4000 || height >= 2400
                    val title = if (is8kOrUltra) "8K Video Exceeds Device Limits$resString" else "Video Codec Unsupported$resString"
                    val desc = if (is8kOrUltra) {
                        "This video's 8K resolution$resString exceeds this device's hardware decoder capability (max 4K). Tap 'Open External' to play with VLC or DeoVR."
                    } else {
                        "This device's hardware decoder does not support this video's codec or resolution$resString. Tap 'Open External' to play with VLC or MX Player."
                    }
                    currentOnError(title, desc)
                } else {
                    currentOnError("Playback Error (${error.errorCodeName})", error.message ?: "Failed to stream or decode video.")
                }
            }
        }

        player.addListener(listener)
        // Initial dispatch
        val d = player.duration
        val dur = if (d > 0 && d != C.TIME_UNSET) d else 0L
        val initialBuffering = player.playbackState == Player.STATE_BUFFERING || (player.playWhenReady && !player.isPlaying && player.playbackState != Player.STATE_ENDED)
        currentOnStateChanged(initialBuffering, player.isPlaying, dur)

        onDispose { player.removeListener(listener) }
    }
}

/**
 * Tracks active playback session metadata per ExoPlayer instance so Inline <-> Fullscreen
 * and PiP transitions preserve resolved CDN stream URLs, selected quality, and subtitle state
 * without re-resolving or re-buffering.
 */
class PlayerSessionState {
    @Volatile var lastRawUrl: String? = null
    @Volatile var lastResolvedStreamUrl: String? = null
    @Volatile var lastResolvedHeaders: Map<String, String> = emptyMap()
    @Volatile var lastSubtitleUrls: List<String> = emptyList()
    @Volatile var translatedArabicTrack: com.example.network.SubtitleTrack? = null
    @Volatile var selectedQualityUrl: String? = null
    @Volatile var hasUserSelectedSubtitle: Boolean = false
    @Volatile var selectedSubtitleIndex: Int = -1
    @Volatile var subtitleScale: Float = 1.0f
    @Volatile var subtitleBottomPadding: Float = 0.08f
    @Volatile var subtitleColorFraction: Float = 0.0f
    @Volatile var subtitleBgOpacity: Float = 0.0f
    @Volatile var subtitleEdgeStyle: SubtitleEdgeStyle = SubtitleEdgeStyle.OUTLINE
    @Volatile var subtitleFontFamily: SubtitleFontFamily = SubtitleFontFamily.LEXEND

    fun clearMediaSession() {
        lastRawUrl = null
        lastResolvedStreamUrl = null
        lastResolvedHeaders = emptyMap()
        lastSubtitleUrls = emptyList()
        translatedArabicTrack = null
        selectedQualityUrl = null
        hasUserSelectedSubtitle = false
        selectedSubtitleIndex = -1
    }
}

object PlayerSessionTracker {
    private val sessions = java.util.WeakHashMap<ExoPlayer, PlayerSessionState>()

    @Synchronized
    fun getOrCreate(player: ExoPlayer): PlayerSessionState {
        return sessions.getOrPut(player) { PlayerSessionState() }
    }

    @Synchronized
    fun clearSession(player: ExoPlayer?) {
        if (player != null) {
            sessions[player]?.clearMediaSession()
        }
    }
}

/**
 * Adaptive player position and buffer poller loop with interactive gesture lock and smooth settling grace period
 */
@Composable
fun TrackPlayerPositions(
    player: ExoPlayer,
    showControls: Boolean,
    isScrubbing: Boolean,
    isGestureSeeking: Boolean = false,
    lastSeekTime: Long,
    primaryQuality: StreamQuality?,
    onTick: (duration: Long, buffered: Long, currentPos: Long) -> Unit
) {
    val currentShowControls by androidx.compose.runtime.rememberUpdatedState(showControls)
    val currentIsScrubbing by androidx.compose.runtime.rememberUpdatedState(isScrubbing)
    val currentIsGestureSeeking by androidx.compose.runtime.rememberUpdatedState(isGestureSeeking)
    val currentLastSeekTime by androidx.compose.runtime.rememberUpdatedState(lastSeekTime)
    val currentOnTick by androidx.compose.runtime.rememberUpdatedState(onTick)

    LaunchedEffect(player, primaryQuality, showControls, isScrubbing, isGestureSeeking) {
        if (!showControls && !isScrubbing && !isGestureSeeking) {
            return@LaunchedEffect
        }
        var lastDur = -1L
        var lastBuf = -1L
        var lastPos = -2L
        while (true) {
            val d = player.duration
            val dur = if (d > 0 && d != C.TIME_UNSET) d else 0L
            val buf = player.bufferedPosition.coerceAtLeast(0L)

            val isUserInteracting = currentIsScrubbing || currentIsGestureSeeking || (System.currentTimeMillis() - currentLastSeekTime < 800L)
            val pos = if (!isUserInteracting) {
                if (player.playbackState == Player.STATE_READY || player.isPlaying) {
                    player.currentPosition.coerceAtLeast(0L)
                } else -1L
            } else -1L

            if (dur != lastDur || buf != lastBuf || pos != lastPos) {
                lastDur = dur
                lastBuf = buf
                lastPos = pos
                currentOnTick(dur, buf, pos)
            }
            delay(if (currentIsScrubbing || currentIsGestureSeeking) 80L else 250L)
        }
    }
}

/**
 * Media source preparation with intelligent URL validation, retry re-resolution, and resume position tracking
 */
@OptIn(UnstableApi::class)
@Composable
fun PreparePlayerMediaSource(
    context: Context,
    player: ExoPlayer,
    primaryQuality: StreamQuality?,
    subtitles: List<com.example.network.SubtitleTrack> = emptyList(),
    activeHeaders: Map<String, String>,
    initialPositionMs: Long,
    retryTrigger: Int = 0,
    forceReResolveFromSource: Boolean = false,
    episodeHint: String? = null,
    onStreamResolved: ((resolvedUrl: String, resolvedHeaders: Map<String, String>) -> Unit)? = null,
    onBufferingChanged: (Boolean) -> Unit,
    onDurationChanged: (Long) -> Unit,
    onPositionChanged: (Long) -> Unit,
    onError: (title: String, details: String) -> Unit,
    onClearError: () -> Unit
) {
    var isFirstLoad by remember { mutableStateOf(true) }
    var lastHandledRetryTrigger by remember { mutableStateOf(retryTrigger) }

    LaunchedEffect(primaryQuality, player, subtitles, retryTrigger) {
        val quality = primaryQuality ?: return@LaunchedEffect
        val url = quality.url.trim()
        val isExplicitRetry = retryTrigger != lastHandledRetryTrigger
        lastHandledRetryTrigger = retryTrigger

        if (url.isBlank()) {
            onError("Invalid Stream URL", "The provided media link is empty.")
            return@LaunchedEffect
        }

        val session = PlayerSessionTracker.getOrCreate(player)
        val baseUrl = url.substringBefore("#res=")
        val resTag = url.substringAfter("#res=", "")
        val parsedRes = if (resTag.contains("x", ignoreCase = true)) {
            val parts = resTag.lowercase().split("x")
            val w = parts.getOrNull(0)?.toIntOrNull()
            val h = parts.getOrNull(1)?.toIntOrNull()
            if (w != null && h != null && w > 0 && h > 0) w to h else null
        } else null

        if (parsedRes != null) {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setMaxVideoSize(parsedRes.first, parsedRes.second)
                .setMinVideoSize((parsedRes.first * 0.85).toInt(), (parsedRes.second * 0.85).toInt())
                .build()
        } else {
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .clearVideoSizeConstraints()
                .build()
        }

        val currentUri = player.currentMediaItem?.localConfiguration?.uri?.toString()
        val currentSubUrls = subtitles.map { it.url }
        val isSameStreamAlreadyLoaded = !isExplicitRetry &&
            player.playbackState != Player.STATE_IDLE &&
            player.playerError == null &&
            !currentUri.isNullOrBlank() &&
            session.lastSubtitleUrls == currentSubUrls &&
            (currentUri == url || currentUri == baseUrl || (session.lastRawUrl == url && currentUri == session.lastResolvedStreamUrl))

        if (isSameStreamAlreadyLoaded) {
            session.lastRawUrl = url
            isFirstLoad = false
            onClearError()
            onBufferingChanged(player.playbackState == Player.STATE_BUFFERING)
            val resolvedUrl = session.lastResolvedStreamUrl ?: currentUri ?: baseUrl
            val resolvedHeaders = if (session.lastResolvedHeaders.isNotEmpty()) session.lastResolvedHeaders else activeHeaders
            onStreamResolved?.invoke(resolvedUrl, resolvedHeaders)
            val d = player.duration
            if (d > 0 && d != C.TIME_UNSET) {
                onDurationChanged(d)
            }
            onPositionChanged(player.currentPosition.coerceAtLeast(0L))
            if (!player.isPlaying && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)) {
                player.playWhenReady = true
                player.play()
            }
            return@LaunchedEffect
        }

        onClearError()
        onBufferingChanged(true)

        try {
            var resolvedStreamHeaders: Map<String, String> = emptyMap()
            var resolvedFormatHint: String? = quality.format
            val sourcePageUrl = quality.sourcePageUrl?.trim()?.takeIf { it.isNotBlank() }
            val isDirectStream = url.contains(".m3u8", ignoreCase = true) ||
                url.contains(".mpd", ignoreCase = true) ||
                url.contains("/hls/", ignoreCase = true) ||
                (url.contains(".mp4", ignoreCase = true) && !url.contains("view_video.php", ignoreCase = true))

            val isExpiredSignedStream = com.example.network.VideoResolvers.isPornhubStreamUrlExpired(url)
            val shouldRefreshFromSourcePage = sourcePageUrl != null &&
                com.example.network.VideoResolvers.isPornhubUrl(sourcePageUrl) &&
                (forceReResolveFromSource || isExplicitRetry || isExpiredSignedStream)

            val needsDynamicResolution = shouldRefreshFromSourcePage || (!isDirectStream && (
                url.startsWith("magnet:", ignoreCase = true) ||
                com.example.network.torrent.MagnetParser.parseHash(url) != null ||
                com.example.network.VideoResolvers.isHosterUrl(url) ||
                com.example.network.GofileScraper.isGofileUrl(url) ||
                com.example.network.CyberFileScraper.isCyberfileUrl(url) ||
                com.example.network.VideoResolvers.isPornhubUrl(url) ||
                com.example.network.Scraping.isSupportedUrl(url)
            ))

            val streamUrl = if (needsDynamicResolution) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val targetRawUrl = if (shouldRefreshFromSourcePage) sourcePageUrl!! else url
                    val shouldForce = shouldRefreshFromSourcePage || isExplicitRetry
                    if (shouldForce && com.example.network.VideoResolvers.isPornhubUrl(targetRawUrl)) {
                        com.example.network.VideoResolvers.invalidatePornhubCache(targetRawUrl)
                    }
                    val db = com.example.data.local.AppDatabase.getInstance(context)
                    val settings = db.settingsDao().getSettingsOnce()
                    val order = when (settings?.debridOrder) {
                        "REAL_DEBRID_FIRST" -> com.example.network.debrid.DebridOrder.REAL_DEBRID_FIRST
                        "TORBOX_FIRST" -> com.example.network.debrid.DebridOrder.TORBOX_FIRST
                        else -> com.example.network.debrid.DebridOrder.AUTO
                    }
                    val resolved = com.example.network.VideoResolvers.resolve(
                        rawUrl = targetRawUrl,
                        torboxApiKey = settings?.torboxApiKey.orEmpty(),
                        realDebridApiKey = settings?.realDebridApiKey.orEmpty(),
                        debridOrder = order,
                        episodeHint = episodeHint,
                        forceRefresh = shouldForce
                    )
                    val matchedStream = resolved.qualities.firstOrNull {
                        it.quality.equals(quality.quality, ignoreCase = true)
                    } ?: resolved.qualities.firstOrNull { it.isDefault }
                        ?: resolved.qualities.firstOrNull()
                    resolvedStreamHeaders = resolved.headers + (matchedStream?.headers ?: emptyMap())
                    if (matchedStream != null && matchedStream.format.isNotBlank()) {
                        resolvedFormatHint = matchedStream.format
                    }
                    matchedStream?.url ?: url
                }
            } else {
                url
            }

            val finalHeaders = activeHeaders + resolvedStreamHeaders
            val defaultSubIdx = if (session.hasUserSelectedSubtitle && session.selectedSubtitleIndex in subtitles.indices) {
                session.selectedSubtitleIndex
            } else 0
            val mediaSource = PlayerFactory.buildMediaSource(
                context,
                streamUrl,
                finalHeaders,
                formatHint = resolvedFormatHint,
                subtitles = subtitles,
                defaultSubtitleIndex = defaultSubIdx
            )
            val isLiveStream = streamUrl.contains("cb_live_", ignoreCase = true) ||
                streamUrl.contains("llhls.m3u8", ignoreCase = true)
            val currentPosMs = player.currentPosition.coerceAtLeast(0L)
            val wasFirstLoad = isFirstLoad
            val resumePosition = if (isLiveStream) {
                isFirstLoad = false
                0L
            } else if (isFirstLoad) {
                isFirstLoad = false
                if (initialPositionMs > 0L) initialPositionMs else currentPosMs
            } else {
                currentPosMs
            }

            val wasPlaying = player.isPlaying || player.playWhenReady || isExplicitRetry
            session.lastRawUrl = url
            session.lastResolvedStreamUrl = streamUrl
            session.lastResolvedHeaders = finalHeaders
            session.lastSubtitleUrls = currentSubUrls
            onStreamResolved?.invoke(streamUrl, finalHeaders)
            player.setMediaSource(mediaSource, true)
            player.prepare()
            if (!isLiveStream && resumePosition > 0L) {
                player.seekTo(resumePosition)
            }
            onPositionChanged(resumePosition)
            val shouldAutoPlay = wasFirstLoad || wasPlaying || isExplicitRetry || player.playWhenReady
            if (shouldAutoPlay) {
                player.playWhenReady = true
                player.play()
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            onError("Playback Setup Failed", e.message ?: "Could not build media source.")
            onBufferingChanged(false)
        }
    }
}
