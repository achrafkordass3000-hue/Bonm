package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.R
import com.example.data.local.entity.ActorEntity
import com.example.network.StashDbApiService
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActorDetailsDialog(
    actor: ActorEntity,
    stashDbApiKey: String,
    secondaryApiKey: String = "",
    extraCandidateImages: List<String> = emptyList(),
    existingNames: List<String> = emptyList(),
    showDeleteOption: Boolean = true,
    initialAdjustMode: Boolean = false,
    initialSelectedImageUrl: String? = null,
    adjustOnlyMode: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (ActorEntity) -> Unit,
    onDeleteCascade: (String) -> Unit
) {
    val context = LocalContext.current
    var isAdjustMode by remember(actor.id, initialAdjustMode, initialSelectedImageUrl) {
        mutableStateOf(initialAdjustMode || adjustOnlyMode)
    }
    var confirmDeleteActor by remember { mutableStateOf(false) }

    val cleanPresetImageUrl = initialSelectedImageUrl?.trim().orEmpty()
    val hasPresetImage = cleanPresetImageUrl.isNotEmpty()
    val initialActiveImageUrl = if (hasPresetImage) cleanPresetImageUrl else actor.imageUrl.trim()

    var posX by remember(actor.id, cleanPresetImageUrl) {
        mutableFloatStateOf(
            if (hasPresetImage) com.example.data.util.ActorPhotoFraming.DEFAULT_POS_X
            else actor.imagePositionX.coerceIn(0f, 100f)
        )
    }
    var posY by remember(actor.id, cleanPresetImageUrl) {
        mutableFloatStateOf(
            if (hasPresetImage) com.example.data.util.ActorPhotoFraming.DEFAULT_POS_Y
            else actor.imagePositionY.coerceIn(0f, 100f)
        )
    }
    var zoom by remember(actor.id, cleanPresetImageUrl) {
        mutableFloatStateOf(
            if (hasPresetImage) com.example.data.util.ActorPhotoFraming.DEFAULT_ZOOM
            else actor.imageZoom.coerceIn(1.0f, 3.0f)
        )
    }

    val initialActorImages: List<String> = remember(actor.id, actor.imageUrl, cleanPresetImageUrl) {
        listOf(cleanPresetImageUrl, actor.imageUrl.trim())
            .filter { it.isNotEmpty() }
            .distinct()
    }
    var editedName by remember(actor.id) { mutableStateOf(actor.name) }
    var editedImageUrl by remember(actor.id, cleanPresetImageUrl) { mutableStateOf(initialActiveImageUrl) }
    var selectedImageUrl by remember(actor.id, cleanPresetImageUrl) { mutableStateOf(initialActiveImageUrl) }
    var isJavActor by remember(actor.id, actor.isJavStash) { mutableStateOf(actor.isJavStash) }
    var pendingPastedImageUrl by remember(actor.id) { mutableStateOf<String?>(null) }
    var fetchedImages by remember(actor.id, actor.isJavStash, cleanPresetImageUrl) { mutableStateOf<List<String>>(initialActorImages) }
    var hasFetchedRemoteImages by remember(actor.id, actor.isJavStash) { mutableStateOf(false) }
    var isFetchingImages by remember(actor.id, actor.isJavStash) { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    var resetRotationTarget by remember { mutableFloatStateOf(0f) }
    val resetRotation by animateFloatAsState(
        targetValue = resetRotationTarget,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "reset_spin"
    )

    val isDuplicateName = remember(editedName, existingNames, actor.name) {
        val trimmed = editedName.trim()
        trimmed.isNotEmpty() &&
            !trimmed.equals(actor.name, ignoreCase = true) &&
            existingNames.any { it.equals(trimmed, ignoreCase = true) }
    }

    // Verify pasted URL is a real loadable image and transition directly to Adjust Photo once loaded
    LaunchedEffect(pendingPastedImageUrl) {
        val candidateUrl = pendingPastedImageUrl?.trim() ?: return@LaunchedEffect
        if (candidateUrl.isBlank()) {
            pendingPastedImageUrl = null
            return@LaunchedEffect
        }
        val isLikelyUrl = candidateUrl.startsWith("http://", ignoreCase = true) ||
            candidateUrl.startsWith("https://", ignoreCase = true) ||
            candidateUrl.startsWith("content://", ignoreCase = true) ||
            candidateUrl.startsWith("file://", ignoreCase = true) ||
            candidateUrl.startsWith("data:image/", ignoreCase = true)
        if (!isLikelyUrl) {
            pendingPastedImageUrl = null
            return@LaunchedEffect
        }

        val request = ImageRequest.Builder(context)
            .data(candidateUrl)
            .size(256, 256)
            .precision(coil.size.Precision.INEXACT)
            .diskCachePolicy(CachePolicy.DISABLED)
            .allowHardware(true)
            .build()
        val result = try {
            context.imageLoader.execute(request)
        } catch (_: Exception) {
            null
        }
        if (result is SuccessResult) {
            editedImageUrl = candidateUrl
            selectedImageUrl = candidateUrl
            if (!fetchedImages.contains(candidateUrl)) {
                fetchedImages = listOf(candidateUrl) + fetchedImages
            }
            posX = com.example.data.util.ActorPhotoFraming.DEFAULT_POS_X
            posY = com.example.data.util.ActorPhotoFraming.DEFAULT_POS_Y
            zoom = com.example.data.util.ActorPhotoFraming.DEFAULT_ZOOM
            pendingPastedImageUrl = null
            isAdjustMode = true
        } else {
            pendingPastedImageUrl = null
        }
    }

    LaunchedEffect(actor.id, actor.isJavStash, isAdjustMode) {
        if (isAdjustMode && !hasFetchedRemoteImages && stashDbApiKey.isNotBlank()) {
            isFetchingImages = true
            try {
                val officialImages = StashDbApiService.fetchPerformerAllImages(
                    stashDbId = actor.stashDbId,
                    performerName = actor.name,
                    apiKey = stashDbApiKey,
                    isJavStash = actor.isJavStash
                )
                val activeUrl = selectedImageUrl.trim().ifBlank { actor.imageUrl.trim() }
                fetchedImages = StashDbApiService.composeAdjustPhotoGallery(
                    officialImages = officialImages,
                    activeSelectedUrl = activeUrl
                )
                hasFetchedRemoteImages = true
            } catch (_: Exception) {
                // Graceful fallback on network or parsing failure
            } finally {
                isFetchingImages = false
            }
        }
    }

    val isBetaTest = LocalBetaTestPrivacy.current
    val palette = LocalVaultPalette.current
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val isLight = isAppLightTheme()
    val circleBorderColor = if (isLight) Color.Black else Color.White
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    SettingsModalBottomSheet(
        title = if (isAdjustMode) "Adjust Photo" else "Actor Details",
        onDismissRequest = {
            if (isAdjustMode && !adjustOnlyMode) isAdjustMode = false else onDismiss()
        },
        sheetState = sheetState,
        colors = settingsColors,
        showHeader = false
    ) {
        androidx.activity.compose.BackHandler(enabled = isAdjustMode && !adjustOnlyMode) {
            isAdjustMode = false
        }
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
            label = "actor_details_sheet_mode"
        ) { adjustMode ->
            if (!adjustMode) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SettingsBottomSheetHeader(
                        title = "Actor Details",
                        subtitle = actor.name,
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
                                        .testTag("adjust_actor_photo_button")
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.BRUSH_ADJUST),
                                        contentDescription = "Adjust Photo Position & Zoom",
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
                                    .testTag("actor_name_static_input")
                            )

                            SettingsExpandableVisibility(
                                visible = isDuplicateName,
                                label = "actor_duplicate_name_error"
                            ) {
                                Text(
                                    text = "An actor with this name already exists",
                                    color = settingsColors.danger,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                )
                            }

                            SceneInputField(
                                value = editedImageUrl,
                                onValueChange = { newValue ->
                                    val prevValue = editedImageUrl
                                    editedImageUrl = newValue
                                    selectedImageUrl = newValue
                                    val trimmed = newValue.trim()
                                    if (trimmed.isNotEmpty() && kotlin.math.abs(newValue.length - prevValue.length) > 5) {
                                        pendingPastedImageUrl = trimmed
                                    }
                                },
                                placeholder = "Image URL",
                                readOnly = false,
                                trailingIcon = {
                                    PasteTrailingIcon(onPaste = { pastedUrl ->
                                        val trimmed = pastedUrl.trim()
                                        editedImageUrl = trimmed
                                        selectedImageUrl = trimmed
                                        pendingPastedImageUrl = trimmed
                                    })
                                },
                                backgroundColor = settingsColors.fieldContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("actor_image_static_input")
                            )
                        }
                    }

                    GroupedCard(colors = settingsColors) {
                        SettingsRow(
                            title = "Jav Actor",
                            subtitle = "Include in Jav Actor filter",
                            iconRole = AppIconRole.ACTOR,
                            minHeight = 52.dp,
                            verticalPadding = 8.dp,
                            trailing = {
                                AppSwitch(
                                    checked = isJavActor,
                                    onCheckedChange = { isJavActor = it }
                                )
                            },
                            onClick = { isJavActor = !isJavActor },
                            modifier = Modifier.testTag("actor_details_jav_toggle")
                        )
                    }

                    if (showDeleteOption) {
                        GroupedCard(colors = settingsColors) {
                            SettingsBottomSheetOptionRow(
                                title = "Delete Actor Scene",
                                subtitle = if (confirmDeleteActor) {
                                    "Tap Confirm Delete below to remove '${actor.name}' and linked scenes"
                                } else {
                                    "Remove actor and scenes referencing solely this actor"
                                },
                                iconRole = AppIconRole.DELETE,
                                danger = true,
                                onClick = { confirmDeleteActor = !confirmDeleteActor },
                                colors = settingsColors,
                                modifier = Modifier.testTag("delete_actor_cascade_button")
                            )

                            SettingsExpandableVisibility(
                                visible = confirmDeleteActor,
                                label = "actor_delete_confirm_expand"
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    SettingsDivider(colors = settingsColors)
                                    Text(
                                        text = "Delete '${actor.name}' and all scenes referencing solely this actor? Scenes with multiple actors will be preserved.",
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        color = settingsColors.danger,
                                        fontWeight = FontWeight.Medium
                                    )
                                    SettingsBottomSheetActionRow(
                                        secondaryLabel = "Cancel",
                                        onSecondaryClick = { confirmDeleteActor = false },
                                        primaryLabel = "Confirm Delete",
                                        onPrimaryClick = {
                                            confirmDeleteActor = false
                                            onDeleteCascade(actor.id)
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
                            val updatedActor = actor.copy(
                                name = editedName.trim().ifBlank { actor.name },
                                imageUrl = editedImageUrl.trim().ifBlank { actor.imageUrl },
                                imagePositionX = posX,
                                imagePositionY = posY,
                                imageZoom = zoom,
                                isJavStash = isJavActor
                            )
                            onSave(updatedActor)
                            onDismiss()
                        },
                        primaryEnabled = editedName.isNotBlank() && !isDuplicateName,
                        useAccentPrimary = true,
                        primaryTestTag = "actor_details_save_button",
                        colors = settingsColors
                    )
                }
            } else {
                val isModified = posX != 50f || posY != 0f || zoom != 1.0f || (selectedImageUrl != actor.imageUrl)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    SettingsBottomSheetHeader(
                        title = "Adjust Photo",
                        subtitle = editedName.trim().ifBlank { actor.name },
                        leadingAction = {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(settingsColors.buttonContainer)
                                    .clickable(
                                        role = Role.Button,
                                        onClick = {
                                            if (adjustOnlyMode) onDismiss() else isAdjustMode = false
                                        }
                                    )
                                    .testTag("adjust_photo_back_button")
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
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isModified) accent.copy(alpha = 0.14f) else settingsColors.buttonContainer
                                    )
                                    .clickable(
                                        role = Role.Button,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            resetRotationTarget -= 360f
                                            posX = com.example.data.util.ActorPhotoFraming.DEFAULT_POS_X
                                            posY = com.example.data.util.ActorPhotoFraming.DEFAULT_POS_Y
                                            zoom = com.example.data.util.ActorPhotoFraming.DEFAULT_ZOOM
                                            selectedImageUrl = editedImageUrl.ifBlank { actor.imageUrl }
                                        }
                                    )
                                    .testTag("adjust_photo_reset_button")
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.RESET),
                                    contentDescription = "Reset",
                                    tint = if (isModified) accent else settingsColors.textSecondary,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .graphicsLayer {
                                            rotationZ = resetRotation
                                        }
                                )
                            }
                        },
                        showCloseButton = false,
                        colors = settingsColors
                    )

                    val currentPreviewUrl = selectedImageUrl.ifBlank { actor.imageUrl }.trim()
                    DisposableEffect(adjustMode) {
                        onDispose {
                            val urlsToEvict = (fetchedImages + listOf(actor.imageUrl, editedImageUrl, selectedImageUrl))
                                .map { it.trim() }
                                .filter { it.isNotEmpty() }
                                .distinct()
                            com.example.util.ProfileImageOptimizer.evictEphemeralActorPreviewCache(
                                context = context,
                                rawUrls = urlsToEvict
                            )
                        }
                    }

                    var isOriginalLoading by remember(currentPreviewUrl) { mutableStateOf(currentPreviewUrl.isNotEmpty()) }
                    var isOriginalError by remember(currentPreviewUrl) { mutableStateOf(false) }

                    // Big Circular Preview (loads uncropped original transiently)
                    Box(
                        modifier = Modifier
                            .size(164.dp)
                            .shadow(3.dp, CircleShape)
                            .clip(CircleShape)
                            .background(settingsColors.cardContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        if (currentPreviewUrl.isNotEmpty()) {
                            val z = zoom.coerceIn(1f, 3f)
                            val biasX = (posX.coerceIn(0f, 100f) - 50f) / 50f
                            val biasY = (posY.coerceIn(0f, 100f) - 50f) / 50f
                            val previewRequest = remember(currentPreviewUrl, context) {
                                com.example.util.ProfileImageOptimizer.buildActorOriginalPreviewRequest(
                                    context = context,
                                    rawUrl = currentPreviewUrl,
                                    sizePx = 1024
                                )
                            }
                            AsyncImage(
                                model = previewRequest,
                                contentDescription = actor.name,
                                contentScale = ContentScale.Crop,
                                alignment = BiasAlignment(biasX, biasY),
                                onLoading = {
                                    isOriginalLoading = true
                                    isOriginalError = false
                                },
                                onSuccess = {
                                    isOriginalLoading = false
                                    isOriginalError = false
                                },
                                onError = {
                                    isOriginalLoading = false
                                    isOriginalError = true
                                },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .privacyImageBlur(isBetaTest)
                                    .applyActorZoomAndPan(z, biasX, biasY)
                            )
                            if (isOriginalLoading && !isOriginalError) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(settingsColors.cardContainer.copy(alpha = 0.55f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        color = accent,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            } else if (isOriginalError) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.ACTOR),
                                    contentDescription = actor.name,
                                    tint = settingsColors.textSecondary,
                                    modifier = Modifier.size(56.dp)
                                )
                            }
                            if (isBetaTest) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(PrivacyScrim)
                                )
                            }
                        } else {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.ACTOR),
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

                    if (currentPreviewUrl.isNotEmpty()) {
                        val statusText = when {
                            isOriginalError -> stringResource(R.string.adjust_photo_original_unavailable)
                            isOriginalLoading -> stringResource(R.string.adjust_photo_loading_original)
                            else -> stringResource(R.string.adjust_photo_full_hd_badge)
                        }
                        val statusColor = when {
                            isOriginalError -> settingsColors.danger
                            isOriginalLoading -> settingsColors.textSecondary
                            else -> accent
                        }
                        Surface(
                            shape = CircleShape,
                            color = statusColor.copy(alpha = 0.12f),
                            modifier = Modifier.testTag("adjust_photo_hd_status_badge")
                        ) {
                            Text(
                                text = statusText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // 3 Compact Sliders inside GroupedCard
                    GroupedCard(
                        colors = settingsColors,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "X",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    modifier = Modifier.width(16.dp)
                                )
                                SleekSlimSlider(
                                    value = posX,
                                    onValueChange = { posX = it },
                                    valueRange = 0f..100f,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${posX.toInt()}%",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.width(38.dp)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Y",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    modifier = Modifier.width(16.dp)
                                )
                                SleekSlimSlider(
                                    value = posY,
                                    onValueChange = { posY = it },
                                    valueRange = 0f..100f,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${posY.toInt()}%",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.width(38.dp)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Z",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    modifier = Modifier.width(16.dp)
                                )
                                SleekSlimSlider(
                                    value = zoom,
                                    onValueChange = { zoom = it },
                                    valueRange = 1.0f..3.0f,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = String.format(Locale.US, "%.1fx", zoom),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.width(38.dp)
                                )
                            }
                        }
                    }

                    // Smoothly expandable Horizontal Circle Photo Selector
                    SettingsExpandableVisibility(
                        visible = isFetchingImages || fetchedImages.size > 1 || (hasFetchedRemoteImages && fetchedImages.size <= 1),
                        label = "actor_adjust_photo_gallery"
                    ) {
                        if (isFetchingImages || fetchedImages.size > 1) {
                            val skeletonBg = palette.skeletonBg
                            val skeletonBorder = if (isLight) Color.Black.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.25f)

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.Start
                            ) {
                                SettingsSectionHeader(
                                    text = if (fetchedImages.size > 1) "Select Photo (${fetchedImages.size})" else "Select Photo",
                                    modifier = Modifier.align(Alignment.Start)
                                )

                                GroupedCard(
                                    colors = settingsColors,
                                    contentPadding = PaddingValues(vertical = 12.dp)
                                ) {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalFadeEdge(20.dp)
                                    ) {
                                        val selectedCanonicalKey = StashDbApiService.normalizeGalleryImageUrlKey(selectedImageUrl)
                                        itemsIndexed(fetchedImages, key = { index, imgUrl -> "${imgUrl}_$index" }) { _, imgUrl ->
                                            val isCurrentPhoto = imgUrl == selectedImageUrl ||
                                                (selectedCanonicalKey.isNotEmpty() &&
                                                    StashDbApiService.normalizeGalleryImageUrlKey(imgUrl) == selectedCanonicalKey)
                                            SelectPhotoCircleItem(
                                                imgUrl = imgUrl,
                                                isSelected = isCurrentPhoto,
                                                skeletonBg = skeletonBg,
                                                skeletonBorder = skeletonBorder,
                                                isBetaTest = isBetaTest,
                                                onSelect = {
                                                    if (!isCurrentPhoto) {
                                                        posX = com.example.data.util.ActorPhotoFraming.DEFAULT_POS_X
                                                        posY = com.example.data.util.ActorPhotoFraming.DEFAULT_POS_Y
                                                        zoom = com.example.data.util.ActorPhotoFraming.DEFAULT_ZOOM
                                                    }
                                                    selectedImageUrl = imgUrl
                                                    editedImageUrl = imgUrl
                                                }
                                            )
                                        }

                                        if (isFetchingImages) {
                                            val skeletonCount = (8 - fetchedImages.size).coerceAtLeast(5)
                                            items(skeletonCount) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(50.dp)
                                                        .clip(CircleShape)
                                                        .background(skeletonBg)
                                                        .border(
                                                            BorderStroke(1.2.dp, skeletonBorder),
                                                            CircleShape
                                                        )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (hasFetchedRemoteImages && fetchedImages.size <= 1) {
                            val sourceLabel = if (actor.isJavStash) "JAVStash" else "StashDB"
                            Text(
                                text = "No extra performer photos found on $sourceLabel",
                                fontSize = 12.sp,
                                color = settingsColors.textSecondary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }

                    SettingsBottomSheetActionRow(
                        secondaryLabel = if (adjustOnlyMode) "Cancel" else "Back",
                        onSecondaryClick = { if (adjustOnlyMode) onDismiss() else isAdjustMode = false },
                        primaryLabel = "Save",
                        onPrimaryClick = {
                            val updatedActor = actor.copy(
                                name = editedName.trim().ifBlank { actor.name },
                                imageUrl = selectedImageUrl.ifBlank { actor.imageUrl },
                                imagePositionX = posX,
                                imagePositionY = posY,
                                imageZoom = zoom,
                                isJavStash = isJavActor
                            )
                            onSave(updatedActor)
                            onDismiss()
                        },
                        useAccentPrimary = true,
                        primaryTestTag = "actor_adjust_save_button",
                        colors = settingsColors
                    )
                }
            }
        }
    }
}
