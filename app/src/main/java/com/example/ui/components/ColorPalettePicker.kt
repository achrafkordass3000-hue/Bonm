package com.example.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MaterialYouColorPresets

/**
 * Colour accent horizontal swatch bar matching the reference Chat theme pill design:
 * - "Colour accent" header above a rounded 24dp matte pill card
 * - Horizontally scrollable pure circular color swatches
 * - Selected swatch renders a concentric outer ring in the swatch color separated by a clean gap ring
 * - Zero offscreen compositing layers or blur masks
 */
@Composable
fun ColorPalettePicker(
    selectedId: String,
    onSelectPalette: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val haptic = LocalHapticFeedback.current
    val presets = remember {
        MaterialYouColorPresets.Presets.filter { it.id != MaterialYouColorPresets.SYSTEM_DYNAMIC_ID }
    }
    val scrollState = rememberScrollState()

    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionHeader(text = "Colour accent")

        GroupedCard(animateSize = false) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(scrollState)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                presets.forEach { colorPalette ->
                    val isSelected = selectedId.equals(colorPalette.id, ignoreCase = true) ||
                        selectedId.equals(colorPalette.seedHex, ignoreCase = true)
                    val swatchColor = if (settingsColors.isLight) {
                        colorPalette.lightPrimary
                    } else {
                        colorPalette.darkPrimary
                    }

                    ColourAccentSwatchItem(
                        name = colorPalette.name,
                        swatchColor = swatchColor,
                        cardBgColor = settingsColors.cardContainer,
                        isSelected = isSelected,
                        onClick = {
                            if (!isSelected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectPalette(colorPalette.id)
                            }
                        },
                        modifier = Modifier.testTag("palette_item_${colorPalette.id}")
                    )
                }
            }
        }
    }
}

@Composable
private fun ColourAccentSwatchItem(
    name: String,
    swatchColor: Color,
    cardBgColor: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ringAlpha by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = SettingsMotion.MicroSpringFloat,
        label = "colour_accent_ring_alpha"
    )
    val innerSize by animateDpAsState(
        targetValue = if (isSelected) 34.dp else 44.dp,
        animationSpec = AppMotion.DefaultDpSpec,
        label = "colour_accent_inner_size"
    )

    Box(
        modifier = modifier
            .size(48.dp)
            .semantics {
                contentDescription = name
                selected = isSelected
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.RadioButton,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        // Outer concentric selection ring in the exact swatch color
        if (ringAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .graphicsLayer { alpha = ringAlpha }
                    .border(
                        width = 2.5.dp,
                        color = swatchColor,
                        shape = CircleShape
                    )
            )
        }

        // Inner gap ring (cardContainer) + crisp solid swatch circle
        Box(
            modifier = Modifier
                .size(if (isSelected) 39.dp else 44.dp)
                .clip(CircleShape)
                .background(if (isSelected) cardBgColor else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(innerSize)
                    .clip(CircleShape)
                    .background(swatchColor)
            )
        }
    }
}
