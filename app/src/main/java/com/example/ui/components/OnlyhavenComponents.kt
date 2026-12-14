package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenCreatorPostSortMode
import com.example.network.OnlyhavenGenderFilter
import com.example.network.OnlyhavenGlobalPost
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenPostMediaFilter
import com.example.network.OnlyhavenServiceFilter
import com.example.network.OnlyhavenSortMode
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.VaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val OnlyhavenAvatarSize = 52.dp
private val OnlyhavenShortDateFormatter: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
    SimpleDateFormat("MMM d", Locale.US)
}

/**
 * Settings-styled Creator Row used inside a 24.dp GroupedCard across OnlyhavenScreen
 * and SavedCreatorsScreen.
 */
@Composable
fun OnlyhavenModelRow(
    creator: OnlyhavenCreator,
    palette: VaultPalette,
    accent: Color,
    circleBorderColor: Color,
    isSaved: Boolean,
    onToggleSave: () -> Unit,
    onClick: () -> Unit,
    itemShape: Shape = RectangleShape,
    colors: SettingsColors = rememberSettingsColors(),
    showDivider: Boolean = true,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val displayTitle = remember(creator.displayName, creator.name) {
        creator.displayName.ifBlank { creator.name }
    }
    val secondaryHandle = remember(creator.displayName, creator.name) {
        if (creator.displayName.isNotBlank() && !creator.displayName.equals(creator.name, ignoreCase = true)) {
            "@${creator.name}"
        } else {
            null
        }
    }
    val serviceLabel = remember(creator.service) {
        formatOnlyhavenServiceLabel(creator.service)
    }
    val statsSummary = remember(
        serviceLabel,
        creator.postCount,
        creator.imageCount,
        creator.videoCount,
        creator.favoritedCount
    ) {
        buildList {
            add(serviceLabel)
            if (creator.favoritedCount > 0) {
                val formattedFavs = java.text.NumberFormat.getIntegerInstance(java.util.Locale.US)
                    .format(creator.favoritedCount)
                add("$formattedFavs favorites")
            }
            if (creator.postCount > 0) add("${creator.postCount} posts")
            if (creator.imageCount > 0) add("${creator.imageCount} photos")
            if (creator.videoCount > 0) add("${creator.videoCount} videos")
        }.joinToString(" · ")
    }
    val initials = remember(creator.name) {
        creator.name.take(2).uppercase()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(itemShape)
            .background(colors.cardContainer)
            .clickable(onClick = onClick)
            .testTag("onlyhaven_model_row_${creator.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsTokens.RowMinHeightTwoLine)
                .padding(
                    horizontal = SettingsTokens.RowHorizontalPadding,
                    vertical = 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 1. Flat Circular Avatar
            Box(
                modifier = Modifier
                    .size(OnlyhavenAvatarSize)
                    .clip(CircleShape)
                    .background(colors.buttonContainer)
                    .border(1.dp, colors.divider, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (creator.avatarUrl.isNotEmpty()) {
                    val avatarRequest = remember(creator.avatarUrl, context) {
                        ImageRequest.Builder(context)
                            .data(creator.avatarUrl)
                            .size(168, 168)
                            .precision(Precision.INEXACT)
                            .allowHardware(true)
                            .crossfade(false)
                            .build()
                    }
                    var isAvatarLoaded by remember(creator.avatarUrl) { mutableStateOf(false) }
                    var isAvatarError by remember(creator.avatarUrl) { mutableStateOf(false) }
                    var wasMemoryCacheHit by remember(creator.avatarUrl) { mutableStateOf(false) }

                    val avatarAlphaState = rememberSceneCoverRevealAlphaState(
                        isImageLoaded = isAvatarLoaded,
                        isImageError = isAvatarError,
                        wasMemoryCacheHit = wasMemoryCacheHit,
                        label = "onlyhaven_row_avatar_alpha"
                    )
                    val showShimmer by remember(creator.avatarUrl) {
                        derivedStateOf { avatarAlphaState.value < 0.99f }
                    }

                    if (showShimmer && !isAvatarError) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = 1f - avatarAlphaState.value }
                                .sharedShimmerBackground()
                        )
                    }

                    if (isAvatarError) {
                        Text(
                            text = initials,
                            color = colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                    }

                    AsyncImage(
                        model = avatarRequest,
                        contentDescription = creator.name,
                        contentScale = ContentScale.Crop,
                        onSuccess = { state ->
                            if (state.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                                wasMemoryCacheHit = true
                            }
                            isAvatarLoaded = true
                            isAvatarError = false
                        },
                        onError = {
                            isAvatarLoaded = true
                            isAvatarError = true
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = avatarAlphaState.value }
                    )
                } else {
                    Text(
                        text = initials,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }

            Spacer(modifier = Modifier.width(SettingsTokens.IconTextGap))

            // 2. Creator Info Stack (Settings typography hierarchy)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = 16.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (secondaryHandle != null) {
                        Text(
                            text = secondaryHandle,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Normal
                            ),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(3.dp))

                Text(
                    text = statsSummary,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    ),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // 3. Flat Circular Save/Favorite Button (36dp circle inside 48dp hit target)
            OnlyhavenModelRowHeartButton(
                creatorId = creator.id,
                creatorName = creator.name,
                isSaved = isSaved,
                accent = accent,
                colors = colors,
                onToggleSave = onToggleSave
            )
        }

        if (showDivider) {
            SettingsDivider(colors = colors)
        }
    }
}

@Composable
private fun OnlyhavenModelRowHeartButton(
    creatorId: String,
    creatorName: String,
    isSaved: Boolean,
    accent: Color,
    colors: SettingsColors,
    onToggleSave: () -> Unit
) {
    var isPopAnimating by remember { mutableStateOf(false) }
    val heartScale by animateFloatAsState(
        targetValue = if (isPopAnimating) 1.16f else 1f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "row_heart_pulse",
        finishedListener = { isPopAnimating = false }
    )
    val heartTint by animateColorAsState(
        targetValue = if (isSaved) accent else colors.textSecondary,
        animationSpec = AppMotion.DefaultColorSpec,
        label = "row_heart_tint"
    )

    Box(
        modifier = Modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = heartScale
                scaleY = heartScale
            }
            .testTag("save_creator_button_$creatorId"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(SettingsTokens.TopBarButtonSize)
                .clip(CircleShape)
                .background(colors.buttonContainer)
                .clickable(
                    role = Role.Button,
                    onClick = {
                        isPopAnimating = true
                        onToggleSave()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = appIcon(AppIconRole.HEART, isActive = isSaved),
                contentDescription = if (isSaved) "Unsave $creatorName" else "Save $creatorName",
                tint = heartTint,
                modifier = Modifier.size(SettingsTokens.TopBarButtonIconSize)
            )
        }
    }
}

/**
 * Shimmering skeleton placeholder row matching [OnlyhavenModelRow] inside a 24.dp GroupedCard.
 */
@Composable
fun OnlyhavenModelRowSkeleton(
    palette: VaultPalette,
    index: Int = 0,
    itemShape: Shape = RectangleShape,
    colors: SettingsColors = rememberSettingsColors(),
    showDivider: Boolean = true,
    modifier: Modifier = Modifier
) {
    val nameWidth = when (index % 3) {
        0 -> 148.dp
        1 -> 124.dp
        else -> 166.dp
    }
    val statsWidth = when (index % 3) {
        0 -> 132.dp
        1 -> 114.dp
        else -> 144.dp
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(itemShape)
            .background(colors.cardContainer)
            .testTag("onlyhaven_model_skeleton_$index")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsTokens.RowMinHeightTwoLine)
                .padding(
                    horizontal = SettingsTokens.RowHorizontalPadding,
                    vertical = 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(OnlyhavenAvatarSize)
                    .clip(CircleShape)
                    .sharedShimmerBackground(staggerIndex = index)
            )

            Spacer(modifier = Modifier.width(SettingsTokens.IconTextGap))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(nameWidth)
                        .height(15.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .sharedShimmerBackground(staggerIndex = index)
                )
                Spacer(modifier = Modifier.height(7.dp))
                Box(
                    modifier = Modifier
                        .width(statsWidth)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .sharedShimmerBackground(staggerIndex = index)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box(
                modifier = Modifier.size(48.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(SettingsTokens.TopBarButtonSize)
                        .clip(CircleShape)
                        .sharedShimmerBackground(staggerIndex = index)
                )
            }
        }

        if (showDivider) {
            SettingsDivider(colors = colors)
        }
    }
}

