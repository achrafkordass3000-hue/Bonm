package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.network.KanimeAnimeDetails
import com.example.network.KanimeEpisodeDetails
import com.example.network.KanimeEpisodeItem
import com.example.network.KstreamMediaItem
import com.example.network.kstreamScraper
import com.example.ui.ActiveInlineVideoPlayback
import com.example.ui.MainViewModel
import com.example.ui.components.ActionCircleButton
import com.example.ui.components.InlineCardPlayer
import com.example.ui.components.LocalActionButtonPressed
import com.example.ui.components.LocalActionMenuProgress
import com.example.ui.components.LocalActionsInteractive
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.components.staggeredActionEntrance
import com.example.ui.components.vaultTopGlow
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.VaultScrims
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.abs

private val EPISODE_POSTER_WIDTH = 115.dp
private const val EPISODE_POSTER_RATIO = 2f / 3f
private val EPISODE_CARD_RADIUS = 14.dp
private val EPISODE_BADGE_HEIGHT = 26.dp
private val EPISODE_DESC_HEADER_HEIGHT = 36.dp
private val EPISODE_GALLERY_HEADER_HEIGHT = 24.dp
private val EPISODE_SECTION_GAP = 16.dp

private val KANIME_EP_KEYWORD_REGEX = Regex("""(?:episode|ep\.?)\s*(\d+)""", RegexOption.IGNORE_CASE)
private val KANIME_TRAILING_DASH_NUM_REGEX = Regex("""-\s*(\d+)\s*$""")
private val KANIME_BASE_DASH_EP_REGEX = Regex("""\s*-\s*Episode\s*\d+.*$""", RegexOption.IGNORE_CASE)
private val KANIME_BASE_SPACE_EP_REGEX = Regex("""\s+Episode\s*\d+.*$""", RegexOption.IGNORE_CASE)
private val KANIME_BASE_TRAILING_DASH_REGEX = Regex("""\s*-\s*\d+$""")
private val KANIME_BASE_TRAILING_SPACE_REGEX = Regex("""\s+\d+$""")
private val KANIME_CLEAN_DASH_EP_REGEX = Regex("""\s*-\s*Episode\s*(\d+)""", RegexOption.IGNORE_CASE)
private val KANIME_CLEAN_SPACE_EP_REGEX = Regex("""\s+Episode\s*(\d+)""", RegexOption.IGNORE_CASE)
private val KANIME_RTL_LANGS = setOf("ar", "he", "iw", "fa", "ur", "ps", "sd", "ug", "yi", "ku", "ckb", "dv")

