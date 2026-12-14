package com.example.util

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import coil.request.CachePolicy
import com.example.data.util.ActorPhotoFraming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActorFullHdCropTest {

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        File(app.filesDir, "actor_media").deleteRecursively()
        ProfileImageOptimizer.pruneOrphanedActorCache(app, emptySet())
        ProfileImageOptimizer.warmActorIndexAsync(app, forceReload = true)
    }

    @Test
    fun computeFullHdCropRect_expandsZoomedSelectionTo16By9At1920x1080() {
        val rect = ActorPhotoFraming.computeFullHdCropRect(
            sourceWidth = 4000,
            sourceHeight = 3000,
            posX = 50f,
            posY = 50f,
            zoom = 2.0f
        )
        // squareSide = 3000 / 2 = 1500; expanded 16:9 width = 1500 * 16/9 = 2667
        assertEquals(1500, rect.height)
        assertEquals(2667, rect.width)
        assertEquals(1920, rect.targetWidth)
        assertEquals(1080, rect.targetHeight)
        assertEquals(0f, rect.residualBiasX, 0.02f)
        assertEquals(0f, rect.residualBiasY, 0.02f)
    }

    @Test
    fun computeFullHdCropRect_edgeClampingPreservesResidualBias() {
        val leftEdge = ActorPhotoFraming.computeFullHdCropRect(
            sourceWidth = 1920,
            sourceHeight = 1080,
            posX = 0f,
            posY = 0f,
            zoom = 1.0f
        )
        assertEquals(1920, leftEdge.targetWidth)
        assertEquals(1080, leftEdge.targetHeight)
        assertEquals(-1.0f, leftEdge.residualBiasX, 0.01f)

        val rightEdge = ActorPhotoFraming.computeFullHdCropRect(
            sourceWidth = 1920,
            sourceHeight = 1080,
            posX = 100f,
            posY = 0f,
            zoom = 1.0f
        )
        assertEquals(1.0f, rightEdge.residualBiasX, 0.01f)
    }

    @Test
    fun computeFullHdCropRect_portraitClampsWidthWithoutSlicing1By1Height() {
        val portraitFull = ActorPhotoFraming.computeFullHdCropRect(
            sourceWidth = 1080,
            sourceHeight = 1920,
            posX = 50f,
            posY = 0f,
            zoom = 1.0f
        )
        assertEquals(1080, portraitFull.width)
        assertEquals(1080, portraitFull.height)
        assertEquals(1080, portraitFull.targetWidth)
        assertEquals(1080, portraitFull.targetHeight)

        // Zoomed portrait fits a true 16:9 region horizontally without upscaling beyond native crop
        val portraitZoomed = ActorPhotoFraming.computeFullHdCropRect(
            sourceWidth = 1080,
            sourceHeight = 1920,
            posX = 50f,
            posY = 25f,
            zoom = 2.5f
        )
        assertEquals(432, portraitZoomed.height)
        assertEquals(768, portraitZoomed.width)
        assertEquals(768, portraitZoomed.targetWidth)
        assertEquals(432, portraitZoomed.targetHeight)
    }

    @Test
    fun cropAndCompressActorFile_cropsSelectedAreaToFullHdAndDropsUncroppedRegions() {
        val tempDir = File(app.cacheDir, "crop_test_${System.nanoTime()}").apply { mkdirs() }
        val srcFile = File(tempDir, "source_4k.jpg")
        val outFile = File(tempDir, "cropped_fhd.jpg")

        // Paint left half bright RED and right half bright BLUE on a 3840x2160 canvas
        val bmp = Bitmap.createBitmap(3840, 2160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint()
        paint.color = Color.RED
        canvas.drawRect(0f, 0f, 1920f, 2160f, paint)
        paint.color = Color.BLUE
        canvas.drawRect(1920f, 0f, 3840f, 2160f, paint)
        FileOutputStream(srcFile).use { bmp.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bmp.recycle()

        val result = ProfileImageOptimizer.cropAndCompressActorFile(
            sourceFile = srcFile,
            outputFile = outFile,
            posX = 0f,
            posY = 50f,
            zoom = 2.0f
        )
        requireNotNull(result)
        assertEquals(-1.0f, result.residualBiasX, 0.02f)

        val outOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(outFile.absolutePath, outOpts)
        assertEquals(1920, outOpts.outWidth)
        assertEquals(1080, outOpts.outHeight)

        // Verify left-aligned 2.0x crop (`1920x1080` from `0..1920`) captured RED pixels and excluded BLUE half
        val decodedOut = BitmapFactory.decodeFile(outFile.absolutePath)
        val samplePixel = decodedOut.getPixel(100, 540)
        assertTrue(Color.red(samplePixel) > 180)
        assertTrue(Color.blue(samplePixel) < 60)
        decodedOut.recycle()
        tempDir.deleteRecursively()
    }

    @Test
    fun resolveActorDisplay_preventsDoubleZoomForCroppedCacheAndIsolatesFramingKeys() {
        val url = "https://cdn.example.com/performer/photo.jpg"
        val dir = File(app.filesDir, "actor_media").apply { mkdirs() }
        val key = ProfileImageOptimizer.actorFramingKey(url, posX = 10f, posY = 20f, zoom = 2.2f)!!
        val cachedFile = File(dir, "act_${key}.img").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        File(dir, "act_${key}.meta").writeText("-0.42,0.0")
        ProfileImageOptimizer.warmActorIndexAsync(app, forceReload = true)

        val matchedDisplay = ProfileImageOptimizer.resolveActorDisplay(
            context = app,
            rawUrl = url,
            posX = 10f,
            posY = 20f,
            zoom = 2.2f,
            sizePx = 256
        )
        assertTrue(matchedDisplay.isCroppedLocalCache)
        assertEquals(1.0f, matchedDisplay.zoom, 0.001f)
        assertEquals(-0.42f, matchedDisplay.biasX, 0.001f)
        assertEquals(cachedFile.absolutePath, (matchedDisplay.request.data as File).absolutePath)
        assertEquals(CachePolicy.DISABLED, matchedDisplay.request.diskCachePolicy)

        // Different framing sliders on the same URL must NOT hit the stale crop
        val differentFraming = ProfileImageOptimizer.resolveActorDisplay(
            context = app,
            rawUrl = url,
            posX = 80f,
            posY = 20f,
            zoom = 2.2f,
            sizePx = 256
        )
        assertFalse(differentFraming.isCroppedLocalCache)
        assertEquals(2.2f, differentFraming.zoom, 0.001f)
        assertEquals(0.6f, differentFraming.biasX, 0.001f)
        assertEquals(url, differentFraming.request.data)

        // Ephemeral Adjust Photo preview request bypasses cropped local file and disables disk persistence
        val previewReq = ProfileImageOptimizer.buildActorOriginalPreviewRequest(app, url, sizePx = 1024)
        assertEquals(url, previewReq.data)
        assertEquals(CachePolicy.DISABLED, previewReq.diskCachePolicy)
        assertEquals(CachePolicy.ENABLED, previewReq.memoryCachePolicy)

        // Pruning orphaned files keeps active framing key and removes legacy/unused files
        val legacyFile = File(dir, "act_legacy_uncropped_key.img").apply { writeBytes(byteArrayOf(9, 9)) }
        ProfileImageOptimizer.pruneOrphanedActorCache(app, setOf(key))
        assertTrue(cachedFile.exists())
        assertFalse(legacyFile.exists())
    }
}
