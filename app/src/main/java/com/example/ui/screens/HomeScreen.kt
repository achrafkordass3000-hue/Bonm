package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.StudioEntity
import com.example.data.local.entity.parseCustomCatalogNames
import com.example.data.local.entity.resolveCatalogDisplayName
import com.example.network.CustomPornhubCatalogue
import com.example.network.CustomXhamsterCatalogue
import com.example.network.PornhubScraper
import com.example.network.SexMexScraper
import com.example.network.StashDbApiService
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.network.StashSceneSortMode
import com.example.network.XhamsterCatalogScraper
import com.example.ui.CatalogFeedType
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.AppTophead
import com.example.ui.components.HeaderActionIconButton
import com.example.ui.components.NavIconType
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.TopheadSearchActionButton
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.util.HomeSkeletonBlueprint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val DefaultCompactCardWidth = 224.dp
private val SANITIZE_KEY_REGEX = Regex("[^a-z0-9._-]+")

private fun sanitizeHomeKeySegment(raw: String): String {
    val cleaned = raw.trim().lowercase().replace(SANITIZE_KEY_REGEX, "_").trim('_')
    return cleaned.ifEmpty { raw.hashCode().toString() }
}

@Immutable
private data class HomeCatalogRowUiModel(
    val catalogId: String,
    val title: String,
    val subtitle: String,
    val separator: String = " - ",
    val sectionTag: String,
    val rowScrollKey: String,
    val isJavStash: Boolean,
    val scenes: List<StashScene>,
    val isLoading: Boolean,
    val isLoadingMore: Boolean,
    val canLoadMore: Boolean,
    val errorMessage: String?,
    val onRefresh: () -> Unit,
    val onLoadMore: () -> Unit,
    val onHeaderClick: () -> Unit,
    val onActorClick: (StashScene, StashPerformer?) -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: MainViewModel,
    screen: ScreenState? = null,
    modifier: Modifier = Modifier
) {
    val currentScreenState by viewModel.screenState.collectAsStateWithLifecycle()
    val currentScreen = screen ?: currentScreenState

    val focusManager = LocalFocusManager.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val navBottomInset = LocalNavBarBottomInset.current

    val isSearchMode by remember(viewModel) {
        viewModel.searchQuery
            .map { it.trim().isNotEmpty() }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = viewModel.searchQuery.value.trim().isNotEmpty()
    )

    val stashScenes by viewModel.homeStashTrendingScenes.collectAsStateWithLifecycle()
    val isStashLoading by viewModel.isHomeStashLoading.collectAsStateWithLifecycle()
    val isStashLoadingMore by viewModel.isHomeStashLoadingMore.collectAsStateWithLifecycle()
    val stashCanLoadMore by viewModel.homeStashCanLoadMore.collectAsStateWithLifecycle()
    val stashError by viewModel.homeStashError.collectAsStateWithLifecycle()

    val javStashScenes by viewModel.homeJavStashTrendingScenes.collectAsStateWithLifecycle()
    val isJavStashLoading by viewModel.isHomeJavStashLoading.collectAsStateWithLifecycle()
    val isJavStashLoadingMore by viewModel.isHomeJavStashLoadingMore.collectAsStateWithLifecycle()
    val javStashCanLoadMore by viewModel.homeJavStashCanLoadMore.collectAsStateWithLifecycle()
    val javStashError by viewModel.homeJavStashError.collectAsStateWithLifecycle()

    val sexMexScenes by viewModel.homeSexMexLatestScenes.collectAsStateWithLifecycle()
    val isSexMexLoading by viewModel.isHomeSexMexLoading.collectAsStateWithLifecycle()
    val isSexMexLoadingMore by viewModel.isHomeSexMexLoadingMore.collectAsStateWithLifecycle()
    val sexMexCanLoadMore by viewModel.homeSexMexCanLoadMore.collectAsStateWithLifecycle()
    val sexMexError by viewModel.homeSexMexError.collectAsStateWithLifecycle()

    val savedActorCatalogs by viewModel.savedActorCatalogs.collectAsStateWithLifecycle()
    val savedStudioCatalogs by viewModel.savedStudioCatalogs.collectAsStateWithLifecycle()
    val savedCatalogErrors by viewModel.savedCatalogErrors.collectAsStateWithLifecycle()
    val customPornhubCatalogues by viewModel.customPornhubCatalogues.collectAsStateWithLifecycle()
    val customPornhubCatalogScenes by viewModel.customPornhubCatalogScenes.collectAsStateWithLifecycle()
    val customPornhubCatalogErrors by viewModel.customPornhubCatalogErrors.collectAsStateWithLifecycle()
    val customXhamsterCatalogues by viewModel.customXhamsterCatalogues.collectAsStateWithLifecycle()
    val customXhamsterCatalogScenes by viewModel.customXhamsterCatalogScenes.collectAsStateWithLifecycle()
    val customXhamsterCatalogErrors by viewModel.customXhamsterCatalogErrors.collectAsStateWithLifecycle()
    val loadingCatalogIds by viewModel.loadingCatalogIds.collectAsStateWithLifecycle()
    val allActors by viewModel.allActors.collectAsStateWithLifecycle()
    val allStudios by viewModel.allStudios.collectAsStateWithLifecycle()

    val currentSettings by viewModel.settings.collectAsStateWithLifecycle()
    val homeSkeletonBlueprint by viewModel.homeSkeletonBlueprint.collectAsStateWithLifecycle()
    val isHomeCatalogMetadataHydrated by viewModel.isHomeCatalogMetadataHydrated.collectAsStateWithLifecycle()
    val hasStartedInitialSavedCatalogsSync by viewModel.hasStartedInitialSavedCatalogsSync.collectAsStateWithLifecycle()

    val actorsByName = remember(allActors) { allActors.associateBy { it.name } }
    val studiosByName = remember(allStudios) { allStudios.associateBy { it.name } }
    val customPornhubById = remember(customPornhubCatalogues) {
        customPornhubCatalogues.associateBy { it.id }
    }
    val customXhamsterById = remember(customXhamsterCatalogues) {
        customXhamsterCatalogues.associateBy { it.id }
    }
    val blueprintById = remember(homeSkeletonBlueprint) {
        homeSkeletonBlueprint.associateBy { it.catalogId }
    }
    val customCatalogNames = remember(currentSettings.customCatalogNamesJson) {
        parseCustomCatalogNames(currentSettings.customCatalogNamesJson)
    }
    val hideHomeSortLabels = currentSettings.hideHomeCatalogSortLabels

    val activeCatalogIds = remember(
        currentSettings.catalogOrder,
        currentSettings.disabledCatalogIds,
        allActors,
        allStudios,
        customPornhubCatalogues,
        customXhamsterCatalogues,
        savedActorCatalogs,
        savedStudioCatalogs,
        savedCatalogErrors,
        loadingCatalogIds,
        blueprintById,
        hasStartedInitialSavedCatalogsSync
    ) {
        val disabledSet = currentSettings.disabledCatalogIds.toSet()
        val baseList = mutableListOf<String>()
        if (!disabledSet.contains("STASHDB_TRENDING")) {
            baseList.add("STASHDB_TRENDING")
        }
        if (!disabledSet.contains("JAVSTASH_TRENDING")) {
            baseList.add("JAVSTASH_TRENDING")
        }
        if (!disabledSet.contains("SEXMEX_LATEST")) {
            baseList.add("SEXMEX_LATEST")
        }
        for (phCat in customPornhubCatalogues) {
            if (!disabledSet.contains(phCat.id)) {
                baseList.add(phCat.id)
            }
        }
        for (xhCat in customXhamsterCatalogues) {
            if (!disabledSet.contains(xhCat.id)) {
                baseList.add(xhCat.id)
            }
        }
        for (actor in allActors) {
            val id = "ACTOR:${actor.name}"
            val anchoredFromBlueprint = !hasStartedInitialSavedCatalogsSync && blueprintById.containsKey(id)
            if (!disabledSet.contains(id) &&
                (savedActorCatalogs[actor.name].orEmpty().isNotEmpty() ||
                    loadingCatalogIds.contains(actor.name) ||
                    savedCatalogErrors.containsKey(id) ||
                    anchoredFromBlueprint)
            ) {
                baseList.add(id)
            }
        }
        for (studio in allStudios) {
            val id = "STUDIO:${studio.name}"
            val anchoredFromBlueprint = !hasStartedInitialSavedCatalogsSync && blueprintById.containsKey(id)
            if (!disabledSet.contains(id) &&
                (savedStudioCatalogs[studio.name].orEmpty().isNotEmpty() ||
                    loadingCatalogIds.contains(studio.name) ||
                    savedCatalogErrors.containsKey(id) ||
                    anchoredFromBlueprint)
            ) {
                baseList.add(id)
            }
        }

        if (currentSettings.catalogOrder.isEmpty()) {
            baseList
        } else {
            val baseIndexMap = HashMap<String, Int>(baseList.size * 2)
            baseList.forEachIndexed { index, id -> baseIndexMap[id] = index }
            val orderMap = currentSettings.catalogOrder.mapIndexed { index, id -> id to index }.toMap()
            baseList.sortedWith(
                compareBy(
                    { orderMap[it] ?: (1000 + (baseIndexMap[it] ?: 0)) },
                    { baseIndexMap[it] ?: 0 }
                )
            )
        }
    }

    // Keep the persisted cold-start skeleton blueprint synced with active catalogs, labels & JAV ratios
    LaunchedEffect(
        isHomeCatalogMetadataHydrated,
        activeCatalogIds,
        actorsByName,
        studiosByName,
        customPornhubById,
        customXhamsterById,
        savedActorCatalogs,
        savedStudioCatalogs,
        customCatalogNames,
        hideHomeSortLabels
    ) {
        if (!isHomeCatalogMetadataHydrated || activeCatalogIds.isEmpty()) return@LaunchedEffect
        val computedSlots = activeCatalogIds.mapNotNull { catalogId ->
            when {
                catalogId == "STASHDB_TRENDING" -> {
                    val base = resolveCatalogDisplayName(catalogId, "StashDB", customCatalogNames)
                    val header = if (hideHomeSortLabels) base else "$base - Trending"
                    HomeSkeletonBlueprint.createSlot(catalogId, header, isJavRatio = false)
                }
                catalogId == "JAVSTASH_TRENDING" -> {
                    val base = resolveCatalogDisplayName(catalogId, "JAVStash", customCatalogNames)
                    val header = if (hideHomeSortLabels) base else "$base - Trending"
                    HomeSkeletonBlueprint.createSlot(catalogId, header, isJavRatio = true)
                }
                catalogId == "SEXMEX_LATEST" -> {
                    val base = resolveCatalogDisplayName(catalogId, "SexMex", customCatalogNames)
                    val header = if (hideHomeSortLabels) base else "$base - Latest"
                    HomeSkeletonBlueprint.createSlot(catalogId, header, isJavRatio = false)
                }
                catalogId.startsWith("ACTOR:") -> {
                    val actorName = catalogId.removePrefix("ACTOR:")
                    val actor = actorsByName[actorName] ?: return@mapNotNull null
                    val isSexMexActor = SexMexScraper.isSexMexActorId(actor.stashDbId)
                    val displayName = if (isSexMexActor) {
                        SexMexScraper.stripSexMexCatalogSuffix(actor.name)
                    } else {
                        actor.name
                    }
                    val base = resolveCatalogDisplayName(catalogId, displayName, customCatalogNames)
                    val sortLabel = if (isSexMexActor) "SexMex" else viewModel.getActorSortModeForHome(actor).toHeaderSortLabel()
                    val header = if (hideHomeSortLabels) base else "$base - $sortLabel"
                    val isJav = HomeSkeletonBlueprint.resolveIsJavRatio(
                        catalogId = catalogId,
                        loadedFirstSceneIsJav = savedActorCatalogs[actor.name]?.firstOrNull()?.isJavStash,
                        entityIsJavStash = actor.isJavStash,
                        actorStashDbId = actor.stashDbId,
                        previousBlueprintIsJav = blueprintById[catalogId]?.isJavRatio
                    )
                    HomeSkeletonBlueprint.createSlot(catalogId, header, isJavRatio = isJav)
                }
                catalogId.startsWith("STUDIO:") -> {
                    val studioName = catalogId.removePrefix("STUDIO:")
                    val studio = studiosByName[studioName] ?: return@mapNotNull null
                    val base = resolveCatalogDisplayName(catalogId, studio.name, customCatalogNames)
                    val sortLabel = viewModel.getStudioSortModeForHome(studio).toHeaderSortLabel()
                    val header = if (hideHomeSortLabels) base else "$base - $sortLabel"
                    val isJav = HomeSkeletonBlueprint.resolveIsJavRatio(
                        catalogId = catalogId,
                        loadedFirstSceneIsJav = savedStudioCatalogs[studio.name]?.firstOrNull()?.isJavStash,
                        entityIsJavStash = studio.isJavStash,
                        previousBlueprintIsJav = blueprintById[catalogId]?.isJavRatio
                    )
                    HomeSkeletonBlueprint.createSlot(catalogId, header, isJavRatio = isJav)
                }
                catalogId.startsWith(PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX) -> {
                    val phCat = customPornhubById[catalogId] ?: return@mapNotNull null
                    val base = resolveCatalogDisplayName(catalogId, phCat.modelName, customCatalogNames)
                    val header = if (hideHomeSortLabels) base else "$base • Latest"
                    HomeSkeletonBlueprint.createSlot(catalogId, header, isJavRatio = false)
                }
                catalogId.startsWith(XhamsterCatalogScraper.CUSTOM_CATALOGUE_ID_PREFIX) -> {
                    val xhCat = customXhamsterById[catalogId] ?: return@mapNotNull null
                    val base = resolveCatalogDisplayName(catalogId, xhCat.modelName, customCatalogNames)
                    val header = if (hideHomeSortLabels) base else "$base • Latest"
                    HomeSkeletonBlueprint.createSlot(catalogId, header, isJavRatio = false)
                }
                else -> null
            }
        }
        if (computedSlots.isNotEmpty()) {
            viewModel.updateHomeSkeletonBlueprint(computedSlots)
        }
    }

    val isStashCatalogEnabled = !currentSettings.disabledCatalogIds.contains("STASHDB_TRENDING")
    val isJavCatalogEnabled = !currentSettings.disabledCatalogIds.contains("JAVSTASH_TRENDING")

    val isHomeScreenActive = currentScreen is ScreenState.Home
    HomeSearchDriver(
        viewModel = viewModel,
        isHomeScreenActive = isHomeScreenActive
    )

    val verticalScrollKey = "home_main_vertical"
    val verticalListState = rememberRestorableLazyListState(
        scrollKey = verticalScrollKey,
        viewModel = viewModel,
        itemCount = activeCatalogIds.size,
        isLoading = activeCatalogIds.isEmpty(),
        isSearchActive = false
    )

    LaunchedEffect(verticalListState.isScrollInProgress) {
        if (verticalListState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.scrollToTopEvents.collect { targetTab ->
            if (targetTab == "home") {
                verticalListState.scrollToTopAndReset(verticalScrollKey, viewModel)
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            HomeTopBar(viewModel = viewModel)
        }
    ) { paddingValues ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {
            val adaptiveCardWidth = if (maxWidth >= 600.dp) {
                ((maxWidth - 60.dp) / 2.6f).coerceIn(DefaultCompactCardWidth, 280.dp)
            } else {
                DefaultCompactCardWidth
            }

            // Drive draw-phase shimmer ONLY while visible Home skeletons are actually animating
            val isAnyHomeSkeletonVisible = !isSearchMode && (
                !isHomeCatalogMetadataHydrated ||
                    (isStashLoading && stashScenes.isEmpty()) ||
                    (isJavStashLoading && javStashScenes.isEmpty()) ||
                    (isSexMexLoading && sexMexScenes.isEmpty()) ||
                    loadingCatalogIds.isNotEmpty() ||
                    isStashLoadingMore ||
                    isJavStashLoadingMore ||
                    isSexMexLoadingMore
                )
            val wavePhaseState = rememberHomeSkeletonWavePhase(active = isAnyHomeSkeletonVisible)
            val phaseProvider: () -> Float = remember(wavePhaseState) {
                { wavePhaseState.value }
            }

            val homeRemoveScope = rememberCoroutineScope()
            val removingCatalogIds = remember { mutableStateMapOf<String, Boolean>() }
            val requestAnimatedRemoveCatalog: (String) -> Unit = remember(viewModel, homeRemoveScope) {
                { targetCatalogId ->
                    if (targetCatalogId.isNotBlank() && removingCatalogIds[targetCatalogId] != true) {
                        removingCatalogIds[targetCatalogId] = true
                        homeRemoveScope.launch {
                            delay(400L)
                            viewModel.deleteManagedCatalogue(targetCatalogId)
                            delay(180L)
                            removingCatalogIds.remove(targetCatalogId)
                        }
                    }
                }
            }

            // Primary Home Catalog Feed kept warm underneath search overlay for instant toggle without re-inflation
            LazyColumn(
                state = verticalListState,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("home_catalog_list"),
                contentPadding = PaddingValues(top = 12.dp, bottom = navBottomInset),
                verticalArrangement = Arrangement.spacedBy(if (isHomeCatalogMetadataHydrated) 0.dp else 24.dp)
            ) {
                if (!isHomeCatalogMetadataHydrated) {
                    itemsIndexed(
                        items = homeSkeletonBlueprint,
                        key = { _, slot -> slot.catalogId },
                        contentType = { _, _ -> "home_skeleton_row" }
                    ) { rowIndex, slot ->
                        HomeColdStartCatalogRowSkeleton(
                            slot = slot,
                            rowIndex = rowIndex,
                            phaseProvider = phaseProvider,
                            cardWidth = adaptiveCardWidth
                        )
                    }
                } else {
                    itemsIndexed(
                        items = activeCatalogIds,
                        key = { _, id -> id },
                        contentType = { _, _ -> "home_catalog_carousel_row" }
                    ) { rowIndex, catalogId ->
                        val blueprintIsJav = blueprintById[catalogId]?.isJavRatio
                        val rowModel = buildHomeCatalogRowModel(
                            catalogId = catalogId,
                            blueprintIsJav = blueprintIsJav,
                            customCatalogNames = customCatalogNames,
                            hideHomeSortLabels = hideHomeSortLabels,
                            stashScenes = stashScenes,
                            isStashLoading = isStashLoading,
                            isStashLoadingMore = isStashLoadingMore,
                            stashCanLoadMore = stashCanLoadMore,
                            stashError = stashError,
                            javStashScenes = javStashScenes,
                            isJavStashLoading = isJavStashLoading,
                            isJavStashLoadingMore = isJavStashLoadingMore,
                            javStashCanLoadMore = javStashCanLoadMore,
                            javStashError = javStashError,
                            sexMexScenes = sexMexScenes,
                            isSexMexLoading = isSexMexLoading,
                            isSexMexLoadingMore = isSexMexLoadingMore,
                            sexMexCanLoadMore = sexMexCanLoadMore,
                            sexMexError = sexMexError,
                            actorsByName = actorsByName,
                            studiosByName = studiosByName,
                            customPornhubById = customPornhubById,
                            customXhamsterById = customXhamsterById,
                            savedActorCatalogs = savedActorCatalogs,
                            savedStudioCatalogs = savedStudioCatalogs,
                            savedCatalogErrors = savedCatalogErrors,
                            customPornhubCatalogScenes = customPornhubCatalogScenes,
                            customPornhubCatalogErrors = customPornhubCatalogErrors,
                            customXhamsterCatalogScenes = customXhamsterCatalogScenes,
                            customXhamsterCatalogErrors = customXhamsterCatalogErrors,
                            loadingCatalogIds = loadingCatalogIds,
                            hasStartedInitialSavedCatalogsSync = hasStartedInitialSavedCatalogsSync,
                            viewModel = viewModel
                        )

                        if (rowModel != null) {
                            val isRemovingCatalog = removingCatalogIds[catalogId] == true
                            val hasActiveAfter = (rowIndex + 1 until activeCatalogIds.size).any { idx ->
                                removingCatalogIds[activeCatalogIds[idx]] != true
                            }
                            AnimatedVisibility(
                                visible = !isRemovingCatalog,
                                enter = EnterTransition.None,
                                exit = shrinkVertically(
                                    animationSpec = AppMotion.DefaultIntSizeSpec,
                                    shrinkTowards = Alignment.Top
                                ) + AppMotion.defaultScaleFadeOut(0.97f),
                                label = "home_catalog_remove_collapse_$catalogId"
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = if (hasActiveAfter) 24.dp else 0.dp)
                                ) {
                                    HomeCatalogCarouselSection(
                                        model = rowModel,
                                        rowIndex = rowIndex,
                                        cardWidth = adaptiveCardWidth,
                                        phaseProvider = phaseProvider,
                                        viewModel = viewModel,
                                        onRequestRemoveCatalogue = requestAnimatedRemoveCatalog
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Home Search Results Overlay isolated from root Home feed recompositions
            AnimatedVisibility(
                visible = isSearchMode,
                enter = AppMotion.DefaultFadeIn,
                exit = AppMotion.DefaultFadeOut
            ) {
                HomeSearchOverlayHost(
                    viewModel = viewModel,
                    isSearchMode = isSearchMode,
                    isStashCatalogEnabled = isStashCatalogEnabled,
                    isJavCatalogEnabled = isJavCatalogEnabled,
                    focusManager = focusManager
                )
            }
        }
    }
}

@Composable
private fun HomeSearchDriver(
    viewModel: MainViewModel,
    isHomeScreenActive: Boolean
) {
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isSearchExpanded by viewModel.isHomeSearchExpanded.collectAsStateWithLifecycle()

    LaunchedEffect(searchQuery) {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            viewModel.clearHomeSearchResults()
        } else {
            viewModel.setHomeSearchExpanded(true)
            val isJavCode = StashDbApiService.detectJavSearchCode(trimmed) != null
            delay(if (isJavCode) 60L else if (trimmed.length == 1) 300L else 200L)
            viewModel.searchHomeStashDb(trimmed)
        }
    }

    SafeScreenBackHandler(
        enabled = isHomeScreenActive && (isSearchExpanded || searchQuery.isNotEmpty())
    ) {
        if (searchQuery.isNotEmpty()) {
            viewModel.searchQuery.value = ""
            viewModel.clearHomeSearchResults()
        } else {
            viewModel.setHomeSearchExpanded(false)
        }
    }
}

@Composable
private fun HomeTopBar(viewModel: MainViewModel) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val isSearchExpanded by viewModel.isHomeSearchExpanded.collectAsStateWithLifecycle()
    val activeDownloadsCount by viewModel.activeDownloadsCount.collectAsStateWithLifecycle()
    val unreadNotificationsCount by viewModel.unreadNotificationsCount.collectAsStateWithLifecycle()

    AppTophead(
        title = "Home",
        searchQuery = searchQuery,
        onSearchQueryChange = { viewModel.searchQuery.value = it },
        isSearchExpanded = isSearchExpanded,
        onSearchExpandedChange = { viewModel.setHomeSearchExpanded(it) },
        searchPlaceholder = "Search for performer or scene...",
        searchTestTag = "search_scenes_input",
        onSearchSubmit = {
            val q = searchQuery.trim()
            if (q.isNotEmpty()) {
                viewModel.searchHomeStashDb(q)
            }
        },
        enableBackHandler = false,
        navIconType = NavIconType.NONE,
        actions = {
            HeaderActionIconButton(
                onClick = { viewModel.navigateTo(ScreenState.Notifications) },
                openIconSize = 22.dp,
                modifier = Modifier.testTag("home_notifications_button"),
                overlay = if (unreadNotificationsCount > 0) {
                    { showCircles ->
                        val badgeText = if (unreadNotificationsCount > 99) "99+" else unreadNotificationsCount.toString()
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(
                                    x = if (showCircles) (-3).dp else (-7).dp,
                                    y = if (showCircles) 4.dp else 7.dp
                                )
                                .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFEF4444))
                                .border(1.5.dp, palette.surface, RoundedCornerShape(50))
                                .padding(horizontal = if (unreadNotificationsCount > 9) 3.5.dp else 2.dp)
                                .testTag("home_notifications_badge"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = badgeText,
                                color = Color.White,
                                fontSize = if (unreadNotificationsCount > 9) 8.5.sp else 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                lineHeight = 10.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                modifier = Modifier.testTag("home_notifications_badge_count")
                            )
                        }
                    }
                } else null
            ) { iconSize, _ ->
                Icon(
                    imageVector = appIcon(AppIconRole.NOTIFICATION),
                    contentDescription = "Notifications",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(iconSize)
                )
            }

            HeaderActionIconButton(
                onClick = { viewModel.navigateTo(ScreenState.Downloads) },
                openIconSize = 22.dp,
                modifier = Modifier.testTag("home_downloads_button"),
                overlay = if (activeDownloadsCount > 0) {
                    { showCircles ->
                        val dlBadgeText = if (activeDownloadsCount > 99) "99+" else activeDownloadsCount.toString()
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(
                                    x = if (showCircles) (-3).dp else (-7).dp,
                                    y = if (showCircles) 4.dp else 7.dp
                                )
                                .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                .clip(RoundedCornerShape(50))
                                .background(accent)
                                .border(1.5.dp, palette.surface, RoundedCornerShape(50))
                                .padding(horizontal = if (activeDownloadsCount > 9) 3.5.dp else 2.dp)
                                .testTag("home_downloads_badge"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = dlBadgeText,
                                color = Color.White,
                                fontSize = if (activeDownloadsCount > 9) 8.5.sp else 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                lineHeight = 10.sp,
                                textAlign = TextAlign.Center,
                                maxLines = 1
                            )
                        }
                    }
                } else null
            ) { iconSize, _ ->
                Icon(
                    imageVector = appIcon(
                        AppIconRole.DOWNLOAD,
                        isActive = activeDownloadsCount > 0
                    ),
                    contentDescription = "Downloads",
                    tint = if (activeDownloadsCount > 0) accent else palette.textPrimary,
                    modifier = Modifier.size(iconSize)
                )
            }

            HeaderActionIconButton(
                onClick = { viewModel.navigateTo(ScreenState.History) },
                openIconSize = 23.dp,
                modifier = Modifier.testTag("home_history_button")
            ) { iconSize, _ ->
                Icon(
                    imageVector = appIcon(AppIconRole.HISTORY),
                    contentDescription = "Watch History",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(iconSize)
                )
            }

            HeaderActionIconButton(
                onClick = { viewModel.navigateTo(ScreenState.Saved) },
                openIconSize = 21.5.dp,
                modifier = Modifier.testTag("home_saved_scenes_button")
            ) { iconSize, _ ->
                Icon(
                    imageVector = appIcon(AppIconRole.BOOKMARK),
                    contentDescription = "Saved Scenes",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(iconSize)
                )
            }

            TopheadSearchActionButton(
                isExpanded = isSearchExpanded,
                onToggle = {
                    if (isSearchExpanded) {
                        viewModel.collapseAndClearHomeSearch()
                    } else {
                        viewModel.setHomeSearchExpanded(true)
                    }
                },
                contentDescription = "Search",
                iconSize = 21.5.dp,
                testTag = "search_action_button"
            )
        }
    )
}

@Composable
private fun HomeSearchOverlayHost(
    viewModel: MainViewModel,
    isSearchMode: Boolean,
    isStashCatalogEnabled: Boolean,
    isJavCatalogEnabled: Boolean,
    focusManager: FocusManager
) {
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    HomeSearchOverlay(
        viewModel = viewModel,
        searchQuery = searchQuery,
        isSearchMode = isSearchMode,
        isStashCatalogEnabled = isStashCatalogEnabled,
        isJavCatalogEnabled = isJavCatalogEnabled,
        focusManager = focusManager
    )
}

private fun StashSceneSortMode.toHeaderSortLabel(): String = when (this) {
    StashSceneSortMode.RELEASE_DATE_ASC -> "Oldest"
    StashSceneSortMode.TRENDING -> "Trending"
    StashSceneSortMode.POPULARITY -> "Popular"
    StashSceneSortMode.TITLE -> "Title"
    StashSceneSortMode.DURATION -> "Duration"
    else -> "Latest"
}

private fun buildHomeCatalogRowModel(
    catalogId: String,
    blueprintIsJav: Boolean?,
    customCatalogNames: Map<String, String>,
    hideHomeSortLabels: Boolean,
    stashScenes: List<StashScene>,
    isStashLoading: Boolean,
    isStashLoadingMore: Boolean,
    stashCanLoadMore: Boolean,
    stashError: String?,
    javStashScenes: List<StashScene>,
    isJavStashLoading: Boolean,
    isJavStashLoadingMore: Boolean,
    javStashCanLoadMore: Boolean,
    javStashError: String?,
    sexMexScenes: List<StashScene>,
    isSexMexLoading: Boolean,
    isSexMexLoadingMore: Boolean,
    sexMexCanLoadMore: Boolean,
    sexMexError: String?,
    actorsByName: Map<String, ActorEntity>,
    studiosByName: Map<String, StudioEntity>,
    customPornhubById: Map<String, CustomPornhubCatalogue>,
    customXhamsterById: Map<String, CustomXhamsterCatalogue>,
    savedActorCatalogs: Map<String, List<StashScene>>,
    savedStudioCatalogs: Map<String, List<StashScene>>,
    savedCatalogErrors: Map<String, String>,
    customPornhubCatalogScenes: Map<String, List<StashScene>>,
    customPornhubCatalogErrors: Map<String, String?>,
    customXhamsterCatalogScenes: Map<String, List<StashScene>>,
    customXhamsterCatalogErrors: Map<String, String?>,
    loadingCatalogIds: Set<String>,
    hasStartedInitialSavedCatalogsSync: Boolean,
    viewModel: MainViewModel
): HomeCatalogRowUiModel? = when {
    catalogId == "STASHDB_TRENDING" -> HomeCatalogRowUiModel(
        catalogId = catalogId,
        title = resolveCatalogDisplayName(catalogId, "StashDB", customCatalogNames),
        subtitle = if (hideHomeSortLabels) "" else "Trending",
        sectionTag = "home_section_stashdb",
        rowScrollKey = "home_row_home_section_stashdb",
        isJavStash = false,
        scenes = stashScenes,
        isLoading = isStashLoading,
        isLoadingMore = isStashLoadingMore,
        canLoadMore = stashCanLoadMore,
        errorMessage = stashError,
        onRefresh = { viewModel.refreshHomeStashSection(force = true) },
        onLoadMore = { viewModel.loadMoreHomeStashTrending() },
        onHeaderClick = { viewModel.navigateTo(ScreenState.CatalogFeed(CatalogFeedType.STASHDB)) },
        onActorClick = { scene, perf -> viewModel.openHomeCatalogActor(scene, perf) }
    )

    catalogId == "JAVSTASH_TRENDING" -> HomeCatalogRowUiModel(
        catalogId = catalogId,
        title = resolveCatalogDisplayName(catalogId, "JAVStash", customCatalogNames),
        subtitle = if (hideHomeSortLabels) "" else "Trending",
        sectionTag = "home_section_javstash",
        rowScrollKey = "home_row_home_section_javstash",
        isJavStash = true,
        scenes = javStashScenes,
        isLoading = isJavStashLoading,
        isLoadingMore = isJavStashLoadingMore,
        canLoadMore = javStashCanLoadMore,
        errorMessage = javStashError,
        onRefresh = { viewModel.refreshHomeJavStashSection(force = true) },
        onLoadMore = { viewModel.loadMoreHomeJavStashTrending() },
        onHeaderClick = { viewModel.navigateTo(ScreenState.CatalogFeed(CatalogFeedType.JAVSTASH)) },
        onActorClick = { scene, perf -> viewModel.openHomeCatalogActor(scene, perf) }
    )

    catalogId == "SEXMEX_LATEST" -> HomeCatalogRowUiModel(
        catalogId = catalogId,
        title = resolveCatalogDisplayName(catalogId, "SexMex", customCatalogNames),
        subtitle = if (hideHomeSortLabels) "" else "Latest",
        sectionTag = "home_section_sexmex",
        rowScrollKey = "home_row_home_section_sexmex",
        isJavStash = false,
        scenes = sexMexScenes,
        isLoading = isSexMexLoading,
        isLoadingMore = isSexMexLoadingMore,
        canLoadMore = sexMexCanLoadMore,
        errorMessage = sexMexError,
        onRefresh = { viewModel.refreshHomeSexMexSection(force = true) },
        onLoadMore = { viewModel.loadMoreHomeSexMexLatest() },
        onHeaderClick = { viewModel.navigateTo(ScreenState.CatalogFeed(CatalogFeedType.SEXMEX)) },
        onActorClick = { scene, perf -> viewModel.openHomeCatalogActor(scene, perf) }
    )

    catalogId.startsWith("ACTOR:") -> {
        val actor = actorsByName[catalogId.removePrefix("ACTOR:")] ?: return null
        val isSexMexActor = SexMexScraper.isSexMexActorId(actor.stashDbId)
        val actorDisplayTitle = if (isSexMexActor) {
            SexMexScraper.stripSexMexCatalogSuffix(actor.name)
        } else {
            actor.name
        }
        val actorScenes = savedActorCatalogs[actor.name].orEmpty()
        val anchoredPending = !hasStartedInitialSavedCatalogsSync && blueprintIsJav != null
        val actorSortLabel = if (isSexMexActor) {
            "SexMex"
        } else {
            viewModel.getActorSortModeForHome(actor).toHeaderSortLabel()
        }
        val isJav = HomeSkeletonBlueprint.resolveIsJavRatio(
            catalogId = catalogId,
            loadedFirstSceneIsJav = actorScenes.firstOrNull()?.isJavStash,
            entityIsJavStash = actor.isJavStash,
            actorStashDbId = actor.stashDbId,
            previousBlueprintIsJav = blueprintIsJav
        )
        HomeCatalogRowUiModel(
            catalogId = catalogId,
            title = resolveCatalogDisplayName(catalogId, actorDisplayTitle, customCatalogNames),
            subtitle = if (hideHomeSortLabels) "" else actorSortLabel,
            sectionTag = "home_saved_actor_${sanitizeHomeKeySegment(actor.name)}",
            rowScrollKey = "home_row_${sanitizeHomeKeySegment(catalogId)}",
            isJavStash = isJav,
            scenes = actorScenes,
            isLoading = loadingCatalogIds.contains(actor.name) || (anchoredPending && actorScenes.isEmpty()),
            isLoadingMore = false,
            canLoadMore = false,
            errorMessage = savedCatalogErrors[catalogId],
            onRefresh = { viewModel.retrySavedActorCatalog(actor) },
            onLoadMore = {},
            onHeaderClick = {
                if (isSexMexActor) {
                    viewModel.openSexMexPerformer(
                        StashPerformer(
                            id = SexMexScraper.extractSexMexActorRef(actor.stashDbId)
                                ?: actor.stashDbId.orEmpty(),
                            name = actorDisplayTitle,
                            imageUrl = actor.imageUrl,
                            isJavStash = false
                        )
                    )
                } else {
                    viewModel.navigateTo(
                        ScreenState.HomeActor(
                            StashPerformer(
                                id = actor.stashDbId.orEmpty(),
                                name = actor.name,
                                imageUrl = actor.imageUrl,
                                isJavStash = actor.isJavStash
                            )
                        )
                    )
                }
            },
            onActorClick = { scene, perf ->
                if (perf != null) {
                    if (isSexMexActor) {
                        viewModel.openSexMexPerformer(perf)
                    } else {
                        viewModel.openHomeCatalogActor(scene, perf)
                    }
                }
            }
        )
    }

    catalogId.startsWith("STUDIO:") -> {
        val studio = studiosByName[catalogId.removePrefix("STUDIO:")] ?: return null
        val studioScenes = savedStudioCatalogs[studio.name].orEmpty()
        val anchoredPending = !hasStartedInitialSavedCatalogsSync && blueprintIsJav != null
        val isJav = HomeSkeletonBlueprint.resolveIsJavRatio(
            catalogId = catalogId,
            loadedFirstSceneIsJav = studioScenes.firstOrNull()?.isJavStash,
            entityIsJavStash = studio.isJavStash,
            previousBlueprintIsJav = blueprintIsJav
        )
        HomeCatalogRowUiModel(
            catalogId = catalogId,
            title = resolveCatalogDisplayName(catalogId, studio.name, customCatalogNames),
            subtitle = if (hideHomeSortLabels) "" else viewModel.getStudioSortModeForHome(studio).toHeaderSortLabel(),
            sectionTag = "home_saved_studio_${sanitizeHomeKeySegment(studio.name)}",
            rowScrollKey = "home_row_${sanitizeHomeKeySegment(catalogId)}",
            isJavStash = isJav,
            scenes = studioScenes,
            isLoading = loadingCatalogIds.contains(studio.name) || (anchoredPending && studioScenes.isEmpty()),
            isLoadingMore = false,
            canLoadMore = false,
            errorMessage = savedCatalogErrors[catalogId],
            onRefresh = { viewModel.retrySavedStudioCatalog(studio) },
            onLoadMore = {},
            onHeaderClick = {
                viewModel.navigateTo(
                    ScreenState.HomeStudio(
                        studioId = studio.stashDbId,
                        studioName = studio.name,
                        isJavStash = studio.isJavStash
                    )
                )
            },
            onActorClick = { scene, perf ->
                if (perf != null) viewModel.openHomeCatalogActor(scene, perf)
            }
        )
    }

    catalogId.startsWith(PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX) -> {
        val phCat = customPornhubById[catalogId] ?: return null
        val phScenes = customPornhubCatalogScenes[phCat.id].orEmpty()
        HomeCatalogRowUiModel(
            catalogId = catalogId,
            title = resolveCatalogDisplayName(catalogId, phCat.modelName, customCatalogNames),
            subtitle = if (hideHomeSortLabels) "" else "Latest",
            separator = " • ",
            sectionTag = "home_custom_ph_${sanitizeHomeKeySegment(phCat.id)}",
            rowScrollKey = "home_row_${sanitizeHomeKeySegment(catalogId)}",
            isJavStash = false,
            scenes = phScenes,
            isLoading = loadingCatalogIds.contains(phCat.id) && phScenes.isEmpty(),
            isLoadingMore = false,
            canLoadMore = false,
            errorMessage = customPornhubCatalogErrors[phCat.id],
            onRefresh = { viewModel.loadScenesForCustomPornhubCatalogue(phCat, forceRefresh = true) },
            onLoadMore = {},
            onHeaderClick = { viewModel.openCustomPornhubCatalogue(phCat) },
            onActorClick = { scene, perf -> viewModel.openHomeCatalogActor(scene, perf) }
        )
    }

    catalogId.startsWith(XhamsterCatalogScraper.CUSTOM_CATALOGUE_ID_PREFIX) -> {
        val xhCat = customXhamsterById[catalogId] ?: return null
        val xhScenes = customXhamsterCatalogScenes[xhCat.id].orEmpty()
        HomeCatalogRowUiModel(
            catalogId = catalogId,
            title = resolveCatalogDisplayName(catalogId, xhCat.modelName, customCatalogNames),
            subtitle = if (hideHomeSortLabels) "" else "Latest",
            separator = " • ",
            sectionTag = "home_custom_xh_${sanitizeHomeKeySegment(xhCat.id)}",
            rowScrollKey = "home_row_${sanitizeHomeKeySegment(catalogId)}",
            isJavStash = false,
            scenes = xhScenes,
            isLoading = loadingCatalogIds.contains(xhCat.id) && xhScenes.isEmpty(),
            isLoadingMore = false,
            canLoadMore = false,
            errorMessage = customXhamsterCatalogErrors[xhCat.id],
            onRefresh = { viewModel.loadScenesForCustomXhamsterCatalogue(xhCat, forceRefresh = true) },
            onLoadMore = {},
            onHeaderClick = { viewModel.openCustomXhamsterCatalogue(xhCat) },
            onActorClick = { scene, perf -> viewModel.openHomeCatalogActor(scene, perf) }
        )
    }

    else -> null
}

@Composable
private fun HomeCatalogCarouselSection(
    model: HomeCatalogRowUiModel,
    rowIndex: Int,
    cardWidth: Dp,
    phaseProvider: () -> Float,
    viewModel: MainViewModel,
    onRequestRemoveCatalogue: (String) -> Unit
) {
    val palette = LocalVaultPalette.current
    val rowState = rememberRestorableLazyListState(
        scrollKey = model.rowScrollKey,
        viewModel = viewModel,
        itemCount = model.scenes.size,
        isLoading = model.isLoading
    )

    val shouldTriggerLoadMore by remember(
        rowState,
        model.scenes.size,
        model.canLoadMore,
        model.isLoading,
        model.isLoadingMore
    ) {
        derivedStateOf {
            if (!model.canLoadMore || model.isLoading || model.isLoadingMore || model.scenes.isEmpty()) {
                false
            } else {
                val lastVisible = rowState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (model.scenes.size - 3).coerceAtLeast(0)
            }
        }
    }

    LaunchedEffect(shouldTriggerLoadMore) {
        if (shouldTriggerLoadMore) {
            model.onLoadMore()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(model.sectionTag),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val headerTitle = if (model.subtitle.isNotBlank()) {
                "${model.title}${model.separator}${model.subtitle}"
            } else {
                model.title
            }
            Text(
                text = headerTitle,
                color = palette.textPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClick = model.onHeaderClick)
                    .padding(vertical = 4.dp)
            )

            val isLight = isAppLightTheme()
            val arrowBgColor = if (isLight) Color.Black.copy(alpha = 0.06f) else Color.White.copy(alpha = 0.08f)

            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = model.onHeaderClick)
                    .testTag("${model.sectionTag}_header_button"),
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
                        contentDescription = "View all ${model.title}",
                        tint = palette.textPrimary.copy(alpha = 0.85f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }

        // Prevent frame-0 flash of Empty/Retry card before initial load triggers
        val effectiveIsJavStash = model.scenes.firstOrNull()?.isJavStash ?: model.isJavStash
        var hasCompletedInitialCheck by remember(model.sectionTag) {
            mutableStateOf(model.scenes.isNotEmpty() || model.errorMessage != null)
        }
        LaunchedEffect(model.isLoading, model.scenes.size, model.errorMessage) {
            if (model.isLoading || model.scenes.isNotEmpty() || model.errorMessage != null) {
                if (!model.isLoading) hasCompletedInitialCheck = true
            } else {
                delay(280L)
                hasCompletedInitialCheck = true
            }
        }

        val carouselVisualState = when {
            (model.isLoading || !hasCompletedInitialCheck) && model.scenes.isEmpty() -> 0
            model.scenes.isEmpty() -> 1
            else -> 2
        }

        Crossfade(
            targetState = carouselVisualState,
            animationSpec = AppMotion.DefaultFloatSpec,
            label = "${model.sectionTag}_content_fade"
        ) { visualState ->
            when (visualState) {
                0 -> {
                    LazyRow(
                        userScrollEnabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${model.sectionTag}_skeleton_row"),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(4, key = { "${model.sectionTag}_skeleton_$it" }) { cardIdx ->
                            AdvancedCatalogLinkCardSkeleton(
                                modifier = Modifier.width(cardWidth),
                                isJavStash = effectiveIsJavStash,
                                cardIndex = cardIdx,
                                phaseProvider = phaseProvider,
                                staggerIndex = rowIndex + cardIdx
                            )
                        }
                    }
                }

                1 -> {
                    LazyRow(
                        userScrollEnabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${model.sectionTag}_failed_row"),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(4, key = { "${model.sectionTag}_failed_$it" }) { cardIdx ->
                            FailedCatalogPlaceholderCard(
                                catalogTitle = model.title,
                                onClick = model.onRefresh,
                                isJavStash = effectiveIsJavStash,
                                cardIndex = cardIdx,
                                errorMessage = model.errorMessage,
                                modifier = Modifier
                                    .width(cardWidth)
                                    .testTag("${model.sectionTag}_failed_card_$cardIdx")
                            )
                        }
                    }
                }

                else -> {
                    LazyRow(
                        state = rowState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${model.sectionTag}_row"),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(
                            items = model.scenes,
                            key = { it.id },
                            contentType = { "compact_catalog_link_card" }
                        ) { scene ->
                            CompactCatalogLinkCard(
                                scene = scene,
                                onActorClick = { perf -> model.onActorClick(scene, perf) },
                                onStudioClick = { viewModel.openHomeCatalogStudio(scene) },
                                onCardClick = { viewModel.navigateTo(ScreenState.StashSceneDetails(scene)) },
                                quickActionCatalogId = model.catalogId,
                                quickActionCatalogTitle = model.title,
                                onRequestRemoveCatalogue = onRequestRemoveCatalogue,
                                onRequestSexMexCoverRefresh = viewModel::requestSexMexCoverRefresh,
                                onRequestPornhubCoverRefresh = viewModel::requestPornhubCoverRefresh,
                                modifier = Modifier.width(cardWidth)
                            )
                        }

                        if (model.isLoadingMore) {
                            item(
                                key = "${model.sectionTag}_loading_more",
                                contentType = "compact_catalog_card_skeleton"
                            ) {
                                CompactCatalogLinkCardSkeleton(
                                    modifier = Modifier.width(cardWidth),
                                    isJavStash = effectiveIsJavStash,
                                    phaseProvider = phaseProvider
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
