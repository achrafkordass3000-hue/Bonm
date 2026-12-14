package com.example.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.ui.MainViewModel
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.launch
import java.text.BreakIterator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val OnlyhavenPostDateFormatter: ThreadLocal<SimpleDateFormat> = ThreadLocal.withInitial {
    SimpleDateFormat("MMM d, yyyy", Locale.US)
}

private fun formatOnlyhavenPostDate(publishedAtMillis: Long): String {
    if (publishedAtMillis <= 0L) return ""
    val normalizedMillis = if (publishedAtMillis < 100_000_000_000L) {
        publishedAtMillis * 1000L
    } else {
        publishedAtMillis
    }
    return try {
        OnlyhavenPostDateFormatter.get()?.format(Date(normalizedMillis)).orEmpty()
    } catch (_: Exception) {
        ""
    }
}

/**
 * Returns all valid grapheme cluster boundary indices in [text] (never splitting emojis / surrogate pairs).
 */
private fun collectGraphemeBoundaries(text: String): List<Int> {
    val boundaries = ArrayList<Int>()
    val iterator = BreakIterator.getCharacterInstance(Locale.US)
    iterator.setText(text)
    var index = iterator.first()
    while (index != BreakIterator.DONE) {
        boundaries.add(index)
        index = iterator.next()
    }
    return boundaries
}

/**
 * Unified, gallery-grade edge-to-edge immersive preview overlay for Onlyhaven media items.
 * - Video playback hides post description and date cleanly.
 * - Image opening skips low-res thumbnails and renders only a smooth white circular spinner.
 * - Image caption preserves its exact layer-free shadowed style with grapheme-safe 2-line truncation
 *   and displays the post date formatted as "Nov 24, 2026" underneath (even when caption is absent).
 */
