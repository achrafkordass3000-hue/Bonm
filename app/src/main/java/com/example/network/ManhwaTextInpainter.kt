package com.example.network

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pixel-level foreground text/shadow masking and background-preserving inpainting
 * for Manhwa speech bubbles and illustrated caption boxes.
 */
internal object ManhwaTextInpainter {

    private val DIRS_8 = arrayOf(
        1 to 0, -1 to 0, 0 to 1, 0 to -1,
        1 to 1, -1 to 1, 1 to -1, -1 to -1
    )

    fun eraseOldTextInPlace(
        sourceBitmap: Bitmap,
        targetBitmap: Bitmap,
        region: ManhwaBubbleRenderer.BubbleRegion,
        style: ManhwaBubbleRenderer.BubbleStyle
    ): Int {
        val w = targetBitmap.width
        val h = targetBitmap.height
        if (w <= 0 || h <= 0) return style.fillColor

        val padX = (region.avgLineHeight * 0.42f).roundToInt().coerceIn(7, 18)
        val padY = (region.avgLineHeight * 0.36f).roundToInt().coerceIn(6, 15)

        val eraseLeft = if (style.isUniformBubble) {
            (region.left - padX).coerceIn(style.borderInnerLeft, (w - 1).coerceAtLeast(style.borderInnerLeft))
        } else {
            (region.left - padX).coerceIn(0, w - 1)
        }
        val eraseTop = if (style.isUniformBubble) {
            (region.top - padY).coerceIn(style.borderInnerTop, (h - 1).coerceAtLeast(style.borderInnerTop))
        } else {
            (region.top - padY).coerceIn(0, h - 1)
        }
        val eraseRight = if (style.isUniformBubble) {
            (region.right + padX).coerceIn(eraseLeft + 1, style.borderInnerRight.coerceIn(eraseLeft + 1, w))
        } else {
            (region.right + padX).coerceIn(eraseLeft + 1, w)
        }
        val eraseBottom = if (style.isUniformBubble) {
            (region.bottom + padY).coerceIn(eraseTop + 1, style.borderInnerBottom.coerceIn(eraseTop + 1, h))
        } else {
            (region.bottom + padY).coerceIn(eraseTop + 1, h)
        }

        val rw = (eraseRight - eraseLeft).coerceAtLeast(1)
        val rh = (eraseBottom - eraseTop).coerceAtLeast(1)

        // Include a 4px clean context margin around the erase box for ray-cast inpainting
        val ctxPad = 4
        val ctxLeft = (eraseLeft - ctxPad).coerceAtLeast(0)
        val ctxTop = (eraseTop - ctxPad).coerceAtLeast(0)
        val ctxRight = (eraseRight + ctxPad).coerceAtMost(w)
        val ctxBottom = (eraseBottom + ctxPad).coerceAtMost(h)
        val cw = (ctxRight - ctxLeft).coerceAtLeast(1)
        val ch = (ctxBottom - ctxTop).coerceAtLeast(1)

        val srcPixels = IntArray(cw * ch)
        sourceBitmap.getPixels(srcPixels, 0, cw, ctxLeft, ctxTop, cw, ch)
        val outPixels = srcPixels.copyOf()

        val relLeft = eraseLeft - ctxLeft
        val relTop = eraseTop - ctxTop
        val relRight = relLeft + rw
        val relBottom = relTop + rh

        if (style.isUniformBubble) {
            eraseUniformBubble(
                srcPixels = srcPixels,
                outPixels = outPixels,
                cw = cw,
                ch = ch,
                relLeft = relLeft,
                relTop = relTop,
                relRight = relRight,
                relBottom = relBottom,
                fillColor = style.fillColor
            )
            targetBitmap.setPixels(outPixels, 0, cw, ctxLeft, ctxTop, cw, ch)
            return style.fillColor
        }

        val ringBgColor = estimateContextRingColor(
            pixels = srcPixels,
            cw = cw,
            ch = ch,
            relLeft = relLeft,
            relTop = relTop,
            relRight = relRight,
            relBottom = relBottom,
            fallback = style.fillColor
        )

        val mask = buildIllustratedInkMask(
            pixels = srcPixels,
            cw = cw,
            ch = ch,
            relLeft = relLeft,
            relTop = relTop,
            relRight = relRight,
            relBottom = relBottom,
            ringBgColor = ringBgColor
        )
        val dilatedMask = dilateMask(mask, cw, ch, relLeft, relTop, relRight, relBottom, radius = 2)

        inpaintMaskedPixels(
            srcPixels = srcPixels,
            outPixels = outPixels,
            mask = dilatedMask,
            cw = cw,
            ch = ch,
            relLeft = relLeft,
            relTop = relTop,
            relRight = relRight,
            relBottom = relBottom,
            fallbackColor = ringBgColor
        )

        targetBitmap.setPixels(outPixels, 0, cw, ctxLeft, ctxTop, cw, ch)

        // Compute average reconstructed luminance inside the box so renderer knows whether a subtle scrim is needed
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0
        for (y in relTop until relBottom) {
            val rowOff = y * cw
            for (x in relLeft until relRight) {
                val c = outPixels[rowOff + x]
                sumR += Color.red(c)
                sumG += Color.green(c)
                sumB += Color.blue(c)
                count++
            }
        }
        return if (count > 0) {
            Color.rgb((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt())
        } else {
            ringBgColor
        }
    }

    private fun eraseUniformBubble(
        srcPixels: IntArray,
        outPixels: IntArray,
        cw: Int,
        ch: Int,
        relLeft: Int,
        relTop: Int,
        relRight: Int,
        relBottom: Int,
        fillColor: Int
    ) {
        // Compute per-pixel clean-vs-ink mask against fillColor, then dilate by 2px so shadows/antialiasing never survive
        val dirty = BooleanArray(cw * ch)
        for (y in relTop until relBottom) {
            val rowOff = y * cw
            for (x in relLeft until relRight) {
                val c = srcPixels[rowOff + x]
                if (colorDistance(c, fillColor) > 36) {
                    dirty[rowOff + x] = true
                }
            }
        }
        val expandedDirty = dilateMask(dirty, cw, ch, relLeft, relTop, relRight, relBottom, radius = 2)

        // Compute per-row clean interior color (preserving subtle gradients) and clean interior pixels completely
        for (y in relTop until relBottom) {
            val rowOff = y * cw
            var rowR = 0L
            var rowG = 0L
            var rowB = 0L
            var rowClean = 0
            for (x in 0 until cw) {
                if (!expandedDirty[rowOff + x]) {
                    val c = srcPixels[rowOff + x]
                    if (colorDistance(c, fillColor) <= 44) {
                        rowR += Color.red(c)
                        rowG += Color.green(c)
                        rowB += Color.blue(c)
                        rowClean++
                    }
                }
            }
            val rowBg = if (rowClean > 0) {
                Color.rgb((rowR / rowClean).toInt(), (rowG / rowClean).toInt(), (rowB / rowClean).toInt())
            } else {
                fillColor
            }

            for (x in relLeft until relRight) {
                val idx = rowOff + x
                val px = srcPixels[idx]
                // Smoothly replace dirty ink/antialias pixels and clamp minor JPEG ringing inside the text box
                outPixels[idx] = if (expandedDirty[idx] || colorDistance(px, rowBg) > 22) {
                    rowBg
                } else {
                    px
                }
            }
        }
    }

    private fun estimateContextRingColor(
        pixels: IntArray,
        cw: Int,
        ch: Int,
        relLeft: Int,
        relTop: Int,
        relRight: Int,
        relBottom: Int,
        fallback: Int
    ): Int {
        val ringSamples = ArrayList<Int>(128)
        for (y in 0 until ch) {
            val rowOff = y * cw
            for (x in 0 until cw) {
                if (x < relLeft || x >= relRight || y < relTop || y >= relBottom) {
                    ringSamples.add(pixels[rowOff + x])
                }
            }
        }
        if (ringSamples.isEmpty()) return fallback
        return ManhwaBubbleRenderer.findDominantColorCluster(ringSamples).first
    }

    private fun buildIllustratedInkMask(
        pixels: IntArray,
        cw: Int,
        ch: Int,
        relLeft: Int,
        relTop: Int,
        relRight: Int,
        relBottom: Int,
        ringBgColor: Int
    ): BooleanArray {
        val mask = BooleanArray(cw * ch)
        val ringLuma = luma(ringBgColor)
        for (y in relTop until relBottom) {
            val rowOff = y * cw
            for (x in relLeft until relRight) {
                val px = pixels[rowOff + x]
                val distFromBg = colorDistance(px, ringBgColor)
                val pxLuma = luma(px)
                val lumaDelta = abs(pxLuma - ringLuma)
                val isHighContrastInk = (ringLuma > 105.0 && pxLuma < 58.0) ||
                    (ringLuma < 145.0 && pxLuma > 218.0)
                if (distFromBg > 58 || lumaDelta > 44.0 || isHighContrastInk) {
                    mask[rowOff + x] = true
                }
            }
        }
        return mask
    }

    private fun dilateMask(
        mask: BooleanArray,
        cw: Int,
        ch: Int,
        relLeft: Int,
        relTop: Int,
        relRight: Int,
        relBottom: Int,
        radius: Int
    ): BooleanArray {
        val out = mask.copyOf()
        for (y in relTop until relBottom) {
            val rowOff = y * cw
            for (x in relLeft until relRight) {
                if (!mask[rowOff + x]) continue
                val yMin = (y - radius).coerceAtLeast(relTop)
                val yMax = (y + radius).coerceAtMost(relBottom - 1)
                val xMin = (x - radius).coerceAtLeast(relLeft)
                val xMax = (x + radius).coerceAtMost(relRight - 1)
                for (ny in yMin..yMax) {
                    val nRow = ny * cw
                    for (nx in xMin..xMax) {
                        out[nRow + nx] = true
                    }
                }
            }
        }
        return out
    }

    private fun inpaintMaskedPixels(
        srcPixels: IntArray,
        outPixels: IntArray,
        mask: BooleanArray,
        cw: Int,
        ch: Int,
        relLeft: Int,
        relTop: Int,
        relRight: Int,
        relBottom: Int,
        fallbackColor: Int
    ) {
        val maxRay = 32
        // Pass 1: 8-directional ray-cast from clean pixels
        for (y in relTop until relBottom) {
            val rowOff = y * cw
            for (x in relLeft until relRight) {
                val idx = rowOff + x
                if (!mask[idx]) continue

                var wSumR = 0f
                var wSumG = 0f
                var wSumB = 0f
                var wTotal = 0f

                for ((dx, dy) in DIRS_8) {
                    var step = 1
                    while (step <= maxRay) {
                        val sx = x + dx * step
                        val sy = y + dy * step
                        if (sx !in 0 until cw || sy !in 0 until ch) break
                        val sIdx = sy * cw + sx
                        if (!mask[sIdx]) {
                            val c = srcPixels[sIdx]
                            val weight = 1f / (step * step.toFloat() + 0.5f)
                            wSumR += Color.red(c) * weight
                            wSumG += Color.green(c) * weight
                            wSumB += Color.blue(c) * weight
                            wTotal += weight
                            break
                        }
                        step++
                    }
                }

                outPixels[idx] = if (wTotal > 0f) {
                    Color.rgb(
                        (wSumR / wTotal).roundToInt().coerceIn(0, 255),
                        (wSumG / wTotal).roundToInt().coerceIn(0, 255),
                        (wSumB / wTotal).roundToInt().coerceIn(0, 255)
                    )
                } else {
                    fallbackColor
                }
            }
        }

        // Pass 2: Light 3x3 smoothing strictly inside masked pixels for natural gradient transition
        val pass1Copy = outPixels.copyOf()
        for (y in (relTop + 1) until (relBottom - 1).coerceAtLeast(relTop + 1)) {
            val rowOff = y * cw
            for (x in (relLeft + 1) until (relRight - 1).coerceAtLeast(relLeft + 1)) {
                val idx = rowOff + x
                if (!mask[idx]) continue
                var sR = 0
                var sG = 0
                var sB = 0
                for (ny in (y - 1)..(y + 1)) {
                    val nRow = ny * cw
                    for (nx in (x - 1)..(x + 1)) {
                        val c = pass1Copy[nRow + nx]
                        sR += Color.red(c)
                        sG += Color.green(c)
                        sB += Color.blue(c)
                    }
                }
                outPixels[idx] = Color.rgb(sR / 9, sG / 9, sB / 9)
            }
        }
    }

    internal fun contrastRatio(c1: Int, c2: Int): Double {
        val l1 = relativeLuminance(c1)
        val l2 = relativeLuminance(c2)
        val bright = max(l1, l2)
        val dark = min(l1, l2)
        return (bright + 0.05) / (dark + 0.05)
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(Color.red(color)) +
            0.7152 * channel(Color.green(color)) +
            0.0722 * channel(Color.blue(color))
    }

    private fun luma(color: Int): Double =
        0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)

    private fun colorDistance(c1: Int, c2: Int): Int {
        return abs(Color.red(c1) - Color.red(c2)) +
            abs(Color.green(c1) - Color.green(c2)) +
            abs(Color.blue(c1) - Color.blue(c2))
    }
}
