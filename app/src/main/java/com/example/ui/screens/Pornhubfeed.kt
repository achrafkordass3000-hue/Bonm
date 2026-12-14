package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.example.network.PornhubFeedSort
import com.example.network.PornhubFeedTimeFilter
import com.example.network.PornhubScraper
import com.example.network.StashScene
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.AppTophead
import com.example.ui.components.GroupedCard
import com.example.ui.components.LocalBottomSheetDismiss
import com.example.ui.components.NavIconType
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsExpandableVisibility
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.ShimmerBrush
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Full-screen live Pornhub Website Feed screen styled 1:1 after Actor.kt.
 *
 * Displays Pornhub's real website feed using Pornhub's exact server-side ordering, session cookies,
 * official website sort modes (Recommended, Featured Recently, Hottest, Most Viewed, Top Rated,
 * Newest, Longest) + official Time Period filters (Today, This Week, This Month, This Year, All Time),
 * live Pornhub site search, and true infinite scroll pagination.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PornhubFeedScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    val currentSort by viewModel.pornhubFeedSort.collectAsStateWithLifecycle()
    val currentTimeFilter by viewModel.pornhubFeedTimeFilter.collectAsStateWithLifecycle()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var debouncedSearchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var activeSwipeTrailerCardId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            debouncedSearchQuery = ""
        } else if (trimmed != debouncedSearchQuery) {
            delay(380L)
            debouncedSearchQuery = trimmed
        }
    }

    val effectiveTimeKey = if (currentSort.supportsTimeFilter) currentTimeFilter.name else "NONE"
    val feedCacheKey = remember(currentSort, effectiveTimeKey, debouncedSearchQuery) {
        "ph_web_feed_${currentSort.name}_${effectiveTimeKey}_${debouncedSearchQuery.lowercase()}"
    }
    val scrollKey = remember(feedCacheKey) { "pornhub_web_feed_grid_$feedCacheKey" }
    val initialCache = remember(feedCacheKey) { viewModel.getPornhubFeedCache(feedCacheKey) }

    var scenes by remember(feedCacheKey) {
        mutableStateOf<List<StashScene>>(initialCache?.scenes ?: emptyList())
    }
    var currentPage by remember(feedCacheKey) {
        mutableIntStateOf(initialCache?.currentPage ?: 1)
    }
    var canLoadMore by remember(feedCacheKey) {
        mutableStateOf(initialCache?.canLoadMore ?: false)
    }
    var isLoading by remember(feedCacheKey) {
        mutableStateOf(initialCache == null || initialCache.scenes.isEmpty())
    }
    var isLoadingMore by remember(feedCacheKey) { mutableStateOf(false) }
    var isFetchingPage by remember(feedCacheKey) { mutableStateOf(false) }
    var errorMessage by remember(feedCacheKey) { mutableStateOf<String?>(null) }
    var loadMoreError by remember(feedCacheKey) { mutableStateOf<String?>(null) }
    var lastRequestedNextPage by remember(feedCacheKey) {
        mutableIntStateOf(initialCache?.currentPage ?: 1)
    }

    var activeLoadJob by remember { mutableStateOf<Job?>(null) }
    var activeRequestToken by remember { mutableIntStateOf(0) }

    suspend fun loadPage(
        targetSort: PornhubFeedSort,
        targetTimeFilter: PornhubFeedTimeFilter,
        targetQuery: String,
        targetCacheKey: String,
        startPage: Int,
        append: Boolean,
        requestToken: Int
    ) {
        isFetchingPage = true
        if (append) {
            isLoadingMore = true
            loadMoreError = null
        } else {
            isLoading = true
            errorMessage = null
            loadMoreError = null
            lastRequestedNextPage = 1
        }

        try {
            val pageData = PornhubScraper.fetchMainWebsiteFeed(
                sort = targetSort,
                timeFilter = targetTimeFilter,
                page = startPage,
                searchQuery = targetQuery
            )
            currentCoroutineContext().ensureActive()
            if (requestToken != activeRequestToken || targetCacheKey != feedCacheKey) return

            val fetched = pageData.items
                .map { viewModel.mapPornhubItemToStashScene(it) }
                .distinctBy { it.id }

            // Strictly preserve Pornhub's exact server-side ordering
            val previousSize = if (append) scenes.size else 0
            val accumulated = if (append) {
                (scenes + fetched).distinctBy { it.id }
            } else {
                fetched
            }
            val addedCount = if (append) accumulated.size - previousSize else accumulated.size

            scenes = accumulated
            currentPage = startPage
            lastRequestedNextPage = startPage
            canLoadMore = pageData.hasNextPage && fetched.isNotEmpty() && (!append || addedCount > 0)

            if (!append && accumulated.isEmpty()) {
                errorMessage = if (targetQuery.isNotBlank()) {
                    "No Pornhub videos found for \"$targetQuery\""
                } else {
                    "No videos returned from Pornhub right now"
                }
            }

            viewModel.putPornhubFeedCache(
                targetCacheKey,
                MainViewModel.PornhubFeedCacheEntry(
                    scenes = accumulated,
                    currentPage = startPage,
                    canLoadMore = canLoadMore,
                    sort = targetSort,
                    timeFilter = targetTimeFilter,
                    searchQuery = targetQuery
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (requestToken != activeRequestToken) return
            if (!append && scenes.isEmpty()) {
                errorMessage = e.localizedMessage ?: "Failed to load Pornhub feed"
            } else if (append) {
                loadMoreError = e.localizedMessage ?: "Couldn't load more videos"
            }
        } finally {
            if (requestToken == activeRequestToken) {
                if (lastRequestedNextPage > currentPage) {
                    lastRequestedNextPage = currentPage
                }
                isLoading = false
                isLoadingMore = false
                isFetchingPage = false
            }
        }
    }

    fun launchFreshLoad(forceReload: Boolean = false) {
        val targetSort = currentSort
        val targetTime = currentTimeFilter
        val targetQuery = debouncedSearchQuery
        val targetKey = feedCacheKey

        activeLoadJob?.cancel()
        val token = activeRequestToken + 1
        activeRequestToken = token

        if (forceReload) {
            viewModel.clearPornhubFeedCache(targetKey)
            activeSwipeTrailerCardId = null
        } else {
            val cached = viewModel.getPornhubFeedCache(targetKey)
            if (cached != null && cached.scenes.isNotEmpty()) {
                scenes = cached.scenes
                currentPage = cached.currentPage
                lastRequestedNextPage = cached.currentPage
                canLoadMore = cached.canLoadMore
                isLoading = false
                isLoadingMore = false
                isFetchingPage = false
                errorMessage = null
                return
            }
        }

        activeLoadJob = coroutineScope.launch {
            loadPage(
                targetSort = targetSort,
                targetTimeFilter = targetTime,
                targetQuery = targetQuery,
                targetCacheKey = targetKey,
                startPage = 1,
                append = false,
                requestToken = token
            )
        }
    }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(feedCacheKey) {
        val cached = viewModel.getPornhubFeedCache(feedCacheKey)
        if (cached == null || cached.scenes.isEmpty()) {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            launchFreshLoad(forceReload = false)
        }
    }

    val currentScenes by rememberUpdatedState(scenes)

    val gridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = scenes.size,
        isLoading = isLoading,
        isSearchActive = debouncedSearchQuery.isNotBlank(),
        resetKey = listOf(currentSort, effectiveTimeKey, debouncedSearchQuery)
    )

    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress) {
            focusManager.clearFocus()
            if (activeSwipeTrailerCardId != null) {
                activeSwipeTrailerCardId = null
            }
        }
    }

    LaunchedEffect(searchQuery) {
        if (activeSwipeTrailerCardId != null) {
            activeSwipeTrailerCardId = null
        }
    }

    // Smart infinite scroll: observe layout + latest scene count in snapshotFlow and launch
    // in coroutineScope so setting isLoadingMore/isFetchingPage never cancels the active fetch.
    LaunchedEffect(gridState, feedCacheKey) {
        snapshotFlow {
            val visibleSceneItems = gridState.layoutInfo.visibleItemsInfo.filter { info ->
                val k = info.key.toString()
                k != "pornhub_feed_header" &&
                    !k.startsWith("ph_feed_skel_") &&
                    !k.startsWith("ph_feed_more_skel_") &&
                    !k.startsWith("ph_feed_loading_more_")
            }
            val lastVisibleSceneIdx = visibleSceneItems.maxOfOrNull { (it.index - 1).coerceAtLeast(0) } ?: -1
            val count = currentScenes.size
            val nextPage = currentPage + 1
            val isNearBottom = !gridState.canScrollForward || lastVisibleSceneIdx >= (count - 6).coerceAtLeast(0)
            val shouldFetchNext = canLoadMore &&
                !isLoading &&
                !isLoadingMore &&
                !isFetchingPage &&
                loadMoreError == null &&
                count > 0 &&
                isNearBottom &&
                lastRequestedNextPage < nextPage
            if (shouldFetchNext) nextPage else null
        }.distinctUntilChanged().collect { nextPageToLoad ->
            if (nextPageToLoad != null &&
                !isFetchingPage &&
                lastRequestedNextPage < nextPageToLoad &&
                activeLoadJob?.isActive != true
            ) {
                lastRequestedNextPage = nextPageToLoad
                val token = activeRequestToken + 1
                activeRequestToken = token
                val targetSort = currentSort
                val targetTime = currentTimeFilter
                val targetQuery = debouncedSearchQuery
                val targetKey = feedCacheKey
                activeLoadJob = coroutineScope.launch {
                    loadPage(
                        targetSort = targetSort,
                        targetTimeFilter = targetTime,
                        targetQuery = targetQuery,
                        targetCacheKey = targetKey,
                        startPage = nextPageToLoad,
                        append = true,
                        requestToken = token
                    )
                }
            }
        }
    }

    val hasSortBadge = currentSort != PornhubFeedSort.RECOMMENDED ||
        (currentSort.supportsTimeFilter && currentTimeFilter != PornhubFeedTimeFilter.WEEKLY)

    val feedSubtitle = remember(currentSort, currentTimeFilter, debouncedSearchQuery) {
        when {
            debouncedSearchQuery.isNotBlank() -> {
                val base = "Search · \"$debouncedSearchQuery\""
                if (currentSort.searchOrderParam != null) {
                    "$base · ${currentSort.displayName}"
                } else {
                    base
                }
            }
            currentSort.supportsTimeFilter -> "${currentSort.displayName} · ${currentTimeFilter.displayName}"
            else -> currentSort.displayName
        }
    }

    com.example.ui.components.SafeScreenBackHandler {
        when {
            activeSwipeTrailerCardId != null -> activeSwipeTrailerCardId = null
            else -> com.example.ui.components.handleScreenBack(
                hasActiveOverlay = false,
                onDismissOverlay = {},
                isSearchExpanded = isSearchExpanded,
                searchQuery = searchQuery,
                onClearSearch = { searchQuery = "" },
                onCollapseSearch = { isSearchExpanded = false },
                clearSearchOnHeaderBack = false,
                onExitScreen = onBack
            )
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            AppTophead(
                title = "Pornhub Feed",
                navIconType = NavIconType.BACK,
                onNavClick = {
                    if (activeSwipeTrailerCardId != null) {
                        activeSwipeTrailerCardId = null
                    } else {
                        com.example.ui.components.handleScreenBack(
                            hasActiveOverlay = false,
                            onDismissOverlay = {},
                            isSearchExpanded = isSearchExpanded,
                            searchQuery = searchQuery,
                            onClearSearch = { searchQuery = "" },
                            onCollapseSearch = { isSearchExpanded = false },
                            clearSearchOnHeaderBack = true,
                            onExitScreen = onBack
                        )
                    }
                },
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                isSearchExpanded = isSearchExpanded,
                onSearchExpandedChange = { isSearchExpanded = it },
                searchPlaceholder = "Search Pornhub videos...",
                searchTestTag = "pornhub_feed_search_input",
                onSearchSubmit = {
                    focusManager.clearFocus()
                    debouncedSearchQuery = searchQuery.trim()
                },
                showBorder = false,
                actions = {
                    // Sort Button (Official Pornhub Website Sort + Time Period Filters)
                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier.testTag("pornhub_feed_sort_button"),
                        overlay = if (hasSortBadge) {
                            { circles ->
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(
                                            x = if (circles) (-8).dp else (-10).dp,
                                            y = if (circles) 8.dp else 10.dp
                                        )
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                )
                            }
                        } else null
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.SORT),
                            contentDescription = "Sort Pornhub Feed",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    com.example.ui.components.TopheadSearchActionButton(
                        isExpanded = isSearchExpanded,
                        onToggle = {
                            if (isSearchExpanded) {
                                isSearchExpanded = false
                                searchQuery = ""
                            } else {
                                isSearchExpanded = true
                            }
                        },
                        contentDescription = "Search Pornhub",
                        testTag = "pornhub_feed_search_button"
                    )
                }
            )
        }
    ) { paddingValues ->
        when {
            !isLoading && scenes.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    PornhubFeedProfileHeader(
                        subtitle = feedSubtitle,
                        isRefreshing = isLoading,
                        onRefreshClick = { launchFreshLoad(forceReload = true) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, top = 8.dp)
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = when {
                                    debouncedSearchQuery.isNotBlank() ->
                                        errorMessage ?: "No Pornhub videos found for \"$debouncedSearchQuery\""
                                    !errorMessage.isNullOrBlank() -> errorMessage!!
                                    else -> "No Pornhub feed videos available right now"
                                },
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (debouncedSearchQuery.isNotBlank()) {
                                    TextButton(
                                        onClick = {
                                            searchQuery = ""
                                            debouncedSearchQuery = ""
                                        },
                                        modifier = Modifier.testTag("pornhub_feed_clear_search_button")
                                    ) {
                                        Text(
                                            text = "Clear Search",
                                            color = accent,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                TextButton(
                                    onClick = { launchFreshLoad(forceReload = true) },
                                    modifier = Modifier.testTag("pornhub_feed_retry_button")
                                ) {
                                    Text("Retry", color = accent, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                val sharedShimmer = if (isLoading || isLoadingMore) ShimmerBrush(targetValue = 900f) else null
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(2),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("pornhub_feed_grid"),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        item(
                            key = "pornhub_feed_header",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            PornhubFeedProfileHeader(
                                subtitle = feedSubtitle,
                                isRefreshing = isLoading,
                                onRefreshClick = { launchFreshLoad(forceReload = true) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (isLoading && scenes.isEmpty()) {
                            items(8, key = { "ph_feed_skel_$it" }) {
                                CompactCatalogLinkCardSkeleton(
                                    isJavStash = false,
                                    shimmerBrush = sharedShimmer,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            items(
                                items = scenes,
                                key = { "ph_feed_${currentSort.name}_${effectiveTimeKey}_${it.id}" }
                            ) { scene ->
                                val cardKey = "pornhub_web_feed_${scene.id}"

                                CompactCatalogLinkCard(
                                    scene = scene,
                                    onActorClick = { perf ->
                                        activeSwipeTrailerCardId = null
                                        viewModel.openHomeCatalogActor(scene, perf)
                                    },
                                    onStudioClick = {
                                        activeSwipeTrailerCardId = null
                                        viewModel.openHomeCatalogStudio(scene)
                                    },
                                    onCardClick = {
                                        activeSwipeTrailerCardId = null
                                        viewModel.navigateTo(ScreenState.StashSceneDetails(scene))
                                    },
                                    enableSwipeTrailerPreview = true,
                                    isSwipeTrailerActive = activeSwipeTrailerCardId == cardKey,
                                    onStartSwipeTrailer = {
                                        activeSwipeTrailerCardId = cardKey
                                    },
                                    onStopSwipeTrailer = {
                                        if (activeSwipeTrailerCardId == cardKey) {
                                            activeSwipeTrailerCardId = null
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateItem(
                                            fadeInSpec = AppMotion.DefaultFloatSpec,
                                            placementSpec = AppMotion.DefaultIntOffsetSpec,
                                            fadeOutSpec = AppMotion.DefaultFloatSpec
                                        )
                                )
                            }

                            if (isLoadingMore) {
                                item(
                                    key = "ph_feed_loading_more_$currentPage",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    PaginationLoadingMoreBanner(
                                        modifier = Modifier.testTag("pornhub_feed_loading_more_indicator")
                                    )
                                }

                                items(2, key = { "ph_feed_more_skel_${currentPage}_$it" }) {
                                    CompactCatalogLinkCardSkeleton(
                                        isJavStash = false,
                                        shimmerBrush = sharedShimmer,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            } else if (loadMoreError != null && canLoadMore) {
                                item(
                                    key = "ph_feed_load_more_error_$currentPage",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = loadMoreError.orEmpty(),
                                            color = palette.textSecondary,
                                            fontSize = 13.sp,
                                            textAlign = TextAlign.Center
                                        )
                                        TextButton(
                                            onClick = {
                                                val nextPageToLoad = currentPage + 1
                                                loadMoreError = null
                                                lastRequestedNextPage = nextPageToLoad
                                                val token = activeRequestToken + 1
                                                activeRequestToken = token
                                                val targetSort = currentSort
                                                val targetTime = currentTimeFilter
                                                val targetQuery = debouncedSearchQuery
                                                val targetKey = feedCacheKey
                                                activeLoadJob?.cancel()
                                                activeLoadJob = coroutineScope.launch {
                                                    loadPage(
                                                        targetSort = targetSort,
                                                        targetTimeFilter = targetTime,
                                                        targetQuery = targetQuery,
                                                        targetCacheKey = targetKey,
                                                        startPage = nextPageToLoad,
                                                        append = true,
                                                        requestToken = token
                                                    )
                                                }
                                            },
                                            modifier = Modifier.testTag("pornhub_feed_retry_load_more_button")
                                        ) {
                                            Text(
                                                text = "Retry Loading More",
                                                color = accent,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (isLoading && scenes.isNotEmpty()) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .align(Alignment.TopCenter),
                            color = accent,
                            trackColor = accent.copy(alpha = 0.16f)
                        )
                    }
                }
            }
        }
    }

    if (showSortMenu) {
        PornhubFeedSortSheet(
            currentSort = currentSort,
            currentTimeFilter = currentTimeFilter,
            onDismiss = { showSortMenu = false },
            onSelectSort = { selectedSort ->
                if (currentSort != selectedSort) {
                    activeSwipeTrailerCardId = null
                    viewModel.setPornhubFeedSort(selectedSort)
                }
            },
            onSelectTimeFilter = { selectedTime ->
                if (currentTimeFilter != selectedTime) {
                    activeSwipeTrailerCardId = null
                    viewModel.setPornhubFeedTimeFilter(selectedTime)
                }
            },
            onReset = {
                activeSwipeTrailerCardId = null
                viewModel.resetPornhubFeedFilters()
            }
        )
    }
}

@Composable
private fun PornhubFeedProfileHeader(
    subtitle: String,
    isRefreshing: Boolean,
    onRefreshClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalVaultPalette.current
    val isLight = isAppLightTheme()
    val circleBorderColor = if (isLight) Color.Black else Color.White
    val logoBg = Color(0xFF141518)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 72dp Circular Emblem matching ActorProfileHeader 1:1
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(logoBg)
                .testTag("pornhub_feed_emblem"),
            contentAlignment = Alignment.Center
        ) {
            SubcomposeAsyncImage(
                model = remember(context) {
                    ImageRequest.Builder(context)
                        .data(PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL)
                        .size(256, 256)
                        .crossfade(true)
                        .build()
                },
                contentDescription = "Pornhub",
                contentScale = ContentScale.Fit,
                loading = {
                    Icon(
                        imageVector = appIcon(AppIconRole.LANGUAGE_WEB),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(30.dp)
                    )
                },
                error = {
                    Icon(
                        imageVector = appIcon(AppIconRole.LANGUAGE_WEB),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.90f),
                        modifier = Modifier.size(30.dp)
                    )
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp)
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(1.75.dp, circleBorderColor, CircleShape)
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "Pornhub",
                color = palette.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("pornhub_feed_title")
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = palette.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("pornhub_feed_subtitle")
            )
        }

        IconButton(
            onClick = onRefreshClick,
            enabled = !isRefreshing,
            modifier = Modifier
                .size(48.dp)
                .testTag("pornhub_feed_refresh_button")
        ) {
            Icon(
                imageVector = appIcon(AppIconRole.REFRESH),
                contentDescription = "Refresh Pornhub Feed",
                tint = if (isRefreshing) palette.textSecondary.copy(alpha = 0.5f) else palette.textPrimary,
                modifier = Modifier.size(23.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PornhubFeedSortSheet(
    currentSort: PornhubFeedSort,
    currentTimeFilter: PornhubFeedTimeFilter,
    onDismiss: () -> Unit,
    onSelectSort: (PornhubFeedSort) -> Unit,
    onSelectTimeFilter: (PornhubFeedTimeFilter) -> Unit,
    onReset: () -> Unit
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasNonDefaultState = currentSort != PornhubFeedSort.RECOMMENDED ||
        (currentSort.supportsTimeFilter && currentTimeFilter != PornhubFeedTimeFilter.WEEKLY)

    SettingsModalBottomSheet(
        title = "Sort Feed",
        subtitle = "Official Pornhub website sorting",
        onDismissRequest = onDismiss,
        sheetState = sortSheetState,
        colors = settingsColors,
        trailingAction = if (hasNonDefaultState) {
            {
                val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(settingsColors.buttonContainer)
                        .clickable {
                            onReset()
                            animatedDismiss()
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("pornhub_feed_reset_sort_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Reset",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accent
                    )
                }
            }
        } else {
            null
        }
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            GroupedCard(colors = settingsColors) {
                PornhubFeedSort.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    val isSelected = currentSort == mode
                    SettingsBottomSheetOptionRow(
                        title = mode.displayName,
                        subtitle = mode.subtitle,
                        selected = isSelected,
                        colors = settingsColors,
                        modifier = Modifier.testTag("pornhub_feed_sort_option_${mode.name.lowercase()}"),
                        onClick = {
                            val wasAlreadySelected = currentSort == mode
                            onSelectSort(mode)
                            if (!mode.supportsTimeFilter || wasAlreadySelected) {
                                animatedDismiss()
                            }
                        }
                    )
                }
            }

            SettingsExpandableVisibility(
                visible = currentSort.supportsTimeFilter,
                label = "pornhub_feed_time_filter_expand"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "TIME PERIOD",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = settingsColors.textSecondary,
                        letterSpacing = 0.7.sp,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    GroupedCard(colors = settingsColors) {
                        PornhubFeedTimeFilter.entries.forEachIndexed { index, period ->
                            if (index > 0) {
                                SettingsDivider(colors = settingsColors)
                            }
                            SettingsBottomSheetOptionRow(
                                title = period.displayName,
                                selected = currentTimeFilter == period,
                                colors = settingsColors,
                                modifier = Modifier.testTag("pornhub_feed_time_option_${period.name.lowercase()}"),
                                onClick = {
                                    onSelectTimeFilter(period)
                                    animatedDismiss()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
