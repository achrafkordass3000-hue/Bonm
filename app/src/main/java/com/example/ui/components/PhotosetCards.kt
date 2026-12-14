package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur

val PhotosetCardShape: Shape = RoundedCornerShape(16.dp)

/**
 * Shared sweeping diagonal shimmer brush tuned for the active VaultPalette (Dark, AMOLED, Light).
 */
@Composable
fun rememberPhotosetShimmerBrush(): Brush {
    val sharedController = LocalSharedShimmerController.current
    if (sharedController != null) {
        return ShimmerBrush(targetValue = 900f)
    }
    val palette = LocalVaultPalette.current
    val isLight = isAppLightTheme()
    val transition = rememberInfiniteTransition(label = "photoset_shimmer_transition")
    val shimmerOffset by transition.animateFloat(
        initialValue = -350f,
        targetValue = 1150f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "photoset_shimmer_offset"
    )

    val baseColor = remember(palette.skeletonBg, palette.cardBg, isLight) {
        lerp(palette.cardBg, palette.skeletonBg, 0.85f)
    }
    val sheenColor = remember(baseColor, isLight) {
        if (isLight) {
            lerp(baseColor, Color.White, 0.62f)
        } else {
            lerp(baseColor, Color.White, 0.16f)
        }
    }

    return Brush.linearGradient(
        colors = listOf(baseColor, sheenColor, baseColor),
        start = Offset(shimmerOffset, shimmerOffset * 0.45f),
        end = Offset(shimmerOffset + 320f, shimmerOffset * 0.45f + 320f)
    )
}

/**
 * Reusable Skeleton Loading card surface with sweeping shimmer and faint gallery watermark.
 */
@Composable
fun PhotosetCardSkeletonLayer(
    shimmerBrush: Brush? = null,
    staggerIndex: Int = 0,
    modifier: Modifier = Modifier,
    showWatermark: Boolean = true
) {
    val palette = LocalVaultPalette.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (shimmerBrush != null) {
                    Modifier.background(shimmerBrush)
                } else {
                    Modifier.sharedShimmerBackground(active = true, staggerIndex = staggerIndex)
                }
            )
    ) {
        if (showWatermark) {
            Icon(
                imageVector = appIcon(AppIconRole.CAROUSEL),
                contentDescription = null,
                tint = palette.textMuted.copy(alpha = 0.22f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(26.dp)
            )
        }
    }
}

/**
 * Bounded thread-safe LRU cache of decoded photoset thumbnail aspect ratios.
 * Ensures recycled Masonry cards initialize immediately at their exact aspect ratio
 * without layout jumps, shimmer flashes, or cascading staggered-grid column shifts.
 */
object PhotosetAspectRatioCache {
    private const val MAX_ENTRIES = 600
    private val cache = object : LinkedHashMap<String, Float>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?): Boolean {
            return size > MAX_ENTRIES
        }
    }

    fun get(url: String): Float? = synchronized(cache) { cache[url] }

    fun put(url: String, ratio: Float) {
        if (!ratio.isFinite() || ratio <= 0f) return
        synchronized(cache) {
            cache[url] = ratio
        }
    }
}

/**
 * Borderless Gallery Card shared by PhotosetScreen Masonry Grid and
 * StashSceneDetailsScreen Photoset Preview Strip.
 * - Clean borderless rounded surface
 * - Visible diagonal sweeping skeleton shimmer until the thumbnail finishes loading
 * - Smooth fade/scale reveal (skipped cleanly when already memory-cached)
 */
@Composable
fun PhotosetEditorialCard(
    imageUrl: String,
    index: Int,
    contentDescription: String,
    isBetaTest: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    imageModifier: Modifier = Modifier.fillMaxSize(),
    isLoaded: Boolean,
    onImageSuccess: (AsyncImagePainter.State.Success) -> Unit,
    onImageError: () -> Unit,
    shimmerBrush: Brush? = null,
    instantReveal: Boolean = false,
    highQuality: Boolean = false,
    fallbackImageUrl: String? = null
) {
    val context = LocalContext.current
    val palette = LocalVaultPalette.current
    var useFallback by androidx.compose.runtime.remember(imageUrl, fallbackImageUrl) {
        androidx.compose.runtime.mutableStateOf(false)
    }
    val effectiveUrl = if (useFallback && !fallbackImageUrl.isNullOrBlank()) {
        fallbackImageUrl
    } else {
        imageUrl
    }

    var wasMemoryCacheHit by androidx.compose.runtime.remember(effectiveUrl, instantReveal) {
        androidx.compose.runtime.mutableStateOf(instantReveal)
    }

    val imageAlpha = rememberSceneCoverRevealAlpha(
        isImageLoaded = isLoaded,
        isImageError = false,
        wasMemoryCacheHit = instantReveal || wasMemoryCacheHit,
        label = "photoset_editorial_alpha"
    )

    val imageRequest = remember(effectiveUrl, highQuality, context) {
        val builder = ImageRequest.Builder(context)
            .data(effectiveUrl)
            .precision(coil.size.Precision.INEXACT)
            .allowHardware(true)
            .memoryCacheKey(if (highQuality && !useFallback) "photoset_hq_$effectiveUrl" else "photoset_thumb_$effectiveUrl")
            .diskCacheKey(effectiveUrl)
            .crossfade(false)
        if (highQuality && !useFallback) {
            builder.size(1080, 1440)
        } else {
            builder.size(360, 480)
        }
        builder.build()
    }

    Box(
        modifier = modifier
            .clip(PhotosetCardShape)
            .background(palette.cardBg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (imageAlpha < 0.99f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer { alpha = 1f - imageAlpha }
            ) {
                PhotosetCardSkeletonLayer(
                    shimmerBrush = shimmerBrush,
                    staggerIndex = index
                )
            }
        }

        AsyncImage(
            model = imageRequest,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                if (state.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                    wasMemoryCacheHit = true
                }
                onImageSuccess(state)
            },
            onError = {
                if (!useFallback &&
                    !fallbackImageUrl.isNullOrBlank() &&
                    !fallbackImageUrl.equals(imageUrl, ignoreCase = true)
                ) {
                    useFallback = true
                } else {
                    onImageError()
                }
            },
            modifier = imageModifier
                .graphicsLayer {
                    alpha = imageAlpha
                }
                .privacyImageBlur(isBetaTest)
        )
    }
}

/**
 * Borderless "View More Photos" trailing card for Scene Details Photoset strip.
 */
@Composable
fun PhotosetMoreGalleryCard(
    remainingCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val isLight = isAppLightTheme()

    val cardBrush = remember(palette.cardBg, palette.surface, accent, isLight) {
        Brush.verticalGradient(
            colors = listOf(
                lerp(palette.cardBg, accent, if (isLight) 0.08f else 0.12f),
                lerp(palette.surface, Color.Black, if (isLight) 0.03f else 0.35f)
            )
        )
    }

    Box(
        modifier = modifier
            .clip(PhotosetCardShape)
            .background(brush = cardBrush)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.CAROUSEL),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = "+$remainingCount",
                color = palette.textPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "Full Gallery",
                color = palette.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
