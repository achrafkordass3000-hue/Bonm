package com.example.ui.components

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.example.ui.MainViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Thread-safe LRU Scroll Position Store with Pinned Core Key Protection.
 *
 * Replaces the old unordered ConcurrentHashMap + random eviction registry:
 * - True access-order LRU eviction so active/recent screens are preserved.
 * - Pinned primary screen keys are never evicted by transient performer/search/row keys.
 * - Tracks monotonic reset versions per key so ViewModel-triggered resets reliably override
 *   stale SaveableStateHolder scroll states.
 */
class ScrollPositionStore(
    private val maxCapacity: Int = 300
) {
    private val lock = Any()

    private val entries = object : LinkedHashMap<String, Pair<Int, Int>>(maxCapacity, 0.75f, true) {}
    private val resetVersions = HashMap<String, Int>()
    private val _resetEvents = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val resetEvents: SharedFlow<String> = _resetEvents.asSharedFlow()

    private fun isPinnedKey(key: String): Boolean {
        return key == "home_main_vertical" ||
            key.startsWith("home_row_") ||
            key.startsWith("saved_") ||
            key.startsWith("history_") ||
            key.startsWith("bookmarks_") ||
            key.startsWith("actor_management_") ||
            key.startsWith("studio_management_") ||
            key.startsWith("downloads_") ||
            key.startsWith("onlyhaven_creators_") ||
            key.startsWith("onlyhaven_saved_") ||
            key.startsWith("pawchive_") ||
            key.startsWith("pawchive_saved_") ||
            key.startsWith("kanime_main_") ||
            key.startsWith("notifications_") ||
            key.startsWith("settings_")
    }

    fun save(key: String, index: Int, offset: Int) {
        val safeIndex = index.coerceAtLeast(0)
        val safeOffset = offset.coerceAtLeast(0)
        synchronized(lock) {
            val current = entries[key]
            if (current != null && current.first == safeIndex && current.second == safeOffset) {
                return
            }
            entries[key] = safeIndex to safeOffset
            trimIfNeededLocked(protectKey = key)
        }
    }

    fun get(key: String): Pair<Int, Int> {
        synchronized(lock) {
            return entries[key] ?: (0 to 0)
        }
    }

    fun reset(key: String, emitEvent: Boolean = true) {
        synchronized(lock) {
            entries[key] = 0 to 0
            resetVersions[key] = (resetVersions[key] ?: 0) + 1
        }
        if (emitEvent) {
            _resetEvents.tryEmit(key)
        }
    }

    fun getResetVersion(key: String): Int {
        synchronized(lock) {
            return resetVersions[key] ?: 0
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            resetVersions.clear()
        }
    }

    private fun trimIfNeededLocked(protectKey: String) {
        while (entries.size > maxCapacity) {
            val victim = entries.keys.firstOrNull { it != protectKey && !isPinnedKey(it) }
                ?: entries.keys.firstOrNull { it != protectKey }
                ?: break
            entries.remove(victim)
            resetVersions.remove(victim)
        }
    }
}

/**
 * Race-free, bounds-safe, search-safe, key-switch-safe LazyListState memory helper.
 */
