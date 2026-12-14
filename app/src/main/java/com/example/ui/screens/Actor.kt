package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import com.example.data.TestDefaults
import com.example.network.PornhubProfileSort
import com.example.network.PornhubScraper
import com.example.network.StashDbApiService
import com.example.network.StashPerformer
import com.example.network.StashSceneSortMode
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.ActorDetailsDialog
import com.example.ui.components.AppTophead
import com.example.ui.components.GroupedCard
import com.example.ui.components.NavIconType
import com.example.ui.components.PrivacyScrim
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.applyActorZoomAndPan
import com.example.ui.components.AppSwitch
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val ACTOR_STASH_UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/**
 * Dedicated Actor scenes screen navigated from Home / Details.
 * Displays performer scenes in a 2-column grid (2 results per row),
 * with StashDB's 7 sort modes and a search bar to filter/search by Studio.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActorScreen(
    viewModel: MainViewModel,
    performer: StashPerformer,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()

    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val allActors by viewModel.allActors.collectAsStateWithLifecycle()
    val cleanDisplayName = remember(performer.name) {
        cleanPerformerName(performer.name).ifBlank { "Actor" }
    }

    val pornhubProfileUrl = remember(performer.id) {
        PornhubScraper.extractActorProfileUrl(performer.id)
    }
    val isJavStash = performer.isJavStash
    val isPornhubMode = pornhubProfileUrl != null && !isJavStash
    val hideJavCompilations by viewModel.hideJavCompilations.collectAsStateWithLifecycle()
    val hideJavVr by viewModel.hideJavVr.collectAsStateWithLifecycle()
    val effectiveHideCompilations = isJavStash && hideJavCompilations
    val effectiveHideStashCompilations = !isJavStash && !isPornhubMode && settings.hideStashCompilations
    val effectiveHideVr = isJavStash && hideJavVr
    val effectiveHideUpcoming = settings.hideUpcomingJavScenes

    val actorCacheKey = remember(performer.id, cleanDisplayName, isJavStash, isPornhubMode) {
        val sourcePrefix = when {
            isJavStash -> "jav"
            isPornhubMode -> "ph"
            else -> "stash"
        }
        "${sourcePrefix}_${performer.id.trim()}_${cleanDisplayName.lowercase()}"
    }
    val scrollKey = remember(actorCacheKey) { "actor_screen_grid_$actorCacheKey" }

    var customEditedActorId by rememberSaveable(actorCacheKey) { mutableStateOf<String?>(null) }

    val matchedActorEntity by remember(allActors, cleanDisplayName, performer.id, performer.name, isJavStash, customEditedActorId) {
        derivedStateOf {
            customEditedActorId?.let { id -> allActors.firstOrNull { it.id == id } }
                ?: com.example.data.util.ActorPhotoFraming.findMatchingNonSexMexActor(
                    actors = allActors,
                    id = performer.id,
                    name = cleanDisplayName.ifBlank { performer.name },
                    isJavStash = isJavStash
                )
        }
    }
    val isFavorited = matchedActorEntity != null
    val effectiveDisplayName = matchedActorEntity?.name?.trim()?.takeIf { it.isNotEmpty() } ?: cleanDisplayName

    var studioSearchQuery by rememberSaveable(actorCacheKey) { mutableStateOf("") }
    var debouncedStudioQuery by remember(actorCacheKey) { mutableStateOf(studioSearchQuery.trim()) }
    var isSearchExpanded by rememberSaveable(actorCacheKey) { mutableStateOf(studioSearchQuery.isNotEmpty()) }
    val effectiveCacheKey = remember(actorCacheKey, debouncedStudioQuery) {
        if (debouncedStudioQuery.isBlank()) actorCacheKey else "${actorCacheKey}__q_${debouncedStudioQuery.lowercase()}"
    }
    val initialCache = remember(effectiveCacheKey) { viewModel.getActorScreenCache(effectiveCacheKey) }

    var currentSort by rememberSaveable(actorCacheKey) {
        mutableStateOf(
            viewModel.getActorScreenCache(actorCacheKey)?.sortMode
                ?: viewModel.getActorPreferredSortMode(actorCacheKey)
        )
    }
    var showSortMenu by remember(actorCacheKey) { mutableStateOf(false) }
    var showEditDialog by remember(actorCacheKey) { mutableStateOf(false) }

    LaunchedEffect(matchedActorEntity) {
        if (matchedActorEntity == null) {
            showEditDialog = false
        }
    }

    var resolvedPerformerId by remember(actorCacheKey) {
        val baseCachedId = viewModel.getActorScreenCache(actorCacheKey)?.resolvedPerformerId.orEmpty()
        val cachedId = initialCache?.resolvedPerformerId.orEmpty().ifBlank { baseCachedId }
        if (cachedId.isNotBlank()) {
            mutableStateOf(cachedId)
        } else if (isPornhubMode) {
            mutableStateOf(pornhubProfileUrl.orEmpty())
        } else {
            val rawId = performer.id.trim()
            val isStashUuid = rawId.isNotEmpty() &&
                !rawId.startsWith("sexmex:", ignoreCase = true) &&
                !rawId.startsWith("ph_profile:", ignoreCase = true) &&
                !rawId.startsWith("http", ignoreCase = true) &&
                !rawId.startsWith("actor_", ignoreCase = true) &&
                (rawId.matches(ACTOR_STASH_UUID_REGEX) || rawId.length >= 32)
            mutableStateOf(if (isStashUuid) rawId else "")
        }
    }

    val currentStudioFilterSignature = remember(
        settings.enableStudioFilter,
        settings.blockedStudioNames,
        settings.blockedStudioIds
    ) {
        viewModel.buildStudioFilterSignature(settings)
    }

    var rawScenes by remember(actorCacheKey) {
        mutableStateOf(initialCache?.let { it.rawScenes.ifEmpty { it.scenes } } ?: emptyList())
    }
    var scenes by remember(actorCacheKey) {
        mutableStateOf(
            (initialCache?.scenes ?: emptyList()).filterNot { scene ->
                viewModel.isStudioBlocked(scene.studioId, scene.studioName, settings) ||
                    viewModel.isStudioBlocked(scene.parentStudioId, scene.parentStudioName, settings) ||
                    (effectiveHideStashCompilations && StashDbApiService.isStashDbCompilationTitleScene(scene))
            }
        )
    }
    var isLoading by remember(actorCacheKey) {
        mutableStateOf(initialCache == null || (!initialCache.hasLoadedSuccessfully && scenes.isEmpty()))
    }
    var isLoadingMore by remember(actorCacheKey) { mutableStateOf(false) }
    var isFetchingPage by remember(actorCacheKey) { mutableStateOf(false) }
    var activeLoadJob by remember(actorCacheKey) { mutableStateOf<Job?>(null) }
    var activeRequestToken by remember(actorCacheKey) { mutableIntStateOf(0) }
    var currentPage by remember(actorCacheKey) { mutableIntStateOf(initialCache?.currentPage ?: 1) }
    var canLoadMore by remember(actorCacheKey) { mutableStateOf(initialCache?.canLoadMore ?: false) }
    var errorMessage by remember(actorCacheKey) { mutableStateOf<String?>(null) }
    var resolvedAvatarUrl by remember(actorCacheKey) { mutableStateOf<String?>(null) }
    var isResolvingAvatar by remember(actorCacheKey) { mutableStateOf(false) }

    DisposableEffect(actorCacheKey) {
        onDispose {
            activeLoadJob?.cancel()
            activeLoadJob = null
        }
    }

    com.example.ui.components.SafeScreenBackHandler {
        com.example.ui.components.handleScreenBack(
            hasActiveOverlay = false,
            onDismissOverlay = {},
            isSearchExpanded = isSearchExpanded,
            searchQuery = studioSearchQuery,
            onClearSearch = { studioSearchQuery = "" },
            onCollapseSearch = { isSearchExpanded = false },
            clearSearchOnHeaderBack = false,
            onExitScreen = onBack
        )
    }

    LaunchedEffect(studioSearchQuery) {
        if (studioSearchQuery.isBlank()) {
            debouncedStudioQuery = ""
        } else if (studioSearchQuery.trim() != debouncedStudioQuery) {
            delay(350L)
            debouncedStudioQuery = studioSearchQuery.trim()
        }
    }

    var lastRequestedNextPage by remember(
        effectiveCacheKey,
        currentSort,
        debouncedStudioQuery,
        settings.blockMalePerformers,
        effectiveHideCompilations,
        effectiveHideStashCompilations,
        effectiveHideVr,
        effectiveHideUpcoming,
        currentStudioFilterSignature
    ) {
        mutableIntStateOf(viewModel.getActorScreenCache(effectiveCacheKey)?.currentPage ?: 1)
    }

    suspend fun loadPage(startPage: Int, append: Boolean, requestToken: Int) {
        var appendFailed = false
        if (isPornhubMode) {
            isFetchingPage = true
            if (append) {
                isLoadingMore = true
            } else {
                isLoading = true
                errorMessage = null
                lastRequestedNextPage = 1
            }
            try {
                val phSort = when (currentSort) {
                    StashSceneSortMode.POPULARITY,
                    StashSceneSortMode.TRENDING -> PornhubProfileSort.MOST_VIEWED
                    StashSceneSortMode.DURATION -> PornhubProfileSort.LONGEST
                    else -> PornhubProfileSort.MOST_RECENT
                }
                val pageData = PornhubScraper.fetchProfileVideos(
                    profileName = cleanDisplayName,
                    profileUrl = pornhubProfileUrl,
                    sort = phSort,
                    page = startPage
                )
                currentCoroutineContext().ensureActive()
                if (requestToken != activeRequestToken) return

                val fetched = pageData.items
                    .map { viewModel.mapPornhubItemToStashScene(it) }
                    .distinctBy { it.id }

                val fetchedAvatar = pageData.profileDetails?.avatarUrl?.trim().orEmpty()
                if (fetchedAvatar.isNotBlank() && resolvedAvatarUrl.isNullOrBlank()) {
                    resolvedAvatarUrl = fetchedAvatar
                }

                val accumulated = if (append) {
                    (scenes + fetched).distinctBy { it.id }
                } else {
                    fetched
                }

                rawScenes = accumulated
                scenes = accumulated
                currentPage = startPage
                lastRequestedNextPage = startPage
                canLoadMore = pageData.hasNextPage && fetched.isNotEmpty()
                if (!append && accumulated.isEmpty()) {
                    errorMessage = "No scenes found for $effectiveDisplayName"
                }

                viewModel.putActorScreenCache(
                    effectiveCacheKey,
                    MainViewModel.ActorScreenCacheEntry(
                        resolvedPerformerId = pornhubProfileUrl.orEmpty(),
                        scenes = accumulated,
                        rawScenes = emptyList(),
                        currentPage = startPage,
                        canLoadMore = canLoadMore,
                        sortMode = currentSort,
                        studioQuery = debouncedStudioQuery,
                        blockMalePerformers = settings.blockMalePerformers,
                        hideCompilations = false,
                        hideStashCompilations = effectiveHideStashCompilations,
                        hideVr = false,
                        hideUpcoming = effectiveHideUpcoming,
                        studioFilterSignature = currentStudioFilterSignature,
                        isJavStash = false,
                        isPornhubMode = true,
                        hasLoadedSuccessfully = true
                    )
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (append) {
                    appendFailed = true
                } else if (requestToken == activeRequestToken) {
                    errorMessage = e.message ?: "Failed to load Pornhub scenes"
                }
            } finally {
                if (requestToken == activeRequestToken) {
                    if (!appendFailed && lastRequestedNextPage > currentPage) {
                        lastRequestedNextPage = currentPage
                    }
                    isLoading = false
                    isLoadingMore = false
                    isFetchingPage = false
                }
            }
            return
        }

        val apiKey = if (isJavStash) {
            settings.javstashApiKey.ifBlank { TestDefaults.JAVSTASH_KEY }
        } else {
            settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
        }
        isFetchingPage = true
        if (append) {
            isLoadingMore = true
        } else {
            isLoading = true
            errorMessage = null
            lastRequestedNextPage = 1
        }

        try {
            var targetId = resolvedPerformerId
            if (targetId.isBlank() && performer.name.isNotBlank()) {
                val cleanName = cleanPerformerName(performer.name)
                val searchRes = StashDbApiService.searchPerformers(
                    query = cleanName,
                    apiKey = apiKey,
                    blockMalePerformers = false,
                    isJavStash = isJavStash
                ).getOrNull()
                currentCoroutineContext().ensureActive()
                if (requestToken != activeRequestToken) return
                val matched = searchRes?.firstOrNull {
                    it.name.equals(cleanName, ignoreCase = true)
                } ?: searchRes?.firstOrNull()
                if (matched != null) {
                    targetId = matched.id
                    resolvedPerformerId = matched.id
                    if (!matched.imageUrl.isNullOrBlank() && resolvedAvatarUrl.isNullOrBlank()) {
                        resolvedAvatarUrl = matched.imageUrl
                    }
                }
            }

            if (targetId.isNotBlank()) {
                var pageToFetch = startPage
                var accumulatedRawScenes = if (append) rawScenes else emptyList()
                var accumulatedScenes = if (append) scenes else emptyList()
                var extraPagesFetched = 0
                val hasStudioFilter = settings.enableStudioFilter &&
                    (settings.blockedStudioNames.isNotEmpty() || settings.blockedStudioIds.isNotEmpty())
                val maxExtraAutoPages = if (
                    effectiveHideCompilations ||
                    effectiveHideStashCompilations ||
                    effectiveHideVr ||
                    effectiveHideUpcoming ||
                    hasStudioFilter
                ) 1 else 0
                val localStudioQuery = studioSearchQuery.trim()

                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (requestToken != activeRequestToken) return

                    val res = StashDbApiService.queryPerformerScenesWithStudioFilter(
                        performerId = targetId,
                        studioQuery = debouncedStudioQuery,
                        apiKey = apiKey,
                        page = pageToFetch,
                        perPage = 24,
                        blockMalePerformers = settings.blockMalePerformers,
                        sortMode = currentSort,
                        isJavStash = isJavStash,
                        hideCompilations = effectiveHideCompilations,
                        hideVr = effectiveHideVr
                    )
                    currentCoroutineContext().ensureActive()
                    if (requestToken != activeRequestToken) return

                    val queryResult = res.getOrNull()
                    if (queryResult != null) {
                        val rawFetched = queryResult.scenes
                        val fetched = rawFetched.filterNot { scene ->
                            viewModel.isStudioBlocked(scene.studioId, scene.studioName, settings) ||
                                viewModel.isStudioBlocked(scene.parentStudioId, scene.parentStudioName, settings) ||
                                (effectiveHideStashCompilations && StashDbApiService.isStashDbCompilationTitleScene(scene))
                        }
                        val beforeIds = if (append || extraPagesFetched > 0) {
                            accumulatedScenes.mapTo(HashSet(accumulatedScenes.size)) { it.id }
                        } else {
                            emptySet()
                        }
                        val newlyAddedScenes = if (beforeIds.isEmpty()) fetched else fetched.filter { it.id !in beforeIds }
                        accumulatedRawScenes = if (append || extraPagesFetched > 0) {
                            (accumulatedRawScenes + rawFetched).distinctBy { it.id }
                        } else {
                            rawFetched
                        }
                        accumulatedScenes = if (append || extraPagesFetched > 0) {
                            (accumulatedScenes + fetched).distinctBy { it.id }
                        } else {
                            fetched
                        }

                        val rawSize = queryResult.rawFetchedCount
                        val updatedCanLoadMore = rawSize > 0 &&
                            (pageToFetch * 24 < queryResult.count || rawSize >= 24)

                        rawScenes = accumulatedRawScenes
                        scenes = accumulatedScenes
                        currentPage = pageToFetch
                        lastRequestedNextPage = pageToFetch
                        canLoadMore = updatedCanLoadMore

                        val storedRawScenes = if (accumulatedScenes.size == accumulatedRawScenes.size) {
                            emptyList()
                        } else {
                            accumulatedRawScenes
                        }
                        viewModel.putActorScreenCache(
                            effectiveCacheKey,
                            MainViewModel.ActorScreenCacheEntry(
                                resolvedPerformerId = targetId,
                                scenes = accumulatedScenes,
                                rawScenes = storedRawScenes,
                                currentPage = pageToFetch,
                                canLoadMore = updatedCanLoadMore,
                                sortMode = currentSort,
                                studioQuery = debouncedStudioQuery,
                                blockMalePerformers = settings.blockMalePerformers,
                                hideCompilations = effectiveHideCompilations,
                                hideStashCompilations = effectiveHideStashCompilations,
                                hideVr = effectiveHideVr,
                                hideUpcoming = effectiveHideUpcoming,
                                studioFilterSignature = currentStudioFilterSignature,
                                isJavStash = isJavStash,
                                isPornhubMode = false,
                                hasLoadedSuccessfully = true
                            )
                        )

                        val visibleAccumulatedCount = accumulatedScenes.count { scene ->
                            val matchesStudio = localStudioQuery.isEmpty() ||
                                scene.studioName?.contains(localStudioQuery, ignoreCase = true) == true ||
                                scene.parentStudioName?.contains(localStudioQuery, ignoreCase = true) == true ||
                                scene.title.contains(localStudioQuery, ignoreCase = true)
                            val matchesComp = !effectiveHideCompilations || !StashDbApiService.isCompilationScene(scene)
                            val matchesStashComp = !effectiveHideStashCompilations || !StashDbApiService.isStashDbCompilationTitleScene(scene)
                            val matchesVr = !effectiveHideVr || !StashDbApiService.isVrScene(scene)
                            val matchesUpcoming = !effectiveHideUpcoming || !com.example.data.util.SceneReleasePolicy.isUpcomingScene(scene)
                            matchesStudio && matchesComp && matchesStashComp && matchesVr && matchesUpcoming
                        }

                        val shouldAutoFetchMore = (
                            effectiveHideCompilations ||
                                effectiveHideStashCompilations ||
                                effectiveHideVr ||
                                effectiveHideUpcoming ||
                                hasStudioFilter
                            ) &&
                            updatedCanLoadMore &&
                            extraPagesFetched < maxExtraAutoPages &&
                            ((!append && visibleAccumulatedCount < 10) || (append && newlyAddedScenes.isEmpty()))

                        if (shouldAutoFetchMore) {
                            extraPagesFetched++
                            pageToFetch++
                        } else {
                            break
                        }
                    } else {
                        if (append) {
                            appendFailed = true
                        } else if (extraPagesFetched == 0) {
                            errorMessage = res.exceptionOrNull()?.message ?: "Failed to load scenes"
                            scenes = emptyList()
                            canLoadMore = false
                        }
                        break
                    }
                }
            } else {
                if (!append) {
                    scenes = emptyList()
                    canLoadMore = false
                    errorMessage = if (isJavStash) "Performer not found on JAVStash" else "Performer not found on StashDB"
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (append) {
                appendFailed = true
            } else if (requestToken == activeRequestToken) {
                errorMessage = e.message ?: "Failed to load performer scenes"
            }
        } finally {
            if (requestToken == activeRequestToken) {
                if (!appendFailed && lastRequestedNextPage > currentPage) {
                    lastRequestedNextPage = currentPage
                }
                isLoading = false
                isLoadingMore = false
                isFetchingPage = false
            }
        }
    }

    fun triggerReload() {
        activeLoadJob?.cancel()
        val token = activeRequestToken + 1
        activeRequestToken = token
        activeLoadJob = coroutineScope.launch {
            loadPage(startPage = 1, append = false, requestToken = token)
        }
    }

    LaunchedEffect(actorCacheKey, currentStudioFilterSignature, effectiveHideStashCompilations) {
        val base = rawScenes.ifEmpty { scenes }
        if (base.isNotEmpty()) {
            val filtered = base.filterNot { scene ->
                viewModel.isStudioBlocked(scene.studioId, scene.studioName, settings) ||
                    viewModel.isStudioBlocked(scene.parentStudioId, scene.parentStudioName, settings) ||
                    (effectiveHideStashCompilations && StashDbApiService.isStashDbCompilationTitleScene(scene))
            }
            if (filtered != scenes) {
                scenes = filtered
            }
        }
    }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(
        effectiveCacheKey,
        currentSort,
        debouncedStudioQuery,
        settings.blockMalePerformers,
        effectiveHideCompilations,
        effectiveHideStashCompilations,
        effectiveHideVr,
        effectiveHideUpcoming,
        currentStudioFilterSignature
    ) {
        val latestCache = viewModel.getActorScreenCache(effectiveCacheKey)
        val isCacheValid = latestCache != null &&
            (latestCache.hasLoadedSuccessfully || latestCache.scenes.isNotEmpty()) &&
            latestCache.sortMode == currentSort &&
            latestCache.studioQuery == debouncedStudioQuery &&
            latestCache.blockMalePerformers == settings.blockMalePerformers &&
            latestCache.hideCompilations == effectiveHideCompilations &&
            latestCache.hideStashCompilations == effectiveHideStashCompilations &&
            latestCache.hideVr == effectiveHideVr &&
            latestCache.hideUpcoming == effectiveHideUpcoming &&
            latestCache.studioFilterSignature == currentStudioFilterSignature
        if (isCacheValid && latestCache != null) {
            activeLoadJob?.cancel()
            activeLoadJob = null
            activeRequestToken++
            isFetchingPage = false
            isLoadingMore = false
            isLoading = false
            errorMessage = null
            val baseRaw = latestCache.rawScenes.ifEmpty { latestCache.scenes }
            rawScenes = baseRaw
            scenes = latestCache.scenes
            currentPage = latestCache.currentPage
            lastRequestedNextPage = latestCache.currentPage
            canLoadMore = latestCache.canLoadMore
            if (resolvedPerformerId.isBlank() && latestCache.resolvedPerformerId.isNotBlank()) {
                resolvedPerformerId = latestCache.resolvedPerformerId
            }
        } else {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            triggerReload()
        }
    }

    // Instant client-side studio block + search + release/JAVStash filtering & natural ordering
    val displayedScenes = remember(
        scenes,
        studioSearchQuery,
        currentSort,
        isPornhubMode,
        effectiveHideCompilations,
        effectiveHideStashCompilations,
        effectiveHideVr,
        effectiveHideUpcoming,
        settings.enableStudioFilter,
        settings.blockedStudioNames,
        settings.blockedStudioIds
    ) {
        val q = studioSearchQuery.trim()
        val filtered = scenes.filter { scene ->
            if (isPornhubMode) {
                q.isEmpty() ||
                    scene.title.contains(q, ignoreCase = true) ||
                    scene.studioName?.contains(q, ignoreCase = true) == true ||
                    scene.allPerformers.any { it.name.contains(q, ignoreCase = true) }
            } else {
                val isAllowedStudio = !viewModel.isStudioBlocked(scene.studioId, scene.studioName, settings) &&
                    !viewModel.isStudioBlocked(scene.parentStudioId, scene.parentStudioName, settings)
                val matchesStudio = q.isEmpty() ||
                    scene.studioName?.contains(q, ignoreCase = true) == true ||
                    scene.parentStudioName?.contains(q, ignoreCase = true) == true ||
                    scene.title.contains(q, ignoreCase = true)
                val matchesComp = !effectiveHideCompilations || !StashDbApiService.isCompilationScene(scene)
                val matchesStashComp = !effectiveHideStashCompilations || !StashDbApiService.isStashDbCompilationTitleScene(scene)
                val matchesVr = !effectiveHideVr || !StashDbApiService.isVrScene(scene)
                val matchesUpcoming = !effectiveHideUpcoming || !com.example.data.util.SceneReleasePolicy.isUpcomingScene(scene)
                isAllowedStudio && matchesStudio && matchesComp && matchesStashComp && matchesVr && matchesUpcoming
            }
        }
        if (isPornhubMode) {
            when (currentSort) {
                StashSceneSortMode.TITLE -> filtered.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
                StashSceneSortMode.DURATION -> filtered.sortedByDescending { it.durationSeconds ?: 0 }
                StashSceneSortMode.RELEASE_DATE_ASC -> com.example.data.util.SceneReleasePolicy.sortWithOldestFirst(filtered)
                else -> filtered
            }
        } else {
            when (currentSort) {
                StashSceneSortMode.RELEASE_DATE -> com.example.data.util.SceneReleasePolicy.sortWithReleasedFirst(filtered)
                StashSceneSortMode.RELEASE_DATE_ASC -> com.example.data.util.SceneReleasePolicy.sortWithOldestFirst(filtered)
                StashSceneSortMode.TRENDING,
                StashSceneSortMode.POPULARITY -> com.example.data.util.SceneReleasePolicy.demoteUpcomingAfterReleased(filtered)
                else -> filtered
            }
        }
    }

    val currentDisplayedScenes by rememberUpdatedState(displayedScenes)

    val gridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = displayedScenes.size + 1,
        isLoading = isLoading,
        isSearchActive = studioSearchQuery.isNotBlank(),
        resetKey = listOf(
            currentSort,
            settings.blockMalePerformers,
            effectiveHideCompilations,
            effectiveHideStashCompilations,
            effectiveHideVr,
            effectiveHideUpcoming,
            currentStudioFilterSignature
        )
    )

    LaunchedEffect(gridState.isScrollInProgress) {
        if (gridState.isScrollInProgress) {
            focusManager.clearFocus()
            if (!isFetchingPage && lastRequestedNextPage > currentPage) {
                lastRequestedNextPage = currentPage
            }
        }
    }

    // Smart infinite scroll: observe layout + updated displayedScenes state inside snapshotFlow and launch loadPage
    // in coroutineScope so setting isLoadingMore/isFetchingPage never cancels the in-flight request.
    LaunchedEffect(
        gridState,
        effectiveCacheKey,
        currentSort,
        debouncedStudioQuery,
        settings.blockMalePerformers,
        effectiveHideCompilations,
        effectiveHideStashCompilations,
        effectiveHideVr,
        effectiveHideUpcoming,
        currentStudioFilterSignature
    ) {
        snapshotFlow {
            val visibleSceneItems = gridState.layoutInfo.visibleItemsInfo.filter { info ->
                val k = info.key.toString()
                k != "profile_header" &&
                    !k.startsWith("more_skel_") &&
                    !k.startsWith("init_skel_") &&
                    !k.startsWith("loading_more_footer_")
            }
            val lastVisibleSceneIdx = visibleSceneItems.maxOfOrNull { (it.index - 1).coerceAtLeast(0) } ?: -1
            val count = currentDisplayedScenes.size
            val nextPage = currentPage + 1
            val isNearBottom = !gridState.canScrollForward || lastVisibleSceneIdx >= (count - 8).coerceAtLeast(0)
            val shouldFetchNext = canLoadMore &&
                !isLoading &&
                !isLoadingMore &&
                !isFetchingPage &&
                (count > 0 || scenes.isNotEmpty()) &&
                isNearBottom &&
                lastRequestedNextPage < nextPage
            if (shouldFetchNext) nextPage else null
        }.distinctUntilChanged().collect { nextPageToLoad ->
            if (nextPageToLoad != null && !isFetchingPage && lastRequestedNextPage < nextPageToLoad && activeLoadJob?.isActive != true) {
                lastRequestedNextPage = nextPageToLoad
                val token = activeRequestToken + 1
                activeRequestToken = token
                activeLoadJob = coroutineScope.launch {
                    loadPage(startPage = nextPageToLoad, append = true, requestToken = token)
                }
            }
        }
    }

    val scenePerformerAvatar = remember(scenes, performer.id, cleanDisplayName) {
        scenes.firstNotNullOfOrNull { scene ->
            (scene.allPerformers + scene.femalePerformers).firstOrNull { p ->
                (performer.id.isNotBlank() && p.id.equals(performer.id, ignoreCase = true)) ||
                    cleanPerformerName(p.name).equals(cleanDisplayName, ignoreCase = true)
            }?.imageUrl?.trim()?.takeIf { it.isNotEmpty() && !it.contains("sexmex", ignoreCase = true) }
        }
    }
    val immediateAvatarUrl = remember(matchedActorEntity?.imageUrl, performer.imageUrl, scenePerformerAvatar) {
        matchedActorEntity?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: performer.imageUrl?.trim()?.takeIf { it.isNotEmpty() && !it.contains("sexmex", ignoreCase = true) }
            ?: scenePerformerAvatar
    }
    LaunchedEffect(actorCacheKey, cleanDisplayName, isJavStash, isPornhubMode, immediateAvatarUrl) {
        if (!isPornhubMode && immediateAvatarUrl.isNullOrBlank() && cleanDisplayName.isNotBlank()) {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            isResolvingAvatar = true
            try {
                val apiKey = if (isJavStash) {
                    settings.javstashApiKey.ifBlank { TestDefaults.JAVSTASH_KEY }
                } else {
                    settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
                }
                resolvedAvatarUrl = StashDbApiService.resolvePerformerAvatarFromStashDb(
                    performerName = cleanDisplayName,
                    apiKey = apiKey,
                    isJavStash = isJavStash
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

    val resolvedFraming = remember(matchedActorEntity, immediateAvatarUrl, resolvedAvatarUrl) {
        com.example.data.util.ActorPhotoFraming.resolveFraming(
            savedActor = matchedActorEntity,
            fallbackImageUrl = immediateAvatarUrl ?: resolvedAvatarUrl
        )
    }
    val effectiveAvatarUrl = resolvedFraming.imageUrl
    val effectivePosX = resolvedFraming.posX
    val effectivePosY = resolvedFraming.posY
    val effectiveZoom = resolvedFraming.zoom

    val onToggleFavoriteActor: () -> Unit = {
        viewModel.toggleSaveActor(
            performer.copy(
                id = matchedActorEntity?.stashDbId ?: resolvedPerformerId.ifBlank { performer.id },
                name = effectiveDisplayName,
                imageUrl = effectiveAvatarUrl.ifBlank { performer.imageUrl },
                isJavStash = isJavStash
            )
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
                        searchQuery = studioSearchQuery,
                        onClearSearch = { studioSearchQuery = "" },
                        onCollapseSearch = { isSearchExpanded = false },
                        clearSearchOnHeaderBack = true,
                        onExitScreen = onBack
                    )
                },
                searchQuery = studioSearchQuery,
                onSearchQueryChange = { studioSearchQuery = it },
                isSearchExpanded = isSearchExpanded,
                onSearchExpandedChange = { isSearchExpanded = it },
                searchPlaceholder = if (isPornhubMode) {
                    "Search in $effectiveDisplayName..."
                } else {
                    "Search studio in $effectiveDisplayName..."
                },
                searchTestTag = "actor_screen_studio_search_input",
                onSearchSubmit = {
                    focusManager.clearFocus()
                    debouncedStudioQuery = studioSearchQuery.trim()
                },
                showBorder = false,
                actions = {
                    // Edit Button (Opens ActorDetailsDialog for favorited actors only)
                    if (isFavorited) {
                        com.example.ui.components.HeaderActionIconButton(
                            onClick = { showEditDialog = true },
                            modifier = Modifier.testTag("actor_screen_edit_button")
                        ) { iconSize, _ ->
                            Icon(
                                imageVector = appIcon(AppIconRole.EDIT),
                                contentDescription = "Edit Actor",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(iconSize)
                            )
                        }
                    }

                    // Sort & Filter Button (Opens clean BottomSheet)
                    val hasActorFilterDot = currentSort != StashSceneSortMode.RELEASE_DATE ||
                        effectiveHideCompilations ||
                        effectiveHideVr ||
                        effectiveHideUpcoming
                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier.testTag("actor_screen_sort_button"),
                        overlay = if (hasActorFilterDot) {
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
                            contentDescription = "Sort Scenes",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    com.example.ui.components.TopheadSearchActionButton(
                        isExpanded = isSearchExpanded,
                        onToggle = {
                            if (isSearchExpanded) {
                                isSearchExpanded = false
                                studioSearchQuery = ""
                            } else {
                                isSearchExpanded = true
                            }
                        },
                        contentDescription = "Search Studio",
                        testTag = "actor_screen_search_button"
                    )
                }
            )
        }
    ) { paddingValues ->
        when {
            !isLoading && displayedScenes.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    ActorProfileHeader(
                        displayName = effectiveDisplayName,
                        avatarUrl = effectiveAvatarUrl,
                        isResolvingAvatar = isResolvingAvatar,
                        posX = effectivePosX,
                        posY = effectivePosY,
                        zoom = effectiveZoom,
                        isFavorited = isFavorited,
                        onAvatarClick = { if (matchedActorEntity != null) showEditDialog = true },
                        onHeartClick = onToggleFavoriteActor,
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
                                text = if (studioSearchQuery.isNotBlank()) {
                                    if (isPornhubMode) {
                                        "No scenes found for \"$studioSearchQuery\""
                                    } else {
                                        "No scenes found for studio \"$studioSearchQuery\""
                                    }
                                } else {
                                    errorMessage ?: "No scenes found for $effectiveDisplayName"
                                },
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            if (studioSearchQuery.isNotBlank()) {
                                TextButton(onClick = { studioSearchQuery = "" }) {
                                    Text(
                                        text = if (isPornhubMode) "Clear Search" else "Clear Studio Filter",
                                        color = accent,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            } else {
                                TextButton(
                                    onClick = { triggerReload() }
                                ) {
                                    Text("Retry", color = accent, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            else -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(2),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("actor_scenes_grid"),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        item(
                            key = "profile_header",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            ActorProfileHeader(
                                displayName = effectiveDisplayName,
                                avatarUrl = effectiveAvatarUrl,
                                isResolvingAvatar = isResolvingAvatar,
                                posX = effectivePosX,
                                posY = effectivePosY,
                                zoom = effectiveZoom,
                                isFavorited = isFavorited,
                                onAvatarClick = { if (matchedActorEntity != null) showEditDialog = true },
                                onHeartClick = onToggleFavoriteActor,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (isLoading && displayedScenes.isEmpty()) {
                            items(8, key = { "init_skel_$it" }) {
                                CompactCatalogLinkCardSkeleton(
                                    isJavStash = isJavStash,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            items(displayedScenes, key = { it.id }) { scene ->
                                CompactCatalogLinkCard(
                                    scene = scene,
                                    onActorClick = { perf ->
                                        if (perf != null && !perf.id.equals(performer.id, ignoreCase = true) && !perf.name.equals(performer.name, ignoreCase = true)) {
                                            viewModel.openHomeCatalogActor(scene, perf)
                                        }
                                    },
                                    onStudioClick = {
                                        viewModel.openHomeCatalogStudio(scene)
                                    },
                                    onCardClick = {
                                        viewModel.navigateTo(ScreenState.StashSceneDetails(scene))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }

                            if (isLoadingMore) {
                                item(
                                    key = "loading_more_footer_$currentPage",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    PaginationLoadingMoreBanner(
                                        modifier = Modifier.testTag("actor_loading_more_indicator")
                                    )
                                }

                                items(2, key = { "more_skel_${currentPage}_$it" }) {
                                    CompactCatalogLinkCardSkeleton(
                                        isJavStash = isJavStash,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }

                    if (isLoading && displayedScenes.isNotEmpty()) {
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
        val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val settingsColors = rememberSettingsColors()
        val hasActiveCustomization = currentSort != StashSceneSortMode.RELEASE_DATE ||
            (isJavStash && (effectiveHideCompilations || effectiveHideVr)) ||
            effectiveHideUpcoming
        SettingsModalBottomSheet(
            title = "Sort & Filter",
            onDismissRequest = { showSortMenu = false },
            sheetState = sortSheetState,
            colors = settingsColors,
            trailingAction = if (hasActiveCustomization) {
                {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .clickable {
                                if (currentSort != StashSceneSortMode.RELEASE_DATE) {
                                    currentSort = StashSceneSortMode.RELEASE_DATE
                                    viewModel.setActorSceneSortMode(actorCacheKey, StashSceneSortMode.RELEASE_DATE)
                                }
                                viewModel.setJavHideCompilations(false)
                                viewModel.setJavHideVr(false)
                                viewModel.setHideUpcomingJavScenes(false)
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("javstash_reset_filters_button"),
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
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                GroupedCard(colors = settingsColors) {
                    StashSceneSortMode.entries.forEachIndexed { index, mode ->
                        if (index > 0) {
                            SettingsDivider(colors = settingsColors)
                        }
                        val isSelected = currentSort == mode
                        SettingsBottomSheetOptionRow(
                            title = mode.displayName,
                            selected = isSelected,
                            colors = settingsColors,
                            modifier = Modifier.testTag("actor_sort_option_${mode.name.lowercase()}"),
                            onClick = {
                                showSortMenu = false
                                if (currentSort != mode) {
                                    currentSort = mode
                                    viewModel.setActorSceneSortMode(actorCacheKey, mode)
                                }
                            }
                        )
                    }
                }

                if (isJavStash || !isPornhubMode) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (isJavStash) "JAVSTASH FILTERS" else "FILTERS",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = settingsColors.textSecondary,
                            letterSpacing = 0.7.sp,
                            modifier = Modifier.padding(horizontal = 6.dp)
                        )

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(settingsColors.cardContainer)
                        ) {
                            var hasPrevFilter = false
                            if (isJavStash) {
                                CompactSortFilterSwitchRow(
                                    title = "Hide Compilations",
                                    checked = hideJavCompilations,
                                    onCheckedChange = { viewModel.setJavHideCompilations(it) },
                                    switchTestTag = "javstash_toggle_hide_compilations",
                                    textColor = settingsColors.textPrimary
                                )
                                SettingsDivider(colors = settingsColors)
                                CompactSortFilterSwitchRow(
                                    title = "Hide VR",
                                    checked = hideJavVr,
                                    onCheckedChange = { viewModel.setJavHideVr(it) },
                                    switchTestTag = "javstash_toggle_hide_vr",
                                    textColor = settingsColors.textPrimary
                                )
                                hasPrevFilter = true
                            }

                            if (!isPornhubMode) {
                                if (hasPrevFilter) SettingsDivider(colors = settingsColors)
                                CompactSortFilterSwitchRow(
                                    title = "Hide Upcoming",
                                    checked = effectiveHideUpcoming,
                                    onCheckedChange = { viewModel.setHideUpcomingJavScenes(it) },
                                    switchTestTag = "javstash_toggle_hide_upcoming",
                                    textColor = settingsColors.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditDialog && matchedActorEntity != null) {
        val currentSavedEntity = matchedActorEntity!!
        val cleanFallbackStashDbId = resolvedPerformerId.ifBlank {
            performer.id.takeIf {
                it.isNotBlank() &&
                    !it.startsWith("sexmex:", ignoreCase = true) &&
                    !it.startsWith("http", ignoreCase = true) &&
                    !it.startsWith("actor_", ignoreCase = true)
            }.orEmpty()
        }.ifBlank { null }

        val targetEntity = currentSavedEntity.copy(
            stashDbId = currentSavedEntity.stashDbId?.takeIf { it.isNotBlank() } ?: cleanFallbackStashDbId
        )
        val effectiveIsJavStash = targetEntity.isJavStash || isJavStash

        val javApiKey = settings.javstashApiKey.ifBlank { TestDefaults.JAVSTASH_KEY }
        val stashApiKey = settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
        val activeApiKey = if (effectiveIsJavStash) javApiKey else stashApiKey

        ActorDetailsDialog(
            actor = targetEntity,
            stashDbApiKey = activeApiKey,
            existingNames = allActors.map { it.name },
            showDeleteOption = true,
            onDismiss = { showEditDialog = false },
            onSave = { updated ->
                customEditedActorId = updated.id
                viewModel.saveActor(updated)
            },
            onDeleteCascade = { idToDelete ->
                viewModel.deleteActorWithCascade(idToDelete)
                showEditDialog = false
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ActorProfileHeader(
    displayName: String,
    avatarUrl: String,
    isResolvingAvatar: Boolean,
    posX: Float,
    posY: Float,
    zoom: Float,
    isFavorited: Boolean,
    onAvatarClick: () -> Unit,
    onHeartClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val palette = LocalVaultPalette.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val isLight = isAppLightTheme()
    val circleBorderColor = if (isLight) Color.Black else Color.White

    val heartTint = palette.textPrimary

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(palette.surface)
                .clickable(enabled = isFavorited, onClick = onAvatarClick)
                .testTag("actor_profile_avatar"),
            contentAlignment = Alignment.Center
        ) {
                val cleanUrl = avatarUrl.trim()
                if (cleanUrl.isNotEmpty()) {
                    val actorMediaVersion by com.example.util.ProfileImageOptimizer.actorMediaVersion.collectAsStateWithLifecycle()
                    val actorDisplay = remember(cleanUrl, posX, posY, zoom, actorMediaVersion, context) {
                        com.example.util.ProfileImageOptimizer.resolveActorDisplay(
                            context = context,
                            rawUrl = cleanUrl,
                            posX = posX,
                            posY = posY,
                            zoom = zoom,
                            sizePx = 256,
                            memoryKeySuffix = "256"
                        )
                    }
                    val painter = rememberAsyncImagePainter(model = actorDisplay.request)
                    val painterState = painter.state
                    val isPainterLoading = painterState is AsyncImagePainter.State.Loading
                    val isPainterError = painterState is AsyncImagePainter.State.Error
                    val isPainterSuccess = painterState is AsyncImagePainter.State.Success
                    val wasCacheHit = (painterState as? AsyncImagePainter.State.Success)
                        ?.result?.dataSource == coil.decode.DataSource.MEMORY_CACHE
                    val avatarReveal = com.example.ui.components.rememberSceneCoverRevealState(
                        isImageLoaded = isPainterSuccess,
                        isImageError = isPainterError,
                        wasMemoryCacheHit = wasCacheHit,
                        label = "actor_avatar_reveal"
                    )

                    if (avatarReveal.alpha < 0.99f && !isPainterError) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = (1f - avatarReveal.alpha).coerceIn(0f, 1f) }
                                .background(palette.cardBg)
                                .sharedShimmerBackground()
                        )
                    }

                    if (!isPainterError) {
                        Image(
                            painter = painter,
                            contentDescription = displayName,
                            contentScale = ContentScale.Crop,
                            alignment = BiasAlignment(actorDisplay.biasX, actorDisplay.biasY),
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = avatarReveal.alpha
                                    scaleX = avatarReveal.scale
                                    scaleY = avatarReveal.scale
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
                                }
                                .privacyImageBlur(isBetaTest)
                                .applyActorZoomAndPan(actorDisplay.zoom, actorDisplay.biasX, actorDisplay.biasY)
                        )

                        if (isBetaTest && !isPainterLoading) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(PrivacyScrim)
                            )
                        }
                    } else {
                        Icon(
                            imageVector = appIcon(AppIconRole.ACTOR),
                            contentDescription = null,
                            tint = palette.textSecondary.copy(alpha = 0.85f),
                            modifier = Modifier.size(32.dp)
                        )
                    }
                } else if (isResolvingAvatar) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.cardBg)
                            .sharedShimmerBackground()
                    )
                } else {
                    Icon(
                        imageVector = appIcon(AppIconRole.ACTOR),
                        contentDescription = null,
                        tint = palette.textSecondary.copy(alpha = 0.85f),
                        modifier = Modifier.size(32.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(1.75.dp, circleBorderColor, CircleShape)
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .combinedClickable(
                        onClick = {},
                        onLongClickLabel = "Copy actor name",
                        onLongClick = {
                            com.example.ui.components.copyProfileNameToClipboard(
                                context = context,
                                haptic = haptic,
                                label = "Actor Name",
                                rawName = displayName
                            )
                        }
                    )
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .testTag("actor_profile_name"),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = displayName,
                    color = palette.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            IconButton(
                onClick = onHeartClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("actor_screen_heart_button")
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.HEART, isActive = isFavorited),
                    contentDescription = if (isFavorited) "Remove Actor from Saved" else "Save Actor Catalog",
                    tint = heartTint,
                    modifier = Modifier.size(25.dp)
                )
            }
    }
}

@Composable
internal fun CompactSortFilterSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTestTag: String,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        AppSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(switchTestTag)
        )
    }
}

@Composable
internal fun PaginationLoadingMoreBanner(
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = palette.cardBg,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.38f)),
            tonalElevation = 2.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = accent,
                    strokeWidth = 2.2.dp
                )
                Text(
                    text = "Loading more results...",
                    color = palette.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