internal fun formatKanimeEpisodeDisplayTitle(
    rawEpisodeTitle: String?,
    fallbackSeriesTitle: String,
    episodeNumber: Int
): String {
    val rawTitle = rawEpisodeTitle?.trim().orEmpty()
    if (rawTitle.isEmpty()) {
        return "$fallbackSeriesTitle - $episodeNumber"
    }
    val cleaned = rawTitle
        .replace(KANIME_CLEAN_DASH_EP_REGEX, " - $1")
        .replace(KANIME_CLEAN_SPACE_EP_REGEX, " - $1")
        .trim()
    val hasExplicitEpisodeMarker = Regex(
        """(?:^|[\s\-–—#])$episodeNumber(?:\s*\([^)]*\))?\s*$|\b(?:episode|ep\.?)\s*0*$episodeNumber\b""",
        RegexOption.IGNORE_CASE
    ).containsMatchIn(cleaned)
    return if (hasExplicitEpisodeMarker) cleaned else "$cleaned - $episodeNumber"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KanimeEpisodesScreen(
    viewModel: MainViewModel,
    item: KstreamMediaItem,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current

    val activeVideo by viewModel.activeVideo.collectAsStateWithLifecycle()
    val activeInlineVideo by viewModel.activeInlineVideo.collectAsStateWithLifecycle()
    val resolvingCardId by viewModel.resolvingCardId.collectAsStateWithLifecycle()
    val resolvingStatus by viewModel.resolvingVideoStatus.collectAsStateWithLifecycle()
    val videoResolutionError by viewModel.videoResolutionError.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isRouteActive = com.example.ui.components.LocalIsScreenRouteActive.current
    val isScreenForeground = isRouteActive && activeVideo == null

    var animeDetails by remember(item.id) { mutableStateOf<KanimeAnimeDetails?>(null) }
    var isAnimeLoading by remember(item.id) { mutableStateOf(true) }

    // Map caching loaded details for each episode URL
    var episodeDetailsMap by remember(item.id) { mutableStateOf<Map<String, KanimeEpisodeDetails>>(emptyMap()) }
    var loadingEpisodeUrls by remember(item.id) { mutableStateOf<Set<String>>(emptySet()) }

    // Hoisted translation state per episode URL so scrolling off-screen & back retains translations
    var translatedDescriptionsMap by remember(item.id, settings.descriptionTargetLang) {
        mutableStateOf<Map<String, String>>(emptyMap())
    }
    var showingTranslatedUrls by remember(item.id, settings.descriptionTargetLang) {
        mutableStateOf<Set<String>>(emptySet())
    }

    // Track which episode Gallery card currently has its Play button overlay popped open
    var activeGalleryCardId by remember(item.id) { mutableStateOf<String?>(null) }

    // Limit concurrent episode detail scrapes to keep network and UI completely smooth
    val fetchSemaphore = remember(item.id) { Semaphore(permits = 2) }

    val scrollKey = remember(item.id) { "kanime_episodes_${item.id}" }

    // List of all episodes sorted by episode number
    val episodeList = remember(animeDetails, item.episodeUrl, item.posterUrl) {
        animeDetails?.episodes.orEmpty().ifEmpty {
            val epNum = kstreamScraper.extractEpNumber(item.episodeUrl)
            listOf(
                KanimeEpisodeItem(
                    episodeNumber = epNum,
                    title = "Episode $epNum",
                    episodeUrl = item.episodeUrl,
                    posterUrl = item.posterUrl
                )
            )
        }
    }

    val listState = com.example.ui.components.rememberRestorableLazyListState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = if (isAnimeLoading) 0 else episodeList.size,
        isLoading = isAnimeLoading
    )

    // Target episode index matching the catalogue item tapped by the user (e.g., Episode 6)
    val targetEpNumber = remember(item.episodeUrl, item.title) {
        val fromUrl = kstreamScraper.extractEpNumber(item.episodeUrl)
        if (fromUrl > 1) {
            fromUrl
        } else {
            KANIME_EP_KEYWORD_REGEX
                .find(item.title)?.groupValues?.get(1)?.toIntOrNull()
                ?: KANIME_TRAILING_DASH_NUM_REGEX.find(item.title)?.groupValues?.get(1)?.toIntOrNull()
                ?: fromUrl
        }
    }
    val targetEpisodeIndex = remember(episodeList, item.episodeUrl, targetEpNumber) {
        val normalizedTarget = item.episodeUrl.trimEnd('/')
        val exactIdx = episodeList.indexOfFirst {
            it.episodeUrl.trimEnd('/').equals(normalizedTarget, ignoreCase = true)
        }
        if (exactIdx >= 0) {
            exactIdx
        } else {
            episodeList.indexOfFirst { it.episodeNumber == targetEpNumber }.coerceAtLeast(0)
        }
    }

    var hasAutoScrolledToTarget by remember(item.id, item.episodeUrl) { mutableStateOf(false) }
    var isAutoScrollingToTarget by remember(item.id, item.episodeUrl) { mutableStateOf(false) }
    var settledActiveEpisodeUrl by remember(item.id) { mutableStateOf<String?>(null) }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    // Initial Load: Fetch overall anime details and initial episode atomically before clearing loading flag
    LaunchedEffect(item.id) {
        isAnimeLoading = true
        com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
        try {
            val result = kstreamScraper.getAnimeDetails(item)
            if (result.defaultEpisodeDetails != null) {
                val updatedMap = episodeDetailsMap.toMutableMap()
                updatedMap[result.defaultEpisodeDetails.episodeUrl] = result.defaultEpisodeDetails
                updatedMap[item.episodeUrl] = result.defaultEpisodeDetails
                val matchedEp = result.episodes.firstOrNull {
                    it.episodeUrl == result.defaultEpisodeDetails.episodeUrl ||
                        it.episodeNumber == result.defaultEpisodeDetails.episodeNumber
                }
                if (matchedEp != null) {
                    updatedMap[matchedEp.episodeUrl] = result.defaultEpisodeDetails
                }
                episodeDetailsMap = updatedMap
            }
            animeDetails = result
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            android.util.Log.e("KanimeEpisodes", "Failed to load anime details: ${e.message}")
        } finally {
            isAnimeLoading = false
        }
    }

    // 2-Stage Smooth Entrance:
    // 1. Wait until Skeleton clears and Episode 1 (index 0) is composed & rendered cleanly
    // 2. Smoothly scroll to the target episode (e.g. Episode 5) while pausing intermediate episode scrapes
    LaunchedEffect(isAnimeLoading, animeDetails, targetEpisodeIndex) {
        if (!isAnimeLoading && animeDetails != null && !hasAutoScrolledToTarget) {
            hasAutoScrolledToTarget = true
            val savedScroll = viewModel.getScrollPosition(scrollKey)
            if (targetEpisodeIndex > 0 && savedScroll.first == 0 && savedScroll.second == 0) {
                // Ensure the LazyColumn has laid out Episode 1 and knows the full episode list before scrolling
                snapshotFlow {
                    listState.layoutInfo.visibleItemsInfo.isNotEmpty() &&
                        listState.layoutInfo.totalItemsCount > targetEpisodeIndex
                }.first { it }
                // Let Episode 1 settle visibly for a beat after skeleton loading before gliding down
                delay(280L)
                if (!listState.isScrollInProgress) {
                    isAutoScrollingToTarget = true
                    try {
                        listState.animateScrollToItem(index = targetEpisodeIndex)
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                    } finally {
                        isAutoScrollingToTarget = false
                    }
                }
            }
        }
    }

    // Single lightweight screen-level focus tracker:
    // Only the ONE episode where vertical scrolling settled gets Gallery auto-scroll,
    // and only when the screen is foreground (not covered by fullscreen player or cached off-screen).
    LaunchedEffect(listState, isAnimeLoading, isAutoScrollingToTarget, isScreenForeground) {
        if (isAnimeLoading || isAutoScrollingToTarget || !isScreenForeground) {
            settledActiveEpisodeUrl = null
            return@LaunchedEffect
        }
        snapshotFlow {
            if (listState.isScrollInProgress) {
                null
            } else {
                val layoutInfo = listState.layoutInfo
                val visible = layoutInfo.visibleItemsInfo
                if (visible.isEmpty()) {
                    null
                } else {
                    val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                    visible.minByOrNull { info ->
                        val itemCenter = info.offset + info.size / 2
                        abs(itemCenter - viewportCenter)
                    }?.key as? String
                }
            }
        }.distinctUntilChanged().collect { candidateKey ->
            if (candidateKey == null) {
                settledActiveEpisodeUrl = null
            } else {
                // Short settle check so momentary scroll pauses don't flicker gallery timers
                delay(220L)
                if (!listState.isScrollInProgress && !isAutoScrollingToTarget && isScreenForeground) {
                    settledActiveEpisodeUrl = candidateKey
                }
            }
        }
    }

    // Automatically stop inline video when its episode card scrolls off-screen or another card overlay opens
    // Observed via snapshotFlow so scrolling never recomposes KanimeEpisodesScreen.
    val latestActiveGalleryCardId by rememberUpdatedState(activeGalleryCardId)
    LaunchedEffect(listState, activeGalleryCardId) {
        val currentGallery = latestActiveGalleryCardId
        val activeInline = viewModel.activeInlineVideo.value
        if (activeInline != null && activeInline.cardId.startsWith("kanime_ep_") &&
            currentGallery != null && currentGallery != activeInline.cardId
        ) {
            viewModel.closeInlineVideo(activeInline.cardId)
        }
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.map { it.key }
        }.distinctUntilChanged().collect { visibleKeys ->
            val currentInline = viewModel.activeInlineVideo.value
            if (currentInline != null && currentInline.cardId.startsWith("kanime_ep_") && visibleKeys.isNotEmpty()) {
                val isVisible = visibleKeys.any { key ->
                    "kanime_ep_$key" == currentInline.cardId || key == currentInline.cardId
                }
                if (!isVisible) {
                    viewModel.closeInlineVideo(currentInline.cardId)
                }
            }
        }
    }

    // Clean up any active inline video or pending stream resolution when leaving the Episodes screen
    DisposableEffect(item.id) {
        onDispose {
            val currentInline = viewModel.activeInlineVideo.value
            if (currentInline != null && currentInline.cardId.startsWith("kanime_ep_")) {
                viewModel.closeInlineVideo(currentInline.cardId)
            }
            val currentResolving = viewModel.resolvingCardId.value
            if (currentResolving != null && currentResolving.startsWith("kanime_ep_")) {
                viewModel.cancelVideoResolution()
            }
        }
    }

    // Clean base series title for fallback episode titles while individual episodes load
    val baseSeriesTitle = remember(item.title) {
        item.title
            .replace(KANIME_BASE_DASH_EP_REGEX, "")
            .replace(KANIME_BASE_SPACE_EP_REGEX, "")
            .replace(KANIME_BASE_TRAILING_DASH_REGEX, "")
            .replace(KANIME_BASE_TRAILING_SPACE_REGEX, "")
            .trim()
            .ifEmpty { item.title }
    }

    com.example.ui.components.SafeScreenBackHandler {
        if (activeGalleryCardId != null) {
            activeGalleryCardId = null
        } else {
            val currentInline = viewModel.activeInlineVideo.value
            if (currentInline != null && currentInline.cardId.startsWith("kanime_ep_")) {
                viewModel.closeInlineVideo(currentInline.cardId)
            }
            viewModel.navigateBack()
        }
    }

    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listContentPadding = PaddingValues(
        start = 16.dp,
        end = 16.dp,
        top = 12.dp,
        bottom = 32.dp + navBottomPadding
    )

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("kanime_episodes_screen"),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Episodes",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp
                        ),
                        color = palette.textPrimary
                    )
                },
                navigationIcon = {
                    com.example.ui.components.HeaderActionIconButton(
                        onClick = {
                            val currentInline = viewModel.activeInlineVideo.value
                            if (currentInline != null && currentInline.cardId.startsWith("kanime_ep_")) {
                                viewModel.closeInlineVideo(currentInline.cardId)
                            }
                            viewModel.navigateBack()
                        },
                        modifier = Modifier.testTag("kanime_episodes_back_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.BACK),
                            contentDescription = "Back",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }
                },
                actions = {
                    val savedKanimeKeys by viewModel.savedKanimeKeys.collectAsStateWithLifecycle()
                    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
                    val context = LocalContext.current
                    val bestPosterUrl = animeDetails?.posterUrl?.takeIf { it.isNotBlank() } ?: item.posterUrl
                    val saveTargetItem = remember(item, baseSeriesTitle, bestPosterUrl) {
                        item.copy(
                            title = baseSeriesTitle,
                            posterUrl = bestPosterUrl
                        )
                    }
                    val isSeriesSaved = remember(saveTargetItem, savedKanimeKeys) {
                        viewModel.isKanimeSaved(saveTargetItem)
                    }
                    val accent = com.example.ui.theme.LocalAccentColor.current
                    com.example.ui.components.HeaderActionIconButton(
                        onClick = {
                            haptic.performHapticFeedback(
                                androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove
                            )
                            val nowSaved = viewModel.toggleSaveKanime(saveTargetItem)
                            android.widget.Toast.makeText(
                                context,
                                if (nowSaved) "Saved to Kanime" else "Removed from Saved",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        },
                        openIconSize = 21.5.dp,
                        modifier = Modifier.testTag("kanime_episodes_save_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.BOOKMARK, isActive = isSeriesSaved),
                            contentDescription = if (isSeriesSaved) "Remove from Saved Kanime" else "Save Kanime",
                            tint = if (isSeriesSaved) accent else palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = palette.bg,
                    titleContentColor = palette.textPrimary
                )
            )
        }
    ) { innerPadding ->
        if (isAnimeLoading) {
            LazyColumn(
                userScrollEnabled = false,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .testTag("kanime_episodes_skeleton_list"),
                contentPadding = listContentPadding,
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                items(2, key = { "kanime_ep_initial_skeleton_$it" }) { idx ->
                    KanimeEpisodeSectionSkeleton(
                        showTranslatePlaceholder = settings.translateDescriptions,
                        showDivider = idx == 0
                    )
                }
            }
        } else {
            val latestAutoScrolling by rememberUpdatedState(isAutoScrollingToTarget)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = listContentPadding,
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                itemsIndexed(
                    items = episodeList,
                    key = { _, ep -> ep.episodeUrl }
                ) { index, episode ->
                    val epDetails = episodeDetailsMap[episode.episodeUrl]
                    val isEpLoading = (epDetails == null) && (isAnimeLoading || episode.episodeUrl in loadingEpisodeUrls)
                    val cardId = "kanime_ep_${episode.episodeUrl}"

                    // Lazily fetch details without cancelling Episode 1 / Target scrapes when auto-scroll ends
                    LaunchedEffect(episode.episodeUrl, isAnimeLoading) {
                        if (isAnimeLoading) return@LaunchedEffect
                        if (latestAutoScrolling && index != 0 && index != targetEpisodeIndex) {
                            snapshotFlow { latestAutoScrolling }.first { !it }
                        }
                        if (!episodeDetailsMap.containsKey(episode.episodeUrl)) {
                            // Brief debounce during active user flinging so we only scrape settled/visible items
                            if (listState.isScrollInProgress && index != targetEpisodeIndex) {
                                snapshotFlow { listState.isScrollInProgress }.first { !it }
                            }
                            if (episodeDetailsMap.containsKey(episode.episodeUrl)) return@LaunchedEffect
                            loadingEpisodeUrls = loadingEpisodeUrls + episode.episodeUrl
                            try {
                                val epFallbackPoster = episode.posterUrl
                                    .ifEmpty { animeDetails?.posterUrl?.ifEmpty { item.posterUrl } ?: item.posterUrl }
                                val fetched = fetchSemaphore.withPermit {
                                    kstreamScraper.getEpisodeDetails(
                                        episodeUrl = episode.episodeUrl,
                                        fallbackTitle = "$baseSeriesTitle - ${episode.episodeNumber}",
                                        fallbackPoster = epFallbackPoster
                                    )
                                }
                                episodeDetailsMap = episodeDetailsMap + (episode.episodeUrl to fetched)
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                android.util.Log.e("KanimeEpisodes", "Failed to load episode ${episode.episodeNumber}: ${e.message}")
                            } finally {
                                loadingEpisodeUrls = loadingEpisodeUrls - episode.episodeUrl
                            }
                        }
                    }

                    KanimeEpisodeSection(
                        episode = episode,
                        episodeIndex = index,
                        totalEpisodes = episodeList.size,
                        episodeDetails = epDetails,
                        fallbackSeriesTitle = baseSeriesTitle,
                        fallbackPosterUrl = animeDetails?.posterUrl?.ifEmpty { item.posterUrl } ?: item.posterUrl,
                        fallbackDescription = animeDetails?.description?.ifEmpty { null },
                        isLoading = isEpLoading,
                        isAutoScrollGalleryActive = settledActiveEpisodeUrl == episode.episodeUrl,
                        isActiveGalleryCard = activeGalleryCardId == cardId,
                        onActivateGalleryCard = { activeGalleryCardId = cardId },
                        onDismissGalleryCard = {
                            if (activeGalleryCardId == cardId) {
                                activeGalleryCardId = null
                            }
                        },
                        resolvingStatus = resolvingStatus,
                        isResolvingThisCard = resolvingCardId == cardId && (resolvingStatus != null || videoResolutionError != null),
                        resolutionError = if (resolvingCardId == cardId) videoResolutionError else null,
                        onCancelResolution = { viewModel.cancelVideoResolution() },
                        onDismissResolutionError = { viewModel.dismissVideoError() },
                        inlinePlayback = if (activeInlineVideo?.cardId == cardId) activeInlineVideo else null,
                        onCloseInlineVideo = { viewModel.closeInlineVideo(cardId) },
                        onFullscreenInlineVideo = { currentPos ->
                            viewModel.openFullscreenFromInline(cardId, currentPos, startInLandscape = true)
                        },
                        onFullscreenInlineVideoWithMode = { currentPos, startInLandscape ->
                            viewModel.openFullscreenFromInline(cardId, currentPos, startInLandscape = startInLandscape)
                        },
                        onEnterPipInlineVideo = { currentPos ->
                            viewModel.enterPipFromInline(cardId, currentPos)
                        },
                        exoPlayer = if (activeInlineVideo?.cardId == cardId) viewModel.sharedPlayerManager.getPlayer() else null,
                        enableVideoPlayerGestures = settings.enableVideoPlayerGestures,
                        lockInlinePlayerPortrait = settings.lockInlinePlayerPortrait,
                        translateDescriptions = settings.translateDescriptions,
                        descriptionTargetLang = settings.descriptionTargetLang,
                        translatedDescription = translatedDescriptionsMap[episode.episodeUrl],
                        isShowingTranslatedDesc = episode.episodeUrl in showingTranslatedUrls,
                        onTranslationSuccess = { translated ->
                            translatedDescriptionsMap = translatedDescriptionsMap + (episode.episodeUrl to translated)
                            showingTranslatedUrls = showingTranslatedUrls + episode.episodeUrl
                        },
                        onToggleShowTranslated = { showTranslated ->
                            showingTranslatedUrls = if (showTranslated) {
                                showingTranslatedUrls + episode.episodeUrl
                            } else {
                                showingTranslatedUrls - episode.episodeUrl
                            }
                        },
                        onPlayEpisode = {
                            activeGalleryCardId = null
                            val playTitle = epDetails?.title?.takeIf { it.isNotBlank() }
                                ?: "$baseSeriesTitle - ${episode.episodeNumber}"
                            val bestPoster = epDetails?.posterUrl?.takeIf { it.isNotBlank() }
                                ?: animeDetails?.posterUrl?.takeIf { it.isNotBlank() }
                                ?: item.posterUrl
                            viewModel.playKanimeEpisode(
                                episode = episode.copy(title = playTitle),
                                cardId = cardId,
                                seriesItem = item.copy(title = baseSeriesTitle, posterUrl = bestPoster),
                                resolvedPosterUrl = bestPoster
                            )
                        }
                    )
                }
            }
        }
    }
}

