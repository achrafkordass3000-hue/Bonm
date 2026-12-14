package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.entity.DownloadStatus
import com.example.downloads.DownloadStorage
import com.example.ui.MainViewModel
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import java.util.Locale

private val CachedGreen = Color(0xFF10B981)
private val OfflineRed = Color(0xFFEF4444)

private val QUALITY_ROW_HEIGHT = 56.dp

private enum class DownloadSheetMode {
    PICKER,
    ALBUM_CLIPS,
    STREAM_LINKS
}

private enum class PickerBodyState {
    LOADING,
    READY,
    EMPTY
}

private data class DeduplicatedQualityEntry(
    val dedupKey: String,
    val numericLabel: String,
    val sortRank: Int,
    val isCached: Boolean,
    val option: MainViewModel.DownloadQualityOption
)

private val EXPLICIT_RES_REGEX = Regex("""(?i)\b(5400|4320|4096|3840|3630|3600|3200|3000|2880|2700|2160|1920|1440|1080|720|540|480|360)\s*p\b""")
private val EXPLICIT_DIM_HEIGHT_REGEX = Regex("""(?i)\b\d{3,5}\s*x\s*(5400|4320|4096|3840|3630|3600|3200|3000|2880|2700|2160|1920|1440|1080|720|480)\b""")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadQualityPickerSheet(
    sceneTitle: String,
    preparationState: MainViewModel.DownloadPreparationState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onOpenStreamLinks: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onConfirmDownload: (
        selected: MainViewModel.DownloadQualityOption,
        allOptions: List<MainViewModel.DownloadQualityOption>
    ) -> Unit,
    onConfirmAlbumClips: (
        parentOption: MainViewModel.DownloadQualityOption,
        selectedClips: List<MainViewModel.DownloadAlbumClip>
    ) -> Unit = { _, _ -> },
    inlineStreamLinksContent: (@Composable (onClose: () -> Unit) -> Unit)? = null
) {
    val settingsColors = rememberSettingsColors()
    UnifiedAnimatedBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = settingsColors.background,
        contentColor = settingsColors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        scrimColor = Color.Black.copy(alpha = if (settingsColors.isLight) 0.40f else 0.65f),
        dragHandle = { SettingsBottomSheetDragHandle(colors = settingsColors) },
        modifier = Modifier.testTag("download_quality_picker_sheet")
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .animateContentSize(animationSpec = AppMotion.DefaultIntSizeSpec)
        ) {
            DownloadQualityPickerContent(
                sceneTitle = sceneTitle,
                preparationState = preparationState,
                onDismiss = animatedDismiss,
                onRetry = onRetry,
                onOpenStreamLinks = onOpenStreamLinks,
                onOpenSettings = onOpenSettings,
                onConfirmDownload = onConfirmDownload,
                onConfirmAlbumClips = onConfirmAlbumClips,
                inlineStreamLinksContent = inlineStreamLinksContent,
                applyHorizontalPadding = true
            )
        }
    }
}

/**
 * Reusable inline Download Scene quality picker body.
 * Used both inside [DownloadQualityPickerSheet] and smoothly expanded in-place
 * inside Quick Actions / Scene Actions bottom sheets without closing and reopening a modal.
 */
