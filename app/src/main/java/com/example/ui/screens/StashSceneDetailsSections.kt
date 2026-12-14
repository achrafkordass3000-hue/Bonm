package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.entity.StudioEntity
import com.example.data.local.entity.StudioLogoConfig
import com.example.data.local.entity.normalizeStudioConfigKey
import com.example.data.local.entity.parseStudioLogoConfigs
import com.example.data.util.ActorLookupIndex
import com.example.data.util.ActorPhotoFraming
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.network.ViperPhotosetItem
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.PhotosetEditorialCard
import com.example.ui.components.PhotosetMoreGalleryCard
import com.example.ui.components.SceneCoverTrailerOverlay
import com.example.ui.components.StudioLogoBackgroundDialog
import com.example.ui.components.adaptiveSkeleton
import com.example.ui.components.applyActorZoomAndPan
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberResolvedStudioCircleBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.launch

internal data class SceneStudioBgEditTarget(
    val studioName: String,
    val logoUrl: String?,
    val isSexMex: Boolean
)

/**
 * Isolated Hero Cover + Trailer + Inline Player + Resolution Overlay section.
 * Collecting playback and video-resolution flows here ensures status ticks and playback transitions
 * do not recompose the rest of Scene Details.
 */
@Composable
internal fun SceneDetailsHeroSection(
    viewModel: MainViewModel,
    currentScene: StashScene,
    isPornhubScene: Boolean,
    isXhamsterScene: Boolean,
    isCatalogueNativeAvatarScene: Boolean,
    logoOnDetails: Boolean,
    javstashApiKey: String,
    enableVideoPlayerGestures: Boolean,
    lockInlinePlayerPortrait: Boolean,
    sharedResolvedPrimaryLogoUrl: String?,
    onPrimaryLogoResolved: (String?) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    val activeVideo by viewModel.activeVideo.collectAsStateWithLifecycle()
    val activeInlineVideo by viewModel.activeInlineVideo.collectAsStateWithLifecycle()
    val resolvingCardId by viewModel.resolvingCardId.collectAsStateWithLifecycle()
    val resolvingStatus by viewModel.resolvingVideoStatus.collectAsStateWithLifecycle()
    val videoResolutionError by viewModel.videoResolutionError.collectAsStateWithLifecycle()

    val detailsCardId = remember(currentScene.id) { "stash_scene_details_${currentScene.id}" }
    val inlinePlayback = if (activeInlineVideo?.cardId == detailsCardId) activeInlineVideo else null
    val isResolvingThisCard = resolvingCardId == detailsCardId
    val isAnyVideoActive = inlinePlayback != null ||
        activeVideo != null ||
        activeInlineVideo != null ||
        isResolvingThisCard ||
        resolvingStatus != null ||
        videoResolutionError != null

    var isTrailerActivated by remember(currentScene.id) { mutableStateOf(false) }
    var isTrailerShowing by remember(currentScene.id) { mutableStateOf(false) }

    LaunchedEffect(isAnyVideoActive) {
        if (isAnyVideoActive) {
            isTrailerActivated = false
            isTrailerShowing = false
        }
    }

    val targetHeroAspectRatio = if (currentScene.isJavStash && !isAnyVideoActive && !isTrailerShowing) {
        com.example.network.StashDbApiService.JAVSTASH_COVER_ASPECT_RATIO
    } else {
        16f / 9f
    }
    val heroAspectRatio by animateFloatAsState(
        targetValue = targetHeroAspectRatio,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "scene_details_hero_aspect_ratio"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(heroAspectRatio)
            .clipToBounds()
            .background(palette.cardBg)
            .pointerInput(currentScene.id, isAnyVideoActive, isTrailerActivated) {
                if (isAnyVideoActive || isTrailerActivated) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalDragX = 0f
                    var totalDragY = 0f
                    var isHorizontalGesture = false
                    var isVerticalGesture = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break

                        if (!change.pressed) {
                            break
                        }

                        val deltaX = change.position.x - change.previousPosition.x
                        val deltaY = change.position.y - change.previousPosition.y
                        totalDragX += deltaX
                        totalDragY += deltaY

                        if (!isHorizontalGesture && !isVerticalGesture) {
                            val absX = kotlin.math.abs(totalDragX)
                            val absY = kotlin.math.abs(totalDragY)
                            if (absX > 18f && absX > absY * 1.15f) {
                                isHorizontalGesture = true
                                change.consume()
                                if (!isTrailerActivated) {
                                    isTrailerActivated = true
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            } else if (absY > 20f && absY > absX) {
                                isVerticalGesture = true
                            }
                        } else if (isHorizontalGesture) {
                            change.consume()
                            if (!isTrailerActivated && kotlin.math.abs(totalDragX) > 18f) {
                                isTrailerActivated = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }
                    }
                }
            }
            .testTag("scene_details_cover_box")
    ) {
        SceneCoverTrailerOverlay(
            scene = currentScene,
            isActivated = isTrailerActivated && !isAnyVideoActive,
            isMainVideoActive = isAnyVideoActive,
            onActivateTrailer = {
                if (!isAnyVideoActive) {
                    isTrailerActivated = true
                }
            },
            onDeactivateTrailer = {
                isTrailerActivated = false
                isTrailerShowing = false
            },
            onTrailerShowingChanged = { showing ->
                isTrailerShowing = showing && !isAnyVideoActive
            }
        )

        if (!isAnyVideoActive) {
            val primaryHeroUrl = currentScene.coverUrl?.trim().orEmpty()
            val fallbackHeroUrl = currentScene.fallbackCoverUrl?.trim().orEmpty()
            var useHeroFallback by remember(currentScene.id, primaryHeroUrl, fallbackHeroUrl) {
                mutableStateOf(false)
            }
            val coverUrl = if (useHeroFallback && fallbackHeroUrl.isNotEmpty()) {
                fallbackHeroUrl
            } else {
                primaryHeroUrl.ifEmpty { fallbackHeroUrl }
            }

            val isHeroCoverReady by com.example.ui.components.rememberDeferredRevealAfterTransition(
                contentKey = currentScene.id
            )
            var isHeroImageLoaded by remember(currentScene.id, coverUrl) {
                mutableStateOf(false)
            }
            var isHeroImageFailed by remember(currentScene.id, coverUrl) {
                mutableStateOf(false)
            }

            val showHeroShimmer = !isTrailerShowing && (
                !isHeroCoverReady ||
                    (coverUrl.isNotEmpty() && !isHeroImageLoaded && !isHeroImageFailed)
                )

            if (showHeroShimmer) {
                SceneDetailsHeroCoverShimmer(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(0f)
                        .testTag("scene_details_cover_shimmer")
                )
            }

            if (isHeroCoverReady && coverUrl.isNotEmpty()) {
                val heroCoverRequest = remember(coverUrl, context, currentScene.isJavStash) {
                    ImageRequest.Builder(context)
                        .data(coverUrl)
                        .size(1280, if (currentScene.isJavStash) 860 else 720)
                        .precision(coil.size.Precision.INEXACT)
                        .allowHardware(true)
                        .memoryCacheKey("hero_$coverUrl")
                        .diskCacheKey(coverUrl)
                        .crossfade(220)
                        .build()
                }
                AsyncImage(
                    model = heroCoverRequest,
                    contentDescription = currentScene.title,
                    contentScale = ContentScale.Crop,
                    onSuccess = {
                        isHeroImageLoaded = true
                        isHeroImageFailed = false
                    },
                    onError = {
                        if (!useHeroFallback && fallbackHeroUrl.isNotEmpty() && fallbackHeroUrl != coverUrl) {
                            useHeroFallback = true
                        } else {
                            isHeroImageFailed = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(0f)
                        .privacyImageBlur(isBetaTest)
                )
            }

            val landscapeLogoState = LocalLandscapeLogoState.current
            if (isHeroCoverReady && logoOnDetails) {
                val rawStudioName = remember(
                    currentScene.studioName,
                    currentScene.parentStudioName,
                    currentScene.studioId,
                    currentScene.id
                ) {
                    currentScene.studioName?.trim().orEmpty()
                        .ifEmpty { currentScene.parentStudioName?.trim().orEmpty() }
                        .ifEmpty {
                            if (currentScene.studioId.equals("sexmex", ignoreCase = true) ||
                                currentScene.id.contains("sexmex", ignoreCase = true)
                            ) {
                                "SexMex"
                            } else {
                                ""
                            }
                        }
                }
                val studioKey = remember(rawStudioName) {
                    normalizeStudioConfigKey(rawStudioName)
                }
                val parentKey = remember(currentScene.parentStudioName) {
                    normalizeStudioConfigKey(currentScene.parentStudioName.orEmpty())
                }
                val isParentCustomized = remember(landscapeLogoState.configs, studioKey, parentKey) {
                    !landscapeLogoState.configs.containsKey(studioKey) &&
                        parentKey.isNotEmpty() &&
                        landscapeLogoState.configs.containsKey(parentKey)
                }
                val logoConfig = remember(landscapeLogoState.configs, studioKey, parentKey) {
                    landscapeLogoState.configs[studioKey]
                        ?: landscapeLogoState.configs[parentKey]
                        ?: com.example.data.local.entity.defaultStudioLogoConfigFor(studioKey)
                }

                if (logoConfig.enabled) {
                    val immediateLogoUrl = remember(
                        currentScene.studioLogo,
                        sharedResolvedPrimaryLogoUrl,
                        isPornhubScene,
                        isXhamsterScene,
                        landscapeLogoState.studioLogosByName,
                        studioKey,
                        parentKey,
                        rawStudioName,
                        isParentCustomized
                    ) {
                        val fallbackPlatformLogo = when {
                            isPornhubScene || rawStudioName.equals("PornHub", ignoreCase = true) ->
                                com.example.network.PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL
                            isXhamsterScene || rawStudioName.equals("xHamster", ignoreCase = true) ->
                                com.example.network.XhamsterCatalogScraper.XHAMSTER_LOGO_URL
                            else -> null
                        }
                        if (isParentCustomized) {
                            landscapeLogoState.studioLogosByName[parentKey]
                                ?: com.example.network.StashDbApiService.getCachedStudioLogo(currentScene.parentStudioName.orEmpty())
                                ?: currentScene.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
                                ?: sharedResolvedPrimaryLogoUrl?.trim()?.takeIf { it.isNotEmpty() }
                                ?: landscapeLogoState.studioLogosByName[studioKey]
                                ?: com.example.network.StashDbApiService.getCachedStudioLogo(rawStudioName)
                                ?: fallbackPlatformLogo
                        } else {
                            currentScene.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
                                ?: sharedResolvedPrimaryLogoUrl?.trim()?.takeIf { it.isNotEmpty() }
                                ?: landscapeLogoState.studioLogosByName[studioKey]
                                ?: landscapeLogoState.studioLogosByName[parentKey]
                                ?: com.example.network.StashDbApiService.getCachedStudioLogo(rawStudioName)
                                ?: fallbackPlatformLogo
                        }
                    }
                    var fetchedStudioLogoUrl by remember(rawStudioName, immediateLogoUrl) {
                        mutableStateOf<String?>(null)
                    }

                    LaunchedEffect(rawStudioName, isCatalogueNativeAvatarScene, immediateLogoUrl, isParentCustomized) {
                        if (!isCatalogueNativeAvatarScene &&
                            !rawStudioName.equals("PornHub", ignoreCase = true) &&
                            !rawStudioName.equals("xHamster", ignoreCase = true) &&
                            immediateLogoUrl.isNullOrBlank() &&
                            rawStudioName.isNotBlank()
                        ) {
                            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
                            val lookupName = if (isParentCustomized && !currentScene.parentStudioName.isNullOrBlank()) {
                                currentScene.parentStudioName!!
                            } else {
                                rawStudioName
                            }
                            val logoApiKey = if (currentScene.isJavStash) {
                                javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
                            } else {
                                landscapeLogoState.stashDbApiKey
                            }
                            val resolved = com.example.network.StashDbApiService.resolveStudioLogoFromStashDb(
                                studioName = lookupName,
                                apiKey = logoApiKey,
                                isJavStash = currentScene.isJavStash
                            )
                            fetchedStudioLogoUrl = resolved
                            if (!isParentCustomized && !resolved.isNullOrBlank()) {
                                onPrimaryLogoResolved(resolved)
                            }
                        }
                    }

                    val effectiveLogoUrl = immediateLogoUrl ?: fetchedStudioLogoUrl
                    val fallbackRes = if (effectiveLogoUrl.isNullOrBlank() && rawStudioName.equals("SexMex", ignoreCase = true)) {
                        R.drawable.ic_sexmex
                    } else {
                        null
                    }

                    LandscapeCardStudioLogoBadge(
                        studioLogoUrl = effectiveLogoUrl,
                        fallbackDrawableRes = fallbackRes,
                        studioName = rawStudioName,
                        config = logoConfig,
                        alphaMultiplier = 1f,
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(2f)
                    )
                }
            }

            if (!isTrailerShowing) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .zIndex(2f)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                        .align(Alignment.Center)
                        .clickable(
                            enabled = !isAnyVideoActive
                        ) {
                            isTrailerActivated = false
                            isTrailerShowing = false
                            viewModel.playHomeCatalogScene(currentScene, cardId = detailsCardId)
                        }
                        .testTag("scene_details_play_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.PLAY),
                        contentDescription = "Play Scene",
                        tint = Color.White,
                        modifier = Modifier
                            .size(26.dp)
                            .padding(start = 2.dp)
                    )
                }
            }
        }

        if (inlinePlayback != null) {
            com.example.ui.components.InlineCardPlayer(
                title = inlinePlayback.title,
                qualities = inlinePlayback.qualities,
                subtitles = inlinePlayback.subtitles,
                defaultHeaders = inlinePlayback.headers,
                initialPositionMs = inlinePlayback.initialPositionMs,
                exoPlayer = viewModel.sharedPlayerManager.getPlayer(),
                enableGestures = enableVideoPlayerGestures,
                lockInlinePortrait = lockInlinePlayerPortrait,
                onClose = { viewModel.closeInlineVideo(detailsCardId) },
                onFullscreen = { posMs ->
                    viewModel.openFullscreenFromInline(detailsCardId, posMs, startInLandscape = true)
                },
                onFullscreenWithMode = { posMs, landscape ->
                    viewModel.openFullscreenFromInline(detailsCardId, posMs, startInLandscape = landscape)
                },
                onEnterPip = { posMs ->
                    viewModel.enterPipFromInline(detailsCardId, posMs)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(20f)
            )
        }

        if (isResolvingThisCard && resolvingStatus != null) {
            com.example.ui.components.InlineResolutionOverlay(
                statusText = resolvingStatus.orEmpty(),
                onStopClick = { viewModel.cancelVideoResolution() },
                modifier = Modifier.zIndex(20f),
                stopButtonTestTag = "scene_details_stop_extraction_button"
            )
        } else if (isResolvingThisCard && videoResolutionError != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(20f)
                    .background(palette.surface)
                    .clickable(enabled = false) {},
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(20.dp)
                ) {
                    Text(
                        text = videoResolutionError.orEmpty(),
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        lineHeight = 16.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    Button(
                        onClick = { viewModel.dismissVideoError() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text("OK", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SceneDetailsDescriptionSection(
    rawDetails: String?,
    isPornhubScene: Boolean,
    translateDescriptions: Boolean,
    descriptionTargetLang: String
) {
    val context = LocalContext.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current

    val storyDetails = remember(rawDetails, isPornhubScene) {
        val rawStoryDetails = rawDetails?.trim().orEmpty()
        if (
            isPornhubScene ||
            rawStoryDetails.isBlank() ||
            rawStoryDetails.equals("null", ignoreCase = true) ||
            rawStoryDetails.equals("undefined", ignoreCase = true) ||
            rawStoryDetails.equals("none", ignoreCase = true) ||
            rawStoryDetails.equals("n/a", ignoreCase = true) ||
            rawStoryDetails.equals("no description available", ignoreCase = true) ||
            rawStoryDetails.equals("no description available.", ignoreCase = true) ||
            rawStoryDetails.equals("sexmex official scene", ignoreCase = true)
        ) {
            ""
        } else {
            rawStoryDetails
        }
    }

    if (isPornhubScene) {
        Spacer(modifier = Modifier.height(22.dp))
        Text(
            text = "Discription",
            color = palette.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Description is not available",
            color = palette.textMuted,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.testTag("scene_details_description_unavailable")
        )
    } else if (storyDetails.isNotEmpty()) {
        val translationScope = rememberCoroutineScope()
        var translatedStory by remember(storyDetails, descriptionTargetLang) {
            mutableStateOf<String?>(null)
        }
        var isShowingTranslatedStory by remember(storyDetails, descriptionTargetLang) {
            mutableStateOf(false)
        }
        var isTranslatingStory by remember(storyDetails, descriptionTargetLang) {
            mutableStateOf(false)
        }
        var isStoryExpanded by remember(storyDetails) { mutableStateOf(false) }

        val activeStoryText = if (isShowingTranslatedStory && !translatedStory.isNullOrBlank()) {
            translatedStory!!
        } else {
            storyDetails
        }

        Spacer(modifier = Modifier.height(22.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Discription",
                color = palette.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )

            if (translateDescriptions) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !isTranslatingStory) {
                            if (isShowingTranslatedStory) {
                                isShowingTranslatedStory = false
                            } else if (!translatedStory.isNullOrBlank()) {
                                isShowingTranslatedStory = true
                            } else {
                                isTranslatingStory = true
                                translationScope.launch {
                                    val result = com.example.network.GoogleTranslateService.translateOnline(
                                        text = storyDetails,
                                        targetLang = descriptionTargetLang
                                    )
                                    isTranslatingStory = false
                                    result.onSuccess { translated ->
                                        translatedStory = translated
                                        isShowingTranslatedStory = true
                                    }.onFailure {
                                        Toast.makeText(
                                            context,
                                            "Translation failed",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                        }
                        .testTag("scene_details_translate_description_button"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isTranslatingStory) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = palette.textPrimary,
                            strokeWidth = 1.8.dp
                        )
                    } else {
                        Icon(
                            imageVector = appIcon(
                                AppIconRole.TRANSLATE,
                                isActive = isShowingTranslatedStory
                            ),
                            contentDescription = if (isShowingTranslatedStory) {
                                "Show Original Description"
                            } else {
                                "Translate Description"
                            },
                            tint = if (isShowingTranslatedStory) palette.textPrimary else palette.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(10.dp))

        val isRtlStory = remember(activeStoryText, descriptionTargetLang, isShowingTranslatedStory) {
            val baseLang = descriptionTargetLang.trim().lowercase()
                .substringBefore('-').substringBefore('_')
            val rtlLangs = setOf("ar", "he", "iw", "fa", "ur", "ps", "sd", "ug", "yi", "ku", "ckb", "dv")
            (isShowingTranslatedStory && baseLang in rtlLangs) || activeStoryText.any { ch ->
                val dir = Character.getDirectionality(ch)
                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                    dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC ||
                    dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING ||
                    dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE
            }
        }
        val storyLayoutDirection = if (isRtlStory) LayoutDirection.Rtl else LayoutDirection.Ltr
        val storyTextStyle = remember(palette.textSecondary, isRtlStory) {
            androidx.compose.ui.text.TextStyle(
                color = palette.textSecondary,
                fontSize = 14.sp,
                lineHeight = 22.sp,
                textDirection = if (isRtlStory) TextDirection.Rtl else TextDirection.Ltr,
                textAlign = TextAlign.Start
            )
        }
        val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
        val density = androidx.compose.ui.platform.LocalDensity.current

        CompositionLocalProvider(LocalLayoutDirection provides storyLayoutDirection) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val maxWidthPx = constraints.maxWidth
                val collapsedLayout = remember(activeStoryText, maxWidthPx, storyTextStyle, storyLayoutDirection) {
                    textMeasurer.measure(
                        text = androidx.compose.ui.text.AnnotatedString(activeStoryText),
                        style = storyTextStyle,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = true,
                        maxLines = 3,
                        layoutDirection = storyLayoutDirection,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxWidthPx)
                    )
                }
                val fullLayout = remember(activeStoryText, maxWidthPx, storyTextStyle, storyLayoutDirection) {
                    textMeasurer.measure(
                        text = androidx.compose.ui.text.AnnotatedString(activeStoryText),
                        style = storyTextStyle,
                        overflow = TextOverflow.Clip,
                        softWrap = true,
                        maxLines = Int.MAX_VALUE,
                        layoutDirection = storyLayoutDirection,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxWidthPx)
                    )
                }
                val collapsedHeightPx = collapsedLayout.size.height
                val expandedHeightPx = fullLayout.size.height.coerceAtLeast(collapsedHeightPx)
                val canToggleStory = fullLayout.lineCount > 3 || collapsedLayout.hasVisualOverflow

                val animatedStoryHeightPx by animateIntAsState(
                    targetValue = if (isStoryExpanded) expandedHeightPx else collapsedHeightPx,
                    animationSpec = AppMotion.DefaultIntSpec,
                    label = "scene_story_height_px"
                )
                val isAnimatingOrExpanded = isStoryExpanded || animatedStoryHeightPx > collapsedHeightPx + 2

                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (canToggleStory) {
                                    Modifier
                                        .height(with(density) { animatedStoryHeightPx.toDp() })
                                        .clipToBounds()
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Text(
                            text = activeStoryText,
                            style = storyTextStyle,
                            maxLines = if (!canToggleStory || isAnimatingOrExpanded) Int.MAX_VALUE else 3,
                            overflow = if (!canToggleStory || isAnimatingOrExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("scene_details_story_text")
                        )
                    }

                    if (canToggleStory || isStoryExpanded) {
                        Spacer(modifier = Modifier.height(6.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = if (isStoryExpanded) "Show Less" else "Show More...",
                                color = accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { isStoryExpanded = !isStoryExpanded }
                                    .padding(vertical = 4.dp)
                                    .testTag("scene_details_story_toggle")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SceneDetailsPhotosetSection(
    currentScene: StashScene,
    photosetItems: List<ViperPhotosetItem>,
    isPornhubScene: Boolean,
    highQualityJavPhotoset: Boolean,
    isBetaTest: Boolean,
    onOpenFullGallery: () -> Unit,
    onOpenPhotoIndex: (Int) -> Unit
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current

    AnimatedVisibility(
        visible = !isPornhubScene && photosetItems.isNotEmpty(),
        enter = AppMotion.DefaultExpandVertically,
        exit = AppMotion.DefaultShrinkVertically
    ) {
        val previewThumbnails = remember(photosetItems) {
            photosetItems.take(12)
        }
        val isSceneJav = remember(currentScene) {
            currentScene.isJavStash || com.example.network.StashDbApiService.isJavScene(currentScene)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(
                    animationSpec = AppMotion.DefaultIntSizeSpec
                )
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("scene_details_photoset_header"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Photoset",
                        color = palette.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${photosetItems.size}",
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = "View All",
                    color = accent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onOpenFullGallery)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .testTag("scene_details_photoset_view_all")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("scene_details_photoset_row"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp)
            ) {
                itemsIndexed(
                    items = previewThumbnails,
                    key = { idx, item -> "${idx}_${item.originalUrl.ifBlank { item.thumbnailUrl }}" }
                ) { idx, item ->
                    val isJavPhotosetItem = isSceneJav ||
                        item.originalUrl.contains("pics.dmm.co.jp", ignoreCase = true) ||
                        item.thumbnailUrl.contains("pics.dmm.co.jp", ignoreCase = true)
                    val useDirectOriginal = highQualityJavPhotoset && isJavPhotosetItem
                    val fallbackThumbUrl = remember(item.thumbnailUrl, item.originalUrl) {
                        com.example.network.Vipercrape.getThumbnailUrl(item.thumbnailUrl.ifBlank { item.originalUrl })
                    }
                    val displayUrl = remember(item.originalUrl, item.thumbnailUrl, useDirectOriginal) {
                        if (useDirectOriginal) {
                            com.example.network.Vipercrape.getOriginalUrl(item.originalUrl.ifBlank { item.thumbnailUrl })
                        } else {
                            fallbackThumbUrl
                        }
                    }
                    var isThumbLoaded by remember(displayUrl) { mutableStateOf(false) }

                    PhotosetEditorialCard(
                        imageUrl = displayUrl,
                        index = idx,
                        contentDescription = "Photoset Thumbnail",
                        isBetaTest = isBetaTest,
                        isLoaded = isThumbLoaded,
                        highQuality = useDirectOriginal,
                        fallbackImageUrl = if (useDirectOriginal) fallbackThumbUrl else null,
                        onImageSuccess = { state ->
                            val drawable = state.result.drawable
                            val w = drawable.intrinsicWidth
                            val h = drawable.intrinsicHeight
                            if (w > 0 && h > 0) {
                                com.example.ui.components.PhotosetAspectRatioCache.put(
                                    displayUrl,
                                    (w.toFloat() / h.toFloat()).coerceIn(0.45f, 2.2f)
                                )
                            }
                            isThumbLoaded = true
                        },
                        onImageError = { isThumbLoaded = true },
                        onClick = { onOpenPhotoIndex(idx) },
                        modifier = Modifier
                            .width(124.dp)
                            .height(168.dp)
                            .testTag("scene_details_photoset_thumb")
                    )
                }

                if (photosetItems.size > previewThumbnails.size) {
                    item(key = "photoset_more_card") {
                        val remainingCount = photosetItems.size - previewThumbnails.size
                        PhotosetMoreGalleryCard(
                            remainingCount = remainingCount,
                            onClick = onOpenFullGallery,
                            modifier = Modifier
                                .width(124.dp)
                                .height(168.dp)
                                .testTag("scene_details_photoset_more")
                        )
                    }
                }
            }
        }
    }
}

/**
 * Isolated Performers section collecting `allActors` locally and building a single ActorLookupIndex
 * for the entire row instead of rebuilding it for every performer card.
 */
@Composable
internal fun SceneDetailsPerformersSection(
    viewModel: MainViewModel,
    currentScene: StashScene,
    allPerformers: List<StashPerformer>,
    isCatalogueNativeAvatarScene: Boolean,
    isCurrentSceneSexMex: Boolean,
    isStashDbOrJavStashScene: Boolean,
    isBetaTest: Boolean,
    javstashApiKey: String,
    stashDbApiKey: String,
    onRequestUnfollowPerformer: (StashPerformer) -> Unit,
    onSelectSexMexPerformer: (StashPerformer, String, String) -> Unit
) {
    if (allPerformers.isEmpty()) return

    val context = LocalContext.current
    val palette = LocalVaultPalette.current
    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    val allActors by viewModel.allActors.collectAsStateWithLifecycle()
    val actorLookupIndex = remember(allActors) { ActorLookupIndex(allActors) }

    Spacer(modifier = Modifier.height(24.dp))
    Text(
        text = "Performers",
        color = palette.textPrimary,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold
    )
    Spacer(modifier = Modifier.height(14.dp))

    val pinnedRemoteFramings = remember(currentScene.id) { HashSet<String>() }
    val loadedAvatarFramings = remember(currentScene.id) { HashSet<String>() }

    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scene_details_performers_row"),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(horizontal = 2.dp)
    ) {
        items(allPerformers, key = { it.id }) { perf ->
            val cleanedName = remember(perf.name) {
                cleanPerformerName(perf.name)
            }
            val savedActorMatch = remember(perf.id, perf.name, cleanedName, actorLookupIndex) {
                actorLookupIndex.find(
                    id = perf.id,
                    name = cleanedName.ifBlank { perf.name }
                )
            }
            val matchingActor = if (isCatalogueNativeAvatarScene) null else savedActorMatch
            val isPerformerSavedInFavorites = savedActorMatch != null
            val savedCustomAvatar = matchingActor?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            var resolvedStashAvatar by remember(perf.id, perf.name, perf.imageUrl, isCatalogueNativeAvatarScene) {
                if (isCatalogueNativeAvatarScene) {
                    val nativeInitial = viewModel.peekCatalogueNativePerformerAvatar(currentScene, perf).orEmpty()
                    mutableStateOf(nativeInitial)
                } else {
                    val raw = perf.imageUrl?.trim().orEmpty()
                    mutableStateOf(if (raw.contains("sexmex", ignoreCase = true)) "" else raw)
                }
            }
            LaunchedEffect(perf.id, perf.name, resolvedStashAvatar, savedCustomAvatar, isCatalogueNativeAvatarScene) {
                if (isCatalogueNativeAvatarScene) {
                    if (resolvedStashAvatar.isEmpty()) {
                        com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
                        val fetchedNative = viewModel.resolveCatalogueNativePerformerAvatar(currentScene, perf)
                        if (!fetchedNative.isNullOrBlank()) {
                            resolvedStashAvatar = fetchedNative
                        }
                    }
                    return@LaunchedEffect
                }
                if (savedCustomAvatar == null && resolvedStashAvatar.isEmpty() && cleanedName.isNotBlank()) {
                    com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
                    val isPerfJav = currentScene.isJavStash || perf.isJavStash
                    val key = if (isPerfJav) {
                        javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
                    } else {
                        stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                    }
                    val fetched = com.example.network.StashDbApiService.resolvePerformerAvatarFromStashDb(
                        performerName = cleanedName,
                        apiKey = key,
                        isJavStash = isPerfJav
                    )
                    if (!fetched.isNullOrBlank()) {
                        resolvedStashAvatar = fetched
                    }
                }
            }
            val framing = remember(matchingActor, resolvedStashAvatar) {
                ActorPhotoFraming.resolveFraming(
                    savedActor = matchingActor,
                    fallbackImageUrl = resolvedStashAvatar
                )
            }
            val avatarUrl = framing.imageUrl
            val framingKey = remember(perf.id, avatarUrl, framing.posX, framing.posY, framing.zoom) {
                "${perf.id}|$avatarUrl|${framing.posX}|${framing.posY}|${framing.zoom}"
            }
            var isImageLoaded by remember(framingKey) {
                mutableStateOf(loadedAvatarFramings.contains(framingKey))
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(84.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        if (isCurrentSceneSexMex) {
                            val displayPerfName = savedActorMatch?.name?.trim()?.takeIf { it.isNotEmpty() }
                                ?: cleanedName.ifBlank { perf.name }
                            onSelectSexMexPerformer(
                                perf.copy(
                                    name = displayPerfName,
                                    imageUrl = avatarUrl.ifBlank { perf.imageUrl }
                                ),
                                displayPerfName,
                                avatarUrl
                            )
                        } else {
                            viewModel.openHomeCatalogActor(currentScene, perf)
                        }
                    }
                    .testTag("scene_performer_${perf.id}")
                    .padding(vertical = 4.dp)
            ) {
                Box(
                    modifier = Modifier.size(76.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(palette.cardBg)
                            .border(1.5.dp, palette.border.copy(alpha = 0.5f), CircleShape)
                            .adaptiveSkeleton(
                                shape = CircleShape,
                                enabled = !isImageLoaded && avatarUrl.isNotEmpty()
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (avatarUrl.isNotEmpty()) {
                            val shouldPinRemote = remember(framingKey) {
                                pinnedRemoteFramings.contains(framingKey)
                            }
                            val actorDisplay = remember(
                                framingKey,
                                shouldPinRemote,
                                context
                            ) {
                                com.example.util.ProfileImageOptimizer.resolveActorDisplay(
                                    context = context,
                                    rawUrl = avatarUrl,
                                    posX = framing.posX,
                                    posY = framing.posY,
                                    zoom = framing.zoom,
                                    sizePx = 220,
                                    crossfadeMs = if (isImageLoaded) 0 else 180,
                                    memoryKeySuffix = "scene_details",
                                    useLocalCache = !shouldPinRemote
                                )
                            }
                            LaunchedEffect(framingKey, actorDisplay.isCroppedLocalCache) {
                                if (!actorDisplay.isCroppedLocalCache) {
                                    pinnedRemoteFramings.add(framingKey)
                                }
                            }
                            AsyncImage(
                                model = actorDisplay.request,
                                contentDescription = savedActorMatch?.name?.takeIf { it.isNotBlank() } ?: cleanedName,
                                contentScale = ContentScale.Crop,
                                alignment = BiasAlignment(actorDisplay.biasX, actorDisplay.biasY),
                                onSuccess = {
                                    loadedAvatarFramings.add(framingKey)
                                    isImageLoaded = true
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .privacyImageBlur(isBetaTest)
                                    .applyActorZoomAndPan(
                                        actorDisplay.zoom,
                                        actorDisplay.biasX,
                                        actorDisplay.biasY
                                    )
                            )
                        } else {
                            Icon(
                                imageVector = appIcon(AppIconRole.ACTOR),
                                contentDescription = cleanedName,
                                tint = palette.textSecondary.copy(alpha = 0.5f),
                                modifier = Modifier.size(36.dp)
                            )
                        }
                    }

                    if (isStashDbOrJavStashScene) {
                        FollowStatusBadge(
                            isSaved = isPerformerSavedInFavorites,
                            onClick = {
                                if (isPerformerSavedInFavorites) {
                                    onRequestUnfollowPerformer(perf)
                                } else {
                                    val performerToSave = if (perf.imageUrl.isNullOrBlank() && avatarUrl.isNotBlank()) {
                                        perf.copy(imageUrl = avatarUrl)
                                    } else {
                                        perf
                                    }
                                    viewModel.toggleSaveActor(performerToSave)
                                }
                            },
                            testTag = if (isPerformerSavedInFavorites) {
                                "scene_performer_favorite_badge_${perf.id}"
                            } else {
                                "scene_performer_add_badge_${perf.id}"
                            },
                            favoriteContentDescription = "Favorite Performer",
                            followContentDescription = "Follow Performer",
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = 6.dp, y = 6.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = cleanedName,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 16.sp,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

/**
 * Isolated Studio & Parent Studio section collecting `allStudios` locally so saved-studio changes
 * and background color edits only recompose the studio section.
 */
@Composable
internal fun SceneDetailsStudioSectionContainer(
    viewModel: MainViewModel,
    currentScene: StashScene,
    studioLogoConfigs: Map<String, StudioLogoConfig>,
    isBetaTest: Boolean,
    isStashDbOrJavStashScene: Boolean,
    stashDbApiKey: String,
    javstashApiKey: String,
    sharedResolvedPrimaryLogoUrl: String?,
    onPrimaryLogoResolved: (String?) -> Unit,
    onRequestUnfollowStudio: (String) -> Unit
) {
    val primaryStudioName = remember(currentScene.studioName, currentScene.studioId, currentScene.id) {
        currentScene.studioName?.trim().orEmpty().ifEmpty {
            if (currentScene.studioId.equals("sexmex", ignoreCase = true) ||
                currentScene.id.contains("sexmex", ignoreCase = true)
            ) {
                "SexMex"
            } else {
                ""
            }
        }
    }
    if (primaryStudioName.isEmpty() && currentScene.parentStudioName.isNullOrBlank()) return

    val allStudios by viewModel.allStudios.collectAsStateWithLifecycle()
    val studioManualBgMap = remember(studioLogoConfigs, allStudios) {
        buildMap {
            for (studio in allStudios) {
                val hex = studio.logoBgColor?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                put(normalizeStudioConfigKey(studio.name), hex)
            }
            for ((normKey, cfg) in studioLogoConfigs) {
                val hex = cfg.circleBgColorHex?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                put(normKey, hex)
            }
        }
    }
    val savedStudioNamesLower = remember(allStudios) {
        allStudios.mapTo(HashSet(allStudios.size * 2)) { it.name.trim().lowercase() }
    }
    val savedStudioIds = remember(allStudios) {
        allStudios.mapNotNullTo(HashSet(allStudios.size * 2)) { it.stashDbId?.takeIf { id -> id.isNotBlank() } }
    }
    var bgEditTarget by remember { mutableStateOf<SceneStudioBgEditTarget?>(null) }

    Spacer(modifier = Modifier.height(24.dp))
    val studioApiKey = if (currentScene.isJavStash) {
        javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
    } else {
        stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
    }

    SceneStudioHierarchySection(
        scene = currentScene,
        primaryStudioName = primaryStudioName.ifEmpty {
            currentScene.parentStudioName?.trim().orEmpty()
        },
        apiKey = studioApiKey,
        isBetaTest = isBetaTest,
        savedStudioNamesLower = savedStudioNamesLower,
        savedStudioIds = savedStudioIds,
        isStashDbOrJavStashScene = isStashDbOrJavStashScene,
        studioManualBgMap = studioManualBgMap,
        sharedResolvedPrimaryLogoUrl = sharedResolvedPrimaryLogoUrl,
        onPrimaryLogoResolved = onPrimaryLogoResolved,
        onOpenPrimaryStudio = {
            viewModel.openHomeCatalogStudio(currentScene)
        },
        onOpenParentStudio = { parentId, parentName ->
            viewModel.navigateTo(
                ScreenState.HomeStudio(
                    studioId = parentId,
                    studioName = parentName,
                    isJavStash = currentScene.isJavStash
                )
            )
        },
        onLongPressStudioLogo = { targetStudioName, targetLogoUrl, isSexMexLogo ->
            bgEditTarget = SceneStudioBgEditTarget(
                studioName = targetStudioName,
                logoUrl = targetLogoUrl,
                isSexMex = isSexMexLogo
            )
        },
        onToggleSaveStudio = { id, name, logo, isJav ->
            viewModel.toggleSaveStudio(id, name, logo, isJav)
        },
        onUnfollowStudio = onRequestUnfollowStudio
    )

    bgEditTarget?.let { target ->
        StudioLogoBackgroundDialog(
            studioName = target.studioName,
            logoUrl = target.logoUrl,
            fallbackDrawableRes = if (target.logoUrl.isNullOrBlank() && target.isSexMex) {
                R.drawable.ic_sexmex
            } else {
                null
            },
            initialManualHex = studioManualBgMap[normalizeStudioConfigKey(target.studioName)],
            onDismiss = { bgEditTarget = null },
            onSave = { selectedHex ->
                viewModel.setStudioCircleBgColor(target.studioName, selectedHex)
            }
        )
    }
}

@Composable
private fun SceneStudioHierarchySection(
    scene: StashScene,
    primaryStudioName: String,
    apiKey: String,
    isBetaTest: Boolean,
    savedStudioNamesLower: Set<String>,
    savedStudioIds: Set<String>,
    isStashDbOrJavStashScene: Boolean,
    studioManualBgMap: Map<String, String>,
    sharedResolvedPrimaryLogoUrl: String?,
    onPrimaryLogoResolved: (String?) -> Unit,
    onOpenPrimaryStudio: () -> Unit,
    onOpenParentStudio: (parentId: String?, parentName: String) -> Unit,
    onLongPressStudioLogo: (studioName: String, logoUrl: String?, isSexMex: Boolean) -> Unit,
    onToggleSaveStudio: (studioId: String?, studioName: String, studioLogo: String?, isJavStash: Boolean) -> Unit,
    onUnfollowStudio: (studioName: String) -> Unit
) {
    val palette = LocalVaultPalette.current

    var resolvedParentName by remember(scene.id, scene.parentStudioName) {
        mutableStateOf(scene.parentStudioName?.trim().orEmpty())
    }
    var resolvedParentId by remember(scene.id, scene.parentStudioId) {
        mutableStateOf(scene.parentStudioId?.trim())
    }
    val isPornhubScene = remember(scene.id, scene.studioId, primaryStudioName) {
        com.example.network.StudioTrailerExtractor.isPornhubScene(scene) ||
            primaryStudioName.equals("PornHub", ignoreCase = true)
    }
    var primaryLogoUrl by remember(scene.id, primaryStudioName, scene.studioLogo, isPornhubScene) {
        mutableStateOf(
            scene.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
                ?: sharedResolvedPrimaryLogoUrl?.trim()?.takeIf { it.isNotEmpty() }
                ?: com.example.network.StashDbApiService.getCachedStudioLogo(primaryStudioName)
                ?: if (isPornhubScene) com.example.network.PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL else null
        )
    }
    LaunchedEffect(sharedResolvedPrimaryLogoUrl) {
        if (primaryLogoUrl.isNullOrBlank() && !sharedResolvedPrimaryLogoUrl.isNullOrBlank()) {
            primaryLogoUrl = sharedResolvedPrimaryLogoUrl
        }
    }
    var parentLogoUrl by remember(scene.id, resolvedParentName) {
        mutableStateOf(
            if (resolvedParentName.isNotEmpty()) {
                com.example.network.StashDbApiService.getCachedStudioLogo(resolvedParentName)
            } else null
        )
    }

    val studioSectionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(scene.id, primaryStudioName, scene.studioId, isPornhubScene) {
        if (isPornhubScene) {
            if (primaryLogoUrl.isNullOrBlank()) {
                primaryLogoUrl = com.example.network.PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL
            }
            return@LaunchedEffect
        }
        com.example.ui.components.awaitScreenTransitionSettled(studioSectionSettledState)
        if (primaryLogoUrl.isNullOrBlank() &&
            primaryStudioName.isNotBlank() &&
            !primaryStudioName.equals("SexMex", ignoreCase = true)
        ) {
            val resolved = com.example.network.StashDbApiService.resolveStudioLogoFromStashDb(
                studioName = primaryStudioName,
                apiKey = apiKey,
                isJavStash = scene.isJavStash
            )
            primaryLogoUrl = resolved
            if (!resolved.isNullOrBlank()) {
                onPrimaryLogoResolved(resolved)
            }
        }
        if (resolvedParentName.isBlank() &&
            !scene.studioId.isNullOrBlank() &&
            !scene.studioId.equals("sexmex", ignoreCase = true)
        ) {
            val studioDetails = com.example.network.StashDbApiService.findStudio(
                id = scene.studioId,
                apiKey = apiKey,
                isJavStash = scene.isJavStash
            )
            if (studioDetails != null) {
                if (primaryLogoUrl.isNullOrBlank() && !studioDetails.logoUrl.isNullOrBlank()) {
                    primaryLogoUrl = studioDetails.logoUrl
                    onPrimaryLogoResolved(studioDetails.logoUrl)
                }
                if (!studioDetails.parentName.isNullOrBlank()) {
                    resolvedParentName = studioDetails.parentName.trim()
                }
            }
        }
        if (resolvedParentName.isNotBlank() && parentLogoUrl.isNullOrBlank()) {
            parentLogoUrl = com.example.network.StashDbApiService.resolveStudioLogoFromStashDb(
                studioName = resolvedParentName,
                apiKey = apiKey,
                isJavStash = scene.isJavStash
            )
        }
    }

    val hasParentStudio = resolvedParentName.isNotEmpty() &&
        !resolvedParentName.equals(primaryStudioName, ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("scene_details_studio_section")
    ) {
        Text(
            text = "Studio",
            color = palette.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val isPrimarySexMex = primaryStudioName.equals("SexMex", ignoreCase = true)
            val isPrimarySaved = remember(primaryStudioName, scene.studioId, savedStudioNamesLower, savedStudioIds) {
                primaryStudioName.trim().lowercase() in savedStudioNamesLower ||
                    (!scene.studioId.isNullOrBlank() && scene.studioId in savedStudioIds)
            }
            SceneStudioItem(
                label = "Studio",
                labelColor = palette.textSecondary,
                studioName = primaryStudioName,
                logoUrl = primaryLogoUrl,
                manualBgColorHex = studioManualBgMap[normalizeStudioConfigKey(primaryStudioName)],
                isSexMex = isPrimarySexMex,
                isBetaTest = isBetaTest,
                isStashDbOrJavStashScene = isStashDbOrJavStashScene,
                isStudioSaved = isPrimarySaved,
                onClick = onOpenPrimaryStudio,
                onLogoLongClick = {
                    onLongPressStudioLogo(primaryStudioName, primaryLogoUrl, isPrimarySexMex)
                },
                onToggleSave = {
                    onToggleSaveStudio(scene.studioId, primaryStudioName, primaryLogoUrl, scene.isJavStash)
                },
                onUnfollow = {
                    onUnfollowStudio(primaryStudioName)
                },
                testTag = "scene_details_primary_studio_card",
                modifier = if (hasParentStudio) Modifier.weight(1f) else Modifier.wrapContentWidth()
            )

            if (hasParentStudio) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(44.dp)
                        .background(palette.border.copy(alpha = 0.42f))
                )

                val isParentSexMex = resolvedParentName.equals("SexMex", ignoreCase = true)
                val isParentSaved = remember(resolvedParentName, resolvedParentId, scene.studioId, savedStudioNamesLower, savedStudioIds) {
                    resolvedParentName.trim().lowercase() in savedStudioNamesLower ||
                        (!resolvedParentId.isNullOrBlank() && resolvedParentId in savedStudioIds) ||
                        (!scene.studioId.isNullOrBlank() && scene.studioId in savedStudioIds)
                }
                SceneStudioItem(
                    label = "Part Of",
                    labelColor = palette.textSecondary,
                    studioName = resolvedParentName,
                    logoUrl = parentLogoUrl,
                    manualBgColorHex = studioManualBgMap[normalizeStudioConfigKey(resolvedParentName)],
                    isSexMex = isParentSexMex,
                    isBetaTest = isBetaTest,
                    isStashDbOrJavStashScene = isStashDbOrJavStashScene,
                    isStudioSaved = isParentSaved,
                    onClick = {
                        onOpenParentStudio(resolvedParentId, resolvedParentName)
                    },
                    onLogoLongClick = {
                        onLongPressStudioLogo(resolvedParentName, parentLogoUrl, isParentSexMex)
                    },
                    onToggleSave = {
                        onToggleSaveStudio(resolvedParentId, resolvedParentName, parentLogoUrl, scene.isJavStash)
                    },
                    onUnfollow = {
                        onUnfollowStudio(resolvedParentName)
                    },
                    testTag = "scene_details_parent_studio_card",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SceneStudioItem(
    label: String,
    labelColor: Color,
    studioName: String,
    logoUrl: String?,
    manualBgColorHex: String?,
    isSexMex: Boolean,
    isBetaTest: Boolean,
    isStashDbOrJavStashScene: Boolean,
    isStudioSaved: Boolean,
    onClick: () -> Unit,
    onLogoLongClick: () -> Unit,
    onToggleSave: () -> Unit,
    onUnfollow: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val isLight = isAppLightTheme()

    var isLogoError by remember(logoUrl) { mutableStateOf(false) }
    val cleanLogoUrl = remember(logoUrl) {
        logoUrl?.trim()?.replace("http://", "https://")?.takeIf { it.isNotEmpty() }
    }
    val hasVisualLogo = (!cleanLogoUrl.isNullOrBlank() && !isLogoError) || isSexMex
    val bgResolution = rememberResolvedStudioCircleBackground(
        logoUrl = cleanLogoUrl,
        fallbackDrawableRes = if (cleanLogoUrl.isNullOrBlank() && isSexMex) R.drawable.ic_sexmex else null,
        manualBgColorHex = manualBgColorHex
    )
    val circleBgColor = if (hasVisualLogo) bgResolution.color else palette.cardBg
    val circleBorderColor = if (hasVisualLogo) {
        if (isLight) Color.Black.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.55f)
    } else {
        palette.border.copy(alpha = 0.5f)
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            modifier = Modifier.size(66.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(circleBgColor)
                    .combinedClickable(
                        onClick = onClick,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLogoLongClick()
                        }
                    )
                    .border(1.5.dp, circleBorderColor, CircleShape)
                    .testTag("${testTag}_logo"),
                contentAlignment = Alignment.Center
            ) {
                when {
                    !cleanLogoUrl.isNullOrBlank() && !isLogoError -> {
                        val studioLogoRequest = remember(cleanLogoUrl, context) {
                            ImageRequest.Builder(context)
                                .data(cleanLogoUrl)
                                .size(264, 264)
                                .precision(coil.size.Precision.INEXACT)
                                .allowHardware(true)
                                .memoryCacheKey(cleanLogoUrl)
                                .diskCacheKey(cleanLogoUrl)
                                .crossfade(true)
                                .build()
                        }
                        AsyncImage(
                            model = studioLogoRequest,
                            contentDescription = studioName,
                            contentScale = ContentScale.Fit,
                            onError = { isLogoError = true },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(7.dp)
                                .privacyImageBlur(isBetaTest)
                        )
                    }
                    isSexMex -> {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_sexmex),
                            contentDescription = studioName,
                            tint = Color.Unspecified,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(7.dp)
                                .privacyImageBlur(isBetaTest)
                        )
                    }
                    else -> {
                        val initials = remember(studioName) {
                            studioName.trim()
                                .split(" ", "-", "_")
                                .take(2)
                                .mapNotNull { it.firstOrNull()?.uppercaseChar() }
                                .joinToString("")
                                .ifBlank { "S" }
                        }
                        Text(
                            text = initials,
                            color = accent,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            if (isStashDbOrJavStashScene && !isSexMex) {
                FollowStatusBadge(
                    isSaved = isStudioSaved,
                    onClick = {
                        if (isStudioSaved) {
                            onUnfollow()
                        } else {
                            onToggleSave()
                        }
                    },
                    testTag = if (isStudioSaved) "${testTag}_favorite_badge" else "${testTag}_add_badge",
                    favoriteContentDescription = "Favorite Studio",
                    followContentDescription = "Follow Studio",
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 6.dp, y = 6.dp)
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = label,
                color = labelColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = studioName,
                color = palette.textPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FollowStatusBadge(
    isSaved: Boolean,
    onClick: () -> Unit,
    testTag: String,
    favoriteContentDescription: String,
    followContentDescription: String,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val isLight = isAppLightTheme()
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val pressScale by animateFloatAsState(
        targetValue = if (isPressed) 0.84f else 1f,
        animationSpec = spring(
            dampingRatio = 0.6f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "follow_badge_press_scale"
    )

    val popScale = remember { Animatable(1f) }
    var previousSaved by remember { mutableStateOf(isSaved) }
    LaunchedEffect(isSaved) {
        if (isSaved && !previousSaved) {
            popScale.snapTo(0.86f)
            popScale.animateTo(
                targetValue = 1.18f,
                animationSpec = spring(
                    dampingRatio = 0.44f,
                    stiffness = Spring.StiffnessMedium
                )
            )
            popScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.66f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        } else if (!isSaved && previousSaved) {
            popScale.snapTo(0.9f)
            popScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = 0.7f,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
        previousSaved = isSaved
    }

    val roseHeartBg = Color(0xFFFF3366)
    val unfollowedSurface = if (isLight) Color.White else palette.cardBg
    val badgeBgColor by animateColorAsState(
        targetValue = if (isSaved) roseHeartBg else unfollowedSurface,
        animationSpec = tween(durationMillis = 260, easing = AppMotion.SmoothEaseOut),
        label = "follow_badge_bg"
    )
    val innerRingColor by animateColorAsState(
        targetValue = if (isSaved) Color.White.copy(alpha = 0.30f) else accent.copy(alpha = 0.60f),
        animationSpec = tween(durationMillis = 260, easing = AppMotion.SmoothEaseOut),
        label = "follow_badge_inner_ring"
    )
    val glossAlpha by animateFloatAsState(
        targetValue = if (isSaved) 0.24f else 0f,
        animationSpec = tween(durationMillis = 260, easing = AppMotion.SmoothEaseOut),
        label = "follow_badge_gloss"
    )

    Box(
        modifier = modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = 18.dp)
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(25.dp)
                .graphicsLayer {
                    val combinedScale = pressScale * popScale.value
                    scaleX = combinedScale
                    scaleY = combinedScale
                }
                .shadow(
                    elevation = 4.dp,
                    shape = CircleShape,
                    ambientColor = if (isSaved) roseHeartBg.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.32f),
                    spotColor = if (isSaved) roseHeartBg.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.32f)
                )
                .clip(CircleShape)
                .background(palette.bg)
                .padding(2.dp)
                .clip(CircleShape)
                .background(badgeBgColor)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.White.copy(alpha = glossAlpha),
                            Color.Transparent
                        )
                    )
                )
                .border(width = 1.dp, color = innerRingColor, shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = isSaved,
                transitionSpec = {
                    (fadeIn(animationSpec = tween(220, easing = AppMotion.SmoothEaseOut)) +
                        scaleIn(
                            initialScale = 0.42f,
                            animationSpec = spring(
                                dampingRatio = 0.54f,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )) togetherWith
                        (fadeOut(animationSpec = tween(140, easing = AppMotion.SmoothEaseOut)) +
                            scaleOut(
                                targetScale = 0.42f,
                                animationSpec = tween(140, easing = AppMotion.SmoothEaseOut)
                            )) using SizeTransform(clip = false)
                },
                contentAlignment = Alignment.Center,
                label = "follow_badge_icon_transition"
            ) { saved ->
                if (saved) {
                    Icon(
                        imageVector = appIcon(AppIconRole.HEART, isActive = true),
                        contentDescription = favoriteContentDescription,
                        tint = Color.White,
                        modifier = Modifier.size(11.5.dp)
                    )
                } else {
                    Icon(
                        imageVector = appIcon(AppIconRole.ADD, isActive = true),
                        contentDescription = followContentDescription,
                        tint = accent,
                        modifier = Modifier.size(11.5.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun SceneDetailsHeroCoverShimmer(
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val isLight = isAppLightTheme()
    val baseColor = palette.cardBg
    val highlightColor = remember(palette.skeletonBg, palette.textSecondary, isLight) {
        if (isLight) {
            palette.skeletonBg.copy(alpha = 0.72f)
        } else {
            palette.skeletonBg.copy(alpha = 0.62f)
        }
    }
    val sheenColor = remember(palette.textPrimary, isLight) {
        if (isLight) {
            Color.White.copy(alpha = 0.52f)
        } else {
            palette.textPrimary.copy(alpha = 0.09f)
        }
    }

    val infiniteTransition = rememberInfiniteTransition(
        label = "scene_details_hero_shimmer_transition"
    )
    val shimmerProgress = infiniteTransition.animateFloat(
        initialValue = -0.35f,
        targetValue = 1.35f,
        animationSpec = infiniteRepeatable(
            animation = tween<Float>(
                durationMillis = 1250,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "scene_details_hero_shimmer_progress"
    )

    androidx.compose.foundation.Canvas(modifier = modifier) {
        val width = size.width
        val height = size.height
        drawRect(color = baseColor)
        drawRect(color = highlightColor.copy(alpha = 0.35f))
        if (width > 0f && height > 0f) {
            val bandWidth = width * 0.55f
            val centerX = shimmerProgress.value * width
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        sheenColor,
                        Color.Transparent
                    ),
                    start = androidx.compose.ui.geometry.Offset(centerX - bandWidth, 0f),
                    end = androidx.compose.ui.geometry.Offset(centerX + bandWidth, height * 0.35f)
                )
            )
        }
    }
}
