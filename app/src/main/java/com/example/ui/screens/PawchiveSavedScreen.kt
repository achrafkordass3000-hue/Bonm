package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenSavedPost
import com.example.network.PawchivePostEntry
import com.example.network.PawchiveScraper
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.ElasticTabHorizontalPager
import com.example.ui.components.GroupedCard
import com.example.ui.components.LocalBottomSheetDismiss
import com.example.ui.components.OnlyhavenModelRow
import com.example.ui.components.PawchiveVerticalPostPreview
import com.example.ui.components.ScrollToTopButton
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.SlidingCapsuleTabBar
import com.example.ui.components.rememberRestorableLazyGridState
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.rememberSyncedTabPagerState
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.launch

private data class PawchiveSavedPostItem(
    val savedPost: OnlyhavenSavedPost,
    val entry: PawchivePostEntry
)

private fun OnlyhavenSavedPost.toPawchivePostEntry(): PawchivePostEntry {
    val resolvedPostId = mediaItem.postId.ifEmpty { mediaItem.id }
    val resolvedCreatorName = creatorDisplayName.ifBlank { creatorName }.ifBlank { creatorId }
    val firstLineTitle = mediaItem.postCaption
        ?.lineSequence()
        ?.firstOrNull { it.isNotBlank() }
        ?.trim()
        ?.take(120)
    val resolvedTitle = firstLineTitle
        ?.ifBlank { null }
        ?: mediaItem.originalFilename.ifBlank { "Untitled Post" }
    val resolvedAttachments = mediaItem.postAttachments.ifEmpty { listOf(mediaItem) }
    val hasTempMedia = resolvedAttachments.any {
        it.sha256.startsWith("temp_") ||
            it.sha256.startsWith("pawchive_") ||
            it.sha256.startsWith("deferred_") ||
            it.originalUrl.contains("temp_", ignoreCase = true)
    }
    return PawchivePostEntry(
        postId = resolvedPostId,
        creatorId = creatorId,
        creatorName = resolvedCreatorName,
        creatorAvatarUrl = creatorAvatarUrl.ifBlank {
            PawchiveScraper.buildCreatorAvatarUrl(creatorService, creatorId)
        },
        service = creatorService,
        title = resolvedTitle,
        excerpt = mediaItem.postCaption.orEmpty(),
        publishedAt = mediaItem.publishedAt.takeIf { it > 0L } ?: savedAt,
        attachmentCount = resolvedAttachments.size,
        hasTemporaryMedia = hasTempMedia,
        mediaItem = mediaItem
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PawchiveSavedScreen(
    viewModel: MainViewModel
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val coroutineScope = rememberCoroutineScope()

    val savedCreators by viewModel.savedPawchiveCreators.collectAsStateWithLifecycle()
    val savedPosts by viewModel.savedPawchivePosts.collectAsStateWithLifecycle()
    val currentSort by viewModel.pawchiveSavedSortOption.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Creators, 1 = Posts
    val (pagerState, selectSavedTab) = rememberSyncedTabPagerState(
        selectedTab = selectedTab,
        pageCount = 2,
        onTabSelected = { selectedTab = it }
    )
    val displayTab = if (pagerState.isScrollInProgress) pagerState.targetPage else selectedTab
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(searchQuery.isNotEmpty()) }
    var showSortSheet by remember { mutableStateOf(false) }
    var selectedPreviewPost by remember { mutableStateOf<OnlyhavenSavedPost?>(null) }

    val filteredCreators = remember(savedCreators, searchQuery, currentSort) {
        filterAndSortSavedCreators(
            creators = savedCreators,
            searchQuery = searchQuery,
            sortOption = currentSort
        )
    }

    val filteredPosts = remember(savedPosts, searchQuery, currentSort) {
        filterAndSortSavedPosts(
            posts = savedPosts,
            searchQuery = searchQuery,
            sortOption = currentSort
        ).map { savedPost ->
            PawchiveSavedPostItem(
                savedPost = savedPost,
                entry = savedPost.toPawchivePostEntry()
            )
        }
    }

    val isSearching = searchQuery.isNotBlank()
    val creatorsScrollKey = remember(currentSort) {
        "pawchive_saved_creators_${currentSort.name}"
    }
    val creatorsListState = rememberRestorableLazyListState(
        scrollKey = creatorsScrollKey,
        viewModel = viewModel,
        itemCount = filteredCreators.size,
        isSearchActive = isSearching,
        resetKey = currentSort
    )

    val postsScrollKey = remember(currentSort) {
        "pawchive_saved_posts_${currentSort.name}"
    }
    val postsGridState = rememberRestorableLazyGridState(
        scrollKey = postsScrollKey,
        viewModel = viewModel,
        itemCount = filteredPosts.size,
        isSearchActive = isSearching,
        resetKey = currentSort
    )

    var retainedPreviewPost by remember { mutableStateOf<OnlyhavenSavedPost?>(null) }
    LaunchedEffect(selectedPreviewPost) {
        if (selectedPreviewPost != null) {
            retainedPreviewPost = selectedPreviewPost
        } else if (retainedPreviewPost != null) {
            kotlinx.coroutines.delay(AppMotion.DefaultDurationMs.toLong() + 60L)
            retainedPreviewPost = null
        }
    }

    val activePreviewCreator = remember(selectedPreviewPost, retainedPreviewPost, savedCreators) {
        val post = (selectedPreviewPost ?: retainedPreviewPost) ?: return@remember null
        savedCreators.find {
            it.service.equals(post.creatorService, ignoreCase = true) && it.id == post.creatorId
        } ?: OnlyhavenCreator(
            id = post.creatorId,
            name = post.creatorName,
            displayName = post.creatorDisplayName.ifBlank { post.creatorName },
            service = post.creatorService,
            profileUrl = PawchiveScraper.buildCreatorProfileUrl(post.creatorService, post.creatorId),
            avatarUrl = post.creatorAvatarUrl.ifBlank {
                PawchiveScraper.buildCreatorAvatarUrl(post.creatorService, post.creatorId)
            },
            headerUrl = PawchiveScraper.buildCreatorBannerUrl(post.creatorService, post.creatorId)
        )
    }

    com.example.ui.components.SafeScreenBackHandler {
        com.example.ui.components.handleScreenBack(
            hasActiveOverlay = selectedPreviewPost != null,
            onDismissOverlay = { selectedPreviewPost = null },
            isSearchExpanded = isSearchExpanded,
            searchQuery = searchQuery,
            onClearSearch = { searchQuery = "" },
            onCollapseSearch = { isSearchExpanded = false },
            clearSearchOnHeaderBack = false,
            onExitScreen = { viewModel.navigateBack() }
        )
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    // Fixed 3-column Pawchive grid metrics matching Pawchive Posts default look
    val fixedGridColumns = 3
    val gridSpacing = 5.dp
    val cardCornerRadius = 7.dp

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = settingsColors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                PawchiveTopBar(
                    title = "Saved",
                    statusBarTopPadding = statusBarTopPadding,
                    isSearchExpanded = isSearchExpanded,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    onToggleSearch = {
                        if (isSearchExpanded) {
                            searchQuery = ""
                            isSearchExpanded = false
                        } else {
                            isSearchExpanded = true
                        }
                    },
                    onOpenSort = { showSortSheet = true },
                    onOpenSaved = null,
                    onBack = {
                        com.example.ui.components.handleScreenBack(
                            hasActiveOverlay = selectedPreviewPost != null,
                            onDismissOverlay = { selectedPreviewPost = null },
                            isSearchExpanded = isSearchExpanded,
                            searchQuery = searchQuery,
                            onClearSearch = { searchQuery = "" },
                            onCollapseSearch = { isSearchExpanded = false },
                            clearSearchOnHeaderBack = true,
                            onExitScreen = { viewModel.navigateBack() }
                        )
                    },
                    searchPlaceholder = if (displayTab == 0) {
                        "Search saved creators..."
                    } else {
                        "Search saved posts..."
                    },
                    searchToggleTestTag = "pawchive_saved_search_toggle_button",
                    searchInputTestTag = "pawchive_saved_search_input",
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
                    onSelectTab = selectSavedTab,
                    colors = settingsColors,
                    testTagPrefix = "pawchive_saved_tab",
                    pagerState = pagerState
                )

                // Tab Content Area
                Box(modifier = Modifier.fillMaxSize()) {
                    ElasticTabHorizontalPager(
                        state = pagerState,
                        pageCount = 2,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("pawchive_saved_pager")
                    ) { tab ->
                        if (tab == 0) {
                            if (filteredCreators.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = SettingsTokens.PageGutter, vertical = 20.dp),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    DirectoryEmptyStateCard(
                                        icon = appIcon(AppIconRole.PAW),
                                        title = if (searchQuery.isNotBlank()) "No matching saved creators" else "No saved creators yet",
                                        subtitle = if (searchQuery.isNotBlank()) {
                                            "Try searching with a different creator name or service."
                                        } else {
                                            "Tap the heart button on any Pawchive creator to save them here."
                                        },
                                        colors = settingsColors,
                                        modifier = Modifier
                                            .widthIn(max = 600.dp)
                                            .testTag("pawchive_saved_creators_empty_card")
                                    )
                                }
                            } else {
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
                                        .testTag("pawchive_saved_creators_list")
                                ) {
                                    item(key = "pawchive_saved_creators_header") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .widthIn(max = 600.dp)
                                        ) {
                                            SettingsSectionHeader(
                                                text = "Saved Creators (${filteredCreators.size}) · ${currentSort.label}"
                                            )
                                        }
                                    }

                                    itemsIndexed(
                                        items = filteredCreators,
                                        key = { _, creator -> "pawchive_saved_creator_${creator.service}_${creator.id}" },
                                        contentType = { _, _ -> "pawchive_saved_creator_row" }
                                    ) { index, creator ->
                                        OnlyhavenModelRow(
                                            creator = creator,
                                            palette = palette,
                                            accent = accent,
                                            circleBorderColor = settingsColors.divider,
                                            isSaved = true,
                                            onToggleSave = { viewModel.toggleSavePawchiveCreator(creator) },
                                            onClick = { viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(creator)) },
                                            itemShape = directoryGroupedItemShape(index, filteredCreators.size),
                                            colors = settingsColors,
                                            showDivider = index < filteredCreators.lastIndex,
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
                                }
                            }
                        } else {
                            if (filteredPosts.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(horizontal = SettingsTokens.PageGutter, vertical = 20.dp),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    DirectoryEmptyStateCard(
                                        icon = appIcon(AppIconRole.GALLERY),
                                        title = if (searchQuery.isNotBlank()) "No matching saved posts" else "No saved posts yet",
                                        subtitle = if (searchQuery.isNotBlank()) {
                                            "Try searching with a different keyword or creator."
                                        } else {
                                            "Save posts from Pawchive preview to collect them here."
                                        },
                                        colors = settingsColors,
                                        modifier = Modifier
                                            .widthIn(max = 600.dp)
                                            .testTag("pawchive_saved_posts_empty_card")
                                    )
                                }
                            } else {
                                LazyVerticalGrid(
                                    state = postsGridState,
                                    columns = GridCells.Fixed(fixedGridColumns),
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
                                        .testTag("pawchive_saved_posts_grid")
                                ) {
                                    item(
                                        key = "pawchive_saved_posts_header",
                                        span = { GridItemSpan(maxLineSpan) }
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(
                                                horizontal = (SettingsTokens.PageGutter - gridSpacing).coerceAtLeast(0.dp)
                                            )
                                        ) {
                                            SettingsSectionHeader(
                                                text = "Saved Posts (${filteredPosts.size}) · ${currentSort.label}"
                                            )
                                        }
                                    }

                                    items(
                                        items = filteredPosts,
                                        key = { item -> "pawchive_saved_post_${item.savedPost.id}" },
                                        contentType = { "pawchive_saved_post_grid_card" }
                                    ) { item ->
                                        val entryCreator = remember(
                                            item.entry.service,
                                            item.entry.creatorId,
                                            item.entry.creatorName,
                                            item.entry.creatorAvatarUrl
                                        ) {
                                            OnlyhavenCreator(
                                                id = item.entry.creatorId,
                                                name = item.entry.creatorName,
                                                displayName = item.entry.creatorName,
                                                service = item.entry.service,
                                                profileUrl = PawchiveScraper.buildCreatorProfileUrl(
                                                    item.entry.service,
                                                    item.entry.creatorId
                                                ),
                                                avatarUrl = item.entry.creatorAvatarUrl,
                                                headerUrl = PawchiveScraper.buildCreatorBannerUrl(
                                                    item.entry.service,
                                                    item.entry.creatorId
                                                )
                                            )
                                        }

                                        PawchivePostGridCard(
                                            entry = item.entry,
                                            gridColumns = fixedGridColumns,
                                            cornerRadius = cardCornerRadius,
                                            accent = accent,
                                            onOpenCreator = {
                                                viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(entryCreator))
                                            },
                                            onClick = {
                                                selectedPreviewPost = item.savedPost
                                            },
                                            colors = settingsColors
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val showScrollToTop by remember {
                        derivedStateOf {
                            val currentTab = if (pagerState.isScrollInProgress) pagerState.targetPage else pagerState.currentPage
                            if (currentTab == 0) {
                                creatorsListState.firstVisibleItemIndex > 2 ||
                                    (creatorsListState.firstVisibleItemIndex > 0 && creatorsListState.firstVisibleItemScrollOffset > 80)
                            } else {
                                postsGridState.firstVisibleItemIndex > 6 ||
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
            val previewEntry = remember(activeOverlayPost) { activeOverlayPost.toPawchivePostEntry() }
            PawchiveVerticalPostPreview(
                parentPost = selectedPreviewPost?.mediaItem,
                creator = activePreviewCreator,
                initialIndex = 0,
                postTitleOverride = previewEntry.title,
                postExcerptOverride = previewEntry.excerpt.takeIf { it.isNotBlank() && it != previewEntry.title },
                onDismiss = { selectedPreviewPost = null },
                viewModel = viewModel,
                onCreatorClick = { targetCreator ->
                    selectedPreviewPost = null
                    viewModel.navigateTo(ScreenState.OnlyhavenCreatorDetails(targetCreator))
                }
            )
        }

        if (showSortSheet) {
            val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            SettingsModalBottomSheet(
                title = "Sort Saved",
                onDismissRequest = { showSortSheet = false },
                sheetState = sortSheetState,
                colors = settingsColors,
                trailingAction = if (currentSort != SavedSortOption.RECENTLY_ADDED) {
                    {
                        val animatedDismiss = LocalBottomSheetDismiss.current ?: { showSortSheet = false }
                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(CircleShape)
                                .background(settingsColors.buttonContainer)
                                .clickable {
                                    viewModel.pawchiveSavedSortOption.value = SavedSortOption.RECENTLY_ADDED
                                    animatedDismiss()
                                }
                                .padding(horizontal = 14.dp)
                                .testTag("pawchive_saved_sort_reset_button"),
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
                modifier = Modifier.testTag("pawchive_saved_sort_bottom_sheet")
            ) {
                val animatedDismiss = LocalBottomSheetDismiss.current ?: { showSortSheet = false }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    GroupedCard(colors = settingsColors) {
                        SavedSortOption.entries.forEachIndexed { index, option ->
                            if (index > 0) {
                                SettingsDivider(colors = settingsColors)
                            }
                            SettingsBottomSheetOptionRow(
                                title = option.label,
                                selected = currentSort == option,
                                colors = settingsColors,
                                modifier = Modifier.testTag("pawchive_saved_sort_option_${option.name.lowercase()}"),
                                onClick = {
                                    viewModel.pawchiveSavedSortOption.value = option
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
