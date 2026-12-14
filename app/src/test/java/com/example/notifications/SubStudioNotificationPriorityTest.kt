package com.example.notifications

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.NotificationEntity
import com.example.data.local.entity.PendingUpcomingReleaseEntity
import com.example.data.local.entity.SavedCatalogBaselineEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.StudioEntity
import com.example.data.local.entity.serializeStashSceneForNotification
import com.example.data.repository.GoonyRepository
import com.example.data.util.PendingSystemNotification
import com.example.network.StashPerformer
import com.example.network.StashScene
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SubStudioNotificationPriorityTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: GoonyRepository

    private val parentId = "11111111-1111-1111-1111-111111111111"
    private val childId = "22222222-2222-2222-2222-222222222222"
    private val actorId = "33333333-3333-3333-3333-333333333333"

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("background_notif_sync_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = GoonyRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun sourcePriorityRank_ordersActorAboveSubStudioAboveParentStudio() {
        val actorRank = NotificationSyncEngine.sourcePriorityRank(
            sourceType = "ACTOR",
            sourceId = actorId,
            sourceName = "Jane Doe"
        )
        val subStudioRank = NotificationSyncEngine.sourcePriorityRank(
            sourceType = "STUDIO",
            sourceId = childId,
            sourceName = "Brazzers Exxtra",
            studioId = childId,
            studioName = "Brazzers Exxtra"
        )
        val parentStudioRank = NotificationSyncEngine.sourcePriorityRank(
            sourceType = "STUDIO",
            sourceId = parentId,
            sourceName = "Brazzers",
            studioId = childId,
            studioName = "Brazzers Exxtra"
        )

        assertTrue(actorRank > subStudioRank)
        assertTrue(subStudioRank > parentStudioRank)
        assertEquals(4, actorRank)
        assertEquals(2, subStudioRank)
        assertEquals(1, parentStudioRank)
    }

    @Test
    fun subStudioOverridesParentStudioEvenWhenParentSyncsFirst() = runTest {
        val todayKey = 20261211
        val parentStudio = StudioEntity(
            id = "local-parent",
            stashDbId = parentId,
            name = "Brazzers",
            logoUrl = "https://cdn.example.com/brazzers.png",
            logoBgColor = "#111111",
            isJavStash = false
        )
        val childStudio = StudioEntity(
            id = "local-child",
            stashDbId = childId,
            name = "Brazzers Exxtra",
            logoUrl = "https://cdn.example.com/exxtra.png",
            logoBgColor = "#FF5500",
            isJavStash = false
        )
        repository.insertStudios(listOf(parentStudio, childStudio))

        val parentKey = NotificationSyncEngine.studioBaselineKey(parentStudio.name)
        val childKey = NotificationSyncEngine.studioBaselineKey(childStudio.name)
        repository.upsertBaseline(
            SavedCatalogBaselineEntity(
                sourceKey = parentKey,
                sourceType = "STUDIO",
                sourceName = parentStudio.name,
                knownSceneIds = listOf("old-1"),
                isBaselineInitialized = true
            )
        )
        repository.upsertBaseline(
            SavedCatalogBaselineEntity(
                sourceKey = childKey,
                sourceType = "STUDIO",
                sourceName = childStudio.name,
                knownSceneIds = listOf("old-2"),
                isBaselineInitialized = true
            )
        )

        val scene = StashScene(
            id = "scene-sub-1",
            title = "Sub Studio Release",
            date = "2026-12-11",
            studioId = childId,
            studioName = "Brazzers Exxtra",
            studioLogo = "https://cdn.example.com/exxtra.png",
            parentStudioId = parentId,
            parentStudioName = "Brazzers",
            isJavStash = false
        )

        val pendingAlerts = mutableListOf<PendingSystemNotification>()
        // Simulate worst-case: Parent runs without savedStudios first, then Child runs
        NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = context,
            repository = repository,
            settings = SettingsEntity(),
            sourceKey = parentKey,
            sourceType = "STUDIO",
            sourceId = parentId,
            sourceName = parentStudio.name,
            sourceImageUrl = parentStudio.logoUrl.orEmpty(),
            isJavStash = false,
            fetchedScenes = listOf(scene),
            studioBgColorHex = parentStudio.logoBgColor,
            pendingAlertsOut = pendingAlerts,
            todayDateKey = todayKey,
            savedStudios = emptyList()
        )
        NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = context,
            repository = repository,
            settings = SettingsEntity(),
            sourceKey = childKey,
            sourceType = "STUDIO",
            sourceId = childId,
            sourceName = childStudio.name,
            sourceImageUrl = childStudio.logoUrl.orEmpty(),
            isJavStash = false,
            fetchedScenes = listOf(scene),
            studioBgColorHex = childStudio.logoBgColor,
            pendingAlertsOut = pendingAlerts,
            todayDateKey = todayKey,
            savedStudios = listOf(parentStudio, childStudio)
        )

        val stored = repository.getNotificationsBySceneId("scene-sub-1")
        assertEquals(1, stored.size)
        assertEquals("Brazzers Exxtra", stored.first().sourceName)
        assertEquals(childId, stored.first().sourceId)
        assertEquals("https://cdn.example.com/exxtra.png", stored.first().sourceImageUrl)

        val winnerOsAlert = pendingAlerts.maxByOrNull { NotificationSyncEngine.sourcePriorityRank(it.notification) }
        assertNotNull(winnerOsAlert)
        assertEquals("Brazzers Exxtra", winnerOsAlert!!.notification.sourceName)
        assertEquals("#FF5500", winnerOsAlert.studioBgColorHex)
    }

    @Test
    fun parentStudioSyncProactivelyAttributesToFollowedJavStashSubStudio() = runTest {
        val todayKey = 20261211
        val parentStudio = StudioEntity(
            id = "jav-parent",
            stashDbId = parentId,
            name = "SOD",
            logoUrl = "https://cdn.example.com/sod.png",
            logoBgColor = "#000000",
            isJavStash = true
        )
        val childStudio = StudioEntity(
            id = "jav-child",
            stashDbId = childId,
            name = "SOD Create",
            logoUrl = "https://cdn.example.com/sod-create.png",
            logoBgColor = "#0088FF",
            isJavStash = true
        )
        repository.insertStudios(listOf(parentStudio, childStudio))

        val parentKey = NotificationSyncEngine.studioBaselineKey(parentStudio.name)
        repository.upsertBaseline(
            SavedCatalogBaselineEntity(
                sourceKey = parentKey,
                sourceType = "STUDIO",
                sourceName = parentStudio.name,
                knownSceneIds = listOf("jav-old"),
                isBaselineInitialized = true
            )
        )

        val javScene = StashScene(
            id = "jav-scene-1",
            title = "JAV Sub Release",
            date = "2026-12-11",
            studioId = childId,
            studioName = "SOD Create",
            studioLogo = "https://cdn.example.com/sod-create.png",
            parentStudioId = parentId,
            parentStudioName = "SOD",
            isJavStash = true
        )

        val pendingAlerts = mutableListOf<PendingSystemNotification>()
        val inserted = NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = context,
            repository = repository,
            settings = SettingsEntity(),
            sourceKey = parentKey,
            sourceType = "STUDIO",
            sourceId = parentId,
            sourceName = parentStudio.name,
            sourceImageUrl = parentStudio.logoUrl.orEmpty(),
            isJavStash = true,
            fetchedScenes = listOf(javScene),
            studioBgColorHex = parentStudio.logoBgColor,
            pendingAlertsOut = pendingAlerts,
            todayDateKey = todayKey,
            savedStudios = listOf(parentStudio, childStudio)
        )

        assertEquals(1, inserted)
        val stored = repository.getNotificationsBySceneId("jav-scene-1")
        assertEquals(1, stored.size)
        assertEquals("SOD Create", stored.first().sourceName)
        assertEquals("https://cdn.example.com/sod-create.png", stored.first().sourceImageUrl)
        assertEquals(1, pendingAlerts.size)
        assertEquals("SOD Create", pendingAlerts.first().notification.sourceName)
        assertEquals("#0088FF", pendingAlerts.first().studioBgColorHex)
    }

    @Test
    fun followedActorRetainsPriorityOverSubStudioAndParentStudio() = runTest {
        val todayKey = 20261211
        val actor = ActorEntity(
            id = "local-actor",
            stashDbId = actorId,
            name = "Jane Doe",
            imageUrl = "https://cdn.example.com/jane.jpg",
            isJavStash = false
        )
        val childStudio = StudioEntity(
            id = "local-child",
            stashDbId = childId,
            name = "Brazzers Exxtra",
            logoUrl = "https://cdn.example.com/exxtra.png",
            isJavStash = false
        )
        repository.insertActor(actor)
        repository.insertStudio(childStudio)

        val actorKey = NotificationSyncEngine.actorBaselineKey(actor)
        val childKey = NotificationSyncEngine.studioBaselineKey(childStudio.name)
        repository.upsertBaseline(
            SavedCatalogBaselineEntity(actorKey, "ACTOR", actor.name, listOf("old-a"), true)
        )
        repository.upsertBaseline(
            SavedCatalogBaselineEntity(childKey, "STUDIO", childStudio.name, listOf("old-c"), true)
        )

        val scene = StashScene(
            id = "scene-shared-1",
            title = "Shared Actress Scene",
            date = "2026-12-11",
            studioId = childId,
            studioName = "Brazzers Exxtra",
            studioLogo = "https://cdn.example.com/exxtra.png",
            parentStudioId = parentId,
            parentStudioName = "Brazzers",
            femalePerformers = listOf(
                StashPerformer(id = actorId, name = "Jane Doe", imageUrl = "https://cdn.example.com/jane.jpg")
            ),
            allPerformers = listOf(
                StashPerformer(id = actorId, name = "Jane Doe", imageUrl = "https://cdn.example.com/jane.jpg")
            ),
            isJavStash = false
        )

        // Sub-studio arrives first, then followed Actor arrives and must still win
        NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = context,
            repository = repository,
            settings = SettingsEntity(),
            sourceKey = childKey,
            sourceType = "STUDIO",
            sourceId = childId,
            sourceName = childStudio.name,
            sourceImageUrl = childStudio.logoUrl.orEmpty(),
            isJavStash = false,
            fetchedScenes = listOf(scene),
            todayDateKey = todayKey,
            savedStudios = listOf(childStudio)
        )
        NotificationSyncEngine.processFetchedScenesForSavedSource(
            context = context,
            repository = repository,
            settings = SettingsEntity(),
            sourceKey = actorKey,
            sourceType = "ACTOR",
            sourceId = actorId,
            sourceName = actor.name,
            sourceImageUrl = actor.imageUrl.orEmpty(),
            isJavStash = false,
            fetchedScenes = listOf(scene),
            todayDateKey = todayKey
        )

        val stored = repository.getNotificationsBySceneId("scene-shared-1")
        assertEquals(1, stored.size)
        assertEquals("ACTOR", stored.first().sourceType)
        assertEquals("Jane Doe", stored.first().sourceName)
    }

    @Test
    fun promoteDueUpcomingReleases_prefersAndUpgradesToFollowedSubStudio() = runTest {
        val todayKey = 20261211
        val parentStudio = StudioEntity(
            id = "local-parent",
            stashDbId = parentId,
            name = "Brazzers",
            logoUrl = "https://cdn.example.com/brazzers.png",
            logoBgColor = "#111111",
            isJavStash = false
        )
        val childStudio = StudioEntity(
            id = "local-child",
            stashDbId = childId,
            name = "Brazzers Exxtra",
            logoUrl = "https://cdn.example.com/exxtra.png",
            logoBgColor = "#22CC88",
            isJavStash = false
        )
        repository.insertStudios(listOf(parentStudio, childStudio))

        val parentKey = NotificationSyncEngine.studioBaselineKey(parentStudio.name)
        val scene = StashScene(
            id = "upcoming-sub-1",
            title = "Scheduled Sub Scene",
            date = "2026-12-11",
            studioId = childId,
            studioName = "Brazzers Exxtra",
            studioLogo = "https://cdn.example.com/exxtra.png",
            parentStudioId = parentId,
            parentStudioName = "Brazzers",
            isJavStash = false
        )

        // Only Parent queued the upcoming item, while Child is also followed -> must promote as Child
        repository.upsertAllPendingUpcoming(
            listOf(
                PendingUpcomingReleaseEntity(
                    id = "STUDIO_brazzers_upcoming-sub-1",
                    sourceKey = parentKey,
                    sourceType = "STUDIO",
                    sourceId = parentId,
                    sourceName = parentStudio.name,
                    sourceImageUrl = parentStudio.logoUrl.orEmpty(),
                    sceneId = "upcoming-sub-1",
                    sceneTitle = scene.title,
                    sceneDate = scene.date,
                    releaseDateKey = todayKey,
                    studioId = childId,
                    studioName = childStudio.name,
                    studioLogo = childStudio.logoUrl,
                    isJavStash = false,
                    studioBgColorHex = parentStudio.logoBgColor,
                    sceneJson = serializeStashSceneForNotification(scene)
                )
            )
        )

        val pendingAlerts = mutableListOf<PendingSystemNotification>()
        val promoted = NotificationSyncEngine.promoteDueUpcomingReleases(
            context = context,
            repository = repository,
            settings = SettingsEntity(),
            todayDateKey = todayKey,
            pendingAlertsOut = pendingAlerts
        )

        assertEquals(1, promoted)
        assertEquals(1, pendingAlerts.size)
        assertEquals("Brazzers Exxtra", pendingAlerts.first().notification.sourceName)
        assertEquals(childId, pendingAlerts.first().notification.sourceId)
        assertEquals("https://cdn.example.com/exxtra.png", pendingAlerts.first().notification.sourceImageUrl)
        assertEquals("#22CC88", pendingAlerts.first().studioBgColorHex)
    }

    @Test
    fun deduplicateExistingNotifications_reconcilesUnreadParentNotificationToSubStudio() = runTest {
        val parentStudio = StudioEntity(
            id = "local-parent",
            stashDbId = parentId,
            name = "Brazzers",
            logoUrl = "https://cdn.example.com/brazzers.png",
            isJavStash = false
        )
        val childStudio = StudioEntity(
            id = "local-child",
            stashDbId = childId,
            name = "Brazzers Exxtra",
            logoUrl = "https://cdn.example.com/exxtra.png",
            isJavStash = false
        )
        repository.insertStudios(listOf(parentStudio, childStudio))

        val scene = StashScene(
            id = "unread-scene-1",
            title = "Existing Unread Scene",
            date = "2026-12-10",
            studioId = childId,
            studioName = "Brazzers Exxtra",
            studioLogo = "https://cdn.example.com/exxtra.png",
            parentStudioId = parentId,
            parentStudioName = "Brazzers",
            isJavStash = false
        )
        repository.insertNotification(
            NotificationEntity(
                id = "STUDIO_brazzers_unread-scene-1",
                sceneId = "unread-scene-1",
                sceneTitle = scene.title,
                sceneDate = scene.date,
                studioId = childId,
                studioName = "Brazzers Exxtra",
                studioLogo = "https://cdn.example.com/exxtra.png",
                sourceType = "STUDIO",
                sourceId = parentId,
                sourceName = "Brazzers",
                sourceImageUrl = "https://cdn.example.com/brazzers.png",
                isJavStash = false,
                isRead = false,
                createdAt = 123_456L,
                sceneJson = serializeStashSceneForNotification(scene)
            )
        )
        // Already read notification should remain untouched
        repository.insertNotification(
            NotificationEntity(
                id = "STUDIO_brazzers_read-scene-2",
                sceneId = "read-scene-2",
                sceneTitle = "Already Read Scene",
                sceneDate = "2026-12-09",
                studioId = childId,
                studioName = "Brazzers Exxtra",
                studioLogo = "https://cdn.example.com/exxtra.png",
                sourceType = "STUDIO",
                sourceId = parentId,
                sourceName = "Brazzers",
                sourceImageUrl = "https://cdn.example.com/brazzers.png",
                isJavStash = false,
                isRead = true,
                createdAt = 120_000L,
                sceneJson = serializeStashSceneForNotification(scene.copy(id = "read-scene-2"))
            )
        )

        NotificationSyncEngine.deduplicateExistingNotificationsIfNeeded(context, repository)

        val unreadRows = repository.getNotificationsBySceneId("unread-scene-1")
        assertEquals(1, unreadRows.size)
        assertEquals("Brazzers Exxtra", unreadRows.first().sourceName)
        assertEquals(childId, unreadRows.first().sourceId)
        assertEquals("https://cdn.example.com/exxtra.png", unreadRows.first().sourceImageUrl)
        assertFalse(unreadRows.first().isRead)
        assertEquals(123_456L, unreadRows.first().createdAt)

        val readRows = repository.getNotificationsBySceneId("read-scene-2")
        assertEquals(1, readRows.size)
        assertEquals("Brazzers", readRows.first().sourceName)
        assertTrue(readRows.first().isRead)
    }
}
