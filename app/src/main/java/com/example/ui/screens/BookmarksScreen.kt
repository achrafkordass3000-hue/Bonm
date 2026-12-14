package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.SortMode
import com.example.ui.components.LinkCard
import com.example.ui.components.SearchableTophead
import com.example.ui.components.SkeletonCard
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon

private data class SortOptionItem(
    val label: String,
    val mode: SortMode,
    val matches: (SortMode) -> Boolean
)

private val SORT_OPTIONS = listOf(
    SortOptionItem("New By Date", SortMode.CARD_NEWEST) { it == SortMode.CARD_NEWEST || it == SortMode.NEWEST },
    SortOptionItem("Old By Date", SortMode.CARD_OLDEST) { it == SortMode.CARD_OLDEST || it == SortMode.OLDEST },
    SortOptionItem("Recently Added", SortMode.RECENTLY_ADDED) { it == SortMode.RECENTLY_ADDED },
    SortOptionItem("Oldest Added", SortMode.OLDEST_ADDED) { it == SortMode.OLDEST_ADDED }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current

    val allLinks by viewModel.allLinks.collectAsStateWithLifecycle()
    val bookmarkedIds by viewModel.bookmarkedIds.collectAsStateWithLifecycle()
    val actors by viewModel.allActors.collectAsStateWithLifecycle()
    val studios by viewModel.allStudios.collectAsStateWithLifecycle()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val currentSort by viewModel.bookmarksSortMode.collectAsStateWithLifecycle()
    val resolvingStatus by viewModel.resolvingVideoStatus.collectAsStateWithLifecycle()
    val resolvingCardId by viewModel.resolvingCardId.collectAsStateWithLifecycle()
    val videoResolutionError by viewModel.videoResolutionError.collectAsStateWithLifecycle()
    val activeInlineVideo by viewModel.activeInlineVideo.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isInitialDataLoaded by viewModel.isInitialDataLoaded.collectAsStateWithLifecycle()

    val (actorsMap, fullActorsMap) = remember(actors) {
        viewModel.buildActorLookupMaps(actors)
    }

    val studiosMap = remember(studios) {
        viewModel.buildStudioLookupMap(studios)
    }

    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var activeOverlayCardId by remember { mutableStateOf<String?>(null) }

    val handleBookmarksBack: (Boolean) -> Unit = { collapseImmediate ->
        com.example.ui.components.handleScreenBack(
            hasActiveOverlay = activeOverlayCardId != null,
            onDismissOverlay = { activeOverlayCardId = null },
            isSearchExpanded = isSearchExpanded,
            searchQuery = searchQuery,
            onClearSearch = { searchQuery = "" },
            onCollapseSearch = { isSearchExpanded = false },
            clearSearchOnHeaderBack = collapseImmediate,
            onExitScreen = { viewModel.navigateBack() }
        )
    }

    com.example.ui.components.SafeScreenBackHandler(
        enabled = activeOverlayCardId != null || isSearchExpanded || searchQuery.isNotEmpty()
    ) {
        handleBookmarksBack(false)
    }

    val bookmarkedLinks = remember(allLinks, bookmarkedIds, searchQuery, currentSort, actors, studios) {
        val bookmarked = allLinks.filter { bookmarkedIds.contains(it.id) }
        viewModel.filterAndSortScenes(
            links = bookmarked,
            query = searchQuery,
            actors = actors,
            studios = studios,
            sort = currentSort
        )
    }

    val scrollKey = "bookmarks_feed"
    val listState = com.example.ui.components.rememberRestorableLazyListState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = bookmarkedLinks.size,
        isLoading = !isInitialDataLoaded,
        isSearchActive = searchQuery.isNotBlank(),
        resetKey = currentSort
    )

    // Automatically stop inline video when its card scrolls off-screen or another card overlay opens
    LaunchedEffect(listState.firstVisibleItemIndex, listState.layoutInfo.visibleItemsInfo.size, activeOverlayCardId) {
        val currentInline = viewModel.activeInlineVideo.value
        if (currentInline != null) {
            if (activeOverlayCardId != null && activeOverlayCardId != currentInline.cardId) {
                viewModel.closeInlineVideo(currentInline.cardId)
            } else {
                val isVisible = listState.layoutInfo.visibleItemsInfo.any { it.key == currentInline.cardId }
                if (!isVisible && listState.layoutInfo.visibleItemsInfo.isNotEmpty()) {
                    viewModel.closeInlineVideo(currentInline.cardId)
                }
            }
        }
    }

    LaunchedEffect(currentSort, searchQuery) {
        activeOverlayCardId = null
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            SearchableTophead(
                title = "Bookmarks (${bookmarkedLinks.size})",
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                isSearchExpanded = isSearchExpanded,
                onSearchExpandedChange = { isSearchExpanded = it },
                placeholder = "Search bookmarks...",
                testTag = "search_bookmarks_input",
                onBack = { handleBookmarksBack(true) },
                showBorder = true,
                actions = {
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
                        contentDescription = "Search",
                        testTag = "search_action_button"
                    )

                    Box {
                        IconButton(
                            onClick = { showSortMenu = true },
                            modifier = Modifier.testTag("sort_action_button")
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.SORT),
                                contentDescription = "Sort Mode",
                                tint = palette.textPrimary
                            )
                        }

                        com.example.ui.components.VaultSortDropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            SORT_OPTIONS.forEach { option ->
                                val isSelected = option.matches(currentSort)
                                com.example.ui.components.VaultSortDropdownItem(
                                    label = option.label,
                                    isSelected = isSelected,
                                    onClick = {
                                        viewModel.bookmarksSortMode.value = option.mode
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (!isInitialDataLoaded) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding()),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(3) {
                    SkeletonCard(height = 240)
                }
            }
        } else if (bookmarkedLinks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.BOOKMARK),
                        contentDescription = null,
                        tint = palette.textMuted,
                        modifier = Modifier.size(64.dp)
                    )
                    Text(
                        text = "No bookmarked scenes yet",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Tap the Save button on any link card to bookmark it for quick access.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = padding.calculateTopPadding()),
                contentPadding = PaddingValues(bottom = 116.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items(
                    items = bookmarkedLinks,
                    key = { it.id },
                    contentType = { "bookmarked_link_card" }
                ) { link ->
                    LinkCard(
                        link = link,
                        actorsMap = actorsMap,
                        studiosMap = studiosMap,
                        fullActorsMap = fullActorsMap,
                        isBookmarked = true,
                        isActiveCard = activeOverlayCardId == link.id,
                        onActivate = { activeOverlayCardId = link.id },
                        onDismissActive = {
                            if (activeOverlayCardId == link.id) activeOverlayCardId = null
                        },
                        onToggleBookmark = { viewModel.toggleBookmark(link.id) },
                        onPlay = { url -> viewModel.playVideo(url, link.title, link.id, scene = link) },
                        onEdit = { viewModel.navigateTo(ScreenState.AddEditLink(link.id)) },
                        onDelete = { viewModel.deleteLink(link.id) },
                        onActorClick = { actorId -> viewModel.openSavedActorById(actorId) },
                        onStudioClick = { studioId -> viewModel.openSavedStudioById(studioId) },
                        onImageError = { viewModel.autoRefreshSexMexCoverIfNeeded(link) },
                        onCoverFallbackResolved = { workingUrl ->
                            viewModel.updateLinkCoverIfChanged(link.id, workingUrl)
                        },
                        resolvingStatus = resolvingStatus,
                        isResolvingThisCard = resolvingCardId == link.id,
                        resolutionError = if (resolvingCardId == link.id) videoResolutionError else null,
                        onCancelResolution = { viewModel.cancelVideoResolution() },
                        onDismissResolutionError = { viewModel.dismissVideoError() },
                        inlinePlayback = if (activeInlineVideo?.cardId == link.id) activeInlineVideo else null,
                        onCloseInlineVideo = { viewModel.closeInlineVideo(link.id) },
                        onFullscreenInlineVideo = { pos -> viewModel.openFullscreenFromInline(link.id, pos, startInLandscape = true) },
                        onFullscreenInlineVideoWithMode = { pos, startInLandscape -> viewModel.openFullscreenFromInline(link.id, pos, startInLandscape = startInLandscape) },
                        onEnterPipInlineVideo = { pos -> viewModel.enterPipFromInline(link.id, pos) },
                        exoPlayer = if (activeInlineVideo?.cardId == link.id) viewModel.sharedPlayerManager.getPlayer() else null,
                        enableVideoPlayerGestures = settings.enableVideoPlayerGestures,
                        lockInlinePlayerPortrait = settings.lockInlinePlayerPortrait,
                        adaptiveCoverAspectRatio = settings.adaptiveCoverAspectRatio
                    )
                }
            }
        }
    }
}
