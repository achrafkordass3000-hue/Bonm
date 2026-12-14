package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.network.OnlyhavenCreator
import com.example.network.PawchiveCreatorSortMode
import com.example.network.PawchivePostEntry
import com.example.network.PawchivePostSortMode
import com.example.network.PawchiveScraper
import com.example.network.PawchiveServiceFilter
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.ElasticTabHorizontalPager
import com.example.ui.components.GroupedCard
import com.example.ui.components.LocalBottomSheetDismiss
import com.example.ui.components.OnlyhavenModelRow
import com.example.ui.components.OnlyhavenModelRowSkeleton
import com.example.ui.components.PawchiveVerticalPostPreview
import com.example.ui.components.ScrollToTopButton
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.SlidingCapsuleTabBar
import com.example.ui.components.formatOnlyhavenServiceLabel
import com.example.ui.components.rememberRestorableLazyGridState
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSceneCoverRevealAlphaState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.rememberSyncedTabPagerState
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PawchiveScreen(
    viewModel: MainViewModel
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val coroutineScope = rememberCoroutineScope()

    val activeTab by viewModel.pawchiveActiveTab.collectAsStateWithLifecycle() // 0 = Creators, 1 = Posts
    val (pagerState, selectPawchiveTab) = rememberSyncedTabPagerState(
        selectedTab = activeTab,
        pageCount = 2,
        onTabSelected = { viewModel.setPawchiveActiveTab(it) }
    )
    val displayTab = if (pagerState.isScrollInProgress) pagerState.targetPage else activeTab

    // Creators State
    val creators by viewModel.pawchiveCreators.collectAsStateWithLifecycle()
    val isCreatorsLoading by viewModel.isPawchiveCreatorsLoading.collectAsStateWithLifecycle()
    val isCreatorsLoadingMore by viewModel.isPawchiveCreatorsLoadingMore.collectAsStateWithLifecycle()
    val creatorsCanLoadMore by viewModel.pawchiveCreatorsCanLoadMore.collectAsStateWithLifecycle()
    val creatorsCurrentPage by viewModel.pawchiveCreatorsCurrentPage.collectAsStateWithLifecycle()
    val creatorsError by viewModel.pawchiveCreatorsError.collectAsStateWithLifecycle()
    val creatorSearchQuery by viewModel.pawchiveCreatorSearchQuery.collectAsStateWithLifecycle()
    val creatorSortMode by viewModel.pawchiveCreatorSortMode.collectAsStateWithLifecycle()
    val creatorServiceFilter by viewModel.pawchiveCreatorServiceFilter.collectAsStateWithLifecycle()

    // Posts State
    val posts by viewModel.pawchivePosts.collectAsStateWithLifecycle()
    val isPostsLoading by viewModel.isPawchivePostsLoading.collectAsStateWithLifecycle()
    val isPostsLoadingMore by viewModel.isPawchivePostsLoadingMore.collectAsStateWithLifecycle()
    val postsCanLoadMore by viewModel.pawchivePostsCanLoadMore.collectAsStateWithLifecycle()
    val postsCurrentPage by viewModel.pawchivePostsCurrentPage.collectAsStateWithLifecycle()
    val postsError by viewModel.pawchivePostsError.collectAsStateWithLifecycle()
    val postSearchQuery by viewModel.pawchivePostSearchQuery.collectAsStateWithLifecycle()
    val postSortMode by viewModel.pawchivePostSortMode.collectAsStateWithLifecycle()
    val postServiceFilter by viewModel.pawchivePostServiceFilter.collectAsStateWithLifecycle()
    val postGridColumns by viewModel.pawchivePostGridColumns.collectAsStateWithLifecycle()

    var hasRequestedInitialCreatorsLoad by remember {
        mutableStateOf(creators.isNotEmpty() || activeTab == 0 || isCreatorsLoading)
    }
    var hasRequestedInitialPostsLoad by remember {
        mutableStateOf(posts.isNotEmpty() || activeTab == 1 || isPostsLoading)
    }

    // Saved State (independent Pawchive store)
    val savedCreators by viewModel.savedPawchiveCreators.collectAsStateWithLifecycle()
    val savedCreatorKeys by viewModel.savedPawchiveCreatorKeys.collectAsStateWithLifecycle()

    val currentSearchQuery = if (displayTab == 0) creatorSearchQuery else postSearchQuery
    var isSearchExpanded by remember { mutableStateOf(currentSearchQuery.isNotEmpty()) }
    var showSortSheet by remember { mutableStateOf(false) }
    var selectedPreviewPost by remember { mutableStateOf<PawchivePostEntry?>(null) }
    var retainedPreviewPost by remember { mutableStateOf<PawchivePostEntry?>(null) }
    LaunchedEffect(selectedPreviewPost) {
        if (selectedPreviewPost != null) {
            retainedPreviewPost = selectedPreviewPost
        } else if (retainedPreviewPost != null) {
            delay(AppMotion.DefaultDurationMs.toLong() + 60L)
            retainedPreviewPost = null
        }
    }

    val activePreviewCreator = remember(selectedPreviewPost, retainedPreviewPost, savedCreators) {
        val entry = (selectedPreviewPost ?: retainedPreviewPost) ?: return@remember null
        savedCreators.find { it.service.equals(entry.service, ignoreCase = true) && it.id == entry.creatorId }
            ?: OnlyhavenCreator(
                id = entry.creatorId,
                name = entry.creatorName,
                displayName = entry.creatorName,
                service = entry.service,
                profileUrl = PawchiveScraper.buildCreatorProfileUrl(entry.service, entry.creatorId),
                avatarUrl = entry.creatorAvatarUrl,
                headerUrl = PawchiveScraper.buildCreatorBannerUrl(entry.service, entry.creatorId)
            )
    }

    val focusManager = LocalFocusManager.current
    val creatorsFilterResetKey = "${creatorSortMode.name}_${creatorServiceFilter.name}"
    val postsFilterResetKey = "${postSortMode.name}_${postServiceFilter.name}_${postGridColumns}"

    val creatorsScrollKey = remember(creatorsFilterResetKey) {
        "pawchive_creators_$creatorsFilterResetKey"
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
        "pawchive_posts_grid_$postsFilterResetKey"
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

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(activeTab) {
        if (activeTab == 0) {
            hasRequestedInitialCreatorsLoad = true
            if (creators.isEmpty() && !isCreatorsLoading) {
                com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
                viewModel.loadPawchiveCreators(page = 1)
            }
        } else if (activeTab == 1) {
            hasRequestedInitialPostsLoad = true
            if (posts.isEmpty() && !isPostsLoading) {
                com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
                viewModel.loadPawchivePosts(page = 1)
            }
        }
    }

    LaunchedEffect(pagerState.targetPage) {
        if (pagerState.targetPage == 0) {
            hasRequestedInitialCreatorsLoad = true
        } else if (pagerState.targetPage == 1) {
            hasRequestedInitialPostsLoad = true
        }
    }

    // Infinite scroll for Creators tab (guarded by item count & clean error check)
    var lastCreatorsPaginatedCount by remember(creatorSortMode, creatorServiceFilter, creatorSearchQuery) {
        mutableIntStateOf(0)
    }
    LaunchedEffect(creators.size) {
        if (creators.size < lastCreatorsPaginatedCount) {
            lastCreatorsPaginatedCount = 0
        }
    }
    val shouldLoadMoreCreators = remember {
        derivedStateOf {
            val layoutInfo = creatorsListState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 6
        }
    }

    LaunchedEffect(
        activeTab,
        shouldLoadMoreCreators.value,
        creatorsCanLoadMore,
        isCreatorsLoading,
        isCreatorsLoadingMore,
        creatorsError,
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
            viewModel.loadPawchiveCreators(
                page = creatorsCurrentPage + 1,
                append = true
            )
        }
    }

    // Infinite scroll for Posts grid tab (guarded by item count & clean error check)
    var lastPostsPaginatedCount by remember(postSortMode, postServiceFilter, postSearchQuery) {
        mutableIntStateOf(0)
    }
    LaunchedEffect(posts.size) {
        if (posts.size < lastPostsPaginatedCount) {
            lastPostsPaginatedCount = 0
        }
    }
    val shouldLoadMorePosts = remember(postGridColumns) {
        derivedStateOf {
            val layoutInfo = postsGridState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            val threshold = (postGridColumns * 3).coerceAtLeast(6)
            totalItems > 0 && lastVisible >= totalItems - threshold
        }
    }

    LaunchedEffect(
        activeTab,
        shouldLoadMorePosts.value,
        postsCanLoadMore,
        isPostsLoading,
        isPostsLoadingMore,
        postsError,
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
            viewModel.loadPawchivePosts(
                page = postsCurrentPage + 1,
                append = true
            )
        }
    }

    com.example.ui.components.SafeScreenBackHandler {
        com.example.ui.components.handleScreenBack(
            hasActiveOverlay = selectedPreviewPost != null,
            onDismissOverlay = { selectedPreviewPost = null },
            isSearchExpanded = isSearchExpanded,
            searchQuery = currentSearchQuery,
            onClearSearch = {
                if (displayTab == 0) {
                    viewModel.setPawchiveCreatorSearchQuery("")
                } else {
                    viewModel.setPawchivePostSearchQuery("")
                }
            },
            onCollapseSearch = { isSearchExpanded = false },
            clearSearchOnHeaderBack = false,
            onExitScreen = { viewModel.navigateBack() }
        )
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = settingsColors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                PawchiveTopBar(
                    title = "Pawchive",
                    statusBarTopPadding = statusBarTopPadding,
                    isSearchExpanded = isSearchExpanded,
                    searchQuery = currentSearchQuery,
                    onSearchQueryChange = { newQuery ->
                        if (displayTab == 0) {
                            viewModel.setPawchiveCreatorSearchQuery(newQuery)
                        } else {
                            viewModel.setPawchivePostSearchQuery(newQuery)
                        }
                    },
                    onToggleSearch = {
                        if (isSearchExpanded) {
                            if (displayTab == 0 && creatorSearchQuery.isNotEmpty()) {
                                viewModel.setPawchiveCreatorSearchQuery("")
                            } else if (displayTab == 1 && postSearchQuery.isNotEmpty()) {
                                viewModel.setPawchivePostSearchQuery("")
                            }
                            isSearchExpanded = false
                        } else {
                            isSearchExpanded = true
                        }
                    },
                    onOpenSort = { showSortSheet = true },
                    onOpenSaved = { viewModel.navigateTo(ScreenState.PawchiveSaved) },
                    onBack = {
                        com.example.ui.components.handleScreenBack(
                            hasActiveOverlay = selectedPreviewPost != null,
                            onDismissOverlay = { selectedPreviewPost = null },
                            isSearchExpanded = isSearchExpanded,
                            searchQuery = currentSearchQuery,
                            onClearSearch = {
                                if (displayTab == 0) {
                                    viewModel.setPawchiveCreatorSearchQuery("")
                                } else {
                                    viewModel.setPawchivePostSearchQuery("")
                                }
                            },
                            onCollapseSearch = { isSearchExpanded = false },
                            clearSearchOnHeaderBack = true,
                            onExitScreen = { viewModel.navigateBack() }
                        )
                    },
                    searchPlaceholder = if (displayTab == 0) "Search creators..." else "Search posts...",
                    searchToggleTestTag = "pawchive_search_toggle_button",
                    searchInputTestTag = "pawchive_search_input",
                    accent = accent,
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
                    onSelectTab = selectPawchiveTab,
                    colors = settingsColors,
                    testTagPrefix = "pawchive_tab",
                    pagerState = pagerState
                )

                // Main Content Area
                Box(modifier = Modifier.fillMaxSize()) {
                    ElasticTabHorizontalPager(
                        state = pagerState,
                        pageCount = 2,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("pawchive_pager")
                    ) { tab ->
                        if (tab == 0) {
                            // CREATORS TAB
                            val creatorsState = when {
                                (isCreatorsLoading || !hasRequestedInitialCreatorsLoad) && creators.isEmpty() && creatorsError == null -> 0
                                creatorsError != null && creators.isEmpty() -> 1
                                creators.isEmpty() -> 2
                                else -> 3
                            }

                            AnimatedContent(
                                targetState = creatorsState,
                                transitionSpec = {
                                    AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut
                                },
                                label = "pawchive_creators_state",
                                modifier = Modifier.fillMaxSize()
                            ) { state ->
                                when (state) {
                                    0 -> {
                                        LazyColumn(
                                            contentPadding = PaddingValues(
                                                start = SettingsTokens.PageGutter,
                                                end = SettingsTokens.PageGutter,
                                                top = 4.dp,
                                                bottom = 96.dp
                                            ),
                                            userScrollEnabled = false,
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("pawchive_creators_skeleton_list")
                                        ) {
                                            item(key = "pawchive_creators_skeleton_header") {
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
                                                key = { "pawchive_creator_skeleton_$it" }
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
                                                subtitle = creatorsError ?: "Failed to connect to Pawchive",
                                                actionLabel = "Retry",
                                                onActionClick = { viewModel.loadPawchiveCreators(page = 1) },
                                                colors = settingsColors,
                                                modifier = Modifier
                                                    .widthIn(max = 600.dp)
                                                    .testTag("pawchive_creators_error_card")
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
                                                icon = appIcon(AppIconRole.PAW),
                                                title = "No creators found",
                                                subtitle = if (creatorSearchQuery.isNotBlank()) {
                                                    "Try a different creator name or service filter."
                                                } else {
                                                    "No creators available for this filter."
                                                },
                                                colors = settingsColors,
                                                modifier = Modifier
                                                    .widthIn(max = 600.dp)
                                                    .testTag("pawchive_creators_empty_card")
                                            )
                                        }
                                    }

                                    else -> {
                                        val totalRows = creators.size + if (isCreatorsLoadingMore) 2 else 0
                                        val headerText = remember(
                                            creatorSearchQuery,
                                            creatorServiceFilter,
                                            creatorSortMode,
                                            creators.size
                                        ) {
                                            val parts = mutableListOf("Creators")
                                            if (creatorServiceFilter != PawchiveServiceFilter.ALL) {
                                                parts.add(creatorServiceFilter.displayName)
                                            }
                                            parts.add(creatorSortMode.displayName)
                                            if (creatorSearchQuery.isNotBlank()) {
                                                parts.add("${creators.size} loaded")
                                            }
                                            parts.joinToString(" · ")
                                        }

                                        LazyColumn(
                                            state = creatorsListState,
                                            contentPadding = PaddingValues(
                                                start = SettingsTokens.PageGutter,
                                                end = SettingsTokens.PageGutter,
                                                top = 4.dp,
                                                bottom = 96.dp
                                            ),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("pawchive_creators_list")
                                        ) {
                                            item(key = "pawchive_creators_header") {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .widthIn(max = 600.dp)
                                                ) {
                                                    SettingsSectionHeader(text = headerText)
                                                }
                                            }

                                            itemsIndexed(
                                                items = creators,
                                                key = { _, creator -> "pawchive_creator_${creator.service}_${creator.id}" },
                                                contentType = { _, _ -> "pawchive_creator_row" }
                                            ) { index, creator ->
                                                val isSaved = savedCreatorKeys.contains("${creator.service}_${creator.id}")
                                                OnlyhavenModelRow(
                                                    creator = creator,
                                                    palette = palette,
                                                    accent = accent,
                                                    circleBorderColor = settingsColors.divider,
                                                    isSaved = isSaved,
                                                    onToggleSave = { viewModel.toggleSavePawchiveCreator(creator) },
                                                    onClick = {
                                                        viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(creator))
                                                    },
                                                    itemShape = directoryGroupedItemShape(index, totalRows),
                                                    colors = settingsColors,
                                                    showDivider = index < totalRows - 1,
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
                                                    key = { "pawchive_creator_more_skeleton_$it" },
                                                    contentType = { "pawchive_creator_skeleton" }
                                                ) { idx ->
                                                    val rowIndex = creators.size + idx
                                                    OnlyhavenModelRowSkeleton(
                                                        palette = palette,
                                                        index = rowIndex,
                                                        itemShape = directoryGroupedItemShape(rowIndex, totalRows),
                                                        colors = settingsColors,
                                                        showDivider = rowIndex < totalRows - 1,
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
                            // POSTS TAB (Adaptive 2 / 3 / 4 Column Grid in Settings Design Language)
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

                            val headerText = remember(
                                postSearchQuery,
                                postServiceFilter,
                                postSortMode,
                                posts.size
                            ) {
                                val parts = mutableListOf("Posts")
                                if (postServiceFilter != PawchiveServiceFilter.ALL) {
                                    parts.add(postServiceFilter.displayName)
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
                                label = "pawchive_posts_state",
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
                                                bottom = 96.dp
                                            ),
                                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                                            verticalArrangement = Arrangement.spacedBy(gridSpacing),
                                            userScrollEnabled = false,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("pawchive_posts_skeleton_list")
                                        ) {
                                            item(
                                                key = "pawchive_posts_skeleton_header",
                                                span = { GridItemSpan(maxLineSpan) }
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(
                                                        horizontal = (SettingsTokens.PageGutter - gridSpacing).coerceAtLeast(0.dp)
                                                    )
                                                ) {
                                                    SettingsSectionHeader(text = headerText)
                                                }
                                            }
                                            items(
                                                count = postGridColumns * 4,
                                                key = { "pawchive_post_skeleton_$it" }
                                            ) { idx ->
                                                PawchivePostGridCardSkeleton(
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
                                                subtitle = postsError ?: "Failed to load Pawchive posts",
                                                actionLabel = "Retry",
                                                onActionClick = { viewModel.loadPawchivePosts(page = 1) },
                                                colors = settingsColors,
                                                modifier = Modifier
                                                    .widthIn(max = 600.dp)
                                                    .testTag("pawchive_posts_error_card")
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
                                                    "Try a different search keyword or service filter."
                                                } else {
                                                    "No posts available right now."
                                                },
                                                colors = settingsColors,
                                                modifier = Modifier
                                                    .widthIn(max = 600.dp)
                                                    .testTag("pawchive_posts_empty_card")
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
                                                bottom = 96.dp
                                            ),
                                            horizontalArrangement = Arrangement.spacedBy(gridSpacing),
                                            verticalArrangement = Arrangement.spacedBy(gridSpacing),
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("pawchive_posts_list")
                                        ) {
                                            item(
                                                key = "pawchive_posts_header",
                                                span = { GridItemSpan(maxLineSpan) }
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(
                                                        horizontal = (SettingsTokens.PageGutter - gridSpacing).coerceAtLeast(0.dp)
                                                    )
                                                ) {
                                                    SettingsSectionHeader(text = headerText)
                                                }
                                            }

                                            items(
                                                items = posts,
                                                key = { entry -> "pawchive_post_${entry.service}_${entry.postId}" },
                                                contentType = { "pawchive_post_grid_card" }
                                            ) { entry ->
                                                val entryCreator = remember(
                                                    entry.service,
                                                    entry.creatorId,
                                                    entry.creatorName,
                                                    entry.creatorAvatarUrl
                                                ) {
                                                    OnlyhavenCreator(
                                                        id = entry.creatorId,
                                                        name = entry.creatorName,
                                                        displayName = entry.creatorName,
                                                        service = entry.service,
                                                        profileUrl = PawchiveScraper.buildCreatorProfileUrl(entry.service, entry.creatorId),
                                                        avatarUrl = entry.creatorAvatarUrl,
                                                        headerUrl = PawchiveScraper.buildCreatorBannerUrl(entry.service, entry.creatorId)
                                                    )
                                                }

                                                PawchivePostGridCard(
                                                    entry = entry,
                                                    gridColumns = postGridColumns,
                                                    cornerRadius = cardCornerRadius,
                                                    accent = accent,
                                                    onOpenCreator = {
                                                        viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(entryCreator))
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
                                                    key = { "pawchive_post_more_skeleton_$it" },
                                                    contentType = { "pawchive_post_skeleton" }
                                                ) { idx ->
                                                    PawchivePostGridCardSkeleton(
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
                        bottomPadding = 28.dp,
                        endPadding = 18.dp
                    )
                }
            }
        }

        val activeOverlayPost = selectedPreviewPost ?: retainedPreviewPost
        if (activePreviewCreator != null && activeOverlayPost != null) {
            PawchiveVerticalPostPreview(
                parentPost = selectedPreviewPost?.mediaItem,
                creator = activePreviewCreator,
                initialIndex = 0,
                postTitleOverride = activeOverlayPost.title,
                postExcerptOverride = activeOverlayPost.excerpt,
                onDismiss = { selectedPreviewPost = null },
                viewModel = viewModel,
                onCreatorClick = { targetCreator ->
                    selectedPreviewPost = null
                    viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(targetCreator))
                }
            )
        }

        if (showSortSheet) {
            if (activeTab == 0) {
                PawchiveCreatorsFilterBottomSheet(
                    currentSort = creatorSortMode,
                    currentService = creatorServiceFilter,
                    onSelectSort = { viewModel.setPawchiveCreatorSortMode(it) },
                    onSelectService = { viewModel.setPawchiveCreatorServiceFilter(it) },
                    onReset = { viewModel.resetPawchiveCreatorFilters() },
                    onDismiss = { showSortSheet = false }
                )
            } else {
                PawchivePostsFilterBottomSheet(
                    currentSort = postSortMode,
                    currentService = postServiceFilter,
                    currentGridColumns = postGridColumns,
                    onSelectSort = { viewModel.setPawchivePostSortMode(it) },
                    onSelectService = { viewModel.setPawchivePostServiceFilter(it) },
                    onSelectGridColumns = { viewModel.setPawchivePostGridColumns(it) },
                    onReset = { viewModel.resetPawchivePostFilters() },
                    onDismiss = { showSortSheet = false }
                )
            }
        }
    }
}

/**
 * Top Bar for Pawchive using the exact same inline borderless [BasicTextField] search field,
 * [AnimatedVisibility] clear button, and [SizeTransform] horizontal cross-slide animation as Home ([com.example.ui.components.AppTophead]).
 */
@Composable
internal fun PawchiveTopBar(
    title: String,
    statusBarTopPadding: Dp,
    isSearchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: () -> Unit,
    onOpenSort: () -> Unit,
    onOpenSaved: (() -> Unit)? = null,
    onBack: () -> Unit,
    searchPlaceholder: String,
    searchToggleTestTag: String,
    searchInputTestTag: String,
    accent: Color,
    colors: SettingsColors
) {
    val totalHeight = statusBarTopPadding + SettingsTokens.TopBarHeight
    val focusRequester = remember { FocusRequester() }

    com.example.ui.components.TopheadInlineSearchFocusEffect(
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
                transitionSpec = com.example.ui.components.topheadInlineSearchTransitionSpec(),
                label = "pawchive_tophead_inline_search_transition",
                modifier = Modifier.fillMaxSize()
            ) { searching ->
                if (searching) {
                    com.example.ui.components.TopheadInlineSearchRow(
                        searchQuery = searchQuery,
                        onSearchQueryChange = onSearchQueryChange,
                        onCloseSearch = onToggleSearch,
                        placeholder = searchPlaceholder,
                        focusRequester = focusRequester,
                        searchInputTestTag = searchInputTestTag,
                        closeSearchTestTag = "close_search_button",
                        clearSearchTestTag = "${searchInputTestTag}_clear",
                        colors = colors
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.BACK),
                                contentDescription = "Back",
                                onClick = onBack,
                                colors = colors,
                                modifier = Modifier.testTag("back_button")
                            )

                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = (-0.5).sp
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

                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.SORT),
                                contentDescription = "Sort",
                                onClick = onOpenSort,
                                colors = colors,
                                modifier = Modifier.testTag("pawchive_sort_button")
                            )

                            if (onOpenSaved != null) {
                                SettingsCircleIconButton(
                                    icon = appIcon(AppIconRole.BOOKMARK),
                                    contentDescription = "Saved Creators & Posts",
                                    onClick = onOpenSaved,
                                    colors = colors,
                                    modifier = Modifier.testTag("pawchive_saved_button")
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
 * Adaptive Settings-styled Post Grid Card without borders, with subtle corner roundness,
 * and without inline heart button (saving is handled inside PawchiveVerticalPostPreview).
 */
@Composable
internal fun LazyGridItemScope.PawchivePostGridCard(
    entry: PawchivePostEntry,
    gridColumns: Int,
    cornerRadius: androidx.compose.ui.unit.Dp,
    accent: Color,
    onOpenCreator: () -> Unit,
    onClick: () -> Unit,
    colors: SettingsColors = rememberSettingsColors(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbUrl = entry.mediaItem.thumbnailUrl.ifBlank { entry.mediaItem.originalUrl }
    val serviceLabel = remember(entry.service) { formatOnlyhavenServiceLabel(entry.service) }
    val dateLabel = remember(entry.publishedAt) { formatPawchiveShortDate(entry.publishedAt) }
    val isVideo = remember(entry.mediaItem) {
        val atts = entry.mediaItem.postAttachments.ifEmpty { listOf(entry.mediaItem) }
        atts.any { it.kind.equals("video", ignoreCase = true) }
    }
    val cardShape = RoundedCornerShape(cornerRadius)

    val decodePx = remember(gridColumns) {
        when (gridColumns) {
            2 -> 420
            3 -> 300
            else -> 220
        }
    }

    Column(
        modifier = modifier
            .animateItem(
                fadeInSpec = AppMotion.DefaultFloatSpec,
                placementSpec = AppMotion.DefaultIntOffsetSpec,
                fadeOutSpec = AppMotion.DefaultFloatSpec
            )
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.cardContainer)
            .clickable(onClick = onClick)
            .testTag("pawchive_post_row_${entry.postId}")
    ) {
        // 1. Portrait Media Frame (4:5 aspect ratio)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 5f)
                .background(colors.buttonContainer),
            contentAlignment = Alignment.Center
        ) {
            if (thumbUrl.isNotEmpty()) {
                val thumbRequest = remember(thumbUrl, decodePx, context) {
                    ImageRequest.Builder(context)
                        .data(thumbUrl)
                        .size(decodePx, (decodePx * 5) / 4)
                        .precision(Precision.INEXACT)
                        .allowHardware(true)
                        .crossfade(false)
                        .build()
                }
                var isLoaded by remember(thumbUrl) { mutableStateOf(false) }
                var isError by remember(thumbUrl) { mutableStateOf(false) }
                var wasMemoryCacheHit by remember(thumbUrl) { mutableStateOf(false) }

                val thumbAlphaState = rememberSceneCoverRevealAlphaState(
                    isImageLoaded = isLoaded,
                    isImageError = isError,
                    wasMemoryCacheHit = wasMemoryCacheHit,
                    label = "pawchive_grid_thumb_alpha"
                )
                val showShimmer by remember(thumbUrl) {
                    derivedStateOf { thumbAlphaState.value < 0.99f }
                }

                if (showShimmer && !isError) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = 1f - thumbAlphaState.value }
                            .sharedShimmerBackground()
                    )
                }

                if (isError) {
                    Icon(
                        imageVector = appIcon(if (isVideo) AppIconRole.VIDEOCAM else AppIconRole.GALLERY),
                        contentDescription = null,
                        tint = colors.textSecondary.copy(alpha = 0.55f),
                        modifier = Modifier.size(if (gridColumns >= 4) 18.dp else 24.dp)
                    )
                }

                AsyncImage(
                    model = thumbRequest,
                    contentDescription = entry.title,
                    contentScale = ContentScale.Crop,
                    onSuccess = { state ->
                        if (state.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                            wasMemoryCacheHit = true
                        }
                        isLoaded = true
                        isError = false
                    },
                    onError = {
                        isLoaded = true
                        isError = true
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = thumbAlphaState.value }
                )
            } else {
                Icon(
                    imageVector = appIcon(if (isVideo) AppIconRole.VIDEOCAM else AppIconRole.GALLERY),
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(if (gridColumns >= 4) 18.dp else 24.dp)
                )
            }

            // Top-right media badge (Video or Multi-attachment count)
            if (isVideo || entry.attachmentCount > 1) {
                val badgePadding = when (gridColumns) {
                    2 -> 7.dp
                    3 -> 5.dp
                    else -> 4.dp
                }
                if (gridColumns <= 3 && entry.attachmentCount > 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(badgePadding)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Icon(
                            imageVector = appIcon(
                                role = if (isVideo) AppIconRole.VIDEOCAM else AppIconRole.CAROUSEL,
                                isActive = true
                            ),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "${entry.attachmentCount}",
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                } else {
                    val badgeSize = if (gridColumns >= 4) 19.dp else 22.dp
                    val iconSize = if (gridColumns >= 4) 10.5.dp else 12.dp
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(badgePadding)
                            .size(badgeSize)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = appIcon(
                                role = if (isVideo) AppIconRole.VIDEOCAM else AppIconRole.CAROUSEL,
                                isActive = true
                            ),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(iconSize)
                        )
                    }
                }
            }
        }

        // 2. Adaptive Card Footer (scales cleanly for 2, 3, and 4 columns)
        when (gridColumns) {
            2 -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.buttonContainer)
                                .clickable(
                                    role = Role.Button,
                                    onClick = onOpenCreator
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("pawchive_post_creator_chip_${entry.postId}")
                        ) {
                            Text(
                                text = "@${entry.creatorName}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 98.dp)
                            )
                        }

                        val subMeta = remember(serviceLabel, dateLabel) {
                            if (dateLabel.isNotEmpty()) "$serviceLabel · $dateLabel" else serviceLabel
                        }
                        Text(
                            text = subMeta,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 10.5.sp,
                                lineHeight = 14.sp
                            ),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            3 -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 7.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.5.sp,
                            lineHeight = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = "@${entry.creatorName}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(
                                role = Role.Button,
                                onClick = onOpenCreator
                            )
                            .testTag("pawchive_post_creator_chip_${entry.postId}")
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PawchivePostGridCardSkeleton(
    index: Int = 0,
    gridColumns: Int = 3,
    cornerRadius: androidx.compose.ui.unit.Dp = 7.dp,
    colors: SettingsColors = rememberSettingsColors(),
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(cornerRadius)
    val titleFraction = when (index % 3) {
        0 -> 0.78f
        1 -> 0.64f
        else -> 0.86f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.cardContainer)
            .testTag("pawchive_post_skeleton_$index")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 5f)
                .sharedShimmerBackground(staggerIndex = index)
        )

        when (gridColumns) {
            2 -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(titleFraction)
                            .height(13.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .sharedShimmerBackground(staggerIndex = index + 1)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(11.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .sharedShimmerBackground(staggerIndex = index + 2)
                    )
                }
            }

            3 -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 7.dp, vertical = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(titleFraction)
                            .height(11.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .sharedShimmerBackground(staggerIndex = index + 1)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.52f)
                            .height(9.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .sharedShimmerBackground(staggerIndex = index + 2)
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(titleFraction)
                            .height(10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .sharedShimmerBackground(staggerIndex = index + 1)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PawchiveCreatorsFilterBottomSheet(
    currentSort: PawchiveCreatorSortMode,
    currentService: PawchiveServiceFilter,
    onSelectSort: (PawchiveCreatorSortMode) -> Unit,
    onSelectService: (PawchiveServiceFilter) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isNonDefault = currentSort != PawchiveCreatorSortMode.POPULARITY ||
        currentService != PawchiveServiceFilter.ALL

    SettingsModalBottomSheet(
        title = "Sort & Filter Creators",
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        colors = settingsColors,
        trailingAction = if (isNonDefault) {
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
                        .testTag("pawchive_creators_sort_reset_button"),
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
        } else null,
        modifier = Modifier.testTag("pawchive_creators_sort_sheet")
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsSectionHeader(text = "Sort By")
            GroupedCard(colors = settingsColors) {
                PawchiveCreatorSortMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = mode.displayName,
                        selected = currentSort == mode,
                        colors = settingsColors,
                        modifier = Modifier.testTag("pawchive_creator_sort_${mode.name.lowercase()}"),
                        onClick = {
                            onSelectSort(mode)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Service")
            GroupedCard(colors = settingsColors) {
                PawchiveServiceFilter.entries.forEachIndexed { index, filter ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = filter.displayName,
                        selected = currentService == filter,
                        colors = settingsColors,
                        modifier = Modifier.testTag("pawchive_creator_service_${filter.name.lowercase()}"),
                        onClick = {
                            onSelectService(filter)
                            animatedDismiss()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PawchivePostsFilterBottomSheet(
    currentSort: PawchivePostSortMode,
    currentService: PawchiveServiceFilter,
    currentGridColumns: Int,
    onSelectSort: (PawchivePostSortMode) -> Unit,
    onSelectService: (PawchiveServiceFilter) -> Unit,
    onSelectGridColumns: (Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isNonDefault = currentSort != PawchivePostSortMode.RECENT ||
        currentService != PawchiveServiceFilter.ALL ||
        currentGridColumns != 3

    SettingsModalBottomSheet(
        title = "Sort & Filter Posts",
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        colors = settingsColors,
        trailingAction = if (isNonDefault) {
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
                        .testTag("pawchive_posts_sort_reset_button"),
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
        } else null,
        modifier = Modifier.testTag("pawchive_posts_sort_sheet")
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsSectionHeader(text = "Grid Columns")
            GroupedCard(colors = settingsColors) {
                listOf(
                    2 to "2 Columns",
                    3 to "3 Columns",
                    4 to "4 Columns"
                ).forEachIndexed { index, (colCount, label) ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = label,
                        selected = currentGridColumns == colCount,
                        colors = settingsColors,
                        modifier = Modifier.testTag("pawchive_post_sheet_col_$colCount"),
                        onClick = {
                            onSelectGridColumns(colCount)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Feed Order")
            GroupedCard(colors = settingsColors) {
                PawchivePostSortMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = mode.displayName,
                        selected = currentSort == mode,
                        colors = settingsColors,
                        modifier = Modifier.testTag("pawchive_post_sort_${mode.name.lowercase()}"),
                        onClick = {
                            onSelectSort(mode)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Service")
            GroupedCard(colors = settingsColors) {
                PawchiveServiceFilter.entries.forEachIndexed { index, filter ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = filter.displayName,
                        selected = currentService == filter,
                        colors = settingsColors,
                        modifier = Modifier.testTag("pawchive_post_service_${filter.name.lowercase()}"),
                        onClick = {
                            onSelectService(filter)
                            animatedDismiss()
                        }
                    )
                }
            }
        }
    }
}

private val PawchiveShortDateFormatter: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
    SimpleDateFormat("MMM d", Locale.US)
}

private fun formatPawchiveShortDate(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return runCatching {
        PawchiveShortDateFormatter.get()?.format(Date(timestampMs)).orEmpty()
    }.getOrDefault("")
}
