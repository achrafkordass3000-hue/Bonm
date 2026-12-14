package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.entity.SettingsEntity
import com.example.network.GoogleTranslateService
import com.example.ui.SettingsSection
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.AppIconStyle
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsMainMenu(
    modifier: Modifier = Modifier,
    currentSettings: SettingsEntity,
    supabaseSyncState: com.example.ui.SupabaseSyncUiState = com.example.ui.SupabaseSyncUiState(),
    onNavigateTo: (SettingsSection) -> Unit
) {
    val settingsColors = rememberSettingsColors()

    val accountTitle = remember(supabaseSyncState.isAuthenticated, supabaseSyncState.username) {
        if (supabaseSyncState.isAuthenticated) {
            supabaseSyncState.username.trim().ifBlank { "Account" }
        } else {
            "Account"
        }
    }

    val accountSubtitle = remember(
        supabaseSyncState.isAuthenticated,
        supabaseSyncState.email,
        supabaseSyncState.awaitingEmailConfirmation
    ) {
        when {
            supabaseSyncState.isAuthenticated ->
                supabaseSyncState.email.trim().ifBlank { "Cloud sync, backup, security" }
            supabaseSyncState.awaitingEmailConfirmation ->
                "Pending email confirmation"
            else -> "Sign in, cloud sync, backup"
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
    ) {
        // Top Card: Account (moved to top of Settings)
        Column {
            SettingsSectionHeader(text = "Account")
            GroupedCard {
                SettingsRow(
                    title = accountTitle,
                    subtitle = accountSubtitle,
                    iconRole = AppIconRole.ACTOR,
                    avatarUrl = if (supabaseSyncState.isAuthenticated) supabaseSyncState.avatarUrl else null,
                    avatarPosX = supabaseSyncState.avatarPosX,
                    avatarPosY = supabaseSyncState.avatarPosY,
                    avatarZoom = supabaseSyncState.avatarZoom,
                    trailing = { SettingsNavigationChevron() },
                    onClick = { onNavigateTo(SettingsSection.PROFILE) },
                    modifier = Modifier.testTag("settings_profile_row")
                )
            }
        }

        // Group 1: Core Experience
        GroupedCard {
            SettingsRow(
                title = "Display",
                iconRole = AppIconRole.SETTINGS_DISPLAY,
                trailing = { SettingsNavigationChevron() },
                onClick = { onNavigateTo(SettingsSection.DISPLAY) },
                modifier = Modifier.testTag("settings_display_row")
            )
            SettingsDivider()
            SettingsRow(
                title = "Captions",
                iconRole = AppIconRole.SETTINGS_CAPTIONS,
                trailing = { SettingsNavigationChevron() },
                onClick = { onNavigateTo(SettingsSection.CAPTIONS) },
                modifier = Modifier.testTag("settings_captions_row")
            )
            SettingsDivider()
            SettingsRow(
                title = "Catalogues Management",
                iconRole = AppIconRole.SETTINGS_CATALOGUES,
                trailing = { SettingsNavigationChevron() },
                onClick = { onNavigateTo(SettingsSection.CATALOGUES_MANAGEMENT) },
                modifier = Modifier.testTag("settings_catalogues_row")
            )
            SettingsDivider()
            SettingsRow(
                title = "Notifications",
                iconRole = AppIconRole.NOTIFICATION,
                trailing = { SettingsNavigationChevron() },
                onClick = { onNavigateTo(SettingsSection.NOTIFICATIONS) },
                modifier = Modifier.testTag("settings_notifications_row")
            )
            SettingsDivider()
            SettingsRow(
                title = "Privacy",
                iconRole = AppIconRole.SETTINGS_PRIVACY,
                trailing = { SettingsNavigationChevron() },
                onClick = { onNavigateTo(SettingsSection.PRIVACY) },
                modifier = Modifier.testTag("settings_privacy_row")
            )
            SettingsDivider()
            SettingsRow(
                title = "Filter",
                iconRole = AppIconRole.SETTINGS_FILTER,
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (currentSettings.blockedStudioNames.isNotEmpty()) {
                            Text(
                                text = "${currentSettings.blockedStudioNames.size}",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = settingsColors.textSecondary
                            )
                        }
                        SettingsNavigationChevron()
                    }
                },
                onClick = { onNavigateTo(SettingsSection.FILTER) },
                modifier = Modifier.testTag("settings_filter_row")
            )
        }

        // Group 2: Services & Data
        GroupedCard {
            SettingsRow(
                title = "Integrations",
                iconRole = AppIconRole.SETTINGS_INTEGRATIONS,
                trailing = { SettingsNavigationChevron() },
                onClick = { onNavigateTo(SettingsSection.INTEGRATIONS) },
                modifier = Modifier.testTag("settings_integrations_row")
            )
            SettingsDivider()
            SettingsRow(
                title = "Sample Dataset",
                iconRole = AppIconRole.SETTINGS_SAMPLE_DATA,
                trailing = { SettingsNavigationChevron() },
                onClick = { onNavigateTo(SettingsSection.SAMPLE_DATA) },
                modifier = Modifier.testTag("settings_sample_data_row")
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDisplaySection(
    modifier: Modifier = Modifier,
    themeName: String,
    onThemeChange: (String) -> Unit,
    accentHex: String,
    onAccentChange: (String) -> Unit,
    showManagementCards: Boolean,
    onShowManagementCardsChange: (Boolean) -> Unit,
    adaptiveCoverAspectRatio: Boolean = true,
    onAdaptiveCoverAspectRatioChange: (Boolean) -> Unit = {},
    enableVideoPlayerGestures: Boolean,
    onEnableVideoPlayerGesturesChange: (Boolean) -> Unit,
    lockInlinePlayerPortrait: Boolean = true,
    onLockInlinePlayerPortraitChange: (Boolean) -> Unit = {},
    navBarTransparency: Float = 0.65f,
    onNavBarTransparencyChange: (Float) -> Unit = {},
    navBarBlurDp: Int = 24,
    onNavBarBlurDpChange: (Int) -> Unit = {},
    navBarActiveTabBlurDp: Int = 16,
    onNavBarActiveTabBlurDpChange: (Int) -> Unit = {},
    navBarActiveTabIntensity: Float = 0.6f,
    onNavBarActiveTabIntensityChange: (Float) -> Unit = {},
    edgeEffectEnabled: Boolean = false,
    onEdgeEffectEnabledChange: (Boolean) -> Unit = {},
    iconStyle: String = "OUTLINE",
    onIconStyleChange: (String) -> Unit = {},
    highQualityJavPhotoset: Boolean = false,
    onHighQualityJavPhotosetChange: (Boolean) -> Unit = {},
    showKanimeCatalogIcons: Boolean = false,
    onShowKanimeCatalogIconsChange: (Boolean) -> Unit = {},
    showSavedPerformerHeartBadge: Boolean = true,
    onShowSavedPerformerHeartBadgeChange: (Boolean) -> Unit = {},
    showHeaderIconCircles: Boolean = false,
    onShowHeaderIconCirclesChange: (Boolean) -> Unit = {},
    animationDurationMs: Int = AppMotion.DefaultNormalDurationMs,
    onAnimationDurationMsChange: (Int) -> Unit = {}
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
    ) {
        // 1. Mode (grouped checkmark list above Colour accent)
        NativeThemeSelector(
            selectedTheme = themeName,
            onSelectTheme = onThemeChange
        )

        // 2. Colour accent (horizontal circular swatch bar below Mode)
        ColorPalettePicker(
            selectedId = accentHex,
            onSelectPalette = onAccentChange
        )

        // 3. Style Group
        var showIconStyleDialog by remember { mutableStateOf(false) }
        val parsedIconStyleEnum = AppIconStyle.fromName(iconStyle)
        val activeIconStyleEnum = if (parsedIconStyleEnum == AppIconStyle.SOLID) {
            AppIconStyle.OUTLINE
        } else {
            parsedIconStyleEnum
        }

        Column {
            SettingsSectionHeader(text = "Style")
            GroupedCard {
                SettingsRow(
                    title = stringResource(id = R.string.settings_icon_style_title),
                    trailing = {
                        SettingsValueChevron(
                            value = activeIconStyleEnum.label,
                            colors = settingsColors
                        )
                    },
                    onClick = { showIconStyleDialog = true },
                    modifier = Modifier.testTag("settings_icon_style_row")
                )

                SettingsDivider()

                SettingsRow(
                    title = "Edge Effect",
                    subtitle = "Add a soft, thin edge frame around cards",
                    trailing = {
                        AppSwitch(
                            checked = edgeEffectEnabled,
                            onCheckedChange = onEdgeEffectEnabledChange,
                            modifier = Modifier.testTag("edge_effect_switch")
                        )
                    },
                    onClick = { onEdgeEffectEnabledChange(!edgeEffectEnabled) }
                )

                SettingsDivider()

                SettingsRow(
                    title = stringResource(id = R.string.settings_kanime_catalog_icons_title),
                    subtitle = stringResource(id = R.string.settings_kanime_catalog_icons_subtitle),
                    trailing = {
                        AppSwitch(
                            checked = showKanimeCatalogIcons,
                            onCheckedChange = onShowKanimeCatalogIconsChange,
                            modifier = Modifier.testTag("kanime_catalog_icons_switch")
                        )
                    },
                    onClick = { onShowKanimeCatalogIconsChange(!showKanimeCatalogIcons) },
                    modifier = Modifier.testTag("settings_kanime_catalog_icons_row")
                )

                SettingsDivider()

                SettingsRow(
                    title = "Saved Performer Heart Badge",
                    subtitle = "Show a heart badge on performer circles in Scene Details when saved in favorites",
                    trailing = {
                        AppSwitch(
                            checked = showSavedPerformerHeartBadge,
                            onCheckedChange = onShowSavedPerformerHeartBadgeChange,
                            modifier = Modifier.testTag("saved_performer_heart_badge_switch")
                        )
                    },
                    onClick = { onShowSavedPerformerHeartBadgeChange(!showSavedPerformerHeartBadge) },
                    modifier = Modifier.testTag("settings_saved_performer_heart_badge_row")
                )

                SettingsDivider()

                SettingsRow(
                    title = "Header Icon Circles",
                    subtitle = "Show circular backgrounds behind top bar icons across all screens",
                    trailing = {
                        AppSwitch(
                            checked = showHeaderIconCircles,
                            onCheckedChange = onShowHeaderIconCirclesChange,
                            modifier = Modifier.testTag("header_icon_circles_switch")
                        )
                    },
                    onClick = { onShowHeaderIconCirclesChange(!showHeaderIconCircles) },
                    modifier = Modifier.testTag("settings_header_icon_circles_row")
                )
            }
        }

        // 3b. Animation & Navigation Speed Control (in ms)
        val clampedAnimationMs = animationDurationMs.coerceIn(AppMotion.MinDurationMs, AppMotion.MaxDurationMs)
        var draftAnimationMs by remember(clampedAnimationMs) { mutableStateOf(clampedAnimationMs) }
        val isDefaultAnimationMs = draftAnimationMs == AppMotion.DefaultNormalDurationMs
        Column {
            SettingsSectionHeader(text = "Animation & Navigation")
            GroupedCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Animation & Transition Speed",
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontSize = 16.sp,
                                    lineHeight = 21.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = settingsColors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (isDefaultAnimationMs) "Default normal speed (${AppMotion.DefaultNormalDurationMs} ms)" else "Custom transition duration",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                ),
                                color = settingsColors.textSecondary
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!isDefaultAnimationMs) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(settingsColors.buttonContainer)
                                        .clickable {
                                            draftAnimationMs = AppMotion.DefaultNormalDurationMs
                                            AppMotion.updateDurationMs(AppMotion.DefaultNormalDurationMs)
                                            onAnimationDurationMsChange(AppMotion.DefaultNormalDurationMs)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                        .testTag("animation_speed_reset_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Reset",
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp
                                        ),
                                        color = settingsColors.textPrimary
                                    )
                                }
                            }

                            Text(
                                text = "$draftAnimationMs ms",
                                style = MaterialTheme.typography.labelLarge.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.5.sp
                                ),
                                color = accent,
                                modifier = Modifier.testTag("animation_speed_ms_value")
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp)
                    ) {
                        SmoothFluidSlider(
                            value = draftAnimationMs.toFloat(),
                            onValueChange = { rawValue ->
                                val roundedMs = ((rawValue.roundToInt() + 5) / 10 * 10)
                                    .coerceIn(AppMotion.MinDurationMs, AppMotion.MaxDurationMs)
                                draftAnimationMs = roundedMs
                                AppMotion.updateDurationMs(roundedMs)
                            },
                            onValueChangeFinished = {
                                if (draftAnimationMs != clampedAnimationMs) {
                                    onAnimationDurationMsChange(draftAnimationMs)
                                }
                            },
                            valueRange = AppMotion.MinDurationMs.toFloat()..AppMotion.MaxDurationMs.toFloat(),
                            activeColor = accent,
                            inactiveTrackColor = settingsColors.divider.copy(alpha = 0.25f),
                            trackHeight = 7.dp,
                            thumbDiameter = 18.dp,
                            expandedThumbDiameter = 22.dp,
                            testTag = "animation_speed_ms_slider",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${AppMotion.MinDurationMs} ms",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = settingsColors.textSecondary
                        )
                        Text(
                            text = "${AppMotion.DefaultNormalDurationMs} ms (Default)",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.sp,
                                fontWeight = if (isDefaultAnimationMs) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (isDefaultAnimationMs) settingsColors.textPrimary else settingsColors.textSecondary
                        )
                        Text(
                            text = "${AppMotion.MaxDurationMs} ms",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = settingsColors.textSecondary
                        )
                    }
                }
            }
            SettingsFooterCaption(
                text = "Controls the global animation and screen transition duration in milliseconds across the entire app."
            )
        }

        if (showIconStyleDialog) {
            SettingsModalBottomSheet(
                title = stringResource(id = R.string.settings_icon_style_title),
                subtitle = "Choose the icon library style across the app",
                onDismissRequest = { showIconStyleDialog = false },
                colors = settingsColors,
                modifier = Modifier.testTag("icon_style_picker_dialog")
            ) {
                val animatedDismiss = LocalBottomSheetDismiss.current ?: { showIconStyleDialog = false }
                IconStyleSelector(
                    selectedStyle = iconStyle,
                    onSelectStyle = { selected ->
                        onIconStyleChange(selected)
                        animatedDismiss()
                    }
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = animatedDismiss,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = settingsColors.buttonContainer,
                        contentColor = settingsColors.textPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = "Done",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.5.sp
                    )
                }
            }
        }

        // 4. Navigation Bar Controls Group (silky single-driver expandable card)
        var navBarExpanded by remember { mutableStateOf(false) }
        val navBarChevronRotation by animateFloatAsState(
            targetValue = if (navBarExpanded) 180f else 0f,
            animationSpec = SettingsMotion.MicroSpringFloat,
            label = "navbar_expand_chevron"
        )
        Column {
            SettingsSectionHeader(text = "Navigation Bar")
            GroupedCard {
                SettingsRow(
                    title = "Appearance & Blur",
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${(navBarTransparency * 100).roundToInt()}%",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = settingsColors.textSecondary
                            )
                            Icon(
                                imageVector = appIcon(AppIconRole.CHEVRON_DOWN),
                                contentDescription = if (navBarExpanded) "Collapse" else "Expand",
                                tint = settingsColors.chevron,
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { rotationZ = navBarChevronRotation }
                            )
                        }
                    },
                    onClick = { navBarExpanded = !navBarExpanded },
                    modifier = Modifier.testTag("navbar_controls_toggle_row")
                )

                SettingsExpandableVisibility(visible = navBarExpanded, label = "navbar_controls_expand") {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider()
                        Column(
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            NavBarSliderItem(
                                title = "Transparency",
                                formatDisplay = { "${(it * 100).roundToInt()}%" },
                                icon = appIcon(AppIconRole.OPACITY),
                                value = navBarTransparency,
                                valueRange = 0f..1f,
                                onValueChangeFinished = { onNavBarTransparencyChange(it.coerceIn(0f, 1f)) },
                                testTag = "navbar_transparency_slider",
                                accent = accent,
                                settingsColors = settingsColors
                            )

                            NavBarSliderItem(
                                title = "Background Blur",
                                formatDisplay = { "${it.roundToInt()} dp" },
                                icon = appIcon(AppIconRole.BLUR),
                                value = navBarBlurDp.toFloat(),
                                valueRange = 0f..40f,
                                onValueChangeFinished = { onNavBarBlurDpChange(it.roundToInt().coerceIn(0, 40)) },
                                testTag = "navbar_blur_slider",
                                accent = accent,
                                settingsColors = settingsColors
                            )

                            NavBarSliderItem(
                                title = "Active Tab Blur",
                                formatDisplay = { "${it.roundToInt()} dp" },
                                icon = appIcon(AppIconRole.BLUR),
                                value = navBarActiveTabBlurDp.toFloat(),
                                valueRange = 0f..40f,
                                onValueChangeFinished = { onNavBarActiveTabBlurDpChange(it.roundToInt().coerceIn(0, 40)) },
                                testTag = "navbar_active_tab_blur_slider",
                                accent = accent,
                                settingsColors = settingsColors
                            )

                            NavBarSliderItem(
                                title = "Active Tab Intensity",
                                formatDisplay = { "${(it * 100).roundToInt()}%" },
                                icon = appIcon(AppIconRole.TUNE),
                                value = navBarActiveTabIntensity,
                                valueRange = 0f..1f,
                                onValueChangeFinished = { onNavBarActiveTabIntensityChange(it.coerceIn(0f, 1f)) },
                                testTag = "navbar_active_tab_intensity_slider",
                                accent = accent,
                                settingsColors = settingsColors
                            )
                        }
                    }
                }
            }
            SettingsFooterCaption(text = "Adjust floating navigation bar transparency, blur radius, and active tab highlight.")
        }

        // 5. Layout & Playback Group
        Column {
            SettingsSectionHeader(text = "Layout & Playback")
            GroupedCard {
                SettingsRow(
                    title = "Cards Layout",
                    subtitle = "Display cards for Actors and Studios management",
                    trailing = {
                        AppSwitch(
                            checked = showManagementCards,
                            onCheckedChange = onShowManagementCardsChange,
                            modifier = Modifier.testTag("cards_management_switch")
                        )
                    },
                    onClick = { onShowManagementCardsChange(!showManagementCards) }
                )

                SettingsDivider()

                SettingsRow(
                    title = "Adaptive Cover Aspect Ratio",
                    subtitle = "Match cover images' natural dimensions and smoothly transition to 16:9 during video playback",
                    trailing = {
                        AppSwitch(
                            checked = adaptiveCoverAspectRatio,
                            onCheckedChange = onAdaptiveCoverAspectRatioChange,
                            modifier = Modifier.testTag("adaptive_cover_aspect_ratio_switch")
                        )
                    },
                    onClick = { onAdaptiveCoverAspectRatioChange(!adaptiveCoverAspectRatio) }
                )

                SettingsDivider()

                SettingsRow(
                    title = "Player Gestures",
                    subtitle = "Control volume and brightness via vertical swipes in the video overlay player",
                    trailing = {
                        AppSwitch(
                            checked = enableVideoPlayerGestures,
                            onCheckedChange = onEnableVideoPlayerGesturesChange,
                            modifier = Modifier.testTag("player_gestures_switch")
                        )
                    },
                    onClick = { onEnableVideoPlayerGesturesChange(!enableVideoPlayerGestures) }
                )

                SettingsDivider()

                SettingsRow(
                    title = "Lock Card Player Orientation",
                    subtitle = "Keep portrait lock during inline card playback while allowing fullscreen landscape",
                    trailing = {
                        AppSwitch(
                            checked = lockInlinePlayerPortrait,
                            onCheckedChange = onLockInlinePlayerPortraitChange,
                            modifier = Modifier.testTag("lock_inline_player_portrait_switch")
                        )
                    },
                    onClick = { onLockInlinePlayerPortraitChange(!lockInlinePlayerPortrait) }
                )

                SettingsDivider()

                SettingsRow(
                    title = "High Quality JAV Photoset",
                    subtitle = "Load original full-resolution DMM photos directly in Scene Details and Photoset",
                    trailing = {
                        AppSwitch(
                            checked = highQualityJavPhotoset,
                            onCheckedChange = onHighQualityJavPhotosetChange,
                            modifier = Modifier.testTag("high_quality_jav_photoset_switch")
                        )
                    },
                    onClick = { onHighQualityJavPhotosetChange(!highQualityJavPhotoset) }
                )
            }
        }
    }
}

