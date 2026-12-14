package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.decode.DataSource
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size as CoilSize
import coil.transform.Transformation
import com.example.R
import com.example.data.local.entity.StudioLogoConfig
import com.example.data.local.entity.defaultStudioLogoConfigFor
import com.example.data.local.entity.normalizeStudioConfigKey
import com.example.data.util.SceneReleasePolicy
import com.example.network.PornhubScraper
import com.example.network.StashDbApiService
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.network.XhamsterCatalogScraper
import com.example.ui.components.AppMotion
import com.example.ui.components.CardSwipeMutedTrailerPreview
import com.example.ui.components.LocalCardEdgeEffectEnabled
import com.example.ui.components.cardEdgeEffect
import com.example.ui.components.formatDisplayDate
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberSceneCoverRevealState
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import com.example.util.PornhubCoverCache
import com.example.util.SexMexCoverCache
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val STUDIO_LOGO_BLEED_HEIGHT_FRACTION = 0.42f

/**
 * Compact version of LinkCard designed for horizontal catalog carousels and 2-column feeds:
 * 1. Top Cover (16:9 for StashDB/Web, 545:366 for JAVStash) with ShimmerBrush, smooth reveal,
 *    optional swipe trailer preview, optional studio logo badge, and long-press quick actions.
 * 2. Bottom 2-Row Metadata surface (Title + Performer / Release Date) with Material ripple feedback.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CompactCatalogLinkCard(
    scene: StashScene,
    onActorClick: (StashPerformer?) -> Unit,
    onStudioClick: () -> Unit,
    onCardClick: () -> Unit,
    onLongPressOverride: (() -> Unit)? = null,
    isMultiSelectMode: Boolean = false,
    isSelectedInMultiSelect: Boolean = false,
    enableSwipeTrailerPreview: Boolean = false,
    isSwipeTrailerActive: Boolean = false,
    onStartSwipeTrailer: (() -> Unit)? = null,
    onStopSwipeTrailer: (() -> Unit)? = null,
    quickActionCatalogId: String? = null,
    quickActionCatalogTitle: String? = null,
    onRequestRemoveCatalogue: ((String) -> Unit)? = null,
    onRequestSexMexCoverRefresh: ((StashScene) -> Unit)? = null,
    onRequestPornhubCoverRefresh: ((StashScene) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val haptic = LocalHapticFeedback.current
    val isBetaTest = LocalBetaTestPrivacy.current

    val isSexMexCard = remember(scene.id, scene.studioId, scene.studioName, scene.studioUrl) {
        SexMexCoverCache.isSexMexScene(scene)
    }
    val isPornhubCard = remember(scene.id, scene.studioId, scene.studioName, scene.studioUrl) {
        PornhubCoverCache.isPornhubScene(scene)
    }
    var localCoverFile by remember(scene.id, isSexMexCard, isPornhubCard) {
        mutableStateOf(
            when {
                isSexMexCard -> SexMexCoverCache.getCachedCoverFileInMemory(context, scene.id)
                isPornhubCard -> PornhubCoverCache.getCachedCoverFileInMemory(context, scene.id)
                else -> null
            }
        )
    }
    LaunchedEffect(scene.id, isSexMexCard, isPornhubCard) {
        if (localCoverFile == null && (isSexMexCard || isPornhubCard)) {
            localCoverFile = when {
                isSexMexCard -> SexMexCoverCache.resolveCachedCoverFile(context, scene.id)
                isPornhubCard -> PornhubCoverCache.resolveCachedCoverFile(context, scene.id)
                else -> null
            }
        }
    }
    val primaryCoverUrl = scene.coverUrl?.trim().orEmpty()
    val fallbackCoverUrl = scene.fallbackCoverUrl?.trim().orEmpty()
    var useFallbackCover by remember(scene.id, primaryCoverUrl, fallbackCoverUrl) {
        mutableStateOf(false)
    }
    var useLocalCache by remember(scene.id, primaryCoverUrl) {
        mutableStateOf((isSexMexCard || isPornhubCard) && primaryCoverUrl.isEmpty() && localCoverFile != null)
    }
    LaunchedEffect(localCoverFile, primaryCoverUrl, isSexMexCard, isPornhubCard) {
        if ((isSexMexCard || isPornhubCard) && primaryCoverUrl.isEmpty() && localCoverFile != null) {
            useLocalCache = true
        }
    }
    var triggeredRefreshForUrl by remember(scene.id, primaryCoverUrl) {
        mutableStateOf(false)
    }
    val coverUrl = if (useFallbackCover && fallbackCoverUrl.isNotEmpty()) {
        fallbackCoverUrl
    } else {
        primaryCoverUrl.ifEmpty { fallbackCoverUrl }
    }
    val effectiveCoverData: Any? = when {
        useLocalCache && localCoverFile != null -> localCoverFile
        coverUrl.isNotEmpty() -> coverUrl
        (isSexMexCard || isPornhubCard) && localCoverFile != null -> localCoverFile
        else -> null
    }
    val effectiveCoverKey = remember(effectiveCoverData, localCoverFile?.lastModified()) {
        when (effectiveCoverData) {
            is java.io.File -> "file:${effectiveCoverData.absolutePath}:${effectiveCoverData.lastModified()}"
            is String -> effectiveCoverData
            else -> ""
        }
    }
    var isImageLoaded by remember(effectiveCoverKey) { mutableStateOf(false) }
    var isImageError by remember(effectiveCoverKey) { mutableStateOf(false) }
    var wasMemoryCacheHit by remember(effectiveCoverKey) { mutableStateOf(false) }

    LaunchedEffect(scene.id, isSexMexCard, isPornhubCard, primaryCoverUrl) {
        if (primaryCoverUrl.isEmpty() && !triggeredRefreshForUrl) {
            if (isSexMexCard && onRequestSexMexCoverRefresh != null) {
                triggeredRefreshForUrl = true
                onRequestSexMexCoverRefresh(scene)
            } else if (isPornhubCard && onRequestPornhubCoverRefresh != null) {
                triggeredRefreshForUrl = true
                onRequestPornhubCoverRefresh(scene)
            }
        }
    }

    val performers = scene.femalePerformers
    val primaryActor = performers.firstOrNull()

    val displayDate = remember(scene.date) {
        val raw = scene.date?.trim().orEmpty()
        if (raw.isEmpty()) {
            ""
        } else {
            val millis = StashDbApiService.parseDateToMillis(raw)
            formatDisplayDate(millis).ifBlank { raw }
        }
    }
    val isUpcoming = remember(scene.date) {
        SceneReleasePolicy.isUpcomingScene(scene)
    }

    val coverReveal = rememberSceneCoverRevealState(
        isImageLoaded = isImageLoaded,
        isImageError = isImageError,
        wasMemoryCacheHit = wasMemoryCacheHit,
        label = "compact_link_card_reveal"
    )

    val edgeEffectEnabled = LocalCardEdgeEffectEnabled.current

    val cardAspectRatio = if (scene.isJavStash) {
        StashDbApiService.JAVSTASH_COVER_ASPECT_RATIO
    } else {
        16f / 9f
    }
    val cardShape = remember { RoundedCornerShape(10.dp) }

    val displayTitle = remember(scene.isJavStash, scene.code, scene.title, scene.rawTitle) {
        if (scene.isJavStash) {
            StashDbApiService.extractStrictJavCode(scene)
                ?: StashDbApiService.extractJavCode(scene.code, scene.title)?.takeIf { it.isNotBlank() }
                ?: scene.title
        } else {
            scene.title
        }
    }
    val firstActorName = primaryActor?.name?.trim().orEmpty()
    val actorText = firstActorName.ifEmpty { scene.studioName.orEmpty() }

    val landscapeLogoState = LocalLandscapeLogoState.current
    val rawStudioName = remember(scene.studioName, scene.parentStudioName, scene.studioId, scene.id) {
        scene.studioName?.trim().orEmpty()
            .ifEmpty { scene.parentStudioName?.trim().orEmpty() }
            .ifEmpty {
                if (scene.studioId.equals("sexmex", ignoreCase = true) || scene.id.contains("sexmex", ignoreCase = true)) {
                    "SexMex"
                } else {
                    ""
                }
            }
    }
    val studioKey = remember(rawStudioName) {
        normalizeStudioConfigKey(rawStudioName)
    }
    val parentKey = remember(scene.parentStudioName) {
        normalizeStudioConfigKey(scene.parentStudioName.orEmpty())
    }
    val isParentCustomized = remember(landscapeLogoState.configs, studioKey, parentKey) {
        !landscapeLogoState.configs.containsKey(studioKey) &&
            parentKey.isNotEmpty() &&
            landscapeLogoState.configs.containsKey(parentKey)
    }
    val logoConfig = remember(landscapeLogoState.configs, studioKey, parentKey) {
        landscapeLogoState.configs[studioKey]
            ?: landscapeLogoState.configs[parentKey]
            ?: defaultStudioLogoConfigFor(studioKey)
    }

    val immediateLogoUrl = remember(
        scene.studioLogo,
        scene.studioId,
        landscapeLogoState.studioLogosByName,
        studioKey,
        parentKey,
        rawStudioName,
        isParentCustomized
    ) {
        val isPornhubCard = rawStudioName.equals("PornHub", ignoreCase = true) ||
            scene.studioId.equals("pornhub", ignoreCase = true)
        val isXhamsterCard = rawStudioName.equals("xHamster", ignoreCase = true) ||
            scene.studioId.equals("xhamster", ignoreCase = true)
        val directFallbackLogo = when {
            isPornhubCard -> PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL
            isXhamsterCard -> XhamsterCatalogScraper.XHAMSTER_LOGO_URL
            else -> null
        }
        if (isParentCustomized) {
            landscapeLogoState.studioLogosByName[parentKey]
                ?: StashDbApiService.getCachedStudioLogo(scene.parentStudioName.orEmpty())
                ?: scene.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
                ?: landscapeLogoState.studioLogosByName[studioKey]
                ?: StashDbApiService.getCachedStudioLogo(rawStudioName)
                ?: directFallbackLogo
        } else {
            scene.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
                ?: landscapeLogoState.studioLogosByName[studioKey]
                ?: landscapeLogoState.studioLogosByName[parentKey]
                ?: StashDbApiService.getCachedStudioLogo(rawStudioName)
                ?: directFallbackLogo
        }
    }
    var fetchedStudioLogoUrl by remember(rawStudioName, immediateLogoUrl) {
        mutableStateOf<String?>(null)
    }

    val canOpenQuickActions = landscapeLogoState.onRequestSceneCardActions != null ||
        (rawStudioName.isNotBlank() && landscapeLogoState.onRequestEditStudioLandscapeLogo != null)
    val triggerStudioLogoLongPress: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val targetStudioName = if (isParentCustomized && !scene.parentStudioName.isNullOrBlank()) {
            scene.parentStudioName.trim()
        } else {
            rawStudioName
        }
        val logoForEdit = immediateLogoUrl
            ?: StashDbApiService.getCachedStudioLogo(targetStudioName)
            ?: fetchedStudioLogoUrl
        val actionsCallback = landscapeLogoState.onRequestSceneCardActions
        if (actionsCallback != null) {
            actionsCallback.invoke(
                SceneCardQuickActionRequest(
                    scene = scene,
                    studioId = scene.studioId,
                    studioName = rawStudioName,
                    logoStudioName = targetStudioName,
                    logoUrl = logoForEdit,
                    coverUrl = coverUrl.ifBlank { null },
                    isJavStash = scene.isJavStash,
                    cardAspectRatio = cardAspectRatio,
                    catalogId = quickActionCatalogId,
                    catalogTitle = quickActionCatalogTitle,
                    onRequestRemoveCatalogue = onRequestRemoveCatalogue
                )
            )
        } else if (targetStudioName.isNotBlank()) {
            landscapeLogoState.onRequestEditStudioLandscapeLogo?.invoke(
                targetStudioName,
                logoForEdit,
                coverUrl.ifBlank { null },
                scene.isJavStash,
                cardAspectRatio
            )
        }
    }

    val effectiveLongClick: (() -> Unit)? = when {
        isMultiSelectMode -> null
        onLongPressOverride != null -> {
            {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onLongPressOverride()
            }
        }
        canOpenQuickActions -> triggerStudioLogoLongPress
        else -> null
    }

    val invokePrimaryCardClick: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (!isMultiSelectMode && isSwipeTrailerActive) {
            onStopSwipeTrailer?.invoke()
        }
        onCardClick()
    }

    Column(
        modifier = modifier.testTag("catalog_link_card_${scene.id}")
    ) {
        // 1. Cover Box (16:9 for StashDB, 545:366 for JAVStash.org)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(cardAspectRatio)
                .clip(cardShape)
                .background(palette.cardBg)
                .then(
                    if (isMultiSelectMode && isSelectedInMultiSelect) {
                        Modifier.border(2.2.dp, accent, cardShape)
                    } else {
                        Modifier.cardEdgeEffect(enabled = edgeEffectEnabled, cornerRadiusDp = 10f)
                    }
                )
                .then(
                    if (enableSwipeTrailerPreview && !isMultiSelectMode) {
                        val currentIsSwipeTrailerActive by rememberUpdatedState(isSwipeTrailerActive)
                        val currentOnStartSwipeTrailer by rememberUpdatedState(onStartSwipeTrailer)
                        val currentOnStopSwipeTrailer by rememberUpdatedState(onStopSwipeTrailer)
                        Modifier.pointerInput(scene.id, enableSwipeTrailerPreview) {
                            val startThresholdPx = 28.dp.toPx()
                            val stopThresholdPx = -24.dp.toPx()
                            var totalDragX = 0f
                            var gestureTriggered = false
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    totalDragX = 0f
                                    gestureTriggered = false
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    totalDragX += dragAmount
                                    if (!gestureTriggered) {
                                        if (totalDragX >= startThresholdPx) {
                                            gestureTriggered = true
                                            change.consume()
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            currentOnStartSwipeTrailer?.invoke()
                                        } else if (currentIsSwipeTrailerActive && totalDragX <= stopThresholdPx) {
                                            gestureTriggered = true
                                            change.consume()
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            currentOnStopSwipeTrailer?.invoke()
                                        }
                                    } else {
                                        change.consume()
                                    }
                                }
                            )
                        }
                    } else {
                        Modifier
                    }
                )
                .combinedClickable(
                    onClick = invokePrimaryCardClick,
                    onLongClick = effectiveLongClick
                )
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (coverReveal.alpha < 0.99f && effectiveCoverData != null && !isImageError) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = (1f - coverReveal.alpha).coerceIn(0f, 1f) }
                            .background(palette.cardBg)
                            .sharedShimmerBackground(active = true)
                    )
                }

                if (effectiveCoverData != null && !isImageError) {
                    val targetWidthPx = remember(density) {
                        with(density) { 260.dp.roundToPx() }.coerceIn(520, 960)
                    }
                    val targetHeightPx = remember(targetWidthPx, scene.isJavStash) {
                        if (scene.isJavStash) {
                            (targetWidthPx / StashDbApiService.JAVSTASH_COVER_ASPECT_RATIO).roundToInt()
                        } else {
                            (targetWidthPx * 9f / 16f).roundToInt()
                        }
                    }
                    val coverImageRequest = remember(context, effectiveCoverKey, targetWidthPx, targetHeightPx) {
                        ImageRequest.Builder(context)
                            .data(effectiveCoverData)
                            .crossfade(false)
                            .size(targetWidthPx, targetHeightPx)
                            .precision(Precision.INEXACT)
                            .allowHardware(true)
                            .memoryCacheKey(effectiveCoverKey)
                            .diskCacheKey(effectiveCoverKey)
                            .build()
                    }
                    AsyncImage(
                        model = coverImageRequest,
                        contentDescription = scene.title,
                        contentScale = ContentScale.Crop,
                        onSuccess = { state ->
                            if (state.result.dataSource == DataSource.MEMORY_CACHE) {
                                wasMemoryCacheHit = true
                            }
                            isImageLoaded = true
                            isImageError = false
                            if (effectiveCoverData is String &&
                                localCoverFile == null &&
                                (isSexMexCard || isPornhubCard)
                            ) {
                                val appCtx = context.applicationContext
                                val alreadyInMem = when {
                                    isSexMexCard -> SexMexCoverCache.getCachedCoverFileInMemory(appCtx, scene.id)
                                    isPornhubCard -> PornhubCoverCache.getCachedCoverFileInMemory(appCtx, scene.id)
                                    else -> null
                                }
                                if (alreadyInMem == null) {
                                    val urlToCache = effectiveCoverData
                                    com.example.GoonyApplication.appScope.launch {
                                        if (isSexMexCard) {
                                            SexMexCoverCache.cacheCoverFromUrl(appCtx, scene.id, urlToCache)
                                        } else if (isPornhubCard) {
                                            PornhubCoverCache.cacheCoverFromUrl(appCtx, scene.id, urlToCache)
                                        }
                                    }
                                }
                            }
                        },
                        onError = {
                            if (!useFallbackCover &&
                                fallbackCoverUrl.isNotEmpty() &&
                                fallbackCoverUrl != coverUrl
                            ) {
                                useFallbackCover = true
                                isImageLoaded = false
                                isImageError = false
                            } else if ((isSexMexCard || isPornhubCard) && !useLocalCache && localCoverFile != null) {
                                useLocalCache = true
                                isImageLoaded = false
                                isImageError = false
                                if (!triggeredRefreshForUrl) {
                                    triggeredRefreshForUrl = true
                                    if (isSexMexCard) {
                                        onRequestSexMexCoverRefresh?.invoke(scene)
                                    } else if (isPornhubCard) {
                                        onRequestPornhubCoverRefresh?.invoke(scene)
                                    }
                                }
                            } else {
                                if ((isSexMexCard || isPornhubCard) && !triggeredRefreshForUrl) {
                                    triggeredRefreshForUrl = true
                                    if (isSexMexCard) {
                                        onRequestSexMexCoverRefresh?.invoke(scene)
                                    } else if (isPornhubCard) {
                                        onRequestPornhubCoverRefresh?.invoke(scene)
                                    }
                                }
                                isImageLoaded = true
                                isImageError = true
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = coverReveal.alpha
                                scaleX = coverReveal.scale
                                scaleY = coverReveal.scale
                                transformOrigin = TransformOrigin.Center
                            }
                            .privacyImageBlur(isBetaTest)
                    )
                    if (isBetaTest) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.28f))
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.IMAGE),
                            contentDescription = "No Cover Image",
                            tint = palette.textSecondary.copy(alpha = 0.35f),
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
            }

            // Swipe Left-to-Right Inline Muted Trailer Preview Layer
            if (isSwipeTrailerActive) {
                CardSwipeMutedTrailerPreview(
                    scene = scene,
                    onStopAndPurge = { onStopSwipeTrailer?.invoke() }
                )
            }

            // Studio Logo on Landscape Card (when enabled in Catalogues Management)
            if (landscapeLogoState.isEnabledForScene(scene.isJavStash) && logoConfig.enabled) {
                LaunchedEffect(rawStudioName, scene.studioId, immediateLogoUrl, isParentCustomized) {
                    val isDirectPlatformCard = rawStudioName.equals("PornHub", ignoreCase = true) ||
                        scene.studioId.equals("pornhub", ignoreCase = true) ||
                        rawStudioName.equals("xHamster", ignoreCase = true) ||
                        scene.studioId.equals("xhamster", ignoreCase = true)
                    if (!isDirectPlatformCard && immediateLogoUrl.isNullOrBlank() && rawStudioName.isNotBlank()) {
                        val lookupName = if (isParentCustomized && !scene.parentStudioName.isNullOrBlank()) {
                            scene.parentStudioName
                        } else {
                            rawStudioName
                        }
                        fetchedStudioLogoUrl = StashDbApiService.resolveStudioLogoFromStashDb(
                            studioName = lookupName,
                            apiKey = if (scene.isJavStash) landscapeLogoState.javstashApiKey else landscapeLogoState.stashDbApiKey,
                            isJavStash = scene.isJavStash
                        )
                    }
                }

                val effectiveLogoUrl = immediateLogoUrl ?: fetchedStudioLogoUrl
                val fallbackRes = if (effectiveLogoUrl.isNullOrBlank() && rawStudioName.equals("SexMex", ignoreCase = true)) {
                    R.drawable.ic_sexmex
                } else {
                    null
                }
                val coverReadyAlpha = if (effectiveCoverData == null || isImageError) 1f else coverReveal.alpha

                LandscapeCardStudioLogoBadge(
                    studioLogoUrl = effectiveLogoUrl,
                    fallbackDrawableRes = fallbackRes,
                    studioName = rawStudioName,
                    config = logoConfig,
                    alphaMultiplier = coverReadyAlpha,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (isMultiSelectMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (isSelectedInMultiSelect) accent.copy(alpha = 0.16f)
                            else Color.Black.copy(alpha = 0.12f)
                        )
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(
                            if (isSelectedInMultiSelect) accent else Color.Black.copy(alpha = 0.50f)
                        )
                        .border(
                            width = if (isSelectedInMultiSelect) 0.dp else 1.5.dp,
                            color = if (isSelectedInMultiSelect) Color.Transparent else Color.White.copy(alpha = 0.85f),
                            shape = CircleShape
                        )
                        .testTag("saved_card_select_badge_${scene.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelectedInMultiSelect) {
                        Icon(
                            imageVector = appIcon(AppIconRole.CHECK, isActive = true),
                            contentDescription = "Selected",
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(7.dp))

        // Line 1: Title
        Text(
            text = displayTitle,
            color = palette.textPrimary,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .combinedClickable(
                    onClick = invokePrimaryCardClick,
                    onLongClick = effectiveLongClick
                )
                .heightIn(min = 19.dp)
                .semantics { role = Role.Button }
        )

        Spacer(modifier = Modifier.height(3.dp))

        // Line 2: Actor & Date Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = actorText,
                color = palette.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(
                        enabled = primaryActor != null || !scene.studioName.isNullOrBlank(),
                        role = Role.Button
                    ) {
                        if (primaryActor != null) {
                            onActorClick(primaryActor)
                        } else {
                            onStudioClick()
                        }
                    }
            )

            if (displayDate.isNotBlank()) {
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = displayDate,
                    color = if (isUpcoming) accent else palette.textMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    fontWeight = if (isUpcoming) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun CompactCatalogLinkCardSkeleton(
    modifier: Modifier = Modifier,
    isJavStash: Boolean = false,
    shimmerBrush: Brush? = null,
    phaseProvider: (() -> Float)? = null,
    cardIndex: Int = 0
) {
    AdvancedCatalogLinkCardSkeleton(
        modifier = modifier,
        isJavStash = isJavStash,
        cardIndex = cardIndex,
        shimmerBrush = shimmerBrush,
        phaseProvider = phaseProvider
    )
}

/**
 * Bakes the blurred halo and contact drop-shadow onto the decoded studio logo bitmap
 * once per (logo, shadowIntensity) inside Coil's background worker pool, eliminating per-frame
 * Compose Offscreen compositing and multi-pass blur overhead during carousel flings (API 24+).
 */
