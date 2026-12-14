package com.example.ui.components

import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.network.StashDbApiService
import com.example.network.StashScene
import com.example.network.StudioTrailerExtractor
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.delay
import kotlin.math.abs

private object TrailerAudioSessionState {
    var isMuted by mutableStateOf(true)
}

/**
 * Extracts and pre-buffers the scene's official studio trailer in the background upon entering Show Details,
 * but holds playback until the user explicitly gestures on the cover.
 * Includes:
 * - Bottom-left mute/unmute button with 3-layer drop shadow
 * - Top-right X button (matching size & drop shadow) to stop trailer display
 * - Thin bottom progress bar showing trailer progress
 * - Horizontal finger gesture scrubbing to seek forward/backward
 */
@OptIn(UnstableApi::class)
@Composable
fun androidx.compose.foundation.layout.BoxScope.SceneCoverTrailerOverlay(
    scene: StashScene,
    isActivated: Boolean,
    isMainVideoActive: Boolean = false,
    onActivateTrailer: () -> Unit,
    onDeactivateTrailer: () -> Unit = {},
    onTrailerShowingChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val accent = LocalAccentColor.current
    val isBetaTest = LocalBetaTestPrivacy.current

    val effectiveActivated = isActivated && !isMainVideoActive

    var isMuted by remember { mutableStateOf(TrailerAudioSessionState.isMuted) }
    var resolvedTrailer by remember(scene.id) {
        mutableStateOf(StudioTrailerExtractor.getCachedTrailer("scene_${scene.id}"))
    }
    var isExtracting by remember(scene.id) { mutableStateOf(false) }
    var triedHlsFormatFallback by remember(scene.id, resolvedTrailer?.url) { mutableStateOf(false) }
    var isFirstFrameRendered by remember(scene.id, resolvedTrailer?.url) { mutableStateOf(false) }

    var playbackProgress by remember(scene.id, resolvedTrailer?.url) { mutableFloatStateOf(0f) }
    var durationMsState by remember(scene.id, resolvedTrailer?.url) { mutableLongStateOf(0L) }
    var isUserScrubbing by remember { mutableStateOf(false) }

    val hasAnyCandidateLink = remember(scene.studioUrl, scene.sceneUrls, scene.id, scene.title, scene.studioName, scene.code, scene.isJavStash) {
        !scene.studioUrl.isNullOrBlank() ||
            scene.sceneUrls.isNotEmpty() ||
            scene.id.startsWith("http", ignoreCase = true) ||
            (!scene.studioName.isNullOrBlank() && scene.title.isNotBlank()) ||
            StashDbApiService.isJavScene(scene)
    }

    var attemptedCandidateSignature by remember(scene.id) { mutableStateOf("") }
    val currentCandidateSignature = remember(scene.studioUrl, scene.sceneUrls, scene.title, scene.studioName, scene.code, scene.isJavStash) {
        "${scene.studioUrl.orEmpty()}|${scene.sceneUrls.joinToString(",") { it.url }}|${scene.title}|${scene.studioName.orEmpty()}|${scene.code.orEmpty()}|${scene.isJavStash}"
    }

    // 1. Check in-memory cache immediately; extract trailer strictly ON-DEMAND when user activates playback
    LaunchedEffect(scene.id, currentCandidateSignature, effectiveActivated) {
        val cached = StudioTrailerExtractor.getCachedTrailer("scene_${scene.id}")
        if (cached != null) {
            resolvedTrailer = cached
            isExtracting = false
            return@LaunchedEffect
        }
        if (!effectiveActivated || !hasAnyCandidateLink) {
            isExtracting = false
            return@LaunchedEffect
        }
        if (attemptedCandidateSignature == currentCandidateSignature && resolvedTrailer != null) {
            isExtracting = false
            return@LaunchedEffect
        }
        attemptedCandidateSignature = currentCandidateSignature
        isExtracting = true
        val extracted = StudioTrailerExtractor.extractTrailerForScene(
            context = context,
            scene = scene,
            forceWebView = false
        )
        if (extracted != null) {
            resolvedTrailer = extracted
        }
        isExtracting = false
    }

    var trailerPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    var isPlayerPlaying by remember { mutableStateOf(false) }

    fun getOrCreateTrailerPlayer(): ExoPlayer {
        trailerPlayer?.let { return it }
        val loadControl = PlayerFactory.createPreviewLoadControl()

        val renderersFactory = DefaultRenderersFactory(context.applicationContext)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context.applicationContext, renderersFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, false)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = false
                volume = if (TrailerAudioSessionState.isMuted) 0f else 1f
            }.also { created ->
                trailerPlayer = created
            }
    }

    fun releaseTrailerPlayer() {
        val player = trailerPlayer ?: return
        trailerPlayer = null
        isPlayerPlaying = false
        try {
            player.playWhenReady = false
            player.stop()
            player.clearVideoSurface()
            player.release()
        } catch (_: Exception) {}
    }

    LaunchedEffect(isMuted, trailerPlayer) {
        trailerPlayer?.volume = if (isMuted) 0f else 1f
    }

    // 2. Lazily create, prepare, and play the trailer ONLY when activated by user gesture
    LaunchedEffect(effectiveActivated, resolvedTrailer?.url, resolvedTrailer?.format) {
        val active = resolvedTrailer
        if (!effectiveActivated || active == null) {
            releaseTrailerPlayer()
            isFirstFrameRendered = false
            isUserScrubbing = false
            return@LaunchedEffect
        }

        isFirstFrameRendered = false
        isPlayerPlaying = false
        playbackProgress = 0f
        try {
            val player = getOrCreateTrailerPlayer()
            val mediaSource = PlayerFactory.buildMediaSource(
                context = context,
                rawUrl = active.url,
                headers = active.headers,
                formatHint = active.format
            )
            player.volume = if (isMuted) 0f else 1f
            player.playWhenReady = true
            player.setMediaSource(mediaSource)
            player.prepare()
            player.play()
        } catch (_: Exception) {
            resolvedTrailer = null
        }
    }

    // Poll playback progress only while actively playing and not scrubbing
    LaunchedEffect(effectiveActivated, resolvedTrailer?.url, trailerPlayer, isPlayerPlaying, isUserScrubbing) {
        val player = trailerPlayer ?: return@LaunchedEffect
        if (!effectiveActivated || !isPlayerPlaying || isUserScrubbing) return@LaunchedEffect
        while (true) {
            val dur = player.duration
            val pos = player.currentPosition.coerceAtLeast(0L)
            if (dur > 0L && dur != C.TIME_UNSET) {
                durationMsState = dur
                playbackProgress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
            delay(120L)
        }
    }

    val currentEffectiveActivated by androidx.compose.runtime.rememberUpdatedState(effectiveActivated)

    DisposableEffect(trailerPlayer, resolvedTrailer?.url, resolvedTrailer?.format) {
        val player = trailerPlayer
        if (player == null) {
            isPlayerPlaying = false
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    if (currentEffectiveActivated) {
                        isFirstFrameRendered = true
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (currentEffectiveActivated && videoSize.width > 0 && videoSize.height > 0 && player.isPlaying) {
                        isFirstFrameRendered = true
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (currentEffectiveActivated && (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING)) {
                        val dur = player.duration
                        if (dur > 0L && dur != C.TIME_UNSET) {
                            durationMsState = dur
                        }
                        if (player.isPlaying) {
                            isFirstFrameRendered = true
                        }
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (currentEffectiveActivated) {
                        isPlayerPlaying = isPlaying
                        if (isPlaying) {
                            isFirstFrameRendered = true
                        }
                    } else {
                        isPlayerPlaying = false
                        if (isPlaying) {
                            player.playWhenReady = false
                            player.pause()
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    val active = resolvedTrailer
                    val isHttpStatusError = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                        error.cause is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                    if (active != null && active.format != "HLS" && !triedHlsFormatFallback && !isHttpStatusError) {
                        triedHlsFormatFallback = true
                        resolvedTrailer = active.copy(format = "HLS")
                    } else {
                        isFirstFrameRendered = false
                        isPlayerPlaying = false
                        player.playWhenReady = false
                        player.stop()
                        resolvedTrailer = null
                    }
                }
            }
            player.addListener(listener)
            onDispose {
                player.removeListener(listener)
            }
        }
    }

    DisposableEffect(lifecycleOwner, trailerPlayer, effectiveActivated) {
        val player = trailerPlayer
        if (player == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                        player.pause()
                    }
                    Lifecycle.Event.ON_RESUME -> {
                        if (resolvedTrailer != null && effectiveActivated) {
                            player.play()
                        }
                    }
                    else -> {}
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            releaseTrailerPlayer()
        }
    }

    val activePlayer = trailerPlayer
    val isTrailerShowing = effectiveActivated && resolvedTrailer != null && activePlayer != null && (isFirstFrameRendered || isPlayerPlaying)
    LaunchedEffect(isTrailerShowing) {
        onTrailerShowingChanged(isTrailerShowing)
    }

    val videoAlpha by animateFloatAsState(
        targetValue = if (isTrailerShowing) 1f else 0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "trailer_cover_alpha"
    )

    // 1. Trailer Video Surface over Cover Image + Horizontal Scrubbing Gesture Layer
    if (effectiveActivated && resolvedTrailer != null && activePlayer != null) {
        var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

        DisposableEffect(activePlayer) {
            onDispose {
                playerViewRef?.player = null
                if (trailerPlayer === activePlayer) {
                    runCatching { activePlayer.clearVideoSurface() }
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(1f)
                .clipToBounds(),
            contentAlignment = Alignment.Center
        ) {
            val targetAspectRatio = 16f / 9f
            val containerAspectRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else targetAspectRatio
            val trailerFrameModifier = if (containerAspectRatio > targetAspectRatio) {
                Modifier
                    .fillMaxHeight()
                    .aspectRatio(targetAspectRatio, matchHeightConstraintsFirst = true)
            } else {
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(targetAspectRatio)
            }

            Box(
                modifier = trailerFrameModifier
                    .clipToBounds()
                    .background(Color.Black.copy(alpha = videoAlpha))
                    .testTag("scene_details_trailer_frame"),
                contentAlignment = Alignment.Center
            ) {
                AndroidView(
                    factory = { ctx ->
                        (LayoutInflater.from(ctx).inflate(
                            R.layout.view_trailer_texture_player,
                            null,
                            false
                        ) as PlayerView).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                            setKeepContentOnPlayerReset(false)
                            clipChildren = true
                            clipToPadding = true
                            clipToOutline = true
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            player = activePlayer
                            playerViewRef = this
                        }
                    },
                    update = { view ->
                        playerViewRef = view
                        if (view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) {
                            view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        }
                        if (view.player !== activePlayer) {
                            view.player = activePlayer
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                        .alpha(videoAlpha)
                        .privacyImageBlur(isBetaTest)
                        .testTag("scene_details_trailer_player")
                )
            }
        }

        // Finger gesture layer to scrub trailer forward or backward
        Box(
            modifier = Modifier
                .fillMaxSize()
                .zIndex(5f)
                .pointerInput(activePlayer, resolvedTrailer?.url) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val boxWidth = size.width.toFloat().coerceAtLeast(1f)
                        val boxHeight = size.height.toFloat().coerceAtLeast(1f)
                        val startedOnBottomBar = down.position.y >= (boxHeight - 28.dp.toPx())

                        var totalDragX = 0f
                        var totalDragY = 0f
                        var isHorizontalScrub = false
                        var isVerticalScroll = false
                        val initialPosMs = activePlayer.currentPosition.coerceAtLeast(0L)
                        var lastSeekDispatchMs = 0L

                        if (startedOnBottomBar) {
                            val dur = activePlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: durationMsState
                            if (dur > 0L) {
                                isHorizontalScrub = true
                                isUserScrubbing = true
                                val targetFrac = (down.position.x / boxWidth).coerceIn(0f, 1f)
                                playbackProgress = targetFrac
                                activePlayer.seekTo((targetFrac * dur).toLong())
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                break
                            }

                            val dx = change.position.x - change.previousPosition.x
                            val dy = change.position.y - change.previousPosition.y
                            totalDragX += dx
                            totalDragY += dy

                            if (!isHorizontalScrub && !isVerticalScroll) {
                                val absX = abs(totalDragX)
                                val absY = abs(totalDragY)
                                if (absX > 12f && absX > absY * 1.1f) {
                                    isHorizontalScrub = true
                                    isUserScrubbing = true
                                    change.consume()
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                } else if (absY > 18f && absY > absX) {
                                    isVerticalScroll = true
                                }
                            }

                            if (isHorizontalScrub) {
                                change.consume()
                                val dur = activePlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: durationMsState
                                if (dur > 0L) {
                                    val targetFrac = if (startedOnBottomBar) {
                                        (change.position.x / boxWidth).coerceIn(0f, 1f)
                                    } else {
                                        val startFrac = (initialPosMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                                        (startFrac + (totalDragX / boxWidth)).coerceIn(0f, 1f)
                                    }
                                    playbackProgress = targetFrac
                                    val now = System.currentTimeMillis()
                                    if (now - lastSeekDispatchMs >= 45L) {
                                        lastSeekDispatchMs = now
                                        activePlayer.seekTo((targetFrac * dur).toLong())
                                    }
                                }
                            }
                        }

                        if (isHorizontalScrub) {
                            val dur = activePlayer.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: durationMsState
                            if (dur > 0L) {
                                activePlayer.seekTo((playbackProgress * dur).toLong())
                            }
                            isUserScrubbing = false
                        }
                    }
                }
        )
    }

    // 2. Frameless Bottom-Left Audio Mute / Unmute Icon with Drop Shadow
    if (effectiveActivated && hasAnyCandidateLink && (isExtracting || resolvedTrailer != null)) {
        val isBufferingTrailer = isExtracting || (resolvedTrailer != null && !isFirstFrameRendered)
        val volumeVector = com.example.ui.theme.icons.AppIcons.resolve(
            role = if (isMuted) AppIconRole.VOLUME_MUTE else AppIconRole.VOLUME_UP,
            style = com.example.ui.theme.icons.AppIconStyle.OUTLINE,
            isActive = false
        )

        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, bottom = 8.dp)
                .size(48.dp)
                .zIndex(10f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = true, radius = 20.dp),
                    onClick = {
                        val nextMuted = !isMuted
                        isMuted = nextMuted
                        TrailerAudioSessionState.isMuted = nextMuted
                    }
                )
                .testTag("scene_trailer_mute_button"),
            contentAlignment = Alignment.Center
        ) {
            if (isBufferingTrailer) {
                CircularProgressIndicator(
                    modifier = Modifier.size(30.dp),
                    color = accent.copy(alpha = 0.92f),
                    trackColor = Color.Black.copy(alpha = 0.45f),
                    strokeWidth = 2.dp
                )
            }

            // Soft radial dark scrim preserves contrast without offscreen blur passes
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.50f),
                                Color.Black.copy(alpha = 0.20f),
                                Color.Transparent
                            )
                        ),
                        shape = CircleShape
                    )
            )
            // Foreground white outline sound icon
            Icon(
                imageVector = volumeVector,
                contentDescription = if (isMuted) "Unmute Trailer" else "Mute Trailer",
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
        }

        // 3. Frameless Top-Right Close (X) Button with zero-blur radial scrim contrast
        val closeVector = appIcon(AppIconRole.CANCEL_CLOSE)
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp, end = 8.dp)
                .size(48.dp)
                .zIndex(10f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = true, radius = 20.dp),
                    onClick = {
                        releaseTrailerPlayer()
                        isFirstFrameRendered = false
                        isUserScrubbing = false
                        onDeactivateTrailer()
                    }
                )
                .testTag("scene_trailer_close_button"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.52f),
                                Color.Black.copy(alpha = 0.22f),
                                Color.Transparent
                            )
                        ),
                        shape = CircleShape
                    )
            )
            // Crisp contact drop shadow layer
            Icon(
                imageVector = closeVector,
                contentDescription = null,
                tint = Color.Black.copy(alpha = 0.65f),
                modifier = Modifier
                    .size(21.dp)
                    .offset(x = 0.5.dp, y = 1.dp)
            )
            // Foreground white X icon
            Icon(
                imageVector = closeVector,
                contentDescription = "Stop Trailer",
                tint = Color.White,
                modifier = Modifier.size(21.dp)
            )
        }

        // 4. Thin Bottom Progress Line showing trailer progress (thickens slightly while finger-scrubbing)
        if (isTrailerShowing || isUserScrubbing) {
            val barHeight by animateDpAsState(
                targetValue = if (isUserScrubbing) 4.5.dp else 2.5.dp,
                animationSpec = AppMotion.DefaultDpSpec,
                label = "trailer_progress_bar_height"
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(barHeight)
                    .zIndex(11f)
                    .background(Color.White.copy(alpha = 0.24f))
                    .testTag("scene_trailer_progress_bar")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = playbackProgress.coerceIn(0f, 1f)
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                        .background(accent)
                )
            }
        }
    }
}