@Composable
fun SettingsPrivacySection(
    modifier: Modifier = Modifier,
    betaTestPrivacy: Boolean,
    onBetaTestPrivacyChange: (Boolean) -> Unit,
    isPasscodeEnabled: Boolean,
    passcodeHash: String,
    onEnablePasscode: (String) -> Unit,
    onDisablePasscode: () -> Unit,
    onChangePasscode: (String) -> Unit
) {
    var activeDialogMode by remember { mutableStateOf<PasscodeDialogMode?>(null) }

    if (activeDialogMode != null) {
        PasscodeSetupDialog(
            mode = activeDialogMode!!,
            storedHash = passcodeHash,
            onSuccess = { newPin ->
                when (activeDialogMode) {
                    PasscodeDialogMode.SETUP_NEW -> {
                        if (newPin != null) onEnablePasscode(newPin)
                    }
                    PasscodeDialogMode.VERIFY_TO_DISABLE -> {
                        onDisablePasscode()
                    }
                    PasscodeDialogMode.CHANGE_OLD, PasscodeDialogMode.CHANGE_NEW -> {
                        if (newPin != null) onChangePasscode(newPin)
                    }
                    null -> {}
                }
                activeDialogMode = null
            },
            onDismiss = { activeDialogMode = null }
        )
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
    ) {
        // App Security & Lock Section
        Column {
            SettingsSectionHeader(text = "App Security")
            GroupedCard {
                SettingsRow(
                    title = "App Passcode Lock",
                    imageVector = appIcon(if (isPasscodeEnabled) AppIconRole.LOCK else AppIconRole.LOCK_OPEN),
                    trailing = {
                        AppSwitch(
                            checked = isPasscodeEnabled,
                            onCheckedChange = { enable ->
                                activeDialogMode = if (enable) {
                                    PasscodeDialogMode.SETUP_NEW
                                } else {
                                    PasscodeDialogMode.VERIFY_TO_DISABLE
                                }
                            },
                            modifier = Modifier.testTag("app_passcode_switch")
                        )
                    },
                    onClick = {
                        activeDialogMode = if (isPasscodeEnabled) {
                            PasscodeDialogMode.VERIFY_TO_DISABLE
                        } else {
                            PasscodeDialogMode.SETUP_NEW
                        }
                    }
                )

                SettingsExpandableVisibility(visible = isPasscodeEnabled) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider()
                        SettingsRow(
                            title = "Change Passcode",
                            imageVector = appIcon(AppIconRole.KEY),
                            trailing = { SettingsNavigationChevron() },
                            onClick = { activeDialogMode = PasscodeDialogMode.CHANGE_OLD }
                        )
                    }
                }
            }
            SettingsFooterCaption(
                text = if (isPasscodeEnabled) {
                    "Application is protected by a 4-digit numeric code required upon launch."
                } else {
                    "Protect access to the app with a 4-digit numeric passcode on launch."
                }
            )
        }

        // Media Privacy Blur Section
        Column {
            SettingsSectionHeader(text = "Media Privacy")
            GroupedCard {
                SettingsRow(
                    title = "Beta Test Privacy",
                    trailing = {
                        AppSwitch(
                            checked = betaTestPrivacy,
                            onCheckedChange = onBetaTestPrivacyChange,
                            modifier = Modifier.testTag("beta_test_privacy_switch")
                        )
                    },
                    onClick = { onBetaTestPrivacyChange(!betaTestPrivacy) }
                )
            }
            SettingsFooterCaption(
                text = "Applies a privacy blur to obscure image content across all screens while keeping browsing active."
            )
        }
    }
}

