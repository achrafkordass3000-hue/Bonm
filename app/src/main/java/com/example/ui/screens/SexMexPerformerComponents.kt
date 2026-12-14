package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.GroupedCard
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor

internal enum class SexMexPerformerSortMode(val displayName: String) {
    LATEST("Latest"),
    OLDEST("Oldest"),
    TITLE("Title (A-Z)")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SexMexPerformerSortFilterSheet(
    sexMexSort: SexMexPerformerSortMode,
    onDismiss: () -> Unit,
    onSelectSexMexSort: (SexMexPerformerSortMode) -> Unit,
    onReset: () -> Unit
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val hasNonDefaultState = sexMexSort != SexMexPerformerSortMode.LATEST

    SettingsModalBottomSheet(
        title = "Sort Scenes",
        onDismissRequest = onDismiss,
        sheetState = sortSheetState,
        colors = settingsColors,
        trailingAction = if (hasNonDefaultState) {
            {
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(settingsColors.buttonContainer)
                        .clickable(onClick = onReset)
                        .padding(horizontal = 14.dp)
                        .testTag("sexmex_performer_reset_filters_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Reset",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accent
                    )
                }
            }
        } else {
            null
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            GroupedCard(colors = settingsColors) {
                SexMexPerformerSortMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    val isSelected = sexMexSort == mode
                    SettingsBottomSheetOptionRow(
                        title = mode.displayName,
                        selected = isSelected,
                        colors = settingsColors,
                        modifier = Modifier.testTag("sexmex_sort_option_${mode.name.lowercase()}"),
                        onClick = {
                            onSelectSexMexSort(mode)
                            onDismiss()
                        }
                    )
                }
            }
        }
    }
}
