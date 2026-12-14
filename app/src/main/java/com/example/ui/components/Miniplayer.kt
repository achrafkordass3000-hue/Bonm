package com.example.ui.components

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.delay

private fun refererForVideoUrl(videoUrl: String): String {
    return if (videoUrl.contains("pawchive.pw", ignoreCase = true)) {
        "https://pawchive.pw/"
    } else {
        "https://cum.st/creators"
    }
}

/**
 * Miniplayer: Embedded always-fullscreen video player for preview playback
 * using Media3 / ExoPlayer directly.
 */
@OptIn(UnstableApi::class)
@Composable
fun Miniplayer(
    videoUrl: String,
    title: String = "Video Preview",
    isActiveInPager: Boolean = true,
    onToggleControls: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val accent = LocalAccentColor.current

    var isPlaying by remember(videoUrl) { mutableStateOf(true) }
    var isBuffering by remember(videoUrl) { mutableStateOf(true) }
    var isMuted by remember { mutableStateOf(false) }
    var currentPos by remember(videoUrl) { mutableLongStateOf(0L) }
    var duration by remember(videoUrl) { mutableLongStateOf(0L) }
    var bufferedPos by remember(videoUrl) { mutableLongStateOf(0L) }
    var showControls by remember(videoUrl) { mutableStateOf(true) }
    var errorMessage by remember(videoUrl) { mutableStateOf<String?>(null) }
    var wasPlayingBeforeScrub by remember(videoUrl) { mutableStateOf(false) }

    // Lazily create ExoPlayer ONLY when this page is actively focused in the pager (Single-Active-Owner)
    var exoPlayer by remember(videoUrl) { mutableStateOf<ExoPlayer?>(null) }

    DisposableEffect(videoUrl, isActiveInPager) {
        if (!isActiveInPager) {
            isPlaying = false
            isBuffering = false
            onDispose { }
        } else {
            val created = PlayerFactory.createPlayer(context, isPreviewOrTrailer = true).apply {
                try {
                    val mediaSource = PlayerFactory.buildMediaSource(
                        context = context,
                        rawUrl = videoUrl,
                        headers = mapOf("Referer" to refererForVideoUrl(videoUrl))
                    )
                    volume = if (isMuted) 0f else 1f
                    setMediaSource(mediaSource)
                    prepare()
                    playWhenReady = true
                } catch (e: Exception) {
                    errorMessage = e.message ?: "Failed to load video"
                }
            }
            exoPlayer = created
            onDispose {
                exoPlayer = null
                try {
                    created.playWhenReady = false
                    created.stop()
                    created.clearVideoSurface()
                    created.release()
                } catch (_: Exception) {}
            }
        }
    }

    // Lifecycle safety: automatically pause when app goes to background or screen locks
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, exoPlayer) {
        val player = exoPlayer
        if (player == null) {
            onDispose { }
        } else {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE || event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                    player.pause()
                    isPlaying = false
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }

    // Listen to playback state & update timeline
    DisposableEffect(exoPlayer) {
        val player = exoPlayer
        if (player == null) {
            onDispose { }
        } else {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_BUFFERING -> {
                            isBuffering = true
                            errorMessage = null
                        }
                        Player.STATE_READY -> {
                            isBuffering = false
                            errorMessage = null
                            duration = player.duration.coerceAtLeast(0L)
                        }
                        Player.STATE_ENDED -> {
                            isBuffering = false
                            isPlaying = false
                        }
                        Player.STATE_IDLE -> {
                            isBuffering = false
                        }
                    }
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                    if (playing) {
                        isBuffering = false
                    }
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    var cur: Throwable? = error
                    var isBehindLive = false
                    while (cur != null) {
                        if (cur is androidx.media3.exoplayer.source.BehindLiveWindowException ||
                            (cur is androidx.media3.common.PlaybackException && cur.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) ||
                            cur.message?.contains("BehindLiveWindowException", ignoreCase = true) == true
                        ) {
                            isBehindLive = true
                            break
                        }
                        cur = cur.cause
                    }
                    if (isBehindLive) {
                        errorMessage = null
                        player.seekToDefaultPosition()
                        player.prepare()
                        player.play()
                        return
                    }
                    isBuffering = false
                    errorMessage = "Playback Error: ${error.localizedMessage ?: "Unknown"}"
                }
            }
            player.addListener(listener)

            onDispose {
                player.removeListener(listener)
            }
        }
    }

    // Poll position ONLY while playing, active, AND controls are visible (zero idle recompositions)
    LaunchedEffect(exoPlayer, isPlaying, isActiveInPager, showControls) {
        val player = exoPlayer ?: return@LaunchedEffect
        if (isActiveInPager && showControls) {
            currentPos = player.currentPosition.coerceAtLeast(0L)
            bufferedPos = player.bufferedPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
        }
        while (isPlaying && isActiveInPager && showControls) {
            currentPos = player.currentPosition.coerceAtLeast(0L)
            bufferedPos = player.bufferedPosition.coerceAtLeast(0L)
            duration = player.duration.coerceAtLeast(0L)
            delay(250L)
        }
    }

    // Auto-hide controls
    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) {
            delay(3500L)
            showControls = false
        }
    }

    // Root container always full screen in preview
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        // Player Surface (Only attached when ExoPlayer is active)
        val activePlayer = exoPlayer
        if (activePlayer != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = activePlayer
                        useController = false
                        keepScreenOn = isPlaying && isActiveInPager
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                update = { playerView ->
                    if (playerView.player != activePlayer) {
                        playerView.player = activePlayer
                    }
                    playerView.keepScreenOn = isPlaying && isActiveInPager
                },
                onRelease = { playerView ->
                    playerView.player = null
                },
                onReset = { playerView ->
                    playerView.player = null
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        // Tap on screen to toggle controls
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    showControls = !showControls
                    onToggleControls?.invoke()
                }
        )

        // Buffering loader
        if (isBuffering && errorMessage == null) {
            AppCircularLoadingIndicator(
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.22f),
                strokeWidth = 2.5.dp,
                modifier = Modifier
                    .size(32.dp)
                    .align(Alignment.Center)
            )
        }

        // Error message overlay
        errorMessage?.let { error ->
            Surface(
                color = Color.Black.copy(alpha = 0.85f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .padding(24.dp)
                    .align(Alignment.Center)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = error,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            val player = exoPlayer ?: return@Button
                            errorMessage = null
                            isBuffering = true
                            val mediaSource = PlayerFactory.buildMediaSource(
                                context = context,
                                rawUrl = videoUrl,
                                headers = mapOf("Referer" to refererForVideoUrl(videoUrl))
                            )
                            player.setMediaSource(mediaSource)
                            player.prepare()
                            player.play()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = accent)
                    ) {
                        Text("Retry", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }

        // Animated Controls Overlay
        AnimatedVisibility(
            visible = showControls && errorMessage == null,
            enter = AppMotion.DefaultFadeIn,
            exit = AppMotion.DefaultFadeOut,
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.6f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.75f)
                            )
                        )
                    )
            ) {
                // Center playback controls (Rewind 10s, Play/Pause, Forward 10s)
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Rewind 10s
                    IconButton(
                        onClick = {
                            val player = exoPlayer ?: return@IconButton
                            val target = (player.currentPosition - 10_000L).coerceAtLeast(0L)
                            player.seekTo(target)
                            currentPos = target
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.REWIND_10),
                            contentDescription = "Rewind 10s",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    // Play / Pause
                    IconButton(
                        onClick = {
                            val player = exoPlayer ?: return@IconButton
                            if (player.isPlaying) {
                                player.pause()
                                isPlaying = false
                            } else {
                                if (player.playbackState == Player.STATE_ENDED) {
                                    player.seekTo(0L)
                                    currentPos = 0L
                                }
                                player.play()
                                isPlaying = true
                            }
                        },
                        modifier = Modifier.size(64.dp)
                    ) {
                        Icon(
                            imageVector = appIcon(
                                role = if (isPlaying) AppIconRole.PAUSE else AppIconRole.PLAY,
                                isActive = !isPlaying
                            ),
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }

                    // Forward 10s
                    IconButton(
                        onClick = {
                            val player = exoPlayer ?: return@IconButton
                            val maxDur = if (duration > 0) duration else Long.MAX_VALUE
                            val target = (player.currentPosition + 10_000L).coerceAtMost(maxDur)
                            player.seekTo(target)
                            currentPos = target
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.FORWARD_10),
                            contentDescription = "Forward 10s",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // Bottom bar (Timestamps, Mute toggle, Timeline scrubber - no fullscreen button needed)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 36.dp)
                        .align(Alignment.BottomCenter)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Time Display
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = formatPlayerDuration(currentPos),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = " / ${formatPlayerDuration(duration)}",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 12.sp
                            )
                        }

                        // Mute / Unmute
                        IconButton(
                            onClick = {
                                isMuted = !isMuted
                                exoPlayer?.volume = if (isMuted) 0f else 1f
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(
                                    if (isMuted) AppIconRole.VOLUME_MUTE else AppIconRole.VOLUME_UP,
                                    isActive = !isMuted
                                ),
                                contentDescription = if (isMuted) "Unmute" else "Mute",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Scrubber Bar
                    PlayerTimelineScrubber(
                        currentPos = currentPos,
                        bufferedPos = bufferedPos,
                        duration = duration,
                        isFullscreen = true,
                        onScrubbingChanged = { scrubbing ->
                            val player = exoPlayer ?: return@PlayerTimelineScrubber
                            if (scrubbing) {
                                wasPlayingBeforeScrub = player.isPlaying
                                player.pause()
                            } else {
                                if (wasPlayingBeforeScrub) {
                                    player.play()
                                    isPlaying = true
                                }
                            }
                        },
                        onSeekLive = { target ->
                            currentPos = target
                            exoPlayer?.seekTo(target)
                        },
                        onSeekFinal = { target ->
                            currentPos = target
                            exoPlayer?.seekTo(target)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                    )
                }
            }
        }
    }
}