private class StudioLogoShadowTransformation(
    shadowIntensity: Float
) : Transformation {
    private val intensity = shadowIntensity.coerceIn(0.01f, 1f)
    override val cacheKey: String = "studio_logo_shadow_${(intensity * 100f).toInt()}"

    override suspend fun transform(input: Bitmap, size: CoilSize): Bitmap {
        val srcW = input.width.coerceAtLeast(1)
        val srcH = input.height.coerceAtLeast(1)
        val bleedPx = (srcH * STUDIO_LOGO_BLEED_HEIGHT_FRACTION).toInt().coerceAtLeast(4)
        val outW = srcW + bleedPx * 2
        val outH = srcH + bleedPx * 2
        val outBitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBitmap)

        val scaleFactor = (srcH / 64f).coerceIn(0.35f, 2.5f)
        val blurRadius = (4.5f + 13f * intensity) * scaleFactor
        val spreadRadius = (1.4f + 3.6f * intensity) * scaleFactor
        val haloAlpha = ((0.42f * intensity).coerceIn(0.06f, 0.52f) * 255f).toInt()
        val contactAlpha = ((0.78f * intensity).coerceIn(0.08f, 0.90f) * 255f).toInt()

        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = PorterDuffColorFilter(
                android.graphics.Color.argb(haloAlpha, 0, 0, 0),
                PorterDuff.Mode.SRC_IN
            )
            maskFilter = BlurMaskFilter(blurRadius.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
        }
        val d = spreadRadius * 0.72f
        val fBleed = bleedPx.toFloat()
        canvas.drawBitmap(input, fBleed - d, fBleed - d, haloPaint)
        canvas.drawBitmap(input, fBleed + d, fBleed - d, haloPaint)
        canvas.drawBitmap(input, fBleed - d, fBleed + d, haloPaint)
        canvas.drawBitmap(input, fBleed + d, fBleed + d, haloPaint)

        val contactPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = PorterDuffColorFilter(
                android.graphics.Color.argb(contactAlpha, 0, 0, 0),
                PorterDuff.Mode.SRC_IN
            )
        }
        val dropY = (1.5f + 3.0f * intensity) * scaleFactor
        canvas.drawBitmap(input, fBleed, fBleed + dropY, contactPaint)

        val fgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(input, fBleed, fBleed, fgPaint)

        return outBitmap
    }
}

