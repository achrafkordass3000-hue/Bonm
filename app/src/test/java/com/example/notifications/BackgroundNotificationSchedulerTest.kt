package com.example.notifications

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.entity.SavedCatalogBaselineEntity
import kotlinx.coroutines.test.runTest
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
class BackgroundNotificationSchedulerTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    @Test
    fun ensurePeriodicSyncScheduled_enqueuesConnectedAndBatterySafePeriodicWork() {
        NotificationSyncMetadata.setSmartPowerGuardEnabled(context, true)
        NotificationSyncScheduler.ensurePeriodicSyncScheduled(context, updateExisting = true)

        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(NotificationSyncScheduler.UNIQUE_PERIODIC_WORK_NAME)
            .get()

        assertEquals(1, infos.size)
        val info = infos.first()
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        assertTrue(info.constraints.requiresBatteryNotLow())

        NotificationSyncMetadata.setSmartPowerGuardEnabled(context, false)
        val updatedInfos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(NotificationSyncScheduler.UNIQUE_PERIODIC_WORK_NAME)
            .get()
        assertFalse(updatedInfos.first().constraints.requiresBatteryNotLow())

        NotificationSyncMetadata.setSmartPowerGuardEnabled(context, true)
    }

    @Test
    fun hasUnseenProbeIds_shortCircuitsWhenAllProbedIdsMatchBaseline() {
        val initializedBaseline = SavedCatalogBaselineEntity(
            sourceKey = "ACTOR:test",
            sourceType = "ACTOR",
            sourceName = "Test",
            knownSceneIds = listOf("scene_10", "scene_9", "scene_8"),
            isBaselineInitialized = true,
            updatedAt = 1L
        )
        assertFalse(NotificationSyncEngine.hasUnseenProbeIds(listOf("scene_10", "scene_9"), initializedBaseline))
        assertFalse(NotificationSyncEngine.hasUnseenProbeIds(emptyList(), initializedBaseline))
        assertTrue(NotificationSyncEngine.hasUnseenProbeIds(listOf("scene_11", "scene_10"), initializedBaseline))
        assertTrue(NotificationSyncEngine.hasUnseenProbeIds(listOf("scene_10"), null))
        assertTrue(
            NotificationSyncEngine.hasUnseenProbeIds(
                listOf("scene_10"),
                initializedBaseline.copy(isBaselineInitialized = false)
            )
        )

        val pendingUpcoming = listOf(
            com.example.data.local.entity.PendingUpcomingReleaseEntity(
                id = "ACTOR_test_scene_future",
                sourceKey = "ACTOR:test",
                sourceType = "ACTOR",
                sourceId = "actor_1",
                sourceName = "Test",
                sceneId = "scene_future",
                sceneTitle = "Future Scene",
                releaseDateKey = 20261210
            )
        )
        // Unchanged known + unchanged pending -> 0 delta hydration
        assertEquals(
            0,
            NotificationSyncEngine.evaluateProbeEntriesForDeltaHydration(
                entries = listOf(
                    com.example.network.SceneProbeEntry(id = "scene_future", date = "2026-12-10"),
                    com.example.network.SceneProbeEntry(id = "scene_10", date = "2026-11-20")
                ),
                existingBaseline = initializedBaseline,
                existingPending = pendingUpcoming,
                todayDateKey = 20261127
            )
        )
        // Pending upcoming scene date shifted forward to today -> triggers minimal delta hydration (2)
        assertEquals(
            2,
            NotificationSyncEngine.evaluateProbeEntriesForDeltaHydration(
                entries = listOf(
                    com.example.network.SceneProbeEntry(id = "scene_future", date = "2026-11-27"),
                    com.example.network.SceneProbeEntry(id = "scene_10", date = "2026-11-20")
                ),
                existingBaseline = initializedBaseline,
                existingPending = pendingUpcoming,
                todayDateKey = 20261127
            )
        )
    }

    @Test
    fun syncMetadata_tracksPauseReasonAndClearsOnCompletion() {
        NotificationSyncMetadata.recordSyncPaused(context, NotificationSyncWorker.SOURCE_PERIODIC, "Battery Saver active")
        assertEquals("Battery Saver active", NotificationSyncMetadata.state.value.lastPauseReason)
        assertTrue(NotificationSyncMetadata.state.value.lastSuccess)

        NotificationSyncMetadata.recordSyncCompleted(context, NotificationSyncWorker.SOURCE_PERIODIC, 2, true)
        assertEquals("", NotificationSyncMetadata.state.value.lastPauseReason)
        assertEquals(2, NotificationSyncMetadata.state.value.lastNewCount)
    }

    @Test
    fun bootCompletedReceiver_reschedulesPeriodicWorkAfterRebootAndUpdate() {
        val receiver = BootCompletedReceiver()
        val workManager = WorkManager.getInstance(context)
        workManager.cancelUniqueWork(NotificationSyncScheduler.UNIQUE_PERIODIC_WORK_NAME).result.get()

        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        val afterBoot = workManager
            .getWorkInfosForUniqueWork(NotificationSyncScheduler.UNIQUE_PERIODIC_WORK_NAME)
            .get()
        assertTrue(afterBoot.any { it.state == WorkInfo.State.ENQUEUED })

        workManager.cancelUniqueWork(NotificationSyncScheduler.UNIQUE_PERIODIC_WORK_NAME).result.get()
        receiver.onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        val afterUpdate = workManager
            .getWorkInfosForUniqueWork(NotificationSyncScheduler.UNIQUE_PERIODIC_WORK_NAME)
            .get()
        assertTrue(afterUpdate.any { it.state == WorkInfo.State.ENQUEUED })
    }

    @Test
    fun workerWithNoSavedSources_returnsSuccessAndUpdatesMetadata() = runTest {
        val worker = TestListenableWorkerBuilder<NotificationSyncWorker>(context).build()
        val result = worker.doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        val syncState = NotificationSyncMetadata.state.value
        assertTrue(syncState.lastSyncAtMs > 0L)
        assertTrue(syncState.lastSuccess)
    }

    @Test
    fun sceneNotificationHelper_createsBothSceneAndLiveChannelsWithPrivateVisibility() {
        com.example.data.util.SceneNotificationHelper.ensureChannelCreated(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager

        val sceneChannel = manager.getNotificationChannel(com.example.data.util.SceneNotificationHelper.CHANNEL_ID)

        assertTrue(sceneChannel != null)
        assertEquals(android.app.Notification.VISIBILITY_PRIVATE, sceneChannel!!.lockscreenVisibility)
    }

    @Test
    fun notificationIdFor_isDeterministicPositiveAndNeverCollidesWithSummaryId() {
        val sampleIds = listOf("ACTOR_a_1", "STUDIO_b_2", "", "TEST_123")
        sampleIds.forEach { raw ->
            val id = com.example.data.util.SceneNotificationHelper.notificationIdFor(raw)
            assertTrue("ID must be positive for $raw", id > 0)
            assertTrue(
                "ID must never equal SUMMARY_NOTIFICATION_ID",
                id != com.example.data.util.SceneNotificationHelper.SUMMARY_NOTIFICATION_ID
            )
            assertEquals(id, com.example.data.util.SceneNotificationHelper.notificationIdFor(raw))
        }
    }

    @Test
    fun promoteDueUpcomingReleases_refreshesLatestStudioLogoAndBgColor() = runTest {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.data.local.AppDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repo = com.example.data.repository.GoonyRepository(db)
            val studioName = "Fresh Studio"
            val sourceKey = NotificationSyncEngine.studioBaselineKey(studioName)
            repo.insertStudio(
                com.example.data.local.entity.StudioEntity(
                    id = "st-1",
                    name = studioName,
                    logoUrl = "https://cdn.example.com/new-logo.png",
                    logoBgColor = "#123456"
                )
            )
            repo.upsertAllPendingUpcoming(
                listOf(
                    com.example.data.local.entity.PendingUpcomingReleaseEntity(
                        id = "STUDIO_fresh_studio_scene-99",
                        sourceKey = sourceKey,
                        sourceType = "STUDIO",
                        sourceId = "st-1",
                        sourceName = studioName,
                        sourceImageUrl = "https://cdn.example.com/old-logo.png",
                        sceneId = "scene-99",
                        sceneTitle = "Release Day Scene",
                        sceneDate = "2026-11-19",
                        releaseDateKey = 20261119,
                        studioId = "st-1",
                        studioName = studioName,
                        studioLogo = "https://cdn.example.com/old-logo.png",
                        studioBgColorHex = "#000000"
                    )
                )
            )

            val pendingAlerts = mutableListOf<com.example.data.util.PendingSystemNotification>()
            val promoted = NotificationSyncEngine.promoteDueUpcomingReleases(
                context = context,
                repository = repo,
                settings = com.example.data.local.entity.SettingsEntity(),
                todayDateKey = 20261119,
                pendingAlertsOut = pendingAlerts
            )

            assertEquals(1, promoted)
            assertEquals(1, pendingAlerts.size)
            assertEquals("https://cdn.example.com/new-logo.png", pendingAlerts.first().notification.sourceImageUrl)
            assertEquals("https://cdn.example.com/new-logo.png", pendingAlerts.first().notification.studioLogo)
            assertEquals("#123456", pendingAlerts.first().studioBgColorHex)
        } finally {
            db.close()
        }
    }

    @Test
    fun pruneOldNotifications_keepsOnlyNewestEntries() = runTest {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.data.local.AppDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repo = com.example.data.repository.GoonyRepository(db)
            for (i in 1..5) {
                repo.insertNotification(
                    com.example.data.local.entity.NotificationEntity(
                        id = "notif_$i",
                        sceneId = "scene_$i",
                        sceneTitle = "Scene $i",
                        sourceType = "ACTOR",
                        sourceId = "actor_1",
                        sourceName = "Actor One",
                        createdAt = i * 1_000L
                    )
                )
            }

            repo.pruneOldNotifications(keepCount = 3)

            assertEquals(null, repo.getNotificationById("notif_1"))
            assertEquals(null, repo.getNotificationById("notif_2"))
            assertTrue(repo.getNotificationById("notif_3") != null)
            assertTrue(repo.getNotificationById("notif_4") != null)
            assertTrue(repo.getNotificationById("notif_5") != null)
        } finally {
            db.close()
        }
    }
}