@Composable
fun rememberRestorableLazyListState(
    scrollKey: String,
    viewModel: MainViewModel,
    itemCount: Int,
    isLoading: Boolean = false,
    isSearchActive: Boolean = false,
    resetKey: Any? = null
): LazyListState {
    val initial = remember(scrollKey) { viewModel.getScrollPosition(scrollKey) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initial.first,
        initialFirstVisibleItemScrollOffset = initial.second
    )

    val latestItemCount by rememberUpdatedState(itemCount)
    val latestIsLoading by rememberUpdatedState(isLoading)
    val latestIsSearchActive by rememberUpdatedState(isSearchActive)

    var restoredKey by remember { mutableStateOf<String?>(null) }
    var isRestoring by remember { mutableStateOf(false) }
    var isPartiallyClamped by remember(scrollKey) { mutableStateOf(false) }
    var previousSearchActive by remember(scrollKey) { mutableStateOf(isSearchActive) }
    var previousResetKey by remember(scrollKey) { mutableStateOf(resetKey) }
    var lastAppliedExternalReset by remember(scrollKey) {
        mutableStateOf(viewModel.getScrollResetVersion(scrollKey))
    }

    // Clear partial-clamp guard once the user explicitly starts scrolling
    LaunchedEffect(listState, scrollKey) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && isPartiallyClamped) {
                isPartiallyClamped = false
            }
        }
    }

    // 1. Restore whenever scrollKey changes OR when additional items arrive for a clamped position
    LaunchedEffect(scrollKey, itemCount, isLoading) {
        val currentExternalReset = viewModel.getScrollResetVersion(scrollKey)
        val externalResetOccurred = currentExternalReset != lastAppliedExternalReset
        val (savedIdx, savedOff) = viewModel.getScrollPosition(scrollKey)
        val shouldRefineClamped = isPartiallyClamped &&
            !listState.isScrollInProgress &&
            itemCount > (listState.firstVisibleItemIndex + 1) &&
            savedIdx > listState.firstVisibleItemIndex
        val needsRestore = (restoredKey != scrollKey) || externalResetOccurred || shouldRefineClamped

        if (needsRestore && !isLoading && itemCount > 0 && !isSearchActive) {
            isRestoring = true
            val clampedIdx = savedIdx.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
            val clampedOff = if (clampedIdx == savedIdx) savedOff.coerceAtLeast(0) else 0
            if (listState.firstVisibleItemIndex != clampedIdx ||
                listState.firstVisibleItemScrollOffset != clampedOff
            ) {
                runCatching { listState.scrollToItem(clampedIdx, clampedOff) }
            }
            isPartiallyClamped = savedIdx >= itemCount
            restoredKey = scrollKey
            lastAppliedExternalReset = currentExternalReset
            isRestoring = false
        }
    }

    // 1b. React immediately to external ViewModel resetScrollPosition() while mounted
    LaunchedEffect(scrollKey, viewModel) {
        viewModel.scrollResetEvents.collect { target ->
            val matches = target == scrollKey ||
                (target.endsWith("*") && scrollKey.startsWith(target.removeSuffix("*")))
            if (matches) {
                val version = viewModel.getScrollResetVersion(scrollKey)
                if (version != lastAppliedExternalReset) {
                    isRestoring = true
                    runCatching { listState.scrollToItem(0, 0) }
                    lastAppliedExternalReset = version
                    restoredKey = scrollKey
                    isRestoring = false
                }
            }
        }
    }

    // 2. Clean reset when sort/filter key changes
    LaunchedEffect(scrollKey, resetKey) {
        if (previousResetKey != resetKey) {
            previousResetKey = resetKey
            isRestoring = true
            viewModel.resetScrollPosition(scrollKey)
            lastAppliedExternalReset = viewModel.getScrollResetVersion(scrollKey)
            runCatching { listState.scrollToItem(0, 0) }
            restoredKey = scrollKey
            isRestoring = false
        }
    }

    // 3. Unified search-mode contract: browse position never wiped while searching, restored cleanly on exit
    LaunchedEffect(scrollKey, isSearchActive) {
        if (previousSearchActive != isSearchActive) {
            val wasSearching = previousSearchActive
            previousSearchActive = isSearchActive
            if (isSearchActive) {
                isRestoring = true
                runCatching { listState.scrollToItem(0, 0) }
                isRestoring = false
            } else if (wasSearching) {
                isRestoring = true
                val (savedIdx, savedOff) = viewModel.getScrollPosition(scrollKey)
                val count = latestItemCount
                if (count > 0) {
                    val clampedIdx = savedIdx.coerceIn(0, count - 1)
                    val clampedOff = if (clampedIdx == savedIdx) savedOff.coerceAtLeast(0) else 0
                    runCatching { listState.scrollToItem(clampedIdx, clampedOff) }
                }
                restoredKey = scrollKey
                isRestoring = false
            }
        }
    }

    // 4. Throttled scroll saving (ONLY after restore completed & data present & not searching/clamped)
    val canSave = restoredKey == scrollKey && !isRestoring && !isPartiallyClamped && !isSearchActive && !isLoading && itemCount > 0
    LaunchedEffect(listState, scrollKey, canSave) {
        if (!canSave) return@LaunchedEffect
        snapshotFlow {
            val idx = listState.firstVisibleItemIndex
            val off = if (listState.isScrollInProgress) {
                (listState.firstVisibleItemScrollOffset / 32) * 32
            } else {
                listState.firstVisibleItemScrollOffset
            }
            idx to off
        }.distinctUntilChanged().collect { (idx, off) ->
            if (!isRestoring && (!isPartiallyClamped || listState.isScrollInProgress) &&
                !latestIsSearchActive && !latestIsLoading && latestItemCount > 0
            ) {
                viewModel.saveScrollPosition(scrollKey, idx, off)
            }
        }
    }

    // 5. Exact unquantized capture on screen/key disposal
    DisposableEffect(scrollKey) {
        onDispose {
            if (restoredKey == scrollKey && !isRestoring && !isPartiallyClamped &&
                !latestIsSearchActive && !latestIsLoading && latestItemCount > 0
            ) {
                viewModel.saveScrollPosition(
                    scrollKey,
                    listState.firstVisibleItemIndex,
                    listState.firstVisibleItemScrollOffset
                )
            }
        }
    }

    return listState
}

