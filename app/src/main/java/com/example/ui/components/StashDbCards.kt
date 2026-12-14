package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalVaultPalette

data class SceneCoverRevealState(
    val alpha: Float,
    val scale: Float
)

/**
 * Unified GPU-friendly cover reveal state providing smooth fade + subtle zoom-in settle
 * from the shimmer placeholder at the app-wide AppMotion timing (380ms SmoothEaseOut).
 */
@Composable
fun rememberSceneCoverRevealState(
    isImageLoaded: Boolean,
    isImageError: Boolean = false,
    wasMemoryCacheHit: Boolean = false,
    label: String = "scene_cover_reveal"
): SceneCoverRevealState {
    val isVisible = isImageLoaded && !isImageError
    val alpha by animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "${label}_alpha"
    )
    val scale by animateFloatAsState(
        targetValue = if (isVisible) 1f else if (wasMemoryCacheHit) 0.985f else 0.965f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "${label}_scale"
    )
    return SceneCoverRevealState(alpha = alpha, scale = scale)
}

/**
 * State-backed reveal alpha so callers can read [State.value] strictly inside `Modifier.graphicsLayer`
 * without recomposing surrounding card/row trees on animation frames.
 */
@Composable
fun rememberSceneCoverRevealAlphaState(
    isImageLoaded: Boolean,
    isImageError: Boolean = false,
    @Suppress("UNUSED_PARAMETER") wasMemoryCacheHit: Boolean = false,
    label: String = "scene_cover_reveal_alpha"
): State<Float> {
    return animateFloatAsState(
        targetValue = if (isImageLoaded && !isImageError) 1f else 0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = label
    )
}

/**
 * Unified cover reveal alpha that dissolves smoothly over its skeleton shimmer layer
 * at the app-wide AppMotion timing (380ms SmoothEaseOut).
 */
@Composable
fun rememberSceneCoverRevealAlpha(
    isImageLoaded: Boolean,
    isImageError: Boolean = false,
    @Suppress("UNUSED_PARAMETER") wasMemoryCacheHit: Boolean = false,
    label: String = "scene_cover_reveal_alpha"
): Float {
    val alpha by animateFloatAsState(
        targetValue = if (isImageLoaded && !isImageError) 1f else 0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = label
    )
    return alpha
}

/**
 * Adaptive Skeleton Modifier tuned for Dark, AMOLED, and Light themes
 */
@Composable
fun Modifier.adaptiveSkeleton(
    shape: Shape = RoundedCornerShape(8.dp),
    enabled: Boolean = true
): Modifier {
    val palette = LocalVaultPalette.current
    if (!enabled) {
        return this
            .clip(shape)
            .background(palette.cardBg)
    }
    val transition = rememberInfiniteTransition(label = "adaptive_skeleton_anim")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeleton_alpha"
    )
    return this
        .clip(shape)
        .background(palette.skeletonBg.copy(alpha = alpha))
}
