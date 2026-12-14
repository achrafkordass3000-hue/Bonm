package com.example.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.LinkEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.util.CloudSyncSafetyEngine
import com.example.network.SexMexScraper
import com.example.network.StashScene
import com.example.ui.components.glass.LiquidGlassNavItem
import com.example.ui.components.glass.LiquidGlassNavigationBar
import com.example.ui.screens.SavedSceneSortEngine
import com.example.ui.screens.SavedSceneSortOption
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.resolveDirectoryActorDisplayName
import com.example.ui.theme.GVJVaultTheme
import com.example.util.CloudBackupCodec
import com.example.util.DecodedBackupData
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
class AppEnhancementsVerificationTest {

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
    fun logoOnLandscape_defaultEnabledAndSupabaseRoundTripAndSmartMerge() {
        val defaults = SettingsEntity()
        assertTrue(defaults.logoOnLandscape)

        // Explicit true round-trips
        val encodedTrue = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = defaults,
            compress = false
        )
        val decodedTrue = CloudBackupCodec.decode(encodedTrue.payload).getOrThrow()
        assertTrue(decodedTrue.settings!!.logoOnLandscape)

        // Explicit false must NEVER revert to default true during decode or smart merge
        val encodedFalse = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = defaults.copy(logoOnLandscape = false),
            compress = false
        )
        val decodedFalse = CloudBackupCodec.decode(encodedFalse.payload, SettingsEntity()).getOrThrow()
        assertFalse(decodedFalse.settings!!.logoOnLandscape)

        val mergedRemoteFalse = CloudSyncSafetyEngine.smartMergeBackup(
            local = DecodedBackupData(
                links = emptyList(),
                actors = emptyList(),
                studios = emptyList(),
                bookmarkedIds = emptySet(),
                savedCatalogScenes = emptyList(),
                settings = SettingsEntity(logoOnLandscape = true)
            ),
            remote = decodedFalse,
            preferCloudSettingsWhenLocalUnchanged = true,
            maxHistoryCount = 30
        )
        assertFalse(mergedRemoteFalse.mergedData.settings!!.logoOnLandscape)
    }

    @Test
    fun directory_hidesSexMexSuffixFromPerformers() {
        val sexMexActor = ActorEntity(
            id = "a-sm-1",
            stashDbId = SexMexScraper.buildSexMexActorId("https://sexmex.xxx/tour/models/MiaMarin.html", "Mia Marin"),
            name = SexMexScraper.formatSexMexActorCatalogName("Mia Marin")
        )
        val stashActor = ActorEntity(
            id = "a-st-1",
            stashDbId = "stash-1",
            name = "Alice March"
        )
        assertEquals("Mia Marin (SexMex)", sexMexActor.name)
        assertEquals("Mia Marin", resolveDirectoryActorDisplayName(sexMexActor))
        assertEquals("Alice March", resolveDirectoryActorDisplayName(stashActor))
    }

    @Test
    fun savedSceneSortEngine_filtersSexMexPornhubAndXhamsterAccurately() {
        val smByScene = StashScene(id = "sexmex:1", title = "SM Scene", studioId = "sexmex", studioName = "SexMex")
        val smByLink = StashScene(id = "manual-sm", title = "Manual SM")
        val phByScene = StashScene(id = "ph_123", title = "PH Scene", studioId = "pornhub", studioName = "PornHub")
        val xhByScene = StashScene(id = "xh_456", title = "XH Scene", studioId = "xhamster", studioName = "xHamster")
        val otherScene = StashScene(id = "stash-999", title = "Stash Scene")

        val links = listOf(
            LinkEntity(
                id = "manual-sm",
                title = "Manual SM",
                coverImage = "",
                urlHD = "https://sexmex.xxx/tour/updates/Test.html"
            )
        )
        val all = listOf(smByScene, smByLink, phByScene, xhByScene, otherScene)

        assertEquals(
            listOf("sexmex:1", "manual-sm"),
            SavedSceneSortEngine.sortAndFilterSavedScenes(all, links, SavedSceneSortOption.SEXMEX).map { it.id }
        )
        assertEquals(
            listOf("ph_123"),
            SavedSceneSortEngine.sortAndFilterSavedScenes(all, links, SavedSceneSortOption.PORNHUB).map { it.id }
        )
        assertEquals(
            listOf("xh_456"),
            SavedSceneSortEngine.sortAndFilterSavedScenes(all, links, SavedSceneSortOption.XHAMSTER).map { it.id }
        )
    }

    @Test
    fun liquidGlassNavigationBar_selectsAndReselectsSmoothly() {
        var selectedId by mutableStateOf("home")
        var selectedItem: LiquidGlassNavItem? = null
        var reselectedItem: LiquidGlassNavItem? = null

        composeTestRule.setContent {
            GVJVaultTheme {
                LiquidGlassNavigationBar(
                    selectedId = selectedId,
                    onItemSelected = { item ->
                        selectedItem = item
                        selectedId = item.id
                    },
                    onItemReselected = { item ->
                        reselectedItem = item
                    }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_item_home").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertEquals("home", reselectedItem?.id)

        composeTestRule.onNodeWithTag("nav_item_settings").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertEquals("settings", selectedItem?.id)
        assertEquals("settings", selectedId)
    }

    @Test
    fun settingsScreen_transitionsAcrossSubSectionsAndBackCleanly() {
        viewModel.navigateTo(ScreenState.Settings)
        composeTestRule.setContent {
            GVJVaultTheme {
                SettingsScreen(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        val rowTagToTitle = listOf(
            "settings_display_row" to "Display",
            "settings_captions_row" to "Captions",
            "settings_catalogues_row" to "Catalogues Management",
            "settings_notifications_row" to "Notifications",
            "settings_privacy_row" to "Privacy",
            "settings_filter_row" to "Filter",
            "settings_integrations_row" to "Integrations",
            "settings_sample_data_row" to "Sample Dataset",
            "settings_profile_row" to "Account"
        )

        for ((rowTag, expectedTitle) in rowTagToTitle) {
            try {
                composeTestRule.onNodeWithTag(rowTag).performScrollTo().assertIsDisplayed().performClick()
                composeTestRule.waitForIdle()
                composeTestRule.onNode(
                    androidx.compose.ui.test.hasTestTag("settings_topbar_title") and
                        androidx.compose.ui.test.hasText(expectedTitle)
                ).assertIsDisplayed()
                composeTestRule.onNodeWithTag("back_button").assertIsDisplayed().performClick()
                composeTestRule.waitForIdle()
                composeTestRule.onNode(
                    androidx.compose.ui.test.hasTestTag("settings_topbar_title") and
                        androidx.compose.ui.test.hasText("Settings")
                ).assertIsDisplayed()
            } catch (t: Throwable) {
                throw AssertionError("Failed on Settings section '$expectedTitle' (rowTag=$rowTag): ${t.message}", t)
            }
        }
    }
}
