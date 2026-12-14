package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.entity.defaultStudioLogoConfigFor
import com.example.data.local.entity.normalizeStudioConfigKey
import com.example.network.CoverImageResolver
import com.example.network.PornhubScraper
import com.example.network.StashDbApiService
import com.example.network.StashScene
import com.example.network.XhamsterCatalogScraper
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.util.PornhubCoverCache
import com.example.util.SexMexCoverCache
import java.io.File
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsConfirmBottomSheet
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.ShimmerBrush
import com.example.ui.components.TopheadInlineSearchFocusEffect
import com.example.ui.components.TopheadInlineSearchRow
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSceneCoverRevealAlpha
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.topheadInlineSearchTransitionSpec
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class HistorySceneSortOption(
    val displayName: String,
    val subtitle: String,
    val iconRole: AppIconRole
) {
    RECENTLY_WATCHED("Recently Watched", "Most recently played scenes first", AppIconRole.HISTORY),
    JAV_ONLY("JAV Only", "Show only watched JAV scenes", AppIconRole.SUBTITLE_CAT),
    RELEASE_DATE_NEWEST("Release Date (Newest)", "Newest release date first", AppIconRole.CALENDAR),
    RELEASE_DATE_OLDEST("Release Date (Oldest)", "Oldest release date first", AppIconRole.CALENDAR),
    TITLE_AZ("Title (A - Z)", "Alphabetical order from A to Z", AppIconRole.SORT),
    TITLE_ZA("Title (Z - A)", "Alphabetical order from Z to A", AppIconRole.SORT),
    DURATION("Duration", "Longest scene duration first", AppIconRole.MOVIE)
}

