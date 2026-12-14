package com.example.network

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.entity.SettingsEntity
import com.example.util.CloudBackupCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ManhwaTranslationTest {

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun mergeAdjacentTextBlocks_mergesStackedSpeechLinesAndSkipsWatermarks() {
        val rawBlocks = listOf(
            ManhwaBubbleRenderer.RawTextBlock(
                left = 100,
                top = 80,
                right = 240,
                bottom = 110,
                text = "What are you",
                avgLineHeight = 24f
            ),
            ManhwaBubbleRenderer.RawTextBlock(
                left = 110,
                top = 118,
                right = 230,
                bottom = 148,
                text = "doing here?!",
                avgLineHeight = 24f
            ),
            ManhwaBubbleRenderer.RawTextBlock(
                left = 20,
                top = 520,
                right = 200,
                bottom = 545,
                text = "Read at manhwaread.com",
                avgLineHeight = 18f
            ),
            ManhwaBubbleRenderer.RawTextBlock(
                left = 40,
                top = 560,
                right = 70,
                bottom = 580,
                text = "12",
                avgLineHeight = 18f
            ),
            ManhwaBubbleRenderer.RawTextBlock(
                left = 110,
                top = 340,
                right = 260,
                bottom = 380,
                text = "STAY BACK!",
                avgLineHeight = 26f
            )
        )

        val regions = ManhwaBubbleRenderer.mergeAdjacentTextBlocks(rawBlocks)

        assertEquals(2, regions.size)
        assertEquals("What are you doing here?!", regions[0].text)
        assertEquals(100, regions[0].left)
        assertEquals(80, regions[0].top)
        assertEquals(240, regions[0].right)
        assertEquals(148, regions[0].bottom)
        assertEquals("Stay back!", regions[1].text)
    }

    @Test
    fun mergeAdjacentTextBlocks_doesNotMergeSeparateBubblesDividedByBorderStroke() {
        val bitmap = Bitmap.createBitmap(300, 260, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        // Draw a thick black outline separating top bubble (y<115) and bottom bubble (y>122)
        val borderPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
        canvas.drawRect(20f, 114f, 280f, 122f, borderPaint)

        val topBlock = ManhwaBubbleRenderer.RawTextBlock(
            left = 60,
            top = 75,
            right = 220,
            bottom = 104,
            text = "First bubble",
            avgLineHeight = 24f
        )
        val bottomBlock = ManhwaBubbleRenderer.RawTextBlock(
            left = 60,
            top = 130,
            right = 220,
            bottom = 160,
            text = "Second bubble",
            avgLineHeight = 24f
        )

        val regions = ManhwaBubbleRenderer.mergeAdjacentTextBlocks(listOf(topBlock, bottomBlock), bitmap)
        assertEquals(2, regions.size)
        assertEquals("First bubble", regions[0].text)
        assertEquals("Second bubble", regions[1].text)
        bitmap.recycle()
    }

    @Test
    fun sampleBubbleStyle_andRenderTranslatedBitmap_detectsLightAndDarkBubblesAndErasesOldText() {
        val bitmap = Bitmap.createBitmap(420, 420, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(120, 120, 130))

        // White bubble with black old text bar
        val whiteFill = Paint().apply { color = Color.WHITE; style = Paint.Style.FILL }
        canvas.drawRect(30f, 30f, 240f, 170f, whiteFill)
        val blackInk = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
        canvas.drawRect(75f, 78f, 195f, 122f, blackInk)

        // Dark charcoal bubble with bright white old text bar
        val darkFill = Paint().apply { color = Color.rgb(20, 22, 30); style = Paint.Style.FILL }
        canvas.drawRect(180f, 230f, 390f, 370f, darkFill)
        val lightInk = Paint().apply { color = Color.rgb(250, 250, 250); style = Paint.Style.FILL }
        canvas.drawRect(225f, 278f, 345f, 322f, lightInk)

        val whiteRegion = ManhwaBubbleRenderer.BubbleRegion(
            left = 75,
            top = 78,
            right = 195,
            bottom = 122,
            text = "HELLO WORLD",
            avgLineHeight = 22f
        )
        val darkRegion = ManhwaBubbleRenderer.BubbleRegion(
            left = 225,
            top = 278,
            right = 345,
            bottom = 322,
            text = "NO WAY!",
            avgLineHeight = 22f
        )

        val whiteStyle = ManhwaBubbleRenderer.sampleBubbleStyle(bitmap, whiteRegion)
        assertTrue(whiteStyle.isUniformBubble)
        assertTrue(Color.red(whiteStyle.fillColor) > 235)
        assertEquals(Color.rgb(16, 16, 20), whiteStyle.textColor)
        assertTrue(whiteStyle.expandedLeft < whiteRegion.left)
        assertTrue(whiteStyle.expandedRight > whiteRegion.right)

        val darkStyle = ManhwaBubbleRenderer.sampleBubbleStyle(bitmap, darkRegion)
        assertTrue(darkStyle.isUniformBubble)
        assertTrue(Color.red(darkStyle.fillColor) < 40)
        assertEquals(Color.rgb(248, 248, 252), darkStyle.textColor)

        val rendered = ManhwaBubbleRenderer.renderTranslatedPageBitmap(
            sourceBitmap = bitmap,
            regions = listOf(whiteRegion, darkRegion),
            translations = listOf("مرحباً بكم جميعاً!", "مستحيل تماماً!"),
            targetLang = "ar"
        )

        // Verify the old solid black bar's extreme corners were cleanly painted white and most of the box is now white background
        assertTrue(Color.red(rendered.getPixel(75, 78)) > 230)
        assertTrue(Color.red(rendered.getPixel(194, 78)) > 230)
        var whitePixelsInOldBar = 0
        var darkTextPixelsInWhiteBubble = 0
        for (y in 78 until 122 step 2) {
            for (x in 75 until 195 step 2) {
                val r = Color.red(rendered.getPixel(x, y))
                if (r > 230) whitePixelsInOldBar++
                if (r < 80) darkTextPixelsInWhiteBubble++
            }
        }
        assertTrue(whitePixelsInOldBar > 400)
        assertTrue(darkTextPixelsInWhiteBubble > 20)

        // Verify the old solid white bar inside dark bubble was cleanly painted dark and light text was drawn
        assertTrue(Color.red(rendered.getPixel(225, 278)) < 50)
        assertTrue(Color.red(rendered.getPixel(344, 278)) < 50)
        var darkPixelsInOldDarkBar = 0
        var lightTextPixelsInDarkBubble = 0
        for (y in 278 until 322 step 2) {
            for (x in 225 until 345 step 2) {
                val r = Color.red(rendered.getPixel(x, y))
                if (r < 60) darkPixelsInOldDarkBar++
                if (r > 180) lightTextPixelsInDarkBubble++
            }
        }
        assertTrue(darkPixelsInOldDarkBar > 400)
        assertTrue(lightTextPixelsInDarkBubble > 20)

        bitmap.recycle()
        rendered.recycle()
    }

    @Test
    fun ovalBubble2DExpansion_staysStrictlyInsideCurvedBorder() {
        val bitmap = Bitmap.createBitmap(260, 220, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)

        val whiteOval = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawOval(RectF(20f, 20f, 240f, 200f), whiteOval)

        val centerRegion = ManhwaBubbleRenderer.BubbleRegion(
            left = 80,
            top = 80,
            right = 180,
            bottom = 140,
            text = "Oval check",
            avgLineHeight = 20f
        )

        val style = ManhwaBubbleRenderer.sampleBubbleStyle(bitmap, centerRegion)
        assertTrue(style.isUniformBubble)
        // All 4 corners of the expanded safe box must lie strictly inside white oval pixels (not black border)
        assertTrue(Color.red(bitmap.getPixel(style.expandedLeft, style.expandedTop)) > 200)
        assertTrue(Color.red(bitmap.getPixel(style.expandedRight - 1, style.expandedTop)) > 200)
        assertTrue(Color.red(bitmap.getPixel(style.expandedLeft, style.expandedBottom - 1)) > 200)
        assertTrue(Color.red(bitmap.getPixel(style.expandedRight - 1, style.expandedBottom - 1)) > 200)

        bitmap.recycle()
    }

    @Test
    fun illustratedGradientBackground_inpaintsOldTextAndPreservesSurroundingArt() {
        val bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        // Rich colorful gradient scene (not a solid uniform bubble)
        val gradPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 320f, 240f,
                intArrayOf(Color.rgb(30, 90, 170), Color.rgb(180, 70, 130), Color.rgb(240, 180, 60)),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, 320f, 240f, gradPaint)

        // Draw stray dark strokes inside the text box
        val strokePaint = Paint().apply { color = Color.rgb(10, 10, 12); strokeWidth = 5f }
        canvas.drawLine(90f, 95f, 210f, 95f, strokePaint)
        canvas.drawLine(90f, 125f, 210f, 125f, strokePaint)

        val region = ManhwaBubbleRenderer.BubbleRegion(
            left = 85,
            top = 85,
            right = 215,
            bottom = 135,
            text = "Open air narration",
            avgLineHeight = 20f
        )

        val sampleBefore = bitmap.getPixel(20, 20)
        val rendered = ManhwaBubbleRenderer.renderTranslatedPageBitmap(
            sourceBitmap = bitmap,
            regions = listOf(region),
            translations = listOf("سرد القصة"),
            targetLang = "ar"
        )

        // Artwork outside the erase region must remain completely untouched
        assertEquals(sampleBefore, rendered.getPixel(20, 20))
        // The top black stroke at (92, 95) should be cleanly inpainted away to match background brightness
        assertTrue(Color.red(rendered.getPixel(92, 95)) > 45 || Color.blue(rendered.getPixel(92, 95)) > 45)

        bitmap.recycle()
        rendered.recycle()
    }

    @Test
    fun webtoonTilingAndSampling_preservesHighResolutionAndDeduplicatesOverlaps() {
        // An 800 x 9000 tall webtoon strip should NOT be downsampled because its width <= 1600
        assertEquals(1, ManhwaPageTranslator.computeWebtoonInSampleSize(800, 9000))
        // A 3200 x 2400 ultra-wide image should downsample by 2
        assertEquals(2, ManhwaPageTranslator.computeWebtoonInSampleSize(3200, 2400))

        val shorterOverlap = ManhwaBubbleRenderer.RawTextBlock(
            left = 100, top = 1600, right = 240, bottom = 1640, text = "Wait a", avgLineHeight = 22f
        )
        val fullerOverlap = ManhwaBubbleRenderer.RawTextBlock(
            left = 98, top = 1598, right = 260, bottom = 1644, text = "Wait a second!", avgLineHeight = 22f
        )
        val separate = ManhwaBubbleRenderer.RawTextBlock(
            left = 100, top = 1850, right = 220, bottom = 1890, text = "Run!", avgLineHeight = 22f
        )

        val deduped = ManhwaBubbleRenderer.deduplicateTileBlocks(listOf(shorterOverlap, fullerOverlap, separate))
        assertEquals(2, deduped.size)
        assertTrue(deduped.any { it.text == "Wait a second!" })
        assertTrue(deduped.any { it.text == "Run!" })
    }

    @Test
    fun ocrNormalization_andPriorityOrder_andParsers_handleComplexCases() {
        assertEquals(
            "I will find you!",
            ManhwaBubbleRenderer.normalizeOcrTextForTranslation("I WILL FIND YOU!")
        )
        assertEquals(
            "Unbelievable power",
            ManhwaBubbleRenderer.normalizeOcrTextForTranslation("UNBELIEV-\nABLE POWER")
        )

        assertEquals(listOf(3, 4, 2, 5, 1, 0), ManhwaPageTranslator.buildPriorityPageOrder(6, 3))

        val trickyResponse = "[٠] مرحباً بك! [١] انتظر لحظة.\n2) حسناً، لننطلق."
        val parsed = ManhwaPageTranslator.parseIndexedLines(trickyResponse, setOf(0, 1, 2))
        assertEquals(3, parsed.size)
        assertEquals("مرحباً بك!", parsed[0])
        assertEquals("انتظر لحظة.", parsed[1])
        assertEquals("حسناً، لننطلق.", parsed[2])

        val jsonResp = "```json\n[{\"id\":0,\"translation\":\"أهلاً\"},{\"id\":1,\"translation\":\"وداعاً\"}]\n```"
        val jsonParsed = ManhwaGeminiTranslator.parseJsonBatch(jsonResp, setOf(0, 1))
        assertEquals(mapOf(0 to "أهلاً", 1 to "وداعاً"), jsonParsed)
    }

    @Test
    fun prepareDisplayText_andIsRtlLanguage_handleArabicAndLtrProperly() {
        assertTrue(ManhwaBubbleRenderer.isRtlLanguage("ar"))
        assertTrue(ManhwaBubbleRenderer.isRtlLanguage("ar-EG"))
        assertTrue(ManhwaBubbleRenderer.isRtlLanguage("fa"))
        assertFalse(ManhwaBubbleRenderer.isRtlLanguage("en"))

        val pureArabic = ManhwaBubbleRenderer.prepareDisplayText("مرحباً\n  يا صديقي", "ar")
        assertEquals("مرحباً يا صديقي", pureArabic)

        val leadingPunctArabic = ManhwaBubbleRenderer.prepareDisplayText("...ماذا يحدث هنا؟", "ar")
        assertTrue(leadingPunctArabic.startsWith("\u200F"))
        assertTrue(leadingPunctArabic.contains("ماذا يحدث هنا؟"))

        val english = ManhwaBubbleRenderer.prepareDisplayText("Wait\nfor   me!", "en")
        assertEquals("Wait for me!", english)
    }

    @Test
    fun parseIndexedLines_andProviderFromId_parseBothBracketAndNumberedFormats() {
        assertEquals(ManhwaTranslationProvider.AI, ManhwaTranslationProvider.fromId("AI"))
        assertEquals(ManhwaTranslationProvider.AI, ManhwaTranslationProvider.fromId("ai"))
        assertEquals(ManhwaTranslationProvider.GOOGLE, ManhwaTranslationProvider.fromId("GOOGLE"))
        assertEquals(ManhwaTranslationProvider.GOOGLE, ManhwaTranslationProvider.fromId(null))

        val rawResponse = """
            [0] مرحباً أيها البطل!
            1) لا يمكنني تصديق ذلك.
            [2]: هيا بنا بسرعة
            **3.** أحسنت صنعاً
        """.trimIndent()

        val parsed = ManhwaPageTranslator.parseIndexedLines(rawResponse, setOf(0, 1, 2, 3))
        assertEquals(4, parsed.size)
        assertEquals("مرحباً أيها البطل!", parsed[0])
        assertEquals("لا يمكنني تصديق ذلك.", parsed[1])
        assertEquals("هيا بنا بسرعة", parsed[2])
        assertEquals("أحسنت صنعاً", parsed[3])
    }

    @Test
    fun cloudBackupCodec_roundTripsManhwaTranslationSettings() {
        val customSettings = SettingsEntity(
            manhwaTranslationTargetLang = "fr",
            manhwaTranslationProvider = "AI"
        )
        val encoded = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = customSettings
        )
        val decoded = CloudBackupCodec.decode(encoded.payload).getOrThrow()

        assertEquals("fr", decoded.settings?.manhwaTranslationTargetLang)
        assertEquals("AI", decoded.settings?.manhwaTranslationProvider)
    }
}