/**
 * Race-free, bounds-safe, search-safe, key-switch-safe LazyGridState memory helper.
 */
@Composable
fun rememberRestorableLazyGridState(
    scrollKey: String,
    viewModel: MainViewModel,
    itemCount: Int,
    isLoading: Boolean = false,
    isSearchActive: Boolean = false,
    resetKey: Any? = null
): LazyGridState {
    val initial = remember(scrollKey) { viewModel.getScrollPosition(scrollKey) }
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = initial.first,
        initialFirstVisibleItemScrollOffset = initial.second
    )

    val latestItemCount by rememberUpdatedState(itemCount)
    val latestIsLoading by rememberUpdatedState(isLoading)
    val latestIsSearchActive by rememberUpdatedState(isSearchActive)

    var restoredKey by remember { mutableStateOf<String?>(null) }
    var isRestoring by remember { mutableStateOf(false) }
    var isPartiallyClamped by remember(scrollKey) { mutableStateOf(false) }
    var previousSearchActive by remember(scrollKey) { mutableStateOf(isSearchActive) }
    var previousResetKey by remember(scrollKey) { mutableStateOf(resetKey) }
    var lastAppliedExternalReset by remember(scrollKey) {
        mutableStateOf(viewModel.getScrollResetVersion(scrollKey))
    }

    LaunchedEffect(gridState, scrollKey) {
        snapshotFlow { gridState.isScrollInProgress }.collect { scrolling ->
            if (scrolling && isPartiallyClamped) {
                isPartiallyClamped = false
            }
        }
    }

    // 1. Restore whenever scrollKey changes OR when additional items arrive for a clamped position
    LaunchedEffect(scrollKey, itemCount, isLoading) {
        val currentExternalReset = viewModel.getScrollResetVersion(scrollKey)
        val externalResetOccurred = currentExternalReset != lastAppliedExternalReset
        val (savedIdx, savedOff) = viewModel.getScrollPosition(scrollKey)
        val shouldRefineClamped = isPartiallyClamped &&
            !gridState.isScrollInProgress &&
            itemCount > (gridState.firstVisibleItemIndex + 1) &&
            savedIdx > gridState.firstVisibleItemIndex
        val needsRestore = (restoredKey != scrollKey) || externalResetOccurred || shouldRefineClamped

        if (needsRestore && !isLoading && itemCount > 0 && !isSearchActive) {
            isRestoring = true
            val clampedIdx = savedIdx.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
            val clampedOff = if (clampedIdx == savedIdx) savedOff.coerceAtLeast(0) else 0
            if (gridState.firstVisibleItemIndex != clampedIdx ||
                gridState.firstVisibleItemScrollOffset != clampedOff
            ) {
                runCatching { gridState.scrollToItem(clampedIdx, clampedOff) }
            }
            isPartiallyClamped = savedIdx >= itemCount
            restoredKey = scrollKey
            lastAppliedExternalReset = currentExternalReset
            isRestoring = false
        }
    }

    // 1b. React immediately to external ViewModel resetScrollPosition() while mounted
    LaunchedEffect(scrollKey, viewModel) {
        viewModel.scrollResetEvents.collect { target ->
            val matches = target == scrollKey ||
                (target.endsWith("*") && scrollKey.startsWith(target.removeSuffix("*")))
            if (matches) {
                val version = viewModel.getScrollResetVersion(scrollKey)
                if (version != lastAppliedExternalReset) {
                    isRestoring = true
                    runCatching { gridState.scrollToItem(0, 0) }
                    lastAppliedExternalReset = version
                    restoredKey = scrollKey
                    isRestoring = false
                }
            }
        }
    }

    // 2. Clean reset when sort/filter key changes
    LaunchedEffect(scrollKey, resetKey) {
        if (previousResetKey != resetKey) {
            previousResetKey = resetKey
            isRestoring = true
            viewModel.resetScrollPosition(scrollKey)
            lastAppliedExternalReset = viewModel.getScrollResetVersion(scrollKey)
            runCatching { gridState.scrollToItem(0, 0) }
            restoredKey = scrollKey
            isRestoring = false
        }
    }

    // 3. Unified search-mode contract
    LaunchedEffect(scrollKey, isSearchActive) {
        if (previousSearchActive != isSearchActive) {
            val wasSearching = previousSearchActive
            previousSearchActive = isSearchActive
            if (isSearchActive) {
                isRestoring = true
                runCatching { gridState.scrollToItem(0, 0) }
                isRestoring = false
            } else if (wasSearching) {
                isRestoring = true
                val (savedIdx, savedOff) = viewModel.getScrollPosition(scrollKey)
                val count = latestItemCount
                if (count > 0) {
                    val clampedIdx = savedIdx.coerceIn(0, count - 1)
                    val clampedOff = if (clampedIdx == savedIdx) savedOff.coerceAtLeast(0) else 0
                    runCatching { gridState.scrollToItem(clampedIdx, clampedOff) }
                }
                restoredKey = scrollKey
                isRestoring = false
            }
        }
    }

    // 4. Throttled scroll saving
    val canSave = restoredKey == scrollKey && !isRestoring && !isPartiallyClamped && !isSearchActive && !isLoading && itemCount > 0
    LaunchedEffect(gridState, scrollKey, canSave) {
        if (!canSave) return@LaunchedEffect
        snapshotFlow {
            val idx = gridState.firstVisibleItemIndex
            val off = if (gridState.isScrollInProgress) {
                (gridState.firstVisibleItemScrollOffset / 32) * 32
            } else {
                gridState.firstVisibleItemScrollOffset
            }
            idx to off
        }.distinctUntilChanged().collect { (idx, off) ->
            if (!isRestoring && (!isPartiallyClamped || gridState.isScrollInProgress) &&
                !latestIsSearchActive && !latestIsLoading && latestItemCount > 0
            ) {
                viewModel.saveScrollPosition(scrollKey, idx, off)
            }
        }
    }

    // 5. Exact unquantized capture on screen/key disposal
    DisposableEffect(scrollKey) {
        onDispose {
            if (restoredKey == scrollKey && !isRestoring && !isPartiallyClamped &&
                !latestIsSearchActive && !latestIsLoading && latestItemCount > 0
            ) {
                viewModel.saveScrollPosition(
                    scrollKey,
                    gridState.firstVisibleItemIndex,
                    gridState.firstVisibleItemScrollOffset
                )
            }
        }
    }

    return gridState
}