@Composable
fun OnlyhavenPreviewOverlay(
    parentPost: OnlyhavenMediaItem?,
    creator: OnlyhavenCreator,
    initialIndex: Int = 0,
    onDismiss: () -> Unit,
    viewModel: MainViewModel,
    onCreatorClick: ((OnlyhavenCreator) -> Unit)? = null
) {
    val isPawchiveSource = remember(parentPost?.thumbnailUrl, parentPost?.originalUrl, creator.service, creator.profileUrl, creator.avatarUrl) {
        com.example.network.PawchiveScraper.isPawchiveCreator(creator) ||
            (parentPost != null && com.example.network.PawchiveScraper.isPawchiveMedia(parentPost, creator.service))
    }

    if (isPawchiveSource) {
        PawchiveVerticalPostPreview(
            parentPost = parentPost,
            creator = creator,
            initialIndex = initialIndex,
            onDismiss = onDismiss,
            viewModel = viewModel,
            onCreatorClick = onCreatorClick
        )
        return
    }

    // 1. Reactive StateFlow subscription guarantees 100% immediate UI updates on save/unsave
    val savedPostKeys by viewModel.savedPostKeys.collectAsStateWithLifecycle()

    var retainedPost by remember { mutableStateOf(parentPost) }
    LaunchedEffect(parentPost) {
        if (parentPost != null) {
            retainedPost = parentPost
        }
    }
    val activePost = parentPost ?: retainedPost

    var resolvedPostOverride by remember(activePost?.id, activePost?.postId) {
        mutableStateOf<OnlyhavenMediaItem?>(null)
    }

    LaunchedEffect(parentPost?.id, parentPost?.postId, creator.service, creator.id) {
        val target = parentPost ?: return@LaunchedEffect
        if (com.example.network.PawchiveScraper.needsPostDetailResolution(target, creator.service)) {
            val fullPost = com.example.network.PawchiveScraper.resolveFullPostMedia(
                service = creator.service,
                creatorId = creator.id,
                postId = target.postId.ifEmpty { target.id },
                fallback = target
            )
            if (fullPost != null) {
                resolvedPostOverride = fullPost
                viewModel.refreshSavedOnlyhavenPostIfPresent(fullPost, creator)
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
            val safeInitialPage = initialIndex.coerceIn(0, (postAttachments.size - 1).coerceAtLeast(0))
            val pagerState = rememberPagerState(
                initialPage = safeInitialPage,
                pageCount = { postAttachments.size }
            )

            val coroutineScope = rememberCoroutineScope()
            // Scoped zoom state keyed to post ID so closing/reopening never gets stuck
            val zoomedPagesState = remember(post.id) { mutableStateMapOf<Int, Boolean>() }
            val isCurrentPageZoomed = zoomedPagesState[pagerState.currentPage] == true

            var resetZoomTrigger by remember(post.id) { mutableIntStateOf(0) }
            var showControlsOverlay by remember(post.id) { mutableStateOf(true) }
            var isCaptionExpanded by remember(post.id, pagerState.currentPage) { mutableStateOf(false) }

            val currentAttachment = postAttachments.getOrNull(pagerState.currentPage) ?: post
            val isCurrentPageVideo = currentAttachment.kind.equals("video", ignoreCase = true)

            // Two-stage SafeOverlayBackHandler: Reset zoom to 1x first, or dismiss if already 1x
            SafeOverlayBackHandler(enabled = true) {
                if (isCurrentPageZoomed) {
                    resetZoomTrigger++
                } else {
                    onDismiss()
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                // 1. Horizontal Media Pager
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = !isCurrentPageZoomed,
                    modifier = Modifier.fillMaxSize()
                ) { page ->
                    val pageItem = postAttachments[page]
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (pageItem.kind.equals("video", ignoreCase = true)) {
                            val videoUrl = if (pageItem.originalUrl.contains("e1.cum.st")) {
                                pageItem.originalUrl.replace("e1.cum.st", "cdn.cum.st")
                            } else {
                                pageItem.originalUrl
                            }
                            Miniplayer(
                                videoUrl = videoUrl,
                                title = pageItem.originalFilename.ifEmpty { "Video Preview" },
                                isActiveInPager = (pagerState.settledPage == page && !pagerState.isScrollInProgress),
                                onToggleControls = {
                                    showControlsOverlay = !showControlsOverlay
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            val imgUrl = if (pageItem.originalUrl.contains("e1.cum.st")) {
                                pageItem.originalUrl.replace("e1.cum.st", "cdn.cum.st")
                            } else {
                                pageItem.originalUrl
                            }
                            val fallbackThumb = pageItem.thumbnailUrl.takeIf {
                                it.isNotBlank() && it != imgUrl
                            }
                            ZoomableImage(
                                model = imgUrl,
                                thumbnailModel = fallbackThumb,
                                useSimpleWhiteSpinner = true,
                                contentDescription = "Original Quality Image",
                                resetKey = "${page}_${resetZoomTrigger}",
                                onZoomChanged = { zoomed ->
                                    zoomedPagesState[page] = zoomed
                                },
                                onTap = {
                                    showControlsOverlay = !showControlsOverlay
                                },
                                onNavigateNext = {
                                    if (pagerState.currentPage < postAttachments.size - 1) {
                                        coroutineScope.launch {
                                            pagerState.animateScrollToPage(
                                                page = pagerState.currentPage + 1,
                                                animationSpec = AppMotion.DefaultFloatSpec
                                            )
                                        }
                                    }
                                },
                                onNavigatePrevious = {
                                    if (pagerState.currentPage > 0) {
                                        coroutineScope.launch {
                                            pagerState.animateScrollToPage(
                                                page = pagerState.currentPage - 1,
                                                animationSpec = AppMotion.DefaultFloatSpec
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                // 2. Top Bar Controls with zIndex(10f) to guarantee clicks are never blocked by pager
                AnimatedVisibility(
                    visible = showControlsOverlay,
                    enter = AppMotion.DefaultFadeIn,
                    exit = AppMotion.DefaultFadeOut,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(10f)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Black.copy(alpha = 0.75f),
                                        Color.Black.copy(alpha = 0.40f),
                                        Color.Transparent
                                    )
                                )
                            )
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        // Back Button + optional Creator Chip
                        Row(
                            modifier = Modifier.align(Alignment.CenterStart),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = onDismiss,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("preview_back_button")
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.BACK),
                                    contentDescription = "Back",
                                    tint = Color.White
                                )
                            }

                            if (onCreatorClick != null && creator.name.isNotBlank()) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.48f),
                                    shape = RoundedCornerShape(20.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 40.dp)
                                        .clickable {
                                            onDismiss()
                                            onCreatorClick(creator)
                                        }
                                        .testTag("preview_creator_chip")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "@${creator.name}",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.widthIn(max = 170.dp)
                                        )
                                        Icon(
                                            imageVector = appIcon(AppIconRole.CHEVRON_FORWARD),
                                            contentDescription = "Open Creator Details",
                                            tint = Color.White.copy(alpha = 0.8f),
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Right Action Section: Heart Save Button + Carousel Page Counter
                        val isSaved = remember(savedPostKeys, post, currentAttachment, creator.service) {
                            val pid = post.postId.ifEmpty { post.id }
                            val curPid = currentAttachment.postId.ifEmpty { currentAttachment.id }
                            val service = creator.service
                            val k1 = if (service.isNotEmpty()) "${service}_$pid" else pid
                            val k2 = if (service.isNotEmpty()) "${service}_$curPid" else curPid
                            val k3 = if (service.isNotEmpty()) "${service}_${post.id}" else post.id
                            val k4 = if (service.isNotEmpty()) "${service}_${currentAttachment.id}" else currentAttachment.id

                            savedPostKeys.contains(k1) || savedPostKeys.contains(k2) ||
                            savedPostKeys.contains(k3) || savedPostKeys.contains(k4) ||
                            savedPostKeys.contains(pid) || savedPostKeys.contains(curPid) ||
                            savedPostKeys.contains(post.id) || savedPostKeys.contains(currentAttachment.id) ||
                            viewModel.isPostSaved(post, service) ||
                            viewModel.isPostSaved(currentAttachment, service)
                        }

                        Row(
                            modifier = Modifier.align(Alignment.CenterEnd),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OnlyhavenPreviewHeartButton(
                                isSaved = isSaved,
                                onToggleSave = {
                                    viewModel.toggleSaveOnlyhavenPost(
                                        mediaItem = post.copy(postAttachments = postAttachments),
                                        creator = creator
                                    )
                                }
                            )

                            if (postAttachments.size > 1) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(16.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.15f))
                                ) {
                                    Text(
                                        text = "${pagerState.currentPage + 1} / ${postAttachments.size}",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 3. Layer-free, Shadowed Description & Date at Bottom (IMAGES ONLY; hidden on video playback)
                if (!isCurrentPageVideo) {
                    val caption = remember(currentAttachment.postCaption, post.postCaption) {
                        (currentAttachment.postCaption?.takeIf { it.isNotBlank() } ?: post.postCaption)
                            ?.replace("\r\n", "\n")
                            ?.replace("\r", "\n")
                            ?.trim()
                            .orEmpty()
                    }
                    val formattedDate = remember(currentAttachment.publishedAt, post.publishedAt) {
                        val ts = currentAttachment.publishedAt.takeIf { it > 0L } ?: post.publishedAt
                        formatOnlyhavenPostDate(ts)
                    }

                    if (caption.isNotEmpty() || formattedDate.isNotEmpty()) {
                        val textShadow = remember {
                            Shadow(
                                color = Color.Black.copy(alpha = 0.85f),
                                offset = Offset(0f, 1.5f),
                                blurRadius = 5f
                            )
                        }
                        val captionStyle = remember(textShadow) {
                            TextStyle(
                                color = Color.White,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                                shadow = textShadow
                            )
                        }
                        val dateStyle = remember(textShadow) {
                            TextStyle(
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Normal,
                                shadow = textShadow
                            )
                        }
                        val textMeasurer = rememberTextMeasurer()

                        AnimatedVisibility(
                            visible = showControlsOverlay && !isCurrentPageZoomed,
                            enter = AppMotion.DefaultFadeIn,
                            exit = AppMotion.DefaultFadeOut,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .zIndex(10f)
                                .navigationBarsPadding()
                                .padding(horizontal = 20.dp, vertical = 22.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateContentSize(
                                        animationSpec = AppMotion.DefaultIntSizeSpec
                                    ),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (caption.isNotEmpty()) {
                                    BoxWithConstraints(
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        val maxWidthPx = constraints.maxWidth.coerceAtLeast(1)

                                        val truncationState = remember(caption, maxWidthPx, captionStyle) {
                                            fun buildCollapsed(prefix: String): AnnotatedString = buildAnnotatedString {
                                                withStyle(
                                                    SpanStyle(
                                                        color = Color.White,
                                                        fontWeight = FontWeight.Medium,
                                                        shadow = textShadow
                                                    )
                                                ) {
                                                    append(prefix)
                                                    append("... ")
                                                }
                                                withStyle(
                                                    SpanStyle(
                                                        color = Color.White.copy(alpha = 0.78f),
                                                        fontWeight = FontWeight.Bold,
                                                        shadow = textShadow
                                                    )
                                                ) {
                                                    append("See More...")
                                                }
                                            }

                                            val fullLayout = textMeasurer.measure(
                                                text = AnnotatedString(caption),
                                                style = captionStyle,
                                                maxLines = 2,
                                                overflow = TextOverflow.Clip,
                                                constraints = Constraints(maxWidth = maxWidthPx)
                                            )

                                            val overflows = fullLayout.hasVisualOverflow ||
                                                (fullLayout.lineCount == 2 && fullLayout.getLineEnd(1, visibleEnd = true) < caption.length)

                                            if (!overflows) {
                                                Pair(false, AnnotatedString(caption))
                                            } else {
                                                // Flatten newlines only for the collapsed 2-line preview so blank lines never hide "See More..."
                                                val compactCaption = caption.replace(Regex("\\s*\\n+\\s*"), " ").trim()
                                                val boundaries = collectGraphemeBoundaries(compactCaption)

                                                var low = 1
                                                var high = (boundaries.size - 1).coerceAtLeast(1)
                                                var bestEndIndex = boundaries.getOrElse(1) { 1 }.coerceAtMost(compactCaption.length)

                                                while (low <= high) {
                                                    val mid = (low + high) ushr 1
                                                    val endIdx = boundaries[mid]
                                                    val candidatePrefix = compactCaption.substring(0, endIdx).trimEnd()
                                                    val candidate = buildCollapsed(candidatePrefix)
                                                    val candidateLayout = textMeasurer.measure(
                                                        text = candidate,
                                                        style = captionStyle,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Clip,
                                                        constraints = Constraints(maxWidth = maxWidthPx)
                                                    )
                                                    if (!candidateLayout.hasVisualOverflow && candidateLayout.lineCount <= 2) {
                                                        bestEndIndex = endIdx
                                                        low = mid + 1
                                                    } else {
                                                        high = mid - 1
                                                    }
                                                }

                                                val finalPrefix = compactCaption.substring(0, bestEndIndex).trimEnd()
                                                Pair(true, buildCollapsed(finalPrefix))
                                            }
                                        }

                                        val isTruncatable = truncationState.first
                                        val collapsedText = truncationState.second
                                        val expandedScrollState = rememberScrollState()

                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(
                                                    if (isCaptionExpanded) {
                                                        Modifier
                                                            .heightIn(max = 260.dp)
                                                            .verticalScroll(expandedScrollState)
                                                    } else {
                                                        Modifier
                                                    }
                                                )
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    enabled = isTruncatable || isCaptionExpanded
                                                ) {
                                                    isCaptionExpanded = !isCaptionExpanded
                                                }
                                                .testTag("preview_description_box")
                                        ) {
                                            Text(
                                                text = if (isCaptionExpanded) AnnotatedString(caption) else collapsedText,
                                                style = captionStyle,
                                                maxLines = if (isCaptionExpanded) Int.MAX_VALUE else 2,
                                                overflow = TextOverflow.Clip,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }

                                if (formattedDate.isNotEmpty()) {
                                    Text(
                                        text = formattedDate,
                                        style = dateStyle,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("preview_post_date_text")
                                    )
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
private fun OnlyhavenPreviewHeartButton(
    isSaved: Boolean,
    onToggleSave: () -> Unit
) {
    var isPopAnimating by remember { mutableStateOf(false) }
    val heartScaleState = animateFloatAsState(
        targetValue = if (isPopAnimating) 1.14f else 1f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "preview_heart_soft_pulse",
        finishedListener = { isPopAnimating = false }
    )
    val animatedHeartColor by animateColorAsState(
        targetValue = if (isSaved) Color(0xFFFF3B5C) else Color.White,
        animationSpec = AppMotion.DefaultColorSpec,
        label = "preview_heart_color"
    )

    IconButton(
        onClick = {
            isPopAnimating = true
            onToggleSave()
        },
        modifier = Modifier
            .size(48.dp)
            .graphicsLayer {
                scaleX = heartScaleState.value
                scaleY = heartScaleState.value
            }
            .testTag("preview_save_button")
    ) {
        Icon(
            imageVector = appIcon(AppIconRole.HEART, isActive = isSaved),
            contentDescription = if (isSaved) "Unsave Post" else "Save Post",
            tint = animatedHeartColor,
            modifier = Modifier.size(26.dp)
        )
    }
}
