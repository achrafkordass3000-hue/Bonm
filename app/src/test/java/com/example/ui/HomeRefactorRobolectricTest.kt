package com.example.ui

import android.app.Application
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.ui.screens.CompactCatalogLinkCard
import com.example.ui.screens.FailedCatalogPlaceholderCard
import com.example.ui.screens.HomeScreen
import com.example.ui.theme.GVJVaultTheme
import com.example.ui.util.HomeSkeletonCatalogSlot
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
class HomeRefactorRobolectricTest {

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
    fun homeSearchExpandAndCollapse_keepsCatalogWarmAndUpdatesState() {
        composeTestRule.setContent {
            GVJVaultTheme {
                HomeScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        assertFalse(viewModel.isHomeSearchExpanded.value)
        composeTestRule.onNodeWithTag("home_catalog_list").assertIsDisplayed()

        composeTestRule.onNodeWithTag("search_action_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertTrue(viewModel.isHomeSearchExpanded.value)

        composeTestRule.onNodeWithTag("search_scenes_input")
            .assertIsDisplayed()
            .performTextInput("Test Scene")
        composeTestRule.waitForIdle()
        assertEquals("Test Scene", viewModel.searchQuery.value)

        // Underlying catalog list stays mounted in composition for zero-glitch return
        composeTestRule.onNodeWithTag("home_catalog_list").assertExists()

        composeTestRule.onNodeWithTag("clear_search_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertEquals("", viewModel.searchQuery.value)
    }

    @Test
    fun homeSearchBackPress_stepsThroughClearThenCollapse() {
        var dispatcherOwner: androidx.activity.OnBackPressedDispatcherOwner? = null
        composeTestRule.setContent {
            dispatcherOwner = LocalOnBackPressedDispatcherOwner.current
            GVJVaultTheme {
                HomeScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("search_action_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("search_scenes_input").performTextInput("Abc")
        composeTestRule.waitForIdle()
        assertTrue(viewModel.isHomeSearchExpanded.value)
        assertEquals("Abc", viewModel.searchQuery.value)

        // 1st Back clears query and keeps overlay open
        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertEquals("", viewModel.searchQuery.value)
        assertTrue(viewModel.isHomeSearchExpanded.value)

        // 2nd Back collapses overlay
        composeTestRule.runOnUiThread {
            dispatcherOwner?.onBackPressedDispatcher?.onBackPressed()
        }
        composeTestRule.waitForIdle()
        assertFalse(viewModel.isHomeSearchExpanded.value)
    }

    @Test
    fun compactCatalogLinkCard_invokesCardAndActorCallbacksAndHasButtonRole() {
        var cardClicks = 0
        var actorClicks = 0
        val scene = StashScene(
            id = "scene_1",
            title = "Sample Scene Title",
            date = "2026-01-15",
            studioName = "Studio One",
            femalePerformers = listOf(StashPerformer(id = "perf_1", name = "Jane Doe"))
        )

        composeTestRule.setContent {
            GVJVaultTheme {
                CompactCatalogLinkCard(
                    scene = scene,
                    onActorClick = { actorClicks++ },
                    onStudioClick = {},
                    onCardClick = { cardClicks++ }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("catalog_link_card_scene_1")
            .assertIsDisplayed()

        composeTestRule.onNodeWithText("Sample Scene Title")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        assertEquals(1, cardClicks)

        composeTestRule.onNodeWithText("Jane Doe")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        assertEquals(1, actorClicks)
    }

    @Test
    fun failedCatalogPlaceholderCard_displaysConciseHintAndRetriesOnClick() {
        var retryClicks = 0
        composeTestRule.setContent {
            GVJVaultTheme {
                FailedCatalogPlaceholderCard(
                    catalogTitle = "StashDB",
                    onClick = { retryClicks++ },
                    isJavStash = false,
                    cardIndex = 0,
                    errorMessage = "Missing API key for StashDB"
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Check API key · Tap to retry")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, retryClicks)
    }

    @Test
    fun updateHomeSkeletonBlueprint_updatesStateFlowAndDeduplicates() {
        val slots = listOf(
            HomeSkeletonCatalogSlot(
                catalogId = "STASHDB_TRENDING",
                isJavRatio = false,
                titleWidthFraction = 0.40f
            ),
            HomeSkeletonCatalogSlot(
                catalogId = "STASHDB_TRENDING",
                isJavRatio = false,
                titleWidthFraction = 0.40f
            ),
            HomeSkeletonCatalogSlot(
                catalogId = "JAVSTASH_TRENDING",
                isJavRatio = true,
                titleWidthFraction = 0.46f
            )
        )

        viewModel.updateHomeSkeletonBlueprint(slots)

        val current = viewModel.homeSkeletonBlueprint.value
        assertEquals(2, current.size)
        assertEquals("STASHDB_TRENDING", current[0].catalogId)
        assertEquals("JAVSTASH_TRENDING", current[1].catalogId)
        assertTrue(current[1].isJavRatio)
    }
}
