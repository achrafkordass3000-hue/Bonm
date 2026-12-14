package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.entity.parseStudioLogoConfigs
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.ui.EmbeddedSceneStreams
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.AppTophead
import com.example.ui.components.DownloadQualityPickerSheet
import com.example.ui.components.GroupedCard
import com.example.ui.components.NavIconType
import com.example.ui.components.SettingsBottomSheetActionRow
import com.example.ui.components.SettingsBottomSheetDragHandle
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.StreamLinksSheetContent
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Clean, high-polish StashDB Scene Details screen matching the exact design language
 * and structure from the user request and screenshot.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun StashSceneDetailsScreen(
    viewModel: MainViewModel,
    scene: StashScene,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val isBetaTest = LocalBetaTestPrivacy.current

    com.example.ui.components.SafeScreenBackHandler(onBack = onBack)

    var currentScene by remember(scene.id) { mutableStateOf(sanitizeDetailsScene(scene)) }
    LaunchedEffect(scene) {
        currentScene = mergeEnrichedSceneMetadata(currentScene, sanitizeDetailsScene(scene))
    }

    val currentSettings by viewModel.settings.collectAsStateWithLifecycle()
    val latestSettings by rememberUpdatedState(currentSettings)

    val allLinks by viewModel.allLinks.collectAsStateWithLifecycle()
    val savedCatalogScenes by viewModel.savedCatalogScenes.collectAsStateWithLifecycle()
    val sessionSceneStreams by viewModel.sessionSceneStreams.collectAsStateWithLifecycle()

    var showDownloadQualitySheet by remember(currentScene.id) { mutableStateOf(false) }
    var showCompletedDownloadSheet by remember(currentScene.id) { mutableStateOf(false) }
    var showStreamLinksSheet by remember(currentScene.id) { mutableStateOf(false) }
    var pendingUnfollowPerformer by remember(currentScene.id) { mutableStateOf<StashPerformer?>(null) }
    var pendingUnfollowStudio by remember(currentScene.id) { mutableStateOf<String?>(null) }
    var selectedSexMexPerformerForBrowse by remember(currentScene.id) {
        mutableStateOf<SexMexPerformerBrowseTarget?>(null)
    }
    var directPreviewPhotoIndex by remember(currentScene.id) { mutableStateOf<Int?>(null) }

    // Shared studio logo state resolved once across hero badge & studio hierarchy section
    var sharedResolvedPrimaryLogoUrl by remember(currentScene.id) { mutableStateOf<String?>(null) }

    val studioLogoConfigs = remember(currentSettings.studioLogoConfigsJson) {
        parseStudioLogoConfigs(currentSettings.studioLogoConfigsJson)
    }

    val manualLinkForScene = remember(allLinks, currentScene.id, scene.id) {
        val idsToCheck = setOf(currentScene.id.trim().lowercase(), scene.id.trim().lowercase()).filter { it.isNotEmpty() }
        allLinks.firstOrNull { link ->
            link.stashDbId.isNullOrBlank() && link.id.trim().lowercase() in idsToCheck
        }
    }
    val latestManualLink by rememberUpdatedState(manualLinkForScene)

    LaunchedEffect(savedCatalogScenes, manualLinkForScene) {
        if (manualLinkForScene != null) {
            val updated = savedCatalogScenes.firstOrNull {
                it.id.trim().equals(manualLinkForScene.id.trim(), ignoreCase = true)
            }
            if (updated != null && updated != currentScene) {
                currentScene = updated
            }
        }
    }

    val isPornhubScene = remember(
        currentScene.id,
        currentScene.studioId,
        currentScene.studioName,
        currentScene.studioUrl,
        currentScene.sceneUrls
    ) {
        com.example.network.StudioTrailerExtractor.isPornhubScene(currentScene)
    }
    val isXhamsterScene = remember(
        currentScene.id,
        currentScene.studioId,
        currentScene.studioName,
        currentScene.studioUrl,
        currentScene.sceneUrls
    ) {
        com.example.network.isXhamsterCatalogScene(currentScene)
    }
    val isCatalogueNativeAvatarScene = isPornhubScene || isXhamsterScene

    var photosetResult by remember(scene.id, isCatalogueNativeAvatarScene) {
        mutableStateOf(
            if (isCatalogueNativeAvatarScene) null else com.example.network.Vipercrape.getCachedPhotosetForScene(currentScene)
        )
    }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(scene.id) {
        com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
        viewModel.markSceneNotificationsAsRead(scene.id)
        if (isCatalogueNativeAvatarScene) {
            photosetResult = null
            return@LaunchedEffect
        }
        val activeSettings = latestSettings
        val isJavStash = currentScene.isJavStash
        val key = if (isJavStash) {
            activeSettings.javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
        } else {
            activeSettings.stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
        }
        val isSexMexScene = !isJavStash && (
            currentScene.studioId.equals("sexmex", ignoreCase = true) ||
                currentScene.studioName.equals("SexMex", ignoreCase = true) ||
                currentScene.id.contains("sexmex", ignoreCase = true)
            )

        if (isSexMexScene) {
            val initialSnapshot = currentScene
            val initialHasInfo = initialSnapshot.femalePerformers.isNotEmpty() ||
                initialSnapshot.allPerformers.isNotEmpty() ||
                initialSnapshot.title.isNotBlank()
            val initialPhotosetDeferred = if (photosetResult == null && initialHasInfo) {
                async {
                    com.example.network.Vipercrape.extractPhotosetForScene(
                        scene = initialSnapshot,
                        preferOriginalDirect = activeSettings.highQualityJavPhotoset
                    )?.also { extracted ->
                        if (extracted.items.isNotEmpty()) {
                            photosetResult = extracted
                        }
                    }
                }
            } else {
                null
            }

            val enrichedSexMex = com.example.network.StashDbApiService.enrichScenePerformersFromStashDb(currentScene, key)
            currentScene = mergeEnrichedSceneMetadata(currentScene, enrichedSexMex)
            initialPhotosetDeferred?.await()
            val needsRetry = photosetResult == null &&
                (initialPhotosetDeferred == null || hasNewPhotosetSearchInputs(initialSnapshot, currentScene))
            if (needsRetry) {
                val extracted = com.example.network.Vipercrape.extractPhotosetForScene(
                    scene = currentScene,
                    preferOriginalDirect = latestSettings.highQualityJavPhotoset
                )
                if (extracted != null && extracted.items.isNotEmpty()) {
                    photosetResult = extracted
                }
            }
        } else {
            val initialSnapshot = currentScene
            val initialIsJav = com.example.network.StashDbApiService.isJavScene(initialSnapshot)
            val initialHasJavInputs = initialIsJav && (
                !com.example.network.StashDbApiService.extractStrictJavCode(initialSnapshot).isNullOrBlank() ||
                    com.example.network.Vipercrape.extractJavContentIds(initialSnapshot).isNotEmpty() ||
                    (initialSnapshot.isJavStash && !com.example.network.StashDbApiService.extractJavCode(initialSnapshot.code, initialSnapshot.title).isNullOrBlank())
                )
            val initialHasWesternInputs = !initialIsJav && (
                initialSnapshot.femalePerformers.isNotEmpty() ||
                    initialSnapshot.allPerformers.isNotEmpty() ||
                    initialSnapshot.title.isNotBlank()
                )
            val initialPhotosetDeferred = if (photosetResult == null && (initialHasJavInputs || initialHasWesternInputs)) {
                async {
                    com.example.network.Vipercrape.extractPhotosetForScene(
                        scene = initialSnapshot,
                        preferOriginalDirect = activeSettings.highQualityJavPhotoset
                    )?.also { extracted ->
                        if (extracted.items.isNotEmpty()) {
                            photosetResult = extracted
                        }
                    }
                }
            } else {
                null
            }

            if (latestManualLink == null && (
                    currentScene.studioUrl.isNullOrBlank() ||
                        currentScene.director.isNullOrBlank() ||
                        currentScene.details.isNullOrBlank() ||
                        currentScene.parentStudioName.isNullOrBlank() ||
                        currentScene.code.isNullOrBlank()
                    )
            ) {
                val res = com.example.network.StashDbApiService.fetchSceneById(
                    id = scene.id,
                    apiKey = key,
                    isJavStash = isJavStash,
                    blockMalePerformers = latestSettings.blockMalePerformers
                )
                val full = res.getOrNull()
                if (full != null) {
                    currentScene = mergeEnrichedSceneMetadata(currentScene, full)
                }
            }

            initialPhotosetDeferred?.await()
            val needsRetry = photosetResult == null &&
                (initialPhotosetDeferred == null || hasNewPhotosetSearchInputs(initialSnapshot, currentScene))
            if (needsRetry) {
                val extracted = com.example.network.Vipercrape.extractPhotosetForScene(
                    scene = currentScene,
                    preferOriginalDirect = latestSettings.highQualityJavPhotoset
                )
                if (extracted != null && extracted.items.isNotEmpty()) {
                    photosetResult = extracted
                }
            }
        }
    }

    LaunchedEffect(currentScene) {
        viewModel.updateResolvedSceneMetadata(currentScene)
    }

    val isSaved = remember(savedCatalogScenes, allLinks, currentScene, scene) {
        com.example.data.util.SceneSavePolicy.isSceneSaved(currentScene, savedCatalogScenes, allLinks) ||
            com.example.data.util.SceneSavePolicy.isSceneSaved(scene, savedCatalogScenes, allLinks)
    }

    val embeddedStreams = remember(currentScene, allLinks, sessionSceneStreams) {
        viewModel.getEmbeddedStreamsForScene(currentScene, allLinks, sessionSceneStreams)
    }

    var showStreamSaveModeDialog by remember(currentScene.id) { mutableStateOf(false) }
    var draftMagnetHD by remember(currentScene.id) { mutableStateOf(embeddedStreams.magnetHD) }
    var draftMagnet4K by remember(currentScene.id) { mutableStateOf(embeddedStreams.magnet4K) }
    var draftUrlHD by remember(currentScene.id) { mutableStateOf(embeddedStreams.urlHD) }
    var draftUrl4K by remember(currentScene.id) { mutableStateOf(embeddedStreams.url4K) }
    var draftMagnetVR by remember(currentScene.id) { mutableStateOf(embeddedStreams.magnetVR) }
    var draftUrlVR by remember(currentScene.id) { mutableStateOf(embeddedStreams.urlVR) }

    LaunchedEffect(showStreamLinksSheet, currentScene.id) {
        if (showStreamLinksSheet) {
            draftMagnetHD = embeddedStreams.magnetHD
            draftMagnet4K = embeddedStreams.magnet4K
            draftUrlHD = embeddedStreams.urlHD
            draftUrl4K = embeddedStreams.url4K
            draftMagnetVR = embeddedStreams.magnetVR
            draftUrlVR = embeddedStreams.urlVR
        }
    }

    if (showStreamLinksSheet) {
        val settingsColors = rememberSettingsColors()
        com.example.ui.components.UnifiedAnimatedBottomSheet(
            onDismissRequest = { showStreamLinksSheet = false },
            containerColor = settingsColors.background,
            contentColor = settingsColors.textPrimary,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            scrimColor = Color.Black.copy(alpha = if (settingsColors.isLight) 0.40f else 0.65f),
            dragHandle = { SettingsBottomSheetDragHandle(colors = settingsColors) },
            modifier = Modifier.testTag("scene_details_stream_bottom_sheet")
        ) {
            val animatedDismiss = com.example.ui.components.LocalBottomSheetDismiss.current ?: { showStreamLinksSheet = false }
            StreamLinksSheetContent(
                magnetHD = draftMagnetHD,
                onMagnetHDChange = { draftMagnetHD = it },
                magnet4K = draftMagnet4K,
                onMagnet4KChange = { draftMagnet4K = it },
                urlHD = draftUrlHD,
                onUrlHDChange = { draftUrlHD = it },
                url4K = draftUrl4K,
                onUrl4KChange = { draftUrl4K = it },
                magnetVR = draftMagnetVR,
                onMagnetVRChange = { draftMagnetVR = it },
                urlVR = draftUrlVR,
                onUrlVRChange = { draftUrlVR = it },
                onCancel = animatedDismiss,
                onSave = { showStreamSaveModeDialog = true },
                modifier = Modifier
                    .animateContentSize(animationSpec = AppMotion.DefaultIntSizeSpec)
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            )
        }
    }

    if (showStreamSaveModeDialog) {
        val pendingStreams = EmbeddedSceneStreams(
            magnetHD = draftMagnetHD.trim(),
            magnet4K = draftMagnet4K.trim(),
            urlHD = draftUrlHD.trim(),
            url4K = draftUrl4K.trim(),
            magnetVR = draftMagnetVR.trim(),
            urlVR = draftUrlVR.trim()
        )
        val settingsColors = rememberSettingsColors()
        SettingsModalBottomSheet(
            title = "Save Stream Links",
            subtitle = "Choose how to save these streams",
            onDismissRequest = { showStreamSaveModeDialog = false },
            colors = settingsColors
        ) {
            GroupedCard(
                colors = settingsColors,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Text(
                    text = "Would you like to also save this scene to Saved, or attach these links for watching only?",
                    color = settingsColors.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            SettingsBottomSheetActionRow(
                secondaryLabel = "Watch Only",
                onSecondaryClick = {
                    viewModel.attachStreamsForWatchOnly(currentScene, pendingStreams)
                    showStreamSaveModeDialog = false
                    showStreamLinksSheet = false
                    showDownloadQualitySheet = false
                    viewModel.cancelDownloadPreparation()
                    Toast.makeText(
                        context,
                        "Stream links attached for watching only",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                primaryLabel = "Save Scene & Links",
                onPrimaryClick = {
                    viewModel.saveSceneWithEmbeddedStreams(currentScene, pendingStreams)
                    showStreamSaveModeDialog = false
                    showStreamLinksSheet = false
                    showDownloadQualitySheet = false
                    viewModel.cancelDownloadPreparation()
                    Toast.makeText(
                        context,
                        "Scene & stream links saved to Saved",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                useAccentPrimary = true,
                secondaryTestTag = "stream_dialog_watch_only",
                primaryTestTag = "stream_dialog_save_scene_and_links",
                colors = settingsColors
            )
        }
    }

    if (showDownloadQualitySheet) {
        val downloadPreparationState by viewModel.downloadPreparationState.collectAsStateWithLifecycle()
        DownloadQualityPickerSheet(
            sceneTitle = currentScene.title,
            preparationState = downloadPreparationState,
            onDismiss = {
                showDownloadQualitySheet = false
                viewModel.cancelDownloadPreparation()
            },
            onRetry = {
                viewModel.prepareSceneDownloadOptions(currentScene)
            },
            onOpenStreamLinks = {
                showDownloadQualitySheet = false
                viewModel.cancelDownloadPreparation()
                showStreamLinksSheet = true
            },
            onOpenSettings = {
                showDownloadQualitySheet = false
                viewModel.cancelDownloadPreparation()
                viewModel.navigateTo(ScreenState.Settings)
            },
            onConfirmDownload = { selectedOption, allOptions ->
                showDownloadQualitySheet = false
                viewModel.cancelDownloadPreparation()
                viewModel.enqueuePreparedDownload(
                    scene = currentScene,
                    selectedOption = selectedOption,
                    allOptions = allOptions
                ) { outcome ->
                    val label = if (!selectedOption.isMagnet && !selectedOption.hosterName.isNullOrBlank()) {
                        selectedOption.hosterName
                    } else {
                        selectedOption.qualityKey
                    }
                    val msg = when (outcome) {
                        MainViewModel.EnqueueDownloadOutcome.QUEUED -> "Queued $label download"
                        MainViewModel.EnqueueDownloadOutcome.REQUEUED -> "Resumed $label download"
                        MainViewModel.EnqueueDownloadOutcome.ALREADY_IN_QUEUE -> "Already in Downloads queue"
                        MainViewModel.EnqueueDownloadOutcome.ALREADY_COMPLETED -> "Already downloaded offline"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onConfirmAlbumClips = { parentOption, selectedClips ->
                showDownloadQualitySheet = false
                viewModel.cancelDownloadPreparation()
                viewModel.enqueueAlbumClipsDownload(
                    scene = currentScene,
                    parentOption = parentOption,
                    selectedClips = selectedClips
                ) { queuedCount, skippedCount ->
                    val msg = when {
                        queuedCount == 0 -> "Selected clips are already in Downloads"
                        queuedCount == 1 && skippedCount == 0 -> "Queued 1 clip for sequential download"
                        skippedCount > 0 -> "Queued $queuedCount clip(s) ($skippedCount already in Downloads)"
                        else -> "Queued $queuedCount clips sequentially"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            inlineStreamLinksContent = { onClose ->
                LaunchedEffect(Unit) {
                    draftMagnetHD = embeddedStreams.magnetHD
                    draftMagnet4K = embeddedStreams.magnet4K
                    draftUrlHD = embeddedStreams.urlHD
                    draftUrl4K = embeddedStreams.url4K
                    draftMagnetVR = embeddedStreams.magnetVR
                    draftUrlVR = embeddedStreams.urlVR
                }
                StreamLinksSheetContent(
                    magnetHD = draftMagnetHD,
                    onMagnetHDChange = { draftMagnetHD = it },
                    magnet4K = draftMagnet4K,
                    onMagnet4KChange = { draftMagnet4K = it },
                    urlHD = draftUrlHD,
                    onUrlHDChange = { draftUrlHD = it },
                    url4K = draftUrl4K,
                    onUrl4KChange = { draftUrl4K = it },
                    magnetVR = draftMagnetVR,
                    onMagnetVRChange = { draftMagnetVR = it },
                    urlVR = draftUrlVR,
                    onUrlVRChange = { draftUrlVR = it },
                    onCancel = onClose,
                    onSave = { showStreamSaveModeDialog = true }
                )
            }
        )
    }

    if (showCompletedDownloadSheet) {
        val sceneDownload by remember(viewModel, currentScene.id) {
            viewModel.downloadsBySceneId.map { it[currentScene.id] }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = viewModel.downloadsBySceneId.value[currentScene.id])

        sceneDownload?.let { activeDownload ->
            val settingsColors = rememberSettingsColors()
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            SettingsModalBottomSheet(
                title = "Offline Download Ready",
                subtitle = com.example.downloads.DownloadStorage.formatBytes(activeDownload.totalBytes),
                onDismissRequest = { showCompletedDownloadSheet = false },
                sheetState = sheetState,
                colors = settingsColors
            ) {
                GroupedCard(colors = settingsColors) {
                    SettingsBottomSheetOptionRow(
                        title = "Play Offline",
                        subtitle = com.example.downloads.DownloadStorage.formatBytes(activeDownload.totalBytes),
                        iconRole = AppIconRole.PLAY,
                        selected = true,
                        colors = settingsColors,
                        trailing = {},
                        onClick = {
                            showCompletedDownloadSheet = false
                            viewModel.playDownloadedScene(activeDownload) {
                                Toast.makeText(context, "Offline file not found. Re-queueing download...", Toast.LENGTH_SHORT).show()
                                viewModel.retryDownload(activeDownload.id)
                            }
                        }
                    )
                    SettingsDivider(colors = settingsColors)
                    SettingsBottomSheetOptionRow(
                        title = "Open Downloads",
                        iconRole = AppIconRole.DOWNLOAD_LIST,
                        showChevron = true,
                        colors = settingsColors,
                        onClick = {
                            showCompletedDownloadSheet = false
                            viewModel.navigateTo(ScreenState.Downloads)
                        }
                    )
                }
            }
        }
    }

    val isCurrentSceneSexMex = remember(
        currentScene.id,
        currentScene.isJavStash,
        currentScene.studioId,
        currentScene.studioName
    ) {
        !currentScene.isJavStash && (
            currentScene.studioId.equals("sexmex", ignoreCase = true) ||
                currentScene.studioName.equals("SexMex", ignoreCase = true) ||
                currentScene.id.contains("sexmex", ignoreCase = true)
            )
    }
    val isStashDbOrJavStashScene = !isCurrentSceneSexMex

    val allPerformers = remember(currentScene, currentSettings.blockMalePerformers) {
        val list = if (currentScene.allPerformers.isNotEmpty()) {
            currentScene.allPerformers
        } else {
            currentScene.femalePerformers
        }
        list
            .filter { it.name.trim().isNotEmpty() }
            .filter { com.example.network.StashDbApiService.isPerformerAllowed(it, currentSettings.blockMalePerformers) }
            .distinctBy { it.id.ifBlank { it.name.lowercase() } }
    }

    val formattedDuration = remember(currentScene.durationSeconds) {
        formatDurationSeconds(currentScene.durationSeconds)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = palette.bg,
            topBar = {
                AppTophead(
                    title = "Scene Details",
                    navIconType = NavIconType.BACK,
                    onNavClick = onBack,
                    showBorder = false,
                    actions = {
                        if (manualLinkForScene != null) {
                            com.example.ui.components.HeaderActionIconButton(
                                onClick = {
                                    viewModel.navigateTo(ScreenState.AddEditLink(linkId = manualLinkForScene.id))
                                },
                                modifier = Modifier.testTag("scene_details_edit_manual_button")
                            ) { iconSize, _ ->
                                Icon(
                                    imageVector = appIcon(AppIconRole.EDIT),
                                    contentDescription = "Edit Scene",
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(iconSize)
                                )
                            }
                        }

                        com.example.ui.components.HeaderActionIconButton(
                            onClick = { showStreamLinksSheet = true },
                            modifier = Modifier.testTag("scene_details_add_streams_button")
                        ) { iconSize, _ ->
                            Icon(
                                imageVector = appIcon(AppIconRole.EDIT, isActive = embeddedStreams.hasAnyStream),
                                contentDescription = "Add Stream Links",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(iconSize)
                            )
                        }

                        SceneDetailsDownloadActionButton(
                            viewModel = viewModel,
                            currentScene = currentScene,
                            onShowCompletedSheet = { showCompletedDownloadSheet = true },
                            onShowQualitySheet = {
                                showDownloadQualitySheet = true
                                viewModel.prepareSceneDownloadOptions(currentScene)
                            }
                        )

                        com.example.ui.components.HeaderActionIconButton(
                            onClick = { viewModel.quickSaveHomeCatalogScene(currentScene) },
                            modifier = Modifier.testTag("scene_details_save_top_button")
                        ) { iconSize, _ ->
                            Icon(
                                imageVector = appIcon(AppIconRole.BOOKMARK, isActive = isSaved),
                                contentDescription = if (isSaved) "Saved" else "Save to Vault",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(iconSize)
                            )
                        }
                    }
                )
            }
        ) { paddingValues ->
            val sceneDetailsScrollState = com.example.ui.components.rememberRestorableScrollState(
                scrollKey = "scene_details_${currentScene.id}",
                viewModel = viewModel
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(sceneDetailsScrollState)
                    .testTag("stash_scene_details_container")
            ) {
                SceneDetailsHeroSection(
                    viewModel = viewModel,
                    currentScene = currentScene,
                    isPornhubScene = isPornhubScene,
                    isXhamsterScene = isXhamsterScene,
                    isCatalogueNativeAvatarScene = isCatalogueNativeAvatarScene,
                    logoOnDetails = currentSettings.logoOnDetails,
                    javstashApiKey = currentSettings.javstashApiKey,
                    enableVideoPlayerGestures = currentSettings.enableVideoPlayerGestures,
                    lockInlinePlayerPortrait = currentSettings.lockInlinePlayerPortrait,
                    sharedResolvedPrimaryLogoUrl = sharedResolvedPrimaryLogoUrl,
                    onPrimaryLogoResolved = { url ->
                        if (!url.isNullOrBlank()) {
                            sharedResolvedPrimaryLogoUrl = url
                        }
                    }
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    val displayTitle = remember(currentScene.isJavStash, currentScene.code, currentScene.title) {
                        if (currentScene.isJavStash) {
                            com.example.network.StashDbApiService.extractJavCode(currentScene.code, currentScene.title)
                                ?.takeIf { it.isNotBlank() }
                                ?: currentScene.title.ifBlank { "Untitled Scene" }
                        } else {
                            currentScene.title.ifBlank { "Untitled Scene" }
                        }
                    }
                    Text(
                        text = displayTitle,
                        color = palette.textPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 28.sp,
                        modifier = Modifier.testTag("scene_details_title")
                    )

                    val dateText = currentScene.date?.takeIf { it.isNotBlank() }
                    val isUpcomingScene = remember(currentScene.date) {
                        com.example.data.util.SceneReleasePolicy.isUpcomingScene(currentScene)
                    }
                    if (dateText != null || formattedDuration != null || isUpcomingScene) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("scene_details_date_time_row"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                if (!dateText.isNullOrBlank()) {
                                    Text(
                                        text = dateText,
                                        color = if (isUpcomingScene) accent else palette.textSecondary,
                                        fontSize = 14.sp,
                                        fontWeight = if (isUpcomingScene) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("scene_details_date_text")
                                    )
                                }
                                if (isUpcomingScene) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = accent.copy(alpha = 0.14f),
                                        border = androidx.compose.foundation.BorderStroke(
                                            width = 0.8.dp,
                                            color = accent.copy(alpha = 0.34f)
                                        ),
                                        modifier = Modifier.testTag("scene_details_prerelease_badge")
                                    ) {
                                        Text(
                                            text = "Pre-Release",
                                            color = accent,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            letterSpacing = 0.2.sp,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                                        )
                                    }
                                }
                            }
                            if (!formattedDuration.isNullOrBlank()) {
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = formattedDuration,
                                    color = palette.textSecondary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier.testTag("scene_details_duration_text")
                                )
                            }
                        }
                    }

                    SceneDetailsDescriptionSection(
                        rawDetails = currentScene.details,
                        isPornhubScene = isPornhubScene,
                        translateDescriptions = currentSettings.translateDescriptions,
                        descriptionTargetLang = currentSettings.descriptionTargetLang
                    )

                    val photosetItems = if (isPornhubScene) emptyList() else photosetResult?.items.orEmpty()
                    SceneDetailsPhotosetSection(
                        currentScene = currentScene,
                        photosetItems = photosetItems,
                        isPornhubScene = isPornhubScene,
                        highQualityJavPhotoset = currentSettings.highQualityJavPhotoset,
                        isBetaTest = isBetaTest,
                        onOpenFullGallery = {
                            viewModel.openScenePhotoset(
                                scene = currentScene,
                                items = photosetItems,
                                initialPreviewIndex = null
                            )
                        },
                        onOpenPhotoIndex = { idx -> directPreviewPhotoIndex = idx }
                    )

                    SceneDetailsPerformersSection(
                        viewModel = viewModel,
                        currentScene = currentScene,
                        allPerformers = allPerformers,
                        isCatalogueNativeAvatarScene = isCatalogueNativeAvatarScene,
                        isCurrentSceneSexMex = isCurrentSceneSexMex,
                        isStashDbOrJavStashScene = isStashDbOrJavStashScene,
                        isBetaTest = isBetaTest,
                        javstashApiKey = currentSettings.javstashApiKey,
                        stashDbApiKey = currentSettings.stashDbApiKey,
                        onRequestUnfollowPerformer = { perf -> pendingUnfollowPerformer = perf },
                        onSelectSexMexPerformer = { perf, displayPerfName, avatarUrl ->
                            selectedSexMexPerformerForBrowse = SexMexPerformerBrowseTarget(
                                performer = perf,
                                displayName = displayPerfName,
                                avatarUrl = avatarUrl
                            )
                        }
                    )

                    SceneDetailsStudioSectionContainer(
                        viewModel = viewModel,
                        currentScene = currentScene,
                        studioLogoConfigs = studioLogoConfigs,
                        isBetaTest = isBetaTest,
                        isStashDbOrJavStashScene = isStashDbOrJavStashScene,
                        stashDbApiKey = currentSettings.stashDbApiKey,
                        javstashApiKey = currentSettings.javstashApiKey,
                        sharedResolvedPrimaryLogoUrl = sharedResolvedPrimaryLogoUrl,
                        onPrimaryLogoResolved = { url ->
                            if (!url.isNullOrBlank()) {
                                sharedResolvedPrimaryLogoUrl = url
                            }
                        },
                        onRequestUnfollowStudio = { name -> pendingUnfollowStudio = name }
                    )

                    val targetStudioUrl = remember(
                        currentScene.studioUrl,
                        currentScene.sceneUrls,
                        currentScene.studioName,
                        currentScene.parentStudioName,
                        currentScene.id
                    ) {
                        com.example.network.StashDbApiService.selectBestStudioUrlForScene(currentScene)
                    }

                    if (targetStudioUrl != null) {
                        Spacer(modifier = Modifier.height(24.dp))
                        Text(
                            text = "Links",
                            color = palette.textPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.surface.copy(alpha = 0.4f))
                                .clickable {
                                    try {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetStudioUrl))
                                        context.startActivity(intent)
                                    } catch (_: Exception) {
                                        Toast.makeText(context, "Cannot open link", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.STUDIO),
                                contentDescription = "Studio Link",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(24.dp)
                            )

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Studio",
                                    color = palette.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = targetStudioUrl,
                                    color = palette.textSecondary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    val navBarClearance = currentSettings.navBarHeightDp.coerceIn(48, 80).dp + 56.dp
                    Spacer(
                        modifier = Modifier
                            .navigationBarsPadding()
                            .height(navBarClearance)
                    )
                }
            }

            selectedSexMexPerformerForBrowse?.let { browseTarget ->
                SexMexPerformerBrowseBottomSheet(
                    onDismiss = { selectedSexMexPerformerForBrowse = null },
                    onBrowseStashDb = {
                        val chosen = browseTarget.performer
                        selectedSexMexPerformerForBrowse = null
                        viewModel.openHomeCatalogActor(currentScene, chosen)
                    },
                    onBrowseSexMex = {
                        val chosen = browseTarget.performer
                        selectedSexMexPerformerForBrowse = null
                        viewModel.openSexMexPerformer(chosen)
                    }
                )
            }

            if (pendingUnfollowPerformer != null) {
                val perf = pendingUnfollowPerformer!!
                val cleanName = cleanPerformerName(perf.name).ifBlank { perf.name }
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                val settingsColors = rememberSettingsColors()
                SettingsModalBottomSheet(
                    title = "Unfollow",
                    subtitle = "Are you sure you want to remove $cleanName from saved actors?",
                    onDismissRequest = { pendingUnfollowPerformer = null },
                    sheetState = sheetState,
                    colors = settingsColors,
                    modifier = Modifier.testTag("unfollow_performer_sheet")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.toggleSaveActor(perf)
                                pendingUnfollowPerformer = null
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFF4D6D),
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("confirm_unfollow_performer_button")
                        ) {
                            Text("Remove / Unfollow", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { pendingUnfollowPerformer = null },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Cancel", color = settingsColors.textPrimary)
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            }

            if (pendingUnfollowStudio != null) {
                val studioName = pendingUnfollowStudio!!
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                val settingsColors = rememberSettingsColors()
                SettingsModalBottomSheet(
                    title = "Unfollow",
                    subtitle = "Are you sure you want to remove $studioName from saved studios?",
                    onDismissRequest = { pendingUnfollowStudio = null },
                    sheetState = sheetState,
                    colors = settingsColors,
                    modifier = Modifier.testTag("unfollow_studio_sheet")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.toggleSaveStudio(studioId = null, studioName = studioName)
                                pendingUnfollowStudio = null
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFF4D6D),
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("confirm_unfollow_studio_button")
                        ) {
                            Text("Remove / Unfollow", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { pendingUnfollowStudio = null },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Cancel", color = settingsColors.textPrimary)
                        }
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            }
        }

        val previewPhotos = photosetResult?.items.orEmpty()
        var retainedDirectPreviewIndex by rememberSaveable(currentScene.id) { mutableStateOf(0) }
        LaunchedEffect(directPreviewPhotoIndex) {
            if (directPreviewPhotoIndex != null) {
                retainedDirectPreviewIndex = directPreviewPhotoIndex ?: 0
            }
        }
        AnimatedVisibility(
            visible = directPreviewPhotoIndex != null && previewPhotos.isNotEmpty(),
            enter = AppMotion.DefaultFadeIn,
            exit = AppMotion.DefaultFadeOut,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(60f)
        ) {
            val startIdx = (directPreviewPhotoIndex ?: retainedDirectPreviewIndex)
                .coerceIn(0, (previewPhotos.size - 1).coerceAtLeast(0))
            val previewPerformers = remember(currentScene.femalePerformers, allPerformers) {
                currentScene.femalePerformers.ifEmpty { allPerformers }
            }
            key(startIdx) {
                PhotosetPreviewOverlay(
                    viewModel = viewModel,
                    items = previewPhotos,
                    femalePerformers = previewPerformers,
                    isJavStash = currentScene.isJavStash,
                    initialIndex = startIdx,
                    onClose = { directPreviewPhotoIndex = null }
                )
            }
        }
    }
}

/**
 * Isolates `downloadsBySceneId` observation to the single 32dp top-bar icon so active download
 * progress updates do not recompose the rest of Scene Details.
 */
@Composable
private fun SceneDetailsDownloadActionButton(
    viewModel: MainViewModel,
    currentScene: StashScene,
    onShowCompletedSheet: () -> Unit,
    onShowQualitySheet: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current

    val sceneDownload by remember(viewModel, currentScene.id) {
        viewModel.downloadsBySceneId
            .map { it[currentScene.id] }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.downloadsBySceneId.value[currentScene.id])

    val isDownloadActive = sceneDownload != null &&
        com.example.data.local.entity.DownloadStatus.isPendingOrActive(sceneDownload!!.status)
    val isDownloadCompleted = sceneDownload?.status == com.example.data.local.entity.DownloadStatus.COMPLETED

    com.example.ui.components.HeaderActionIconButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            when {
                isDownloadCompleted -> onShowCompletedSheet()
                isDownloadActive -> viewModel.navigateTo(ScreenState.Downloads)
                else -> onShowQualitySheet()
            }
        },
        modifier = Modifier.testTag("scene_details_download_top_button")
    ) { iconSize, showCircles ->
        Box(
            modifier = Modifier.size(if (showCircles) 28.dp else 32.dp),
            contentAlignment = Alignment.Center
        ) {
            if (sceneDownload?.status == com.example.data.local.entity.DownloadStatus.DOWNLOADING) {
                val frac = (sceneDownload!!.progressPercent / 100f).coerceIn(0f, 1f)
                CircularProgressIndicator(
                    progress = { frac },
                    modifier = Modifier.size(if (showCircles) 24.dp else 28.dp),
                    color = accent,
                    trackColor = palette.border,
                    strokeWidth = 2.4.dp
                )
                Text(
                    text = "${sceneDownload!!.progressPercent}",
                    color = accent,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            } else if (isDownloadActive) {
                CircularProgressIndicator(
                    modifier = Modifier.size(if (showCircles) 22.dp else 26.dp),
                    color = accent,
                    trackColor = palette.border,
                    strokeWidth = 2.dp
                )
                Icon(
                    imageVector = appIcon(AppIconRole.DOWNLOAD, isActive = true),
                    contentDescription = "Download Queued",
                    tint = accent,
                    modifier = Modifier.size(if (showCircles) 12.dp else 14.dp)
                )
            } else {
                Icon(
                    imageVector = if (isDownloadCompleted) {
                        appIcon(AppIconRole.CHECK_CIRCLE, isActive = true)
                    } else {
                        appIcon(AppIconRole.DOWNLOAD)
                    },
                    contentDescription = if (isDownloadCompleted) "Downloaded Offline" else "Download Scene",
                    tint = if (isDownloadCompleted) accent else palette.textPrimary,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

private data class SexMexPerformerBrowseTarget(
    val performer: StashPerformer,
    val displayName: String,
    val avatarUrl: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SexMexPerformerBrowseBottomSheet(
    onDismiss: () -> Unit,
    onBrowseStashDb: () -> Unit,
    onBrowseSexMex: () -> Unit
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val circleBg = if (settingsColors.isLight) Color(0xFF1F222A) else Color(0xFF1A1C22)

    SettingsModalBottomSheet(
        title = "Browse Performer",
        subtitle = "Choose a source catalog",
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        colors = settingsColors,
        modifier = Modifier.testTag("sexmex_performer_browse_sheet")
    ) {
        GroupedCard(colors = settingsColors) {
            SettingsBottomSheetOptionRow(
                title = "Browse on StashDB",
                showChevron = true,
                colors = settingsColors,
                leadingContent = {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.STORAGE),
                            contentDescription = "StashDB",
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                },
                modifier = Modifier.testTag("sexmex_browse_option_stashdb"),
                onClick = onBrowseStashDb
            )

            SettingsDivider(colors = settingsColors)

            SettingsBottomSheetOptionRow(
                title = "Browse on SexMex",
                showChevron = true,
                colors = settingsColors,
                leadingContent = {
                    val sexMexLogoReq = remember(context) {
                        ImageRequest.Builder(context)
                            .data(com.example.network.SexMexScraper.SEXMEX_LOGO_URL)
                            .size(96, 96)
                            .crossfade(true)
                            .build()
                    }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(circleBg)
                            .border(1.dp, settingsColors.divider, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        AsyncImage(
                            model = sexMexLogoReq,
                            contentDescription = "SexMex",
                            placeholder = painterResource(id = R.drawable.ic_sexmex),
                            error = painterResource(id = R.drawable.ic_sexmex),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(6.dp)
                        )
                    }
                },
                modifier = Modifier.testTag("sexmex_browse_option_sexmex"),
                onClick = onBrowseSexMex
            )
        }
    }
}

/**
 * Merges incoming scene metadata without discarding previously enriched fields (details, director,
 * parentStudioName, studioUrl, studioLogo, fallbackCoverUrl, code, performers, or sceneUrls)
 * for the same scene ID.
 */
internal fun sanitizeDetailsScene(scene: StashScene): StashScene {
    if (!com.example.network.StashDbApiService.isExplicitlyNonJavSource(scene)) return scene
    val needsReset = scene.isJavStash ||
        scene.femalePerformers.any { it.isJavStash } ||
        scene.allPerformers.any { it.isJavStash }
    if (!needsReset) return scene
    return scene.copy(
        isJavStash = false,
        femalePerformers = scene.femalePerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it },
        allPerformers = scene.allPerformers.map { if (it.isJavStash) it.copy(isJavStash = false) else it }
    )
}

internal fun mergeEnrichedSceneMetadata(existing: StashScene, incoming: StashScene): StashScene {
    val cleanIncoming = sanitizeDetailsScene(incoming)
    val cleanExisting = sanitizeDetailsScene(existing)
    if (cleanExisting.id != cleanIncoming.id) return cleanIncoming
    if (cleanExisting == cleanIncoming) return cleanExisting
    val merged = cleanIncoming.copy(
        title = cleanIncoming.title.takeIf { it.isNotBlank() } ?: cleanExisting.title,
        details = cleanIncoming.details?.takeIf { it.isNotBlank() } ?: cleanExisting.details,
        date = cleanIncoming.date?.takeIf { it.isNotBlank() } ?: cleanExisting.date,
        coverUrl = cleanIncoming.coverUrl?.takeIf { it.isNotBlank() } ?: cleanExisting.coverUrl,
        fallbackCoverUrl = cleanIncoming.fallbackCoverUrl?.takeIf { it.isNotBlank() } ?: cleanExisting.fallbackCoverUrl,
        studioId = cleanIncoming.studioId?.takeIf { it.isNotBlank() } ?: cleanExisting.studioId,
        studioName = cleanIncoming.studioName?.takeIf { it.isNotBlank() } ?: cleanExisting.studioName,
        studioLogo = cleanIncoming.studioLogo?.takeIf { it.isNotBlank() } ?: cleanExisting.studioLogo,
        studioUrl = cleanIncoming.studioUrl?.takeIf { it.isNotBlank() } ?: cleanExisting.studioUrl,
        parentStudioId = cleanIncoming.parentStudioId?.takeIf { it.isNotBlank() } ?: cleanExisting.parentStudioId,
        parentStudioName = cleanIncoming.parentStudioName?.takeIf { it.isNotBlank() } ?: cleanExisting.parentStudioName,
        director = cleanIncoming.director?.takeIf { it.isNotBlank() } ?: cleanExisting.director,
        code = cleanIncoming.code?.takeIf { it.isNotBlank() } ?: cleanExisting.code,
        durationSeconds = cleanIncoming.durationSeconds ?: cleanExisting.durationSeconds,
        femalePerformers = cleanIncoming.femalePerformers.ifEmpty { cleanExisting.femalePerformers },
        allPerformers = cleanIncoming.allPerformers.ifEmpty { cleanExisting.allPerformers },
        sceneUrls = (cleanIncoming.sceneUrls + cleanExisting.sceneUrls)
            .distinctBy { it.url.trim().lowercase(Locale.US) }
    )
    return sanitizeDetailsScene(merged)
}

private val parenAliasRegex = Regex("\\s*\\([^)]*\\)")
private val bracketAliasRegex = Regex("\\s*\\[[^]]*\\]")
private const val MAX_CLEAN_PERFORMER_CACHE_SIZE = 512
private val cleanPerformerNameLru = object : LinkedHashMap<String, String>(128, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
        return size > MAX_CLEAN_PERFORMER_CACHE_SIZE
    }
}
private val cleanPerformerNameLock = Any()

/**
 * Strips aliases or descriptions in parentheses or brackets from performer names.
 * e.g. "Joseph Justice (GI Joev)" -> "Joseph Justice"
 */
fun cleanPerformerName(name: String): String {
    if (name.isEmpty()) return ""
    synchronized(cleanPerformerNameLock) {
        cleanPerformerNameLru[name]?.let { return it }
    }
    val cleaned = if (!name.contains('(') && !name.contains('[')) {
        name.trim()
    } else {
        name
            .replace(parenAliasRegex, "")
            .replace(bracketAliasRegex, "")
            .trim()
    }
    synchronized(cleanPerformerNameLock) {
        cleanPerformerNameLru[name] = cleaned
    }
    return cleaned
}

/**
 * Formats duration in seconds to "MM:SS" or "H:MM:SS".
 */
fun formatDurationSeconds(seconds: Int?): String? {
    if (seconds == null || seconds <= 0) return null
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, secs)
    }
}

internal fun hasNewPhotosetSearchInputs(before: StashScene, after: StashScene): Boolean {
    if (before === after) return false
    if (!after.code.orEmpty().trim().equals(before.code.orEmpty().trim(), ignoreCase = true) && !after.code.isNullOrBlank()) return true
    if (!after.title.trim().equals(before.title.trim(), ignoreCase = true) && after.title.isNotBlank()) return true
    if (com.example.network.StashDbApiService.isJavScene(after) != com.example.network.StashDbApiService.isJavScene(before)) return true
    val beforeJavIds = com.example.network.Vipercrape.extractJavContentIds(before).toSet()
    val afterJavIds = com.example.network.Vipercrape.extractJavContentIds(after).toSet()
    if ((afterJavIds - beforeJavIds).isNotEmpty()) return true
    val beforePerformers = (before.femalePerformers + before.allPerformers)
        .map { cleanPerformerName(it.name).lowercase(Locale.US) }
        .filter { it.isNotEmpty() }
        .toSet()
    val afterPerformers = (after.femalePerformers + after.allPerformers)
        .map { cleanPerformerName(it.name).lowercase(Locale.US) }
        .filter { it.isNotEmpty() }
        .toSet()
    if ((afterPerformers - beforePerformers).isNotEmpty()) return true
    if (before.studioName.isNullOrBlank() && (!after.studioName.isNullOrBlank() || !after.parentStudioName.isNullOrBlank())) return true
    if (before.date.isNullOrBlank() && !after.date.isNullOrBlank()) return true
    val beforeViper = before.sceneUrls.any { it.url.contains("viper", ignoreCase = true) }
    val afterViper = after.sceneUrls.any { it.url.contains("viper", ignoreCase = true) }
    return !beforeViper && afterViper
}
