package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import java.util.Locale

@Immutable
data class WebNotificationCatalogueItem(
    val id: String,
    val name: String,
    val avatarUrl: String = "",
    val badgeType: String = ""
)

@Composable
internal fun WebNotificationSourcesSection(
    sexMexEnabled: Boolean,
    isSexMexDeleted: Boolean,
    pornhubEnabled: Boolean,
    pornhubCatalogues: List<WebNotificationCatalogueItem>,
    enabledPornhubCatalogueIds: Set<String>,
    xhamsterEnabled: Boolean,
    xhamsterCatalogues: List<WebNotificationCatalogueItem>,
    enabledXhamsterCatalogueIds: Set<String>,
    onlyhavenEnabled: Boolean,
    savedOnlyhavenCreatorsCount: Int,
    onSexMexEnabledChange: (Boolean) -> Unit,
    onPornhubEnabledChange: (Boolean) -> Unit,
    onPornhubCatalogueToggle: (String, Boolean) -> Unit,
    onXhamsterEnabledChange: (Boolean) -> Unit,
    onXhamsterCatalogueToggle: (String, Boolean) -> Unit,
    onOnlyhavenEnabledChange: (Boolean) -> Unit,
    settingsColors: SettingsColors = rememberSettingsColors()
) {
    Column {
        SettingsSectionHeader(text = "Web & HTML sources")
        GroupedCard {
            // 1. Catalogue SexMex (single master switch)
            val sexMexChecked = sexMexEnabled && !isSexMexDeleted
            val sexMexSubtitle = when {
                isSexMexDeleted -> "Catalogue deleted"
                sexMexEnabled -> "Monitoring latest SexMex releases"
                else -> "Off"
            }
            SettingsRow(
                title = "Catalogue SexMex",
                subtitle = sexMexSubtitle,
                trailing = {
                    AppSwitch(
                        checked = sexMexChecked,
                        enabled = !isSexMexDeleted,
                        onCheckedChange = { onSexMexEnabledChange(it) },
                        modifier = Modifier.testTag("settings_notif_sexmex_switch")
                    )
                },
                onClick = if (isSexMexDeleted) null else ({ onSexMexEnabledChange(!sexMexEnabled) }),
                modifier = Modifier.testTag("settings_notif_sexmex_row")
            )

            SettingsDivider()

            // 2. Pornhub (master switch + expandable linked catalogues list)
            ExpandableWebCatalogueNotificationRow(
                title = "Pornhub",
                masterEnabled = pornhubEnabled,
                catalogues = pornhubCatalogues,
                enabledCatalogueIds = enabledPornhubCatalogueIds,
                emptyHint = "No Pornhub catalogues added yet. Add a model catalogue in Catalogues Management to enable alerts here.",
                testTagPrefix = "settings_notif_pornhub",
                onMasterEnabledChange = onPornhubEnabledChange,
                onCatalogueToggle = onPornhubCatalogueToggle,
                settingsColors = settingsColors
            )

            SettingsDivider()

            // 3. xHamster (master switch + expandable linked catalogues list)
            ExpandableWebCatalogueNotificationRow(
                title = "xHamster",
                masterEnabled = xhamsterEnabled,
                catalogues = xhamsterCatalogues,
                enabledCatalogueIds = enabledXhamsterCatalogueIds,
                emptyHint = "No xHamster catalogues added yet. Add a model catalogue in Catalogues Management to enable alerts here.",
                testTagPrefix = "settings_notif_xhamster",
                onMasterEnabledChange = onXhamsterEnabledChange,
                onCatalogueToggle = onXhamsterCatalogueToggle,
                settingsColors = settingsColors
            )

            SettingsDivider()

            // 4. Onlyhaven (single master switch for all saved creators)
            val onlyhavenSubtitle = when {
                savedOnlyhavenCreatorsCount <= 0 && onlyhavenEnabled -> "On · No saved creators yet"
                savedOnlyhavenCreatorsCount <= 0 -> "No saved creators yet"
                onlyhavenEnabled -> "Monitoring $savedOnlyhavenCreatorsCount saved creator${if (savedOnlyhavenCreatorsCount == 1) "" else "s"}"
                else -> "Off · $savedOnlyhavenCreatorsCount saved creator${if (savedOnlyhavenCreatorsCount == 1) "" else "s"}"
            }
            SettingsRow(
                title = "Onlyhaven",
                subtitle = onlyhavenSubtitle,
                trailing = {
                    AppSwitch(
                        checked = onlyhavenEnabled,
                        onCheckedChange = onOnlyhavenEnabledChange,
                        modifier = Modifier.testTag("settings_notif_onlyhaven_switch")
                    )
                },
                onClick = { onOnlyhavenEnabledChange(!onlyhavenEnabled) },
                modifier = Modifier.testTag("settings_notif_onlyhaven_row")
            )
        }
        SettingsFooterCaption(
            text = "Alerts for these sources work independently even if a catalogue is hidden from Home. Turning off a platform switch pauses alerts while keeping your selected catalogues saved."
        )
    }
}

