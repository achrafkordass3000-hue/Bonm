package com.example.ui.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

val LocalCardEdgeEffectEnabled = compositionLocalOf { false }

/**
 * Draws a light, thin, soft white frame along the edge of card artwork when Edge Effect is enabled.
 * Uses drawWithCache so Brush, Stroke, and geometry are allocated only when size changes.
 */
fun Modifier.cardEdgeEffect(
    enabled: Boolean,
    cornerRadiusDp: Float = 10f
): Modifier {
    if (!enabled) return this
    return this.drawWithCache {
        val strokePx = 0.85.dp.toPx()
        val inset = strokePx / 2f
        val cornerPx = (cornerRadiusDp.dp.toPx() - inset).coerceAtLeast(0f)
        val edgeBrush = Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.White.copy(alpha = 0.24f),
                0.5f to Color.White.copy(alpha = 0.17f),
                1.0f to Color.White.copy(alpha = 0.12f)
            ),
            startY = 0f,
            endY = size.height
        )
        val topLeft = Offset(inset, inset)
        val rectSize = Size(
            width = (size.width - strokePx).coerceAtLeast(0f),
            height = (size.height - strokePx).coerceAtLeast(0f)
        )
        val corner = CornerRadius(cornerPx, cornerPx)
        val stroke = Stroke(width = strokePx)

        onDrawWithContent {
            drawContent()
            drawRoundRect(
                brush = edgeBrush,
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = corner,
                style = stroke
            )
        }
    }
}
