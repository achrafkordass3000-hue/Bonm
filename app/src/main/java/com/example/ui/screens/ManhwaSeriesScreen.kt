package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.downloads.ManhwaChapterDownload
import com.example.downloads.ManhwaChapterDownloadStatus
import com.example.downloads.ManhwaDownloadManager
import com.example.network.ManhwaChapterItem
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaReadScraper
import com.example.network.ManhwaSeriesDetails
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.AppTophead
import com.example.ui.components.GroupedCard
import com.example.ui.components.HeaderActionIconButton
import com.example.ui.components.LocalScreenTransitionSettledState
import com.example.ui.components.NavIconType
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.awaitScreenTransitionSettled
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.sharedShimmerBackground
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManhwaSeriesScreen(
    viewModel: MainViewModel,
    item: ManhwaMediaItem,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val isBetaTest = LocalBetaTestPrivacy.current

    SafeScreenBackHandler(onBack = onBack)

    val seriesKey = remember(item) { ManhwaReadScraper.normalizeSeriesKey(item) }
    val savedKeys by viewModel.savedManhwaKeys.collectAsStateWithLifecycle()
    val isSaved = remember(seriesKey, savedKeys) { savedKeys.contains(seriesKey) }
    val allDownloads by viewModel.manhwaDownloads.collectAsStateWithLifecycle()
    val activeDownloadCount by viewModel.manhwaActiveDownloadCount.collectAsStateWithLifecycle()

    var details by remember(seriesKey) { mutableStateOf<ManhwaSeriesDetails?>(null) }
    var isLoading by remember(seriesKey) { mutableStateOf(true) }
    var errorMessage by remember(seriesKey) { mutableStateOf<String?>(null) }
    var reloadTrigger by rememberSaveable(seriesKey) { mutableIntStateOf(0) }
    var newestFirst by rememberSaveable(seriesKey) { mutableStateOf(true) }
    var isSynopsisExpanded by rememberSaveable(seriesKey) { mutableStateOf(false) }
    var showVerifySheet by rememberSaveable(seriesKey) { mutableStateOf(false) }

    val transitionSettledState = LocalScreenTransitionSettledState.current

    LaunchedEffect(seriesKey, reloadTrigger) {
        isLoading = true
        errorMessage = null
        awaitScreenTransitionSettled(transitionSettledState)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                ManhwaReadScraper.getSeriesDetails(
                    item = item,
                    forceRefresh = reloadTrigger > 0,
                    context = context
                )
            }
        }
        result.onSuccess { loaded ->
            details = loaded
            isLoading = false
        }.onFailure { err ->
            errorMessage = err.message ?: "Failed to load Manhwa series"
            isLoading = false
        }
    }

    val seriesDownloadsMap = remember(allDownloads, seriesKey) {
        allDownloads.associateBy { dl ->
            dl.chapterUrl.trim().trimEnd('/').lowercase()
        }
    }

    // Merge remote chapters with any local downloaded chapters for this series (offline-ready fallback)
    val ascendingChapters = remember(details, allDownloads, seriesKey) {
        val remote = details?.chapters.orEmpty()
        if (remote.isNotEmpty()) {
            remote.sortedBy { it.chapterNumber }
        } else {
            allDownloads
                .filter { it.seriesId == seriesKey && it.status == ManhwaChapterDownloadStatus.COMPLETED }
                .map { it.toChapterItem() }
                .sortedBy { it.chapterNumber }
        }
    }

    val displayedChapters = remember(ascendingChapters, newestFirst) {
        if (newestFirst) ascendingChapters.asReversed() else ascendingChapters
    }

    val missingChapters = remember(ascendingChapters, seriesDownloadsMap) {
        ascendingChapters.filter { chapter ->
            val dl = seriesDownloadsMap[chapter.chapterUrl.trim().trimEnd('/').lowercase()]
            dl == null || (dl.status != ManhwaChapterDownloadStatus.COMPLETED &&
                !ManhwaChapterDownloadStatus.isPendingOrActive(dl.status))
        }
    }

    val effectiveSeriesItem = remember(item, details) {
        val d = details
        if (d != null) {
            item.copy(
                title = d.title.ifBlank { item.title },
                posterUrl = d.posterUrl.ifBlank { item.posterUrl },
                seriesUrl = d.seriesUrl.ifBlank { item.seriesUrl },
                rating = d.rating.ifBlank { item.rating }
            )
        } else {
            item
        }
    }

    val scrollKey = remember(seriesKey) { "manhwa_series_$seriesKey" }
    val listState = rememberRestorableLazyListState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = displayedChapters.size + 2,
        isLoading = isLoading
    )

    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("manhwa_series_screen"),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            AppTophead(
                title = effectiveSeriesItem.title,
                navIconType = NavIconType.BACK,
                onNavClick = onBack,
                showBorder = false,
                actions = {
                    HeaderActionIconButton(
                        onClick = { viewModel.navigateTo(ScreenState.ManhwaDownloads) },
                        openIconSize = 22.dp,
                        modifier = Modifier.testTag("manhwa_series_downloads_button"),
                        overlay = { _ ->
                            if (activeDownloadCount > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(top = 8.dp, end = 8.dp)
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                        .border(1.5.dp, palette.bg, CircleShape)
                                )
                            }
                        }
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.DOWNLOAD),
                            contentDescription = "Manhwa Downloads",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }

                    HeaderActionIconButton(
                        onClick = {
                            val nowSaved = viewModel.toggleSaveManhwa(effectiveSeriesItem)
                            Toast.makeText(
                                context,
                                if (nowSaved) "Saved to Manhwa" else "Removed from Saved",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        openIconSize = 22.dp,
                        modifier = Modifier.testTag("manhwa_series_bookmark_button")
                    ) { iconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.BOOKMARK, isActive = isSaved),
                            contentDescription = if (isSaved) "Remove from Saved" else "Save Manhwa",
                            tint = if (isSaved) accent else palette.textPrimary,
                            modifier = Modifier.size(iconSize)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
                .testTag("manhwa_series_list"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 12.dp,
                bottom = 32.dp + navBottomPadding
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "manhwa_series_header") {
                ManhwaSeriesHeroSection(
                    item = effectiveSeriesItem,
                    details = details,
                    isLoading = isLoading,
                    isBetaTest = isBetaTest,
                    isSynopsisExpanded = isSynopsisExpanded,
                    onToggleSynopsis = { isSynopsisExpanded = !isSynopsisExpanded },
                    colors = settingsColors,
                    accent = accent
                )
            }

            if (ascendingChapters.isNotEmpty()) {
                item(key = "manhwa_series_actions_bar") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val firstChapter = ascendingChapters.first()
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(CircleShape)
                                .background(settingsColors.primaryButtonBg)
                                .clickable(role = Role.Button) {
                                    viewModel.openManhwaReader(
                                        series = effectiveSeriesItem,
                                        chapter = firstChapter,
                                        chapters = ascendingChapters
                                    )
                                }
                                .testTag("manhwa_series_read_first_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 16.dp)
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.BOOK_OPEN),
                                    contentDescription = null,
                                    tint = settingsColors.primaryButtonText,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Start Reading",
                                    color = settingsColors.primaryButtonText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (missingChapters.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .clip(CircleShape)
                                    .background(settingsColors.buttonContainer)
                                    .clickable(role = Role.Button) {
                                        val queued = viewModel.downloadManhwaChapters(
                                            series = effectiveSeriesItem,
                                            chapters = missingChapters
                                        )
                                        Toast.makeText(
                                            context,
                                            if (queued > 0) "Queued $queued chapter${if (queued == 1) "" else "s"}" else "Chapters already queued",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    .testTag("manhwa_series_download_all_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(horizontal = 16.dp)
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.DOWNLOAD),
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = if (missingChapters.size == ascendingChapters.size) {
                                            "Download All"
                                        } else {
                                            "Queue (${missingChapters.size})"
                                        },
                                        color = settingsColors.textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (isLoading && ascendingChapters.isEmpty()) {
                item(key = "manhwa_series_chapters_loading") {
                    GroupedCard(colors = settingsColors) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                color = accent,
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp
                            )
                            Text(
                                text = "Loading chapters...",
                                color = settingsColors.textSecondary,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            } else if (errorMessage != null && ascendingChapters.isEmpty()) {
                item(key = "manhwa_series_error_card") {
                    GroupedCard(colors = settingsColors) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.NO_SIGNAL),
                                contentDescription = null,
                                tint = settingsColors.textSecondary,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = errorMessage ?: "Unable to load chapters",
                                color = settingsColors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            val isCfError = ManhwaReadScraper.isCloudflareErrorMessage(errorMessage)
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = { reloadTrigger++ },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isCfError) settingsColors.buttonContainer else settingsColors.primaryButtonBg,
                                        contentColor = if (isCfError) settingsColors.textPrimary else settingsColors.primaryButtonText
                                    ),
                                    modifier = Modifier.testTag("manhwa_series_retry_button")
                                ) {
                                    Text("Retry", fontWeight = FontWeight.Bold)
                                }
                                if (isCfError) {
                                    Button(
                                        onClick = { showVerifySheet = true },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = accent,
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier.testTag("manhwa_series_verify_site_button")
                                    ) {
                                        Text("Verify Site", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (displayedChapters.isNotEmpty()) {
                item(key = "manhwa_series_chapters_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsSectionHeader(
                            text = "Chapters (${displayedChapters.size})"
                        )

                        Box(
                            modifier = Modifier
                                .height(36.dp)
                                .clip(CircleShape)
                                .background(settingsColors.buttonContainer)
                                .clickable(role = Role.Button) { newestFirst = !newestFirst }
                                .padding(horizontal = 12.dp)
                                .testTag("manhwa_series_sort_chapters_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = appIcon(if (newestFirst) AppIconRole.SORT_DESC else AppIconRole.SORT_ASC),
                                    contentDescription = null,
                                    tint = settingsColors.textPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = if (newestFirst) "Newest" else "Oldest",
                                    color = settingsColors.textPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                itemsIndexed(
                    items = displayedChapters,
                    key = { _, chap -> chap.chapterUrl }
                ) { index, chapter ->
                    val dlState = seriesDownloadsMap[chapter.chapterUrl.trim().trimEnd('/').lowercase()]
                    val isFirst = index == 0
                    val isLast = index == displayedChapters.lastIndex
                    val topCorner = if (isFirst) 18.dp else 0.dp
                    val bottomCorner = if (isLast) 18.dp else 0.dp
                    val cardShape = RoundedCornerShape(
                        topStart = topCorner,
                        topEnd = topCorner,
                        bottomStart = bottomCorner,
                        bottomEnd = bottomCorner
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(settingsColors.cardContainer)
                    ) {
                        ManhwaChapterRow(
                            chapter = chapter,
                            download = dlState,
                            colors = settingsColors,
                            accent = accent,
                            onRowClick = {
                                viewModel.openManhwaReader(
                                    series = effectiveSeriesItem,
                                    chapter = chapter,
                                    chapters = ascendingChapters
                                )
                            },
                            onDownloadActionClick = {
                                when (dlState?.status) {
                                    null -> {
                                        viewModel.downloadManhwaChapter(effectiveSeriesItem, chapter)
                                        Toast.makeText(context, "Queued ${chapter.title}", Toast.LENGTH_SHORT).show()
                                    }
                                    ManhwaChapterDownloadStatus.QUEUED,
                                    ManhwaChapterDownloadStatus.FETCHING_PAGES,
                                    ManhwaChapterDownloadStatus.DOWNLOADING -> {
                                        viewModel.pauseManhwaChapterDownload(dlState.id)
                                    }
                                    ManhwaChapterDownloadStatus.PAUSED,
                                    ManhwaChapterDownloadStatus.FAILED -> {
                                        viewModel.resumeManhwaChapterDownload(dlState.id)
                                    }
                                    ManhwaChapterDownloadStatus.COMPLETED -> {
                                        viewModel.openManhwaReader(
                                            series = effectiveSeriesItem,
                                            chapter = chapter,
                                            chapters = ascendingChapters
                                        )
                                    }
                                }
                            }
                        )
                        if (!isLast) {
                            SettingsDivider(colors = settingsColors)
                        }
                    }
                }
            }
        }
    }

    if (showVerifySheet) {
        ManhwaCloudflareVerifySheet(
            targetUrl = effectiveSeriesItem.seriesUrl,
            order = null,
            onVerified = {
                showVerifySheet = false
                reloadTrigger++
            },
            onDismissRequest = { showVerifySheet = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManhwaSeriesHeroSection(
    item: ManhwaMediaItem,
    details: ManhwaSeriesDetails?,
    isLoading: Boolean,
    isBetaTest: Boolean,
    isSynopsisExpanded: Boolean,
    onToggleSynopsis: () -> Unit,
    colors: SettingsColors,
    accent: Color
) {
    val context = LocalContext.current

    GroupedCard(
        colors = colors,
        contentPadding = PaddingValues(14.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .width(108.dp)
                        .aspectRatio(MANHWA_POSTER_ASPECT_RATIO)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.buttonContainer),
                    contentAlignment = Alignment.Center
                ) {
                    if (item.posterUrl.isNotBlank()) {
                        val req = remember(item.posterUrl, context) {
                            ImageRequest.Builder(context)
                                .data(item.posterUrl)
                                .addHeader("Referer", "${ManhwaReadScraper.BASE_URL}/")
                                .size(480, 720)
                                .crossfade(true)
                                .build()
                        }
                        AsyncImage(
                            model = req,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .privacyImageBlur(isBetaTest)
                        )
                    } else {
                        Icon(
                            imageVector = appIcon(AppIconRole.BOOK_OPEN),
                            contentDescription = item.title,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = item.title,
                        color = colors.textPrimary,
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    val alt = details?.alternativeTitles?.trim().orEmpty()
                    if (alt.isNotEmpty()) {
                        Text(
                            text = alt,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    val authors = details?.authors.orEmpty().joinToString(", ")
                    if (authors.isNotBlank()) {
                        Text(
                            text = "Author: $authors",
                            color = colors.textSecondary,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val status = details?.status?.trim().orEmpty()
                        if (status.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(accent.copy(alpha = 0.16f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = status,
                                    color = accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }

                        val rating = (details?.rating ?: item.rating).trim()
                        if (rating.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.buttonContainer)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.STAR, isActive = true),
                                        contentDescription = "Rating",
                                        tint = accent,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = rating,
                                        color = colors.textPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val genres = details?.genres.orEmpty()
            if (genres.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    genres.take(10).forEach { genre ->
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.buttonContainer)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = genre,
                                color = colors.textSecondary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            val synopsis = details?.description?.trim().orEmpty()
            if (synopsis.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onToggleSynopsis() }
                        .animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = synopsis,
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        maxLines = if (isSynopsisExpanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (synopsis.length > 130) {
                        Text(
                            text = if (isSynopsisExpanded) "Show less" else "Read more",
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .sharedShimmerBackground()
                )
            }
        }
    }
}

@Composable
private fun ManhwaChapterRow(
    chapter: ManhwaChapterItem,
    download: ManhwaChapterDownload?,
    colors: SettingsColors,
    accent: Color,
    onRowClick: () -> Unit,
    onDownloadActionClick: () -> Unit
) {
    val isCompletedOffline = download?.status == ManhwaChapterDownloadStatus.COMPLETED &&
        download.localPagePaths.any { File(it).exists() }

    val subtitleText = remember(chapter.releaseDate, download) {
        when (download?.status) {
            ManhwaChapterDownloadStatus.COMPLETED -> {
                val pagesLabel = "${download.localPagePaths.size} pages • Offline"
                if (chapter.releaseDate.isNotBlank()) "${chapter.releaseDate} • $pagesLabel" else pagesLabel
            }
            ManhwaChapterDownloadStatus.DOWNLOADING -> {
                if (download.totalPages > 0) {
                    "Downloading ${download.downloadedPages}/${download.totalPages} pages"
                } else {
                    "Downloading pages..."
                }
            }
            ManhwaChapterDownloadStatus.FETCHING_PAGES -> "Resolving chapter pages..."
            ManhwaChapterDownloadStatus.QUEUED -> "Queued for download"
            ManhwaChapterDownloadStatus.PAUSED -> "Paused (${download.downloadedPages}/${download.totalPages.coerceAtLeast(1)})"
            ManhwaChapterDownloadStatus.FAILED -> download.errorMessage ?: "Download failed • Tap to retry"
            else -> chapter.releaseDate
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onRowClick)
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
            .testTag("manhwa_chapter_row_${chapter.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = chapter.title,
                color = colors.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitleText.isNotBlank()) {
                Text(
                    text = subtitleText,
                    color = when {
                        isCompletedOffline -> accent
                        download?.status == ManhwaChapterDownloadStatus.FAILED -> colors.danger
                        else -> colors.textSecondary
                    },
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        ManhwaChapterStatusActionButton(
            download = download,
            isCompletedOffline = isCompletedOffline,
            colors = colors,
            accent = accent,
            onClick = onDownloadActionClick,
            modifier = Modifier.testTag("manhwa_chapter_dl_btn_${chapter.id}")
        )
    }
}

@Composable
internal fun ManhwaChapterStatusActionButton(
    download: ManhwaChapterDownload?,
    isCompletedOffline: Boolean,
    colors: SettingsColors,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val status = download?.status
    val progress = download?.progressFraction ?: 0f

    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (download != null && status != ManhwaChapterDownloadStatus.COMPLETED) {
            Canvas(modifier = Modifier.size(34.dp)) {
                val strokePx = 2.dp.toPx()
                val inset = strokePx / 2f
                val arcSize = Size(size.minDimension - strokePx, size.minDimension - strokePx)
                drawCircle(
                    color = colors.buttonContainer,
                    radius = (size.minDimension / 2f) - inset,
                    center = Offset(size.width / 2f, size.height / 2f)
                )
                drawArc(
                    color = colors.divider,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
                if (progress > 0.01f) {
                    drawArc(
                        color = if (status == ManhwaChapterDownloadStatus.FAILED) colors.danger else accent,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round)
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        if (isCompletedOffline) accent.copy(alpha = 0.16f) else colors.buttonContainer
                    )
            )
        }

        AnimatedContent(
            targetState = status,
            transitionSpec = {
                AppMotion.defaultScaleFadeIn(0.85f) togetherWith AppMotion.defaultScaleFadeOut(0.85f)
            },
            label = "manhwa_chap_dl_icon"
        ) { targetStatus ->
            when {
                isCompletedOffline || targetStatus == ManhwaChapterDownloadStatus.COMPLETED -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.CHECK_CIRCLE, isActive = true),
                        contentDescription = "Read Offline",
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
                targetStatus == ManhwaChapterDownloadStatus.DOWNLOADING ||
                    targetStatus == ManhwaChapterDownloadStatus.FETCHING_PAGES ||
                    targetStatus == ManhwaChapterDownloadStatus.QUEUED -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.PAUSE),
                        contentDescription = "Pause Download",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                }
                targetStatus == ManhwaChapterDownloadStatus.PAUSED -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.PLAY, isActive = true),
                        contentDescription = "Resume Download",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                }
                targetStatus == ManhwaChapterDownloadStatus.FAILED -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.REFRESH),
                        contentDescription = "Retry Download",
                        tint = colors.danger,
                        modifier = Modifier.size(15.dp)
                    )
                }
                else -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.DOWNLOAD),
                        contentDescription = "Download Chapter",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
