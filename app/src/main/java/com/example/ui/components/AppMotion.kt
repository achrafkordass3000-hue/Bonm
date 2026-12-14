package com.example.ui.components

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Centralized motion tokens and transition choreography constants for the entire app.
 *
 * Every screen transition, bottom sheet, settings sub-page, dropdown menu, dialog, overlay,
 * inline expansion, button/toggle state change, and list placement animation shares this
 * single symmetric [SmoothEaseOut] motion language (identical speed on enter and exit),
 * dynamically configurable in Settings -> Display between [MinDurationMs] and [MaxDurationMs]
 * (default [DefaultNormalDurationMs] = 500ms).
 */
object AppMotion {
    const val DefaultNormalDurationMs = 500
    const val MinDurationMs = 100
    const val MaxDurationMs = 700

    val SmoothEaseOut = CubicBezierEasing(0.20f, 0.90f, 0.28f, 1.0f)
    val FadeInEasing = SmoothEaseOut
    val FadeOutEasing = SmoothEaseOut

    private data class MotionSpecBundle(
        val durationMs: Int,
        val floatSpec: FiniteAnimationSpec<Float>,
        val dpSpec: FiniteAnimationSpec<Dp>,
        val colorSpec: FiniteAnimationSpec<Color>,
        val intOffsetSpec: FiniteAnimationSpec<IntOffset>,
        val intSizeSpec: FiniteAnimationSpec<IntSize>,
        val intSpec: FiniteAnimationSpec<Int>,
        val fadeIn: EnterTransition,
        val fadeOut: ExitTransition,
        val expandVertically: EnterTransition,
        val shrinkVertically: ExitTransition
    )

    private fun createBundle(durationMs: Int): MotionSpecBundle {
        val clamped = durationMs.coerceIn(MinDurationMs, MaxDurationMs)
        val floatSpec: FiniteAnimationSpec<Float> =
            tween(durationMillis = clamped, easing = SmoothEaseOut)
        val dpSpec: FiniteAnimationSpec<Dp> =
            tween(durationMillis = clamped, easing = SmoothEaseOut)
        val colorSpec: FiniteAnimationSpec<Color> =
            tween(durationMillis = clamped, easing = SmoothEaseOut)
        val intOffsetSpec: FiniteAnimationSpec<IntOffset> =
            tween(durationMillis = clamped, easing = SmoothEaseOut)
        val intSizeSpec: FiniteAnimationSpec<IntSize> =
            tween(durationMillis = clamped, easing = SmoothEaseOut)
        val intSpec: FiniteAnimationSpec<Int> =
            tween(durationMillis = clamped, easing = SmoothEaseOut)

        val fadeInTransition = fadeIn(animationSpec = floatSpec)
        val fadeOutTransition = fadeOut(animationSpec = floatSpec)

        return MotionSpecBundle(
            durationMs = clamped,
            floatSpec = floatSpec,
            dpSpec = dpSpec,
            colorSpec = colorSpec,
            intOffsetSpec = intOffsetSpec,
            intSizeSpec = intSizeSpec,
            intSpec = intSpec,
            fadeIn = fadeInTransition,
            fadeOut = fadeOutTransition,
            expandVertically = expandVertically(
                animationSpec = intSizeSpec,
                expandFrom = Alignment.Top,
                clip = true
            ) + fadeInTransition,
            shrinkVertically = shrinkVertically(
                animationSpec = intSizeSpec,
                shrinkTowards = Alignment.Top,
                clip = true
            ) + fadeOutTransition
        )
    }

    @Volatile
    private var activeBundle: MotionSpecBundle = createBundle(DefaultNormalDurationMs)

    fun clampDurationMs(durationMs: Int): Int =
        durationMs.coerceIn(MinDurationMs, MaxDurationMs)

    fun updateDurationMs(newDurationMs: Int) {
        val clamped = clampDurationMs(newDurationMs)
        if (activeBundle.durationMs != clamped) {
            activeBundle = createBundle(clamped)
        }
    }

    private fun currentBundle(): MotionSpecBundle = activeBundle

    // Master unified speed & deceleration curve
    val DefaultDurationMs: Int
        get() = currentBundle().durationMs

    // Pre-allocated typed specs for zero-churn recompositions across the entire UI
    val DefaultFloatSpec: FiniteAnimationSpec<Float>
        get() = currentBundle().floatSpec
    val DefaultDpSpec: FiniteAnimationSpec<Dp>
        get() = currentBundle().dpSpec
    val DefaultColorSpec: FiniteAnimationSpec<Color>
        get() = currentBundle().colorSpec
    val DefaultIntOffsetSpec: FiniteAnimationSpec<IntOffset>
        get() = currentBundle().intOffsetSpec
    val DefaultIntSizeSpec: FiniteAnimationSpec<IntSize>
        get() = currentBundle().intSizeSpec
    val DefaultIntSpec: FiniteAnimationSpec<Int>
        get() = currentBundle().intSpec

    // Standardized symmetric Enter/Exit building blocks
    val DefaultFadeIn: EnterTransition
        get() = currentBundle().fadeIn
    val DefaultFadeOut: ExitTransition
        get() = currentBundle().fadeOut

    val DefaultExpandVertically: EnterTransition
        get() = currentBundle().expandVertically

    val DefaultShrinkVertically: ExitTransition
        get() = currentBundle().shrinkVertically

