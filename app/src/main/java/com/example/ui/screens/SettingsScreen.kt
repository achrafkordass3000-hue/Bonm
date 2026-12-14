package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.entity.SettingsEntity
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.SettingsSection
import com.example.ui.components.*
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.AppIconStyle
import com.example.ui.theme.icons.LocalAppIconStyle
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private val hasVerifiedNotificationInfraThisSession = AtomicBoolean(false)
private val cachedNotificationPermission = AtomicReference<Boolean?>(null)
private val cachedBatteryOptimizationIgnored = AtomicReference<Boolean?>(null)

private fun resolveSettingsSection(raw: String?): SettingsSection? = when (raw?.trim()?.uppercase(java.util.Locale.US)) {
    "DISPLAY" -> SettingsSection.DISPLAY
    "CAPTIONS" -> SettingsSection.CAPTIONS
    "CATALOGUES_MANAGEMENT" -> SettingsSection.CATALOGUES_MANAGEMENT
    "PRIVACY" -> SettingsSection.PRIVACY
    "NOTIFICATIONS" -> SettingsSection.NOTIFICATIONS
    "INTEGRATIONS" -> SettingsSection.INTEGRATIONS
    "FILTER" -> SettingsSection.FILTER
    "PROFILE", "DATA_BACKUP" -> SettingsSection.PROFILE
    "SAMPLE_DATA" -> SettingsSection.SAMPLE_DATA
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val currentSettingsRaw by viewModel.settings.collectAsStateWithLifecycle()
    val currentSettings = currentSettingsRaw ?: SettingsEntity()
    val latestSettings by rememberUpdatedState(currentSettings)
    val supabaseSyncState by viewModel.supabaseSyncState.collectAsStateWithLifecycle()

    // Flush callback registered only while SettingsSection.INTEGRATIONS is composed,
    // isolating API key draft state from SettingsScreen root recompositions.
    val flushIntegrationsRef = remember { mutableStateOf<(() -> Unit)?>(null) }

    val context = androidx.compose.ui.platform.LocalContext.current
    val currentScreen by viewModel.screenState.collectAsStateWithLifecycle()
    val isSettingsScreenActive = currentScreen is ScreenState.Settings

    var sampleDataStatus by remember { mutableStateOf("") }
    val pendingLandscapeTarget by viewModel.pendingLandscapeLogoEditTarget.collectAsStateWithLifecycle()
    val pendingSettingsSectionRequest by viewModel.initialSettingsSectionRequest.collectAsStateWithLifecycle()
    var openedDirectlyToSubSection by remember {
        mutableStateOf(
            pendingSettingsSectionRequest != null || viewModel.pendingLandscapeLogoEditTarget.value != null
        )
    }
    val initialSection = remember {
        val raw = viewModel.consumeInitialSettingsSection()
        resolveSettingsSection(raw)
            ?: if (viewModel.pendingLandscapeLogoEditTarget.value != null) {
                SettingsSection.CATALOGUES_MANAGEMENT
            } else {
                SettingsSection.MAIN_MENU
            }
    }
    var currentSection by remember { mutableStateOf(initialSection) }
    var navDirection by remember { mutableStateOf(SettingsNavigationDirection.FORWARD) }
    val latestNavDirection by rememberUpdatedState(navDirection)
    var lastForwardNavMs by remember { mutableLongStateOf(-1L) }
    var lastBackToRootExitMs by remember { mutableLongStateOf(-1L) }
    var showAddCatalogueSheet by remember { mutableStateOf(false) }
    var openRestoreHistoryRequest by remember { mutableStateOf(false) }
    val sectionBackStack = remember { mutableStateListOf<SettingsSection>() }

    fun dismissInputsAndFlush() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        flushIntegrationsRef.value?.invoke()
    }

    LaunchedEffect(isSettingsScreenActive, pendingSettingsSectionRequest) {
        if (isSettingsScreenActive) {
            val rawTarget = viewModel.consumeInitialSettingsSection()
            if (rawTarget != null) {
                val targetSec = resolveSettingsSection(rawTarget)
                if (targetSec != null) {
                    if (currentSection == SettingsSection.PROFILE || currentSection == SettingsSection.INTEGRATIONS) {
                        dismissInputsAndFlush()
                    }
                    openedDirectlyToSubSection = targetSec != SettingsSection.MAIN_MENU
                    sectionBackStack.clear()
                    navDirection = SettingsNavigationDirection.FORWARD
                    currentSection = targetSec
                }
            }
        } else {
            dismissInputsAndFlush()
        }
    }

    LaunchedEffect(pendingLandscapeTarget) {
        if (pendingLandscapeTarget != null && currentSection != SettingsSection.CATALOGUES_MANAGEMENT) {
            if (currentSection == SettingsSection.PROFILE || currentSection == SettingsSection.INTEGRATIONS) {
                dismissInputsAndFlush()
            }
            navDirection = SettingsNavigationDirection.FORWARD
            if (!isSettingsScreenActive || (currentSection == SettingsSection.MAIN_MENU && sectionBackStack.isEmpty())) {
                openedDirectlyToSubSection = true
                sectionBackStack.clear()
            } else {
                sectionBackStack.add(currentSection)
            }
            currentSection = SettingsSection.CATALOGUES_MANAGEMENT
        }
    }

    LaunchedEffect(currentSection) {
        if (currentSection != SettingsSection.CATALOGUES_MANAGEMENT) {
            showAddCatalogueSheet = false
        }
        if (currentSection != SettingsSection.PROFILE) {
            openRestoreHistoryRequest = false
        }
        if (currentSection != SettingsSection.SAMPLE_DATA) {
            sampleDataStatus = ""
        }
        if (currentSection == SettingsSection.MAIN_MENU) {
            openedDirectlyToSubSection = false
        }
        viewModel.setActiveSettingsSection(currentSection)
    }
    DisposableEffect(Unit) {
        onDispose {
            flushIntegrationsRef.value?.invoke()
            viewModel.setActiveSettingsSection(SettingsSection.MAIN_MENU)
        }
    }

    fun navigateToSection(target: SettingsSection) {
        if (target == currentSection) return
        val now = android.os.SystemClock.uptimeMillis()
        if (lastForwardNavMs >= 0L && now - lastForwardNavMs < 140L) return
        lastForwardNavMs = now
        if (currentSection == SettingsSection.PROFILE || currentSection == SettingsSection.INTEGRATIONS) {
            dismissInputsAndFlush()
        }
        navDirection = SettingsNavigationDirection.FORWARD
        sectionBackStack.add(currentSection)
        currentSection = target
    }

    fun handleBack() {
        lastForwardNavMs = -1L
        if (currentSection == SettingsSection.PROFILE || currentSection == SettingsSection.INTEGRATIONS) {
            dismissInputsAndFlush()
        }
        navDirection = SettingsNavigationDirection.BACK
        if (sectionBackStack.isNotEmpty()) {
            val prev = sectionBackStack.removeAt(sectionBackStack.size - 1)
            if (prev == SettingsSection.MAIN_MENU) {
                openedDirectlyToSubSection = false
            }
            currentSection = prev
        } else if (!openedDirectlyToSubSection && currentSection != SettingsSection.MAIN_MENU) {
            currentSection = SettingsSection.MAIN_MENU
        } else {
            val now = android.os.SystemClock.uptimeMillis()
            if (lastBackToRootExitMs >= 0L && now - lastBackToRootExitMs < 140L) return
            lastBackToRootExitMs = now
            openedDirectlyToSubSection = false
            val handled = viewModel.navigateBack()
            if (!handled) {
                viewModel.navigateTo(ScreenState.Home)
            }
        }
    }

    com.example.ui.components.SafeScreenBackHandler(enabled = isSettingsScreenActive) {
        handleBack()
    }

    val currentIconStyle = LocalAppIconStyle.current
    val settingsSafeIconStyle = remember(currentIconStyle) {
        if (currentIconStyle == AppIconStyle.SOLID) AppIconStyle.OUTLINE else currentIconStyle
    }

    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentTopPadding = statusBarTopPadding + SettingsTokens.TopBarHeight + 12.dp
    val mainMenuBottomPadding = navBarBottomPadding + 108.dp
    val subSectionBottomPadding = navBarBottomPadding + 32.dp

    // Hoisted outside AnimatedContent so returning to MAIN_MENU renders at its exact offset on Frame 0 (zero jump)
    val mainMenuScrollState = rememberRestorableScrollState(
        scrollKey = "settings_scroll_MAIN_MENU",
        viewModel = viewModel
    )

    CompositionLocalProvider(LocalAppIconStyle provides settingsSafeIconStyle) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(settingsColors.background)
        ) {
            AnimatedContent(
                targetState = currentSection,
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds(),
                transitionSpec = settingsTransitionSpec(
                    directionProvider = { latestNavDirection }
                ),
                label = "settings_navigation"
            ) { section ->
                val isActivePage = section == currentSection
                val isPageSettled = isActivePage && !transition.isRunning

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(settingsColors.background)
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Auto
                        }
                        .then(
                            if (!isActivePage) {
                                Modifier.pointerInput(Unit) {
                                    awaitPointerEventScope {
                                        while (true) {
                                            awaitPointerEvent(PointerEventPass.Initial)
                                                .changes
                                                .forEach { it.consume() }
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                ) {
                    when (section) {
                        SettingsSection.MAIN_MENU -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(mainMenuScrollState)
                                    .padding(top = contentTopPadding, bottom = mainMenuBottomPadding)
                            ) {
                                SettingsMainMenu(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 600.dp)
                                        .padding(horizontal = SettingsTokens.PageGutter),
                                    currentSettings = currentSettings,
                                    supabaseSyncState = supabaseSyncState,
                                    onNavigateTo = { navigateToSection(it) }
                                )
                            }
                        }
                        SettingsSection.CATALOGUES_MANAGEMENT -> {
                            CataloguesManagementSection(
                                viewModel = viewModel,
                                currentSettings = currentSettings,
                                showAddCatalogueSheet = showAddCatalogueSheet,
                                onDismissAddCatalogueSheet = { showAddCatalogueSheet = false },
                                contentTopPadding = contentTopPadding,
                                contentBottomPadding = subSectionBottomPadding,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        SettingsSection.DISPLAY -> {
                            val scrollState = rememberRestorableScrollState(
                                scrollKey = "settings_scroll_${section.name}",
                                viewModel = viewModel,
                                isReady = isPageSettled
                            )
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scrollState)
                                    .padding(top = contentTopPadding, bottom = subSectionBottomPadding)
                            ) {
                                SettingsDisplaySection(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .widthIn(max = 600.dp)
                                        .padding(horizontal = SettingsTokens.PageGutter),
                                    themeName = currentSettings.currentTheme,
                                    onThemeChange = { next ->
                                        viewModel.updateSettings { it.copy(currentTheme = next) }
                                    },
                                    accentHex = currentSettings.accentColorHex,
                                    onAccentChange = { next ->
                                        viewModel.updateSettings { it.copy(accentColorHex = next) }
                                    },
                                    showManagementCards = currentSettings.showManagementCards,
                                    onShowManagementCardsChange = { next ->
                                        viewModel.updateSettings { it.copy(showManagementCards = next) }
                                    },
                                    adaptiveCoverAspectRatio = currentSettings.adaptiveCoverAspectRatio,
                                    onAdaptiveCoverAspectRatioChange = { next ->
                                        viewModel.updateSettings { it.copy(adaptiveCoverAspectRatio = next) }
                                    },
                                    enableVideoPlayerGestures = currentSettings.enableVideoPlayerGestures,
                                    onEnableVideoPlayerGesturesChange = { next ->
                                        viewModel.updateSettings { it.copy(enableVideoPlayerGestures = next) }
                                    },
                                    lockInlinePlayerPortrait = currentSettings.lockInlinePlayerPortrait,
                                    onLockInlinePlayerPortraitChange = { next ->
                                        viewModel.updateSettings { it.copy(lockInlinePlayerPortrait = next) }
                                    },
                                    navBarTransparency = currentSettings.navBarTransparency,
                                    onNavBarTransparencyChange = { next ->
                                        viewModel.updateSettings { it.copy(navBarTransparency = next) }
                                    },
                                    navBarBlurDp = currentSettings.navBarBlurDp,
                                    onNavBarBlurDpChange = { next ->
                                        viewModel.updateSettings { it.copy(navBarBlurDp = next) }
                                    },
                                    navBarActiveTabBlurDp = currentSettings.navBarActiveTabBlurDp,
                                    onNavBarActiveTabBlurDpChange = { next ->
                                        viewModel.updateSettings { it.copy(navBarActiveTabBlurDp = next) }
                                    },
                                    navBarActiveTabIntensity = currentSettings.navBarActiveTabIntensity,
                                    onNavBarActiveTabIntensityChange = { next ->
                                        viewModel.updateSettings { it.copy(navBarActiveTabIntensity = next) }
                                    },
                                    edgeEffectEnabled = currentSettings.edgeEffectEnabled,
                                    onEdgeEffectEnabledChange = { next ->
                                        viewModel.updateSettings { it.copy(edgeEffectEnabled = next) }
                                    },
                                    iconStyle = currentSettings.iconStyle,
                                    onIconStyleChange = { next ->
                                        viewModel.updateSettings { it.copy(iconStyle = next) }
                                    },
                                    highQualityJavPhotoset = currentSettings.highQualityJavPhotoset,
                                    onHighQualityJavPhotosetChange = { next ->
                                        viewModel.updateSettings { it.copy(highQualityJavPhotoset = next) }
                                    },
                                    showKanimeCatalogIcons = currentSettings.showKanimeCatalogIcons,
                                    onShowKanimeCatalogIconsChange = { next ->
                                        viewModel.updateSettings { it.copy(showKanimeCatalogIcons = next) }
                                    },
                                    showSavedPerformerHeartBadge = currentSettings.showSavedPerformerHeartBadge,
                                    onShowSavedPerformerHeartBadgeChange = { next ->
                                        viewModel.updateSettings { it.copy(showSavedPerformerHeartBadge = next) }
                                    },
                                    showHeaderIconCircles = currentSettings.showHeaderIconCircles,
                                    onShowHeaderIconCirclesChange = { next ->
                                        viewModel.updateSettings { it.copy(showHeaderIconCircles = next) }
                                    },
                                    animationDurationMs = currentSettings.animationDurationMs,
                                    onAnimationDurationMsChange = { next ->
                                        val clamped = com.example.ui.components.AppMotion.clampDurationMs(next)
                                        com.example.ui.components.AppMotion.updateDurationMs(clamped)
                                        viewModel.updateSettings { it.copy(animationDurationMs = clamped) }
                                    }
                                )
                        }
                    }
                    SettingsSection.CAPTIONS -> {
                        val scrollState = rememberRestorableScrollState(
                            scrollKey = "settings_scroll_${section.name}",
                            viewModel = viewModel,
                            isReady = isPageSettled
                        )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(top = contentTopPadding, bottom = subSectionBottomPadding)
                        ) {
                            SettingsCaptionsSection(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp)
                                    .padding(horizontal = SettingsTokens.PageGutter),
                                enableSubtitleCat = currentSettings.enableSubtitleCat,
                                onEnableSubtitleCatChange = { next ->
                                    viewModel.updateSettings { it.copy(enableSubtitleCat = next) }
                                },
                                preferredCaptionLang = currentSettings.preferredCaptionLang,
                                onPreferredCaptionLangChange = { next ->
                                    viewModel.updateSettings { it.copy(preferredCaptionLang = next) }
                                },
                                translateDescriptions = currentSettings.translateDescriptions,
                                onTranslateDescriptionsChange = { next ->
                                    viewModel.updateSettings { it.copy(translateDescriptions = next) }
                                },
                                descriptionTargetLang = currentSettings.descriptionTargetLang,
                                onDescriptionTargetLangChange = { next ->
                                    viewModel.updateSettings { it.copy(descriptionTargetLang = next) }
                                },
                                manhwaTranslationTargetLang = currentSettings.manhwaTranslationTargetLang,
                                onManhwaTranslationTargetLangChange = { next ->
                                    viewModel.updateSettings { it.copy(manhwaTranslationTargetLang = next) }
                                },
                                manhwaTranslationProvider = currentSettings.manhwaTranslationProvider,
                                onManhwaTranslationProviderChange = { next ->
                                    viewModel.updateSettings { it.copy(manhwaTranslationProvider = next) }
                                }
                            )
                        }
                    }
                    SettingsSection.PRIVACY -> {
                        val scrollState = rememberRestorableScrollState(
                            scrollKey = "settings_scroll_${section.name}",
                            viewModel = viewModel,
                            isReady = isPageSettled
                        )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(top = contentTopPadding, bottom = subSectionBottomPadding)
                        ) {
                            SettingsPrivacySection(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp)
                                    .padding(horizontal = SettingsTokens.PageGutter),
                                betaTestPrivacy = currentSettings.betaTestPrivacy,
                                onBetaTestPrivacyChange = { next ->
                                    viewModel.updateSettings { it.copy(betaTestPrivacy = next) }
                                },
                                isPasscodeEnabled = currentSettings.isPasscodeEnabled,
                                passcodeHash = currentSettings.passcodeHash,
                                onEnablePasscode = { pin -> viewModel.enablePasscode(pin) },
                                onDisablePasscode = { viewModel.disablePasscode() },
                                onChangePasscode = { pin -> viewModel.changePasscode(pin) }
                            )
                        }
                    }
                    SettingsSection.NOTIFICATIONS -> {
                        val monitoredActorsCount by remember(viewModel) {
                            viewModel.allActors.map { it.size }.distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = viewModel.allActors.value.size)
                        val monitoredStudiosCount by remember(viewModel) {
                            viewModel.allStudios.map { it.size }.distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = viewModel.allStudios.value.size)
                        val customPornhubCatalogues by viewModel.customPornhubCatalogues.collectAsStateWithLifecycle()
                        val customXhamsterCatalogues by viewModel.customXhamsterCatalogues.collectAsStateWithLifecycle()
                        val deletedCatalogIds by viewModel.deletedCatalogIds.collectAsStateWithLifecycle()
                        val savedOnlyhavenCreatorsCount by remember(viewModel) {
                            viewModel.savedOnlyhavenCreators.map { it.size }.distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = viewModel.savedOnlyhavenCreators.value.size)
                        val isSendingTestNotification by viewModel.isSendingTestNotification.collectAsStateWithLifecycle()
                        val backgroundSyncState by viewModel.backgroundSyncState.collectAsStateWithLifecycle()

                        val deletedLower = remember(deletedCatalogIds) {
                            deletedCatalogIds.mapTo(HashSet(deletedCatalogIds.size)) {
                                it.trim().lowercase(java.util.Locale.US)
                            }
                        }
                        val isSexMexDeleted = remember(deletedLower) {
                            com.example.notifications.NotificationSyncEngine.SEXMEX_CATALOG_ID.lowercase(java.util.Locale.US) in deletedLower
                        }
                        val pornhubNotificationItems = remember(customPornhubCatalogues, deletedLower) {
                            customPornhubCatalogues
                                .filter { it.id.trim().lowercase(java.util.Locale.US) !in deletedLower }
                                .map { cat ->
                                    WebNotificationCatalogueItem(
                                        id = cat.id,
                                        name = cat.modelName.trim().ifBlank { "Pornhub Catalogue" },
                                        avatarUrl = cat.avatarUrl.trim(),
                                        badgeType = cat.badgeType.trim()
                                    )
                                }
                        }
                        val xhamsterNotificationItems = remember(customXhamsterCatalogues, deletedLower) {
                            customXhamsterCatalogues
                                .filter { it.id.trim().lowercase(java.util.Locale.US) !in deletedLower }
                                .map { cat ->
                                    WebNotificationCatalogueItem(
                                        id = cat.id,
                                        name = cat.modelName.trim().ifBlank { "xHamster Catalogue" },
                                        avatarUrl = cat.avatarUrl.trim(),
                                        badgeType = cat.badgeType.trim()
                                    )
                                }
                        }

                        var hasNotificationPermission by remember {
                            mutableStateOf(cachedNotificationPermission.get() ?: false)
                        }
                        var isBatteryOptimizationIgnored by remember {
                            mutableStateOf(cachedBatteryOptimizationIgnored.get() ?: false)
                        }
                        var notificationStatusMessage by remember { mutableStateOf("") }
                        var pendingTestNotificationAfterGrant by remember { mutableStateOf(false) }

                        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                        DisposableEffect(lifecycleOwner) {
                            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                                    val perm = com.example.data.util.SceneNotificationHelper.hasNotificationPermission(context)
                                    val battery = viewModel.isBatteryOptimizationIgnored()
                                    cachedNotificationPermission.set(perm)
                                    cachedBatteryOptimizationIgnored.set(battery)
                                    hasNotificationPermission = perm
                                    isBatteryOptimizationIgnored = battery
                                }
                            }
                            lifecycleOwner.lifecycle.addObserver(observer)
                            onDispose {
                                lifecycleOwner.lifecycle.removeObserver(observer)
                            }
                        }

                        val notificationPermissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                            contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
                        ) { granted ->
                            val effectiveGranted = granted && com.example.data.util.SceneNotificationHelper.hasNotificationPermission(context)
                            cachedNotificationPermission.set(effectiveGranted)
                            hasNotificationPermission = effectiveGranted
                            if (pendingTestNotificationAfterGrant) {
                                pendingTestNotificationAfterGrant = false
                                if (effectiveGranted) {
                                    viewModel.sendRandomTestNotification { entity ->
                                        notificationStatusMessage = if (entity != null) {
                                            "Sent test notification: \"${entity.sceneTitle}\" (${entity.sourceName})"
                                        } else {
                                            "Could not fetch a random scene for test notification."
                                        }
                                    }
                                } else {
                                    notificationStatusMessage = "Permission denied. Enable notifications in System Settings to receive alerts."
                                }
                            } else {
                                notificationStatusMessage = if (effectiveGranted) {
                                    "Notifications enabled."
                                } else {
                                    "Permission denied. Enable notifications in System Settings."
                                }
                            }
                        }

                        LaunchedEffect(Unit) {
                            // Defer system IPC / WorkManager scheduling until after the transition settles
                            // and ensure channel/WorkManager setup runs at most once per app session.
                            delay(AppMotion.DefaultDurationMs.toLong())
                            val (perm, batteryIgnored) = withContext(Dispatchers.IO) {
                                if (hasVerifiedNotificationInfraThisSession.compareAndSet(false, true)) {
                                    com.example.data.util.SceneNotificationHelper.ensureChannelCreated(context)
                                    com.example.notifications.NotificationSyncScheduler.ensurePeriodicSyncScheduled(context)
                                }
                                com.example.data.util.SceneNotificationHelper.hasNotificationPermission(context) to
                                    viewModel.isBatteryOptimizationIgnored()
                            }
                            cachedNotificationPermission.set(perm)
                            cachedBatteryOptimizationIgnored.set(batteryIgnored)
                            hasNotificationPermission = perm
                            isBatteryOptimizationIgnored = batteryIgnored
                        }
                        val scrollState = rememberRestorableScrollState(
                            scrollKey = "settings_scroll_${section.name}",
                            viewModel = viewModel,
                            isReady = isPageSettled
                        )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(top = contentTopPadding, bottom = subSectionBottomPadding)
                        ) {
                            SettingsNotificationsSection(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp)
                                    .padding(horizontal = SettingsTokens.PageGutter),
                                hasPermission = hasNotificationPermission,
                                isSendingTest = isSendingTestNotification,
                                statusMessage = notificationStatusMessage,
                                monitoredActorsCount = monitoredActorsCount,
                                monitoredStudiosCount = monitoredStudiosCount,
                                sexMexNotificationsEnabled = backgroundSyncState.sexMexNotificationsEnabled,
                                isSexMexDeleted = isSexMexDeleted,
                                pornhubNotificationsEnabled = backgroundSyncState.pornhubNotificationsEnabled,
                                pornhubCatalogues = pornhubNotificationItems,
                                enabledPornhubCatalogueIds = backgroundSyncState.enabledPornhubCatalogueIds,
                                xhamsterNotificationsEnabled = backgroundSyncState.xhamsterNotificationsEnabled,
                                xhamsterCatalogues = xhamsterNotificationItems,
                                enabledXhamsterCatalogueIds = backgroundSyncState.enabledXhamsterCatalogueIds,
                                onlyhavenNotificationsEnabled = backgroundSyncState.onlyhavenNotificationsEnabled,
                                savedOnlyhavenCreatorsCount = savedOnlyhavenCreatorsCount,
                                smartPowerGuardEnabled = backgroundSyncState.smartPowerGuardEnabled,
                                isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
                                onRequestPermission = {
                                    viewModel.suppressNextBackgroundLock()
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                        !com.example.data.util.SceneNotificationHelper.shouldOpenSettingsForPermission(context)
                                    ) {
                                        com.example.data.util.SceneNotificationHelper.markRuntimePermissionRequested(context)
                                        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        com.example.data.util.SceneNotificationHelper.openAppNotificationSettings(context)
                                    }
                                },
                                onOpenSystemSettings = {
                                    viewModel.suppressNextBackgroundLock()
                                    com.example.data.util.SceneNotificationHelper.openAppNotificationSettings(context)
                                },
                                onSexMexNotificationsChange = { enabled ->
                                    viewModel.setSexMexNotificationsEnabled(enabled)
                                },
                                onPornhubNotificationsChange = { enabled ->
                                    viewModel.setPornhubNotificationsEnabled(enabled)
                                },
                                onPornhubCatalogueNotificationChange = { catalogueId, enabled ->
                                    viewModel.setPornhubCatalogueNotificationEnabled(catalogueId, enabled)
                                },
                                onXhamsterNotificationsChange = { enabled ->
                                    viewModel.setXhamsterNotificationsEnabled(enabled)
                                },
                                onXhamsterCatalogueNotificationChange = { catalogueId, enabled ->
                                    viewModel.setXhamsterCatalogueNotificationEnabled(catalogueId, enabled)
                                },
                                onOnlyhavenNotificationsChange = { enabled ->
                                    viewModel.setOnlyhavenNotificationsEnabled(enabled)
                                },
                                onSendTestNotification = {
                                    hasNotificationPermission = com.example.data.util.SceneNotificationHelper.hasNotificationPermission(context)
                                    if (!hasNotificationPermission &&
                                        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                        !com.example.data.util.SceneNotificationHelper.shouldOpenSettingsForPermission(context)
                                    ) {
                                        pendingTestNotificationAfterGrant = true
                                        viewModel.suppressNextBackgroundLock()
                                        com.example.data.util.SceneNotificationHelper.markRuntimePermissionRequested(context)
                                        notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        viewModel.sendRandomTestNotification { entity ->
                                            notificationStatusMessage = when {
                                                entity == null -> "Could not fetch a random scene for test notification."
                                                !hasNotificationPermission -> "Saved to in-app history only (phone notifications disabled): \"${entity.sceneTitle}\""
                                                else -> "Sent test notification: \"${entity.sceneTitle}\" (${entity.sourceName})"
                                            }
                                        }
                                    }
                                },
                                onSmartPowerGuardChange = { enabled ->
                                    viewModel.setSmartPowerGuardEnabled(enabled)
                                },
                                onOpenBatteryOptimizationSettings = {
                                    viewModel.suppressNextBackgroundLock()
                                    viewModel.openBatteryOptimizationSettings()
                                }
                            )
                        }
                    }
                    SettingsSection.INTEGRATIONS -> {
                        val scrollState = rememberRestorableScrollState(
                            scrollKey = "settings_scroll_${section.name}",
                            viewModel = viewModel,
                            isReady = isPageSettled
                        )
                        SettingsIntegrationsContent(
                            currentSettings = currentSettings,
                            latestSettings = latestSettings,
                            scrollState = scrollState,
                            contentTopPadding = contentTopPadding,
                            contentBottomPadding = subSectionBottomPadding,
                            settingsColors = settingsColors,
                            onRegisterFlush = { flushFn -> flushIntegrationsRef.value = flushFn },
                            onUpdateSettings = { transform -> viewModel.updateSettings(transform) }
                        )
                    }
                    SettingsSection.FILTER -> {
                        val scrollState = rememberRestorableScrollState(
                            scrollKey = "settings_scroll_${section.name}",
                            viewModel = viewModel,
                            isReady = isPageSettled
                        )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(top = contentTopPadding, bottom = subSectionBottomPadding)
                        ) {
                            SettingsFilterSection(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp)
                                    .padding(horizontal = SettingsTokens.PageGutter),
                                enableStudioFilter = currentSettings.enableStudioFilter,
                                onEnableStudioFilterChange = { next ->
                                    viewModel.updateSettings { it.copy(enableStudioFilter = next) }
                                },
                                blockMalePerformers = currentSettings.blockMalePerformers,
                                onBlockMalePerformersChange = { next ->
                                    viewModel.updateSettings { it.copy(blockMalePerformers = next) }
                                },
                                hideStashCompilations = currentSettings.hideStashCompilations,
                                onHideStashCompilationsChange = { next ->
                                    viewModel.updateSettings { it.copy(hideStashCompilations = next) }
                                },
                                blockedStudioNames = currentSettings.blockedStudioNames,
                                onBlockStudio = { name -> viewModel.blockStudio(null, name) },
                                onUnblockStudio = { name -> viewModel.unblockStudio(name) },
                                onClearAll = { viewModel.clearAllBlockedStudios() }
                            )
                        }
                    }
                    SettingsSection.PROFILE -> {
                        val scrollState = rememberRestorableScrollState(
                            scrollKey = "settings_scroll_${section.name}",
                            viewModel = viewModel,
                            isReady = isPageSettled
                        )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .imePadding()
                                .verticalScroll(scrollState)
                                .padding(top = contentTopPadding, bottom = subSectionBottomPadding)
                        ) {
                            DataBackupSection(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp)
                                    .padding(horizontal = SettingsTokens.PageGutter),
                                onExportJson = { viewModel.exportDataJson() },
                                onImportJson = { jsonStr -> viewModel.importJsonData(jsonStr) },
                                onExportBytes = { viewModel.exportDataBytes() },
                                onImportBytes = { bytes -> viewModel.importBackupBytes(bytes) },
                                supabaseSyncState = supabaseSyncState,
                                onSupabaseSignIn = { identifier, pwd -> viewModel.supabaseSignIn(identifier, pwd) },
                                onSupabaseSignUp = { username, email, pwd -> viewModel.supabaseSignUp(username, email, pwd) },
                                onSupabaseVerifyOtp = { email, otp -> viewModel.supabaseVerifyEmailOtp(email, otp) },
                                onSupabaseResendConfirmation = { email -> viewModel.supabaseResendConfirmation(email) },
                                onSupabaseDismissConfirmation = { viewModel.supabaseDismissConfirmationBanner() },
                                onClearSupabaseStatus = { viewModel.clearSupabaseStatus() },
                                onSupabaseSignOut = { viewModel.supabaseSignOut() },
                                onUpdateSupabaseAvatarProfile = { url, x, y, z -> viewModel.updateSupabaseAvatarProfile(url, x, y, z) },
                                onUpdateSupabaseProfileMedia = { avatarUrl, ax, ay, az, bgUrl, bx, by, bz ->
                                    viewModel.updateSupabaseProfileMedia(
                                        rawAvatarUrl = avatarUrl,
                                        avatarPosX = ax,
                                        avatarPosY = ay,
                                        avatarZoom = az,
                                        rawBackgroundUrl = bgUrl,
                                        backgroundPosX = bx,
                                        backgroundPosY = by,
                                        backgroundZoom = bz
                                    )
                                },
                                onVerifySupabasePassword = { pwd -> viewModel.verifySupabaseAccountPassword(pwd) },
                                onDeleteSupabaseAccount = { verifiedPwd -> viewModel.deleteSupabaseAccount(verifiedPwd) },
                                onSupabaseSyncNow = { viewModel.requestManualSupabaseUpload() },
                                onSupabaseRestoreNow = { viewModel.restoreFromSupabaseNow() },
                                onToggleSupabaseAutoSync = { enabled -> viewModel.setSupabaseAutoSync(enabled) },
                                onRefreshBackupEstimate = { viewModel.refreshBackupSizeEstimate() },
                                onRetryCloudVerification = { viewModel.retryCloudVerificationAndSync() },
                                onResolveConflictSmartMerge = { viewModel.resolveSupabaseConflictSmartMerge() },
                                onResolveConflictRestore = { viewModel.resolveSupabaseConflictRestore() },
                                onResolveConflictOverwrite = { viewModel.resolveSupabaseConflictOverwrite() },
                                onDismissConflictPrompt = { viewModel.dismissSupabaseConflictPrompt() },
                                onCreateManualSnapshot = { viewModel.createManualSnapshotNow() },
                                onRestoreSnapshot = { snapshotId, smartMerge -> viewModel.restoreSnapshotById(snapshotId, smartMerge) },
                                onDeleteSnapshot = { snapshotId -> viewModel.deleteSnapshotById(snapshotId) },
                                openRestoreHistoryRequest = openRestoreHistoryRequest,
                                onOpenRestoreHistoryHandled = { openRestoreHistoryRequest = false },
                                onBeforeExternalActivityLaunch = { viewModel.suppressNextBackgroundLock() }
                            )
                        }
                    }
                    SettingsSection.SAMPLE_DATA -> {
                        val isProcessingSampleData by viewModel.isProcessingSampleData.collectAsStateWithLifecycle()
                        val scrollState = rememberRestorableScrollState(
                            scrollKey = "settings_scroll_${section.name}",
                            viewModel = viewModel,
                            isReady = isPageSettled
                        )
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .padding(top = contentTopPadding, bottom = subSectionBottomPadding)
                        ) {
                            SettingsSampleDataSection(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp)
                                    .padding(horizontal = SettingsTokens.PageGutter),
                                sampleDataStatus = sampleDataStatus,
                                accentColor = accent,
                                isProcessing = isProcessingSampleData,
                                onLoadSample = {
                                    viewModel.importSampleDataset { count ->
                                        sampleDataStatus = "Loaded $count sample scenes successfully!"
                                    }
                                },
                                onClearSample = {
                                    viewModel.clearSampleDataset { count ->
                                        sampleDataStatus = "Cleared $count sample scenes!"
                                    }
                                }
                            )
                        }
                    }
                    }
                }
            }

            SettingsTopBar(
                currentSection = currentSection,
                statusBarTopPadding = statusBarTopPadding,
                onBack = { handleBack() },
                onAddCatalogue = if (currentSection == SettingsSection.CATALOGUES_MANAGEMENT) {
                    { showAddCatalogueSheet = true }
                } else {
                    null
                },
                onRestoreHistory = if (currentSection == SettingsSection.PROFILE && supabaseSyncState.isAuthenticated) {
                    { openRestoreHistoryRequest = true }
                } else {
                    null
                },
                restoreHistoryEnabled = !(supabaseSyncState.isSyncing ||
                    supabaseSyncState.isRestoring ||
                    supabaseSyncState.isDeletingAccount),
                colors = settingsColors,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        }
    }
}

