package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon

data class TagPickerItem(
    val id: String,
    val name: String,
    val usageCount: Int = 0
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagMultiSelectDialog(
    title: String,
    items: List<TagPickerItem>,
    selectedIds: Set<String>,
    singleSelection: Boolean = false,
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    var currentSelected by remember { mutableStateOf(selectedIds) }
    var searchQuery by remember { mutableStateOf("") }

    val filteredItems = remember(items, searchQuery) {
        if (searchQuery.isBlank()) items
        else items.filter { it.name.contains(searchQuery.trim(), ignoreCase = true) }
    }

    SettingsModalBottomSheet(
        title = title,
        subtitle = if (singleSelection) "Select one option" else "${currentSelected.size} selected",
        onDismissRequest = onDismiss,
        colors = settingsColors
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SceneInputField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search...",
                backgroundColor = settingsColors.fieldContainer,
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = {
                    Icon(
                        imageVector = appIcon(AppIconRole.SEARCH),
                        contentDescription = null,
                        tint = settingsColors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        IconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                                contentDescription = "Clear",
                                tint = settingsColors.textSecondary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else null,
                testTag = "tag_dialog_search_input"
            )

            GroupedCard(colors = settingsColors) {
                if (filteredItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No items found", color = settingsColors.textSecondary, fontSize = 13.5.sp)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                    ) {
                        itemsIndexed(filteredItems, key = { _, item -> item.id }) { index, item ->
                            val isChecked = currentSelected.contains(item.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        currentSelected = if (singleSelection) {
                                            if (isChecked) emptySet() else setOf(item.id)
                                        } else {
                                            if (isChecked) currentSelected - item.id else currentSelected + item.id
                                        }
                                    }
                                    .padding(horizontal = SettingsTokens.RowHorizontalPadding, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(if (isChecked) accent else Color.Transparent)
                                        .border(
                                            width = if (isChecked) 0.dp else 1.8.dp,
                                            color = if (isChecked) accent else settingsColors.textSecondary.copy(alpha = 0.45f),
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isChecked) {
                                        Icon(
                                            imageVector = appIcon(AppIconRole.CHECK, isActive = true),
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Text(
                                    text = item.name,
                                    color = if (isChecked) accent else settingsColors.textPrimary,
                                    fontWeight = if (isChecked) FontWeight.SemiBold else FontWeight.Medium,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (index < filteredItems.lastIndex) {
                                SettingsDivider(colors = settingsColors)
                            }
                        }
                    }
                }
            }

            SettingsBottomSheetActionRow(
                secondaryLabel = "Cancel",
                onSecondaryClick = onDismiss,
                primaryLabel = if (singleSelection) "Done" else if (currentSelected.isNotEmpty()) "Done (${currentSelected.size})" else "Done",
                onPrimaryClick = { onConfirm(currentSelected) },
                useAccentPrimary = true,
                colors = settingsColors
            )
        }
    }
}
