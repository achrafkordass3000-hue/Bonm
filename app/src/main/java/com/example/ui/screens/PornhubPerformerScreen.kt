package com.example.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.network.PornhubProfileDetails
import com.example.network.PornhubProfileSort
import com.example.network.PornhubScraper
import com.example.network.StashPerformer
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppTophead
import com.example.ui.components.GroupedCard
import com.example.ui.components.NavIconType
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.ShimmerBrush
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Dedicated Actor Scene screen for Pornhub custom catalogues and performers opened from Pornhub scenes.
 * Preserves the exact server-side ordering returned by Pornhub across its 4 official profile sort modes
 * (Most Recent, Most Viewed, Higher Rated, The Longest) without any StashDB/JAVStash filters or re-sorting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PornhubPerformerScreen(
    viewModel: MainViewModel,
    performer: StashPerformer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    val customPornhubCatalogues by viewModel.customPornhubCatalogues.collectAsStateWithLifecycle()

    val cleanDisplayName = remember(performer.name) {
        cleanPerformerName(performer.name).ifBlank { "Model" }
    }

    val pornhubProfileUrl = remember(performer.id, cleanDisplayName) {
        PornhubScraper.extractActorProfileUrl(performer.id)
            ?: PornhubScraper.buildSlugProfileUrl(cleanDisplayName, "/pornstar/")
    }

    val profileKey = remember(pornhubProfileUrl, cleanDisplayName) {
        PornhubScraper.buildProfileSortPreferenceKey(pornhubProfileUrl, cleanDisplayName)
    }

    val matchedCatalogue by remember(customPornhubCatalogues, profileKey, cleanDisplayName) {
        derivedStateOf {
            customPornhubCatalogues.firstOrNull { cat ->
                PornhubScraper.buildProfileSortPreferenceKey(cat.profileUrl, cat.modelName) == profileKey ||
                    cat.modelName.equals(cleanDisplayName, ignoreCase = true)
            }
        }
    }
    val isFavorited = matchedCatalogue != null

    var currentSort by rememberSaveable(profileKey) {
        mutableStateOf(viewModel.getPornhubProfileSortMode(pornhubProfileUrl, cleanDisplayName))
    }

    val sortCacheKey = remember(profileKey, currentSort) { "${profileKey}_${currentSort.name}" }
    val scrollKey = remember(sortCacheKey) { "pornhub_performer_grid_$sortCacheKey" }
    val initialCache = remember(sortCacheKey) { viewModel.getPornhubPerformerCache(sortCacheKey) }

    var resolvedProfileUrl by remember(profileKey) {
        mutableStateOf(initialCache?.resolvedProfileUrl?.takeIf { it.isNotBlank() } ?: pornhubProfileUrl)
    }
    var profileDetails by remember(profileKey) {
        mutableStateOf<PornhubProfileDetails?>(initialCache?.profileDetails)
    }
    var scenes by remember(sortCacheKey) {
        mutableStateOf(initialCache?.scenes ?: emptyList())
    }
    var currentPage by remember(sortCacheKey) {
        mutableIntStateOf(initialCache?.currentPage ?: 1)
    }
    var canLoadMore by remember(sortCacheKey) {
        mutableStateOf(initialCache?.canLoadMore ?: false)
    }
    var isLoading by remember(sortCacheKey) {
        mutableStateOf(initialCache == null || initialCache.scenes.isEmpty())
    }
    var isLoadingMore by remember(sortCacheKey) { mutableStateOf(false) }
    var isFetchingPage by remember(sortCacheKey) { mutableStateOf(false) }
    var errorMessage by remember(sortCacheKey) { mutableStateOf<String?>(null) }
    var lastRequestedNextPage by remember(sortCacheKey) {
        mutableIntStateOf(initialCache?.currentPage ?: 1)
    }

    var activeLoadJob by remember(profileKey) { mutableStateOf<Job?>(null) }
    var activeRequestToken by remember(profileKey) { mutableIntStateOf(0) }

    var searchQuery by rememberSaveable(profileKey) { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable(profileKey) { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var activeSwipeTrailerCardId by remember { mutableStateOf<String?>(null) }

    val effectiveDisplayName = remember(matchedCatalogue?.modelName, profileDetails?.name, cleanDisplayName) {
        matchedCatalogue?.modelName?.trim()?.takeIf { it.isNotEmpty() }
            ?: profileDetails?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: cleanDisplayName
    }

    val effectiveAvatarUrl = remember(
        matchedCatalogue?.avatarUrl,
        profileDetails?.avatarUrl,
        performer.imageUrl
    ) {
        matchedCatalogue?.avatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: profileDetails?.avatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: performer.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: ""
    }

    suspend fun loadPage(
        targetSort: PornhubProfileSort,
        targetCacheKey: String,
        startPage: Int,
        append: Boolean,
        requestToken: Int
    ) {
        isFetchingPage = true
        if (append) {
            isLoadingMore = true
        } else {
            isLoading = true
            errorMessage = null
            lastRequestedNextPage = 1
        }
        try {
            val pageData = PornhubScraper.fetchProfileVideos(
                profileName = effectiveDisplayName,
                profileUrl = resolvedProfileUrl,
                sort = targetSort,
                page = startPage
            )
            currentCoroutineContext().ensureActive()
            if (requestToken != activeRequestToken || targetSort != currentSort) return

            val fetched = pageData.items
                .map { viewModel.mapPornhubItemToStashScene(it) }
                .distinctBy { it.id }

            pageData.profileDetails?.let { details ->
                profileDetails = details
                if (details.profileUrl.isNotBlank()) {
                    resolvedProfileUrl = details.profileUrl
                }
            }

            // Strictly preserve the exact server-side ordering returned by Pornhub
            val accumulated = if (append) {
                (scenes + fetched).distinctBy { it.id }
            } else {
                fetched
            }

            scenes = accumulated
            currentPage = startPage
            lastRequestedNextPage = startPage
            canLoadMore = pageData.hasNextPage && fetched.isNotEmpty()
            if (!append && accumulated.isEmpty()) {
                errorMessage = "No Pornhub scenes found for $effectiveDisplayName"
            }

            viewModel.putPornhubPerformerCache(
                targetCacheKey,
                MainViewModel.PornhubPerformerCacheEntry(
                    resolvedProfileUrl = resolvedProfileUrl,
                    profileDetails = profileDetails,
                    scenes = accumulated,
                    currentPage = startPage,
                    canLoadMore = canLoadMore,
                    sort = targetSort
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (requestToken != activeRequestToken) return
            if (!append && scenes.isEmpty()) {
                errorMessage = e.localizedMessage ?: "Failed to load Pornhub scenes"
            }
            canLoadMore = false
        } finally {
            if (requestToken == activeRequestToken) {
                isLoading = false
                isLoadingMore = false
                isFetchingPage = false
            }
        }
    }

    fun launchFreshLoad(targetSort: PornhubProfileSort, forceReload: Boolean = false) {
        val targetCacheKey = "${profileKey}_${targetSort.name}"
        val cached = if (forceReload) null else viewModel.getPornhubPerformerCache(targetCacheKey)
        activeLoadJob?.cancel()
        val token = activeRequestToken + 1
        activeRequestToken = token

        if (cached != null && cached.scenes.isNotEmpty()) {
            scenes = cached.scenes
            currentPage = cached.currentPage
            lastRequestedNextPage = cached.currentPage
            canLoadMore = cached.canLoadMore
            if (cached.profileDetails != null) {
                profileDetails = cached.profileDetails
            }
            isLoading = false
            isLoadingMore = false
            isFetchingPage = false
            errorMessage = null
            return
        }

        activeLoadJob = coroutineScope.launch {
            loadPage(
                targetSort = targetSort,
                targetCacheKey = targetCacheKey,
                startPage = 1,
                append = false,
                requestToken = token
            )
        }
    }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(sortCacheKey) {
        val cached = viewModel.getPornhubPerformerCache(sortCacheKey)
        if (cached == null || cached.scenes.isEmpty()) {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            launchFreshLoad(currentSort, forceReload = false)
        }
    }

    // Filter loaded scenes by search query ONLY, never re-sorting Pornhub's official order
    val displayedScenes = remember(scenes, searchQuery) {
        val filter = searchQuery.trim()
        if (filter.isEmpty()) {
            scenes
        } else {
            scenes.filter { scene ->
                scene.title.contains(filter, ignoreCase = true) ||
                    scene.femalePerformers.any { it.name.contains(filter, ignoreCase = true) }
            }
        }
    }

    // Persist & restore scroll position safely per (performer + sort)
    val gridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = displayedScenes.size,
        isLoading = isLoading,
        isSearchActive = searchQuery.isNotBlank()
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

    // Infinite pagination
    val shouldLoadMore by remember(
        gridState,
        displayedScenes.size,
        canLoadMore,
        isLoading,
        isLoadingMore,
        isFetchingPage,
        searchQuery
    ) {
        derivedStateOf {
            if (!canLoadMore || isLoading || isLoadingMore || isFetchingPage ||
                displayedScenes.isEmpty() || searchQuery.isNotBlank()
            ) {
                false
            } else {
                val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (displayedScenes.size - 3).coerceAtLeast(0)
            }
        }
    }

    LaunchedEffect(shouldLoadMore, currentPage, sortCacheKey) {
        if (shouldLoadMore) {
            val nextPage = currentPage + 1
            if (nextPage > lastRequestedNextPage) {
                lastRequestedNextPage = nextPage
                val token = activeRequestToken
                activeLoadJob = coroutineScope.launch {
                    loadPage(
                        targetSort = currentSort,
                        targetCacheKey = sortCacheKey,
                        startPage = nextPage,
                        append = true,
                        requestToken = token
                    )
                }
            }
        }
    }

    val onToggleCatalogueFavorite: () -> Unit = {
        val badgeType = when (profileDetails?.handleOrType?.uppercase()) {
            "MODEL" -> "Model"
            "CHANNEL" -> "Channel"
            "CREATOR" -> "Creator"
            else -> "Pornstar"
        }
        viewModel.toggleCustomPornhubCatalogueForPerformer(
            name = effectiveDisplayName,
            profileUrl = resolvedProfileUrl,
            avatarUrl = effectiveAvatarUrl,
            badgeType = badgeType
        )
    }

    val onSelectSort: (PornhubProfileSort) -> Unit = { selectedSort ->
        if (currentSort != selectedSort) {
            activeSwipeTrailerCardId = null
            currentSort = selectedSort
            viewModel.setPornhubProfileSortMode(resolvedProfileUrl, effectiveDisplayName, selectedSort)
        }
    }

    val hasSortBadge = currentSort != PornhubProfileSort.MOST_RECENT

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
                title = "Actor Scene",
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
                searchPlaceholder = "Filter Pornhub scenes...",
                searchTestTag = "pornhub_performer_filter_input",
                onSearchSubmit = { focusManager.clearFocus() },
                showBorder = false,
                actions = {
                    com.example.ui.components.HeaderActionIconButton(
                        onClick = {
                            activeSwipeTrailerCardId = null
                            viewModel.navigateTo(ScreenState.PornhubFeed)
                        },
                        modifier = Modifier.testTag("pornhub_performer_web_feed_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.LANGUAGE_WEB),
                            contentDescription = "Open Pornhub Feed",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier.testTag("pornhub_performer_sort_button"),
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
                            contentDescription = "Sort Pornhub Scenes",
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
                        contentDescription = "Filter Scenes",
                        testTag = "pornhub_performer_filter_button"
                    )
                }
            )
        }
    ) { paddingValues ->
        when {
            !isLoading && displayedScenes.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    ActorProfileHeader(
                        displayName = effectiveDisplayName,
                        avatarUrl = effectiveAvatarUrl,
                        isResolvingAvatar = false,
                        posX = 0f,
                        posY = 0f,
                        zoom = 1f,
                        isFavorited = isFavorited,
                        onAvatarClick = {},
                        onHeartClick = onToggleCatalogueFavorite,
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
                                    searchQuery.isNotBlank() -> "No Pornhub scenes match \"$searchQuery\""
                                    !errorMessage.isNullOrBlank() -> errorMessage!!
                                    else -> "No Pornhub scenes found for $effectiveDisplayName"
                                },
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            if (searchQuery.isNotBlank()) {
                                TextButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.testTag("pornhub_performer_clear_filter_button")
                                ) {
                                    Text(
                                        text = "Clear Filter",
                                        color = accent,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else {
                                TextButton(
                                    onClick = { launchFreshLoad(currentSort, forceReload = true) },
                                    modifier = Modifier.testTag("pornhub_performer_retry_button")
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
                            .testTag("pornhub_performer_scenes_grid"),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        item(
                            key = "pornhub_profile_header",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            ActorProfileHeader(
                                displayName = effectiveDisplayName,
                                avatarUrl = effectiveAvatarUrl,
                                isResolvingAvatar = false,
                                posX = 0f,
                                posY = 0f,
                                zoom = 1f,
                                isFavorited = isFavorited,
                                onAvatarClick = {},
                                onHeartClick = onToggleCatalogueFavorite,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (isLoading && displayedScenes.isEmpty()) {
                            items(8, key = { "pornhub_perf_skel_$it" }) {
                                CompactCatalogLinkCardSkeleton(
                                    isJavStash = false,
                                    shimmerBrush = sharedShimmer,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            items(
                                items = displayedScenes,
                                key = { "ph_${currentSort.name}_${it.id}" }
                            ) { scene ->
                                val cardKey = "pornhub_perf_${scene.id}"

                                CompactCatalogLinkCard(
                                    scene = scene,
                                    onActorClick = { perf ->
                                        activeSwipeTrailerCardId = null
                                        if (perf != null && !perf.name.equals(effectiveDisplayName, ignoreCase = true)) {
                                            viewModel.openHomeCatalogActor(scene, perf)
                                        }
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
                                            fadeInSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                                            placementSpec = com.example.ui.components.AppMotion.DefaultIntOffsetSpec,
                                            fadeOutSpec = com.example.ui.components.AppMotion.DefaultFloatSpec
                                        )
                                )
                            }

                            if (isLoadingMore) {
                                item(
                                    key = "pornhub_perf_loading_more",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    PaginationLoadingMoreBanner(
                                        modifier = Modifier.testTag("pornhub_performer_loading_more_indicator")
                                    )
                                }

                                items(2, key = { "pornhub_perf_more_skel_$it" }) {
                                    CompactCatalogLinkCardSkeleton(
                                        isJavStash = false,
                                        shimmerBrush = sharedShimmer,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }

                    if (isLoading && displayedScenes.isNotEmpty()) {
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
        PornhubPerformerSortSheet(
            currentSort = currentSort,
            onDismiss = { showSortMenu = false },
            onSelectSort = onSelectSort,
            onReset = { onSelectSort(PornhubProfileSort.MOST_RECENT) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PornhubPerformerSortSheet(
    currentSort: PornhubProfileSort,
    onDismiss: () -> Unit,
    onSelectSort: (PornhubProfileSort) -> Unit,
    onReset: () -> Unit
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasNonDefaultState = currentSort != PornhubProfileSort.MOST_RECENT

    SettingsModalBottomSheet(
        title = "Sort Videos",
        onDismissRequest = onDismiss,
        sheetState = sortSheetState,
        colors = settingsColors,
        trailingAction = if (hasNonDefaultState) {
            {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(settingsColors.buttonContainer)
                        .clickable {
                            onReset()
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("pornhub_performer_reset_sort_button"),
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
        val animatedDismiss = com.example.ui.components.LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            GroupedCard(colors = settingsColors) {
                PornhubProfileSort.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    val isSelected = currentSort == mode
                    SettingsBottomSheetOptionRow(
                        title = mode.displayName,
                        selected = isSelected,
                        colors = settingsColors,
                        modifier = Modifier.testTag("pornhub_sort_option_${mode.name.lowercase()}"),
                        onClick = {
                            onSelectSort(mode)
                            animatedDismiss()
                        }
                    )
                }
            }
        }
    }
}