/**
 * Race-free, bounds-safe LazyStaggeredGridState memory helper (e.g. Photoset).
 */
@Composable
fun rememberRestorableLazyStaggeredGridState(
    scrollKey: String,
    viewModel: MainViewModel,
    itemCount: Int,
    isLoading: Boolean = false
): LazyStaggeredGridState {
    val initial = remember(scrollKey) { viewModel.getScrollPosition(scrollKey) }
    val staggeredState = rememberLazyStaggeredGridState(
        initialFirstVisibleItemIndex = initial.first,
        initialFirstVisibleItemScrollOffset = initial.second
    )

    val latestItemCount by rememberUpdatedState(itemCount)
    val latestIsLoading by rememberUpdatedState(isLoading)
    var restoredKey by remember { mutableStateOf<String?>(null) }
    var isRestoring by remember { mutableStateOf(false) }

    LaunchedEffect(scrollKey, itemCount > 0, isLoading) {
        if (restoredKey != scrollKey && !isLoading && itemCount > 0) {
            isRestoring = true
            val (savedIdx, savedOff) = viewModel.getScrollPosition(scrollKey)
            val clampedIdx = savedIdx.coerceIn(0, (itemCount - 1).coerceAtLeast(0))
            val clampedOff = if (clampedIdx == savedIdx) savedOff.coerceAtLeast(0) else 0
            if (staggeredState.firstVisibleItemIndex != clampedIdx ||
                staggeredState.firstVisibleItemScrollOffset != clampedOff
            ) {
                runCatching { staggeredState.scrollToItem(clampedIdx, clampedOff) }
            }
            restoredKey = scrollKey
            isRestoring = false
        }
    }

    val canSave = restoredKey == scrollKey && !isRestoring && !isLoading && itemCount > 0
    LaunchedEffect(staggeredState, scrollKey, canSave) {
        if (!canSave) return@LaunchedEffect
        snapshotFlow {
            val idx = staggeredState.firstVisibleItemIndex
            val off = if (staggeredState.isScrollInProgress) {
                (staggeredState.firstVisibleItemScrollOffset / 32) * 32
            } else {
                staggeredState.firstVisibleItemScrollOffset
            }
            idx to off
        }.distinctUntilChanged().collect { (idx, off) ->
            if (!isRestoring && !latestIsLoading && latestItemCount > 0) {
                viewModel.saveScrollPosition(scrollKey, idx, off)
            }
        }
    }

    DisposableEffect(scrollKey) {
        onDispose {
            if (restoredKey == scrollKey && !isRestoring && !latestIsLoading && latestItemCount > 0) {
                viewModel.saveScrollPosition(
                    scrollKey,
                    staggeredState.firstVisibleItemIndex,
                    staggeredState.firstVisibleItemScrollOffset
                )
            }
        }
    }

    return staggeredState
}

