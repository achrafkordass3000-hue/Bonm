package com.example.ui.screens

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.network.StashDbApiService
import com.example.ui.components.ShimmerBrush
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.util.HomeSkeletonCatalogSlot

/**
 * Single screen-level synchronized shimmer driver shared across all Home skeleton rows.
 * Returns [State<Float>] so composables never read `.value` during composition; only
 * draw-phase modifiers ([homeShimmerBackground]) read the state, achieving 0 recompositions/sec.
 */
@Composable
fun rememberHomeSkeletonWavePhase(active: Boolean): State<Float> {
    if (!active) {
        return remember { mutableFloatStateOf(0f) }
    }
    val transition = rememberInfiniteTransition(label = "home_catalog_skeleton_wave")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1450, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "home_catalog_skeleton_wave_phase"
    )
}

/**
 * Draw-phase synchronized wave shimmer modifier. Updates shader local matrix inside [onDrawBehind]
 * with zero per-frame allocations and zero Compose recompositions.
 */
fun Modifier.homeShimmerBackground(
    phaseProvider: (() -> Float)?,
    staggerIndex: Int = 0,
    baseColor: Color,
    highlightColor: Color
): Modifier = drawWithCache {
    val span = 1260f
    val bandWidth = 420f
    val baseArgb = baseColor.toArgb()
    val highlightArgb = highlightColor.toArgb()
    val shader = LinearGradient(
        0f,
        0f,
        bandWidth,
        bandWidth * 0.45f,
        intArrayOf(baseArgb, highlightArgb, baseArgb),
        floatArrayOf(0f, 0.5f, 1f),
        Shader.TileMode.CLAMP
    )
    val matrix = Matrix()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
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

@Composable
internal fun rememberHomeShimmerColors(): Pair<Color, Color> {
    val palette = LocalVaultPalette.current
    val isLight = palette.name.equals("light", ignoreCase = true)
    return remember(palette.skeletonBg, palette.textPrimary, isLight) {
        val base = palette.skeletonBg.copy(alpha = if (isLight) 0.56f else 0.44f)
        val highlight = if (isLight) {
            Color.White.copy(alpha = 0.76f)
        } else {
            palette.textPrimary.copy(alpha = 0.11f)
        }
        base to highlight
    }
}

/**
 * Pixel-exact 34.dp header skeleton matching HomeCatalogCarouselSection's real title + circular arrow row.
 */
@Composable
fun HomeCatalogHeaderSkeleton(
    titleWidthFraction: Float,
    phaseProvider: () -> Float,
    staggerIndex: Int = 0,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val (baseColor, highlightColor) = rememberHomeShimmerColors()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(titleWidthFraction.coerceIn(0.28f, 0.66f))
                .height(18.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(palette.cardBg)
                .homeShimmerBackground(
                    phaseProvider = phaseProvider,
                    staggerIndex = staggerIndex,
                    baseColor = baseColor,
                    highlightColor = highlightColor
                )
        )
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(palette.cardBg)
                .homeShimmerBackground(
                    phaseProvider = phaseProvider,
                    staggerIndex = staggerIndex,
                    baseColor = baseColor,
                    highlightColor = highlightColor
                )
        )
    }
}

/**
 * Full cold-start Home catalog row skeleton rendered on Frame 0 from the persisted HomeSkeletonBlueprint,
 * honoring each row's exact JAV (545:366) vs Standard (16:9) aspect ratio, proportional header width,
 * and synchronized draw-phase wave shimmer.
 */
@Composable
fun HomeColdStartCatalogRowSkeleton(
    slot: HomeSkeletonCatalogSlot,
    rowIndex: Int,
    phaseProvider: () -> Float,
    cardWidth: Dp = 224.dp,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("home_cold_skeleton_row_${slot.catalogId}"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HomeCatalogHeaderSkeleton(
            titleWidthFraction = slot.titleWidthFraction,
            phaseProvider = phaseProvider,
            staggerIndex = rowIndex
        )
        LazyRow(
            userScrollEnabled = false,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(4, key = { "${slot.catalogId}_cold_card_$it" }) { cardIdx ->
                AdvancedCatalogLinkCardSkeleton(
                    modifier = Modifier.width(cardWidth),
                    isJavStash = slot.isJavRatio,
                    cardIndex = cardIdx,
                    phaseProvider = phaseProvider,
                    staggerIndex = rowIndex + cardIdx
                )
            }
        }
    }
}

/**
 * Catalog-aware card skeleton with pixel-locked geometry matching CompactCatalogLinkCard.
 */
