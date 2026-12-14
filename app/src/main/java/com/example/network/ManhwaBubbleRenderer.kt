package com.example.network

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Smart speech-bubble analysis, tile-overlap deduplication, border-aware clustering,
 * 2D safe interior expansion, and RTL/LTR comic typesetting for Manhwa pages.
 */
object ManhwaBubbleRenderer {

    data class RawTextBlock(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val text: String,
        val avgLineHeight: Float
    ) {
        val width: Int get() = (right - left).coerceAtLeast(1)
        val height: Int get() = (bottom - top).coerceAtLeast(1)
        val centerX: Float get() = (left + right) / 2f
    }

    data class BubbleRegion(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val text: String,
        val avgLineHeight: Float
    ) {
        val width: Int get() = (right - left).coerceAtLeast(1)
        val height: Int get() = (bottom - top).coerceAtLeast(1)
    }

    data class BubbleStyle(
        val fillColor: Int,
        val textColor: Int,
        val isUniformBubble: Boolean,
        val expandedLeft: Int,
        val expandedTop: Int,
        val expandedRight: Int,
        val expandedBottom: Int,
        val borderInnerLeft: Int = expandedLeft,
        val borderInnerTop: Int = expandedTop,
        val borderInnerRight: Int = expandedRight,
        val borderInnerBottom: Int = expandedBottom
    )

    private val RTL_LANG_CODES = setOf("ar", "fa", "ur", "he", "yi", "ps", "sd", "ku")
    private val ARABIC_OR_HEBREW_REGEX = Regex("""[\u0600-\u06FF\u0750-\u077F\u08A0-\u08FF\u0590-\u05FF]""")
    private val WATERMARK_DOMAINS = listOf(
        "manhwaread.com",
        "manhwaread.org",
        "mangaread",
        "discord.gg/",
        "patreon.com/",
        "http://",
        "https://"
    )

    fun isRtlLanguage(langCode: String?): Boolean {
        val base = langCode.orEmpty().trim().lowercase()
            .substringBefore('-')
            .substringBefore('_')
        return base in RTL_LANG_CODES
    }

