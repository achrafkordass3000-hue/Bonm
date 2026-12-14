package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.network.StashDbApiService
import com.example.network.StashScene
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppCircularLoadingIndicator
import com.example.ui.components.HorizontalActorCircleItem
import com.example.ui.components.HorizontalStudioCircleItem
import com.example.ui.components.horizontalFadeEdge
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSharedShimmerPhaseProvider
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon

@Composable
fun HomeSearchOverlay(
    viewModel: MainViewModel,
    searchQuery: String,
    isSearchMode: Boolean,
    isStashCatalogEnabled: Boolean,
    isJavCatalogEnabled: Boolean,
    focusManager: FocusManager,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val navBottomInset = LocalNavBarBottomInset.current

    val isHomeSearchLoading by viewModel.isHomeSearchLoading.collectAsStateWithLifecycle()
    val homeSearchExecutedQuery by viewModel.homeSearchExecutedQuery.collectAsStateWithLifecycle()
    val homeSearchActors by viewModel.homeSearchActors.collectAsStateWithLifecycle()
    val homeSearchJavActors by viewModel.homeSearchJavActors.collectAsStateWithLifecycle()
    val homeSearchStudios by viewModel.homeSearchStudios.collectAsStateWithLifecycle()
    val homeSearchJavStudios by viewModel.homeSearchJavStudios.collectAsStateWithLifecycle()
    val homeSearchScenes by viewModel.homeSearchScenes.collectAsStateWithLifecycle()
    val homeSearchJavScenes by viewModel.homeSearchJavScenes.collectAsStateWithLifecycle()
    val homeSearchLocalScenes by viewModel.homeSearchLocalScenes.collectAsStateWithLifecycle()
    val homeSearchScenesTotalCount by viewModel.homeSearchScenesTotalCount.collectAsStateWithLifecycle()
    val homeSearchJavScenesTotalCount by viewModel.homeSearchJavScenesTotalCount.collectAsStateWithLifecycle()
    val isHomeSearchScenesLoadingMore by viewModel.isHomeSearchScenesLoadingMore.collectAsStateWithLifecycle()
    val homeSearchScenesCanLoadMore by viewModel.homeSearchScenesCanLoadMore.collectAsStateWithLifecycle()
    val isHomeSearchJavScenesLoadingMore by viewModel.isHomeSearchJavScenesLoadingMore.collectAsStateWithLifecycle()
    val homeSearchJavScenesCanLoadMore by viewModel.homeSearchJavScenesCanLoadMore.collectAsStateWithLifecycle()
    val homeSearchError by viewModel.homeSearchError.collectAsStateWithLifecycle()
    val homeSearchStashError by viewModel.homeSearchStashError.collectAsStateWithLifecycle()
    val homeSearchJavError by viewModel.homeSearchJavError.collectAsStateWithLifecycle()

    val trimmedQuery = searchQuery.trim()
    val lastRenderedQuery = remember { mutableStateOf("") }
    androidx.compose.runtime.SideEffect {
        if (trimmedQuery.isNotEmpty() && lastRenderedQuery.value != trimmedQuery) {
            lastRenderedQuery.value = trimmedQuery
        }
    }
    val displaySearchQuery = trimmedQuery.ifEmpty { lastRenderedQuery.value }
    val isPendingDebounce = trimmedQuery.isNotEmpty() &&
        !homeSearchExecutedQuery.equals(trimmedQuery, ignoreCase = true)
    val searchResetKey = remember(homeSearchExecutedQuery) {
        homeSearchExecutedQuery.trim().lowercase()
    }
    val detectedJavCodeSpec = remember(displaySearchQuery) {
        StashDbApiService.detectJavSearchCode(displaySearchQuery)
    }
    val isJavCodeSearch = detectedJavCodeSpec != null

    val searchResultSectionsCount =
        (if (!isJavCodeSearch && homeSearchActors.isNotEmpty()) 1 else 0) +
            (if (!isJavCodeSearch && homeSearchJavActors.isNotEmpty()) 1 else 0) +
            (if (!isJavCodeSearch && homeSearchStudios.isNotEmpty()) 1 else 0) +
            (if (!isJavCodeSearch && homeSearchJavStudios.isNotEmpty()) 1 else 0) +
            (if (!isJavCodeSearch && homeSearchScenes.isNotEmpty()) 1 else 0) +
            (if (homeSearchJavScenes.isNotEmpty()) 1 else 0) +
            (if (!isJavCodeSearch && homeSearchLocalScenes.isNotEmpty()) 1 else 0)

    val searchVerticalListState = rememberRestorableLazyListState(
        scrollKey = "home_search_vertical",
        viewModel = viewModel,
        itemCount = searchResultSectionsCount.coerceAtLeast(if (homeSearchExecutedQuery.isNotEmpty()) 1 else 0),
        isLoading = isHomeSearchLoading || isPendingDebounce || homeSearchExecutedQuery.isEmpty(),
        resetKey = searchResetKey
    )
    val searchActorRowState = rememberRestorableLazyListState(
        scrollKey = "home_search_row_actor",
        viewModel = viewModel,
        itemCount = homeSearchActors.size,
        isLoading = isHomeSearchLoading || isPendingDebounce,
        resetKey = searchResetKey
    )
    val searchJavActorRowState = rememberRestorableLazyListState(
        scrollKey = "home_search_row_jav_actor",
        viewModel = viewModel,
        itemCount = homeSearchJavActors.size,
        isLoading = isHomeSearchLoading || isPendingDebounce,
        resetKey = searchResetKey
    )
    val searchStudioRowState = rememberRestorableLazyListState(
        scrollKey = "home_search_row_studio",
        viewModel = viewModel,
        itemCount = homeSearchStudios.size,
        isLoading = isHomeSearchLoading || isPendingDebounce,
        resetKey = searchResetKey
    )
    val searchJavStudioRowState = rememberRestorableLazyListState(
        scrollKey = "home_search_row_jav_studio",
        viewModel = viewModel,
        itemCount = homeSearchJavStudios.size,
        isLoading = isHomeSearchLoading || isPendingDebounce,
        resetKey = searchResetKey
    )
    val searchSceneRowState = rememberRestorableLazyListState(
        scrollKey = "home_search_row_scene",
        viewModel = viewModel,
        itemCount = homeSearchScenes.size,
        isLoading = isHomeSearchLoading || isPendingDebounce,
        resetKey = searchResetKey
    )
    val searchJavSceneRowState = rememberRestorableLazyListState(
        scrollKey = "home_search_row_jav_scene",
        viewModel = viewModel,
        itemCount = homeSearchJavScenes.size,
        isLoading = isHomeSearchLoading || isPendingDebounce,
        resetKey = searchResetKey
    )
    val searchLocalSceneRowState = rememberRestorableLazyListState(
        scrollKey = "home_search_row_local_scene",
        viewModel = viewModel,
        itemCount = homeSearchLocalScenes.size,
        isLoading = isHomeSearchLoading || isPendingDebounce,
        resetKey = searchResetKey
    )

    LaunchedEffect(searchVerticalListState.isScrollInProgress) {
        if (searchVerticalListState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    val shouldLoadMoreStashRow by remember(
        searchSceneRowState,
        homeSearchScenes.size,
        homeSearchScenesCanLoadMore,
        isHomeSearchLoading,
        isHomeSearchScenesLoadingMore
    ) {
        derivedStateOf {
            if (!homeSearchScenesCanLoadMore || isHomeSearchLoading || isHomeSearchScenesLoadingMore || homeSearchScenes.isEmpty()) {
                false
            } else {
                val lastVisible = searchSceneRowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (homeSearchScenes.size - 4).coerceAtLeast(0)
            }
        }
    }
    LaunchedEffect(shouldLoadMoreStashRow) {
        if (shouldLoadMoreStashRow) {
            viewModel.loadMoreHomeSearchScenes(isJav = false)
        }
    }

    val shouldLoadMoreJavRow by remember(
        searchJavSceneRowState,
        homeSearchJavScenes.size,
        homeSearchJavScenesCanLoadMore,
        isHomeSearchLoading,
        isHomeSearchJavScenesLoadingMore
    ) {
        derivedStateOf {
            if (!homeSearchJavScenesCanLoadMore || isHomeSearchLoading || isHomeSearchJavScenesLoadingMore || homeSearchJavScenes.isEmpty()) {
                false
            } else {
                val lastVisible = searchJavSceneRowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (homeSearchJavScenes.size - 4).coerceAtLeast(0)
            }
        }
    }
    LaunchedEffect(shouldLoadMoreJavRow) {
        if (shouldLoadMoreJavRow) {
            viewModel.loadMoreHomeSearchScenes(isJav = true)
        }
    }

    val hasAnySearchResults = if (isJavCodeSearch) {
        homeSearchJavScenes.isNotEmpty()
    } else {
        homeSearchActors.isNotEmpty() ||
            homeSearchJavActors.isNotEmpty() ||
            homeSearchStudios.isNotEmpty() ||
            homeSearchJavStudios.isNotEmpty() ||
            homeSearchScenes.isNotEmpty() ||
            homeSearchJavScenes.isNotEmpty() ||
            homeSearchLocalScenes.isNotEmpty()
    }
    val activeProviderLabel = remember(isJavCodeSearch, isStashCatalogEnabled, isJavCatalogEnabled) {
        when {
            isJavCodeSearch -> "JAVStash"
            isStashCatalogEnabled && isJavCatalogEnabled -> "StashDB & JAVStash"
            isStashCatalogEnabled -> "StashDB"
            isJavCatalogEnabled -> "JAVStash"
            else -> "catalog"
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val searchCardWidth = if (maxWidth >= 600.dp) {
            ((maxWidth - 48.dp) / 2.6f).coerceIn(198.dp, 260.dp)
        } else {
            198.dp
        }

        LazyColumn(
            state = searchVerticalListState,
            modifier = Modifier
                .fillMaxSize()
                .background(palette.bg)
                .testTag("home_search_results_container"),
            contentPadding = PaddingValues(top = 8.dp, bottom = navBottomInset),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if ((isHomeSearchLoading || isPendingDebounce) && !hasAnySearchResults) {
                item(key = "search_loading_state") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            AppCircularLoadingIndicator(
                                modifier = Modifier.size(36.dp),
                                strokeWidth = 3.dp
                            )
                            Text(
                                text = "Searching $activeProviderLabel for \"$displaySearchQuery\"...",
                                color = palette.textSecondary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 24.dp)
                            )
                        }
                    }
                }
            } else if (isSearchMode && !isHomeSearchLoading && !isPendingDebounce && !hasAnySearchResults) {
                item(key = "search_empty_state") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 60.dp, start = 24.dp, end = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (homeSearchError != null) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.ERROR),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(48.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = appIcon(AppIconRole.SEARCH),
                                    contentDescription = null,
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(48.dp)
                                )
                            }
                            Text(
                                text = homeSearchError ?: "No results found for \"$displaySearchQuery\"",
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = if (homeSearchError != null) {
                                    "Check your internet connection or API key settings and try again"
                                } else {
                                    "Try searching for a different performer, studio, or scene"
                                },
                                color = palette.textSecondary,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                            if (homeSearchError != null && isSearchMode) {
                                Spacer(modifier = Modifier.height(6.dp))
                                TextButton(
                                    onClick = {
                                        viewModel.searchHomeStashDb(trimmedQuery, forceRefresh = true)
                                    },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.textButtonColors(contentColor = accent),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("home_search_retry_button")
                                ) {
                                    Text(
                                        text = "Retry",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                if (isHomeSearchLoading || isPendingDebounce) {
                    item(key = "search_streaming_progress") {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = accent,
                            trackColor = accent.copy(alpha = 0.14f)
                        )
                    }
                }

                // 1. StashDb Actor
                if (!isJavCodeSearch && homeSearchActors.isNotEmpty()) {
                    item(key = "search_catalogue_stash_actor") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "StashDb Actor (${homeSearchActors.size})",
                                color = palette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                            LazyRow(
                                state = searchActorRowState,
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalFadeEdge(24.dp, edgeColor = palette.bg)
                            ) {
                                items(homeSearchActors, key = { "stash_actor_${it.id}" }) { performer ->
                                    HorizontalActorCircleItem(
                                        performer = performer,
                                        isSelected = false,
                                        onClick = {
                                            viewModel.navigateTo(ScreenState.HomeActor(performer))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. JAVStash Actor
                if (!isJavCodeSearch && homeSearchJavActors.isNotEmpty()) {
                    item(key = "search_catalogue_jav_actor") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "JAVStash Actor (${homeSearchJavActors.size})",
                                color = palette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                            LazyRow(
                                state = searchJavActorRowState,
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalFadeEdge(24.dp, edgeColor = palette.bg)
                            ) {
                                items(homeSearchJavActors, key = { "jav_actor_${it.id}" }) { performer ->
                                    HorizontalActorCircleItem(
                                        performer = performer,
                                        isSelected = false,
                                        onClick = {
                                            viewModel.navigateTo(ScreenState.HomeActor(performer))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. StashDb Studio
                if (!isJavCodeSearch && homeSearchStudios.isNotEmpty()) {
                    item(key = "search_catalogue_stash_studio") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "StashDb Studio (${homeSearchStudios.size})",
                                color = palette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                            LazyRow(
                                state = searchStudioRowState,
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalFadeEdge(24.dp, edgeColor = palette.bg)
                                    .testTag("home_search_stash_studios_row")
                            ) {
                                items(homeSearchStudios, key = { "stash_studio_${it.id}" }) { studio ->
                                    HorizontalStudioCircleItem(
                                        studio = studio,
                                        isSelected = false,
                                        onClick = {
                                            viewModel.navigateTo(
                                                ScreenState.HomeStudio(
                                                    studioId = studio.id,
                                                    studioName = studio.name,
                                                    isJavStash = false
                                                )
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // 4. JAVStash Studio
                if (!isJavCodeSearch && homeSearchJavStudios.isNotEmpty()) {
                    item(key = "search_catalogue_jav_studio") {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "JAVStash Studio (${homeSearchJavStudios.size})",
                                color = palette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                            LazyRow(
                                state = searchJavStudioRowState,
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalFadeEdge(24.dp, edgeColor = palette.bg)
                                    .testTag("home_search_jav_studios_row")
                            ) {
                                items(homeSearchJavStudios, key = { "jav_studio_${it.id}" }) { studio ->
                                    HorizontalStudioCircleItem(
                                        studio = studio,
                                        isSelected = false,
                                        onClick = {
                                            viewModel.navigateTo(
                                                ScreenState.HomeStudio(
                                                    studioId = studio.id,
                                                    studioName = studio.name,
                                                    isJavStash = true
                                                )
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // 5. StashDb Scene (16:9 cards — hidden during explicit JAV code search)
                if (!isJavCodeSearch && homeSearchScenes.isNotEmpty()) {
                    item(key = "search_catalogue_stash_scene") {
                        val stashScenesDisplayCount = if (homeSearchScenesTotalCount > 0) homeSearchScenesTotalCount else homeSearchScenes.size
                        val showViewAllArrow = homeSearchScenes.size > 2 || homeSearchScenesCanLoadMore
                        HomeSearchSceneCarouselRow(
                            title = "StashDb Scene ($stashScenesDisplayCount)",
                            scenes = homeSearchScenes,
                            rowState = searchSceneRowState,
                            cardWidth = searchCardWidth,
                            isJavStash = false,
                            showArrow = showViewAllArrow,
                            isLoadingMore = isHomeSearchScenesLoadingMore,
                            headerButtonTestTag = "home_search_stash_scenes_header_button",
                            keyPrefix = "stash_scene",
                            onArrowClick = {
                                viewModel.navigateTo(
                                    ScreenState.HomeSearchScenes(
                                        query = displaySearchQuery,
                                        isJavStash = false
                                    )
                                )
                            },
                            viewModel = viewModel
                        )
                    }
                }

                // 6. JAVStash Scene (545:366 cards)
                if (homeSearchJavScenes.isNotEmpty()) {
                    item(key = "search_catalogue_jav_scene") {
                        val javScenesDisplayCount = if (homeSearchJavScenesTotalCount > 0) homeSearchJavScenesTotalCount else homeSearchJavScenes.size
                        val showViewAllArrow = homeSearchJavScenes.size > 2 || homeSearchJavScenesCanLoadMore
                        HomeSearchSceneCarouselRow(
                            title = "JAVStash Scene ($javScenesDisplayCount)",
                            scenes = homeSearchJavScenes,
                            rowState = searchJavSceneRowState,
                            cardWidth = searchCardWidth,
                            isJavStash = true,
                            showArrow = showViewAllArrow,
                            isLoadingMore = isHomeSearchJavScenesLoadingMore,
                            headerButtonTestTag = "home_search_jav_scenes_header_button",
                            keyPrefix = "jav_scene",
                            onArrowClick = {
                                viewModel.navigateTo(
                                    ScreenState.HomeSearchScenes(
                                        query = displaySearchQuery,
                                        isJavStash = true
                                    )
                                )
                            },
                            viewModel = viewModel
                        )
                    }
                }

                // 7. Local / Saved / Custom Catalogue Matches
                if (!isJavCodeSearch && homeSearchLocalScenes.isNotEmpty()) {
                    item(key = "search_catalogue_local_scene") {
                        HomeSearchSceneCarouselRow(
                            title = "Saved & Local (${homeSearchLocalScenes.size})",
                            scenes = homeSearchLocalScenes,
                            rowState = searchLocalSceneRowState,
                            cardWidth = searchCardWidth,
                            isJavStash = false,
                            showArrow = false,
                            isLoadingMore = false,
                            headerButtonTestTag = "home_search_local_scenes_header",
                            keyPrefix = "local_scene",
                            onArrowClick = {},
                            rowTestTag = "home_search_local_scenes_row",
                            viewModel = viewModel
                        )
                    }
                }

                // Partial provider error notice (if one catalog succeeded and the other failed)
                val partialProviderErrors = buildList {
                    if (!isJavCodeSearch &&
                        isStashCatalogEnabled &&
                        homeSearchStashError != null &&
                        homeSearchActors.isEmpty() &&
                        homeSearchStudios.isEmpty() &&
                        homeSearchScenes.isEmpty()
                    ) {
                        add("StashDB: $homeSearchStashError")
                    }
                    if ((isJavCodeSearch || isJavCatalogEnabled) &&
                        homeSearchJavError != null &&
                        (isJavCodeSearch || (homeSearchJavActors.isEmpty() && homeSearchJavStudios.isEmpty())) &&
                        homeSearchJavScenes.isEmpty()
                    ) {
                        add("JAVStash: $homeSearchJavError")
                    }
                }
                if (!isHomeSearchLoading && partialProviderErrors.isNotEmpty() && isSearchMode) {
                    item(key = "search_partial_error_notice") {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .border(1.dp, palette.border, RoundedCornerShape(14.dp)),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = palette.cardBg)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = partialProviderErrors.joinToString("\n"),
                                    color = palette.textSecondary,
                                    fontSize = 12.5.sp,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                TextButton(
                                    onClick = {
                                        viewModel.searchHomeStashDb(trimmedQuery, forceRefresh = true)
                                    },
                                    colors = ButtonDefaults.textButtonColors(contentColor = accent),
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Text(
                                        text = "Retry",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold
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

@Composable
private fun HomeSearchSceneCarouselRow(
    title: String,
    scenes: List<StashScene>,
    rowState: LazyListState,
    cardWidth: Dp,
    isJavStash: Boolean,
    showArrow: Boolean,
    isLoadingMore: Boolean,
    headerButtonTestTag: String,
    keyPrefix: String,
    onArrowClick: () -> Unit,
    rowTestTag: String? = null,
    viewModel: MainViewModel
) {
    val palette = LocalVaultPalette.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HomeSearchScenesSectionHeader(
            title = title,
            showArrow = showArrow,
            testTag = headerButtonTestTag,
            onArrowClick = onArrowClick
        )
        val sharedPhaseProvider = rememberSharedShimmerPhaseProvider(active = isLoadingMore)
        LazyRow(
            state = rowState,
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalFadeEdge(24.dp, edgeColor = palette.bg)
                .then(if (rowTestTag != null) Modifier.testTag(rowTestTag) else Modifier)
        ) {
            items(scenes, key = { "${keyPrefix}_${it.id}" }) { scene ->
                CompactCatalogLinkCard(
                    scene = scene,
                    onActorClick = { perf ->
                        if (perf != null) {
                            viewModel.openHomeCatalogActor(scene, perf)
                        }
                    },
                    onStudioClick = {
                        viewModel.openHomeCatalogStudio(scene)
                    },
                    onCardClick = {
                        viewModel.navigateTo(ScreenState.StashSceneDetails(scene))
                    },
                    onRequestSexMexCoverRefresh = viewModel::requestSexMexCoverRefresh,
                    onRequestPornhubCoverRefresh = viewModel::requestPornhubCoverRefresh,
                    modifier = Modifier.width(cardWidth)
                )
            }
            if (isLoadingMore) {
                item(key = "${keyPrefix}_loading_more") {
                    CompactCatalogLinkCardSkeleton(
                        modifier = Modifier.width(cardWidth),
                        isJavStash = isJavStash,
                        phaseProvider = sharedPhaseProvider
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeSearchScenesSectionHeader(
    title: String,
    showArrow: Boolean,
    testTag: String,
    onArrowClick: () -> Unit
) {
    val palette = LocalVaultPalette.current
    val isLight = isAppLightTheme()
    val arrowBgColor = if (isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.08f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = palette.textPrimary,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .then(
                    if (showArrow) {
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.Button, onClick = onArrowClick)
                    } else {
                        Modifier
                    }
                )
        )

        if (showArrow) {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onArrowClick)
                    .testTag(testTag),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(arrowBgColor),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.CHEVRON_FORWARD),
                        contentDescription = "View all $title",
                        tint = palette.textPrimary.copy(alpha = 0.85f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}