@Composable
private fun ExpandableWebCatalogueNotificationRow(
    title: String,
    masterEnabled: Boolean,
    catalogues: List<WebNotificationCatalogueItem>,
    enabledCatalogueIds: Set<String>,
    emptyHint: String,
    testTagPrefix: String,
    onMasterEnabledChange: (Boolean) -> Unit,
    onCatalogueToggle: (String, Boolean) -> Unit,
    settingsColors: SettingsColors
) {
    var expanded by remember { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = SettingsMotion.MicroSpringFloat,
        label = "${testTagPrefix}_chevron_rotation"
    )

    val normalizedEnabledIds = remember(enabledCatalogueIds) {
        enabledCatalogueIds.mapTo(HashSet(enabledCatalogueIds.size)) {
            it.trim().lowercase(Locale.US)
        }
    }
    val selectedCount = remember(catalogues, normalizedEnabledIds) {
        catalogues.count { it.id.trim().lowercase(Locale.US) in normalizedEnabledIds }
    }
    val totalCount = catalogues.size

    val subtitle = remember(masterEnabled, selectedCount, totalCount) {
        when {
            totalCount == 0 -> if (masterEnabled) "On · No catalogues added" else "No catalogues added"
            masterEnabled && selectedCount > 0 ->
                "$selectedCount of $totalCount catalogue${if (totalCount == 1) "" else "s"} active"
            masterEnabled -> "On · Tap arrow to select catalogues"
            selectedCount > 0 -> "Paused · $selectedCount selected"
            else -> "Off · $totalCount catalogue${if (totalCount == 1) "" else "s"}"
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsTokens.RowMinHeightTwoLine)
                .clickable(onClick = { expanded = !expanded })
                .padding(
                    horizontal = SettingsTokens.RowHorizontalPadding,
                    vertical = SettingsTokens.RowVerticalPadding
                )
                .testTag("${testTagPrefix}_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 16.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = settingsColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 13.sp,
                        lineHeight = 17.sp
                    ),
                    color = settingsColors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(
                            role = Role.Button,
                            onClick = { expanded = !expanded }
                        )
                        .testTag("${testTagPrefix}_expand_button")
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.CHEVRON_DOWN),
                        contentDescription = if (expanded) "Collapse $title catalogues" else "Expand $title catalogues",
                        tint = settingsColors.chevron,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = chevronRotation }
                    )
                }

                AppSwitch(
                    checked = masterEnabled,
                    onCheckedChange = { nextEnabled ->
                        onMasterEnabledChange(nextEnabled)
                        if (nextEnabled && selectedCount == 0 && totalCount > 0) {
                            expanded = true
                        }
                    },
                    modifier = Modifier.testTag("${testTagPrefix}_master_switch")
                )
            }
        }

        SettingsExpandableVisibility(
            visible = expanded,
            label = "${testTagPrefix}_catalogues_expand"
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(settingsColors.fieldContainer.copy(alpha = 0.55f))
            ) {
                HorizontalDivider(
                    thickness = 0.8.dp,
                    color = settingsColors.divider
                )

                if (catalogues.isEmpty()) {
                    Text(
                        text = emptyHint,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        ),
                        color = settingsColors.textSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                    )
                } else {
                    if (!masterEnabled) {
                        Text(
                            text = "Paused — turn on $title above to receive alerts for selected catalogues.",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.5.sp,
                                lineHeight = 17.sp
                            ),
                            color = settingsColors.textSecondary,
                            modifier = Modifier.padding(
                                start = 24.dp,
                                end = 20.dp,
                                top = 12.dp,
                                bottom = 4.dp
                            )
                        )
                    }

                    catalogues.forEachIndexed { index, item ->
                        val normalizedId = item.id.trim().lowercase(Locale.US)
                        val isCatalogueEnabled = normalizedId in normalizedEnabledIds
                        WebNotificationCatalogueSubRow(
                            item = item,
                            platformLabel = title,
                            checked = isCatalogueEnabled,
                            masterEnabled = masterEnabled,
                            onCheckedChange = { enabled -> onCatalogueToggle(item.id, enabled) },
                            testTagPrefix = testTagPrefix,
                            settingsColors = settingsColors
                        )
                        if (index < catalogues.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 68.dp, end = 20.dp),
                                thickness = 0.7.dp,
                                color = settingsColors.divider
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WebNotificationCatalogueSubRow(
    item: WebNotificationCatalogueItem,
    platformLabel: String,
    checked: Boolean,
    masterEnabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTagPrefix: String,
    settingsColors: SettingsColors
) {
    val contentAlpha = if (masterEnabled) 1f else 0.62f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = { onCheckedChange(!checked) })
            .padding(
                start = 24.dp,
                end = SettingsTokens.RowHorizontalPadding,
                top = 8.dp,
                bottom = 8.dp
            )
            .testTag("${testTagPrefix}_catalogue_row_${item.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
                .graphicsLayer { alpha = contentAlpha },
            verticalAlignment = Alignment.CenterVertically
        ) {
            WebCatalogueSmallAvatar(
                avatarUrl = item.avatarUrl,
                fallbackLetter = item.name.firstOrNull()?.uppercaseChar()?.toString() ?: "C",
                settingsColors = settingsColors
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.5.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = settingsColors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.badgeType.ifBlank { platformLabel },
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    ),
                    color = settingsColors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        AppSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .graphicsLayer { alpha = if (masterEnabled) 1f else 0.68f }
                .testTag("${testTagPrefix}_catalogue_switch_${item.id}")
        )
    }
}

@Composable
private fun WebCatalogueSmallAvatar(
    avatarUrl: String,
    fallbackLetter: String,
    settingsColors: SettingsColors
) {
    val context = LocalContext.current
    val avatarSizePx = with(LocalDensity.current) { 32.dp.roundToPx() }
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(settingsColors.buttonContainer),
        contentAlignment = Alignment.Center
    ) {
        if (avatarUrl.isNotBlank()) {
            val request = remember(context, avatarUrl, avatarSizePx) {
                ImageRequest.Builder(context)
                    .data(avatarUrl)
                    .size(avatarSizePx, avatarSizePx)
                    .crossfade(false)
                    .build()
            }
            val painter = rememberAsyncImagePainter(model = request)
            val isLoaded = painter.state is AsyncImagePainter.State.Success
            if (!isLoaded) {
                Text(
                    text = fallbackLetter,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = settingsColors.textSecondary
                )
            }
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = fallbackLetter,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = settingsColors.textSecondary
            )
        }
    }
}