/**
 * Race-free ScrollState memory helper for non-lazy verticalScroll screens
 * (StashSceneDetailsScreen, Notifications, SettingsScreen, CataloguesManagement).
 */
@Composable
fun rememberRestorableScrollState(
    scrollKey: String,
    viewModel: MainViewModel,
    isReady: Boolean = true
): ScrollState {
    val initialOffset = remember(scrollKey) { viewModel.getScrollPosition(scrollKey).first }
    val scrollState = rememberScrollState(initial = initialOffset)

    val latestIsReady by rememberUpdatedState(isReady)
    var restoredKey by remember { mutableStateOf<String?>(null) }
    var isRestoring by remember { mutableStateOf(false) }

    LaunchedEffect(scrollKey, isReady, scrollState.maxValue) {
        if (restoredKey != scrollKey && isReady) {
            isRestoring = true
            val savedPx = viewModel.getScrollPosition(scrollKey).first.coerceAtLeast(0)
            if (savedPx > 0 && scrollState.maxValue > 0) {
                runCatching { scrollState.scrollTo(savedPx.coerceAtMost(scrollState.maxValue)) }
                restoredKey = scrollKey
            } else if (savedPx == 0 || scrollState.maxValue > 0) {
                restoredKey = scrollKey
            }
            isRestoring = false
        }
    }

    val canSave = restoredKey == scrollKey && !isRestoring && isReady
    LaunchedEffect(scrollState, scrollKey, canSave) {
        if (!canSave) return@LaunchedEffect
        snapshotFlow {
            if (scrollState.isScrollInProgress) (scrollState.value / 32) * 32 else scrollState.value
        }.distinctUntilChanged().collect { px ->
            if (!isRestoring && latestIsReady) {
                viewModel.saveScrollPosition(scrollKey, px, 0)
            }
        }
    }

    DisposableEffect(scrollKey) {
        onDispose {
            if (restoredKey == scrollKey && !isRestoring && latestIsReady) {
                viewModel.saveScrollPosition(scrollKey, scrollState.value, 0)
            }
        }
    }

    return scrollState
}

/**
 * Smoothly scrolls a LazyListState to top and atomically resets scroll memory without canceling animation.
 */
suspend fun LazyListState.scrollToTopAndReset(scrollKey: String, viewModel: MainViewModel) {
    try {
        animateScrollToItem(0)
    } finally {
        viewModel.resetScrollPosition(scrollKey, emitEvent = false)
        viewModel.saveScrollPosition(scrollKey, 0, 0)
    }
}

/**
 * Smoothly scrolls a LazyGridState to top and atomically resets scroll memory without canceling animation.
 */
suspend fun LazyGridState.scrollToTopAndReset(scrollKey: String, viewModel: MainViewModel) {
    try {
        animateScrollToItem(0)
    } finally {
        viewModel.resetScrollPosition(scrollKey, emitEvent = false)
        viewModel.saveScrollPosition(scrollKey, 0, 0)
    }
}
