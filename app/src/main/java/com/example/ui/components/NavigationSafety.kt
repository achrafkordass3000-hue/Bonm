package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/**
 * Indicates whether the currently composed screen slot in Layer A or Layer B is the active,
 * non-exiting foreground route. Defaults to `true` so standalone screen previews and isolated
 * Robolectric UI tests continue to exercise screen BackHandlers without MainAppShell.
 */
val LocalIsScreenRouteActive = compositionLocalOf { true }

/**
 * Lifecycle-aware BackHandler that automatically disables itself when the host screen slot
 * is hidden in the LRU warm pool or actively animating out of Layer B.
 */
@Composable
fun SafeScreenBackHandler(
    enabled: Boolean = true,
    onBack: () -> Unit
) {
    val isRouteActive = LocalIsScreenRouteActive.current
    BackHandler(enabled = enabled && isRouteActive, onBack = onBack)
}

/**
 * AnimatedVisibility-aware BackHandler for transient in-screen full-bleed overlays (photoset zoom,
 * preview viewers, confirmation layers) so rapid back presses during exit fade cannot leak or
 * dismiss the overlay multiple times.
 */
@Composable
fun AnimatedVisibilityScope.SafeOverlayBackHandler(
    enabled: Boolean = true,
    onBack: () -> Unit
) {
    val isRouteActive = LocalIsScreenRouteActive.current
    val isOverlayVisible = transition.targetState == EnterExitState.Visible
    BackHandler(enabled = enabled && isRouteActive && isOverlayVisible, onBack = onBack)
}

/**
 * Shared two-step/single-step back navigation contract across searchable list & feed screens so
 * System Back and Header Back behave symmetrically.
 */
fun handleScreenBack(
    hasActiveOverlay: Boolean = false,
    onDismissOverlay: () -> Unit = {},
    isSearchExpanded: Boolean = false,
    searchQuery: String = "",
    onClearSearch: () -> Unit = {},
    onCollapseSearch: () -> Unit = {},
    clearSearchOnHeaderBack: Boolean = false,
    onExitScreen: () -> Unit
) {
    when {
        hasActiveOverlay -> onDismissOverlay()
        isSearchExpanded || searchQuery.isNotEmpty() -> {
            if (!clearSearchOnHeaderBack && searchQuery.isNotEmpty()) {
                onClearSearch()
            } else {
                if (searchQuery.isNotEmpty()) {
                    onClearSearch()
                }
                onCollapseSearch()
            }
        }
        else -> onExitScreen()
    }
}
