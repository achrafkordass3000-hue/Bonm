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
import androidx.compose.ui.BiasAlignment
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
import com.example.data.local.entity.ActorEntity
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.AppSwitch
import com.example.ui.components.GroupedCard
import com.example.ui.components.LocalBottomSheetDismiss
import com.example.ui.components.PasteTrailingIcon
import com.example.ui.components.SettingsBottomSheetActionRow
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsCapsuleTextField
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsExpandableVisibility
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsRow
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.ShimmerBrush
import com.example.ui.components.applyActorZoomAndPan
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberSceneCoverRevealState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import java.util.UUID

private val PrivacyScrim = Color.Black.copy(alpha = 0.75f)

enum class ManagementSortOption {
    NAME_AZ,
    NAME_ZA,
    NEWEST,
    OLDEST
}

@Composable
internal fun ActorsManagementPageContent(
    viewModel: MainViewModel,
    actors: List<ActorEntity>,
    javFilteredActors: List<ActorEntity>,
    filteredActors: List<ActorEntity>,
    sortOption: ManagementSortOption,
    javOnly: Boolean,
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
        if (actors.isEmpty()) {
            DirectoryEmptyStateCard(
                icon = appIcon(AppIconRole.ACTOR),
                title = "No actors in library",
                subtitle = "Save performers from scenes or add an actor manually to build your directory.",
                actionLabel = "Add Actor",
                onActionClick = onOpenAddDialog,
                usePrimaryCta = true,
                actionTestTag = "actors_empty_add_button",
                colors = settingsColors,
                modifier = Modifier.padding(top = topPadding, bottom = 96.dp)
            )
        } else if (filteredActors.isEmpty()) {
            DirectoryEmptyStateCard(
                icon = appIcon(
                    if (searchQuery.isNotBlank()) AppIconRole.SEARCH else AppIconRole.SUBTITLE_CAT
                ),
                title = if (searchQuery.isNotBlank()) {
                    "No actors found"
                } else {
                    "No JAV actors saved yet"
                },
                subtitle = if (searchQuery.isNotBlank()) {
                    "No saved actors match \"$searchQuery\"."
                } else {
                    "Turn off the JAV filter or save JAV performers to see them listed here."
                },
                actionLabel = if (searchQuery.isNotBlank()) "Clear Search" else if (javOnly) "Show All Actors" else null,
                onActionClick = if (searchQuery.isNotBlank()) {
                    onClearSearch
                } else if (javOnly) {
                    { viewModel.setActorManagementJavOnly(false) }
                } else {
                    null
                },
                usePrimaryCta = false,
                actionTestTag = if (searchQuery.isNotBlank()) {
                    "actors_management_clear_search_button"
                } else {
                    "actors_management_show_all_button"
                },
                colors = settingsColors,
                modifier = Modifier.padding(top = topPadding, bottom = 96.dp)
            )
        } else {
            val activeSortKey = sortOption to javOnly
            AnimatedContent(
                targetState = activeSortKey,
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
                label = "actor_management_sort_transition"
            ) { (renderedSort, renderedJavOnly) ->
                val renderedActors = if (renderedSort == sortOption && renderedJavOnly == javOnly) {
                    filteredActors
                } else {
                    remember(actors, renderedSort, renderedJavOnly, searchQuery) {
                        val sorted = when (renderedSort) {
                            ManagementSortOption.NAME_AZ -> actors.sortedBy { resolveDirectoryActorDisplayName(it).lowercase() }
                            ManagementSortOption.NAME_ZA -> actors.sortedByDescending { resolveDirectoryActorDisplayName(it).lowercase() }
                            ManagementSortOption.NEWEST -> actors.sortedByDescending { it.createdAt }
                            ManagementSortOption.OLDEST -> actors.sortedBy { it.createdAt }
                        }
                        val javFiltered = if (renderedJavOnly) sorted.filter { it.isJavStash } else sorted
                        if (searchQuery.isBlank()) javFiltered
                        else {
                            val q = searchQuery.trim().lowercase()
                            javFiltered.filter {
                                resolveDirectoryActorDisplayName(it).lowercase().contains(q)
                            }
                        }
                    }
                }
                val renderedListState = if (renderedSort == sortOption && renderedJavOnly == javOnly) {
                    listState
                } else {
                    rememberLazyListState()
                }
                val sectionTitle = remember(renderedActors.size, searchQuery, renderedJavOnly) {
                    when {
                        searchQuery.isNotBlank() -> "Matching Actors · ${renderedActors.size}"
                        renderedJavOnly -> "JAV Actors · ${renderedActors.size}"
                        else -> "Saved Actors · ${renderedActors.size}"
                    }
                }
                val totalCount = renderedActors.size

                LazyColumn(
                    state = renderedListState,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    contentPadding = PaddingValues(
                        top = topPadding + 4.dp,
                        bottom = 116.dp
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("actors_management_list")
                ) {
                    item(
                        key = "actors_section_header",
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
                        items = renderedActors,
                        key = { _, actor -> actor.id },
                        contentType = { _, _ -> "actor_management_row" }
                    ) { index, actor ->
                        val isBetaTest = LocalBetaTestPrivacy.current
                        val isSexMexActor = remember(actor.stashDbId, actor.name) {
                            com.example.network.SexMexScraper.isSexMexActorId(actor.stashDbId) ||
                                actor.name.trim().endsWith(
                                    com.example.network.SexMexScraper.SEXMEX_CATALOG_NAME_SUFFIX,
                                    ignoreCase = true
                                )
                        }
                        val displayName = remember(actor.name, isSexMexActor) {
                            resolveDirectoryActorDisplayName(actor)
                        }
                        val rowSubtitle = remember(actor.isJavStash, isSexMexActor) {
                            when {
                                isSexMexActor -> "SexMex"
                                actor.isJavStash -> "JAV Performer"
                                else -> null
                            }
                        }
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
                                            viewModel.openSavedActorProfile(actor)
                                        }
                                        .padding(
                                            start = SettingsTokens.RowHorizontalPadding,
                                            end = 10.dp,
                                            top = 10.dp,
                                            bottom = 10.dp
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
                                                .clip(CircleShape)
                                                .background(settingsColors.buttonContainer),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val framing = remember(
                                                actor.id,
                                                actor.imageUrl,
                                                actor.name,
                                                actor.imagePositionX,
                                                actor.imagePositionY,
                                                actor.imageZoom
                                            ) {
                                                com.example.data.util.ActorPhotoFraming.resolveFraming(actor)
                                            }
                                            if (framing.imageUrl.isNotEmpty()) {
                                                val context = LocalContext.current
                                                val actorMediaVersion by com.example.util.ProfileImageOptimizer.actorMediaVersion.collectAsState()
                                                val actorDisplay = remember(
                                                    framing.imageUrl,
                                                    framing.posX,
                                                    framing.posY,
                                                    framing.zoom,
                                                    actorMediaVersion,
                                                    context
                                                ) {
                                                    com.example.util.ProfileImageOptimizer.resolveActorDisplay(
                                                        context = context,
                                                        rawUrl = framing.imageUrl,
                                                        posX = framing.posX,
                                                        posY = framing.posY,
                                                        zoom = framing.zoom,
                                                        sizePx = 200,
                                                        memoryKeySuffix = "200"
                                                    )
                                                }
                                                var isAvatarLoaded by remember(framing.imageUrl) { mutableStateOf(false) }
                                                var isAvatarError by remember(framing.imageUrl) { mutableStateOf(false) }
                                                var wasAvatarCacheHit by remember(framing.imageUrl) { mutableStateOf(false) }
                                                val avatarReveal = rememberSceneCoverRevealState(
                                                    isImageLoaded = isAvatarLoaded,
                                                    isImageError = isAvatarError,
                                                    wasMemoryCacheHit = wasAvatarCacheHit,
                                                    label = "actor_row_avatar_reveal"
                                                )

                                                if (avatarReveal.alpha < 0.99f && !isAvatarError) {
                                                    val shimmerBrush = ShimmerBrush(targetValue = 700f)
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .graphicsLayer { alpha = (1f - avatarReveal.alpha).coerceIn(0f, 1f) }
                                                            .background(settingsColors.buttonContainer)
                                                            .background(shimmerBrush)
                                                    )
                                                }

                                                AsyncImage(
                                                    model = actorDisplay.request,
                                                    contentDescription = displayName,
                                                    contentScale = ContentScale.Crop,
                                                    alignment = BiasAlignment(actorDisplay.biasX, actorDisplay.biasY),
                                                    onSuccess = { state ->
                                                        if (state.result.dataSource == DataSource.MEMORY_CACHE) {
                                                            wasAvatarCacheHit = true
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
                                                        .graphicsLayer {
                                                            alpha = avatarReveal.alpha
                                                            scaleX = avatarReveal.scale
                                                            scaleY = avatarReveal.scale
                                                            transformOrigin = TransformOrigin.Center
                                                        }
                                                        .privacyImageBlur(isBetaTest)
                                                        .applyActorZoomAndPan(
                                                            actorDisplay.zoom,
                                                            actorDisplay.biasX,
                                                            actorDisplay.biasY
                                                        )
                                                )
                                                if (isBetaTest) {
                                                    Box(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .background(PrivacyScrim)
                                                    )
                                                }
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(settingsColors.buttonContainer),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = appIcon(AppIconRole.ACTOR),
                                                        contentDescription = null,
                                                        tint = settingsColors.textSecondary,
                                                        modifier = Modifier.size(24.dp)
                                                    )
                                                }
                                            }

                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .border(1.25.dp, circleBorderColor, CircleShape)
                                            )
                                        }

                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 4.dp),
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Text(
                                                text = displayName,
                                                color = settingsColors.textPrimary,
                                                fontSize = 16.sp,
                                                lineHeight = 21.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (rowSubtitle != null) {
                                                Spacer(modifier = Modifier.height(2.dp))
                                                Text(
                                                    text = rowSubtitle,
                                                    color = settingsColors.textSecondary,
                                                    fontSize = 12.5.sp,
                                                    lineHeight = 16.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }

                                    IconButton(
                                        onClick = {
                                            viewModel.toggleSaveActor(
                                                com.example.network.StashPerformer(
                                                    id = actor.stashDbId ?: actor.id,
                                                    name = actor.name,
                                                    imageUrl = actor.imageUrl,
                                                    isJavStash = actor.isJavStash
                                                )
                                            )
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("actor_card_heart_${actor.id}")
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
internal fun ActorsSortBottomSheet(
    viewModel: MainViewModel,
    sortOption: ManagementSortOption,
    javOnly: Boolean,
    onDismiss: () -> Unit
) {
    val accent = LocalAccentColor.current
    val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val settingsColors = rememberSettingsColors()
    val actorSortOptions = listOf(
        Triple(ManagementSortOption.NAME_AZ, "A - Z", "Alphabetical ascending"),
        Triple(ManagementSortOption.NAME_ZA, "Z - A", "Alphabetical descending"),
        Triple(ManagementSortOption.NEWEST, "Newest", "Most recently added first"),
        Triple(ManagementSortOption.OLDEST, "Oldest", "Earliest added first")
    )
    SettingsModalBottomSheet(
        title = "Sort & Filter Performers",
        subtitle = "Organize your saved actors list",
        onDismissRequest = onDismiss,
        sheetState = sortSheetState,
        colors = settingsColors,
        trailingAction = if (sortOption != ManagementSortOption.NAME_AZ || javOnly) {
            {
                val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismiss
                Box(
                    modifier = Modifier
                        .height(36.dp)
                        .clip(CircleShape)
                        .background(settingsColors.buttonContainer)
                        .clickable {
                            viewModel.setActorManagementSort(ManagementSortOption.NAME_AZ)
                            viewModel.setActorManagementJavOnly(false)
                            animatedDismiss()
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("actors_management_reset_sort_button"),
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
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GroupedCard(colors = settingsColors) {
                actorSortOptions.forEachIndexed { index, (option, label, subtitle) ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    val isSelected = sortOption == option
                    SettingsBottomSheetOptionRow(
                        title = label,
                        subtitle = subtitle,
                        selected = isSelected,
                        colors = settingsColors,
                        modifier = Modifier.testTag("actors_management_sort_${option.name.lowercase()}"),
                        onClick = {
                            viewModel.setActorManagementSort(option)
                            animatedDismiss()
                        }
                    )
                }
            }

            GroupedCard(colors = settingsColors) {
                SettingsBottomSheetOptionRow(
                    title = "JAV Performers Only",
                    subtitle = "Show only actors tagged as JAV",
                    iconRole = AppIconRole.SUBTITLE_CAT,
                    selected = javOnly,
                    colors = settingsColors,
                    modifier = Modifier.testTag("actors_management_sort_jav_actor"),
                    onClick = {
                        viewModel.setActorManagementJavOnly(!javOnly)
                        animatedDismiss()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddActorDialog(
    viewModel: MainViewModel,
    actors: List<ActorEntity>,
    onDismiss: () -> Unit
) {
    val settingsColors = rememberSettingsColors()
    val isLight = isAppLightTheme()
    val circleBorderColor = if (isLight) Color.Black.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.90f)

    var name by remember { mutableStateOf("") }
    var imageUrl by remember { mutableStateOf("") }
    var isJavActor by remember { mutableStateOf(false) }

    val isDuplicate = remember(name, actors) {
        val trimmed = name.trim()
        trimmed.isNotEmpty() && actors.any { it.name.equals(trimmed, ignoreCase = true) }
    }

    SettingsModalBottomSheet(
        title = "Add Actor",
        subtitle = "Save a new actor profile to your directory",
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
                        placeholder = "Actor Name",
                        colors = settingsColors,
                        isError = isDuplicate,
                        trailingIcon = { PasteTrailingIcon(onPaste = { name = it }) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("actor_name_input")
                    )

                    SettingsExpandableVisibility(
                        visible = isDuplicate,
                        label = "add_actor_duplicate_error"
                    ) {
                        Text(
                            text = "An actor with this name already exists",
                            color = settingsColors.danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                    }

                    SettingsCapsuleTextField(
                        value = imageUrl,
                        onValueChange = { imageUrl = it },
                        placeholder = "Profile Image URL",
                        colors = settingsColors,
                        trailingIcon = { PasteTrailingIcon(onPaste = { imageUrl = it }) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val isBetaTest = LocalBetaTestPrivacy.current
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(settingsColors.buttonContainer)
                                .border(1.25.dp, circleBorderColor, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (imageUrl.trim().isNotEmpty()) {
                                val previewContext = LocalContext.current
                                val previewRequest = remember(imageUrl, previewContext) {
                                    com.example.util.ProfileImageOptimizer.buildActorImageRequest(
                                        context = previewContext,
                                        rawUrl = imageUrl.trim(),
                                        sizePx = 256
                                    )
                                }
                                AsyncImage(
                                    model = previewRequest,
                                    contentDescription = "Preview",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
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
                                    imageVector = appIcon(AppIconRole.ACTOR),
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
                                text = if (imageUrl.trim().isNotEmpty()) "Live actor photo preview" else "No image URL",
                                fontSize = 12.sp,
                                color = settingsColors.textSecondary
                            )
                        }
                    }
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
                    modifier = Modifier.testTag("add_actor_jav_toggle")
                )
            }

            SettingsBottomSheetActionRow(
                secondaryLabel = "Cancel",
                onSecondaryClick = animatedDismiss,
                primaryLabel = "Save",
                onPrimaryClick = {
                    if (name.isNotBlank() && !isDuplicate) {
                        val newActor = ActorEntity(
                            id = UUID.randomUUID().toString(),
                            name = name.trim(),
                            imageUrl = imageUrl.trim(),
                            imagePositionX = 50f,
                            imagePositionY = 0f,
                            imageZoom = 1.0f,
                            isJavStash = isJavActor
                        )
                        viewModel.saveActor(newActor)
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

internal fun resolveDirectoryActorDisplayName(actor: ActorEntity): String {
    val isSexMex = com.example.network.SexMexScraper.isSexMexActorId(actor.stashDbId) ||
        actor.name.trim().endsWith(
            com.example.network.SexMexScraper.SEXMEX_CATALOG_NAME_SUFFIX,
            ignoreCase = true
        )
    return if (isSexMex) {
        com.example.network.SexMexScraper.stripSexMexCatalogSuffix(actor.name).ifBlank { actor.name }
    } else {
        actor.name
    }
}