@Composable
fun LandscapeCardStudioLogoBadge(
    studioLogoUrl: String?,
    fallbackDrawableRes: Int? = null,
    studioName: String = "",
    config: StudioLogoConfig,
    alphaMultiplier: Float = 1f,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cleanUrl = studioLogoUrl?.trim().orEmpty()
    val clampedShadowIntensity = config.shadowIntensity.coerceIn(0f, 1f)
    val hasShadowHalo = clampedShadowIntensity > 0.01f
    val shadowStep = (clampedShadowIntensity * 100f).toInt()

    var loadPrimaryFailed by remember(cleanUrl) { mutableStateOf(false) }
    val activeModelData: Any? = when {
        cleanUrl.isNotEmpty() && !loadPrimaryFailed -> cleanUrl
        fallbackDrawableRes != null -> fallbackDrawableRes
        else -> null
    }
    val modelKey = when (activeModelData) {
        is String -> activeModelData
        is Int -> "res_$activeModelData"
        else -> ""
    }

    val logoRequest = remember(context, modelKey, hasShadowHalo, shadowStep) {
        if (activeModelData == null) {
            null
        } else {
            ImageRequest.Builder(context)
                .data(activeModelData)
                .crossfade(false)
                .size(320, 160)
                .precision(Precision.INEXACT)
                .allowHardware(!hasShadowHalo)
                .memoryCacheKey("studio_logo_${modelKey}_s$shadowStep")
                .diskCacheKey("studio_logo_$modelKey")
                .apply {
                    if (hasShadowHalo) {
                        transformations(StudioLogoShadowTransformation(clampedShadowIntensity))
                    }
                }
                .build()
        }
    }

    val asyncPainter = rememberAsyncImagePainter(
        model = logoRequest,
        onError = {
            if (cleanUrl.isNotEmpty() && !loadPrimaryFailed) {
                loadPrimaryFailed = true
            }
        }
    )

    val painterState = asyncPainter.state
    val isReadyToShow = activeModelData != null &&
        painterState is AsyncImagePainter.State.Success &&
        config.enabled

    // Track whether the logo was already ready in memory on initial composition so scrolling doesn't re-trigger entrance zoom
    val wasReadyInitially = remember(modelKey, shadowStep) { isReadyToShow }
    val revealProgress by animateFloatAsState(
        targetValue = if (isReadyToShow) 1f else 0f,
        animationSpec = if (wasReadyInitially) {
            snap()
        } else {
            AppMotion.DefaultFloatSpec
        },
        label = "studio_logo_reveal_progress"
    )

    val effectiveAlpha = (alphaMultiplier * revealProgress).coerceIn(0f, 1f)
    if (!isReadyToShow && effectiveAlpha <= 0.001f) return

    val clampedX = config.xPos.coerceIn(0f, 1f)
    val clampedY = config.yPos.coerceIn(0f, 1f)
    val clampedScale = config.scale.coerceIn(0.01f, 1.6f)
    val cornerTransformOrigin = remember(clampedX, clampedY) {
        TransformOrigin(clampedX, clampedY)
    }

    val intrinsic = (painterState as? AsyncImagePainter.State.Success)?.painter?.intrinsicSize
        ?: Size.Unspecified
    val effectiveAspectRatio = if (intrinsic != Size.Unspecified && intrinsic.width > 0f && intrinsic.height > 0f) {
        if (hasShadowHalo) {
            val unpaddedH = (intrinsic.height / (1f + 2f * STUDIO_LOGO_BLEED_HEIGHT_FRACTION)).coerceAtLeast(1f)
            val bleed = unpaddedH * STUDIO_LOGO_BLEED_HEIGHT_FRACTION
            val unpaddedW = (intrinsic.width - 2f * bleed).coerceAtLeast(1f)
            (unpaddedW / unpaddedH).coerceIn(0.4f, 10.0f)
        } else {
            (intrinsic.width / intrinsic.height).coerceIn(0.4f, 10.0f)
        }
    } else {
        2.5f
    }

    Box(
        modifier = modifier.clipToBounds()
    ) {
        Image(
            painter = asyncPainter,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .layout { measurable, constraints ->
                    val cardW = constraints.maxWidth.toFloat()
                    val cardH = constraints.maxHeight.toFloat()
                    val padH = cardW * 0.032f
                    val padV = cardH * 0.038f
                    val minInnerPx = 10.dp.toPx()
                    val innerW = (cardW - padH * 2f).coerceAtLeast(minInnerPx)
                    val innerH = (cardH - padV * 2f).coerceAtLeast(minInnerPx)

                    val maxAllowedW = innerW * 0.70f
                    val maxAllowedH = innerH * 0.55f
                    val minTargetPx = 2.dp.toPx()
                    val targetMaxW = (innerW * 0.32f * clampedScale).coerceIn(minTargetPx, maxAllowedW)
                    val targetMaxH = (innerH * 0.25f * clampedScale).coerceIn(minTargetPx, maxAllowedH)
                    val minFittedPx = 1.dp.toPx()

                    val fittedW: Float
                    val fittedH: Float
                    if (targetMaxW / effectiveAspectRatio <= targetMaxH) {
                        fittedW = targetMaxW
                        fittedH = (targetMaxW / effectiveAspectRatio).coerceAtLeast(minFittedPx)
                    } else {
                        fittedH = targetMaxH
                        fittedW = (targetMaxH * effectiveAspectRatio).coerceAtLeast(minFittedPx)
                    }

                    val wInt = fittedW.toInt().coerceAtLeast(1)
                    val hInt = fittedH.toInt().coerceAtLeast(1)
                    val bleedPx = if (hasShadowHalo) (hInt * STUDIO_LOGO_BLEED_HEIGHT_FRACTION).roundToInt() else 0
                    val totalW = (wInt + bleedPx * 2).coerceAtLeast(1)
                    val totalH = (hInt + bleedPx * 2).coerceAtLeast(1)
                    val placeable = measurable.measure(Constraints.fixed(totalW, totalH))
                    val x = (padH + (innerW - wInt) * clampedX).roundToInt() - bleedPx
                    val y = (padV + (innerH - hInt) * clampedY).roundToInt() - bleedPx
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.placeRelative(x, y)
                    }
                }
                .graphicsLayer {
                    val entranceScale = if (wasReadyInitially) 1f else (0.94f + (0.06f * revealProgress))
                    alpha = effectiveAlpha
                    scaleX = entranceScale
                    scaleY = entranceScale
                    transformOrigin = cornerTransformOrigin
                }
        )
    }
}