    fun isTranslatableBubbleText(rawText: String): Boolean {
        val trimmed = rawText.replace('\n', ' ').replace(Regex("""\s+"""), " ").trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.none { it.isLetterOrDigit() }) return false
        val lower = trimmed.lowercase()
        if (WATERMARK_DOMAINS.any { lower.contains(it) }) return false
        if (trimmed.none { it.isLetter() } && trimmed.length <= 3) return false
        return true
    }

    /**
     * Cleans OCR hyphenation and normalizes ALL-CAPS comic lettering into natural casing
     * so machine translation engines preserve grammar and tone instead of acronym literalism.
     */
    fun normalizeOcrTextForTranslation(rawText: String): String {
        val dehyphenated = rawText
            .replace("\r\n", "\n")
            .replace(Regex("""([A-Za-z])-\s*\n\s*([A-Za-z])"""), "$1$2")
            .replace('\n', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (dehyphenated.isEmpty()) return ""

        val letters = dehyphenated.filter { it.isLetter() }
        if (letters.length >= 4 && letters.all { it.isUpperCase() } && letters.all { it in 'A'..'Z' }) {
            // Convert comic ALL-CAPS screaming to natural sentence case while keeping standalone "I"
            val lower = dehyphenated.lowercase()
            val fixedI = lower.replace(Regex("""\bi(['’][a-z]+)?\b""")) { mr ->
                "I" + mr.groupValues.getOrElse(1) { "" }
            }
            return fixedI.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }
        return dehyphenated
    }

    fun prepareDisplayText(rawText: String, targetLang: String): String {
        val normalized = rawText
            .replace("\r\n", "\n")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (normalized.isEmpty()) return ""
        val isRtl = isRtlLanguage(targetLang) || ARABIC_OR_HEBREW_REGEX.containsMatchIn(normalized)
        if (!isRtl) return normalized
        val firstChar = normalized.first()
        return if (firstChar != '\u200F' && !ARABIC_OR_HEBREW_REGEX.containsMatchIn(firstChar.toString())) {
            "\u200F$normalized"
        } else {
            normalized
        }
    }

    /**
     * Deduplicates OCR blocks detected inside overlapping vertical webtoon tiles,
     * keeping the fuller, non-clipped box when two tiles overlap the same speech line.
     */
    fun deduplicateTileBlocks(blocks: List<RawTextBlock>): List<RawTextBlock> {
        if (blocks.size <= 1) return blocks
        val sorted = blocks.sortedByDescending { it.width.toLong() * it.height.toLong() }
        val kept = ArrayList<RawTextBlock>(blocks.size)

        for (candidate in sorted) {
            val dupIdx = kept.indexOfFirst { existing ->
                val ix1 = max(existing.left, candidate.left)
                val iy1 = max(existing.top, candidate.top)
                val ix2 = min(existing.right, candidate.right)
                val iy2 = min(existing.bottom, candidate.bottom)
                if (ix2 <= ix1 || iy2 <= iy1) {
                    false
                } else {
                    val interArea = (ix2 - ix1).toFloat() * (iy2 - iy1).toFloat()
                    val minArea = min(
                        existing.width * existing.height,
                        candidate.width * candidate.height
                    ).coerceAtLeast(1).toFloat()
                    (interArea / minArea) >= 0.45f
                }
            }
            if (dupIdx < 0) {
                kept.add(candidate)
            } else {
                val existing = kept[dupIdx]
                if (candidate.text.length > existing.text.length + 2) {
                    kept[dupIdx] = RawTextBlock(
                        left = min(existing.left, candidate.left),
                        top = min(existing.top, candidate.top),
                        right = max(existing.right, candidate.right),
                        bottom = max(existing.bottom, candidate.bottom),
                        text = candidate.text,
                        avgLineHeight = max(existing.avgLineHeight, candidate.avgLineHeight)
                    )
                }
            }
        }
        return kept
    }

    /**
     * Merges stacked OCR text blocks inside the same speech bubble while rejecting
     * separate bubbles divided by bubble outlines or horizontal spacing.
     */
    fun mergeAdjacentTextBlocks(
        rawBlocks: List<RawTextBlock>,
        bitmap: Bitmap? = null
    ): List<BubbleRegion> {
        val deduped = deduplicateTileBlocks(rawBlocks)
        val filtered = deduped
            .filter { it.right > it.left && it.bottom > it.top && isTranslatableBubbleText(it.text) }
            .sortedWith(compareBy<RawTextBlock> { it.top }.thenBy { it.left })
            .toMutableList()

        if (filtered.isEmpty()) return emptyList()

        var merged = true
        while (merged) {
            merged = false
            var i = 0
            while (i < filtered.size) {
                val a = filtered[i]
                var j = i + 1
                while (j < filtered.size) {
                    val b = filtered[j]
                    if (shouldMergeBlocks(a, b, bitmap)) {
                        val combinedText = listOf(a.text.trim(), b.text.trim())
                            .filter { it.isNotEmpty() }
                            .joinToString(" ")
                            .replace(Regex("""\s+"""), " ")
                        filtered[i] = RawTextBlock(
                            left = min(a.left, b.left),
                            top = min(a.top, b.top),
                            right = max(a.right, b.right),
                            bottom = max(a.bottom, b.bottom),
                            text = combinedText,
                            avgLineHeight = (a.avgLineHeight + b.avgLineHeight) / 2f
                        )
                        filtered.removeAt(j)
                        merged = true
                        break
                    } else {
                        j++
                    }
                }
                if (merged) break
                i++
            }
        }

        // Order bubbles naturally top-to-bottom, grouping horizontal neighbors cleanly
        val ordered = filtered.sortedWith(
            compareBy<RawTextBlock> { it.top / 40 }.thenBy { it.left }.thenBy { it.top }
        )

        return ordered.map {
            BubbleRegion(
                left = it.left,
                top = it.top,
                right = it.right,
                bottom = it.bottom,
                text = normalizeOcrTextForTranslation(it.text),
                avgLineHeight = it.avgLineHeight.coerceAtLeast(10f)
            )
        }
    }

    private fun shouldMergeBlocks(a: RawTextBlock, b: RawTextBlock, bitmap: Bitmap?): Boolean {
        val horizontalOverlap = max(0, min(a.right, b.right) - max(a.left, b.left))
        val minWidth = min(a.width, b.width).coerceAtLeast(1)
        val maxWidth = max(a.width, b.width).coerceAtLeast(1)
        val overlapRatio = horizontalOverlap.toFloat() / minWidth.toFloat()
        val centersClose = abs(a.centerX - b.centerX) <= maxWidth * 0.42f

        if (overlapRatio < 0.30f && !centersClose) return false

        val verticalGap = max(0, max(a.top, b.top) - min(a.bottom, b.bottom))
        val lineRef = max(a.avgLineHeight, b.avgLineHeight).coerceAtLeast(12f)
        if (verticalGap > max(lineRef * 1.45f, 24f)) return false

        if (bitmap != null && verticalGap > 2) {
            val topY = min(a.bottom, b.bottom).coerceIn(0, bitmap.height - 1)
            val botY = max(a.top, b.top).coerceIn(0, bitmap.height - 1)
            val startX = max(a.left, b.left).coerceIn(0, bitmap.width - 1)
            val endX = min(a.right, b.right).coerceIn(0, bitmap.width - 1)
            if (endX >= startX && botY > topY) {
                if (hasSeparatingStrokeBetween(bitmap, startX, endX, topY, botY)) {
                    return false
                }
            }
        }
        return true
    }

    /**
     * Checks horizontal scanlines across the vertical gap between two text blocks.
     * If a continuous dark/contrasting stroke spans >= 40% of probes across a row,
     * the blocks sit in separate speech bubbles and must NOT be merged.
     */
    private fun hasSeparatingStrokeBetween(
        bitmap: Bitmap,
        startX: Int,
        endX: Int,
        topY: Int,
        botY: Int
    ): Boolean {
        val innerSampleA = bitmap.getPixel(
            ((startX + endX) / 2).coerceIn(0, bitmap.width - 1),
            topY.coerceIn(0, bitmap.height - 1)
        )
        val midY = ((topY + botY) / 2).coerceIn(0, bitmap.height - 1)
        val midStrip = sampleDominantStripColor(bitmap, startX, endX, midY)
        if (colorDistance(midStrip, innerSampleA) > 135) return true

        val xProbes = 5
        val spanX = (endX - startX).coerceAtLeast(1)
        val stepY = ((botY - topY) / 8).coerceAtLeast(1)
        var y = topY
        while (y <= botY) {
            var contrastHits = 0
            for (i in 0 until xProbes) {
                val x = (startX + (spanX * i) / (xProbes - 1)).coerceIn(0, bitmap.width - 1)
                val px = bitmap.getPixel(x, y)
                if (colorDistance(px, midStrip) > 115) {
                    contrastHits++
                }
            }
            if (contrastHits >= 3) return true
            y += stepY
        }
        return false
    }

    private fun sampleDominantStripColor(bitmap: Bitmap, startX: Int, endX: Int, y: Int): Int {
        val steps = 5
        val samples = ArrayList<Int>(steps)
        val span = (endX - startX).coerceAtLeast(1)
        for (i in 0 until steps) {
            val x = (startX + (span * i) / (steps - 1).coerceAtLeast(1)).coerceIn(0, bitmap.width - 1)
            samples.add(bitmap.getPixel(x, y))
        }
        return findDominantColorCluster(samples).first
    }

    /**
     * Samples clean background pixels around the OCR text region and computes BOTH:
     * - `borderInner*`: exact inner wall of the bubble outline so erasure stops before touching borders
     * - `expanded*`: 2D corner-safe inscribed interior rectangle so text never clips oval outlines
     */
    fun sampleBubbleStyle(bitmap: Bitmap, region: BubbleRegion): BubbleStyle {
        val w = bitmap.width
        val h = bitmap.height
        val samples = ArrayList<Int>(96)

        val outerPadX = (region.avgLineHeight * 0.35f).roundToInt().coerceIn(4, 12)
        val outerPadY = (region.avgLineHeight * 0.30f).roundToInt().coerceIn(4, 10)

        val ringLeft = (region.left - outerPadX).coerceIn(0, w - 1)
        val ringRight = (region.right + outerPadX).coerceIn(0, w - 1)
        val ringTop = (region.top - outerPadY).coerceIn(0, h - 1)
        val ringBottom = (region.bottom + outerPadY).coerceIn(0, h - 1)

        val hSteps = 12
        val hSpan = (ringRight - ringLeft).coerceAtLeast(1)
        for (i in 0..hSteps) {
            val x = (ringLeft + (hSpan * i) / hSteps).coerceIn(0, w - 1)
            samples.add(bitmap.getPixel(x, ringTop))
            samples.add(bitmap.getPixel(x, ringBottom))
        }

        val vSteps = 10
        val vSpan = (ringBottom - ringTop).coerceAtLeast(1)
        for (i in 1 until vSteps) {
            val y = (ringTop + (vSpan * i) / vSteps).coerceIn(0, h - 1)
            samples.add(bitmap.getPixel(ringLeft, y))
            samples.add(bitmap.getPixel(ringRight, y))
        }

        val innerLeft = region.left.coerceIn(0, w - 1)
        val innerRight = region.right.coerceIn(0, w - 1)
        val innerTop = region.top.coerceIn(0, h - 1)
        val innerBottom = region.bottom.coerceIn(0, h - 1)
        samples.add(bitmap.getPixel(innerLeft, innerTop))
        samples.add(bitmap.getPixel(innerRight, innerTop))
        samples.add(bitmap.getPixel(innerLeft, innerBottom))
        samples.add(bitmap.getPixel(innerRight, innerBottom))

        val (dominantColor, dominantShare) = findDominantColorCluster(samples)
        val isUniformBubble = dominantShare >= 0.56f

        val luminance = (0.299 * Color.red(dominantColor)) +
            (0.587 * Color.green(dominantColor)) +
            (0.114 * Color.blue(dominantColor))
        val textColor = if (luminance >= 145.0) {
            Color.rgb(16, 16, 20)
        } else {
            Color.rgb(248, 248, 252)
        }

        var expLeft = region.left.coerceIn(0, w - 1)
        var expTop = region.top.coerceIn(0, h - 1)
        var expRight = region.right.coerceIn(1, w)
        var expBottom = region.bottom.coerceIn(1, h)
        var wallLeft = expLeft
        var wallTop = expTop
        var wallRight = expRight
        var wallBottom = expBottom

        if (isUniformBubble) {
            val tolerance = 75
            val borderMargin = 5
            val maxHorizProbe = min(76, region.width / 2 + 28)
            val maxVertProbe = min(32, region.height / 3 + 14)

            // 1. Find exact bubble wall bounds on each side using center strip (for safe erasure clamping)
            val midY = ((region.top + region.bottom) / 2).coerceIn(0, h - 1)
            val midX = ((region.left + region.right) / 2).coerceIn(0, w - 1)

            wallLeft = probeWall(bitmap, dominantColor, tolerance, region.left, -1, 0, maxHorizProbe) { x ->
                bitmap.getPixel(x, midY)
            }.let { (it + 2).coerceAtMost(region.left) }

            wallRight = probeWall(bitmap, dominantColor, tolerance, region.right, +1, w - 1, maxHorizProbe) { x ->
                bitmap.getPixel(x, midY)
            }.let { (it - 2).coerceAtLeast(region.right) }

            wallTop = probeWall(bitmap, dominantColor, tolerance, region.top, -1, 0, maxVertProbe) { y ->
                bitmap.getPixel(midX, y)
            }.let { (it + 2).coerceAtMost(region.top) }

            wallBottom = probeWall(bitmap, dominantColor, tolerance, region.bottom, +1, h - 1, maxVertProbe) { y ->
                bitmap.getPixel(midX, y)
            }.let { (it - 2).coerceAtLeast(region.bottom) }

            // 2. 2D corner-safe expansion: grow box outward while ALL 5 points along each leading edge stay inside bubble
            var step = 2
            while (step <= maxHorizProbe) {
                val nx = (expLeft - 2).coerceAtLeast(wallLeft + borderMargin)
                if (nx < expLeft && edgeMatchesColor(bitmap, dominantColor, tolerance, nx, expTop, nx, expBottom)) {
                    expLeft = nx
                }
                val rx = (expRight + 2).coerceAtMost(wallRight - borderMargin)
                if (rx > expRight && edgeMatchesColor(bitmap, dominantColor, tolerance, rx, expTop, rx, expBottom)) {
                    expRight = rx
                }
                step += 2
            }

            step = 2
            while (step <= maxVertProbe) {
                val ty = (expTop - 2).coerceAtLeast(wallTop + borderMargin)
                if (ty < expTop && edgeMatchesColor(bitmap, dominantColor, tolerance, expLeft, ty, expRight, ty)) {
                    expTop = ty
                }
                val by = (expBottom + 2).coerceAtMost(wallBottom - borderMargin)
                if (by > expBottom && edgeMatchesColor(bitmap, dominantColor, tolerance, expLeft, by, expRight, by)) {
                    expBottom = by
                }
                step += 2
            }
        }

        return BubbleStyle(
            fillColor = dominantColor,
            textColor = textColor,
            isUniformBubble = isUniformBubble,
            expandedLeft = expLeft.coerceIn(0, w - 1),
            expandedTop = expTop.coerceIn(0, h - 1),
            expandedRight = expRight.coerceIn(1, w),
            expandedBottom = expBottom.coerceIn(1, h),
            borderInnerLeft = wallLeft.coerceIn(0, w - 1),
            borderInnerTop = wallTop.coerceIn(0, h - 1),
            borderInnerRight = wallRight.coerceIn(1, w),
            borderInnerBottom = wallBottom.coerceIn(1, h)
        )
    }

    private inline fun probeWall(
        bitmap: Bitmap,
        dominantColor: Int,
        tolerance: Int,
        start: Int,
        dir: Int,
        limit: Int,
        maxDist: Int,
        samplePixel: (Int) -> Int
    ): Int {
        var lastSafe = start
        var step = 1
        while (step <= maxDist) {
            val pos = start + dir * step
            if (dir < 0 && pos < limit) break
            if (dir > 0 && pos > limit) break
            if (colorDistance(samplePixel(pos), dominantColor) > tolerance) break
            lastSafe = pos
            step += 2
        }
        return lastSafe
    }

    private fun edgeMatchesColor(
        bitmap: Bitmap,
        dominantColor: Int,
        tolerance: Int,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int
    ): Boolean {
        val steps = 4
        for (i in 0..steps) {
            val px = (x1 + ((x2 - x1) * i) / steps).coerceIn(0, bitmap.width - 1)
            val py = (y1 + ((y2 - y1) * i) / steps).coerceIn(0, bitmap.height - 1)
            if (colorDistance(bitmap.getPixel(px, py), dominantColor) > tolerance) return false
        }
        return true
    }

    internal fun findDominantColorCluster(colors: List<Int>): Pair<Int, Float> {
        if (colors.isEmpty()) return Color.WHITE to 1f
        val buckets = HashMap<Int, MutableList<Int>>(colors.size)
        for (c in colors) {
            val rBin = Color.red(c) ushr 4
            val gBin = Color.green(c) ushr 4
            val bBin = Color.blue(c) ushr 4
            val key = (rBin shl 8) or (gBin shl 4) or bBin
            buckets.getOrPut(key) { ArrayList() }.add(c)
        }
        val bestBucket = buckets.values.maxByOrNull { it.size } ?: return Color.WHITE to 1f
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        for (c in bestBucket) {
            sumR += Color.red(c)
            sumG += Color.green(c)
            sumB += Color.blue(c)
        }
        val n = bestBucket.size.coerceAtLeast(1)
        val avgColor = Color.rgb(
            (sumR / n).toInt().coerceIn(0, 255),
            (sumG / n).toInt().coerceIn(0, 255),
            (sumB / n).toInt().coerceIn(0, 255)
        )
        return avgColor to (bestBucket.size.toFloat() / colors.size.toFloat())
    }

    private fun colorDistance(c1: Int, c2: Int): Int {
        return abs(Color.red(c1) - Color.red(c2)) +
            abs(Color.green(c1) - Color.green(c2)) +
            abs(Color.blue(c1) - Color.blue(c2))
    }

    /**
     * Erases original ink/shadows cleanly via [ManhwaTextInpainter] and typesets
     * properly shaped RTL/LTR comic text inside the 2D-safe bubble interior.
     */
    fun renderTranslatedPageBitmap(
        sourceBitmap: Bitmap,
        regions: List<BubbleRegion>,
        translations: List<String>,
        targetLang: String
    ): Bitmap {
        val out = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val w = out.width
        val h = out.height

        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            isSubpixelText = true
        }

        val targetIsRtl = isRtlLanguage(targetLang)

        for (idx in regions.indices) {
            val region = regions[idx]
            val rawTranslated = translations.getOrNull(idx).orEmpty()
            val formattedText = prepareDisplayText(rawTranslated, targetLang)
            if (formattedText.isEmpty()) continue

            val style = sampleBubbleStyle(sourceBitmap, region)
            val reconstructedBg = ManhwaTextInpainter.eraseOldTextInPlace(
                sourceBitmap = sourceBitmap,
                targetBitmap = out,
                region = region,
                style = style
            )

            val typeLeft = style.expandedLeft.toFloat().coerceIn(0f, (w - 8).coerceAtLeast(0).toFloat())
            val typeTop = style.expandedTop.toFloat().coerceIn(0f, (h - 8).coerceAtLeast(0).toFloat())
            val typeRight = style.expandedRight.toFloat().coerceIn(typeLeft + 8f, w.toFloat())
            val typeBottom = style.expandedBottom.toFloat().coerceIn(typeTop + 8f, h.toFloat())

            // On textured/illustrated scenes, add a soft frosted pill ONLY if contrast is low
            val chosenTextColor = if (style.isUniformBubble) {
                style.textColor
            } else {
                val bgLuma = 0.299 * Color.red(reconstructedBg) +
                    0.587 * Color.green(reconstructedBg) +
                    0.114 * Color.blue(reconstructedBg)
                val darkInk = Color.rgb(16, 16, 20)
                val lightInk = Color.rgb(248, 248, 252)
                val preferredInk = if (bgLuma >= 145.0) darkInk else lightInk
                val contrast = ManhwaTextInpainter.contrastRatio(preferredInk, reconstructedBg)
                if (contrast < 4.5) {
                    scrimPaint.color = if (bgLuma >= 145.0) Color.WHITE else Color.rgb(18, 18, 24)
                    scrimPaint.alpha = 165
                    val pillRect = RectF(typeLeft, typeTop, typeRight, typeBottom)
                    val radius = min(pillRect.width(), pillRect.height()) * 0.16f
                    canvas.drawRoundRect(pillRect, radius, radius, scrimPaint)
                }
                preferredInk
            }

            val innerPad = 4f
            val availW = (typeRight - typeLeft - innerPad * 2f).roundToInt().coerceAtLeast(24)
            val availH = (typeBottom - typeTop - innerPad * 2f).roundToInt().coerceAtLeast(18)

            val useRtl = targetIsRtl || ARABIC_OR_HEBREW_REGEX.containsMatchIn(formattedText)
            textPaint.color = chosenTextColor
            if (!style.isUniformBubble) {
                val shadowColor = if (chosenTextColor == Color.rgb(16, 16, 20)) {
                    Color.argb(100, 255, 255, 255)
                } else {
                    Color.argb(125, 0, 0, 0)
                }
                textPaint.setShadowLayer(2f, 0f, 0f, shadowColor)
            } else {
                textPaint.clearShadowLayer()
            }

            val maxFontSize = min(
                availH * 0.54f,
                max(availW * 0.24f, region.avgLineHeight * 1.18f)
            ).coerceIn(14f, 44f)

            val fittedLayout = buildBestFitLayout(
                text = formattedText,
                paint = textPaint,
                availWidth = availW,
                availHeight = availH,
                minFontPx = 9.5f,
                maxFontPx = maxFontSize,
                isRtl = useRtl
            )

            val drawX = typeLeft + innerPad
            val drawY = typeTop + innerPad + ((availH - fittedLayout.height) / 2f).coerceAtLeast(0f)

            canvas.save()
            canvas.translate(drawX, drawY)
            fittedLayout.draw(canvas)
            canvas.restore()
        }

        return out
    }

    private fun buildBestFitLayout(
        text: String,
        paint: TextPaint,
        availWidth: Int,
        availHeight: Int,
        minFontPx: Float,
        maxFontPx: Float,
        isRtl: Boolean
    ): StaticLayout {
        var low = minFontPx
        var high = max(minFontPx, maxFontPx)
        var bestLayout: StaticLayout? = null

        repeat(8) {
            val mid = (low + high) / 2f
            paint.textSize = mid
            val candidate = createStaticLayout(text, paint, availWidth, isRtl)
            val fitsHeight = candidate.height <= availHeight
            val fitsWidth = (0 until candidate.lineCount).all { line ->
                candidate.getLineWidth(line) <= availWidth + 1f
            }
            if (fitsHeight && fitsWidth) {
                bestLayout = candidate
                low = mid
            } else {
                high = mid
            }
        }

        if (bestLayout != null) return bestLayout!!
        paint.textSize = minFontPx
        return createStaticLayout(text, paint, availWidth, isRtl)
    }

    private fun createStaticLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        isRtl: Boolean
    ): StaticLayout {
        val textDir = if (isRtl) TextDirectionHeuristics.RTL else TextDirectionHeuristics.FIRSTSTRONG_LTR
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            StaticLayout.Builder.obtain(text, 0, text.length, paint, width.coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setTextDirection(textDir)
                .setLineSpacing(0f, 1.04f)
                .setIncludePad(false)
                .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
                .build()
        } else {
            @Suppress("DEPRECATION")
            StaticLayout(text, paint, width.coerceAtLeast(1), Layout.Alignment.ALIGN_CENTER, 1.04f, 0f, false)
        }
    }
}
