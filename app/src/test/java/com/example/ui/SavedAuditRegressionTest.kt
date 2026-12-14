package com.example.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.AppDatabase
import com.example.data.local.entity.LinkEntity
import com.example.data.util.VaultSnapshotStore
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenSavedPost
import com.example.network.SexMexScraper
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.ui.screens.BookmarksScreen
import com.example.ui.screens.SavedSceneSortEngine
import com.example.ui.screens.SavedSceneSortOption
import com.example.ui.screens.SavedScreen
import com.example.ui.screens.SavedSortOption
import com.example.ui.screens.filterAndSortSavedCreators
import com.example.ui.screens.filterAndSortSavedPosts
import com.example.ui.theme.GVJVaultTheme
import com.example.util.PornhubCoverCache
import com.example.util.SexMexCoverCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SavedAuditRegressionTest {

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
        app.getSharedPreferences("onlyhaven_saved_creators_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("pawchive_saved_creators_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("pawchive_saved_posts_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("saved_catalog_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        VaultSnapshotStore.clearAll(app)
        val db = AppDatabase.getInstance(app)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun savedSceneSortEngine_precomputedKeysAndSearchMatchExpectedSemantics() {
        val manualOlder = LinkEntity(
            id = "manual-1",
            stashDbId = null,
            title = "Scene 2",
            assignedDate = 1_700_000_000_000L, // 2023-11-14
            createdAt = 100L
        )
        val manualNewer = LinkEntity(
            id = "manual-2",
            stashDbId = null,
            title = "Scene 10",
            assignedDate = 1_710_000_000_000L, // 2024-03-09
            createdAt = 500L
        )
        val scenes = listOf(
            StashScene(
                id = "manual-1",
                title = "Scene 2",
                studioName = "Studio Alpha",
                durationSeconds = 900,
                femalePerformers = listOf(StashPerformer(id = "p1", name = "Jane Doe", gender = "FEMALE"))
            ),
            StashScene(
                id = "manual-2",
                title = "Scene 10",
                studioName = "Studio Beta",
                durationSeconds = 1800,
                allPerformers = listOf(StashPerformer(id = "pm1", name = "Male Actor", gender = "MALE")),
                femalePerformers = emptyList()
            ),
            StashScene(
                id = "future-1",
                title = "[Preview] Scene 1",
                date = "2099-12-31",
                durationSeconds = 2400
            ),
            StashScene(
                id = "undated-1",
                title = "Aardvark",
                date = null,
                durationSeconds = null
            ),
            StashScene(
                id = "jav-1",
                title = "Full Title With Code SSIS-123",
                code = "SSIS-123",
                date = "2024-01-15",
                isJavStash = true,
                durationSeconds = 3600
            )
        )
        val links = listOf(manualOlder, manualNewer)

        // ADD_SCENE keeps manual links ordered newest createdAt first
        val addOnly = SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = scenes,
            allLinks = links,
            sortOption = SavedSceneSortOption.ADD_SCENE
        )
        assertEquals(listOf("manual-2", "manual-1"), addOnly.map { it.id })

        // RELEASE_DATE_NEWEST: past newest first, then future soonest first, then undated
        val newest = SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = scenes,
            allLinks = links,
            sortOption = SavedSceneSortOption.RELEASE_DATE_NEWEST
        )
        assertEquals(listOf("manual-2", "jav-1", "manual-1", "future-1", "undated-1"), newest.map { it.id })

        // RELEASE_DATE_OLDEST: oldest dated first, undated last
        val oldest = SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = scenes,
            allLinks = links,
            sortOption = SavedSceneSortOption.RELEASE_DATE_OLDEST
        )
        assertEquals(listOf("manual-1", "jav-1", "manual-2", "future-1", "undated-1"), oldest.map { it.id })

        // TITLE_AZ: natural numeric sort ignoring leading bracket noise
        val titleAz = SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = scenes,
            allLinks = links,
            sortOption = SavedSceneSortOption.TITLE_AZ
        )
        assertEquals(listOf("undated-1", "future-1", "manual-1", "manual-2", "jav-1"), titleAz.map { it.id })

        // TITLE_ZA: reverse natural order, empty/missing last
        val titleZa = SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = scenes,
            allLinks = links,
            sortOption = SavedSceneSortOption.TITLE_ZA
        )
        assertEquals(listOf("jav-1", "manual-2", "manual-1", "future-1", "undated-1"), titleZa.map { it.id })

        // DURATION: longest first, null last
        val duration = SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = scenes,
            allLinks = links,
            sortOption = SavedSceneSortOption.DURATION
        )
        assertEquals(listOf("jav-1", "future-1", "manual-2", "manual-1", "undated-1"), duration.map { it.id })

        // Search respects blockMalePerformers
        val unblockedMaleMatch = SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = scenes,
            allLinks = links,
            sortOption = SavedSceneSortOption.RECENTLY_SAVED,
            searchQuery = "Male Actor",
            blockMalePerformers = false
        )
        assertEquals(listOf("manual-2"), unblockedMaleMatch.map { it.id })

        val blockedMaleMatch = SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = scenes,
            allLinks = links,
            sortOption = SavedSceneSortOption.RECENTLY_SAVED,
            searchQuery = "Male Actor",
            blockMalePerformers = true
        )
        assertTrue(blockedMaleMatch.isEmpty())
    }

    @Test
    fun normalizeSavedScene_threadLocalDateFormatIsThreadSafeUnderConcurrency() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val link = LinkEntity(
                id = "t-scene",
                title = "Dated Scene",
                assignedDate = 1_710_000_000_000L // 2024-03-09 in local TZ -> deterministic per thread
            )
            val expected = SavedSceneSortEngine.normalizeSavedScene(
                StashScene(id = "t-scene", title = "Dated Scene"),
                link
            ).date
            assertNotNull(expected)
            val latch = CountDownLatch(1)
            val futures = (0 until 64).map { idx ->
                pool.submit<String?> {
                    latch.await(2, TimeUnit.SECONDS)
                    SavedSceneSortEngine.normalizeSavedScene(
                        StashScene(id = "t-scene-$idx", title = "Dated Scene $idx"),
                        link
                    ).date
                }
            }
            latch.countDown()
            futures.forEach { future ->
                assertEquals(expected, future.get(5, TimeUnit.SECONDS))
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun sharedCreatorAndPostFilterSortHelpers_workConsistentlyForOnlyhavenAndPawchive() {
        val creators = listOf(
            OnlyhavenCreator("c1", "alpha", "Zeta Model", "onlyfans", "", "", "", postCount = 5, savedAt = 100L),
            OnlyhavenCreator("c2", "beta", "Alpha Creator", "patreon", "", "", "", postCount = 40, savedAt = 300L),
            OnlyhavenCreator("c3", "gamma", "Mid Artist", "fansly", "", "", "", postCount = 12, savedAt = 200L)
        )
        assertEquals(
            listOf("c2", "c3", "c1"),
            filterAndSortSavedCreators(creators, "", SavedSortOption.RECENTLY_ADDED).map { it.id }
        )
        assertEquals(
            listOf("c2", "c3", "c1"),
            filterAndSortSavedCreators(creators, "", SavedSortOption.NAME_ASC).map { it.id }
        )
        assertEquals(
            listOf("c2", "c3", "c1"),
            filterAndSortSavedCreators(creators, "", SavedSortOption.MOST_POSTS).map { it.id }
        )
        assertEquals(
            listOf("c2"),
            filterAndSortSavedCreators(creators, "PATR", SavedSortOption.RECENTLY_ADDED).map { it.id }
        )

        val imagePost = OnlyhavenSavedPost(
            id = "p1",
            mediaItem = OnlyhavenMediaItem(
                id = "m1",
                sha256 = "s1",
                kind = "image",
                mimeType = "image/jpeg",
                originalFilename = "photo_set.jpg",
                width = 100,
                height = 100,
                durationMs = null,
                thumbnailUrl = "https://example.com/1.jpg",
                originalUrl = "https://example.com/1.jpg",
                postCaption = "Beach Shoot"
            ),
            creatorId = "c1",
            creatorName = "alpha",
            creatorDisplayName = "Zeta Model",
            creatorService = "onlyfans",
            creatorAvatarUrl = "",
            savedAt = 100L
        )
        val videoPost = OnlyhavenSavedPost(
            id = "p2",
            mediaItem = OnlyhavenMediaItem(
                id = "m2",
                sha256 = "s2",
                kind = "video",
                mimeType = "video/mp4",
                originalFilename = "clip.mp4",
                width = 100,
                height = 100,
                durationMs = 5000L,
                thumbnailUrl = "https://example.com/2.jpg",
                originalUrl = "https://example.com/2.mp4",
                postCaption = "Studio Reel"
            ),
            creatorId = "c2",
            creatorName = "beta",
            creatorDisplayName = "Alpha Creator",
            creatorService = "patreon",
            creatorAvatarUrl = "",
            savedAt = 250L
        )

        val videosOnly = filterAndSortSavedPosts(
            posts = listOf(imagePost, videoPost),
            searchQuery = "reel",
            sortOption = SavedSortOption.NAME_ASC
        ) { it.mediaItem.kind == "video" }
        assertEquals(listOf("p2"), videosOnly.map { it.id })
    }

    @Test
    fun deleteSavedScenesAndDeleteLink_evictCachesClearStreamsAndRemoveBookmarks() = runBlocking {
        val vm = MainViewModel(app)
        delay(200L)

        val phScene = StashScene(
            id = "ph_viewkey123",
            title = "Pornhub Scene",
            studioId = "pornhub",
            studioName = "PornHub",
            coverUrl = "https://ei.phncdn.com/videos/2024/1/thumb.jpg"
        )
        val sexMexSlug = "sample-scene-clean"
        val sexMexScene = StashScene(
            id = "sexmex:$sexMexSlug",
            title = "SexMex Scene",
            studioId = "sexmex",
            studioName = "SexMex",
            coverUrl = "https://sexmex.xxx/contentthumbs/123.jpg"
        )

        // Seed Pornhub and SexMex cached files on disk (> 1024 bytes so getCachedCoverFile accepts them)
        val phCacheFile = File(File(app.filesDir, "pornhub_cover_cache").apply { mkdirs() }, "${PornhubCoverCache.getCacheKey(phScene.id)}.jpg")
        phCacheFile.writeBytes(ByteArray(2048) { 1 })
        assertNotNull(PornhubCoverCache.getCachedCoverFile(app, phScene.id))

        val sexMexCanonical = (SexMexScraper.canonicalizeSceneUrl(sexMexScene.id) ?: sexMexScene.id).lowercase(Locale.US)
        val sexMexHash = sha1Hex(sexMexCanonical)
        val sexMexCacheFile = File(File(app.filesDir, "sexmex_cover_cache").apply { mkdirs() }, "$sexMexHash.jpg")
        sexMexCacheFile.writeBytes(ByteArray(2048) { 2 })
        assertNotNull(SexMexCoverCache.getCachedCoverFile(app, sexMexScene.id))

        // Save both scenes + streams + bookmarks
        vm.saveSceneWithEmbeddedStreams(
            phScene,
            EmbeddedSceneStreams(urlHD = "https://example.com/ph.mp4")
        )
        vm.saveSceneWithEmbeddedStreams(
            sexMexScene,
            EmbeddedSceneStreams(urlHD = "https://example.com/sm.mp4")
        )
        vm.toggleBookmark(phScene.id)
        vm.toggleBookmark(sexMexScene.id)

        withTimeout(3000L) {
            while (vm.savedCatalogScenes.value.size < 2) {
                delay(20L)
            }
        }
        assertNotNull(vm.sessionSceneStreams.value[phScene.id.lowercase(Locale.US)])
        assertTrue(vm.bookmarkedIds.value.contains(phScene.id))

        // 1) Delete phScene via deleteSavedScenes
        var callbackCount = -1
        vm.deleteSavedScenes(listOf(phScene)) { callbackCount = it }
        withTimeout(3000L) {
            while (callbackCount < 0) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                delay(20L)
            }
        }
        assertEquals(1, callbackCount)
        assertFalse(vm.savedCatalogScenes.value.any { it.id == phScene.id })
        assertNull(vm.sessionSceneStreams.value[phScene.id.lowercase(Locale.US)])
        assertFalse(vm.bookmarkedIds.value.contains(phScene.id))
        assertNull(PornhubCoverCache.getCachedCoverFile(app, phScene.id))

        // 2) Delete sexMexScene via deleteLink
        vm.deleteLink(sexMexScene.id)
        withTimeout(3000L) {
            while (vm.savedCatalogScenes.value.any { it.id == sexMexScene.id } ||
                SexMexCoverCache.getCachedCoverFile(app, sexMexScene.id) != null
            ) {
                delay(20L)
            }
        }
        assertNull(vm.sessionSceneStreams.value[sexMexScene.id.lowercase(Locale.US)])
        assertFalse(vm.bookmarkedIds.value.contains(sexMexScene.id))
        assertNull(SexMexCoverCache.getCachedCoverFile(app, sexMexScene.id))
    }

    @Test
    fun concurrentOnlyhavenAndPawchiveSaves_preserveAllUpdatesWithoutLostMutations() = runBlocking {
        val vm = MainViewModel(app)
        delay(200L)

        val ohCreators = (1..10).map { i ->
            OnlyhavenCreator(
                id = "oh_$i",
                name = "oh_user_$i",
                displayName = "OH User $i",
                service = "onlyfans",
                profileUrl = "https://cum.st/creators/onlyfans/oh_$i",
                avatarUrl = "",
                headerUrl = ""
            )
        }
        val pawCreators = (1..10).map { i ->
            OnlyhavenCreator(
                id = "paw_$i",
                name = "paw_user_$i",
                displayName = "Paw User $i",
                service = "patreon",
                profileUrl = "https://pawchive.pw/creators/patreon/paw_$i",
                avatarUrl = "",
                headerUrl = ""
            )
        }

        coroutineScope {
            ohCreators.map { c ->
                async(Dispatchers.Default) { vm.toggleSaveOnlyhavenCreator(c) }
            }.awaitAll()
            pawCreators.map { c ->
                async(Dispatchers.Default) { vm.toggleSavePawchiveCreator(c) }
            }.awaitAll()
        }

        assertEquals(10, vm.savedOnlyhavenCreators.value.size)
        assertEquals(10, vm.savedPawchiveCreators.value.size)

        // Ensure disk persistence eventually flushes all 10 entries for each store without stale overwrites
        var ohJson = ""
        var pawJson = ""
        withTimeout(3000L) {
            while (true) {
                ohJson = app.getSharedPreferences("onlyhaven_saved_creators_prefs", Context.MODE_PRIVATE)
                    .getString("saved_creators_json", "").orEmpty()
                pawJson = app.getSharedPreferences("pawchive_saved_creators_prefs", Context.MODE_PRIVATE)
                    .getString("saved_creators_json", "").orEmpty()
                val allPresent = (1..10).all { i ->
                    ohJson.contains("\"oh_$i\"") && pawJson.contains("\"paw_$i\"")
                }
                if (allPresent) break
                delay(25L)
            }
        }
        (1..10).forEach { i ->
            assertTrue("Missing oh_$i in persisted JSON", ohJson.contains("\"oh_$i\""))
            assertTrue("Missing paw_$i in persisted JSON", pawJson.contains("\"paw_$i\""))
        }
    }

    @Test
    fun savedScreen_multiSelectExitRestoresSearchBarWhenQueryIsNonEmpty() {
        val vm = MainViewModel(app)
        val scene1 = StashScene(id = "saved_ui_1", title = "Alpha Horizon")
        val scene2 = StashScene(id = "saved_ui_2", title = "Beta Sunset")
        vm.saveSceneWithEmbeddedStreams(scene1, EmbeddedSceneStreams())
        vm.saveSceneWithEmbeddedStreams(scene2, EmbeddedSceneStreams())

        composeTestRule.setContent {
            GVJVaultTheme {
                SavedScreen(viewModel = vm, onBack = {})
            }
        }
        composeTestRule.waitForIdle()

        // Expand search and filter down to Alpha Horizon
        composeTestRule.onNodeWithTag("saved_screen_search_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("saved_screen_search_input").performTextInput("Alpha")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Alpha Horizon").assertIsDisplayed()

        // Long press the card to open actions sheet, then choose Select Multiple
        composeTestRule.onNodeWithText("Alpha Horizon").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("saved_sheet_multi_select_option").performClick()
        composeTestRule.waitForIdle()

        // Multi-select header is active
        composeTestRule.onNodeWithTag("saved_multi_select_close_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // Exiting multi-select restores the expanded search input because query "Alpha" is still active
        composeTestRule.onNodeWithTag("saved_screen_search_input").assertIsDisplayed()
    }

    @Test
    fun bookmarksScreen_sortMenuUpdatesBookmarksSortModeInsteadOfVaultSortMode() {
        val vm = MainViewModel(app)
        val initialVaultSort = vm.sortMode.value
        assertEquals(SortMode.CARD_NEWEST, vm.bookmarksSortMode.value)

        composeTestRule.setContent {
            GVJVaultTheme {
                BookmarksScreen(viewModel = vm)
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("sort_action_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Recently Added").performClick()
        composeTestRule.waitForIdle()

        assertEquals(SortMode.RECENTLY_ADDED, vm.bookmarksSortMode.value)
        assertEquals(initialVaultSort, vm.sortMode.value)
    }

    private fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                append(String.format(Locale.US, "%02x", b))
            }
        }
    }
}
