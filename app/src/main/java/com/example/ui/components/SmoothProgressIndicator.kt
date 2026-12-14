package com.example.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalAccentColor

/**
 * Unified circular loading indicator used across the app (replaces the legacy 3-dot Lottie loader).
 */
@Composable
fun AppCircularLoadingIndicator(
    modifier: Modifier = Modifier.size(36.dp),
    color: Color = LocalAccentColor.current,
    trackColor: Color = color.copy(alpha = 0.16f),
    strokeWidth: Dp = 3.dp
) {
    CircularProgressIndicator(
        color = color,
        trackColor = trackColor,
        strokeWidth = strokeWidth,
        strokeCap = StrokeCap.Round,
        modifier = modifier
    )
}