@Composable
fun SettingsSampleDataSection(
    modifier: Modifier = Modifier,
    sampleDataStatus: String,
    accentColor: Color,
    isProcessing: Boolean = false,
    onLoadSample: () -> Unit,
    onClearSample: () -> Unit
) {
    val settingsColors = rememberSettingsColors()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
    ) {
        Column {
            SettingsSectionHeader(text = "Sample Dataset")
            GroupedCard {
                SettingsRow(
                    title = if (isProcessing) "Processing Sample Dataset..." else "Load Sample Dataset",
                    iconRole = AppIconRole.ADD,
                    trailing = {
                        if (isProcessing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = accentColor
                            )
                        } else {
                            SettingsNavigationChevron()
                        }
                    },
                    onClick = if (isProcessing) null else onLoadSample,
                    modifier = Modifier.testTag("sample_data_load_row")
                )
                SettingsDivider()
                SettingsRow(
                    title = "Clear Sample Dataset",
                    iconRole = AppIconRole.DELETE,
                    danger = true,
                    onClick = if (isProcessing) null else onClearSample,
                    modifier = Modifier.testTag("sample_data_clear_row")
                )

                SettingsExpandableVisibility(visible = sampleDataStatus.isNotEmpty()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider()
                        Text(
                            text = sampleDataStatus,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = settingsColors.textSecondary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                        )
                    }
                }
            }
            SettingsFooterCaption(
                text = "Populate studios, actors, and sample scenes for testing, or remove all sample entries from the local database."
            )
        }
    }
}

