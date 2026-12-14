package com.example.ui.screens

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenCreatorPostSortMode
import com.example.network.OnlyhavenDisplayMode
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenScraper
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.OnlyhavenMediaGridItem
import com.example.ui.components.OnlyhavenPreviewOverlay
import com.example.ui.components.ScrollToTopButton
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.rememberSceneCoverRevealAlphaState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.scrollToTopAndReset
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

enum class CreatorMediaTab {
    ALL,
    IMAGES,
    VIDEOS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreatorDetailsScreen(
    viewModel: MainViewModel,
    creator: OnlyhavenCreator
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val coroutineScope = rememberCoroutineScope()

    val creatorBaseKey = remember(creator.service, creator.id) { "${creator.service}_${creator.id}" }

    val isPawchiveCreator = remember(creator) {
        com.example.network.PawchiveScraper.isPawchiveCreator(creator)
    }

    var activeTab by rememberSaveable(creatorBaseKey) { mutableStateOf(CreatorMediaTab.ALL) }
    var sortMode by rememberSaveable(creatorBaseKey) { mutableStateOf(OnlyhavenCreatorPostSortMode.MOST_RECENT) }
    var displayMode by rememberSaveable(creatorBaseKey) { mutableStateOf(OnlyhavenDisplayMode.COLLAGES) }
    var showSortSheet by remember { mutableStateOf(false) }

    val creatorCacheKey = remember(creatorBaseKey, sortMode, isPawchiveCreator) {
        if (isPawchiveCreator) creatorBaseKey else "${creatorBaseKey}_${sortMode.apiValue}"
    }
    val cachedDetails = remember(creatorCacheKey) { viewModel.getCachedOnlyhavenCreatorDetails(creatorCacheKey) }

    var mediaItems by remember(creatorCacheKey) { mutableStateOf(cachedDetails?.mediaItems ?: emptyList()) }
    var isLoading by remember(creatorCacheKey) { mutableStateOf(cachedDetails == null || cachedDetails.mediaItems.isEmpty()) }
    var isLoadingMore by remember(creatorCacheKey) { mutableStateOf(false) }
    var currentPage by rememberSaveable(creatorCacheKey) { mutableStateOf(cachedDetails?.currentPage ?: 1) }
    var canLoadMore by rememberSaveable(creatorCacheKey) { mutableStateOf(cachedDetails?.canLoadMore ?: true) }
    val onlyhavenSavedKeys by viewModel.savedCreatorKeys.collectAsStateWithLifecycle()
    val pawchiveSavedKeys by viewModel.savedPawchiveCreatorKeys.collectAsStateWithLifecycle()
    val isSaved = if (isPawchiveCreator) {
        pawchiveSavedKeys.contains("${creator.service}_${creator.id}")
    } else {
        onlyhavenSavedKeys.contains("${creator.service}_${creator.id}")
    }
    var errorMessage by remember(creatorCacheKey) { mutableStateOf<String?>(null) }

    var selectedPreviewItem by remember { mutableStateOf<OnlyhavenMediaItem?>(null) }
    var initialPreviewIndex by remember { mutableIntStateOf(0) }

    val sortedMediaItems = remember(mediaItems, sortMode, isPawchiveCreator) {
        if (!isPawchiveCreator) {
            mediaItems
        } else {
            when (sortMode) {
                OnlyhavenCreatorPostSortMode.MOST_RECENT,
                OnlyhavenCreatorPostSortMode.IMPORT_DATE,
                OnlyhavenCreatorPostSortMode.BEST_MATCH,
                OnlyhavenCreatorPostSortMode.MOST_POPULAR -> mediaItems
                OnlyhavenCreatorPostSortMode.OLDEST -> mediaItems.sortedBy { it.publishedAt }
                OnlyhavenCreatorPostSortMode.MOST_ATTACHMENTS -> mediaItems.sortedByDescending { it.totalAttachmentsCount }
                OnlyhavenCreatorPostSortMode.VIDEO_LENGTH -> mediaItems.sortedWith(
                    compareByDescending<OnlyhavenMediaItem> { item ->
                        item.postAttachments.ifEmpty { listOf(item) }.count { it.kind == "video" }
                    }.thenByDescending { it.durationMs ?: 0L }
                )
            }
        }
    }

    // Compute grid cells based on activeTab AND displayMode (Collages vs Separate)
    val displayedCells = remember(sortedMediaItems, activeTab, displayMode) {
        buildList {
            for (post in sortedMediaItems) {
                val attachments = post.postAttachments.ifEmpty { listOf(post) }
                if (displayMode == OnlyhavenDisplayMode.COLLAGES) {
                    when (activeTab) {
                        CreatorMediaTab.ALL -> {
                            add(
                                CreatorGridCell(
                                    parentPost = post,
                                    targetAttachment = attachments.first(),
                                    attachmentIndex = 0,
                                    showMultiBadge = post.isMultiMedia
                                )
                            )
                        }
                        CreatorMediaTab.IMAGES -> {
                            val idx = attachments.indexOfFirst { it.kind == "image" || it.kind == "gif" }
                            if (idx >= 0) {
                                add(
                                    CreatorGridCell(
                                        parentPost = post,
                                        targetAttachment = attachments[idx],
                                        attachmentIndex = idx,
                                        showMultiBadge = post.isMultiMedia
                                    )
                                )
                            }
                        }
                        CreatorMediaTab.VIDEOS -> {
                            val idx = attachments.indexOfFirst { it.kind == "video" }
                            if (idx >= 0) {
                                add(
                                    CreatorGridCell(
                                        parentPost = post,
                                        targetAttachment = attachments[idx],
                                        attachmentIndex = idx,
                                        showMultiBadge = post.isMultiMedia
                                    )
                                )
                            }
                        }
                    }
                } else {
                    // SEPARATE mode: flatten each attachment matching activeTab as an independent grid cell
                    attachments.forEachIndexed { idx, att ->
                        val matchesTab = when (activeTab) {
                            CreatorMediaTab.ALL -> true
                            CreatorMediaTab.IMAGES -> att.kind == "image" || att.kind == "gif"
                            CreatorMediaTab.VIDEOS -> att.kind == "video"
                        }
                        if (matchesTab) {
                            add(
                                CreatorGridCell(
                                    parentPost = post,
                                    targetAttachment = att,
                                    attachmentIndex = idx,
                                    showMultiBadge = false
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    val scrollKey = remember(creator.id, creator.service, sortMode, activeTab, displayMode) {
        "onlyhaven_creator_${creator.service}_${creator.id}_${sortMode.apiValue}_${activeTab.name}_${displayMode.name}"
    }
    val gridState = com.example.ui.components.rememberRestorableLazyGridState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = displayedCells.size,
        isLoading = isLoading
    )

    var isModelHeaderVisible by remember { mutableStateOf(true) }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val delta = available.y
                if (delta < -12f && isModelHeaderVisible) {
                    isModelHeaderVisible = false
                } else if (delta > 12f && !isModelHeaderVisible) {
                    isModelHeaderVisible = true
                }
                return Offset.Zero
            }
        }
    }

    val isAtTop by remember {
        derivedStateOf {
            gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset <= 4
        }
    }

    LaunchedEffect(isAtTop) {
        if (isAtTop) {
            isModelHeaderVisible = true
        }
    }

    LaunchedEffect(activeTab, displayMode, sortMode) {
        isModelHeaderVisible = true
    }

    var loadMediaJob by remember { mutableStateOf<Job?>(null) }

    fun loadMedia(page: Int, append: Boolean = false, targetSort: OnlyhavenCreatorPostSortMode = sortMode) {
        if (append && (isLoading || isLoadingMore || !canLoadMore || loadMediaJob?.isActive == true)) return
        val targetCacheKey = if (isPawchiveCreator) creatorBaseKey else "${creatorBaseKey}_${targetSort.apiValue}"
        if (!append) {
            loadMediaJob?.cancel()
            isLoadingMore = false
            isLoading = true
            errorMessage = null
        } else {
            isLoadingMore = true
        }

        var jobRef: Job? = null
        val launched = coroutineScope.launch {
            try {
                val fetched = OnlyhavenScraper.getCreatorMedia(
                    service = creator.service,
                    creatorId = creator.id,
                    creatorName = creator.name,
                    page = page,
                    sort = targetSort.apiValue,
                    profileUrl = creator.profileUrl
                )
                val updated = if (append) {
                    val existingIds = mediaItems.map { it.postId.ifEmpty { it.id } }.toSet()
                    val newUnique = fetched.filter { it.postId.ifEmpty { it.id } !in existingIds }
                    mediaItems + newUnique
                } else {
                    fetched.distinctBy { it.postId.ifEmpty { it.id } }
                }
                val hasMore = if (append) {
                    fetched.isNotEmpty() && updated.size > mediaItems.size
                } else {
                    fetched.isNotEmpty()
                }
                if (targetCacheKey == creatorCacheKey) {
                    mediaItems = updated
                    currentPage = page
                    canLoadMore = hasMore
                    errorMessage = null
                }
                if (updated.isNotEmpty()) {
                    viewModel.putCachedOnlyhavenCreatorDetails(
                        creatorKey = targetCacheKey,
                        creator = creator,
                        mediaItems = updated,
                        currentPage = page,
                        canLoadMore = hasMore
                    )
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (targetCacheKey == creatorCacheKey && !append && mediaItems.isEmpty()) {
                    errorMessage = e.message ?: "Failed to load creator media"
                }
            } finally {
                if (loadMediaJob === jobRef && targetCacheKey == creatorCacheKey) {
                    isLoading = false
                    isLoadingMore = false
                }
            }
        }
        jobRef = launched
        loadMediaJob = launched
    }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(creatorCacheKey) {
        val cached = viewModel.getCachedOnlyhavenCreatorDetails(creatorCacheKey)
        if (cached != null && cached.mediaItems.isNotEmpty()) {
            mediaItems = cached.mediaItems
            currentPage = cached.currentPage
            canLoadMore = cached.canLoadMore
            isLoading = false
            isLoadingMore = false
            errorMessage = null
        } else {
            mediaItems = emptyList()
            currentPage = 1
            canLoadMore = true
            isLoadingMore = false
            com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
            loadMedia(1, append = false, targetSort = sortMode)
        }
    }

    // Infinite scroll detection
    val shouldLoadMore = remember {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleItemIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleItemIndex >= totalItems - 6
        }
    }

    LaunchedEffect(shouldLoadMore.value, isLoading, isLoadingMore, canLoadMore) {
        if (shouldLoadMore.value && !isLoading && !isLoadingMore && canLoadMore) {
            loadMedia(currentPage + 1, append = true, targetSort = sortMode)
        }
    }



    com.example.ui.components.SafeScreenBackHandler {
        if (selectedPreviewItem != null) {
            selectedPreviewItem = null
        } else {
            viewModel.navigateBack()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val settingsColors = com.example.ui.components.rememberSettingsColors()
        val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        Scaffold(
            containerColor = palette.bg,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                val totalTopBarHeight = statusBarTopPadding + com.example.ui.components.SettingsTokens.TopBarHeight
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(totalTopBarHeight)
                        .background(palette.bg)
                        .testTag("tophead_bar")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = statusBarTopPadding)
                            .height(com.example.ui.components.SettingsTokens.TopBarHeight)
                            .padding(horizontal = 12.dp)
                    ) {
                        com.example.ui.components.SettingsCircleIconButton(
                            icon = appIcon(AppIconRole.BACK),
                            contentDescription = "Back",
                            onClick = {
                                if (selectedPreviewItem != null) {
                                    selectedPreviewItem = null
                                } else {
                                    viewModel.navigateBack()
                                }
                            },
                            colors = settingsColors,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .testTag("back_button")
                        )

                        Text(
                            text = "Creator Details",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                lineHeight = 22.sp
                            ),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 96.dp)
                                .testTag("tophead_title")
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.align(Alignment.CenterEnd)
                        ) {
                            com.example.ui.components.SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.SORT),
                                contentDescription = "Sort & Display",
                                onClick = { showSortSheet = true },
                                colors = settingsColors,
                                modifier = Modifier.testTag("creator_details_sort_button")
                            )

                            var isPopAnimating by remember { mutableStateOf(false) }
                            val heartScale by animateFloatAsState(
                                targetValue = if (isPopAnimating) 1.14f else 1f,
                                animationSpec = AppMotion.DefaultFloatSpec,
                                label = "heart_soft_pulse",
                                finishedListener = { isPopAnimating = false }
                            )
                            com.example.ui.components.SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.HEART, isActive = isSaved),
                                contentDescription = if (isSaved) "Unsave Creator" else "Save Creator",
                                onClick = {
                                    isPopAnimating = true
                                    if (isPawchiveCreator) {
                                        viewModel.toggleSavePawchiveCreator(creator)
                                    } else {
                                        viewModel.toggleSaveOnlyhavenCreator(creator)
                                    }
                                },
                                colors = settingsColors,
                                modifier = Modifier
                                    .graphicsLayer {
                                        scaleX = heartScale
                                        scaleY = heartScale
                                    }
                                    .testTag("save_creator_details_button")
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                // 1. Creator Profile Header Info
                Surface(
                    color = palette.bg,
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        AnimatedVisibility(
                            visible = isModelHeaderVisible,
                            enter = AppMotion.DefaultExpandVertically,
                            exit = AppMotion.DefaultShrinkVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 16.dp, bottom = 14.dp, start = 16.dp, end = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                            // Circular Avatar
                            if (creator.avatarUrl.isNotEmpty()) {
                                val context = LocalContext.current
                                val avatarRequest = remember(creator.avatarUrl, context) {
                                    ImageRequest.Builder(context)
                                        .data(creator.avatarUrl)
                                        .size(288, 288)
                                        .precision(Precision.INEXACT)
                                        .allowHardware(true)
                                        .crossfade(false)
                                        .build()
                                }
                                var isAvatarLoaded by remember(creator.avatarUrl) { mutableStateOf(false) }
                                var isAvatarError by remember(creator.avatarUrl) { mutableStateOf(false) }
                                val avatarAlphaState = rememberSceneCoverRevealAlphaState(
                                    isImageLoaded = isAvatarLoaded,
                                    isImageError = isAvatarError,
                                    label = "creator_details_avatar_alpha"
                                )
                                val avatarScaleState = animateFloatAsState(
                                    targetValue = if (isAvatarLoaded && !isAvatarError) 1f else 0.92f,
                                    animationSpec = AppMotion.DefaultFloatSpec,
                                    label = "creator_details_avatar_scale"
                                )
                                val showAvatarShimmer by remember(creator.avatarUrl) {
                                    derivedStateOf { avatarAlphaState.value < 0.99f }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(96.dp)
                                        .clip(CircleShape)
                                        .border(2.5.dp, accent, CircleShape)
                                        .background(palette.border),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isAvatarError) {
                                        Text(
                                            text = creator.displayName.ifBlank { creator.name }.take(2).uppercase(),
                                            color = accent,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 24.sp
                                        )
                                    } else {
                                        if (showAvatarShimmer) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .graphicsLayer { alpha = 1f - avatarAlphaState.value }
                                                    .sharedShimmerBackground()
                                            )
                                        }
                                        AsyncImage(
                                            model = avatarRequest,
                                            contentDescription = creator.name,
                                            contentScale = ContentScale.Crop,
                                            onSuccess = {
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
                                                    alpha = avatarAlphaState.value
                                                    scaleX = avatarScaleState.value
                                                    scaleY = avatarScaleState.value
                                                }
                                        )
                                    }
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(96.dp)
                                        .clip(CircleShape)
                                        .background(accent.copy(alpha = 0.2f))
                                        .border(2.5.dp, accent, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = creator.name.take(2).uppercase(),
                                        color = accent,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 24.sp
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            val displayTitle = creator.displayName.ifBlank { creator.name }
                            Text(
                                text = displayTitle,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            if (creator.displayName.isNotBlank() && !creator.displayName.equals(creator.name, ignoreCase = true)) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "@${creator.name}",
                                    fontSize = 14.sp,
                                    color = palette.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        }

                        // 2. Tab Selector Row (ALL, Images, Videos)
                        val indicatorBias by animateFloatAsState(
                            targetValue = when (activeTab) {
                                CreatorMediaTab.ALL -> -1f
                                CreatorMediaTab.IMAGES -> 0f
                                CreatorMediaTab.VIDEOS -> 1f
                            },
                            animationSpec = AppMotion.DefaultFloatSpec,
                            label = "creator_tab_indicator_bias"
                        )

                        val allTabColor by animateColorAsState(
                            targetValue = if (activeTab == CreatorMediaTab.ALL) accent else palette.textSecondary,
                            animationSpec = AppMotion.DefaultColorSpec,
                            label = "all_tab_color"
                        )
                        val imagesTabColor by animateColorAsState(
                            targetValue = if (activeTab == CreatorMediaTab.IMAGES) accent else palette.textSecondary,
                            animationSpec = AppMotion.DefaultColorSpec,
                            label = "images_tab_color"
                        )
                        val videosTabColor by animateColorAsState(
                            targetValue = if (activeTab == CreatorMediaTab.VIDEOS) accent else palette.textSecondary,
                            animationSpec = AppMotion.DefaultColorSpec,
                            label = "videos_tab_color"
                        )

                        Column(modifier = Modifier.fillMaxWidth()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                            ) {
                                Row(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = { activeTab = CreatorMediaTab.ALL }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "ALL",
                                            fontWeight = if (activeTab == CreatorMediaTab.ALL) FontWeight.Bold else FontWeight.SemiBold,
                                            color = allTabColor,
                                            fontSize = 14.sp
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = { activeTab = CreatorMediaTab.IMAGES }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Images",
                                            fontWeight = if (activeTab == CreatorMediaTab.IMAGES) FontWeight.Bold else FontWeight.SemiBold,
                                            color = imagesTabColor,
                                            fontSize = 14.sp
                                        )
                                    }

                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                                onClick = { activeTab = CreatorMediaTab.VIDEOS }
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "Videos",
                                            fontWeight = if (activeTab == CreatorMediaTab.VIDEOS) FontWeight.Bold else FontWeight.SemiBold,
                                            color = videosTabColor,
                                            fontSize = 14.sp
                                        )
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .align(Alignment.BottomCenter)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(1f / 3f)
                                            .fillMaxHeight()
                                            .align(BiasAlignment(indicatorBias, 0f))
                                            .background(accent)
                                    )
                                }
                            }
                            HorizontalDivider(color = palette.border)
                        }
                    }
                }

                // 3. Instagram-Style 4:5 Vertical Portrait Grid
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                ) {
                    if (isLoading && mediaItems.isEmpty()) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            userScrollEnabled = false,
                            contentPadding = PaddingValues(
                                start = 2.dp,
                                end = 2.dp,
                                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 8.dp,
                                top = 0.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("creator_details_skeleton_grid")
                        ) {
                            items(
                                count = 12,
                                key = { index -> "creator_media_initial_skeleton_$index" }
                            ) { index ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(4f / 5f)
                                        .clip(RoundedCornerShape(3.dp))
                                        .sharedShimmerBackground(staggerIndex = index)
                                )
                            }
                        }
                    } else if (errorMessage != null && mediaItems.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = errorMessage ?: "Failed to load media",
                                    color = palette.textSecondary,
                                    fontSize = 15.sp
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Button(
                                    onClick = { loadMedia(1) },
                                    colors = ButtonDefaults.buttonColors(containerColor = accent)
                                ) {
                                    Text("Retry", color = Color.White)
                                }
                            }
                        }
                    } else if (displayedCells.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "No ${activeTab.name.lowercase()} found",
                                color = palette.textSecondary,
                                fontSize = 15.sp
                            )
                        }
                    } else {
                        LazyVerticalGrid(
                            state = gridState,
                            columns = GridCells.Fixed(3),
                            contentPadding = PaddingValues(
                                start = 2.dp,
                                end = 2.dp,
                                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 8.dp,
                                top = 0.dp
                            ),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .nestedScroll(nestedScrollConnection)
                        ) {
                            items(
                                items = displayedCells,
                                key = { cell ->
                                    "${displayMode.apiValue}_${cell.parentPost.postId}_${cell.targetAttachment.id}_${cell.attachmentIndex}"
                                }
                            ) { cell ->
                                OnlyhavenMediaGridItem(
                                    mediaItem = cell.parentPost,
                                    targetAttachment = cell.targetAttachment,
                                    showMultiBadge = cell.showMultiBadge,
                                    palette = palette,
                                    onClick = {
                                        initialPreviewIndex = cell.attachmentIndex
                                        selectedPreviewItem = cell.parentPost
                                    }
                                )
                            }

                            if (isLoadingMore) {
                                items(
                                    count = 3,
                                    key = { idx -> "creator_media_load_more_skeleton_$idx" }
                                ) { idx ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(4f / 5f)
                                            .clip(RoundedCornerShape(3.dp))
                                            .sharedShimmerBackground(staggerIndex = idx)
                                            .testTag("creator_details_load_more_skeleton")
                                    )
                                }
                            }
                        }
                    }

                    val showScrollToTop by remember {
                        derivedStateOf {
                            gridState.firstVisibleItemIndex > 2 || (gridState.firstVisibleItemIndex > 0 && gridState.firstVisibleItemScrollOffset > 80)
                        }
                    }

                    ScrollToTopButton(
                        visible = showScrollToTop,
                        onClick = {
                            coroutineScope.launch {
                                isModelHeaderVisible = true
                                gridState.scrollToTopAndReset(scrollKey, viewModel)
                            }
                        },
                        modifier = Modifier.align(Alignment.BottomEnd),
                        size = 42.dp,
                        bottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 20.dp,
                        endPadding = 18.dp
                    )
                }
            }
        }
    }

    // 4. Unified Full-Screen Edge-to-Edge Immersive Preview Overlay
    OnlyhavenPreviewOverlay(
        parentPost = selectedPreviewItem,
        creator = creator,
        initialIndex = initialPreviewIndex,
        onDismiss = { selectedPreviewItem = null },
        viewModel = viewModel
    )

    // 5. Sort & Display Mode (Collages / Separate) Bottom Sheet
    if (showSortSheet) {
        val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val settingsColors = rememberSettingsColors()
        val isCustomized = sortMode != OnlyhavenCreatorPostSortMode.MOST_RECENT ||
            displayMode != OnlyhavenDisplayMode.COLLAGES

        SettingsModalBottomSheet(
            title = "Sort & Display",
            onDismissRequest = { showSortSheet = false },
            sheetState = sortSheetState,
            colors = settingsColors,
            trailingAction = if (isCustomized) {
                {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(settingsColors.buttonContainer)
                            .clickable {
                                sortMode = OnlyhavenCreatorPostSortMode.MOST_RECENT
                                displayMode = OnlyhavenDisplayMode.COLLAGES
                                showSortSheet = false
                            }
                            .padding(horizontal = 14.dp)
                            .testTag("creator_details_sort_reset_button"),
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
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "DISPLAY",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp,
                        color = settingsColors.textSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(settingsColors.cardContainer)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OnlyhavenDisplayMode.entries.forEach { mode ->
                            val isSelected = displayMode == mode
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (isSelected) settingsColors.primaryButtonBg else Color.Transparent
                                    )
                                    .clickable {
                                        displayMode = mode
                                        showSortSheet = false
                                    }
                                    .defaultMinSize(minHeight = 44.dp)
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("creator_display_mode_${mode.apiValue}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = mode.displayName,
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                    color = if (isSelected) settingsColors.primaryButtonText else settingsColors.textSecondary
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "SORT BY",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp,
                        color = settingsColors.textSecondary,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )

                    GroupedCard(colors = settingsColors) {
                        OnlyhavenCreatorPostSortMode.entries.forEachIndexed { index, mode ->
                            if (index > 0) {
                                SettingsDivider(colors = settingsColors)
                            }
                            val isSelected = sortMode == mode
                            SettingsBottomSheetOptionRow(
                                title = mode.displayName,
                                selected = isSelected,
                                colors = settingsColors,
                                modifier = Modifier.testTag("creator_sort_option_${mode.apiValue}"),
                                onClick = {
                                    sortMode = mode
                                    showSortSheet = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class CreatorGridCell(
    val parentPost: OnlyhavenMediaItem,
    val targetAttachment: OnlyhavenMediaItem,
    val attachmentIndex: Int,
    val showMultiBadge: Boolean
)

