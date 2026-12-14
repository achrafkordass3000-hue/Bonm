package com.example.downloads

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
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
import com.example.data.local.entity.DownloadEntity
import com.example.data.local.entity.DownloadSourceType
import com.example.data.local.entity.DownloadStatus
import com.example.network.StashScene
import com.example.ui.MainViewModel
import com.example.ui.components.DownloadQualityPickerContent
import com.example.ui.screens.DownloadsScreen
import com.example.ui.theme.GVJVaultTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DownloadAuditRegressionTest {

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
        app.getSharedPreferences("downloads_duration_cache_v1", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        val db = AppDatabase.getInstance(app)
        runBlocking(Dispatchers.IO) {
            db.clearAllTables()
        }
    }

    @Test
    fun downloadDao_atomicGuardsPreventPausedOrDeletedOverwrites() = runBlocking(Dispatchers.IO) {
        val dao = AppDatabase.getInstance(app).downloadDao()
        val activeItem = DownloadEntity(
            id = "dl-guard-1",
            sceneId = "scene-guard-1",
            title = "Guard Test Scene",
            status = DownloadStatus.RESOLVING_DEBRID,
            statusDetail = "Resolving...",
            downloadedBytes = 1024L,
            totalBytes = 4096L,
            progressPercent = 25
        )
        dao.upsert(activeItem)

        // While RESOLVING_DEBRID, guarded debrid status and in-flight transitions succeed
        assertEquals(1, dao.updateDebridStatusDetailIfResolving("dl-guard-1", "Waiting for debrid..."))
        assertEquals(1, dao.updateInFlightStatus("dl-guard-1", DownloadStatus.DOWNLOADING, "Downloading..."))

        // Pause the download concurrently; worker must NOT be able to mark it failed or completed
        dao.updateStatus("dl-guard-1", DownloadStatus.PAUSED, "Paused")
        assertEquals(0, dao.updateDebridStatusDetailIfResolving("dl-guard-1", "Stale cloud status"))
        assertEquals(0, dao.updateInFlightStatus("dl-guard-1", DownloadStatus.DOWNLOADING, "Stale overwrite"))
        assertEquals(0, dao.markFailedIfActive("dl-guard-1", "Socket closed by pause"))
        assertEquals(0, dao.markCompletedIfActive("dl-guard-1", "/tmp/stale.mp4", 4096L, "video/mp4"))

        val afterPause = dao.getById("dl-guard-1")
        assertNotNull(afterPause)
        assertEquals(DownloadStatus.PAUSED, afterPause?.status)
        assertNull(afterPause?.errorMessage)

        // Active completion succeeds cleanly when status is DOWNLOADING
        dao.updateStatus("dl-guard-1", DownloadStatus.DOWNLOADING, "Downloading...")
        assertEquals(1, dao.markCompletedIfActive("dl-guard-1", "/tmp/final.mkv", 8192L, "video/x-matroska"))
        val completed = dao.getById("dl-guard-1")
        assertEquals(DownloadStatus.COMPLETED, completed?.status)
        assertEquals(100, completed?.progressPercent)
        assertEquals("/tmp/final.mkv", completed?.localFilePath)

        // Once COMPLETED, deleting or marking failed via active guards is ignored
        assertEquals(0, dao.markFailedIfActive("dl-guard-1", "Late error"))
        assertEquals(DownloadStatus.COMPLETED, dao.getById("dl-guard-1")?.status)
    }

    @Test
    fun downloadDao_requeueClearsStaleLocalPathAndOptionallyResetsProgress() = runBlocking(Dispatchers.IO) {
        val dao = AppDatabase.getInstance(app).downloadDao()
        val completedMissing = DownloadEntity(
            id = "dl-requeue-1",
            sceneId = "scene-requeue-1",
            title = "Missing File Scene",
            status = DownloadStatus.COMPLETED,
            downloadedBytes = 10_000L,
            totalBytes = 10_000L,
            progressPercent = 100,
            localFilePath = "/nonexistent/offline.mp4",
            tempFilePath = "/nonexistent/offline.part"
        )
        dao.upsert(completedMissing)

        // Keep partial progress when part file still exists
        dao.requeue(id = "dl-requeue-1", queueOrder = 5L, resetProgress = false)
        val preserved = dao.getById("dl-requeue-1")!!
        assertEquals(DownloadStatus.QUEUED, preserved.status)
        assertEquals("", preserved.localFilePath)
        assertEquals(100, preserved.progressPercent)
        assertEquals("/nonexistent/offline.part", preserved.tempFilePath)

        // Reset stale progress when part file is missing
        dao.requeue(id = "dl-requeue-1", queueOrder = 6L, resetProgress = true)
        val reset = dao.getById("dl-requeue-1")!!
        assertEquals(DownloadStatus.QUEUED, reset.status)
        assertEquals("", reset.localFilePath)
        assertEquals("", reset.tempFilePath)
        assertEquals(0L, reset.downloadedBytes)
        assertEquals(0, reset.progressPercent)
    }

    @Test
    fun downloadQueueController_enforcesSingleActiveLoopAndImmediateAbort() = runBlocking {
        // Verify active transfer abort registry triggers matching callback and ignores non-matching IDs
        val aborted = AtomicBoolean(false)
        val token = DownloadQueueController.registerActiveTransfer("dl-active-1") {
            aborted.set(true)
        }
        try {
            DownloadQueueController.abortActiveDownloadIfMatching("dl-other")
            assertFalse(aborted.get())

            DownloadQueueController.abortActiveDownloadIfMatching("dl-active-1")
            assertTrue(aborted.get())
        } finally {
            DownloadQueueController.clearActiveTransfer(token)
        }

        // Verify queueExecutionMutex serializes concurrent execution attempts
        val concurrentCount = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val first = async(Dispatchers.Default) {
            DownloadQueueController.queueExecutionMutex.withLock {
                val now = concurrentCount.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, now) }
                delay(80L)
                concurrentCount.decrementAndGet()
            }
        }
        val second = async(Dispatchers.Default) {
            DownloadQueueController.queueExecutionMutex.withLock {
                val now = concurrentCount.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, now) }
                delay(40L)
                concurrentCount.decrementAndGet()
            }
        }
        first.await()
        second.await()
        assertEquals(1, maxConcurrent.get())
    }

    @Test
    fun downloadDurationCache_cachesPositiveAndNegativeProbesAndSupportsRemoval() {
        DownloadDurationCache.recordProbeResult("dl-pos", 754, app)
        DownloadDurationCache.recordProbeResult("dl-neg", 0, app)

        assertEquals(754, DownloadDurationCache.getOrLoadPositive(app, "dl-pos"))
        assertTrue(DownloadDurationCache.hasAttemptedProbe("dl-neg"))
        assertNull(DownloadDurationCache.getPositiveCachedOrNull("dl-neg"))

        DownloadDurationCache.remove(app, "dl-pos")
        assertNull(DownloadDurationCache.getOrLoadPositive(app, "dl-pos"))
        assertFalse(DownloadDurationCache.hasAttemptedProbe("dl-pos"))

        DownloadDurationCache.recordProbeResult("dl-bulk-1", 120, app)
        DownloadDurationCache.recordProbeResult("dl-bulk-2", 240, app)
        DownloadDurationCache.removeAll(app, listOf("dl-bulk-1", "dl-bulk-2"))
        assertNull(DownloadDurationCache.getOrLoadPositive(app, "dl-bulk-1"))
        assertNull(DownloadDurationCache.getOrLoadPositive(app, "dl-bulk-2"))
    }

    @Test
    fun mainViewModel_downloadLifecycleResetsStalePartsCleansCachesAndMapsContainerFormats() = runBlocking {
        val vm = MainViewModel(app)
        delay(150L)

        val dao = AppDatabase.getInstance(app).downloadDao()
        val offlineFile = File(DownloadStorage.getDownloadsDir(app), "scene_test_mkv.mkv").apply {
            writeBytes(ByteArray(1024) { 7 })
        }

        // 1) Completed MKV playback sets MKV format hint; missing file triggers onFileMissing
        val completedItem = DownloadEntity(
            id = "dl-play-mkv",
            sceneId = "scene-play-mkv",
            title = "MKV Scene",
            resolvedQualityLabel = "1080p",
            status = DownloadStatus.COMPLETED,
            localFilePath = offlineFile.absolutePath,
            downloadedBytes = 1024L,
            totalBytes = 1024L,
            progressPercent = 100
        )
        dao.upsert(completedItem)
        DownloadDurationCache.recordProbeResult(completedItem.id, 600, app)

        var missingCalled = false
        vm.playDownloadedScene(completedItem) { missingCalled = true }
        assertFalse(missingCalled)
        val activePlayback = vm.activeVideo.value
        assertNotNull(activePlayback)
        assertEquals("MKV", activePlayback?.qualities?.firstOrNull()?.format)

        vm.playDownloadedScene(completedItem.copy(localFilePath = "/nonexistent/gone.mkv")) {
            missingCalled = true
        }
        assertTrue(missingCalled)

        // 2) Re-queuing a paused item whose .part file was deleted resets stale progress to 0%
        val pausedStale = DownloadEntity(
            id = "dl-stale-part",
            sceneId = "scene-stale-part",
            title = "Stale Partial Scene",
            status = DownloadStatus.PAUSED,
            downloadedBytes = 5000L,
            totalBytes = 10000L,
            progressPercent = 50,
            tempFilePath = "/nonexistent/deleted.part"
        )
        dao.upsert(pausedStale)
        vm.resumeDownload("dl-stale-part")
        withTimeout(3000L) {
            while (dao.getById("dl-stale-part")?.status != DownloadStatus.QUEUED) {
                delay(20L)
            }
        }
        val resumed = dao.getById("dl-stale-part")!!
        assertEquals(0, resumed.progressPercent)
        assertEquals(0L, resumed.downloadedBytes)
        assertEquals("", resumed.tempFilePath)

        // 3) Deleting completed item removes DB row, local file, and duration cache
        vm.deleteDownload(completedItem.id)
        withTimeout(3000L) {
            while (
                dao.getById(completedItem.id) != null ||
                offlineFile.exists() ||
                DownloadDurationCache.getOrLoadPositive(app, completedItem.id) != null
            ) {
                delay(20L)
            }
        }
        assertFalse(offlineFile.exists())
        assertNull(DownloadDurationCache.getOrLoadPositive(app, completedItem.id))

        // 4) Enqueuing album clips orders deterministically
        val albumOption = MainViewModel.DownloadQualityOption(
            id = "album-opt",
            qualityKey = "HD",
            displayTitle = "Album Pack",
            sourceLabel = "Pixeldrain",
            durableUri = "https://pixeldrain.com/l/demo",
            sourceType = DownloadSourceType.HOSTER_URL,
            isMagnet = false,
            cacheStatus = MainViewModel.DownloadCacheStatus.HOSTER_ALBUM,
            hosterName = "Pixeldrain",
            albumClips = listOf(
                MainViewModel.DownloadAlbumClip(
                    clipId = "c2",
                    compositeSceneId = "scene-alb::clip_2",
                    index = 2,
                    title = "Clip Two.mp4",
                    hosterName = "Pixeldrain",
                    durableUri = "https://pixeldrain.com/u/two",
                    sizeBytes = 2048L
                ),
                MainViewModel.DownloadAlbumClip(
                    clipId = "c1",
                    compositeSceneId = "scene-alb::clip_1",
                    index = 1,
                    title = "Clip One.mp4",
                    hosterName = "Pixeldrain",
                    durableUri = "https://pixeldrain.com/u/one",
                    sizeBytes = 1024L
                )
            )
        )
        var queued = -1
        vm.enqueueAlbumClipsDownload(
            scene = StashScene(id = "scene-alb", title = "Album Scene"),
            parentOption = albumOption,
            selectedClips = albumOption.albumClips
        ) { q, _ -> queued = q }
        withTimeout(3000L) {
            while (queued < 0) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                delay(20L)
            }
        }
        assertEquals(2, queued)
        val clip1 = dao.getBySceneId("scene-alb::clip_1")
        val clip2 = dao.getBySceneId("scene-alb::clip_2")
        assertNotNull(clip1)
        assertNotNull(clip2)
        assertTrue((clip1!!.queueOrder) < (clip2!!.queueOrder))
    }

    @Test
    fun downloadsScreen_virtualizedListSearchSortPauseAndDeleteWorkEndToEnd() {
        val vm = MainViewModel(app)
        val dao = AppDatabase.getInstance(app).downloadDao()
        runBlocking(Dispatchers.IO) {
            dao.upsert(
                DownloadEntity(
                    id = "ui-dl-1",
                    sceneId = "ui-scene-1",
                    title = "Beta Ocean Scene",
                    status = DownloadStatus.QUEUED,
                    queueOrder = 1L,
                    createdAt = 100L
                )
            )
            dao.upsert(
                DownloadEntity(
                    id = "ui-dl-2",
                    sceneId = "ui-scene-2",
                    title = "Alpha Mountain Scene",
                    status = DownloadStatus.COMPLETED,
                    downloadedBytes = 2_048_000L,
                    totalBytes = 2_048_000L,
                    progressPercent = 100,
                    completedAt = 500L,
                    createdAt = 200L
                )
            )
        }

        composeTestRule.setContent {
            GVJVaultTheme {
                DownloadsScreen(viewModel = vm, onBack = {})
            }
        }
        composeTestRule.waitUntil(timeoutMillis = 3000L) {
            composeTestRule.onAllNodesWithTag("download_item_card_ui-scene-1").fetchSemanticsNodes().isNotEmpty()
        }

        // Both grouped sections render
        composeTestRule.onNodeWithText("Active & Queue (1)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Completed (1)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("downloads_clear_completed_chip").assertIsDisplayed()

        // Inline search narrows visible rows
        composeTestRule.onNodeWithTag("downloads_search_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("downloads_search_input").performTextInput("Alpha")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("download_item_card_ui-scene-2").assertIsDisplayed()
        composeTestRule.onNodeWithTag("downloads_search_input_clear").performClick()
        composeTestRule.onNodeWithTag("downloads_search_button").performClick()
        composeTestRule.waitForIdle()

        // Sort sheet switches to Title (A - Z)
        composeTestRule.onNodeWithTag("downloads_sort_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("downloads_sort_option_title_az").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Title (A - Z) (2)").assertIsDisplayed()

        // Long-press queued row -> Delete confirmation deletes item
        composeTestRule.onNodeWithTag("download_item_card_ui-scene-1").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("download_sheet_delete").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("download_confirm_delete_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 3000L) {
            composeTestRule.onAllNodesWithTag("download_item_card_ui-scene-1").fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun downloadQualityPickerContent_errorSurfacesRetryAndAddLinksButtons() {
        var retried = false
        var openedLinks = false
        composeTestRule.setContent {
            GVJVaultTheme {
                DownloadQualityPickerContent(
                    sceneTitle = "Test Error Scene",
                    preparationState = MainViewModel.DownloadPreparationState.Error(
                        sceneId = "s-err",
                        message = "Debrid API key rejected. Please verify your token."
                    ),
                    onDismiss = {},
                    onRetry = { retried = true },
                    onOpenStreamLinks = { openedLinks = true },
                    onConfirmDownload = { _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Debrid API key rejected. Please verify your token.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("download_quality_retry_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("download_quality_add_link_button").assertIsDisplayed().performClick()
        assertTrue(retried)
        assertTrue(openedLinks)
    }
}
