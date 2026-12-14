package com.example.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.SettingsConfirmBottomSheet
import com.example.ui.screens.ActorProfileHeader
import com.example.ui.screens.ActorStudioScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.SavedCreatorsScreen
import com.example.ui.screens.StudioProfileHeader
import com.example.ui.theme.GVJVaultTheme
import com.example.ui.theme.icons.AppIconRole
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
@Config(sdk = [34])
class ProfileGesturesAndHeaderSearchTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var viewModel: MainViewModel
    private lateinit var clipboardManager: ClipboardManager

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        viewModel = MainViewModel(app)
        clipboardManager = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    }

    @Test
    fun actorProfileHeader_longPressName_copiesNameToClipboard() {
        composeTestRule.setContent {
            GVJVaultTheme {
                ActorProfileHeader(
                    displayName = "Eva Elfie",
                    avatarUrl = "",
                    isResolvingAvatar = false,
                    posX = 0.5f,
                    posY = 0.5f,
                    zoom = 1f,
                    isFavorited = false,
                    onAvatarClick = {},
                    onHeartClick = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("actor_profile_name").performTouchInput { longClick() }
        composeTestRule.waitForIdle()

        val copied = clipboardManager.primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("Eva Elfie", copied)
    }

    @Test
    fun studioProfileHeader_longPressNameCopiesAndLogoTapOpensBlockSheet() {
        var blockSheetOpened = false
        var bgDialogOpened = false

        composeTestRule.setContent {
            GVJVaultTheme {
                var showBlockSheet by remember { mutableStateOf(false) }
                StudioProfileHeader(
                    displayName = "Vixen",
                    logoUrl = "",
                    logoBgColor = Color.Black,
                    isResolvingLogo = false,
                    isFavorited = false,
                    parentStudioName = null,
                    subStudiosCount = 0,
                    onParentStudioClick = {},
                    onSubStudiosClick = {},
                    onLogoClick = {
                        blockSheetOpened = true
                        showBlockSheet = true
                    },
                    onLogoLongClick = { bgDialogOpened = true },
                    onNameLongClick = {},
                    onHeartClick = {}
                )
                if (showBlockSheet) {
                    SettingsConfirmBottomSheet(
                        title = "Block Vixen?",
                        subtitle = "Hidden from all feeds",
                        message = "Confirm blocking Vixen.",
                        confirmLabel = "Block Studio",
                        cancelLabel = "Cancel",
                        isDanger = true,
                        iconRole = AppIconRole.STUDIO,
                        cancelTestTag = "studio_cancel_block_button",
                        confirmTestTag = "studio_confirm_block_button",
                        onConfirm = { showBlockSheet = false },
                        onDismissRequest = { showBlockSheet = false }
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // Long-pressing studio name copies name cleanly and does NOT open Block Studio sheet
        composeTestRule.onNodeWithTag("studio_profile_name").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        assertEquals("Vixen", clipboardManager.primaryClip?.getItemAt(0)?.text?.toString())
        assertFalse(blockSheetOpened)

        // Tapping studio circular logo opens Block Studio bottom sheet
        composeTestRule.onNodeWithTag("studio_profile_logo").performClick()
        composeTestRule.waitForIdle()
        assertTrue(blockSheetOpened)
        assertFalse(bgDialogOpened)
        composeTestRule.onNodeWithTag("studio_confirm_block_button").assertIsDisplayed()
    }

    @Test
    fun historyScreen_topBarUsesHomeStyleInlineSingleRowSearch() {
        composeTestRule.setContent {
            GVJVaultTheme {
                HistoryScreen(viewModel = viewModel, onBack = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("history_screen_sort_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("history_screen_search_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("history_screen_sort_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("history_screen_search_input")
            .assertIsDisplayed()
            .performTextInput("Kaho")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("history_screen_search_input_clear")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        // Close inline search via leading back button
        composeTestRule.onNodeWithTag("history_screen_search_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("history_screen_sort_button").assertIsDisplayed()
    }

    @Test
    fun downloadsScreen_topBarUsesHomeStyleInlineSingleRowSearch() {
        composeTestRule.setContent {
            GVJVaultTheme {
                DownloadsScreen(viewModel = viewModel, onBack = {})
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("downloads_sort_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("downloads_search_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("downloads_sort_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("downloads_search_input")
            .assertIsDisplayed()
            .performTextInput("Scene")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("downloads_search_input_clear")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("downloads_search_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("downloads_sort_button").assertIsDisplayed()
    }

    @Test
    fun directoryScreen_topBarUsesHomeStyleInlineSingleRowSearch() {
        viewModel.setActorStudioActiveTab(ActorStudioTab.ACTORS)
        composeTestRule.setContent {
            GVJVaultTheme {
                ActorStudioScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("sort_actors_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("search_actors_action_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("sort_actors_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("search_actors_input")
            .assertIsDisplayed()
            .performTextInput("Mia")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("search_actors_input_clear")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("search_actors_action_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sort_actors_button").assertIsDisplayed()
    }

    @Test
    fun savedCreatorsScreen_topBarUsesHomeStyleInlineSingleRowSearch() {
        composeTestRule.setContent {
            GVJVaultTheme {
                SavedCreatorsScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onlyhaven_sort_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("saved_onlyhaven_search_toggle_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onlyhaven_sort_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("saved_onlyhaven_search_input")
            .assertIsDisplayed()
            .performTextInput("Cosplay")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("saved_onlyhaven_search_input")
            .assertTextContains("Cosplay")

        composeTestRule.onNodeWithTag("saved_onlyhaven_search_input_clear")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("saved_onlyhaven_search_toggle_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onlyhaven_sort_button").assertIsDisplayed()
    }
}