/**
 * Dedicated Watch History screen redesigned in the flat matte Settings language:
 * - Centered header with circular flat controls and expandable capsule search
 * - Virtualized grouped-card layout with smooth shrink-and-fade collapse on delete
 * - Borderless scene covers with responsive height (no text clipping at larger font scales)
 * - Long-press Quick Actions integration (Save, Download, Studio Logo, Block Studio)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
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

    val historyScenes by viewModel.historyScenes.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var currentSort by rememberSaveable { mutableStateOf(HistorySceneSortOption.RECENTLY_WATCHED) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    // Track in-flight delete collapses so each row shrinks cleanly before Room removal
    val deletingIds = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(historyScenes) {
        val existingIds = historyScenes.map { it.id }.toHashSet()
        val staleKeys = deletingIds.keys.filter { it !in existingIds }
        staleKeys.forEach { deletingIds.remove(it) }
    }

    LaunchedEffect(Unit) {
        viewModel.hydrateHistoryScenesIfNeeded()
    }

    val requestAnimatedDelete: (String) -> Unit = { sceneId ->
        if (deletingIds[sceneId] != true) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            deletingIds[sceneId] = true
            coroutineScope.launch {
                delay(400L)
                viewModel.removeSceneFromHistory(sceneId)
            }
        }
    }

    val searchFilteredScenes = remember(historyScenes, searchQuery, settings.blockMalePerformers) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            historyScenes
        } else {
            historyScenes.filter { scene ->
                val searchablePerformers = if (settings.blockMalePerformers) {
                    scene.femalePerformers
                } else {
                    scene.allPerformers.ifEmpty { scene.femalePerformers }
                }
                scene.title.lowercase().contains(q) ||
                    scene.code?.lowercase()?.contains(q) == true ||
                    scene.studioName?.lowercase()?.contains(q) == true ||
                    scene.parentStudioName?.lowercase()?.contains(q) == true ||
                    searchablePerformers.any { it.name.lowercase().contains(q) }
            }
        }
    }

    fun isSceneJav(scene: StashScene): Boolean {
        return SavedSceneSortEngine.isStrictJavScene(scene)
    }

    val activeTotalCount = remember(historyScenes, deletingIds.size) {
        historyScenes.count { deletingIds[it.id] != true }
    }

    val headerSubtitle = remember(activeTotalCount, currentSort) {
        val countLabel = "$activeTotalCount ${if (activeTotalCount == 1) "scene" else "scenes"}"
        when (currentSort) {
            HistorySceneSortOption.RECENTLY_WATCHED -> countLabel
            else -> "${currentSort.displayName} • $countLabel"
        }
    }

    val scrollKey = "history_scenes_list"
    val listState = rememberRestorableLazyListState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = searchFilteredScenes.size,
        isSearchActive = searchQuery.isNotBlank(),
        resetKey = currentSort
    )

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

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    if (showClearConfirmDialog) {
        SettingsConfirmBottomSheet(
            title = "Clear Watch History?",
            subtitle = "Saved Vault scenes stay untouched",
            message = "This will remove all watched scenes from your History list. Saved scenes in your Vault will not be affected.",
            confirmLabel = "Clear All",
            cancelLabel = "Cancel",
            isDanger = true,
            iconRole = AppIconRole.DELETE,
            cancelTestTag = "cancel_clear_history_button",
            confirmTestTag = "confirm_clear_history_button",
            onConfirm = {
                deletingIds.clear()
                viewModel.clearWatchHistory()
                showClearConfirmDialog = false
                Toast.makeText(context, "Watch history cleared", Toast.LENGTH_SHORT).show()
            },
            onDismissRequest = { showClearConfirmDialog = false }
        )
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("history_screen"),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            HistorySettingsTopBar(
                subtitle = headerSubtitle,
                statusBarTopPadding = statusBarTopPadding,
                isSortActive = currentSort != HistorySceneSortOption.RECENTLY_WATCHED,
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
                colors = settingsColors,
                accent = accent
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {

            AnimatedContent(
                targetState = currentSort,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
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
                label = "history_scenes_mode_transition"
            ) { activeSortMode ->
                val modeScenes = remember(searchFilteredScenes, activeSortMode) {
                    when (activeSortMode) {
                        HistorySceneSortOption.RECENTLY_WATCHED -> searchFilteredScenes
                        HistorySceneSortOption.JAV_ONLY -> searchFilteredScenes.filter { scene -> isSceneJav(scene) }
                        HistorySceneSortOption.RELEASE_DATE_NEWEST -> searchFilteredScenes.sortedByDescending {
                            StashDbApiService.parseDateToMillis(it.date) ?: 0L
                        }
                        HistorySceneSortOption.RELEASE_DATE_OLDEST -> searchFilteredScenes.sortedBy {
                            StashDbApiService.parseDateToMillis(it.date) ?: Long.MAX_VALUE
                        }
                        HistorySceneSortOption.TITLE_AZ -> searchFilteredScenes.sortedBy { it.title.lowercase() }
                        HistorySceneSortOption.TITLE_ZA -> searchFilteredScenes.sortedByDescending { it.title.lowercase() }
                        HistorySceneSortOption.DURATION -> searchFilteredScenes.sortedByDescending { it.durationSeconds ?: 0 }
                    }
                }

                val visibleModeScenes = modeScenes.filter { deletingIds[it.id] != true }
                val firstVisibleId = visibleModeScenes.firstOrNull()?.id
                val lastVisibleId = visibleModeScenes.lastOrNull()?.id

                if (modeScenes.isEmpty()) {
                    HistoryEmptyStateCard(
                        searchQuery = searchQuery,
                        activeSortMode = activeSortMode,
                        colors = settingsColors,
                        onClearSearch = { searchQuery = "" },
                        onResetSort = { currentSort = HistorySceneSortOption.RECENTLY_WATCHED }
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("history_scenes_list"),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 120.dp)
                    ) {
                        item(key = "history_section_header_${activeSortMode.name}") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = SettingsTokens.PageGutter),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                SettingsSectionHeader(
                                    text = "${activeSortMode.displayName} (${visibleModeScenes.size})",
                                    modifier = Modifier.weight(1f)
                                )

                                if (historyScenes.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .padding(bottom = 4.dp)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clickable(
                                                role = Role.Button,
                                                onClick = { showClearConfirmDialog = true }
                                            )
                                            .testTag("history_screen_clear_button"),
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
                            items = modeScenes,
                            key = { _, scene -> scene.id }
                        ) { index, scene ->
                            val isRowVisible = deletingIds[scene.id] != true
                            val isFirstVisible = scene.id == firstVisibleId || (firstVisibleId == null && index == 0)
                            val isLastVisible = scene.id == lastVisibleId || (lastVisibleId == null && index == modeScenes.lastIndex)

                            val topCornerRadius by animateDpAsState(
                                targetValue = if (isFirstVisible) SettingsTokens.CardRadius else 0.dp,
                                animationSpec = AppMotion.DefaultDpSpec,
                                label = "history_card_top_radius_${scene.id}"
                            )
                            val bottomCornerRadius by animateDpAsState(
                                targetValue = if (isLastVisible) SettingsTokens.CardRadius else 0.dp,
                                animationSpec = AppMotion.DefaultDpSpec,
                                label = "history_card_bottom_radius_${scene.id}"
                            )

                            val rowShape = RoundedCornerShape(
                                topStart = topCornerRadius,
                                topEnd = topCornerRadius,
                                bottomStart = bottomCornerRadius,
                                bottomEnd = bottomCornerRadius
                            )

                            androidx.compose.animation.AnimatedVisibility(
                                visible = isRowVisible,
                                enter = EnterTransition.None,
                                exit = shrinkVertically(
                                    animationSpec = AppMotion.DefaultIntSizeSpec,
                                    shrinkTowards = Alignment.Top
                                ) + AppMotion.defaultScaleFadeOut(0.96f),
                                label = "history_row_collapse_${scene.id}"
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = SettingsTokens.PageGutter)
                                        .clip(rowShape)
                                        .background(settingsColors.cardContainer)
                                ) {
                                    if (!isFirstVisible) {
                                        SettingsDivider(colors = settingsColors)
                                    }

                                    HistorySceneListRow(
                                        scene = scene,
                                        isJav = isSceneJav(scene),
                                        blockMalePerformers = settings.blockMalePerformers,
                                        isBetaTest = isBetaTest,
                                        colors = settingsColors,
                                        onClick = {
                                            viewModel.navigateTo(ScreenState.StashSceneDetails(scene))
                                        },
                                        onRemoveClick = {
                                            requestAnimatedDelete(scene.id)
                                        },
                                        onRequestSexMexCoverRefresh = {
                                            viewModel.requestSexMexCoverRefresh(it)
                                        },
                                        onRequestPornhubCoverRefresh = {
                                            viewModel.requestPornhubCoverRefresh(it)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSortSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        SettingsModalBottomSheet(
            title = "Sort & Filter History",
            onDismissRequest = { showSortSheet = false },
            sheetState = sheetState,
            colors = settingsColors,
            trailingAction = if (currentSort != HistorySceneSortOption.RECENTLY_WATCHED) {
                {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .clickable {
                                currentSort = HistorySceneSortOption.RECENTLY_WATCHED
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("history_sort_reset_button"),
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
            modifier = Modifier.testTag("history_sort_bottom_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                GroupedCard(colors = settingsColors) {
                    HistorySceneSortOption.entries.forEachIndexed { index, mode ->
                        if (index > 0) {
                            SettingsDivider(colors = settingsColors)
                        }
                        val isSelected = currentSort == mode
                        SettingsBottomSheetOptionRow(
                            title = mode.displayName,
                            iconRole = mode.iconRole,
                            selected = isSelected,
                            colors = settingsColors,
                            modifier = Modifier.testTag("history_sort_option_${mode.name.lowercase()}"),
                            onClick = {
                                showSortSheet = false
                                if (currentSort != mode) {
                                    currentSort = mode
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySettingsTopBar(
    subtitle: String,
    statusBarTopPadding: Dp,
    isSortActive: Boolean,
    isSearchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onOpenSort: () -> Unit,
    onToggleSearch: () -> Unit,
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
                label = "history_topbar_inline_search",
                modifier = Modifier.fillMaxSize()
            ) { searching ->
                if (searching) {
                    TopheadInlineSearchRow(
                        searchQuery = searchQuery,
                        onSearchQueryChange = onSearchQueryChange,
                        onCloseSearch = onToggleSearch,
                        placeholder = "Search",
                        focusRequester = focusRequester,
                        searchInputTestTag = "history_screen_search_input",
                        closeSearchTestTag = "history_screen_search_button",
                        clearSearchTestTag = "history_screen_search_input_clear",
                        colors = colors
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Left: Back circular button
                        SettingsCircleIconButton(
                            icon = appIcon(AppIconRole.BACK),
                            contentDescription = "Back",
                            onClick = onBack,
                            colors = colors,
                            modifier = Modifier.testTag("back_button")
                        )

                        // Left-aligned title + live count / active filter subtitle
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 10.dp, end = 8.dp),
                            horizontalAlignment = Alignment.Start,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = "History",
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

                        // Right: Sort & Search circular controls
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                SettingsCircleIconButton(
                                    icon = appIcon(AppIconRole.SORT),
                                    contentDescription = "Sort Watch History",
                                    onClick = onOpenSort,
                                    colors = colors,
                                    modifier = Modifier.testTag("history_screen_sort_button")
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
                                contentDescription = "Search Watch History",
                                onClick = onToggleSearch,
                                colors = colors,
                                modifier = Modifier.testTag("history_screen_search_button")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryEmptyStateCard(
    searchQuery: String,
    activeSortMode: HistorySceneSortOption,
    colors: SettingsColors,
    onClearSearch: () -> Unit,
    onResetSort: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = SettingsTokens.PageGutter, vertical = 20.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        GroupedCard(
            colors = colors,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(colors.buttonContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(
                            when (activeSortMode) {
                                HistorySceneSortOption.JAV_ONLY -> AppIconRole.SUBTITLE_CAT
                                else -> AppIconRole.HISTORY
                            }
                        ),
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Text(
                    text = when {
                        searchQuery.isNotBlank() -> "No matches for \"$searchQuery\""
                        activeSortMode == HistorySceneSortOption.JAV_ONLY -> "No watched JAV scenes yet"
                        else -> "No watch history yet"
                    },
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = when {
                        searchQuery.isNotBlank() -> "Try another scene title, actor name, studio, or JAV code."
                        activeSortMode == HistorySceneSortOption.JAV_ONLY -> "Watched JAV scenes will appear here once played."
                        else -> "Play any scene from Home, Catalog, or JAV and it will automatically appear here."
                    },
                    color = colors.textSecondary,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )

                when {
                    searchQuery.isNotBlank() -> {
                        Spacer(modifier = Modifier.height(2.dp))
                        Button(
                            onClick = onClearSearch,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primaryButtonBg,
                                contentColor = colors.primaryButtonText
                            ),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "Clear Search",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    activeSortMode != HistorySceneSortOption.RECENTLY_WATCHED -> {
                        Spacer(modifier = Modifier.height(2.dp))
                        Button(
                            onClick = onResetSort,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primaryButtonBg,
                                contentColor = colors.primaryButtonText
                            ),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "Show All Watched Scenes",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistorySceneListRow(
    scene: StashScene,
    isJav: Boolean,
    blockMalePerformers: Boolean,
    isBetaTest: Boolean,
    colors: SettingsColors,
    onClick: () -> Unit,
    onRemoveClick: () -> Unit,
    onRequestSexMexCoverRefresh: ((StashScene) -> Unit)? = null,
    onRequestPornhubCoverRefresh: ((StashScene) -> Unit)? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val landscapeLogoState = LocalLandscapeLogoState.current

    val coverAspectRatio = if (isJav) {
        StashDbApiService.JAVSTASH_COVER_ASPECT_RATIO
    } else {
        16f / 9f
    }
    val thumbnailWidth = 134.dp
    val thumbnailHeight = if (isJav) {
        thumbnailWidth * (366f / 545f)
    } else {
        thumbnailWidth * (9f / 16f)
    }

    val displayTitle = remember(scene.id, isJav, scene.code, scene.title) {
        if (isJav) {
            StashDbApiService.extractJavCode(scene.code, scene.title)
                ?.takeIf { it.isNotBlank() }
                ?: scene.title
        } else {
            scene.title
        }
    }

    val performersList = remember(scene.id, scene.femalePerformers, scene.allPerformers, blockMalePerformers) {
        val raw = if (blockMalePerformers) {
            scene.femalePerformers
        } else {
            scene.allPerformers.ifEmpty { scene.femalePerformers }
        }
        raw.map { cleanPerformerName(it.name).trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
    val primaryPerformer = performersList.firstOrNull().orEmpty()
    val remainingPerformersCount = (performersList.size - 1).coerceAtLeast(0)

    val rawStudioName = remember(scene.studioName, scene.parentStudioName, scene.studioId, scene.id) {
        scene.studioName?.trim().orEmpty()
            .ifEmpty { scene.parentStudioName?.trim().orEmpty() }
            .ifEmpty {
                if (scene.studioId.equals("sexmex", ignoreCase = true) ||
                    scene.id.contains("sexmex", ignoreCase = true)
                ) {
                    "SexMex"
                } else {
                    ""
                }
            }
    }
    val parentStudioName = scene.parentStudioName?.trim().orEmpty()
    val studioId = scene.studioId?.trim().orEmpty()
    val studioKey = remember(rawStudioName) { normalizeStudioConfigKey(rawStudioName) }
    val parentKey = remember(parentStudioName) { normalizeStudioConfigKey(parentStudioName) }
    val isParentCustomized = remember(landscapeLogoState.configs, studioKey, parentKey) {
        !landscapeLogoState.configs.containsKey(studioKey) &&
            parentKey.isNotEmpty() &&
            landscapeLogoState.configs.containsKey(parentKey)
    }
    val logoConfig = remember(landscapeLogoState.configs, studioKey, parentKey) {
        landscapeLogoState.configs[studioKey]
            ?: landscapeLogoState.configs[parentKey]
            ?: defaultStudioLogoConfigFor(studioKey)
    }
    val immediateLogoUrl = remember(
        scene.studioLogo,
        studioId,
        landscapeLogoState.studioLogosByName,
        studioKey,
        parentKey,
        rawStudioName,
        parentStudioName,
        isParentCustomized
    ) {
        val isPornhubCard = rawStudioName.equals("PornHub", ignoreCase = true) ||
            studioId.equals("pornhub", ignoreCase = true)
        val isXhamsterCard = rawStudioName.equals("xHamster", ignoreCase = true) ||
            studioId.equals("xhamster", ignoreCase = true)
        val directFallbackLogo = when {
            isPornhubCard -> PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL
            isXhamsterCard -> XhamsterCatalogScraper.XHAMSTER_LOGO_URL
            else -> null
        }
        val sceneStudioLogo = scene.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
        if (isParentCustomized) {
            landscapeLogoState.studioLogosByName[parentKey]
                ?: StashDbApiService.getCachedStudioLogo(parentStudioName)
                ?: sceneStudioLogo
                ?: landscapeLogoState.studioLogosByName[studioKey]
                ?: StashDbApiService.getCachedStudioLogo(rawStudioName)
                ?: directFallbackLogo
        } else {
            sceneStudioLogo
                ?: landscapeLogoState.studioLogosByName[studioKey]
                ?: landscapeLogoState.studioLogosByName[parentKey]
                ?: StashDbApiService.getCachedStudioLogo(rawStudioName)
                ?: directFallbackLogo
        }
    }
    var fetchedStudioLogoUrl by remember(rawStudioName, immediateLogoUrl) {
        mutableStateOf<String?>(null)
    }
    val effectiveLogoUrl = immediateLogoUrl ?: fetchedStudioLogoUrl

    val metadataText = remember(rawStudioName, scene.durationSeconds, scene.date) {
        val parts = mutableListOf<String>()
        if (rawStudioName.isNotEmpty()) {
            parts.add(rawStudioName)
        }
        val durationSec = scene.durationSeconds ?: 0
        if (durationSec > 0) {
            val h = durationSec / 3600
            val m = (durationSec % 3600) / 60
            val s = durationSec % 60
            val formattedDuration = if (h > 0) {
                String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s)
            } else {
                String.format(java.util.Locale.US, "%d:%02d", m, s)
            }
            parts.add(formattedDuration)
        } else {
            val cleanDate = scene.date?.trim().orEmpty()
            if (cleanDate.isNotEmpty()) {
                parts.add(cleanDate)
            }
        }
        parts.joinToString(" • ")
    }

    val isSexMex = remember(scene.id, scene.studioId, scene.studioName, scene.studioUrl) {
        SexMexCoverCache.isSexMexScene(scene)
    }
    val isPornhub = remember(scene.id, scene.studioId, scene.studioName, scene.studioUrl) {
        PornhubCoverCache.isPornhubScene(scene)
    }

    val localCoverFile = remember(scene.id, isSexMex, isPornhub, scene.coverUrl) {
        when {
            isSexMex -> SexMexCoverCache.getCachedCoverFile(context, scene.id)
            isPornhub -> PornhubCoverCache.getCachedCoverFile(context, scene.id)
            else -> null
        }
    }

    val candidateUrls = remember(scene.coverUrl, scene.fallbackCoverUrl) {
        CoverImageResolver.buildCoverFallbackChain(
            primaryUrl = scene.coverUrl,
            fallbackUrl = scene.fallbackCoverUrl
        )
    }

    var candidateIndex by remember(scene.id, scene.coverUrl) { mutableIntStateOf(0) }
    var triggeredRefresh by remember(scene.id, scene.coverUrl) { mutableStateOf(false) }

    val activeNetworkUrl = candidateUrls.getOrNull(candidateIndex)
        ?: scene.coverUrl?.trim()?.replace("http://", "https://").orEmpty()

    val effectiveCoverData: Any? = when {
        localCoverFile != null -> localCoverFile
        activeNetworkUrl.isNotBlank() -> activeNetworkUrl
        else -> null
    }

    val stableCacheKey = remember(scene.id, effectiveCoverData, localCoverFile?.lastModified()) {
        when (effectiveCoverData) {
            is File -> "file:${effectiveCoverData.absolutePath}:${effectiveCoverData.lastModified()}"
            is String -> when {
                isPornhub -> "ph_cover:${PornhubCoverCache.extractViewKey(scene) ?: scene.id}"
                isSexMex -> "sm_cover:${scene.id.trim().lowercase(java.util.Locale.US)}"
                else -> effectiveCoverData
            }
            else -> ""
        }
    }

    LaunchedEffect(scene.id, isSexMex, isPornhub, scene.coverUrl, localCoverFile) {
        if (localCoverFile == null && scene.coverUrl.isNullOrBlank() && !triggeredRefresh) {
            triggeredRefresh = true
            if (isSexMex) {
                onRequestSexMexCoverRefresh?.invoke(scene)
            } else if (isPornhub) {
                onRequestPornhubCoverRefresh?.invoke(scene)
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = thumbnailHeight + 24.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    val actionHandler = landscapeLogoState.onRequestSceneCardActions
                    if (actionHandler != null) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        val targetStudioName = if (isParentCustomized && parentStudioName.isNotBlank()) {
                            parentStudioName
                        } else {
                            rawStudioName
                        }
                        val cardCoverStr = (effectiveCoverData as? String)
                            ?: localCoverFile?.absolutePath
                            ?: activeNetworkUrl.ifBlank { null }
                        actionHandler.invoke(
                            SceneCardQuickActionRequest(
                                scene = scene,
                                studioId = scene.studioId,
                                studioName = rawStudioName,
                                logoStudioName = targetStudioName,
                                logoUrl = effectiveLogoUrl,
                                coverUrl = cardCoverStr,
                                isJavStash = isJav,
                                cardAspectRatio = coverAspectRatio
                            )
                        )
                    }
                }
            )
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
            .testTag("history_item_row_${scene.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // LEFT: Clean borderless Scene Cover with exact aspect ratio & smooth shimmer reveal
        Box(
            modifier = Modifier
                .width(thumbnailWidth)
                .height(thumbnailHeight)
                .aspectRatio(coverAspectRatio)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.fieldContainer)
        ) {
            var isCoverLoaded by remember(stableCacheKey) { mutableStateOf(effectiveCoverData == null) }
            var isCoverError by remember(stableCacheKey) { mutableStateOf(false) }
            var wasMemoryCacheHit by remember(stableCacheKey) { mutableStateOf(false) }

            val coverImageAlpha = rememberSceneCoverRevealAlpha(
                isImageLoaded = isCoverLoaded,
                isImageError = isCoverError,
                wasMemoryCacheHit = wasMemoryCacheHit,
                label = "history_cover_alpha"
            )

            if (coverImageAlpha < 0.99f && effectiveCoverData != null && !isCoverError) {
                val shimmerBrush = ShimmerBrush(targetValue = 900f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = 1f - coverImageAlpha }
                        .background(colors.fieldContainer)
                        .background(shimmerBrush)
                )
            }

            if (effectiveCoverData != null && !isCoverError) {
                val imgRequest = remember(effectiveCoverData, stableCacheKey, context, isJav) {
                    ImageRequest.Builder(context)
                        .data(effectiveCoverData)
                        .size(if (isJav) 552 else 520, if (isJav) 372 else 292)
                        .crossfade(false)
                        .allowHardware(true)
                        .memoryCacheKey(stableCacheKey.ifBlank { null })
                        .diskCacheKey(stableCacheKey.ifBlank { null })
                        .build()
                }
                AsyncImage(
                    model = imgRequest,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    onSuccess = { state ->
                        if (state.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                            wasMemoryCacheHit = true
                        }
                        isCoverLoaded = true
                        isCoverError = false
                        if (effectiveCoverData is String && localCoverFile == null) {
                            val appCtx = context.applicationContext
                            val urlToCache = effectiveCoverData
                            com.example.GoonyApplication.appScope.launch {
                                if (isSexMex) {
                                    SexMexCoverCache.cacheCoverFromUrl(appCtx, scene.id, urlToCache)
                                } else if (isPornhub) {
                                    PornhubCoverCache.cacheCoverFromUrl(appCtx, scene.id, urlToCache)
                                }
                            }
                        }
                    },
                    onError = {
                        if (candidateIndex < candidateUrls.lastIndex) {
                            candidateIndex++
                            isCoverLoaded = false
                            isCoverError = false
                        } else if (localCoverFile != null && effectiveCoverData != localCoverFile) {
                            isCoverLoaded = false
                            isCoverError = false
                        } else {
                            if (!triggeredRefresh) {
                                triggeredRefresh = true
                                if (isSexMex) {
                                    onRequestSexMexCoverRefresh?.invoke(scene)
                                } else if (isPornhub) {
                                    onRequestPornhubCoverRefresh?.invoke(scene)
                                }
                            }
                            isCoverLoaded = true
                            isCoverError = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = coverImageAlpha }
                        .privacyImageBlur(isBetaTest)
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.MOVIE),
                        contentDescription = null,
                        tint = colors.textSecondary.copy(alpha = 0.55f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // Studio Logo on Landscape Card (reuses exact per-studio config)
            if (landscapeLogoState.isEnabledForScene(isJav) && logoConfig.enabled && rawStudioName.isNotBlank()) {
                val cardTransitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current
                LaunchedEffect(rawStudioName, studioId, immediateLogoUrl, isParentCustomized) {
                    val isDirectPlatformCard = rawStudioName.equals("PornHub", ignoreCase = true) ||
                        studioId.equals("pornhub", ignoreCase = true) ||
                        rawStudioName.equals("xHamster", ignoreCase = true) ||
                        studioId.equals("xhamster", ignoreCase = true)
                    if (!isDirectPlatformCard && immediateLogoUrl.isNullOrBlank()) {
                        com.example.ui.components.awaitScreenTransitionSettled(cardTransitionSettledState)
                        val lookupName = if (isParentCustomized && parentStudioName.isNotBlank()) {
                            parentStudioName
                        } else {
                            rawStudioName
                        }
                        fetchedStudioLogoUrl = StashDbApiService.resolveStudioLogoFromStashDb(
                            studioName = lookupName,
                            apiKey = if (isJav) landscapeLogoState.javstashApiKey else landscapeLogoState.stashDbApiKey,
                            isJavStash = isJav
                        )
                    }
                }

                val fallbackRes = if (effectiveLogoUrl.isNullOrBlank() && rawStudioName.equals("SexMex", ignoreCase = true)) {
                    R.drawable.ic_sexmex
                } else {
                    null
                }
                val logoAlpha by animateFloatAsState(
                    targetValue = if (isCoverLoaded) 1f else 0f,
                    animationSpec = AppMotion.DefaultFloatSpec,
                    label = "history_card_studio_logo_alpha"
                )

                LandscapeCardStudioLogoBadge(
                    studioLogoUrl = effectiveLogoUrl,
                    fallbackDrawableRes = fallbackRes,
                    studioName = rawStudioName,
                    config = logoConfig,
                    alphaMultiplier = logoAlpha,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        // MIDDLE: Responsive metadata stack (never clips at larger font scales)
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = thumbnailHeight),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
        ) {
            Text(
                text = displayTitle,
                color = colors.textPrimary,
                fontSize = if (isJav) 14.5.sp else 13.5.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = if (isJav) 18.5.sp else 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("history_item_title_${scene.id}")
            )

            if (primaryPerformer.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = primaryPerformer,
                        color = colors.textSecondary,
                        fontSize = if (isJav) 12.5.sp else 12.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .testTag("history_item_performer_${scene.id}")
                    )

                    if (remainingPerformersCount > 0) {
                        Text(
                            text = "+$remainingPerformersCount",
                            color = colors.textSecondary,
                            fontSize = 11.5.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }

            if (metadataText.isNotEmpty()) {
                Text(
                    text = metadataText,
                    color = colors.textSecondary.copy(alpha = 0.86f),
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("history_item_meta_${scene.id}")
                )
            }
        }

        // FAR RIGHT: Matte circular quick-remove button (48.dp minimum touch target)
        Box(
            modifier = Modifier
                .size(48.dp)
                .clickable(
                    role = Role.Button,
                    onClick = onRemoveClick
                )
                .testTag("history_remove_item_${scene.id}"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(colors.buttonContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.DELETE),
                    contentDescription = "Remove from Watch History",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
