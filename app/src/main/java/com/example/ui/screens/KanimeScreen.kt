package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.example.ui.ScreenState
import com.example.ui.components.scrollToTopAndReset
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.network.KanimeSortOrder
import com.example.network.KstreamMediaItem
import com.example.ui.MainViewModel
import com.example.ui.components.AppTophead
import com.example.ui.components.LocalCardEdgeEffectEnabled
import com.example.ui.components.NavIconType
import com.example.ui.components.cardEdgeEffect
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur

internal const val KANIME_POSTER_ASPECT_RATIO = 268f / 394f
internal val KANIME_POSTER_CORNER_RADIUS = 12.dp
internal val KANIME_POSTER_TITLE_GAP = 6.dp
internal val KANIME_POSTER_TITLE_SLOT_HEIGHT = 20.dp
private val KANIME_CAROUSEL_CARD_WIDTH = 134.dp

internal fun KanimeSortOrder.iconRole(): AppIconRole = when (this) {
    KanimeSortOrder.RECENTLY_UPLOADED -> AppIconRole.UPLOAD
    KanimeSortOrder.RECENTLY_RELEASED -> AppIconRole.CALENDAR
    KanimeSortOrder.OLDEST_UPLOADS -> AppIconRole.HISTORY
    KanimeSortOrder.OLDEST_RELEASES -> AppIconRole.COMPRESS
    KanimeSortOrder.VIEW_COUNT -> AppIconRole.VISIBILITY
    KanimeSortOrder.AZ -> AppIconRole.SORT_ASC
    KanimeSortOrder.ZA -> AppIconRole.SORT_DESC
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KanimeScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    val currentScreen by viewModel.screenState.collectAsStateWithLifecycle()
    val isKanimeActive = currentScreen is ScreenState.Kanime

    val catalogStates by viewModel.kanimeCatalogStates.collectAsStateWithLifecycle()
    val searchFeed by viewModel.kanimeFeed.collectAsStateWithLifecycle()
    val isSearchLoading by viewModel.isKanimeLoading.collectAsStateWithLifecycle()
    val isSearchLoadingMore by viewModel.isKanimeLoadingMore.collectAsStateWithLifecycle()
    val searchError by viewModel.kanimeError.collectAsStateWithLifecycle()
    val searchCanLoadMore by viewModel.kanimeCanLoadMore.collectAsStateWithLifecycle()
    val currentSearchQuery by viewModel.kanimeSearchQuery.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val savedKanimeKeys by viewModel.savedKanimeKeys.collectAsStateWithLifecycle()

    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchInput by rememberSaveable { mutableStateOf(currentSearchQuery) }
    var isManualRefreshing by remember { mutableStateOf(false) }
    var hasRequestedInitialLoad by rememberSaveable { mutableStateOf(false) }
    var quickActionItem by remember { mutableStateOf<KstreamMediaItem?>(null) }

    LaunchedEffect(currentSearchQuery) {
        searchInput = currentSearchQuery
    }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current
    val latestCatalogStates by rememberUpdatedState(catalogStates)

    // Lazy-load Kanime catalogues on first visit or when returning to completely empty/idle catalogues
    LaunchedEffect(isKanimeActive) {
        if (isKanimeActive) {
            val allEmptyAndIdle = KanimeSortOrder.entries.all { order ->
                val feedState = latestCatalogStates[order]
                feedState == null || (feedState.items.isEmpty() && !feedState.isLoading)
            }
            if (!hasRequestedInitialLoad || allEmptyAndIdle) {
                com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
                hasRequestedInitialLoad = true
                viewModel.loadAllKanimeCatalogs(forceRefresh = false)
            }
        }
    }

    val anyCatalogLoading = remember(catalogStates) {
        KanimeSortOrder.entries.any { catalogStates[it]?.isLoading == true }
    }
    LaunchedEffect(isManualRefreshing, anyCatalogLoading) {
        if (isManualRefreshing && !anyCatalogLoading) {
            isManualRefreshing = false
        }
    }

    // Handle back button strictly when Kanime tab is active
    com.example.ui.components.SafeScreenBackHandler(
        enabled = isKanimeActive && (isSearchExpanded || currentSearchQuery.isNotEmpty())
    ) {
        if (isSearchExpanded) {
            isSearchExpanded = false
            searchInput = currentSearchQuery
        } else if (currentSearchQuery.isNotEmpty()) {
            searchInput = ""
            viewModel.setKanimeSearchQuery("")
        }
    }

    val isSearchMode = currentSearchQuery.isNotBlank()
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomBarClearancePadding = 108.dp + navBottomPadding

    val verticalScrollKey = "kanime_catalogs_vertical"
    val verticalListState = com.example.ui.components.rememberRestorableLazyListState(
        scrollKey = verticalScrollKey,
        viewModel = viewModel,
        itemCount = KanimeSortOrder.entries.size
    )

    val searchScrollKey = "kanime_search_grid"
    val searchGridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = searchScrollKey,
        viewModel = viewModel,
        itemCount = searchFeed.size,
        isLoading = isSearchLoading,
        resetKey = currentSearchQuery.trim().lowercase()
    )

    val latestSearchQuery by rememberUpdatedState(currentSearchQuery)
    LaunchedEffect(Unit) {
        viewModel.scrollToTopEvents.collect { targetTab ->
            if (targetTab == "kanime") {
                if (isSearchExpanded) {
                    isSearchExpanded = false
                    searchInput = latestSearchQuery
                } else if (viewModel.kanimeSearchQuery.value.isNotBlank()) {
                    searchGridState.scrollToTopAndReset(searchScrollKey, viewModel)
                } else {
                    verticalListState.scrollToTopAndReset(verticalScrollKey, viewModel)
                }
            }
        }
    }

    val isAnyKanimeSkeletonVisible = if (isSearchMode) {
        (isSearchLoading && searchFeed.isEmpty()) || isSearchLoadingMore
    } else {
        !hasRequestedInitialLoad || KanimeSortOrder.entries.any { order ->
            val state = catalogStates[order]
            state == null || (state.isLoading && state.items.isEmpty()) || state.isLoadingMore
        }
    }
    val wavePhaseState = rememberHomeSkeletonWavePhase(active = isAnyKanimeSkeletonVisible)
    val phaseProvider: () -> Float = remember(wavePhaseState) {
        { wavePhaseState.value }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            AppTophead(
                title = if (isSearchMode) "Kanime: \"$currentSearchQuery\"" else "Kanime",
                navIconType = NavIconType.NONE,
                searchQuery = searchInput,
                onSearchQueryChange = { newText ->
                    searchInput = newText
                    if (!isSearchExpanded && newText.isEmpty() && currentSearchQuery.isNotEmpty()) {
                        viewModel.setKanimeSearchQuery("")
                    }
                },
                isSearchExpanded = isSearchExpanded,
                onSearchExpandedChange = { expanded ->
                    isSearchExpanded = expanded
                    if (!expanded && searchInput.isEmpty() && currentSearchQuery.isNotEmpty()) {
                        viewModel.setKanimeSearchQuery("")
                    }
                },
                searchPlaceholder = "Search Kanime...",
                searchTestTag = "kanime_header_search_input",
                onSearchSubmit = {
                    isSearchExpanded = false
                    viewModel.setKanimeSearchQuery(searchInput)
                },
                enableBackHandler = false,
                showBorder = false,
                actions = {
                    if (isSearchMode) {
                        com.example.ui.components.HeaderActionIconButton(
                            onClick = {
                                searchInput = ""
                                viewModel.setKanimeSearchQuery("")
                            },
                            modifier = Modifier.testTag("kanime_clear_active_search_button")
                        ) { iconSize, _ ->
                            Icon(
                                imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                                contentDescription = "Clear active search",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(iconSize)
                            )
                        }
                    }

                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { viewModel.navigateTo(ScreenState.Manhwa) },
                        openIconSize = 22.dp,
                        modifier = Modifier.testTag("kanime_manhwa_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.BOOK_OPEN),
                            contentDescription = "Manhwa",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { viewModel.navigateTo(ScreenState.KanimeHistory) },
                        openIconSize = 23.dp,
                        modifier = Modifier.testTag("kanime_history_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.HISTORY),
                            contentDescription = "Kanime History",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { viewModel.navigateTo(ScreenState.KanimeSaved) },
                        openIconSize = 21.5.dp,
                        modifier = Modifier.testTag("kanime_saved_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.BOOKMARK),
                            contentDescription = "Saved Kanime",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    com.example.ui.components.TopheadSearchActionButton(
                        isExpanded = isSearchExpanded || isSearchMode,
                        onToggle = {
                            if (isSearchExpanded) {
                                isSearchExpanded = false
                                searchInput = currentSearchQuery
                            } else {
                                isSearchExpanded = true
                            }
                        },
                        contentDescription = "Search Kanime",
                        testTag = "kanime_search_action_button"
                    )
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            // Catalogues Carousels Feed (visible when not searching)
            AnimatedVisibility(
                visible = !isSearchMode,
                enter = com.example.ui.components.AppMotion.DefaultFadeIn,
                exit = com.example.ui.components.AppMotion.DefaultFadeOut
            ) {
                val pullRefreshState = rememberPullToRefreshState()
                PullToRefreshBox(
                    state = pullRefreshState,
                    isRefreshing = isManualRefreshing,
                    onRefresh = {
                        isManualRefreshing = true
                        viewModel.loadAllKanimeCatalogs(forceRefresh = true)
                    },
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullRefreshState,
                            isRefreshing = isManualRefreshing,
                            containerColor = palette.dialogBg,
                            color = accent,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        state = verticalListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("kanime_catalog_list"),
                        contentPadding = PaddingValues(
                            top = 12.dp,
                            bottom = bottomBarClearancePadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(24.dp)
                    ) {
                        itemsIndexed(
                            items = KanimeSortOrder.entries,
                            key = { _, it -> it.name }
                        ) { rowIndex, order ->
                            val state = catalogStates[order]
                                ?: MainViewModel.KanimeCatalogFeedState(isLoading = true)
                            val rowScrollKey = "kanime_catalog_row_${order.name}"

                            KanimeCatalogCarouselSection(
                                order = order,
                                state = state,
                                rowIndex = rowIndex,
                                phaseProvider = phaseProvider,
                                showCatalogIcons = settings.showKanimeCatalogIcons,
                                onHeaderClick = { viewModel.openKanimeCatalog(order) },
                                onItemClick = { item -> viewModel.openKanimeItem(item) },
                                onItemLongClick = { item ->
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    quickActionItem = item
                                },
                                onLoadMore = { viewModel.loadMoreKanimeCatalog(order) },
                                onRetry = { viewModel.loadKanimeCatalog(order = order, forceRefresh = true) },
                                initialScroll = viewModel.getScrollPosition(rowScrollKey),
                                onSaveScroll = { idx, off ->
                                    viewModel.saveScrollPosition(rowScrollKey, idx, off)
                                }
                            )
                        }
                    }
                }
            }

            // Search Results 2-Column Grid (visible when a search query is active)
            AnimatedVisibility(
                visible = isSearchMode,
                enter = com.example.ui.components.AppMotion.DefaultFadeIn,
                exit = com.example.ui.components.AppMotion.DefaultFadeOut
            ) {
                val shouldLoadMoreSearch by remember(
                    searchGridState,
                    searchFeed.size,
                    searchCanLoadMore,
                    isSearchLoading,
                    isSearchLoadingMore
                ) {
                    derivedStateOf {
                        if (!searchCanLoadMore || isSearchLoading || isSearchLoadingMore || searchFeed.isEmpty()) {
                            false
                        } else {
                            val totalItems = searchGridState.layoutInfo.totalItemsCount
                            val lastVisibleIndex = searchGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                            totalItems > 0 && lastVisibleIndex >= totalItems - 4
                        }
                    }
                }

                LaunchedEffect(shouldLoadMoreSearch) {
                    if (shouldLoadMoreSearch) {
                        viewModel.loadMoreKanime()
                    }
                }

                when {
                    isSearchLoading && searchFeed.isEmpty() -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            userScrollEnabled = false,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("kanime_search_skeleton_grid"),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 12.dp,
                                bottom = bottomBarClearancePadding
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(6, key = { "kanime_search_skel_$it" }) { cardIdx ->
                                KanimePosterCardSkeleton(
                                    modifier = Modifier.fillMaxWidth(),
                                    cardIndex = cardIdx,
                                    phaseProvider = phaseProvider,
                                    staggerIndex = cardIdx
                                )
                            }
                        }
                    }

                    searchError != null && searchFeed.isEmpty() -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            userScrollEnabled = false,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("kanime_search_failed_grid"),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 12.dp,
                                bottom = bottomBarClearancePadding
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(4, key = { "kanime_search_failed_$it" }) { cardIdx ->
                                KanimeFailedPlaceholderCard(
                                    catalogTitle = "Search results",
                                    onClick = { viewModel.loadKanimeFeed(forceRefresh = true) },
                                    cardIndex = cardIdx,
                                    errorMessage = searchError,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("kanime_search_failed_card_$cardIdx")
                                )
                            }
                        }
                    }

                    searchFeed.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No results found for \"$currentSearchQuery\"",
                                color = palette.textSecondary,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            state = searchGridState,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("kanime_search_results_grid"),
                            contentPadding = PaddingValues(
                                start = 12.dp,
                                end = 12.dp,
                                top = 12.dp,
                                bottom = bottomBarClearancePadding
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(searchFeed, key = { it.id }) { item ->
                                KanimeCleanPosterCard(
                                    item = item,
                                    onClick = { viewModel.openKanimeItem(item) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        quickActionItem = item
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateItem(
                                            fadeInSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                                            fadeOutSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                                            placementSpec = com.example.ui.components.AppMotion.DefaultIntOffsetSpec
                                        )
                                )
                            }

                            if (isSearchLoadingMore) {
                                val trailingCount = if (searchFeed.size % 2 == 0) 2 else 3
                                items(trailingCount, key = { "kanime_search_more_skel_$it" }) { idx ->
                                    KanimePosterCardSkeleton(
                                        modifier = Modifier.fillMaxWidth(),
                                        cardIndex = idx,
                                        phaseProvider = phaseProvider,
                                        staggerIndex = idx
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    quickActionItem?.let { targetItem ->
        val isSaved = remember(targetItem, savedKanimeKeys) {
            viewModel.isKanimeSaved(targetItem)
        }
        KanimeItemQuickActionsBottomSheet(
            item = targetItem,
            isSaved = isSaved,
            onOpenEpisodes = {
                quickActionItem = null
                viewModel.openKanimeItem(targetItem)
            },
            onToggleSave = {
                val nowSaved = viewModel.toggleSaveKanime(targetItem)
                quickActionItem = null
                android.widget.Toast.makeText(
                    context,
                    if (nowSaved) "Saved to Kanime" else "Removed from Saved",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            },
            onDismissRequest = { quickActionItem = null }
        )
    }
}

@Composable
private fun KanimeCatalogCarouselSection(
    order: KanimeSortOrder,
    state: MainViewModel.KanimeCatalogFeedState,
    rowIndex: Int,
    phaseProvider: () -> Float,
    showCatalogIcons: Boolean,
    onHeaderClick: () -> Unit,
    onItemClick: (KstreamMediaItem) -> Unit,
    onItemLongClick: (KstreamMediaItem) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    initialScroll: Pair<Int, Int>,
    onSaveScroll: (Int, Int) -> Unit
) {
    val palette = LocalVaultPalette.current
    val sectionTag = "kanime_section_${order.name.lowercase()}"

    val rowState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialScroll.first,
        initialFirstVisibleItemScrollOffset = initialScroll.second
    )
    val latestOnSaveScroll by rememberUpdatedState(onSaveScroll)
    val latestItemsSize by rememberUpdatedState(state.items.size)
    val latestIsLoading by rememberUpdatedState(state.isLoading)
    var restoredOrder by remember { mutableStateOf<KanimeSortOrder?>(null) }

    LaunchedEffect(order, state.items.isNotEmpty(), state.isLoading) {
        if (restoredOrder != order && !state.isLoading && state.items.isNotEmpty()) {
            val clampedIdx = initialScroll.first.coerceIn(0, state.items.lastIndex)
            val clampedOff = if (clampedIdx == initialScroll.first) initialScroll.second.coerceAtLeast(0) else 0
            if (rowState.firstVisibleItemIndex != clampedIdx ||
                rowState.firstVisibleItemScrollOffset != clampedOff
            ) {
                runCatching { rowState.scrollToItem(clampedIdx, clampedOff) }
            }
            restoredOrder = order
        }
    }

    LaunchedEffect(rowState, order, restoredOrder == order, state.isLoading, state.items.isNotEmpty()) {
        if (restoredOrder == order && !state.isLoading && state.items.isNotEmpty()) {
            snapshotFlow {
                val idx = rowState.firstVisibleItemIndex
                val off = if (rowState.isScrollInProgress) {
                    (rowState.firstVisibleItemScrollOffset / 32) * 32
                } else {
                    rowState.firstVisibleItemScrollOffset
                }
                idx to off
            }.distinctUntilChanged().collect { (index, offset) ->
                if (!latestIsLoading && latestItemsSize > 0) {
                    latestOnSaveScroll(index, offset)
                }
            }
        }
    }

    DisposableEffect(order) {
        onDispose {
            if (restoredOrder == order && !latestIsLoading && latestItemsSize > 0) {
                latestOnSaveScroll(rowState.firstVisibleItemIndex, rowState.firstVisibleItemScrollOffset)
            }
        }
    }

    val shouldTriggerLoadMore by remember(
        rowState,
        state.items.size,
        state.canLoadMore,
        state.isLoading,
        state.isLoadingMore
    ) {
        derivedStateOf {
            if (!state.canLoadMore || state.isLoading || state.isLoadingMore || state.items.isEmpty()) {
                false
            } else {
                val lastVisible = rowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (state.items.size - 3).coerceAtLeast(0)
            }
        }
    }

    LaunchedEffect(shouldTriggerLoadMore) {
        if (shouldTriggerLoadMore) {
            onLoadMore()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(sectionTag),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Section Header (fixed 48dp height; real title stays visible while cards shimmer below)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(start = 16.dp, end = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clickable(onClick = onHeaderClick),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showCatalogIcons) {
                    Icon(
                        imageVector = appIcon(order.iconRole()),
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier
                            .size(18.dp)
                            .testTag("${sectionTag}_icon")
                    )
                }
                Text(
                    text = order.displayName,
                    color = palette.textPrimary,
                    fontSize = 18.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onHeaderClick)
                    .testTag("${sectionTag}_header_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(palette.textPrimary.copy(alpha = 0.08f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.CHEVRON_FORWARD),
                        contentDescription = "View all ${order.displayName}",
                        tint = palette.textPrimary.copy(alpha = 0.85f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }

        // Prevent frame-0 flash of offline placeholder before initial catalog fetch triggers
        var hasCompletedInitialCheck by remember(order) {
            mutableStateOf(state.items.isNotEmpty() || state.error != null)
        }
        LaunchedEffect(state.isLoading, state.items.size, state.error) {
            if (state.isLoading || state.items.isNotEmpty() || state.error != null) {
                if (!state.isLoading) hasCompletedInitialCheck = true
            } else {
                delay(280L)
                hasCompletedInitialCheck = true
            }
        }

        val carouselVisualState = when {
            (state.isLoading || !hasCompletedInitialCheck) && state.items.isEmpty() -> 0
            state.items.isEmpty() -> 1
            else -> 2
        }

        Crossfade(
            targetState = carouselVisualState,
            animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
            label = "${sectionTag}_content_fade"
        ) { visualState ->
            when (visualState) {
                0 -> {
                    LazyRow(
                        userScrollEnabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${sectionTag}_skeleton_row"),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(5, key = { "${sectionTag}_skeleton_$it" }) { cardIdx ->
                            KanimePosterCardSkeleton(
                                modifier = Modifier.width(KANIME_CAROUSEL_CARD_WIDTH),
                                cardIndex = cardIdx,
                                phaseProvider = phaseProvider,
                                staggerIndex = rowIndex + cardIdx
                            )
                        }
                    }
                }

                1 -> {
                    LazyRow(
                        userScrollEnabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${sectionTag}_failed_row"),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(5, key = { "${sectionTag}_failed_$it" }) { cardIdx ->
                            KanimeFailedPlaceholderCard(
                                catalogTitle = order.displayName,
                                onClick = onRetry,
                                cardIndex = cardIdx,
                                errorMessage = state.error,
                                modifier = Modifier
                                    .width(KANIME_CAROUSEL_CARD_WIDTH)
                                    .testTag("${sectionTag}_failed_card_$cardIdx")
                            )
                        }
                    }
                }

                else -> {
                    LazyRow(
                        state = rowState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${sectionTag}_row"),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(state.items, key = { it.id }) { item ->
                            KanimeCleanPosterCard(
                                item = item,
                                onClick = { onItemClick(item) },
                                onLongClick = { onItemLongClick(item) },
                                modifier = Modifier.width(KANIME_CAROUSEL_CARD_WIDTH)
                            )
                        }

                        if (state.isLoadingMore) {
                            item(key = "${sectionTag}_loading_more") {
                                KanimePosterCardSkeleton(
                                    modifier = Modifier.width(KANIME_CAROUSEL_CARD_WIDTH),
                                    phaseProvider = phaseProvider,
                                    staggerIndex = rowIndex + state.items.size
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Clean Poster Card:
 * Poster image matching the 268:394 portrait ratio with draw-phase sharedShimmerBackground,
 * optional Edge Effect highlight, and single-line title below the card.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun KanimeCleanPosterCard(
    item: KstreamMediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null
) {
    val palette = LocalVaultPalette.current
    val context = LocalContext.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val edgeEffectEnabled = LocalCardEdgeEffectEnabled.current

    var isImageLoaded by remember(item.posterUrl) { mutableStateOf(false) }
    var isImageError by remember(item.posterUrl) { mutableStateOf(false) }

    val imageAlphaState = animateFloatAsState(
        targetValue = if (isImageLoaded && !isImageError) 1f else 0f,
        animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
        label = "poster_alpha"
    )
    val showShimmerOverlay by remember(imageAlphaState) {
        derivedStateOf { imageAlphaState.value < 0.99f }
    }

    Column(
        modifier = modifier
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                } else {
                    Modifier.clickable(onClick = onClick)
                }
            )
            .testTag("kanime_poster_card_${item.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(KANIME_POSTER_ASPECT_RATIO)
                .clip(RoundedCornerShape(KANIME_POSTER_CORNER_RADIUS))
                .background(palette.cardBg)
                .cardEdgeEffect(enabled = edgeEffectEnabled, cornerRadiusDp = 12f),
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
                val posterRequest = remember(item.posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(item.posterUrl)
                        .size(540, 800)
                        .precision(coil.size.Precision.INEXACT)
                        .allowHardware(true)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = posterRequest,
                    contentDescription = item.title,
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
                    modifier = Modifier.size(36.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(KANIME_POSTER_TITLE_GAP))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(KANIME_POSTER_TITLE_SLOT_HEIGHT),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = item.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = palette.textPrimary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
internal fun KanimePosterCardSkeleton(
    modifier: Modifier = Modifier,
    cardIndex: Int = 0,
    phaseProvider: (() -> Float)? = null,
    staggerIndex: Int = cardIndex
) {
    val palette = LocalVaultPalette.current
    val (baseColor, highlightColor) = rememberHomeShimmerColors()
    val posterShape = remember { RoundedCornerShape(KANIME_POSTER_CORNER_RADIUS) }
    val titleWidthFraction = remember(cardIndex) {
        when (cardIndex % 4) {
            0 -> 0.78f
            1 -> 0.62f
            2 -> 0.84f
            else -> 0.68f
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
        Modifier.sharedShimmerBackground()
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(KANIME_POSTER_ASPECT_RATIO)
                .clip(posterShape)
                .background(palette.cardBg)
                .then(shimmerFillModifier)
        )
        Spacer(modifier = Modifier.height(KANIME_POSTER_TITLE_GAP))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(KANIME_POSTER_TITLE_SLOT_HEIGHT),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(titleWidthFraction)
                    .height(12.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.cardBg)
                    .then(shimmerFillModifier)
            )
        }
    }
}

/**
 * Calm offline/failure placeholder card matching exact Kanime poster geometry,
 * with a concise status hint on the leading card and ripple tap-to-retry.
 */
@Composable
internal fun KanimeFailedPlaceholderCard(
    catalogTitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardIndex: Int = 0,
    errorMessage: String? = null
) {
    val palette = LocalVaultPalette.current
    val isLight = palette.name.equals("light", ignoreCase = true)
    val posterShape = remember { RoundedCornerShape(KANIME_POSTER_CORNER_RADIUS) }
    val titleWidthFraction = remember(cardIndex) {
        when (cardIndex % 4) {
            0 -> 0.78f
            1 -> 0.62f
            2 -> 0.84f
            else -> 0.68f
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
            msg.contains("no internet", ignoreCase = true) ||
                msg.contains("offline", ignoreCase = true) ||
                msg.contains("network", ignoreCase = true) ->
                "No internet · Tap to retry"
            msg.isNotBlank() -> "Unavailable · Tap to retry"
            else -> "Tap to reload"
        }
    }

    Column(
        modifier = modifier
            .clip(posterShape)
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(KANIME_POSTER_ASPECT_RATIO)
                .clip(posterShape)
                .background(palette.cardBg)
                .background(staticFillColor)
                .padding(horizontal = 10.dp),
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
                    modifier = Modifier.size(26.dp)
                )
                if (cardIndex == 0) {
                    Text(
                        text = hintLabel,
                        color = iconTint,
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(KANIME_POSTER_TITLE_GAP))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(KANIME_POSTER_TITLE_SLOT_HEIGHT),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(titleWidthFraction)
                    .height(12.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(palette.cardBg)
                    .background(staticFillColor)
            )
        }
    }
}
