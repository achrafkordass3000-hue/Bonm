package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.network.StashPerformer
import com.example.network.StashStudio
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur

import androidx.compose.ui.BiasAlignment
import com.example.data.local.entity.ActorEntity

val StudioLogoBgDark = Color(0xFF000000)
val StudioLogoBgLight = Color(0xFF000000)

/**
 * Circular Item for Actor displayed in the horizontal row (Circle on top, Name below)
 */
@Composable
fun HorizontalActorCircleItem(
    performer: StashPerformer,
    isSelected: Boolean,
    onClick: () -> Unit,
    actorEntity: ActorEntity? = null
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val savedActorIndex = LocalSavedActorIndex.current

    val effectiveActorEntity = remember(actorEntity, savedActorIndex, performer.id, performer.name) {
        actorEntity ?: savedActorIndex.find(id = performer.id, name = performer.name)
    }
    val framing = remember(effectiveActorEntity, performer.imageUrl) {
        com.example.data.util.ActorPhotoFraming.resolveFraming(
            savedActor = effectiveActorEntity,
            fallbackImageUrl = performer.imageUrl
        )
    }
    val effectiveImageUrl = framing.imageUrl

    val circleScale by animateFloatAsState(
        targetValue = if (isSelected) 1.08f else 1.0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "actor_circle_scale"
    )

    val isBetaTest = LocalBetaTestPrivacy.current

    val actorMediaVersion by com.example.util.ProfileImageOptimizer.actorMediaVersion.collectAsState()
    val actorDisplay = remember(
        effectiveImageUrl,
        framing.posX,
        framing.posY,
        framing.zoom,
        actorMediaVersion,
        context
    ) {
        if (effectiveImageUrl.isNotBlank()) {
            com.example.util.ProfileImageOptimizer.resolveActorDisplay(
                context = context,
                rawUrl = effectiveImageUrl,
                posX = framing.posX,
                posY = framing.posY,
                zoom = framing.zoom,
                sizePx = 200,
                crossfadeMs = 180
            )
        } else null
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag("stash_actor_${performer.id}")
    ) {
        Box(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .size(60.dp)
                .graphicsLayer {
                    scaleX = circleScale
                    scaleY = circleScale
                }
                .border(
                    BorderStroke(
                        if (isSelected) 2.5.dp else 1.2.dp,
                        if (isSelected) accent else palette.border.copy(alpha = 0.6f)
                    ),
                    CircleShape
                )
                .clip(CircleShape)
                .background(palette.cardBg),
            contentAlignment = Alignment.Center
        ) {
            if (actorDisplay != null) {
                AsyncImage(
                    model = actorDisplay.request,
                    contentDescription = effectiveActorEntity?.name?.takeIf { it.isNotBlank() } ?: performer.name,
                    contentScale = ContentScale.Crop,
                    alignment = BiasAlignment(actorDisplay.biasX, actorDisplay.biasY),
                    modifier = Modifier
                        .fillMaxSize()
                        .privacyImageBlur(isBetaTest)
                        .applyActorZoomAndPan(actorDisplay.zoom, actorDisplay.biasX, actorDisplay.biasY)
                )
                if (isBetaTest) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.75f))
                    )
                }
            } else {
                Icon(
                    imageVector = appIcon(AppIconRole.ACTOR),
                    contentDescription = null,
                    tint = palette.textMuted,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = performer.name,
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = if (isSelected) accent else palette.textPrimary,
            textAlign = TextAlign.Center,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 14.sp,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Exact 1:1 geometric skeleton counterpart to [HorizontalActorCircleItem]
 * (76.dp width, 60.dp circle with 4.dp vertical padding, 5.dp spacer, 28.dp 2-line name block).
 */
@Composable
fun HorizontalActorCircleSkeletonItem(
    shimmerBrush: androidx.compose.ui.graphics.Brush,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val nameLineHeightDp = remember(density) { with(density) { 14.sp.toDp() } }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.width(76.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .size(60.dp)
                .border(
                    BorderStroke(1.2.dp, palette.border.copy(alpha = 0.45f)),
                    CircleShape
                )
                .clip(CircleShape)
                .background(palette.cardBg)
                .background(shimmerBrush)
        )

        Spacer(modifier = Modifier.height(5.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(nameLineHeightDp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(56.dp)
                        .height(9.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.cardBg)
                        .background(shimmerBrush)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(nameLineHeightDp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(38.dp)
                        .height(9.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.cardBg)
                        .background(shimmerBrush)
                )
            }
        }
    }
}

/**
 * Circular Item for Studio displayed in the horizontal row (Circle on top, Name below)
 */
@Composable
fun HorizontalStudioCircleItem(
    studio: StashStudio,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current

    val circleScale by animateFloatAsState(
        targetValue = if (isSelected) 1.08f else 1.0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "studio_circle_scale"
    )

    val context = LocalContext.current
    val formattedLogoUrl = remember(studio.logoUrl) {
        studio.logoUrl?.trim()?.replace("http://", "https://")
    }

    val imageRequest = remember(formattedLogoUrl) {
        if (!formattedLogoUrl.isNullOrBlank()) {
            ImageRequest.Builder(context)
                .data(formattedLogoUrl)
                .memoryCacheKey(formattedLogoUrl)
                .diskCacheKey(formattedLogoUrl)
                .size(200, 200)
                .precision(Precision.INEXACT)
                .allowHardware(true)
                .crossfade(180)
                .build()
        } else null
    }

    val studioLogoBg = if (MaterialTheme.colorScheme.background.luminance() > 0.5f)
        StudioLogoBgLight else StudioLogoBgDark

    val isBetaTest = LocalBetaTestPrivacy.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(76.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag("stash_studio_${studio.id}")
    ) {
        Box(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .size(60.dp)
                .graphicsLayer {
                    scaleX = circleScale
                    scaleY = circleScale
                }
                .border(
                    BorderStroke(
                        if (isSelected) 2.5.dp else 1.2.dp,
                        if (isSelected) accent else palette.border.copy(alpha = 0.6f)
                    ),
                    CircleShape
                )
                .clip(CircleShape)
                .background(studioLogoBg),
            contentAlignment = Alignment.Center
        ) {
            if (imageRequest != null) {
                var isImageError by remember(formattedLogoUrl) { mutableStateOf(false) }
                if (!isImageError) {
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = studio.name,
                        contentScale = ContentScale.Fit,
                        onError = { isImageError = true },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp)
                            .privacyImageBlur(isBetaTest)
                    )
                    if (isBetaTest) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.75f))
                        )
                    }
                } else {
                    StudioFallbackEmblem(name = studio.name, accentColor = accent)
                }
            } else {
                StudioFallbackEmblem(name = studio.name, accentColor = accent)
            }
        }

        Spacer(modifier = Modifier.height(5.dp))

        Text(
            text = studio.name,
            fontSize = 11.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = if (isSelected) accent else palette.textPrimary,
            textAlign = TextAlign.Center,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 14.sp,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Fallback emblem for studios when logo URL is missing or fails to load.
 */
@Composable
fun StudioFallbackEmblem(name: String, accentColor: Color) {
    val studioLogoBg = if (MaterialTheme.colorScheme.background.luminance() > 0.5f)
        StudioLogoBgLight else StudioLogoBgDark

    val initials = name.trim().split(" ", "-", "_")
        .take(2)
        .mapNotNull { it.firstOrNull()?.uppercaseChar() }
        .joinToString("")
        .ifBlank { "S" }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(accentColor.copy(alpha = 0.35f), studioLogoBg)
                )
            )
    ) {
        Text(
            text = initials,
            fontSize = 15.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
            letterSpacing = 0.5.sp
        )
    }
}

