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
import com.example.data.local.entity.StudioEntity
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.ui.EmbeddedSceneStreams
import com.example.ui.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SceneSavePolicyTest {

    private lateinit var app: Application
    private lateinit var db: AppDatabase

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        db = AppDatabase.getInstance(app)
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun buildSavedSceneKeys_doesNotCollideByRawTitleAcrossCatalogScenes() {
        val savedScene = StashScene(
            id = "stash-scene-1",
            title = "Shared Title",
            studioName = "Studio A"
        )
        val differentSceneSameTitle = StashScene(
            id = "stash-scene-2",
            title = "Shared Title",
            studioName = "Studio B"
        )

        val keys = SceneSavePolicy.buildSavedSceneKeys(
            links = emptyList(),
            savedCatalogScenes = listOf(savedScene)
        )

        assertTrue(SceneSavePolicy.isSceneKeySaved(keys, savedScene))
        assertFalse(SceneSavePolicy.isSceneKeySaved(keys, differentSceneSameTitle))
        assertFalse(SceneSavePolicy.isSceneSaved(differentSceneSameTitle, listOf(savedScene), emptyList()))
    }

    @Test
    fun findMatchingSavedLink_matchesManualLinkWithoutStashIdSafely() {
        val manualLink = LinkEntity(
            id = "manual-1",
            stashDbId = null,
            title = "Custom Manual Scene",
            assignedDate = 1_700_000_000_000L
        )
        val catalogSceneSameTitleDifferentDate = StashScene(
            id = "stash-999",
            title = "Custom Manual Scene",
            date = "2020-01-01"
        )
        val manualLookupTarget = StashScene(
            id = "manual-1",
            title = "Custom Manual Scene"
        )

        assertNull(SceneSavePolicy.findMatchingSavedLink(catalogSceneSameTitleDifferentDate, listOf(manualLink)))
        assertNotNull(SceneSavePolicy.findMatchingSavedLink(manualLookupTarget, listOf(manualLink)))
    }

    @Test
    fun evaluateActorCascade_deletesSingleActressSceneAndPreservesTwoSavedActressesScene() {
        val deletedActorKeys = setOf("a1", "stash-a1", "alice")
        val remainingActorB = ActorEntity(id = "a2", stashDbId = "stash-a2", name = "Bella")

        val singleActressScene = StashScene(
            id = "scene-single",
            title = "Solo Showcase",
            femalePerformers = listOf(StashPerformer(id = "stash-a1", name = "Alice"))
        )
        val singleActressLink = LinkEntity(
            id = "link-single",
            stashDbId = "scene-single",
            title = "Solo Showcase",
            actorIds = listOf("a1")
        )

        val singleDecision = SceneSavePolicy.evaluateActorCascadeForScene(
            deletedActorKeysLower = deletedActorKeys,
            link = singleActressLink,
            savedScene = singleActressScene,
            remainingSavedActors = listOf(remainingActorB)
        )
        assertTrue(singleDecision.shouldDeleteScene)

        val duoActressesScene = StashScene(
            id = "scene-duo",
            title = "Duo Showcase",
            femalePerformers = listOf(
                StashPerformer(id = "stash-a1", name = "Alice"),
                StashPerformer(id = "stash-a2", name = "Bella")
            )
        )
        val duoActressesLink = LinkEntity(
            id = "link-duo",
            stashDbId = "scene-duo",
            title = "Duo Showcase",
            actorIds = listOf("a1", "a2")
        )

        val duoDecision = SceneSavePolicy.evaluateActorCascadeForScene(
            deletedActorKeysLower = deletedActorKeys,
            link = duoActressesLink,
            savedScene = duoActressesScene,
            remainingSavedActors = listOf(remainingActorB)
        )
        assertFalse(duoDecision.shouldDeleteScene)
        assertEquals(listOf("a2"), duoDecision.updatedLinkActorIds)
    }

    @Test
    fun quickSaveAndEmbeddedStreamsSave_neverAutoInsertStudioOrActors() = runBlocking {
        val viewModel = MainViewModel(app)
        waitUntil { viewModel.isInitialDataLoaded.value && !viewModel.isAppResourcesLoading.value }
        withContext(Dispatchers.IO) {
            db.clearAllTables()
        }

        val unsavedStudioName = "BrandNewUnsavedStudio"
        val unsavedActorName = "BrandNewUnsavedPerformer"
        val scene = StashScene(
            id = "scene-isolated-001",
            title = "Isolated Saved Scene",
            date = "2026-05-01",
            studioId = "studio-isolated-001",
            studioName = unsavedStudioName,
            studioLogo = "https://example.com/logo.png",
            coverUrl = "https://example.com/cover.jpg",
            femalePerformers = listOf(
                StashPerformer(
                    id = "perf-isolated-001",
                    name = unsavedActorName,
                    imageUrl = "https://example.com/perf.jpg"
                )
            )
        )

        viewModel.saveSceneWithEmbeddedStreams(
            scene = scene,
            streams = EmbeddedSceneStreams(
                urlHD = "https://example.com/video_hd.mp4"
            )
        )

        waitUntil {
            val links = db.linkDao().getAllLinks().first()
            links.any { it.stashDbId == "scene-isolated-001" }
        }

        val studiosAfterSave = db.studioDao().getAllStudios().first()
        val actorsAfterSave = db.actorDao().getAllActors().first()
        assertTrue(studiosAfterSave.none { it.name.equals(unsavedStudioName, ignoreCase = true) })
        assertTrue(actorsAfterSave.none { it.name.equals(unsavedActorName, ignoreCase = true) })

        val savedInCatalog = viewModel.savedCatalogScenes.value.firstOrNull { it.id == "scene-isolated-001" }
        assertNotNull(savedInCatalog)
        assertEquals(unsavedStudioName, savedInCatalog?.studioName)
        assertEquals(listOf(unsavedActorName), savedInCatalog?.femalePerformers?.map { it.name })
    }

    @Test
    fun deleteActorWithCascade_removesSingleActressFromBothRoomAndSaved_andKeepsDuo() = runBlocking {
        val viewModel = MainViewModel(app)
        waitUntil { viewModel.isInitialDataLoaded.value && !viewModel.isAppResourcesLoading.value }
        withContext(Dispatchers.IO) {
            db.clearAllTables()
        }

        val alice = ActorEntity(id = "actor-alice", stashDbId = "stash-alice", name = "Alice")
        val bella = ActorEntity(id = "actor-bella", stashDbId = "stash-bella", name = "Bella")
        db.actorDao().insertActors(listOf(alice, bella))

        val singleScene = StashScene(
            id = "scene-alice-only",
            title = "Alice Only",
            femalePerformers = listOf(StashPerformer(id = "stash-alice", name = "Alice"))
        )
        val duoScene = StashScene(
            id = "scene-alice-bella",
            title = "Alice And Bella",
            femalePerformers = listOf(
                StashPerformer(id = "stash-alice", name = "Alice"),
                StashPerformer(id = "stash-bella", name = "Bella")
            )
        )

        viewModel.saveSceneWithEmbeddedStreams(singleScene, EmbeddedSceneStreams(urlHD = "https://example.com/1.mp4"))
        viewModel.saveSceneWithEmbeddedStreams(duoScene, EmbeddedSceneStreams(urlHD = "https://example.com/2.mp4"))

        waitUntil {
            val links = db.linkDao().getAllLinks().first()
            links.any { it.stashDbId == "scene-alice-only" } && links.any { it.stashDbId == "scene-alice-bella" }
        }

        viewModel.deleteActorWithCascade(alice.id)

        waitUntil {
            val actors = db.actorDao().getAllActors().first()
            val links = db.linkDao().getAllLinks().first()
            actors.none { it.id == alice.id } && links.none { it.stashDbId == "scene-alice-only" }
        }

        val remainingLinks = db.linkDao().getAllLinks().first()
        assertTrue(remainingLinks.none { it.stashDbId == "scene-alice-only" })
        val duoLink = remainingLinks.firstOrNull { it.stashDbId == "scene-alice-bella" }
        assertNotNull(duoLink)
        assertEquals(listOf(bella.id), duoLink?.actorIds)

        val remainingSaved = viewModel.savedCatalogScenes.value
        assertTrue(remainingSaved.none { it.id == "scene-alice-only" })
        assertTrue(remainingSaved.any { it.id == "scene-alice-bella" })
    }

    @Test
    fun deleteStudioWithCascade_syncsDeletionToBothRoomAndSaved() = runBlocking {
        val viewModel = MainViewModel(app)
        waitUntil { viewModel.isInitialDataLoaded.value && !viewModel.isAppResourcesLoading.value }
        withContext(Dispatchers.IO) {
            db.clearAllTables()
        }

        val studio = StudioEntity(id = "studio-alpha", stashDbId = "stash-alpha", name = "AlphaStudio")
        db.studioDao().insertStudio(studio)

        val studioScene = StashScene(
            id = "scene-alpha-1",
            title = "Alpha Scene",
            studioId = "stash-alpha",
            studioName = "AlphaStudio"
        )
        viewModel.saveSceneWithEmbeddedStreams(studioScene, EmbeddedSceneStreams(urlHD = "https://example.com/a.mp4"))

        waitUntil {
            val links = db.linkDao().getAllLinks().first()
            links.any { it.stashDbId == "scene-alpha-1" } && viewModel.savedCatalogScenes.value.any { it.id == "scene-alpha-1" }
        }

        viewModel.deleteStudioWithCascade(studio.id)

        waitUntil {
            val studios = db.studioDao().getAllStudios().first()
            val links = db.linkDao().getAllLinks().first()
            studios.none { it.id == studio.id } && links.none { it.stashDbId == "scene-alpha-1" }
        }

        assertTrue(viewModel.savedCatalogScenes.value.none { it.id == "scene-alpha-1" })
    }

    @Test
    fun detectJavSearchCode_recognizesAllFormatsAndNormalizesCorrectly() {
        val standard = com.example.network.StashDbApiService.detectJavSearchCode("SONE-123")
        assertNotNull(standard)
        assertEquals("SONE-123", standard?.canonicalCode)

        val unhyphenated = com.example.network.StashDbApiService.detectJavSearchCode("sone123")
        assertNotNull(unhyphenated)
        assertEquals("SONE-123", unhyphenated?.canonicalCode)

        val dmmCidWithZeros = com.example.network.StashDbApiService.detectJavSearchCode("sone00123")
        assertNotNull(dmmCidWithZeros)
        assertEquals("SONE-123", dmmCidWithZeros?.canonicalCode)
        assertTrue(dmmCidWithZeros!!.candidateCodes.contains("SONE-00123"))

        val prestigeLabel = com.example.network.StashDbApiService.detectJavSearchCode("118abp00123")
        assertNotNull(prestigeLabel)
        assertEquals("ABP-123", prestigeLabel?.canonicalCode)
        assertTrue(prestigeLabel!!.candidateCodes.contains("118ABP-123"))

        val amateurSeries = com.example.network.StashDbApiService.detectJavSearchCode("259luxu1234")
        assertNotNull(amateurSeries)
        assertEquals("259LUXU-1234", amateurSeries?.canonicalCode)

        val fc2 = com.example.network.StashDbApiService.detectJavSearchCode("fc2 ppv 1234567")
        assertNotNull(fc2)
        assertEquals("FC2-PPV-1234567", fc2?.canonicalCode)

        val carib = com.example.network.StashDbApiService.detectJavSearchCode("050124_001")
        assertNotNull(carib)
        assertEquals("050124-001", carib?.canonicalCode)

        val pastedFilename = com.example.network.StashDbApiService.detectJavSearchCode("hhd800.com@IPZZ-045-C.mp4")
        assertNotNull(pastedFilename)
        assertEquals("IPZZ-045", pastedFilename?.canonicalCode)

        val pastedTitle = com.example.network.StashDbApiService.detectJavSearchCode("[START-102] Special Release Title")
        assertNotNull(pastedTitle)
        assertEquals("START-102", pastedTitle?.canonicalCode)

        // Ensure general performer/title queries are not misclassified as JAV codes
        assertNull(com.example.network.StashDbApiService.detectJavSearchCode("Remu Suzumori"))
        assertNull(com.example.network.StashDbApiService.detectJavSearchCode("Part 1"))
        assertNull(com.example.network.StashDbApiService.detectJavSearchCode("Scene 2"))
        assertNull(com.example.network.StashDbApiService.detectJavSearchCode("Room 101"))
        assertNull(com.example.network.StashDbApiService.detectJavSearchCode("1080p"))
    }

    @Test
    fun rankScenesByJavCodeMatch_placesExactCodeMatchFirst() {
        val spec = com.example.network.StashDbApiService.detectJavSearchCode("sone00123")!!
        val compilationScene = StashScene(
            id = "comp-1",
            title = "Best of 2026 featuring SONE-123",
            code = "OFJE-999"
        )
        val exactScene = StashScene(
            id = "exact-1",
            title = "SONE-123",
            code = "SONE-123"
        )

        val ranked = com.example.network.StashDbApiService.rankScenesByJavCodeMatch(
            listOf(compilationScene, exactScene),
            spec
        )
        assertEquals("exact-1", ranked.first().id)
    }

    @Test
    fun supabaseProfileSession_persistsAcrossAppExitAndViewModelRecreation() {
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit()
            .putString("sb_access_token", "test-jwt-access-token")
            .putString("sb_refresh_token", "test-jwt-refresh-token")
            .putString("sb_user_id", "user-uuid-1234")
            .putString("sb_email", "user@example.com")
            .putString("sb_username", "VaultMaster")
            .putString("sb_avatar_url", "https://example.com/avatar.png")
            .commit()

        val restartedViewModel = MainViewModel(app)
        val syncState = restartedViewModel.supabaseSyncState.value

        assertTrue("Expected user to remain authenticated after app restart", syncState.isAuthenticated)
        assertEquals("user-uuid-1234", syncState.userId)
        assertEquals("user@example.com", syncState.email)
        assertEquals("VaultMaster", syncState.username)
        assertEquals("https://example.com/avatar.png", syncState.avatarUrl)
    }

    @Test
    fun watchHistory_recordsOnPlayback_deduplicatesAndRoundTripsInCloudBackup() = runBlocking {
        val viewModel = MainViewModel(app)
        waitUntil { viewModel.isInitialDataLoaded.value && !viewModel.isAppResourcesLoading.value }

        val catalogScene = StashScene(
            id = "stash-hist-1",
            title = "Catalog Scene One",
            studioName = "Vixen",
            coverUrl = "https://stashdb.org/images/1.jpg"
        )
        val javScene = StashScene(
            id = "jav-hist-2",
            title = "SONE-123 Special",
            code = "SONE-123",
            isJavStash = true,
            coverUrl = "https://javstash.org/images/2.jpg"
        )
        val pornhubScene = StashScene(
            id = "ph_viewkey999",
            title = "PornHub Watched Video",
            studioId = "pornhub",
            studioName = "PornHub",
            studioUrl = "https://www.pornhub.com/view_video.php?viewkey=viewkey999",
            coverUrl = "https://example.com/ph.jpg"
        )

        viewModel.recordWatchedScene(catalogScene)
        viewModel.recordWatchedScene(javScene)
        viewModel.recordWatchedScene(pornhubScene)
        // Re-watching catalogScene moves it to the top without duplicating
        viewModel.recordWatchedScene(catalogScene)

        val history = viewModel.historyScenes.value
        assertEquals(3, history.size)
        assertEquals("stash-hist-1", history[0].id)
        assertEquals("ph_viewkey999", history[1].id)
        assertEquals("jav-hist-2", history[2].id)

        // Verify CloudBackupCodec round-trip includes historyScenes ("hs")
        val encoded = com.example.util.CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            historyScenes = history
        )
        assertEquals(3, encoded.historyScenesCount)

        val decoded = com.example.util.CloudBackupCodec.decode(encoded.payload).getOrThrow()
        assertEquals(3, decoded.historyScenes.size)
        assertEquals("stash-hist-1", decoded.historyScenes[0].id)
        assertEquals("ph_viewkey999", decoded.historyScenes[1].id)
        assertEquals("jav-hist-2", decoded.historyScenes[2].id)
        assertTrue(decoded.historyScenes[2].isJavStash)

        // Verify clearWatchHistory empties the list
        viewModel.clearWatchHistory()
        assertTrue(viewModel.historyScenes.value.isEmpty())
    }

    @Test
    fun savedSceneSortEngine_javOnly_includesAllGenuineJavAndRejectsWesternPornhubSexMexFalsePositives() {
        val javStashScene = StashScene(
            id = "jav-1",
            title = "Remu Special",
            code = "ABW-123",
            isJavStash = true
        )
        val stashDbJavByCode = StashScene(
            id = "jav-2",
            title = "[SONE-456] Midnight Flight",
            isJavStash = false
        )
        val manualJavCompact = StashScene(
            id = "jav-3",
            title = "sone00789",
            isJavStash = false
        )
        val fc2Scene = StashScene(
            id = "jav-4",
            title = "FC2-PPV-1234567 Amateur",
            isJavStash = false
        )
        val manualJavByLinkAspect = StashScene(
            id = "jav-5",
            title = "Custom Manual Japanese Title",
            isJavStash = false
        )
        val manualJavLink = LinkEntity(
            id = "jav-5",
            stashDbId = null,
            title = "Custom Manual Japanese Title",
            coverImage = "",
            aspectRatio = "JAV"
        )

        // False-positive traps that previously leaked into Jav Only:
        val westernWithNumericCode = StashScene(
            id = "west-1",
            title = "Luxury Getaway",
            code = "89412",
            studioName = "Vixen",
            isJavStash = false
        )
        val westernWithEnglishNumberTitle = StashScene(
            id = "west-2",
            title = "Hotel Room 101 Episode 12 Scene 10",
            studioName = "Brazzers Premium",
            isJavStash = false
        )
        val pornhubScene = StashScene(
            id = "ph_viewkey123",
            title = "Girl 18 in Room 202 SONE-999",
            studioId = "pornhub",
            studioName = "PornHub",
            isJavStash = false
        )
        val sexMexScene = StashScene(
            id = "sexmex:scene-55",
            title = "Summer 24 Fiesta",
            studioId = "sexmex",
            studioName = "SexMex",
            isJavStash = false
        )

        val allScenes = listOf(
            javStashScene,
            westernWithNumericCode,
            stashDbJavByCode,
            westernWithEnglishNumberTitle,
            manualJavCompact,
            pornhubScene,
            fc2Scene,
            sexMexScene,
            manualJavByLinkAspect
        )

        val javOnlyResult = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = allScenes,
            allLinks = listOf(manualJavLink),
            sortOption = com.example.ui.screens.SavedSceneSortOption.JAV_ONLY
        )

        assertEquals(
            listOf("jav-1", "jav-2", "jav-3", "jav-4", "jav-5"),
            javOnlyResult.map { it.id }
        )
        // Ensure all returned JAV scenes are normalized with isJavStash = true and canonical code
        assertTrue(javOnlyResult.all { it.isJavStash })
        assertEquals("SONE-456", javOnlyResult.first { it.id == "jav-2" }.code)
        assertEquals("SONE-789", javOnlyResult.first { it.id == "jav-3" }.code)
        assertEquals("FC2-PPV-1234567", javOnlyResult.first { it.id == "jav-4" }.code)
    }

    @Test
    fun savedSceneSortEngine_allSortOptions_sortAndFilterAccurately() {
        val sceneAlpha = StashScene(
            id = "s-alpha",
            title = "[Alpha] First Title",
            date = "2024-05-10",
            durationSeconds = 1200
        )
        val sceneJav = StashScene(
            id = "s-jav",
            title = "Japanese Long Title Starting With J",
            code = "BMS-002",
            date = "2025-01-15",
            durationSeconds = 7200,
            isJavStash = true
        )
        val sceneZetaManual = StashScene(
            id = "manual-zeta",
            title = "\"Zeta Manual Scene\"",
            date = null,
            durationSeconds = null
        )
        val sceneBetaManual = StashScene(
            id = "manual-beta",
            title = "Beta Manual Scene",
            date = "2023-02-01",
            durationSeconds = 300
        )

        val links = listOf(
            LinkEntity(
                id = "manual-zeta",
                stashDbId = null,
                title = "\"Zeta Manual Scene\"",
                coverImage = "",
                createdAt = 1000L,
                assignedDate = null
            ),
            LinkEntity(
                id = "manual-beta",
                stashDbId = null,
                title = "Beta Manual Scene",
                coverImage = "",
                createdAt = 5000L,
                assignedDate = null
            )
        )

        val savedList = listOf(sceneAlpha, sceneJav, sceneZetaManual, sceneBetaManual)

        // 1. RECENTLY_SAVED preserves saved order
        val recentlySaved = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = savedList,
            allLinks = links,
            sortOption = com.example.ui.screens.SavedSceneSortOption.RECENTLY_SAVED
        )
        assertEquals(listOf("s-alpha", "s-jav", "manual-zeta", "manual-beta"), recentlySaved.map { it.id })

        // 2. ADD_SCENE filters to manual links only and sorts by createdAt descending
        val addSceneOnly = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = savedList,
            allLinks = links,
            sortOption = com.example.ui.screens.SavedSceneSortOption.ADD_SCENE
        )
        assertEquals(listOf("manual-beta", "manual-zeta"), addSceneOnly.map { it.id })

        // 3. RELEASE_DATE_NEWEST sorts newest to oldest and places null date at bottom
        val newestFirst = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = savedList,
            allLinks = links,
            sortOption = com.example.ui.screens.SavedSceneSortOption.RELEASE_DATE_NEWEST
        )
        assertEquals(listOf("s-jav", "s-alpha", "manual-beta", "manual-zeta"), newestFirst.map { it.id })

        // 4. RELEASE_DATE_OLDEST sorts oldest to newest and places null date at bottom
        val oldestFirst = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = savedList,
            allLinks = links,
            sortOption = com.example.ui.screens.SavedSceneSortOption.RELEASE_DATE_OLDEST
        )
        assertEquals(listOf("manual-beta", "s-alpha", "s-jav", "manual-zeta"), oldestFirst.map { it.id })

        // 5. TITLE_AZ sorts by displayed card title ("Alpha...", "Beta...", "BMS-002", "Zeta...") ignoring leading brackets/quotes
        val titleAz = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = savedList,
            allLinks = links,
            sortOption = com.example.ui.screens.SavedSceneSortOption.TITLE_AZ
        )
        assertEquals(listOf("s-alpha", "manual-beta", "s-jav", "manual-zeta"), titleAz.map { it.id })

        // 6. TITLE_ZA reverses displayed card title order ("Zeta...", "BMS-002", "Beta...", "Alpha...")
        val titleZa = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = savedList,
            allLinks = links,
            sortOption = com.example.ui.screens.SavedSceneSortOption.TITLE_ZA
        )
        assertEquals(listOf("manual-zeta", "s-jav", "manual-beta", "s-alpha"), titleZa.map { it.id })

        // 7. DURATION sorts longest to shortest and places null duration at bottom
        val durationSorted = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = savedList,
            allLinks = links,
            sortOption = com.example.ui.screens.SavedSceneSortOption.DURATION
        )
        assertEquals(listOf("s-jav", "s-alpha", "manual-beta", "manual-zeta"), durationSorted.map { it.id })

        // 8. Source filters (SEXMEX, PORNHUB, XHAMSTER) isolate matching scenes accurately
        val sexMexScene = StashScene(
            id = "sexmex:scene-1",
            title = "SexMex Saved",
            studioId = "sexmex",
            studioName = "SexMex"
        )
        val pornhubScene = StashScene(
            id = "ph_abc123",
            title = "Pornhub Saved",
            studioId = "pornhub",
            studioName = "PornHub"
        )
        val xhamsterScene = StashScene(
            id = "xh_xyz789",
            title = "Xhamster Saved",
            studioId = "xhamster",
            studioName = "xHamster"
        )
        val multiSourceList = savedList + listOf(sexMexScene, pornhubScene, xhamsterScene)

        assertEquals(
            listOf("sexmex:scene-1"),
            com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
                savedScenes = multiSourceList,
                allLinks = links,
                sortOption = com.example.ui.screens.SavedSceneSortOption.SEXMEX
            ).map { it.id }
        )
        assertEquals(
            listOf("ph_abc123"),
            com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
                savedScenes = multiSourceList,
                allLinks = links,
                sortOption = com.example.ui.screens.SavedSceneSortOption.PORNHUB
            ).map { it.id }
        )
        assertEquals(
            listOf("xh_xyz789"),
            com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
                savedScenes = multiSourceList,
                allLinks = links,
                sortOption = com.example.ui.screens.SavedSceneSortOption.XHAMSTER
            ).map { it.id }
        )
    }

    @Test
    fun performerGalleryMatching_supportsAliasesAndFlippedJapaneseOrder() {
        val targets = com.example.network.StashDbApiService.buildPerformerMatchTargets(
            primaryName = "Haru Minami",
            extraNames = listOf("みなみはる")
        )
        assertTrue(targets.contains("Haru Minami"))
        assertTrue(targets.contains("Minami Haru"))
        assertTrue(targets.contains("みなみはる"))

        val flippedPerformer = StashPerformer(
            id = "stash-uuid-1",
            name = "Minami Haru",
            aliases = emptyList(),
            images = listOf("https://stashdb.org/img1.jpg", "https://stashdb.org/img2.jpg")
        )
        assertTrue(
            com.example.network.StashDbApiService.doesPerformerMatchAnyTarget(
                performer = flippedPerformer,
                stashDbId = null,
                targetVariants = targets
            )
        )

        val aliasPerformer = StashPerformer(
            id = "stash-uuid-2",
            name = "Minami Haru (JAV)",
            aliases = listOf("みなみはる"),
            images = listOf("https://stashdb.org/img3.jpg")
        )
        assertTrue(
            com.example.network.StashDbApiService.doesPerformerMatchAnyTarget(
                performer = aliasPerformer,
                stashDbId = null,
                targetVariants = targets
            )
        )

        val unrelatedPerformer = StashPerformer(
            id = "stash-uuid-3",
            name = "Yua Mikami",
            aliases = listOf("三上悠亜")
        )
        assertFalse(
            com.example.network.StashDbApiService.doesPerformerMatchAnyTarget(
                performer = unrelatedPerformer,
                stashDbId = null,
                targetVariants = targets
            )
        )
    }

    @Test
    fun sceneReleasePolicy_classifiesDatesAndOrdersReleasedBeforeUpcoming() {
        val todayKey = 20261117
        assertEquals(20261124, SceneReleasePolicy.parseDateKey("2026-11-24"))
        assertEquals(20261124, SceneReleasePolicy.parseDateKey("Nov 24, 2026"))
        assertEquals(20261117, SceneReleasePolicy.parseDateKey("2026-11-17T18:45:00Z"))
        assertEquals(20270101, SceneReleasePolicy.parseDateKey("2027"))
        assertNull(SceneReleasePolicy.parseDateKey("null"))
        assertNull(SceneReleasePolicy.parseDateKey(""))

        assertEquals(ReleaseStatus.RELEASED, SceneReleasePolicy.classifyDate("2026-11-17", todayKey))
        assertEquals(ReleaseStatus.RELEASED, SceneReleasePolicy.classifyDate("2026-11-10", todayKey))
        assertEquals(ReleaseStatus.UPCOMING, SceneReleasePolicy.classifyDate("2026-11-18", todayKey))
        assertEquals(ReleaseStatus.UPCOMING, SceneReleasePolicy.classifyDate("Nov 24, 2026", todayKey))
        assertEquals(ReleaseStatus.UNKNOWN, SceneReleasePolicy.classifyDate(null, todayKey))

        val sceneFutureLate = StashScene(id = "up-late", title = "Future Late", date = "2026-11-24")
        val sceneFutureSoon = StashScene(id = "up-soon", title = "Future Soon", date = "2026-11-20")
        val sceneToday = StashScene(id = "rel-today", title = "Released Today", date = "2026-11-17")
        val scenePast = StashScene(id = "rel-past", title = "Released Past", date = "2026-11-12")
        val sceneNoDate = StashScene(id = "no-date", title = "Unknown Date", date = null)

        val sortedLatest = SceneReleasePolicy.sortWithReleasedFirst(
            listOf(sceneFutureLate, sceneNoDate, scenePast, sceneFutureSoon, sceneToday),
            todayDateKey = todayKey
        )
        assertEquals(
            listOf("up-late", "up-soon", "rel-today", "rel-past", "no-date"),
            sortedLatest.map { it.id }
        )

        val sortedOldest = SceneReleasePolicy.sortWithOldestFirst(
            listOf(sceneFutureLate, sceneNoDate, scenePast, sceneFutureSoon, sceneToday),
            todayDateKey = todayKey
        )
        assertEquals(
            listOf("rel-past", "rel-today", "up-soon", "up-late", "no-date"),
            sortedOldest.map { it.id }
        )

        val trendingOrderPreserved = SceneReleasePolicy.demoteUpcomingAfterReleased(
            listOf(sceneFutureLate, scenePast, sceneNoDate, sceneFutureSoon, sceneToday),
            todayDateKey = todayKey
        )
        assertEquals(
            listOf("up-late", "rel-past", "no-date", "up-soon", "rel-today"),
            trendingOrderPreserved.map { it.id }
        )
    }

    @Test
    fun notificationSyncEngine_defersUpcomingReleaseAndFiresOnReleaseDay() = runBlocking(Dispatchers.IO) {
        val repository = com.example.data.repository.GoonyRepository(db)
        val actor = ActorEntity(
            id = "actor-jav-1",
            stashDbId = "stash-actor-jav-1",
            name = "Haru Minami",
            isJavStash = true
        )
        repository.insertActor(actor)

        val sourceKey = com.example.notifications.NotificationSyncEngine.actorBaselineKey(actor.name)
        val settings = com.example.data.local.entity.SettingsEntity()
        val alerts = mutableListOf<PendingSystemNotification>()

        val releasedBaseline = StashScene(
            id = "jav-rel-1",
            title = "Released Scene",
            code = "ABF-101",
            date = "2026-11-15",
            isJavStash = true
        )
        val upcomingBaseline = StashScene(
            id = "jav-up-0",
            title = "Baseline Upcoming",
            code = "ABF-102",
            date = "2026-11-20",
            isJavStash = true
        )

        // 1. Baseline sync on 2026-11-17: 0 notifications, released -> baseline, upcoming -> pending queue
        val baselineDelta = com.example.notifications.NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = app,
            repository = repository,
            settings = settings,
            sourceKey = sourceKey,
            sourceType = "ACTOR",
            sourceId = actor.stashDbId.orEmpty(),
            sourceName = actor.name,
            sourceImageUrl = "",
            isJavStash = true,
            fetchedScenes = listOf(upcomingBaseline, releasedBaseline),
            pendingAlertsOut = alerts,
            todayDateKey = 20261117
        )
        assertEquals(0, baselineDelta)
        assertEquals(0, repository.allNotifications.first().size)

        val baselineAfterInit = repository.getBaselineByKey(sourceKey)
        assertNotNull(baselineAfterInit)
        assertTrue(baselineAfterInit!!.knownSceneIds.contains("jav-rel-1"))
        assertFalse(baselineAfterInit.knownSceneIds.contains("jav-up-0"))
        assertEquals(listOf("jav-up-0"), repository.getPendingUpcomingBySourceKey(sourceKey).map { it.sceneId })

        // 2. Incremental sync on 2026-11-17 discovers new future scene (Nov 24, 2026) -> deferred, not notified
        val newUpcoming = StashScene(
            id = "jav-up-1",
            title = "Future Release Scene",
            code = "ABF-103",
            date = "2026-11-24",
            isJavStash = true
        )
        val incrementalDelta = com.example.notifications.NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = app,
            repository = repository,
            settings = settings,
            sourceKey = sourceKey,
            sourceType = "ACTOR",
            sourceId = actor.stashDbId.orEmpty(),
            sourceName = actor.name,
            sourceImageUrl = "",
            isJavStash = true,
            fetchedScenes = listOf(newUpcoming, upcomingBaseline, releasedBaseline),
            pendingAlertsOut = alerts,
            todayDateKey = 20261117
        )
        assertEquals(0, incrementalDelta)
        assertEquals(0, alerts.size)
        assertEquals(0, repository.allNotifications.first().size)

        val pendingList = repository.getPendingUpcomingBySourceKey(sourceKey)
        assertEquals(setOf("jav-up-0", "jav-up-1"), pendingList.map { it.sceneId }.toSet())

        // Micro-probe must treat queued upcoming IDs as already seen before their release day
        val baselineAfterInc = repository.getBaselineByKey(sourceKey)
        assertFalse(
            com.example.notifications.NotificationSyncEngine.hasUnseenProbeIds(
                probeIds = listOf("jav-up-1", "jav-up-0", "jav-rel-1"),
                existingBaseline = baselineAfterInc,
                pendingUpcomingSceneIds = pendingList.map { it.sceneId }.toSet()
            )
        )

        // Too early on 2026-11-18 -> no due promotions
        val earlyPromoted = com.example.notifications.NotificationSyncEngine.promoteDueUpcomingReleases(
            context = app,
            repository = repository,
            settings = settings,
            todayDateKey = 20261118,
            pendingAlertsOut = alerts
        )
        assertEquals(0, earlyPromoted)

        // 3. Rescheduled scene updates existing pending record cleanly (Nov 24 -> Nov 28)
        val rescheduledUpcoming = newUpcoming.copy(date = "2026-11-28")
        com.example.notifications.NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = app,
            repository = repository,
            settings = settings,
            sourceKey = sourceKey,
            sourceType = "ACTOR",
            sourceId = actor.stashDbId.orEmpty(),
            sourceName = actor.name,
            sourceImageUrl = "",
            isJavStash = true,
            fetchedScenes = listOf(rescheduledUpcoming, upcomingBaseline, releasedBaseline),
            pendingAlertsOut = alerts,
            todayDateKey = 20261119
        )
        val rescheduledPending = repository.getPendingUpcomingBySourceKey(sourceKey)
            .first { it.sceneId == "jav-up-1" }
        assertEquals(20261128, rescheduledPending.releaseDateKey)

        // 4. On 2026-11-20, only jav-up-0 becomes due and emits notification + moves into knownSceneIds
        val dueNov20 = com.example.notifications.NotificationSyncEngine.promoteDueUpcomingReleases(
            context = app,
            repository = repository,
            settings = settings,
            todayDateKey = 20261120,
            pendingAlertsOut = alerts
        )
        assertEquals(1, dueNov20)
        assertEquals(listOf("jav-up-0"), repository.allNotifications.first().map { it.sceneId })
        assertEquals(listOf("jav-up-1"), repository.getPendingUpcomingBySourceKey(sourceKey).map { it.sceneId })
        assertTrue(repository.getBaselineByKey(sourceKey)!!.knownSceneIds.contains("jav-up-0"))

        // On 2026-11-24 (old date before reschedule), jav-up-1 is still held back
        val dueNov24 = com.example.notifications.NotificationSyncEngine.promoteDueUpcomingReleases(
            context = app,
            repository = repository,
            settings = settings,
            todayDateKey = 20261124,
            pendingAlertsOut = alerts
        )
        assertEquals(0, dueNov24)

        // On 2026-11-28 (rescheduled release day), jav-up-1 fires automatically
        val dueNov28 = com.example.notifications.NotificationSyncEngine.promoteDueUpcomingReleases(
            context = app,
            repository = repository,
            settings = settings,
            todayDateKey = 20261128,
            pendingAlertsOut = alerts
        )
        assertEquals(1, dueNov28)
        assertEquals(setOf("jav-up-0", "jav-up-1"), repository.allNotifications.first().map { it.sceneId }.toSet())
        assertTrue(repository.getPendingUpcomingBySourceKey(sourceKey).isEmpty())
    }

    @Test
    fun notificationSyncEngine_skipsPromotionAndCleansQueueWhenSourceUnsaved() = runBlocking(Dispatchers.IO) {
        val repository = com.example.data.repository.GoonyRepository(db)
        val actor = ActorEntity(
            id = "actor-unsaved-1",
            stashDbId = "stash-unsaved-1",
            name = "Unsaved Actor",
            isJavStash = true
        )
        repository.insertActor(actor)
        val sourceKey = com.example.notifications.NotificationSyncEngine.actorBaselineKey(actor.name)
        val settings = com.example.data.local.entity.SettingsEntity()
        val alerts = mutableListOf<PendingSystemNotification>()

        com.example.notifications.NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = app,
            repository = repository,
            settings = settings,
            sourceKey = sourceKey,
            sourceType = "ACTOR",
            sourceId = actor.stashDbId.orEmpty(),
            sourceName = actor.name,
            sourceImageUrl = "",
            isJavStash = true,
            fetchedScenes = listOf(
                StashScene(id = "orphan-up-1", title = "Orphan Future", date = "2026-11-25", isJavStash = true)
            ),
            pendingAlertsOut = alerts,
            todayDateKey = 20261117
        )
        assertEquals(1, repository.getPendingUpcomingBySourceKey(sourceKey).size)

        // User removes actor before release date
        repository.deleteActorById(actor.id)

        val promoted = com.example.notifications.NotificationSyncEngine.promoteDueUpcomingReleases(
            context = app,
            repository = repository,
            settings = settings,
            todayDateKey = 20261125,
            pendingAlertsOut = alerts
        )
        assertEquals(0, promoted)
        assertEquals(0, repository.allNotifications.first().size)
        assertTrue(repository.getPendingUpcomingBySourceKey(sourceKey).isEmpty())
    }

    @Test
    fun savedSceneSort_releaseDateNewestPlacesReleasedAboveUpcoming() {
        val past = StashScene(id = "rel-past", title = "Released Scene", date = "2024-05-01", isJavStash = true)
        val nearFuture = StashScene(id = "up-near", title = "Near Future", date = "2099-11-20", isJavStash = true)
        val farFuture = StashScene(id = "up-far", title = "Far Future", date = "2099-11-24", isJavStash = true)
        val noDate = StashScene(id = "no-date", title = "Dateless", date = null, isJavStash = true)

        val sorted = com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
            savedScenes = listOf(farFuture, noDate, nearFuture, past),
            allLinks = emptyList(),
            sortOption = com.example.ui.screens.SavedSceneSortOption.RELEASE_DATE_NEWEST
        )
        assertEquals(listOf("rel-past", "up-near", "up-far", "no-date"), sorted.map { it.id })
    }

    @Test
    fun homeSearchRouting_includesJavActorsAndStudiosForGeneralQueriesAndIsolatesJavSceneForJavCodes() {
        val viewModel = MainViewModel(app)
        val defaultSettings = com.example.data.local.entity.SettingsEntity()

        // 1. General performer/studio/title search -> enables both StashDB and JAVStash (Actors + Studios + Scenes)
        val actorSearch = viewModel.resolveHomeSearchRouting("Haru Minami", defaultSettings)
        assertFalse(actorSearch.isJavCodeQuery)
        assertTrue(actorSearch.isStashEnabled)
        assertTrue(actorSearch.isJavEnabled)
        assertTrue(actorSearch.includeStashStudios)
        assertTrue(actorSearch.includeJavActors)
        assertTrue(actorSearch.includeJavStudios)

        // 2. Pasted JAV code -> isolates strictly to JAVStash Scenes (disables StashDB and skips JAVStash Actors & Studios)
        val javCodeSearch = viewModel.resolveHomeSearchRouting("SONE-123", defaultSettings)
        assertTrue(javCodeSearch.isJavCodeQuery)
        assertFalse(javCodeSearch.isStashEnabled)
        assertTrue(javCodeSearch.isJavEnabled)
        assertFalse(javCodeSearch.includeStashStudios)
        assertFalse(javCodeSearch.includeJavActors)
        assertFalse(javCodeSearch.includeJavStudios)

        // 3. Pasted filename/title containing a JAV code -> still isolates strictly to JAVStash Scenes
        val pastedTitleWithCode = viewModel.resolveHomeSearchRouting("[ABF-101] Title 1080p.mp4", defaultSettings)
        assertTrue(pastedTitleWithCode.isJavCodeQuery)
        assertFalse(pastedTitleWithCode.isStashEnabled)
        assertTrue(pastedTitleWithCode.isJavEnabled)
        assertFalse(pastedTitleWithCode.includeStashStudios)
        assertFalse(pastedTitleWithCode.includeJavActors)
        assertFalse(pastedTitleWithCode.includeJavStudios)

        // 4. Even if JAVStash Trending catalog is disabled on Home, pasting a JAV code still searches JAVStash Scenes only
        val javDisabledSettings = defaultSettings.copy(disabledCatalogIds = listOf("JAVSTASH_TRENDING"))
        val generalWhenJavDisabled = viewModel.resolveHomeSearchRouting("Haru Minami", javDisabledSettings)
        assertTrue(generalWhenJavDisabled.isStashEnabled)
        assertFalse(generalWhenJavDisabled.isJavEnabled)
        assertTrue(generalWhenJavDisabled.includeStashStudios)
        assertFalse(generalWhenJavDisabled.includeJavActors)
        assertFalse(generalWhenJavDisabled.includeJavStudios)

        val codeWhenJavDisabled = viewModel.resolveHomeSearchRouting("sone00123", javDisabledSettings)
        assertTrue(codeWhenJavDisabled.isJavCodeQuery)
        assertFalse(codeWhenJavDisabled.isStashEnabled)
        assertTrue(codeWhenJavDisabled.isJavEnabled)
        assertFalse(codeWhenJavDisabled.includeStashStudios)
        assertFalse(codeWhenJavDisabled.includeJavActors)
        assertFalse(codeWhenJavDisabled.includeJavStudios)
    }

    @Test
    fun actorLookupIndex_matchesByIdsExactCleanAndFlippedJapaneseName() {
        val haru = ActorEntity(
            id = "local-haru-1",
            stashDbId = "STASH-UUID-HARU",
            name = "Haru Minami (JAV)",
            imageUrl = "https://custom.example/haru.jpg",
            imagePositionX = 32f,
            imagePositionY = 18f,
            imageZoom = 1.75f,
            isJavStash = true
        )
        val index = ActorLookupIndex(listOf(haru))

        // Match by local ID and case-insensitive StashDB ID
        assertEquals(haru.id, index.find(id = "local-haru-1")?.id)
        assertEquals(haru.id, index.find(id = "stash-uuid-haru")?.id)

        // Match by exact name, parenthetical-cleaned name, and flipped 2-word Japanese order
        assertEquals(haru.id, index.find(name = "Haru Minami (JAV)")?.id)
        assertEquals(haru.id, index.find(name = "haru minami")?.id)
        assertEquals(haru.id, index.find(name = "Minami Haru")?.id)

        // Ignore synthetic sexmex/url IDs and fall back to name
        assertEquals(haru.id, index.find(id = "sexmex:123", name = "Minami Haru")?.id)
        assertEquals(haru.id, index.find(id = "https://example.com/actor", name = "Haru Minami")?.id)
        assertNull(index.find(id = "unknown-id", name = "Non Existent"))
    }

    @Test
    fun actorPhotoFraming_resolvesCustomUrlCoordinatesAndDefaults() {
        val savedCustom = ActorEntity(
            id = "a1",
            name = "Test Actress",
            imageUrl = "https://custom.example/selected.jpg",
            imagePositionX = 75f,
            imagePositionY = 25f,
            imageZoom = 2.1f
        )
        val customFraming = ActorPhotoFraming.resolveFraming(
            savedActor = savedCustom,
            fallbackImageUrl = "https://api.example/default.jpg"
        )
        assertEquals("https://custom.example/selected.jpg", customFraming.imageUrl)
        assertEquals(75f, customFraming.posX, 0.001f)
        assertEquals(25f, customFraming.posY, 0.001f)
        assertEquals(2.1f, customFraming.zoom, 0.001f)
        assertEquals(0.5f, customFraming.biasX, 0.001f)
        assertEquals(-0.5f, customFraming.biasY, 0.001f)

        val defaultFraming = ActorPhotoFraming.resolveFraming(
            savedActor = null,
            fallbackImageUrl = "https://api.example/default.jpg"
        )
        assertEquals("https://api.example/default.jpg", defaultFraming.imageUrl)
        assertEquals(ActorPhotoFraming.DEFAULT_POS_X, defaultFraming.posX, 0.001f)
        assertEquals(ActorPhotoFraming.DEFAULT_POS_Y, defaultFraming.posY, 0.001f)
        assertEquals(ActorPhotoFraming.DEFAULT_ZOOM, defaultFraming.zoom, 0.001f)
        assertEquals(0f, defaultFraming.biasX, 0.001f)
        assertEquals(-1f, defaultFraming.biasY, 0.001f)
    }

    @Test
    fun notificationSyncEngine_promoteDueUpcomingUsesLatestActorPhotoAndFraming() = runBlocking(Dispatchers.IO) {
        val repository = com.example.data.repository.GoonyRepository(db)
        val initialActor = ActorEntity(
            id = "actor-frame-1",
            stashDbId = "stash-frame-1",
            name = "Remu Suzumori",
            imageUrl = "https://api.example/initial.jpg",
            imagePositionX = 50f,
            imagePositionY = 0f,
            imageZoom = 1.0f,
            isJavStash = true
        )
        repository.insertActor(initialActor)
        val sourceKey = com.example.notifications.NotificationSyncEngine.actorBaselineKey(initialActor.name)
        val settings = com.example.data.local.entity.SettingsEntity()
        val alerts = mutableListOf<PendingSystemNotification>()

        com.example.notifications.NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = app,
            repository = repository,
            settings = settings,
            sourceKey = sourceKey,
            sourceType = "ACTOR",
            sourceId = initialActor.stashDbId.orEmpty(),
            sourceName = initialActor.name,
            sourceImageUrl = initialActor.imageUrl,
            isJavStash = true,
            fetchedScenes = listOf(
                StashScene(id = "up-frame-1", title = "Future Scene", date = "2026-11-24", isJavStash = true)
            ),
            pendingAlertsOut = alerts,
            todayDateKey = 20261117
        )

        // User adjusts photo and framing before release day
        repository.updateActor(
            initialActor.copy(
                imageUrl = "https://custom.example/adjusted.jpg",
                imagePositionX = 40f,
                imagePositionY = 30f,
                imageZoom = 1.85f
            )
        )

        val promoted = com.example.notifications.NotificationSyncEngine.promoteDueUpcomingReleases(
            context = app,
            repository = repository,
            settings = settings,
            todayDateKey = 20261124,
            pendingAlertsOut = alerts
        )
        assertEquals(1, promoted)
        assertEquals(1, alerts.size)
        assertEquals("https://custom.example/adjusted.jpg", alerts.first().notification.sourceImageUrl)
        assertEquals(40f, alerts.first().actorPositionX, 0.001f)
        assertEquals(30f, alerts.first().actorPositionY, 0.001f)
        assertEquals(1.85f, alerts.first().actorZoom, 0.001f)
    }

    @Test
    fun captureMetadataAndQuickSave_neverAutoInsertUnsavedStudioOrActor() = runBlocking {
        val savedStudio = StudioEntity(id = "st-saved-1", name = "PornHub")
        val savedActor = ActorEntity(id = "ac-saved-1", name = "Alice Wonderland")

        val unsavedResolution = SceneSavePolicy.resolveExistingActorAndStudioForCapture(
            targetStudioName = "xHamster",
            firstPerformerName = "Unsaved Creator",
            existingStudios = listOf(savedStudio),
            existingActors = listOf(savedActor)
        )
        assertNull(unsavedResolution.existingStudioId)
        assertNull(unsavedResolution.existingActorId)

        val savedResolution = SceneSavePolicy.resolveExistingActorAndStudioForCapture(
            targetStudioName = "pornhub",
            firstPerformerName = "alice wonderland",
            existingStudios = listOf(savedStudio),
            existingActors = listOf(savedActor)
        )
        assertEquals("st-saved-1", savedResolution.existingStudioId)
        assertEquals("ac-saved-1", savedResolution.existingActorId)

        val viewModel = MainViewModel(app)
        waitUntil { viewModel.isInitialDataLoaded.value && !viewModel.isAppResourcesLoading.value }
        withContext(Dispatchers.IO) {
            db.clearAllTables()
        }

        val catalogScene = StashScene(
            id = "quick-save-isolated-99",
            title = "Catalog Scene Without Auto-Save",
            date = "2026-10-10",
            studioId = "st-unsaved-99",
            studioName = "NeverAutoSavedStudio",
            femalePerformers = listOf(
                StashPerformer(id = "perf-unsaved-99", name = "NeverAutoSavedActor")
            )
        )
        viewModel.quickSaveHomeCatalogScene(catalogScene)
        waitUntil {
            viewModel.savedCatalogScenes.value.any { it.id == "quick-save-isolated-99" }
        }
        val actorsCount = db.actorDao().getAllActors().first().size
        val studiosCount = db.studioDao().getAllStudios().first().size
        assertEquals(0, actorsCount)
        assertEquals(0, studiosCount)
    }

    @Test
    fun pornhubUnifiedExtractionHelpers_parseBalancedFlashvarsValidateExpiryAndProfileIds() {
        val sampleHtml = """
            <script>
            var flashvars_991122 = {"video_title":"Test }; Title \"Quoted\" {Brace}","image_url":"https:\/\/ci.phncdn.com\/thumb.jpg","mediaDefinitions":[{"quality":"720","videoUrl":"https:\/\/cv.phncdn.com\/video.mp4?validto=1999999999"}]};
            var nextVar = 1;
            </script>
        """.trimIndent()
        val parsed = com.example.network.VideoResolvers.extractBalancedFlashvarsJson(sampleHtml)
        assertTrue("Balanced flashvars JSON should be extracted", parsed != null)
        assertEquals("Test }; Title \"Quoted\" {Brace}", parsed!!.optString("video_title"))
        assertEquals(1, parsed.optJSONArray("mediaDefinitions")?.length())

        val windowFlashvarsHtml = """
            <script>
            window.FLASHVARS = {"video_title":"Mobile Title","video_duration":612};
            </script>
        """.trimIndent()
        val parsedWindow = com.example.network.VideoResolvers.extractBalancedFlashvarsJson(windowFlashvarsHtml)
        assertEquals("Mobile Title", parsedWindow?.optString("video_title"))

        val expiredUrl = "https://cv-h.phncdn.com/hls/videos/test.m3u8?validfrom=1000000000&validto=1000000100&ttl=100"
        val validFutureSeconds = (System.currentTimeMillis() / 1000L) + 3600L
        val validUrl = "https://cv-h.phncdn.com/hls/videos/test.m3u8?validfrom=1700000000&validto=$validFutureSeconds"
        assertTrue(com.example.network.VideoResolvers.isPornhubStreamUrlExpired(expiredUrl))
        assertFalse(com.example.network.VideoResolvers.isPornhubStreamUrlExpired(validUrl))

        val sceneKey = "ph_test_cache_123"
        val pageKey = "https://www.pornhub.com/view_video.php?viewkey=phTestCache123"
        com.example.network.StudioTrailerExtractor.seedTrailerCacheIfPresent(
            sceneId = sceneKey,
            previewUrl = "https://www.pornhub.com/view_video.php?viewkey=phTestCache123",
            pageUrl = pageKey
        )
        assertNull(
            "view_video.php page URL must never be cached as playable trailer",
            com.example.network.StudioTrailerExtractor.getCachedTrailer(sceneKey)
        )

        com.example.network.StudioTrailerExtractor.seedTrailerCacheIfPresent(
            sceneId = sceneKey,
            previewUrl = expiredUrl,
            pageUrl = pageKey
        )
        assertNull(
            "Expired Pornhub preview URL must never be cached",
            com.example.network.StudioTrailerExtractor.getCachedTrailer(sceneKey)
        )

        val validPreview = "https://ew.phncdn.com/videos/202611/17/test/preview.webm?validto=$validFutureSeconds"
        com.example.network.StudioTrailerExtractor.seedTrailerCacheIfPresent(
            sceneId = sceneKey,
            previewUrl = validPreview,
            pageUrl = pageKey
        )
        val cached = com.example.network.StudioTrailerExtractor.getCachedTrailer(sceneKey)
        assertEquals(validPreview, cached?.url)

        val profileUrl = "https://www.pornhub.com/pornstar/eva-elfie"
        val encodedId = com.example.network.PornhubScraper.buildActorProfilePerformerId(profileUrl)
        assertEquals(profileUrl, com.example.network.PornhubScraper.extractActorProfileUrl(encodedId))
        assertNull(com.example.network.PornhubScraper.extractActorProfileUrl("stash-uuid-1234"))
    }

    @Test
    fun bangBrosAndPatStudioStashDbScenes_neverMisclassifiedAsJavAndSelfHealRoutingAndSavedState() = runBlocking {
        val viewModel = MainViewModel(app)
        waitUntil { viewModel.isInitialDataLoaded.value && !viewModel.isAppResourcesLoading.value }
        withContext(Dispatchers.IO) {
            db.clearAllTables()
        }

        // 1. Fresh StashDB BangBros / sub-studio scene with production code "mih19337"
        val patPerformer = StashPerformer(
            id = "stash-perf-pat-1",
            name = "Pat Actress",
            imageUrl = "https://stashdb.org/images/perf-pat-1",
            isJavStash = false
        )
        val bangBrosScene = StashScene(
            id = "stash-scene-mih-1",
            title = "BangBros Pat Studio Scene",
            code = "mih19337",
            studioId = "stash-studio-pat-1",
            studioName = "Pat Studio",
            parentStudioName = "BangBros",
            coverUrl = "https://stashdb.org/images/cover-mih-1",
            femalePerformers = listOf(patPerformer),
            allPerformers = listOf(patPerformer),
            isJavStash = false
        )
        assertFalse(com.example.network.StashDbApiService.isJavScene(bangBrosScene))
        assertNull(com.example.network.StashDbApiService.extractStrictJavCode(bangBrosScene))
        assertTrue(com.example.network.StashDbApiService.isExplicitlyNonJavSource(bangBrosScene))

        // Imageless unit-style scene with Western production code in scene.code is also rejected
        val imagelessUnknownStudioCode = StashScene(
            id = "stash-scene-mih-2",
            title = "Normal English Scene Title",
            code = "mih19337",
            studioName = "Independent Western Studio",
            isJavStash = false
        )
        assertFalse(com.example.network.StashDbApiService.isJavScene(imagelessUnknownStudioCode))
        assertNull(com.example.network.StashDbApiService.extractStrictJavCode(imagelessUnknownStudioCode))

        // Saving BangBros scene preserves original title and 16:9 aspect ratio (not JAV)
        viewModel.quickSaveHomeCatalogScene(bangBrosScene)
        waitUntil {
            viewModel.savedCatalogScenes.value.any { it.id == bangBrosScene.id } &&
                db.linkDao().getAllLinks().first().any { it.stashDbId == bangBrosScene.id }
        }
        val savedBangBros = viewModel.savedCatalogScenes.value.first { it.id == bangBrosScene.id }
        val savedBangBrosLink = db.linkDao().getAllLinks().first().first { it.stashDbId == bangBrosScene.id }
        assertFalse(savedBangBros.isJavStash)
        assertEquals("16:9", savedBangBrosLink.aspectRatio)
        assertEquals(
            "BangBros Pat Studio Scene",
            com.example.ui.screens.SavedSceneSortEngine.resolveDisplayedCardTitle(savedBangBros)
        )

        // 2. Previously poisoned scene (corrupted to isJavStash=true, code="MIH-19337", performer.isJavStash=true, aspectRatio="JAV")
        val poisonedScene = StashScene(
            id = "stash-scene-poisoned-pat",
            title = "Real Pat Studio Title",
            code = "MIH-19337",
            studioId = "stash-studio-pat-99",
            studioName = "Unknown Sub Studio",
            coverUrl = "https://stashdb.org/images/poisoned-pat-cover",
            femalePerformers = listOf(
                StashPerformer(
                    id = "stash-perf-poisoned-1",
                    name = "Poisoned Performer",
                    imageUrl = "https://stashdb.org/images/poisoned-perf-1",
                    isJavStash = true
                )
            ),
            allPerformers = listOf(
                StashPerformer(
                    id = "stash-perf-poisoned-1",
                    name = "Poisoned Performer",
                    imageUrl = "https://stashdb.org/images/poisoned-perf-1",
                    isJavStash = true
                )
            ),
            isJavStash = true
        )
        val poisonedLink = LinkEntity(
            id = "link-poisoned-pat",
            stashDbId = poisonedScene.id,
            title = poisonedScene.title,
            coverImage = poisonedScene.coverUrl.orEmpty(),
            aspectRatio = "JAV"
        )

        assertTrue(com.example.network.StashDbApiService.isExplicitlyNonJavSource(poisonedScene))
        assertFalse(com.example.network.StashDbApiService.isJavScene(poisonedScene))
        assertFalse(com.example.ui.screens.SavedSceneSortEngine.isStrictJavScene(poisonedScene, poisonedLink))

        val normalizedHealed = com.example.ui.screens.SavedSceneSortEngine.normalizeSavedScene(poisonedScene, poisonedLink)
        assertFalse(normalizedHealed.isJavStash)
        assertFalse(normalizedHealed.femalePerformers.first().isJavStash)
        assertEquals(
            "Real Pat Studio Title",
            com.example.ui.screens.SavedSceneSortEngine.resolveDisplayedCardTitle(normalizedHealed)
        )
        assertTrue(
            com.example.ui.screens.SavedSceneSortEngine.sortAndFilterSavedScenes(
                savedScenes = listOf(poisonedScene),
                allLinks = listOf(poisonedLink),
                sortOption = com.example.ui.screens.SavedSceneSortOption.JAV_ONLY
            ).isEmpty()
        )

        val detailsHealed = com.example.ui.screens.sanitizeDetailsScene(poisonedScene)
        assertFalse(detailsHealed.isJavStash)
        assertFalse(detailsHealed.femalePerformers.first().isJavStash)

        // Clicking performer / studio even on a stale poisoned scene routes to StashDB (isJavStash == false)
        viewModel.openHomeCatalogActor(poisonedScene, poisonedScene.femalePerformers.first())
        val actorNav = viewModel.screenState.value as com.example.ui.ScreenState.HomeActor
        assertFalse("Poisoned StashDB performer must route to StashDB, not JAVStash", actorNav.performer.isJavStash)

        viewModel.openHomeCatalogStudio(poisonedScene)
        val studioNav = viewModel.screenState.value as com.example.ui.ScreenState.HomeStudio
        assertFalse("Poisoned StashDB studio must route to StashDB, not JAVStash", studioNav.isJavStash)

        // Genuine JAVStash scene still routes to JAVStash
        val genuineJavScene = StashScene(
            id = "javstash-scene-1",
            title = "SONE-456",
            code = "SONE-456",
            studioId = "jav-studio-1",
            studioName = "S1 NO.1 STYLE",
            coverUrl = "https://javstash.org/images/sone-456",
            femalePerformers = listOf(
                StashPerformer(
                    id = "jav-perf-1",
                    name = "Riri Nanatsumori",
                    imageUrl = "https://javstash.org/images/perf-1",
                    isJavStash = true
                )
            ),
            isJavStash = true
        )
        viewModel.openHomeCatalogActor(genuineJavScene, genuineJavScene.femalePerformers.first())
        val javActorNav = viewModel.screenState.value as com.example.ui.ScreenState.HomeActor
        assertTrue(javActorNav.performer.isJavStash)

        viewModel.openHomeCatalogStudio(genuineJavScene)
        val javStudioNav = viewModel.screenState.value as com.example.ui.ScreenState.HomeStudio
        assertTrue(javStudioNav.isJavStash)

        // Persisting poisoned saved JSON + JAV LinkEntity and reloading ViewModel heals disk state automatically
        withContext(Dispatchers.IO) {
            db.linkDao().insertLink(poisonedLink)
        }
        val prefs = app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE)
        val existingArr = org.json.JSONArray(prefs.getString("saved_catalog_scenes_v1", "[]") ?: "[]")
        existingArr.put(
            org.json.JSONObject().apply {
                put("id", poisonedScene.id)
                put("title", poisonedScene.title)
                put("code", poisonedScene.code)
                put("studioId", poisonedScene.studioId)
                put("studioName", poisonedScene.studioName)
                put("coverUrl", poisonedScene.coverUrl)
                put("isJavStash", true)
            }
        )
        prefs.edit().putString("saved_catalog_scenes_v1", existingArr.toString()).commit()

        val reloadedVm = MainViewModel(app)
        waitUntil {
            reloadedVm.savedCatalogScenes.value.any { it.id == poisonedScene.id } &&
                db.linkDao().getAllLinks().first().firstOrNull { it.id == poisonedLink.id }?.aspectRatio == "16:9"
        }
        val reloadedScene = reloadedVm.savedCatalogScenes.value.first { it.id == poisonedScene.id }
        assertFalse("Disk-persisted poisoned scene should self-heal to isJavStash=false on load", reloadedScene.isJavStash)
    }

    private suspend fun waitUntil(timeoutMs: Long = 8000L, condition: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            kotlinx.coroutines.delay(50L)
        }
        ShadowLooper.idleMainLooper()
        assertTrue("Timed out waiting for condition", condition())
    }
}
