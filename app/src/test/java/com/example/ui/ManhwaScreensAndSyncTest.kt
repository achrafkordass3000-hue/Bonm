package com.example.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.AppDatabase
import com.example.data.util.CloudSyncSafetyEngine
import com.example.data.util.VaultSnapshotStore
import com.example.downloads.ManhwaDownloadManager
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaSavedItem
import com.example.ui.screens.KanimeScreen
import com.example.ui.screens.ManhwaDownloadsScreen
import com.example.ui.screens.ManhwaSavedScreen
import com.example.ui.screens.ManhwaSavedSortOption
import com.example.ui.screens.ManhwaScreen
import com.example.ui.theme.GVJVaultTheme
import com.example.util.CloudBackupCodec
import com.example.util.DecodedBackupData
import com.example.util.VaultUiPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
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
class ManhwaScreensAndSyncTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        app.getSharedPreferences("manhwa_saved_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("manhwa_downloads_manifest_v1", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        ManhwaDownloadManager.clearAll(app)
        VaultSnapshotStore.clearAll(app)
        val db = AppDatabase.getInstance(app)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun toggleSaveManhwa_deduplicatesBySeriesUrlAndExportsToCloudBackup() = runBlocking {
        val vm = MainViewModel(app)
        delay(200L)

        val series = ManhwaMediaItem(
            id = "solo_awakening",
            title = "Solo Awakening",
            posterUrl = "https://manhwaread.com/covers/solo.jpg",
            seriesUrl = "https://manhwaread.com/manhwa/solo-awakening/",
            latestChapter = "Ch. 42",
            rating = "9.4"
        )
        val sameSeriesTrailingDiff = series.copy(
            id = "solo-awakening-alt",
            seriesUrl = "https://manhwaread.com/manhwa/solo-awakening"
        )

        val nowSaved = vm.toggleSaveManhwa(series)
        assertTrue(nowSaved)
        assertTrue(vm.isManhwaSaved(series))
        assertTrue(vm.isManhwaSaved(sameSeriesTrailingDiff))
        assertEquals(1, vm.savedManhwaItems.value.size)

        vm.manhwaSavedSortOption.value = ManhwaSavedSortOption.TITLE_AZ
        val payload = vm.exportDataJson()
        val decoded = CloudBackupCodec.decode(payload).getOrThrow()

        assertEquals(1, decoded.savedManhwaItems.size)
        assertEquals("Solo Awakening", decoded.savedManhwaItems.first().title)
        assertEquals(ManhwaSavedSortOption.TITLE_AZ.name, decoded.uiPrefs?.manhwaSavedSortOption)

        val stillSaved = vm.toggleSaveManhwa(sameSeriesTrailingDiff)
        assertFalse(stillSaved)
        assertTrue(vm.savedManhwaItems.value.isEmpty())
    }

    @Test
    fun smartMergeBackup_mergesSavedManhwaAndCountsRealItems() {
        val localItem = ManhwaSavedItem(
            id = "series_1",
            title = "Series One",
            posterUrl = "https://manhwaread.com/covers/one.jpg",
            seriesUrl = "https://manhwaread.com/manhwa/series-one/",
            savedAt = 1000L
        )
        val remoteSame = ManhwaSavedItem(
            id = "series_1_alt",
            title = "Series One",
            posterUrl = "https://manhwaread.com/covers/one.jpg",
            seriesUrl = "https://manhwaread.com/manhwa/series-one",
            savedAt = 2000L
        )
        val remoteNew = ManhwaSavedItem(
            id = "series_2",
            title = "Series Two",
            posterUrl = "https://manhwaread.com/covers/two.jpg",
            seriesUrl = "https://manhwaread.com/manhwa/series-two/",
            savedAt = 3000L
        )

        val localData = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedManhwaItems = listOf(localItem),
            uiPrefs = VaultUiPreferences(manhwaSavedSortOption = ManhwaSavedSortOption.RECENTLY_SAVED.name)
        )
        val remoteData = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedManhwaItems = listOf(remoteSame, remoteNew),
            uiPrefs = VaultUiPreferences(manhwaSavedSortOption = ManhwaSavedSortOption.TITLE_ZA.name)
        )

        val mergeResult = CloudSyncSafetyEngine.smartMergeBackup(
            local = localData,
            remote = remoteData,
            preferCloudSettingsWhenLocalUnchanged = false
        )

        assertEquals(2, mergeResult.mergedData.savedManhwaItems.size)
        assertEquals(1, mergeResult.addedFromRemoteCount)

        val realCount = CloudSyncSafetyEngine.computeRealUserItemsCount(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            historyScenes = emptyList(),
            savedManhwaItems = mergeResult.mergedData.savedManhwaItems
        )
        assertEquals(2, realCount)
    }

    @Test
    fun kanimeTopBar_displaysBookOpenManhwaButtonAndNavigatesToManhwa() {
        val vm = MainViewModel(app)
        vm.navigateTo(ScreenState.Kanime)

        composeTestRule.setContent {
            GVJVaultTheme {
                KanimeScreen(viewModel = vm)
            }
        }

        composeTestRule.onNodeWithTag("kanime_manhwa_button").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Manhwa").assertIsDisplayed()
        composeTestRule.onNodeWithTag("kanime_manhwa_button").performClick()

        assertEquals(ScreenState.Manhwa, vm.screenState.value)
    }

    @Test
    fun manhwaScreen_displaysManhwaReadClientControlsAndFilterSheet() {
        val vm = MainViewModel(app)
        vm.navigateTo(ScreenState.Manhwa)

        composeTestRule.setContent {
            GVJVaultTheme {
                ManhwaScreen(
                    viewModel = vm,
                    onBack = { vm.navigateBack() }
                )
            }
        }

        composeTestRule.onNodeWithTag("manhwa_screen").assertIsDisplayed()
        composeTestRule.onNodeWithText("Manhwa").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_filter_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_downloads_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_saved_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_search_action_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_sort_pills_row").assertIsDisplayed()
        composeTestRule.onNodeWithText("Latest Releases").assertIsDisplayed()
        composeTestRule.onNodeWithText("Daily Top").assertIsDisplayed()

        composeTestRule.onNodeWithTag("manhwa_filter_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("manhwa_filter_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Ongoing").assertIsDisplayed()
        composeTestRule.onNodeWithText("Action").assertIsDisplayed()
    }

    @Test
    fun manhwaSavedScreen_rendersSavedItemAndEmptyState() {
        val vm = MainViewModel(app)
        composeTestRule.setContent {
            GVJVaultTheme {
                ManhwaSavedScreen(
                    viewModel = vm,
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("manhwa_saved_empty_card").assertIsDisplayed()

        vm.toggleSaveManhwa(
            ManhwaMediaItem(
                id = "test_manhwa",
                title = "Legend of Dawn",
                posterUrl = "",
                seriesUrl = "https://manhwaread.com/manhwa/legend-of-dawn/"
            )
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("manhwa_saved_grid").assertIsDisplayed()
        composeTestRule.onNodeWithText("Legend of Dawn").assertIsDisplayed()
    }

    @Test
    fun manhwaDownloadsScreen_rendersEmptyStateCleanly() {
        val vm = MainViewModel(app)
        composeTestRule.setContent {
            GVJVaultTheme {
                ManhwaDownloadsScreen(
                    viewModel = vm,
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("manhwa_downloads_screen").assertIsDisplayed()
        composeTestRule.onNodeWithText("Manhwa Downloads").assertIsDisplayed()
        composeTestRule.onNodeWithTag("manhwa_downloads_empty_card").assertIsDisplayed()
    }

    @Test
    fun manhwaScreen_whenVerifiedFeedIngested_displaysLoadedItemsInGrid() {
        com.example.network.ManhwaReadScraper.clearCaches()
        val html = """
            <html>
              <body>
                <div class="main-container">
                  <div class="manga-item">
                    <div class="manga-item__img">
                      <img data-src="https://cdn.manhwaread.com/covers/dawn.webp" alt="Dawn Blade" />
                    </div>
                    <a class="manga-item__link" href="https://manhwaread.com/manhwa/dawn-blade/">Dawn Blade</a>
                    <div class="manga-item__chapters"><a href="/manhwa/dawn-blade/chapter-8/">Chapter 8</a></div>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()
        val targetUrl = com.example.network.ManhwaReadScraper.buildPrimaryFeedUrl()
        assertTrue(com.example.network.ManhwaReadScraper.ingestVerifiedFeedHtml(targetUrl, html))

        val vm = MainViewModel(app)
        vm.navigateTo(ScreenState.Manhwa)
        vm.loadManhwaBrowseFeed(forceRefresh = true)

        composeTestRule.setContent {
            GVJVaultTheme {
                ManhwaScreen(
                    viewModel = vm,
                    onBack = { vm.navigateBack() }
                )
            }
        }

        composeTestRule.waitUntil(timeoutMillis = 5000L) {
            vm.manhwaFeed.value.isNotEmpty()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("manhwa_browse_grid").assertIsDisplayed()
        composeTestRule.onNodeWithText("Dawn Blade").assertIsDisplayed()
        com.example.network.ManhwaReadScraper.clearCaches()
    }
}