/**
 * Exact-geometry skeleton matching every block of KanimeEpisodeSection:
 * - Top Row: 115dp 2:3 Poster + 2 Title shimmer lines + 2 26dp capsule Badge pills
 * - Borderless Description Block: 36dp Header row + 6dp spacer + 3 body lines (matching 22sp rhythm)
 * - Gallery Block: 24dp Header bar + 16:9 rounded frame
 */
@Composable
private fun KanimeEpisodeSectionSkeleton(
    showTranslatePlaceholder: Boolean,
    showDivider: Boolean
) {
    val palette = LocalVaultPalette.current

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(EPISODE_SECTION_GAP)
    ) {
        // 1. Top Row: Poster + Title & Badges
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .width(EPISODE_POSTER_WIDTH)
                    .aspectRatio(EPISODE_POSTER_RATIO)
                    .clip(RoundedCornerShape(EPISODE_CARD_RADIUS))
                    .background(palette.cardBg)
                    .sharedShimmerBackground()
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(18.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.58f)
                            .height(18.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(92.dp)
                            .height(EPISODE_BADGE_HEIGHT)
                            .clip(RoundedCornerShape(50))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                    Box(
                        modifier = Modifier
                            .width(84.dp)
                            .height(EPISODE_BADGE_HEIGHT)
                            .clip(RoundedCornerShape(50))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                }
            }
        }

        // 2. Borderless Description Skeleton (exact Scene Details spacing)
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(EPISODE_DESC_HEADER_HEIGHT),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(106.dp)
                        .height(18.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(palette.cardBg)
                        .sharedShimmerBackground()
                )
                if (showTranslatePlaceholder) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.cardBg)
                        .sharedShimmerBackground()
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.cardBg)
                        .sharedShimmerBackground()
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.64f)
                        .height(14.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(palette.cardBg)
                        .sharedShimmerBackground()
                )
            }
        }

        // 3. Gallery Header & 16:9 Frame Skeleton
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(EPISODE_GALLERY_HEADER_HEIGHT),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .width(68.dp)
                        .height(17.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(palette.cardBg)
                        .sharedShimmerBackground()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(EPISODE_CARD_RADIUS))
                    .background(palette.cardBg)
                    .sharedShimmerBackground()
            )
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(top = 8.dp),
                thickness = 1.dp,
                color = palette.textSecondary.copy(alpha = 0.12f)
            )
        }
    }
}

