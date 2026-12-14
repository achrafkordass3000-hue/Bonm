package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.GroupedCard
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsExpandableVisibility
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.handleScreenBack
import com.example.ui.components.rememberRestorableLazyListState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import com.example.util.CloudBackupCodec
import java.io.File

enum class ManhwaDownloadSortOption(
    val displayName: String,
    val iconRole: AppIconRole
) {
    QUEUE_ACTIVE_FIRST("Active & Queue First", AppIconRole.DOWNLOAD),
    COMPLETED_ONLY("Completed Only", AppIconRole.CHECK_CIRCLE),
    ACTIVE_ONLY("Active & Queued", AppIconRole.REFRESH),
    TITLE_AZ("Series (A - Z)", AppIconRole.SORT),
    RECENTLY_ADDED("Recently Added", AppIconRole.HISTORY)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManhwaDownloadsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val isBetaTest = LocalBetaTestPrivacy.current

    val allDownloads by viewModel.manhwaDownloads.collectAsStateWithLifecycle()

    var currentSort by rememberSaveable { mutableStateOf(ManhwaDownloadSortOption.QUEUE_ACTIVE_FIRST) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(searchQuery.isNotEmpty()) }
    var showSortSheet by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<ManhwaChapterDownload?>(null) }

    val totalOfflineBytes = remember(allDownloads) {
        allDownloads.sumOf { it.downloadedBytes.coerceAtLeast(0L) }
    }
    val completedCount = remember(allDownloads) {
        allDownloads.count { it.status == ManhwaChapterDownloadStatus.COMPLETED }
    }

    val headerSubtitle = remember(allDownloads.size, totalOfflineBytes) {
        val countLabel = "${allDownloads.size} ${if (allDownloads.size == 1) "chapter" else "chapters"}"
        if (totalOfflineBytes > 0L) {
            "$countLabel • ${CloudBackupCodec.formatByteSize(totalOfflineBytes)}"
        } else {
            countLabel
        }
    }

    val visibleDownloads = remember(allDownloads, searchQuery, currentSort) {
        val q = searchQuery.trim().lowercase()
        val searched = if (q.isEmpty()) {
            allDownloads
        } else {
            allDownloads.filter {
                it.seriesTitle.lowercase().contains(q) || it.chapterTitle.lowercase().contains(q)
            }
        }
        when (currentSort) {
            ManhwaDownloadSortOption.QUEUE_ACTIVE_FIRST -> {
                searched.sortedWith(
                    compareBy<ManhwaChapterDownload> { dl ->
                        when (dl.status) {
                            ManhwaChapterDownloadStatus.DOWNLOADING,
                            ManhwaChapterDownloadStatus.FETCHING_PAGES -> 0
                            ManhwaChapterDownloadStatus.QUEUED -> 1
                            ManhwaChapterDownloadStatus.PAUSED -> 2
                            ManhwaChapterDownloadStatus.FAILED -> 3
                            ManhwaChapterDownloadStatus.COMPLETED -> 4
                            else -> 5
                        }
                    }.thenByDescending { it.updatedAt }
                )
            }
            ManhwaDownloadSortOption.COMPLETED_ONLY ->
                searched.filter { it.status == ManhwaChapterDownloadStatus.COMPLETED }
                    .sortedByDescending { it.completedAt }
            ManhwaDownloadSortOption.ACTIVE_ONLY ->
                searched.filter { it.status != ManhwaChapterDownloadStatus.COMPLETED }
                    .sortedByDescending { it.updatedAt }
            ManhwaDownloadSortOption.TITLE_AZ ->
                searched.sortedWith(
                    compareBy<ManhwaChapterDownload> { it.seriesTitle.lowercase() }
                        .thenBy { it.chapterNumber }
                )
            ManhwaDownloadSortOption.RECENTLY_ADDED ->
                searched.sortedByDescending { it.createdAt }
        }
    }

    val activeItems = remember(visibleDownloads) {
        visibleDownloads.filter { it.status != ManhwaChapterDownloadStatus.COMPLETED }
    }
    val completedItems = remember(visibleDownloads) {
        visibleDownloads.filter { it.status == ManhwaChapterDownloadStatus.COMPLETED }
    }

    val scrollKey = remember(currentSort) { "manhwa_downloads_${currentSort.name}" }
    val listState = rememberRestorableLazyListState(
        scrollKey = scrollKey,
        viewModel = viewModel,
        itemCount = visibleDownloads.size,
        isSearchActive = searchQuery.isNotBlank(),
        resetKey = currentSort
    )

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    SafeScreenBackHandler {
        handleScreenBack(
            isSearchExpanded = isSearchExpanded,
            searchQuery = searchQuery,
            onClearSearch = { searchQuery = "" },
            onCollapseSearch = {
                isSearchExpanded = false
                focusManager.clearFocus()
            },
            clearSearchOnHeaderBack = false,
            onExitScreen = onBack
        )
    }

    val openDownloadedChapter = { dl: ManhwaChapterDownload ->
        val siblingChapters = allDownloads
            .filter { it.seriesId == dl.seriesId }
            .map { it.toChapterItem() }
            .sortedBy { it.chapterNumber }
        viewModel.openManhwaReader(
            series = dl.toSeriesItem(),
            chapter = dl.toChapterItem(),
            chapters = siblingChapters.ifEmpty { listOf(dl.toChapterItem()) }
        )
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("manhwa_downloads_screen"),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            KanimeSettingsTopBar(
                title = "Manhwa Downloads",
                subtitle = headerSubtitle,
                statusBarTopPadding = statusBarTopPadding,
                isSortActive = currentSort != ManhwaDownloadSortOption.QUEUE_ACTIVE_FIRST,
                isSearchExpanded = isSearchExpanded,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onBack = {
                    handleScreenBack(
                        isSearchExpanded = isSearchExpanded,
                        searchQuery = searchQuery,
                        onClearSearch = { searchQuery = "" },
                        onCollapseSearch = {
                            isSearchExpanded = false
                            focusManager.clearFocus()
                        },
                        clearSearchOnHeaderBack = true,
                        onExitScreen = onBack
                    )
                },
                onOpenSort = { showSortSheet = true },
                onToggleSearch = {
                    if (isSearchExpanded) {
                        isSearchExpanded = false
                        searchQuery = ""
                        focusManager.clearFocus()
                    } else {
                        isSearchExpanded = true
                    }
                },
                searchPlaceholder = "Search downloaded chapters...",
                sortButtonTestTag = "manhwa_downloads_sort_button",
                searchButtonTestTag = "manhwa_downloads_search_button",
                searchInputTestTag = "manhwa_downloads_search_input",
                clearSearchTestTag = "manhwa_downloads_search_clear",
                colors = settingsColors,
                accent = accent
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {
            SettingsExpandableVisibility(
                visible = completedCount > 0,
                label = "manhwa_downloads_clear_bar"
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = SettingsTokens.PageGutter,
                            end = SettingsTokens.PageGutter,
                            top = 2.dp,
                            bottom = 10.dp
                        ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(CircleShape)
                            .background(settingsColors.danger.copy(alpha = if (settingsColors.isLight) 0.11f else 0.15f))
                            .clickable(role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.clearCompletedManhwaDownloads()
                                Toast.makeText(context, "Cleared completed chapters", Toast.LENGTH_SHORT).show()
                            }
                            .testTag("manhwa_downloads_clear_done_chip"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 14.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.DELETE),
                                contentDescription = "Clear Done",
                                tint = settingsColors.danger,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Clear Done ($completedCount)",
                                color = settingsColors.danger,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (visibleDownloads.isEmpty()) {
                DirectoryEmptyStateCard(
                    icon = appIcon(AppIconRole.DOWNLOAD),
                    title = if (allDownloads.isEmpty()) "No Chapter Downloads Yet" else "No Matching Chapters",
                    subtitle = if (allDownloads.isEmpty()) {
                        "Open any Manhwa series and tap the download button next to a chapter—or tap Download All—to read offline."
                    } else if (searchQuery.isNotBlank()) {
                        "No chapters matched \"$searchQuery\"."
                    } else {
                        "No chapters found under ${currentSort.displayName}."
                    },
                    actionLabel = if (allDownloads.isNotEmpty()) "Reset Filter" else null,
                    onActionClick = if (allDownloads.isNotEmpty()) {
                        {
                            searchQuery = ""
                            currentSort = ManhwaDownloadSortOption.QUEUE_ACTIVE_FIRST
                        }
                    } else {
                        null
                    },
                    actionTestTag = if (allDownloads.isNotEmpty()) "manhwa_downloads_reset_filter_button" else null,
                    colors = settingsColors,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("manhwa_downloads_empty_card")
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("manhwa_downloads_list"),
                    contentPadding = PaddingValues(
                        start = SettingsTokens.PageGutter,
                        end = SettingsTokens.PageGutter,
                        top = 6.dp,
                        bottom = 32.dp + navBottomPadding
                    ),
                    verticalArrangement = Arrangement.Top
                ) {
                    if (currentSort == ManhwaDownloadSortOption.QUEUE_ACTIVE_FIRST) {
                        if (activeItems.isNotEmpty()) {
                            item(key = "manhwa_dl_active_header") {
                                SettingsSectionHeader(text = "Active & Queue (${activeItems.size})")
                            }
                            itemsIndexed(
                                items = activeItems,
                                key = { _, dl -> dl.id }
                            ) { idx, dl ->
                                ManhwaDownloadRow(
                                    download = dl,
                                    isFirst = idx == 0,
                                    isLast = idx == activeItems.lastIndex,
                                    isBetaTest = isBetaTest,
                                    colors = settingsColors,
                                    accent = accent,
                                    onCardClick = {
                                        if (dl.status == ManhwaChapterDownloadStatus.COMPLETED) {
                                            openDownloadedChapter(dl)
                                        } else {
                                            actionTarget = dl
                                        }
                                    },
                                    onCardLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        actionTarget = dl
                                    },
                                    onCircleClick = {
                                        when (dl.status) {
                                            ManhwaChapterDownloadStatus.QUEUED,
                                            ManhwaChapterDownloadStatus.FETCHING_PAGES,
                                            ManhwaChapterDownloadStatus.DOWNLOADING ->
                                                viewModel.pauseManhwaChapterDownload(dl.id)
                                            ManhwaChapterDownloadStatus.PAUSED,
                                            ManhwaChapterDownloadStatus.FAILED ->
                                                viewModel.resumeManhwaChapterDownload(dl.id)
                                            ManhwaChapterDownloadStatus.COMPLETED ->
                                                openDownloadedChapter(dl)
                                        }
                                    }
                                )
                            }
                        }

                        if (completedItems.isNotEmpty()) {
                            if (activeItems.isNotEmpty()) {
                                item(key = "manhwa_dl_spacer") {
                                    Spacer(modifier = Modifier.height(SettingsTokens.GroupSpacing))
                                }
                            }
                            item(key = "manhwa_dl_completed_header") {
                                SettingsSectionHeader(text = "Offline Ready (${completedItems.size})")
                            }
                            itemsIndexed(
                                items = completedItems,
                                key = { _, dl -> dl.id }
                            ) { idx, dl ->
                                ManhwaDownloadRow(
                                    download = dl,
                                    isFirst = idx == 0,
                                    isLast = idx == completedItems.lastIndex,
                                    isBetaTest = isBetaTest,
                                    colors = settingsColors,
                                    accent = accent,
                                    onCardClick = { openDownloadedChapter(dl) },
                                    onCardLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        actionTarget = dl
                                    },
                                    onCircleClick = { openDownloadedChapter(dl) }
                                )
                            }
                        }
                    } else {
                        item(key = "manhwa_dl_sorted_header") {
                            SettingsSectionHeader(text = "${currentSort.displayName} (${visibleDownloads.size})")
                        }
                        itemsIndexed(
                            items = visibleDownloads,
                            key = { _, dl -> dl.id }
                        ) { idx, dl ->
                            ManhwaDownloadRow(
                                download = dl,
                                isFirst = idx == 0,
                                isLast = idx == visibleDownloads.lastIndex,
                                isBetaTest = isBetaTest,
                                colors = settingsColors,
                                accent = accent,
                                onCardClick = {
                                    if (dl.status == ManhwaChapterDownloadStatus.COMPLETED) {
                                        openDownloadedChapter(dl)
                                    } else {
                                        actionTarget = dl
                                    }
                                },
                                onCardLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    actionTarget = dl
                                },
                                onCircleClick = {
                                    when (dl.status) {
                                        ManhwaChapterDownloadStatus.QUEUED,
                                        ManhwaChapterDownloadStatus.FETCHING_PAGES,
                                        ManhwaChapterDownloadStatus.DOWNLOADING ->
                                            viewModel.pauseManhwaChapterDownload(dl.id)
                                        ManhwaChapterDownloadStatus.PAUSED,
                                        ManhwaChapterDownloadStatus.FAILED ->
                                            viewModel.resumeManhwaChapterDownload(dl.id)
                                        ManhwaChapterDownloadStatus.COMPLETED ->
                                            openDownloadedChapter(dl)
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSortSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        SettingsModalBottomSheet(
            title = "Filter & Sort Downloads",
            onDismissRequest = { showSortSheet = false },
            sheetState = sheetState,
            colors = settingsColors,
            modifier = Modifier.testTag("manhwa_downloads_sort_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                GroupedCard(colors = settingsColors) {
                    ManhwaDownloadSortOption.entries.forEachIndexed { index, option ->
                        if (index > 0) {
                            SettingsDivider(colors = settingsColors)
                        }
                        SettingsBottomSheetOptionRow(
                            title = option.displayName,
                            iconRole = option.iconRole,
                            selected = currentSort == option,
                            colors = settingsColors,
                            modifier = Modifier.testTag("manhwa_downloads_sort_option_${option.name.lowercase()}"),
                            onClick = {
                                showSortSheet = false
                                currentSort = option
                            }
                        )
                    }
                }
            }
        }
    }

    actionTarget?.let { target ->
        val latest = allDownloads.firstOrNull { it.id == target.id }
        if (latest == null) {
            LaunchedEffect(target.id) { actionTarget = null }
        } else {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            SettingsModalBottomSheet(
                title = latest.chapterTitle,
                subtitle = latest.seriesTitle,
                onDismissRequest = { actionTarget = null },
                sheetState = sheetState,
                colors = settingsColors,
                modifier = Modifier.testTag("manhwa_download_actions_sheet")
            ) {
                if (latest.status == ManhwaChapterDownloadStatus.FAILED && !latest.errorMessage.isNullOrBlank()) {
                    GroupedCard(colors = settingsColors) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "Failure Reason",
                                color = settingsColors.danger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = latest.errorMessage,
                                color = settingsColors.textPrimary,
                                fontSize = 13.sp
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                GroupedCard(colors = settingsColors) {
                    var hasPrev = false
                    if (latest.status == ManhwaChapterDownloadStatus.COMPLETED) {
                        SettingsBottomSheetOptionRow(
                            title = "Read Offline",
                            iconRole = AppIconRole.BOOK_OPEN,
                            selected = true,
                            colors = settingsColors,
                            onClick = {
                                actionTarget = null
                                openDownloadedChapter(latest)
                            },
                            modifier = Modifier.testTag("manhwa_dl_sheet_read_offline")
                        )
                        hasPrev = true
                    }

                    if (ManhwaChapterDownloadStatus.isPendingOrActive(latest.status)) {
                        if (hasPrev) SettingsDivider(colors = settingsColors)
                        SettingsBottomSheetOptionRow(
                            title = "Pause Download",
                            iconRole = AppIconRole.PAUSE,
                            colors = settingsColors,
                            onClick = {
                                actionTarget = null
                                viewModel.pauseManhwaChapterDownload(latest.id)
                            }
                        )
                        hasPrev = true
                    }

                    if (latest.status == ManhwaChapterDownloadStatus.PAUSED ||
                        latest.status == ManhwaChapterDownloadStatus.FAILED
                    ) {
                        if (hasPrev) SettingsDivider(colors = settingsColors)
                        SettingsBottomSheetOptionRow(
                            title = if (latest.status == ManhwaChapterDownloadStatus.FAILED) "Retry Download" else "Resume Download",
                            iconRole = if (latest.status == ManhwaChapterDownloadStatus.FAILED) AppIconRole.REFRESH else AppIconRole.PLAY,
                            selected = true,
                            colors = settingsColors,
                            onClick = {
                                actionTarget = null
                                viewModel.resumeManhwaChapterDownload(latest.id)
                            }
                        )
                        hasPrev = true
                    }

                    if (hasPrev) SettingsDivider(colors = settingsColors)
                    SettingsBottomSheetOptionRow(
                        title = "Open Series Page",
                        iconRole = AppIconRole.CHEVRON_FORWARD,
                        showChevron = true,
                        colors = settingsColors,
                        onClick = {
                            actionTarget = null
                            viewModel.openManhwaSeries(latest.toSeriesItem())
                        }
                    )

                    SettingsDivider(colors = settingsColors)
                    SettingsBottomSheetOptionRow(
                        title = "Delete Chapter",
                        iconRole = AppIconRole.DELETE,
                        danger = true,
                        colors = settingsColors,
                        onClick = {
                            actionTarget = null
                            viewModel.deleteManhwaChapterDownload(latest.id)
                        },
                        modifier = Modifier.testTag("manhwa_dl_sheet_delete")
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ManhwaDownloadRow(
    download: ManhwaChapterDownload,
    isFirst: Boolean,
    isLast: Boolean,
    isBetaTest: Boolean,
    colors: SettingsColors,
    accent: Color,
    onCardClick: () -> Unit,
    onCardLongClick: () -> Unit,
    onCircleClick: () -> Unit
) {
    val context = LocalContext.current
    val topCorner = if (isFirst) 18.dp else 0.dp
    val bottomCorner = if (isLast) 18.dp else 0.dp
    val shape = RoundedCornerShape(
        topStart = topCorner,
        topEnd = topCorner,
        bottomStart = bottomCorner,
        bottomEnd = bottomCorner
    )

    val coverModel: Any? = remember(download.localCoverPath, download.coverUrl) {
        val localFile = download.localCoverPath.takeIf { it.isNotBlank() }?.let { File(it) }
        when {
            localFile != null && localFile.exists() -> localFile
            download.coverUrl.isNotBlank() -> download.coverUrl
            else -> null
        }
    }

    val statusLine = remember(download) {
        when (download.status) {
            ManhwaChapterDownloadStatus.COMPLETED -> {
                val pages = "${download.localPagePaths.size} pages"
                val sizeStr = CloudBackupCodec.formatByteSize(download.downloadedBytes)
                "$pages • $sizeStr"
            }
            ManhwaChapterDownloadStatus.DOWNLOADING -> {
                val progress = if (download.totalPages > 0) {
                    "${download.downloadedPages}/${download.totalPages} pages"
                } else {
                    "Downloading pages..."
                }
                if (download.downloadedBytes > 0L) {
                    "$progress • ${CloudBackupCodec.formatByteSize(download.downloadedBytes)}"
                } else {
                    progress
                }
            }
            ManhwaChapterDownloadStatus.FETCHING_PAGES -> "Fetching chapter images..."
            ManhwaChapterDownloadStatus.QUEUED -> "Queued • Waiting"
            ManhwaChapterDownloadStatus.PAUSED -> "Paused • ${download.downloadedPages}/${download.totalPages.coerceAtLeast(1)} pages"
            ManhwaChapterDownloadStatus.FAILED -> download.errorMessage?.takeIf { it.isNotBlank() } ?: "Failed • Tap to retry"
            else -> download.status
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.cardContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onCardClick,
                    onLongClick = onCardLongClick
                )
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .testTag("manhwa_download_row_${download.id}"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(50.dp)
                    .aspectRatio(MANHWA_POSTER_ASPECT_RATIO)
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.buttonContainer),
                contentAlignment = Alignment.Center
            ) {
                if (coverModel != null) {
                    val req = remember(coverModel, context) {
                        ImageRequest.Builder(context)
                            .data(coverModel)
                            .size(180, 270)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = req,
                        contentDescription = download.seriesTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .privacyImageBlur(isBetaTest)
                    )
                } else {
                    Icon(
                        imageVector = appIcon(AppIconRole.BOOK_OPEN),
                        contentDescription = download.seriesTitle,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = download.seriesTitle,
                    color = colors.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = download.chapterTitle,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusLine,
                    color = when (download.status) {
                        ManhwaChapterDownloadStatus.FAILED -> colors.danger
                        ManhwaChapterDownloadStatus.COMPLETED -> accent
                        else -> colors.textSecondary.copy(alpha = 0.85f)
                    },
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            ManhwaChapterStatusActionButton(
                download = download,
                isCompletedOffline = download.status == ManhwaChapterDownloadStatus.COMPLETED,
                colors = colors,
                accent = accent,
                onClick = onCircleClick,
                modifier = Modifier.testTag("manhwa_download_action_${download.id}")
            )
        }

        if (!isLast) {
            SettingsDivider(colors = colors)
        }
    }
}
