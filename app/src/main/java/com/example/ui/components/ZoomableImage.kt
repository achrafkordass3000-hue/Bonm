package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * Gallery-grade ZoomableImage:
 * - Natural two-finger pinch-to-zoom centered around touch centroid (focal point).
 * - Elastic spring physics with rubber-band overscroll.
 * - Double-tap to zoom centered on the exact tapped coordinate.
 * - Seamless gesture handoff to HorizontalPager:
 *   - At 1x: Full native swiping to adjacent images.
 *   - When zoomed in: Free panning; swiping past the image boundary smoothly transitions to next/previous photo.
 */
@Composable
fun ZoomableImage(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    thumbnailModel: Any? = null,
    useSimpleWhiteSpinner: Boolean = false,
    resetKey: Any? = null,
    onZoomChanged: ((Boolean) -> Unit)? = null,
    onTap: (() -> Unit)? = null,
    onNavigateNext: (() -> Unit)? = null,
    onNavigatePrevious: (() -> Unit)? = null
) {
    val coroutineScope = rememberCoroutineScope()

    val scaleAnim = remember { Animatable(1f) }
    val offsetXAnim = remember { Animatable(0f) }
    val offsetYAnim = remember { Animatable(0f) }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    // Reset zoom and offsets automatically when resetKey changes (e.g. pager page changed or BackHandler reset)
    LaunchedEffect(resetKey) {
        if (scaleAnim.value > 1.05f) {
            launch {
                scaleAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = AppMotion.DefaultFloatSpec
                )
            }
            launch {
                offsetXAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = AppMotion.DefaultFloatSpec
                )
            }
            launch {
                offsetYAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = AppMotion.DefaultFloatSpec
                )
            }
        } else {
            scaleAnim.snapTo(1f)
            offsetXAnim.snapTo(0f)
            offsetYAnim.snapTo(0f)
        }
    }

    val isBetaTest = LocalBetaTestPrivacy.current
    val isZoomed by remember { derivedStateOf { scaleAnim.value > 1.05f } }
    LaunchedEffect(isZoomed) {
        onZoomChanged?.invoke(isZoomed)
    }

    val context = LocalContext.current
    val actualModel = remember(model) {
        if (model is String && model.contains("e1.cum.st")) {
            model.replace("e1.cum.st", "cdn.cum.st")
        } else {
            model
        }
    }

    var isImageLoaded by remember(actualModel) { mutableStateOf(false) }
    var isImageError by remember(actualModel) { mutableStateOf(false) }
    var hasRequestedHiRes by remember(actualModel) { mutableStateOf(false) }

    val wantsHiRes by remember { derivedStateOf { scaleAnim.value > 1.35f } }
    LaunchedEffect(wantsHiRes) {
        if (wantsHiRes && !hasRequestedHiRes) {
            hasRequestedHiRes = true
        }
    }

    val decodeDim = if (hasRequestedHiRes) 2048 else 1280
    val imageRequest = remember(actualModel, decodeDim, context) {
        if (actualModel is ImageRequest) {
            actualModel
        } else {
            ImageRequest.Builder(context)
                .data(actualModel)
                .size(decodeDim, decodeDim)
                .precision(Precision.INEXACT)
                .crossfade(if (hasRequestedHiRes) 0 else 220)
                .allowHardware(true)
                .build()
        }
    }

    val thumbRequest = remember(thumbnailModel, useSimpleWhiteSpinner, context) {
        when (thumbnailModel) {
            null -> null
            is ImageRequest -> thumbnailModel
            is String -> ImageRequest.Builder(context)
                .data(thumbnailModel)
                .size(if (useSimpleWhiteSpinner) 512 else 360, if (useSimpleWhiteSpinner) 512 else 480)
                .precision(Precision.INEXACT)
                .apply {
                    if (!useSimpleWhiteSpinner) {
                        memoryCacheKey("photoset_thumb_$thumbnailModel")
                    }
                }
                .diskCacheKey(thumbnailModel)
                .allowHardware(true)
                .crossfade(false)
                .build()
            else -> thumbnailModel
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { containerSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap?.invoke() },
                    onDoubleTap = { tapOffset ->
                        coroutineScope.launch {
                            if (scaleAnim.value > 1.05f) {
                                launch {
                                    scaleAnim.animateTo(
                                        targetValue = 1f,
                                        animationSpec = AppMotion.DefaultFloatSpec
                                    )
                                }
                                launch {
                                    offsetXAnim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = AppMotion.DefaultFloatSpec
                                    )
                                }
                                launch {
                                    offsetYAnim.animateTo(
                                        targetValue = 0f,
                                        animationSpec = AppMotion.DefaultFloatSpec
                                    )
                                }
                            } else {
                                val targetScale = 2.75f
                                if (containerSize.width > 0 && containerSize.height > 0) {
                                    val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                                    val focus = tapOffset - center

                                    val maxOffsetX = (containerSize.width * (targetScale - 1f) / 2f).coerceAtLeast(0f)
                                    val maxOffsetY = (containerSize.height * (targetScale - 1f) / 2f).coerceAtLeast(0f)

                                    val targetOffsetX = (-focus.x * (targetScale - 1f)).coerceIn(-maxOffsetX, maxOffsetX)
                                    val targetOffsetY = (-focus.y * (targetScale - 1f)).coerceIn(-maxOffsetY, maxOffsetY)

                                    launch {
                                        scaleAnim.animateTo(
                                            targetValue = targetScale,
                                            animationSpec = AppMotion.DefaultFloatSpec
                                        )
                                    }
                                    launch {
                                        offsetXAnim.animateTo(
                                            targetValue = targetOffsetX,
                                            animationSpec = AppMotion.DefaultFloatSpec
                                        )
                                    }
                                    launch {
                                        offsetYAnim.animateTo(
                                            targetValue = targetOffsetY,
                                            animationSpec = AppMotion.DefaultFloatSpec
                                        )
                                    }
                                } else {
                                    launch { scaleAnim.animateTo(targetScale, animationSpec = AppMotion.DefaultFloatSpec) }
                                }
                            }
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    coroutineScope.launch {
                        scaleAnim.stop()
                        offsetXAnim.stop()
                        offsetYAnim.stop()
                    }

                    var overscrollX = 0f

                    do {
                        val event = awaitPointerEvent()
                        val pressedPointers = event.changes.filter { it.pressed }
                        val pressedCount = pressedPointers.size

                        if (pressedCount >= 2) {
                            // Two-finger pinch with centroid focal-point calculation
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)

                            if (containerSize.width > 0 && containerSize.height > 0) {
                                val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                                val focus = centroid - center

                                val currentScale = scaleAnim.value
                                val newScale = (currentScale * zoom).coerceIn(0.75f, 6.0f)

                                val currentOffsetX = offsetXAnim.value
                                val currentOffsetY = offsetYAnim.value

                                val newOffsetX = currentOffsetX + (focus.x - currentOffsetX) * (1f - zoom) + pan.x
                                val newOffsetY = currentOffsetY + (focus.y - currentOffsetY) * (1f - zoom) + pan.y

                                coroutineScope.launch {
                                    scaleAnim.snapTo(newScale)
                                    offsetXAnim.snapTo(newOffsetX)
                                    offsetYAnim.snapTo(newOffsetY)
                                }
                            }

                            event.changes.forEach {
                                if (it.positionChanged()) it.consume()
                            }
                        } else if (pressedCount == 1 && scaleAnim.value > 1.05f) {
                            // Single-finger pan when zoomed in
                            val pan = event.calculatePan()
                            val currentScale = scaleAnim.value
                            val maxOffsetX = (containerSize.width * (currentScale - 1f) / 2f).coerceAtLeast(0f)
                            val maxOffsetY = (containerSize.height * (currentScale - 1f) / 2f).coerceAtLeast(0f)

                            val currentOffsetX = offsetXAnim.value
                            val currentOffsetY = offsetYAnim.value

                            val targetX = currentOffsetX + pan.x
                            val targetY = (currentOffsetY + pan.y).coerceIn(-maxOffsetY, maxOffsetY)

                            val finalX = when {
                                targetX > maxOffsetX -> {
                                    val over = targetX - maxOffsetX
                                    overscrollX = over
                                    maxOffsetX + over * 0.35f
                                }
                                targetX < -maxOffsetX -> {
                                    val over = targetX - (-maxOffsetX)
                                    overscrollX = over
                                    -maxOffsetX + over * 0.35f
                                }
                                else -> {
                                    overscrollX = 0f
                                    targetX
                                }
                            }

                            coroutineScope.launch {
                                offsetXAnim.snapTo(finalX)
                                offsetYAnim.snapTo(targetY)
                            }

                            event.changes.forEach {
                                if (it.positionChanged()) it.consume()
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    // Gesture released (fingers lifted)
                    val currentScale = scaleAnim.value
                    if (currentScale < 1.05f) {
                        // Settle smoothly back to 1x and center
                        coroutineScope.launch {
                            scaleAnim.animateTo(
                                targetValue = 1f,
                                animationSpec = AppMotion.DefaultFloatSpec
                            )
                        }
                        coroutineScope.launch {
                            offsetXAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = AppMotion.DefaultFloatSpec
                            )
                        }
                        coroutineScope.launch {
                            offsetYAnim.animateTo(
                                targetValue = 0f,
                                animationSpec = AppMotion.DefaultFloatSpec
                            )
                        }
                    } else {
                        val finalScale = currentScale.coerceIn(1f, 5f)
                        val maxOffsetX = (containerSize.width * (finalScale - 1f) / 2f).coerceAtLeast(0f)
                        val maxOffsetY = (containerSize.height * (finalScale - 1f) / 2f).coerceAtLeast(0f)

                        val overscrollThreshold = (containerSize.width * 0.16f).coerceAtLeast(70f)
                        if (overscrollX > overscrollThreshold) {
                            // Swiped right past leftmost boundary -> navigate to previous photo
                            coroutineScope.launch {
                                listOf(
                                    launch { scaleAnim.animateTo(1f, animationSpec = AppMotion.DefaultFloatSpec) },
                                    launch { offsetXAnim.animateTo(0f, animationSpec = AppMotion.DefaultFloatSpec) },
                                    launch { offsetYAnim.animateTo(0f, animationSpec = AppMotion.DefaultFloatSpec) }
                                ).joinAll()
                                onNavigatePrevious?.invoke()
                            }
                        } else if (overscrollX < -overscrollThreshold) {
                            // Swiped left past rightmost boundary -> navigate to next photo
                            coroutineScope.launch {
                                listOf(
                                    launch { scaleAnim.animateTo(1f, animationSpec = AppMotion.DefaultFloatSpec) },
                                    launch { offsetXAnim.animateTo(0f, animationSpec = AppMotion.DefaultFloatSpec) },
                                    launch { offsetYAnim.animateTo(0f, animationSpec = AppMotion.DefaultFloatSpec) }
                                ).joinAll()
                                onNavigateNext?.invoke()
                            }
                        } else {
                            val clampedX = offsetXAnim.value.coerceIn(-maxOffsetX, maxOffsetX)
                            val clampedY = offsetYAnim.value.coerceIn(-maxOffsetY, maxOffsetY)

                            coroutineScope.launch {
                                if (finalScale != currentScale) {
                                    scaleAnim.animateTo(
                                        targetValue = finalScale,
                                        animationSpec = AppMotion.DefaultFloatSpec
                                    )
                                }
                            }
                            coroutineScope.launch {
                                offsetXAnim.animateTo(
                                    targetValue = clampedX,
                                    animationSpec = AppMotion.DefaultFloatSpec
                                )
                            }
                            coroutineScope.launch {
                                offsetYAnim.animateTo(
                                    targetValue = clampedY,
                                    animationSpec = AppMotion.DefaultFloatSpec
                                )
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // Instant progressive thumbnail underlay or resilient fallback when temporary signed URL expires
        if (thumbRequest != null && ((!useSimpleWhiteSpinner && !isImageLoaded) || isImageError)) {
            AsyncImage(
                model = thumbRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scaleAnim.value
                        scaleY = scaleAnim.value
                        translationX = offsetXAnim.value
                        translationY = offsetYAnim.value
                    }
                    .privacyImageBlur(isBetaTest)
            )
        }

        if (!isImageError) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                onSuccess = {
                    isImageLoaded = true
                    isImageError = false
                },
                onError = {
                    isImageLoaded = true
                    isImageError = true
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scaleAnim.value
                        scaleY = scaleAnim.value
                        translationX = offsetXAnim.value
                        translationY = offsetYAnim.value
                    }
                    .privacyImageBlur(isBetaTest)
            )
        }

        if (!isImageLoaded && !isImageError) {
            CircularProgressIndicator(
                color = if (useSimpleWhiteSpinner) Color.White else LocalAccentColor.current,
                trackColor = if (useSimpleWhiteSpinner) Color.White.copy(alpha = 0.16f) else LocalAccentColor.current.copy(alpha = 0.16f),
                strokeWidth = 2.5.dp,
                strokeCap = StrokeCap.Round,
                modifier = Modifier
                    .size(34.dp)
                    .align(Alignment.Center)
            )
        }
    }
}
