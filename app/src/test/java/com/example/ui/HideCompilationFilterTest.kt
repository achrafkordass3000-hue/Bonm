package com.example.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.NotificationEntity
import com.example.data.local.entity.PendingUpcomingReleaseEntity
import com.example.data.local.entity.SavedCatalogBaselineEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.serializeStashSceneForNotification
import com.example.data.repository.GoonyRepository
import com.example.data.util.PendingSystemNotification
import com.example.network.StashScene
import com.example.network.StashSceneLink
import com.example.notifications.NotificationSyncEngine
import com.example.ui.components.SettingsFilterSection
import com.example.ui.theme.GVJVaultTheme
import com.example.util.CloudBackupCodec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HideCompilationFilterTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun defaultSettings_hasHideStashCompilationsDisabled() {
        assertFalse(SettingsEntity().hideStashCompilations)
    }

    @Test
    fun stashDbCompilationTitleMatcher_matchesTitleWordOnlyAndOnlyOnStashDb() {
        // Matches word Compilation / Compilations in title or rawTitle for StashDB scenes
        assertTrue(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(id = "s1", title = "Summer Compilation 2026")
            )
        )
        assertTrue(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(id = "s2", title = "Best Compilations Vol. 4")
            )
        )
        assertTrue(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(id = "s3", title = "[compilation] Spotlight")
            )
        )
        assertTrue(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(id = "s4", title = "Localized Title", rawTitle = "Original Compilation Mix")
            )
        )

        // Title-only strictness: ignores tags, details, Anthology/Best Of/Omnibus, or substring words
        assertFalse(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(
                    id = "s5",
                    title = "Normal Studio Release",
                    tagNames = listOf("Compilation"),
                    details = "Includes compilation clips and best of anthology"
                )
            )
        )
        assertFalse(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(id = "s6", title = "The Best Of Anthology Omnibus")
            )
        )
        assertFalse(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(id = "s7", title = "Decompilation Story")
            )
        )

        // Source-isolation: ignores JAVStash, SexMex, PornHub, and xHamster even with Compilation in title
        assertFalse(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(id = "j1", title = "JAV Compilation", isJavStash = true)
            )
        )
        assertFalse(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(
                    id = "https://sexmex.xxx/tour/updates/Test.html",
                    title = "SexMex Compilation",
                    studioId = "sexmex",
                    studioName = "SexMex"
                )
            )
        )
        assertFalse(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(
                    id = "ph_1234",
                    title = "PornHub Compilation",
                    studioId = "pornhub",
                    studioName = "PornHub",
                    sceneUrls = listOf(StashSceneLink(url = "https://www.pornhub.com/view_video.php?viewkey=abc", type = "PornHub"))
                )
            )
        )
        assertFalse(
            StashDbApiServiceIsStashDbCompilation(
                StashScene(
                    id = "xh_1234",
                    title = "xHamster Compilation",
                    studioId = "xhamster",
                    studioName = "xHamster"
                )
            )
        )
    }

    @Test
    fun notificationAndPendingMatchers_respectStashDbSourceAndTitleOnly() {
        val stashCompNotif = NotificationEntity(
            id = "n1",
            sceneId = "sc-1",
            sceneTitle = "Winter Compilation",
            sourceType = "ACTOR",
            sourceId = "act-1",
            sourceName = "Jane",
            isJavStash = false
        )
        val stashRawTitleCompNotif = NotificationEntity(
            id = "n2",
            sceneId = "sc-2",
            sceneTitle = "Clean Display Title",
            sourceType = "STUDIO",
            sourceId = "st-1",
            sourceName = "Studio A",
            isJavStash = false,
            sceneJson = serializeStashSceneForNotification(
                StashScene(
                    id = "sc-2",
                    title = "Clean Display Title",
                    rawTitle = "Raw Title Compilation"
                )
            )
        )
        val stashNormalNotif = NotificationEntity(
            id = "n3",
            sceneId = "sc-3",
            sceneTitle = "Anthology Special",
            sourceType = "ACTOR",
            sourceId = "act-1",
            sourceName = "Jane",
            isJavStash = false
        )
        val javCompNotif = NotificationEntity(
            id = "n4",
            sceneId = "sc-4",
            sceneTitle = "JAV Compilation",
            sourceType = "ACTOR",
            sourceId = "act-2",
            sourceName = "Yui",
            isJavStash = true
        )
        val phCatalogueCompNotif = NotificationEntity(
            id = "n5",
            sceneId = "ph_5",
            sceneTitle = "My Compilation",
            sourceType = "CATALOGUE",
            sourceId = "ph_cat_1",
            sourceName = "Model"
        )

        assertTrue(com.example.network.StashDbApiService.isStashDbCompilationTitleNotification(stashCompNotif))
        assertTrue(com.example.network.StashDbApiService.isStashDbCompilationTitleNotification(stashRawTitleCompNotif))
        assertFalse(com.example.network.StashDbApiService.isStashDbCompilationTitleNotification(stashNormalNotif))
        assertFalse(com.example.network.StashDbApiService.isStashDbCompilationTitleNotification(javCompNotif))
        assertFalse(com.example.network.StashDbApiService.isStashDbCompilationTitleNotification(phCatalogueCompNotif))
    }

    @Test
    fun notificationSyncEngine_skipsStashDbCompilationsWhenHideCompilationEnabled() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = GoonyRepository(db)
            val actor = ActorEntity(
                id = "actor_uuid_1",
                name = "Test Actress",
                stashDbId = "11111111-1111-1111-1111-111111111111",
                isJavStash = false
            )
            repo.insertActor(actor)
            val sourceKey = NotificationSyncEngine.actorBaselineKey(actor)
            repo.upsertBaseline(
                SavedCatalogBaselineEntity(
                    sourceKey = sourceKey,
                    sourceType = "ACTOR",
                    sourceName = actor.name,
                    knownSceneIds = listOf("old-scene"),
                    isBaselineInitialized = true,
                    updatedAt = 1L
                )
            )

            val pendingAlerts = mutableListOf<PendingSystemNotification>()
            val todayKey = 20261210
            val fetched = listOf(
                StashScene(
                    id = "comp-today",
                    title = "Holiday Compilation Special",
                    date = "2026-12-10"
                ),
                StashScene(
                    id = "comp-future",
                    title = "Upcoming Compilations Pack",
                    date = "2026-12-20"
                ),
                StashScene(
                    id = "normal-today",
                    title = "Solo Feature Scene",
                    date = "2026-12-10"
                )
            )

            val inserted = NotificationSyncEngine.processFetchedScenesForSavedSource(
                context = context,
                repository = repo,
                settings = SettingsEntity(hideStashCompilations = true),
                sourceKey = sourceKey,
                sourceType = "ACTOR",
                sourceId = actor.stashDbId!!,
                sourceName = actor.name,
                sourceImageUrl = "",
                isJavStash = false,
                fetchedScenes = fetched,
                pendingAlertsOut = pendingAlerts,
                todayDateKey = todayKey
            )

            assertEquals(1, inserted)
            assertEquals(1, pendingAlerts.size)
            assertEquals("normal-today", pendingAlerts.first().notification.sceneId)
            val storedNotifs = repo.getAllNotificationsOnce()
            assertEquals(listOf("normal-today"), storedNotifs.map { it.sceneId })
            val queuedUpcoming = repo.getPendingUpcomingBySourceKey(sourceKey)
            assertTrue(queuedUpcoming.isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun notificationSyncEngine_promoteDueUpcoming_cancelsQueuedCompilationWhenEnabled() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = GoonyRepository(db)
            val actor = ActorEntity(
                id = "actor_uuid_2",
                name = "Test Performer",
                stashDbId = "22222222-2222-2222-2222-222222222222",
                isJavStash = false
            )
            repo.insertActor(actor)
            val sourceKey = NotificationSyncEngine.actorBaselineKey(actor)
            repo.upsertAllPendingUpcoming(
                listOf(
                    PendingUpcomingReleaseEntity(
                        id = "ACTOR_test_performer_comp_due",
                        sourceKey = sourceKey,
                        sourceType = "ACTOR",
                        sourceId = actor.stashDbId!!,
                        sourceName = actor.name,
                        sceneId = "comp_due",
                        sceneTitle = "Best Of 2026 Compilation",
                        sceneDate = "2026-12-10",
                        releaseDateKey = 20261210,
                        isJavStash = false
                    ),
                    PendingUpcomingReleaseEntity(
                        id = "ACTOR_test_performer_norm_due",
                        sourceKey = sourceKey,
                        sourceType = "ACTOR",
                        sourceId = actor.stashDbId!!,
                        sourceName = actor.name,
                        sceneId = "norm_due",
                        sceneTitle = "Regular New Scene",
                        sceneDate = "2026-12-10",
                        releaseDateKey = 20261210,
                        isJavStash = false
                    )
                )
            )

            val pendingAlerts = mutableListOf<PendingSystemNotification>()
            val promoted = NotificationSyncEngine.promoteDueUpcomingReleases(
                context = context,
                repository = repo,
                settings = SettingsEntity(hideStashCompilations = true),
                todayDateKey = 20261210,
                pendingAlertsOut = pendingAlerts
            )

            assertEquals(1, promoted)
            assertEquals(listOf("norm_due"), pendingAlerts.map { it.notification.sceneId })
            assertTrue(repo.getPendingUpcomingBySourceKey(sourceKey).isEmpty())
            assertEquals(listOf("norm_due"), repo.getAllNotificationsOnce().map { it.sceneId })
        } finally {
            db.close()
        }
    }

    @Test
    fun cloudBackupCodec_roundTripsHideStashCompilationsFlag() {
        val enabledResult = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = SettingsEntity(hideStashCompilations = true),
            compress = false
        )
        val decodedEnabled = CloudBackupCodec.decode(enabledResult.payload).getOrNull()
        assertNotNull(decodedEnabled)
        assertTrue(decodedEnabled!!.settings!!.hideStashCompilations)

        val defaultResult = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = SettingsEntity(hideStashCompilations = false),
            compress = false
        )
        val decodedDefault = CloudBackupCodec.decode(defaultResult.payload).getOrNull()
        assertNotNull(decodedDefault)
        assertFalse(decodedDefault!!.settings!!.hideStashCompilations)
    }

    @Test
    fun settingsFilterSection_rendersHideCompilationSwitchAndInvokesCallback() {
        var hideCompState = false
        composeTestRule.setContent {
            var checked by androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(false)
            }
            GVJVaultTheme {
                SettingsFilterSection(
                    enableStudioFilter = true,
                    onEnableStudioFilterChange = {},
                    blockMalePerformers = true,
                    onBlockMalePerformersChange = {},
                    hideStashCompilations = checked,
                    onHideStashCompilationsChange = {
                        checked = it
                        hideCompState = it
                    },
                    blockedStudioNames = emptyList(),
                    onUnblockStudio = {},
                    onClearAll = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Hide Compilation").assertIsDisplayed()
        composeTestRule.onNodeWithTag("hide_compilation_switch")
            .assertIsDisplayed()
            .assertIsOff()
            .performClick()
        composeTestRule.waitForIdle()

        assertTrue(hideCompState)
        composeTestRule.onNodeWithTag("hide_compilation_switch").assertIsOn()
    }

    @Test
    fun mainViewModel_updateSettingsTransform_persistsHideStashCompilations() {
        val app = context.applicationContext as android.app.Application
        val vm = MainViewModel(app)
        val db = AppDatabase.getInstance(app)

        vm.updateSettings { it.copy(hideStashCompilations = true) }

        val deadline = System.currentTimeMillis() + 5000L
        while (!vm.settings.value.hideStashCompilations && System.currentTimeMillis() < deadline) {
            Thread.sleep(25L)
        }
        assertTrue(vm.settings.value.hideStashCompilations)

        var persisted = false
        val dbDeadline = System.currentTimeMillis() + 5000L
        while (!persisted && System.currentTimeMillis() < dbDeadline) {
            persisted = kotlinx.coroutines.runBlocking {
                db.settingsDao().getSettingsOnce()?.hideStashCompilations == true
            }
            if (!persisted) Thread.sleep(25L)
        }
        assertTrue(persisted)

        vm.updateSettings { it.copy(hideStashCompilations = false) }
        val resetDeadline = System.currentTimeMillis() + 5000L
        while (vm.settings.value.hideStashCompilations && System.currentTimeMillis() < resetDeadline) {
            Thread.sleep(25L)
        }
        assertFalse(vm.settings.value.hideStashCompilations)
    }

    @Test
    fun blockedStudiosCard_hasFixedHeightAndScrollsInternally() {
        val sampleStudios = (1..20).map { "Studio $it" }
        var unblockedName: String? = null
        val studiosState = androidx.compose.runtime.mutableStateOf<List<String>>(emptyList())

        composeTestRule.setContent {
            GVJVaultTheme {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    SettingsFilterSection(
                        enableStudioFilter = true,
                        onEnableStudioFilterChange = {},
                        blockMalePerformers = true,
                        onBlockMalePerformersChange = {},
                        hideStashCompilations = false,
                        onHideStashCompilationsChange = {},
                        blockedStudioNames = studiosState.value,
                        onUnblockStudio = { unblockedName = it },
                        onClearAll = {}
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        // 0 studios -> 300.dp fixed height + centered empty state
        composeTestRule.onNodeWithTag("blocked_studios_card")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsEqualTo(300.dp)
        composeTestRule.onNodeWithTag("blocked_studios_empty_state").assertIsDisplayed()

        // 1 studio -> still 300.dp fixed height
        composeTestRule.runOnUiThread {
            studiosState.value = listOf("Studio 1")
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("blocked_studios_card")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsEqualTo(300.dp)

        // 20 studios -> still 300.dp fixed height + scrollable inside card
        composeTestRule.runOnUiThread {
            studiosState.value = sampleStudios
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("blocked_studios_card")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsEqualTo(300.dp)

        composeTestRule.onNodeWithTag("blocked_studios_list")
            .assertIsDisplayed()
            .performScrollToIndex(19)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("unblock_studio_button_Studio 20")
            .assertIsDisplayed()
            .performClick()
        assertEquals("Studio 20", unblockedName)
    }

    private fun StashDbApiServiceIsStashDbCompilation(scene: StashScene): Boolean {
        return com.example.network.StashDbApiService.isStashDbCompilationTitleScene(scene)
    }
}