/**
 * Lightweight, always-muted inline trailer preview for Pornhub and xHamster catalogue cards
 * triggered by a left-to-right horizontal swipe gesture.
 * Automatically stops and purges the trailer from memory & disk cache upon completion,
 * reverse swipe, scrolling, or disposal.
 */
@OptIn(UnstableApi::class)
@Composable
fun androidx.compose.foundation.layout.BoxScope.CardSwipeMutedTrailerPreview(
    scene: StashScene,
    onStopAndPurge: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val accent = LocalAccentColor.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val currentOnStopAndPurge by androidx.compose.runtime.rememberUpdatedState(onStopAndPurge)

    var resolvedTrailer by remember(scene.id) {
        mutableStateOf(StudioTrailerExtractor.getCachedTrailer("scene_${scene.id}"))
    }
    var isExtracting by remember(scene.id) { mutableStateOf(resolvedTrailer == null) }
    var triedHlsFallback by remember(scene.id) { mutableStateOf(false) }
    var isFirstFrameRendered by remember(scene.id) { mutableStateOf(false) }
    var playbackProgress by remember(scene.id) { mutableFloatStateOf(0f) }

    var trailerPlayer by remember(scene.id) { mutableStateOf<ExoPlayer?>(null) }
    var isSwipePlayerPlaying by remember(scene.id) { mutableStateOf(false) }

    fun releaseAndPurge() {
        val player = trailerPlayer
        trailerPlayer = null
        isSwipePlayerPlaying = false
        if (player != null) {
            try {
                player.playWhenReady = false
                player.stop()
                player.clearVideoSurface()
                player.release()
            } catch (_: Exception) {}
        }
        StudioTrailerExtractor.purgeTrailerCacheForScene(
            context = context,
            scene = scene,
            playedUrl = resolvedTrailer?.url
        )
    }

    DisposableEffect(scene.id) {
        onDispose {
            releaseAndPurge()
        }
    }

    LaunchedEffect(scene.id) {
        val cached = StudioTrailerExtractor.getCachedTrailer("scene_${scene.id}")
        if (cached != null) {
            resolvedTrailer = cached
            isExtracting = false
            return@LaunchedEffect
        }
        isExtracting = true
        val extracted = StudioTrailerExtractor.extractTrailerForScene(
            context = context,
            scene = scene,
            forceWebView = false
        )
        isExtracting = false
        if (extracted != null) {
            resolvedTrailer = extracted
        } else {
            releaseAndPurge()
            currentOnStopAndPurge()
        }
    }

    LaunchedEffect(resolvedTrailer?.url, resolvedTrailer?.format) {
        val active = resolvedTrailer ?: return@LaunchedEffect
        isFirstFrameRendered = false
        isSwipePlayerPlaying = false
        playbackProgress = 0f
        try {
            val player = trailerPlayer ?: run {
                val loadControl = PlayerFactory.createPreviewLoadControl()
                val renderersFactory = DefaultRenderersFactory(context.applicationContext)
                    .setEnableDecoderFallback(true)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build()
                ExoPlayer.Builder(context.applicationContext, renderersFactory)
                    .setLoadControl(loadControl)
                    .setAudioAttributes(audioAttributes, false)
                    .build().apply {
                        repeatMode = Player.REPEAT_MODE_OFF
                        volume = 0f // Strictly muted at all times for quick preview
                    }.also { created ->
                        trailerPlayer = created
                    }
            }
            val mediaSource = PlayerFactory.buildMediaSource(
                context = context,
                rawUrl = active.url,
                headers = active.headers,
                formatHint = active.format
            )
            player.volume = 0f
            player.repeatMode = Player.REPEAT_MODE_OFF
            player.playWhenReady = true
            player.setMediaSource(mediaSource)
            player.prepare()
            player.play()
        } catch (_: Exception) {
            releaseAndPurge()
            currentOnStopAndPurge()
        }
    }

    LaunchedEffect(trailerPlayer, isSwipePlayerPlaying) {
        val player = trailerPlayer ?: return@LaunchedEffect
        if (!isSwipePlayerPlaying) return@LaunchedEffect
        while (true) {
            val dur = player.duration
            val pos = player.currentPosition.coerceAtLeast(0L)
            if (dur > 0L && dur != C.TIME_UNSET) {
                playbackProgress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
            delay(120L)
        }
    }

    DisposableEffect(trailerPlayer, resolvedTrailer?.url, resolvedTrailer?.format) {
        val player = trailerPlayer
        if (player == null) {
            isSwipePlayerPlaying = false
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    isFirstFrameRendered = true
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0 && player.isPlaying) {
                        isFirstFrameRendered = true
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    isSwipePlayerPlaying = isPlaying
                    if (isPlaying) {
                        isFirstFrameRendered = true
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && player.isPlaying) {
                        isFirstFrameRendered = true
                    } else if (playbackState == Player.STATE_ENDED) {
                        releaseAndPurge()
                        currentOnStopAndPurge()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    val active = resolvedTrailer
                    val isHttpStatusError = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                        error.cause is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException
                    if (active != null && active.format != "HLS" && !triedHlsFallback && !isHttpStatusError) {
                        triedHlsFallback = true
                        resolvedTrailer = active.copy(format = "HLS")
                    } else {
                        releaseAndPurge()
                        currentOnStopAndPurge()
                    }
                }
            }
            player.addListener(listener)
            onDispose {
                player.removeListener(listener)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                releaseAndPurge()
                currentOnStopAndPurge()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val activePlayer = trailerPlayer
    val isShowing = resolvedTrailer != null && activePlayer != null && isFirstFrameRendered
    val videoAlpha by animateFloatAsState(
        targetValue = if (isShowing) 1f else 0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "card_swipe_trailer_alpha"
    )

    if (resolvedTrailer != null && activePlayer != null) {
        var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

        DisposableEffect(activePlayer) {
            onDispose {
                playerViewRef?.player = null
                if (trailerPlayer === activePlayer) {
                    runCatching { activePlayer.clearVideoSurface() }
                }
            }
        }

        AndroidView(
            factory = { ctx ->
                (LayoutInflater.from(ctx).inflate(
                    R.layout.view_trailer_texture_player,
                    null,
                    false
                ) as PlayerView).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                    setKeepContentOnPlayerReset(false)
                    clipChildren = true
                    clipToPadding = true
                    clipToOutline = true
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    player = activePlayer
                    playerViewRef = this
                }
            },
            update = { view ->
                playerViewRef = view
                if (view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_ZOOM) {
                    view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                }
                if (view.player !== activePlayer) {
                    view.player = activePlayer
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .alpha(videoAlpha)
                .privacyImageBlur(isBetaTest)
                .testTag("card_swipe_trailer_player_${scene.id}")
        )
    }

    if (isExtracting || (resolvedTrailer != null && !isFirstFrameRendered)) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.55f))
                .testTag("card_swipe_trailer_loading_${scene.id}"),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(13.dp),
                color = accent,
                strokeWidth = 1.8.dp
            )
        }
    }

    if (isShowing) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.2.dp)
                .background(Color.White.copy(alpha = 0.24f))
                .testTag("card_swipe_trailer_progress_${scene.id}")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = playbackProgress.coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                    .background(accent)
            )
        }
    }
}


