package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.network.KanimeSavedItem
import com.example.network.KstreamMediaItem
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.ScrollToTopButton
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.TopheadInlineSearchFocusEffect
import com.example.ui.components.TopheadInlineSearchRow
import com.example.ui.components.rememberRestorableLazyGridState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.components.topheadInlineSearchTransitionSpec
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.launch

enum class KanimeSavedSortOption(
    val label: String,
    val iconRole: AppIconRole
) {
    RECENTLY_SAVED("Recently Saved", AppIconRole.BOOKMARK),
    OLDEST_SAVED("Oldest Saved", AppIconRole.HISTORY),
    TITLE_AZ("Title (A - Z)", AppIconRole.SORT),
    TITLE_ZA("Title (Z - A)", AppIconRole.SORT)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KanimeSavedScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val savedItems by viewModel.savedKanimeItems.collectAsStateWithLifecycle()
    val currentSort by viewModel.kanimeSavedSortOption.collectAsStateWithLifecycle()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(searchQuery.isNotEmpty()) }
    var showSortSheet by remember { mutableStateOf(false) }
    var quickActionItem by remember { mutableStateOf<KstreamMediaItem?>(null) }

    val filteredItems = remember(savedItems, searchQuery, currentSort) {
        val q = searchQuery.trim().lowercase()
        val searched = if (q.isEmpty()) {
            savedItems
        } else {
            savedItems.filter { it.title.lowercase().contains(q) }
        }
        when (currentSort) {
            KanimeSavedSortOption.RECENTLY_SAVED -> searched.sortedByDescending { it.savedAt }
            KanimeSavedSortOption.OLDEST_SAVED -> searched.sortedBy { it.savedAt }
            KanimeSavedSortOption.TITLE_AZ -> searched.sortedBy { it.title.lowercase() }
            KanimeSavedSortOption.TITLE_ZA -> searched.sortedByDescending { it.title.lowercase() }
        }
    }

    val headerSubtitle = remember(savedItems.size, currentSort) {
        val countLabel = "${savedItems.size} ${if (savedItems.size == 1) "title" else "titles"}"
        when (currentSort) {
            KanimeSavedSortOption.RECENTLY_SAVED -> countLabel
            else -> "${currentSort.label} • $countLabel"
        }
    }

    val scrollKey = remember(currentSort) { "kanime_saved_grid_${currentSort.name}" }
    val gridState = rememberRestorableLazyGridState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = filteredItems.size,
        isSearchActive = searchQuery.isNotBlank(),
        resetKey = currentSort
    )

    val showScrollToTop by remember(gridState) {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 2 ||
                (gridState.firstVisibleItemIndex > 0 && gridState.firstVisibleItemScrollOffset > 80)
        }
    }

    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    com.example.ui.components.SafeScreenBackHandler {
        com.example.ui.components.handleScreenBack(
            isSearchExpanded = isSearchExpanded,
            searchQuery = searchQuery,
            onClearSearch = { searchQuery = "" },
            onCollapseSearch = {
                isSearchExpanded = false
                focusManager.clearFocus()
            },
            clearSearchOnHeaderBack = false,
            onExitScreen = onBack
        )
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("kanime_saved_screen"),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            KanimeSettingsTopBar(
                title = "Saved",
                subtitle = headerSubtitle,
                statusBarTopPadding = statusBarTopPadding,
                isSortActive = currentSort != KanimeSavedSortOption.RECENTLY_SAVED,
                isSearchExpanded = isSearchExpanded,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onBack = {
                    com.example.ui.components.handleScreenBack(
                        isSearchExpanded = isSearchExpanded,
                        searchQuery = searchQuery,
                        onClearSearch = { searchQuery = "" },
                        onCollapseSearch = {
                            isSearchExpanded = false
                            focusManager.clearFocus()
                        },
                        clearSearchOnHeaderBack = true,
                        onExitScreen = onBack
                    )
                },
                onOpenSort = { showSortSheet = true },
                onToggleSearch = {
                    if (isSearchExpanded) {
                        isSearchExpanded = false
                        searchQuery = ""
                        focusManager.clearFocus()
                    } else {
                        isSearchExpanded = true
                    }
                },
                searchPlaceholder = "Search saved Kanime...",
                sortButtonTestTag = "kanime_saved_sort_button",
                searchButtonTestTag = "kanime_saved_search_button",
                searchInputTestTag = "kanime_saved_search_input",
                clearSearchTestTag = "kanime_saved_search_clear",
                colors = settingsColors,
                accent = accent
            )
        }
    ) { paddingValues ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {
            val columns = when {
                maxWidth >= 720.dp -> 5
                maxWidth >= 520.dp -> 4
                else -> 3
            }

            if (filteredItems.isEmpty()) {
                DirectoryEmptyStateCard(
                    icon = appIcon(AppIconRole.BOOKMARK),
                    title = if (searchQuery.isNotBlank()) "No matches for \"$searchQuery\"" else "No saved Kanime yet",
                    subtitle = if (searchQuery.isNotBlank()) {
                        "Try searching with a different Kanime title."
                    } else {
                        "Tap the bookmark icon on any Kanime episodes page or long-press a poster card to save it here."
                    },
                    actionLabel = if (searchQuery.isNotBlank()) "Clear Search" else null,
                    onActionClick = if (searchQuery.isNotBlank()) {
                        { searchQuery = "" }
                    } else {
                        null
                    },
                    actionTestTag = if (searchQuery.isNotBlank()) "kanime_saved_clear_search_button" else null,
                    colors = settingsColors,
                    modifier = Modifier.testTag("kanime_saved_empty_card")
                )
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = 6.dp,
                        bottom = 96.dp + navBottomPadding
                    ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("kanime_saved_grid")
                ) {
                    item(
                        key = "kanime_saved_section_header_${currentSort.name}",
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        SettingsSectionHeader(
                            text = "${currentSort.label} (${filteredItems.size})"
                        )
                    }

                    items(
                        items = filteredItems,
                        key = { "${it.id}_${it.episodeUrl}" }
                    ) { savedItem ->
                        val mediaItem = remember(savedItem) { savedItem.toMediaItem() }
                        KanimeCleanPosterCard(
                            item = mediaItem,
                            onClick = { viewModel.openKanimeItem(mediaItem) },
                            onLongClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                quickActionItem = mediaItem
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
                }
            }

            ScrollToTopButton(
                visible = showScrollToTop,
                onClick = {
                    coroutineScope.launch {
                        gridState.scrollToTopAndReset(scrollKey, viewModel)
                    }
                },
                bottomPadding = 20.dp + navBottomPadding,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }

    if (showSortSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        SettingsModalBottomSheet(
            title = "Sort Saved Kanime",
            onDismissRequest = { showSortSheet = false },
            sheetState = sheetState,
            colors = settingsColors,
            trailingAction = if (currentSort != KanimeSavedSortOption.RECENTLY_SAVED) {
                {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .clickable {
                                viewModel.kanimeSavedSortOption.value = KanimeSavedSortOption.RECENTLY_SAVED
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("kanime_saved_sort_reset_button"),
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
            },
            modifier = Modifier.testTag("kanime_saved_sort_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                GroupedCard(colors = settingsColors) {
                    KanimeSavedSortOption.entries.forEachIndexed { index, option ->
                        if (index > 0) {
                            SettingsDivider(colors = settingsColors)
                        }
                        SettingsBottomSheetOptionRow(
                            title = option.label,
                            iconRole = option.iconRole,
                            selected = currentSort == option,
                            colors = settingsColors,
                            modifier = Modifier.testTag("kanime_saved_sort_option_${option.name.lowercase()}"),
                            onClick = {
                                showSortSheet = false
                                viewModel.kanimeSavedSortOption.value = option
                            }
                        )
                    }
                }
            }
        }
    }

    quickActionItem?.let { targetItem ->
        KanimeItemQuickActionsBottomSheet(
            item = targetItem,
            isSaved = true,
            onOpenEpisodes = {
                quickActionItem = null
                viewModel.openKanimeItem(targetItem)
            },
            onToggleSave = {
                viewModel.removeKanimeFromSaved(targetItem)
                quickActionItem = null
                Toast.makeText(context, "Removed from Saved", Toast.LENGTH_SHORT).show()
            },
            onDismissRequest = { quickActionItem = null }
        )
    }
}

@Composable
internal fun KanimeSettingsTopBar(
    title: String,
    subtitle: String,
    statusBarTopPadding: Dp,
    isSortActive: Boolean,
    isSearchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onOpenSort: () -> Unit,
    onToggleSearch: () -> Unit,
    searchPlaceholder: String,
    sortButtonTestTag: String,
    searchButtonTestTag: String,
    searchInputTestTag: String,
    clearSearchTestTag: String,
    colors: SettingsColors,
    accent: Color
) {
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
                .height(SettingsTokens.TopBarHeight)
        ) {
            AnimatedContent(
                targetState = isSearchExpanded,
                transitionSpec = topheadInlineSearchTransitionSpec(),
                label = "kanime_settings_topbar_inline_search",
                modifier = Modifier.fillMaxSize()
            ) { searching ->
                if (searching) {
                    TopheadInlineSearchRow(
                        searchQuery = searchQuery,
                        onSearchQueryChange = onSearchQueryChange,
                        onCloseSearch = onToggleSearch,
                        placeholder = searchPlaceholder,
                        focusRequester = focusRequester,
                        searchInputTestTag = searchInputTestTag,
                        closeSearchTestTag = searchButtonTestTag,
                        clearSearchTestTag = clearSearchTestTag,
                        colors = colors
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsCircleIconButton(
                            icon = appIcon(AppIconRole.BACK),
                            contentDescription = "Back",
                            onClick = onBack,
                            colors = colors,
                            modifier = Modifier.testTag("kanime_subscreen_back_button")
                        )

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 10.dp, end = 8.dp),
                            horizontalAlignment = Alignment.Start,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = title,
                                fontSize = 18.sp,
                                lineHeight = 21.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitle,
                                fontSize = 11.5.sp,
                                lineHeight = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                SettingsCircleIconButton(
                                    icon = appIcon(AppIconRole.SORT),
                                    contentDescription = "Sort $title",
                                    onClick = onOpenSort,
                                    colors = colors,
                                    modifier = Modifier.testTag(sortButtonTestTag)
                                )
                                if (isSortActive) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(top = 7.dp, end = 7.dp)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(accent)
                                            .border(1.5.dp, colors.background, CircleShape)
                                    )
                                }
                            }

                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.SEARCH),
                                contentDescription = "Search $title",
                                onClick = onToggleSearch,
                                colors = colors,
                                modifier = Modifier.testTag(searchButtonTestTag)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun KanimeItemQuickActionsBottomSheet(
    item: KstreamMediaItem,
    isSaved: Boolean,
    onOpenEpisodes: () -> Unit,
    onToggleSave: () -> Unit,
    onDismissRequest: () -> Unit,
    subtitle: String? = null,
    onRemoveFromHistory: (() -> Unit)? = null
) {
    val settingsColors = rememberSettingsColors()
    val context = LocalContext.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    SettingsModalBottomSheet(
        title = item.title,
        subtitle = subtitle ?: if (isSaved) "Saved in Kanime" else "Kanime Series",
        leadingAction = if (item.posterUrl.isNotBlank()) {
            {
                val req = remember(item.posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(item.posterUrl)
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
                        .aspectRatio(KANIME_POSTER_ASPECT_RATIO)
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
        modifier = Modifier.testTag("kanime_quick_actions_sheet")
    ) {
        GroupedCard(colors = settingsColors) {
            SettingsBottomSheetOptionRow(
                title = "Open Episodes",
                subtitle = "Browse episodes & stream details",
                iconRole = AppIconRole.PLAY,
                showChevron = true,
                colors = settingsColors,
                onClick = onOpenEpisodes,
                modifier = Modifier.testTag("kanime_quick_action_open_episodes")
            )

            SettingsDivider(colors = settingsColors)

            SettingsBottomSheetOptionRow(
                title = if (isSaved) "Remove from Saved" else "Save to Kanime",
                subtitle = if (isSaved) "Remove this series from Saved & cloud sync" else "Bookmark this series & sync to Supabase",
                iconRole = AppIconRole.BOOKMARK,
                selected = isSaved,
                danger = isSaved,
                colors = settingsColors,
                onClick = onToggleSave,
                modifier = Modifier.testTag("kanime_quick_action_toggle_save")
            )

            if (onRemoveFromHistory != null) {
                SettingsDivider(colors = settingsColors)
                SettingsBottomSheetOptionRow(
                    title = "Remove from History",
                    subtitle = "Delete this watched episode from local history",
                    iconRole = AppIconRole.DELETE,
                    danger = true,
                    colors = settingsColors,
                    onClick = onRemoveFromHistory,
                    modifier = Modifier.testTag("kanime_quick_action_remove_history")
                )
            }
        }
    }
}
