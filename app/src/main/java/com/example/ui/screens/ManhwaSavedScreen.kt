package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.ScrollToTopButton
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.handleScreenBack
import com.example.ui.components.rememberRestorableLazyGridState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.launch

enum class ManhwaSavedSortOption(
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
fun ManhwaSavedScreen(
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

    val savedItems by viewModel.savedManhwaItems.collectAsStateWithLifecycle()
    val currentSort by viewModel.manhwaSavedSortOption.collectAsStateWithLifecycle()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(searchQuery.isNotEmpty()) }
    var showSortSheet by remember { mutableStateOf(false) }
    var quickActionItem by remember { mutableStateOf<ManhwaMediaItem?>(null) }

    val filteredItems = remember(savedItems, searchQuery, currentSort) {
        val q = searchQuery.trim().lowercase()
        val searched = if (q.isEmpty()) {
            savedItems
        } else {
            savedItems.filter { it.title.lowercase().contains(q) }
        }
        when (currentSort) {
            ManhwaSavedSortOption.RECENTLY_SAVED -> searched.sortedByDescending { it.savedAt }
            ManhwaSavedSortOption.OLDEST_SAVED -> searched.sortedBy { it.savedAt }
            ManhwaSavedSortOption.TITLE_AZ -> searched.sortedBy { it.title.lowercase() }
            ManhwaSavedSortOption.TITLE_ZA -> searched.sortedByDescending { it.title.lowercase() }
        }
    }

    val headerSubtitle = remember(savedItems.size, currentSort) {
        val countLabel = "${savedItems.size} ${if (savedItems.size == 1) "series" else "series"}"
        when (currentSort) {
            ManhwaSavedSortOption.RECENTLY_SAVED -> countLabel
            else -> "${currentSort.label} • $countLabel"
        }
    }

    val scrollKey = remember(currentSort) { "manhwa_saved_grid_${currentSort.name}" }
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

    SafeScreenBackHandler {
        handleScreenBack(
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
            .testTag("manhwa_saved_screen"),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            KanimeSettingsTopBar(
                title = "Saved Manhwa",
                subtitle = headerSubtitle,
                statusBarTopPadding = statusBarTopPadding,
                isSortActive = currentSort != ManhwaSavedSortOption.RECENTLY_SAVED,
                isSearchExpanded = isSearchExpanded,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onBack = {
                    handleScreenBack(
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
                searchPlaceholder = "Search saved Manhwa...",
                sortButtonTestTag = "manhwa_saved_sort_button",
                searchButtonTestTag = "manhwa_saved_search_button",
                searchInputTestTag = "manhwa_saved_search_input",
                clearSearchTestTag = "manhwa_saved_search_clear",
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
                    title = if (searchQuery.isNotBlank()) "No matches for \"$searchQuery\"" else "No saved Manhwa yet",
                    subtitle = if (searchQuery.isNotBlank()) {
                        "Try searching with a different Manhwa title."
                    } else {
                        "Tap the bookmark icon on any Manhwa series page or long-press a poster card to save and sync it."
                    },
                    actionLabel = if (searchQuery.isNotBlank()) "Clear Search" else null,
                    onActionClick = if (searchQuery.isNotBlank()) {
                        { searchQuery = "" }
                    } else {
                        null
                    },
                    actionTestTag = if (searchQuery.isNotBlank()) "manhwa_saved_clear_search_button" else null,
                    colors = settingsColors,
                    modifier = Modifier.testTag("manhwa_saved_empty_card")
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
                        .testTag("manhwa_saved_grid")
                ) {
                    item(
                        key = "manhwa_saved_section_header_${currentSort.name}",
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        SettingsSectionHeader(
                            text = "${currentSort.label} (${filteredItems.size})"
                        )
                    }

                    items(
                        items = filteredItems,
                        key = { ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) }
                    ) { savedItem ->
                        val mediaItem = remember(savedItem) { savedItem.toMediaItem() }
                        ManhwaCleanPosterCard(
                            item = mediaItem,
                            isSaved = true,
                            onClick = { viewModel.openManhwaSeries(mediaItem) },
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
            title = "Sort Saved Manhwa",
            onDismissRequest = { showSortSheet = false },
            sheetState = sheetState,
            colors = settingsColors,
            trailingAction = if (currentSort != ManhwaSavedSortOption.RECENTLY_SAVED) {
                {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .clickable {
                                viewModel.manhwaSavedSortOption.value = ManhwaSavedSortOption.RECENTLY_SAVED
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("manhwa_saved_sort_reset_button"),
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
            modifier = Modifier.testTag("manhwa_saved_sort_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                GroupedCard(colors = settingsColors) {
                    ManhwaSavedSortOption.entries.forEachIndexed { index, option ->
                        if (index > 0) {
                            SettingsDivider(colors = settingsColors)
                        }
                        SettingsBottomSheetOptionRow(
                            title = option.label,
                            iconRole = option.iconRole,
                            selected = currentSort == option,
                            colors = settingsColors,
                            modifier = Modifier.testTag("manhwa_saved_sort_option_${option.name.lowercase()}"),
                            onClick = {
                                showSortSheet = false
                                viewModel.manhwaSavedSortOption.value = option
                            }
                        )
                    }
                }
            }
        }
    }

    quickActionItem?.let { targetItem ->
        ManhwaItemQuickActionsBottomSheet(
            item = targetItem,
            isSaved = true,
            onOpenSeries = {
                quickActionItem = null
                viewModel.openManhwaSeries(targetItem)
            },
            onToggleSave = {
                viewModel.removeManhwaFromSaved(targetItem)
                quickActionItem = null
                Toast.makeText(context, "Removed from Saved", Toast.LENGTH_SHORT).show()
            },
            onDismissRequest = { quickActionItem = null }
        )
    }
}
