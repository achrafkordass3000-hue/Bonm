package com.example.ui

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.AppDatabase
import com.example.data.util.CloudSyncSafetyEngine
import com.example.data.util.VaultSnapshotStore
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenSavedPost
import com.example.util.CloudBackupCodec
import com.example.util.DecodedBackupData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PawchiveSavedSeparationTest {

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
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        VaultSnapshotStore.clearAll(app)
        val db = AppDatabase.getInstance(app)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun startupAutomaticallyMigratesPawchiveItemsOutOfOnlyhavenPrefs() = runBlocking {
        // Seed legacy Onlyhaven SharedPreferences containing mixed Onlyhaven + Pawchive items
        val legacyCreatorsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "oh_1")
                put("name", "onlyfans_model")
                put("displayName", "Onlyfans Model")
                put("service", "onlyfans")
                put("profileUrl", "https://cum.st/creators/onlyfans/oh_1")
                put("avatarUrl", "https://img.cum.st/oh_1.webp")
                put("headerUrl", "")
                put("savedAt", 1000L)
            })
            put(JSONObject().apply {
                put("id", "paw_1")
                put("name", "paw_artist")
                put("displayName", "Paw Artist")
                put("service", "patreon")
                put("profileUrl", "https://pawchive.pw/creators/patreon/paw_1")
                put("avatarUrl", "https://pawchive.pw/icons/patreon/paw_1.webp")
                put("headerUrl", "")
                put("savedAt", 2000L)
            })
        }.toString()

        val legacyPostsJson = JSONArray().apply {
            put(JSONObject().apply {
                put("id", "onlyfans_p1")
                put("creatorId", "oh_1")
                put("creatorName", "onlyfans_model")
                put("creatorDisplayName", "Onlyfans Model")
                put("creatorService", "onlyfans")
                put("creatorAvatarUrl", "https://img.cum.st/oh_1.webp")
                put("savedAt", 1500L)
                put("mediaItem", JSONObject().apply {
                    put("id", "m_oh_1")
                    put("sha256", "sha_oh_1")
                    put("kind", "image")
                    put("mimeType", "image/jpeg")
                    put("originalFilename", "oh.jpg")
                    put("width", 1000)
                    put("height", 1000)
                    put("thumbnailUrl", "https://img.cum.st/thumb.webp")
                    put("originalUrl", "https://e1.cum.st/orig.jpg")
                    put("postId", "p1")
                })
            })
            put(JSONObject().apply {
                put("id", "patreon_p2")
                put("creatorId", "paw_1")
                put("creatorName", "paw_artist")
                put("creatorDisplayName", "Paw Artist")
                put("creatorService", "patreon")
                put("creatorAvatarUrl", "https://pawchive.pw/icons/patreon/paw_1.webp")
                put("savedAt", 2500L)
                put("mediaItem", JSONObject().apply {
                    put("id", "m_paw_2")
                    put("sha256", "pawchive_sha_2")
                    put("kind", "image")
                    put("mimeType", "image/png")
                    put("originalFilename", "art.png")
                    put("width", 1200)
                    put("height", 1200)
                    put("thumbnailUrl", "https://pawchive.pw/thumb/art.webp")
                    put("originalUrl", "https://pawchive.pw/data/art.png")
                    put("postId", "p2")
                })
            })
        }.toString()

        app.getSharedPreferences("onlyhaven_saved_creators_prefs", Context.MODE_PRIVATE)
            .edit().putString("saved_creators_json", legacyCreatorsJson).commit()
        app.getSharedPreferences("onlyhaven_saved_posts_prefs", Context.MODE_PRIVATE)
            .edit().putString("saved_posts_json", legacyPostsJson).commit()

        val vm = MainViewModel(app)
        kotlinx.coroutines.withTimeout(5000L) {
            while (vm.savedPawchiveCreators.value.isEmpty() || vm.savedPawchivePosts.value.isEmpty()) {
                kotlinx.coroutines.delay(25L)
            }
        }

        // Onlyhaven stores must only have Onlyhaven items
        assertEquals(listOf("oh_1"), vm.savedOnlyhavenCreators.value.map { it.id })
        assertEquals(listOf("m_oh_1"), vm.savedOnlyhavenPosts.value.map { it.mediaItem.id })

        // Pawchive stores must have automatically received migrated Pawchive items
        assertEquals(listOf("paw_1"), vm.savedPawchiveCreators.value.map { it.id })
        assertEquals(listOf("m_paw_2"), vm.savedPawchivePosts.value.map { it.mediaItem.id })

        // Persisted prefs on disk must also be cleanly separated
        val migratedOhCreators = app.getSharedPreferences("onlyhaven_saved_creators_prefs", Context.MODE_PRIVATE)
            .getString("saved_creators_json", "")!!
        val migratedPawCreators = app.getSharedPreferences("pawchive_saved_creators_prefs", Context.MODE_PRIVATE)
            .getString("saved_creators_json", "")!!
        assertFalse(migratedOhCreators.contains("paw_1"))
        assertTrue(migratedPawCreators.contains("paw_1"))
    }

    @Test
    fun togglingSavedCreatorsAndPostsKeepsStoresCompletelyIndependent() = runBlocking {
        val vm = MainViewModel(app)
        kotlinx.coroutines.delay(150L)

        val ohCreator = OnlyhavenCreator(
            id = "c1",
            name = "oh_user",
            displayName = "OH User",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/c1",
            avatarUrl = "https://img.cum.st/a.webp",
            headerUrl = ""
        )
        val pawCreator = OnlyhavenCreator(
            id = "c2",
            name = "paw_user",
            displayName = "Paw User",
            service = "subscribestar",
            profileUrl = "https://pawchive.pw/creators/subscribestar/c2",
            avatarUrl = "https://pawchive.pw/icons/subscribestar/c2.webp",
            headerUrl = ""
        )

        val ohMedia = OnlyhavenMediaItem(
            id = "shared_id_1",
            sha256 = "sha_oh",
            kind = "image",
            mimeType = "image/jpeg",
            originalFilename = "oh.jpg",
            width = 800,
            height = 800,
            durationMs = null,
            thumbnailUrl = "https://img.cum.st/1.webp",
            originalUrl = "https://e1.cum.st/1.jpg",
            postCaption = "OH caption",
            postId = "post_99"
        )
        val pawMedia = OnlyhavenMediaItem(
            id = "shared_id_1",
            sha256 = "pawchive_sha",
            kind = "image",
            mimeType = "image/png",
            originalFilename = "paw.png",
            width = 900,
            height = 900,
            durationMs = null,
            thumbnailUrl = "https://pawchive.pw/thumb/1.webp",
            originalUrl = "https://pawchive.pw/data/1.png",
            postCaption = "Paw caption",
            postId = "post_99"
        )

        vm.toggleSavePawchiveCreator(pawCreator)
        assertTrue(vm.isCreatorSaved(pawCreator))
        assertFalse(vm.isCreatorSaved(ohCreator))
        assertTrue(vm.savedOnlyhavenCreators.value.isEmpty())
        assertEquals(1, vm.savedPawchiveCreators.value.size)

        vm.toggleSaveOnlyhavenCreator(ohCreator)
        assertEquals(1, vm.savedOnlyhavenCreators.value.size)
        assertEquals(1, vm.savedPawchiveCreators.value.size)

        vm.toggleSavePawchivePost(pawMedia, pawCreator)
        assertTrue(vm.isPawchivePostSaved(pawMedia, pawCreator.service))
        assertFalse(vm.isPostSaved(ohMedia, ohCreator.service))
        assertTrue(vm.savedOnlyhavenPosts.value.isEmpty())
        assertEquals(1, vm.savedPawchivePosts.value.size)

        vm.toggleSaveOnlyhavenPost(ohMedia, ohCreator)
        assertTrue(vm.isPostSaved(ohMedia, ohCreator.service))
        assertEquals(1, vm.savedOnlyhavenPosts.value.size)
        assertEquals(1, vm.savedPawchivePosts.value.size)

        // Unsaving Pawchive post leaves Onlyhaven post untouched
        vm.toggleSavePawchivePost(pawMedia, pawCreator)
        assertFalse(vm.isPawchivePostSaved(pawMedia, pawCreator.service))
        assertTrue(vm.savedPawchivePosts.value.isEmpty())
        assertEquals(1, vm.savedOnlyhavenPosts.value.size)
        assertTrue(vm.isPostSaved(ohMedia, ohCreator.service))
    }

    @Test
    fun backupCodecAndSmartMergePartitionAndPreservePawchiveStores() {
        val ohCreator = OnlyhavenCreator(
            id = "oh_c",
            name = "oh",
            displayName = "OH",
            service = "onlyfans",
            profileUrl = "https://cum.st/creators/onlyfans/oh_c",
            avatarUrl = "",
            headerUrl = ""
        )
        val pawCreator = OnlyhavenCreator(
            id = "paw_c",
            name = "paw",
            displayName = "Paw",
            service = "fanbox",
            profileUrl = "https://pawchive.pw/creators/fanbox/paw_c",
            avatarUrl = "",
            headerUrl = ""
        )
        val ohPost = OnlyhavenSavedPost(
            id = "onlyfans_p1",
            mediaItem = OnlyhavenMediaItem(
                id = "oh_m1",
                sha256 = "sha1",
                kind = "image",
                mimeType = "image/jpeg",
                originalFilename = "a.jpg",
                width = 100,
                height = 100,
                durationMs = null,
                thumbnailUrl = "https://img.cum.st/a.webp",
                originalUrl = "https://e1.cum.st/a.jpg",
                postId = "p1"
            ),
            creatorId = "oh_c",
            creatorName = "oh",
            creatorDisplayName = "OH",
            creatorService = "onlyfans",
            creatorAvatarUrl = "",
            savedAt = 100L
        )
        val pawPost = OnlyhavenSavedPost(
            id = "fanbox_p2",
            mediaItem = OnlyhavenMediaItem(
                id = "paw_m2",
                sha256 = "pawchive_sha2",
                kind = "image",
                mimeType = "image/png",
                originalFilename = "b.png",
                width = 200,
                height = 200,
                durationMs = null,
                thumbnailUrl = "https://pawchive.pw/b.webp",
                originalUrl = "https://pawchive.pw/b.png",
                postId = "p2"
            ),
            creatorId = "paw_c",
            creatorName = "paw",
            creatorDisplayName = "Paw",
            creatorService = "fanbox",
            creatorAvatarUrl = "",
            savedAt = 200L
        )

        val encoded = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            historyScenes = emptyList(),
            savedOnlyhavenCreators = listOf(ohCreator),
            savedOnlyhavenPosts = listOf(ohPost),
            savedPawchiveCreators = listOf(pawCreator),
            savedPawchivePosts = listOf(pawPost),
            compress = true
        )
        val decoded = CloudBackupCodec.decode(encoded.payload).getOrThrow()
        assertEquals(listOf("oh_c"), decoded.savedOnlyhavenCreators.map { it.id })
        assertEquals(listOf("oh_m1"), decoded.savedOnlyhavenPosts.map { it.mediaItem.id })
        assertEquals(listOf("paw_c"), decoded.savedPawchiveCreators.map { it.id })
        assertEquals(listOf("paw_m2"), decoded.savedPawchivePosts.map { it.mediaItem.id })

        // Legacy cloud snapshot that stored Pawchive items inside Onlyhaven lists gets cleanly partitioned on merge
        val legacyRemote = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            savedOnlyhavenCreators = listOf(ohCreator, pawCreator),
            savedOnlyhavenPosts = listOf(ohPost, pawPost)
        )
        val localEmpty = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList()
        )
        val merged = CloudSyncSafetyEngine.smartMergeBackup(
            local = localEmpty,
            remote = legacyRemote,
            preferCloudSettingsWhenLocalUnchanged = true,
            maxHistoryCount = 500,
            stripUntouchedSampleDataWhenRemoteHasRealData = false
        ).mergedData

        assertEquals(listOf("oh_c"), merged.savedOnlyhavenCreators.map { it.id })
        assertEquals(listOf("oh_m1"), merged.savedOnlyhavenPosts.map { it.mediaItem.id })
        assertEquals(listOf("paw_c"), merged.savedPawchiveCreators.map { it.id })
        assertEquals(listOf("paw_m2"), merged.savedPawchivePosts.map { it.mediaItem.id })
    }
}
