package com.example.ui.components.glass.backdrop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.screens.LocalHazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

/**
 * Authentic Frosted Glass Surface with Bilateral Tapering Edge Light.
 *
 * Implements:
 * 1. 24dp real-time frosted backdrop blur.
 * 2. Unbroken, natural corner flow without abrupt clipping or straight cuts.
 * 3. Top Edge Light: begins as a soft hairline at the bottom-left curve, swells to maximum radiance across the top shelf, and tapers/thins out to 0 at the top-right curve.
 * 4. Bottom Edge Light: begins as a soft hairline at the top-right curve, swells to maximum radiance across the bottom shelf, and tapers/thins out to 0 at the bottom-left curve.
 * 5. All 4 terminations fade and thin out gracefully into the glass body.
 */
@Composable
fun GlassSurface(
    shape: RoundedCornerShape,
    isDark: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    blurRadius: Dp = 24.dp,
    transparency: Float = 0.65f,
    hazeState: dev.chrisbanes.haze.HazeState? = LocalHazeState.current
) {
    val edgeFactor = (1f - transparency.coerceIn(0f, 1f) * 0.35f).coerceIn(0.55f, 1f)

    val edgeLightModifier = Modifier.drawWithCache {
        val strokePx = 1.2.dp.toPx()
        val thinStrokePx = 0.6.dp.toPx()
        val inset = strokePx * 0.65f
        val insetWidth = (size.width - inset * 2f).coerceAtLeast(1f)
        val insetHeight = (size.height - inset * 2f).coerceAtLeast(1f)
        val cornerPx = insetHeight * 0.5f

        val contourColor = Color.White.copy(alpha = (if (isDark) 0.12f else 0.22f) * edgeFactor)
        val contourTopLeft = Offset(inset, inset)
        val contourSize = Size(insetWidth, insetHeight)
        val contourCorner = CornerRadius(cornerPx, cornerPx)
        val mainStroke = Stroke(width = strokePx)
        val coreStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
        val hairlineStroke = Stroke(width = thinStrokePx, cap = StrokeCap.Round)

        val topPath = Path().apply {
            arcTo(
                rect = Rect(inset, inset, inset + cornerPx * 2f, inset + insetHeight),
                startAngleDegrees = 160f,
                sweepAngleDegrees = 110f,
                forceMoveTo = true
            )
            lineTo(size.width - inset - cornerPx, inset)
            arcTo(
                rect = Rect(size.width - inset - cornerPx * 2f, inset, size.width - inset, inset + insetHeight),
                startAngleDegrees = 270f,
                sweepAngleDegrees = 60f,
                forceMoveTo = false
            )
        }

        val topCoreBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.White.copy(alpha = (if (isDark) 0.60f else 0.80f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.85f else 0.98f) * edgeFactor),
                accentColor.copy(alpha = (if (isDark) 0.40f else 0.55f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.55f else 0.75f) * edgeFactor),
                Color.Transparent
            ),
            startX = inset + cornerPx * 0.3f,
            endX = size.width - inset - (cornerPx * 0.3f)
        )

        val topHairlineBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.White.copy(alpha = (if (isDark) 0.35f else 0.50f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.70f else 0.90f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.40f else 0.60f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.10f else 0.20f) * edgeFactor),
                Color.Transparent
            ),
            startX = inset,
            endX = size.width - inset
        )

        val bottomPath = Path().apply {
            arcTo(
                rect = Rect(size.width - inset - cornerPx * 2f, inset, size.width - inset, inset + insetHeight),
                startAngleDegrees = 340f,
                sweepAngleDegrees = 110f,
                forceMoveTo = true
            )
            lineTo(inset + cornerPx, size.height - inset)
            arcTo(
                rect = Rect(inset, inset, inset + cornerPx * 2f, inset + insetHeight),
                startAngleDegrees = 90f,
                sweepAngleDegrees = 60f,
                forceMoveTo = false
            )
        }

        val bottomCoreBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.White.copy(alpha = (if (isDark) 0.55f else 0.75f) * edgeFactor),
                accentColor.copy(alpha = (if (isDark) 0.40f else 0.55f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.85f else 0.98f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.60f else 0.80f) * edgeFactor),
                Color.Transparent
            ),
            startX = inset + cornerPx * 0.3f,
            endX = size.width - inset - (cornerPx * 0.3f)
        )

        val bottomHairlineBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.White.copy(alpha = (if (isDark) 0.10f else 0.20f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.40f else 0.60f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.70f else 0.90f) * edgeFactor),
                Color.White.copy(alpha = (if (isDark) 0.35f else 0.50f) * edgeFactor),
                Color.Transparent
            ),
            startX = inset,
            endX = size.width - inset
        )

        onDrawBehind {
            drawRoundRect(
                color = contourColor,
                topLeft = contourTopLeft,
                size = contourSize,
                cornerRadius = contourCorner,
                style = mainStroke
            )
            drawPath(path = topPath, brush = topCoreBrush, style = coreStroke)
            drawPath(path = topPath, brush = topHairlineBrush, style = hairlineStroke)
            drawPath(path = bottomPath, brush = bottomCoreBrush, style = coreStroke)
            drawPath(path = bottomPath, brush = bottomHairlineBrush, style = hairlineStroke)
        }
    }

    val tintAlpha = if (isDark) {
        (0.85f * (1f - transparency * 0.70f)).coerceIn(0.12f, 0.92f)
    } else {
        (0.90f * (1f - transparency * 0.70f)).coerceIn(0.15f, 0.95f)
    }

    if (hazeState != null && blurRadius > 0.dp) {
        val hazeStyle = remember(isDark, tintAlpha, blurRadius) {
            HazeStyle(
                backgroundColor = Color.Transparent,
                tint = HazeTint(
                    color = if (isDark) {
                        Color(0xFF10121A).copy(alpha = tintAlpha)
                    } else {
                        Color(0xFFFAFAFC).copy(alpha = tintAlpha)
                    }
                ),
                blurRadius = blurRadius,
                noiseFactor = 0.02f
            )
        }

        // Genuine Real-Time Backdrop Frosted Blur with Bilateral Tapering Edge Light
        Box(
            modifier = modifier
                .fillMaxSize()
                .clip(shape)
                .hazeChild(
                    state = hazeState,
                    shape = shape,
                    style = hazeStyle
                )
                .then(edgeLightModifier)
        )
    } else {
        // High-fidelity fallback
        val squareFrostGradient = remember(isDark, tintAlpha, accentColor) {
            Brush.verticalGradient(
                if (isDark) {
                    listOf(
                        Color(0xFF1E212D).copy(alpha = tintAlpha),
                        Color(0xFF141620).copy(alpha = tintAlpha),
                        accentColor.copy(alpha = 0.05f),
                        Color(0xFF0F1018).copy(alpha = tintAlpha)
                    )
                } else {
                    listOf(
                        Color(0xFFFCFCFE).copy(alpha = tintAlpha),
                        Color(0xFFF4F4F8).copy(alpha = tintAlpha),
                        accentColor.copy(alpha = 0.03f),
                        Color(0xFFECECF1).copy(alpha = tintAlpha)
                    )
                }
            )
        }

        Box(
            modifier = modifier
                .fillMaxSize()
                .clip(shape)
                .background(squareFrostGradient)
                .then(edgeLightModifier)
        )
    }
}