/**
 * Clean, streamlined Notifications settings matching the flat reference style:
 * 1. Allow notifications toggle card + helper caption underneath
 * 2. Send Test Notification card + inline feedback + helper caption
 * 3. Battery protection card (Smart Power Guard + direct Battery Optimization) + helper caption
 */
@Composable
fun SettingsNotificationsSection(
    modifier: Modifier = Modifier,
    hasPermission: Boolean,
    isSendingTest: Boolean = false,
    statusMessage: String,
    monitoredActorsCount: Int,
    monitoredStudiosCount: Int,
    sexMexNotificationsEnabled: Boolean = false,
    isSexMexDeleted: Boolean = false,
    pornhubNotificationsEnabled: Boolean = false,
    pornhubCatalogues: List<WebNotificationCatalogueItem> = emptyList(),
    enabledPornhubCatalogueIds: Set<String> = emptySet(),
    xhamsterNotificationsEnabled: Boolean = false,
    xhamsterCatalogues: List<WebNotificationCatalogueItem> = emptyList(),
    enabledXhamsterCatalogueIds: Set<String> = emptySet(),
    onlyhavenNotificationsEnabled: Boolean = false,
    savedOnlyhavenCreatorsCount: Int = 0,
    smartPowerGuardEnabled: Boolean = true,
    isBatteryOptimizationIgnored: Boolean = false,
    onRequestPermission: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onSexMexNotificationsChange: (Boolean) -> Unit = {},
    onPornhubNotificationsChange: (Boolean) -> Unit = {},
    onPornhubCatalogueNotificationChange: (String, Boolean) -> Unit = { _, _ -> },
    onXhamsterNotificationsChange: (Boolean) -> Unit = {},
    onXhamsterCatalogueNotificationChange: (String, Boolean) -> Unit = { _, _ -> },
    onOnlyhavenNotificationsChange: (Boolean) -> Unit = {},
    onSendTestNotification: () -> Unit = {},
    onSmartPowerGuardChange: (Boolean) -> Unit = {},
    onOpenBatteryOptimizationSettings: () -> Unit = {}
) {
    val settingsColors = rememberSettingsColors()

    val monitoredActorsTotal = monitoredActorsCount +
        if (onlyhavenNotificationsEnabled) savedOnlyhavenCreatorsCount else 0
    val monitoredWebCataloguesCount = remember(
        sexMexNotificationsEnabled,
        isSexMexDeleted,
        pornhubNotificationsEnabled,
        pornhubCatalogues,
        enabledPornhubCatalogueIds,
        xhamsterNotificationsEnabled,
        xhamsterCatalogues,
        enabledXhamsterCatalogueIds
    ) {
        val sexMex = if (sexMexNotificationsEnabled && !isSexMexDeleted) 1 else 0
        val ph = if (pornhubNotificationsEnabled) {
            pornhubCatalogues.count { it.id.trim().lowercase(java.util.Locale.US) in enabledPornhubCatalogueIds }
        } else 0
        val xh = if (xhamsterNotificationsEnabled) {
            xhamsterCatalogues.count { it.id.trim().lowercase(java.util.Locale.US) in enabledXhamsterCatalogueIds }
        } else 0
        sexMex + ph + xh
    }
    val allowSummaryText = remember(monitoredActorsTotal, monitoredStudiosCount, monitoredWebCataloguesCount) {
        if (monitoredWebCataloguesCount > 0) {
            "Be notified when new scenes are released for your $monitoredActorsTotal actors, $monitoredStudiosCount studios, and $monitoredWebCataloguesCount enabled web catalogue${if (monitoredWebCataloguesCount == 1) "" else "s"}."
        } else {
            "Be notified when new scenes are released for your $monitoredActorsTotal actors and $monitoredStudiosCount studios."
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
    ) {
        // 1. Allow Notifications
        Column {
            GroupedCard {
                SettingsRow(
                    title = "Allow notifications",
                    trailing = {
                        AppSwitch(
                            checked = hasPermission,
                            onCheckedChange = { wantEnabled ->
                                if (wantEnabled && !hasPermission) {
                                    onRequestPermission()
                                } else {
                                    onOpenSystemSettings()
                                }
                            },
                            modifier = Modifier.testTag("settings_allow_notifications_switch")
                        )
                    },
                    onClick = if (hasPermission) onOpenSystemSettings else onRequestPermission,
                    modifier = Modifier.testTag("settings_grant_notification_permission_button")
                )
            }
            SettingsFooterCaption(text = allowSummaryText)
        }

        // 2. Web & HTML Sources (SexMex, Pornhub, xHamster, Onlyhaven)
        WebNotificationSourcesSection(
            sexMexEnabled = sexMexNotificationsEnabled,
            isSexMexDeleted = isSexMexDeleted,
            pornhubEnabled = pornhubNotificationsEnabled,
            pornhubCatalogues = pornhubCatalogues,
            enabledPornhubCatalogueIds = enabledPornhubCatalogueIds,
            xhamsterEnabled = xhamsterNotificationsEnabled,
            xhamsterCatalogues = xhamsterCatalogues,
            enabledXhamsterCatalogueIds = enabledXhamsterCatalogueIds,
            onlyhavenEnabled = onlyhavenNotificationsEnabled,
            savedOnlyhavenCreatorsCount = savedOnlyhavenCreatorsCount,
            onSexMexEnabledChange = onSexMexNotificationsChange,
            onPornhubEnabledChange = onPornhubNotificationsChange,
            onPornhubCatalogueToggle = onPornhubCatalogueNotificationChange,
            onXhamsterEnabledChange = onXhamsterNotificationsChange,
            onXhamsterCatalogueToggle = onXhamsterCatalogueNotificationChange,
            onOnlyhavenEnabledChange = onOnlyhavenNotificationsChange,
            settingsColors = settingsColors
        )

        // 3. Send Test Notification
        Column {
            SettingsSectionHeader(text = "Testing")
            GroupedCard {
                SettingsRow(
                    title = if (isSendingTest) "Sending Test Notification..." else "Send Test Notification",
                    subtitle = "Preview a real scene notification on this device",
                    iconRole = AppIconRole.NOTIFICATION,
                    trailing = {
                        if (isSendingTest) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = settingsColors.textPrimary
                            )
                        } else {
                            SettingsNavigationChevron()
                        }
                    },
                    onClick = if (isSendingTest) null else onSendTestNotification,
                    modifier = Modifier.testTag("settings_send_test_notification_button")
                )

                SettingsExpandableVisibility(
                    visible = statusMessage.isNotBlank(),
                    label = "notification_status_feedback"
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider()
                        Text(
                            text = statusMessage,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            ),
                            color = settingsColors.textSecondary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                        )
                    }
                }
            }
            SettingsFooterCaption(
                text = "Sends a sample alert immediately so you can confirm sound and notification delivery."
            )
        }

        // 3. Battery Protection (matches reference Devices card + footer style)
        Column {
            SettingsSectionHeader(text = "Battery protection")
            GroupedCard {
                SettingsRow(
                    title = "Smart Power Guard",
                    trailing = {
                        AppSwitch(
                            checked = smartPowerGuardEnabled,
                            onCheckedChange = onSmartPowerGuardChange,
                            modifier = Modifier.testTag("settings_smart_power_guard_switch")
                        )
                    },
                    onClick = { onSmartPowerGuardChange(!smartPowerGuardEnabled) },
                    modifier = Modifier.testTag("settings_smart_power_guard_row")
                )

                SettingsDivider()

                SettingsRow(
                    title = "Battery Optimization",
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (isBatteryOptimizationIgnored) "Unrestricted" else "Optimize",
                                color = if (isBatteryOptimizationIgnored) {
                                    settingsColors.textSecondary
                                } else {
                                    settingsColors.danger
                                },
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            SettingsNavigationChevron()
                        }
                    },
                    onClick = onOpenBatteryOptimizationSettings,
                    modifier = Modifier.testTag("settings_battery_optimization_button")
                )
            }
            SettingsFooterCaption(
                text = "Smart Power Guard pauses automatic checks on Low Battery, Battery Saver, or Data Saver. Set Battery Optimization to Unrestricted for timely closed-app alerts."
            )
        }
    }
}

