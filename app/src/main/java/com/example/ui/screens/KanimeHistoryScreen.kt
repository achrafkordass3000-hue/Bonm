package com.example.ui.screens

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.network.KanimeHistoryItem
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.ScrollToTopButton
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsConfirmBottomSheet
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class KanimeHistorySortOption(
    val displayName: String,
    val iconRole: AppIconRole
) {
    RECENTLY_WATCHED("Recently Watched", AppIconRole.HISTORY),
    OLDEST_WATCHED("Oldest Watched", AppIconRole.CALENDAR),
    TITLE_AZ("Title (A - Z)", AppIconRole.SORT),
    TITLE_ZA("Title (Z - A)", AppIconRole.SORT)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KanimeHistoryScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val coroutineScope = rememberCoroutineScope()

    val historyItems by viewModel.kanimeHistoryItems.collectAsStateWithLifecycle()
    val savedKanimeKeys by viewModel.savedKanimeKeys.collectAsStateWithLifecycle()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(searchQuery.isNotEmpty()) }
    var currentSort by rememberSaveable { mutableStateOf(KanimeHistorySortOption.RECENTLY_WATCHED) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showClearConfirmSheet by remember { mutableStateOf(false) }
    var quickActionHistoryItem by remember { mutableStateOf<KanimeHistoryItem?>(null) }

    val deletingIds = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(historyItems) {
        val existingIds = historyItems.map { it.id }.toHashSet()
        deletingIds.keys.filter { it !in existingIds }.forEach { deletingIds.remove(it) }
    }

    val requestAnimatedDelete: (String) -> Unit = { historyId ->
        if (deletingIds[historyId] != true) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            deletingIds[historyId] = true
            coroutineScope.launch {
                delay(400L)
                viewModel.removeKanimeFromHistory(historyId)
            }
        }
    }

    val searchFilteredItems = remember(historyItems, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            historyItems
        } else {
            historyItems.filter { item ->
                item.seriesTitle.lowercase().contains(q) ||
                    item.title.lowercase().contains(q) ||
                    "episode ${item.episodeNumber}".contains(q)
            }
        }
    }

    val activeTotalCount = remember(historyItems, deletingIds.size) {
        historyItems.count { deletingIds[it.id] != true }
    }

    val headerSubtitle = remember(activeTotalCount, currentSort) {
        val countLabel = "$activeTotalCount ${if (activeTotalCount == 1) "episode" else "episodes"}"
        when (currentSort) {
            KanimeHistorySortOption.RECENTLY_WATCHED -> "$countLabel · Device only"
            else -> "${currentSort.displayName} • $countLabel"
        }
    }

    val scrollKey = remember(currentSort) { "kanime_history_list_${currentSort.name}" }
    val listState = rememberRestorableLazyListState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = searchFilteredItems.size,
        isSearchActive = searchQuery.isNotBlank(),
        resetKey = currentSort
    )

    val showScrollToTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex > 2 ||
                (listState.firstVisibleItemIndex > 0 && listState.firstVisibleItemScrollOffset > 80)
        }
    }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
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

    if (showClearConfirmSheet) {
        SettingsConfirmBottomSheet(
            title = "Clear Watch History?",
            subtitle = "Saved Kanime titles stay untouched",
            message = "This removes all watched Kanime episodes from this device. Your Saved Kanime list and Supabase backup will not be affected.",
            confirmLabel = "Clear All",
            cancelLabel = "Cancel",
            isDanger = true,
            iconRole = AppIconRole.DELETE,
            cancelTestTag = "cancel_clear_kanime_history_button",
            confirmTestTag = "confirm_clear_kanime_history_button",
            onConfirm = {
                deletingIds.clear()
                viewModel.clearKanimeHistory()
                showClearConfirmSheet = false
                Toast.makeText(context, "Kanime history cleared", Toast.LENGTH_SHORT).show()
            },
            onDismissRequest = { showClearConfirmSheet = false }
        )
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("kanime_history_screen"),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            KanimeSettingsTopBar(
                title = "History",
                subtitle = headerSubtitle,
                statusBarTopPadding = statusBarTopPadding,
                isSortActive = currentSort != KanimeHistorySortOption.RECENTLY_WATCHED,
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
                searchPlaceholder = "Search watched Kanime...",
                sortButtonTestTag = "kanime_history_sort_button",
                searchButtonTestTag = "kanime_history_search_button",
                searchInputTestTag = "kanime_history_search_input",
                clearSearchTestTag = "kanime_history_search_clear",
                colors = settingsColors,
                accent = accent
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {
            AnimatedContent(
                targetState = currentSort,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    (
                        AppMotion.DefaultFadeIn +
                            scaleIn(
                                initialScale = 0.98f,
                                animationSpec = AppMotion.DefaultFloatSpec
                            )
                        ) togetherWith (
                        AppMotion.DefaultFadeOut +
                            scaleOut(
                                targetScale = 0.985f,
                                animationSpec = AppMotion.DefaultFloatSpec
                            )
                        ) using SizeTransform(clip = false)
                },
                label = "kanime_history_sort_transition"
            ) { activeSortMode ->
                val sortedItems = remember(searchFilteredItems, activeSortMode) {
                    when (activeSortMode) {
                        KanimeHistorySortOption.RECENTLY_WATCHED -> searchFilteredItems.sortedByDescending { it.watchedAt }
                        KanimeHistorySortOption.OLDEST_WATCHED -> searchFilteredItems.sortedBy { it.watchedAt }
                        KanimeHistorySortOption.TITLE_AZ -> searchFilteredItems.sortedBy {
                            (it.seriesTitle.ifBlank { it.title }).lowercase()
                        }
                        KanimeHistorySortOption.TITLE_ZA -> searchFilteredItems.sortedByDescending {
                            (it.seriesTitle.ifBlank { it.title }).lowercase()
                        }
                    }
                }

                val visibleItems = sortedItems.filter { deletingIds[it.id] != true }
                val firstVisibleId = visibleItems.firstOrNull()?.id
                val lastVisibleId = visibleItems.lastOrNull()?.id

                if (sortedItems.isEmpty()) {
                    DirectoryEmptyStateCard(
                        icon = appIcon(AppIconRole.HISTORY),
                        title = if (searchQuery.isNotBlank()) "No matches for \"$searchQuery\"" else "No Kanime history yet",
                        subtitle = if (searchQuery.isNotBlank()) {
                            "Try searching with a different series title or episode number."
                        } else {
                            "Episodes you watch in Kanime appear here automatically on this device."
                        },
                        actionLabel = if (searchQuery.isNotBlank()) "Clear Search" else null,
                        onActionClick = if (searchQuery.isNotBlank()) {
                            { searchQuery = "" }
                        } else {
                            null
                        },
                        actionTestTag = if (searchQuery.isNotBlank()) "kanime_history_clear_search_button" else null,
                        colors = settingsColors,
                        modifier = Modifier.testTag("kanime_history_empty_card")
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("kanime_history_list"),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 120.dp + navBottomPadding)
                    ) {
                        item(key = "kanime_history_header_${activeSortMode.name}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 640.dp)
                                    .padding(horizontal = SettingsTokens.PageGutter),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                SettingsSectionHeader(
                                    text = "${activeSortMode.displayName} (${visibleItems.size})",
                                    modifier = Modifier.weight(1f)
                                )

                                if (historyItems.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .padding(bottom = 4.dp)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clickable(
                                                role = Role.Button,
                                                onClick = { showClearConfirmSheet = true }
                                            )
                                            .testTag("kanime_history_clear_button"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(settingsColors.cardContainer)
                                                .padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = appIcon(AppIconRole.DELETE),
                                                contentDescription = "Clear Watch History",
                                                tint = settingsColors.danger,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Clear All",
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = settingsColors.danger,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        itemsIndexed(
                            items = sortedItems,
                            key = { _, item -> item.id }
                        ) { index, historyItem ->
                            val isRowVisible = deletingIds[historyItem.id] != true
                            val isFirstVisible = historyItem.id == firstVisibleId || (firstVisibleId == null && index == 0)
                            val isLastVisible = historyItem.id == lastVisibleId || (lastVisibleId == null && index == sortedItems.lastIndex)

                            val topCornerRadius by animateDpAsState(
                                targetValue = if (isFirstVisible) SettingsTokens.CardRadius else 0.dp,
                                animationSpec = AppMotion.DefaultDpSpec,
                                label = "kanime_history_top_radius_${historyItem.id}"
                            )
                            val bottomCornerRadius by animateDpAsState(
                                targetValue = if (isLastVisible) SettingsTokens.CardRadius else 0.dp,
                                animationSpec = AppMotion.DefaultDpSpec,
                                label = "kanime_history_bottom_radius_${historyItem.id}"
                            )

                            val rowShape = RoundedCornerShape(
                                topStart = topCornerRadius,
                                topEnd = topCornerRadius,
                                bottomStart = bottomCornerRadius,
                                bottomEnd = bottomCornerRadius
                            )

                            AnimatedVisibility(
                                visible = isRowVisible,
                                enter = EnterTransition.None,
                                exit = shrinkVertically(
                                    animationSpec = AppMotion.DefaultIntSizeSpec,
                                    shrinkTowards = Alignment.Top
                                ) + AppMotion.defaultScaleFadeOut(0.96f),
                                label = "kanime_history_collapse_${historyItem.id}"
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 640.dp)
                                        .padding(horizontal = SettingsTokens.PageGutter)
                                        .clip(rowShape)
                                        .background(settingsColors.cardContainer)
                                ) {
                                    if (!isFirstVisible) {
                                        SettingsDivider(colors = settingsColors)
                                    }

                                    KanimeHistoryRow(
                                        item = historyItem,
                                        isBetaTest = isBetaTest,
                                        colors = settingsColors,
                                        accent = accent,
                                        onClick = { viewModel.openKanimeItem(historyItem.toMediaItem()) },
                                        onLongClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            quickActionHistoryItem = historyItem
                                        },
                                        onRemoveClick = { requestAnimatedDelete(historyItem.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            ScrollToTopButton(
                visible = showScrollToTop,
                onClick = {
                    coroutineScope.launch {
                        listState.scrollToTopAndReset(scrollKey, viewModel)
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
            title = "Sort Kanime History",
            onDismissRequest = { showSortSheet = false },
            sheetState = sheetState,
            colors = settingsColors,
            trailingAction = if (currentSort != KanimeHistorySortOption.RECENTLY_WATCHED) {
                {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .clickable {
                                currentSort = KanimeHistorySortOption.RECENTLY_WATCHED
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("kanime_history_sort_reset_button"),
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
            modifier = Modifier.testTag("kanime_history_sort_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                GroupedCard(colors = settingsColors) {
                    KanimeHistorySortOption.entries.forEachIndexed { index, mode ->
                        if (index > 0) {
                            SettingsDivider(colors = settingsColors)
                        }
                        SettingsBottomSheetOptionRow(
                            title = mode.displayName,
                            iconRole = mode.iconRole,
                            selected = currentSort == mode,
                            colors = settingsColors,
                            modifier = Modifier.testTag("kanime_history_sort_option_${mode.name.lowercase()}"),
                            onClick = {
                                showSortSheet = false
                                currentSort = mode
                            }
                        )
                    }
                }
            }
        }
    }

    quickActionHistoryItem?.let { targetHistory ->
        val mediaItem = remember(targetHistory) { targetHistory.toMediaItem() }
        val isSaved = remember(mediaItem, savedKanimeKeys) {
            viewModel.isKanimeSaved(mediaItem)
        }
        KanimeItemQuickActionsBottomSheet(
            item = mediaItem,
            subtitle = "Episode ${targetHistory.episodeNumber} · Watched locally",
            isSaved = isSaved,
            onOpenEpisodes = {
                quickActionHistoryItem = null
                viewModel.openKanimeItem(mediaItem)
            },
            onToggleSave = {
                val nowSaved = viewModel.toggleSaveKanime(mediaItem)
                quickActionHistoryItem = null
                Toast.makeText(
                    context,
                    if (nowSaved) "Saved to Kanime" else "Removed from Saved",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onRemoveFromHistory = {
                quickActionHistoryItem = null
                requestAnimatedDelete(targetHistory.id)
            },
            onDismissRequest = { quickActionHistoryItem = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KanimeHistoryRow(
    item: KanimeHistoryItem,
    isBetaTest: Boolean,
    colors: SettingsColors,
    accent: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRemoveClick: () -> Unit
) {
    val context = LocalContext.current
    val displaySeries = item.seriesTitle.ifBlank { item.title }
    val relativeTime = remember(item.watchedAt) {
        if (item.watchedAt > 0L) {
            DateUtils.getRelativeTimeSpanString(
                item.watchedAt,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_RELATIVE
            ).toString()
        } else {
            "Recently"
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
            .testTag("kanime_history_row_${item.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .aspectRatio(KANIME_POSTER_ASPECT_RATIO)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.buttonContainer),
            contentAlignment = Alignment.Center
        ) {
            if (item.posterUrl.isNotBlank()) {
                val posterRequest = remember(item.posterUrl, context) {
                    ImageRequest.Builder(context)
                        .data(item.posterUrl)
                        .size(220, 320)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = posterRequest,
                    contentDescription = displaySeries,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .privacyImageBlur(isBetaTest)
                )
            } else {
                Icon(
                    imageVector = appIcon(AppIconRole.IMAGE),
                    contentDescription = displaySeries,
                    tint = colors.textSecondary.copy(alpha = 0.5f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = displaySeries,
                color = colors.textPrimary,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "Episode ${item.episodeNumber}",
                        color = accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }

                Text(
                    text = relativeTime,
                    color = colors.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClick = onRemoveClick
                )
                .testTag("kanime_history_remove_${item.id}"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(colors.buttonContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                    contentDescription = "Remove from Kanime History",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
