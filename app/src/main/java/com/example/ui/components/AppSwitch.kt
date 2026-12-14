package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalAccentColor

private val SwitchTrackWidth = 50.dp
private val SwitchTrackHeight = 24.dp
private val SwitchThumbInset = 2.dp
private val SwitchBaseThumbWidth = 29.dp

private val ElasticSlideSpring = AppMotion.DefaultFloatSpec

private val ElasticPressSpring = AppMotion.DefaultFloatSpec

/**
 * Unified compact capsule toggle switch with an elongated pill thumb and ultra-lightweight
 * GPU-drawn elastic rubber stretch physics.
 *
 * Performance architecture:
 * - Zero Compose recompositions per animation frame: [Animatable] values are read strictly
 *   inside [Canvas] `onDraw`.
 * - Only 2 `drawRoundRect` primitives per frame (no shadows, blur shaders, or path allocations).
 * - Preserves full 48.dp minimum accessibility hit target around the compact 50.dp × 24.dp visual pill.
 */
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checkedTrackColor: Color = LocalAccentColor.current,
    checkedThumbColor: Color = Color.White,
    uncheckedTrackColor: Color? = null,
    uncheckedThumbColor: Color? = null,
    interactionSource: MutableInteractionSource? = null
) {
    val settingsColors = rememberSettingsColors()
    val haptic = LocalHapticFeedback.current
    val resolvedInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isPressed by resolvedInteractionSource.collectIsPressedAsState()

    val resolvedUncheckedTrack = uncheckedTrackColor
        ?: if (settingsColors.isLight) Color(0xFFD0D4DC) else Color(0xFFA2A6AC)
    val resolvedUncheckedThumb = uncheckedThumbColor
        ?: if (settingsColors.isLight) Color(0xFF16181C) else Color(0xFF0E0F11)

    val slideProgress = remember { Animatable(if (checked) 1f else 0f) }
    val pressProgress = remember { Animatable(0f) }
    var isFirstComposition by remember { mutableStateOf(true) }

    LaunchedEffect(checked) {
        val target = if (checked) 1f else 0f
        if (isFirstComposition) {
            isFirstComposition = false
            slideProgress.snapTo(target)
        } else {
            slideProgress.animateTo(
                targetValue = target,
                animationSpec = ElasticSlideSpring
            )
        }
    }

    LaunchedEffect(isPressed) {
        pressProgress.animateTo(
            targetValue = if (isPressed && enabled) 1f else 0f,
            animationSpec = ElasticPressSpring
        )
    }

    val toggleModifier = if (onCheckedChange != null) {
        Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            interactionSource = resolvedInteractionSource,
            indication = null,
            onValueChange = { newValue ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(newValue)
            }
        )
    } else {
        Modifier
    }

    val disabledAlpha = if (enabled) 1f else 0.42f

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .then(toggleModifier),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier.size(width = SwitchTrackWidth, height = SwitchTrackHeight)
        ) {
            val p = slideProgress.value
            val clampedP = p.coerceIn(0f, 1f)
            val press = pressProgress.value.coerceIn(0f, 1f)

            // Smooth parabolic bell curve peaking at 1f mid-flight, 0f at both rest ends
            val midFlight = (4f * clampedP * (1f - clampedP)).coerceIn(0f, 1f)

            val trackW = size.width
            val trackH = size.height
            val inset = SwitchThumbInset.toPx()
            val innerW = (trackW - inset * 2f).coerceAtLeast(0f)
            val baseThumbH = (trackH - inset * 2f).coerceAtLeast(0f)
            val baseThumbW = SwitchBaseThumbWidth.toPx().coerceAtMost(innerW)
            val maxTravel = (innerW - baseThumbW).coerceAtLeast(0f)

            // Elastic horizontal elongation + subtle volume-preserving vertical squash
            val stretchAmount = (midFlight * 0.44f + press * 0.24f) * maxTravel
            val currentThumbW = (baseThumbW + stretchAmount).coerceAtMost(innerW)
            val squashFactor = (1f - midFlight * 0.09f - press * 0.04f).coerceIn(0.84f, 1f)
            val currentThumbH = baseThumbH * squashFactor

            // Position thumb with gentle elastic rebound safely bounded inside the capsule
            val availableTravel = (innerW - currentThumbW).coerceAtLeast(0f)
            val rawLeft = inset + availableTravel * p
            val minBound = inset * 0.7f
            val maxBound = (trackW - currentThumbW - inset * 0.7f).coerceAtLeast(minBound)
            val thumbLeftLtr = rawLeft.coerceIn(minBound, maxBound)
            val thumbLeft = if (layoutDirection == LayoutDirection.Rtl) {
                trackW - thumbLeftLtr - currentThumbW
            } else {
                thumbLeftLtr
            }
            val thumbTop = (trackH - currentThumbH) * 0.5f

            val trackColor = lerp(resolvedUncheckedTrack, checkedTrackColor, clampedP)
                .copy(alpha = disabledAlpha)
            val thumbColor = lerp(resolvedUncheckedThumb, checkedThumbColor, clampedP)
                .copy(alpha = disabledAlpha)

            // Subtle silicone track micro-stretch during peak elastic travel
            val trackScaleX = 1f + midFlight * 0.025f
            val trackScaleY = 1f - midFlight * 0.02f

            scale(scaleX = trackScaleX, scaleY = trackScaleY) {
                val trackRadius = trackH * 0.5f
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset.Zero,
                    size = Size(trackW, trackH),
                    cornerRadius = CornerRadius(trackRadius, trackRadius)
                )

                val thumbRadius = currentThumbH * 0.5f
                drawRoundRect(
                    color = thumbColor,
                    topLeft = Offset(thumbLeft, thumbTop),
                    size = Size(currentThumbW, currentThumbH),
                    cornerRadius = CornerRadius(thumbRadius, thumbRadius)
                )
            }
        }
    }
}
