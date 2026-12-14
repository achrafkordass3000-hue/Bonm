package com.example.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.AppDatabase
import com.example.data.util.CloudSyncSafetyEngine
import com.example.data.util.VaultSnapshotStore
import com.example.network.KanimeEpisodeItem
import com.example.network.KanimeSavedItem
import com.example.network.KstreamMediaItem
import com.example.ui.screens.KanimeFailedPlaceholderCard
import com.example.ui.screens.KanimePosterCardSkeleton
import com.example.ui.screens.KanimeSavedSortOption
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
class KanimeSavedAndHistoryTest {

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
        app.getSharedPreferences("kanime_saved_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("kanime_history_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        VaultSnapshotStore.clearAll(app)
        val db = AppDatabase.getInstance(app)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun toggleSaveKanime_deduplicatesByCanonicalSeriesKey() = runBlocking {
        val vm = MainViewModel(app)
        delay(200L)

        val ep1 = KstreamMediaItem(
            id = "sample-series-1",
            title = "Sample Series - Episode 1",
            posterUrl = "https://hstream.moe/images/hentai/sample-series/cover-ep-1.webp",
            episodeUrl = "https://hstream.moe/hentai/sample-series-1"
        )
        val ep2 = KstreamMediaItem(
            id = "sample-series-2",
            title = "Sample Series - Episode 2",
            posterUrl = "https://hstream.moe/images/hentai/sample-series/cover-ep-2.webp",
            episodeUrl = "https://hstream.moe/hentai/sample-series-2"
        )

        val savedNow = vm.toggleSaveKanime(ep1)
        assertTrue(savedNow)
        assertTrue(vm.isKanimeSaved(ep1))
        assertTrue(vm.isKanimeSaved(ep2))
        assertEquals(1, vm.savedKanimeItems.value.size)
        assertEquals("Sample Series", vm.savedKanimeItems.value.first().title)

        // Toggling ep2 removes the same canonical series
        val stillSaved = vm.toggleSaveKanime(ep2)
        assertFalse(stillSaved)
        assertFalse(vm.isKanimeSaved(ep1))
        assertTrue(vm.savedKanimeItems.value.isEmpty())
    }

    @Test
    fun kanimeHistory_recordsPerEpisodeAndClearsIndependentlyOfSaved() = runBlocking {
        val vm = MainViewModel(app)
        delay(200L)

        val series = KstreamMediaItem(
            id = "demo-show-1",
            title = "Demo Show",
            posterUrl = "https://hstream.moe/images/hentai/demo-show/cover-ep-1.webp",
            episodeUrl = "https://hstream.moe/hentai/demo-show-1"
        )
        vm.toggleSaveKanime(series)

        val ep1 = KanimeEpisodeItem(
            episodeNumber = 1,
            title = "Demo Show - Episode 1",
            episodeUrl = "https://hstream.moe/hentai/demo-show-1",
            posterUrl = "https://hstream.moe/images/hentai/demo-show/cover-ep-1.webp"
        )
        val ep2 = KanimeEpisodeItem(
            episodeNumber = 2,
            title = "Demo Show - Episode 2",
            episodeUrl = "https://hstream.moe/hentai/demo-show-2",
            posterUrl = "https://hstream.moe/images/hentai/demo-show/cover-ep-2.webp"
        )

        vm.recordKanimeHistory(episode = ep1, seriesItem = series)
        vm.recordKanimeHistory(episode = ep2, seriesItem = series)
        assertEquals(2, vm.kanimeHistoryItems.value.size)
        assertEquals(2, vm.kanimeHistoryItems.value.first().episodeNumber)

        // Re-watching Episode 1 moves it to the top without creating a duplicate
        vm.recordKanimeHistory(episode = ep1, seriesItem = series)
        assertEquals(2, vm.kanimeHistoryItems.value.size)
        assertEquals(1, vm.kanimeHistoryItems.value.first().episodeNumber)

        // Clearing Kanime history must NOT affect Saved Kanime
        vm.clearKanimeHistory()
        assertTrue(vm.kanimeHistoryItems.value.isEmpty())
        assertEquals(1, vm.savedKanimeItems.value.size)
    }

    @Test
    fun cloudBackupIncludesSavedKanimeButExcludesKanimeHistory() = runBlocking {
        val vm = MainViewModel(app)
        delay(200L)

        val savedSeries = KstreamMediaItem(
            id = "cloud-synced-series-1",
            title = "Cloud Synced Series",
            posterUrl = "https://hstream.moe/images/hentai/cloud-synced-series/cover-ep-1.webp",
            episodeUrl = "https://hstream.moe/hentai/cloud-synced-series-1"
        )
        vm.toggleSaveKanime(savedSeries)
        vm.kanimeSavedSortOption.value = KanimeSavedSortOption.TITLE_AZ

        val localOnlyEpisode = KanimeEpisodeItem(
            episodeNumber = 3,
            title = "Local Only History Episode Title",
            episodeUrl = "https://hstream.moe/hentai/local-only-secret-ep-3",
            posterUrl = "https://hstream.moe/images/hentai/local-only-secret/cover-ep-3.webp"
        )
        vm.recordKanimeHistory(episode = localOnlyEpisode)

        val payload = vm.exportDataJson()
        val decoded = CloudBackupCodec.decode(payload).getOrThrow()

        assertEquals(1, decoded.savedKanimeItems.size)
        assertEquals("Cloud Synced Series", decoded.savedKanimeItems.first().title)
        assertEquals(KanimeSavedSortOption.TITLE_AZ.name, decoded.uiPrefs?.kanimeSavedSortOption)

        // Confirm local-only Kanime history URL/title is never serialized into Supabase cloud backup
        assertFalse(payload.contains("local-only-secret-ep-3"))
        assertTrue(decoded.historyScenes.none { it.title.contains("Local Only History Episode Title") })
    }

    @Test
    fun smartMergeBackup_mergesSavedKanimeAndCountsRealItems() {
        val localItem = KanimeSavedItem(
            id = "series-a",
            title = "Series A",
            posterUrl = "https://hstream.moe/images/hentai/series-a/cover-ep-1.webp",
            episodeUrl = "https://hstream.moe/hentai/series-a-1",
            savedAt = 1000L
        )
        val remoteSameSeriesDiffEpisode = KanimeSavedItem(
            id = "series-a-ep-2",
            title = "Series A - Episode 2",
            posterUrl = "https://hstream.moe/images/hentai/series-a/cover-ep-2.webp",
            episodeUrl = "https://hstream.moe/hentai/series-a-2",
            savedAt = 2000L
        )
        val remoteNewSeries = KanimeSavedItem(
            id = "series-b",
            title = "Series B",
            posterUrl = "https://hstream.moe/images/hentai/series-b/cover-ep-1.webp",
            episodeUrl = "https://hstream.moe/hentai/series-b-1",
            savedAt = 3000L
        )

        val localData = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedKanimeItems = listOf(localItem),
            uiPrefs = VaultUiPreferences(kanimeSavedSortOption = KanimeSavedSortOption.OLDEST_SAVED.name)
        )
        val remoteData = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedKanimeItems = listOf(remoteSameSeriesDiffEpisode, remoteNewSeries),
            uiPrefs = VaultUiPreferences(kanimeSavedSortOption = KanimeSavedSortOption.RECENTLY_SAVED.name)
        )

