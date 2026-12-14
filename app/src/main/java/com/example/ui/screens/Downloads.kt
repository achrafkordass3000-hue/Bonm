package com.example.ui.screens

import android.content.Context
import android.media.MediaMetadataRetriever
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import com.example.ui.components.AppMotion
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.entity.DownloadEntity
import com.example.data.local.entity.DownloadSourceType
import com.example.data.local.entity.DownloadStatus
import com.example.data.local.entity.defaultStudioLogoConfigFor
import com.example.data.local.entity.normalizeStudioConfigKey
import com.example.data.local.entity.toStashScene
import com.example.downloads.DownloadDurationCache
import com.example.downloads.DownloadStorage
import com.example.network.HosterSourceInspector
import com.example.network.PornhubScraper
import com.example.network.StashDbApiService
import com.example.network.StashScene
import com.example.network.XhamsterCatalogScraper
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.GroupedCard
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsExpandableVisibility
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.TopheadInlineSearchFocusEffect
import com.example.ui.components.TopheadInlineSearchRow
import com.example.ui.components.rememberSettingsColors
import com.example.ui.components.topheadInlineSearchTransitionSpec
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLDecoder
import java.util.Locale

enum class DownloadSortOption(
    val displayName: String,
    val subtitle: String
) {
    QUEUE_ACTIVE_FIRST("Queue & Active First", "Active download and sequential queue first"),
    RECENTLY_ADDED("Recently Added", "Newest added downloads first"),
    RECENTLY_COMPLETED("Recently Completed", "Most recently finished scenes first"),
    FILE_SIZE_LARGEST("File Size (Largest)", "Largest offline files first"),
    TITLE_AZ("Title (A - Z)", "Alphabetical order from A to Z"),
    TITLE_ZA("Title (Z - A)", "Alphabetical order from Z to A"),
    COMPLETED_ONLY("Completed Only", "Show offline ready scenes only"),
    ACTIVE_AND_QUEUED("Active & Queued", "Show downloading, queued, and paused scenes"),
    JAV_ONLY("JAV Only", "Show JAVStash scenes only")
}

private data class PerformerDisplayInfo(
    val primaryName: String,
    val remainingCount: Int
)