@Composable
fun DownloadQualityPickerContent(
    sceneTitle: String,
    preparationState: MainViewModel.DownloadPreparationState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onOpenStreamLinks: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onConfirmDownload: (
        selected: MainViewModel.DownloadQualityOption,
        allOptions: List<MainViewModel.DownloadQualityOption>
    ) -> Unit,
    onConfirmAlbumClips: (
        parentOption: MainViewModel.DownloadQualityOption,
        selectedClips: List<MainViewModel.DownloadAlbumClip>
    ) -> Unit = { _, _ -> },
    inlineStreamLinksContent: (@Composable (onClose: () -> Unit) -> Unit)? = null,
    onBackToMenu: (() -> Unit)? = null,
    applyHorizontalPadding: Boolean = false,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val haptic = LocalHapticFeedback.current

    var sheetMode by rememberSaveable { mutableStateOf(DownloadSheetMode.PICKER) }
    var activeAlbumOptionId by rememberSaveable { mutableStateOf<String?>(null) }
    var autoOpenedSingleAlbum by rememberSaveable { mutableStateOf(false) }
    var selectedClipIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var initializedClipsForAlbumId by rememberSaveable { mutableStateOf<String?>(null) }

    val readyState = preparationState as? MainViewModel.DownloadPreparationState.Ready
    val deduplicatedEntries = remember(readyState?.options) {
        deduplicateQualityOptions(readyState?.options.orEmpty())
    }

    LaunchedEffect(preparationState) {
        if (preparationState is MainViewModel.DownloadPreparationState.Ready) {
            val opts = preparationState.options
            if (!autoOpenedSingleAlbum && opts.size == 1 && opts.first().isAlbum) {
                activeAlbumOptionId = opts.first().id
                autoOpenedSingleAlbum = true
                sheetMode = DownloadSheetMode.ALBUM_CLIPS
            }
        } else if (preparationState is MainViewModel.DownloadPreparationState.ExtractingSources) {
            activeAlbumOptionId = null
            autoOpenedSingleAlbum = false
            selectedClipIds = emptySet()
            initializedClipsForAlbumId = null
            if (sheetMode != DownloadSheetMode.STREAM_LINKS) {
                sheetMode = DownloadSheetMode.PICKER
            }
        }
    }

    val activeAlbumOption = readyState?.options?.firstOrNull { it.id == activeAlbumOptionId && it.isAlbum }
    val effectiveMode = when {
        sheetMode == DownloadSheetMode.STREAM_LINKS && inlineStreamLinksContent != null -> DownloadSheetMode.STREAM_LINKS
        sheetMode == DownloadSheetMode.ALBUM_CLIPS && activeAlbumOption != null && readyState != null -> DownloadSheetMode.ALBUM_CLIPS
        else -> DownloadSheetMode.PICKER
    }

    LaunchedEffect(activeAlbumOption?.id, activeAlbumOption?.albumClips?.size) {
        val album = activeAlbumOption ?: return@LaunchedEffect
        if (initializedClipsForAlbumId != album.id) {
            val defaultSelected = album.albumClips
                .filter { it.existingStatus == null }
                .mapTo(LinkedHashSet()) { it.clipId }
            selectedClipIds = defaultSelected.ifEmpty {
                album.albumClips.mapTo(LinkedHashSet()) { it.clipId }
            }
            initializedClipsForAlbumId = album.id
        }
    }

    val pickerBodyState = when (preparationState) {
        is MainViewModel.DownloadPreparationState.Idle,
        is MainViewModel.DownloadPreparationState.ExtractingSources -> PickerBodyState.LOADING
        is MainViewModel.DownloadPreparationState.Error -> PickerBodyState.EMPTY
        is MainViewModel.DownloadPreparationState.Ready -> {
            if (deduplicatedEntries.isEmpty()) PickerBodyState.EMPTY else PickerBodyState.READY
        }
    }
    val hasExpiredPlanWarning = !readyState?.accountWarning.isNullOrBlank()
    val horizontalPad = if (applyHorizontalPadding) SettingsTokens.PageGutter else 0.dp
    val bottomPad = if (applyHorizontalPadding) 16.dp else 0.dp

    AnimatedContent(
        targetState = effectiveMode,
        modifier = modifier
            .fillMaxWidth()
            .testTag("download_quality_picker_content"),
        transitionSpec = {
            if (targetState == DownloadSheetMode.STREAM_LINKS) {
                (AppMotion.DefaultFadeIn +
                    slideInVertically(AppMotion.DefaultIntOffsetSpec) { it / 10 }) togetherWith
                    (AppMotion.DefaultFadeOut + slideOutVertically(AppMotion.DefaultIntOffsetSpec) { -it / 10 })
            } else {
                AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut
            }.using(
                SizeTransform(
                    clip = false,
                    sizeAnimationSpec = { _, _ -> AppMotion.DefaultIntSizeSpec }
                )
            )
        },
        label = "download_sheet_mode_transition"
    ) { mode ->
        when (mode) {
            DownloadSheetMode.STREAM_LINKS -> {
                inlineStreamLinksContent?.invoke(onDismiss)
            }

            DownloadSheetMode.ALBUM_CLIPS -> {
                if (activeAlbumOption != null && readyState != null) {
                    AlbumClipPickerContent(
                        albumOption = activeAlbumOption,
                        canNavigateBack = readyState.options.size > 1 || onBackToMenu != null,
                        selectedClipIds = selectedClipIds,
                        accent = accent,
                        colors = settingsColors,
                        onDismiss = onDismiss,
                        onBack = {
                            if (readyState.options.size > 1) {
                                activeAlbumOptionId = null
                                sheetMode = DownloadSheetMode.PICKER
                            } else {
                                onBackToMenu?.invoke()
                            }
                        },
                        onToggleClip = { clipId ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            selectedClipIds = if (clipId in selectedClipIds) {
                                selectedClipIds - clipId
                            } else {
                                selectedClipIds + clipId
                            }
                        },
                        onToggleSelectAll = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            val allIds = activeAlbumOption.albumClips.map { it.clipId }
                            val allSelected = allIds.isNotEmpty() && allIds.all { it in selectedClipIds }
                            selectedClipIds = if (allSelected) emptySet() else allIds.toCollection(LinkedHashSet())
                        },
                        onConfirmQueue = {
                            val chosen = activeAlbumOption.albumClips.filter { it.clipId in selectedClipIds }
                            if (chosen.isNotEmpty()) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onConfirmAlbumClips(activeAlbumOption, chosen)
                            }
                        },
                        horizontalPadding = horizontalPad,
                        bottomPadding = bottomPad
                    )
                }
            }

            DownloadSheetMode.PICKER -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = horizontalPad)
                        .padding(top = if (applyHorizontalPadding) 4.dp else 0.dp, bottom = bottomPad),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SettingsBottomSheetHeader(
                        title = "Download Scene",
                        subtitle = sceneTitle.takeIf { it.isNotBlank() },
                        leadingAction = onBackToMenu?.let { backAction ->
                            {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(settingsColors.buttonContainer)
                                        .clickable(role = Role.Button, onClick = backAction)
                                        .testTag("download_sheet_back_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.BACK),
                                        contentDescription = "Back to Quick Actions",
                                        tint = settingsColors.textPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        onClose = onDismiss,
                        colors = settingsColors,
                        modifier = Modifier.testTag("download_sheet_scene_title")
                    )

                    // Debrid subscription expiry notice with smooth spring reveal
                    AnimatedVisibility(
                        visible = hasExpiredPlanWarning,
                        enter = AppMotion.DefaultExpandVertically,
                        exit = AppMotion.DefaultShrinkVertically
                    ) {
                        Text(
                            text = "Your plan is expired !",
                            color = OfflineRed.copy(alpha = 0.92f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .testTag("download_debrid_expired_text")
                        )
                    }

                    AnimatedContent(
                        targetState = pickerBodyState,
                        transitionSpec = {
                            (AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut) using SizeTransform(
                                clip = false,
                                sizeAnimationSpec = { _, _ -> AppMotion.DefaultIntSizeSpec }
                            )
                        },
                        label = "download_picker_body_transition"
                    ) { bodyState ->
                        when (bodyState) {
                            PickerBodyState.LOADING -> {
                                GroupedCard(colors = settingsColors) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 26.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            color = accent,
                                            trackColor = settingsColors.divider,
                                            strokeWidth = 2.2.dp
                                        )
                                        Spacer(modifier = Modifier.size(12.dp))
                                        Text(
                                            text = "Checking available qualities...",
                                            color = settingsColors.textSecondary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }

                            PickerBodyState.EMPTY -> {
                                val errorState = preparationState as? MainViewModel.DownloadPreparationState.Error
                                val subtitleMessage = errorState?.message?.takeIf { it.isNotBlank() }
                                    ?: "Add a direct magnet or stream link to start downloading."
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    GroupedCard(colors = settingsColors) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 20.dp, vertical = 18.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = "No download sources found",
                                                color = settingsColors.textPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = subtitleMessage,
                                                color = settingsColors.textSecondary,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (errorState != null) {
                                            Button(
                                                onClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onRetry()
                                                },
                                                shape = CircleShape,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = settingsColors.buttonContainer,
                                                    contentColor = settingsColors.textPrimary
                                                ),
                                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(50.dp)
                                                    .testTag("download_quality_retry_button")
                                            ) {
                                                Text(
                                                    text = "Retry",
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 14.5.sp
                                                )
                                            }
                                        }

                                        Button(
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                if (inlineStreamLinksContent != null) {
                                                    sheetMode = DownloadSheetMode.STREAM_LINKS
                                                } else {
                                                    onOpenStreamLinks()
                                                }
                                            },
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = accent,
                                                contentColor = Color.White
                                            ),
                                            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(50.dp)
                                                .testTag("download_quality_add_link_button")
                                        ) {
                                            Text(
                                                text = "Add Links",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.5.sp
                                            )
                                        }
                                    }
                                }
                            }

                            PickerBodyState.READY -> {
                                val allRawOptions = readyState?.options.orEmpty()
                                GroupedCard(colors = settingsColors) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 320.dp)
                                            .verticalScroll(rememberScrollState())
                                    ) {
                                        deduplicatedEntries.forEachIndexed { index, entry ->
                                            if (index > 0) {
                                                SettingsDivider(colors = settingsColors)
                                            }
                                            MinimalQualityOptionRow(
                                                entry = entry,
                                                colors = settingsColors,
                                                onClick = {
                                                    if (entry.option.isAlbum) {
                                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                        activeAlbumOptionId = entry.option.id
                                                        sheetMode = DownloadSheetMode.ALBUM_CLIPS
                                                    } else {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        onConfirmDownload(entry.option, allRawOptions)
                                                    }
                                                }
                                            )
                                        }

                                        if (deduplicatedEntries.size == 1) {
                                            SettingsDivider(colors = settingsColors)
                                            NoOtherQualityFoundRow(colors = settingsColors)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MinimalQualityOptionRow(
    entry: DeduplicatedQualityEntry,
    colors: SettingsColors,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = QUALITY_ROW_HEIGHT)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = SettingsTokens.RowHorizontalPadding, vertical = 14.dp)
            .testTag("download_quality_option_${entry.dedupKey}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = appIcon(
                if (entry.option.isAlbum) AppIconRole.VIDEO_LIBRARY else AppIconRole.DOWNLOAD_LIST
            ),
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(20.dp)
        )

        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = entry.numericLabel,
                color = colors.textPrimary,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            AnimatedVisibility(
                visible = entry.isCached,
                enter = AppMotion.DefaultFadeIn,
                exit = AppMotion.DefaultFadeOut
            ) {
                Text(
                    text = "Cached",
                    color = CachedGreen,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 10.dp)
                )
            }
        }

        SettingsNavigationChevron()
    }
}

