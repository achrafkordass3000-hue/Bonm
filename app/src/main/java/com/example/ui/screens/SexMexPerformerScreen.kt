package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.TestDefaults
import com.example.network.SexMexScraper
import com.example.network.StashDbApiService
import com.example.network.StashPerformer
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.ActorDetailsDialog
import com.example.ui.components.AppTophead
import com.example.ui.components.NavIconType
import com.example.ui.components.ShimmerBrush
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Actor-parity screen for performers opened from the SexMex catalog.
 * Always loads scenes exclusively from SexMex, with [ActorScreen] header, Heart favorite
 * (saved as a dedicated SexMex catalog on Home), Edit dialog, Sort sheet, and inline search.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SexMexPerformerScreen(
    viewModel: MainViewModel,
    performer: StashPerformer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allActors by viewModel.allActors.collectAsStateWithLifecycle()

    val cleanDisplayName = remember(performer.name) {
        val stripped = SexMexScraper.stripSexMexCatalogSuffix(performer.name)
        SexMexScraper.normalizePerformerName(stripped)
            .ifBlank { cleanPerformerName(stripped) }
            .ifBlank { "Performer" }
    }

    val baseKey = remember(performer.id, cleanDisplayName) {
        "sexmex_perf_${performer.id.trim()}_${cleanDisplayName.lowercase()}"
    }

    // Saved SexMex actor catalog matching (strictly isolated from StashDB favorites)
    var customEditedActorId by rememberSaveable(baseKey) { mutableStateOf<String?>(null) }
    val matchedSexMexActor by remember(allActors, performer.id, cleanDisplayName, customEditedActorId) {
        derivedStateOf {
            customEditedActorId?.let { id -> allActors.firstOrNull { it.id == id } }
                ?: com.example.data.util.ActorPhotoFraming.findMatchingSexMexActor(
                    actors = allActors,
                    rawPerformerId = performer.id,
                    name = cleanDisplayName
                )
        }
    }
    // Reuse framing/portrait from any saved actor record as visual fallback when SexMex actor isn't saved yet
    val fallbackFramingActor by remember(allActors, cleanDisplayName, matchedSexMexActor) {
        derivedStateOf {
            matchedSexMexActor
                ?: com.example.data.util.ActorPhotoFraming.findMatchingSavedActor(
                    actors = allActors,
                    id = null,
                    name = cleanDisplayName
                )
        }
    }
    val isFavorited = matchedSexMexActor != null
    val effectiveDisplayName = matchedSexMexActor?.name
        ?.let { SexMexScraper.stripSexMexCatalogSuffix(it) }
        ?.takeIf { it.isNotBlank() }
        ?: cleanDisplayName

    var showSortMenu by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf(false) }

    var searchQuery by rememberSaveable(baseKey) { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable(baseKey) { mutableStateOf(false) }

    // --- SexMex Source State ---
    val sexMexCacheKey = baseKey
    val sexMexScrollKey = remember(sexMexCacheKey) { "sexmex_performer_grid_$sexMexCacheKey" }
    val initialSexMexCache = remember(sexMexCacheKey) { viewModel.getSexMexPerformerCache(sexMexCacheKey) }

    var sexMexScenes by remember(sexMexCacheKey) { mutableStateOf(initialSexMexCache?.scenes ?: emptyList()) }
    var sexMexNextPageUrl by remember(sexMexCacheKey) { mutableStateOf(initialSexMexCache?.nextPageUrl) }
    var resolvedModelUrl by remember(sexMexCacheKey) { mutableStateOf(initialSexMexCache?.resolvedUrl) }
    var isSexMexLoading by remember(sexMexCacheKey) {
        mutableStateOf(initialSexMexCache == null || initialSexMexCache.scenes.isEmpty())
    }
    var isSexMexLoadingMore by remember(sexMexCacheKey) { mutableStateOf(false) }
    var sexMexError by remember(sexMexCacheKey) { mutableStateOf<String?>(null) }
    var sexMexSort by rememberSaveable(sexMexCacheKey) { mutableStateOf(SexMexPerformerSortMode.LATEST) }

    // --- Avatar Resolution & Framing (Matches Actor.kt) ---
    val immediateAvatarUrl = remember(fallbackFramingActor?.imageUrl, performer.imageUrl) {
        fallbackFramingActor?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: performer.imageUrl?.trim()?.takeIf { it.isNotEmpty() && !it.contains("sexmex", ignoreCase = true) }
    }
    var resolvedFallbackAvatar by remember(baseKey) { mutableStateOf<String?>(null) }
    var isResolvingAvatar by remember(baseKey) { mutableStateOf(false) }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(baseKey, cleanDisplayName, immediateAvatarUrl) {
        if (immediateAvatarUrl.isNullOrBlank() && cleanDisplayName.isNotBlank()) {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            isResolvingAvatar = true
            try {
                val apiKey = settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
                resolvedFallbackAvatar = StashDbApiService.resolvePerformerAvatarFromStashDb(
                    performerName = cleanDisplayName,
                    apiKey = apiKey,
                    isJavStash = false
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            } finally {
                isResolvingAvatar = false
            }
        } else {
            isResolvingAvatar = false
        }
    }

    val resolvedFraming = remember(fallbackFramingActor, immediateAvatarUrl, resolvedFallbackAvatar) {
        com.example.data.util.ActorPhotoFraming.resolveFraming(
            savedActor = fallbackFramingActor,
            fallbackImageUrl = immediateAvatarUrl ?: resolvedFallbackAvatar
        )
    }

    // --- SexMex Loading ---
    suspend fun loadInitialSexMex() {
        isSexMexLoading = true
        sexMexError = null
        try {
            val page = SexMexScraper.scrapePerformerScenes(
                performerName = cleanDisplayName,
                rawPerformerId = performer.id
            )
            sexMexScenes = page.scenes
            sexMexNextPageUrl = page.nextPageUrl
            resolvedModelUrl = page.resolvedUrl
            viewModel.putSexMexPerformerCache(
                sexMexCacheKey,
                MainViewModel.SexMexPerformerCacheEntry(
                    resolvedUrl = page.resolvedUrl,
                    scenes = page.scenes,
                    nextPageUrl = page.nextPageUrl
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            sexMexError = e.localizedMessage ?: "Failed to load SexMex scenes"
        } finally {
            isSexMexLoading = false
        }
    }

    suspend fun loadNextSexMexPage() {
        val targetNextUrl = sexMexNextPageUrl ?: return
        if (isSexMexLoading || isSexMexLoadingMore) return
        isSexMexLoadingMore = true
        try {
            val nextPage = SexMexScraper.scrapeSexMexPageWithPagination(targetNextUrl)
            val merged = (sexMexScenes + nextPage.scenes).distinctBy { it.id }
            sexMexScenes = merged
            sexMexNextPageUrl = nextPage.nextPageUrl?.takeIf { it != targetNextUrl }
            viewModel.putSexMexPerformerCache(
                sexMexCacheKey,
                MainViewModel.SexMexPerformerCacheEntry(
                    resolvedUrl = resolvedModelUrl,
                    scenes = merged,
                    nextPageUrl = sexMexNextPageUrl
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
        } finally {
            isSexMexLoadingMore = false
        }
    }

    LaunchedEffect(sexMexCacheKey) {
        if (initialSexMexCache == null || initialSexMexCache.scenes.isEmpty()) {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            loadInitialSexMex()
        }
    }

    // --- Filtered & Sorted Displayed Scenes ---
    val displayedSexMexScenes = remember(sexMexScenes, searchQuery, sexMexSort) {
        val filter = searchQuery.trim().lowercase()
        val filtered = if (filter.isEmpty()) {
            sexMexScenes
        } else {
            sexMexScenes.filter { scene ->
                scene.title.contains(filter, ignoreCase = true) ||
                    scene.femalePerformers.any { it.name.contains(filter, ignoreCase = true) }
            }
        }
        when (sexMexSort) {
            SexMexPerformerSortMode.LATEST -> filtered
            SexMexPerformerSortMode.OLDEST -> com.example.data.util.SceneReleasePolicy.sortWithOldestFirst(filtered)
            SexMexPerformerSortMode.TITLE -> filtered.sortedBy { it.title.lowercase() }
        }
    }

    val sexMexGridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = sexMexScrollKey,
        viewModel = viewModel,
        itemCount = displayedSexMexScenes.size,
        isLoading = isSexMexLoading,
        isSearchActive = searchQuery.isNotBlank(),
        resetKey = sexMexSort
    )

    LaunchedEffect(sexMexGridState.isScrollInProgress) {
        if (sexMexGridState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    // SexMex Infinite Pagination
    val shouldTriggerSexMexMore by remember(
        sexMexGridState,
        displayedSexMexScenes.size,
        sexMexNextPageUrl,
        isSexMexLoading,
        isSexMexLoadingMore,
        searchQuery
    ) {
        derivedStateOf {
            if (sexMexNextPageUrl.isNullOrBlank() || isSexMexLoading || isSexMexLoadingMore ||
                displayedSexMexScenes.isEmpty() || searchQuery.isNotBlank()
            ) {
                false
            } else {
                val lastVisible = sexMexGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (displayedSexMexScenes.size - 3).coerceAtLeast(0)
            }
        }
    }
    LaunchedEffect(shouldTriggerSexMexMore) {
        if (shouldTriggerSexMexMore) {
            loadNextSexMexPage()
        }
    }

    // Heart always saves/unsaves as a dedicated SexMex catalog on Home
    val onToggleFavoriteSexMex: () -> Unit = {
        viewModel.toggleSaveSexMexActor(
            performer = performer.copy(
                name = effectiveDisplayName,
                imageUrl = resolvedFraming.imageUrl.ifBlank { performer.imageUrl },
                isJavStash = false
            ),
            resolvedModelUrl = resolvedModelUrl
        )
    }

    val hasSortBadge = sexMexSort != SexMexPerformerSortMode.LATEST

    com.example.ui.components.SafeScreenBackHandler {
        com.example.ui.components.handleScreenBack(
            hasActiveOverlay = false,
            onDismissOverlay = {},
            isSearchExpanded = isSearchExpanded,
            searchQuery = searchQuery,
            onClearSearch = { searchQuery = "" },
            onCollapseSearch = { isSearchExpanded = false },
            clearSearchOnHeaderBack = false,
            onExitScreen = onBack
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            AppTophead(
                title = "Actor Scene",
                navIconType = NavIconType.BACK,
                onNavClick = {
                    com.example.ui.components.handleScreenBack(
                        hasActiveOverlay = false,
                        onDismissOverlay = {},
                        isSearchExpanded = isSearchExpanded,
                        searchQuery = searchQuery,
                        onClearSearch = { searchQuery = "" },
                        onCollapseSearch = { isSearchExpanded = false },
                        clearSearchOnHeaderBack = true,
                        onExitScreen = onBack
                    )
                },
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                isSearchExpanded = isSearchExpanded,
                onSearchExpandedChange = { isSearchExpanded = it },
                searchPlaceholder = "Filter SexMex scenes...",
                searchTestTag = "sexmex_performer_filter_input",
                onSearchSubmit = { focusManager.clearFocus() },
                showBorder = false,
                actions = {
                    if (isFavorited) {
                        com.example.ui.components.HeaderActionIconButton(
                            onClick = { showEditDialog = true },
                            modifier = Modifier.testTag("sexmex_performer_edit_button")
                        ) { iconSize, _ ->
                            Icon(
                                imageVector = appIcon(AppIconRole.EDIT),
                                contentDescription = "Edit Actor",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(iconSize)
                            )
                        }
                    }

                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier.testTag("sexmex_performer_sort_button"),
                        overlay = if (hasSortBadge) {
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
                                        .background(palette.textPrimary)
                                )
                            }
                        } else null
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.SORT),
                            contentDescription = "Sort",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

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
                        contentDescription = "Filter Scenes",
                        testTag = "sexmex_performer_filter_button"
                    )
                }
            )
        }
    ) { paddingValues ->
        when {
            !isSexMexLoading && displayedSexMexScenes.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    ActorProfileHeader(
                        displayName = effectiveDisplayName,
                        avatarUrl = resolvedFraming.imageUrl,
                        isResolvingAvatar = isResolvingAvatar,
                        posX = resolvedFraming.posX,
                        posY = resolvedFraming.posY,
                        zoom = resolvedFraming.zoom,
                        isFavorited = isFavorited,
                        onAvatarClick = { if (isFavorited) showEditDialog = true },
                        onHeartClick = onToggleFavoriteSexMex,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 14.dp, top = 8.dp)
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = when {
                                    searchQuery.isNotBlank() -> "No SexMex scenes match \"$searchQuery\""
                                    !sexMexError.isNullOrBlank() -> sexMexError!!
                                    else -> "No SexMex scenes found for $effectiveDisplayName"
                                },
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            if (searchQuery.isNotBlank()) {
                                TextButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.testTag("sexmex_performer_clear_filter_button")
                                ) {
                                    Text(
                                        text = "Clear Filter",
                                        color = accent,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else {
                                TextButton(
                                    onClick = { coroutineScope.launch { loadInitialSexMex() } },
                                    modifier = Modifier.testTag("sexmex_performer_retry_button")
                                ) {
                                    Text("Retry", color = accent, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                val sharedShimmer = if (isSexMexLoading || isSexMexLoadingMore) ShimmerBrush(targetValue = 900f) else null
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    LazyVerticalGrid(
                        state = sexMexGridState,
                        columns = GridCells.Fixed(2),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("sexmex_performer_scenes_grid"),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        item(
                            key = "sexmex_profile_header",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            ActorProfileHeader(
                                displayName = effectiveDisplayName,
                                avatarUrl = resolvedFraming.imageUrl,
                                isResolvingAvatar = isResolvingAvatar,
                                posX = resolvedFraming.posX,
                                posY = resolvedFraming.posY,
                                zoom = resolvedFraming.zoom,
                                isFavorited = isFavorited,
                                onAvatarClick = { if (isFavorited) showEditDialog = true },
                                onHeartClick = onToggleFavoriteSexMex,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (isSexMexLoading && displayedSexMexScenes.isEmpty()) {
                            items(8, key = { "sexmex_perf_skel_$it" }) {
                                CompactCatalogLinkCardSkeleton(
                                    isJavStash = false,
                                    shimmerBrush = sharedShimmer,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            items(
                                items = displayedSexMexScenes,
                                key = { "sexmex_${it.id}" }
                            ) { scene ->
                                CompactCatalogLinkCard(
                                    scene = scene,
                                    onActorClick = { perf ->
                                        if (perf != null && !perf.name.equals(effectiveDisplayName, ignoreCase = true)) {
                                            viewModel.openSexMexPerformer(perf)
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
                                            fadeInSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                                            placementSpec = com.example.ui.components.AppMotion.DefaultIntOffsetSpec,
                                            fadeOutSpec = com.example.ui.components.AppMotion.DefaultFloatSpec
                                        )
                                )
                            }

                            if (isSexMexLoadingMore) {
                                item(
                                    key = "sexmex_perf_loading_more",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    PaginationLoadingMoreBanner(
                                        modifier = Modifier.testTag("sexmex_performer_loading_more_indicator")
                                    )
                                }

                                items(2, key = { "sexmex_perf_more_skel_$it" }) {
                                    CompactCatalogLinkCardSkeleton(
                                        isJavStash = false,
                                        shimmerBrush = sharedShimmer,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }

                    if (isSexMexLoading && displayedSexMexScenes.isNotEmpty()) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .align(Alignment.TopCenter),
                            color = accent,
                            trackColor = accent.copy(alpha = 0.16f)
                        )
                    }
                }
            }
        }
    }

    if (showSortMenu) {
        SexMexPerformerSortFilterSheet(
            sexMexSort = sexMexSort,
            onDismiss = { showSortMenu = false },
            onSelectSexMexSort = { sexMexSort = it },
            onReset = {
                sexMexSort = SexMexPerformerSortMode.LATEST
            }
        )
    }

    if (showEditDialog && matchedSexMexActor != null) {
        val currentSavedEntity = matchedSexMexActor!!
        val stashApiKey = settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }

        val dialogActor = currentSavedEntity.copy(
            name = SexMexScraper.stripSexMexCatalogSuffix(currentSavedEntity.name),
            stashDbId = null
        )

        ActorDetailsDialog(
            actor = dialogActor,
            stashDbApiKey = stashApiKey,
            existingNames = allActors
                .filter { it.id != currentSavedEntity.id }
                .map { SexMexScraper.stripSexMexCatalogSuffix(it.name) },
            showDeleteOption = true,
            onDismiss = { showEditDialog = false },
            onSave = { updated ->
                val preservedSexMexId = currentSavedEntity.stashDbId
                    ?.takeIf { SexMexScraper.isSexMexActorId(it) }
                    ?: SexMexScraper.buildSexMexActorId(resolvedModelUrl ?: performer.id, updated.name)
                val formattedName = SexMexScraper.formatSexMexActorCatalogName(updated.name)
                customEditedActorId = updated.id
                viewModel.saveActor(
                    updated.copy(
                        name = formattedName,
                        stashDbId = preservedSexMexId,
                        isJavStash = false
                    )
                )
            },
            onDeleteCascade = { idToDelete ->
                viewModel.deleteActorWithCascade(idToDelete)
                showEditDialog = false
            }
        )
    }
}
