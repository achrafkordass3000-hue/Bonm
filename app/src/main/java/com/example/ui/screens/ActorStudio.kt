package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.ActorStudioTab
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.ElasticTabHorizontalPager
import com.example.ui.components.GroupedCard
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsTokens
import com.example.ui.components.SlidingCapsuleTabBar
import com.example.ui.components.TopheadInlineSearchFocusEffect
import com.example.ui.components.TopheadInlineSearchRow
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.rememberSyncedTabPagerState
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.components.topheadInlineSearchTransitionSpec
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.AppIconStyle
import com.example.ui.theme.icons.LocalAppIconStyle
import com.example.ui.theme.icons.appIcon

/**
 * Unified Directory management screen combining Actors and Studios into a single
 * primary bottom-navigation tab styled strictly in the Settings design language
 * (flat matte surfaces, circular top bar controls, capsule search input, 24dp grouped
 * cards with hairline dividers, and a synchronized elastic Actor/Studio pill switcher).
 */
@Composable
fun ActorStudioScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current

    val currentIconStyle = LocalAppIconStyle.current
    val settingsSafeIconStyle = remember(currentIconStyle) {
        if (currentIconStyle == AppIconStyle.SOLID) AppIconStyle.OUTLINE else currentIconStyle
    }

    val currentScreen by viewModel.screenState.collectAsStateWithLifecycle()
    val isActorStudioActive = currentScreen is ScreenState.ActorStudio ||
        currentScreen is ScreenState.Actors ||
        currentScreen is ScreenState.Studios

    val viewModelActiveTab by viewModel.actorStudioActiveTab.collectAsStateWithLifecycle()

    // Actors state
    val actors by viewModel.allActors.collectAsStateWithLifecycle()
    val javFilteredActors by viewModel.javFilteredActorsForManagement.collectAsStateWithLifecycle()
    val actorSortOption by viewModel.actorManagementSort.collectAsStateWithLifecycle()
    val actorJavOnly by viewModel.actorManagementJavOnly.collectAsStateWithLifecycle()

    // Studios state
    val studios by viewModel.allStudios.collectAsStateWithLifecycle()
    val sortedStudios by viewModel.sortedStudiosForManagement.collectAsStateWithLifecycle()
    val studioLogoConfigs by viewModel.studioLogoConfigsMap.collectAsStateWithLifecycle()
    val studioSortOption by viewModel.studioManagementSort.collectAsStateWithLifecycle()

    val (pagerState, selectDirectoryTab) = rememberSyncedTabPagerState(
        selectedTab = viewModelActiveTab.ordinal,
        pageCount = ActorStudioTab.entries.size,
        isScreenActive = isActorStudioActive,
        onTabSelected = { pageIndex ->
            val tab = ActorStudioTab.entries.getOrElse(pageIndex) { ActorStudioTab.ACTORS }
            if (tab != viewModelActiveTab) {
                viewModel.setActorStudioActiveTab(tab)
            }
        }
    )

    val displayTabIndex = if (pagerState.isScrollInProgress) pagerState.targetPage else pagerState.currentPage
    val activePageTab = if (displayTabIndex == 0) ActorStudioTab.ACTORS else ActorStudioTab.STUDIOS

    // Independent per-page search queries with shared slide-down capsule search tray
    var actorsSearchQuery by rememberSaveable { mutableStateOf("") }
    var studiosSearchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }

    val activeSearchQuery = if (activePageTab == ActorStudioTab.ACTORS) actorsSearchQuery else studiosSearchQuery

    // Modal state
    var showActorsSortSheet by remember { mutableStateOf(false) }
    var showStudiosSortSheet by remember { mutableStateOf(false) }
    var showAddActorDialog by remember { mutableStateOf(false) }
    var showAddStudioDialog by remember { mutableStateOf(false) }

    // Gate BackHandler strictly to when ActorStudio is the active tab
    com.example.ui.components.SafeScreenBackHandler(
        enabled = isActorStudioActive && (isSearchExpanded || activeSearchQuery.isNotEmpty())
    ) {
        if (activeSearchQuery.isNotEmpty()) {
            if (activePageTab == ActorStudioTab.ACTORS) {
                actorsSearchQuery = ""
            } else {
                studiosSearchQuery = ""
            }
        } else {
            focusManager.clearFocus(force = true)
            isSearchExpanded = false
        }
    }

    val actorsScrollKey = "actor_management_list"
    val actorsListState = rememberRestorableLazyListState(
        scrollKey = actorsScrollKey,
        viewModel = viewModel,
        itemCount = javFilteredActors.size,
        isSearchActive = actorsSearchQuery.isNotBlank(),
        resetKey = "${actorSortOption.name}_$actorJavOnly"
    )

    val studiosScrollKey = "studio_management_list"
    val studiosListState = rememberRestorableLazyListState(
        scrollKey = studiosScrollKey,
        viewModel = viewModel,
        itemCount = sortedStudios.size,
        isSearchActive = studiosSearchQuery.isNotBlank(),
        resetKey = studioSortOption
    )

    LaunchedEffect(actorsListState.isScrollInProgress, studiosListState.isScrollInProgress) {
        if (actorsListState.isScrollInProgress || studiosListState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    // Handle bottom-bar Directory tab reselection: collapse search or scroll active page to top
    LaunchedEffect(Unit) {
        viewModel.scrollToTopEvents.collect { targetTab ->
            if (targetTab == "actor_studio") {
                val isActorsPage = pagerState.currentPage == 0
                val currentQuery = if (isActorsPage) actorsSearchQuery else studiosSearchQuery
                if (isSearchExpanded || currentQuery.isNotEmpty()) {
                    if (isActorsPage) actorsSearchQuery = "" else studiosSearchQuery = ""
                    focusManager.clearFocus(force = true)
                    isSearchExpanded = false
                } else if (isActorsPage) {
                    actorsListState.scrollToTopAndReset(actorsScrollKey, viewModel)
                } else {
                    studiosListState.scrollToTopAndReset(studiosScrollKey, viewModel)
                }
            }
        }
    }

    val filteredActors = remember(javFilteredActors, actorsSearchQuery) {
        if (actorsSearchQuery.isBlank()) javFilteredActors
        else {
            val q = actorsSearchQuery.trim().lowercase()
            javFilteredActors.filter { resolveDirectoryActorDisplayName(it).lowercase().contains(q) }
        }
    }

    val filteredStudios = remember(sortedStudios, studiosSearchQuery) {
        if (studiosSearchQuery.isBlank()) sortedStudios
        else {
            val q = studiosSearchQuery.trim().lowercase()
            sortedStudios.filter { it.name.lowercase().contains(q) }
        }
    }

    val hasActiveFilterOrSort = if (activePageTab == ActorStudioTab.ACTORS) {
        actorSortOption != ManagementSortOption.NAME_AZ || actorJavOnly
    } else {
        studioSortOption != ManagementSortOption.NAME_AZ
    }

    CompositionLocalProvider(LocalAppIconStyle provides settingsSafeIconStyle) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = settingsColors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(settingsColors.background)
                ) {
                    DirectorySettingsTopBar(
                        title = "Directory",
                        searchQuery = activeSearchQuery,
                        onSearchQueryChange = { newValue ->
                            if (activePageTab == ActorStudioTab.ACTORS) {
                                actorsSearchQuery = newValue
                            } else {
                                studiosSearchQuery = newValue
                            }
                        },
                        isSearchExpanded = isSearchExpanded,
                        onToggleSearch = {
                            if (isSearchExpanded) {
                                focusManager.clearFocus(force = true)
                                isSearchExpanded = false
                                if (activePageTab == ActorStudioTab.ACTORS) {
                                    actorsSearchQuery = ""
                                } else {
                                    studiosSearchQuery = ""
                                }
                            } else {
                                isSearchExpanded = true
                            }
                        },
                        searchPlaceholder = if (activePageTab == ActorStudioTab.ACTORS) {
                            "Search actors..."
                        } else {
                            "Search studios..."
                        },
                        searchInputTestTag = if (activePageTab == ActorStudioTab.ACTORS) {
                            "search_actors_input"
                        } else {
                            "search_studios_input"
                        },
                        searchButtonTestTag = if (activePageTab == ActorStudioTab.ACTORS) {
                            "search_actors_action_button"
                        } else {
                            "search_studios_action_button"
                        },
                        hasActiveFilterOrSort = hasActiveFilterOrSort,
                        onSortClick = {
                            focusManager.clearFocus()
                            if (activePageTab == ActorStudioTab.ACTORS) {
                                showActorsSortSheet = true
                            } else {
                                showStudiosSortSheet = true
                            }
                        },
                        sortButtonTestTag = if (activePageTab == ActorStudioTab.ACTORS) {
                            "sort_actors_button"
                        } else {
                            "sort_studios_button"
                        },
                        onAddClick = {
                            focusManager.clearFocus()
                            if (activePageTab == ActorStudioTab.ACTORS) {
                                showAddActorDialog = true
                            } else {
                                showAddStudioDialog = true
                            }
                        },
                        addButtonTestTag = if (activePageTab == ActorStudioTab.ACTORS) {
                            "add_actor_button"
                        } else {
                            "add_studio_button"
                        },
                        addContentDescription = if (activePageTab == ActorStudioTab.ACTORS) {
                            "Add Actor"
                        } else {
                            "Add Studio"
                        },
                        accent = accent,
                        colors = settingsColors
                    )

                    SlidingCapsuleTabBar(
                        tabs = remember {
                            listOf(
                                "Actors" to AppIconRole.ACTOR,
                                "Studios" to AppIconRole.STUDIO
                            )
                        },
                        selectedIndex = activePageTab.ordinal,
                        onSelectTab = selectDirectoryTab,
                        colors = settingsColors,
                        testTagPrefix = "actor_studio_tab",
                        pagerState = pagerState
                    )
                }
            }
        ) { padding ->
            ElasticTabHorizontalPager(
                state = pagerState,
                pageCount = ActorStudioTab.entries.size,
                modifier = Modifier
                    .fillMaxSize()
                    .background(settingsColors.background)
                    .padding(top = padding.calculateTopPadding())
                    .testTag("actor_studio_pager")
            ) { page ->
                when (page) {
                    0 -> ActorsManagementPageContent(
                        viewModel = viewModel,
                        actors = actors,
                        javFilteredActors = javFilteredActors,
                        filteredActors = filteredActors,
                        sortOption = actorSortOption,
                        javOnly = actorJavOnly,
                        searchQuery = actorsSearchQuery,
                        listState = actorsListState,
                        topPadding = 0.dp,
                        onClearSearch = {
                            actorsSearchQuery = ""
                            focusManager.clearFocus(force = true)
                            isSearchExpanded = false
                        },
                        onOpenAddDialog = { showAddActorDialog = true },
                        modifier = Modifier.fillMaxSize()
                    )
                    else -> StudiosManagementPageContent(
                        viewModel = viewModel,
                        studios = studios,
                        filteredStudios = filteredStudios,
                        studioLogoConfigs = studioLogoConfigs,
                        sortOption = studioSortOption,
                        searchQuery = studiosSearchQuery,
                        listState = studiosListState,
                        topPadding = 0.dp,
                        onClearSearch = {
                            studiosSearchQuery = ""
                            focusManager.clearFocus(force = true)
                            isSearchExpanded = false
                        },
                        onOpenAddDialog = { showAddStudioDialog = true },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        if (showActorsSortSheet) {
            ActorsSortBottomSheet(
                viewModel = viewModel,
                sortOption = actorSortOption,
                javOnly = actorJavOnly,
                onDismiss = { showActorsSortSheet = false }
            )
        }

        if (showStudiosSortSheet) {
            StudiosSortBottomSheet(
                viewModel = viewModel,
                sortOption = studioSortOption,
                onDismiss = { showStudiosSortSheet = false }
            )
        }

        if (showAddActorDialog) {
            AddActorDialog(
                viewModel = viewModel,
                actors = actors,
                onDismiss = { showAddActorDialog = false }
            )
        }

        if (showAddStudioDialog) {
            AddStudioDialog(
                viewModel = viewModel,
                studios = studios,
                onDismiss = { showAddStudioDialog = false }
            )
        }
    }
}

/**
 * Shared Settings-language top bar for Directory and standalone Actors/Studios routes:
 * flat surface, circular action pills (48dp hit target), accent sort badge dot,
 * and single-row Home-style inline borderless search input.
 */
@Composable
internal fun DirectorySettingsTopBar(
    title: String,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    isSearchExpanded: Boolean,
    onToggleSearch: () -> Unit,
    searchPlaceholder: String,
    searchInputTestTag: String,
    searchButtonTestTag: String,
    hasActiveFilterOrSort: Boolean,
    onSortClick: () -> Unit,
    sortButtonTestTag: String,
    onAddClick: () -> Unit,
    addButtonTestTag: String,
    addContentDescription: String,
    accent: Color,
    colors: SettingsColors = rememberSettingsColors(),
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val searchFocusRequester = remember { FocusRequester() }

    TopheadInlineSearchFocusEffect(
        isSearchActive = isSearchExpanded,
        focusRequester = searchFocusRequester
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .padding(top = statusBarTopPadding)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .height(SettingsTokens.TopBarHeight)
                .clipToBounds()
        ) {
            AnimatedContent(
                targetState = isSearchExpanded,
                transitionSpec = topheadInlineSearchTransitionSpec(),
                label = "directory_topbar_inline_search",
                modifier = Modifier.fillMaxSize()
            ) { searching ->
                if (searching) {
                    TopheadInlineSearchRow(
                        searchQuery = searchQuery,
                        onSearchQueryChange = onSearchQueryChange,
                        onCloseSearch = onToggleSearch,
                        placeholder = searchPlaceholder,
                        focusRequester = searchFocusRequester,
                        searchInputTestTag = searchInputTestTag,
                        closeSearchTestTag = searchButtonTestTag,
                        clearSearchTestTag = "${searchInputTestTag}_clear",
                        colors = colors
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                start = if (onBack != null) 10.dp else SettingsTokens.PageGutter,
                                end = 10.dp
                            )
                    ) {
                        if (onBack != null) {
                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.BACK),
                                contentDescription = "Back",
                                onClick = onBack,
                                colors = colors,
                                modifier = Modifier.testTag("back_button")
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }

                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                lineHeight = 24.sp
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            com.example.ui.components.HeaderActionIconButton(
                                onClick = onToggleSearch,
                                containerColor = colors.buttonContainer,
                                colors = colors,
                                modifier = Modifier.testTag(searchButtonTestTag)
                            ) { iconSize, _ ->
                                Icon(
                                    imageVector = appIcon(AppIconRole.SEARCH),
                                    contentDescription = "Search",
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(iconSize)
                                )
                            }

                            // Sort action with optional accent indicator dot
                            com.example.ui.components.HeaderActionIconButton(
                                onClick = onSortClick,
                                colors = colors,
                                modifier = Modifier.testTag(sortButtonTestTag),
                                overlay = if (hasActiveFilterOrSort) {
                                    { circles ->
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .offset(
                                                    x = if (circles) (-8).dp else (-10).dp,
                                                    y = if (circles) 8.dp else 10.dp
                                                )
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(accent)
                                        )
                                    }
                                } else null
                            ) { iconSize, _ ->
                                Icon(
                                    imageVector = appIcon(AppIconRole.SORT),
                                    contentDescription = "Sort",
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(iconSize)
                                )
                            }

                            // Add action
                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.ADD),
                                contentDescription = addContentDescription,
                                onClick = onAddClick,
                                colors = colors,
                                modifier = Modifier.testTag(addButtonTestTag)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Computes edge-aware corner rounding for virtualized LazyColumn items so the entire
 * list renders as a single continuous 24dp Settings GroupedCard with zero virtualization loss.
 */
internal fun directoryGroupedItemShape(index: Int, totalCount: Int): Shape {
    val r = SettingsTokens.CardRadius
    return when {
        totalCount <= 1 -> RoundedCornerShape(r)
        index == 0 -> RoundedCornerShape(topStart = r, topEnd = r)
        index == totalCount - 1 -> RoundedCornerShape(bottomStart = r, bottomEnd = r)
        else -> RectangleShape
    }
}

/**
 * Unified Settings-language empty / zero-results card for Directory lists.
 */
@Composable
internal fun DirectoryEmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    usePrimaryCta: Boolean = true,
    actionTestTag: String? = null,
    colors: SettingsColors = rememberSettingsColors(),
    modifier: Modifier = Modifier
) {
    val accent = LocalAccentColor.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = SettingsTokens.PageGutter, vertical = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        GroupedCard(
            colors = colors,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(58.dp)
                        .clip(CircleShape)
                        .background(colors.buttonContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = subtitle,
                    color = colors.textSecondary,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )

                if (!actionLabel.isNullOrBlank() && onActionClick != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .height(46.dp)
                            .clip(CircleShape)
                            .background(if (usePrimaryCta) colors.primaryButtonBg else colors.buttonContainer)
                            .clickable(role = Role.Button, onClick = onActionClick)
                            .padding(horizontal = 24.dp)
                            .then(if (actionTestTag != null) Modifier.testTag(actionTestTag) else Modifier)
                    ) {
                        Text(
                            text = actionLabel,
                            color = if (usePrimaryCta) colors.primaryButtonText else accent,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
