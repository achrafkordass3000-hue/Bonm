package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.request.ImageRequest
import com.example.data.TestDefaults
import com.example.data.local.entity.normalizeStudioConfigKey
import com.example.data.local.entity.parseStudioLogoConfigs
import com.example.network.StashDbApiService
import com.example.network.StashStudioRef
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.AppTophead
import com.example.ui.components.LocalScreenTransitionSettledState
import com.example.ui.components.NavIconType
import com.example.ui.components.PrivacyScrim
import com.example.ui.components.SafeScreenBackHandler
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsNavigationChevron
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.ShimmerBrush
import com.example.ui.components.TopheadSearchActionButton
import com.example.ui.components.awaitScreenTransitionSettled
import com.example.ui.components.handleScreenBack
import com.example.ui.components.isAppLightTheme
import com.example.ui.components.rememberResolvedStudioCircleBackground
import com.example.ui.components.rememberSceneCoverRevealState
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.privacyImageBlur
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubStudiosScreen(
    viewModel: MainViewModel,
    parentStudioId: String?,
    parentStudioName: String,
    isJavStash: Boolean = false,
    preloadedSubStudios: List<StashStudioRef> = emptyList(),
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val settingsColors = rememberSettingsColors()
    val isLight = isAppLightTheme()
    val circleBorderColor = if (isLight) Color.Black.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.90f)
    val transitionSettledState = LocalScreenTransitionSettledState.current

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val allStudios by viewModel.allStudios.collectAsStateWithLifecycle()
    val studioLogoConfigs = remember(settings.studioLogoConfigsJson) {
        parseStudioLogoConfigs(settings.studioLogoConfigsJson)
    }

    val cleanParentName = parentStudioName.trim().ifBlank { "Studio" }
    val screenKey = remember(parentStudioId, cleanParentName, isJavStash) {
        "sub_${if (isJavStash) "jav" else "stash"}_${parentStudioId.orEmpty().trim()}_${cleanParentName.lowercase()}"
    }

    var searchQuery by rememberSaveable(screenKey) { mutableStateOf("") }
    var isSearchExpanded by rememberSaveable(screenKey) { mutableStateOf(false) }

    val initialCached = remember(parentStudioId, isJavStash, preloadedSubStudios) {
        if (preloadedSubStudios.isNotEmpty()) {
            preloadedSubStudios
        } else {
            parentStudioId?.trim()?.takeIf { it.isNotEmpty() }?.let { id ->
                StashDbApiService.getCachedStudioDetail(id, isJavStash = isJavStash)?.childStudios
            }.orEmpty()
        }
    }

    var subStudios by remember(screenKey) { mutableStateOf(initialCached) }
    var isLoading by remember(screenKey) { mutableStateOf(initialCached.isEmpty()) }
    var errorMessage by remember(screenKey) { mutableStateOf<String?>(null) }

    suspend fun loadSubStudios(forceRefresh: Boolean) {
        if (subStudios.isEmpty()) {
            isLoading = true
        }
        errorMessage = null
        try {
            val apiKey = if (isJavStash) {
                settings.javstashApiKey.ifBlank { TestDefaults.JAVSTASH_KEY }
            } else {
                settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
            }
            val resolved = StashDbApiService.resolveStudioHierarchy(
                studioId = parentStudioId,
                studioName = cleanParentName,
                apiKey = apiKey,
                isJavStash = isJavStash,
                forceRefresh = forceRefresh
            )
            if (resolved != null) {
                subStudios = resolved.childStudios
            } else if (subStudios.isEmpty()) {
                errorMessage = "Could not load sub studios for $cleanParentName"
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (subStudios.isEmpty()) {
                errorMessage = e.message ?: "Failed to load sub studios"
            }
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(screenKey) {
        if (subStudios.isEmpty()) {
            awaitScreenTransitionSettled(transitionSettledState)
            loadSubStudios(forceRefresh = false)
        }
    }

    SafeScreenBackHandler {
        handleScreenBack(
            hasActiveOverlay = false,
            onDismissOverlay = {},
            isSearchExpanded = isSearchExpanded,
            searchQuery = searchQuery,
            onClearSearch = { searchQuery = "" },
            onCollapseSearch = { isSearchExpanded = false },
            clearSearchOnHeaderBack = false,
            onExitScreen = onBack
        )
    }

    val visibleSubStudios = remember(
        subStudios,
        settings.enableStudioFilter,
        settings.blockedStudioIds,
        settings.blockedStudioNames
    ) {
        subStudios.filterNot { sub ->
            viewModel.isStudioBlocked(sub.id, sub.name, settings)
        }
    }

    val filteredSubStudios = remember(visibleSubStudios, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) {
            visibleSubStudios
        } else {
            visibleSubStudios.filter { it.name.lowercase().contains(q) }
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            focusManager.clearFocus()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = settingsColors.background,
        contentWindowInsets = WindowInsets.statusBars,
        topBar = {
            AppTophead(
                title = "Sub Studios",
                navIconType = NavIconType.BACK,
                onNavClick = {
                    handleScreenBack(
                        hasActiveOverlay = false,
                        onDismissOverlay = {},
                        isSearchExpanded = isSearchExpanded,
                        searchQuery = searchQuery,
                        onClearSearch = { searchQuery = "" },
                        onCollapseSearch = { isSearchExpanded = false },
                        clearSearchOnHeaderBack = true,
                        onExitScreen = onBack
                    )
                },
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                isSearchExpanded = isSearchExpanded,
                onSearchExpandedChange = { isSearchExpanded = it },
                searchPlaceholder = "Search sub studios of $cleanParentName...",
                searchTestTag = "sub_studios_search_input",
                onSearchSubmit = { focusManager.clearFocus() },
                showBorder = false,
                actions = {
                    TopheadSearchActionButton(
                        isExpanded = isSearchExpanded,
                        onToggle = {
                            if (isSearchExpanded) {
                                isSearchExpanded = false
                                searchQuery = ""
                            } else {
                                isSearchExpanded = true
                            }
                        },
                        contentDescription = "Search Sub Studios",
                        testTag = "sub_studios_search_button"
                    )
                }
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(settingsColors.background)
        ) {
            when {
                isLoading && visibleSubStudios.isEmpty() -> {
                    val shimmerBrush = ShimmerBrush(targetValue = 900f)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 600.dp)
                                .padding(horizontal = SettingsTokens.PageGutter)
                        ) {
                            SettingsSectionHeader(text = "$cleanParentName · Sub Studios")
                            Spacer(modifier = Modifier.height(8.dp))
                            repeat(6) { idx ->
                                val shape = directoryGroupedItemShape(index = idx, totalCount = 6)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(shape)
                                        .background(settingsColors.cardContainer)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = SettingsTokens.RowMinHeightTwoLine)
                                            .padding(horizontal = SettingsTokens.RowHorizontalPadding, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(50.dp)
                                                .clip(CircleShape)
                                                .background(settingsColors.buttonContainer)
                                                .background(shimmerBrush)
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(0.55f)
                                                    .height(14.dp)
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(settingsColors.buttonContainer)
                                                    .background(shimmerBrush)
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth(0.32f)
                                                    .height(10.dp)
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(settingsColors.buttonContainer)
                                                    .background(shimmerBrush)
                                            )
                                        }
                                    }
                                    if (idx < 5) {
                                        SettingsDivider(colors = settingsColors)
                                    }
                                }
                            }
                        }
                    }
                }

                errorMessage != null && visibleSubStudios.isEmpty() -> {
                    DirectoryEmptyStateCard(
                        icon = appIcon(AppIconRole.STUDIO),
                        title = "Unable to load sub studios",
                        subtitle = errorMessage ?: "Check your connection and try again.",
                        actionLabel = "Retry",
                        onActionClick = {
                            coroutineScope.launch {
                                loadSubStudios(forceRefresh = true)
                            }
                        },
                        usePrimaryCta = true,
                        actionTestTag = "sub_studios_retry_button",
                        colors = settingsColors,
                        modifier = Modifier.padding(top = 12.dp, bottom = 96.dp)
                    )
                }

                visibleSubStudios.isEmpty() -> {
                    DirectoryEmptyStateCard(
                        icon = appIcon(AppIconRole.STUDIO),
                        title = "No sub studios",
                        subtitle = "$cleanParentName doesn't have any sub studios listed on ${if (isJavStash) "JAVStash" else "StashDB"}.",
                        colors = settingsColors,
                        modifier = Modifier.padding(top = 12.dp, bottom = 96.dp)
                    )
                }

                filteredSubStudios.isEmpty() -> {
                    DirectoryEmptyStateCard(
                        icon = appIcon(AppIconRole.SEARCH),
                        title = "No sub studios found",
                        subtitle = "No sub studios of $cleanParentName match \"$searchQuery\".",
                        actionLabel = "Clear Search",
                        onActionClick = { searchQuery = "" },
                        usePrimaryCta = false,
                        actionTestTag = "sub_studios_clear_search_button",
                        colors = settingsColors,
                        modifier = Modifier.padding(top = 12.dp, bottom = 96.dp)
                    )
                }

                else -> {
                    val totalCount = filteredSubStudios.size
                    val sectionTitle = remember(cleanParentName, totalCount, searchQuery) {
                        if (searchQuery.isNotBlank()) {
                            "Matching Sub Studios · $totalCount"
                        } else {
                            "$cleanParentName · $totalCount Sub ${if (totalCount == 1) "Studio" else "Studios"}"
                        }
                    }

                    LazyColumn(
                        state = listState,
                        horizontalAlignment = Alignment.CenterHorizontally,
                        contentPadding = PaddingValues(top = 8.dp, bottom = 120.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("sub_studios_screen_list")
                    ) {
                        item(
                            key = "sub_studios_section_header",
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
                            items = filteredSubStudios,
                            key = { _, sub -> sub.id },
                            contentType = { _, _ -> "sub_studio_row" }
                        ) { index, sub ->
                            val isBetaTest = LocalBetaTestPrivacy.current
                            val matchedFollowedEntity = remember(allStudios, sub.id, sub.name, isJavStash) {
                                allStudios.firstOrNull { saved ->
                                    saved.isJavStash == isJavStash && (
                                        (!saved.stashDbId.isNullOrBlank() && saved.stashDbId == sub.id) ||
                                            saved.id == sub.id ||
                                            saved.name.trim().equals(sub.name.trim(), ignoreCase = true)
                                        )
                                }
                            }
                            val isFollowed = matchedFollowedEntity != null
                            val cachedLogo = remember(sub.name) {
                                StashDbApiService.getCachedStudioLogo(sub.name)
                            }
                            val immediateLogoUrl = remember(
                                sub.logoUrl,
                                matchedFollowedEntity?.logoUrl,
                                matchedFollowedEntity?.imageUrl,
                                cachedLogo
                            ) {
                                matchedFollowedEntity?.logoUrl?.trim()?.takeIf { it.isNotEmpty() }
                                    ?: matchedFollowedEntity?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
                                    ?: sub.logoUrl?.trim()?.takeIf { it.isNotEmpty() }
                                    ?: cachedLogo
                            }
                            var resolvedLogoUrl by remember(sub.id, immediateLogoUrl) { mutableStateOf<String?>(null) }
                            LaunchedEffect(sub.id, sub.name, isJavStash, immediateLogoUrl) {
                                if (immediateLogoUrl.isNullOrBlank() && sub.name.isNotBlank()) {
                                    awaitScreenTransitionSettled(transitionSettledState)
                                    resolvedLogoUrl = StashDbApiService.resolveStudioLogoFromStashDb(
                                        studioName = sub.name,
                                        apiKey = if (isJavStash) {
                                            settings.javstashApiKey.ifBlank { TestDefaults.JAVSTASH_KEY }
                                        } else {
                                            settings.stashDbApiKey.ifBlank { TestDefaults.STASHDB_KEY }
                                        },
                                        isJavStash = isJavStash
                                    )
                                }
                            }
                            val effectiveLogoUrl = immediateLogoUrl ?: resolvedLogoUrl
                            val manualBgHex = remember(matchedFollowedEntity?.logoBgColor, sub.name, studioLogoConfigs) {
                                matchedFollowedEntity?.logoBgColor?.trim()?.takeIf { it.isNotEmpty() }
                                    ?: studioLogoConfigs[normalizeStudioConfigKey(sub.name)]?.circleBgColorHex?.trim()?.takeIf { it.isNotEmpty() }
                            }
                            val studioCircleBg = rememberResolvedStudioCircleBackground(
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
                                                viewModel.navigateTo(
                                                    ScreenState.HomeStudio(
                                                        studioId = sub.id,
                                                        studioName = sub.name,
                                                        isJavStash = isJavStash
                                                    )
                                                )
                                            }
                                            .padding(
                                                start = SettingsTokens.RowHorizontalPadding,
                                                end = 12.dp,
                                                top = 10.dp,
                                                bottom = 10.dp
                                            )
                                            .testTag("sub_studio_row_${sub.id}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        if (!effectiveLogoUrl.isNullOrBlank()) {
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
                                                label = "sub_studio_logo_reveal"
                                            )

                                            Box(
                                                modifier = Modifier
                                                    .size(50.dp)
                                                    .clip(CircleShape)
                                                    .background(studioCircleBg)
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
                                                if (!isLogoError) {
                                                    AsyncImage(
                                                        model = imageRequest,
                                                        contentDescription = sub.name,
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
                                                } else {
                                                    Icon(
                                                        imageVector = appIcon(AppIconRole.STUDIO),
                                                        contentDescription = null,
                                                        tint = settingsColors.textSecondary,
                                                        modifier = Modifier.size(24.dp)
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

                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = sub.name,
                                                color = settingsColors.textPrimary,
                                                fontSize = 16.sp,
                                                lineHeight = 21.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val subtitleText = when {
                                                sub.hasChildStudios && isFollowed -> "Following · Has sub studios"
                                                sub.hasChildStudios -> "Has sub studios"
                                                isFollowed -> "Following"
                                                else -> if (isJavStash) "JAVStash Sub Studio" else "StashDB Sub Studio"
                                            }
                                            Text(
                                                text = subtitleText,
                                                color = settingsColors.textSecondary,
                                                fontSize = 12.2.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        IconButton(
                                            onClick = {
                                                viewModel.toggleSaveStudio(
                                                    studioId = sub.id,
                                                    studioName = sub.name,
                                                    studioLogo = effectiveLogoUrl,
                                                    isJavStash = isJavStash
                                                )
                                            },
                                            modifier = Modifier
                                                .size(48.dp)
                                                .testTag("sub_studio_heart_${sub.id}")
                                        ) {
                                            Icon(
                                                imageVector = appIcon(AppIconRole.HEART, isActive = isFollowed),
                                                contentDescription = if (isFollowed) "Unfollow ${sub.name}" else "Follow ${sub.name}",
                                                tint = settingsColors.textPrimary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }

                                        SettingsNavigationChevron()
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
}
