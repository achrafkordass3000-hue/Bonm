package com.example.ui.screens

import android.Manifest
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.NotificationEntity
import com.example.data.local.entity.StudioEntity
import com.example.data.util.SceneNotificationHelper
import com.example.ui.MainViewModel
import com.example.ui.components.GroupedCard
import com.example.ui.components.SettingsBottomSheetOptionRow
import com.example.ui.components.SettingsCircleIconButton
import com.example.ui.components.SettingsColors
import com.example.ui.components.SettingsConfirmBottomSheet
import com.example.ui.components.SettingsDivider
import com.example.ui.components.SettingsExpandableVisibility
import com.example.ui.components.SettingsModalBottomSheet
import com.example.ui.components.SettingsSectionHeader
import com.example.ui.components.SettingsTokens
import com.example.ui.components.applyActorZoomAndPan
import com.example.ui.components.rememberSettingsColors
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalBetaTestPrivacy
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.ui.theme.parseHexColor
import com.example.ui.theme.privacyImageBlur
import java.util.concurrent.TimeUnit

enum class NotificationFilterTab(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    ACTORS("Actors"),
    STUDIOS("Studios"),
    CATALOGUES("Catalogues")
}

private val failedNotificationBackfillKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    viewModel: MainViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = rememberSettingsColors()
    val accent = LocalAccentColor.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    com.example.ui.components.SafeScreenBackHandler(onBack = onBack)

    val notifications by viewModel.allNotifications.collectAsStateWithLifecycle()
    val unreadCount by viewModel.unreadNotificationsCount.collectAsStateWithLifecycle()
    val isChecking by viewModel.isCheckingNotifications.collectAsStateWithLifecycle()
    val allActors by viewModel.allActors.collectAsStateWithLifecycle()
    val allStudios by viewModel.allStudios.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val customPornhubCatalogues by viewModel.customPornhubCatalogues.collectAsStateWithLifecycle()
    val customXhamsterCatalogues by viewModel.customXhamsterCatalogues.collectAsStateWithLifecycle()
    val deletedCatalogIds by viewModel.deletedCatalogIds.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableStateOf(NotificationFilterTab.ALL) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var showClearConfirmSheet by remember { mutableStateOf(false) }

    // Track in-flight row collapse animations so each notification smoothly shrinks before Room removal
    val deletingIds = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(notifications) {
        val currentIds = notifications.map { it.id }.toHashSet()
        val staleKeys = deletingIds.keys.filter { it !in currentIds }
        staleKeys.forEach { deletingIds.remove(it) }
    }

    val requestAnimatedDelete: (String) -> Unit = { notificationId ->
        if (deletingIds[notificationId] != true) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            deletingIds[notificationId] = true
            coroutineScope.launch {
                delay(400L)
                viewModel.deleteNotification(notificationId)
            }
        }
    }

    var hasSystemNotificationPermission by remember {
        mutableStateOf(SceneNotificationHelper.hasNotificationPermission(context))
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasSystemNotificationPermission = granted && SceneNotificationHelper.hasNotificationPermission(context)
        if (granted) {
            Toast.makeText(context, "Phone notifications enabled", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasSystemNotificationPermission = SceneNotificationHelper.hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val transitionSettledState = com.example.ui.components.LocalScreenTransitionSettledState.current

    LaunchedEffect(Unit) {
        com.example.ui.components.awaitScreenTransitionSettled(transitionSettledState)
        SceneNotificationHelper.ensureChannelCreated(context)
        hasSystemNotificationPermission = SceneNotificationHelper.hasNotificationPermission(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasSystemNotificationPermission &&
            !SceneNotificationHelper.hasRequestedRuntimePermission(context)
        ) {
            SceneNotificationHelper.markRuntimePermissionRequested(context)
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(allStudios, allActors) {
        viewModel.reconcileUnreadSubStudioNotifications()
    }

    val runManualRefreshCheck: () -> Unit = {
        if (!isChecking) {
            viewModel.checkNewScenesForNotifications { newFound ->
                val msg = if (newFound > 0) {
                    "Found $newFound new notification${if (newFound > 1) "s" else ""}!"
                } else {
                    "Everything is up to date"
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val savedOnlyhavenCreators by viewModel.savedOnlyhavenCreators.collectAsStateWithLifecycle()
    val backgroundSyncState by viewModel.backgroundSyncState.collectAsStateWithLifecycle()

    val actorCount = remember(notifications) {
        notifications.count {
            it.sourceType.equals("ACTOR", ignoreCase = true) ||
                it.sourceType.equals("ONLYHAVEN_CREATOR", ignoreCase = true)
        }
    }
    val studioCount = remember(notifications) {
        notifications.count { it.sourceType.equals("STUDIO", ignoreCase = true) }
    }
    val catalogueCount = remember(notifications) {
        notifications.count { it.sourceType.equals("CATALOGUE", ignoreCase = true) }
    }
    val monitoredOnlyhavenCount = remember(
        backgroundSyncState.onlyhavenNotificationsEnabled,
        savedOnlyhavenCreators
    ) {
        if (backgroundSyncState.onlyhavenNotificationsEnabled) savedOnlyhavenCreators.size else 0
    }
    val monitoredCataloguesCount = remember(
        backgroundSyncState.sexMexNotificationsEnabled,
        backgroundSyncState.pornhubNotificationsEnabled,
        backgroundSyncState.enabledPornhubCatalogueIds,
        backgroundSyncState.xhamsterNotificationsEnabled,
        backgroundSyncState.enabledXhamsterCatalogueIds,
        deletedCatalogIds,
        customPornhubCatalogues,
        customXhamsterCatalogues
    ) {
        val deleted = deletedCatalogIds.map { it.trim().lowercase() }.toSet()
        val sexMexKey = com.example.notifications.NotificationSyncEngine.SEXMEX_CATALOG_ID.trim().lowercase()
        val sexMex = if (backgroundSyncState.sexMexNotificationsEnabled && sexMexKey !in deleted) 1 else 0
        val phCount = if (backgroundSyncState.pornhubNotificationsEnabled) {
            customPornhubCatalogues.count { cat ->
                val key = cat.id.trim().lowercase()
                key in backgroundSyncState.enabledPornhubCatalogueIds && key !in deleted
            }
        } else 0
        val xhCount = if (backgroundSyncState.xhamsterNotificationsEnabled) {
            customXhamsterCatalogues.count { cat ->
                val key = cat.id.trim().lowercase()
                key in backgroundSyncState.enabledXhamsterCatalogueIds && key !in deleted
            }
        } else 0
        sexMex + phCount + xhCount
    }
    val customCatalogueAvatarById = remember(customPornhubCatalogues, customXhamsterCatalogues) {
        buildMap<String, String> {
            customPornhubCatalogues.forEach { cat ->
                if (cat.avatarUrl.isNotBlank()) put(cat.id.trim().lowercase(), cat.avatarUrl.trim())
            }
            customXhamsterCatalogues.forEach { cat ->
                if (cat.avatarUrl.isNotBlank()) put(cat.id.trim().lowercase(), cat.avatarUrl.trim())
            }
        }
    }

    val filteredNotifications = remember(notifications, selectedTab) {
        when (selectedTab) {
            NotificationFilterTab.ALL -> notifications
            NotificationFilterTab.UNREAD -> notifications.filter { !it.isRead }
            NotificationFilterTab.ACTORS -> notifications.filter {
                it.sourceType.equals("ACTOR", ignoreCase = true) ||
                    it.sourceType.equals("ONLYHAVEN_CREATOR", ignoreCase = true)
            }
            NotificationFilterTab.STUDIOS -> notifications.filter { it.sourceType.equals("STUDIO", ignoreCase = true) }
            NotificationFilterTab.CATALOGUES -> notifications.filter { it.sourceType.equals("CATALOGUE", ignoreCase = true) }
        }
    }

    val unreadFiltered = remember(filteredNotifications) {
        filteredNotifications.filter { !it.isRead }
    }
    val earlierFiltered = remember(filteredNotifications) {
        filteredNotifications.filter { it.isRead }
    }

    val notificationsListState = com.example.ui.components.rememberRestorableLazyListState(
        scrollKey = "notifications_list_${selectedTab.name}",
        viewModel = viewModel,
        itemCount = filteredNotifications.size
    )

    val savedNonSexMexActorIndex = remember(allActors) {
        com.example.data.util.ActorLookupIndex(
            allActors.filterNot { com.example.network.SexMexScraper.isSexMexActorId(it.stashDbId) }
        )
    }
    val followedSexMexActors = remember(allActors) {
        allActors.filter { com.example.network.SexMexScraper.isSexMexActorId(it.stashDbId) }
    }

    val studiosByLookupKey = remember(allStudios) {
        buildMap<String, StudioEntity> {
            allStudios.forEach { studio ->
                if (studio.id.isNotBlank()) put("id:${studio.id.trim().lowercase()}", studio)
                if (!studio.stashDbId.isNullOrBlank()) put("stash:${studio.stashDbId.trim().lowercase()}", studio)
                if (studio.name.isNotBlank()) put("name:${studio.name.trim().lowercase()}", studio)
            }
        }
    }

    // Header Filter & Actions Bottom Sheet (Settings UI Design Language)
    if (showFilterSheet) {
        SettingsModalBottomSheet(
            title = "Filter Notifications",
            subtitle = "Choose which updates appear in your feed",
            onDismissRequest = { showFilterSheet = false },
            colors = colors
        ) {
            SettingsSectionHeader(text = "Category")
            GroupedCard(colors = colors) {
                NotificationFilterTab.entries.forEachIndexed { index, tab ->
                    val count = when (tab) {
                        NotificationFilterTab.ALL -> notifications.size
                        NotificationFilterTab.UNREAD -> unreadCount
                        NotificationFilterTab.ACTORS -> actorCount
                        NotificationFilterTab.STUDIOS -> studioCount
                        NotificationFilterTab.CATALOGUES -> catalogueCount
                    }
                    val iconRole = when (tab) {
                        NotificationFilterTab.ALL -> AppIconRole.NOTIFICATION
                        NotificationFilterTab.UNREAD -> AppIconRole.NOTIFICATION
                        NotificationFilterTab.ACTORS -> AppIconRole.ACTOR
                        NotificationFilterTab.STUDIOS -> AppIconRole.STUDIO
                        NotificationFilterTab.CATALOGUES -> AppIconRole.VIDEO_LIBRARY
                    }
                    val isSelected = selectedTab == tab
                    SettingsBottomSheetOptionRow(
                        title = tab.label,
                        subtitle = when (tab) {
                            NotificationFilterTab.ALL -> "Show all actor, studio, and catalogue updates"
                            NotificationFilterTab.UNREAD -> "Only updates you haven't opened yet"
                            NotificationFilterTab.ACTORS -> "New scenes from saved actors"
                            NotificationFilterTab.STUDIOS -> "New scenes from saved studios"
                            NotificationFilterTab.CATALOGUES -> "New scenes from SexMex, PornHub & xHamster"
                        },
                        iconRole = iconRole,
                        selected = isSelected,
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) accent.copy(alpha = 0.16f) else colors.buttonContainer
                                        )
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = count.toString(),
                                        color = if (isSelected) accent else colors.textSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.CHECK),
                                        contentDescription = "Selected",
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        onClick = {
                            selectedTab = tab
                            showFilterSheet = false
                        },
                        colors = colors,
                        modifier = Modifier.testTag("notifications_filter_${tab.name.lowercase()}")
                    )
                    if (index < NotificationFilterTab.entries.lastIndex) {
                        SettingsDivider(colors = colors)
                    }
                }
            }

            if (unreadCount > 0 || notifications.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))
                SettingsSectionHeader(text = "Quick Actions")
                GroupedCard(colors = colors) {
                    if (unreadCount > 0) {
                        SettingsBottomSheetOptionRow(
                            title = "Mark All as Read",
                            subtitle = "$unreadCount unread notification${if (unreadCount == 1) "" else "s"}",
                            iconRole = AppIconRole.CHECK,
                            onClick = {
                                viewModel.markAllNotificationsAsRead()
                                showFilterSheet = false
                                Toast.makeText(context, "All notifications marked as read", Toast.LENGTH_SHORT).show()
                            },
                            colors = colors,
                            modifier = Modifier.testTag("notifications_mark_all_read_button")
                        )
                    }
                    if (unreadCount > 0 && notifications.isNotEmpty()) {
                        SettingsDivider(colors = colors)
                    }
                    if (notifications.isNotEmpty()) {
                        SettingsBottomSheetOptionRow(
                            title = "Clear All Notifications",
                            subtitle = "Remove all ${notifications.size} notifications from history",
                            iconRole = AppIconRole.DELETE,
                            danger = true,
                            onClick = {
                                showFilterSheet = false
                                showClearConfirmSheet = true
                            },
                            colors = colors,
                            modifier = Modifier.testTag("notifications_clear_all_button")
                        )
                    }
                }
            }
        }
    }

    if (showClearConfirmSheet) {
        SettingsConfirmBottomSheet(
            title = "Clear Notifications",
            subtitle = "This action cannot be undone",
            message = "Are you sure you want to remove all notifications from your history?",
            confirmLabel = "Clear All",
            cancelLabel = "Cancel",
            isDanger = true,
            iconRole = AppIconRole.DELETE,
            cancelTestTag = "notifications_cancel_clear_button",
            confirmTestTag = "notifications_confirm_clear_button",
            onConfirm = {
                viewModel.clearAllNotifications()
                showClearConfirmSheet = false
                Toast.makeText(context, "Notifications cleared", Toast.LENGTH_SHORT).show()
            },
            onDismissRequest = { showClearConfirmSheet = false },
            colors = colors
        )
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val subtitleText = when {
        isChecking -> "Checking saved updates..."
        selectedTab != NotificationFilterTab.ALL -> "${selectedTab.label} · ${filteredNotifications.size} item${if (filteredNotifications.size == 1) "" else "s"}"
        unreadCount > 0 -> "All · $unreadCount unread"
        notifications.isNotEmpty() -> "All · ${notifications.size} total"
        else -> buildList {
            val totalModels = allActors.size + monitoredOnlyhavenCount
            if (totalModels > 0) add("$totalModels actor${if (totalModels == 1) "" else "s"}")
            if (allStudios.isNotEmpty()) add("${allStudios.size} studio${if (allStudios.size == 1) "" else "s"}")
            if (monitoredCataloguesCount > 0) add("$monitoredCataloguesCount catalogue${if (monitoredCataloguesCount == 1) "" else "s"}")
        }.joinToString(" · ").ifEmpty { "0 sources monitored" }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            NotificationsSettingsTopBar(
                subtitle = subtitleText,
                statusBarTopPadding = statusBarTopPadding,
                isFilterActive = selectedTab != NotificationFilterTab.ALL,
                onBack = onBack,
                onOpenFilterSheet = { showFilterSheet = true },
                colors = colors,
                accent = accent
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = paddingValues.calculateTopPadding())
        ) {
            // Smooth expandable matte permission card
            SettingsExpandableVisibility(
                visible = !hasSystemNotificationPermission,
                label = "notifications_permission_card"
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = SettingsTokens.PageGutter,
                            end = SettingsTokens.PageGutter,
                            top = 4.dp,
                            bottom = 12.dp
                        )
                ) {
                    GroupedCard(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        colors = colors
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(colors.buttonContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = appIcon(AppIconRole.NOTIFICATION),
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Phone Notifications Off",
                                    color = colors.textPrimary,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Enable system alerts for new scene releases.",
                                    color = colors.textSecondary,
                                    fontSize = 12.5.sp,
                                    lineHeight = 16.sp
                                )
                            }
                            Button(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !SceneNotificationHelper.shouldOpenSettingsForPermission(context)
                                    ) {
                                        SceneNotificationHelper.markRuntimePermissionRequested(context)
                                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        SceneNotificationHelper.openAppNotificationSettings(context)
                                    }
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = colors.primaryButtonBg,
                                    contentColor = colors.primaryButtonText
                                ),
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 64.dp, minHeight = 42.dp)
                                    .testTag("notifications_enable_permission_button")
                            ) {
                                Text("Enable", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            val pullRefreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                state = pullRefreshState,
                isRefreshing = isChecking,
                onRefresh = runManualRefreshCheck,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullRefreshState,
                        isRefreshing = isChecking,
                        containerColor = colors.cardContainer,
                        color = colors.textPrimary,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clipToBounds()
            ) {
                if (filteredNotifications.isEmpty()) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = maxHeight)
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
                                            imageVector = appIcon(
                                                when (selectedTab) {
                                                    NotificationFilterTab.ACTORS -> AppIconRole.ACTOR
                                                    NotificationFilterTab.STUDIOS -> AppIconRole.STUDIO
                                                    NotificationFilterTab.CATALOGUES -> AppIconRole.VIDEO_LIBRARY
                                                    else -> AppIconRole.NOTIFICATION
                                                }
                                            ),
                                            contentDescription = null,
                                            tint = colors.textPrimary,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Text(
                                        text = when (selectedTab) {
                                            NotificationFilterTab.UNREAD -> "No Unread Notifications"
                                            NotificationFilterTab.ACTORS -> "No Actor Notifications Yet"
                                            NotificationFilterTab.STUDIOS -> "No Studio Notifications Yet"
                                            NotificationFilterTab.CATALOGUES -> "No Catalogue Notifications Yet"
                                            NotificationFilterTab.ALL -> "No Notifications Yet"
                                        },
                                        color = colors.textPrimary,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                    Text(
                                        text = if (selectedTab != NotificationFilterTab.ALL && notifications.isNotEmpty()) {
                                            "There are no notifications matching \"${selectedTab.label}\". Switch back to All or check for new releases."
                                        } else {
                                            val totalActors = allActors.size + monitoredOnlyhavenCount
                                            "Monitoring $totalActors actor${if (totalActors == 1) "" else "s"}, ${allStudios.size} studio${if (allStudios.size == 1) "" else "s"}, and $monitoredCataloguesCount enabled catalogue${if (monitoredCataloguesCount == 1) "" else "s"}. Today's new releases will appear here automatically."
                                        },
                                        color = colors.textSecondary,
                                        fontSize = 13.5.sp,
                                        lineHeight = 19.sp,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (selectedTab != NotificationFilterTab.ALL && notifications.isNotEmpty()) {
                                            Button(
                                                onClick = { selectedTab = NotificationFilterTab.ALL },
                                                shape = CircleShape,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = colors.buttonContainer,
                                                    contentColor = colors.textPrimary
                                                ),
                                                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("notifications_empty_show_all_button")
                                            ) {
                                                Text(
                                                    text = "Show All",
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 14.sp
                                                )
                                            }
                                        }
                                        Button(
                                            onClick = runManualRefreshCheck,
                                            enabled = !isChecking,
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = colors.primaryButtonBg,
                                                contentColor = colors.primaryButtonText,
                                                disabledContainerColor = colors.buttonContainer,
                                                disabledContentColor = colors.textSecondary
                                            ),
                                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("notifications_empty_check_now_button")
                                        ) {
                                            Text(
                                                text = if (isChecking) "Checking..." else "Check Now",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 14.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        state = notificationsListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("notifications_list"),
                        contentPadding = PaddingValues(
                            start = SettingsTokens.PageGutter,
                            end = SettingsTokens.PageGutter,
                            top = 8.dp,
                            bottom = 116.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
                    ) {
                        val activeUnreadCount = unreadFiltered.count { deletingIds[it.id] != true }
                        val activeEarlierCount = earlierFiltered.count { deletingIds[it.id] != true }

                        if (unreadFiltered.isNotEmpty()) {
                            item(key = "section_unread") {
                                val displayedUnreadCount = if (activeUnreadCount > 0) activeUnreadCount else unreadFiltered.size
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = activeUnreadCount > 0,
                                    enter = EnterTransition.None,
                                    exit = com.example.ui.components.AppMotion.DefaultShrinkVertically,
                                    label = "notifications_unread_section_collapse"
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SettingsSectionHeader(
                                            text = if (selectedTab == NotificationFilterTab.UNREAD) {
                                                "Unread ($displayedUnreadCount)"
                                            } else {
                                                "New ($displayedUnreadCount)"
                                            }
                                        )
                                        GroupedCard(colors = colors) {
                                            unreadFiltered.forEachIndexed { index, notification ->
                                                val isDeleting = deletingIds[notification.id] == true
                                                val hasActiveBefore = unreadFiltered
                                                    .take(index)
                                                    .any { deletingIds[it.id] != true }

                                                key(notification.id) {
                                                    AnimatedVisibility(
                                                        visible = !isDeleting,
                                                        enter = EnterTransition.None,
                                                        exit = shrinkVertically(
                                                            animationSpec = com.example.ui.components.AppMotion.DefaultIntSizeSpec,
                                                            shrinkTowards = Alignment.Top
                                                        ) + com.example.ui.components.AppMotion.defaultScaleFadeOut(0.96f),
                                                        label = "notification_unread_row_collapse"
                                                    ) {
                                                        val isActor = notification.sourceType.equals("ACTOR", ignoreCase = true)
                                                        val isStudio = notification.sourceType.equals("STUDIO", ignoreCase = true)
                                                        val srcIdKey = notification.sourceId.trim().lowercase()
                                                        val srcNameKey = notification.sourceName.trim().lowercase()
                                                        val isSexMexContext = isSexMexRelatedNotification(notification)
                                                        val matchedActor = when {
                                                            isSexMexContext -> com.example.notifications.NotificationSyncEngine
                                                                .findMatchingFollowedSexMexActorForNotification(followedSexMexActors, notification)
                                                            isActor -> savedNonSexMexActorIndex.find(id = notification.sourceId, name = notification.sourceName)
                                                            else -> null
                                                        }
                                                        val matchedStudio = if (isStudio) {
                                                            resolveMatchedStudioForNotification(
                                                                notification = notification,
                                                                studiosByLookupKey = studiosByLookupKey,
                                                                srcIdKey = srcIdKey,
                                                                srcNameKey = srcNameKey
                                                            )
                                                        } else null
                                                        val matchedCatalogueAvatar = customCatalogueAvatarById[srcIdKey]

                                                        Column(modifier = Modifier.fillMaxWidth()) {
                                                            AnimatedVisibility(
                                                                visible = hasActiveBefore,
                                                                enter = EnterTransition.None,
                                                                exit = com.example.ui.components.AppMotion.DefaultShrinkVertically,
                                                                label = "notification_unread_divider_collapse"
                                                            ) {
                                                                SettingsDivider(colors = colors)
                                                            }
                                                            NotificationSettingsRow(
                                                                notification = notification,
                                                                matchedActor = matchedActor,
                                                                matchedStudio = matchedStudio,
                                                                customCatalogueAvatarUrl = matchedCatalogueAvatar,
                                                                stashDbApiKey = settings.stashDbApiKey,
                                                                javstashApiKey = settings.javstashApiKey,
                                                                blurCovers = settings.blurCovers,
                                                                colors = colors,
                                                                accent = accent,
                                                                onBackfillSourceImage = { resolvedUrl ->
                                                                    viewModel.backfillNotificationSourceImage(
                                                                        notification = notification,
                                                                        resolvedImageUrl = resolvedUrl,
                                                                        matchedActor = matchedActor,
                                                                        matchedStudio = matchedStudio
                                                                    )
                                                                },
                                                                onClick = {
                                                                    if (!isDeleting) {
                                                                        viewModel.openNotificationScene(notification)
                                                                    }
                                                                },
                                                                onDelete = { requestAnimatedDelete(notification.id) }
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

                        if (earlierFiltered.isNotEmpty()) {
                            item(key = "section_earlier") {
                                val displayedEarlierCount = if (activeEarlierCount > 0) activeEarlierCount else earlierFiltered.size
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = activeEarlierCount > 0,
                                    enter = EnterTransition.None,
                                    exit = com.example.ui.components.AppMotion.DefaultShrinkVertically,
                                    label = "notifications_earlier_section_collapse"
                                ) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        SettingsSectionHeader(
                                            text = if (activeUnreadCount > 0) {
                                                "Earlier ($displayedEarlierCount)"
                                            } else {
                                                "${selectedTab.label} ($displayedEarlierCount)"
                                            }
                                        )
                                        GroupedCard(colors = colors) {
                                            earlierFiltered.forEachIndexed { index, notification ->
                                                val isDeleting = deletingIds[notification.id] == true
                                                val hasActiveBefore = earlierFiltered
                                                    .take(index)
                                                    .any { deletingIds[it.id] != true }

                                                key(notification.id) {
                                                    AnimatedVisibility(
                                                        visible = !isDeleting,
                                                        enter = EnterTransition.None,
                                                        exit = shrinkVertically(
                                                            animationSpec = com.example.ui.components.AppMotion.DefaultIntSizeSpec,
                                                            shrinkTowards = Alignment.Top
                                                        ) + com.example.ui.components.AppMotion.defaultScaleFadeOut(0.96f),
                                                        label = "notification_earlier_row_collapse"
                                                    ) {
                                                        val isActor = notification.sourceType.equals("ACTOR", ignoreCase = true)
                                                        val isStudio = notification.sourceType.equals("STUDIO", ignoreCase = true)
                                                        val srcIdKey = notification.sourceId.trim().lowercase()
                                                        val srcNameKey = notification.sourceName.trim().lowercase()
                                                        val isSexMexContext = isSexMexRelatedNotification(notification)
                                                        val matchedActor = when {
                                                            isSexMexContext -> com.example.notifications.NotificationSyncEngine
                                                                .findMatchingFollowedSexMexActorForNotification(followedSexMexActors, notification)
                                                            isActor -> savedNonSexMexActorIndex.find(id = notification.sourceId, name = notification.sourceName)
                                                            else -> null
                                                        }
                                                        val matchedStudio = if (isStudio) {
                                                            resolveMatchedStudioForNotification(
                                                                notification = notification,
                                                                studiosByLookupKey = studiosByLookupKey,
                                                                srcIdKey = srcIdKey,
                                                                srcNameKey = srcNameKey
                                                            )
                                                        } else null
                                                        val matchedCatalogueAvatar = customCatalogueAvatarById[srcIdKey]

                                                        Column(modifier = Modifier.fillMaxWidth()) {
                                                            AnimatedVisibility(
                                                                visible = hasActiveBefore,
                                                                enter = EnterTransition.None,
                                                                exit = com.example.ui.components.AppMotion.DefaultShrinkVertically,
                                                                label = "notification_earlier_divider_collapse"
                                                            ) {
                                                                SettingsDivider(colors = colors)
                                                            }
                                                            NotificationSettingsRow(
                                                                notification = notification,
                                                                matchedActor = matchedActor,
                                                                matchedStudio = matchedStudio,
                                                                customCatalogueAvatarUrl = matchedCatalogueAvatar,
                                                                stashDbApiKey = settings.stashDbApiKey,
                                                                javstashApiKey = settings.javstashApiKey,
                                                                blurCovers = settings.blurCovers,
                                                                colors = colors,
                                                                accent = accent,
                                                                onBackfillSourceImage = { resolvedUrl ->
                                                                    viewModel.backfillNotificationSourceImage(
                                                                        notification = notification,
                                                                        resolvedImageUrl = resolvedUrl,
                                                                        matchedActor = matchedActor,
                                                                        matchedStudio = matchedStudio
                                                                    )
                                                                },
                                                                onClick = {
                                                                    if (!isDeleting) {
                                                                        viewModel.openNotificationScene(notification)
                                                                    }
                                                                },
                                                                onDelete = { requestAnimatedDelete(notification.id) }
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
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationsSettingsTopBar(
    subtitle: String,
    statusBarTopPadding: Dp,
    isFilterActive: Boolean,
    onBack: () -> Unit,
    onOpenFilterSheet: () -> Unit,
    colors: SettingsColors,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val totalHeight = statusBarTopPadding + SettingsTokens.TopBarHeight
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(totalHeight)
            .background(colors.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = statusBarTopPadding)
                .height(SettingsTokens.TopBarHeight)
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
                    text = "Notifications",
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
                    color = if (isFilterActive) accent else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box {
                SettingsCircleIconButton(
                    icon = appIcon(AppIconRole.SETTINGS_FILTER),
                    contentDescription = "Filter Notifications",
                    onClick = onOpenFilterSheet,
                    colors = colors,
                    modifier = Modifier.testTag("notifications_filter_header_button")
                )
                if (isFilterActive) {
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
        }
    }
}

@Composable
private fun NotificationSettingsRow(
    notification: NotificationEntity,
    matchedActor: ActorEntity?,
    matchedStudio: StudioEntity?,
    customCatalogueAvatarUrl: String? = null,
    stashDbApiKey: String,
    javstashApiKey: String,
    blurCovers: Boolean,
    colors: SettingsColors,
    accent: Color,
    onBackfillSourceImage: (String) -> Unit,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val isBetaPrivacy = LocalBetaTestPrivacy.current
    val isUnread = !notification.isRead
    val presentation = remember(
        notification,
        matchedActor,
        matchedStudio,
        customCatalogueAvatarUrl
    ) {
        resolveNotificationRowPresentation(
            notification = notification,
            matchedActor = matchedActor,
            matchedStudio = matchedStudio,
            customCatalogueAvatarUrl = customCatalogueAvatarUrl
        )
    }
    val isPortraitAvatar = presentation.isPortraitAvatar
    val isSexMexStudio = presentation.isSexMexStudio
    val primaryImageUrl = presentation.primaryImageUrl

    var fetchedLiveImageUrl by remember(notification.id) { mutableStateOf<String?>(null) }
    var isImageLoadError by remember(notification.id, primaryImageUrl) { mutableStateOf(false) }

    val effectiveImageUrl = if (!isImageLoadError && !primaryImageUrl.isNullOrBlank()) {
        primaryImageUrl
    } else {
        fetchedLiveImageUrl
    }

    LaunchedEffect(notification.id, primaryImageUrl, isImageLoadError, presentation.canBackfillFromStashDb) {
        if ((primaryImageUrl.isNullOrBlank() || isImageLoadError) &&
            fetchedLiveImageUrl == null &&
            presentation.canBackfillFromStashDb
        ) {
            val isJav = notification.isJavStash || matchedActor?.isJavStash == true || matchedStudio?.isJavStash == true
            val isActorLookup = presentation.isPortraitAvatar
            val lookupName = presentation.backfillLookupName
            val backfillCacheKey = "${if (isActorLookup) "A" else "S"}:${if (isJav) "J" else "M"}:${lookupName.lowercase()}"
            if (lookupName.isNotBlank() && backfillCacheKey !in failedNotificationBackfillKeys) {
                val apiKey = if (isJav) {
                    javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
                } else {
                    stashDbApiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
                }
                val resolved = if (isActorLookup) {
                    com.example.network.StashDbApiService.resolvePerformerAvatarFromStashDb(
                        performerName = lookupName,
                        apiKey = apiKey,
                        isJavStash = isJav
                    )
                } else {
                    com.example.network.StashDbApiService.resolveStudioLogoFromStashDb(
                        studioName = lookupName,
                        apiKey = apiKey,
                        isJavStash = isJav
                    )
                }
                val cleanResolved = resolved?.trim()?.replace("http://", "https://")?.takeIf { it.isNotEmpty() }
                if (!cleanResolved.isNullOrBlank() && cleanResolved != primaryImageUrl) {
                    fetchedLiveImageUrl = cleanResolved
                    onBackfillSourceImage(cleanResolved)
                } else {
                    failedNotificationBackfillKeys.add(backfillCacheKey)
                }
            }
        } else if (!primaryImageUrl.isNullOrBlank() &&
            notification.sourceImageUrl.isBlank() &&
            (!presentation.isSexMexContext || matchedActor != null)
        ) {
            onBackfillSourceImage(primaryImageUrl)
        }
    }

    val studioCustomBg = remember(matchedStudio?.logoBgColor) {
        if (!matchedStudio?.logoBgColor.isNullOrBlank()) {
            parseHexColor(matchedStudio!!.logoBgColor, Color(0xFF000000))
        } else {
            Color(0xFF000000)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp)
            .testTag("notification_card_${notification.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Circular Actor or Studio Avatar
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(if (isPortraitAvatar) colors.buttonContainer else studioCustomBg)
                .border(
                    width = if (isUnread) 1.6.dp else 0.8.dp,
                    color = if (isUnread) accent.copy(alpha = 0.80f) else colors.divider,
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isPortraitAvatar) {
                if (!effectiveImageUrl.isNullOrBlank()) {
                    val framing = com.example.data.util.ActorPhotoFraming.resolveFraming(
                        savedActor = matchedActor,
                        fallbackImageUrl = effectiveImageUrl
                    )
                    val actorMediaVersion by com.example.util.ProfileImageOptimizer.actorMediaVersion.collectAsState()
                    val actorDisplay = remember(
                        effectiveImageUrl,
                        framing.posX,
                        framing.posY,
                        framing.zoom,
                        actorMediaVersion,
                        context
                    ) {
                        com.example.util.ProfileImageOptimizer.resolveActorDisplay(
                            context = context,
                            rawUrl = effectiveImageUrl,
                            posX = framing.posX,
                            posY = framing.posY,
                            zoom = framing.zoom,
                            sizePx = 200,
                            crossfadeMs = 180
                        )
                    }
                    AsyncImage(
                        model = actorDisplay.request,
                        contentDescription = presentation.displaySourceName,
                        contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(actorDisplay.biasX, actorDisplay.biasY),
                        onError = {
                            if (effectiveImageUrl == primaryImageUrl) {
                                isImageLoadError = true
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .privacyImageBlur(enabled = blurCovers || isBetaPrivacy)
                            .applyActorZoomAndPan(
                                actorDisplay.zoom,
                                actorDisplay.biasX,
                                actorDisplay.biasY
                            )
                    )
                } else {
                    Text(
                        text = presentation.displaySourceName.trim().take(1).uppercase().ifEmpty { "?" },
                        color = colors.textSecondary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            } else {
                when {
                    !effectiveImageUrl.isNullOrBlank() -> {
                        AsyncImage(
                            model = remember(effectiveImageUrl) {
                                ImageRequest.Builder(context)
                                    .data(effectiveImageUrl)
                                    .size(200, 200)
                                    .crossfade(180)
                                    .build()
                            },
                            contentDescription = presentation.displaySourceName,
                            contentScale = ContentScale.Fit,
                            onError = {
                                if (effectiveImageUrl == primaryImageUrl) {
                                    isImageLoadError = true
                                }
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp)
                                .privacyImageBlur(enabled = blurCovers || isBetaPrivacy)
                        )
                    }
                    isSexMexStudio -> {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_sexmex),
                            contentDescription = presentation.displaySourceName,
                            tint = Color.Unspecified,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp)
                                .privacyImageBlur(enabled = blurCovers || isBetaPrivacy)
                        )
                    }
                    else -> {
                        Text(
                            text = presentation.displaySourceName.trim().take(1).uppercase().ifEmpty { "?" },
                            color = Color.White.copy(alpha = 0.85f),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Content Column (Source + Time, Scene Title, Metadata)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isUnread) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                }
                Text(
                    text = presentation.displaySourceName,
                    color = if (isUnread) colors.textPrimary else colors.textSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    text = "· ${formatNotificationRelativeTime(notification.createdAt)}",
                    color = colors.chevron,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }

            Text(
                text = notification.sceneTitle,
                color = colors.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = if (isUnread) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 19.sp
            )

            if (presentation.metaParts.isNotEmpty()) {
                Text(
                    text = presentation.metaParts,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Cleanly aligned 48dp touch-target dismiss button (no negative offset overlap)
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClick = onDelete
                )
                .testTag("notification_delete_${notification.id}"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(colors.buttonContainer.copy(alpha = 0.72f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                    contentDescription = "Remove Notification",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

internal data class NotificationRowPresentation(
    val isSexMexContext: Boolean,
    val isPortraitAvatar: Boolean,
    val isSexMexStudio: Boolean,
    val primaryImageUrl: String?,
    val displaySourceName: String,
    val metaParts: String,
    val canBackfillFromStashDb: Boolean,
    val backfillLookupName: String
)

internal fun isSexMexRelatedNotification(notification: NotificationEntity): Boolean {
    val isCatalogue = notification.sourceType.equals("CATALOGUE", ignoreCase = true)
    val isActor = notification.sourceType.equals("ACTOR", ignoreCase = true)
    val isStudio = notification.sourceType.equals("STUDIO", ignoreCase = true)
    return (isCatalogue && notification.sourceId.equals(com.example.notifications.NotificationSyncEngine.SEXMEX_CATALOG_ID, ignoreCase = true)) ||
        (isActor && com.example.network.SexMexScraper.isSexMexActorId(notification.sourceId)) ||
        ((isActor || isCatalogue || isStudio) && (
            notification.studioId.equals("sexmex", ignoreCase = true) ||
                notification.studioName.equals("SexMex", ignoreCase = true) ||
                (isStudio && notification.sourceName.equals("SexMex", ignoreCase = true))
            ))
}

internal fun resolveNotificationRowPresentation(
    notification: NotificationEntity,
    matchedActor: ActorEntity?,
    matchedStudio: StudioEntity?,
    customCatalogueAvatarUrl: String? = null
): NotificationRowPresentation {
    val isActorSource = notification.sourceType.equals("ACTOR", ignoreCase = true)
    val isOnlyhavenCreatorSource = notification.sourceType.equals("ONLYHAVEN_CREATOR", ignoreCase = true)
    val isCatalogueSource = notification.sourceType.equals("CATALOGUE", ignoreCase = true)
    val isStudioSource = !isActorSource && !isOnlyhavenCreatorSource && !isCatalogueSource
    val isPornhubCatalogue = isCatalogueSource &&
        notification.sourceId.startsWith(com.example.network.PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX, ignoreCase = true)
    val isXhamsterCatalogue = isCatalogueSource &&
        notification.sourceId.startsWith(com.example.network.XhamsterCatalogScraper.CUSTOM_CATALOGUE_ID_PREFIX, ignoreCase = true)
    val isSexMexCatalogue = isCatalogueSource &&
        notification.sourceId.equals(com.example.notifications.NotificationSyncEngine.SEXMEX_CATALOG_ID, ignoreCase = true)

    val isSexMexStudioNotification = isStudioSource && (
        notification.studioId.equals("sexmex", ignoreCase = true) ||
            notification.studioName.equals("SexMex", ignoreCase = true) ||
            notification.sourceName.equals("SexMex", ignoreCase = true)
        )
    val isSexMexContext = isSexMexRelatedNotification(notification) || isSexMexStudioNotification

    // SexMex rule:
    // - If the actress is followed in SexMex -> show her portrait photo and clean performer name
    // - If NOT followed in SexMex -> show SexMex Studio Logo while still displaying her clean performer name
    if (isSexMexContext) {
        val cleanPerformerNames = com.example.notifications.NotificationSyncEngine.extractCleanSexMexPerformerNames(
            sceneJson = notification.sceneJson,
            fallbackSourceType = notification.sourceType,
            fallbackSourceName = notification.sourceName
        )
        if (matchedActor != null) {
            val cleanActorName = com.example.notifications.NotificationSyncEngine
                .normalizeSexMexPerformerNameForDisplay(matchedActor.name)
                .ifBlank { cleanPerformerNames.firstOrNull().orEmpty() }
                .ifBlank { com.example.network.SexMexScraper.stripSexMexCatalogSuffix(notification.sourceName) }

            val nonLogoSourceImage = notification.sourceImageUrl.trim()
                .takeIf { it.isNotEmpty() && !it.equals(com.example.network.SexMexScraper.SEXMEX_LOGO_URL, ignoreCase = true) && !it.contains("sexmex", ignoreCase = true) }
            val scenePerfAvatar = extractFallbackImageFromSceneJson(
                sceneJson = notification.sceneJson,
                isActorSource = true,
                sourceId = matchedActor.stashDbId ?: notification.sourceId,
                sourceName = cleanActorName
            )?.takeIf { !it.equals(com.example.network.SexMexScraper.SEXMEX_LOGO_URL, ignoreCase = true) && !it.contains("sexmex", ignoreCase = true) }

            val portraitUrl = (matchedActor.imageUrl.trim().takeIf { it.isNotEmpty() }
                ?: nonLogoSourceImage
                ?: scenePerfAvatar)
                ?.replace("http://", "https://")

            val metaParts = buildList {
                add("SexMex")
                if (!notification.sceneDate.isNullOrBlank()) {
                    add(notification.sceneDate)
                }
            }.joinToString(" • ")

            return NotificationRowPresentation(
                isSexMexContext = true,
                isPortraitAvatar = true,
                isSexMexStudio = false,
                primaryImageUrl = portraitUrl,
                displaySourceName = cleanActorName,
                metaParts = metaParts,
                canBackfillFromStashDb = true,
                backfillLookupName = cleanActorName
            )
        } else {
            val studioLogo = (matchedStudio?.logoUrl?.trim()?.takeIf { it.isNotEmpty() }
                ?: matchedStudio?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
                ?: notification.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
                ?: notification.sourceImageUrl.trim().takeIf {
                    !isActorSource && it.isNotEmpty()
                }
                ?: com.example.network.SexMexScraper.SEXMEX_LOGO_URL)
                .replace("http://", "https://")

            val metaParts = buildList {
                if (cleanPerformerNames.isNotEmpty()) {
                    add(cleanPerformerNames.joinToString(", "))
                }
                add("SexMex")
                if (!notification.sceneDate.isNullOrBlank()) {
                    add(notification.sceneDate)
                }
            }.joinToString(" • ")

            return NotificationRowPresentation(
                isSexMexContext = true,
                isPortraitAvatar = false,
                isSexMexStudio = true,
                primaryImageUrl = studioLogo,
                displaySourceName = "SexMex",
                metaParts = metaParts,
                canBackfillFromStashDb = false,
                backfillLookupName = ""
            )
        }
    }

    val isPortraitAvatar = isActorSource || isOnlyhavenCreatorSource || isPornhubCatalogue || isXhamsterCatalogue
    val sceneJsonFallbackImage = extractFallbackImageFromSceneJson(
        sceneJson = notification.sceneJson,
        isActorSource = isPortraitAvatar,
        sourceId = notification.sourceId,
        sourceName = notification.sourceName
    )
    val primaryImageUrl = if (isPortraitAvatar) {
        (matchedActor?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: customCatalogueAvatarUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: notification.sourceImageUrl.trim().takeIf { it.isNotEmpty() }
            ?: sceneJsonFallbackImage)
            ?.replace("http://", "https://")
    } else {
        (matchedStudio?.logoUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: matchedStudio?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: notification.sourceImageUrl.trim().takeIf { it.isNotEmpty() }
            ?: notification.studioLogo?.trim()?.takeIf { it.isNotEmpty() }
            ?: sceneJsonFallbackImage
            ?: com.example.network.StashDbApiService.getCachedStudioLogo(notification.sourceName)
            ?: notification.studioName?.let { com.example.network.StashDbApiService.getCachedStudioLogo(it) })
            ?.replace("http://", "https://")
    }

    val displaySourceName = if (
        isStudioSource &&
        !notification.isRead &&
        matchedStudio != null &&
        matchedStudio.isJavStash == notification.isJavStash
    ) {
        matchedStudio.name
    } else {
        notification.sourceName
    }

    val singleStudioPerformerName = if (isStudioSource || isSexMexCatalogue) {
        extractFirstPerformerNameFromSceneJson(notification.sceneJson)
    } else null

    val metaParts = buildList {
        when {
            isOnlyhavenCreatorSource -> {
                add("Onlyhaven")
                if (!notification.sceneDate.isNullOrBlank()) {
                    add(notification.sceneDate)
                }
            }
            isActorSource -> {
                if (!notification.studioName.isNullOrBlank()) {
                    add(notification.studioName)
                }
                if (!notification.sceneDate.isNullOrBlank()) {
                    add(notification.sceneDate)
                }
            }
            isPornhubCatalogue -> {
                add("PornHub")
                if (!notification.sceneDate.isNullOrBlank()) {
                    add(notification.sceneDate)
                }
            }
            isXhamsterCatalogue -> {
                add("xHamster")
                if (!notification.sceneDate.isNullOrBlank()) {
                    add(notification.sceneDate)
                }
            }
            else -> {
                if (!singleStudioPerformerName.isNullOrBlank()) {
                    add(singleStudioPerformerName)
                }
                if (!notification.sceneDate.isNullOrBlank()) {
                    add(notification.sceneDate)
                }
            }
        }
    }.joinToString(" • ")

    val canBackfill = !isCatalogueSource && !isOnlyhavenCreatorSource
    val lookupName = if (isActorSource) {
        cleanPerformerName(notification.sourceName).ifBlank { notification.sourceName.trim() }
    } else {
        notification.sourceName.trim().ifBlank { notification.studioName?.trim().orEmpty() }
    }

    return NotificationRowPresentation(
        isSexMexContext = false,
        isPortraitAvatar = isPortraitAvatar,
        isSexMexStudio = false,
        primaryImageUrl = primaryImageUrl,
        displaySourceName = displaySourceName,
        metaParts = metaParts,
        canBackfillFromStashDb = canBackfill,
        backfillLookupName = lookupName
    )
}

private fun extractFirstPerformerNameFromSceneJson(sceneJson: String): String? {
    if (sceneJson.isBlank()) return null
    return try {
        val obj = org.json.JSONObject(sceneJson)
        val arr = obj.optJSONArray("performers") ?: return null
        var firstAnyName: String? = null
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val rawName = p.optString("name").trim()
            if (rawName.isNotEmpty()) {
                val clean = cleanPerformerName(rawName).ifBlank { rawName }
                if (firstAnyName == null) firstAnyName = clean
                val gender = p.optString("gender").trim()
                if (!gender.equals("MALE", ignoreCase = true) &&
                    !gender.equals("TRANSGENDER_MALE", ignoreCase = true)
                ) {
                    return clean
                }
            }
        }
        firstAnyName
    } catch (_: Exception) {
        null
    }
}

private fun extractFallbackImageFromSceneJson(
    sceneJson: String,
    isActorSource: Boolean,
    sourceId: String,
    sourceName: String
): String? {
    if (sceneJson.isBlank()) return null
    return try {
        val obj = org.json.JSONObject(sceneJson)
        if (!isActorSource) {
            obj.optString("studioLogo").trim().takeIf { it.isNotEmpty() }
        } else {
            val cleanTarget = cleanPerformerName(sourceName).trim()
            val arr = obj.optJSONArray("performers") ?: return null
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val pId = p.optString("id").trim()
                val pName = p.optString("name").trim()
                val pImg = p.optString("imageUrl").trim()
                if (pImg.isNotEmpty() && (
                        (sourceId.isNotBlank() && pId == sourceId.trim()) ||
                            pName.equals(sourceName.trim(), ignoreCase = true) ||
                            cleanPerformerName(pName).equals(cleanTarget, ignoreCase = true)
                        )
                ) {
                    return pImg
                }
            }
            for (i in 0 until arr.length()) {
                val pImg = arr.optJSONObject(i)?.optString("imageUrl")?.trim().orEmpty()
                if (pImg.isNotEmpty()) return pImg
            }
            null
        }
    } catch (_: Exception) {
        null
    }
}

private fun resolveMatchedStudioForNotification(
    notification: NotificationEntity,
    studiosByLookupKey: Map<String, StudioEntity>,
    srcIdKey: String,
    srcNameKey: String
): StudioEntity? {
    val directMatched = notification.studioId
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() }
        ?.let { studiosByLookupKey["stash:$it"] ?: studiosByLookupKey["id:$it"] }
        ?: notification.studioName
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() }
            ?.let { studiosByLookupKey["name:$it"] }

    if (!notification.isRead && directMatched != null && directMatched.isJavStash == notification.isJavStash) {
        return directMatched
    }

    return studiosByLookupKey["id:$srcIdKey"]
        ?: studiosByLookupKey["stash:$srcIdKey"]
        ?: studiosByLookupKey["name:$srcNameKey"]
        ?: directMatched
}

private fun formatNotificationRelativeTime(timestampMs: Long): String {
    val diff = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(diff)
    val hours = TimeUnit.MILLISECONDS.toHours(diff)
    val days = TimeUnit.MILLISECONDS.toDays(diff)
    return when {
        minutes < 1 -> "Just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        days < 7 -> "${days}d ago"
        else -> "${days / 7}w ago"
    }
}
