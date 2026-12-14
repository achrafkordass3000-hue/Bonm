package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.entity.SettingsEntity
import com.example.ui.components.AppMotion
import com.example.ui.components.UiEngineWarmupSandbox
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette

/**
 * Calm, minimalist startup loading curtain that hosts the live [UiEngineWarmupSandbox]
 * behind an opaque, theme-matched foreground surface (`LocalVaultPalette.current.bg`).
 *
 * - Blocks all touch/pointer events and system Back gestures until the synchronized reveal.
 * - Adapts seamlessly to Dark, Light, and OLED/AMOLED palettes from Frame 0.
 * - Displays the app logo with a subtle breathing halo, an animated horizontal progress
 *   indicator, and a live cross-fading stage status label.
 * - Automatically unmounts [UiEngineWarmupSandbox] the moment this screen leaves composition.
 */
@Composable
fun LoadingScreen(
    progress: Float,
    stageLabel: String,
    settings: SettingsEntity,
    modifier: Modifier = Modifier,
    onWarmupProgress: (Float, String) -> Unit = { _, _ -> },
    onWarmupComplete: () -> Unit = {}
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val isLight = remember(palette.bg) { palette.bg.luminance() > 0.45f }

    // Absorb system Back presses while warmup is running so MainAppShell never receives premature Back events
    BackHandler(enabled = true) {}

    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0.05f, 1f),
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "loading_progress_bar_fill"
    )

    val breathingTransition = rememberInfiniteTransition(label = "loading_logo_breathing")
    val logoScale by breathingTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.028f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "loading_logo_scale"
    )
    val haloAlpha by breathingTransition.animateFloat(
        initialValue = if (isLight) 0.10f else 0.16f,
        targetValue = if (isLight) 0.18f else 0.28f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "loading_halo_alpha"
    )

    val resolvedStageText = stageLabel.ifBlank {
        stringResource(R.string.loading_stage_preparing)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("loading_screen_root")
            // Consume all touch events so nothing bleeds through to MainAppShell underneath
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            }
    ) {
        // Layer A (Hidden behind opaque curtain): Active Full-Viewport GPU, Motion & Sheet Warmup Engine
        UiEngineWarmupSandbox(
            settings = settings,
            onProgressUpdate = onWarmupProgress,
            onWarmupComplete = onWarmupComplete
        )

        // Layer B (Opaque Foreground Surface): Exact palette.bg match with MainAppShell — zero seam
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.bg)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier.widthIn(max = 260.dp)
            ) {
                // App Logo with calm ambient radial halo & gentle breathing scale
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(132.dp)
                        .drawBehind {
                            val glowRadius = size.minDimension * 0.62f
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        accent.copy(alpha = haloAlpha),
                                        accent.copy(alpha = haloAlpha * 0.35f),
                                        Color.Transparent
                                    ),
                                    center = Offset(size.width / 2f, size.height / 2f),
                                    radius = glowRadius
                                ),
                                radius = glowRadius
                            )
                        }
                ) {
                    val iconShape = RoundedCornerShape(24.dp)
                    val borderColor = if (isLight) {
                        Color.Black.copy(alpha = 0.08f)
                    } else {
                        Color.White.copy(alpha = 0.12f)
                    }
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .graphicsLayer {
                                scaleX = logoScale
                                scaleY = logoScale
                            }
                            .clip(iconShape)
                            .background(palette.cardBg)
                            .border(width = 1.dp, color = borderColor, shape = iconShape)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_app_icon_full),
                            contentDescription = stringResource(R.string.loading_logo_content_description),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Spacer(modifier = Modifier.height(26.dp))

                // Smooth horizontal progress pill
                val trackColor = if (isLight) {
                    Color.Black.copy(alpha = 0.09f)
                } else {
                    Color.White.copy(alpha = 0.11f)
                }
                Box(
                    modifier = Modifier
                        .widthIn(max = 216.dp)
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(trackColor)
                        .testTag("loading_progress_bar")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedProgress)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        accent.copy(alpha = 0.85f),
                                        accent
                                    )
                                )
                            )
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Live cross-fading warmup stage label
                AnimatedContent(
                    targetState = resolvedStageText,
                    transitionSpec = {
                        (AppMotion.DefaultFadeIn +
                            slideInVertically(animationSpec = AppMotion.DefaultIntOffsetSpec) { it / 3 })
                            .togetherWith(
                                AppMotion.DefaultFadeOut +
                                    slideOutVertically(animationSpec = AppMotion.DefaultIntOffsetSpec) { -it / 4 }
                            )
                    },
                    label = "loading_stage_label_transition"
                ) { labelText ->
                    Text(
                        text = labelText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.5.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.15.sp
                        ),
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("loading_stage_label")
                    )
                }
            }
        }
    }
}
