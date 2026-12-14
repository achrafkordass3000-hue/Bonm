package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.network.CoverImageResolver
import com.example.network.StashScene
import com.example.network.StashSceneLink
import com.example.util.PornhubCoverCache
import com.example.util.SexMexCoverCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryCoverResolutionTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun testPornhubSceneIdentification_andViewKeyExtraction() {
        val sceneById = StashScene(
            id = "ph5e87a2d6c1b3f",
            title = "Test Pornhub Scene 1",
            coverUrl = "https://ci.phncdn.com/videos/202004/03/301234567/thumbs_40/(m=eaSaaWaaa)(mh=ABC)0.jpg"
        )
        assertTrue(PornhubCoverCache.isPornhubScene(sceneById))
        assertEquals("ph5e87a2d6c1b3f", PornhubCoverCache.extractViewKey(sceneById))

        val sceneByUrl = StashScene(
            id = "custom-id-99",
            title = "Test Pornhub Scene 2",
            studioName = "PornHub",
            sceneUrls = listOf(
                StashSceneLink(url = "https://www.pornhub.com/view_video.php?viewkey=64f12ab34cd56", type = "Video")
            )
        )
        assertTrue(PornhubCoverCache.isPornhubScene(sceneByUrl))
        assertEquals("64f12ab34cd56", PornhubCoverCache.extractViewKey(sceneByUrl))

        val nonPhScene = StashScene(
            id = "regular-stash-123",
            title = "Regular Studio Scene",
            studioName = "Brazzers"
        )
        assertFalse(PornhubCoverCache.isPornhubScene(nonPhScene))
    }

    @Test
    fun testSexMexSceneIdentification() {
        val sexMexById = StashScene(
            id = "sexmex-lucy-sunshine",
            title = "Lucy Sunshine - SexMex",
            coverUrl = "https://contentthumbs.sexmex.xxx/full/lucy-sunshine.jpg"
        )
        assertTrue(SexMexCoverCache.isSexMexScene(sexMexById))

        val sexMexByStudio = StashScene(
            id = "sc-456",
            title = "Another Scene",
            studioId = "sexmex"
        )
        assertTrue(SexMexCoverCache.isSexMexScene(sexMexByStudio))

        val regularScene = StashScene(
            id = "jav-123",
            title = "SSIS-999",
            studioName = "S1 NO.1 STYLE"
        )
        assertFalse(SexMexCoverCache.isSexMexScene(regularScene))
    }

    @Test
    fun testCoverFallbackChainResolution_PornhubAndSexMex() {
        val phPrimary = "https://ci.phncdn.com/videos/thumbs_40/(mh=ABC123XYZ)0.jpg"
        val phFallback = "https://ci.phncdn.com/videos/thumbs_20/(mh=ABC123XYZ)0.jpg"
        val phChain = CoverImageResolver.buildCoverFallbackChain(phPrimary, phFallback)

        assertTrue(phChain.contains(phPrimary))
        assertTrue(phChain.contains(phFallback))
        // Should generate variant with stripped (mh=...) token
        assertTrue(phChain.any { !it.contains("(mh=") })
        // Should generate thumbs_5 and thumbs_20 variations
        assertTrue(phChain.any { it.contains("/thumbs_5/") })
        // Should generate alternate CDN hostnames (di, ei, fi)
        assertTrue(phChain.any { it.contains("di.phncdn.com") || it.contains("ei.phncdn.com") || it.contains("fi.phncdn.com") })

        val smPrimary = "https://contentthumbs.sexmex.xxx/contentthumbs/full/test.jpg"
        val smChain = CoverImageResolver.buildCoverFallbackChain(smPrimary)
        assertTrue(smChain.contains(smPrimary))
        assertTrue(smChain.any { it.contains("/contentthumbs/thumb/") })
    }

    @Test
    fun testPornhubLocalDiskCache_lifecycle() {
        val sceneId = "ph5e87a2d6c1b3f"
        // Ensure clean state
        PornhubCoverCache.evictCover(context, sceneId)

        val dir = File(context.filesDir, "pornhub_cover_cache").apply { mkdirs() }
        val key = PornhubCoverCache.getCacheKey(sceneId)
        val testFile = File(dir, "$key.jpg")

        // Create a test bitmap that exceeds MIN_VALID_IMAGE_BYTES (1024 bytes)
        val bmp = Bitmap.createBitmap(400, 400, Bitmap.Config.RGB_565)
        val canvas = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.MAGENTA }
        canvas.drawRect(0f, 0f, 400f, 400f, paint)
        paint.color = android.graphics.Color.YELLOW
        canvas.drawCircle(200f, 200f, 150f, paint)
        FileOutputStream(testFile).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bmp.recycle()

        // Warm cache index
        PornhubCoverCache.warmIndexAsync(context)

        val cachedFile = PornhubCoverCache.getCachedCoverFile(context, sceneId)
        assertNotNull("Cached file should be found", cachedFile)
        assertTrue("Cached file must exist", cachedFile!!.exists())
        assertTrue("Cached file must have content", cachedFile.length() > 500)

        // Evict
        PornhubCoverCache.evictCover(context, sceneId)
        assertFalse(testFile.exists())
    }
}
