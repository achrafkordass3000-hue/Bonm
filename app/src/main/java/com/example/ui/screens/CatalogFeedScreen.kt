package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.CatalogFeedType
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.AppTophead
import com.example.ui.components.HorizontalActorCircleItem
import com.example.ui.components.HorizontalActorCircleSkeletonItem
import com.example.ui.components.NavIconType
import com.example.ui.components.ShimmerBrush
import com.example.ui.components.horizontalFadeEdge
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon

/**
 * Screen displaying catalog results in a 2-column grid with infinite scroll,
 * scroll-position persistence, and inline Actors + Scenes search for SexMex.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogFeedScreen(
    viewModel: MainViewModel,
    catalogType: CatalogFeedType,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current

    val stashScenes by viewModel.homeStashTrendingScenes.collectAsStateWithLifecycle()
    val isStashLoading by viewModel.isHomeStashLoading.collectAsStateWithLifecycle()
    val isStashLoadingMore by viewModel.isHomeStashLoadingMore.collectAsStateWithLifecycle()
    val stashCanLoadMore by viewModel.homeStashCanLoadMore.collectAsStateWithLifecycle()

    val javStashScenes by viewModel.homeJavStashTrendingScenes.collectAsStateWithLifecycle()
    val isJavStashLoading by viewModel.isHomeJavStashLoading.collectAsStateWithLifecycle()
    val isJavStashLoadingMore by viewModel.isHomeJavStashLoadingMore.collectAsStateWithLifecycle()
    val javStashCanLoadMore by viewModel.homeJavStashCanLoadMore.collectAsStateWithLifecycle()

    val sexMexScenes by viewModel.homeSexMexLatestScenes.collectAsStateWithLifecycle()
    val isSexMexLoading by viewModel.isHomeSexMexLoading.collectAsStateWithLifecycle()
    val isSexMexLoadingMore by viewModel.isHomeSexMexLoadingMore.collectAsStateWithLifecycle()
    val sexMexCanLoadMore by viewModel.homeSexMexCanLoadMore.collectAsStateWithLifecycle()

    // SexMex inline search state
    val sexMexSearchQuery by viewModel.sexMexSearchQuery.collectAsStateWithLifecycle()
    val isSexMexSearchExpanded by viewModel.isSexMexSearchExpanded.collectAsStateWithLifecycle()
    val sexMexSearchExecutedQuery by viewModel.sexMexSearchExecutedQuery.collectAsStateWithLifecycle()
    val sexMexSearchActors by viewModel.sexMexSearchActors.collectAsStateWithLifecycle()
    val sexMexSearchScenes by viewModel.sexMexSearchScenes.collectAsStateWithLifecycle()
    val isSexMexSearching by viewModel.isSexMexSearching.collectAsStateWithLifecycle()
    val isSexMexSearchLoadingMore by viewModel.isSexMexSearchLoadingMore.collectAsStateWithLifecycle()
    val sexMexSearchCanLoadMore by viewModel.sexMexSearchCanLoadMore.collectAsStateWithLifecycle()
    val sexMexSearchError by viewModel.sexMexSearchError.collectAsStateWithLifecycle()

    val isJavFeed = catalogType == CatalogFeedType.JAVSTASH
    val isSexMexFeed = catalogType == CatalogFeedType.SEXMEX
    val trimmedSearchQuery = sexMexSearchQuery.trim()
    val isSexMexSearchActive = isSexMexFeed && isSexMexSearchExpanded && trimmedSearchQuery.length >= 2

    val (scenes, isLoading, isLoadingMore, canLoadMore, onLoadMore) = when (catalogType) {
        CatalogFeedType.STASHDB -> Quintuple(
            stashScenes,
            isStashLoading,
            isStashLoadingMore,
            stashCanLoadMore
        ) { viewModel.loadMoreHomeStashTrending() }

        CatalogFeedType.JAVSTASH -> Quintuple(
            javStashScenes,
            isJavStashLoading,
            isJavStashLoadingMore,
            javStashCanLoadMore
        ) { viewModel.loadMoreHomeJavStashTrending() }

        CatalogFeedType.SEXMEX -> Quintuple(
            sexMexScenes,
            isSexMexLoading,
            isSexMexLoadingMore,
            sexMexCanLoadMore
        ) { viewModel.loadMoreHomeSexMexLatest() }
    }

    // Scroll position persistence for browse grid (keyed per catalog type)
    val browseScrollKey = remember(catalogType) { "catalog_feed_${catalogType.name}" }
    val gridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = browseScrollKey,
        viewModel = viewModel,
        itemCount = scenes.size,
        isLoading = isLoading || isSexMexSearchActive
    )

    // Scroll position persistence for SexMex search results & actors strip
    val searchGridScrollKey = "sexmex_search_grid"
    val searchActorsScrollKey = "sexmex_search_actors_row"
    val normalizedExecutedQuery = remember(sexMexSearchExecutedQuery) {
        sexMexSearchExecutedQuery.trim().lowercase()
    }
    val hasAnySearchResults = sexMexSearchActors.isNotEmpty() || sexMexSearchScenes.isNotEmpty()
    val searchGridItemCount = sexMexSearchScenes.size + if (sexMexSearchActors.isNotEmpty()) 1 else 0

    val searchGridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = searchGridScrollKey,
        viewModel = viewModel,
        itemCount = if (hasAnySearchResults) searchGridItemCount.coerceAtLeast(1) else 0,
        isLoading = isSexMexSearching || !isSexMexSearchActive,
        resetKey = normalizedExecutedQuery
    )
    val searchActorRowState = com.example.ui.components.rememberRestorableLazyListState(
        scrollKey = searchActorsScrollKey,
        viewModel = viewModel,
        itemCount = sexMexSearchActors.size,
        isLoading = isSexMexSearching || !isSexMexSearchActive,
        resetKey = normalizedExecutedQuery
    )

    LaunchedEffect(searchGridState.isScrollInProgress) {
        if (searchGridState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress && isSexMexSearchExpanded) {
            focusManager.clearFocus()
        }
    }

    // Back navigation: clear query -> collapse search -> exit screen
    com.example.ui.components.SafeScreenBackHandler {
        com.example.ui.components.handleScreenBack(
            hasActiveOverlay = false,
            onDismissOverlay = {},
            isSearchExpanded = isSexMexFeed && isSexMexSearchExpanded,
            searchQuery = if (isSexMexFeed) sexMexSearchQuery else "",
            onClearSearch = { viewModel.updateSexMexSearchQuery("") },
            onCollapseSearch = { viewModel.setSexMexSearchExpanded(false) },
            clearSearchOnHeaderBack = false,
            onExitScreen = {
                if (isSexMexFeed) {
                    viewModel.clearSexMexSearch()
                }
                onBack()
            }
        )
    }

    // Infinite scroll detection for Browse Grid
    val shouldTriggerLoadMore by remember(gridState, scenes.size, canLoadMore, isLoading, isLoadingMore, isSexMexSearchActive) {
        derivedStateOf {
            if (isSexMexSearchActive || !canLoadMore || isLoading || isLoadingMore || scenes.isEmpty()) {
                false
            } else {
                val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (scenes.size - 4).coerceAtLeast(0)
            }
        }
    }

    LaunchedEffect(shouldTriggerLoadMore) {
        if (shouldTriggerLoadMore) {
            onLoadMore()
        }
    }

    // Infinite scroll detection for SexMex Search Scenes
    val shouldTriggerSearchLoadMore by remember(
        searchGridState,
        sexMexSearchScenes.size,
        sexMexSearchCanLoadMore,
        isSexMexSearching,
        isSexMexSearchLoadingMore,
        isSexMexSearchActive
    ) {
        derivedStateOf {
            if (!isSexMexSearchActive || !sexMexSearchCanLoadMore || isSexMexSearching || isSexMexSearchLoadingMore || sexMexSearchScenes.isEmpty()) {
                false
            } else {
                val totalItems = searchGridState.layoutInfo.totalItemsCount
                val lastVisible = searchGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                totalItems > 0 && lastVisible >= (totalItems - 4).coerceAtLeast(0)
            }
        }
    }

    LaunchedEffect(shouldTriggerSearchLoadMore) {
        if (shouldTriggerSearchLoadMore) {
            viewModel.loadMoreSexMexSearchScenes()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = palette.bg,
        topBar = {
            AppTophead(
                title = catalogType.title,
                navIconType = NavIconType.BACK,
                onNavClick = {
                    com.example.ui.components.handleScreenBack(
                        hasActiveOverlay = false,
                        onDismissOverlay = {},
                        isSearchExpanded = isSexMexFeed && isSexMexSearchExpanded,
                        searchQuery = if (isSexMexFeed) sexMexSearchQuery else "",
                        onClearSearch = { viewModel.updateSexMexSearchQuery("") },
                        onCollapseSearch = { viewModel.setSexMexSearchExpanded(false) },
                        clearSearchOnHeaderBack = true,
                        onExitScreen = {
                            if (isSexMexFeed) {
                                viewModel.clearSexMexSearch()
                            }
                            onBack()
                        }
                    )
                },
                searchQuery = if (isSexMexFeed) sexMexSearchQuery else null,
                onSearchQueryChange = if (isSexMexFeed) {
                    { query -> viewModel.updateSexMexSearchQuery(query) }
                } else null,
                isSearchExpanded = isSexMexFeed && isSexMexSearchExpanded,
                onSearchExpandedChange = if (isSexMexFeed) {
                    { expanded ->
                        viewModel.setSexMexSearchExpanded(expanded)
                    }
                } else null,
                searchPlaceholder = "Search SexMex actors, scenes...",
                searchTestTag = "sexmex_catalog_search_input",
                onSearchSubmit = if (isSexMexFeed) {
                    {
                        focusManager.clearFocus()
                        viewModel.searchSexMexCatalog(sexMexSearchQuery, forceRefresh = true)
                    }
                } else null,
                enableBackHandler = false,
                showBorder = false,
                actions = {
                    if (isSexMexFeed) {
                        com.example.ui.components.TopheadSearchActionButton(
                            isExpanded = isSexMexSearchExpanded,
                            onToggle = {
                                if (isSexMexSearchExpanded) {
                                    viewModel.clearSexMexSearch()
                                } else {
                                    viewModel.setSexMexSearchExpanded(true)
                                }
                            },
                            contentDescription = "Search SexMex",
                            iconSize = 22.dp,
                            testTag = "sexmex_catalog_search_button"
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            AnimatedContent(
                targetState = isSexMexSearchActive,
                transitionSpec = {
                    AppMotion.defaultScaleFadeIn(0.985f) togetherWith
                        AppMotion.defaultScaleFadeOut(0.985f) using SizeTransform(clip = false)
                },
                label = "sexmex_catalog_search_transition"
            ) { searchMode ->
                if (!searchMode) {
                    // Standard Catalog Browse Grid
                    Box(modifier = Modifier.fillMaxSize()) {
                        when {
                            isLoading && scenes.isEmpty() -> {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(2),
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    items(6) {
                                        CompactCatalogLinkCardSkeleton(
                                            modifier = Modifier.fillMaxWidth(),
                                            isJavStash = isJavFeed
                                        )
                                    }
                                }
                            }

                            else -> {
                                val gridAlpha by animateFloatAsState(
                                    targetValue = if (isLoading && scenes.isNotEmpty()) 0.65f else 1f,
                                    animationSpec = AppMotion.DefaultFloatSpec,
                                    label = "catalog_feed_grid_alpha"
                                )
                                LazyVerticalGrid(
                                    state = gridState,
                                    columns = GridCells.Fixed(2),
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer { alpha = gridAlpha }
                                        .testTag("catalog_feed_grid"),
                                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    items(scenes, key = { it.id }) { scene ->
                                        CompactCatalogLinkCard(
                                            scene = scene,
                                            onActorClick = { perf ->
                                                if (isSexMexFeed && perf != null) {
                                                    viewModel.openSexMexPerformer(perf)
                                                } else {
                                                    viewModel.openHomeCatalogActor(scene, perf)
                                                }
                                            },
                                            onStudioClick = {
                                                viewModel.openHomeCatalogStudio(scene)
                                            },
                                            onCardClick = {
                                                viewModel.navigateTo(ScreenState.StashSceneDetails(scene))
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
                                        items(2) {
                                            CompactCatalogLinkCardSkeleton(
                                                modifier = Modifier.fillMaxWidth(),
                                                isJavStash = isJavFeed
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = isLoading && scenes.isNotEmpty(),
                            enter = AppMotion.DefaultFadeIn,
                            exit = AppMotion.DefaultFadeOut,
                            modifier = Modifier.align(Alignment.TopCenter)
                        ) {
                            LinearProgressIndicator(
                                color = accent,
                                trackColor = accent.copy(alpha = 0.16f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.5.dp)
                            )
                        }
                    }
                } else {
                    // SexMex Inline Search Results (Actors horizontal strip + 2-column Scenes grid)
                    val density = LocalDensity.current
                    val headerLineHeightDp = remember(density) { with(density) { 22.sp.toDp() } }
                    val isPendingDebounce = !sexMexSearchExecutedQuery.equals(trimmedSearchQuery, ignoreCase = true)
                    val isSearchBusy = isSexMexSearching || isPendingDebounce
                    val searchDisplayState = when {
                        isSearchBusy -> SexMexSearchUiPhase.LOADING
                        !hasAnySearchResults -> SexMexSearchUiPhase.EMPTY
                        else -> SexMexSearchUiPhase.RESULTS
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.bg)
                            .testTag("sexmex_search_results_container")
                    ) {
                        AnimatedContent(
                            targetState = searchDisplayState,
                            transitionSpec = {
                                AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut
                            },
                            label = "sexmex_search_phase_transition"
                        ) { phase ->
                            when (phase) {
                                SexMexSearchUiPhase.LOADING -> {
                                    val sharedSearchShimmer = ShimmerBrush(targetValue = 900f)
                                    LazyVerticalGrid(
                                        columns = GridCells.Fixed(2),
                                        userScrollEnabled = false,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("sexmex_search_skeleton_grid"),
                                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        // 1. Exact 1:1 Actors Horizontal Strip Skeleton
                                        item(
                                            key = "sexmex_search_actors_skeleton_section",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 4.dp, bottom = 4.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 2.dp)
                                                        .height(headerLineHeightDp),
                                                    contentAlignment = Alignment.CenterStart
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .width(88.dp)
                                                            .height(15.dp)
                                                            .clip(RoundedCornerShape(6.dp))
                                                            .background(palette.cardBg)
                                                            .background(sharedSearchShimmer)
                                                            .testTag("sexmex_search_actors_skeleton_header")
                                                    )
                                                }
                                                LazyRow(
                                                    userScrollEnabled = false,
                                                    contentPadding = PaddingValues(horizontal = 2.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .horizontalFadeEdge(24.dp)
                                                        .testTag("sexmex_search_actors_skeleton_row")
                                                ) {
                                                    items(6, key = { "sexmex_actor_skel_$it" }) {
                                                        HorizontalActorCircleSkeletonItem(
                                                            shimmerBrush = sharedSearchShimmer
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        // 2. Exact 1:1 Scenes Header + 2-Column Grid Skeleton
                                        item(
                                            key = "sexmex_search_scenes_skeleton_header",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 2.dp, end = 2.dp, top = 4.dp)
                                                    .height(headerLineHeightDp),
                                                contentAlignment = Alignment.CenterStart
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .width(96.dp)
                                                        .height(15.dp)
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(palette.cardBg)
                                                        .background(sharedSearchShimmer)
                                                        .testTag("sexmex_search_scenes_skeleton_header")
                                                )
                                            }
                                        }

                                        items(6, key = { "sexmex_search_scene_skel_$it" }) {
                                            CompactCatalogLinkCardSkeleton(
                                                modifier = Modifier.fillMaxWidth(),
                                                isJavStash = false,
                                                shimmerBrush = sharedSearchShimmer
                                            )
                                        }
                                    }
                                }

                                SexMexSearchUiPhase.EMPTY -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 24.dp)
                                            .padding(bottom = 80.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = appIcon(
                                                    if (sexMexSearchError != null) AppIconRole.ERROR else AppIconRole.SEARCH
                                                ),
                                                contentDescription = null,
                                                tint = if (sexMexSearchError != null) {
                                                    MaterialTheme.colorScheme.error
                                                } else {
                                                    palette.textMuted
                                                },
                                                modifier = Modifier.size(48.dp)
                                            )
                                            Text(
                                                text = sexMexSearchError ?: "No SexMex results for \"$trimmedSearchQuery\"",
                                                color = palette.textPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                textAlign = TextAlign.Center
                                            )
                                            Text(
                                                text = if (sexMexSearchError != null) {
                                                    "Check your internet connection and try again"
                                                } else {
                                                    "Try searching for another actor or scene title"
                                                },
                                                color = palette.textSecondary,
                                                fontSize = 13.sp,
                                                textAlign = TextAlign.Center
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (sexMexSearchError != null) {
                                                    TextButton(
                                                        onClick = {
                                                            viewModel.searchSexMexCatalog(trimmedSearchQuery, forceRefresh = true)
                                                        },
                                                        shape = CircleShape,
                                                        colors = ButtonDefaults.textButtonColors(contentColor = accent),
                                                        modifier = Modifier
                                                            .defaultMinSize(minHeight = 48.dp)
                                                            .testTag("sexmex_search_retry_button")
                                                    ) {
                                                        Text(
                                                            text = "Retry",
                                                            fontSize = 13.5.sp,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                                TextButton(
                                                    onClick = { viewModel.updateSexMexSearchQuery("") },
                                                    shape = CircleShape,
                                                    colors = ButtonDefaults.textButtonColors(contentColor = palette.textSecondary),
                                                    modifier = Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("sexmex_search_clear_empty_button")
                                                ) {
                                                    Text(
                                                        text = "Clear Search",
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                SexMexSearchUiPhase.RESULTS -> {
                                    val loadMoreShimmer = if (isSexMexSearchLoadingMore) ShimmerBrush(targetValue = 900f) else null
                                    LazyVerticalGrid(
                                        state = searchGridState,
                                        columns = GridCells.Fixed(2),
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .testTag("sexmex_search_results_grid"),
                                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        // 1. Actors Horizontal Strip
                                        if (sexMexSearchActors.isNotEmpty()) {
                                            item(
                                                key = "sexmex_search_actors_section",
                                                span = { GridItemSpan(maxLineSpan) }
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 4.dp, bottom = 4.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 2.dp)
                                                            .height(headerLineHeightDp),
                                                        contentAlignment = Alignment.CenterStart
                                                    ) {
                                                        Text(
                                                            text = "Actors (${sexMexSearchActors.size})",
                                                            color = palette.textPrimary,
                                                            fontSize = 16.sp,
                                                            lineHeight = 22.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            modifier = Modifier.testTag("sexmex_search_actors_header")
                                                        )
                                                    }
                                                    LazyRow(
                                                        state = searchActorRowState,
                                                        contentPadding = PaddingValues(horizontal = 2.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .horizontalFadeEdge(24.dp)
                                                            .testTag("sexmex_search_actors_row")
                                                    ) {
                                                        items(
                                                            items = sexMexSearchActors,
                                                            key = { "sexmex_actor_${it.id}_${it.name.lowercase()}" }
                                                        ) { performer ->
                                                            HorizontalActorCircleItem(
                                                                performer = performer,
                                                                isSelected = false,
                                                                onClick = {
                                                                    focusManager.clearFocus()
                                                                    viewModel.openSexMexPerformer(performer)
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        // 2. Scenes Section Header + 2-Column Grid
                                        if (sexMexSearchScenes.isNotEmpty()) {
                                            item(
                                                key = "sexmex_search_scenes_header",
                                                span = { GridItemSpan(maxLineSpan) }
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(
                                                            start = 2.dp,
                                                            end = 2.dp,
                                                            top = if (sexMexSearchActors.isNotEmpty()) 4.dp else 2.dp
                                                        )
                                                        .height(headerLineHeightDp),
                                                    contentAlignment = Alignment.CenterStart
                                                ) {
                                                    Text(
                                                        text = "Scenes (${sexMexSearchScenes.size})",
                                                        color = palette.textPrimary,
                                                        fontSize = 16.sp,
                                                        lineHeight = 22.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        modifier = Modifier.testTag("sexmex_search_scenes_header")
                                                    )
                                                }
                                            }

                                            items(
                                                items = sexMexSearchScenes,
                                                key = { "sexmex_search_scene_${it.id}" }
                                            ) { scene ->
                                                CompactCatalogLinkCard(
                                                    scene = scene,
                                                    onActorClick = { perf ->
                                                        focusManager.clearFocus()
                                                        if (perf != null) {
                                                            viewModel.openSexMexPerformer(perf)
                                                        } else {
                                                            viewModel.openHomeCatalogActor(scene, null)
                                                        }
                                                    },
                                                    onStudioClick = {
                                                        focusManager.clearFocus()
                                                        viewModel.setSexMexSearchExpanded(false)
                                                    },
                                                    onCardClick = {
                                                        focusManager.clearFocus()
                                                        viewModel.navigateTo(ScreenState.StashSceneDetails(scene))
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

                                            if (isSexMexSearchLoadingMore) {
                                                items(2) {
                                                    CompactCatalogLinkCardSkeleton(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        isJavStash = false,
                                                        shimmerBrush = loadMoreShimmer
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class SexMexSearchUiPhase {
    LOADING,
    EMPTY,
    RESULTS
}

private data class Quintuple<A, B, C, D, E>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
    val fifth: E
)