@Composable
private fun NoOtherQualityFoundRow(colors: SettingsColors) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 50.dp)
            .padding(horizontal = SettingsTokens.RowHorizontalPadding, vertical = 12.dp)
            .testTag("download_quality_no_other_found"),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(
            text = "No other quality found",
            color = colors.textSecondary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Shared Stream Links editor content used both inside the standalone Stream Links sheet
 * and smoothly expanded in-place inside DownloadQualityPickerSheet when tapping "Add Links".
 */
@Composable
fun StreamLinksSheetContent(
    magnetHD: String,
    onMagnetHDChange: (String) -> Unit,
    magnet4K: String,
    onMagnet4KChange: (String) -> Unit,
    urlHD: String,
    onUrlHDChange: (String) -> Unit,
    url4K: String,
    onUrl4KChange: (String) -> Unit,
    magnetVR: String,
    onMagnetVRChange: (String) -> Unit,
    urlVR: String,
    onUrlVRChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    applyHorizontalPadding: Boolean = true,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (applyHorizontalPadding) SettingsTokens.PageGutter else 0.dp)
            .padding(top = if (applyHorizontalPadding) 4.dp else 0.dp, bottom = if (applyHorizontalPadding) 16.dp else 0.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SettingsBottomSheetHeader(
            title = "Stream Links",
            subtitle = "Embed custom magnet or stream URLs",
            onClose = onCancel,
            colors = settingsColors
        )

        GroupedCard(colors = settingsColors) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SceneInputField(
                        value = magnetHD,
                        onValueChange = onMagnetHDChange,
                        placeholder = "HD Magnet",
                        trailingIcon = {
                            PasteTrailingIcon(onPaste = onMagnetHDChange)
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "scene_details_hd_magnet_input"
                    )
                    SceneInputField(
                        value = magnet4K,
                        onValueChange = onMagnet4KChange,
                        placeholder = "4K Magnet",
                        trailingIcon = {
                            PasteTrailingIcon(onPaste = onMagnet4KChange)
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "scene_details_4k_magnet_input"
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SceneInputField(
                        value = urlHD,
                        onValueChange = onUrlHDChange,
                        placeholder = "HD URL",
                        trailingIcon = {
                            PasteTrailingIcon(onPaste = onUrlHDChange)
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "scene_details_hd_url_input"
                    )
                    SceneInputField(
                        value = url4K,
                        onValueChange = onUrl4KChange,
                        placeholder = "4K URL",
                        trailingIcon = {
                            PasteTrailingIcon(onPaste = onUrl4KChange)
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "scene_details_4k_url_input"
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SceneInputField(
                        value = magnetVR,
                        onValueChange = onMagnetVRChange,
                        placeholder = "VR Magnet",
                        trailingIcon = {
                            PasteTrailingIcon(onPaste = onMagnetVRChange)
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "scene_details_vr_magnet_input"
                    )
                    SceneInputField(
                        value = urlVR,
                        onValueChange = onUrlVRChange,
                        placeholder = "VR URL",
                        trailingIcon = {
                            PasteTrailingIcon(onPaste = onUrlVRChange)
                        },
                        modifier = Modifier.weight(1f),
                        testTag = "scene_details_vr_url_input"
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onCancel,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = settingsColors.buttonContainer,
                    contentColor = settingsColors.textPrimary
                ),
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("scene_details_stream_sheet_cancel")
            ) {
                Text("Cancel", fontWeight = FontWeight.SemiBold)
            }

            Button(
                onClick = onSave,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = accent,
                    contentColor = Color.White
                ),
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("scene_details_stream_sheet_save")
            ) {
                Text("Save Links", fontWeight = FontWeight.Bold)
            }
        }
    }
}

private fun resolveNumericQualityLabel(option: MainViewModel.DownloadQualityOption): Pair<String, Int> {
    if (option.isAlbum) {
        return "${option.albumClips.size} Videos" to 900
    }

    val key = option.qualityKey.trim()
    val combinedText = listOfNotNull(
        key,
        option.displayTitle,
        option.filenameHint,
        option.durableUri
    ).joinToString(" ")

    val isVr = key.equals("VR", ignoreCase = true) ||
        combinedText.contains("vr180", ignoreCase = true) ||
        combinedText.contains("vr360", ignoreCase = true)

    val explicitRes = EXPLICIT_RES_REGEX.find(combinedText)?.groupValues?.getOrNull(1)?.toIntOrNull()
        ?: EXPLICIT_DIM_HEIGHT_REGEX.find(combinedText)?.groupValues?.getOrNull(1)?.toIntOrNull()

    if (isVr) {
        val label = if (explicitRes != null && explicitRes >= 1080) "${explicitRes}p VR" else "VR"
        return label to 700
    }

    if (explicitRes != null) {
        val rank = when (explicitRes) {
            1080 -> 10
            2160 -> 20
            1440 -> 30
            720 -> 40
            540 -> 50
            480 -> 60
            360 -> 70
            else -> 100 - (explicitRes / 100)
        }
        return "${explicitRes}p" to rank
    }

    return when {
        key.equals("4K", ignoreCase = true) ||
            key.equals("UHD", ignoreCase = true) ||
            option.displayTitle.contains("4K", ignoreCase = true) ||
            option.displayTitle.contains("2160", ignoreCase = true) -> "2160p" to 20

        key.equals("2K", ignoreCase = true) ||
            key.equals("QHD", ignoreCase = true) -> "1440p" to 30

        key.equals("HD", ignoreCase = true) ||
            key.equals("FHD", ignoreCase = true) ||
            option.displayTitle.contains("1080", ignoreCase = true) ||
            option.displayTitle.contains("HD", ignoreCase = true) -> "1080p" to 10

        key.equals("SD", ignoreCase = true) -> "480p" to 60

        else -> "1080p" to 10
    }
}

private fun optionPriorityScore(option: MainViewModel.DownloadQualityOption): Int {
    return when (option.cacheStatus) {
        MainViewModel.DownloadCacheStatus.CACHED -> 100
        MainViewModel.DownloadCacheStatus.HOSTER_READY -> 90
        MainViewModel.DownloadCacheStatus.HOSTER_ALBUM -> 85
        MainViewModel.DownloadCacheStatus.DIRECT -> 80
        MainViewModel.DownloadCacheStatus.CHECKING -> 70
        MainViewModel.DownloadCacheStatus.UNCACHED -> 60
        MainViewModel.DownloadCacheStatus.UNKNOWN -> 50
        MainViewModel.DownloadCacheStatus.HOSTER_OFFLINE -> 10
    }
}

private fun deduplicateQualityOptions(
    options: List<MainViewModel.DownloadQualityOption>
): List<DeduplicatedQualityEntry> {
    if (options.isEmpty()) return emptyList()

    val bestByKey = LinkedHashMap<String, DeduplicatedQualityEntry>()
    options.forEach { option ->
        val (numericLabel, sortRank) = resolveNumericQualityLabel(option)
        val dedupKey = if (option.isAlbum) {
            "album_${option.id}"
        } else {
            numericLabel.lowercase(Locale.US).replace(" ", "_")
        }
        val candidate = DeduplicatedQualityEntry(
            dedupKey = dedupKey,
            numericLabel = numericLabel,
            sortRank = sortRank,
            isCached = option.cacheStatus == MainViewModel.DownloadCacheStatus.CACHED,
            option = option
        )
        val existing = bestByKey[dedupKey]
        if (existing == null || optionPriorityScore(candidate.option) > optionPriorityScore(existing.option)) {
            bestByKey[dedupKey] = candidate
        }
    }

    return bestByKey.values.sortedWith(
        compareBy<DeduplicatedQualityEntry> { it.sortRank }.thenBy { it.numericLabel }
    )
}

@Composable
private fun AlbumClipPickerContent(
    albumOption: MainViewModel.DownloadQualityOption,
    canNavigateBack: Boolean,
    selectedClipIds: Set<String>,
    accent: Color,
    colors: SettingsColors,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    onToggleClip: (String) -> Unit,
    onToggleSelectAll: () -> Unit,
    onConfirmQueue: () -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = SettingsTokens.PageGutter,
    bottomPadding: androidx.compose.ui.unit.Dp = 24.dp
) {
    val clips = albumOption.albumClips
    val selectedClips = remember(clips, selectedClipIds) {
        clips.filter { it.clipId in selectedClipIds }
    }
    val allSelected = clips.isNotEmpty() && selectedClips.size == clips.size
    val selectedTotalBytes = remember(selectedClips) {
        selectedClips.mapNotNull { it.sizeBytes }.takeIf { it.isNotEmpty() }?.sum() ?: 0L
    }
    val hosterName = albumOption.hosterName ?: "Album"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(top = if (horizontalPadding > 0.dp) 4.dp else 0.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsBottomSheetHeader(
            title = albumOption.albumTitle?.takeIf { it.isNotBlank() } ?: albumOption.displayTitle,
            subtitle = "$hosterName • ${clips.size} videos",
            leadingAction = if (canNavigateBack) {
                {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(colors.buttonContainer)
                            .clickable(role = Role.Button, onClick = onBack)
                            .testTag("album_picker_back_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.BACK),
                            contentDescription = "Back to Sources",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else null,
            onClose = onDismiss,
            colors = colors
        )

        GroupedCard(colors = colors) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${selectedClips.size} of ${clips.size} selected",
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (selectedTotalBytes > 0L) {
                        Text(
                            text = DownloadStorage.formatBytes(selectedTotalBytes),
                            color = colors.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (allSelected) accent.copy(alpha = 0.16f) else colors.buttonContainer)
                        .clickable(role = Role.Button, onClick = onToggleSelectAll)
                        .defaultMinSize(minHeight = 36.dp)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .testTag("album_picker_select_all_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (allSelected) "Clear" else "Select All",
                        color = if (allSelected) accent else colors.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        GroupedCard(colors = colors) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 330.dp)
                    .testTag("album_picker_clips_list")
            ) {
                itemsIndexed(clips, key = { _, clip -> clip.clipId }) { idx, clip ->
                    if (idx > 0) {
                        SettingsDivider(colors = colors)
                    }
                    val isChecked = clip.clipId in selectedClipIds
                    AlbumClipRow(
                        clip = clip,
                        isChecked = isChecked,
                        accent = accent,
                        colors = colors,
                        onClick = { onToggleClip(clip.clipId) }
                    )
                }
            }
        }

        Button(
            onClick = onConfirmQueue,
            enabled = selectedClips.isNotEmpty(),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = accent,
                contentColor = Color.White,
                disabledContainerColor = colors.buttonContainer,
                disabledContentColor = colors.textSecondary
            ),
            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("album_picker_confirm_button")
        ) {
            Text(
                text = when (selectedClips.size) {
                    0 -> "Select Clips"
                    1 -> "Download 1 Clip"
                    else -> "Download ${selectedClips.size} Clips"
                },
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
        }
    }
}

@Composable
private fun AlbumClipRow(
    clip: MainViewModel.DownloadAlbumClip,
    isChecked: Boolean,
    accent: Color,
    colors: SettingsColors,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .defaultMinSize(minHeight = 56.dp)
            .padding(horizontal = SettingsTokens.RowHorizontalPadding, vertical = 12.dp)
            .testTag("album_clip_row_${clip.index}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(colors.buttonContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = clip.index.toString().padStart(2, '0'),
                color = colors.textSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = clip.title,
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                clip.sizeBytes?.takeIf { it > 0L }?.let { bytes ->
                    Text(
                        text = DownloadStorage.formatBytes(bytes),
                        color = colors.textSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                if (clip.existingStatus == DownloadStatus.COMPLETED) {
                    Text(
                        text = "Downloaded",
                        color = CachedGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                } else if (clip.existingStatus != null) {
                    Text(
                        text = "In Queue",
                        color = accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (isChecked) {
            Icon(
                imageVector = appIcon(AppIconRole.CHECK),
                contentDescription = "Selected",
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
