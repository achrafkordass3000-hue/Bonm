package com.example.ui

import android.app.Application
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.AppTophead
import com.example.ui.components.LocalIsScreenRouteActive
import com.example.ui.components.SafeOverlayBackHandler
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.UnifiedBottomSheetHost
import com.example.ui.components.LocalBottomSheetHost
import com.example.ui.components.rememberBottomSheetHostState
import com.example.ui.screens.BookmarksScreen
import com.example.ui.theme.GVJVaultTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackNavigationCoordinatorRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var viewModel: MainViewModel

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        viewModel = MainViewModel(app)
    }

    @Test
    fun inactiveLruRouteSuppressesSafeScreenBackHandler() {
        var hiddenScreenBackCount = 0
        var activeScreenBackCount = 0
        var dispatcherOwner: androidx.activity.OnBackPressedDispatcherOwner? = null

        composeTestRule.setContent {
            dispatcherOwner = LocalOnBackPressedDispatcherOwner.current
            GVJVaultTheme {
                Box {
                    CompositionLocalProvider(LocalIsScreenRouteActive provides false) {
                        SafeScreenBackHandler {
                            hiddenScreenBackCount++
                        }
                    }
                    CompositionLocalProvider(LocalIsScreenRouteActive provides true) {
                        SafeScreenBackHandler {
                            activeScreenBackCount++
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()

        assertEquals(0, hiddenScreenBackCount)
        assertEquals(1, activeScreenBackCount)
    }

    @Test
    fun safeOverlayBackHandlerPrioritizesOverlayThenDelegatesToScreen() {
        var showOverlay by mutableStateOf(true)
        var screenBackCount = 0
        var dispatcherOwner: androidx.activity.OnBackPressedDispatcherOwner? = null

        composeTestRule.setContent {
            dispatcherOwner = LocalOnBackPressedDispatcherOwner.current
            GVJVaultTheme {
                Box {
                    SafeScreenBackHandler {
                        screenBackCount++
                    }
                    AnimatedVisibility(visible = showOverlay) {
                        SafeOverlayBackHandler {
                            showOverlay = false
                        }
                        Text("Overlay")
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertFalse(showOverlay)
        assertEquals(0, screenBackCount)

        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertEquals(1, screenBackCount)
    }

    @Test
    fun appTopheadDefaultEnableBackHandlerDoesNotConsumeSystemBack() {
        var topheadBackCount = 0
        var dispatcherOwner: androidx.activity.OnBackPressedDispatcherOwner? = null

        composeTestRule.setContent {
            dispatcherOwner = LocalOnBackPressedDispatcherOwner.current
            GVJVaultTheme {
                AppTophead(
                    title = "Sample",
                    isSearchExpanded = true,
                    searchQuery = "abc",
                    onSearchQueryChange = {},
                    onSearchExpandedChange = { if (!it) topheadBackCount++ }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertEquals(0, topheadBackCount)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun bottomSheetConsumesBackWithoutPoppingUnderlyingScreen() {
        var showSheet by mutableStateOf(true)
        var screenBackCount = 0
        var dispatcherOwner: androidx.activity.OnBackPressedDispatcherOwner? = null

        composeTestRule.setContent {
            dispatcherOwner = LocalOnBackPressedDispatcherOwner.current
            val hostState = rememberBottomSheetHostState()
            GVJVaultTheme {
                CompositionLocalProvider(LocalBottomSheetHost provides hostState) {
                    Box {
                        SafeScreenBackHandler {
                            screenBackCount++
                        }
                        if (showSheet) {
                            SettingsModalBottomSheet(
                                title = "Options",
                                onDismissRequest = { showSheet = false }
                            ) {
                                Text("Sheet Content")
                            }
                        }
                        UnifiedBottomSheetHost(hostState = hostState)
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()

        assertFalse(showSheet)
        assertEquals(0, screenBackCount)
    }

    @Test
    fun bookmarksScreenBackIsolatesSearchAndStepsBackCleanly() {
        viewModel.searchQuery.value = "Home Query"
        viewModel.navigateTo(ScreenState.Bookmarks)
        var dispatcherOwner: androidx.activity.OnBackPressedDispatcherOwner? = null

        composeTestRule.setContent {
            dispatcherOwner = LocalOnBackPressedDispatcherOwner.current
            GVJVaultTheme {
                Box {
                    SafeScreenBackHandler(enabled = viewModel.screenState.value !is ScreenState.Home) {
                        viewModel.navigateBack()
                    }
                    BookmarksScreen(viewModel = viewModel)
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("search_action_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("search_bookmarks_input").assertIsDisplayed().performTextInput("Local")
        composeTestRule.waitForIdle()
        assertEquals("Home Query", viewModel.searchQuery.value)
        assertEquals(ScreenState.Bookmarks, viewModel.screenState.value)

        // 1st Back clears text, stays on Bookmarks
        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertEquals(ScreenState.Bookmarks, viewModel.screenState.value)

        // 2nd Back collapses search bar, stays on Bookmarks
        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertEquals(ScreenState.Bookmarks, viewModel.screenState.value)

        // 3rd Back exits Bookmarks -> Home while Home search remains preserved
        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertEquals(ScreenState.Home, viewModel.screenState.value)
        assertEquals("Home Query", viewModel.searchQuery.value)
    }
}