@Composable
private fun SettingsIntegrationsContent(
    currentSettings: SettingsEntity,
    latestSettings: SettingsEntity,
    scrollState: androidx.compose.foundation.ScrollState,
    contentTopPadding: androidx.compose.ui.unit.Dp,
    contentBottomPadding: androidx.compose.ui.unit.Dp,
    settingsColors: SettingsColors,
    onRegisterFlush: ((() -> Unit)?) -> Unit,
    onUpdateSettings: ((SettingsEntity) -> SettingsEntity) -> Unit
) {
    var torboxKey by remember { mutableStateOf(currentSettings.torboxApiKey) }
    var lastPersistedTorboxKey by remember { mutableStateOf(currentSettings.torboxApiKey) }
    var rdKey by remember { mutableStateOf(currentSettings.realDebridApiKey) }
    var lastPersistedRdKey by remember { mutableStateOf(currentSettings.realDebridApiKey) }
    var stashDbKey by remember { mutableStateOf(currentSettings.stashDbApiKey) }
    var lastPersistedStashDbKey by remember { mutableStateOf(currentSettings.stashDbApiKey) }
    var showStashDbKey by remember { mutableStateOf(false) }
    var javstashKey by remember { mutableStateOf(currentSettings.javstashApiKey) }
    var lastPersistedJavstashKey by remember { mutableStateOf(currentSettings.javstashApiKey) }
    var showJavstashKey by remember { mutableStateOf(false) }
    var geminiKey by remember { mutableStateOf(currentSettings.geminiApiKey) }
    var lastPersistedGeminiKey by remember { mutableStateOf(currentSettings.geminiApiKey) }
    var showGeminiKey by remember { mutableStateOf(false) }

    // Synchronize local fields only when persisted values change externally (e.g. Cloud Restore / Import)
    LaunchedEffect(currentSettings.torboxApiKey) {
        if (currentSettings.torboxApiKey != lastPersistedTorboxKey) {
            torboxKey = currentSettings.torboxApiKey
            lastPersistedTorboxKey = currentSettings.torboxApiKey
        }
    }
    LaunchedEffect(currentSettings.realDebridApiKey) {
        if (currentSettings.realDebridApiKey != lastPersistedRdKey) {
            rdKey = currentSettings.realDebridApiKey
            lastPersistedRdKey = currentSettings.realDebridApiKey
        }
    }
    LaunchedEffect(currentSettings.stashDbApiKey) {
        if (currentSettings.stashDbApiKey != lastPersistedStashDbKey) {
            stashDbKey = currentSettings.stashDbApiKey
            lastPersistedStashDbKey = currentSettings.stashDbApiKey
        }
    }
    LaunchedEffect(currentSettings.javstashApiKey) {
        if (currentSettings.javstashApiKey != lastPersistedJavstashKey) {
            javstashKey = currentSettings.javstashApiKey
            lastPersistedJavstashKey = currentSettings.javstashApiKey
        }
    }
    LaunchedEffect(currentSettings.geminiApiKey) {
        if (currentSettings.geminiApiKey != lastPersistedGeminiKey) {
            geminiKey = currentSettings.geminiApiKey
            lastPersistedGeminiKey = currentSettings.geminiApiKey
        }
    }

    val flushPendingApiKeyEdits by rememberUpdatedState(newValue = {
        val sanitizedRd = com.example.network.debrid.RealDebridProvider.sanitizeApiKey(rdKey)
        val sanitizedTorbox = com.example.network.debrid.RealDebridProvider.sanitizeApiKey(torboxKey)
        val trimmedStash = stashDbKey.trim()
        val trimmedJav = javstashKey.trim()
        val trimmedGemini = geminiKey.trim()
        val base = latestSettings
        if (sanitizedRd != base.realDebridApiKey ||
            sanitizedTorbox != base.torboxApiKey ||
            trimmedStash != base.stashDbApiKey ||
            trimmedJav != base.javstashApiKey ||
            trimmedGemini != base.geminiApiKey
        ) {
            lastPersistedRdKey = sanitizedRd
            lastPersistedTorboxKey = sanitizedTorbox
            lastPersistedStashDbKey = trimmedStash
            lastPersistedJavstashKey = trimmedJav
            lastPersistedGeminiKey = trimmedGemini
            onUpdateSettings { latest ->
                latest.copy(
                    realDebridApiKey = sanitizedRd,
                    torboxApiKey = sanitizedTorbox,
                    stashDbApiKey = trimmedStash,
                    javstashApiKey = trimmedJav,
                    geminiApiKey = trimmedGemini
                )
            }
        }
    })

    DisposableEffect(Unit) {
        onRegisterFlush { flushPendingApiKeyEdits() }
        onDispose {
            flushPendingApiKeyEdits()
            onRegisterFlush(null)
        }
    }

    val hasPendingKeyEdits = rdKey != lastPersistedRdKey ||
        torboxKey != lastPersistedTorboxKey ||
        stashDbKey != lastPersistedStashDbKey ||
        javstashKey != lastPersistedJavstashKey ||
        geminiKey != lastPersistedGeminiKey

    // Debounce persistence only when the user has actually edited a key
    LaunchedEffect(hasPendingKeyEdits, rdKey, torboxKey, stashDbKey, javstashKey, geminiKey) {
        if (!hasPendingKeyEdits) return@LaunchedEffect
        delay(250L)
        flushPendingApiKeyEdits()
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(scrollState)
            .padding(top = contentTopPadding, bottom = contentBottomPadding)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .padding(horizontal = SettingsTokens.PageGutter),
            verticalArrangement = Arrangement.spacedBy(SettingsTokens.GroupSpacing)
        ) {
            IntegrationsDropdownDebridSection(
                modifier = Modifier.fillMaxWidth(),
                realDebridKey = rdKey,
                onRealDebridKeyChange = { rdKey = it },
                torboxKey = torboxKey,
                onTorboxKeyChange = { torboxKey = it },
                debridOrder = currentSettings.debridOrder,
                onDebridOrderChange = { nextOrder ->
                    flushPendingApiKeyEdits()
                    onUpdateSettings { it.copy(debridOrder = nextOrder) }
                }
            )

            Column {
                SettingsSectionHeader(text = "Metadata")
                GroupedCard {
                    SettingsApiKeyField(
                        label = "StashDB API Key",
                        value = stashDbKey,
                        onValueChange = { stashDbKey = it },
                        placeholder = "Paste StashDB API token here...",
                        helperText = "Get API key from stashdb.org profile",
                        isVisible = showStashDbKey,
                        onToggleVisibility = { showStashDbKey = !showStashDbKey },
                        testTag = "stashdb_api_key_input",
                        colors = settingsColors
                    )
                    SettingsDivider()
                    SettingsApiKeyField(
                        label = "JAVStash.org API Key",
                        value = javstashKey,
                        onValueChange = { javstashKey = it },
                        placeholder = "Paste JAVStash.org API token here...",
                        helperText = "Get API key from javstash.org profile",
                        isVisible = showJavstashKey,
                        onToggleVisibility = { showJavstashKey = !showJavstashKey },
                        testTag = "javstash_api_key_input",
                        colors = settingsColors
                    )
                }
            }

            Column {
                SettingsSectionHeader(text = "AI Subtitle Translation")
                GroupedCard {
                    SettingsApiKeyField(
                        label = "Gemini API Key",
                        value = geminiKey,
                        onValueChange = { geminiKey = it },
                        placeholder = "Paste Gemini API key here...",
                        helperText = "Used to translate Kanime English subtitles into Arabic (Google AI Studio)",
                        isVisible = showGeminiKey,
                        onToggleVisibility = { showGeminiKey = !showGeminiKey },
                        testTag = "gemini_api_key_input",
                        colors = settingsColors
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsApiKeyField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    helperText: String,
    isVisible: Boolean,
    onToggleVisibility: () -> Unit,
    testTag: String,
    colors: SettingsColors
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp, horizontal = 20.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = colors.textPrimary
        )

        Spacer(modifier = Modifier.height(10.dp))

        com.example.ui.components.SettingsCapsuleTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = placeholder,
            colors = colors,
            leadingIcon = {
                Icon(
                    imageVector = appIcon(AppIconRole.KEY),
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(19.dp)
                )
            },
            trailingIcon = {
                IconButton(
                    onClick = onToggleVisibility,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = appIcon(if (isVisible) AppIconRole.VISIBILITY_OFF else AppIconRole.VISIBILITY),
                        contentDescription = if (isVisible) "Hide API Key" else "Show API Key",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            },
            visualTransformation = if (isVisible) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )

        Text(
            text = helperText,
            fontSize = 12.sp,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 6.dp, top = 7.dp)
        )
    }
}