/**
 * Unified Media Grid Thumbnail Cell used across CreatorDetailsScreen and SavedCreatorsScreen.
 * Handles images, video badges, multi-attachment carousels, shimmering, and error states.
 */
@Composable
fun LazyGridItemScope.OnlyhavenMediaGridItem(
    mediaItem: OnlyhavenMediaItem,
    targetAttachment: OnlyhavenMediaItem = mediaItem,
    palette: VaultPalette,
    onClick: () -> Unit,
    showMultiBadge: Boolean = mediaItem.isMultiMedia,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbUrl = targetAttachment.thumbnailUrl.ifEmpty { targetAttachment.originalUrl }
    val thumbRequest = remember(thumbUrl, context) {
        ImageRequest.Builder(context)
            .data(thumbUrl)
            .size(380, 475)
            .precision(Precision.INEXACT)
            .allowHardware(true)
            .crossfade(false)
            .build()
    }

    var isLoaded by remember(thumbUrl) { mutableStateOf(false) }
    var isError by remember(thumbUrl) { mutableStateOf(false) }
    var wasMemoryCacheHit by remember(thumbUrl) { mutableStateOf(false) }

    val imageAlphaState = rememberSceneCoverRevealAlphaState(
        isImageLoaded = isLoaded,
        isImageError = isError,
        wasMemoryCacheHit = wasMemoryCacheHit,
        label = "media_cell_img_alpha"
    )
    val showShimmer by remember(thumbUrl) {
        derivedStateOf { imageAlphaState.value < 0.99f }
    }

    Box(
        modifier = modifier
            .animateItem(
                fadeInSpec = AppMotion.DefaultFloatSpec,
                placementSpec = AppMotion.DefaultIntOffsetSpec,
                fadeOutSpec = AppMotion.DefaultFloatSpec
            )
            .fillMaxWidth()
            .aspectRatio(4f / 5f)
            .background(palette.cardBg)
            .clip(RoundedCornerShape(3.dp))
            .clickable(onClick = onClick)
    ) {
        if (showShimmer && !isError) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 1f - imageAlphaState.value }
                    .sharedShimmerBackground()
            )
        }

        if (isError) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.cardBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.ERROR),
                    contentDescription = "Failed to load thumbnail",
                    tint = palette.textSecondary.copy(alpha = 0.45f),
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        AsyncImage(
            model = thumbRequest,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                if (state.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                    wasMemoryCacheHit = true
                }
                isLoaded = true
                isError = false
            },
            onError = {
                isLoaded = true
                isError = true
            },
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = imageAlphaState.value
                }
        )

        if (showMultiBadge) {
            OnlyhavenMediaBadgeIcon(
                imageVector = appIcon(AppIconRole.CAROUSEL, isActive = true),
                contentDescription = "Multiple Items",
                modifier = Modifier.align(Alignment.TopEnd)
            )
        } else if (targetAttachment.kind == "video") {
            OnlyhavenMediaBadgeIcon(
                imageVector = appIcon(AppIconRole.VIDEOCAM, isActive = true),
                contentDescription = "Video",
                modifier = Modifier.align(Alignment.TopEnd)
            )
        }
    }
}

