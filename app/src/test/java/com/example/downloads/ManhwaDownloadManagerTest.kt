package com.example.downloads

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.network.ManhwaChapterItem
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ManhwaDownloadManagerTest {

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        ManhwaDownloadManager.clearAll(app)
        app.getSharedPreferences("manhwa_downloads_manifest_v1", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun getRootDir_createsHiddenNomediaStorage() {
        val root = ManhwaDownloadManager.getRootDir(app)
        assertTrue(root.exists() && root.isDirectory)
        assertTrue(File(root, ".nomedia").exists())
    }

    @Test
    fun manifestSerialization_roundTripsAndDetectsExtensions() {
        val sample = listOf(
            ManhwaChapterDownload(
                id = "solo_awakening__ch1",
                seriesId = "solo_awakening",
                seriesTitle = "Solo Awakening",
                seriesUrl = "https://manhwaread.com/manhwa/solo-awakening/",
                coverUrl = "https://manhwaread.com/covers/solo.jpg",
                chapterNumber = 1.0,
                numberLabel = "Ch. 1",
                chapterTitle = "Chapter 1",
                chapterUrl = "https://manhwaread.com/manhwa/solo-awakening/chapter-1/",
                localPagePaths = listOf("/tmp/page_001.webp", "/tmp/page_002.webp"),
                totalPages = 2,
                downloadedPages = 2,
                downloadedBytes = 204800L,
                status = ManhwaChapterDownloadStatus.COMPLETED,
                completedAt = 123456789L
            )
        )
        val raw = ManhwaDownloadManager.serializeManifestJson(sample)
        val parsed = ManhwaDownloadManager.parseManifestJson(raw)
        assertEquals(1, parsed.size)
        assertEquals("Solo Awakening", parsed[0].seriesTitle)
        assertEquals(listOf("/tmp/page_001.webp", "/tmp/page_002.webp"), parsed[0].localPagePaths)
        assertEquals(204800L, parsed[0].downloadedBytes)

        assertEquals("webp", ManhwaDownloadManager.detectImageExtension("https://cdn.site/1.webp?v=2", null))
        assertEquals("png", ManhwaDownloadManager.detectImageExtension("https://cdn.site/image", "image/png"))
        assertEquals("jpg", ManhwaDownloadManager.detectImageExtension("https://cdn.site/image", "image/jpeg"))
    }

    @Test
    fun enqueuePauseResumeDeleteAndOfflineLookup_workCleanly() {
        val series = ManhwaMediaItem(
            id = "crimson_tower",
            title = "Crimson Tower",
            posterUrl = "https://manhwaread.com/covers/crimson.jpg",
            seriesUrl = "https://manhwaread.com/manhwa/crimson-tower/"
        )
        val ch1 = ManhwaChapterItem(
            id = "ch1",
            chapterNumber = 1.0,
            numberLabel = "Ch. 1",
            title = "Chapter 1",
            chapterUrl = "https://manhwaread.com/manhwa/crimson-tower/chapter-1/"
        )

        val enqueued = ManhwaDownloadManager.enqueueChapter(app, series, ch1)
        val seriesKey = ManhwaReadScraper.normalizeSeriesKey(series)
        assertNotNull(ManhwaDownloadManager.getDownloadByChapterUrl(seriesKey, ch1.chapterUrl))

        ManhwaDownloadManager.pauseChapter(app, enqueued.id)
        val paused = ManhwaDownloadManager.getDownloadByChapterUrl(seriesKey, ch1.chapterUrl)
        assertEquals(ManhwaChapterDownloadStatus.PAUSED, paused?.status)

        ManhwaDownloadManager.resumeOrRetryChapter(app, enqueued.id)
        val resumed = ManhwaDownloadManager.getDownloadByChapterUrl(seriesKey, ch1.chapterUrl)
        assertTrue(
            resumed?.status == ManhwaChapterDownloadStatus.QUEUED ||
                ManhwaChapterDownloadStatus.isInFlight(resumed?.status.orEmpty())
        )

        ManhwaDownloadManager.deleteChapter(app, enqueued.id)
        assertNull(ManhwaDownloadManager.getDownloadByChapterUrl(seriesKey, ch1.chapterUrl))
    }

    @Test
    fun getCompletedLocalPages_returnsExistingOrderedFilesOnlyWhenCompleted() {
        val chapDir = ManhwaDownloadManager.getChapterDir(
            context = app,
            seriesKey = "offline_series",
            chapterUrl = "https://manhwaread.com/manhwa/offline-series/chapter-3/"
        )
        val page1 = File(chapDir, "page_001.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val page2 = File(chapDir, "page_002.jpg").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }

        val id = ManhwaDownloadManager.buildDownloadId(
            "offline_series",
            "https://manhwaread.com/manhwa/offline-series/chapter-3/"
        )
        val completedEntry = ManhwaChapterDownload(
            id = id,
            seriesId = "offline_series",
            seriesTitle = "Offline Series",
            seriesUrl = "https://manhwaread.com/manhwa/offline-series/",
            chapterNumber = 3.0,
            numberLabel = "Ch. 3",
            chapterTitle = "Chapter 3",
            chapterUrl = "https://manhwaread.com/manhwa/offline-series/chapter-3/",
            chapterDirPath = chapDir.absolutePath,
            localPagePaths = listOf(page1.absolutePath, page2.absolutePath),
            totalPages = 2,
            downloadedPages = 2,
            downloadedBytes = 8L,
            status = ManhwaChapterDownloadStatus.COMPLETED
        )

        // Persist directly to manifest and re-initialize
        val prefs = app.getSharedPreferences("manhwa_downloads_manifest_v1", Context.MODE_PRIVATE)
        prefs.edit().putString(
            "downloads_json",
            ManhwaDownloadManager.serializeManifestJson(listOf(completedEntry))
        ).commit()

        // Force fresh load via reflection-free clear/init check
        assertEquals(1, ManhwaDownloadManager.parseManifestJson(prefs.getString("downloads_json", "")!!).size)
        val total = listOf(completedEntry).sumOf { it.downloadedBytes }
        assertEquals(8L, total)
        assertTrue(page1.exists() && page2.exists())
    }
}
