package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.example.R
import com.example.data.TestDefaults
import com.example.data.local.entity.StudioEntity
import com.example.data.local.entity.normalizeStudioConfigKey
import com.example.data.local.entity.parseStudioLogoConfigs
import com.example.network.SexMexScraper
import com.example.network.StashDbApiService
import com.example.network.StashSceneSortMode
import com.example.network.StashStudioRef
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.AppTophead
import com.example.ui.components.GroupedCard
import com.example.ui.components.NavIconType
import com.example.ui.components.PrivacyScrim
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.StudioDetailsDialog
import com.example.ui.components.StudioLogoBackgroundDialog
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberResolvedStudioCircleBackground
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val STUDIO_STASH_UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/**
 * Dedicated Studio scenes screen navigated from Home / Details.
 * Displays studio scenes in a 2-column grid (2 results per row),
 * with StashDB's 7 sort modes and a search bar to filter/search by Performer.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(
    viewModel: MainViewModel,
    studioId: String?,
    studioName: String,
    isJavStash: Boolean = false,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val settings by viewModel.settings.collectAsStateWithLifecycle()

    val allStudios by viewModel.allStudios.collectAsStateWithLifecycle()
    val displayStudioTitle = studioName.trim().ifBlank { "Studio" }

    val effectiveIsJavStash = remember(isJavStash, allStudios, studioId, studioName) {
        if (isJavStash) {
            true
        } else {
            val sId = studioId?.trim().orEmpty()
            val rawName = studioName.trim()
            allStudios.any { studio ->
                studio.isJavStash && (
                    studio.name.trim().equals(rawName, ignoreCase = true) ||
                        (sId.isNotBlank() && studio.stashDbId == sId) ||
                        (sId.isNotBlank() && studio.id == sId)
                    )
            }
        }
    }
    val hideJavCompilations by viewModel.hideJavCompilations.collectAsStateWithLifecycle()
    val hideJavVr by viewModel.hideJavVr.collectAsStateWithLifecycle()
    val effectiveHideCompilations = effectiveIsJavStash && hideJavCompilations
    val effectiveHideStashCompilations = !effectiveIsJavStash && settings.hideStashCompilations
    val effectiveHideVr = effectiveIsJavStash && hideJavVr
    val effectiveHideUpcoming = settings.hideUpcomingJavScenes
    val currentStudioFilterSignature = remember(
        settings.enableStudioFilter,
        settings.blockedStudioNames,
        settings.blockedStudioIds
    ) {
        viewModel.buildStudioFilterSignature(settings)
    }

    val screenKey = remember(studioId, studioName, effectiveIsJavStash) {
        "${if (effectiveIsJavStash) "jav" else "stash"}_${studioId.orEmpty().trim()}_${studioName.trim().lowercase()}"
    }
    val scrollKey = remember(screenKey) { "studio_screen_grid_$screenKey" }

    var customEditedStudioId by rememberSaveable(screenKey) { mutableStateOf<String?>(null) }

    val matchedStudioEntity by remember(allStudios, displayStudioTitle, studioId, studioName, effectiveIsJavStash, customEditedStudioId) {
        derivedStateOf {
            val sId = studioId?.trim().orEmpty()
            val rawName = studioName.trim()
            allStudios.firstOrNull { studio ->
                (customEditedStudioId != null && studio.id == customEditedStudioId) ||
                    (studio.isJavStash == effectiveIsJavStash && (
                        (sId.isNotBlank() &&
                            !sId.equals("sexmex", ignoreCase = true) &&
                            !studio.stashDbId.isNullOrBlank() &&
                            studio.stashDbId == sId) ||
                            (sId.isNotBlank() && studio.id.isNotBlank() && studio.id == sId) ||
                            studio.name.trim().equals(displayStudioTitle, ignoreCase = true) ||
                            studio.name.trim().equals(rawName, ignoreCase = true)
                        ))
            }
        }
    }
    val isFavorited = matchedStudioEntity != null
    val effectiveStudioTitle = matchedStudioEntity?.name?.trim()?.takeIf { it.isNotEmpty() } ?: displayStudioTitle

    var performerSearchQuery by rememberSaveable(screenKey) { mutableStateOf("") }
    var debouncedPerformerQuery by remember(screenKey) { mutableStateOf(performerSearchQuery.trim()) }
    var isSearchExpanded by rememberSaveable(screenKey) { mutableStateOf(performerSearchQuery.isNotEmpty()) }
    val effectiveCacheKey = remember(screenKey, debouncedPerformerQuery) {
        if (debouncedPerformerQuery.isBlank()) screenKey else "${screenKey}__q_${debouncedPerformerQuery.lowercase()}"
    }
    val baseCache = remember(screenKey) { viewModel.getStudioScreenCache(screenKey) }
    val initialCache = remember(effectiveCacheKey) { viewModel.getStudioScreenCache(effectiveCacheKey) }

    var currentSort by rememberSaveable(screenKey) {
        mutableStateOf(
            baseCache?.sortMode ?: viewModel.getStudioPreferredSortMode(screenKey)
        )
    }
    var showSortMenu by remember(screenKey) { mutableStateOf(false) }
    var showBlockConfirmDialog by remember(screenKey) { mutableStateOf(false) }
    var showEditDialog by remember(screenKey) { mutableStateOf(false) }
    var showBgGradientDialog by remember(screenKey) { mutableStateOf(false) }

    var resolvedStudioId by remember(screenKey) {
        val cachedId = initialCache?.resolvedStudioId.orEmpty().ifBlank { baseCache?.resolvedStudioId.orEmpty() }
        if (cachedId.isNotBlank()) {
            mutableStateOf(cachedId)
        } else {
            val rawId = studioId?.trim().orEmpty()
            val isStashUuid = rawId.isNotEmpty() &&
                !rawId.equals("sexmex", ignoreCase = true) &&
                !rawId.equals("pornhub", ignoreCase = true) &&
                !rawId.startsWith("http", ignoreCase = true) &&
                !rawId.startsWith("studio_", ignoreCase = true) &&
                (rawId.matches(STUDIO_STASH_UUID_REGEX) || rawId.length >= 32)
            mutableStateOf(if (isStashUuid) rawId else "")
        }
    }
    var resolvedChildIds by remember(screenKey) { mutableStateOf(initialCache?.resolvedChildIds ?: baseCache?.resolvedChildIds) }
    val isStashOrJavHierarchyEligible = remember(displayStudioTitle, studioId) {
        val rawId = studioId?.trim().orEmpty()
        !displayStudioTitle.equals("SexMex", ignoreCase = true) &&
            !rawId.equals("sexmex", ignoreCase = true) &&
            !rawId.equals("pornhub", ignoreCase = true) &&
            !rawId.equals("xhamster", ignoreCase = true)
    }
    var parentStudioId by remember(screenKey) { mutableStateOf(initialCache?.parentStudioId ?: baseCache?.parentStudioId) }
    var parentStudioName by remember(screenKey) { mutableStateOf(initialCache?.parentStudioName ?: baseCache?.parentStudioName) }
    var parentStudioLogoUrl by remember(screenKey) { mutableStateOf(initialCache?.parentStudioLogoUrl ?: baseCache?.parentStudioLogoUrl) }
    var subStudiosList by remember(screenKey) { mutableStateOf(initialCache?.subStudios ?: baseCache?.subStudios ?: emptyList()) }
    val visibleSubStudios = remember(
        subStudiosList,
        settings.enableStudioFilter,
        settings.blockedStudioIds,
        settings.blockedStudioNames
    ) {
        subStudiosList.filterNot { sub ->
            viewModel.isStudioBlocked(sub.id, sub.name, settings)
        }
    }
    val blockedChildStudioIds = remember(
        subStudiosList,
        settings.enableStudioFilter,
        settings.blockedStudioIds,
        settings.blockedStudioNames
    ) {
        if (!settings.enableStudioFilter) {
            emptySet()
        } else {
            subStudiosList
                .filter { viewModel.isStudioBlocked(it.id, it.name, settings) }
                .mapTo(HashSet()) { it.id }
        }
    }

    var rawScenes by remember(screenKey) {
        mutableStateOf(initialCache?.let { it.rawScenes.ifEmpty { it.scenes } } ?: emptyList())
    }
    var scenes by remember(screenKey) {
        mutableStateOf(
            (initialCache?.scenes ?: emptyList()).filterNot { scene ->
                viewModel.isStudioBlocked(scene.studioId, scene.studioName, settings) ||
                    viewModel.isStudioBlocked(scene.parentStudioId, scene.parentStudioName, settings) ||
                    (effectiveHideStashCompilations && StashDbApiService.isStashDbCompilationTitleScene(scene))
            }
        )
    }
    var isLoading by remember(screenKey) {
        mutableStateOf(initialCache == null || (!initialCache.hasLoadedSuccessfully && scenes.isEmpty()))
    }
    var isLoadingMore by remember(screenKey) { mutableStateOf(false) }
    var isFetchingPage by remember(screenKey) { mutableStateOf(false) }
    var activeLoadJob by remember(screenKey) { mutableStateOf<Job?>(null) }
    var activeRequestToken by remember(screenKey) { mutableIntStateOf(0) }
    var currentPage by remember(screenKey) { mutableIntStateOf(initialCache?.currentPage ?: 1) }
    var canLoadMore by remember(screenKey) { mutableStateOf(initialCache?.canLoadMore ?: false) }
    var errorMessage by remember(screenKey) { mutableStateOf<String?>(null) }
    var resolvedLogoUrl by remember(screenKey) { mutableStateOf<String?>(null) }
    var isResolvingLogo by remember(screenKey) { mutableStateOf(false) }

    DisposableEffect(screenKey) {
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
            searchQuery = performerSearchQuery,
            onClearSearch = { performerSearchQuery = "" },
            onCollapseSearch = { isSearchExpanded = false },
            clearSearchOnHeaderBack = false,
            onExitScreen = onBack
        )
    }

    LaunchedEffect(performerSearchQuery) {
        if (performerSearchQuery.isBlank()) {
            debouncedPerformerQuery = ""
        } else if (performerSearchQuery.trim() != debouncedPerformerQuery) {
            delay(350L)
            debouncedPerformerQuery = performerSearchQuery.trim()
        }
    }

    var lastRequestedNextPage by remember(
        effectiveCacheKey,
        currentSort,
        debouncedPerformerQuery,
        settings.blockMalePerformers,
        effectiveHideCompilations,
        effectiveHideStashCompilations,
        effectiveHideVr,
        effectiveHideUpcoming,
        currentStudioFilterSignature
    ) {
        mutableIntStateOf(viewModel.getStudioScreenCache(effectiveCacheKey)?.currentPage ?: 1)
    }

    suspend fun loadPage(startPage: Int, append: Boolean, requestToken: Int) {
        val apiKey = if (effectiveIsJavStash) {
            settings.javstashApiKey.ifBlank { TestDefaults.JAVSTASH_KEY }
        } else {
            settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
        }
        var appendFailed = false
        isFetchingPage = true
        if (append) {
            isLoadingMore = true
        } else {
            isLoading = true
            errorMessage = null
            lastRequestedNextPage = 1
        }

        try {
            var targetId = resolvedStudioId
            if (targetId.isBlank() && studioName.isNotBlank()) {
                val studiosRes = StashDbApiService.searchStudios(
                    query = studioName.trim(),
                    apiKey = apiKey,
                    isJavStash = effectiveIsJavStash
                ).getOrNull()
                currentCoroutineContext().ensureActive()
                if (requestToken != activeRequestToken) return
                val matched = studiosRes?.firstOrNull {
                    it.name.equals(studioName.trim(), ignoreCase = true)
                } ?: studiosRes?.firstOrNull()
                if (matched != null) {
                    targetId = matched.id
                    resolvedStudioId = matched.id
                    resolvedChildIds = matched.childIds
                    if (resolvedLogoUrl.isNullOrBlank() && !matched.logoUrl.isNullOrBlank()) {
                        resolvedLogoUrl = matched.logoUrl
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
                val localPerfQuery = performerSearchQuery.trim()

                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (requestToken != activeRequestToken) return

                    val res = StashDbApiService.queryStudioScenesWithPerformerFilter(
                        studioId = targetId,
                        performerQuery = debouncedPerformerQuery,
                        apiKey = apiKey,
                        page = pageToFetch,
                        perPage = 24,
                        providedChildIds = resolvedChildIds,
                        blockMalePerformers = settings.blockMalePerformers,
                        sortMode = currentSort,
                        isJavStash = effectiveIsJavStash,
                        excludedStudioIds = blockedChildStudioIds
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
                        viewModel.putStudioScreenCache(
                            effectiveCacheKey,
                            MainViewModel.StudioScreenCacheEntry(
                                resolvedStudioId = targetId,
                                resolvedChildIds = resolvedChildIds,
                                scenes = accumulatedScenes,
                                rawScenes = storedRawScenes,
                                currentPage = pageToFetch,
                                canLoadMore = updatedCanLoadMore,
                                sortMode = currentSort,
                                performerQuery = debouncedPerformerQuery,
                                blockMalePerformers = settings.blockMalePerformers,
                                hideCompilations = effectiveHideCompilations,
                                hideStashCompilations = effectiveHideStashCompilations,
                                hideVr = effectiveHideVr,
                                hideUpcoming = effectiveHideUpcoming,
                                studioFilterSignature = currentStudioFilterSignature,
                                parentStudioId = parentStudioId,
                                parentStudioName = parentStudioName,
                                parentStudioLogoUrl = parentStudioLogoUrl,
                                subStudios = subStudiosList,
                                isJavStash = effectiveIsJavStash,
                                hasLoadedSuccessfully = true
                            )
                        )

                        val visibleAccumulatedCount = accumulatedScenes.count { scene ->
                            val matchesPerf = localPerfQuery.isEmpty() ||
                                (if (settings.blockMalePerformers) scene.femalePerformers else scene.allPerformers.ifEmpty { scene.femalePerformers })
                                    .any { it.name.contains(localPerfQuery, ignoreCase = true) } ||
                                scene.title.contains(localPerfQuery, ignoreCase = true)
                            val matchesComp = !effectiveHideCompilations || !StashDbApiService.isCompilationScene(scene)
                            val matchesStashComp = !effectiveHideStashCompilations || !StashDbApiService.isStashDbCompilationTitleScene(scene)
                            val matchesVr = !effectiveHideVr || !StashDbApiService.isVrScene(scene)
                            val matchesUpcoming = !effectiveHideUpcoming || !com.example.data.util.SceneReleasePolicy.isUpcomingScene(scene)
                            matchesPerf && matchesComp && matchesStashComp && matchesVr && matchesUpcoming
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
                            errorMessage = res.exceptionOrNull()?.message ?: "Failed to load studio scenes"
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
                    errorMessage = if (effectiveIsJavStash) "Studio not found on JAVStash" else "Studio not found on StashDB"
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (append) {
                appendFailed = true
            } else if (requestToken == activeRequestToken) {
                errorMessage = e.message ?: "Failed to load studio scenes"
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

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(screenKey, currentStudioFilterSignature, effectiveHideStashCompilations) {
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

    LaunchedEffect(
        effectiveCacheKey,
        currentSort,
        debouncedPerformerQuery,
        settings.blockMalePerformers,
        effectiveHideCompilations,
        effectiveHideStashCompilations,
        effectiveHideVr,
        effectiveHideUpcoming,
        currentStudioFilterSignature
    ) {
        val latestCache = viewModel.getStudioScreenCache(effectiveCacheKey)
        val isCacheValid = latestCache != null &&
            (latestCache.hasLoadedSuccessfully || latestCache.scenes.isNotEmpty()) &&
            latestCache.sortMode == currentSort &&
            latestCache.performerQuery == debouncedPerformerQuery &&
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
            if (resolvedStudioId.isBlank() && latestCache.resolvedStudioId.isNotBlank()) {
                resolvedStudioId = latestCache.resolvedStudioId
            }
            if (resolvedChildIds == null && latestCache.resolvedChildIds != null) {
                resolvedChildIds = latestCache.resolvedChildIds
            }
            if (parentStudioName == null && latestCache.parentStudioName != null) {
                parentStudioId = latestCache.parentStudioId
                parentStudioName = latestCache.parentStudioName
                parentStudioLogoUrl = latestCache.parentStudioLogoUrl
            }
            if (subStudiosList.isEmpty() && latestCache.subStudios.isNotEmpty()) {
                subStudiosList = latestCache.subStudios
            }
        } else {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            triggerReload()
        }
    }

    LaunchedEffect(screenKey, isStashOrJavHierarchyEligible, effectiveIsJavStash, resolvedStudioId, displayStudioTitle) {
        if (!isStashOrJavHierarchyEligible) return@LaunchedEffect

        val applyResolvedStudioHierarchy: (com.example.network.StashStudio) -> Unit = { details ->
            if (resolvedStudioId.isBlank() && details.id.isNotBlank()) {
                resolvedStudioId = details.id
            }
            if (resolvedChildIds == null && details.childIds.isNotEmpty()) {
                resolvedChildIds = details.childIds
            }
            if (resolvedLogoUrl.isNullOrBlank() && !details.logoUrl.isNullOrBlank()) {
                resolvedLogoUrl = details.logoUrl
            }
            parentStudioId = details.parentId
            parentStudioName = details.parentName
            parentStudioLogoUrl = details.parentLogoUrl
            subStudiosList = details.childStudios
            listOf(screenKey, effectiveCacheKey).distinct().forEach { cacheKey ->
                viewModel.getStudioScreenCache(cacheKey)?.let { cached ->
                    viewModel.putStudioScreenCache(
                        cacheKey,
                        cached.copy(
                            resolvedStudioId = cached.resolvedStudioId.ifBlank { details.id },
                            resolvedChildIds = cached.resolvedChildIds ?: details.childIds,
                            parentStudioId = details.parentId,
                            parentStudioName = details.parentName,
                            parentStudioLogoUrl = details.parentLogoUrl,
                            subStudios = details.childStudios
                        )
                    )
                }
            }
        }

        val cachedDetail = resolvedStudioId.takeIf { it.isNotBlank() }?.let {
            StashDbApiService.getCachedStudioDetail(it, isJavStash = effectiveIsJavStash)
        }
        if (cachedDetail != null) {
            applyResolvedStudioHierarchy(cachedDetail)
        } else if (parentStudioName == null && subStudiosList.isEmpty()) {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            val apiKey = if (effectiveIsJavStash) {
                settings.javstashApiKey.ifBlank { TestDefaults.JAVSTASH_KEY }
            } else {
                settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
            }
            val details = try {
                StashDbApiService.resolveStudioHierarchy(
                    studioId = resolvedStudioId.ifBlank { studioId },
                    studioName = displayStudioTitle,
                    apiKey = apiKey,
                    isJavStash = effectiveIsJavStash
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                null
            }
            if (details != null) {
                applyResolvedStudioHierarchy(details)
            }
        }
    }

    // Instant client-side performer, release-visibility & JAVStash filtering + released-first ordering
    val displayedScenes = remember(
        scenes,
        performerSearchQuery,
        currentSort,
        settings.blockMalePerformers,
        effectiveHideCompilations,
        effectiveHideStashCompilations,
        effectiveHideVr,
        effectiveHideUpcoming,
        settings.enableStudioFilter,
        settings.blockedStudioNames,
        settings.blockedStudioIds
    ) {
        val q = performerSearchQuery.trim()
        val filtered = scenes.filter { scene ->
            val isAllowedStudio = !viewModel.isStudioBlocked(scene.studioId, scene.studioName, settings) &&
                !viewModel.isStudioBlocked(scene.parentStudioId, scene.parentStudioName, settings)
            val matchesComp = !effectiveHideCompilations || !StashDbApiService.isCompilationScene(scene)
            val matchesStashComp = !effectiveHideStashCompilations || !StashDbApiService.isStashDbCompilationTitleScene(scene)
            val matchesVr = !effectiveHideVr || !StashDbApiService.isVrScene(scene)
            val matchesUpcoming = !effectiveHideUpcoming || !com.example.data.util.SceneReleasePolicy.isUpcomingScene(scene)
            val matchesPerformer = q.isEmpty() || run {
                val searchablePerformers = if (settings.blockMalePerformers) {
                    scene.femalePerformers
                } else {
                    scene.allPerformers.ifEmpty { scene.femalePerformers }
                }
                searchablePerformers.any { it.name.contains(q, ignoreCase = true) } ||
                    scene.title.contains(q, ignoreCase = true)
            }
            isAllowedStudio && matchesComp && matchesStashComp && matchesVr && matchesUpcoming && matchesPerformer
        }
        when (currentSort) {
            StashSceneSortMode.RELEASE_DATE -> com.example.data.util.SceneReleasePolicy.sortWithReleasedFirst(filtered)
            StashSceneSortMode.RELEASE_DATE_ASC -> com.example.data.util.SceneReleasePolicy.sortWithOldestFirst(filtered)
            StashSceneSortMode.TRENDING,
            StashSceneSortMode.POPULARITY -> com.example.data.util.SceneReleasePolicy.demoteUpcomingAfterReleased(filtered)
            else -> filtered
        }
    }

    val currentDisplayedScenes by rememberUpdatedState(displayedScenes)

    val gridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = displayedScenes.size + 1,
        isLoading = isLoading,
        isSearchActive = performerSearchQuery.isNotBlank(),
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
        debouncedPerformerQuery,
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

    val sceneStudioLogo = remember(scenes) {
        scenes.firstNotNullOfOrNull { it.studioLogo?.trim()?.takeIf(String::isNotEmpty) }
    }
    val cachedStudioLogo = remember(effectiveStudioTitle, displayStudioTitle) {
        StashDbApiService.getCachedStudioLogo(effectiveStudioTitle)
            ?: StashDbApiService.getCachedStudioLogo(displayStudioTitle)
    }
    val immediateLogoUrl = remember(
        matchedStudioEntity?.logoUrl,
        matchedStudioEntity?.imageUrl,
        cachedStudioLogo,
        sceneStudioLogo,
        effectiveStudioTitle,
        displayStudioTitle
    ) {
        matchedStudioEntity?.logoUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: matchedStudioEntity?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: cachedStudioLogo
            ?: sceneStudioLogo
            ?: if (effectiveStudioTitle.equals("SexMex", ignoreCase = true) || displayStudioTitle.equals("SexMex", ignoreCase = true)) {
                SexMexScraper.SEXMEX_LOGO_URL
            } else {
                null
            }
    }

    LaunchedEffect(screenKey, displayStudioTitle, effectiveIsJavStash, immediateLogoUrl) {
        if (immediateLogoUrl.isNullOrBlank() && displayStudioTitle.isNotBlank()) {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            isResolvingLogo = true
            try {
                val apiKey = if (effectiveIsJavStash) {
                    settings.javstashApiKey.ifBlank { TestDefaults.JAVSTASH_KEY }
                } else {
                    settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
                }
                resolvedLogoUrl = StashDbApiService.resolveStudioLogoFromStashDb(
                    studioName = displayStudioTitle,
                    apiKey = apiKey,
                    isJavStash = effectiveIsJavStash
                )
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            } finally {
                isResolvingLogo = false
            }
        } else {
            isResolvingLogo = false
        }
    }

    val effectiveLogoUrl = immediateLogoUrl ?: resolvedLogoUrl.orEmpty()
    val studioLogoConfigs = remember(settings.studioLogoConfigsJson) {
        parseStudioLogoConfigs(settings.studioLogoConfigsJson)
    }
    val manualBgHex = remember(
        matchedStudioEntity?.logoBgColor,
        studioLogoConfigs,
        effectiveStudioTitle,
        displayStudioTitle
    ) {
        matchedStudioEntity?.logoBgColor?.trim()?.takeIf { it.isNotEmpty() }
            ?: studioLogoConfigs[normalizeStudioConfigKey(effectiveStudioTitle)]?.circleBgColorHex?.trim()?.takeIf { it.isNotEmpty() }
            ?: studioLogoConfigs[normalizeStudioConfigKey(displayStudioTitle)]?.circleBgColorHex?.trim()?.takeIf { it.isNotEmpty() }
    }
    val isSexMexFallback = effectiveLogoUrl.isBlank() && effectiveStudioTitle.equals("SexMex", ignoreCase = true)
    val bgResolution = rememberResolvedStudioCircleBackground(
        logoUrl = effectiveLogoUrl,
        fallbackDrawableRes = if (isSexMexFallback) R.drawable.ic_sexmex else null,
        manualBgColorHex = manualBgHex
    )
    val studioBgColor = bgResolution.color
    val onToggleFavoriteStudio: () -> Unit = {
        viewModel.toggleSaveStudio(
            studioId = matchedStudioEntity?.stashDbId ?: resolvedStudioId.ifBlank { studioId },
            studioName = effectiveStudioTitle,
            studioLogo = effectiveLogoUrl.ifBlank { null },
            isJavStash = effectiveIsJavStash
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            AppTophead(
                title = "Studio Scene",
                customTitleContent = {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .combinedClickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showBlockConfirmDialog = true
                                }
                            )
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(vertical = 4.dp, horizontal = 2.dp)
                            .testTag("studio_screen_header_title"),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = "Studio Scene",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.5).sp
                            ),
                            color = palette.textPrimary
                        )
                    }
                },
                navIconType = NavIconType.BACK,
                onNavClick = {
                    com.example.ui.components.handleScreenBack(
                        hasActiveOverlay = false,
                        onDismissOverlay = {},
                        isSearchExpanded = isSearchExpanded,
                        searchQuery = performerSearchQuery,
                        onClearSearch = { performerSearchQuery = "" },
                        onCollapseSearch = { isSearchExpanded = false },
                        clearSearchOnHeaderBack = true,
                        onExitScreen = onBack
                    )
                },
                searchQuery = performerSearchQuery,
                onSearchQueryChange = { performerSearchQuery = it },
                isSearchExpanded = isSearchExpanded,
                onSearchExpandedChange = { isSearchExpanded = it },
                searchPlaceholder = "Search performer in $effectiveStudioTitle...",
                searchTestTag = "studio_screen_performer_search_input",
                onSearchSubmit = {
                    focusManager.clearFocus()
                    debouncedPerformerQuery = performerSearchQuery.trim()
                },
                showBorder = false,
                actions = {
                    // Edit Button (Opens StudioDetailsDialog for studio name/logo/background customization)
                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { showEditDialog = true },
                        modifier = Modifier.testTag("studio_screen_edit_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.EDIT),
                            contentDescription = "Edit Studio",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    // Sort & Filter Button (Opens clean BottomSheet)
                    val hasStudioFilterDot = currentSort != StashSceneSortMode.RELEASE_DATE ||
                        effectiveHideCompilations ||
                        effectiveHideVr ||
                        effectiveHideUpcoming
                    com.example.ui.components.HeaderActionIconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier.testTag("studio_screen_sort_button"),
                        overlay = if (hasStudioFilterDot) {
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
                                performerSearchQuery = ""
                            } else {
                                isSearchExpanded = true
                            }
                        },
                        contentDescription = "Search Performer",
                        testTag = "studio_screen_search_button"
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
                    StudioProfileHeader(
                        displayName = effectiveStudioTitle,
                        logoUrl = effectiveLogoUrl,
                        logoBgColor = studioBgColor,
                        isResolvingLogo = isResolvingLogo,
                        isFavorited = isFavorited,
                        parentStudioName = if (isStashOrJavHierarchyEligible) parentStudioName else null,
                        subStudiosCount = if (isStashOrJavHierarchyEligible) visibleSubStudios.size else 0,
                        onParentStudioClick = {
                            val pName = parentStudioName?.trim().orEmpty()
                            if (pName.isNotEmpty()) {
                                viewModel.navigateTo(
                                    ScreenState.HomeStudio(
                                        studioId = parentStudioId,
                                        studioName = pName,
                                        isJavStash = effectiveIsJavStash
                                    )
                                )
                            }
                        },
                        onSubStudiosClick = {
                            if (visibleSubStudios.isNotEmpty()) {
                                viewModel.navigateTo(
                                    ScreenState.SubStudios(
                                        parentStudioId = resolvedStudioId.ifBlank { studioId },
                                        parentStudioName = effectiveStudioTitle,
                                        isJavStash = effectiveIsJavStash,
                                        preloadedSubStudios = visibleSubStudios
                                    )
                                )
                            }
                        },
                        onLogoClick = { showBlockConfirmDialog = true },
                        onLogoLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            showBgGradientDialog = true
                        },
                        onNameLongClick = {
                            com.example.ui.components.copyProfileNameToClipboard(
                                context = context,
                                haptic = haptic,
                                label = "Studio Name",
                                rawName = effectiveStudioTitle
                            )
                        },
                        onHeartClick = onToggleFavoriteStudio,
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
                                text = if (performerSearchQuery.isNotBlank()) {
                                    "No scenes found for performer \"$performerSearchQuery\""
                                } else {
                                    errorMessage ?: "No scenes found for $effectiveStudioTitle"
                                },
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            if (performerSearchQuery.isNotBlank()) {
                                TextButton(onClick = { performerSearchQuery = "" }) {
                                    Text("Clear Performer Filter", color = accent, fontWeight = FontWeight.Bold)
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
                            .testTag("studio_scenes_grid"),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 120.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        item(
                            key = "profile_header",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            StudioProfileHeader(
                                displayName = effectiveStudioTitle,
                                logoUrl = effectiveLogoUrl,
                                logoBgColor = studioBgColor,
                                isResolvingLogo = isResolvingLogo,
                                isFavorited = isFavorited,
                                parentStudioName = if (isStashOrJavHierarchyEligible) parentStudioName else null,
                                subStudiosCount = if (isStashOrJavHierarchyEligible) visibleSubStudios.size else 0,
                                onParentStudioClick = {
                                    val pName = parentStudioName?.trim().orEmpty()
                                    if (pName.isNotEmpty()) {
                                        viewModel.navigateTo(
                                            ScreenState.HomeStudio(
                                                studioId = parentStudioId,
                                                studioName = pName,
                                                isJavStash = effectiveIsJavStash
                                            )
                                        )
                                    }
                                },
                                onSubStudiosClick = {
                                    if (visibleSubStudios.isNotEmpty()) {
                                        viewModel.navigateTo(
                                            ScreenState.SubStudios(
                                                parentStudioId = resolvedStudioId.ifBlank { studioId },
                                                parentStudioName = effectiveStudioTitle,
                                                isJavStash = effectiveIsJavStash,
                                                preloadedSubStudios = visibleSubStudios
                                            )
                                        )
                                    }
                                },
                                onLogoClick = { showBlockConfirmDialog = true },
                                onLogoLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showBgGradientDialog = true
                                },
                                onNameLongClick = {
                                    com.example.ui.components.copyProfileNameToClipboard(
                                        context = context,
                                        haptic = haptic,
                                        label = "Studio Name",
                                        rawName = effectiveStudioTitle
                                    )
                                },
                                onHeartClick = onToggleFavoriteStudio,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (isLoading && displayedScenes.isEmpty()) {
                            items(8, key = { "init_skel_$it" }) {
                                CompactCatalogLinkCardSkeleton(
                                    isJavStash = effectiveIsJavStash,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        } else {
                            items(displayedScenes, key = { it.id }) { scene ->
                                CompactCatalogLinkCard(
                                    scene = scene,
                                    onActorClick = { perf ->
                                        viewModel.openHomeCatalogActor(scene, perf)
                                    },
                                    onStudioClick = {
                                        if (!scene.studioName.isNullOrBlank() &&
                                            !scene.studioName.equals(effectiveStudioTitle, ignoreCase = true) &&
                                            !scene.studioName.equals(studioName, ignoreCase = true)
                                        ) {
                                            viewModel.openHomeCatalogStudio(scene)
                                        }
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
                                        modifier = Modifier.testTag("studio_loading_more_indicator")
                                    )
                                }

                                items(2, key = { "more_skel_${currentPage}_$it" }) {
                                    CompactCatalogLinkCardSkeleton(
                                        isJavStash = effectiveIsJavStash,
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

    if (showBlockConfirmDialog) {
        com.example.ui.components.SettingsConfirmBottomSheet(
            title = "Block $effectiveStudioTitle?",
            subtitle = "Hidden from all feeds",
            message = "Are you sure you want to permanently block \"$effectiveStudioTitle\"? All scenes from this studio will be hidden from your feeds.",
            confirmLabel = "Block Studio",
            cancelLabel = "Cancel",
            isDanger = true,
            iconRole = AppIconRole.STUDIO,
            cancelTestTag = "studio_cancel_block_button",
            confirmTestTag = "studio_confirm_block_button",
            onConfirm = {
                viewModel.blockStudio(
                    studioId = resolvedStudioId.ifBlank { studioId },
                    studioName = effectiveStudioTitle
                )
                showBlockConfirmDialog = false
                Toast.makeText(context, "$effectiveStudioTitle permanently blocked", Toast.LENGTH_SHORT).show()
                onBack()
            },
            onDismissRequest = { showBlockConfirmDialog = false }
        )
    }

    if (showEditDialog) {
        val currentSavedEntity = matchedStudioEntity
        val fallbackDraftEntity = remember(
            studioId,
            resolvedStudioId,
            displayStudioTitle,
            effectiveLogoUrl,
            manualBgHex,
            effectiveIsJavStash
        ) {
            val cleanStashDbId = resolvedStudioId.ifBlank {
                studioId?.takeIf {
                    it.isNotBlank() &&
                        !it.equals("sexmex", ignoreCase = true) &&
                        !it.startsWith("http", ignoreCase = true)
                }.orEmpty()
            }.ifBlank { null }
            StudioEntity(
                id = UUID.randomUUID().toString(),
                stashDbId = cleanStashDbId,
                name = displayStudioTitle,
                imageUrl = effectiveLogoUrl.ifBlank { null },
                logoUrl = effectiveLogoUrl.ifBlank { null },
                logoBgColor = manualBgHex,
                isJavStash = effectiveIsJavStash
            )
        }
        val targetEntity = currentSavedEntity?.let {
            if (it.logoBgColor.isNullOrBlank() && manualBgHex != null) it.copy(logoBgColor = manualBgHex) else it
        } ?: fallbackDraftEntity
        StudioDetailsDialog(
            studio = targetEntity,
            existingNames = allStudios.map { it.name },
            showDeleteOption = currentSavedEntity != null,
            onDismiss = { showEditDialog = false },
            onSave = { updated ->
                customEditedStudioId = updated.id
                viewModel.saveStudio(updated)
            },
            onDeleteCascade = { idToDelete ->
                viewModel.deleteStudioWithCascade(idToDelete)
                showEditDialog = false
            }
        )
    }

    if (showSortMenu) {
        val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val settingsColors = rememberSettingsColors()
        val hasActiveCustomization = currentSort != StashSceneSortMode.RELEASE_DATE ||
            (effectiveIsJavStash && (effectiveHideCompilations || effectiveHideVr)) ||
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
                                    viewModel.setStudioSceneSortMode(screenKey, StashSceneSortMode.RELEASE_DATE)
                                }
                                viewModel.setJavHideCompilations(false)
                                viewModel.setJavHideVr(false)
                                viewModel.setHideUpcomingJavScenes(false)
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("studio_javstash_reset_filters_button"),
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
                            modifier = Modifier.testTag("studio_sort_option_${mode.name.lowercase()}"),
                            onClick = {
                                showSortMenu = false
                                if (currentSort != mode) {
                                    currentSort = mode
                                    viewModel.setStudioSceneSortMode(screenKey, mode)
                                }
                            }
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (effectiveIsJavStash) "JAVSTASH FILTERS" else "RELEASE FILTERS",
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
                        if (effectiveIsJavStash) {
                            CompactSortFilterSwitchRow(
                                title = "Hide Compilations",
                                checked = hideJavCompilations,
                                onCheckedChange = { viewModel.setJavHideCompilations(it) },
                                switchTestTag = "studio_javstash_toggle_hide_compilations",
                                textColor = settingsColors.textPrimary
                            )
                            SettingsDivider(colors = settingsColors)
                            CompactSortFilterSwitchRow(
                                title = "Hide VR",
                                checked = hideJavVr,
                                onCheckedChange = { viewModel.setJavHideVr(it) },
                                switchTestTag = "studio_javstash_toggle_hide_vr",
                                textColor = settingsColors.textPrimary
                            )
                            SettingsDivider(colors = settingsColors)
                        }

                        CompactSortFilterSwitchRow(
                            title = "Hide Upcoming",
                            checked = effectiveHideUpcoming,
                            onCheckedChange = { viewModel.setHideUpcomingJavScenes(it) },
                            switchTestTag = "studio_javstash_toggle_hide_upcoming",
                            textColor = settingsColors.textPrimary
                        )
                    }
                }
            }
        }
    }

    if (showBgGradientDialog) {
        StudioLogoBackgroundDialog(
            studioName = effectiveStudioTitle,
            logoUrl = effectiveLogoUrl.ifBlank { null },
            fallbackDrawableRes = if (isSexMexFallback) R.drawable.ic_sexmex else null,
            initialManualHex = manualBgHex,
            onDismiss = { showBgGradientDialog = false },
            onSave = { selectedHex ->
                viewModel.setStudioCircleBgColor(effectiveStudioTitle, selectedHex)
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StudioProfileHeader(
    displayName: String,
    logoUrl: String,
    logoBgColor: Color,
    isResolvingLogo: Boolean,
    isFavorited: Boolean,
    parentStudioName: String?,
    subStudiosCount: Int,
    onParentStudioClick: () -> Unit,
    onSubStudiosClick: () -> Unit,
    onLogoClick: () -> Unit,
    onLogoLongClick: () -> Unit,
    onNameLongClick: () -> Unit,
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
        val cleanUrl = logoUrl.trim()
        val fallbackSexMex = cleanUrl.isEmpty() && displayName.equals("SexMex", ignoreCase = true)

        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(if (cleanUrl.isNotEmpty() || fallbackSexMex) logoBgColor else palette.cardBg.copy(alpha = 0.85f))
                .combinedClickable(
                    onClick = onLogoClick,
                    onLongClick = onLogoLongClick
                )
                .testTag("studio_profile_logo"),
            contentAlignment = Alignment.Center
        ) {
                when {
                    cleanUrl.isNotEmpty() -> {
                        val imageRequest = remember(cleanUrl, context) {
                            ImageRequest.Builder(context)
                                .data(cleanUrl)
                                .size(256, 256)
                                .precision(coil.size.Precision.INEXACT)
                                .allowHardware(true)
                                .memoryCacheKey("${cleanUrl}_256")
                                .diskCacheKey(cleanUrl)
                                .crossfade(false)
                                .build()
                        }
                        val painter = rememberAsyncImagePainter(model = imageRequest)
                        val painterState = painter.state
                        val isPainterLoading = painterState is AsyncImagePainter.State.Loading
                        val isPainterError = painterState is AsyncImagePainter.State.Error
                        val isPainterSuccess = painterState is AsyncImagePainter.State.Success
                        val wasCacheHit = (painterState as? AsyncImagePainter.State.Success)
                            ?.result?.dataSource == coil.decode.DataSource.MEMORY_CACHE
                        val logoReveal = com.example.ui.components.rememberSceneCoverRevealState(
                            isImageLoaded = isPainterSuccess,
                            isImageError = isPainterError,
                            wasMemoryCacheHit = wasCacheHit,
                            label = "studio_logo_reveal"
                        )

                        if (logoReveal.alpha < 0.99f && !isPainterError) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = (1f - logoReveal.alpha).coerceIn(0f, 1f) }
                                    .background(palette.cardBg)
                                    .sharedShimmerBackground()
                            )
                        }

                        if (!isPainterError) {
                            Image(
                                painter = painter,
                                contentDescription = displayName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp)
                                    .graphicsLayer {
                                        alpha = logoReveal.alpha
                                        scaleX = logoReveal.scale
                                        scaleY = logoReveal.scale
                                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
                                    }
                                    .privacyImageBlur(isBetaTest)
                            )
                            if (isBetaTest && !isPainterLoading) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(PrivacyScrim)
                                )
                            }
                        } else if (displayName.equals("SexMex", ignoreCase = true)) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_sexmex),
                                contentDescription = displayName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(10.dp)
                                    .privacyImageBlur(isBetaTest)
                            )
                        } else {
                            Icon(
                                imageVector = appIcon(AppIconRole.STUDIO),
                                contentDescription = null,
                                tint = palette.textMuted,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }

                    isResolvingLogo -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(palette.cardBg)
                                .sharedShimmerBackground()
                        )
                    }

                    fallbackSexMex -> {
                        Image(
                            painter = painterResource(id = R.drawable.ic_sexmex),
                            contentDescription = displayName,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                                .privacyImageBlur(isBetaTest)
                        )
                        if (isBetaTest) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(PrivacyScrim)
                            )
                        }
                    }

                    else -> {
                        Icon(
                            imageVector = appIcon(AppIconRole.STUDIO),
                            contentDescription = null,
                            tint = palette.textMuted,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(1.75.dp, circleBorderColor, CircleShape)
                )
            }

            val density = LocalDensity.current
            val cleanParentName = parentStudioName?.trim().orEmpty()
            val hasParentStudio = cleanParentName.isNotEmpty()
            val hasSubStudios = subStudiosCount > 0
            var stableParentName by remember(displayName) { mutableStateOf(cleanParentName) }
            if (cleanParentName.isNotEmpty()) {
                stableParentName = cleanParentName
            }
            var stableSubStudiosCount by remember(displayName) { mutableIntStateOf(subStudiosCount) }
            if (subStudiosCount > 0) {
                stableSubStudiosCount = subStudiosCount
            }

            val fixedInfoHeight = (76f * density.fontScale.coerceIn(1f, 2.0f)).dp
            val arrowCircleBg = if (isLight) {
                Color.Black.copy(alpha = 0.06f)
            } else {
                Color.White.copy(alpha = 0.08f)
            }
            val mutedLabelColor = palette.textMuted
            val mutedHighlightColor = palette.textSecondary.copy(alpha = 0.88f)
            val mutedArrowTint = palette.textSecondary.copy(alpha = 0.85f)

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(fixedInfoHeight)
                    .clipToBounds(),
                contentAlignment = Alignment.CenterStart
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .combinedClickable(
                                onClick = {},
                                onLongClickLabel = "Copy studio name",
                                onLongClick = {
                                    if (displayName.isNotBlank()) {
                                        com.example.ui.components.copyProfileNameToClipboard(
                                            context = context,
                                            haptic = haptic,
                                            label = "Studio Name",
                                            rawName = displayName
                                        )
                                    } else {
                                        onNameLongClick()
                                    }
                                }
                            )
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                            .testTag("studio_profile_name"),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Text(
                            text = displayName,
                            color = palette.textPrimary,
                            fontSize = 20.sp,
                            lineHeight = 23.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = if (hasParentStudio && hasSubStudios) 1 else 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    AnimatedVisibility(
                        visible = hasParentStudio,
                        enter = fadeIn(
                            animationSpec = tween(durationMillis = 280, easing = AppMotion.SmoothEaseOut)
                        ) + slideInVertically(
                            animationSpec = tween(durationMillis = 280, easing = AppMotion.SmoothEaseOut),
                            initialOffsetY = { it / 3 }
                        ) + expandVertically(
                            animationSpec = tween(durationMillis = 280, easing = AppMotion.SmoothEaseOut),
                            expandFrom = Alignment.Top
                        ),
                        exit = fadeOut(
                            animationSpec = tween(durationMillis = 180, easing = AppMotion.SmoothEaseOut)
                        ) + shrinkVertically(
                            animationSpec = tween(durationMillis = 180, easing = AppMotion.SmoothEaseOut),
                            shrinkTowards = Alignment.Top
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(role = Role.Button, onClick = onParentStudioClick)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                .testTag("studio_part_of_parent_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(
                                        SpanStyle(
                                            color = mutedLabelColor,
                                            fontWeight = FontWeight.Normal
                                        )
                                    ) {
                                        append("Part of ")
                                    }
                                    withStyle(
                                        SpanStyle(
                                            color = mutedHighlightColor,
                                            fontWeight = FontWeight.Medium
                                        )
                                    ) {
                                        append(stableParentName)
                                    }
                                },
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(arrowCircleBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.CHEVRON_FORWARD),
                                    contentDescription = "Open parent studio $stableParentName",
                                    tint = mutedArrowTint,
                                    modifier = Modifier.size(10.dp)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = hasSubStudios,
                        enter = fadeIn(
                            animationSpec = tween(durationMillis = 280, easing = AppMotion.SmoothEaseOut)
                        ) + slideInVertically(
                            animationSpec = tween(durationMillis = 280, easing = AppMotion.SmoothEaseOut),
                            initialOffsetY = { it / 3 }
                        ) + expandVertically(
                            animationSpec = tween(durationMillis = 280, easing = AppMotion.SmoothEaseOut),
                            expandFrom = Alignment.Top
                        ),
                        exit = fadeOut(
                            animationSpec = tween(durationMillis = 180, easing = AppMotion.SmoothEaseOut)
                        ) + shrinkVertically(
                            animationSpec = tween(durationMillis = 180, easing = AppMotion.SmoothEaseOut),
                            shrinkTowards = Alignment.Top
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(role = Role.Button, onClick = onSubStudiosClick)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                .testTag("studio_sub_studios_row"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(
                                        SpanStyle(
                                            color = mutedHighlightColor,
                                            fontWeight = FontWeight.Medium
                                        )
                                    ) {
                                        append("Sub Studios")
                                    }
                                    withStyle(
                                        SpanStyle(
                                            color = mutedLabelColor,
                                            fontWeight = FontWeight.Normal
                                        )
                                    ) {
                                        append(" · $stableSubStudiosCount")
                                    }
                                },
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(arrowCircleBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.CHEVRON_FORWARD),
                                    contentDescription = "Open Sub Studios",
                                    tint = mutedArrowTint,
                                    modifier = Modifier.size(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            IconButton(
                onClick = onHeartClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("studio_screen_heart_button")
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.HEART, isActive = isFavorited),
                    contentDescription = if (isFavorited) "Remove Studio from Saved" else "Save Studio Catalog",
                    tint = heartTint,
                    modifier = Modifier.size(25.dp)
                )
            }
    }
}
