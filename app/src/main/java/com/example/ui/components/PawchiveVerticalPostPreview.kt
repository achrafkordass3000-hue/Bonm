package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.network.PawchiveScraper
import com.example.ui.MainViewModel
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class PawchiveOriginalLoadState {
    THUMBNAIL_ONLY,
    LOADING_ORIGINAL,
    ORIGINAL_LOADED,
    ORIGINAL_ERROR
}

private val PawchiveFullDateFormatter: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
    SimpleDateFormat("MMM d, yyyy", Locale.US)
}

private fun formatPawchiveFullDate(publishedAtMillis: Long): String {
    if (publishedAtMillis <= 0L) return ""
    val normalizedMillis = if (publishedAtMillis < 100_000_000_000L) {
        publishedAtMillis * 1000L
    } else {
        publishedAtMillis
    }
    return runCatching {
        PawchiveFullDateFormatter.get()?.format(Date(normalizedMillis)).orEmpty()
    }.getOrDefault("")
}

/**
 * Vertical website-style post preview for Pawchive (`https://pawchive.pw/`).
 * - Displays all post media attachments stacked vertically in a smooth [LazyColumn].
 * - Loads and displays lightweight thumbnails (`thumbnailUrl`) first for fast, rate-limit-friendly browsing.
 * - When the user taps any thumbnail image, that image resolves and loads its full-resolution
 *   original image (`originalUrl`) inline over the thumbnail with a smooth progress overlay.
 * - Once an image's original quality is loaded, tapping it again opens a full-screen pinch-to-zoom inspector.
 */
