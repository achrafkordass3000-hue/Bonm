package com.example.data.util

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.AppDatabase
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.LinkEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.StudioEntity
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.network.StashSceneLink
import com.example.network.SupabaseCloudVaultMeta
import com.example.network.SupabaseRemoteSnapshot
import com.example.ui.MainViewModel
import com.example.util.CloudBackupCodec
import com.example.util.DecodedBackupData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudSyncSafetyTest {

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        VaultSnapshotStore.clearAll(app)
        val db = AppDatabase.getInstance(app)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun computeRealUserItemsCount_ignoresUntouchedSamplesAndCountsRealUserEdits() {
        val seedCount = CloudSyncSafetyEngine.computeRealUserItemsCount(
            links = SampleTestDataset.sampleScenes,
            actors = SampleTestDataset.sampleActors,
            studios = SampleTestDataset.sampleStudios,
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            historyScenes = emptyList()
        )
        assertEquals(0, seedCount)

        // Modifying a sample actor's Adjust Photo framing or adding a user scene increments the count
        val editedSampleActor = SampleTestDataset.sampleActors.first().copy(
            imageUrl = "https://example.com/custom-portrait.jpg",
            imageZoom = 1.6f
        )
        val customLink = LinkEntity(
            id = "user-scene-1",
            title = "My Saved Scene",
            createdAt = 1000L
        )
        val countWithEdits = CloudSyncSafetyEngine.computeRealUserItemsCount(
            links = SampleTestDataset.sampleScenes + customLink,
            actors = listOf(editedSampleActor) + SampleTestDataset.sampleActors.drop(1),
            studios = SampleTestDataset.sampleStudios,
            bookmarkedIds = setOf("user-scene-1"),
            savedCatalogScenes = listOf(StashScene(id = "cat-1", title = "Catalog Scene")),
            historyScenes = listOf(StashScene(id = "hist-1", title = "Watched Scene"))
        )
        assertEquals(5, countWithEdits)
    }

    @Test
    fun evaluateUploadSafety_blocksFreshInstallAndSilentWipeScenarios() {
        val populatedRemote = SupabaseCloudVaultMeta(
            payloadHash = "remote-hash-abc",
            compressedBytes = 4200,
            rawBytes = 12000,
            itemsCount = 48,
            updatedAtEpochMs = 1_750_000_000_000L,
            storageBackend = "table"
        )

        // 1. Network fetch failure must NEVER allow overwriting cloud
        val networkFailedDecision = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 10,
            localRealUserItemsCount = 10,
            localPayloadHash = "local-hash-1",
            lastSyncedCloudHash = "remote-hash-abc",
            lastKnownCloudItemsCount = 48,
            remoteMeta = null,
            remoteFetchSucceeded = false
        )
        assertTrue(networkFailedDecision is CloudUploadSafetyDecision.BlockSilentWipeRisk)

        // 2. Fresh install Auto Sync before cloud restore completes -> blocked
        val unhydratedAutoDecision = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = false,
            localTotalItemsCount = 6,
            localRealUserItemsCount = 0,
            localPayloadHash = "fresh-sample-hash",
            lastSyncedCloudHash = "",
            lastKnownCloudItemsCount = 0,
            remoteMeta = populatedRemote,
            remoteFetchSucceeded = true
        )
        assertTrue(unhydratedAutoDecision is CloudUploadSafetyDecision.BlockSilentWipeRisk)

        // 3. Fresh install manual Upload tap -> requires explicit conflict confirmation
        val unhydratedManualDecision = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = false,
            allowDestructiveOverwrite = false,
            isHydratedForUser = false,
            localTotalItemsCount = 6,
            localRealUserItemsCount = 0,
            localPayloadHash = "fresh-sample-hash",
            lastSyncedCloudHash = "",
            lastKnownCloudItemsCount = 0,
            remoteMeta = populatedRemote,
            remoteFetchSucceeded = true
        )
        assertTrue(unhydratedManualDecision is CloudUploadSafetyDecision.RequireUserConfirmation)
        assertTrue((unhydratedManualDecision as CloudUploadSafetyDecision.RequireUserConfirmation).conflict.isInitialRestorePending)

        // 4. Hydrated device with empty custom items vs populated cloud -> Auto Sync blocked
        val emptyLocalAutoDecision = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 3,
            localRealUserItemsCount = 0,
            localPayloadHash = "sample-only-hash",
            lastSyncedCloudHash = "sample-only-hash",
            lastKnownCloudItemsCount = 48,
            remoteMeta = populatedRemote,
            remoteFetchSucceeded = true
        )
        assertTrue(emptyLocalAutoDecision is CloudUploadSafetyDecision.BlockSilentWipeRisk)

        // 5. External cloud hash update detected during Auto Sync -> pull & smart merge first
        val unseenRemoteAutoDecision = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 50,
            localRealUserItemsCount = 50,
            localPayloadHash = "local-modified-hash",
            lastSyncedCloudHash = "older-known-hash",
            lastKnownCloudItemsCount = 45,
            remoteMeta = populatedRemote,
            remoteFetchSucceeded = true
        )
        assertTrue(unseenRemoteAutoDecision is CloudUploadSafetyDecision.PullMergeBeforeUpload)

        // 6. Sharp item drop (> 40% fewer items) during Auto Sync -> blocked
        val sharpDropAutoDecision = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 12,
            localRealUserItemsCount = 12,
            localPayloadHash = "shrunk-hash",
            lastSyncedCloudHash = "remote-hash-abc",
            lastKnownCloudItemsCount = 48,
            remoteMeta = populatedRemote,
            remoteFetchSucceeded = true
        )
        assertTrue(sharpDropAutoDecision is CloudUploadSafetyDecision.BlockSilentWipeRisk)

        // 7. Genuinely empty cloud account -> allowed
        val emptyCloudDecision = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 12,
            localRealUserItemsCount = 12,
            localPayloadHash = "local-hash-1",
            lastSyncedCloudHash = "",
            lastKnownCloudItemsCount = 0,
            remoteMeta = null,
            remoteFetchSucceeded = true
        )
        assertEquals(CloudUploadSafetyDecision.AllowUpload, emptyCloudDecision)

        // 8. Explicit user override -> allowed
        val overrideDecision = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = false,
            allowDestructiveOverwrite = true,
            isHydratedForUser = false,
            localTotalItemsCount = 0,
            localRealUserItemsCount = 0,
            localPayloadHash = "empty-hash",
            lastSyncedCloudHash = "",
            lastKnownCloudItemsCount = 48,
            remoteMeta = populatedRemote,
            remoteFetchSucceeded = true
        )
        assertEquals(CloudUploadSafetyDecision.AllowUpload, overrideDecision)
    }

    @Test
    fun smartMergeBackup_unionsAllCollectionsAndPreservesRichFramingAndKeys() {
        val localActor = ActorEntity(
            id = "actor-1",
            stashDbId = "stash-actor-1",
            name = "Alice",
            imageUrl = "https://cdn.example/alice_local.jpg",
            imagePositionX = 28f,
            imagePositionY = 14f,
            imageZoom = 1.8f,
            instagramUrl = "https://instagram.com/alice"
        )
        val remoteMatchingActor = ActorEntity(
            id = "actor-1-remote",
            stashDbId = "stash-actor-1",
            name = "Alice",
            imageUrl = "",
            imagePositionX = 50f,
            imagePositionY = 0f,
            imageZoom = 1.0f,
            twitterUrl = "https://x.com/alice"
        )
        val remoteOnlyActor = ActorEntity(
            id = "actor-2",
            name = "Bella",
            imageUrl = "https://cdn.example/bella.jpg"
        )

        val localStudio = StudioEntity(id = "studio-1", name = "Vixen", logoUrl = "https://cdn.example/vixen.png")
        val remoteStudioOnly = StudioEntity(id = "studio-2", name = "Tushy")

        val localLink = LinkEntity(
            id = "link-1",
            title = "Local Scene",
            actorIds = listOf("actor-1"),
            studioIds = listOf("studio-1"),
            createdAt = 1000L
        )
        val remoteOnlyLink = LinkEntity(
            id = "link-2",
            title = "Cloud Scene",
            actorIds = listOf("actor-1-remote", "actor-2"),
            studioIds = listOf("studio-2"),
            createdAt = 2000L
        )

        val local = DecodedBackupData(
            links = listOf(localLink),
            actors = listOf(localActor),
            studios = listOf(localStudio),
            bookmarkedIds = setOf("link-1"),
            savedCatalogScenes = listOf(
                StashScene(
                    id = "cat-1",
                    title = "Saved Scene 1",
                    femalePerformers = listOf(StashPerformer(id = "p1", name = "Alice")),
                    sceneUrls = listOf(StashSceneLink(url = "https://cdn.example/v1.mp4", type = "Video"))
                )
            ),
            historyScenes = listOf(StashScene(id = "hist-local", title = "Local Watched")),
            settings = SettingsEntity(
                isPasscodeEnabled = true,
                passcodeHash = "local-secret-hash",
                realDebridApiKey = "RD_LOCAL_KEY",
                geminiApiKey = "",
                blockedStudioNames = listOf("BlockedA")
            )
        )

        val remote = DecodedBackupData(
            links = listOf(remoteOnlyLink),
            actors = listOf(remoteMatchingActor, remoteOnlyActor),
            studios = listOf(remoteStudioOnly),
            bookmarkedIds = setOf("link-2"),
            savedCatalogScenes = listOf(
                StashScene(id = "cat-2", title = "Cloud Saved Scene 2")
            ),
            historyScenes = listOf(StashScene(id = "hist-cloud", title = "Cloud Watched")),
            settings = SettingsEntity(
                isPasscodeEnabled = false,
                passcodeHash = "",
                realDebridApiKey = "",
                geminiApiKey = "GEMINI_CLOUD_KEY",
                blockedStudioNames = listOf("BlockedB")
            )
        )

        val result = CloudSyncSafetyEngine.smartMergeBackup(
            local = local,
            remote = remote,
            preferCloudSettingsWhenLocalUnchanged = false,
            maxHistoryCount = 500
        )

        val merged = result.mergedData
        assertEquals(2, merged.links.size)
        assertEquals(2, merged.actors.size)
        assertEquals(2, merged.studios.size)
        assertEquals(setOf("link-1", "link-2"), merged.bookmarkedIds)
        assertEquals(2, merged.savedCatalogScenes.size)
        assertEquals(2, merged.historyScenes.size)

        // Merged matching actor keeps custom Adjust Photo coordinates AND gains remote social link
        val mergedAlice = merged.actors.first { it.id == "actor-1" }
        assertEquals("https://cdn.example/alice_local.jpg", mergedAlice.imageUrl)
        assertEquals(28f, mergedAlice.imagePositionX, 0.01f)
        assertEquals(14f, mergedAlice.imagePositionY, 0.01f)
        assertEquals(1.8f, mergedAlice.imageZoom, 0.01f)
        assertEquals("https://instagram.com/alice", mergedAlice.instagramUrl)
        assertEquals("https://x.com/alice", mergedAlice.twitterUrl)

        // Link imported from cloud remaps remote actor ID to matched local actor ID ("actor-1")
        val importedLink = merged.links.first { it.id == "link-2" }
        assertTrue(importedLink.actorIds.contains("actor-1"))
        assertTrue(importedLink.actorIds.contains("actor-2"))

        // Settings keep device passcode and union API keys + blocked studios
        val mergedSett = merged.settings!!
        assertTrue(mergedSett.isPasscodeEnabled)
        assertEquals("local-secret-hash", mergedSett.passcodeHash)
        assertEquals("RD_LOCAL_KEY", mergedSett.realDebridApiKey)
        assertEquals("GEMINI_CLOUD_KEY", mergedSett.geminiApiKey)
        assertEquals(setOf("BlockedA", "BlockedB"), mergedSett.blockedStudioNames.toSet())
    }

    @Test
    fun vaultSnapshotStore_retainsRollingSnapshotsDeduplicatesAndRestores() {
        val samplePayload = CloudBackupCodec.encode(
            links = listOf(LinkEntity(id = "l1", title = "Scene 1")),
            actors = listOf(ActorEntity(id = "a1", name = "Actor 1")),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            compress = true
        )

        // Save 10 distinct timestamps/hashes -> capped at 8 most recent entries
        for (i in 1..10) {
            VaultSnapshotStore.saveSnapshot(
                context = app,
                userId = "user-1",
                reason = VaultSnapshotReason.BEFORE_UPLOAD,
                source = "LOCAL",
                payload = samplePayload.payload,
                payloadHash = "hash-$i",
                compressedBytes = samplePayload.compressedBytes,
                itemsCount = 2 + i,
                linksCount = 1,
                actorsCount = 1,
                studiosCount = 0,
                savedScenesCount = 0,
                historyCount = 0,
                createdAtMs = 1_700_000_000_000L + i * 1000L
            )
        }

        // Merge an extra cloud snapshot
        val withRemote = VaultSnapshotStore.mergeRemoteSnapshots(
            context = app,
            userId = "user-1",
            remoteSnapshots = listOf(
                SupabaseRemoteSnapshot(
                    id = "cloud-snap-99",
                    createdAtMs = 1_800_000_000_000L,
                    payloadHash = "remote-hash-99",
                    compressedBytes = samplePayload.compressedBytes,
                    itemsCount = 12,
                    linksCount = 5,
                    actorsCount = 4,
                    studiosCount = 3,
                    payload = samplePayload.payload
                )
            )
        )

        assertEquals(8, withRemote.size)
        assertEquals("cloud-snap-99", withRemote.first().id)
        assertEquals("CLOUD", withRemote.first().source)

        val fetched = VaultSnapshotStore.getById(app, "cloud-snap-99")
        assertNotNull(fetched)
        assertEquals(12, fetched?.itemsCount)

        val afterDelete = VaultSnapshotStore.deleteById(app, "cloud-snap-99", "user-1")
        assertEquals(7, afterDelete.size)
        assertNull(VaultSnapshotStore.getById(app, "cloud-snap-99"))
    }

    @Test
    fun mainViewModel_locksAutoSyncOnUnhydratedSessionUntilCloudVerificationCompletes() {
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit()
            .putString("sb_access_token", "token-123")
            .putString("sb_refresh_token", "refresh-123")
            .putString("sb_user_id", "user-abc")
            .putString("sb_email", "user@example.com")
            .putBoolean("sb_auto_sync", true)
            .remove("sb_hydrated_user_id")
            .commit()

        val vm = MainViewModel(app)
        val initialSyncState = vm.supabaseSyncState.value
        assertTrue(initialSyncState.isAuthenticated)
        assertFalse(initialSyncState.isCloudHydrated)
        assertTrue(initialSyncState.isSyncBlockedByProtection)
    }

    @Test
    fun backupCodecV3_preservesActorStudioTimestampsOnlyhavenAndUiPreferences() {
        val olderActor = ActorEntity(id = "a-old", name = "Zoe", createdAt = 1_600_000_000_000L)
        val newerActor = ActorEntity(id = "a-new", name = "Amy", createdAt = 1_750_000_000_000L)
        val olderStudio = StudioEntity(id = "s-old", name = "Vixen", createdAt = 1_610_000_000_000L)
        val newerStudio = StudioEntity(id = "s-new", name = "Blacked", createdAt = 1_760_000_000_000L)

        val creator = com.example.network.OnlyhavenCreator(
            id = "creator-1",
            name = "elena",
            displayName = "Elena",
            service = "onlyfans",
            profileUrl = "https://coomer.st/onlyfans/user/creator-1",
            avatarUrl = "https://img.coomer.st/icons/onlyfans/creator-1",
            headerUrl = "https://img.coomer.st/banners/onlyfans/creator-1",
            postCount = 42,
            videoCount = 12,
            imageCount = 30,
            savedAt = 1_720_000_000_000L
        )
        val savedPost = com.example.network.OnlyhavenSavedPost(
            id = "onlyfans_post-99",
            mediaItem = com.example.network.OnlyhavenMediaItem(
                id = "media-99",
                sha256 = "abc123",
                kind = "video",
                mimeType = "video/mp4",
                originalFilename = "clip.mp4",
                width = 1920,
                height = 1080,
                durationMs = 45_000L,
                thumbnailUrl = "https://img.coomer.st/thumbnail/data/ab/cd/abc123.jpg",
                originalUrl = "https://n1.coomer.st/data/ab/cd/abc123.mp4",
                postCaption = "Beach Clip",
                postId = "post-99"
            ),
            creatorId = "creator-1",
            creatorName = "elena",
            creatorDisplayName = "Elena",
            creatorService = "onlyfans",
            creatorAvatarUrl = "https://img.coomer.st/icons/onlyfans/creator-1",
            savedAt = 1_725_000_000_000L
        )
        val uiPrefs = com.example.util.VaultUiPreferences(
            javHideCompilations = true,
            javHideVr = true,
            actorManagementSort = "OLDEST",
            actorManagementJavOnly = true,
            studioManagementSort = "NEWEST",
            actorSceneSortMode = "RELEASE_DATE_ASC",
            studioSceneSortMode = "TRENDING",
            perEntitySceneSortModes = mapOf("stash_a-old_zoe" to "RELEASE_DATE_ASC"),
            vaultSortMode = "CARD_OLDEST",
            bookmarksSortMode = "TITLE_AZ",
            savedCreatorsSortOption = "NAME_AZ"
        )

        val encoded = CloudBackupCodec.encode(
            links = emptyList(),
            actors = listOf(olderActor, newerActor),
            studios = listOf(olderStudio, newerStudio),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = SettingsEntity(hideUpcomingJavScenes = true),
            compress = true,
            historyScenes = emptyList(),
            savedOnlyhavenCreators = listOf(creator),
            savedOnlyhavenPosts = listOf(savedPost),
            uiPrefs = uiPrefs
        )

        val decoded = CloudBackupCodec.decode(encoded.payload).getOrThrow()

        // Verify New/Old ordering via createdAt is preserved accurately
        val restoredOlderActor = decoded.actors.first { it.id == "a-old" }
        val restoredNewerActor = decoded.actors.first { it.id == "a-new" }
        assertEquals(1_600_000_000_000L, restoredOlderActor.createdAt)
        assertEquals(1_750_000_000_000L, restoredNewerActor.createdAt)
        assertTrue(restoredNewerActor.createdAt > restoredOlderActor.createdAt)

        val restoredOlderStudio = decoded.studios.first { it.id == "s-old" }
        val restoredNewerStudio = decoded.studios.first { it.id == "s-new" }
        assertEquals(1_610_000_000_000L, restoredOlderStudio.createdAt)
        assertEquals(1_760_000_000_000L, restoredNewerStudio.createdAt)
        assertTrue(restoredNewerStudio.createdAt > restoredOlderStudio.createdAt)

        // Verify Onlyhaven creators & posts round-trip cleanly with URL tokens expanded
        assertEquals(1, decoded.savedOnlyhavenCreators.size)
        assertEquals("https://coomer.st/onlyfans/user/creator-1", decoded.savedOnlyhavenCreators.first().profileUrl)
        assertEquals(1, decoded.savedOnlyhavenPosts.size)
        assertEquals("https://n1.coomer.st/data/ab/cd/abc123.mp4", decoded.savedOnlyhavenPosts.first().mediaItem.originalUrl)

        // Verify UI & Sort preferences round-trip cleanly
        assertNotNull(decoded.uiPrefs)
        assertEquals(uiPrefs, decoded.uiPrefs)
        assertEquals(true, decoded.settings?.hideUpcomingJavScenes)
    }

    @Test
    fun mainViewModel_persistsManagementAndSceneSortModesAndAppliesBackup() = runBlocking {
        val vm1 = MainViewModel(app)
        vm1.setActorManagementSort(com.example.ui.screens.ManagementSortOption.OLDEST)
        vm1.setActorManagementJavOnly(true)
        vm1.setStudioManagementSort(com.example.ui.screens.ManagementSortOption.NEWEST)
        vm1.setActorSceneSortMode("stash_actor1_jane", com.example.network.StashSceneSortMode.RELEASE_DATE_ASC)
        vm1.setStudioSceneSortMode("stash_studio1_vixen", com.example.network.StashSceneSortMode.RELEASE_DATE_ASC)
        kotlinx.coroutines.delay(150L)

        // Recreate ViewModel to verify SharedPreferences persistence
        val vm2 = MainViewModel(app)
        assertEquals(com.example.ui.screens.ManagementSortOption.OLDEST, vm2.actorManagementSort.value)
        assertEquals(true, vm2.actorManagementJavOnly.value)
        assertEquals(com.example.ui.screens.ManagementSortOption.NEWEST, vm2.studioManagementSort.value)
        assertEquals(
            com.example.network.StashSceneSortMode.RELEASE_DATE_ASC,
            vm2.getActorPreferredSortMode("stash_actor1_jane")
        )
        assertEquals(
            com.example.network.StashSceneSortMode.RELEASE_DATE_ASC,
            vm2.getStudioPreferredSortMode("stash_studio1_vixen")
        )

        // Verify export & re-import restores UI sort state even on fresh prefs
        val exported = vm2.exportDataJson()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val vm3 = MainViewModel(app)
        assertEquals(com.example.ui.screens.ManagementSortOption.NAME_AZ, vm3.actorManagementSort.value)
        assertEquals(false, vm3.actorManagementJavOnly.value)
        val importRes = vm3.importJsonData(exported, triggerAutoSync = false)
        assertTrue(importRes.isSuccess)
        assertEquals(com.example.ui.screens.ManagementSortOption.OLDEST, vm3.actorManagementSort.value)
        assertEquals(true, vm3.actorManagementJavOnly.value)
        assertEquals(com.example.ui.screens.ManagementSortOption.NEWEST, vm3.studioManagementSort.value)
        assertEquals(
            com.example.network.StashSceneSortMode.RELEASE_DATE_ASC,
            vm3.getActorPreferredSortMode("stash_actor1_jane")
        )
        assertEquals(
            com.example.network.StashSceneSortMode.RELEASE_DATE_ASC,
            vm3.getStudioPreferredSortMode("stash_studio1_vixen")
        )
    }

    @Test
    fun customPornhubCatalogue_backupRoundTripMergePersistenceAndDeletionWork() = runBlocking {
        val localCat = com.example.network.CustomPornhubCatalogue(
            id = "PORNHUB_MODEL:https://www.pornhub.com/pornstar/mia-malkova",
            modelName = "Mia Malkova",
            profileUrl = "https://www.pornhub.com/pornstar/mia-malkova",
            avatarUrl = "https://di.phncdn.com/pics/users/123.jpg",
            badgeType = "Pornstar",
            addedAt = 1_700_000_000_000L
        )
        val remoteSameLater = localCat.copy(addedAt = 1_720_000_000_000L)
        val remoteOther = com.example.network.CustomPornhubCatalogue(
            id = "PORNHUB_MODEL:https://www.pornhub.com/model/eva-elfie",
            modelName = "Eva Elfie",
            profileUrl = "https://www.pornhub.com/model/eva-elfie",
            avatarUrl = "https://di.phncdn.com/pics/users/456.jpg",
            badgeType = "Model",
            addedAt = 1_710_000_000_000L
        )

        val localBackup = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            uiPrefs = com.example.util.VaultUiPreferences(
                customPornhubCatalogues = listOf(localCat)
            )
        )
        val remoteBackup = DecodedBackupData(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            uiPrefs = com.example.util.VaultUiPreferences(
                customPornhubCatalogues = listOf(remoteSameLater, remoteOther)
            )
        )

        // 1. Encode/decode round-trip
        val encoded = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            uiPrefs = remoteBackup.uiPrefs
        )
        val decoded = CloudBackupCodec.decode(encoded.payload).getOrThrow()
        assertEquals(2, decoded.uiPrefs?.customPornhubCatalogues?.size)
        assertEquals("https://www.pornhub.com/model/eva-elfie", decoded.uiPrefs?.customPornhubCatalogues?.get(1)?.profileUrl)

        // 2. Smart merge unions cleanly without duplicates and keeps earliest addedAt
        val merged = CloudSyncSafetyEngine.smartMergeBackup(
            local = localBackup,
            remote = remoteBackup,
            preferCloudSettingsWhenLocalUnchanged = false,
            maxHistoryCount = 500
        )
        val mergedCatalogues = merged.mergedData.uiPrefs?.customPornhubCatalogues.orEmpty()
        assertEquals(2, mergedCatalogues.size)
        assertEquals(1_700_000_000_000L, mergedCatalogues.first { it.modelName == "Mia Malkova" }.addedAt)
        assertTrue(mergedCatalogues.any { it.modelName == "Eva Elfie" })

        // 3. ViewModel add, persist, export/import, and delete
        val vm1 = MainViewModel(app)
        val added = vm1.addCustomPornhubCatalogue(
            com.example.network.PornhubPerformerSearchResult(
                name = "Eva Elfie",
                profileUrl = "https://www.pornhub.com/model/eva-elfie",
                avatarUrl = "https://di.phncdn.com/pics/users/456.jpg",
                badgeType = "Model"
            )
        )
        kotlinx.coroutines.withTimeout(3_000L) {
            while (!vm1.settings.value.catalogOrder.contains(added.id)) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                kotlinx.coroutines.delay(50L)
            }
        }
        assertTrue(vm1.customPornhubCatalogues.value.any { it.id == added.id })
        assertTrue(vm1.settings.value.catalogOrder.contains(added.id))

        val vm2 = MainViewModel(app)
        assertTrue(vm2.customPornhubCatalogues.value.any { it.modelName == "Eva Elfie" })

        val exported = vm2.exportDataJson()
        vm2.deleteCustomPornhubCatalogue(added.id)
        kotlinx.coroutines.withTimeout(3_000L) {
            while (vm2.settings.value.catalogOrder.contains(added.id)) {
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
                kotlinx.coroutines.delay(50L)
            }
        }
        assertFalse(vm2.customPornhubCatalogues.value.any { it.id == added.id })
        assertFalse(vm2.settings.value.catalogOrder.contains(added.id))

        // Restore from backup brings custom Pornhub catalogue back
        val restored = vm2.importJsonData(exported, triggerAutoSync = false)
        assertTrue(restored.isSuccess)
        assertTrue(vm2.customPornhubCatalogues.value.any { it.id == added.id })
    }

    @Test
    fun pornhubTrailerSeedingAndSceneDetectionWork() {
        val phScene = StashScene(
            id = "ph_viewkey123",
            title = "Sample Model Clip",
            studioId = "pornhub",
            studioName = "PornHub",
            studioLogo = com.example.network.PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL,
            studioUrl = "https://www.pornhub.com/view_video.php?viewkey=viewkey123",
            sceneUrls = listOf(
                StashSceneLink(url = "https://www.pornhub.com/view_video.php?viewkey=viewkey123", type = "PornHub")
            )
        )
        assertTrue(com.example.network.StudioTrailerExtractor.isPornhubScene(phScene))

        com.example.network.StudioTrailerExtractor.seedTrailerCacheIfPresent(
            sceneId = phScene.id,
            previewUrl = "https://di.phncdn.com/videos/preview.mp4",
            pageUrl = phScene.studioUrl
        )
        val cached = com.example.network.StudioTrailerExtractor.getCachedTrailer("scene_${phScene.id}")
        assertNotNull(cached)
        assertEquals("https://di.phncdn.com/videos/preview.mp4", cached?.url)
        assertEquals(phScene.studioUrl, cached?.headers?.get("Referer"))
    }

    @Test
    fun sexMexPerformerResolutionAndNavigationWork() {
        val sampleHtml = """
            <html><body>
              <a href="/tour/models/hilaryrhodesshow.html">Hilary Rhodes Show</a>
              <a href="/tour/models/hilaryrhodes.html">Hilary Rhodes</a>
              <a href="/tour/updates/some-scene.html">Scene</a>
            </body></html>
        """.trimIndent()
        val matched = com.example.network.SexMexScraper.resolveBestModelUrlFromSearchHtml(
            html = sampleHtml,
            baseUrl = "https://sexmex.xxx/tour/search.php?query=Hilary+Rhodes",
            performerName = "Hilary Rhodes"
        )
        assertEquals("https://sexmex.xxx/tour/models/hilaryrhodes.html", matched)

        val vm = MainViewModel(app)
        vm.openSexMexPerformer(
            StashPerformer(
                id = "sexmex:hilaryrhodes",
                name = "HILARYRHODES",
                gender = "FEMALE",
                imageUrl = "https://example.com/hilary.jpg"
            )
        )
        val screen = vm.screenState.value
        assertTrue(screen is com.example.ui.ScreenState.SexMexPerformer)
        val sexMexScreen = screen as com.example.ui.ScreenState.SexMexPerformer
        assertEquals("Hilary Rhodes", sexMexScreen.performer.name)
        assertFalse(sexMexScreen.performer.isJavStash)
    }

    @Test
    fun pornhubModelSearchParsersAndRankingWork() {
        // 1. Autocomplete "models" array uses /model/ prefix (not /pornstar/) when slug-only
        val autocompleteJson = """
            {
              "queries": ["comatozze", "comatozze anal"],
              "models": [
                {"name": "Comatozze", "slug": "comatozze"}
              ],
              "pornstars": [
                {"name": "Mia Malkova", "url": "/pornstar/mia-malkova"}
              ]
            }
        """.trimIndent()
        val suggestions = com.example.network.PornhubScraper.parseSearchSuggestionsJson(autocompleteJson)
        val comatozzeSuggestion = suggestions.performers.firstOrNull { it.first == "Comatozze" }
        assertNotNull(comatozzeSuggestion)
        assertEquals("https://www.pornhub.com/model/comatozze", comatozzeSuggestion?.second)

        // 2. Directory HTML parser extracts /model/ entries via broad anchor fallback too
        val directoryHtml = """
            <html><body>
              <div class="sectionWrapper">
                <div class="wrap">
                  <a href="/model/comatozze" title="Comatozze">
                    <img data-src="https://di.phncdn.com/pics/users/comatozze.jpg" alt="Comatozze" />
                    <span>Comatozze</span>
                  </a>
                </div>
              </div>
            </body></html>
        """.trimIndent()
        val dirResults = com.example.network.PornhubScraper.parsePerformerDirectoryFromHtml(directoryHtml, "comatozze")
        assertEquals(1, dirResults.size)
        assertEquals("Comatozze", dirResults.first().name)
        assertEquals("Model", dirResults.first().badgeType)
        assertEquals("https://www.pornhub.com/model/comatozze", dirResults.first().profileUrl)

        // 3. Video search extraction picks up verified /model/comatozze uploader/performer from video cards
        val videoSearchHtml = """
            <html><body>
              <ul id="videoSearchResult">
                <li class="pcVideoListItem" data-video-vkey="ph66123abc">
                  <div class="phimage">
                    <a href="/view_video.php?viewkey=ph66123abc" title="Comatozze Evening Stream">
                      <img data-mediumthumb="https://di.phncdn.com/videos/thumb1.jpg" />
                    </a>
                  </div>
                  <span class="title"><a href="/view_video.php?viewkey=ph66123abc" title="Comatozze Evening Stream">Comatozze Evening Stream</a></span>
                  <div class="usernameWrap"><a href="/model/comatozze">Comatozze</a></div>
                </li>
              </ul>
            </body></html>
        """.trimIndent()
        val extractedFromVideos = com.example.network.PornhubScraper.extractPerformersFromVideoSearchHtml(
            html = videoSearchHtml,
            query = "comatozze"
        )
        assertEquals(1, extractedFromVideos.size)
        assertEquals("https://www.pornhub.com/model/comatozze", extractedFromVideos.first().profileUrl)
        assertEquals("Model", extractedFromVideos.first().badgeType)

        // 4. Ranking places exact Model match ahead of partial matches
        val ranked = com.example.network.PornhubScraper.rankPerformerSearchResults(
            results = listOf(
                com.example.network.PornhubPerformerSearchResult(
                    name = "Comatozze Fan",
                    profileUrl = "https://www.pornhub.com/channels/comatozze-fan",
                    badgeType = "Channel"
                ),
                com.example.network.PornhubPerformerSearchResult(
                    name = "Comatozze",
                    profileUrl = "https://www.pornhub.com/model/comatozze",
                    avatarUrl = "https://di.phncdn.com/pics/users/comatozze.jpg",
                    badgeType = "Model"
                )
            ),
            query = "comatozze"
        )
        assertEquals("Comatozze", ranked.first().name)
    }

    @Test
    fun computeRealUserItemsCount_excludesSampleScenesEvenInSavedCatalogScenes() {
        val leakedSampleCatalogScenes = SampleTestDataset.sampleScenes.map { link ->
            StashScene(id = link.id, title = link.title)
        }
        val count = CloudSyncSafetyEngine.computeRealUserItemsCount(
            links = SampleTestDataset.sampleScenes,
            actors = SampleTestDataset.sampleActors,
            studios = SampleTestDataset.sampleStudios,
            bookmarkedIds = emptySet(),
            savedCatalogScenes = leakedSampleCatalogScenes,
            historyScenes = emptyList()
        )
        assertEquals(0, count)
    }

    @Test
    fun evaluateUploadSafety_blocksTransientErrorsAuthExpiredAndEmptyAutoUpload() {
        val transient431 = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 15,
            localRealUserItemsCount = 15,
            localPayloadHash = "hash-local",
            lastSyncedCloudHash = "hash-old",
            lastKnownCloudItemsCount = 15,
            remoteMeta = null,
            remoteFetchSucceeded = false,
            probeResult = com.example.network.CloudVaultProbeResult.TransientError("Request Header Fields Too Large", 431)
        )
        assertTrue(transient431 is CloudUploadSafetyDecision.BlockSilentWipeRisk)

        val authExpired = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = false,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 15,
            localRealUserItemsCount = 15,
            localPayloadHash = "hash-local",
            lastSyncedCloudHash = "hash-old",
            lastKnownCloudItemsCount = 15,
            remoteMeta = null,
            remoteFetchSucceeded = false,
            probeResult = com.example.network.CloudVaultProbeResult.AuthExpired("Session expired")
        )
        assertTrue(authExpired is CloudUploadSafetyDecision.BlockSilentWipeRisk)

        // ConfirmedEmpty + AutoSync + 0 real local items -> MUST NEVER upload an empty vault
        val emptyFreshAuto = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 14,
            localRealUserItemsCount = 0,
            localPayloadHash = "sample-only-hash",
            lastSyncedCloudHash = "",
            lastKnownCloudItemsCount = 0,
            remoteMeta = null,
            remoteFetchSucceeded = true,
            probeResult = com.example.network.CloudVaultProbeResult.ConfirmedEmpty
        )
        assertTrue(emptyFreshAuto is CloudUploadSafetyDecision.BlockSilentWipeRisk)

        // ConfirmedEmpty + AutoSync + previously had 25 cloud items -> MUST block
        val vanishedCloudAuto = CloudSyncSafetyEngine.evaluateUploadSafety(
            isAutoSync = true,
            allowDestructiveOverwrite = false,
            isHydratedForUser = true,
            localTotalItemsCount = 5,
            localRealUserItemsCount = 5,
            localPayloadHash = "local-5-hash",
            lastSyncedCloudHash = "prev-hash",
            lastKnownCloudItemsCount = 25,
            remoteMeta = null,
            remoteFetchSucceeded = true,
            probeResult = com.example.network.CloudVaultProbeResult.ConfirmedEmpty
        )
        assertTrue(vanishedCloudAuto is CloudUploadSafetyDecision.BlockSilentWipeRisk)
    }

    @Test
    fun smartMergeBackup_stripsSamplesIsolatesSexMexAndMergesJsonSettings() {
        val local = DecodedBackupData(
            links = SampleTestDataset.sampleScenes,
            actors = SampleTestDataset.sampleActors + ActorEntity(
                id = "a-stash-1",
                stashDbId = "stash-1",
                name = "Sophia",
                imageUrl = "https://cdn.example/sophia_stash.jpg"
            ),
            studios = SampleTestDataset.sampleStudios,
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = SettingsEntity(
                catalogOrder = listOf("TRENDING", "LATEST"),
                disabledCatalogIds = listOf("JAV"),
                studioLogoConfigsJson = """{"vixen":{"bg":"#111111"}}""",
                cardDepthConfigJson = """{"vixen":0.4}"""
            )
        )
        val remote = DecodedBackupData(
            links = listOf(LinkEntity(id = "real-cloud-scene", title = "Real Cloud Scene", createdAt = 5000L)),
            actors = listOf(
                ActorEntity(
                    id = "a-sexmex-1",
                    stashDbId = "sexmex:sophia",
                    name = "Sophia",
                    imageUrl = "https://cdn.example/sophia_sexmex.jpg"
                )
            ),
            studios = listOf(StudioEntity(id = "real-studio-1", name = "Brazzers")),
            bookmarkedIds = setOf("real-cloud-scene"),
            savedCatalogScenes = emptyList(),
            settings = SettingsEntity(
                catalogOrder = listOf("SEXMEX", "TRENDING"),
                disabledCatalogIds = listOf("PORNHUB"),
                studioLogoConfigsJson = """{"brazzers":{"bg":"#222222"}}""",
                cardDepthConfigJson = """{"brazzers":0.8}"""
            )
        )

        val merged = CloudSyncSafetyEngine.smartMergeBackup(
            local = local,
            remote = remote,
            preferCloudSettingsWhenLocalUnchanged = true,
            maxHistoryCount = 500,
            stripUntouchedSampleDataWhenRemoteHasRealData = true
        ).mergedData

        // Untouched sample rows stripped
        assertEquals(listOf("real-cloud-scene"), merged.links.map { it.id })
        assertEquals(listOf("real-studio-1"), merged.studios.map { it.id })

        // SexMex actor & StashDB actor with same display name stay distinct
        assertEquals(2, merged.actors.size)
        assertTrue(merged.actors.any { it.stashDbId == "stash-1" })
        assertTrue(merged.actors.any { it.stashDbId == "sexmex:sophia" })

        // Settings JSON configs and catalogOrder merged cleanly without losing entries
        val sett = merged.settings!!
        assertTrue(sett.catalogOrder.containsAll(listOf("SEXMEX", "TRENDING", "LATEST")))
        assertTrue(sett.disabledCatalogIds.contains("PORNHUB"))
        assertTrue(sett.studioLogoConfigsJson.contains("vixen"))
        assertTrue(sett.studioLogoConfigsJson.contains("brazzers"))
        assertTrue(sett.cardDepthConfigJson.contains("vixen"))
        assertTrue(sett.cardDepthConfigJson.contains("brazzers"))
    }

    @Test
    fun backupCodec_totalItemsCountMatchesBetweenEncodeAndDecode() {
        val customCat = com.example.network.CustomPornhubCatalogue(
            id = "PORNHUB_MODEL:https://www.pornhub.com/model/test",
            modelName = "Test Model",
            profileUrl = "https://www.pornhub.com/model/test",
            avatarUrl = "",
            badgeType = "Model",
            addedAt = 1000L
        )
        val encoded = CloudBackupCodec.encode(
            links = listOf(LinkEntity(id = "l1", title = "Scene 1")),
            actors = listOf(ActorEntity(id = "a1", name = "Actor 1")),
            studios = listOf(StudioEntity(id = "s1", name = "Studio 1")),
            bookmarkedIds = setOf("l1", "l2"),
            savedCatalogScenes = listOf(StashScene(id = "cat-1", title = "Cat 1")),
            historyScenes = listOf(StashScene(id = "h1", title = "Hist 1")),
            uiPrefs = com.example.util.VaultUiPreferences(customPornhubCatalogues = listOf(customCat)),
            compress = true
        )
        val decoded = CloudBackupCodec.decode(encoded.payload).getOrThrow()
        assertEquals(encoded.totalItemsCount, decoded.totalItemCount)
        assertEquals(8, decoded.totalItemCount) // 1 link + 1 actor + 1 studio + 2 bookmarks + 1 saved + 1 history + 1 custom PH catalogue
    }

    @Test
    fun mainViewModel_locksAutoSyncWhenHydratedDbEpochMismatchesCurrentDbEpoch() {
        // Simulate Android Auto Backup restoring stale sb_hydrated_user_id + sb_sync_blocked=false over a fresh install DB epoch
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit()
            .putString("sb_access_token", "token-123")
            .putString("sb_refresh_token", "refresh-123")
            .putString("sb_user_id", "user-reinstalled")
            .putString("sb_email", "user@example.com")
            .putString("sb_hydrated_user_id", "user-reinstalled")
            .putString("sb_hydrated_db_epoch", "stale-previous-install-epoch")
            .putBoolean("sb_sync_blocked", false)
            .putBoolean("sb_auto_sync", true)
            .commit()

        val vm = MainViewModel(app)
        val initialSyncState = vm.supabaseSyncState.value
        assertTrue(initialSyncState.isAuthenticated)
        assertFalse(initialSyncState.isCloudHydrated)
        assertTrue(initialSyncState.isSyncBlockedByProtection)
    }
}