internal fun formatOnlyhavenServiceLabel(service: String): String {
    return when (service.trim().lowercase()) {
        "onlyfans" -> "OnlyFans"
        "fansly" -> "Fansly"
        "patreon" -> "Patreon"
        "fanbox" -> "Pixiv Fanbox"
        "subscribestar" -> "SubscribeStar"
        else -> service.replaceFirstChar { it.uppercase() }.ifBlank { "Creator" }
    }
}

@Composable
private fun OnlyhavenMediaBadgeIcon(
    imageVector: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    padding: androidx.compose.ui.unit.Dp = 6.dp
) {
    Box(
        modifier = modifier
            .padding(padding)
            .size(24.dp)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.45f),
                            Color.Black.copy(alpha = 0.16f),
                            Color.Transparent
                        ),
                        center = Offset(size.width / 2f, size.height / 2f + 1.5f),
                        radius = size.minDimension * 0.65f
                    )
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = null,
            tint = Color.Black.copy(alpha = 0.55f),
            modifier = Modifier
                .offset(x = 0.5.dp, y = 1.25.dp)
                .size(20.dp)
        )
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(20.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlyhavenCreatorsFilterBottomSheet(
    currentSort: OnlyhavenSortMode,
    currentService: OnlyhavenServiceFilter,
    currentGender: OnlyhavenGenderFilter,
    onSelectSort: (OnlyhavenSortMode) -> Unit,
    onSelectService: (OnlyhavenServiceFilter) -> Unit,
    onSelectGender: (OnlyhavenGenderFilter) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isNonDefault = currentSort != OnlyhavenSortMode.POPULARITY ||
        currentService != OnlyhavenServiceFilter.ALL ||
        currentGender != OnlyhavenGenderFilter.WOMAN

    SettingsModalBottomSheet(
        title = "Sort & Filter Creators",
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        colors = settingsColors,
        trailingAction = if (isNonDefault) {
            {
                val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(settingsColors.buttonContainer)
                        .clickable {
                            onReset()
                            animatedDismiss()
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("onlyhaven_creators_sort_reset_button"),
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
        } else null,
        modifier = Modifier.testTag("onlyhaven_creators_sort_sheet")
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsSectionHeader(text = "Sort By")
            GroupedCard(colors = settingsColors) {
                OnlyhavenSortMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = mode.displayName,
                        selected = currentSort == mode,
                        colors = settingsColors,
                        modifier = Modifier.testTag("onlyhaven_creator_sort_${mode.name.lowercase()}"),
                        onClick = {
                            onSelectSort(mode)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Service")
            GroupedCard(colors = settingsColors) {
                OnlyhavenServiceFilter.entries.forEachIndexed { index, filter ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = filter.displayName,
                        selected = currentService == filter,
                        colors = settingsColors,
                        modifier = Modifier.testTag("onlyhaven_creator_service_${filter.name.lowercase()}"),
                        onClick = {
                            onSelectService(filter)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Gender")
            GroupedCard(colors = settingsColors) {
                OnlyhavenGenderFilter.entries.forEachIndexed { index, filter ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = filter.displayName,
                        selected = currentGender == filter,
                        colors = settingsColors,
                        modifier = Modifier.testTag("onlyhaven_creator_gender_${filter.name.lowercase()}"),
                        onClick = {
                            onSelectGender(filter)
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
fun OnlyhavenPostsFilterBottomSheet(
    currentSort: OnlyhavenCreatorPostSortMode,
    currentService: OnlyhavenServiceFilter,
    currentMediaFilter: OnlyhavenPostMediaFilter,
    currentGender: OnlyhavenGenderFilter,
    currentGridColumns: Int,
    onSelectSort: (OnlyhavenCreatorPostSortMode) -> Unit,
    onSelectService: (OnlyhavenServiceFilter) -> Unit,
    onSelectMediaFilter: (OnlyhavenPostMediaFilter) -> Unit,
    onSelectGender: (OnlyhavenGenderFilter) -> Unit,
    onSelectGridColumns: (Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isNonDefault = currentSort != OnlyhavenCreatorPostSortMode.MOST_RECENT ||
        currentService != OnlyhavenServiceFilter.ALL ||
        currentMediaFilter != OnlyhavenPostMediaFilter.ALL ||
        currentGender != OnlyhavenGenderFilter.WOMAN ||
        currentGridColumns != 3

    SettingsModalBottomSheet(
        title = "Sort & Filter Posts",
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        colors = settingsColors,
        trailingAction = if (isNonDefault) {
            {
                val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(settingsColors.buttonContainer)
                        .clickable {
                            onReset()
                            animatedDismiss()
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("onlyhaven_posts_sort_reset_button"),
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
        } else null,
        modifier = Modifier.testTag("onlyhaven_posts_sort_sheet")
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            SettingsSectionHeader(text = "Grid Columns")
            GroupedCard(colors = settingsColors) {
                listOf(
                    2 to "2 Columns",
                    3 to "3 Columns",
                    4 to "4 Columns"
                ).forEachIndexed { index, (colCount, label) ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = label,
                        selected = currentGridColumns == colCount,
                        colors = settingsColors,
                        modifier = Modifier.testTag("onlyhaven_post_sheet_col_$colCount"),
                        onClick = {
                            onSelectGridColumns(colCount)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Sort By")
            GroupedCard(colors = settingsColors) {
                OnlyhavenCreatorPostSortMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = mode.displayName,
                        selected = currentSort == mode,
                        colors = settingsColors,
                        modifier = Modifier.testTag("onlyhaven_post_sort_${mode.name.lowercase()}"),
                        onClick = {
                            onSelectSort(mode)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Service")
            GroupedCard(colors = settingsColors) {
                OnlyhavenServiceFilter.entries.forEachIndexed { index, filter ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = filter.displayName,
                        selected = currentService == filter,
                        colors = settingsColors,
                        modifier = Modifier.testTag("onlyhaven_post_service_${filter.name.lowercase()}"),
                        onClick = {
                            onSelectService(filter)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Media Type")
            GroupedCard(colors = settingsColors) {
                OnlyhavenPostMediaFilter.entries.forEachIndexed { index, filter ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = filter.displayName,
                        selected = currentMediaFilter == filter,
                        colors = settingsColors,
                        modifier = Modifier.testTag("onlyhaven_post_media_${filter.name.lowercase()}"),
                        onClick = {
                            onSelectMediaFilter(filter)
                            animatedDismiss()
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            SettingsSectionHeader(text = "Gender")
            GroupedCard(colors = settingsColors) {
                OnlyhavenGenderFilter.entries.forEachIndexed { index, filter ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    SettingsBottomSheetOptionRow(
                        title = filter.displayName,
                        selected = currentGender == filter,
                        colors = settingsColors,
                        modifier = Modifier.testTag("onlyhaven_post_gender_${filter.name.lowercase()}"),
                        onClick = {
                            onSelectGender(filter)
                            animatedDismiss()
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun OnlyhavenPostGridCard(
    entry: OnlyhavenGlobalPost,
    gridColumns: Int,
    cornerRadius: Dp,
    accent: Color,
    onOpenCreator: () -> Unit,
    onClick: () -> Unit,
    colors: SettingsColors = rememberSettingsColors(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cardShape = RoundedCornerShape(cornerRadius)
    val thumbUrl = entry.mediaItem.thumbnailUrl.ifBlank { entry.mediaItem.originalUrl }
    val isVideo = entry.mediaItem.kind.equals("video", ignoreCase = true)
    val displayTitle = remember(entry.mediaItem.postCaption, entry.creatorDisplayName, entry.creatorName) {
        entry.mediaItem.postCaption
            ?.replace("\n", " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: entry.creatorDisplayName.ifBlank { entry.creatorName.ifBlank { "Post" } }
    }
    val serviceLabel = remember(entry.creatorService) {
        when (entry.creatorService.lowercase()) {
            "onlyfans" -> "OnlyFans"
            "fansly" -> "Fansly"
            "candfans" -> "CandFans"
            else -> entry.creatorService.replaceFirstChar { it.uppercase() }
        }
    }
    val dateLabel = remember(entry.mediaItem.publishedAt) {
        formatOnlyhavenShortDate(entry.mediaItem.publishedAt)
    }
    val decodePx = remember(gridColumns) {
        when (gridColumns) {
            2 -> 540
            3 -> 380
            else -> 280
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.cardContainer)
            .clickable(onClick = onClick)
            .testTag("onlyhaven_post_card_${entry.postId}")
    ) {
        // 1. Portrait Media Frame (4:5 aspect ratio matching Pawchive Posts grid)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 5f)
                .background(colors.buttonContainer),
            contentAlignment = Alignment.Center
        ) {
            if (thumbUrl.isNotEmpty()) {
                val thumbRequest = remember(thumbUrl, decodePx, context) {
                    ImageRequest.Builder(context)
                        .data(thumbUrl)
                        .size(decodePx, (decodePx * 5) / 4)
                        .precision(Precision.INEXACT)
                        .allowHardware(true)
                        .crossfade(false)
                        .build()
                }
                var isLoaded by remember(thumbUrl) { mutableStateOf(false) }
                var isError by remember(thumbUrl) { mutableStateOf(false) }
                var wasMemoryCacheHit by remember(thumbUrl) { mutableStateOf(false) }

                val thumbAlphaState = rememberSceneCoverRevealAlphaState(
                    isImageLoaded = isLoaded,
                    isImageError = isError,
                    wasMemoryCacheHit = wasMemoryCacheHit,
                    label = "onlyhaven_grid_thumb_alpha"
                )
                val showShimmer by remember(thumbUrl) {
                    derivedStateOf { thumbAlphaState.value < 0.99f }
                }

                if (showShimmer && !isError) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = 1f - thumbAlphaState.value }
                            .sharedShimmerBackground()
                    )
                }

                if (isError) {
                    Icon(
                        imageVector = appIcon(if (isVideo) AppIconRole.VIDEOCAM else AppIconRole.GALLERY),
                        contentDescription = null,
                        tint = colors.textSecondary.copy(alpha = 0.55f),
                        modifier = Modifier.size(if (gridColumns >= 4) 18.dp else 24.dp)
                    )
                }

                AsyncImage(
                    model = thumbRequest,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    onSuccess = { state ->
                        if (state.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                            wasMemoryCacheHit = true
                        }
                        isLoaded = true
                        isError = false
                    },
                    onError = {
                        isLoaded = true
                        isError = true
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = thumbAlphaState.value }
                )
            } else {
                Icon(
                    imageVector = appIcon(if (isVideo) AppIconRole.VIDEOCAM else AppIconRole.GALLERY),
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(if (gridColumns >= 4) 18.dp else 24.dp)
                )
            }

            // Top-right media badge (Video or Multi-attachment count)
            if (isVideo || entry.attachmentCount > 1) {
                val badgePadding = when (gridColumns) {
                    2 -> 7.dp
                    3 -> 5.dp
                    else -> 4.dp
                }
                if (gridColumns <= 3 && entry.attachmentCount > 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(badgePadding)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Icon(
                            imageVector = appIcon(
                                role = if (isVideo) AppIconRole.VIDEOCAM else AppIconRole.CAROUSEL,
                                isActive = true
                            ),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "${entry.attachmentCount}",
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                } else {
                    val badgeSize = if (gridColumns >= 4) 19.dp else 22.dp
                    val iconSize = if (gridColumns >= 4) 10.5.dp else 12.dp
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(badgePadding)
                            .size(badgeSize)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = appIcon(
                                role = if (isVideo) AppIconRole.VIDEOCAM else AppIconRole.CAROUSEL,
                                isActive = true
                            ),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(iconSize)
                        )
                    }
                }
            }
        }

        // 2. Adaptive Card Footer (scales cleanly for 2, 3, and 4 columns)
        val handleText = remember(entry.creatorName, entry.creatorDisplayName) {
            val clean = entry.creatorName.ifBlank { entry.creatorDisplayName }
            if (clean.isNotBlank()) "@$clean" else ""
        }
        when (gridColumns) {
            2 -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (handleText.isNotEmpty() && entry.creatorId.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(colors.buttonContainer)
                                    .clickable(
                                        role = Role.Button,
                                        onClick = onOpenCreator
                                    )
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("onlyhaven_post_creator_chip_${entry.postId}")
                            ) {
                                Text(
                                    text = handleText,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.widthIn(max = 98.dp)
                                )
                            }
                        }

                        val subMeta = remember(serviceLabel, dateLabel) {
                            if (dateLabel.isNotEmpty()) "$serviceLabel · $dateLabel" else serviceLabel
                        }
                        Text(
                            text = subMeta,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 10.5.sp,
                                lineHeight = 14.sp
                            ),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            3 -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 7.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.5.sp,
                            lineHeight = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (handleText.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = handleText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 10.5.sp,
                                lineHeight = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (entry.creatorId.isNotBlank()) {
                                Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable(
                                        role = Role.Button,
                                        onClick = onOpenCreator
                                    )
                                    .testTag("onlyhaven_post_creator_chip_${entry.postId}")
                            } else Modifier
                        )
                    }
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 10.5.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun OnlyhavenPostGridCardSkeleton(
    index: Int = 0,
    gridColumns: Int = 3,
    cornerRadius: Dp = 7.dp,
    colors: SettingsColors = rememberSettingsColors(),
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(cornerRadius)
    val titleFraction = when (index % 3) {
        0 -> 0.78f
        1 -> 0.64f
        else -> 0.86f
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.cardContainer)
            .testTag("onlyhaven_post_skeleton_$index")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 5f)
                .sharedShimmerBackground(staggerIndex = index)
        )

        when (gridColumns) {
            2 -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(titleFraction)
                            .height(13.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .sharedShimmerBackground(staggerIndex = index)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(11.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .sharedShimmerBackground(staggerIndex = index)
                    )
                }
            }

            3 -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 7.dp, vertical = 6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(titleFraction)
                            .height(11.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .sharedShimmerBackground(staggerIndex = index)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.52f)
                            .height(9.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .sharedShimmerBackground(staggerIndex = index)
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(titleFraction)
                            .height(10.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .sharedShimmerBackground(staggerIndex = index)
                    )
                }
            }
        }
    }
}

private fun formatOnlyhavenShortDate(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return runCatching {
        OnlyhavenShortDateFormatter.get()?.format(Date(timestampMs)).orEmpty()
    }.getOrDefault("")
}
