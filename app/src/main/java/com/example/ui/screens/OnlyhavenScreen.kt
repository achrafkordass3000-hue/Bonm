package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.network.OnlyhavenCreatorPostSortMode
import com.example.network.OnlyhavenGenderFilter
import com.example.network.OnlyhavenGlobalPost
import com.example.network.OnlyhavenPostMediaFilter
import com.example.network.OnlyhavenServiceFilter
import com.example.network.OnlyhavenSortMode
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.ElasticTabHorizontalPager
import com.example.ui.components.HeaderActionIconButton
import com.example.ui.components.OnlyhavenCreatorsFilterBottomSheet
import com.example.ui.components.OnlyhavenModelRow
import com.example.ui.components.OnlyhavenModelRowSkeleton
import com.example.ui.components.OnlyhavenPostGridCard
import com.example.ui.components.OnlyhavenPostGridCardSkeleton
import com.example.ui.components.OnlyhavenPostsFilterBottomSheet
import com.example.ui.components.OnlyhavenPreviewOverlay
import com.example.ui.components.ScrollToTopButton
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.SlidingCapsuleTabBar
import com.example.ui.components.TopheadInlineSearchFocusEffect
import com.example.ui.components.TopheadInlineSearchRow
import com.example.ui.components.rememberRestorableLazyGridState
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.rememberSyncedTabPagerState
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.components.topheadInlineSearchTransitionSpec
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlyhavenScreen(
    viewModel: MainViewModel
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val coroutineScope = rememberCoroutineScope()

    val activeTab by viewModel.onlyhavenActiveTab.collectAsStateWithLifecycle()
    val (pagerState, selectOnlyhavenTab) = rememberSyncedTabPagerState(
        selectedTab = activeTab,
        pageCount = 2,
        onTabSelected = { viewModel.setOnlyhavenActiveTab(it) }
    )
    val displayTab = if (pagerState.isScrollInProgress) pagerState.targetPage else activeTab

    // Creators tab state
    val creators by viewModel.onlyhavenCreators.collectAsStateWithLifecycle()
    val isCreatorsLoading by viewModel.isOnlyhavenLoading.collectAsStateWithLifecycle()
    val isCreatorsLoadingMore by viewModel.isOnlyhavenLoadingMore.collectAsStateWithLifecycle()
    val creatorsCanLoadMore by viewModel.onlyhavenCanLoadMore.collectAsStateWithLifecycle()
    val creatorsCurrentPage by viewModel.onlyhavenCurrentPage.collectAsStateWithLifecycle()
    val creatorsError by viewModel.onlyhavenErrorMessage.collectAsStateWithLifecycle()
    val creatorSearchQuery by viewModel.onlyhavenSearchQuery.collectAsStateWithLifecycle()
    val creatorSortMode by viewModel.onlyhavenSortMode.collectAsStateWithLifecycle()
    val creatorServiceFilter by viewModel.onlyhavenCreatorServiceFilter.collectAsStateWithLifecycle()
    val creatorGenderFilter by viewModel.onlyhavenCreatorGenderFilter.collectAsStateWithLifecycle()

    // Posts tab state
    val posts by viewModel.onlyhavenPosts.collectAsStateWithLifecycle()
    val isPostsLoading by viewModel.isOnlyhavenPostsLoading.collectAsStateWithLifecycle()
    val isPostsLoadingMore by viewModel.isOnlyhavenPostsLoadingMore.collectAsStateWithLifecycle()
    val postsCanLoadMore by viewModel.onlyhavenPostsCanLoadMore.collectAsStateWithLifecycle()
    val postsCurrentPage by viewModel.onlyhavenPostsCurrentPage.collectAsStateWithLifecycle()
    val postsError by viewModel.onlyhavenPostsErrorMessage.collectAsStateWithLifecycle()
    val postSearchQuery by viewModel.onlyhavenPostSearchQuery.collectAsStateWithLifecycle()
    val postSortMode by viewModel.onlyhavenPostSortMode.collectAsStateWithLifecycle()
    val postServiceFilter by viewModel.onlyhavenPostServiceFilter.collectAsStateWithLifecycle()
    val postGenderFilter by viewModel.onlyhavenPostGenderFilter.collectAsStateWithLifecycle()
    val postMediaFilter by viewModel.onlyhavenPostMediaFilter.collectAsStateWithLifecycle()
    val postGridColumns by viewModel.onlyhavenPostGridColumns.collectAsStateWithLifecycle()

    var hasRequestedInitialPostsLoad by remember {
        mutableStateOf(posts.isNotEmpty() || activeTab == 1 || isPostsLoading)
    }

    val savedCreators by viewModel.savedOnlyhavenCreators.collectAsStateWithLifecycle()
    val savedCreatorKeys = remember(savedCreators) {
        savedCreators.map { "${it.service}_${it.id}" }.toSet()
    }

    val currentSearchQuery = if (displayTab == 0) creatorSearchQuery else postSearchQuery
    var showSortMenu by remember { mutableStateOf(false) }
    var isSearchExpanded by remember { mutableStateOf(currentSearchQuery.isNotEmpty()) }
    var selectedPreviewPost by remember { mutableStateOf<OnlyhavenGlobalPost?>(null) }
    var retainedPreviewPost by remember { mutableStateOf<OnlyhavenGlobalPost?>(null) }
    LaunchedEffect(selectedPreviewPost) {
        if (selectedPreviewPost != null) {
            retainedPreviewPost = selectedPreviewPost
        } else if (retainedPreviewPost != null) {
            kotlinx.coroutines.delay(AppMotion.DefaultDurationMs.toLong() + 60L)
            retainedPreviewPost = null
        }
    }

    val activePreviewCreator = remember(selectedPreviewPost, retainedPreviewPost) {
        (selectedPreviewPost ?: retainedPreviewPost)?.toCreator()
    }

    val hasActiveFilterDot = remember(
        displayTab,
        creatorSortMode,
        creatorServiceFilter,
        creatorGenderFilter,
        postSortMode,
        postServiceFilter,
        postMediaFilter,
        postGenderFilter,
        postGridColumns
    ) {
        if (displayTab == 0) {
            creatorSortMode != OnlyhavenSortMode.POPULARITY ||
                creatorServiceFilter != OnlyhavenServiceFilter.ALL ||
                creatorGenderFilter != OnlyhavenGenderFilter.WOMAN
        } else {
            postSortMode != OnlyhavenCreatorPostSortMode.MOST_RECENT ||
                postServiceFilter != OnlyhavenServiceFilter.ALL ||
                postMediaFilter != OnlyhavenPostMediaFilter.ALL ||
                postGenderFilter != OnlyhavenGenderFilter.WOMAN ||
                postGridColumns != 3
        }
    }

    val focusManager = LocalFocusManager.current
    val creatorsFilterResetKey = "${creatorSortMode.name}_${creatorServiceFilter.name}_${creatorGenderFilter.name}"
    val postsFilterResetKey = "${postSortMode.name}_${postServiceFilter.name}_${postMediaFilter.name}_${postGenderFilter.name}_${postGridColumns}"

    // Restorable list & grid scroll states (bounded keys without per-keystroke search strings)
    val creatorsScrollKey = remember(creatorsFilterResetKey) {
        "onlyhaven_creators_$creatorsFilterResetKey"
    }
    val creatorsListState = rememberRestorableLazyListState(
        scrollKey = creatorsScrollKey,
        viewModel = viewModel,
        itemCount = creators.size,
        isLoading = isCreatorsLoading,
        isSearchActive = creatorSearchQuery.isNotBlank(),
        resetKey = creatorsFilterResetKey
    )

    val postsScrollKey = remember(postsFilterResetKey) {
        "onlyhaven_posts_$postsFilterResetKey"
    }
    val postsGridState = rememberRestorableLazyGridState(
        scrollKey = postsScrollKey,
        viewModel = viewModel,
        itemCount = posts.size,
        isLoading = isPostsLoading,
        isSearchActive = postSearchQuery.isNotBlank(),
        resetKey = postsFilterResetKey
    )

    LaunchedEffect(creatorsListState.isScrollInProgress, postsGridState.isScrollInProgress) {
        if (creatorsListState.isScrollInProgress || postsGridState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    // Handle bottom-bar Onlyhaven tab reselection: collapse search or scroll active tab to top
    LaunchedEffect(Unit) {
        viewModel.scrollToTopEvents.collect { targetTab ->
            if (targetTab == "onlyhaven") {
                if (selectedPreviewPost != null) {
                    selectedPreviewPost = null
                    return@collect
                }
                val isCreatorsPage = pagerState.currentPage == 0
                val currentTabQuery = if (isCreatorsPage) creatorSearchQuery else postSearchQuery
                if (isSearchExpanded || currentTabQuery.isNotEmpty()) {
                    if (isCreatorsPage) {
                        viewModel.setOnlyhavenSearchQuery("")
                    } else {
                        viewModel.setOnlyhavenPostSearchQuery("")
                    }
                    focusManager.clearFocus(force = true)
                    isSearchExpanded = false
                } else if (isCreatorsPage) {
                    creatorsListState.scrollToTopAndReset(creatorsScrollKey, viewModel)
                } else {
                    postsGridState.scrollToTopAndReset(postsScrollKey, viewModel)
                }
            }
        }
    }

    // Sync search bar expansion when switching tabs
    LaunchedEffect(displayTab) {
        val tabQuery = if (displayTab == 0) creatorSearchQuery else postSearchQuery
        if (tabQuery.isNotEmpty()) {
            isSearchExpanded = true
        }
    }

    com.example.ui.components.SafeScreenBackHandler(
        enabled = selectedPreviewPost != null || isSearchExpanded || currentSearchQuery.isNotEmpty()
    ) {
        when {
            selectedPreviewPost != null -> selectedPreviewPost = null
            else -> {
                if (displayTab == 0 && creatorSearchQuery.isNotEmpty()) {
                    viewModel.setOnlyhavenSearchQuery("")
                } else if (displayTab == 1 && postSearchQuery.isNotEmpty()) {
                    viewModel.setOnlyhavenPostSearchQuery("")
                }
                isSearchExpanded = false
            }
        }
    }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    // Initial load after screen transition settles
    LaunchedEffect(Unit) {
        com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
        if (creators.isEmpty() && !isCreatorsLoading) {
            viewModel.loadOnlyhavenCreators(page = 1)
        }
        if (activeTab == 1 && posts.isEmpty() && !isPostsLoading) {
            hasRequestedInitialPostsLoad = true
            viewModel.loadOnlyhavenPosts(page = 1)
        }
    }

    LaunchedEffect(activeTab, pagerState.targetPage) {
        if (activeTab == 1 || pagerState.targetPage == 1) {
            hasRequestedInitialPostsLoad = true
        }
    }

    // Infinite scroll detection: Creators
    var lastCreatorsPaginatedCount by remember(
        creatorSortMode,
        creatorServiceFilter,
        creatorGenderFilter,
        creatorSearchQuery
    ) { mutableIntStateOf(0) }
    LaunchedEffect(creators.size) {
        if (creators.size < lastCreatorsPaginatedCount) {
            lastCreatorsPaginatedCount = 0
        }
    }

    val shouldLoadMoreCreators = remember {
        derivedStateOf {
            val layoutInfo = creatorsListState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleItemIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleItemIndex >= totalItems - 5
        }
    }

    LaunchedEffect(
        activeTab,
        shouldLoadMoreCreators.value,
        creatorsCanLoadMore,
        isCreatorsLoading,
        isCreatorsLoadingMore,
        creatorsError,
        creatorsCurrentPage,
        creators.size
    ) {
        if (activeTab == 0 &&
            shouldLoadMoreCreators.value &&
            creatorsCanLoadMore &&
            !isCreatorsLoading &&
            !isCreatorsLoadingMore &&
            creatorsError == null &&
            creators.isNotEmpty() &&
            creators.size > lastCreatorsPaginatedCount
        ) {
            lastCreatorsPaginatedCount = creators.size
            viewModel.loadOnlyhavenCreators(
                query = creatorSearchQuery,
                sort = creatorSortMode.apiValue,
                service = creatorServiceFilter.apiValue,
                gender = creatorGenderFilter.apiValue,
                page = creatorsCurrentPage + 1,
                append = true
            )
        }
    }

    // Infinite scroll detection: Posts
    val shouldLoadMorePosts = remember(postGridColumns) {
        derivedStateOf {
            val layoutInfo = postsGridState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleItemIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleItemIndex >= totalItems - (postGridColumns * 2 + 2)
        }
    }

    var lastPostsPaginatedCount by remember(
        postSortMode,
        postServiceFilter,
        postMediaFilter,
        postGenderFilter,
        postSearchQuery
    ) { mutableIntStateOf(0) }
    LaunchedEffect(posts.size) {
        if (posts.size < lastPostsPaginatedCount) {
            lastPostsPaginatedCount = 0
        }
    }

    LaunchedEffect(
        activeTab,
        shouldLoadMorePosts.value,
        postsCanLoadMore,
        isPostsLoading,
        isPostsLoadingMore,
        postsError,
        postsCurrentPage,
        posts.size
    ) {
        if (activeTab == 1 &&
            shouldLoadMorePosts.value &&
            postsCanLoadMore &&
            !isPostsLoading &&
            !isPostsLoadingMore &&
            postsError == null &&
            posts.isNotEmpty() &&
            posts.size > lastPostsPaginatedCount
        ) {
            lastPostsPaginatedCount = posts.size
            viewModel.loadOnlyhavenPosts(
                query = postSearchQuery,
                sort = postSortMode.apiValue,
                service = postServiceFilter.apiValue,
                gender = postGenderFilter.apiValue,
                media = postMediaFilter.apiValue,
                page = postsCurrentPage + 1,
                append = true
            )
        }
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = settingsColors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                OnlyhavenSettingsTopBar(
                    title = stringResource(id = R.string.nav_onlyhaven),
                    statusBarTopPadding = statusBarTopPadding,
                    isSearchExpanded = isSearchExpanded,
                    searchQuery = currentSearchQuery,
                    onSearchQueryChange = { newQuery ->
                        if (displayTab == 0) {
                            viewModel.setOnlyhavenSearchQuery(newQuery)
                        } else {
                            viewModel.setOnlyhavenPostSearchQuery(newQuery)
                        }
                    },
                    onToggleSearch = {
                        if (isSearchExpanded) {
                            if (displayTab == 0 && creatorSearchQuery.isNotEmpty()) {
                                viewModel.setOnlyhavenSearchQuery("")
                            } else if (displayTab == 1 && postSearchQuery.isNotEmpty()) {
                                viewModel.setOnlyhavenPostSearchQuery("")
                            }
                            isSearchExpanded = false
                        } else {
                            isSearchExpanded = true
                        }
                    },
                    onOpenSort = { showSortMenu = true },
                    hasActiveFilterDot = hasActiveFilterDot,
                    onOpenPawchive = { viewModel.navigateTo(ScreenState.Pawchive) },
                    onOpenSaved = { viewModel.navigateTo(ScreenState.OnlyhavenSavedCreators) },
                    searchPlaceholder = if (displayTab == 0) "Search creators..." else "Search posts...",
                    colors = settingsColors
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(settingsColors.background)
                    .padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                SlidingCapsuleTabBar(
                    tabs = remember {
                        listOf(
                            "Creators" to AppIconRole.ACTOR,
                            "Posts" to AppIconRole.GALLERY
                        )
                    },
                    selectedIndex = displayTab,
                    onSelectTab = selectOnlyhavenTab,
                    colors = settingsColors,
                    testTagPrefix = "onlyhaven_tab",
                    pagerState = pagerState
                )

                // Main Content Area
                Box(modifier = Modifier.fillMaxSize()) {
                    ElasticTabHorizontalPager(
                        state = pagerState,
                        pageCount = 2,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("onlyhaven_pager")
                    ) { tab ->
                        if (tab == 0) {
                            // CREATORS TAB
                            val contentState = when {
                                isCreatorsLoading && creators.isEmpty() -> 0
                                creatorsError != null && creators.isEmpty() -> 1
                                creators.isEmpty() -> 2
                                else -> 3
                            }

                            AnimatedContent(
                                targetState = contentState,
                                transitionSpec = {
                                    AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut
                                },
                                label = "onlyhaven_creators_content_state",
                                modifier = Modifier.fillMaxSize()
                            ) { state ->
                                when (state) {
                                    0 -> {
                                        LazyColumn(
                                            contentPadding = PaddingValues(
                                                start = SettingsTokens.PageGutter,
                                                end = SettingsTokens.PageGutter,
                                                top = 4.dp,
                                                bottom = 116.dp
                                            ),
                                            userScrollEnabled = false,
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("onlyhaven_creators_skeleton_list")
                                        ) {
                                            item(key = "onlyhaven_skeleton_header") {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .widthIn(max = 600.dp)
                                                ) {
                                                    SettingsSectionHeader(text = "Creators")
                                                }
                                            }
                                            items(
                                                count = 10,
                                                key = { "creator_skeleton_$it" }
                                            ) { idx ->
                                                OnlyhavenModelRowSkeleton(
                                                    palette = palette,
                                                    index = idx,
                                                    itemShape = directoryGroupedItemShape(idx, 10),
                                                    colors = settingsColors,
                                                    showDivider = idx < 9,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .widthIn(max = 600.dp)
                                                )
                                            }
                                        }
                                    }

                                    1 -> {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = SettingsTokens.PageGutter, vertical = 20.dp),
                                            contentAlignment = Alignment.TopCenter
                                        ) {
                                            DirectoryEmptyStateCard(
                                                icon = appIcon(AppIconRole.ERROR),
                                                title = "Connection issue",
                                                subtitle = creatorsError ?: "Failed to connect to Onlyhaven",
                                                actionLabel = "Retry",
                                                onActionClick = {
                                                    viewModel.loadOnlyhavenCreators(
                                                        query = creatorSearchQuery,
                                                        page = 1
                                                    )
                                                },
                                                colors = settingsColors,
                                                modifier = Modifier
                                                    .widthIn(max = 600.dp)
                                                    .testTag("onlyhaven_error_card")
                                            )
                                        }
                                    }

                                    2 -> {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = SettingsTokens.PageGutter, vertical = 20.dp),
                                            contentAlignment = Alignment.TopCenter
                                        ) {
                                            DirectoryEmptyStateCard(
                                                icon = appIcon(AppIconRole.ACTOR),
                                                title = "No creators found",
                                                subtitle = if (creatorSearchQuery.isNotBlank()) {
                                                    "Try a different name, handle, or filter."
                                                } else {
                                                    "No creators available for this filter."
                                                },
                                                colors = settingsColors,
                                                modifier = Modifier
                                                    .widthIn(max = 600.dp)
                                                    .testTag("onlyhaven_empty_card")
                                            )
                                        }
                                    }

                                    else -> {
                                        val totalGroupedRows = creators.size + if (isCreatorsLoadingMore) 2 else 0
                                        val creatorsHeaderText = remember(
                                            creatorSearchQuery,
                                            creatorServiceFilter,
                                            creatorGenderFilter,
                                            creatorSortMode,
                                            creators.size
                                        ) {
                                            val parts = mutableListOf("Creators")
                                            if (creatorServiceFilter != OnlyhavenServiceFilter.ALL) {
                                                parts.add(creatorServiceFilter.displayName)
                                            }
                                            if (creatorGenderFilter != OnlyhavenGenderFilter.WOMAN) {
                                                parts.add(creatorGenderFilter.displayName)
                                            }
                                            parts.add(creatorSortMode.displayName)
                                            if (creatorSearchQuery.isNotBlank()) {
                                                parts.add("${creators.size}")
                                            }
                                            parts.joinToString(" · ")
                                        }

                                        LazyColumn(
                                            state = creatorsListState,
                                            contentPadding = PaddingValues(
                                                start = SettingsTokens.PageGutter,
                                                end = SettingsTokens.PageGutter,
                                                top = 4.dp,
                                                bottom = 116.dp
                                            ),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("onlyhaven_creators_list")
                                        ) {
                                            item(key = "onlyhaven_section_header") {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .widthIn(max = 600.dp)
                                                ) {
                                                    SettingsSectionHeader(text = creatorsHeaderText)
                                                }
                                            }

                                            itemsIndexed(
                                                items = creators,
                                                key = { _, creator -> "creator_row_${creator.service}_${creator.id}" },
                                                contentType = { _, _ -> "onlyhaven_creator_row" }
                                            ) { index, creator ->
                                                val isSaved = savedCreatorKeys.contains("${creator.service}_${creator.id}")
                                                OnlyhavenModelRow(
                                                    creator = creator,
                                                    palette = palette,
                                                    accent = accent,
                                                    circleBorderColor = settingsColors.divider,
                                                    isSaved = isSaved,
                                                    onToggleSave = { viewModel.toggleSaveOnlyhavenCreator(creator) },
                                                    onClick = { viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(creator)) },
                                                    itemShape = directoryGroupedItemShape(index, totalGroupedRows),
                                                    colors = settingsColors,
                                                    showDivider = index < totalGroupedRows - 1,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .widthIn(max = 600.dp)
                                                        .animateItem(
                                                            fadeInSpec = AppMotion.DefaultFloatSpec,
                                                            placementSpec = AppMotion.DefaultIntOffsetSpec,
                                                            fadeOutSpec = AppMotion.DefaultFloatSpec
                                                        )
                                                )
                                            }

                                            if (isCreatorsLoadingMore) {
                                                items(
                                                    count = 2,
                                                    key = { "creator_loading_more_skeleton_$it" },
                                                    contentType = { "onlyhaven_skeleton_row" }
                                                ) { idx ->
                                                    val rowIndex = creators.size + idx
                                                    OnlyhavenModelRowSkeleton(
                                                        palette = palette,
                                                        index = rowIndex,
                                                        itemShape = directoryGroupedItemShape(rowIndex, totalGroupedRows),
                                                        colors = settingsColors,
                                                        showDivider = rowIndex < totalGroupedRows - 1,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .widthIn(max = 600.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // POSTS TAB (Adaptive 2 / 3 / 4 Column Borderless Grid matching Pawchive)
                            val postsState = when {
                                (isPostsLoading || !hasRequestedInitialPostsLoad) && posts.isEmpty() && postsError == null -> 0
                                postsError != null && posts.isEmpty() -> 1
                                posts.isEmpty() -> 2
                                else -> 3
                            }

                            val gridSpacing = remember(postGridColumns) {
                                when (postGridColumns) {
                                    2 -> 8.dp
                                    3 -> 5.dp
                                    else -> 4.dp
                                }
                            }

                            val cardCornerRadius = remember(postGridColumns) {
                                when (postGridColumns) {
                                    2 -> 10.dp
                                    3 -> 7.dp
                                    else -> 5.dp
                                }
                            }

                            val postsHeaderText = remember(
                                postSearchQuery,
                                postServiceFilter,
                                postMediaFilter,
                                postGenderFilter,
                                postSortMode,
                                posts.size
                            ) {
                                val parts = mutableListOf("Posts")
                                if (postServiceFilter != OnlyhavenServiceFilter.ALL) {
                                    parts.add(postServiceFilter.displayName)
                                }
                                if (postMediaFilter != OnlyhavenPostMediaFilter.ALL) {
                                    parts.add(postMediaFilter.displayName)
                                }
                                if (postGenderFilter != OnlyhavenGenderFilter.WOMAN) {
                                    parts.add(postGenderFilter.displayName)
                                }
                                parts.add(postSortMode.displayName)
                                if (postSearchQuery.isNotBlank() && posts.isNotEmpty()) {
                                    parts.add("${posts.size}")
                                }
                                parts.joinToString(" · ")
                            }

                            AnimatedContent(
                                targetState = postsState,
                                transitionSpec = {
                                    AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut
                                },
                                label = "onlyhaven_posts_state",
                                modifier = Modifier.fillMaxSize()
                            ) { state ->
                                when (state) {
                                    0 -> {
                                        LazyVerticalGrid(
                                            columns = GridCells.Fixed(postGridColumns),
                                            contentPadding = PaddingValues(
                                                start = gridSpacing,
                                                end = gridSpacing,
                                                top = 4.dp,
                                                bottom = 116.dp
                                            ),
                                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                                            verticalArrangement = Arrangement.spacedBy(gridSpacing),
                                            userScrollEnabled = false,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("onlyhaven_posts_skeleton_list")
                                        ) {
                                            item(
                                                key = "onlyhaven_posts_skeleton_header",
                                                span = { GridItemSpan(maxLineSpan) }
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(
                                                        horizontal = (SettingsTokens.PageGutter - gridSpacing).coerceAtLeast(0.dp)
                                                    )
                                                ) {
                                                    SettingsSectionHeader(text = postsHeaderText)
                                                }
                                            }
                                            items(
                                                count = postGridColumns * 4,
                                                key = { "onlyhaven_post_skeleton_$it" }
                                            ) { idx ->
                                                OnlyhavenPostGridCardSkeleton(
                                                    index = idx,
                                                    gridColumns = postGridColumns,
                                                    cornerRadius = cardCornerRadius,
                                                    colors = settingsColors
                                                )
                                            }
                                        }
                                    }

                                    1 -> {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = SettingsTokens.PageGutter, vertical = 20.dp),
                                            contentAlignment = Alignment.TopCenter
                                        ) {
                                            DirectoryEmptyStateCard(
                                                icon = appIcon(AppIconRole.ERROR),
                                                title = "Connection issue",
                                                subtitle = postsError ?: "Failed to load Onlyhaven posts",
                                                actionLabel = "Retry",
                                                onActionClick = { viewModel.loadOnlyhavenPosts(page = 1) },
                                                colors = settingsColors,
                                                modifier = Modifier
                                                    .widthIn(max = 600.dp)
                                                    .testTag("onlyhaven_posts_error_card")
                                            )
                                        }
                                    }

                                    2 -> {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(horizontal = SettingsTokens.PageGutter, vertical = 20.dp),
                                            contentAlignment = Alignment.TopCenter
                                        ) {
                                            DirectoryEmptyStateCard(
                                                icon = appIcon(AppIconRole.GALLERY),
                                                title = "No posts found",
                                                subtitle = if (postSearchQuery.isNotBlank()) {
                                                    "Try a different search keyword or filter."
                                                } else {
                                                    "No posts available for this filter."
                                                },
                                                colors = settingsColors,
                                                modifier = Modifier
                                                    .widthIn(max = 600.dp)
                                                    .testTag("onlyhaven_posts_empty_card")
                                            )
                                        }
                                    }

                                    else -> {
                                        LazyVerticalGrid(
                                            state = postsGridState,
                                            columns = GridCells.Fixed(postGridColumns),
                                            contentPadding = PaddingValues(
                                                start = gridSpacing,
                                                end = gridSpacing,
                                                top = 4.dp,
                                                bottom = 116.dp
                                            ),
                                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                                            verticalArrangement = Arrangement.spacedBy(gridSpacing),
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("onlyhaven_posts_grid")
                                        ) {
                                            item(
                                                key = "onlyhaven_posts_header",
                                                span = { GridItemSpan(maxLineSpan) }
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(
                                                        horizontal = (SettingsTokens.PageGutter - gridSpacing).coerceAtLeast(0.dp)
                                                    )
                                                ) {
                                                    SettingsSectionHeader(text = postsHeaderText)
                                                }
                                            }

                                            items(
                                                items = posts,
                                                key = { entry -> "onlyhaven_post_${entry.creatorService}_${entry.postId}_${entry.mediaItem.sha256}" },
                                                contentType = { "onlyhaven_post_grid_card" }
                                            ) { entry ->
                                                OnlyhavenPostGridCard(
                                                    entry = entry,
                                                    gridColumns = postGridColumns,
                                                    cornerRadius = cardCornerRadius,
                                                    accent = accent,
                                                    onOpenCreator = {
                                                        if (entry.creatorId.isNotBlank()) {
                                                            viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(entry.toCreator()))
                                                        }
                                                    },
                                                    onClick = {
                                                        selectedPreviewPost = entry
                                                    },
                                                    colors = settingsColors
                                                )
                                            }

                                            if (isPostsLoadingMore) {
                                                items(
                                                    count = postGridColumns * 2,
                                                    key = { "onlyhaven_post_more_skeleton_$it" },
                                                    contentType = { "onlyhaven_post_skeleton" }
                                                ) { idx ->
                                                    OnlyhavenPostGridCardSkeleton(
                                                        index = idx,
                                                        gridColumns = postGridColumns,
                                                        cornerRadius = cardCornerRadius,
                                                        colors = settingsColors
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val showScrollToTop by remember(postGridColumns) {
                        derivedStateOf {
                            val currentTab = if (pagerState.isScrollInProgress) pagerState.targetPage else pagerState.currentPage
                            if (currentTab == 0) {
                                creatorsListState.firstVisibleItemIndex > 2 ||
                                    (creatorsListState.firstVisibleItemIndex > 0 && creatorsListState.firstVisibleItemScrollOffset > 80)
                            } else {
                                postsGridState.firstVisibleItemIndex > postGridColumns * 2 ||
                                    (postsGridState.firstVisibleItemIndex > 0 && postsGridState.firstVisibleItemScrollOffset > 120)
                            }
                        }
                    }

                    ScrollToTopButton(
                        visible = showScrollToTop,
                        onClick = {
                            coroutineScope.launch {
                                if (displayTab == 0) {
                                    creatorsListState.scrollToTopAndReset(creatorsScrollKey, viewModel)
                                } else {
                                    postsGridState.scrollToTopAndReset(postsScrollKey, viewModel)
                                }
                            }
                        },
                        modifier = Modifier.align(Alignment.BottomEnd),
                        size = 42.dp,
                        bottomPadding = 104.dp,
                        endPadding = 18.dp
                    )
                }
            }
        }

        // Full-screen Onlyhaven Media Preview Overlay (kept mounted during exit fade-out)
        if (activePreviewCreator != null && (selectedPreviewPost != null || retainedPreviewPost != null)) {
            OnlyhavenPreviewOverlay(
                parentPost = selectedPreviewPost?.mediaItem,
                creator = activePreviewCreator,
                initialIndex = 0,
                onDismiss = { selectedPreviewPost = null },
                viewModel = viewModel,
                onCreatorClick = if (activePreviewCreator.id.isNotBlank()) {
                    { targetCreator ->
                        selectedPreviewPost = null
                        viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(targetCreator))
                    }
                } else null
            )
        }

        if (showSortMenu) {
            if (activeTab == 0) {
                OnlyhavenCreatorsFilterBottomSheet(
                    currentSort = creatorSortMode,
                    currentService = creatorServiceFilter,
                    currentGender = creatorGenderFilter,
                    onSelectSort = { viewModel.setOnlyhavenSortMode(it) },
                    onSelectService = { viewModel.setOnlyhavenCreatorServiceFilter(it) },
                    onSelectGender = { viewModel.setOnlyhavenCreatorGenderFilter(it) },
                    onReset = { viewModel.resetOnlyhavenCreatorsFilters() },
                    onDismiss = { showSortMenu = false }
                )
            } else {
                OnlyhavenPostsFilterBottomSheet(
                    currentSort = postSortMode,
                    currentService = postServiceFilter,
                    currentMediaFilter = postMediaFilter,
                    currentGender = postGenderFilter,
                    currentGridColumns = postGridColumns,
                    onSelectSort = { viewModel.setOnlyhavenPostSortMode(it) },
                    onSelectService = { viewModel.setOnlyhavenPostServiceFilter(it) },
                    onSelectMediaFilter = { viewModel.setOnlyhavenPostMediaFilter(it) },
                    onSelectGender = { viewModel.setOnlyhavenPostGenderFilter(it) },
                    onSelectGridColumns = { viewModel.setOnlyhavenPostGridColumns(it) },
                    onReset = { viewModel.resetOnlyhavenPostsFilters() },
                    onDismiss = { showSortMenu = false }
                )
            }
        }
    }
}

@Composable
internal fun OnlyhavenSettingsTopBar(
    title: String,
    statusBarTopPadding: Dp,
    isSearchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onOpenSort: (() -> Unit)? = null,
    hasActiveFilterDot: Boolean = false,
    onOpenPawchive: (() -> Unit)? = null,
    onOpenSaved: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    searchPlaceholder: String = "Search creators...",
    searchToggleTestTag: String = "onlyhaven_search_toggle_button",
    searchInputTestTag: String = "onlyhaven_search_input",
    colors: SettingsColors = rememberSettingsColors()
) {
    val accent = LocalAccentColor.current
    val totalHeight = statusBarTopPadding + SettingsTokens.TopBarHeight
    val focusRequester = remember { FocusRequester() }

    TopheadInlineSearchFocusEffect(
        isSearchActive = isSearchExpanded,
        focusRequester = focusRequester
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(totalHeight)
            .background(colors.background)
            .clipToBounds()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusBarTopPadding)
                .height(SettingsTokens.TopBarHeight),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = isSearchExpanded,
                transitionSpec = topheadInlineSearchTransitionSpec(),
                label = "onlyhaven_topbar_search_switch",
                modifier = Modifier.fillMaxSize()
            ) { searchOpen ->
                if (searchOpen) {
                    TopheadInlineSearchRow(
                        searchQuery = searchQuery,
                        onSearchQueryChange = onSearchQueryChange,
                        onCloseSearch = onToggleSearch,
                        placeholder = searchPlaceholder,
                        focusRequester = focusRequester,
                        searchInputTestTag = searchInputTestTag,
                        closeSearchTestTag = searchToggleTestTag,
                        clearSearchTestTag = "${searchInputTestTag}_clear",
                        colors = colors
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (onBack != null) {
                                SettingsCircleIconButton(
                                    icon = appIcon(AppIconRole.BACK),
                                    contentDescription = "Back",
                                    onClick = onBack,
                                    colors = colors,
                                    modifier = Modifier.testTag("back_button")
                                )
                            } else {
                                Spacer(modifier = Modifier.width(8.dp))
                            }

                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 20.sp,
                                    lineHeight = 24.sp
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.SEARCH),
                                contentDescription = "Search",
                                onClick = onToggleSearch,
                                colors = colors,
                                modifier = Modifier.testTag(searchToggleTestTag)
                            )

                            if (onOpenPawchive != null) {
                                SettingsCircleIconButton(
                                    icon = appIcon(AppIconRole.PAW),
                                    contentDescription = "Pawchive",
                                    onClick = onOpenPawchive,
                                    colors = colors,
                                    modifier = Modifier.testTag("onlyhaven_pawchive_button")
                                )
                            }

                            if (onOpenSort != null) {
                                HeaderActionIconButton(
                                    onClick = onOpenSort,
                                    colors = colors,
                                    modifier = Modifier.testTag("onlyhaven_sort_button"),
                                    overlay = if (hasActiveFilterDot) {
                                        { showCircles ->
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .padding(
                                                        top = if (showCircles) 7.dp else 9.dp,
                                                        end = if (showCircles) 7.dp else 9.dp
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
                                        contentDescription = "Sort & Filter",
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(iconSize)
                                    )
                                }
                            }

                            if (onOpenSaved != null) {
                                SettingsCircleIconButton(
                                    icon = appIcon(AppIconRole.BOOKMARK),
                                    contentDescription = "Saved Creators & Media",
                                    onClick = onOpenSaved,
                                    colors = colors,
                                    modifier = Modifier.testTag("onlyhaven_saved_button")
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