@Composable
fun AdvancedCatalogLinkCardSkeleton(
    modifier: Modifier = Modifier,
    isJavStash: Boolean = false,
    cardIndex: Int = 0,
    shimmerBrush: Brush? = null,
    phaseProvider: (() -> Float)? = null,
    staggerIndex: Int = cardIndex
) {
    val palette = LocalVaultPalette.current
    val density = LocalDensity.current
    val (baseColor, highlightColor) = rememberHomeShimmerColors()
    val fallbackBrush = if (phaseProvider == null) {
        shimmerBrush ?: ShimmerBrush(targetValue = 900f)
    } else {
        null
    }
    val cardAspectRatio = if (isJavStash) {
        StashDbApiService.JAVSTASH_COVER_ASPECT_RATIO
    } else {
        16f / 9f
    }
    val cardShape = remember { RoundedCornerShape(10.dp) }
    val titleRowHeightDp = remember(density) {
        maxOf(19.dp, with(density) { 19.sp.toDp() })
    }
    val metaRowHeightDp = remember(density) {
        maxOf(16.dp, with(density) { 16.sp.toDp() })
    }

    val titleWidthFraction = remember(isJavStash, cardIndex) {
        if (isJavStash) {
            when (cardIndex % 4) {
                0 -> 0.44f
                1 -> 0.38f
                2 -> 0.48f
                else -> 0.41f
            }
        } else {
            when (cardIndex % 4) {
                0 -> 0.82f
                1 -> 0.72f
                2 -> 0.86f
                else -> 0.76f
            }
        }
    }
    val actorWidthDp = remember(cardIndex) {
        when (cardIndex % 4) {
            0 -> 88.dp
            1 -> 74.dp
            2 -> 94.dp
            else -> 80.dp
        }
    }

    val shimmerFillModifier: Modifier = if (phaseProvider != null) {
        Modifier.homeShimmerBackground(
            phaseProvider = phaseProvider,
            staggerIndex = staggerIndex,
            baseColor = baseColor,
            highlightColor = highlightColor
        )
    } else {
        Modifier.background(fallbackBrush!!)
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(cardAspectRatio)
                .clip(cardShape)
                .background(palette.cardBg)
                .then(shimmerFillModifier)
        )

        Spacer(modifier = Modifier.height(7.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(titleRowHeightDp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(titleWidthFraction)
                    .height(13.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.cardBg)
                    .then(shimmerFillModifier)
            )
        }

        Spacer(modifier = Modifier.height(3.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(metaRowHeightDp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(actorWidthDp)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.cardBg)
                    .then(shimmerFillModifier)
            )
            Box(
                modifier = Modifier
                    .width(50.dp)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.cardBg)
                    .then(shimmerFillModifier)
            )
        }
    }
}

/**
 * Calm offline/failure placeholder card preserving pixel-exact catalogue geometry,
 * with a concise status hint on the leading card and ripple tap-to-retry.
 */
@Composable
fun FailedCatalogPlaceholderCard(
    catalogTitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isJavStash: Boolean = false,
    cardIndex: Int = 0,
    errorMessage: String? = null
) {
    val palette = LocalVaultPalette.current
    val isLight = palette.name.equals("light", ignoreCase = true)
    val density = LocalDensity.current
    val cardAspectRatio = if (isJavStash) {
        StashDbApiService.JAVSTASH_COVER_ASPECT_RATIO
    } else {
        16f / 9f
    }
    val cardShape = remember { RoundedCornerShape(10.dp) }
    val titleRowHeightDp = remember(density) {
        maxOf(19.dp, with(density) { 19.sp.toDp() })
    }
    val metaRowHeightDp = remember(density) {
        maxOf(16.dp, with(density) { 16.sp.toDp() })
    }

    val titleWidthFraction = remember(isJavStash, cardIndex) {
        if (isJavStash) {
            when (cardIndex % 4) {
                0 -> 0.44f
                1 -> 0.38f
                2 -> 0.48f
                else -> 0.41f
            }
        } else {
            when (cardIndex % 4) {
                0 -> 0.82f
                1 -> 0.72f
                2 -> 0.86f
                else -> 0.76f
            }
        }
    }
    val actorWidthDp = remember(cardIndex) {
        when (cardIndex % 4) {
            0 -> 88.dp
            1 -> 74.dp
            2 -> 94.dp
            else -> 80.dp
        }
    }
    val staticFillColor = remember(palette.skeletonBg, isLight) {
        palette.skeletonBg.copy(alpha = if (isLight) 0.50f else 0.36f)
    }
    val iconTint = remember(palette.textSecondary, isLight) {
        palette.textSecondary.copy(alpha = if (isLight) 0.72f else 0.66f)
    }
    val hintLabel = remember(errorMessage) {
        val msg = errorMessage.orEmpty()
        when {
            msg.contains("api key", ignoreCase = true) || msg.contains("unauthorized", ignoreCase = true) ->
                "Check API key · Tap to retry"
            msg.isNotBlank() -> "Unavailable · Tap to retry"
            else -> "Tap to reload"
        }
    }

    Column(
        modifier = modifier
            .clip(cardShape)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(cardAspectRatio)
                .clip(cardShape)
                .background(palette.cardBg)
                .background(staticFillColor)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.NO_SIGNAL),
                    contentDescription = "Unavailable - tap to reload $catalogTitle",
                    tint = iconTint,
                    modifier = Modifier.size(28.dp)
                )
                if (cardIndex == 0) {
                    Text(
                        text = hintLabel,
                        color = iconTint,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(titleRowHeightDp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(titleWidthFraction)
                    .height(13.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.cardBg)
                    .background(staticFillColor)
            )
        }

        Spacer(modifier = Modifier.height(3.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(metaRowHeightDp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(actorWidthDp)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.cardBg)
                    .background(staticFillColor)
            )
            Box(
                modifier = Modifier
                    .width(50.dp)
                    .height(11.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.cardBg)
                    .background(staticFillColor)
            )
        }
    }
}
