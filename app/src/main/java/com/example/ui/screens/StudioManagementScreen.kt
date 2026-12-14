package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.request.ImageRequest
import com.example.data.local.entity.StudioEntity
import com.example.data.local.entity.normalizeStudioConfigKey
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.LocalBottomSheetDismiss
import com.example.ui.components.PasteTrailingIcon
import com.example.ui.components.SettingsBottomSheetActionRow
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsCapsuleTextField
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsExpandableVisibility
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.ShimmerBrush
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberResolvedStudioCircleBackground
import com.example.ui.components.rememberSceneCoverRevealState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import java.util.UUID

private val PrivacyScrim = Color.Black.copy(alpha = 0.75f)

@Composable
internal fun StudiosManagementPageContent(
    viewModel: MainViewModel,
    studios: List<StudioEntity>,
    filteredStudios: List<StudioEntity>,
    studioLogoConfigs: Map<String, com.example.data.local.entity.StudioLogoConfig>,
    sortOption: ManagementSortOption,
    searchQuery: String,
    listState: androidx.compose.foundation.lazy.LazyListState,
    topPadding: Dp,
    onClearSearch: () -> Unit,
    onOpenAddDialog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val isLight = isAppLightTheme()
    val circleBorderColor = if (isLight) Color.Black.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.90f)

    Box(
        modifier = modifier.background(settingsColors.background)
    ) {
        if (studios.isEmpty()) {
            DirectoryEmptyStateCard(
                icon = appIcon(AppIconRole.STUDIO),
                title = "No studios in library",
                subtitle = "Save studios from scenes or add a studio manually to organize your directory.",
                actionLabel = "Add Studio",
                onActionClick = onOpenAddDialog,
                usePrimaryCta = true,
                actionTestTag = "studios_empty_add_button",
                colors = settingsColors,
                modifier = Modifier.padding(top = topPadding, bottom = 96.dp)
            )
        } else if (filteredStudios.isEmpty()) {
            DirectoryEmptyStateCard(
                icon = appIcon(AppIconRole.SEARCH),
                title = "No studios found",
                subtitle = "No saved studios match \"$searchQuery\".",
                actionLabel = "Clear Search",
                onActionClick = onClearSearch,
                usePrimaryCta = false,
                actionTestTag = "studios_management_clear_search_button",
                colors = settingsColors,
                modifier = Modifier.padding(top = topPadding, bottom = 96.dp)
            )
        } else {
            AnimatedContent(
                targetState = sortOption,
                transitionSpec = {
                    (
                        AppMotion.DefaultFadeIn +
                            scaleIn(
                                initialScale = 0.985f,
                                animationSpec = AppMotion.DefaultFloatSpec
                            )
                        ) togetherWith (
                        AppMotion.DefaultFadeOut +
                            scaleOut(
                                targetScale = 0.992f,
                                animationSpec = AppMotion.DefaultFloatSpec
                            )
                        ) using SizeTransform(clip = false)
                },
                label = "studio_management_sort_transition"
            ) { renderedSort ->
                val renderedStudios = if (renderedSort == sortOption) {
                    filteredStudios
                } else {
                    remember(studios, renderedSort, searchQuery) {
                        val sorted = when (renderedSort) {
                            ManagementSortOption.NAME_AZ -> studios.sortedBy { it.name.lowercase() }
                            ManagementSortOption.NAME_ZA -> studios.sortedByDescending { it.name.lowercase() }
                            ManagementSortOption.NEWEST -> studios.sortedByDescending { it.createdAt }
                            ManagementSortOption.OLDEST -> studios.sortedBy { it.createdAt }
                        }
                        if (searchQuery.isBlank()) sorted
                        else {
                            val q = searchQuery.trim().lowercase()
                            sorted.filter { it.name.lowercase().contains(q) }
                        }
                    }
                }
                val renderedListState = if (renderedSort == sortOption) {
                    listState
                } else {
                    rememberLazyListState()
                }
                val sectionTitle = remember(renderedStudios.size, searchQuery) {
                    if (searchQuery.isNotBlank()) {
                        "Matching Studios · ${renderedStudios.size}"
                    } else {
                        "Saved Studios · ${renderedStudios.size}"
                    }
                }
                val totalCount = renderedStudios.size

                LazyColumn(
                    state = renderedListState,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(
                        top = topPadding + 4.dp,
                        bottom = 116.dp
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("studio_management_list")
                ) {
                    item(
                        key = "studios_section_header",
                        contentType = "section_header"
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp)
                                .padding(horizontal = SettingsTokens.PageGutter)
                        ) {
                            SettingsSectionHeader(text = sectionTitle)
                        }
                    }

                    itemsIndexed(
                        items = renderedStudios,
                        key = { _, studio -> studio.id },
                        contentType = { _, _ -> "studio_management_row" }
                    ) { index, studio ->
                        val isBetaTest = LocalBetaTestPrivacy.current
                        val manualBgHex = remember(studio.logoBgColor, studio.name, studioLogoConfigs) {
                            studio.logoBgColor?.trim()?.takeIf { it.isNotEmpty() }
                                ?: studioLogoConfigs[normalizeStudioConfigKey(studio.name)]?.circleBgColorHex?.trim()?.takeIf { it.isNotEmpty() }
                        }
                        val effectiveLogoUrl = remember(studio.logoUrl, studio.imageUrl, studio.name) {
                            studio.logoUrl?.trim()?.takeIf { it.isNotEmpty() }
                                ?: studio.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
                                ?: if (studio.name.trim().equals("SexMex", ignoreCase = true)) {
                                    com.example.network.SexMexScraper.SEXMEX_LOGO_URL
                                } else {
                                    null
                                }
                        }
                        val studioCustomBg = rememberResolvedStudioCircleBackground(
                            logoUrl = effectiveLogoUrl,
                            manualBgColorHex = manualBgHex
                        ).color
                        val itemShape = remember(index, totalCount) {
                            directoryGroupedItemShape(index = index, totalCount = totalCount)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp)
                                .padding(horizontal = SettingsTokens.PageGutter)
                                .animateItem(
                                    fadeInSpec = AppMotion.DefaultFloatSpec,
                                    placementSpec = AppMotion.DefaultIntOffsetSpec,
                                    fadeOutSpec = AppMotion.DefaultFloatSpec
                                )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(itemShape)
                                    .background(settingsColors.cardContainer)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = SettingsTokens.RowMinHeightTwoLine)
                                        .clickable {
                                            viewModel.openStudioProfile(studio)
                                        }
                                        .padding(
                                            start = SettingsTokens.RowHorizontalPadding,
                                            end = 10.dp,
                                            top = 10.dp,
                                            bottom = 10.dp
                                        )
                                        .testTag("studio_list_row_${studio.id}"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    // Circular Studio Logo
                                    if (!effectiveLogoUrl.isNullOrEmpty()) {
                                        val context = LocalContext.current
                                        val imageRequest = remember(effectiveLogoUrl, context) {
                                            ImageRequest.Builder(context)
                                                .data(effectiveLogoUrl)
                                                .size(200, 200)
                                                .memoryCacheKey("${effectiveLogoUrl}_200")
                                                .crossfade(false)
                                                .build()
                                        }
                                        var isLogoLoaded by remember(effectiveLogoUrl) { mutableStateOf(false) }
                                        var isLogoError by remember(effectiveLogoUrl) { mutableStateOf(false) }
                                        var wasLogoCacheHit by remember(effectiveLogoUrl) { mutableStateOf(false) }
                                        val logoReveal = rememberSceneCoverRevealState(
                                            isImageLoaded = isLogoLoaded,
                                            isImageError = isLogoError,
                                            wasMemoryCacheHit = wasLogoCacheHit,
                                            label = "studio_row_logo_reveal"
                                        )

                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
                                                .clip(CircleShape)
                                                .background(studioCustomBg)
                                                .border(1.25.dp, circleBorderColor, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (logoReveal.alpha < 0.99f && !isLogoError) {
                                                val shimmerBrush = ShimmerBrush(targetValue = 700f)
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .graphicsLayer { alpha = (1f - logoReveal.alpha).coerceIn(0f, 1f) }
                                                        .background(settingsColors.buttonContainer)
                                                        .background(shimmerBrush)
                                                )
                                            }

                                            AsyncImage(
                                                model = imageRequest,
                                                contentDescription = studio.name,
                                                contentScale = ContentScale.Fit,
                                                onSuccess = { state ->
                                                    if (state.result.dataSource == DataSource.MEMORY_CACHE) {
                                                        wasLogoCacheHit = true
                                                    }
                                                    isLogoLoaded = true
                                                    isLogoError = false
                                                },
                                                onError = {
                                                    isLogoLoaded = true
                                                    isLogoError = true
                                                },
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(6.dp)
                                                    .graphicsLayer {
                                                        alpha = logoReveal.alpha
                                                        scaleX = logoReveal.scale
                                                        scaleY = logoReveal.scale
                                                        transformOrigin = TransformOrigin.Center
                                                    }
                                                    .privacyImageBlur(isBetaTest)
                                            )
                                            if (isBetaTest) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(PrivacyScrim)
                                                )
                                            }
                                        }
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
                                                .clip(CircleShape)
                                                .background(settingsColors.buttonContainer)
                                                .border(1.25.dp, circleBorderColor, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = appIcon(AppIconRole.STUDIO),
                                                contentDescription = null,
                                                tint = settingsColors.textSecondary,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                    }

                                    // Studio Name
                                    Text(
                                        text = studio.name,
                                        color = settingsColors.textPrimary,
                                        fontSize = 16.sp,
                                        lineHeight = 21.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )

                                    // Heart Action Button (theme-adaptive tint)
                                    IconButton(
                                        onClick = {
                                            viewModel.toggleSaveStudio(
                                                studioId = studio.stashDbId ?: studio.id,
                                                studioName = studio.name,
                                                studioLogo = studio.logoUrl ?: studio.imageUrl
                                            )
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("studio_card_heart_${studio.id}")
                                    ) {
                                        Icon(
                                            imageVector = appIcon(AppIconRole.HEART, isActive = true),
                                            contentDescription = "Saved in Management",
                                            tint = settingsColors.textPrimary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                if (index < totalCount - 1) {
                                    SettingsDivider(colors = settingsColors)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StudiosSortBottomSheet(
    viewModel: MainViewModel,
    sortOption: ManagementSortOption,
    onDismiss: () -> Unit
) {
    val accent = LocalAccentColor.current
    val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val settingsColors = rememberSettingsColors()
    val studioSortOptions = listOf(
        Triple(ManagementSortOption.NAME_AZ, "A - Z", "Alphabetical ascending"),
        Triple(ManagementSortOption.NAME_ZA, "Z - A", "Alphabetical descending"),
        Triple(ManagementSortOption.NEWEST, "Newest", "Most recently added first"),
        Triple(ManagementSortOption.OLDEST, "Oldest", "Earliest added first")
    )
    SettingsModalBottomSheet(
        title = "Sort Studios",
        subtitle = "Organize your saved studios list",
        onDismissRequest = onDismiss,
        sheetState = sortSheetState,
        colors = settingsColors,
        trailingAction = if (sortOption != ManagementSortOption.NAME_AZ) {
            {
                val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(settingsColors.buttonContainer)
                        .clickable {
                            viewModel.setStudioManagementSort(ManagementSortOption.NAME_AZ)
                            animatedDismiss()
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("studios_management_reset_sort_button"),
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
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            GroupedCard(colors = settingsColors) {
                studioSortOptions.forEachIndexed { index, (option, label, subtitle) ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    val isSelected = sortOption == option
                    SettingsBottomSheetOptionRow(
                        title = label,
                        subtitle = subtitle,
                        selected = isSelected,
                        colors = settingsColors,
                        modifier = Modifier.testTag("studios_management_sort_${option.name.lowercase()}"),
                        onClick = {
                            viewModel.setStudioManagementSort(option)
                            animatedDismiss()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddStudioDialog(
    viewModel: MainViewModel,
    studios: List<StudioEntity>,
    onDismiss: () -> Unit
) {
    val settingsColors = rememberSettingsColors()
    val isLight = isAppLightTheme()
    val circleBorderColor = if (isLight) Color.Black.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.90f)

    var name by remember { mutableStateOf("") }
    var logoUrl by remember { mutableStateOf("") }

    val isDuplicate = remember(name, studios) {
        val trimmed = name.trim()
        trimmed.isNotEmpty() && studios.any { it.name.equals(trimmed, ignoreCase = true) }
    }

    SettingsModalBottomSheet(
        title = "Add Studio",
        subtitle = "Save a new studio profile to your directory",
        onDismissRequest = onDismiss,
        colors = settingsColors
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            GroupedCard(
                colors = settingsColors,
                contentPadding = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingsCapsuleTextField(
                        value = name,
                        onValueChange = { name = it },
                        placeholder = "Studio Name",
                        colors = settingsColors,
                        isError = isDuplicate,
                        trailingIcon = { PasteTrailingIcon(onPaste = { name = it }) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("studio_name_input")
                    )

                    SettingsExpandableVisibility(
                        visible = isDuplicate,
                        label = "add_studio_duplicate_error"
                    ) {
                        Text(
                            text = "A studio with this name already exists",
                            color = settingsColors.danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }

                    SettingsCapsuleTextField(
                        value = logoUrl,
                        onValueChange = { logoUrl = it },
                        placeholder = "Logo Image URL",
                        colors = settingsColors,
                        trailingIcon = { PasteTrailingIcon(onPaste = { logoUrl = it }) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("studio_logo_url_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val isBetaTest = LocalBetaTestPrivacy.current
                        val previewBgColor = rememberResolvedStudioCircleBackground(
                            logoUrl = logoUrl.trim().ifEmpty { null }
                        ).color
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(if (logoUrl.trim().isNotEmpty()) previewBgColor else settingsColors.buttonContainer)
                                .border(1.25.dp, circleBorderColor, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (logoUrl.trim().isNotEmpty()) {
                                AsyncImage(
                                    model = logoUrl.trim(),
                                    contentDescription = "Preview",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(6.dp)
                                        .privacyImageBlur(isBetaTest)
                                )
                                if (isBetaTest) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(PrivacyScrim)
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = appIcon(AppIconRole.STUDIO),
                                    contentDescription = null,
                                    tint = settingsColors.textSecondary,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                        Column {
                            Text(
                                text = "Preview",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                color = settingsColors.textPrimary
                            )
                            Text(
                                text = if (logoUrl.trim().isNotEmpty()) "Live studio logo preview" else "No logo URL",
                                fontSize = 12.sp,
                                color = settingsColors.textSecondary
                            )
                        }
                    }
                }
            }

            SettingsBottomSheetActionRow(
                secondaryLabel = "Cancel",
                onSecondaryClick = animatedDismiss,
                primaryLabel = "Save",
                onPrimaryClick = {
                    if (name.isNotBlank() && !isDuplicate) {
                        val newStudio = StudioEntity(
                            id = UUID.randomUUID().toString(),
                            name = name.trim(),
                            logoUrl = logoUrl.trim().ifEmpty { null }
                        )
                        viewModel.saveStudio(newStudio)
                        animatedDismiss()
                    }
                },
                primaryEnabled = name.isNotBlank() && !isDuplicate,
                useAccentPrimary = true,
                colors = settingsColors
            )
        }
    }
}