@Composable
private fun KanimeEpisodeSection(
    episode: KanimeEpisodeItem,
    episodeIndex: Int,
    totalEpisodes: Int,
    episodeDetails: KanimeEpisodeDetails?,
    fallbackSeriesTitle: String,
    fallbackPosterUrl: String,
    fallbackDescription: String?,
    isLoading: Boolean,
    isAutoScrollGalleryActive: Boolean,
    isActiveGalleryCard: Boolean,
    onActivateGalleryCard: () -> Unit,
    onDismissGalleryCard: () -> Unit,
    resolvingStatus: String?,
    isResolvingThisCard: Boolean,
    resolutionError: String?,
    onCancelResolution: () -> Unit = {},
    onDismissResolutionError: () -> Unit,
    inlinePlayback: ActiveInlineVideoPlayback?,
    onCloseInlineVideo: () -> Unit,
    onFullscreenInlineVideo: (positionMs: Long) -> Unit,
    onFullscreenInlineVideoWithMode: (positionMs: Long, startInLandscape: Boolean) -> Unit,
    onEnterPipInlineVideo: (positionMs: Long) -> Unit,
    exoPlayer: androidx.media3.exoplayer.ExoPlayer?,
    enableVideoPlayerGestures: Boolean,
    lockInlinePlayerPortrait: Boolean,
    translateDescriptions: Boolean = true,
    descriptionTargetLang: String = "ar",
    translatedDescription: String? = null,
    isShowingTranslatedDesc: Boolean = false,
    onTranslationSuccess: (String) -> Unit = {},
    onToggleShowTranslated: (Boolean) -> Unit = {},
    onPlayEpisode: () -> Unit
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val translationScope = rememberCoroutineScope()

    var isDescriptionExpanded by remember(episode.episodeUrl) { mutableStateOf(false) }

    // Title with only the episode number following the title
    val displayTitle = remember(episodeDetails?.title, fallbackSeriesTitle, episode.episodeNumber) {
        formatKanimeEpisodeDisplayTitle(
            rawEpisodeTitle = episodeDetails?.title,
            fallbackSeriesTitle = fallbackSeriesTitle,
            episodeNumber = episode.episodeNumber
        )
    }

    // Per-episode poster: never flash a shared series poster while this episode's own poster is still loading
    val displayPoster = when {
        episodeDetails != null -> episodeDetails.posterUrl.takeIf { it.isNotBlank() }
            ?: episode.posterUrl.takeIf { it.isNotBlank() }
            ?: fallbackPosterUrl
        episode.posterUrl.isNotBlank() -> episode.posterUrl
        isLoading -> ""
        else -> fallbackPosterUrl
    }

    val displayDate = episodeDetails?.date?.takeIf { it.isNotBlank() } ?: "Recently"
    val isUncensored = episodeDetails?.isUncensored
        ?: displayTitle.contains("uncensored", ignoreCase = true)

    val cleanedRawDescription = remember(episodeDetails?.description, fallbackDescription) {
        val candidate = episodeDetails?.description?.trim()
            ?.takeIf { it.isNotBlank() && !it.equals("no description available.", ignoreCase = true) && !it.equals("no description available", ignoreCase = true) }
            ?: fallbackDescription?.trim()
                ?.takeIf { it.isNotBlank() && !it.equals("no description available.", ignoreCase = true) && !it.equals("no description available", ignoreCase = true) }
            ?: ""
        if (candidate.equals("null", ignoreCase = true) ||
            candidate.equals("undefined", ignoreCase = true) ||
            candidate.equals("none", ignoreCase = true) ||
            candidate.equals("n/a", ignoreCase = true)
        ) {
            ""
        } else {
            candidate
        }
    }

    var isTranslatingDesc by remember(cleanedRawDescription, descriptionTargetLang) {
        mutableStateOf(false)
    }
    val activeDescriptionText = if (isShowingTranslatedDesc && !translatedDescription.isNullOrBlank()) {
        translatedDescription
    } else {
        cleanedRawDescription
    }

    val shots = episodeDetails?.gallery.orEmpty()
    val isEpisodeMetadataPending = isLoading && episodeDetails == null

    // Exact LinkCard popup animation states for Gallery Card (read in draw/derivedState only -> 0 recompositions)
    val isOverlayActive = isActiveGalleryCard && inlinePlayback == null && !isResolvingThisCard
    var isPlayButtonPressed by remember { mutableStateOf(false) }
    var lastClickTime by remember { mutableLongStateOf(0L) }

    val menuProgressState = animateFloatAsState(
        targetValue = if (isOverlayActive) 1f else 0f,
        animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
        label = "gallery_menu_progress_${episode.episodeNumber}"
    )

    val isOverlayVisible by remember(menuProgressState) {
        derivedStateOf { menuProgressState.value > 0.001f }
    }

    val coverZoomScaleState = animateFloatAsState(
        targetValue = when {
            !isOverlayActive -> 1.0f
            isPlayButtonPressed -> 1.075f
            else -> 1.05f
        },
        animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
        label = "gallery_cover_zoom_${episode.episodeNumber}"
    )

    val inlinePlayerAlphaState = animateFloatAsState(
        targetValue = if (inlinePlayback != null) 1f else 0f,
        animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
        label = "kanime_inline_player_crossfade_${episode.episodeNumber}"
    )

    LaunchedEffect(isActiveGalleryCard) {
        if (!isActiveGalleryCard) {
            isPlayButtonPressed = false
        }
    }

    fun handleGalleryTap() {
        val now = System.currentTimeMillis()
        if (now - lastClickTime >= 150L) {
            lastClickTime = now
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            if (isOverlayActive) {
                onDismissGalleryCard()
            } else {
                onActivateGalleryCard()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("kanime_episode_section_${episode.episodeNumber}"),
        verticalArrangement = Arrangement.spacedBy(EPISODE_SECTION_GAP)
    ) {
        // 1. Top Row: Per-Episode Poster on left, Title + Badges (or exact skeletons) on right
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.Top
        ) {
            // Episode-specific Poster image (Aspect ratio 2:3)
            Box(
                modifier = Modifier
                    .width(EPISODE_POSTER_WIDTH)
                    .aspectRatio(EPISODE_POSTER_RATIO)
                    .clip(RoundedCornerShape(EPISODE_CARD_RADIUS))
                    .background(palette.cardBg)
                    .vaultTopGlow(cornerRadius = EPISODE_CARD_RADIUS)
                    .testTag("kanime_episode_poster_${episode.episodeNumber}"),
                contentAlignment = Alignment.Center
            ) {
                if (displayPoster.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                } else {
                    AnimatedContent(
                        targetState = displayPoster,
                        transitionSpec = {
                            com.example.ui.components.AppMotion.DefaultFadeIn togetherWith
                                com.example.ui.components.AppMotion.DefaultFadeOut
                        },
                        modifier = Modifier.fillMaxSize(),
                        label = "ep_poster_fade_${episode.episodeNumber}"
                    ) { currentPosterUrl ->
                        var isImageLoaded by remember(currentPosterUrl) { mutableStateOf(false) }
                        var isImageError by remember(currentPosterUrl) { mutableStateOf(false) }

                        val imageAlphaState = animateFloatAsState(
                            targetValue = if (isImageLoaded && !isImageError) 1f else 0f,
                            animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                            label = "ep_poster_alpha_${episode.episodeNumber}"
                        )
                        val showShimmerOverlay by remember(imageAlphaState) {
                            derivedStateOf { imageAlphaState.value < 0.99f }
                        }

                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            if (showShimmerOverlay && !isImageError) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { alpha = 1f - imageAlphaState.value }
                                        .background(palette.cardBg)
                                        .sharedShimmerBackground()
                                )
                            }

                            if (!isImageError) {
                                val epPosterRequest = remember(currentPosterUrl, context) {
                                    ImageRequest.Builder(context)
                                        .data(currentPosterUrl)
                                        .size(540, 800)
                                        .precision(coil.size.Precision.INEXACT)
                                        .allowHardware(true)
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = epPosterRequest,
                                    contentDescription = displayTitle,
                                    contentScale = ContentScale.Crop,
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
                                        .graphicsLayer { alpha = imageAlphaState.value }
                                        .privacyImageBlur(isBetaTest)
                                )
                            } else {
                                Icon(
                                    imageVector = appIcon(AppIconRole.IMAGE),
                                    contentDescription = "Image Error",
                                    tint = palette.textSecondary.copy(alpha = 0.35f),
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Right Column: Title with episode number + Date & Censorship Badges
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 2.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isEpisodeMetadataPending) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .height(18.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(palette.cardBg)
                                .sharedShimmerBackground()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.58f)
                                .height(18.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .background(palette.cardBg)
                                .sharedShimmerBackground()
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(92.dp)
                                .height(EPISODE_BADGE_HEIGHT)
                                .clip(RoundedCornerShape(50))
                                .background(palette.cardBg)
                                .sharedShimmerBackground()
                        )
                        Box(
                            modifier = Modifier
                                .width(84.dp)
                                .height(EPISODE_BADGE_HEIGHT)
                                .clip(RoundedCornerShape(50))
                                .background(palette.cardBg)
                                .sharedShimmerBackground()
                        )
                    }
                } else {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            lineHeight = 23.sp
                        ),
                        color = palette.textPrimary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Date Badge (fixed 26dp height matching skeleton)
                        Surface(
                            modifier = Modifier.height(EPISODE_BADGE_HEIGHT),
                            color = palette.cardBg,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                width = 1.dp,
                                color = palette.textSecondary.copy(alpha = 0.15f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.CALENDAR),
                                    contentDescription = null,
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = displayDate,
                                    color = palette.textSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        // Censorship Badge (fixed 26dp height matching skeleton)
                        val badgeBg = if (isUncensored) Color(0x284CAF50) else Color(0x28EF5350)
                        val badgeTextColor = if (isUncensored) Color(0xFF66BB6A) else Color(0xFFEF5350)
                        val badgeLabel = if (isUncensored) "Uncensored" else "Censored"

                        Surface(
                            modifier = Modifier.height(EPISODE_BADGE_HEIGHT),
                            color = badgeBg,
                            shape = RoundedCornerShape(50)
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 10.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = badgeLabel,
                                    color = badgeTextColor,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Description Section: Borderless Scene Details style (no card, smooth height expand, Show More / Show Less)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag(if (episodeIndex == 0) "kanime_desc_section" else "kanime_desc_section_${episode.episodeNumber}")
        ) {
            if (isEpisodeMetadataPending) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(EPISODE_DESC_HEADER_HEIGHT),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .width(106.dp)
                            .height(18.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                    if (translateDescriptions) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(palette.cardBg)
                                .sharedShimmerBackground()
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.64f)
                            .height(14.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(EPISODE_DESC_HEADER_HEIGHT),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Description",
                        color = palette.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )

                    if (translateDescriptions && cleanedRawDescription.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !isTranslatingDesc) {
                                    if (isShowingTranslatedDesc) {
                                        onToggleShowTranslated(false)
                                    } else if (!translatedDescription.isNullOrBlank()) {
                                        onToggleShowTranslated(true)
                                    } else {
                                        isTranslatingDesc = true
                                        translationScope.launch {
                                            val result = com.example.network.GoogleTranslateService.translateOnline(
                                                text = cleanedRawDescription,
                                                targetLang = descriptionTargetLang
                                            )
                                            isTranslatingDesc = false
                                            result.onSuccess { translated ->
                                                onTranslationSuccess(translated)
                                            }.onFailure {
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "Translation failed",
                                                    android.widget.Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                    }
                                }
                                .testTag(
                                    if (episodeIndex == 0) {
                                        "kanime_translate_desc_button"
                                    } else {
                                        "kanime_translate_desc_button_${episode.episodeNumber}"
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isTranslatingDesc) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    color = palette.textPrimary,
                                    strokeWidth = 1.8.dp
                                )
                            } else {
                                Icon(
                                    imageVector = appIcon(
                                        AppIconRole.TRANSLATE,
                                        isActive = isShowingTranslatedDesc
                                    ),
                                    contentDescription = if (isShowingTranslatedDesc) {
                                        "Show Original Description"
                                    } else {
                                        "Translate Description"
                                    },
                                    tint = if (isShowingTranslatedDesc) palette.textPrimary else palette.textSecondary,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                if (activeDescriptionText.isBlank()) {
                    Text(
                        text = "Description is not available",
                        color = palette.textMuted,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("kanime_desc_unavailable_${episode.episodeNumber}")
                    )
                } else {
                    val isRtlDesc = remember(activeDescriptionText, descriptionTargetLang, isShowingTranslatedDesc) {
                        val baseLang = descriptionTargetLang.trim().lowercase()
                            .substringBefore('-').substringBefore('_')
                        (isShowingTranslatedDesc && baseLang in KANIME_RTL_LANGS) || activeDescriptionText.any { ch ->
                            val dir = Character.getDirectionality(ch)
                            dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC ||
                                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_EMBEDDING ||
                                dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_OVERRIDE
                        }
                    }
                    val descLayoutDirection = if (isRtlDesc) LayoutDirection.Rtl else LayoutDirection.Ltr
                    val descTextStyle = remember(palette.textSecondary, isRtlDesc) {
                        TextStyle(
                            color = palette.textSecondary,
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                            textDirection = if (isRtlDesc) TextDirection.Rtl else TextDirection.Ltr,
                            textAlign = TextAlign.Start
                        )
                    }
                    val textMeasurer = rememberTextMeasurer()

                    CompositionLocalProvider(LocalLayoutDirection provides descLayoutDirection) {
                        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                            val maxWidthPx = constraints.maxWidth
                            val collapsedLayout = remember(activeDescriptionText, maxWidthPx, descTextStyle, descLayoutDirection) {
                                textMeasurer.measure(
                                    text = AnnotatedString(activeDescriptionText),
                                    style = descTextStyle,
                                    overflow = TextOverflow.Ellipsis,
                                    softWrap = true,
                                    maxLines = 3,
                                    layoutDirection = descLayoutDirection,
                                    constraints = Constraints(maxWidth = maxWidthPx)
                                )
                            }
                            val fullLayout = remember(activeDescriptionText, maxWidthPx, descTextStyle, descLayoutDirection) {
                                textMeasurer.measure(
                                    text = AnnotatedString(activeDescriptionText),
                                    style = descTextStyle,
                                    overflow = TextOverflow.Clip,
                                    softWrap = true,
                                    maxLines = Int.MAX_VALUE,
                                    layoutDirection = descLayoutDirection,
                                    constraints = Constraints(maxWidth = maxWidthPx)
                                )
                            }
                            val collapsedHeightPx = collapsedLayout.size.height
                            val expandedHeightPx = fullLayout.size.height.coerceAtLeast(collapsedHeightPx)
                            val canToggleDesc = fullLayout.lineCount > 3 || collapsedLayout.hasVisualOverflow

                            val animatedDescHeightPxState = animateIntAsState(
                                targetValue = if (isDescriptionExpanded) expandedHeightPx else collapsedHeightPx,
                                animationSpec = com.example.ui.components.AppMotion.DefaultIntSpec,
                                label = "kanime_desc_height_px_${episode.episodeNumber}"
                            )
                            val isAnimatingOrExpanded by remember(
                                isDescriptionExpanded,
                                collapsedHeightPx,
                                animatedDescHeightPxState
                            ) {
                                derivedStateOf {
                                    isDescriptionExpanded || animatedDescHeightPxState.value > collapsedHeightPx + 2
                                }
                            }

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (canToggleDesc) {
                                                Modifier
                                                    .clipToBounds()
                                                    .layout { measurable, constraints ->
                                                        val targetMaxH = if (isAnimatingOrExpanded) Int.MAX_VALUE else constraints.maxHeight
                                                        val placeable = measurable.measure(constraints.copy(maxHeight = targetMaxH))
                                                        val heightPx = animatedDescHeightPxState.value.coerceIn(0, placeable.height)
                                                        layout(placeable.width, heightPx) {
                                                            placeable.placeRelative(0, 0)
                                                        }
                                                    }
                                            } else {
                                                Modifier
                                            }
                                        )
                                ) {
                                    Text(
                                        text = activeDescriptionText,
                                        style = descTextStyle,
                                        maxLines = if (!canToggleDesc || isAnimatingOrExpanded) Int.MAX_VALUE else 3,
                                        overflow = if (!canToggleDesc || isAnimatingOrExpanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("kanime_desc_text_${episode.episodeNumber}")
                                    )
                                }

                                if (canToggleDesc || isDescriptionExpanded) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                        Text(
                                            text = if (isDescriptionExpanded) "Show Less" else "Show More...",
                                            color = accent,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier
                                                .clickable { isDescriptionExpanded = !isDescriptionExpanded }
                                                .padding(vertical = 4.dp)
                                                .testTag("kanime_desc_toggle_${episode.episodeNumber}")
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Gallery Section Header & 16:9 Card
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(EPISODE_GALLERY_HEADER_HEIGHT),
                contentAlignment = Alignment.CenterStart
            ) {
                if (isEpisodeMetadataPending) {
                    Box(
                        modifier = Modifier
                            .width(68.dp)
                            .height(17.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                } else {
                    Text(
                        text = "Gallery",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        ),
                        color = palette.textPrimary
                    )
                }
            }

            // 4. 16:9 Gallery Card with LinkCard-style Play button popup & Inline Video Player
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .vaultTopGlow(cornerRadius = EPISODE_CARD_RADIUS)
                    .clip(RoundedCornerShape(EPISODE_CARD_RADIUS))
                    .clipToBounds()
                    .testTag(if (episodeIndex == 0) "kanime_gallery_card" else "kanime_gallery_card_${episode.episodeNumber}"),
                shape = RoundedCornerShape(EPISODE_CARD_RADIUS),
                color = palette.cardBg
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            enabled = inlinePlayback == null && !isResolvingThisCard,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            handleGalleryTap()
                        }
                ) {
                    // Base Layer: Gallery Shots (hidden during inline video playback or stream resolution)
                    if (inlinePlayback == null && !isResolvingThisCard) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val zoom = coverZoomScaleState.value
                                    transformOrigin = TransformOrigin.Center
                                    scaleX = zoom
                                    scaleY = zoom
                                }
                        ) {
                            if (isLoading && shots.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(palette.cardBg)
                                        .sharedShimmerBackground()
                                )
                            } else if (shots.isEmpty()) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "No shots available",
                                        color = palette.textSecondary.copy(alpha = 0.7f),
                                        fontSize = 13.sp
                                    )
                                }
                            } else {
                                val pagerState = rememberPagerState(pageCount = { shots.size })

                                val galleryTransitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

                                // Lightweight single-item Gallery auto-scroll (2s interval) ONLY when this
                                // exact episode is the settled focused result and user is not interacting.
                                LaunchedEffect(
                                    isAutoScrollGalleryActive,
                                    shots,
                                    pagerState,
                                    isOverlayActive,
                                    inlinePlayback,
                                    isResolvingThisCard
                                ) {
                                    if (!isAutoScrollGalleryActive ||
                                        shots.size <= 1 ||
                                        isOverlayActive ||
                                        isResolvingThisCard
                                    ) {
                                        return@LaunchedEffect
                                    }
                                    while (true) {
                                        com.example.ui.components.awaitScreenTransitionSettled(galleryTransitionSettledState)
                                        if (pagerState.isScrollInProgress) {
                                            snapshotFlow { pagerState.isScrollInProgress }.first { !it }
                                        }
                                        delay(2000L)
                                        if (galleryTransitionSettledState.value && !pagerState.isScrollInProgress && !isOverlayActive) {
                                            val nextPage = (pagerState.currentPage + 1) % shots.size
                                            pagerState.animateScrollToPage(
                                                page = nextPage,
                                                animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec
                                            )
                                        }
                                    }
                                }

                                HorizontalPager(
                                    state = pagerState,
                                    beyondViewportPageCount = 1,
                                    userScrollEnabled = !isOverlayActive,
                                    flingBehavior = PagerDefaults.flingBehavior(state = pagerState),
                                    modifier = Modifier.fillMaxSize()
                                ) { pageIndex ->
                                    val imgUrl = shots[pageIndex]
                                    var isImageLoaded by remember(imgUrl) { mutableStateOf(false) }
                                    var isImageError by remember(imgUrl) { mutableStateOf(false) }

                                    val imageAlphaState = animateFloatAsState(
                                        targetValue = if (isImageLoaded && !isImageError) 1f else 0f,
                                        animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                                        label = "kanime_gallery_alpha_${episode.episodeNumber}_$pageIndex"
                                    )
                                    val showShimmerOverlay by remember(imageAlphaState) {
                                        derivedStateOf { imageAlphaState.value < 0.99f }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("kanime_gallery_item_${episode.episodeNumber}_$pageIndex"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (showShimmerOverlay && !isImageError) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .graphicsLayer { alpha = 1f - imageAlphaState.value }
                                                    .background(palette.cardBg)
                                                    .sharedShimmerBackground()
                                            )
                                        }

                                        if (!isImageError) {
                                            val shotRequest = remember(imgUrl, context) {
                                                ImageRequest.Builder(context)
                                                    .data(imgUrl)
                                                    .size(800, 450)
                                                    .precision(coil.size.Precision.INEXACT)
                                                    .allowHardware(true)
                                                    .crossfade(false)
                                                    .build()
                                            }
                                            AsyncImage(
                                                model = shotRequest,
                                                contentDescription = "Episode ${episode.episodeNumber} shot ${pageIndex + 1}",
                                                contentScale = ContentScale.Crop,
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
                                                    .graphicsLayer { alpha = imageAlphaState.value }
                                                    .privacyImageBlur(isBetaTest)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = appIcon(AppIconRole.IMAGE),
                                                contentDescription = "Gallery Image Error",
                                                tint = palette.textSecondary.copy(alpha = 0.35f),
                                                modifier = Modifier.size(32.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // LinkCard-style Scrim & Pop-up Play Button Layer (when not playing inline video)
                    if (inlinePlayback == null && !isResolvingThisCard && isOverlayVisible) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = menuProgressState.value }
                                .background(VaultScrims.Overlay)
                                .clickable(
                                    enabled = isOverlayActive,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    handleGalleryTap()
                                }
                        )

                        CompositionLocalProvider(
                            LocalActionsInteractive provides isOverlayActive,
                            LocalActionMenuProgress provides (if (isOverlayActive) 1f else 0f),
                            LocalActionButtonPressed provides { pressed -> isPlayButtonPressed = pressed }
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                ActionCircleButton(
                                    label = "Play",
                                    color = accent,
                                    onClick = onPlayEpisode,
                                    iconVector = appIcon(AppIconRole.PLAY),
                                    modifier = Modifier
                                        .staggeredActionEntrance(
                                            progress = if (isOverlayActive) 1f else 0f,
                                            indexFromLeft = 0,
                                            totalItems = 1
                                        )
                                        .testTag(
                                            if (episodeIndex == 0) "kanime_watch_episode_button"
                                            else "kanime_watch_episode_button_${episode.episodeNumber}"
                                        )
                                )
                            }
                        }
                    }

                    // Inline Video Player Layer inside the Gallery Card
                    if (inlinePlayback != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = inlinePlayerAlphaState.value }
                        ) {
                            InlineCardPlayer(
                                title = inlinePlayback.title,
                                qualities = inlinePlayback.qualities,
                                subtitles = inlinePlayback.subtitles,
                                defaultHeaders = inlinePlayback.headers,
                                initialPositionMs = inlinePlayback.initialPositionMs,
                                exoPlayer = exoPlayer,
                                enableGestures = enableVideoPlayerGestures,
                                lockInlinePortrait = lockInlinePlayerPortrait,
                                onClose = onCloseInlineVideo,
                                onFullscreen = onFullscreenInlineVideo,
                                onFullscreenWithMode = onFullscreenInlineVideoWithMode,
                                onEnterPip = onEnterPipInlineVideo,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    // Inline Resolution & Progress Overlay inside the Gallery Card
                    if (isResolvingThisCard && resolvingStatus != null) {
                        com.example.ui.components.InlineResolutionOverlay(
                            statusText = resolvingStatus,
                            onStopClick = onCancelResolution
                        )
                    } else if (isResolvingThisCard && resolutionError != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(palette.surface)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(20.dp)
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.ERROR),
                                    contentDescription = "Resolution Error",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(36.dp)
                                )
                                Text(
                                    text = resolutionError,
                                    color = palette.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 16.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Button(
                                    onClick = onDismissResolutionError,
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
        }

        // Subtle divider between episodes when multiple episodes exist
        if (episodeIndex < totalEpisodes - 1) {
            HorizontalDivider(
                modifier = Modifier.padding(top = 8.dp),
                thickness = 1.dp,
                color = palette.textSecondary.copy(alpha = 0.12f)
            )
        }
    }
}