        val mergeResult = CloudSyncSafetyEngine.smartMergeBackup(
            local = localData,
            remote = remoteData,
            preferCloudSettingsWhenLocalUnchanged = false
        )

        assertEquals(2, mergeResult.mergedData.savedKanimeItems.size)
        assertEquals(1, mergeResult.addedFromRemoteCount)

        val realItemsCount = CloudSyncSafetyEngine.computeRealUserItemsCount(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            historyScenes = emptyList(),
            savedKanimeItems = mergeResult.mergedData.savedKanimeItems
        )
        assertEquals(2, realItemsCount)
    }

    @Test
    fun kanimeFailedPlaceholderCard_showsOfflineHintOnLeadingCardAndRetriesOnClick() {
        var retryClicks = 0
        composeTestRule.setContent {
            GVJVaultTheme {
                KanimeFailedPlaceholderCard(
                    catalogTitle = "Recently Uploaded",
                    onClick = { retryClicks++ },
                    cardIndex = 0,
                    errorMessage = "No internet connection",
                    modifier = Modifier
                        .width(134.dp)
                        .testTag("kanime_failed_card_test_0")
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("kanime_failed_card_test_0")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

        composeTestRule.onNodeWithText("No internet · Tap to retry")
            .assertIsDisplayed()
            .performClick()

        assertEquals(1, retryClicks)
    }

    @Test
    fun kanimePosterCardSkeleton_rendersWithSynchronizedPhaseProvider() {
        composeTestRule.setContent {
            GVJVaultTheme {
                KanimePosterCardSkeleton(
                    modifier = Modifier
                        .width(134.dp)
                        .testTag("kanime_skeleton_card_test"),
                    cardIndex = 0,
                    phaseProvider = { 0.4f },
                    staggerIndex = 1
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("kanime_skeleton_card_test").assertIsDisplayed()
    }
}