@Composable
private fun NavBarSliderItem(
    title: String,
    formatDisplay: (Float) -> String,
    icon: ImageVector,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChangeFinished: (Float) -> Unit,
    testTag: String,
    accent: Color,
    settingsColors: SettingsColors
) {
    var draftValue by remember(value) {
        mutableStateOf(value.coerceIn(valueRange.start, valueRange.endInclusive))
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = settingsColors.textPrimary,
                    modifier = Modifier.size(19.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    ),
                    color = settingsColors.textPrimary
                )
            }

            Text(
                text = formatDisplay(draftValue),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp
                ),
                color = settingsColors.textSecondary
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp)
        ) {
            SmoothFluidSlider(
                value = draftValue,
                onValueChange = { raw ->
                    draftValue = raw.coerceIn(valueRange.start, valueRange.endInclusive)
                },
                onValueChangeFinished = {
                    onValueChangeFinished(draftValue)
                },
                valueRange = valueRange,
                activeColor = accent,
                inactiveTrackColor = settingsColors.divider.copy(alpha = 0.25f),
                trackHeight = 7.dp,
                thumbDiameter = 18.dp,
                expandedThumbDiameter = 22.dp,
                testTag = testTag,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun SettingsCaptionsSection(
    modifier: Modifier = Modifier,
    enableSubtitleCat: Boolean,
    onEnableSubtitleCatChange: (Boolean) -> Unit,
    preferredCaptionLang: String,
    onPreferredCaptionLangChange: (String) -> Unit,
    translateDescriptions: Boolean = true,
    onTranslateDescriptionsChange: (Boolean) -> Unit = {},
    descriptionTargetLang: String = "ar",
    onDescriptionTargetLangChange: (String) -> Unit = {},
    manhwaTranslationTargetLang: String = "ar",
    onManhwaTranslationTargetLangChange: (String) -> Unit = {},
    manhwaTranslationProvider: String = "GOOGLE",
    onManhwaTranslationProviderChange: (String) -> Unit = {}
) {
    val settingsColors = rememberSettingsColors()
    var showPreferredCaptionLangDialog by remember { mutableStateOf(false) }
    var showDescriptionTargetLangDialog by remember { mutableStateOf(false) }
    var showManhwaTargetLangDialog by remember { mutableStateOf(false) }
    var showManhwaProviderDialog by remember { mutableStateOf(false) }

    val preferredCaptionDisplay = remember(preferredCaptionLang) {
        GoogleTranslateService.getLanguageDisplayName(preferredCaptionLang)
    }
    val descriptionTargetDisplay = remember(descriptionTargetLang) {
        GoogleTranslateService.getLanguageDisplayName(descriptionTargetLang)
    }
    val manhwaTargetDisplay = remember(manhwaTranslationTargetLang) {
        GoogleTranslateService.getLanguageDisplayName(manhwaTranslationTargetLang)
    }
    val manhwaProviderDisplay = remember(manhwaTranslationProvider) {
        if (manhwaTranslationProvider.equals("AI", ignoreCase = true)) {
            "AI (Gemini)"
        } else {
            "Google Translate"
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
    ) {
        // 1. SubtitleCat Source & Preferred Language
        Column {
            SettingsSectionHeader(text = "Subtitle Source")

            GroupedCard {
                SettingsRow(
                    title = "SubtitleCat",
                    iconRole = AppIconRole.SUBTITLE_CAT,
                    trailing = {
                        AppSwitch(
                            checked = enableSubtitleCat,
                            onCheckedChange = onEnableSubtitleCatChange,
                            modifier = Modifier.testTag("subtitlecat_switch")
                        )
                    },
                    onClick = { onEnableSubtitleCatChange(!enableSubtitleCat) },
                    modifier = Modifier.testTag("subtitlecat_row")
                )

                SettingsDivider()

                SettingsRow(
                    title = "Preferred Language",
                    iconRole = AppIconRole.LANGUAGE_WEB,
                    trailing = {
                        SettingsValueChevron(
                            value = preferredCaptionDisplay,
                            colors = settingsColors
                        )
                    },
                    onClick = { showPreferredCaptionLangDialog = true },
                    modifier = Modifier.testTag("preferred_caption_language_row")
                )
            }
            SettingsFooterCaption(
                text = "Automatically capture JAV subtitles by code from subtitlecat.com in your preferred language."
            )
        }

        // 2. Description Translation
        Column {
            SettingsSectionHeader(text = "Description Translation")

            GroupedCard {
                SettingsRow(
                    title = "Translate Descriptions",
                    iconRole = AppIconRole.TRANSLATE,
                    trailing = {
                        AppSwitch(
                            checked = translateDescriptions,
                            onCheckedChange = onTranslateDescriptionsChange,
                            modifier = Modifier.testTag("translate_descriptions_switch")
                        )
                    },
                    onClick = { onTranslateDescriptionsChange(!translateDescriptions) },
                    modifier = Modifier.testTag("translate_descriptions_row")
                )

                SettingsExpandableVisibility(visible = translateDescriptions) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SettingsDivider()
                        SettingsRow(
                            title = "Target Language",
                            iconRole = AppIconRole.LANGUAGE_WEB,
                            trailing = {
                                SettingsValueChevron(
                                    value = descriptionTargetDisplay,
                                    colors = settingsColors
                                )
                            },
                            onClick = { showDescriptionTargetLangDialog = true },
                            modifier = Modifier.testTag("description_target_language_row")
                        )
                    }
                }
            }
            SettingsFooterCaption(
                text = "Translate scene and episode descriptions online with Google Translate in Scene Details and Kanime."
            )
        }

        // 3. Manhwa Chapter Translation
        Column {
            SettingsSectionHeader(text = "Manhwa Translation")

            GroupedCard {
                SettingsRow(
                    title = "Target Language",
                    iconRole = AppIconRole.LANGUAGE_WEB,
                    trailing = {
                        SettingsValueChevron(
                            value = manhwaTargetDisplay,
                            colors = settingsColors
                        )
                    },
                    onClick = { showManhwaTargetLangDialog = true },
                    modifier = Modifier.testTag("manhwa_translation_language_row")
                )

                SettingsDivider()

                SettingsRow(
                    title = "Translation Engine",
                    iconRole = AppIconRole.TRANSLATE,
                    trailing = {
                        SettingsValueChevron(
                            value = manhwaProviderDisplay,
                            colors = settingsColors
                        )
                    },
                    onClick = { showManhwaProviderDialog = true },
                    modifier = Modifier.testTag("manhwa_translation_engine_row")
                )
            }
            SettingsFooterCaption(
                text = "Choose target language and engine (Google Translate or Gemini AI from Integrations) when translating Manhwa chapters in the reader."
            )
        }
    }

    if (showPreferredCaptionLangDialog) {
        SystemLocalesLanguagePickerDialog(
            title = "Preferred Subtitle Language",
            selectedLanguageCode = preferredCaptionLang,
            onSelectLanguage = onPreferredCaptionLangChange,
            onDismiss = { showPreferredCaptionLangDialog = false },
            dialogTestTag = "preferred_caption_lang_dialog"
        )
    }

    if (showDescriptionTargetLangDialog) {
        SystemLocalesLanguagePickerDialog(
            title = "Description Target Language",
            selectedLanguageCode = descriptionTargetLang,
            onSelectLanguage = onDescriptionTargetLangChange,
            onDismiss = { showDescriptionTargetLangDialog = false },
            dialogTestTag = "description_target_lang_dialog"
        )
    }

    if (showManhwaTargetLangDialog) {
        SystemLocalesLanguagePickerDialog(
            title = "Manhwa Target Language",
            selectedLanguageCode = manhwaTranslationTargetLang,
            onSelectLanguage = onManhwaTranslationTargetLangChange,
            onDismiss = { showManhwaTargetLangDialog = false },
            dialogTestTag = "manhwa_target_lang_dialog"
        )
    }

    if (showManhwaProviderDialog) {
        ManhwaTranslationEnginePickerDialog(
            selectedProvider = manhwaTranslationProvider,
            onSelectProvider = onManhwaTranslationProviderChange,
            onDismiss = { showManhwaProviderDialog = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ManhwaTranslationEnginePickerDialog(
    selectedProvider: String,
    onSelectProvider: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val settingsColors = rememberSettingsColors()
    val options = remember {
        listOf(
            Triple(
                "GOOGLE",
                "Google Translate",
                "Fast online translation without requiring an API key"
            ),
            Triple(
                "AI",
                "AI (Gemini)",
                "Natural dialogue-aware translation + raw scan fallback using your Gemini API key"
            )
        )
    }
    var pendingProvider by remember(selectedProvider) {
        mutableStateOf(if (selectedProvider.equals("AI", ignoreCase = true)) "AI" else "GOOGLE")
    }

    SettingsModalBottomSheet(
        title = "Manhwa Translation Engine",
        subtitle = "Select how speech bubbles are translated",
        onDismissRequest = onDismiss,
        colors = settingsColors,
        modifier = Modifier.testTag("manhwa_translation_engine_dialog")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GroupedCard(colors = settingsColors) {
                options.forEachIndexed { index, (id, title, subtitle) ->
                    val isSelected = pendingProvider.equals(id, ignoreCase = true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 58.dp)
                            .clickable { pendingProvider = id }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .testTag("manhwa_engine_option_${id.lowercase()}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = title,
                                color = settingsColors.textPrimary,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitle,
                                color = settingsColors.textSecondary,
                                fontSize = 12.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        SettingsRadioIndicator(
                            selected = isSelected,
                            colors = settingsColors
                        )
                    }
                    if (index < options.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            thickness = 0.8.dp,
                            color = settingsColors.divider
                        )
                    }
                }
            }

            val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
            SettingsBottomSheetActionRow(
                secondaryLabel = "Cancel",
                onSecondaryClick = animatedDismiss,
                primaryLabel = "Done",
                onPrimaryClick = {
                    onSelectProvider(pendingProvider)
                    animatedDismiss()
                },
                secondaryTestTag = "manhwa_translation_engine_cancel",
                primaryTestTag = "manhwa_translation_engine_done",
                colors = settingsColors
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SystemLocalesLanguagePickerDialog(
    title: String,
    selectedLanguageCode: String,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit,
    dialogTestTag: String
) {
    val settingsColors = rememberSettingsColors()
    val allLanguages by produceState(
        initialValue = remember { GoogleTranslateService.getCachedOrQuickLanguageCatalog() }
    ) {
        value = withContext(Dispatchers.Default) {
            GoogleTranslateService.getSystemLanguageCatalog()
        }
    }
    var pendingCode by remember(selectedLanguageCode) { mutableStateOf(selectedLanguageCode) }
    var searchQuery by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val filteredLanguages by remember(allLanguages) {
        derivedStateOf {
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            if (q.isEmpty()) {
                allLanguages
            } else {
                allLanguages.filter { lang ->
                    lang.englishName.lowercase(Locale.ROOT).contains(q) ||
                        lang.nativeName.lowercase(Locale.ROOT).contains(q) ||
                        lang.code.lowercase(Locale.ROOT).contains(q)
                }
            }
        }
    }

    SettingsModalBottomSheet(
        title = title,
        subtitle = "Search and select preferred language",
        onDismissRequest = onDismiss,
        colors = settingsColors,
        modifier = Modifier.testTag(dialogTestTag)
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
                            modifier = Modifier.size(40.dp)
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
                testTag = "${dialogTestTag}_search_input"
            )

            GroupedCard(colors = settingsColors) {
                if (filteredLanguages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No languages found",
                            color = settingsColors.textSecondary,
                            fontSize = 13.5.sp
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                    ) {
                        itemsIndexed(
                            items = filteredLanguages,
                            key = { _, option -> option.code },
                            contentType = { _, _ -> "language_option" }
                        ) { index, option ->
                            val isSelected = pendingCode.equals(option.code, ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clickable { pendingCode = option.code }
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                                    .testTag("lang_option_${option.code}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = option.englishName,
                                    color = settingsColors.textPrimary,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp)
                                )
                                SettingsRadioIndicator(
                                    selected = isSelected,
                                    colors = settingsColors
                                )
                            }
                            if (index < filteredLanguages.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    thickness = 0.8.dp,
                                    color = settingsColors.divider
                                )
                            }
                        }
                    }
                }
            }

            val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
            SettingsBottomSheetActionRow(
                secondaryLabel = "Cancel",
                onSecondaryClick = animatedDismiss,
                primaryLabel = "Done",
                onPrimaryClick = {
                    onSelectLanguage(pendingCode)
                    animatedDismiss()
                },
                secondaryTestTag = "${dialogTestTag}_close",
                primaryTestTag = "${dialogTestTag}_done",
                colors = settingsColors
            )
        }
    }
}
