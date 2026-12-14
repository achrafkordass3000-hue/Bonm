package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.entity.StudioEntity
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioDetailsDialog(
    studio: StudioEntity,
    existingNames: List<String> = emptyList(),
    showDeleteOption: Boolean = true,
    onDismiss: () -> Unit,
    onSave: (StudioEntity) -> Unit,
    onDeleteCascade: (String) -> Unit
) {
    var isAdjustMode by remember { mutableStateOf(false) }
    var confirmDeleteStudio by remember { mutableStateOf(false) }

    var editedName by remember(studio.id) { mutableStateOf(studio.name) }
    var editedLogoUrl by remember(studio.id) { mutableStateOf(studio.logoUrl ?: "") }

    val currentPreviewLogoUrl = editedLogoUrl.trim().ifBlank { studio.logoUrl ?: "" }
    val autoResolution = rememberResolvedStudioCircleBackground(
        logoUrl = currentPreviewLogoUrl,
        fallbackDrawableRes = if (currentPreviewLogoUrl.isBlank() && editedName.trim().equals("SexMex", ignoreCase = true)) R.drawable.ic_sexmex else null,
        manualBgColorHex = null
    )
    val autoColor = autoResolution.autoColor
    val autoFraction = remember(autoColor) {
        StudioLogoContrastAnalyzer.colorToGrayFraction(autoColor)
    }
    val autoHexString = remember(autoColor) {
        StudioLogoContrastAnalyzer.colorToHex(autoColor)
    }

    val initialFraction = remember(studio.id, studio.logoBgColor, autoFraction) {
        val bg = studio.logoBgColor
        if (!bg.isNullOrBlank()) {
            try {
                val parsed = android.graphics.Color.parseColor(bg)
                val r = android.graphics.Color.red(parsed)
                val g = android.graphics.Color.green(parsed)
                val b = android.graphics.Color.blue(parsed)
                ((r + g + b) / 3f) / 255f
            } catch (_: Exception) {
                autoFraction
            }
        } else {
            autoFraction
        }
    }
    var gradientFraction by remember(studio.id, studio.logoBgColor) { mutableFloatStateOf(initialFraction) }
    var isCustomBgEnabled by remember(studio.id, studio.logoBgColor) { mutableStateOf(!studio.logoBgColor.isNullOrBlank()) }

    LaunchedEffect(autoFraction, isCustomBgEnabled) {
        if (!isCustomBgEnabled) {
            gradientFraction = autoFraction
        }
    }

    val isDuplicateName = remember(editedName, existingNames, studio.name) {
        val trimmed = editedName.trim()
        trimmed.isNotEmpty() &&
            !trimmed.equals(studio.name, ignoreCase = true) &&
            existingNames.any { it.equals(trimmed, ignoreCase = true) }
    }

    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val isLight = isAppLightTheme()
    val circleBorderColor = if (isLight) Color.Black else Color.White
    val isBetaTestStudio = LocalBetaTestPrivacy.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val currentGray = (gradientFraction * 255).toInt().coerceIn(0, 255)
    val currentBgColor = if (isCustomBgEnabled) Color(currentGray, currentGray, currentGray) else autoColor
    val hexString = String.format(Locale.US, "#%02X%02X%02X", currentGray, currentGray, currentGray)

    SettingsModalBottomSheet(
        title = if (isAdjustMode) "Logo Background" else "Studio Details",
        onDismissRequest = {
            if (isAdjustMode) isAdjustMode = false else onDismiss()
        },
        sheetState = sheetState,
        colors = settingsColors,
        showHeader = false
    ) {
        AnimatedContent(
            targetState = isAdjustMode,
            transitionSpec = {
                (AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut).using(
                    SizeTransform(
                        clip = false,
                        sizeAnimationSpec = { _, _ -> AppMotion.DefaultIntSizeSpec }
                    )
                )
            },
            label = "studio_details_sheet_step"
        ) { adjustMode ->
            if (!adjustMode) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SettingsBottomSheetHeader(
                        title = "Studio Details",
                        subtitle = studio.name,
                        trailingAction = {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(accent.copy(alpha = 0.14f))
                                        .clickable(
                                            role = Role.Button,
                                            onClick = { isAdjustMode = true }
                                        )
                                        .testTag("adjust_studio_bg_button")
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.BRUSH_ADJUST),
                                        contentDescription = "Adjust Logo Background",
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(settingsColors.buttonContainer)
                                        .clickable(role = Role.Button, onClick = onDismiss)
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                                        contentDescription = "Close",
                                        tint = settingsColors.textPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        },
                        showCloseButton = false,
                        colors = settingsColors
                    )

                    GroupedCard(
                        colors = settingsColors,
                        contentPadding = PaddingValues(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SceneInputField(
                                value = editedName,
                                onValueChange = { editedName = it },
                                placeholder = "Name",
                                readOnly = false,
                                trailingIcon = {
                                    PasteTrailingIcon(onPaste = { editedName = it })
                                },
                                backgroundColor = settingsColors.fieldContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("studio_name_static_input")
                            )

                            SettingsExpandableVisibility(
                                visible = isDuplicateName,
                                label = "studio_duplicate_name_error"
                            ) {
                                Text(
                                    text = "A studio with this name already exists",
                                    color = settingsColors.danger,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }

                            SceneInputField(
                                value = editedLogoUrl,
                                onValueChange = { editedLogoUrl = it },
                                placeholder = "Image URL",
                                readOnly = false,
                                trailingIcon = {
                                    PasteTrailingIcon(onPaste = { editedLogoUrl = it })
                                },
                                backgroundColor = settingsColors.fieldContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("studio_image_static_input")
                            )
                        }
                    }

                    if (showDeleteOption) {
                        GroupedCard(colors = settingsColors) {
                            SettingsBottomSheetOptionRow(
                                title = "Delete Studio Scene",
                                subtitle = if (confirmDeleteStudio) {
                                    "Tap Confirm Delete below to remove '${studio.name}' and associated scenes"
                                } else {
                                    "Remove studio and all associated scenes"
                                },
                                iconRole = AppIconRole.DELETE,
                                danger = true,
                                onClick = { confirmDeleteStudio = !confirmDeleteStudio },
                                colors = settingsColors,
                                modifier = Modifier.testTag("delete_studio_cascade_button")
                            )

                            SettingsExpandableVisibility(
                                visible = confirmDeleteStudio,
                                label = "studio_delete_confirm_expand"
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    SettingsDivider(colors = settingsColors)
                                    Text(
                                        text = "Delete '${studio.name}' and all associated scenes without exception?",
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        color = settingsColors.danger,
                                        fontWeight = FontWeight.Medium
                                    )
                                    SettingsBottomSheetActionRow(
                                        secondaryLabel = "Cancel",
                                        onSecondaryClick = { confirmDeleteStudio = false },
                                        primaryLabel = "Confirm Delete",
                                        onPrimaryClick = {
                                            confirmDeleteStudio = false
                                            onDeleteCascade(studio.id)
                                        },
                                        isPrimaryDanger = true,
                                        colors = settingsColors
                                    )
                                }
                            }
                        }
                    }

                    SettingsBottomSheetActionRow(
                        secondaryLabel = "Close",
                        onSecondaryClick = onDismiss,
                        primaryLabel = "Save",
                        onPrimaryClick = {
                            val finalHex = if (isCustomBgEnabled) hexString else null
                            onSave(
                                studio.copy(
                                    name = editedName.trim().ifBlank { studio.name },
                                    logoUrl = editedLogoUrl.trim().ifEmpty { null },
                                    logoBgColor = finalHex
                                )
                            )
                            onDismiss()
                        },
                        primaryEnabled = editedName.isNotBlank() && !isDuplicateName,
                        useAccentPrimary = true,
                        primaryTestTag = "studio_details_save_button",
                        colors = settingsColors
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    SettingsBottomSheetHeader(
                        title = "Logo Background",
                        subtitle = editedName.trim().ifBlank { studio.name },
                        leadingAction = {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(settingsColors.buttonContainer)
                                    .clickable(
                                        role = Role.Button,
                                        onClick = { isAdjustMode = false }
                                    )
                                    .testTag("adjust_logo_bg_back_button")
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.BACK),
                                    contentDescription = "Back",
                                    tint = settingsColors.textPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        trailingAction = {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (!isCustomBgEnabled) accent.copy(alpha = 0.16f)
                                        else settingsColors.buttonContainer
                                    )
                                    .clickable(
                                        role = Role.Button,
                                        onClick = {
                                            isCustomBgEnabled = false
                                            gradientFraction = autoFraction
                                        }
                                    )
                                    .padding(horizontal = 14.dp)
                                    .testTag("studio_details_auto_bg_button")
                            ) {
                                Text(
                                    text = "Auto",
                                    color = if (!isCustomBgEnabled) accent else settingsColors.textSecondary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp
                                )
                            }
                        },
                        showCloseButton = false,
                        colors = settingsColors
                    )

                    Box(
                        modifier = Modifier
                            .size(164.dp)
                            .shadow(3.dp, CircleShape)
                            .clip(CircleShape)
                            .background(currentBgColor),
                        contentAlignment = Alignment.Center
                    ) {
                        if (currentPreviewLogoUrl.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .padding(20.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                AsyncImage(
                                    model = currentPreviewLogoUrl,
                                    contentDescription = studio.name,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .privacyImageBlur(isBetaTestStudio)
                                )
                                if (isBetaTestStudio) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(PrivacyScrim)
                                    )
                                }
                            }
                        } else {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.STUDIO),
                                    contentDescription = null,
                                    tint = settingsColors.textSecondary,
                                    modifier = Modifier.size(64.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .border(2.5.dp, circleBorderColor, CircleShape)
                        )
                    }

                    GroupedCard(
                        colors = settingsColors,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Background Color",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = settingsColors.textPrimary
                                )
                                Text(
                                    text = if (isCustomBgEnabled) hexString else "Auto ($autoHexString)",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                            }

                            GradientSlider(
                                value = gradientFraction,
                                onValueChange = {
                                    gradientFraction = it
                                    isCustomBgEnabled = true
                                },
                                currentColor = currentBgColor
                            )
                        }
                    }

                    SettingsBottomSheetActionRow(
                        secondaryLabel = "Back",
                        onSecondaryClick = { isAdjustMode = false },
                        primaryLabel = "Save",
                        onPrimaryClick = {
                            val finalHex = if (isCustomBgEnabled) hexString else null
                            onSave(
                                studio.copy(
                                    name = editedName.trim().ifBlank { studio.name },
                                    logoUrl = editedLogoUrl.trim().ifEmpty { null },
                                    logoBgColor = finalHex
                                )
                            )
                            onDismiss()
                        },
                        useAccentPrimary = true,
                        primaryTestTag = "studio_adjust_save_button",
                        colors = settingsColors
                    )
                }
            }
        }
    }
}
