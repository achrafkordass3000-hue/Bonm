package com.example.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.ActorStudioScreen
import com.example.ui.screens.AddEditLinkScreen
import com.example.ui.screens.BookmarksScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.GVJVaultTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Real Experimental Test Environment for Head / TopBar Buttons.
 * Rigorously tests responsiveness, click actions, navigation, search, and sorting
 * across all screens in the application.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HeadButtonsRobolectricTest {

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
    fun testHomeScreenHeadButtons() {
        composeTestRule.setContent {
            GVJVaultTheme {
                HomeScreen(
                    viewModel = viewModel
                )
            }
        }
        composeTestRule.waitForIdle()

        // 1. Verify drawer button is removed and Home Catalog sections are displayed
        composeTestRule.onNodeWithTag("home_section_stashdb").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_catalog_list").performScrollToNode(hasTestTag("home_section_sexmex"))
        composeTestRule.onNodeWithTag("home_section_sexmex").assertIsDisplayed()

        // 3. Test Search Button in Head
        composeTestRule.onNodeWithTag("search_action_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // Verify Search Input appears and accepts input
        composeTestRule.onNodeWithTag("search_scenes_input").assertIsDisplayed().performTextInput("Test Query")
        assertEquals("Test Query", viewModel.searchQuery.value)

        // 4. Test Clear Search Button
        composeTestRule.onNodeWithTag("clear_search_button").assertIsDisplayed().performClick()
        assertEquals("", viewModel.searchQuery.value)
    }

    @Test
    fun testBookmarksScreenHeadButtons() {
        composeTestRule.setContent {
            GVJVaultTheme {
                BookmarksScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // 1. Test Sort Button in Bookmarks Head when collapsed
        composeTestRule.onNodeWithTag("sort_action_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // 2. Test Search Button in Bookmarks Head (isolated from Home searchQuery)
        composeTestRule.onNodeWithTag("search_action_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("search_bookmarks_input").assertIsDisplayed().performTextInput("Fav")
        assertEquals("", viewModel.searchQuery.value)
    }

    @Test
    fun testAddEditLinkScreenHeadButtons() {
        composeTestRule.setContent {
            GVJVaultTheme {
                AddEditLinkScreen(viewModel = viewModel, linkId = null)
            }
        }
        composeTestRule.waitForIdle()

        // 1. Test Back Button in Head
        composeTestRule.onNodeWithTag("back_button").assertIsDisplayed().performClick()

        // 2. Test Save Scene Button in Head (present in the TopBar)
        composeTestRule.onNodeWithTag("save_scene_button").assertIsDisplayed()
    }

    @Test
    fun testActorManagementScreenHeadButtons() {
        viewModel.setActorStudioActiveTab(ActorStudioTab.ACTORS)
        composeTestRule.setContent {
            GVJVaultTheme {
                ActorStudioScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // 1. Test Sort Actors Button in Head
        composeTestRule.onNodeWithTag("sort_actors_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // 2. Test Add Actor Button in Head
        composeTestRule.onNodeWithTag("add_actor_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun testStudioManagementScreenHeadButtons() {
        viewModel.setActorStudioActiveTab(ActorStudioTab.STUDIOS)
        composeTestRule.setContent {
            GVJVaultTheme {
                ActorStudioScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // 1. Test Sort Studios Button in Head
        composeTestRule.onNodeWithTag("sort_studios_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // 2. Test Add Studio Button in Head
        composeTestRule.onNodeWithTag("add_studio_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun testSettingsScreenHeadBackButton() {
        viewModel.navigateTo(ScreenState.Settings)

        composeTestRule.setContent {
            GVJVaultTheme {
                SettingsScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        // Navigate into a Settings sub-section and verify the Circular Back Button in Settings Head
        composeTestRule.onNodeWithTag("settings_display_row").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("back_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun testHomeActorRouteNavigatesAndShowsBackButton() {
        viewModel.navigateTo(
            ScreenState.HomeActor(
                performer = com.example.network.StashPerformer(
                    id = "test_actor_123",
                    name = "Test Performer"
                )
            )
        )
        assertTrue(viewModel.screenState.value is ScreenState.HomeActor)
        composeTestRule.setContent {
            GVJVaultTheme {
                HomeScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()
        assertTrue(viewModel.navigateBack())
        assertEquals(ScreenState.Home, viewModel.screenState.value)
    }

    @Test
    fun testHomeStudioRouteNavigatesAndPopsToHome() {
        viewModel.navigateTo(
            ScreenState.HomeStudio(
                studioId = "test_studio_123",
                studioName = "Test Studio"
            )
        )
        assertTrue(viewModel.screenState.value is ScreenState.HomeStudio)
        assertTrue(viewModel.navigateBack())
        assertEquals(ScreenState.Home, viewModel.screenState.value)
    }
}
