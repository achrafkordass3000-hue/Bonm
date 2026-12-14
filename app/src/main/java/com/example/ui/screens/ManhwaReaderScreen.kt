package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.downloads.ManhwaChapterDownloadStatus
import com.example.downloads.ManhwaDownloadManager
import com.example.network.GoogleTranslateService
import com.example.network.ManhwaChapterItem
import com.example.network.ManhwaGeminiTranslator
import com.example.network.ManhwaMediaItem
import com.example.network.ManhwaPageInput
import com.example.network.ManhwaPageTranslator
import com.example.network.ManhwaReadScraper
import com.example.network.ManhwaTranslationProvider
import com.example.ui.MainViewModel
import com.example.ui.components.AppMotion
import com.example.ui.components.LocalScreenTransitionSettledState
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.awaitScreenTransitionSettled
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private sealed interface ReaderPageSource {
    data class LocalFile(val file: File) : ReaderPageSource
    data class RemoteUrl(val url: String) : ReaderPageSource
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ManhwaReaderScreen(
    viewModel: MainViewModel,
    series: ManhwaMediaItem,
    initialChapter: ManhwaChapterItem,
    chapters: List<ManhwaChapterItem>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val context = LocalContext.current
    val isBetaTest = LocalBetaTestPrivacy.current
    val coroutineScope = rememberCoroutineScope()

    SafeScreenBackHandler(onBack = onBack)

    val seriesKey = remember(series) { ManhwaReadScraper.normalizeSeriesKey(series) }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allDownloads by viewModel.manhwaDownloads.collectAsStateWithLifecycle()
    val savedKeys by viewModel.savedManhwaKeys.collectAsStateWithLifecycle()
    val isSaved = remember(seriesKey, savedKeys) { savedKeys.contains(seriesKey) }

    val translationTargetLang = settings.manhwaTranslationTargetLang.ifBlank { "ar" }
    val translationProvider = ManhwaTranslationProvider.fromId(settings.manhwaTranslationProvider)
    val translationLangShort = remember(translationTargetLang) {
        GoogleTranslateService.getLanguageShortName(translationTargetLang)
    }

    val orderedChapters = remember(chapters, initialChapter) {
        if (chapters.isNotEmpty()) {
            chapters.sortedBy { it.chapterNumber }
        } else {
            listOf(initialChapter)
        }
    }

    var activeChapter by remember(initialChapter.chapterUrl) {
        mutableStateOf(initialChapter)
    }
    var pages by remember(activeChapter.chapterUrl) {
        mutableStateOf<List<ReaderPageSource>>(emptyList())
    }
    var isOfflineMode by remember(activeChapter.chapterUrl) { mutableStateOf(false) }
    var isLoading by remember(activeChapter.chapterUrl) { mutableStateOf(true) }
    var errorMessage by remember(activeChapter.chapterUrl) { mutableStateOf<String?>(null) }
    var reloadNonce by rememberSaveable(activeChapter.chapterUrl) { mutableIntStateOf(0) }
    var showVerifySheet by rememberSaveable(activeChapter.chapterUrl) { mutableStateOf(false) }
    var showChrome by remember { mutableStateOf(true) }
    var isZoomed by remember { mutableStateOf(false) }

    val translatedPageFiles = remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableStateMapOf<Int, File>()
    }
    var showTranslatedPages by remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableStateOf(false)
    }
    var hasFinishedChapterScan by remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableStateOf(false)
    }
    var isTranslatingChapter by remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableStateOf(false)
    }
    var translationCompletedPages by remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableIntStateOf(0)
    }
    var translationTotalPages by remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableIntStateOf(0)
    }
    var translationErrorMessage by remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableStateOf<String?>(null)
    }
    var translationNeedsGoogleSwitch by remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableStateOf(false)
    }
    var activeTranslationJob by remember(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        mutableStateOf<Job?>(null)
    }

    val zoomScale by animateFloatAsState(
        targetValue = if (isZoomed) 1.65f else 1f,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "manhwa_reader_zoom"
    )

    val listState = rememberLazyListState()
    val transitionSettledState = LocalScreenTransitionSettledState.current

    val activeDownload = remember(allDownloads, seriesKey, activeChapter.chapterUrl) {
        ManhwaDownloadManager.getDownloadByChapterUrl(seriesKey, activeChapter.chapterUrl)
    }

    LaunchedEffect(activeChapter.chapterUrl, reloadNonce, allDownloads) {
        val localFiles = ManhwaDownloadManager.getCompletedLocalPages(seriesKey, activeChapter.chapterUrl)
        if (!localFiles.isNullOrEmpty()) {
            pages = localFiles.map { ReaderPageSource.LocalFile(it) }
            isOfflineMode = true
            isLoading = false
            errorMessage = null
            return@LaunchedEffect
        }

        if (pages.isNotEmpty() && reloadNonce == 0) return@LaunchedEffect

        isLoading = true
        isOfflineMode = false
        errorMessage = null
        awaitScreenTransitionSettled(transitionSettledState)

        val result = withContext(Dispatchers.IO) {
            runCatching {
                ManhwaReadScraper.getChapterPages(
                    chapterUrl = activeChapter.chapterUrl,
                    seriesUrl = series.seriesUrl,
                    forceRefresh = reloadNonce > 0,
                    context = context
                )
            }
        }
        result.onSuccess { fetched ->
            if (fetched.imageUrls.isEmpty()) {
                errorMessage = "No chapter pages found"
                pages = emptyList()
            } else {
                pages = fetched.imageUrls.map { ReaderPageSource.RemoteUrl(it) }
                errorMessage = null
            }
            isLoading = false
        }.onFailure { err ->
            errorMessage = err.message ?: "Failed to load chapter pages"
            isLoading = false
        }
    }

    LaunchedEffect(activeChapter.chapterUrl, pages, translationTargetLang, translationProvider) {
        if (pages.isEmpty()) return@LaunchedEffect
        val pageKeys = pages.map { src ->
            when (src) {
                is ReaderPageSource.LocalFile -> src.file.absolutePath
                is ReaderPageSource.RemoteUrl -> src.url
            }
        }
        val (cachedMap, scanDone) = withContext(Dispatchers.IO) {
            val map = ManhwaPageTranslator.getCachedChapterTranslations(
                context = context,
                chapterUrl = activeChapter.chapterUrl,
                pageKeys = pageKeys,
                targetLang = translationTargetLang,
                provider = translationProvider
            )
            val done = ManhwaPageTranslator.isChapterScanCached(
                context = context,
                chapterUrl = activeChapter.chapterUrl,
                targetLang = translationTargetLang,
                provider = translationProvider
            )
            map to done
        }
        if (cachedMap.isNotEmpty()) {
            translatedPageFiles.clear()
            translatedPageFiles.putAll(cachedMap)
        }
        hasFinishedChapterScan = scanDone
    }

    DisposableEffect(activeChapter.chapterUrl, translationTargetLang, translationProvider) {
        onDispose {
            activeTranslationJob?.cancel()
            activeTranslationJob = null
        }
    }

    fun handleTranslateAction(
        forceRescan: Boolean = false,
        overrideProvider: ManhwaTranslationProvider? = null
    ) {
        if (pages.isEmpty()) {
            Toast.makeText(context, "Load chapter pages first", Toast.LENGTH_SHORT).show()
            return
        }
        if (isTranslatingChapter) {
            activeTranslationJob?.cancel()
            activeTranslationJob = null
            isTranslatingChapter = false
            return
        }
        val activeProvider = overrideProvider ?: translationProvider
        if (!forceRescan && overrideProvider == null && hasFinishedChapterScan && translatedPageFiles.isNotEmpty()) {
            translationErrorMessage = null
            translationNeedsGoogleSwitch = false
            showTranslatedPages = !showTranslatedPages
            return
        }

        val snapshotPages = pages
        val chapterUrl = activeChapter.chapterUrl
        val startPriorityPage = listState.firstVisibleItemIndex.coerceIn(0, (snapshotPages.size - 1).coerceAtLeast(0))
        activeTranslationJob = coroutineScope.launch {
            isTranslatingChapter = true
            showTranslatedPages = true
            translationErrorMessage = null
            translationNeedsGoogleSwitch = false
            translationCompletedPages = 0
            translationTotalPages = snapshotPages.size
            if (forceRescan) {
                translatedPageFiles.clear()
                hasFinishedChapterScan = false
                withContext(Dispatchers.IO) {
                    ManhwaPageTranslator.clearCachedChapterTranslations(
                        context = context,
                        chapterUrl = chapterUrl,
                        targetLang = translationTargetLang,
                        provider = activeProvider
                    )
                }
            }
            try {
                val inputs = snapshotPages.map { src ->
                    when (src) {
                        is ReaderPageSource.LocalFile -> ManhwaPageInput.LocalFile(src.file)
                        is ReaderPageSource.RemoteUrl -> ManhwaPageInput.RemoteUrl(src.url)
                    }
                }
                val summary = ManhwaPageTranslator.translateChapterPages(
                    context = context,
                    chapterUrl = chapterUrl,
                    pages = inputs,
                    targetLang = translationTargetLang,
                    provider = activeProvider,
                    priorityPageIndex = startPriorityPage,
                    onPageTranslated = { pageIdx, outputFile ->
                        coroutineScope.launch(Dispatchers.Main.immediate) {
                            translatedPageFiles[pageIdx] = outputFile
                        }
                    },
                    onProgress = { done, total ->
                        coroutineScope.launch(Dispatchers.Main.immediate) {
                            translationCompletedPages = done
                            translationTotalPages = total
                        }
                    }
                )
                translatedPageFiles.putAll(summary.translatedPageFiles)
                hasFinishedChapterScan = summary.failedPageCount == 0
                if (summary.translatedPageFiles.isEmpty()) {
                    showTranslatedPages = false
                    if (summary.failedPageCount > 0) {
                        translationErrorMessage = "Failed to translate ${summary.failedPageCount} page(s). Check network and retry."
                    } else {
                        Toast.makeText(
                            context,
                            "No readable speech bubbles found in this chapter",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    if (summary.failedPageCount > 0) {
                        translationErrorMessage = "Translated ${summary.translatedBubbleCount} bubbles (${summary.failedPageCount} page(s) skipped due to network error)."
                    } else {
                        Toast.makeText(
                            context,
                            "Translated ${summary.translatedBubbleCount} speech bubbles to $translationLangShort",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showTranslatedPages = translatedPageFiles.isNotEmpty()
                translationNeedsGoogleSwitch = e is ManhwaGeminiTranslator.MissingOrInvalidGeminiKeyException
                translationErrorMessage = e.message ?: "Translation failed"
            } finally {
                isTranslatingChapter = false
                activeTranslationJob = null
            }
        }
    }

    LaunchedEffect(activeChapter.chapterUrl) {
        runCatching { listState.scrollToItem(0) }
    }

    val currentIndexInSeries = remember(orderedChapters, activeChapter.chapterUrl) {
        orderedChapters.indexOfFirst {
            it.chapterUrl.trimEnd('/').equals(activeChapter.chapterUrl.trimEnd('/'), ignoreCase = true)
        }
    }
    val prevChapter = remember(orderedChapters, currentIndexInSeries) {
        if (currentIndexInSeries > 0) orderedChapters[currentIndexInSeries - 1] else null
    }
    val nextChapter = remember(orderedChapters, currentIndexInSeries) {
        if (currentIndexInSeries >= 0 && currentIndexInSeries < orderedChapters.lastIndex) {
            orderedChapters[currentIndexInSeries + 1]
        } else {
            null
        }
    }

    val currentVisiblePage by remember(listState, pages.size) {
        derivedStateOf {
            if (pages.isEmpty()) 0 else (listState.firstVisibleItemIndex + 1).coerceIn(1, pages.size)
        }
    }
    var sliderDragPage by remember(activeChapter.chapterUrl) { mutableFloatStateOf(0f) }
    var isDraggingSlider by remember { mutableStateOf(false) }

    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { showChrome = !showChrome },
                    onDoubleTap = { isZoomed = !isZoomed }
                )
            }
            .testTag("manhwa_reader_screen")
    ) {
        when {
            isLoading && pages.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(color = accent, strokeWidth = 2.8.dp)
                    Text(
                        text = "Loading ${activeChapter.title}...",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 14.sp
                    )
                }
            }

            errorMessage != null && pages.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.NO_SIGNAL),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(34.dp)
                    )
                    Text(
                        text = errorMessage ?: "Failed to load chapter",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    val isCfError = ManhwaReadScraper.isCloudflareErrorMessage(errorMessage)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { reloadNonce++ },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isCfError) settingsColors.buttonContainer else accent,
                                contentColor = if (isCfError) settingsColors.textPrimary else settingsColors.primaryButtonText
                            ),
                            modifier = Modifier.testTag("manhwa_reader_retry_button")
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
                                modifier = Modifier.testTag("manhwa_reader_verify_site_button")
                            ) {
                                Text("Verify Site", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                        }
                        .testTag("manhwa_reader_pages_list"),
                    contentPadding = PaddingValues(top = 0.dp, bottom = 96.dp + navBottom)
                ) {
                    itemsIndexed(
                        items = pages,
                        key = { idx, src ->
                            when (src) {
                                is ReaderPageSource.LocalFile -> "local_${idx}_${src.file.absolutePath}"
                                is ReaderPageSource.RemoteUrl -> "remote_${idx}_${src.url}"
                            }
                        }
                    ) { idx, src ->
                        val translatedFile = if (showTranslatedPages) translatedPageFiles[idx] else null
                        ReaderPageItem(
                            source = src,
                            translatedFile = translatedFile,
                            pageIndex = idx,
                            isBetaTest = isBetaTest,
                            accent = accent
                        )
                    }

                    if (nextChapter != null) {
                        item(key = "reader_next_chapter_footer") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .clip(CircleShape)
                                        .background(accent)
                                        .clickable(role = Role.Button) {
                                            activeChapter = nextChapter
                                            isZoomed = false
                                        }
                                        .testTag("manhwa_reader_footer_next_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Next: ${nextChapter.title}",
                                        color = settingsColors.primaryButtonText,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Translucent Top Overlay Bar
        AnimatedVisibility(
            visible = showChrome || isTranslatingChapter || translationErrorMessage != null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.80f))
            ) {
                if (showChrome) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = statusBarTop + 6.dp, bottom = 10.dp, start = 8.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onBack)
                                .testTag("manhwa_reader_back_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.BACK),
                                contentDescription = "Back",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = series.title,
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = activeChapter.title,
                                    color = Color.White.copy(alpha = 0.78f),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isOfflineMode) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(accent.copy(alpha = 0.25f))
                                            .padding(horizontal = 6.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = "Offline",
                                            color = accent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        // Chapter-Wide Translate Toggle / Trigger
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    role = Role.Button,
                                    onClick = { handleTranslateAction(forceRescan = false) },
                                    onLongClick = { handleTranslateAction(forceRescan = true) }
                                )
                                .padding(horizontal = 4.dp)
                                .testTag("manhwa_reader_translate_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            val isTranslatedActive = showTranslatedPages && translatedPageFiles.isNotEmpty()
                            Row(
                                modifier = Modifier
                                    .height(34.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isTranslatedActive || isTranslatingChapter) {
                                            accent
                                        } else {
                                            Color.White.copy(alpha = 0.14f)
                                        }
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (isTranslatedActive || isTranslatingChapter) {
                                            accent
                                        } else {
                                            Color.White.copy(alpha = 0.22f)
                                        },
                                        shape = CircleShape
                                    )
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (isTranslatingChapter) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "${translationCompletedPages}/${translationTotalPages.coerceAtLeast(1)}",
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                } else {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.TRANSLATE, isActive = isTranslatedActive),
                                        contentDescription = if (isTranslatedActive) "Show Original Chapter" else "Translate Chapter",
                                        tint = Color.White,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = if (isTranslatedActive) "Translated" else "Translate",
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        // Download / Status action inside Reader
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    when (activeDownload?.status) {
                                        null -> {
                                            viewModel.downloadManhwaChapter(series, activeChapter)
                                            Toast.makeText(context, "Downloading ${activeChapter.title}", Toast.LENGTH_SHORT).show()
                                        }
                                        ManhwaChapterDownloadStatus.QUEUED,
                                        ManhwaChapterDownloadStatus.FETCHING_PAGES,
                                        ManhwaChapterDownloadStatus.DOWNLOADING -> {
                                            viewModel.pauseManhwaChapterDownload(activeDownload.id)
                                        }
                                        ManhwaChapterDownloadStatus.PAUSED,
                                        ManhwaChapterDownloadStatus.FAILED -> {
                                            viewModel.resumeManhwaChapterDownload(activeDownload.id)
                                        }
                                        ManhwaChapterDownloadStatus.COMPLETED -> {
                                            Toast.makeText(context, "Chapter saved offline", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                                .testTag("manhwa_reader_download_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            val isDone = isOfflineMode || activeDownload?.status == ManhwaChapterDownloadStatus.COMPLETED
                            Icon(
                                imageVector = appIcon(
                                    if (isDone) AppIconRole.CHECK_CIRCLE else AppIconRole.DOWNLOAD,
                                    isActive = isDone
                                ),
                                contentDescription = if (isDone) "Saved Offline" else "Download Chapter",
                                tint = if (isDone) accent else Color.White,
                                modifier = Modifier.size(21.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) {
                                    val nowSaved = viewModel.toggleSaveManhwa(series)
                                    Toast.makeText(
                                        context,
                                        if (nowSaved) "Saved to Manhwa" else "Removed from Saved",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                .testTag("manhwa_reader_bookmark_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.BOOKMARK, isActive = isSaved),
                                contentDescription = if (isSaved) "Remove from Saved" else "Save Series",
                                tint = if (isSaved) accent else Color.White,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }

                if (isTranslatingChapter) {
                    val progressFraction = if (translationTotalPages > 0) {
                        (translationCompletedPages.toFloat() / translationTotalPages.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                top = if (showChrome) 0.dp else statusBarTop + 6.dp,
                                start = 14.dp,
                                end = 14.dp,
                                bottom = 10.dp
                            )
                            .testTag("manhwa_reader_translation_progress_banner"),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Scanning chapter ($translationCompletedPages / $translationTotalPages) · ${translationProvider.displayName} → $translationLangShort",
                                color = Color.White.copy(alpha = 0.90f),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )
                            Text(
                                text = "Cancel",
                                color = accent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        activeTranslationJob?.cancel()
                                        activeTranslationJob = null
                                        isTranslatingChapter = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("manhwa_reader_translate_cancel_button")
                            )
                        }
                        LinearProgressIndicator(
                            progress = { progressFraction },
                            color = accent,
                            trackColor = Color.White.copy(alpha = 0.16f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                        )
                    }
                }

                translationErrorMessage?.let { errText ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                top = if (showChrome || isTranslatingChapter) 0.dp else statusBarTop + 6.dp,
                                start = 14.dp,
                                end = 10.dp,
                                bottom = 10.dp
                            )
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFFB3261E).copy(alpha = 0.28f))
                            .border(1.dp, Color(0xFFFF8A80).copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("manhwa_reader_translation_error_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = errText,
                            color = Color.White,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (translationNeedsGoogleSwitch) {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        viewModel.updateSettings(
                                            settings.copy(manhwaTranslationProvider = ManhwaTranslationProvider.GOOGLE.id)
                                        )
                                        translationErrorMessage = null
                                        translationNeedsGoogleSwitch = false
                                        handleTranslateAction(
                                            forceRescan = true,
                                            overrideProvider = ManhwaTranslationProvider.GOOGLE
                                        )
                                    }
                                    .padding(horizontal = 8.dp)
                                    .testTag("manhwa_reader_translate_use_google_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Use Google",
                                    color = accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        translationErrorMessage = null
                                        handleTranslateAction(forceRescan = true)
                                    }
                                    .padding(horizontal = 8.dp)
                                    .testTag("manhwa_reader_translate_retry_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "Retry",
                                    color = accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .clickable {
                                    translationErrorMessage = null
                                    translationNeedsGoogleSwitch = false
                                }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Dismiss",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }

        // Translucent Bottom Navigation & Page Jump Bar
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.80f))
                    .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = navBottom + 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (pages.size > 1) {
                    val sliderVal = if (isDraggingSlider) {
                        sliderDragPage
                    } else {
                        currentVisiblePage.toFloat().coerceIn(1f, pages.size.toFloat())
                    }
                    Slider(
                        value = sliderVal,
                        onValueChange = {
                            isDraggingSlider = true
                            sliderDragPage = it
                        },
                        onValueChangeFinished = {
                            val targetIdx = (sliderDragPage.roundToInt() - 1).coerceIn(0, pages.lastIndex)
                            isDraggingSlider = false
                            coroutineScope.launch {
                                listState.scrollToItem(targetIdx)
                            }
                        },
                        valueRange = 1f..pages.size.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = accent,
                            activeTrackColor = accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(28.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .height(48.dp)
                            .clip(CircleShape)
                            .clickable(enabled = prevChapter != null, role = Role.Button) {
                                prevChapter?.let {
                                    activeChapter = it
                                    isZoomed = false
                                }
                            }
                            .padding(horizontal = 12.dp)
                            .testTag("manhwa_reader_prev_chapter_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.BACK),
                                contentDescription = "Previous Chapter",
                                tint = if (prevChapter != null) Color.White else Color.White.copy(alpha = 0.3f),
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Prev",
                                color = if (prevChapter != null) Color.White else Color.White.copy(alpha = 0.3f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Text(
                        text = if (pages.isNotEmpty()) {
                            "${currentVisiblePage} / ${pages.size}"
                        } else {
                            "—"
                        },
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    Box(
                        modifier = Modifier
                            .height(48.dp)
                            .clip(CircleShape)
                            .clickable(enabled = nextChapter != null, role = Role.Button) {
                                nextChapter?.let {
                                    activeChapter = it
                                    isZoomed = false
                                }
                            }
                            .padding(horizontal = 12.dp)
                            .testTag("manhwa_reader_next_chapter_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Next",
                                color = if (nextChapter != null) Color.White else Color.White.copy(alpha = 0.3f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Icon(
                                imageVector = appIcon(AppIconRole.CHEVRON_FORWARD),
                                contentDescription = "Next Chapter",
                                tint = if (nextChapter != null) Color.White else Color.White.copy(alpha = 0.3f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }
        }

        if (showVerifySheet) {
            ManhwaCloudflareVerifySheet(
                targetUrl = activeChapter.chapterUrl,
                order = null,
                onVerified = {
                    showVerifySheet = false
                    reloadNonce++
                },
                onDismissRequest = { showVerifySheet = false }
            )
        }
    }
}

@Composable
private fun ReaderPageItem(
    source: ReaderPageSource,
    translatedFile: File?,
    pageIndex: Int,
    isBetaTest: Boolean,
    accent: Color
) {
    val context = LocalContext.current
    var isLoaded by remember(source) { mutableStateOf(false) }
    var isError by remember(source) { mutableStateOf(false) }
    var retryNonce by remember(source) { mutableIntStateOf(0) }

    val originalKey = remember(source) {
        when (source) {
            is ReaderPageSource.LocalFile -> source.file.absolutePath
            is ReaderPageSource.RemoteUrl -> source.url
        }
    }
    val modelData: Any = translatedFile ?: when (source) {
        is ReaderPageSource.LocalFile -> source.file
        is ReaderPageSource.RemoteUrl -> source.url
    }
    val translatedStamp = translatedFile?.lastModified() ?: 0L

    val request = remember(modelData, translatedStamp, retryNonce, context, originalKey) {
        ImageRequest.Builder(context)
            .data(modelData)
            .apply {
                if (translatedFile != null) {
                    memoryCacheKey("${translatedFile.absolutePath}_$translatedStamp")
                    placeholderMemoryCacheKey(originalKey)
                } else {
                    memoryCacheKey(originalKey)
                    if (source is ReaderPageSource.RemoteUrl) {
                        addHeader("Referer", "${ManhwaReadScraper.BASE_URL}/")
                    }
                }
            }
            .crossfade(false)
            .allowHardware(true)
            .build()
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        if (!isLoaded && !isError) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .background(Color(0xFF141418)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        color = accent.copy(alpha = 0.75f),
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "Page ${pageIndex + 1}",
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 12.sp
                    )
                }
            }
        }

        if (isError) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(Color(0xFF18181D))
                    .clickable {
                        isError = false
                        isLoaded = false
                        retryNonce++
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.REFRESH),
                        contentDescription = "Retry page ${pageIndex + 1}",
                        tint = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = "Page ${pageIndex + 1} failed · Tap to retry",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 12.5.sp
                    )
                }
            }
        } else {
            AsyncImage(
                model = request,
                contentDescription = "Page ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                onSuccess = {
                    isLoaded = true
                    isError = false
                },
                onError = {
                    isLoaded = true
                    isError = true
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .privacyImageBlur(isBetaTest)
            )
        }
    }
}
