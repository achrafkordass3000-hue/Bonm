package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon

/**
 * Shared 16:9 inline resolution & torrent extraction overlay.
 * Displays a centered circular Stop button surrounded by a smooth circular progress ring,
 * along with the live extraction status caption at the bottom.
 */
@Composable
fun InlineResolutionOverlay(
    statusText: String?,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier,
    backgroundColor: Color = LocalVaultPalette.current.surface,
    statusTextColor: Color = LocalVaultPalette.current.textPrimary,
    stopButtonContainerColor: Color = LocalVaultPalette.current.cardBg,
    stopButtonContentColor: Color = LocalVaultPalette.current.textPrimary,
    stopButtonBorderColor: Color = LocalVaultPalette.current.border.copy(alpha = 0.85f),
    stopButtonTestTag: String = "inline_resolution_stop_button"
) {
    val accent = LocalAccentColor.current
    val haptic = LocalHapticFeedback.current

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .align(Alignment.Center),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                modifier = Modifier.fillMaxSize(),
                color = accent,
                trackColor = accent.copy(alpha = 0.2f),
                strokeWidth = 3.dp,
                strokeCap = StrokeCap.Round
            )

            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onStopClick()
                },
                shape = CircleShape,
                color = stopButtonContainerColor,
                contentColor = stopButtonContentColor,
                border = BorderStroke(1.dp, stopButtonBorderColor),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .size(52.dp)
                    .testTag(stopButtonTestTag)
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.STOP, isActive = true),
                        contentDescription = "Stop extraction",
                        tint = stopButtonContentColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        if (!statusText.isNullOrBlank()) {
            Text(
                text = statusText,
                color = statusTextColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                lineHeight = 16.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp, start = 16.dp, end = 16.dp)
            )
        }
    }
}
