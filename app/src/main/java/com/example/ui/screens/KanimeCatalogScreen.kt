package com.example.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.network.KanimeSortOrder
import com.example.network.KstreamMediaItem
import com.example.ui.MainViewModel
import com.example.ui.components.AppTophead
import com.example.ui.components.NavIconType
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KanimeCatalogScreen(
    viewModel: MainViewModel,
    order: KanimeSortOrder,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    com.example.ui.components.SafeScreenBackHandler(onBack = onBack)

    val catalogStates by viewModel.kanimeCatalogStates.collectAsStateWithLifecycle()
    val state = catalogStates[order] ?: MainViewModel.KanimeCatalogFeedState(isLoading = true)
    val savedKanimeKeys by viewModel.savedKanimeKeys.collectAsStateWithLifecycle()
    var quickActionItem by remember { mutableStateOf<KstreamMediaItem?>(null) }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current
    val latestState by rememberUpdatedState(state)

    LaunchedEffect(order) {
        if (latestState.items.isEmpty() && !latestState.isLoading) {
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            viewModel.loadKanimeCatalog(order = order, forceRefresh = false)
        }
    }

    val scrollKey = remember(order) { "kanime_catalog_grid_${order.name}" }
    val gridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = state.items.size,
        isLoading = state.isLoading
    )

    val shouldTriggerLoadMore by remember(
        gridState,
        state.items.size,
        state.canLoadMore,
        state.isLoading,
        state.isLoadingMore
    ) {
        derivedStateOf {
            if (!state.canLoadMore || state.isLoading || state.isLoadingMore || state.items.isEmpty()) {
                false
            } else {
                val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                lastVisible >= (state.items.size - 4).coerceAtLeast(0)
            }
        }
    }

    LaunchedEffect(shouldTriggerLoadMore) {
        if (shouldTriggerLoadMore) {
            viewModel.loadMoreKanimeCatalog(order)
        }
    }

    val wavePhaseState = rememberHomeSkeletonWavePhase(
        active = (state.isLoading && state.items.isEmpty()) || state.isLoadingMore
    )
    val phaseProvider: () -> Float = remember(wavePhaseState) {
        { wavePhaseState.value }
    }

    var hasCompletedInitialCheck by remember(order) {
        mutableStateOf(state.items.isNotEmpty() || state.error != null)
    }
    LaunchedEffect(state.isLoading, state.items.size, state.error) {
        if (state.isLoading || state.items.isNotEmpty() || state.error != null) {
            if (!state.isLoading) hasCompletedInitialCheck = true
        } else {
            delay(280L)
            hasCompletedInitialCheck = true
        }
    }

    val pullRefreshState = rememberPullToRefreshState()
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = palette.bg,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            AppTophead(
                title = order.displayName,
                navIconType = NavIconType.BACK,
                onNavClick = onBack,
                showBorder = false
            )
        }
    ) { paddingValues ->
        PullToRefreshBox(
            state = pullRefreshState,
            isRefreshing = state.isLoading && state.items.isNotEmpty(),
            onRefresh = { viewModel.loadKanimeCatalog(order = order, forceRefresh = true) },
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullRefreshState,
                    isRefreshing = state.isLoading && state.items.isNotEmpty(),
                    containerColor = palette.dialogBg,
                    color = accent,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {
            val gridContentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = 12.dp,
                bottom = 24.dp + navBottomPadding
            )
            val visualState = when {
                (state.isLoading || !hasCompletedInitialCheck) && state.items.isEmpty() -> 0
                state.items.isEmpty() && state.error != null -> 1
                state.items.isEmpty() -> 2
                else -> 3
            }

            Crossfade(
                targetState = visualState,
                animationSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                label = "kanime_catalog_visual_state"
            ) { currentVisualState ->
                when (currentVisualState) {
                    0 -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            userScrollEnabled = false,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("kanime_catalog_skeleton_grid"),
                            contentPadding = gridContentPadding,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(15, key = { "kanime_catalog_initial_skel_$it" }) { cardIdx ->
                                KanimePosterCardSkeleton(
                                    modifier = Modifier.fillMaxWidth(),
                                    cardIndex = cardIdx,
                                    phaseProvider = phaseProvider,
                                    staggerIndex = cardIdx
                                )
                            }
                        }
                    }

                    1 -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            userScrollEnabled = true,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("kanime_catalog_failed_grid"),
                            contentPadding = gridContentPadding,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(9, key = { "kanime_catalog_failed_$it" }) { cardIdx ->
                                KanimeFailedPlaceholderCard(
                                    catalogTitle = order.displayName,
                                    onClick = { viewModel.loadKanimeCatalog(order = order, forceRefresh = true) },
                                    cardIndex = cardIdx,
                                    errorMessage = state.error,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("kanime_catalog_failed_card_$cardIdx")
                                )
                            }
                        }
                    }

                    2 -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No titles available in ${order.displayName}",
                                color = palette.textSecondary,
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            state = gridState,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("kanime_catalog_grid_${order.name.lowercase()}"),
                            contentPadding = gridContentPadding,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            items(state.items, key = { it.id }) { item ->
                                KanimeCleanPosterCard(
                                    item = item,
                                    onClick = { viewModel.openKanimeItem(item) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        quickActionItem = item
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateItem(
                                            fadeInSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                                            fadeOutSpec = com.example.ui.components.AppMotion.DefaultFloatSpec,
                                            placementSpec = com.example.ui.components.AppMotion.DefaultIntOffsetSpec
                                        )
                                )
                            }

                            if (state.isLoadingMore) {
                                val remainder = state.items.size % 3
                                val paginationSkeletonCount = if (remainder == 0) 3 else (3 - remainder) + 3
                                items(
                                    count = paginationSkeletonCount,
                                    key = { "kanime_catalog_more_skel_$it" }
                                ) { idx ->
                                    KanimePosterCardSkeleton(
                                        modifier = Modifier.fillMaxWidth(),
                                        cardIndex = idx,
                                        phaseProvider = phaseProvider,
                                        staggerIndex = idx
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    quickActionItem?.let { targetItem ->
        val isSaved = remember(targetItem, savedKanimeKeys) {
            viewModel.isKanimeSaved(targetItem)
        }
        KanimeItemQuickActionsBottomSheet(
            item = targetItem,
            isSaved = isSaved,
            onOpenEpisodes = {
                quickActionItem = null
                viewModel.openKanimeItem(targetItem)
            },
            onToggleSave = {
                val nowSaved = viewModel.toggleSaveKanime(targetItem)
                quickActionItem = null
                android.widget.Toast.makeText(
                    context,
                    if (nowSaved) "Saved to Kanime" else "Removed from Saved",
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            },
            onDismissRequest = { quickActionItem = null }
        )
    }
}