@Composable
fun PawchiveVerticalPostPreview(
    parentPost: OnlyhavenMediaItem?,
    creator: OnlyhavenCreator,
    initialIndex: Int = 0,
    postTitleOverride: String? = null,
    postExcerptOverride: String? = null,
    onDismiss: () -> Unit,
    viewModel: MainViewModel,
    onCreatorClick: ((OnlyhavenCreator) -> Unit)? = null
) {
    val savedPostKeys by viewModel.savedPawchivePostKeys.collectAsStateWithLifecycle()
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val coroutineScope = rememberCoroutineScope()

    var retainedPost by remember { mutableStateOf(parentPost) }
    LaunchedEffect(parentPost) {
        if (parentPost != null) {
            retainedPost = parentPost
        }
    }
    val activePost = parentPost ?: retainedPost

    val postIdentityKey = remember(activePost?.id, activePost?.postId, creator.service, creator.id) {
        "${creator.service}_${creator.id}_${activePost?.postId?.ifEmpty { activePost.id }.orEmpty()}"
    }

    var resolvedPostOverride by remember(postIdentityKey) {
        mutableStateOf<OnlyhavenMediaItem?>(null)
    }
    var isResolvingPostDetail by remember(postIdentityKey) {
        mutableStateOf(false)
    }

    // Track per-attachment load states and resolved original URLs across the vertical list
    val attachmentLoadStates = remember(postIdentityKey) {
        mutableStateMapOf<Int, PawchiveOriginalLoadState>()
    }
    val attachmentResolvedUrlMap = remember(postIdentityKey) {
        mutableStateMapOf<Int, String>()
    }
    val attachmentRetryNonceMap = remember(postIdentityKey) {
        mutableStateMapOf<Int, Int>()
    }
    var activeVideoIndex by remember(postIdentityKey) {
        mutableStateOf<Int?>(null)
    }
    var fullscreenZoomAttachmentIndex by remember(postIdentityKey) {
        mutableStateOf<Int?>(null)
    }

    // Background resolution of full post details (all attachments + CDN server / signed temp_url)
    LaunchedEffect(postIdentityKey, parentPost) {
        val target = parentPost ?: return@LaunchedEffect
        val needsResolution = PawchiveScraper.needsPostDetailResolution(target, creator.service) ||
            target.postAttachments.isEmpty() ||
            target.postAttachments.any { att ->
                att.originalUrl.isBlank() ||
                    att.originalUrl == att.thumbnailUrl ||
                    PawchiveScraper.isThumbnailOnlyUrl(att.originalUrl)
            }

        if (needsResolution) {
            isResolvingPostDetail = true
            try {
                val fullPost = PawchiveScraper.resolveFullPostMedia(
                    service = creator.service,
                    creatorId = creator.id,
                    postId = target.postId.ifEmpty { target.id },
                    fallback = target
                )
                if (fullPost != null) {
                    resolvedPostOverride = fullPost
                    viewModel.refreshSavedPawchivePostIfPresent(fullPost, creator)
                }
            } finally {
                isResolvingPostDetail = false
            }
        }
    }

    AnimatedVisibility(
        visible = parentPost != null,
        enter = AppMotion.DefaultFadeIn,
        exit = AppMotion.DefaultFadeOut
    ) {
        DisposableEffect(Unit) {
            onDispose {
                if (parentPost == null) {
                    retainedPost = null
                }
            }
        }
        val effectivePost = resolvedPostOverride ?: activePost
        effectivePost?.let { post ->
            val postAttachments = remember(post.id, post.sha256, post.postAttachments) {
                post.postAttachments.ifEmpty { listOf(post) }
            }

            val listState = rememberLazyListState(
                initialFirstVisibleItemIndex = if (initialIndex > 0 && initialIndex < postAttachments.size) {
                    initialIndex + 1 // +1 because index 0 is the Post Header Card
                } else {
                    0
                }
            )

            SafeOverlayBackHandler(enabled = true) {
                if (fullscreenZoomAttachmentIndex != null) {
                    fullscreenZoomAttachmentIndex = null
                } else {
                    onDismiss()
                }
            }

            // Suspend helper that guarantees a fresh, resolved originalUrl when the user taps an image or video
            suspend fun ensureOriginalUrlForIndex(
                index: Int,
                forceRefresh: Boolean = false,
                fallbackToThumbnail: Boolean = false
            ): String {
                val currentPost = resolvedPostOverride ?: post
                val currentAttachments = currentPost.postAttachments.ifEmpty { listOf(currentPost) }
                val currentAtt = currentAttachments.getOrNull(index) ?: currentPost

                val candidateUrl = currentAtt.originalUrl
                val candidateIsThumbOnly = PawchiveScraper.isThumbnailOnlyUrl(candidateUrl) ||
                    (candidateUrl == currentAtt.thumbnailUrl && candidateUrl.isNotBlank())
                val needsFreshFetch = forceRefresh ||
                    candidateUrl.isBlank() ||
                    candidateIsThumbOnly ||
                    PawchiveScraper.isSignedTempUrlExpiredOrUnresolved(candidateUrl)

                if (!needsFreshFetch) {
                    return candidateUrl
                }

                isResolvingPostDetail = true
                val freshPost = try {
                    PawchiveScraper.resolveFullPostMedia(
                        service = creator.service,
                        creatorId = creator.id,
                        postId = currentPost.postId.ifEmpty { currentPost.id },
                        fallback = currentPost,
                        forceRefresh = forceRefresh
                    )
                } finally {
                    isResolvingPostDetail = false
                }

                if (freshPost != null) {
                    resolvedPostOverride = freshPost
                    viewModel.refreshSavedPawchivePostIfPresent(freshPost, creator)
                    val freshAttachments = freshPost.postAttachments.ifEmpty { listOf(freshPost) }
                    val freshAtt = freshAttachments.getOrNull(index) ?: freshAttachments.firstOrNull()
                    val freshOriginal = freshAtt?.originalUrl.orEmpty()
                    if (freshOriginal.isNotBlank() &&
                        (fallbackToThumbnail || !PawchiveScraper.isThumbnailOnlyUrl(freshOriginal))
                    ) {
                        return freshOriginal
                    }
                }
                if (!candidateIsThumbOnly && candidateUrl.isNotBlank()) {
                    return candidateUrl
                }
                return if (fallbackToThumbnail) candidateUrl.ifBlank { currentAtt.thumbnailUrl } else ""
            }

            fun requestLoadOriginal(index: Int, forceRefresh: Boolean = false) {
                val currentState = attachmentLoadStates[index] ?: PawchiveOriginalLoadState.THUMBNAIL_ONLY
                if (currentState == PawchiveOriginalLoadState.LOADING_ORIGINAL) return

                if (forceRefresh) {
                    attachmentRetryNonceMap[index] = (attachmentRetryNonceMap[index] ?: 0) + 1
                }
                attachmentLoadStates[index] = PawchiveOriginalLoadState.LOADING_ORIGINAL
                coroutineScope.launch {
                    val resolvedUrl = ensureOriginalUrlForIndex(
                        index = index,
                        forceRefresh = forceRefresh,
                        fallbackToThumbnail = false
                    )
                    if (resolvedUrl.isNotBlank() && !PawchiveScraper.isThumbnailOnlyUrl(resolvedUrl)) {
                        attachmentResolvedUrlMap[index] = resolvedUrl
                    } else {
                        attachmentLoadStates[index] = PawchiveOriginalLoadState.ORIGINAL_ERROR
                    }
                }
            }

            val isSaved = remember(savedPostKeys, post, creator.service) {
                val pid = post.postId.ifEmpty { post.id }
                val service = creator.service
                val k1 = if (service.isNotEmpty()) "${service}_$pid" else pid
                val k2 = if (service.isNotEmpty()) "${service}_${post.id}" else post.id
                savedPostKeys.contains(k1) ||
                    savedPostKeys.contains(k2) ||
                    savedPostKeys.contains(pid) ||
                    savedPostKeys.contains(post.id) ||
                    viewModel.isPawchivePostSaved(post, service)
            }

            val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
            val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(settingsColors.background)
                    .testTag("pawchive_vertical_preview_root")
            ) {
                Scaffold(
                    containerColor = settingsColors.background,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    topBar = {
                        PawchivePreviewTopBar(
                            creator = creator,
                            attachmentCount = postAttachments.size,
                            isSaved = isSaved,
                            statusBarTopPadding = statusBarTopPadding,
                            accent = accent,
                            colors = settingsColors,
                            onBack = onDismiss,
                            onCreatorClick = if (onCreatorClick != null) {
                                {
                                    onDismiss()
                                    onCreatorClick(creator)
                                }
                            } else null,
                            onToggleSave = {
                                viewModel.toggleSavePawchivePost(
                                    mediaItem = post.copy(postAttachments = postAttachments),
                                    creator = creator
                                )
                            }
                        )
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        val loadedOriginalsCount = attachmentLoadStates.values.count {
                            it == PawchiveOriginalLoadState.ORIGINAL_LOADED
                        }
                        val imageAttachmentIndices = remember(postAttachments) {
                            postAttachments.mapIndexedNotNull { idx, item ->
                                if (!item.kind.equals("video", ignoreCase = true)) idx else null
                            }
                        }

                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(
                                start = 6.dp,
                                end = 6.dp,
                                top = 6.dp,
                                bottom = navBarBottomPadding + 88.dp
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("pawchive_vertical_preview_list")
                        ) {
                            // 1. Post Header Card (Creator, Title, Date, Caption, Load-All helper)
                            item(
                                key = "pawchive_preview_header_card",
                                contentType = "pawchive_preview_header"
                            ) {
                                PawchivePreviewHeaderCard(
                                    post = post,
                                    creator = creator,
                                    postTitleOverride = postTitleOverride,
                                    postExcerptOverride = postExcerptOverride,
                                    totalAttachments = postAttachments.size,
                                    imageAttachmentsCount = imageAttachmentIndices.size,
                                    loadedOriginalsCount = loadedOriginalsCount,
                                    isResolvingPostDetail = isResolvingPostDetail,
                                    accent = accent,
                                    colors = settingsColors,
                                    onCreatorClick = if (onCreatorClick != null) {
                                        {
                                            onDismiss()
                                            onCreatorClick(creator)
                                        }
                                    } else null,
                                    onLoadAllOriginals = {
                                        imageAttachmentIndices.forEach { idx ->
                                            val state = attachmentLoadStates[idx] ?: PawchiveOriginalLoadState.THUMBNAIL_ONLY
                                            if (state == PawchiveOriginalLoadState.THUMBNAIL_ONLY ||
                                                state == PawchiveOriginalLoadState.ORIGINAL_ERROR
                                            ) {
                                                requestLoadOriginal(idx)
                                            }
                                        }
                                    }
                                )
                            }

                            // 2. Vertical Stack of Post Attachments (Thumbnails -> Tap to Load Original)
                            itemsIndexed(
                                items = postAttachments,
                                key = { index, att -> "pawchive_vertical_att_${att.id}_$index" },
                                contentType = { _, att ->
                                    if (att.kind.equals("video", ignoreCase = true)) "video" else "image"
                                }
                            ) { index, attachment ->
                                val loadState = attachmentLoadStates[index]
                                    ?: PawchiveOriginalLoadState.THUMBNAIL_ONLY
                                val resolvedOriginalUrl = attachmentResolvedUrlMap[index]
                                val retryNonce = attachmentRetryNonceMap[index] ?: 0
                                val isVideoPlaying = activeVideoIndex == index

                                PawchiveVerticalAttachmentCard(
                                    attachment = attachment,
                                    index = index,
                                    totalCount = postAttachments.size,
                                    loadState = loadState,
                                    resolvedOriginalUrl = resolvedOriginalUrl,
                                    retryNonce = retryNonce,
                                    isVideoPlaying = isVideoPlaying,
                                    isPlayerActive = isVideoPlaying && (fullscreenZoomAttachmentIndex == null),
                                    accent = accent,
                                    colors = settingsColors,
                                    onTapImage = {
                                        when (loadState) {
                                            PawchiveOriginalLoadState.THUMBNAIL_ONLY -> {
                                                requestLoadOriginal(index, forceRefresh = false)
                                            }
                                            PawchiveOriginalLoadState.ORIGINAL_ERROR -> {
                                                requestLoadOriginal(index, forceRefresh = true)
                                            }
                                            PawchiveOriginalLoadState.ORIGINAL_LOADED -> {
                                                fullscreenZoomAttachmentIndex = index
                                            }
                                            PawchiveOriginalLoadState.LOADING_ORIGINAL -> {
                                                // Already loading original
                                            }
                                        }
                                    },
                                    onOriginalLoadSuccess = {
                                        attachmentLoadStates[index] = PawchiveOriginalLoadState.ORIGINAL_LOADED
                                    },
                                    onOriginalLoadError = {
                                        attachmentLoadStates[index] = PawchiveOriginalLoadState.ORIGINAL_ERROR
                                    },
                                    onTapPlayVideo = {
                                        coroutineScope.launch {
                                            val url = ensureOriginalUrlForIndex(
                                                index = index,
                                                forceRefresh = false,
                                                fallbackToThumbnail = true
                                            )
                                            if (url.isNotBlank()) {
                                                attachmentResolvedUrlMap[index] = url
                                            }
                                            activeVideoIndex = index
                                        }
                                    }
                                )
                            }
                        }

                        val showScrollToTop by remember {
                            derivedStateOf {
                                listState.firstVisibleItemIndex > 1 ||
                                    (listState.firstVisibleItemIndex > 0 && listState.firstVisibleItemScrollOffset > 300)
                            }
                        }

                        ScrollToTopButton(
                            visible = showScrollToTop,
                            onClick = {
                                coroutineScope.launch {
                                    listState.animateScrollToItem(0)
                                }
                            },
                            modifier = Modifier.align(Alignment.BottomEnd),
                            size = 42.dp,
                            bottomPadding = navBarBottomPadding + 24.dp,
                            endPadding = 16.dp
                        )
                    }
                }

                // 3. Optional Fullscreen Pinch-to-Zoom Inspector when user taps an ALREADY loaded original image
                val zoomIdx = fullscreenZoomAttachmentIndex
                if (zoomIdx != null) {
                    val zoomAtt = postAttachments.getOrNull(zoomIdx)
                    if (zoomAtt != null) {
                        val zoomModel = attachmentResolvedUrlMap[zoomIdx]
                            ?.takeIf { it.isNotBlank() }
                            ?: zoomAtt.originalUrl.ifBlank { zoomAtt.thumbnailUrl }

                        PawchiveFullscreenZoomInspector(
                            imageUrl = zoomModel,
                            thumbnailUrl = zoomAtt.thumbnailUrl,
                            index = zoomIdx,
                            totalCount = postAttachments.size,
                            onDismiss = { fullscreenZoomAttachmentIndex = null }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PawchivePreviewTopBar(
    creator: OnlyhavenCreator,
    attachmentCount: Int,
    isSaved: Boolean,
    statusBarTopPadding: androidx.compose.ui.unit.Dp,
    accent: Color,
    colors: SettingsColors,
    onBack: () -> Unit,
    onCreatorClick: (() -> Unit)?,
    onToggleSave: () -> Unit
) {
    val context = LocalContext.current
    val totalHeight = statusBarTopPadding + SettingsTokens.TopBarHeight

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(totalHeight)
            .background(colors.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusBarTopPadding)
                .height(SettingsTokens.TopBarHeight)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f)
            ) {
                SettingsCircleIconButton(
                    icon = appIcon(AppIconRole.BACK),
                    contentDescription = "Back",
                    onClick = onBack,
                    colors = colors,
                    modifier = Modifier.testTag("preview_back_button")
                )

                val displayCreatorName = creator.displayName.ifBlank { creator.name }
                if (displayCreatorName.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.cardContainer)
                            .then(
                                if (onCreatorClick != null) {
                                    Modifier.clickable(
                                        role = Role.Button,
                                        onClick = onCreatorClick
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .padding(start = 6.dp, end = 10.dp, top = 5.dp, bottom = 5.dp)
                            .testTag("preview_creator_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(colors.buttonContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            if (creator.avatarUrl.isNotBlank()) {
                                val avatarRequest = remember(creator.avatarUrl, context) {
                                    ImageRequest.Builder(context)
                                        .data(creator.avatarUrl)
                                        .size(96, 96)
                                        .precision(Precision.INEXACT)
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = avatarRequest,
                                    contentDescription = displayCreatorName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = appIcon(AppIconRole.PAW),
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        Text(
                            text = "@$displayCreatorName",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 165.dp)
                        )

                        if (onCreatorClick != null) {
                            Icon(
                                imageVector = appIcon(AppIconRole.CHEVRON_FORWARD),
                                contentDescription = "Open Creator Profile",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .height(30.dp)
                        .clip(CircleShape)
                        .background(colors.cardContainer)
                        .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (attachmentCount == 1) "1 Item" else "$attachmentCount Items",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textSecondary
                    )
                }

                PawchivePreviewHeartButton(
                    isSaved = isSaved,
                    colors = colors,
                    onToggleSave = onToggleSave
                )
            }
        }
    }
}

@Composable
private fun PawchivePreviewHeartButton(
    isSaved: Boolean,
    colors: SettingsColors,
    onToggleSave: () -> Unit
) {
    var isPopAnimating by remember { mutableStateOf(false) }
    val heartScaleState = animateFloatAsState(
        targetValue = if (isPopAnimating) 1.16f else 1f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "pawchive_preview_heart_scale",
        finishedListener = { isPopAnimating = false }
    )
    val heartTint by animateColorAsState(
        targetValue = if (isSaved) Color(0xFFFF3B5C) else colors.textPrimary,
        animationSpec = AppMotion.DefaultColorSpec,
        label = "pawchive_preview_heart_tint"
    )

    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true, radius = 18.dp),
                role = Role.Button,
                onClick = {
                    isPopAnimating = true
                    onToggleSave()
                }
            )
            .graphicsLayer {
                scaleX = heartScaleState.value
                scaleY = heartScaleState.value
            }
            .testTag("preview_save_button"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(SettingsTokens.TopBarButtonSize)
                .clip(CircleShape)
                .background(colors.buttonContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = appIcon(AppIconRole.HEART, isActive = isSaved),
                contentDescription = if (isSaved) "Unsave Post" else "Save Post",
                tint = heartTint,
                modifier = Modifier.size(SettingsTokens.TopBarButtonIconSize)
            )
        }
    }
}

@Composable
private fun PawchivePreviewHeaderCard(
    post: OnlyhavenMediaItem,
    creator: OnlyhavenCreator,
    postTitleOverride: String?,
    postExcerptOverride: String?,
    totalAttachments: Int,
    imageAttachmentsCount: Int,
    loadedOriginalsCount: Int,
    isResolvingPostDetail: Boolean,
    accent: Color,
    colors: SettingsColors,
    onCreatorClick: (() -> Unit)?,
    onLoadAllOriginals: () -> Unit
) {
    val rawCaption = post.postCaption?.trim().orEmpty()
    val resolvedTitle = remember(postTitleOverride, rawCaption) {
        when {
            !postTitleOverride.isNullOrBlank() -> postTitleOverride.trim()
            rawCaption.isNotBlank() -> rawCaption.lineSequence().firstOrNull()?.trim().orEmpty()
            else -> "Post #${post.postId.ifEmpty { post.id }}"
        }
    }
    val resolvedExcerpt = remember(postExcerptOverride, rawCaption, resolvedTitle) {
        when {
            !postExcerptOverride.isNullOrBlank() &&
                !postExcerptOverride.trim().equals(resolvedTitle, ignoreCase = true) -> {
                postExcerptOverride.trim()
            }
            rawCaption.contains("\n") -> {
                rawCaption.substringAfter("\n").trim().takeIf {
                    it.isNotBlank() && !it.equals(resolvedTitle, ignoreCase = true)
                }.orEmpty()
            }
            else -> ""
        }
    }

    val serviceLabel = remember(creator.service) { formatOnlyhavenServiceLabel(creator.service) }
    val dateLabel = remember(post.publishedAt) { formatPawchiveFullDate(post.publishedAt) }
    var isExcerptExpanded by remember(post.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .animateContentSize(animationSpec = AppMotion.DefaultIntSizeSpec)
    ) {
        GroupedCard(colors = colors) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Title
                Text(
                    text = resolvedTitle,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.5.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.textPrimary
                )

                // Metadata badges row (Service + Date + Sync status)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.buttonContainer)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = serviceLabel,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = accent
                        )
                    }

                    if (dateLabel.isNotBlank()) {
                        Text(
                            text = dateLabel,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textSecondary
                        )
                    }

                    if (isResolvingPostDetail) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(start = 4.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(11.dp),
                                strokeWidth = 1.6.dp,
                                color = accent
                            )
                            Text(
                                text = "Syncing...",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textSecondary
                            )
                        }
                    }
                }

                // Optional Post Excerpt / Description
                if (resolvedExcerpt.isNotBlank()) {
                    Text(
                        text = resolvedExcerpt,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            lineHeight = 18.5.sp
                        ),
                        color = colors.textSecondary,
                        maxLines = if (isExcerptExpanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { isExcerptExpanded = !isExcerptExpanded }
                    )
                }
            }

            if (imageAttachmentsCount > 0) {
                SettingsDivider(colors = colors)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.QUALITY_HD),
                            contentDescription = null,
                            tint = if (loadedOriginalsCount == imageAttachmentsCount) accent else colors.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (loadedOriginalsCount == 0) {
                                "Thumbnails shown · Tap any image for original"
                            } else if (loadedOriginalsCount < imageAttachmentsCount) {
                                "$loadedOriginalsCount / $imageAttachmentsCount originals loaded"
                            } else {
                                "All original images loaded"
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (imageAttachmentsCount > 1 && loadedOriginalsCount < imageAttachmentsCount) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.buttonContainer)
                                .clickable(
                                    role = Role.Button,
                                    onClick = onLoadAllOriginals
                                )
                                .padding(horizontal = 11.dp, vertical = 5.dp)
                                .testTag("pawchive_load_all_originals_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Load All HD",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = accent
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Single vertical media card inside [PawchiveVerticalPostPreview]:
 * - Displays the permanent thumbnail (`thumbnailUrl`) initially.
 * - Captures intrinsic thumbnail dimensions so the card maintains its exact natural aspect ratio
 *   without jumping when switching from thumbnail to original.
 * - When tapped, starts loading the full-resolution original (`originalUrl`) over the thumbnail
 *   with a clean progress indicator overlay.
 */
@Composable
private fun PawchiveVerticalAttachmentCard(
    attachment: OnlyhavenMediaItem,
    index: Int,
    totalCount: Int,
    loadState: PawchiveOriginalLoadState,
    resolvedOriginalUrl: String?,
    retryNonce: Int,
    isVideoPlaying: Boolean,
    isPlayerActive: Boolean,
    accent: Color,
    colors: SettingsColors,
    onTapImage: () -> Unit,
    onOriginalLoadSuccess: () -> Unit,
    onOriginalLoadError: () -> Unit,
    onTapPlayVideo: () -> Unit
) {
    val context = LocalContext.current
    val isBetaPrivacy = LocalBetaTestPrivacy.current
    val isVideo = attachment.kind.equals("video", ignoreCase = true)
    val isGif = attachment.kind.equals("gif", ignoreCase = true)
    val cardShape = RoundedCornerShape(10.dp)

    // Preserve exact aspect ratio learned from the thumbnail (or original) so there is zero layout jump
    var dynamicAspectRatio by remember(attachment.id) {
        val initialRatio = if (attachment.width > 0 && attachment.height > 0) {
            (attachment.width.toFloat() / attachment.height.toFloat()).coerceIn(0.42f, 2.2f)
        } else if (isVideo) {
            16f / 9f
        } else {
            4f / 5f
        }
        mutableFloatStateOf(initialRatio)
    }

    var isThumbLoaded by remember(attachment.id, attachment.thumbnailUrl) { mutableStateOf(false) }
    var isThumbError by remember(attachment.id, attachment.thumbnailUrl) { mutableStateOf(false) }
    var wasThumbMemoryHit by remember(attachment.id, attachment.thumbnailUrl) { mutableStateOf(false) }
    val thumbAlphaState = rememberSceneCoverRevealAlphaState(
        isImageLoaded = isThumbLoaded,
        isImageError = isThumbError,
        wasMemoryCacheHit = wasThumbMemoryHit,
        label = "pawchive_vertical_thumb_alpha_$index"
    )
    val showThumbShimmer by remember(attachment.id, attachment.thumbnailUrl) {
        derivedStateOf { thumbAlphaState.value < 0.99f }
    }

    val shouldRenderOriginalLayer = !isVideo && (
        loadState == PawchiveOriginalLoadState.LOADING_ORIGINAL ||
            loadState == PawchiveOriginalLoadState.ORIGINAL_LOADED
        )

    val effectiveOriginalUrl = remember(resolvedOriginalUrl, attachment.originalUrl) {
        resolvedOriginalUrl?.takeIf { it.isNotBlank() && !PawchiveScraper.isThumbnailOnlyUrl(it) }
            ?: attachment.originalUrl.takeIf { it.isNotBlank() && !PawchiveScraper.isThumbnailOnlyUrl(it) }
    }

    var isOriginalBitmapReady by remember(attachment.id, effectiveOriginalUrl, retryNonce) {
        mutableStateOf(false)
    }
    val originalRevealAlphaState = animateFloatAsState(
        targetValue = if (isOriginalBitmapReady && loadState == PawchiveOriginalLoadState.ORIGINAL_LOADED) 1f else 0f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "pawchive_original_reveal_alpha_$index"
    )

    val thumbnailRequest = remember(attachment.thumbnailUrl, context) {
        ImageRequest.Builder(context)
            .data(attachment.thumbnailUrl)
            .size(900, 1125)
            .precision(Precision.INEXACT)
            .crossfade(false)
            .allowHardware(true)
            .build()
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(dynamicAspectRatio)
            .clip(cardShape)
            .background(colors.cardContainer)
            .then(
                if (!isVideo) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClick = onTapImage
                    )
                } else if (!isVideoPlaying) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClick = onTapPlayVideo
                    )
                } else {
                    Modifier
                }
            )
            .testTag("pawchive_vertical_attachment_$index")
    ) {
        if (isVideo && isVideoPlaying) {
            val playUrl = resolvedOriginalUrl?.takeIf { it.isNotBlank() }
                ?: attachment.originalUrl.ifBlank { attachment.thumbnailUrl }
            Miniplayer(
                videoUrl = playUrl,
                title = attachment.originalFilename.ifEmpty { "Video #${index + 1}" },
                isActiveInPager = isPlayerActive,
                onToggleControls = {},
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // 1. Shimmer skeleton while initial thumbnail is loading
            if (showThumbShimmer && !isThumbError) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = 1f - thumbAlphaState.value }
                        .sharedShimmerBackground(staggerIndex = index)
                )
            }

            // 2. Base Layer: Permanent Thumbnail Image (Always rendered underneath so no flash occurs)
            AsyncImage(
                model = thumbnailRequest,
                contentDescription = "Thumbnail ${index + 1} of $totalCount",
                contentScale = ContentScale.Crop,
                onSuccess = { state ->
                    if (state.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                        wasThumbMemoryHit = true
                    }
                    isThumbLoaded = true
                    isThumbError = false
                    val d = state.result.drawable
                    if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                        val ratio = (d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat())
                            .coerceIn(0.42f, 2.2f)
                        dynamicAspectRatio = ratio
                    }
                },
                onError = {
                    isThumbLoaded = true
                    isThumbError = true
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = thumbAlphaState.value }
                    .privacyImageBlur(enabled = isBetaPrivacy)
            )

            // 3. Top Layer: Full-Resolution Original Image (Only requested after user taps the thumbnail!)
            if (shouldRenderOriginalLayer && !effectiveOriginalUrl.isNullOrBlank()) {
                val originalRequest = remember(effectiveOriginalUrl, retryNonce, context) {
                    val cacheSuffix = if (retryNonce > 0) "_r$retryNonce" else ""
                    ImageRequest.Builder(context)
                        .data(effectiveOriginalUrl)
                        .size(2560, 2560)
                        .precision(Precision.INEXACT)
                        .diskCacheKey("pawchive_orig_${effectiveOriginalUrl}$cacheSuffix")
                        .memoryCacheKey("pawchive_orig_${effectiveOriginalUrl}$cacheSuffix")
                        .crossfade(false)
                        .allowHardware(true)
                        .build()
                }

                AsyncImage(
                    model = originalRequest,
                    contentDescription = "Original Image ${index + 1} of $totalCount",
                    contentScale = ContentScale.Fit,
                    onSuccess = { state ->
                        isOriginalBitmapReady = true
                        val d = state.result.drawable
                        if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                            val ratio = (d.intrinsicWidth.toFloat() / d.intrinsicHeight.toFloat())
                                .coerceIn(0.42f, 2.2f)
                            dynamicAspectRatio = ratio
                        }
                        onOriginalLoadSuccess()
                    },
                    onError = {
                        isOriginalBitmapReady = false
                        onOriginalLoadError()
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = originalRevealAlphaState.value }
                        .privacyImageBlur(enabled = isBetaPrivacy)
                )
            }

            // 4. Loading Scrim & Spinner Overlay while Original Image is downloading
            AnimatedVisibility(
                visible = !isVideo && loadState == PawchiveOriginalLoadState.LOADING_ORIGINAL,
                enter = AppMotion.DefaultFadeIn,
                exit = AppMotion.DefaultFadeOut,
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.34f)),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.72f))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.2.dp,
                            strokeCap = StrokeCap.Round
                        )
                        Text(
                            text = "Loading original...",
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // 5. Video Play Overlay (when item is a video and not yet playing)
            if (isVideo && !isVideoPlaying) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.68f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = appIcon(AppIconRole.PLAY, isActive = true),
                            contentDescription = "Play Video",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }

            // 6. Top-Left Index Pill Badge (e.g., "1 / 8")
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${index + 1} / $totalCount",
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // 7. Bottom-Right Status Pill Badge (Thumbnail -> Tap for Original / Original HD / Retry)
            if (!isVideo) {
                val (badgeLabel, badgeIcon, badgeBg) = when (loadState) {
                    PawchiveOriginalLoadState.THUMBNAIL_ONLY -> Triple(
                        if (isGif) "GIF · Tap to load" else "Thumbnail · Tap for Original",
                        AppIconRole.QUALITY_HD,
                        Color.Black.copy(alpha = 0.66f)
                    )
                    PawchiveOriginalLoadState.LOADING_ORIGINAL -> Triple(
                        "Loading Original...",
                        AppIconRole.QUALITY_HD,
                        Color.Black.copy(alpha = 0.66f)
                    )
                    PawchiveOriginalLoadState.ORIGINAL_LOADED -> Triple(
                        "Original HD · Tap to Zoom",
                        AppIconRole.CHECK,
                        Color.Black.copy(alpha = 0.62f)
                    )
                    PawchiveOriginalLoadState.ORIGINAL_ERROR -> Triple(
                        "Failed · Tap to Retry Original",
                        AppIconRole.REFRESH,
                        Color(0xFFB3261E).copy(alpha = 0.85f)
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .background(badgeBg)
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                        .testTag("pawchive_vertical_badge_$index"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = appIcon(badgeIcon),
                        contentDescription = null,
                        tint = if (loadState == PawchiveOriginalLoadState.ORIGINAL_LOADED) accent else Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = badgeLabel,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/**
 * Fullscreen pinch-to-zoom inspector opened when the user taps an image whose original high-res
 * file has already finished loading in the vertical feed.
 */
@Composable
private fun PawchiveFullscreenZoomInspector(
    imageUrl: String,
    thumbnailUrl: String,
    index: Int,
    totalCount: Int,
    onDismiss: () -> Unit
) {
    var isZoomed by remember { mutableStateOf(false) }
    var resetZoomTrigger by remember { mutableIntStateOf(0) }

    SafeScreenBackHandler(enabled = true) {
        if (isZoomed) {
            resetZoomTrigger++
        } else {
            onDismiss()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .zIndex(20f)
            .testTag("pawchive_fullscreen_zoom_inspector")
    ) {
        ZoomableImage(
            model = imageUrl,
            thumbnailModel = thumbnailUrl.takeIf { it.isNotBlank() && it != imageUrl },
            useSimpleWhiteSpinner = true,
            contentDescription = "Original Image ${index + 1}",
            resetKey = "${index}_$resetZoomTrigger",
            onZoomChanged = { zoomed -> isZoomed = zoomed },
            onTap = {},
            modifier = Modifier.fillMaxSize()
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = onDismiss
                    )
                    .testTag("pawchive_zoom_close_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(SettingsTokens.TopBarButtonSize)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.BACK),
                        contentDescription = "Close Zoom",
                        tint = Color.White,
                        modifier = Modifier.size(SettingsTokens.TopBarButtonIconSize)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Original HD · ${index + 1} / $totalCount",
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
