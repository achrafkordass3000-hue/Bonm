package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon

@Composable
fun SettingsFilterSection(
    modifier: Modifier = Modifier,
    enableStudioFilter: Boolean,
    onEnableStudioFilterChange: (Boolean) -> Unit,
    blockMalePerformers: Boolean = true,
    onBlockMalePerformersChange: (Boolean) -> Unit = {},
    hideStashCompilations: Boolean = false,
    onHideStashCompilationsChange: (Boolean) -> Unit = {},
    blockedStudioNames: List<String>,
    onBlockStudio: (String) -> Unit = {},
    onUnblockStudio: (String) -> Unit,
    onClearAll: () -> Unit
) {
    val settingsColors = rememberSettingsColors()
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    if (showClearConfirmDialog) {
        SettingsConfirmBottomSheet(
            title = "Clear All Blocked Studios?",
            subtitle = "${blockedStudioNames.size} studio${if (blockedStudioNames.size == 1) "" else "s"} will be unblocked",
            message = "All blocked studios will be removed from the filter and will be allowed to appear in StashDB results again.",
            confirmLabel = "Clear All",
            cancelLabel = "Cancel",
            isDanger = true,
            dismissOnConfirm = true,
            iconRole = AppIconRole.DELETE,
            onConfirm = onClearAll,
            onDismissRequest = { showClearConfirmDialog = false },
            colors = settingsColors
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
    ) {
        // 1. Performers Filter
        Column {
            SettingsSectionHeader(text = "Performers")
            GroupedCard {
                SettingsRow(
                    title = "Block Male Performers",
                    trailing = {
                        AppSwitch(
                            checked = blockMalePerformers,
                            onCheckedChange = onBlockMalePerformersChange,
                            modifier = Modifier.testTag("block_male_performers_switch")
                        )
                    },
                    onClick = { onBlockMalePerformersChange(!blockMalePerformers) }
                )
            }
            SettingsFooterCaption(
                text = "Display female performers only and exclude male performers from StashDB results."
            )
        }

        // 2. StashDB Scenes Filter
        Column {
            SettingsSectionHeader(
                text = stringResource(R.string.settings_filter_scenes_section)
            )
            GroupedCard {
                SettingsRow(
                    title = stringResource(R.string.settings_filter_hide_compilation_title),
                    trailing = {
                        AppSwitch(
                            checked = hideStashCompilations,
                            onCheckedChange = onHideStashCompilationsChange,
                            modifier = Modifier.testTag("hide_compilation_switch")
                        )
                    },
                    onClick = { onHideStashCompilationsChange(!hideStashCompilations) },
                    modifier = Modifier.testTag("hide_compilation_row")
                )
            }
            SettingsFooterCaption(
                text = stringResource(R.string.settings_filter_hide_compilation_caption)
            )
        }

        // 3. Studios Filter
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsSectionHeader(text = "Blocked Studios (${blockedStudioNames.size})")
                if (blockedStudioNames.isNotEmpty()) {
                    TextButton(
                        onClick = { showClearConfirmDialog = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = "Clear All",
                            color = settingsColors.danger,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            val displayedBlockedStudios = remember(blockedStudioNames) {
                blockedStudioNames.distinct()
            }
            val blockedStudiosListState = rememberLazyListState()

            GroupedCard(
                modifier = Modifier
                    .height(300.dp)
                    .testTag("blocked_studios_card")
            ) {
                SettingsRow(
                    title = "Enable Studio Filter",
                    iconRole = AppIconRole.SETTINGS_FILTER,
                    trailing = {
                        AppSwitch(
                            checked = enableStudioFilter,
                            onCheckedChange = onEnableStudioFilterChange,
                            modifier = Modifier.testTag("enable_studio_filter_switch")
                        )
                    },
                    onClick = { onEnableStudioFilterChange(!enableStudioFilter) }
                )

                SettingsDivider()

                if (displayedBlockedStudios.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 20.dp)
                            .testTag("blocked_studios_empty_state"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.SETTINGS_FILTER),
                                contentDescription = null,
                                tint = settingsColors.textSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = "No Blocked Studios",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 15.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = settingsColors.textPrimary
                            )
                            Text(
                                text = "Studios you block from StashDB will appear here.",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                color = settingsColors.textSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = blockedStudiosListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("blocked_studios_list")
                    ) {
                        itemsIndexed(
                            items = displayedBlockedStudios,
                            key = { _, studioName -> studioName }
                        ) { index, studioName ->
                            if (index > 0) {
                                SettingsDivider()
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = SettingsTokens.RowMinHeightSingle)
                                    .padding(
                                        horizontal = SettingsTokens.RowHorizontalPadding,
                                        vertical = 6.dp
                                    ),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(SettingsTokens.IconTextGap),
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp)
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.STUDIO),
                                        contentDescription = null,
                                        tint = settingsColors.textPrimary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column {
                                        Text(
                                            text = studioName,
                                            style = MaterialTheme.typography.bodyLarge.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 15.5.sp
                                            ),
                                            color = settingsColors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "Blocked from StashDB",
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                                            color = settingsColors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button) { onUnblockStudio(studioName) }
                                        .testTag("unblock_studio_button_$studioName"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(settingsColors.buttonContainer)
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Unblock",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = settingsColors.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            SettingsFooterCaption(
                text = "When enabled, scenes from blocked studios are excluded from StashDB feeds and searches."
            )
        }
    }
}