private object DownloadsFilterEngine {
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]+")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val VR_TOKEN_REGEX = Regex(
        """(?i)(\bvr\b|vr180|vr360|virtualreality|\bsbs\b|sidebyside|3630p|4096p|5400p|2880p|3600p|2700p|3840x1920|4096x2048|5760x2880|7260x3630|7680x3840|8192x4096)"""
    )
    private val VR_RES_P_REGEX = Regex(
        """(?i)\b(5400|4320|4096|3840|3630|3600|3200|3000|2880|2700|2160|1920|1440|1080)\s*p\b"""
    )
    private val VR_RES_DIM_REGEX = Regex(
        """(?i)\b\d{4,5}\s*x\s*(5400|4320|4096|3840|3630|3600|3200|3000|2880|2700|2160|1920)\b"""
    )

    fun getCachedDurationSeconds(downloadId: String): Int? =
        DownloadDurationCache.getPositiveCachedOrNull(downloadId)

    fun getCachedDurationSeconds(context: Context, downloadId: String): Int? =
        DownloadDurationCache.getOrLoadPositive(context, downloadId)

    fun hasAttemptedDurationProbe(downloadId: String): Boolean =
        DownloadDurationCache.hasAttemptedProbe(downloadId)

    fun recordProbedDurationResult(downloadId: String, seconds: Int, context: Context? = null) {
        DownloadDurationCache.recordProbeResult(downloadId, seconds, context)
    }

    fun resolveDisplayTitle(item: DownloadEntity): String {
        val rawTitle = item.title.trim()
        return if (item.isJavStash) {
            val code = item.javCode?.trim()?.takeIf { it.isNotEmpty() }
                ?: StashDbApiService.extractJavCode(item.javCode, rawTitle)?.takeIf { it.isNotBlank() }
            when {
                !code.isNullOrBlank() && rawTitle.isNotEmpty() && !rawTitle.equals(code, ignoreCase = true) -> {
                    if (rawTitle.startsWith(code, ignoreCase = true)) {
                        rawTitle
                    } else {
                        "$code • $rawTitle"
                    }
                }
                !code.isNullOrBlank() -> code
                else -> rawTitle
            }
        } else {
            rawTitle
        }.ifBlank { "Untitled Scene" }
    }

    fun resolvePerformerDisplayInfo(
        item: DownloadEntity,
        parsedScene: StashScene? = runCatching { item.toStashScene() }.getOrNull()
    ): PerformerDisplayInfo {
        val femaleNames = parsedScene?.femalePerformers
            ?.map { it.name.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            .orEmpty()
        val allSceneNames = if (femaleNames.isNotEmpty()) {
            femaleNames
        } else {
            parsedScene?.allPerformers
                ?.map { it.name.trim() }
                ?.filter { it.isNotEmpty() }
                ?.distinct()
                .orEmpty()
        }
        val summaryNames = item.performersSummary
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

        val performers = if (allSceneNames.isNotEmpty()) allSceneNames else summaryNames
        if (performers.isNotEmpty()) {
            return PerformerDisplayInfo(
                primaryName = performers.first(),
                remainingCount = (performers.size - 1).coerceAtLeast(0)
            )
        }

        val fallbackStudio = item.studioName?.trim().orEmpty()
        return PerformerDisplayInfo(
            primaryName = fallbackStudio,
            remainingCount = 0
        )
    }

    /**
     * Enforces strict cover quality badge rules:
     * - Standard scenes: ONLY "1080p" or "2160p" (never 720p, HD, hoster names, or JAV).
     * - VR scenes: "<detected_res> VR" (e.g., "3630p VR", "4096p VR") from magnet/metadata, or "VR" if no resolution is detected.
     */
    fun resolveStrictCoverQualityBadge(
        item: DownloadEntity,
        parsedScene: StashScene? = runCatching { item.toStashScene() }.getOrNull()
    ): String? {
        val decodedDurable = runCatching {
            URLDecoder.decode(item.durableSourceUri, "UTF-8")
        }.getOrDefault(item.durableSourceUri)
        val decodedBackup = runCatching {
            URLDecoder.decode(item.backupSourceUri, "UTF-8")
        }.getOrDefault(item.backupSourceUri)

        val isSceneVr = parsedScene != null && StashDbApiService.isVrScene(parsedScene)

        val combinedSources = listOf(
            item.resolvedQualityLabel,
            item.preferredQuality,
            decodedDurable,
            decodedBackup,
            item.title
        ).joinToString(" ")

        val isVr = isSceneVr ||
            item.preferredQuality.contains("vr", ignoreCase = true) ||
            item.resolvedQualityLabel.contains("vr", ignoreCase = true) ||
            VR_TOKEN_REGEX.containsMatchIn(combinedSources)

        if (isVr) {
            val resNumber = VR_RES_P_REGEX.find(combinedSources)?.groupValues?.getOrNull(1)
                ?: VR_RES_DIM_REGEX.find(combinedSources)?.groupValues?.getOrNull(1)
            return if (!resNumber.isNullOrBlank()) {
                "${resNumber}p VR"
            } else {
                "VR"
            }
        }

        val lower = combinedSources.lowercase(Locale.US)
        return when {
            lower.contains("2160p") || lower.contains("2160") || lower.contains("4k") || lower.contains("uhd") -> "2160p"
            lower.contains("1080p") || lower.contains("1080") || lower.contains("fhd") || lower.contains("fullhd") -> "1080p"
            else -> null
        }
    }

    fun formatVideoDuration(totalSeconds: Int?): String {
        val secs = totalSeconds ?: return ""
        if (secs <= 0) return ""
        val hours = secs / 3600
        val minutes = (secs % 3600) / 60
        val seconds = secs % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private fun normalize(raw: String): String {
        return raw.lowercase(Locale.US)
            .replace(NON_ALNUM_REGEX, " ")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun statusRank(status: String): Int = when (status) {
        DownloadStatus.DOWNLOADING -> 0
        DownloadStatus.RESOLVING_DEBRID -> 1
        DownloadStatus.RESOLVING_SOURCE -> 2
        DownloadStatus.QUEUED -> 3
        DownloadStatus.PAUSED -> 4
        DownloadStatus.FAILED -> 5
        DownloadStatus.COMPLETED -> 6
        else -> 7
    }

    fun filterAndSort(
        items: List<DownloadEntity>,
        sortOption: DownloadSortOption,
        searchQuery: String
    ): List<DownloadEntity> {
        val baseFiltered = when (sortOption) {
            DownloadSortOption.COMPLETED_ONLY -> items.filter { it.status == DownloadStatus.COMPLETED }
            DownloadSortOption.ACTIVE_AND_QUEUED -> items.filter {
                DownloadStatus.isPendingOrActive(it.status) || it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED
            }
            DownloadSortOption.JAV_ONLY -> items.filter { it.isJavStash }
            else -> items
        }

        val normalizedQuery = if (searchQuery.isBlank()) "" else normalize(searchQuery)
        val searched = if (normalizedQuery.isEmpty()) {
            baseFiltered
        } else {
            val tokens = normalizedQuery.split(' ').filter { it.isNotBlank() }
            val compactQuery = normalizedQuery.replace(" ", "")
            baseFiltered.filter { item ->
                val haystack = normalize(
                    listOfNotNull(
                        item.title,
                        item.javCode,
                        item.studioName,
                        item.performersSummary,
                        item.resolvedQualityLabel,
                        item.status,
                        if (item.isJavStash) "jav javstash" else "stashdb"
                    ).joinToString(" ")
                )
                val compactHaystack = haystack.replace(" ", "")
                tokens.all { token -> haystack.contains(token) } || compactHaystack.contains(compactQuery)
            }
        }

        return when (sortOption) {
            DownloadSortOption.QUEUE_ACTIVE_FIRST,
            DownloadSortOption.ACTIVE_AND_QUEUED -> searched.sortedWith(
                compareBy<DownloadEntity> { statusRank(it.status) }
                    .thenBy { if (it.status == DownloadStatus.QUEUED) it.queueOrder else Long.MAX_VALUE }
                    .thenByDescending { if (it.status == DownloadStatus.COMPLETED) it.completedAt else it.createdAt }
            )

            DownloadSortOption.RECENTLY_ADDED,
            DownloadSortOption.JAV_ONLY -> searched.sortedByDescending { it.createdAt }

            DownloadSortOption.RECENTLY_COMPLETED,
            DownloadSortOption.COMPLETED_ONLY -> searched.sortedWith(
                compareByDescending<DownloadEntity> { it.status == DownloadStatus.COMPLETED }
                    .thenByDescending { if (it.completedAt > 0L) it.completedAt else it.updatedAt }
            )

            DownloadSortOption.FILE_SIZE_LARGEST -> searched.sortedWith(
                compareByDescending<DownloadEntity> { maxOf(it.totalBytes, it.downloadedBytes) }
                    .thenByDescending { it.createdAt }
            )

            DownloadSortOption.TITLE_AZ -> searched
                .map { it to normalize(resolveDisplayTitle(it)) }
                .sortedBy { it.second }
                .map { it.first }

            DownloadSortOption.TITLE_ZA -> searched
                .map { it to normalize(resolveDisplayTitle(it)) }
                .sortedByDescending { it.second }
                .map { it.first }
        }
    }
}

private data class DownloadsSummaryStats(
    val activeCount: Int,
    val queuedCount: Int,
    val pausedCount: Int,
    val completedCount: Int,
    val totalOfflineBytes: Long,
    val queueIndexById: Map<String, Int>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settingsColors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current

    val allDownloads by viewModel.allDownloads.collectAsStateWithLifecycle()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable { mutableStateOf(false) }
    var currentSort by rememberSaveable { mutableStateOf(DownloadSortOption.QUEUE_ACTIVE_FIRST) }
    var showSortSheet by remember { mutableStateOf(false) }
    var activeActionItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var pendingDeleteItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var showClearCompletedDialog by remember { mutableStateOf(false) }

    val visibleDownloads = remember(allDownloads, currentSort, searchQuery) {
        DownloadsFilterEngine.filterAndSort(
            items = allDownloads,
            sortOption = currentSort,
            searchQuery = searchQuery
        )
    }

    val summaryStats = remember(allDownloads) {
        var active = 0
        var queued = 0
        var paused = 0
        var completed = 0
        var offlineBytes = 0L
        val queuedItems = ArrayList<DownloadEntity>()

        for (item in allDownloads) {
            when (item.status) {
                DownloadStatus.COMPLETED -> {
                    completed++
                    offlineBytes += maxOf(item.totalBytes, item.downloadedBytes)
                }
                DownloadStatus.PAUSED -> {
                    paused++
                    offlineBytes += item.downloadedBytes
                }
                DownloadStatus.QUEUED -> {
                    queued++
                    offlineBytes += item.downloadedBytes
                    queuedItems.add(item)
                }
                else -> {
                    if (DownloadStatus.isInFlight(item.status)) {
                        active++
                    }
                    offlineBytes += item.downloadedBytes
                }
            }
        }

        val queueMap = if (queuedItems.isEmpty()) {
            emptyMap()
        } else {
            queuedItems.sortWith(compareBy<DownloadEntity> { it.queueOrder }.thenBy { it.createdAt })
            val map = HashMap<String, Int>(queuedItems.size)
            for (i in queuedItems.indices) {
                map[queuedItems[i].id] = i + 1
            }
            map
        }

        DownloadsSummaryStats(
            activeCount = active,
            queuedCount = queued,
            pausedCount = paused,
            completedCount = completed,
            totalOfflineBytes = offlineBytes,
            queueIndexById = queueMap
        )
    }

    val queueIndexById = summaryStats.queueIndexById
    val activeCount = summaryStats.activeCount
    val queuedCount = summaryStats.queuedCount
    val pausedCount = summaryStats.pausedCount
    val completedCount = summaryStats.completedCount
    val totalOfflineBytes = summaryStats.totalOfflineBytes

    val groupByStatus = currentSort == DownloadSortOption.QUEUE_ACTIVE_FIRST ||
        currentSort == DownloadSortOption.JAV_ONLY
    val (activeAndQueueItems, completedItems) = remember(visibleDownloads, groupByStatus) {
        if (!groupByStatus) {
            Pair<List<DownloadEntity>, List<DownloadEntity>>(emptyList(), emptyList())
        } else {
            val activeList = ArrayList<DownloadEntity>()
            val completedList = ArrayList<DownloadEntity>()
            for (item in visibleDownloads) {
                if (item.status == DownloadStatus.COMPLETED) {
                    completedList.add(item)
                } else {
                    activeList.add(item)
                }
            }
            Pair<List<DownloadEntity>, List<DownloadEntity>>(activeList, completedList)
        }
    }

    // Always display Private Storage with total formatted size below Downloads in the header
    val headerSubtitle = remember(totalOfflineBytes) {
        "Private Storage • ${DownloadStorage.formatBytes(totalOfflineBytes)}"
    }

    val hasActiveOrQueued = activeCount > 0 || queuedCount > 0
    val hasQueueToggleControl = hasActiveOrQueued || pausedCount > 0

    val scrollKey = "downloads_main_list"
    val listState = com.example.ui.components.rememberRestorableLazyListState(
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

    com.example.ui.components.SafeScreenBackHandler {
        com.example.ui.components.handleScreenBack(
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

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    val openOrManageItem: (DownloadEntity) -> Unit = { item ->
        if (item.status == DownloadStatus.COMPLETED) {
            viewModel.playDownloadedScene(item) {
                Toast.makeText(
                    context,
                    "Offline file missing — re-queueing download",
                    Toast.LENGTH_SHORT
                ).show()
                viewModel.retryDownload(item.id)
            }
        } else {
            activeActionItem = item
        }
    }

    val handleProgressCircleClick: (DownloadEntity) -> Unit = { item ->
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when (item.status) {
            DownloadStatus.COMPLETED -> {
                viewModel.playDownloadedScene(item) {
                    Toast.makeText(
                        context,
                        "Offline file missing — re-queueing download",
                        Toast.LENGTH_SHORT
                    ).show()
                    viewModel.retryDownload(item.id)
                }
            }
            DownloadStatus.DOWNLOADING,
            DownloadStatus.RESOLVING_SOURCE,
            DownloadStatus.RESOLVING_DEBRID,
            DownloadStatus.QUEUED -> {
                viewModel.pauseDownload(item.id)
            }
            DownloadStatus.PAUSED -> {
                viewModel.resumeDownload(item.id)
            }
            DownloadStatus.FAILED -> {
                viewModel.retryDownload(item.id)
            }
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("downloads_screen"),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            DownloadsSettingsTopBar(
                subtitle = headerSubtitle,
                statusBarTopPadding = statusBarTopPadding,
                showQueueToggle = hasQueueToggleControl,
                isPauseAllMode = hasActiveOrQueued,
                onToggleQueuePauseResume = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (hasActiveOrQueued) {
                        viewModel.pauseAllDownloads()
                    } else {
                        viewModel.resumeAllDownloads()
                    }
                },
                isSortActive = currentSort != DownloadSortOption.QUEUE_ACTIVE_FIRST,
                isSearchExpanded = isSearchExpanded,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                onBack = {
                    com.example.ui.components.handleScreenBack(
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

            // Quick-control strip for clearing completed downloads when present
            SettingsExpandableVisibility(
                visible = completedCount > 0,
                label = "downloads_quick_controls_bar"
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
                                showClearCompletedDialog = true
                            }
                            .testTag("downloads_clear_completed_chip"),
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
                DownloadsEmptyState(
                    hasAnyDownloads = allDownloads.isNotEmpty(),
                    searchQuery = searchQuery,
                    sortOption = currentSort,
                    colors = settingsColors,
                    onClearFilters = {
                        searchQuery = ""
                        currentSort = DownloadSortOption.QUEUE_ACTIVE_FIRST
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f)
                        .testTag("downloads_list"),
                    contentPadding = PaddingValues(
                        start = SettingsTokens.PageGutter,
                        end = SettingsTokens.PageGutter,
                        top = 6.dp,
                        bottom = 116.dp
                    ),
                    verticalArrangement = Arrangement.Top
                ) {
                    if (groupByStatus) {
                        if (activeAndQueueItems.isNotEmpty()) {
                            item(key = "downloads_section_active_header", contentType = "section_header") {
                                SettingsSectionHeader(
                                    text = "Active & Queue (${activeAndQueueItems.size})"
                                )
                            }
                            itemsIndexed(
                                items = activeAndQueueItems,
                                key = { _, item -> item.id },
                                contentType = { _, _ -> "download_row" }
                            ) { index, item ->
                                VirtualizedGroupedDownloadRow(
                                    item = item,
                                    isFirst = index == 0,
                                    isLast = index == activeAndQueueItems.lastIndex,
                                    queuePosition = queueIndexById[item.id],
                                    isBetaTest = isBetaTest,
                                    colors = settingsColors,
                                    onCardClick = { openOrManageItem(item) },
                                    onCardLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        activeActionItem = item
                                    },
                                    onProgressCircleClick = { handleProgressCircleClick(item) }
                                )
                            }
                        }

                        if (completedItems.isNotEmpty()) {
                            if (activeAndQueueItems.isNotEmpty()) {
                                item(key = "downloads_section_spacer", contentType = "section_spacer") {
                                    Spacer(modifier = Modifier.height(SettingsTokens.GroupSpacing))
                                }
                            }
                            item(key = "downloads_section_completed_header", contentType = "section_header") {
                                SettingsSectionHeader(
                                    text = "Completed (${completedItems.size})"
                                )
                            }
                            itemsIndexed(
                                items = completedItems,
                                key = { _, item -> item.id },
                                contentType = { _, _ -> "download_row" }
                            ) { index, item ->
                                VirtualizedGroupedDownloadRow(
                                    item = item,
                                    isFirst = index == 0,
                                    isLast = index == completedItems.lastIndex,
                                    queuePosition = queueIndexById[item.id],
                                    isBetaTest = isBetaTest,
                                    colors = settingsColors,
                                    onCardClick = { openOrManageItem(item) },
                                    onCardLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        activeActionItem = item
                                    },
                                    onProgressCircleClick = { handleProgressCircleClick(item) }
                                )
                            }
                        }
                    } else {
                        item(key = "downloads_section_sorted_header", contentType = "section_header") {
                            SettingsSectionHeader(
                                text = "${currentSort.displayName} (${visibleDownloads.size})"
                            )
                        }
                        itemsIndexed(
                            items = visibleDownloads,
                            key = { _, item -> item.id },
                            contentType = { _, _ -> "download_row" }
                        ) { index, item ->
                            VirtualizedGroupedDownloadRow(
                                item = item,
                                isFirst = index == 0,
                                isLast = index == visibleDownloads.lastIndex,
                                queuePosition = queueIndexById[item.id],
                                isBetaTest = isBetaTest,
                                colors = settingsColors,
                                onCardClick = { openOrManageItem(item) },
                                onCardLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    activeActionItem = item
                                },
                                onProgressCircleClick = { handleProgressCircleClick(item) }
                            )
                        }
                    }
                }
            }
        }
    }

    // Sort Options ModalBottomSheet
    if (showSortSheet) {
        val sortSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val settingsColors = rememberSettingsColors()
        SettingsModalBottomSheet(
            title = "Sort Downloads",
            onDismissRequest = { showSortSheet = false },
            sheetState = sortSheetState,
            colors = settingsColors,
            modifier = Modifier.testTag("downloads_sort_bottom_sheet")
        ) {
            GroupedCard(colors = settingsColors) {
                DownloadSortOption.entries.forEachIndexed { index, option ->
                    if (index > 0) {
                        SettingsDivider(colors = settingsColors)
                    }
                    val isSelected = currentSort == option
                    SettingsBottomSheetOptionRow(
                        title = option.displayName,
                        selected = isSelected,
                        colors = settingsColors,
                        modifier = Modifier.testTag("downloads_sort_option_${option.name.lowercase()}"),
                        onClick = {
                            showSortSheet = false
                            currentSort = option
                        }
                    )
                }
            }
        }
    }

    // Item Actions ModalBottomSheet
    activeActionItem?.let { target ->
        val latest = allDownloads.firstOrNull { it.id == target.id }
        if (latest == null) {
            LaunchedEffect(target.id) { activeActionItem = null }
        } else {
            val actionSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            val settingsColors = rememberSettingsColors()
        val fullError = if (latest.status == DownloadStatus.FAILED) latest.errorMessage?.trim().orEmpty() else ""
        val isDebridAccountIssue = latest.status == DownloadStatus.FAILED && (
            fullError.contains("Debrid", ignoreCase = true) ||
                fullError.contains("permission", ignoreCase = true) ||
                fullError.contains("token", ignoreCase = true) ||
                fullError.contains("premium", ignoreCase = true) ||
                fullError.contains("API key", ignoreCase = true)
            )
        val canMoveToTop = latest.status == DownloadStatus.QUEUED && (queueIndexById[latest.id] ?: 1) > 1

        SettingsModalBottomSheet(
            title = "Download Actions",
            subtitle = DownloadsFilterEngine.resolveDisplayTitle(latest),
            onDismissRequest = { activeActionItem = null },
            sheetState = actionSheetState,
            colors = settingsColors,
            modifier = Modifier.testTag("download_item_actions_sheet")
        ) {
            if (fullError.isNotEmpty()) {
                GroupedCard(colors = settingsColors) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Failure Reason",
                            color = settingsColors.danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = fullError,
                            color = settingsColors.textPrimary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            GroupedCard(colors = settingsColors) {
                var hasPreviousRow = false

                if (latest.status == DownloadStatus.COMPLETED) {
                    SettingsBottomSheetOptionRow(
                        title = "Play Offline",
                        iconRole = AppIconRole.PLAY,
                        selected = true,
                        colors = settingsColors,
                        trailing = {},
                        modifier = Modifier.testTag("download_sheet_play_offline"),
                        onClick = {
                            activeActionItem = null
                            viewModel.playDownloadedScene(latest) {
                                Toast.makeText(context, "Offline file missing — re-queueing", Toast.LENGTH_SHORT).show()
                                viewModel.retryDownload(latest.id)
                            }
                        }
                    )
                    hasPreviousRow = true
                }

                if (DownloadStatus.isPendingOrActive(latest.status)) {
                    if (hasPreviousRow) SettingsDivider(colors = settingsColors)
                    SettingsBottomSheetOptionRow(
                        title = "Pause Download",
                        iconRole = AppIconRole.PAUSE,
                        colors = settingsColors,
                        modifier = Modifier.testTag("download_sheet_pause"),
                        onClick = {
                            activeActionItem = null
                            viewModel.pauseDownload(latest.id)
                        }
                    )
                    hasPreviousRow = true
                }

                if (latest.status == DownloadStatus.PAUSED) {
                    if (hasPreviousRow) SettingsDivider(colors = settingsColors)
                    SettingsBottomSheetOptionRow(
                        title = "Resume Download",
                        iconRole = AppIconRole.PLAY,
                        selected = true,
                        colors = settingsColors,
                        trailing = {},
                        modifier = Modifier.testTag("download_sheet_resume"),
                        onClick = {
                            activeActionItem = null
                            viewModel.resumeDownload(latest.id)
                        }
                    )
                    hasPreviousRow = true
                }

                if (latest.status == DownloadStatus.FAILED) {
                    if (hasPreviousRow) SettingsDivider(colors = settingsColors)
                    SettingsBottomSheetOptionRow(
                        title = "Retry with Fresh Link",
                        iconRole = AppIconRole.REFRESH,
                        selected = true,
                        colors = settingsColors,
                        trailing = {},
                        modifier = Modifier.testTag("download_sheet_retry"),
                        onClick = {
                            activeActionItem = null
                            viewModel.retryDownload(latest.id)
                        }
                    )
                    hasPreviousRow = true

                    if (isDebridAccountIssue) {
                        SettingsDivider(colors = settingsColors)
                        SettingsBottomSheetOptionRow(
                            title = "Open Debrid Settings",
                            iconRole = AppIconRole.SETTINGS,
                            showChevron = true,
                            colors = settingsColors,
                            modifier = Modifier.testTag("download_sheet_open_settings"),
                            onClick = {
                                activeActionItem = null
                                viewModel.navigateTo(ScreenState.Settings)
                            }
                        )
                    }
                }

                if (canMoveToTop) {
                    if (hasPreviousRow) SettingsDivider(colors = settingsColors)
                    SettingsBottomSheetOptionRow(
                        title = "Move to Top of Queue",
                        iconRole = AppIconRole.SORT,
                        colors = settingsColors,
                        modifier = Modifier.testTag("download_sheet_move_top"),
                        onClick = {
                            activeActionItem = null
                            viewModel.moveDownloadToTop(latest.id)
                            Toast.makeText(context, "Moved to front of queue", Toast.LENGTH_SHORT).show()
                        }
                    )
                    hasPreviousRow = true
                }

                if (hasPreviousRow) SettingsDivider(colors = settingsColors)
                SettingsBottomSheetOptionRow(
                    title = "Open Scene Details",
                    iconRole = AppIconRole.MOVIE,
                    showChevron = true,
                    colors = settingsColors,
                    modifier = Modifier.testTag("download_sheet_open_details"),
                    onClick = {
                        activeActionItem = null
                        viewModel.openDownloadedSceneDetails(latest)
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            GroupedCard(colors = settingsColors) {
                SettingsBottomSheetOptionRow(
                    title = if (latest.status == DownloadStatus.COMPLETED) "Delete Offline File" else "Cancel & Delete",
                    iconRole = AppIconRole.DELETE,
                    danger = true,
                    colors = settingsColors,
                    modifier = Modifier.testTag("download_sheet_delete"),
                    onClick = {
                        activeActionItem = null
                        pendingDeleteItem = latest
                    }
                )
            }
        }
        }
    }

    // Confirm Single Delete Bottom Sheet
    pendingDeleteItem?.let { itemToDelete ->
        val stillPresent = allDownloads.firstOrNull { it.id == itemToDelete.id }
        if (stillPresent == null) {
            LaunchedEffect(itemToDelete.id) { pendingDeleteItem = null }
        } else {
            com.example.ui.components.SettingsConfirmBottomSheet(
                title = "Delete Download?",
                subtitle = "Frees local storage immediately",
                message = "This removes \"${DownloadsFilterEngine.resolveDisplayTitle(stillPresent)}\" and frees its local storage immediately.",
                confirmLabel = "Delete",
                cancelLabel = "Cancel",
                isDanger = true,
                iconRole = AppIconRole.DELETE,
                confirmTestTag = "download_confirm_delete_button",
                onConfirm = {
                    val id = stillPresent.id
                    pendingDeleteItem = null
                    viewModel.deleteDownload(id)
                },
                onDismissRequest = { pendingDeleteItem = null }
            )
        }
    }

    // Confirm Clear Completed Bottom Sheet
    if (showClearCompletedDialog) {
        com.example.ui.components.SettingsConfirmBottomSheet(
            title = "Clear Completed Downloads?",
            subtitle = "$completedCount offline video${if (completedCount == 1) "" else "s"}",
            message = "This permanently deletes all $completedCount completed offline video files from app storage.",
            confirmLabel = "Delete All",
            cancelLabel = "Cancel",
            isDanger = true,
            iconRole = AppIconRole.DELETE,
            onConfirm = {
                showClearCompletedDialog = false
                viewModel.clearCompletedDownloads()
            },
            onDismissRequest = { showClearCompletedDialog = false }
        )
    }
}

@Composable
private fun DownloadsSettingsTopBar(
    subtitle: String,
    statusBarTopPadding: Dp,
    showQueueToggle: Boolean,
    isPauseAllMode: Boolean,
    onToggleQueuePauseResume: () -> Unit,
    isSortActive: Boolean,
    isSearchExpanded: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onOpenSort: () -> Unit,
    onToggleSearch: () -> Unit,
    colors: SettingsColors,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val totalHeight = statusBarTopPadding + SettingsTokens.TopBarHeight
    val focusRequester = remember { FocusRequester() }

    TopheadInlineSearchFocusEffect(
        isSearchActive = isSearchExpanded,
        focusRequester = focusRequester
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(totalHeight)
            .background(colors.background)
            .clipToBounds()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusBarTopPadding)
                .height(SettingsTokens.TopBarHeight)
        ) {
            AnimatedContent(
                targetState = isSearchExpanded,
                transitionSpec = topheadInlineSearchTransitionSpec(),
                label = "downloads_topbar_inline_search",
                modifier = Modifier.fillMaxSize()
            ) { searching ->
                if (searching) {
                    TopheadInlineSearchRow(
                        searchQuery = searchQuery,
                        onSearchQueryChange = onSearchQueryChange,
                        onCloseSearch = onToggleSearch,
                        placeholder = "Search",
                        focusRequester = focusRequester,
                        searchInputTestTag = "downloads_search_input",
                        closeSearchTestTag = "downloads_search_button",
                        clearSearchTestTag = "downloads_search_input_clear",
                        colors = colors
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SettingsCircleIconButton(
                            icon = appIcon(AppIconRole.BACK),
                            contentDescription = "Back",
                            onClick = onBack,
                            colors = colors,
                            modifier = Modifier.testTag("back_button")
                        )

                        Column(
                            horizontalAlignment = Alignment.Start,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 10.dp, end = 8.dp)
                        ) {
                            Text(
                                text = "Downloads",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    lineHeight = 21.sp
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.5.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            AnimatedVisibility(
                                visible = showQueueToggle,
                                enter = AppMotion.defaultScaleFadeIn(0.85f),
                                exit = AppMotion.defaultScaleFadeOut(0.85f)
                            ) {
                                AnimatedContent(
                                    targetState = isPauseAllMode,
                                    transitionSpec = {
                                        AppMotion.defaultScaleFadeIn(0.88f) togetherWith
                                            AppMotion.defaultScaleFadeOut(0.88f)
                                    },
                                    label = "downloads_header_pause_resume_icon"
                                ) { pauseMode ->
                                    SettingsCircleIconButton(
                                        icon = appIcon(
                                            if (pauseMode) AppIconRole.PAUSE else AppIconRole.PLAY,
                                            isActive = false
                                        ),
                                        contentDescription = if (pauseMode) "Pause All Downloads" else "Resume All Downloads",
                                        onClick = onToggleQueuePauseResume,
                                        colors = colors,
                                        modifier = Modifier.testTag(
                                            if (pauseMode) "downloads_pause_all_chip" else "downloads_resume_all_chip"
                                        )
                                    )
                                }
                            }

                            Box {
                                SettingsCircleIconButton(
                                    icon = appIcon(AppIconRole.SORT, isActive = false),
                                    contentDescription = "Sort Downloads",
                                    onClick = onOpenSort,
                                    colors = colors,
                                    modifier = Modifier.testTag("downloads_sort_button")
                                )
                                if (isSortActive) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(top = 7.dp, end = 7.dp)
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(accent)
                                            .border(1.5.dp, colors.background, CircleShape)
                                    )
                                }
                            }

                            SettingsCircleIconButton(
                                icon = appIcon(AppIconRole.SEARCH),
                                contentDescription = "Search Downloads",
                                onClick = onToggleSearch,
                                colors = colors,
                                modifier = Modifier.testTag("downloads_search_button")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VirtualizedGroupedDownloadRow(
    item: DownloadEntity,
    isFirst: Boolean,
    isLast: Boolean,
    queuePosition: Int?,
    isBetaTest: Boolean,
    colors: SettingsColors,
    onCardClick: () -> Unit,
    onCardLongClick: () -> Unit,
    onProgressCircleClick: () -> Unit
) {
    val cardShape = remember(isFirst, isLast) {
        val r = SettingsTokens.CardRadius
        RoundedCornerShape(
            topStart = if (isFirst) r else 0.dp,
            topEnd = if (isFirst) r else 0.dp,
            bottomStart = if (isLast) r else 0.dp,
            bottomEnd = if (isLast) r else 0.dp
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.cardContainer)
    ) {
        DownloadSceneRowCard(
            item = item,
            queuePosition = queuePosition,
            isBetaTest = isBetaTest,
            colors = colors,
            onCardClick = onCardClick,
            onCardLongClick = onCardLongClick,
            onProgressCircleClick = onProgressCircleClick
        )
        if (!isLast) {
            SettingsDivider(colors = colors)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DownloadSceneRowCard(
    item: DownloadEntity,
    queuePosition: Int?,
    isBetaTest: Boolean,
    colors: SettingsColors,
    onCardClick: () -> Unit,
    onCardLongClick: () -> Unit,
    onProgressCircleClick: () -> Unit
) {
    val context = LocalContext.current
    val landscapeLogoState = LocalLandscapeLogoState.current

    val isJav = item.isJavStash
    val coverAspectRatio = if (isJav) {
        StashDbApiService.JAVSTASH_COVER_ASPECT_RATIO
    } else {
        16f / 9f
    }
    // Unified cover width so JAVStash and 16:9 cards align identically along the left column,
    // while each preserves its authentic cover aspect ratio (545:366 for JAVStash vs 16:9).
    val thumbnailWidth = 132.dp
    val thumbnailHeight = if (isJav) {
        thumbnailWidth * (366f / 545f)
    } else {
        thumbnailWidth * (9f / 16f)
    }

    val parsedScene = remember(item.id, item.sceneJson) {
        runCatching { item.toStashScene() }.getOrNull()
    }

    val displayTitle = remember(item.id, item.isJavStash, item.javCode, item.title) {
        DownloadsFilterEngine.resolveDisplayTitle(item)
    }

    val performerInfo = remember(item.id, item.sceneJson, item.performersSummary, item.studioName, parsedScene) {
        DownloadsFilterEngine.resolvePerformerDisplayInfo(item, parsedScene)
    }

    val strictQualityBadge = remember(
        item.id,
        item.resolvedQualityLabel,
        item.preferredQuality,
        item.durableSourceUri,
        item.backupSourceUri,
        item.title,
        item.sceneJson,
        parsedScene
    ) {
        DownloadsFilterEngine.resolveStrictCoverQualityBadge(item, parsedScene)
    }

    // Studio Logo on Landscape resolution (honors exact per-studio position, scale, and shadow settings)
    val rawStudioName = remember(
        parsedScene?.studioName,
        parsedScene?.parentStudioName,
        parsedScene?.studioId,
        item.studioName,
        item.sceneId
    ) {
        parsedScene?.studioName?.trim().orEmpty()
            .ifEmpty { item.studioName?.trim().orEmpty() }
            .ifEmpty { parsedScene?.parentStudioName?.trim().orEmpty() }
            .ifEmpty {
                if (parsedScene?.studioId.equals("sexmex", ignoreCase = true) ||
                    item.sceneId.contains("sexmex", ignoreCase = true)
                ) {
                    "SexMex"
                } else {
                    ""
                }
            }
    }
    val parentStudioName = parsedScene?.parentStudioName?.trim().orEmpty()
    val studioId = parsedScene?.studioId?.trim().orEmpty()
    val studioKey = remember(rawStudioName) {
        normalizeStudioConfigKey(rawStudioName)
    }
    val parentKey = remember(parentStudioName) {
        normalizeStudioConfigKey(parentStudioName)
    }
    val isParentCustomized = remember(landscapeLogoState.configs, studioKey, parentKey) {
        !landscapeLogoState.configs.containsKey(studioKey) &&
            parentKey.isNotEmpty() &&
            landscapeLogoState.configs.containsKey(parentKey)
    }
    val logoConfig = remember(landscapeLogoState.configs, studioKey, parentKey) {
        landscapeLogoState.configs[studioKey]
            ?: landscapeLogoState.configs[parentKey]
            ?: defaultStudioLogoConfigFor(studioKey)
    }
    val immediateLogoUrl = remember(
        parsedScene?.studioLogo,
        studioId,
        landscapeLogoState.studioLogosByName,
        studioKey,
        parentKey,
        rawStudioName,
        parentStudioName,
        isParentCustomized
    ) {
        val isPornhubCard = rawStudioName.equals("PornHub", ignoreCase = true) ||
            studioId.equals("pornhub", ignoreCase = true)
        val isXhamsterCard = rawStudioName.equals("xHamster", ignoreCase = true) ||
            studioId.equals("xhamster", ignoreCase = true)
        val directFallbackLogo = when {
            isPornhubCard -> PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL
            isXhamsterCard -> XhamsterCatalogScraper.XHAMSTER_LOGO_URL
            else -> null
        }
        val sceneStudioLogo = parsedScene?.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
        if (isParentCustomized) {
            landscapeLogoState.studioLogosByName[parentKey]
                ?: StashDbApiService.getCachedStudioLogo(parentStudioName)
                ?: sceneStudioLogo
                ?: landscapeLogoState.studioLogosByName[studioKey]
                ?: StashDbApiService.getCachedStudioLogo(rawStudioName)
                ?: directFallbackLogo
        } else {
            sceneStudioLogo
                ?: landscapeLogoState.studioLogosByName[studioKey]
                ?: landscapeLogoState.studioLogosByName[parentKey]
                ?: StashDbApiService.getCachedStudioLogo(rawStudioName)
                ?: directFallbackLogo
        }
    }
    var fetchedStudioLogoUrl by remember(rawStudioName, immediateLogoUrl) {
        mutableStateOf<String?>(null)
    }

    // Resolve video duration (from metadata or probed asynchronously from completed local file)
    var resolvedDurationSeconds by remember(item.id, item.durationSeconds) {
        val initial = item.durationSeconds?.takeIf { it > 0 }
            ?: DownloadsFilterEngine.getCachedDurationSeconds(item.id)
            ?: parsedScene?.durationSeconds?.takeIf { it > 0 }
            ?: 0
        mutableIntStateOf(initial)
    }

    val cardTransitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(item.id, item.status, item.localFilePath, resolvedDurationSeconds) {
        if (resolvedDurationSeconds <= 0 &&
            item.status == DownloadStatus.COMPLETED &&
            item.localFilePath.isNotBlank() &&
            !DownloadsFilterEngine.hasAttemptedDurationProbe(item.id)
        ) {
            val persisted = withContext(Dispatchers.IO) {
                DownloadsFilterEngine.getCachedDurationSeconds(context, item.id)
            }
            if (persisted != null && persisted > 0) {
                resolvedDurationSeconds = persisted
                return@LaunchedEffect
            }
            com.example.ui.components.awaitScreenTransitionSettled(cardTransitionSettledState)
            val probed = withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(item.localFilePath)
                    if (!file.exists()) return@runCatching 0
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(file.absolutePath)
                        val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        (durMs / 1000L).toInt()
                    } finally {
                        runCatching { retriever.release() }
                    }
                }.getOrDefault(0)
            }
            DownloadsFilterEngine.recordProbedDurationResult(item.id, probed, context)
            if (probed > 0) {
                resolvedDurationSeconds = probed
            }
        }
    }

    val detectedHosterLabel = remember(item.sourceType, item.durableSourceUri) {
        if (item.sourceType == DownloadSourceType.HOSTER_URL || item.sourceType == DownloadSourceType.DIRECT_URL) {
            HosterSourceInspector.detectHosterLabel(item.durableSourceUri)
        } else {
            null
        }
    }

    val statusText = remember(
        item.status,
        item.statusDetail,
        item.progressPercent,
        item.downloadedBytes,
        item.totalBytes,
        item.speedBytesPerSec,
        item.errorMessage,
        detectedHosterLabel,
        queuePosition,
        resolvedDurationSeconds
    ) {
        when (item.status) {
            DownloadStatus.QUEUED -> {
                val posLabel = queuePosition?.let { "#$it in queue" } ?: "Queued"
                "$posLabel • Waiting"
            }
            DownloadStatus.RESOLVING_SOURCE -> item.statusDetail.ifBlank {
                if (!detectedHosterLabel.isNullOrBlank()) "Preparing $detectedHosterLabel..." else "Finding source..."
            }
            DownloadStatus.RESOLVING_DEBRID -> item.statusDetail.ifBlank {
                if (!detectedHosterLabel.isNullOrBlank()) "Extracting $detectedHosterLabel..." else "Extracting link..."
            }
            DownloadStatus.DOWNLOADING -> {
                if (item.statusDetail.isNotBlank()) {
                    item.statusDetail
                } else {
                    val pct = item.progressPercent.coerceIn(0, 100)
                    val dl = DownloadStorage.formatBytes(item.downloadedBytes)
                    val total = if (item.totalBytes > 0L) " / ${DownloadStorage.formatBytes(item.totalBytes)}" else ""
                    val spd = DownloadStorage.formatSpeed(item.speedBytesPerSec)
                    buildString {
                        if (pct > 0) {
                            append("$pct% • ")
                        }
                        append(dl)
                        append(total)
                        if (spd.isNotEmpty()) append(" • $spd")
                    }
                }
            }
            DownloadStatus.PAUSED -> {
                val pct = item.progressPercent.coerceIn(0, 100)
                if (item.downloadedBytes > 0L) {
                    val total = if (item.totalBytes > 0L) " / ${DownloadStorage.formatBytes(item.totalBytes)}" else ""
                    if (pct > 0) {
                        "Paused $pct% • ${DownloadStorage.formatBytes(item.downloadedBytes)}$total"
                    } else {
                        "Paused • ${DownloadStorage.formatBytes(item.downloadedBytes)}$total"
                    }
                } else {
                    "Paused"
                }
            }
            DownloadStatus.COMPLETED -> {
                val effectiveBytes = maxOf(item.totalBytes, item.downloadedBytes)
                val sizeStr = DownloadStorage.formatBytes(effectiveBytes)
                val durationStr = DownloadsFilterEngine.formatVideoDuration(resolvedDurationSeconds)
                if (durationStr.isNotEmpty()) {
                    "$sizeStr • $durationStr"
                } else {
                    sizeStr
                }
            }
            DownloadStatus.FAILED -> item.errorMessage?.takeIf { it.isNotBlank() } ?: "Download failed • Tap to retry"
            else -> item.statusDetail
        }
    }

    val isActiveHighlight = DownloadStatus.isInFlight(item.status)
    val statusColor = when (item.status) {
        DownloadStatus.DOWNLOADING,
        DownloadStatus.RESOLVING_DEBRID,
        DownloadStatus.RESOLVING_SOURCE -> colors.textPrimary.copy(alpha = 0.88f)
        DownloadStatus.COMPLETED -> colors.textSecondary
        DownloadStatus.FAILED -> colors.danger
        else -> colors.textSecondary.copy(alpha = 0.85f)
    }

    val isCompleted = item.status == DownloadStatus.COMPLETED
    val showInlineQuality = !strictQualityBadge.isNullOrBlank() && item.status != DownloadStatus.FAILED

    // Grouped Settings row layout inside GroupedCard (flat matte aesthetic, zero outer border)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onCardClick,
                onLongClick = onCardLongClick
            )
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("download_item_card_${item.sceneId}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // LEFT: Scene Cover Card honoring StashDB (16:9) vs JAVStash (545:366) exact aspect ratio
        Box(
            modifier = Modifier
                .width(thumbnailWidth)
                .height(thumbnailHeight)
                .aspectRatio(coverAspectRatio)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.buttonContainer)
        ) {
            val primaryUrl = item.coverUrl.trim()
            val fallbackUrl = item.fallbackCoverUrl.trim()
            var useFallback by remember(item.id, primaryUrl, fallbackUrl) { mutableStateOf(false) }
            val effectiveUrl = if (useFallback && fallbackUrl.isNotEmpty()) fallbackUrl else primaryUrl.ifEmpty { fallbackUrl }
            var isCoverLoaded by remember(effectiveUrl) { mutableStateOf(effectiveUrl.isEmpty()) }
            var isCoverError by remember(effectiveUrl) { mutableStateOf(false) }
            var wasMemoryCacheHit by remember(effectiveUrl) { mutableStateOf(false) }

            val coverImageAlpha = com.example.ui.components.rememberSceneCoverRevealAlpha(
                isImageLoaded = isCoverLoaded,
                isImageError = isCoverError,
                wasMemoryCacheHit = wasMemoryCacheHit,
                label = "download_cover_alpha"
            )

            if (coverImageAlpha < 0.99f && effectiveUrl.isNotEmpty() && !isCoverError) {
                val shimmerBrush = com.example.ui.components.ShimmerBrush(targetValue = 900f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = 1f - coverImageAlpha }
                        .background(colors.buttonContainer)
                        .background(shimmerBrush)
                )
            }

            if (effectiveUrl.isNotEmpty() && !isCoverError) {
                val imgRequest = remember(effectiveUrl, context, isJav) {
                    ImageRequest.Builder(context)
                        .data(effectiveUrl)
                        .size(if (isJav) 552 else 520, if (isJav) 372 else 292)
                        .crossfade(false)
                        .allowHardware(true)
                        .memoryCacheKey(effectiveUrl)
                        .diskCacheKey(effectiveUrl)
                        .build()
                }
                AsyncImage(
                    model = imgRequest,
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    onSuccess = { state ->
                        if (state.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                            wasMemoryCacheHit = true
                        }
                        isCoverLoaded = true
                        isCoverError = false
                    },
                    onError = {
                        if (!useFallback && fallbackUrl.isNotEmpty() && fallbackUrl != effectiveUrl) {
                            useFallback = true
                            isCoverLoaded = false
                            isCoverError = false
                        } else {
                            isCoverLoaded = true
                            isCoverError = true
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = coverImageAlpha }
                        .privacyImageBlur(isBetaTest)
                )
            } else {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.MOVIE),
                        contentDescription = null,
                        tint = colors.textSecondary.copy(alpha = 0.55f),
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // Studio Logo on Landscape Card (reuses exact per-studio position, scale, and shadow config)
            if (landscapeLogoState.isEnabledForScene(isJav) && logoConfig.enabled && rawStudioName.isNotBlank()) {
                LaunchedEffect(rawStudioName, studioId, immediateLogoUrl, isParentCustomized) {
                    val isDirectPlatformCard = rawStudioName.equals("PornHub", ignoreCase = true) ||
                        studioId.equals("pornhub", ignoreCase = true) ||
                        rawStudioName.equals("xHamster", ignoreCase = true) ||
                        studioId.equals("xhamster", ignoreCase = true)
                    if (!isDirectPlatformCard && immediateLogoUrl.isNullOrBlank()) {
                        com.example.ui.components.awaitScreenTransitionSettled(cardTransitionSettledState)
                        val lookupName = if (isParentCustomized && parentStudioName.isNotBlank()) {
                            parentStudioName
                        } else {
                            rawStudioName
                        }
                        fetchedStudioLogoUrl = StashDbApiService.resolveStudioLogoFromStashDb(
                            studioName = lookupName,
                            apiKey = if (isJav) landscapeLogoState.javstashApiKey else landscapeLogoState.stashDbApiKey,
                            isJavStash = isJav
                        )
                    }
                }

                val effectiveLogoUrl = immediateLogoUrl ?: fetchedStudioLogoUrl
                val fallbackRes = if (effectiveLogoUrl.isNullOrBlank() && rawStudioName.equals("SexMex", ignoreCase = true)) {
                    R.drawable.ic_sexmex
                } else {
                    null
                }
                val logoAlpha by animateFloatAsState(
                    targetValue = if (isCoverLoaded) 1f else 0f,
                    animationSpec = AppMotion.DefaultFloatSpec,
                    label = "download_card_studio_logo_alpha"
                )

                LandscapeCardStudioLogoBadge(
                    studioLogoUrl = effectiveLogoUrl,
                    fallbackDrawableRes = fallbackRes,
                    studioName = rawStudioName,
                    config = logoConfig,
                    alphaMultiplier = logoAlpha,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        // MIDDLE (Right of the cover card): Title + Actress Name (+N) + Size • Duration • Quality
        // Strictly locked to thumbnailHeight with tailored vertical proportions for JAVStash vs 16:9
        Column(
            modifier = Modifier
                .weight(1f)
                .height(thumbnailHeight)
                .padding(vertical = if (isJav) 4.dp else 1.dp)
                .animateContentSize(
                    animationSpec = AppMotion.DefaultIntSizeSpec
                ),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = displayTitle,
                color = colors.textPrimary,
                fontSize = if (isJav) 14.5.sp else 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = if (isJav) 18.5.sp else 16.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("download_item_title_${item.sceneId}")
            )

            if (performerInfo.primaryName.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = performerInfo.primaryName,
                        color = colors.textSecondary,
                        fontSize = if (isJav) 12.5.sp else 11.5.sp,
                        lineHeight = if (isJav) 15.sp else 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .testTag("download_item_performer_${item.sceneId}")
                    )

                    if (performerInfo.remainingCount > 0) {
                        Text(
                            text = "+${performerInfo.remainingCount}",
                            color = colors.textSecondary.copy(alpha = 0.85f),
                            fontSize = if (isJav) 12.sp else 11.sp,
                            lineHeight = if (isJav) 14.sp else 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = statusText,
                    color = statusColor,
                    fontSize = if (isJav) 12.sp else 11.sp,
                    lineHeight = if (isJav) 15.sp else 14.sp,
                    fontWeight = if (isActiveHighlight || isCompleted) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Medium
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .testTag("download_item_status_${item.sceneId}")
                )

                if (showInlineQuality) {
                    Text(
                        text = " • ",
                        color = colors.textSecondary.copy(alpha = 0.6f),
                        fontSize = if (isJav) 12.sp else 11.sp,
                        lineHeight = if (isJav) 15.sp else 14.sp,
                        maxLines = 1
                    )
                    Text(
                        text = strictQualityBadge.orEmpty(),
                        color = colors.textPrimary.copy(alpha = 0.82f),
                        fontSize = if (isJav) 12.sp else 11.sp,
                        lineHeight = if (isJav) 15.sp else 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("download_item_quality_badge_${item.sceneId}")
                    )
                }
            }
        }

        // FAR RIGHT: Simple, Soft Circular Progress & Pause/Resume Control
        // Smoothly fades & collapses out when download completes so title & metadata expand into the space
        AnimatedVisibility(
            visible = !isCompleted,
            enter = expandHorizontally(
                animationSpec = AppMotion.DefaultIntSizeSpec,
                expandFrom = Alignment.End
            ) + AppMotion.defaultScaleFadeIn(0.86f),
            exit = shrinkHorizontally(
                animationSpec = AppMotion.DefaultIntSizeSpec,
                shrinkTowards = Alignment.End
            ) + AppMotion.defaultScaleFadeOut(0.84f)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(6.dp))
                DownloadProgressRingBadge(
                    status = item.status,
                    progressPercent = item.progressPercent,
                    queuePosition = queuePosition,
                    colors = colors,
                    onClick = onProgressCircleClick,
                    modifier = Modifier.testTag("download_item_progress_${item.sceneId}")
                )
            }
        }
    }
}

/**
 * Simple, calm, non-glowing circular download progress & pause/resume button styled in SettingsColors.
 */
@Composable
private fun DownloadProgressRingBadge(
    status: String,
    progressPercent: Int,
    queuePosition: Int?,
    colors: SettingsColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animatedProgress by animateFloatAsState(
        targetValue = when (status) {
            DownloadStatus.COMPLETED -> 1f
            DownloadStatus.DOWNLOADING,
            DownloadStatus.PAUSED -> (progressPercent / 100f).coerceIn(0f, 1f)
            else -> 0f
        },
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "download_progress_sweep"
    )

    val isIndeterminate = status == DownloadStatus.RESOLVING_SOURCE || status == DownloadStatus.RESOLVING_DEBRID
    val spinAngle = if (isIndeterminate) {
        val infiniteTransition = rememberInfiniteTransition(label = "download_soft_ring_transition")
        val animatedAngle by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "download_spin_angle"
        )
        animatedAngle
    } else {
        0f
    }

    val surfaceFill = colors.buttonContainer
    val trackColor = colors.divider
    val progressColor = when (status) {
        DownloadStatus.DOWNLOADING,
        DownloadStatus.RESOLVING_DEBRID,
        DownloadStatus.RESOLVING_SOURCE -> colors.textPrimary.copy(alpha = 0.85f)
        DownloadStatus.PAUSED -> colors.textSecondary.copy(alpha = 0.60f)
        DownloadStatus.FAILED -> colors.danger
        else -> colors.textSecondary.copy(alpha = 0.45f)
    }

    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(40.dp)) {
            val centerOffset = Offset(size.width / 2f, size.height / 2f)
            val strokePx = 2.1.dp.toPx()
            val inset = strokePx / 2f
            val arcDiameter = size.minDimension - strokePx
            val arcTopLeft = Offset(inset, inset)
            val arcSize = Size(arcDiameter, arcDiameter)

            drawCircle(
                color = surfaceFill,
                radius = (size.minDimension / 2f) - inset,
                center = centerOffset
            )

            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            if (isIndeterminate) {
                drawArc(
                    color = progressColor,
                    startAngle = spinAngle - 90f,
                    sweepAngle = 96f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            } else if (animatedProgress > 0.005f) {
                drawArc(
                    color = progressColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedProgress,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }

        AnimatedContent(
            targetState = status,
            transitionSpec = {
                AppMotion.defaultScaleFadeIn(0.85f) togetherWith
                    AppMotion.defaultScaleFadeOut(0.85f)
            },
            label = "download_soft_control_icon"
        ) { targetStatus ->
            when (targetStatus) {
                DownloadStatus.DOWNLOADING -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.PAUSE, isActive = false),
                        contentDescription = "Pause Download",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }

                DownloadStatus.RESOLVING_SOURCE,
                DownloadStatus.RESOLVING_DEBRID -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.PAUSE, isActive = false),
                        contentDescription = "Pause Download",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                }

                DownloadStatus.QUEUED -> {
                    Text(
                        text = queuePosition?.let { "#$it" } ?: "Q",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        textAlign = TextAlign.Center
                    )
                }

                DownloadStatus.PAUSED -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.PLAY, isActive = true),
                        contentDescription = "Resume Download",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }

                DownloadStatus.FAILED -> {
                    Icon(
                        imageVector = appIcon(AppIconRole.REFRESH),
                        contentDescription = "Retry Download",
                        tint = colors.danger,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadsEmptyState(
    hasAnyDownloads: Boolean,
    searchQuery: String,
    sortOption: DownloadSortOption,
    colors: SettingsColors,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .padding(horizontal = 24.dp, vertical = 24.dp)
            .padding(bottom = 84.dp),
        contentAlignment = Alignment.Center
    ) {
        GroupedCard(
            colors = colors,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 28.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(colors.buttonContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.DOWNLOAD),
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Text(
                    text = if (hasAnyDownloads) "No Matching Downloads" else "No Downloads Yet",
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = if (hasAnyDownloads) {
                        if (searchQuery.isNotBlank()) {
                            "No downloads matched \"$searchQuery\"."
                        } else {
                            "No downloads found under ${sortOption.displayName}."
                        }
                    } else {
                        "Tap the download icon in any Scene Details header to queue scenes. Debrid links are extracted fresh one-by-one in the background."
                    },
                    color = colors.textSecondary,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    textAlign = TextAlign.Center
                )

                if (hasAnyDownloads) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Button(
                        onClick = onClearFilters,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryButtonBg,
                            contentColor = colors.primaryButtonText
                        ),
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = "Reset Filter",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}
