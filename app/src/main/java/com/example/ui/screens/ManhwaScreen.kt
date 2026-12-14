package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.network.ManhwaSortOrder
import com.example.network.ManhwaStatusFilter
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.AppTophead
import com.example.ui.components.GroupedCard
import com.example.ui.components.HeaderActionIconButton
import com.example.ui.components.LocalCardEdgeEffectEnabled
import com.example.ui.components.LocalScreenTransitionSettledState
import com.example.ui.components.NavIconType
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.SettingsBottomSheetActionRow
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.TopheadSearchActionButton
import com.example.ui.components.awaitScreenTransitionSettled
import com.example.ui.components.cardEdgeEffect
import com.example.ui.components.rememberRestorableLazyGridState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.delay

internal const val MANHWA_POSTER_ASPECT_RATIO = 268f / 394f
internal val MANHWA_POSTER_CORNER_RADIUS = 12.dp
internal val MANHWA_POSTER_TITLE_GAP = 6.dp
internal val MANHWA_POSTER_TITLE_SLOT_HEIGHT = 20.dp
private val MANHWA_SPOTLIGHT_CARD_WIDTH = 118.dp

internal fun ManhwaSortOrder.iconRole(): AppIconRole = when (this) {
    ManhwaSortOrder.LATEST_RELEASE -> AppIconRole.UPLOAD
    ManhwaSortOrder.DAILY_TOP -> AppIconRole.STAR
    ManhwaSortOrder.WEEKLY_TOP -> AppIconRole.VISIBILITY
    ManhwaSortOrder.MONTHLY_TOP -> AppIconRole.CALENDAR
    ManhwaSortOrder.ALL_TIME_TOP -> AppIconRole.DIRECTORY
    ManhwaSortOrder.TOP_RATED -> AppIconRole.HEART
    ManhwaSortOrder.NEW_SERIES -> AppIconRole.ADD_CIRCLE
    ManhwaSortOrder.MOST_BOOKMARKED -> AppIconRole.BOOKMARK
    ManhwaSortOrder.MOST_CHAPTERS -> AppIconRole.BOOK_OPEN
    ManhwaSortOrder.AZ -> AppIconRole.SORT_ASC
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManhwaScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    val currentScreen by viewModel.screenState.collectAsStateWithLifecycle()
    val isManhwaActive = currentScreen is ScreenState.Manhwa

    val browseFeed by viewModel.manhwaFeed.collectAsStateWithLifecycle()
    val isBrowseLoading by viewModel.isManhwaLoading.collectAsStateWithLifecycle()
    val isBrowseLoadingMore by viewModel.isManhwaLoadingMore.collectAsStateWithLifecycle()
    val browseError by viewModel.manhwaError.collectAsStateWithLifecycle()
    val browseCanLoadMore by viewModel.manhwaCanLoadMore.collectAsStateWithLifecycle()

    val currentSearchQuery by viewModel.manhwaSearchQuery.collectAsStateWithLifecycle()
    val selectedSortOrder by viewModel.manhwaSelectedSortOrder.collectAsStateWithLifecycle()
    val selectedStatus by viewModel.manhwaSelectedStatus.collectAsStateWithLifecycle()
    val selectedGenreIds by viewModel.manhwaSelectedGenreIds.collectAsStateWithLifecycle()

    val catalogStates by viewModel.manhwaCatalogStates.collectAsStateWithLifecycle()
    val dailyTopState = catalogStates[ManhwaSortOrder.DAILY_TOP]

    val savedManhwaKeys by viewModel.savedManhwaKeys.collectAsStateWithLifecycle()
    val activeDownloadCount by viewModel.manhwaActiveDownloadCount.collectAsStateWithLifecycle()

    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var searchInput by rememberSaveable { mutableStateOf(currentSearchQuery) }
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }
    var showVerifySheet by rememberSaveable { mutableStateOf(false) }
    var hasAutoPromptedVerifyForSession by rememberSaveable { mutableStateOf(false) }
    var isManualRefreshing by remember { mutableStateOf(false) }
    var hasRequestedInitialLoad by rememberSaveable { mutableStateOf(false) }
    var quickActionItem by remember { mutableStateOf<ManhwaMediaItem?>(null) }

    LaunchedEffect(currentSearchQuery) {
        searchInput = currentSearchQuery
    }

    val transitionSettledState = LocalScreenTransitionSettledState.current
    val latestFeed by rememberUpdatedState(browseFeed)

    LaunchedEffect(isManhwaActive) {
        if (isManhwaActive && (!hasRequestedInitialLoad || (latestFeed.isEmpty() && !isBrowseLoading))) {
            awaitScreenTransitionSettled(transitionSettledState)
            hasRequestedInitialLoad = true
            viewModel.loadManhwaClientHome(forceRefresh = false)
        }
    }

    LaunchedEffect(
        isManhwaActive,
        isBrowseLoading,
        browseFeed.size,
        browseError,
        hasAutoPromptedVerifyForSession,
        showVerifySheet
    ) {
        if (isManhwaActive &&
            !isBrowseLoading &&
            browseFeed.isEmpty() &&
            !hasAutoPromptedVerifyForSession &&
            !showVerifySheet &&
            ManhwaReadScraper.isCloudflareErrorMessage(browseError) &&
            !android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
        ) {
            hasAutoPromptedVerifyForSession = true
            showVerifySheet = true
        }
    }

    LaunchedEffect(isManualRefreshing, isBrowseLoading) {
        if (isManualRefreshing && !isBrowseLoading) {
            isManualRefreshing = false
        }
    }

    val isSearchMode = currentSearchQuery.isNotBlank()
    val activeFilterCount = (if (selectedStatus != ManhwaStatusFilter.ALL) 1 else 0) + selectedGenreIds.size
    val hasActiveFilters = activeFilterCount > 0

    SafeScreenBackHandler(enabled = isManhwaActive) {
        when {
            showVerifySheet -> showVerifySheet = false
            showFilterSheet -> showFilterSheet = false
            isSearchExpanded -> {
                isSearchExpanded = false
                searchInput = currentSearchQuery
            }
            isSearchMode -> {
                searchInput = ""
                viewModel.setManhwaSearchQuery("")
            }
            else -> onBack()
        }
    }

    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listBottomPadding = 24.dp + navBottomPadding

    val filterResetKey = remember(
        currentSearchQuery,
        selectedSortOrder,
        selectedStatus,
        selectedGenreIds
    ) {
        "${selectedSortOrder.name}_${selectedStatus.name}_${selectedGenreIds.sorted().joinToString(",")}_${currentSearchQuery.trim().lowercase()}"
    }

    val browseGridState = rememberRestorableLazyGridState(
        scrollKey = "manhwa_client_browse_grid",
        viewModel = viewModel,
        itemCount = browseFeed.size + 1,
        isLoading = isBrowseLoading,
        resetKey = filterResetKey
    )

    val shouldLoadMore by remember(
        browseGridState,
        browseFeed.size,
        browseCanLoadMore,
        isBrowseLoading,
        isBrowseLoadingMore
    ) {
        derivedStateOf {
            if (!browseCanLoadMore || isBrowseLoading || isBrowseLoadingMore || browseFeed.isEmpty()) {
                false
            } else {
                val totalItems = browseGridState.layoutInfo.totalItemsCount
                val lastVisibleIndex = browseGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                totalItems > 0 && lastVisibleIndex >= totalItems - 6
            }
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            viewModel.loadMoreManhwaBrowse()
        }
    }

    val showDailyTopSpotlight = !isSearchMode &&
        !hasActiveFilters &&
        selectedSortOrder == ManhwaSortOrder.LATEST_RELEASE &&
        (dailyTopState == null || dailyTopState.isLoading || dailyTopState.items.isNotEmpty())

    val isSkeletonVisible = (isBrowseLoading && browseFeed.isEmpty()) ||
        isBrowseLoadingMore ||
        (showDailyTopSpotlight && dailyTopState?.isLoading == true && dailyTopState.items.isEmpty())

    val wavePhaseState = rememberHomeSkeletonWavePhase(active = isSkeletonVisible)
    val phaseProvider: () -> Float = remember(wavePhaseState) {
        { wavePhaseState.value }
    }

    var hasCompletedInitialCheck by remember(filterResetKey) {
        mutableStateOf(browseFeed.isNotEmpty() || browseError != null)
    }
    LaunchedEffect(isBrowseLoading, browseFeed.size, browseError, filterResetKey) {
        if (isBrowseLoading || browseFeed.isNotEmpty() || browseError != null) {
            if (!isBrowseLoading) hasCompletedInitialCheck = true
        } else {
            delay(260L)
            hasCompletedInitialCheck = true
        }
    }

    val topBarSubtitle = remember(isSearchMode, currentSearchQuery, activeFilterCount, selectedSortOrder) {
        when {
            isSearchMode && activeFilterCount > 0 -> "\"$currentSearchQuery\" · $activeFilterCount filter${if (activeFilterCount == 1) "" else "s"}"
            isSearchMode -> "\"$currentSearchQuery\" · manhwaread.com"
            activeFilterCount > 0 -> "${selectedSortOrder.displayName} · $activeFilterCount filter${if (activeFilterCount == 1) "" else "s"}"
            else -> "manhwaread.com"
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("manhwa_screen"),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            AppTophead(
                title = "Manhwa",
                subtitle = topBarSubtitle,
                navIconType = NavIconType.BACK,
                onNavClick = {
                    when {
                        isSearchExpanded -> {
                            isSearchExpanded = false
                            searchInput = currentSearchQuery
                        }
                        isSearchMode -> {
                            searchInput = ""
                            viewModel.setManhwaSearchQuery("")
                        }
                        else -> onBack()
                    }
                },
                searchQuery = searchInput,
                onSearchQueryChange = { newText ->
                    searchInput = newText
                    if (!isSearchExpanded && newText.isEmpty() && currentSearchQuery.isNotEmpty()) {
                        viewModel.setManhwaSearchQuery("")
                    }
                },
                isSearchExpanded = isSearchExpanded,
                onSearchExpandedChange = { expanded ->
                    isSearchExpanded = expanded
                    if (!expanded && searchInput.isEmpty() && currentSearchQuery.isNotEmpty()) {
                        viewModel.setManhwaSearchQuery("")
                    }
                },
                searchPlaceholder = "Search ManhwaRead...",
                searchTestTag = "manhwa_header_search_input",
                onSearchSubmit = {
                    isSearchExpanded = false
                    viewModel.setManhwaSearchQuery(searchInput)
                },
                enableBackHandler = false,
                showBorder = false,
                actions = {
                    if (isSearchMode) {
                        HeaderActionIconButton(
                            onClick = {
                                searchInput = ""
                                viewModel.setManhwaSearchQuery("")
                            },
                            modifier = Modifier.testTag("manhwa_clear_active_search_button")
                        ) { iconSize, _ ->
                            Icon(
                                imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                                contentDescription = "Clear active search",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(iconSize)
                            )
                        }
                    }

                    HeaderActionIconButton(
                        onClick = { showFilterSheet = true },
                        openIconSize = 21.5.dp,
                        modifier = Modifier.testTag("manhwa_filter_button"),
                        overlay = { _ ->
                            if (hasActiveFilters) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 8.dp, end = 8.dp)
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                        .border(1.5.dp, palette.bg, CircleShape)
                                )
                            }
                        }
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.TUNE, isActive = hasActiveFilters),
                            contentDescription = "Filter Manhwa",
                            tint = if (hasActiveFilters) accent else palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    HeaderActionIconButton(
                        onClick = { viewModel.navigateTo(ScreenState.ManhwaDownloads) },
                        openIconSize = 22.dp,
                        modifier = Modifier.testTag("manhwa_downloads_button"),
                        overlay = { _ ->
                            if (activeDownloadCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 8.dp, end = 8.dp)
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                        .border(1.5.dp, palette.bg, CircleShape)
                                )
                            }
                        }
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.DOWNLOAD),
                            contentDescription = "Manhwa Downloads",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    HeaderActionIconButton(
                        onClick = { viewModel.navigateTo(ScreenState.ManhwaSaved) },
                        openIconSize = 21.5.dp,
                        modifier = Modifier.testTag("manhwa_saved_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.BOOKMARK),
                            contentDescription = "Saved Manhwa",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    TopheadSearchActionButton(
                        isExpanded = isSearchExpanded || isSearchMode,
                        onToggle = {
                            if (isSearchExpanded) {
                                isSearchExpanded = false
                                searchInput = currentSearchQuery
                            } else {
                                isSearchExpanded = true
                            }
                        },
                        contentDescription = "Search Manhwa",
                        testTag = "manhwa_search_action_button"
                    )
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            // Catalog Tabs Row matching real https://manhwaread.com/ catalogs
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("manhwa_sort_pills_row"),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = ManhwaSortOrder.entries,
                    key = { it.name }
                ) { order ->
                    val selected = order == selectedSortOrder
                    ManhwaClientChip(
                        label = order.displayName,
                        iconRole = order.iconRole(),
                        selected = selected,
                        accent = accent,
                        onClick = { viewModel.selectManhwaSortOrder(order) },
                        modifier = Modifier.testTag("manhwa_sort_pill_${order.name.lowercase()}")
                    )
                }
            }

            // Active status/genre filter chips summary
            if (hasActiveFilters) {
                val selectedGenreNames = remember(selectedGenreIds) {
                    ManhwaReadScraper.AVAILABLE_GENRES.filter { selectedGenreIds.contains(it.id) }
                }
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manhwa_active_filters_row"),
                    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedStatus != ManhwaStatusFilter.ALL) {
                        item(key = "active_status") {
                            ManhwaActiveFilterTag(
                                text = "Status: ${selectedStatus.displayName}",
                                accent = accent,
                                onClick = { showFilterSheet = true }
                            )
                        }
                    }
                    items(selectedGenreNames, key = { "active_genre_${it.id}" }) { genre ->
                        ManhwaActiveFilterTag(
                            text = genre.name,
                            accent = accent,
                            onClick = {
                                viewModel.setManhwaBrowseFilters(
                                    genreIds = selectedGenreIds - genre.id
                                )
                            }
                        )
                    }
                    item(key = "reset_filters") {
                        Box(
                            modifier = Modifier
                                .height(30.dp)
                                .clip(CircleShape)
                                .background(settingsColors.buttonContainer)
                                .clickable(role = Role.Button) { viewModel.resetManhwaFilters() }
                                .padding(horizontal = 12.dp)
                                .testTag("manhwa_reset_filters_pill"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Reset",
                                color = palette.textSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            val pullRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                state = pullRefreshState,
                isRefreshing = isManualRefreshing,
                onRefresh = {
                    isManualRefreshing = true
                    viewModel.loadManhwaClientHome(forceRefresh = true)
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
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val columns = when {
                        maxWidth >= 760.dp -> 5
                        maxWidth >= 520.dp -> 4
                        else -> 3
                    }
                    val gridContentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 6.dp,
                        bottom = listBottomPadding
                    )

                    val visualState = when {
                        (isBrowseLoading || !hasCompletedInitialCheck) && browseFeed.isEmpty() -> 0
                        browseError != null && browseFeed.isEmpty() -> 1
                        browseFeed.isEmpty() -> 2
                        else -> 3
                    }

                    Crossfade(
                        targetState = visualState,
                        animationSpec = AppMotion.DefaultFloatSpec,
                        label = "manhwa_client_body_fade"
                    ) { stateCode ->
                        when (stateCode) {
                            0 -> {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(columns),
                                    userScrollEnabled = false,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("manhwa_browse_skeleton_grid"),
                                    contentPadding = gridContentPadding,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(15, key = { "manhwa_browse_skel_$it" }) { cardIdx ->
                                        ManhwaPosterCardSkeleton(
                                            modifier = Modifier.fillMaxWidth(),
                                            cardIndex = cardIdx,
                                            phaseProvider = phaseProvider,
                                            staggerIndex = cardIdx
                                        )
                                    }
                                }
                            }

                            1 -> {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    ManhwaErrorActionBanner(
                                        errorMessage = browseError.orEmpty(),
                                        onRetry = { viewModel.loadManhwaClientHome(forceRefresh = true) },
                                        onVerifySite = { showVerifySheet = true },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 6.dp)
                                            .testTag("manhwa_browse_error_banner")
                                    )

                                    LazyVerticalGrid(
                                        columns = GridCells.Fixed(columns),
                                        userScrollEnabled = true,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                            .testTag("manhwa_browse_failed_grid"),
                                        contentPadding = gridContentPadding,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        items(9, key = { "manhwa_browse_failed_$it" }) { cardIdx ->
                                            ManhwaFailedPlaceholderCard(
                                                catalogTitle = selectedSortOrder.displayName,
                                                onClick = { viewModel.loadManhwaClientHome(forceRefresh = true) },
                                                cardIndex = cardIdx,
                                                errorMessage = browseError,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("manhwa_browse_failed_card_$cardIdx")
                                            )
                                        }
                                    }
                                }
                            }

                            2 -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .verticalScroll(rememberScrollState())
                                        .testTag("manhwa_browse_empty_box"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        DirectoryEmptyStateCard(
                                            icon = appIcon(AppIconRole.BOOK_OPEN),
                                            title = if (isSearchMode) {
                                                "No results for \"$currentSearchQuery\""
                                            } else {
                                                "No titles found on ManhwaRead"
                                            },
                                            subtitle = if (hasActiveFilters || isSearchMode) {
                                                "Try clearing active genre or status filters, or search with another title."
                                            } else {
                                                "Pull down to refresh or verify manhwaread.com in browser."
                                            },
                                            actionLabel = when {
                                                isSearchMode -> "Clear Search"
                                                hasActiveFilters -> "Reset Filters"
                                                else -> "Reload"
                                            },
                                            onActionClick = {
                                                when {
                                                    isSearchMode -> {
                                                        searchInput = ""
                                                        viewModel.setManhwaSearchQuery("")
                                                    }
                                                    hasActiveFilters -> viewModel.resetManhwaFilters()
                                                    else -> viewModel.loadManhwaClientHome(forceRefresh = true)
                                                }
                                            },
                                            actionTestTag = "manhwa_browse_empty_action_button",
                                            colors = settingsColors
                                        )

                                        Box(
                                            modifier = Modifier
                                                .height(44.dp)
                                                .clip(CircleShape)
                                                .background(settingsColors.buttonContainer)
                                                .clickable(role = Role.Button) { showVerifySheet = true }
                                                .padding(horizontal = 20.dp)
                                                .testTag("manhwa_empty_verify_button"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "Verify Site",
                                                color = accent,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }

                            else -> {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(columns),
                                    state = browseGridState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("manhwa_browse_grid"),
                                    contentPadding = gridContentPadding,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    if (showDailyTopSpotlight) {
                                        item(
                                            key = "manhwa_daily_top_spotlight_header",
                                            span = { GridItemSpan(maxLineSpan) }
                                        ) {
                                            ManhwaDailyTopSpotlightSection(
                                                state = dailyTopState ?: MainViewModel.ManhwaCatalogFeedState(isLoading = true),
                                                phaseProvider = phaseProvider,
                                                savedKeys = savedManhwaKeys,
                                                onSeeAllClick = { viewModel.openManhwaCatalog(ManhwaSortOrder.DAILY_TOP) },
                                                onItemClick = { item -> viewModel.openManhwaSeries(item) },
                                                onItemLongClick = { item ->
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    quickActionItem = item
                                                },
                                                onRetry = {
                                                    viewModel.loadManhwaCatalog(
                                                        order = ManhwaSortOrder.DAILY_TOP,
                                                        forceRefresh = true
                                                    )
                                                }
                                            )
                                        }
                                    }

                                    item(
                                        key = "manhwa_active_catalog_header",
                                        span = { GridItemSpan(maxLineSpan) }
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 4.dp, vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (isSearchMode) {
                                                    "Results · ${selectedSortOrder.displayName}"
                                                } else {
                                                    selectedSortOrder.displayName
                                                },
                                                color = palette.textPrimary,
                                                fontSize = 17.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )

                                            if (!isSearchMode && !hasActiveFilters) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .clickable(role = Role.Button) {
                                                            viewModel.openManhwaCatalog(selectedSortOrder)
                                                        }
                                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                                        .testTag("manhwa_open_active_catalog_button"),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = "Full View",
                                                        color = accent,
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    items(
                                        items = browseFeed,
                                        key = { ManhwaReadScraper.normalizeSeriesKey(it) }
                                    ) { item ->
                                        val isSaved = savedManhwaKeys.contains(ManhwaReadScraper.normalizeSeriesKey(item))
                                        ManhwaCleanPosterCard(
                                            item = item,
                                            isSaved = isSaved,
                                            onClick = { viewModel.openManhwaSeries(item) },
                                            onLongClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                quickActionItem = item
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .animateItem(
                                                    fadeInSpec = AppMotion.DefaultFloatSpec,
                                                    fadeOutSpec = AppMotion.DefaultFloatSpec,
                                                    placementSpec = AppMotion.DefaultIntOffsetSpec
                                                )
                                        )
                                    }

                                    if (isBrowseLoadingMore) {
                                        val remainder = browseFeed.size % columns
                                        val paginationSkeletonCount = if (remainder == 0) columns else (columns - remainder) + columns
                                        items(
                                            count = paginationSkeletonCount,
                                            key = { "manhwa_browse_more_skel_$it" }
                                        ) { idx ->
                                            ManhwaPosterCardSkeleton(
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
        }
    }

    if (showFilterSheet) {
        ManhwaFilterBottomSheet(
            initialStatus = selectedStatus,
            initialGenreIds = selectedGenreIds,
            onApply = { draftStatus, draftGenres ->
                showFilterSheet = false
                viewModel.setManhwaBrowseFilters(
                    order = selectedSortOrder,
                    status = draftStatus,
                    genreIds = draftGenres
                )
            },
            onReset = {
                showFilterSheet = false
                viewModel.resetManhwaFilters()
            },
            onDismissRequest = { showFilterSheet = false }
        )
    }

    if (showVerifySheet) {
        val activeTargetUrl = remember(
            selectedSortOrder,
            selectedStatus,
            selectedGenreIds,
            currentSearchQuery
        ) {
            ManhwaReadScraper.buildPrimaryFeedUrl(
                page = 1,
                query = currentSearchQuery,
                order = selectedSortOrder,
                status = selectedStatus,
                genreIds = selectedGenreIds
            )
        }
        ManhwaCloudflareVerifySheet(
            targetUrl = activeTargetUrl,
            order = selectedSortOrder,
            query = currentSearchQuery,
            status = selectedStatus,
            genreIds = selectedGenreIds,
            onVerified = {
                showVerifySheet = false
                viewModel.loadManhwaClientHome(forceRefresh = true)
            },
            onDismissRequest = { showVerifySheet = false }
        )
    }

    quickActionItem?.let { targetItem ->
        val isSaved = remember(targetItem, savedManhwaKeys) {
            viewModel.isManhwaSaved(targetItem)
        }
        ManhwaItemQuickActionsBottomSheet(
            item = targetItem,
            isSaved = isSaved,
            onOpenSeries = {
                quickActionItem = null
                viewModel.openManhwaSeries(targetItem)
            },
            onToggleSave = {
                val nowSaved = viewModel.toggleSaveManhwa(targetItem)
                quickActionItem = null
                Toast.makeText(
                    context,
                    if (nowSaved) "Saved to Manhwa" else "Removed from Saved",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onDismissRequest = { quickActionItem = null }
        )
    }
}

@Composable
private fun ManhwaClientChip(
    label: String,
    iconRole: AppIconRole,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val settingsColors = rememberSettingsColors()
    val containerColor = if (selected) accent else settingsColors.buttonContainer
    val contentColor = if (selected) Color.White else palette.textPrimary

    Row(
        modifier = modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = appIcon(iconRole, isActive = selected),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            color = contentColor,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun ManhwaActiveFilterTag(
    text: String,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.16f))
            .border(1.dp, accent.copy(alpha = 0.35f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = text,
            color = accent,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun ManhwaDailyTopSpotlightSection(
    state: MainViewModel.ManhwaCatalogFeedState,
    phaseProvider: () -> Float,
    savedKeys: Set<String>,
    onSeeAllClick: () -> Unit,
    onItemClick: (ManhwaMediaItem) -> Unit,
    onItemLongClick: (ManhwaMediaItem) -> Unit,
    onRetry: () -> Unit
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .testTag("manhwa_daily_top_spotlight"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.STAR, isActive = true),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Daily Top on ManhwaRead",
                    color = palette.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onSeeAllClick)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("manhwa_daily_top_see_all_button"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "See All",
                    color = accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        when {
            state.isLoading && state.items.isEmpty() -> {
                LazyRow(
                    userScrollEnabled = false,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(5, key = { "daily_top_skel_$it" }) { idx ->
                        ManhwaPosterCardSkeleton(
                            modifier = Modifier.width(MANHWA_SPOTLIGHT_CARD_WIDTH),
                            cardIndex = idx,
                            phaseProvider = phaseProvider,
                            staggerIndex = idx
                        )
                    }
                }
            }

            state.items.isEmpty() -> {
                LazyRow(
                    userScrollEnabled = false,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(3, key = { "daily_top_fail_$it" }) { idx ->
                        ManhwaFailedPlaceholderCard(
                            catalogTitle = "Daily Top",
                            onClick = onRetry,
                            cardIndex = idx,
                            errorMessage = state.error,
                            modifier = Modifier.width(MANHWA_SPOTLIGHT_CARD_WIDTH)
                        )
                    }
                }
            }

            else -> {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = state.items.take(15),
                        key = { "spotlight_${ManhwaReadScraper.normalizeSeriesKey(it)}" }
                    ) { item ->
                        val isSaved = savedKeys.contains(ManhwaReadScraper.normalizeSeriesKey(item))
                        ManhwaCleanPosterCard(
                            item = item,
                            isSaved = isSaved,
                            onClick = { onItemClick(item) },
                            onLongClick = { onItemLongClick(item) },
                            modifier = Modifier.width(MANHWA_SPOTLIGHT_CARD_WIDTH)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ManhwaFilterBottomSheet(
    initialStatus: ManhwaStatusFilter,
    initialGenreIds: Set<String>,
    onApply: (ManhwaStatusFilter, Set<String>) -> Unit,
    onReset: () -> Unit,
    onDismissRequest: () -> Unit
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var draftStatus by remember(initialStatus) { mutableStateOf(initialStatus) }
    var draftGenres by remember(initialGenreIds) { mutableStateOf(initialGenreIds) }

    SettingsModalBottomSheet(
        title = "ManhwaRead Filters",
        subtitle = "Filter https://manhwaread.com/ by status and genres",
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = settingsColors,
        modifier = Modifier.testTag("manhwa_filter_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SettingsSectionHeader(text = "Publication Status")

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ManhwaStatusFilter.entries.forEach { status ->
                    val selected = draftStatus == status
                    val bg = if (selected) accent else settingsColors.buttonContainer
                    val fg = if (selected) Color.White else settingsColors.textPrimary
                    Box(
                        modifier = Modifier
                            .height(38.dp)
                            .clip(CircleShape)
                            .background(bg)
                            .clickable(role = Role.Button) { draftStatus = status }
                            .padding(horizontal = 14.dp)
                            .testTag("manhwa_filter_status_${status.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = status.displayName,
                            color = fg,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            SettingsSectionHeader(
                text = if (draftGenres.isEmpty()) "Genres" else "Genres (${draftGenres.size} selected)"
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ManhwaReadScraper.AVAILABLE_GENRES.forEach { genre ->
                    val selected = draftGenres.contains(genre.id)
                    val bg = if (selected) accent else settingsColors.buttonContainer
                    val fg = if (selected) Color.White else settingsColors.textPrimary
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(bg)
                            .clickable(role = Role.Button) {
                                draftGenres = if (selected) {
                                    draftGenres - genre.id
                                } else {
                                    draftGenres + genre.id
                                }
                            }
                            .padding(horizontal = 13.dp)
                            .testTag("manhwa_filter_genre_${genre.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = genre.name,
                            color = fg,
                            fontSize = 12.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        SettingsBottomSheetActionRow(
            secondaryLabel = "Reset",
            onSecondaryClick = onReset,
            primaryLabel = "Apply Filters",
            onPrimaryClick = { onApply(draftStatus, draftGenres) },
            useAccentPrimary = true,
            secondaryTestTag = "manhwa_filter_reset_button",
            primaryTestTag = "manhwa_filter_apply_button",
            colors = settingsColors
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ManhwaCleanPosterCard(
    item: ManhwaMediaItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSaved: Boolean = false,
    onLongClick: (() -> Unit)? = null
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val edgeEffectEnabled = LocalCardEdgeEffectEnabled.current

    var isImageLoaded by remember(item.posterUrl) { mutableStateOf(false) }
    var isImageError by remember(item.posterUrl) { mutableStateOf(false) }

    val imageAlphaState = animateFloatAsState(
        targetValue = if (isImageLoaded && !isImageError) 1f else 0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "manhwa_poster_alpha"
    )
    val showShimmerOverlay by remember(imageAlphaState) {
        derivedStateOf { imageAlphaState.value < 0.99f }
    }

    val seriesKey = remember(item) { ManhwaReadScraper.normalizeSeriesKey(item) }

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
            .testTag("manhwa_poster_card_$seriesKey")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(MANHWA_POSTER_ASPECT_RATIO)
                .clip(RoundedCornerShape(MANHWA_POSTER_CORNER_RADIUS))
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

            if (!isImageError && item.posterUrl.isNotBlank()) {
                val posterRequest = remember(item.posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(item.posterUrl)
                        .addHeader("Referer", "${ManhwaReadScraper.BASE_URL}/")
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
                    imageVector = appIcon(AppIconRole.BOOK_OPEN),
                    contentDescription = item.title,
                    tint = palette.textSecondary.copy(alpha = 0.38f),
                    modifier = Modifier.size(34.dp)
                )
            }

            if (item.latestChapter.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .padding(horizontal = 6.dp, vertical = 2.5.dp)
                ) {
                    Text(
                        text = item.latestChapter,
                        color = Color.White,
                        fontSize = 10.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (item.rating.isNotBlank() && !isSaved) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.STAR, isActive = true),
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(10.dp)
                        )
                        Text(
                            text = item.rating,
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }

            if (isSaved) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.BOOKMARK, isActive = true),
                        contentDescription = "Saved",
                        tint = accent,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(MANHWA_POSTER_TITLE_GAP))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(MANHWA_POSTER_TITLE_SLOT_HEIGHT),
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
internal fun ManhwaPosterCardSkeleton(
    modifier: Modifier = Modifier,
    cardIndex: Int = 0,
    phaseProvider: (() -> Float)? = null,
    staggerIndex: Int = cardIndex
) {
    val palette = LocalVaultPalette.current
    val (baseColor, highlightColor) = rememberHomeShimmerColors()
    val posterShape = remember { RoundedCornerShape(MANHWA_POSTER_CORNER_RADIUS) }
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
                .aspectRatio(MANHWA_POSTER_ASPECT_RATIO)
                .clip(posterShape)
                .background(palette.cardBg)
                .then(shimmerFillModifier)
        )
        Spacer(modifier = Modifier.height(MANHWA_POSTER_TITLE_GAP))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(MANHWA_POSTER_TITLE_SLOT_HEIGHT),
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

@Composable
internal fun ManhwaFailedPlaceholderCard(
    catalogTitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cardIndex: Int = 0,
    errorMessage: String? = null
) {
    val palette = LocalVaultPalette.current
    val isLight = palette.name.equals("light", ignoreCase = true)
    val posterShape = remember { RoundedCornerShape(MANHWA_POSTER_CORNER_RADIUS) }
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
                .aspectRatio(MANHWA_POSTER_ASPECT_RATIO)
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

        Spacer(modifier = Modifier.height(MANHWA_POSTER_TITLE_GAP))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(MANHWA_POSTER_TITLE_SLOT_HEIGHT),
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManhwaItemQuickActionsBottomSheet(
    item: ManhwaMediaItem,
    isSaved: Boolean,
    onOpenSeries: () -> Unit,
    onToggleSave: () -> Unit,
    onDismissRequest: () -> Unit,
    subtitle: String? = null
) {
    val settingsColors = rememberSettingsColors()
    val context = LocalContext.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    SettingsModalBottomSheet(
        title = item.title,
        subtitle = subtitle ?: if (isSaved) "Saved in Manhwa" else "ManhwaRead Series",
        leadingAction = if (item.posterUrl.isNotBlank()) {
            {
                val req = remember(item.posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(item.posterUrl)
                        .addHeader("Referer", "${ManhwaReadScraper.BASE_URL}/")
                        .size(200, 300)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = req,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(34.dp)
                        .aspectRatio(MANHWA_POSTER_ASPECT_RATIO)
                        .clip(RoundedCornerShape(8.dp))
                        .background(settingsColors.buttonContainer)
                        .privacyImageBlur(isBetaTest)
                )
            }
        } else {
            null
        },
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = settingsColors,
        modifier = Modifier.testTag("manhwa_quick_actions_sheet")
    ) {
        GroupedCard(colors = settingsColors) {
            SettingsBottomSheetOptionRow(
                title = "Open Series",
                subtitle = "Browse chapters, synopsis & offline downloads",
                iconRole = AppIconRole.BOOK_OPEN,
                showChevron = true,
                colors = settingsColors,
                onClick = onOpenSeries,
                modifier = Modifier.testTag("manhwa_quick_action_open_series")
            )

            SettingsDivider(colors = settingsColors)

            SettingsBottomSheetOptionRow(
                title = if (isSaved) "Remove from Saved" else "Save to Manhwa",
                subtitle = if (isSaved) "Remove this series from Saved & cloud sync" else "Bookmark this series & sync to Supabase",
                iconRole = AppIconRole.BOOKMARK,
                selected = isSaved,
                danger = isSaved,
                colors = settingsColors,
                onClick = onToggleSave,
                modifier = Modifier.testTag("manhwa_quick_action_toggle_save")
            )
        }
    }
}

@Composable
internal fun ManhwaErrorActionBanner(
    errorMessage: String,
    onRetry: () -> Unit,
    onVerifySite: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val isCfError = ManhwaReadScraper.isCloudflareErrorMessage(errorMessage) ||
        errorMessage.contains("verify", ignoreCase = true)
    val isOffline = errorMessage.contains("no internet", ignoreCase = true) ||
        errorMessage.contains("offline", ignoreCase = true)

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(settingsColors.cardContainer)
            .border(1.dp, settingsColors.divider, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = appIcon(AppIconRole.NO_SIGNAL),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        isOffline -> "No Internet Connection"
                        isCfError -> "Cloudflare Verification Required"
                        else -> "Unable to Load ManhwaRead"
                    },
                    color = settingsColors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (errorMessage.isNotBlank()) {
                    Text(
                        text = errorMessage,
                        color = settingsColors.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(settingsColors.buttonContainer)
                    .clickable(role = Role.Button, onClick = onRetry)
                    .testTag("manhwa_retry_button"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Retry",
                    color = settingsColors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(accent)
                    .clickable(role = Role.Button, onClick = onVerifySite)
                    .testTag("manhwa_verify_site_button"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Verify Site",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

private class ManhwaVerifyJsBridge(
    private val onResult: (String) -> Unit
) {
    @android.webkit.JavascriptInterface
    fun onFetchHtml(html: String?) {
        onResult(html.orEmpty())
    }
}

@android.annotation.SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManhwaCloudflareVerifySheet(
    targetUrl: String,
    order: ManhwaSortOrder? = ManhwaSortOrder.LATEST_RELEASE,
    query: String = "",
    status: ManhwaStatusFilter = ManhwaStatusFilter.ALL,
    genreIds: Set<String> = emptySet(),
    onVerified: () -> Unit,
    onDismissRequest: () -> Unit
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    var webViewRef by remember { mutableStateOf<android.webkit.WebView?>(null) }
    var statusText by remember { mutableStateOf("Complete Cloudflare check below if prompted, then wait or tap Done.") }
    var hasFirstPageLoaded by remember { mutableStateOf(false) }
    var hasCompletedVerification by remember { mutableStateOf(false) }
    var isFetchingTarget by remember { mutableStateOf(false) }
    val latestOnVerified by rememberUpdatedState(onVerified)
    val hasSearchOrFilter = query.isNotBlank() || status != ManhwaStatusFilter.ALL || genreIds.isNotEmpty()

    fun decodeEvalHtml(htmlJson: String?): String {
        if (htmlJson.isNullOrBlank() || htmlJson == "null") return ""
        return if (htmlJson.startsWith("\"") && htmlJson.endsWith("\"")) {
            runCatching {
                org.json.JSONTokener(htmlJson).nextValue().toString()
            }.getOrDefault(htmlJson)
        } else {
            htmlJson
        }
    }

    fun tryIngestHtml(url: String, html: String): Boolean {
        if (html.isBlank() || ManhwaReadScraper.isCloudflareChallengeHtml(html)) return false
        return if (order != null) {
            val parsedFeed = ManhwaReadScraper.ingestVerifiedFeedHtml(
                url = url,
                html = html,
                order = order,
                query = query,
                status = status,
                genreIds = genreIds
            )
            if (parsedFeed) {
                true
            } else if (hasSearchOrFilter && ManhwaReadScraper.isValidManhwaReadDocument(html)) {
                ManhwaReadScraper.ingestVerifiedHtml(url, html)
            } else {
                false
            }
        } else {
            if (ManhwaReadScraper.isValidManhwaReadDocument(html) ||
                html.contains("chapterData", ignoreCase = true) ||
                html.contains("chaptersList", ignoreCase = true) ||
                html.contains("/manhwa/", ignoreCase = true)
            ) {
                ManhwaReadScraper.ingestVerifiedHtml(url, html)
            } else {
                false
            }
        }
    }

    val pendingVerifyCallback = remember {
        java.util.concurrent.atomic.AtomicReference<((String) -> Unit)?>(null)
    }

    fun completeVerification(currentUrl: String, nativeUa: String?) {
        if (hasCompletedVerification) return
        ManhwaReadScraper.saveWebViewSession(currentUrl, nativeUa)
        hasCompletedVerification = true
        statusText = "Verified! Loading ManhwaRead..."
        latestOnVerified()
    }

    fun inspectAndCompleteFromWebView(view: android.webkit.WebView, forceFinish: Boolean) {
        if (hasCompletedVerification) return
        if (isFetchingTarget && !forceFinish) return
        val currentUrl = runCatching { view.url }.getOrNull().orEmpty().ifBlank { targetUrl }
        val nativeUa = runCatching { view.settings.userAgentString }.getOrNull()
        view.evaluateJavascript(
            "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
        ) { htmlJson ->
            if (hasCompletedVerification) return@evaluateJavascript
            val rawHtml = decodeEvalHtml(htmlJson)
            val isChallenge = rawHtml.isBlank() || ManhwaReadScraper.isCloudflareChallengeHtml(rawHtml)
            val isLoadedSite = !isChallenge &&
                (ManhwaReadScraper.isValidManhwaReadDocument(rawHtml) ||
                    rawHtml.contains("manga-item", ignoreCase = true) ||
                    rawHtml.contains("chaptersList", ignoreCase = true) ||
                    rawHtml.contains("chapterData", ignoreCase = true) ||
                    rawHtml.contains("/manhwa/", ignoreCase = true))

            if (isLoadedSite) {
                ManhwaReadScraper.saveWebViewSession(currentUrl, nativeUa)
                val sameUrl = currentUrl.trimEnd('/').equals(targetUrl.trimEnd('/'), ignoreCase = true)
                val ingestedPrimary = tryIngestHtml(targetUrl, rawHtml)
                if (sameUrl && currentUrl != targetUrl) {
                    tryIngestHtml(currentUrl, rawHtml)
                }

                if (ingestedPrimary && sameUrl) {
                    completeVerification(currentUrl, nativeUa)
                } else if (!isFetchingTarget) {
                    isFetchingTarget = true
                    statusText = "Loading ManhwaRead catalog..."
                    val escapedTarget = org.json.JSONObject.quote(targetUrl)
                    pendingVerifyCallback.set { fetchedHtml ->
                        mainHandler.post {
                            isFetchingTarget = false
                            if (hasCompletedVerification) return@post
                            val ingestedFetched = tryIngestHtml(targetUrl, fetchedHtml)
                            if (ingestedFetched || forceFinish || (order != null && hasSearchOrFilter && !ManhwaReadScraper.isCloudflareChallengeHtml(fetchedHtml))) {
                                completeVerification(currentUrl, nativeUa)
                            }
                        }
                    }
                    view.evaluateJavascript(
                        """
                        (function() {
                            fetch($escapedTarget, { method: 'GET', credentials: 'include' })
                                .then(function(r) { return r.text(); })
                                .then(function(t) { window.__ManhwaVerifyBridge.onFetchHtml(t || ''); })
                                .catch(function() { window.__ManhwaVerifyBridge.onFetchHtml(''); });
                        })();
                        """.trimIndent(),
                        null
                    )
                } else if (forceFinish) {
                    completeVerification(currentUrl, nativeUa)
                }
            } else if (forceFinish) {
                completeVerification(currentUrl, nativeUa)
            }
        }
    }

    LaunchedEffect(webViewRef) {
        while (!hasCompletedVerification) {
            delay(900L)
            val wv = webViewRef ?: continue
            inspectAndCompleteFromWebView(wv, forceFinish = false)
        }
    }

    SettingsModalBottomSheet(
        title = "Verify manhwaread.com",
        subtitle = statusText,
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        colors = settingsColors,
        modifier = Modifier.testTag("manhwa_verify_sheet")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(420.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(settingsColors.buttonContainer)
        ) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.webkit.WebView(ctx).apply {
                        val cm = android.webkit.CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        settings.loadsImagesAutomatically = true
                        settings.blockNetworkImage = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                        ManhwaReadScraper.sanitizeWebViewUserAgent(settings.userAgentString)?.let { cleanUa ->
                            settings.userAgentString = cleanUa
                        }
                        addJavascriptInterface(
                            ManhwaVerifyJsBridge { fetchedHtml ->
                                pendingVerifyCallback.getAndSet(null)?.invoke(fetchedHtml)
                            },
                            "__ManhwaVerifyBridge"
                        )
                        setOnTouchListener { v, _ ->
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                            false
                        }
                        webChromeClient = android.webkit.WebChromeClient()
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                if (view == null || url.isNullOrBlank() || url == "about:blank") return
                                hasFirstPageLoaded = true
                                inspectAndCompleteFromWebView(view, forceFinish = false)
                            }
                        }
                        loadUrl(targetUrl, mapOf("Referer" to "${ManhwaReadScraper.BASE_URL}/"))
                        webViewRef = this
                    }
                },
                onRelease = { wv ->
                    pendingVerifyCallback.set(null)
                    runCatching {
                        wv.removeJavascriptInterface("__ManhwaVerifyBridge")
                        wv.stopLoading()
                        wv.destroy()
                    }
                    webViewRef = null
                },
                modifier = Modifier.fillMaxSize()
            )

            if (!hasFirstPageLoaded) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(settingsColors.buttonContainer.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.material3.CircularProgressIndicator(
                        color = accent,
                        strokeWidth = 2.5.dp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        SettingsBottomSheetActionRow(
            secondaryLabel = "Cancel",
            onSecondaryClick = onDismissRequest,
            primaryLabel = "Done · Reload",
            onPrimaryClick = {
                val wv = webViewRef
                if (wv != null) {
                    inspectAndCompleteFromWebView(wv, forceFinish = true)
                } else {
                    ManhwaReadScraper.saveWebViewSession(
                        url = targetUrl,
                        userAgent = null
                    )
                    onVerified()
                }
            },
            useAccentPrimary = true,
            secondaryTestTag = "manhwa_verify_cancel_button",
            primaryTestTag = "manhwa_verify_done_button",
            colors = settingsColors
        )
    }
}

