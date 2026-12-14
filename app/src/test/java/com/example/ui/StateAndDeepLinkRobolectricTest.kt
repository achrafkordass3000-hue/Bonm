package com.example.ui

import android.app.Application
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.KanimeScreen
import com.example.ui.screens.SavedCreatorsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.GVJVaultTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StateAndDeepLinkRobolectricTest {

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
    fun savedCreatorsRetainsSelectedTabAndSearchQueryOnStateRestoration() {
        val restorationTester = StateRestorationTester(composeTestRule)
        restorationTester.setContent {
            GVJVaultTheme {
                SavedCreatorsScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Image").performClick()
        composeTestRule.onNodeWithTag("saved_onlyhaven_search_toggle_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("saved_onlyhaven_search_input").performTextInput("Cosplay")
        composeTestRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("saved_onlyhaven_search_input").assertIsDisplayed()
        composeTestRule.onNodeWithText("No matching saved images").assertIsDisplayed()
    }

    @Test
    fun kanimeScreenRetainsSearchExpansionOnStateRestoration() {
        val restorationTester = StateRestorationTester(composeTestRule)
        restorationTester.setContent {
            GVJVaultTheme {
                KanimeScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("kanime_search_action_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("kanime_header_search_input").performTextInput("OVA")
        composeTestRule.waitForIdle()

        restorationTester.emulateSavedInstanceStateRestore()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("kanime_header_search_input").assertIsDisplayed()
    }

    @Test
    fun settingsDeepLinkSwitchesSectionWhenAlreadyActiveAndExitsWithoutMainMenuFlash() {
        viewModel.navigateTo(ScreenState.Settings)
        var dispatcherOwner: androidx.activity.OnBackPressedDispatcherOwner? = null

        composeTestRule.setContent {
            dispatcherOwner = LocalOnBackPressedDispatcherOwner.current
            GVJVaultTheme {
                SettingsScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(SettingsSection.MAIN_MENU, viewModel.activeSettingsSection.value)

        // Simulate external intent requesting Notifications subsection while Settings is already active
        composeTestRule.runOnUiThread {
            viewModel.requestSettingsSection("notifications")
        }
        composeTestRule.waitForIdle()
        assertEquals(SettingsSection.NOTIFICATIONS, viewModel.activeSettingsSection.value)

        // Pressing system back after direct sub-section jump should exit Settings without flashing MAIN_MENU before exit
        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertNotEquals(ScreenState.Settings, viewModel.screenState.value)
        assertEquals(ScreenState.Home, viewModel.screenState.value)
    }

    @Test
    fun prepareExternalNavigationClearsActivePlayerAndResolutionState() {
        val error = viewModel.playExternalStreamUrl(
            rawUrl = "https://example.com/video.mp4",
            customTitle = "Sample"
        )
        assertNull(error)
        assertNotEquals(null, viewModel.activeVideo.value)

        viewModel.prepareExternalNavigation()
        assertNull(viewModel.activeVideo.value)
        assertNull(viewModel.resolvingCardId.value)
        assertNull(viewModel.resolvingVideoStatus.value)
        assertNull(viewModel.videoResolutionError.value)
    }
}
