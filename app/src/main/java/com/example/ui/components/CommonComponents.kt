package com.example.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalVaultPalette

data class VaultSortOption<T>(
    val value: T,
    val label: String,
    val isSelected: Boolean,
    val testTag: String? = null
)

@Composable
fun <T> VaultSortDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    options: List<VaultSortOption<T>>,
    onOptionSelected: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    VaultSortDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier
    ) {
        options.forEach { option ->
            VaultSortDropdownItem(
                label = option.label,
                isSelected = option.isSelected,
                modifier = if (option.testTag != null) Modifier.testTag(option.testTag) else Modifier,
                onClick = {
                    onDismissRequest()
                    onOptionSelected(option.value)
                }
            )
        }
    }
}

@Stable
class SharedShimmerController {
    private var activeConsumers by mutableIntStateOf(0)
    val isAnimating: Boolean
        get() = activeConsumers > 0

    internal var phaseState: State<Float>? by mutableStateOf(null)

    fun readPhase(): Float = phaseState?.value ?: 0f

    fun acquire() {
        activeConsumers++
    }

    fun release() {
        activeConsumers = (activeConsumers - 1).coerceAtLeast(0)
        if (activeConsumers == 0) {
            phaseState = null
        }
    }
}

val LocalSharedShimmerController = staticCompositionLocalOf<SharedShimmerController?> { null }

@Composable
private fun SharedShimmerClockDriver(
    controller: SharedShimmerController
) {
    if (!controller.isAnimating) return
    val transition = rememberInfiniteTransition(label = "shared_shimmer")
    val phaseAnim = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shared_shimmer_phase"
    )
    DisposableEffect(controller, phaseAnim) {
        controller.phaseState = phaseAnim
        onDispose {
            if (controller.phaseState === phaseAnim) {
                controller.phaseState = null
            }
        }
    }
}

@Composable
fun ProvideSharedShimmer(content: @Composable () -> Unit) {
    val controller = remember { SharedShimmerController() }

    // Clock driver holds State<Float> without reading .value in composition,
    // keeping MainAppShell and all screens at 0 recompositions/sec during shimmer animations.
    SharedShimmerClockDriver(controller = controller)

    CompositionLocalProvider(
        LocalSharedShimmerController provides controller,
        content = content
    )
}

@Composable
fun rememberSharedShimmerPhaseProvider(active: Boolean = true): (() -> Float)? {
    if (!active) return null
    val controller = LocalSharedShimmerController.current
    if (controller != null) {
        DisposableEffect(controller) {
            controller.acquire()
            onDispose {
                controller.release()
            }
        }
        return remember(controller) { { controller.readPhase() } }
    }
    val transition = rememberInfiniteTransition(label = "local_shimmer_phase")
    val anim = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "local_shimmer_anim"
    )
    return remember(anim) { { anim.value } }
}

/**
 * Draw-phase shared shimmer modifier: animates LinearGradient shader matrix inside onDrawBehind
 * with zero per-frame allocations and zero Compose recompositions.
 */
@Composable
fun Modifier.sharedShimmerBackground(
    active: Boolean = true,
    staggerIndex: Int = 0
): Modifier {
    val palette = LocalVaultPalette.current
    val isLight = palette.name.equals("light", ignoreCase = true)
    val baseColor = remember(palette.skeletonBg, isLight) {
        palette.skeletonBg.copy(alpha = if (isLight) 0.55f else 0.45f)
    }
    val highlightColor = remember(palette.textPrimary, isLight) {
        if (isLight) {
            Color.White.copy(alpha = 0.72f)
        } else {
            palette.textPrimary.copy(alpha = 0.09f)
        }
    }
    val phaseProvider = rememberSharedShimmerPhaseProvider(active = active)
    return this.drawWithCache {
        val span = 1260f
        val bandWidth = 420f
        val baseArgb = baseColor.toArgb()
        val highlightArgb = highlightColor.toArgb()
        val shader = android.graphics.LinearGradient(
            0f,
            0f,
            bandWidth,
            bandWidth * 0.45f,
            intArrayOf(baseArgb, highlightArgb, baseArgb),
            floatArrayOf(0f, 0.5f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        val matrix = android.graphics.Matrix()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.shader = shader
        }
        onDrawBehind {
            if (phaseProvider == null) {
                drawRect(baseColor)
                return@onDrawBehind
            }
            val wavePhase = phaseProvider()
            val shiftedPhase = (wavePhase - (staggerIndex * 0.055f)).let { raw ->
                val mod = raw % 1f
                if (mod < 0f) mod + 1f else mod
            }
            val startOffset = shiftedPhase * (span + bandWidth) - bandWidth
            matrix.setTranslate(startOffset, startOffset * 0.45f)
            shader.setLocalMatrix(matrix)
            drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, paint)
        }
    }
}

@Composable
fun ShimmerBrush(targetValue: Float = 1000f): Brush {
    val controller = LocalSharedShimmerController.current
    val palette = LocalVaultPalette.current
    val isLight = palette.name.equals("light", ignoreCase = true)
    val baseColor = remember(palette.skeletonBg, isLight) {
        palette.skeletonBg.copy(alpha = if (isLight) 0.55f else 0.45f)
    }
    val highlightColor = remember(palette.textPrimary, isLight) {
        if (isLight) {
            Color.White.copy(alpha = 0.72f)
        } else {
            palette.textPrimary.copy(alpha = 0.09f)
        }
    }
    val shimmerColors = remember(baseColor, highlightColor) {
        listOf(baseColor, highlightColor, baseColor)
    }
    val bandWidth = (targetValue * 0.45f).coerceAtLeast(220f)

    if (controller != null) {
        DisposableEffect(controller) {
            controller.acquire()
            onDispose {
                controller.release()
            }
        }
        val endOffset = controller.readPhase() * (targetValue + bandWidth)
        val startOffset = endOffset - bandWidth
        return Brush.linearGradient(
            colors = shimmerColors,
            start = Offset(x = startOffset, y = startOffset),
            end = Offset(x = endOffset, y = endOffset)
        )
    }

    val transition = rememberInfiniteTransition(label = "shimmer")
    val translateAnimation = transition.animateFloat(
        initialValue = 0f,
        targetValue = targetValue + bandWidth,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmer_anim"
    )

    val endOffset = translateAnimation.value
    val startOffset = endOffset - bandWidth

    return Brush.linearGradient(
        colors = shimmerColors,
        start = Offset(x = startOffset, y = startOffset),
        end = Offset(x = endOffset, y = endOffset)
    )
}

@Composable
fun SkeletonCard(modifier: Modifier = Modifier, height: Int = 220) {
    val brush = ShimmerBrush()
    Card(
        modifier = modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(containerColor = LocalVaultPalette.current.cardBg)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(brush)
        )
    }
}