    fun defaultScaleFadeIn(initialScale: Float = 0.94f): EnterTransition =
        scaleIn(initialScale = initialScale, animationSpec = DefaultFloatSpec) + DefaultFadeIn

    fun defaultScaleFadeOut(targetScale: Float = 0.94f): ExitTransition =
        scaleOut(targetScale = targetScale, animationSpec = DefaultFloatSpec) + DefaultFadeOut

    // Group A: Primary 5 Bottom Tabs (Prominent Directional Full-Width Horizontal Slide + Parallax)
    val TabSlideDurationMs: Int
        get() = DefaultDurationMs
    val TabFadeOutDurationMs: Int
        get() = DefaultDurationMs
    const val TabOutgoingParallaxRatio = 0.35f
    const val TabOutgoingScaleEnd = 0.975f
    const val TabIncomingAlphaStart = 0.15f

    // Group B & C: Secondary Detail, Profile, Feed & List Screens (Symmetric Enter & Back)
    val SecondarySlideForwardMs: Int
        get() = DefaultDurationMs
    val SecondarySlideBackMs: Int
        get() = DefaultDurationMs
    val SecondaryFadeInMs: Int
        get() = DefaultDurationMs
    val SecondaryFadeOutForwardMs: Int
        get() = DefaultDurationMs
    val SecondaryFadeOutBackMs: Int
        get() = DefaultDurationMs
    const val SecondaryParallaxRatio = 0.30f
    const val SecondaryParallaxScale = 0.975f

    // Group D1: Fullscreen Media Viewer (Photoset — Symmetric Zoom-Fade)
    val ViewerZoomFadeEnterMs: Int
        get() = DefaultDurationMs
    const val ViewerScaleStart = 0.94f

    // Group D2: Fullscreen Creation/Edit Form (AddEditLink — Symmetric Vertical Rise)
    const val FormRiseOffsetFraction = 0.10f

    // Unified Inline Header Search Bar (AppTophead single-row horizontal cross-slide)
    val HeaderSearchEnterMs: Int
        get() = DefaultDurationMs
    val HeaderSearchFadeInMs: Int
        get() = DefaultDurationMs
    val HeaderSearchExitMs: Int
        get() = DefaultDurationMs
    val HeaderSearchFadeOutMs: Int
        get() = DefaultDurationMs
    const val HeaderSearchSlideOffsetFraction = 0.12f
    const val HeaderSearchCounterSlideFraction = 0.08f
    // Focus & IME open right after the horizontal cross-slide settles to prevent frame drops
    val HeaderSearchFocusDelayMs: Long
        get() = (DefaultDurationMs + 10).toLong()
}

private val DefaultSettledState: State<Boolean> = object : State<Boolean> {
    override val value: Boolean = true
}

/**
 * Provides a stable [State]<Boolean> indicating whether the active screen transition has settled.
 *
 * Passing a [State] wrapper instead of a raw Boolean ensures child screens can read the reference
 * during composition with ZERO recompositions when a transition starts or completes, and await
 * settlement inside [LaunchedEffect] via [awaitScreenTransitionSettled].
 */
val LocalScreenTransitionSettledState = compositionLocalOf<State<Boolean>> { DefaultSettledState }

/**
 * Suspends until the current screen transition animation has finished (0ms if already settled).
 *
 * Call this at the top of heavy data-hydration, scraping, or disk-I/O [LaunchedEffect] blocks
 * so Frame 0..N of the slide animation stays locked at 60/120fps.
 */
suspend fun awaitScreenTransitionSettled(settledState: State<Boolean>) {
    if (settledState.value) return
    snapshotFlow { settledState.value }.first { it }
}

/**
 * Permanent staged-rendering rule for heavy hero media (e.g. high-res scene covers).
 *
 * Keeps the slot in a lightweight placeholder/shimmer state during the entire navigation
 * transition so Frame 0..N stay locked at 60/120fps without competing with bitmap decode/GPU upload,
 * then reveals once [LocalScreenTransitionSettledState] settles (+ 1 clean raster frame).
 *
 * Edge-case guarantees:
 * - Uses [rememberSaveable] keyed by [contentKey] so configuration changes / returning from dialogs
 *   never re-trigger the shimmer once revealed.
 * - Guards against any stalled transition signal with a bounded [withTimeoutOrNull] safety net.
 * - Cancels automatically if the user navigates back mid-transition.
 */
@Composable
fun rememberDeferredRevealAfterTransition(
    contentKey: Any?,
    extraSettleFrameDelayMs: Long = 16L,
    fallbackTimeoutMs: Long = 900L
): State<Boolean> {
    val settledState = LocalScreenTransitionSettledState.current
    val revealedState = rememberSaveable(contentKey) {
        mutableStateOf(settledState.value)
    }

    LaunchedEffect(contentKey, settledState) {
        if (!revealedState.value) {
            val wasAlreadySettled = settledState.value
            if (!wasAlreadySettled) {
                val maxWaitMs = (AppMotion.DefaultDurationMs + 350).toLong().coerceAtLeast(fallbackTimeoutMs)
                withTimeoutOrNull(maxWaitMs) {
                    awaitScreenTransitionSettled(settledState)
                }
                if (extraSettleFrameDelayMs > 0L) {
                    delay(extraSettleFrameDelayMs)
                }
            }
            revealedState.value = true
        }
    }

    return revealedState
}
