package com.example.ui.screens

import android.content.pm.ActivityInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.MainViewModel
import com.example.ui.ScreenState
import com.example.ui.components.AppMotion
import com.example.ui.components.GoPlayer
import com.example.ui.components.AppCircularLoadingIndicator
import com.example.ui.components.LocalScreenTransitionSettledState
import com.example.ui.components.glass.LiquidGlassNavigationBar
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

private val DialogScrim = Color.Black.copy(alpha = 0.65f)

val LocalNavBarBottomInset = compositionLocalOf { 116.dp }
val LocalHazeState = compositionLocalOf<HazeState?> { null }

data class LandscapeLogoOverlayState(
    val enabled: Boolean = false,
    val javstashEnabled: Boolean = false,
    val configs: Map<String, com.example.data.local.entity.StudioLogoConfig> = emptyMap(),
    val studioLogosByName: Map<String, String> = emptyMap(),
    val stashDbApiKey: String = "",
    val javstashApiKey: String = "",
    val onRequestEditStudioLandscapeLogo: ((studioName: String, logoUrl: String?, coverUrl: String?, isJavStash: Boolean, cardAspectRatio: Float) -> Unit)? = null,
    val onRequestSceneCardActions: ((SceneCardQuickActionRequest) -> Unit)? = null
) {
    fun isEnabledForScene(isJavStash: Boolean): Boolean =
        enabled && (!isJavStash || javstashEnabled)
}

data class SceneCardQuickActionRequest(
    val scene: com.example.network.StashScene? = null,
    val studioId: String? = null,
    val studioName: String = "",
    val logoStudioName: String = "",
    val logoUrl: String? = null,
    val coverUrl: String? = null,
    val isJavStash: Boolean = false,
    val cardAspectRatio: Float = 16f / 9f,
    val catalogId: String? = null,
    val catalogTitle: String? = null,
    val onRequestRemoveCatalogue: ((String) -> Unit)? = null
)

private data class SceneCardActionsTarget(
    val scene: com.example.network.StashScene?,
    val studioId: String?,
    val studioName: String,
    val logoStudioItem: CustomizableCatalogStudio,
    val catalogId: String? = null,
    val catalogTitle: String? = null,
    val onRequestRemoveCatalogue: ((String) -> Unit)? = null
)

val LocalLandscapeLogoState = compositionLocalOf { LandscapeLogoOverlayState() }

private val SmoothScreenTransitionEasing = AppMotion.SmoothEaseOut

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainAppShell(viewModel: MainViewModel) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val coroutineScope = rememberCoroutineScope()

    val currentScreen by viewModel.screenState.collectAsStateWithLifecycle()
    val navDirection by viewModel.navDirection.collectAsStateWithLifecycle()
    val activeVideo by viewModel.activeVideo.collectAsStateWithLifecycle()
    val resolvingStatus by viewModel.resolvingVideoStatus.collectAsStateWithLifecycle()
    val startupWarmupState by viewModel.startupWarmupState.collectAsStateWithLifecycle()
    val resolvingCardId by viewModel.resolvingCardId.collectAsStateWithLifecycle()
    val videoResolutionError by viewModel.videoResolutionError.collectAsStateWithLifecycle()
    val currentSettings by viewModel.settings.collectAsStateWithLifecycle()
    LaunchedEffect(currentSettings.animationDurationMs) {
        AppMotion.updateDurationMs(currentSettings.animationDurationMs)
    }
    val activeInlineVideo by viewModel.activeInlineVideo.collectAsStateWithLifecycle()
    val activeSettingsSection by viewModel.activeSettingsSection.collectAsStateWithLifecycle()
    val allActors by viewModel.allActors.collectAsStateWithLifecycle()
    val savedActorIndex = remember(allActors) { com.example.data.util.ActorLookupIndex(allActors) }

    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val shellFocusManager = LocalFocusManager.current
    val shellKeyboardController = LocalSoftwareKeyboardController.current
    var isInPipMode by remember { mutableStateOf(activity?.isInPictureInPictureMode == true) }
    val currentActiveVideo by rememberUpdatedState(activeVideo)
    val currentActiveInlineVideo by rememberUpdatedState(activeInlineVideo)

    // Dismiss active focus and soft keyboard immediately on screen transitions so IME resize
    // animations never compete with screen slide/crossfade frames.
    LaunchedEffect(currentScreen) {
        shellFocusManager.clearFocus(force = true)
        shellKeyboardController?.hide()
    }

    // Synchronize screen orientation when inline card video playback is active (and not in fullscreen)
    LaunchedEffect(activity, activeVideo, activeInlineVideo, currentSettings.lockInlinePlayerPortrait) {
        if (activity != null && activeVideo == null) {
            if (activeInlineVideo != null && currentSettings.lockInlinePlayerPortrait) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    DisposableEffect(activity) {
        if (activity != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val listener = Consumer<PictureInPictureModeChangedInfo> { info ->
                isInPipMode = info.isInPictureInPictureMode
                if (info.isInPictureInPictureMode) {
                    val inlineVid = currentActiveInlineVideo
                    if (currentActiveVideo == null && inlineVid != null) {
                        viewModel.enterPipFromInline(
                            inlineVid.cardId,
                            viewModel.sharedPlayerManager.getPlayer().currentPosition
                        )
                    }
                } else {
                    if (viewModel.enteredPipFromInlineCard) {
                        viewModel.returnToInlineFromPip()
                    }
                }
            }
            activity.addOnPictureInPictureModeChangedListener(listener)
            onDispose { activity.removeOnPictureInPictureModeChangedListener(listener) }
        } else {
            onDispose { }
        }
    }

    // Handle back button press
    BackHandler(enabled = (activeVideo != null && !isInPipMode) || currentScreen !is ScreenState.Home) {
        if (activeVideo != null && !isInPipMode) {
            viewModel.closeVideo()
        } else {
            viewModel.navigateBack()
        }
    }

    var activeSceneActionsTarget by remember {
        mutableStateOf<SceneCardActionsTarget?>(null)
    }
    var activeStudioLogoSheetTarget by remember {
        mutableStateOf<CustomizableCatalogStudio?>(null)
    }

    LaunchedEffect(currentScreen.canonicalKey) {
        activeSceneActionsTarget = null
        activeStudioLogoSheetTarget = null
    }

    val studioLogosByName by viewModel.studioLogosByName.collectAsStateWithLifecycle()
    val parsedLogoConfigs by viewModel.studioLogoConfigsMap.collectAsStateWithLifecycle()

    val landscapeLogoState = remember(
        currentSettings.logoOnLandscape,
        currentSettings.javstashLogoOnLandscape,
        parsedLogoConfigs,
        currentSettings.stashDbApiKey,
        currentSettings.javstashApiKey,
        studioLogosByName
    ) {
        val buildLogoItem: (String, String?, String?, Boolean, Float) -> CustomizableCatalogStudio? =
            { studioName, logoUrl, coverUrl, isJavStash, cardAspectRatio ->
                val cleanName = studioName.trim()
                val key = com.example.data.local.entity.normalizeStudioConfigKey(cleanName)
                if (cleanName.isNotEmpty() && key.isNotEmpty()) {
                    val resolvedLogo = logoUrl?.trim()?.takeIf { it.isNotEmpty() }
                        ?: studioLogosByName[key]
                        ?: com.example.network.StashDbApiService.getCachedStudioLogo(cleanName)
                    val fallbackRes = if (resolvedLogo.isNullOrBlank() && key == "sexmex") {
                        com.example.R.drawable.ic_sexmex
                    } else {
                        null
                    }
                    CustomizableCatalogStudio(
                        key = key,
                        name = cleanName,
                        logoUrl = resolvedLogo,
                        fallbackDrawableRes = fallbackRes,
                        previewCoverUrl = coverUrl?.trim()?.takeIf { it.isNotEmpty() },
                        isJavStash = isJavStash,
                        previewAspectRatio = cardAspectRatio
                    )
                } else {
                    null
                }
            }
        LandscapeLogoOverlayState(
            enabled = currentSettings.logoOnLandscape,
            javstashEnabled = currentSettings.javstashLogoOnLandscape,
            configs = parsedLogoConfigs,
            studioLogosByName = studioLogosByName,
            stashDbApiKey = currentSettings.stashDbApiKey,
            javstashApiKey = currentSettings.javstashApiKey,
            onRequestEditStudioLandscapeLogo = { studioName, logoUrl, coverUrl, isJavStash, cardAspectRatio ->
                buildLogoItem(studioName, logoUrl, coverUrl, isJavStash, cardAspectRatio)?.let {
                    activeStudioLogoSheetTarget = it
                }
            },
            onRequestSceneCardActions = { request ->
                val cleanBlockName = request.studioName.trim().ifEmpty { request.logoStudioName.trim() }
                val logoItem = buildLogoItem(
                    request.logoStudioName.ifBlank { cleanBlockName },
                    request.logoUrl,
                    request.coverUrl,
                    request.isJavStash,
                    request.cardAspectRatio
                ) ?: CustomizableCatalogStudio(
                    key = "",
                    name = cleanBlockName,
                    logoUrl = request.logoUrl,
                    previewCoverUrl = request.coverUrl,
                    isJavStash = request.isJavStash,
                    previewAspectRatio = request.cardAspectRatio
                )
                if (request.scene != null || cleanBlockName.isNotEmpty() || !request.catalogId.isNullOrBlank()) {
                    activeSceneActionsTarget = SceneCardActionsTarget(
                        scene = request.scene,
                        studioId = request.studioId,
                        studioName = cleanBlockName,
                        logoStudioItem = logoItem,
                        catalogId = request.catalogId,
                        catalogTitle = request.catalogTitle,
                        onRequestRemoveCatalogue = request.onRequestRemoveCatalogue
                    )
                }
            }
        )
    }

    val screenTransitionSettledState = remember { mutableStateOf(true) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val isShellLandscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val isSettingsSubScreen = currentScreen is ScreenState.Settings &&
        activeSettingsSection != com.example.ui.SettingsSection.MAIN_MENU
    val shouldShowBottomBar = activeVideo == null &&
        currentScreen.routePolicy.showBottomBar &&
        !(currentScreen.routePolicy.hideBottomBarOnSettingsSubScreen && isSettingsSubScreen)
    val sysNavBottomDp = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var measuredNavBarHeightPx by remember { mutableIntStateOf(0) }
    val shouldReserveBottomBarInset = activeVideo == null && currentScreen.routePolicy.showBottomBar
    val navBarBottomInsetDp = remember(
        shouldReserveBottomBarInset,
        measuredNavBarHeightPx,
        currentSettings.navBarHeightDp,
        isShellLandscape,
        sysNavBottomDp,
        density
    ) {
        if (!shouldReserveBottomBarInset) {
            sysNavBottomDp + 16.dp
        } else if (measuredNavBarHeightPx > 0) {
            with(density) { measuredNavBarHeightPx.toDp() } + 12.dp
        } else {
            val safeBarH = currentSettings.navBarHeightDp.coerceIn(48, 80)
            val effectiveBarH = if (isShellLandscape) (safeBarH * 0.82f).dp else safeBarH.dp
            val verticalPad = if (isShellLandscape) 12.dp else 20.dp
            effectiveBarH + verticalPad + sysNavBottomDp + 12.dp
        }
    }

    val navBarVisibleState = remember {
        androidx.compose.animation.core.MutableTransitionState(shouldShowBottomBar)
    }.apply { targetState = shouldShowBottomBar }
    val keepHazeCapture = navBarVisibleState.currentState || navBarVisibleState.targetState
    val hazeState = remember { HazeState() }

    com.example.ui.components.ProvideSharedShimmer {
    CompositionLocalProvider(
        LocalLandscapeLogoState provides landscapeLogoState,
        LocalScreenTransitionSettledState provides screenTransitionSettledState,
        LocalNavBarBottomInset provides navBarBottomInsetDp,
        LocalHazeState provides (if (keepHazeCapture) hazeState else null),
        com.example.ui.components.LocalCardEdgeEffectEnabled provides currentSettings.edgeEffectEnabled,
        com.example.ui.components.LocalSavedActorIndex provides savedActorIndex
    ) {
                Scaffold(
                    containerColor = palette.bg,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0)
                ) { _ ->
                    Box(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        val saveableStateHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

                        val pendingEvictionKeys = remember { mutableStateListOf<String>() }

                        LaunchedEffect(saveableStateHolder) {
                            viewModel.evictedBackstackScreens.collect { poppedScreen ->
                                if (poppedScreen.routePolicy.layer != com.example.ui.RouteLayer.PRIMARY_TAB) {
                                    val key = poppedScreen.canonicalKey
                                    if (key !in pendingEvictionKeys) {
                                        pendingEvictionKeys.add(key)
                                    }
                                }
                            }
                        }

                        val isMemoryConstrained by com.example.AppMemoryGuard.isMemoryConstrained.collectAsStateWithLifecycle()

                        val isPrimaryBottomTab = currentScreen.routePolicy.layer == com.example.ui.RouteLayer.PRIMARY_TAB

                        var retainedPrimaryTab by remember { mutableStateOf<ScreenState>(ScreenState.Home) }
                        val resolvedPrimaryTab = remember(currentScreen, isPrimaryBottomTab, retainedPrimaryTab) {
                            if (isPrimaryBottomTab) {
                                when (currentScreen) {
                                    is ScreenState.Actors,
                                    is ScreenState.Studios -> ScreenState.ActorStudio
                                    else -> currentScreen
                                }
                            } else {
                                retainedPrimaryTab
                            }
                        }
                        LaunchedEffect(isPrimaryBottomTab, resolvedPrimaryTab.canonicalKey) {
                            if (isPrimaryBottomTab) {
                                retainedPrimaryTab = resolvedPrimaryTab
                            }
                        }

                        val secondaryScreen: ScreenState? = if (isPrimaryBottomTab) null else currentScreen

                        var activeLayerAMotion by remember {
                            mutableStateOf(
                                if (isPrimaryBottomTab) PrimaryLayerMotion.IDLE_VISIBLE
                                else PrimaryLayerMotion.IDLE_HIDDEN
                            )
                        }
                        var layerATransitionToken by remember { mutableIntStateOf(0) }
                        var layerAAnimatedToken by remember { mutableIntStateOf(0) }
                        val layerAProgress = remember { Animatable(1f) }
                        var isTabCrossfading by remember { mutableStateOf(false) }

                        LaunchedEffect(isPrimaryBottomTab) {
                            val currentIdle = activeLayerAMotion == PrimaryLayerMotion.IDLE_VISIBLE
                            if (isPrimaryBottomTab == currentIdle && layerATransitionToken == 0) {
                                return@LaunchedEffect
                            }
                            val targetShouldBeVisible = isPrimaryBottomTab
                            val currentlyMovingToVisible = activeLayerAMotion == PrimaryLayerMotion.ENTER_PARALLAX_LEFT ||
                                activeLayerAMotion == PrimaryLayerMotion.ENTER_SLIDE_RIGHT ||
                                activeLayerAMotion == PrimaryLayerMotion.HOLD_MODAL_ENTER ||
                                activeLayerAMotion == PrimaryLayerMotion.IDLE_VISIBLE
                            if (targetShouldBeVisible == currentlyMovingToVisible) {
                                return@LaunchedEffect
                            }
                            val isBack = viewModel.navDirection.value == MainViewModel.NavigationDirection.BACK
                            val involvedModal = secondaryScreen is ScreenState.Photoset ||
                                secondaryScreen is ScreenState.AddEditLink
                            val motion = when {
                                !isPrimaryBottomTab && involvedModal -> PrimaryLayerMotion.HOLD_MODAL_EXIT
                                isPrimaryBottomTab && involvedModal -> PrimaryLayerMotion.HOLD_MODAL_ENTER
                                !isPrimaryBottomTab && !isBack -> PrimaryLayerMotion.EXIT_PARALLAX_LEFT
                                !isPrimaryBottomTab && isBack -> PrimaryLayerMotion.EXIT_SLIDE_RIGHT
                                isPrimaryBottomTab && isBack -> PrimaryLayerMotion.ENTER_PARALLAX_LEFT
                                else -> PrimaryLayerMotion.ENTER_SLIDE_RIGHT
                            }
                            activeLayerAMotion = motion
                            val myToken = layerATransitionToken + 1
                            layerATransitionToken = myToken
                            val durationMs = when (motion) {
                                PrimaryLayerMotion.EXIT_SLIDE_RIGHT -> AppMotion.SecondarySlideBackMs
                                PrimaryLayerMotion.HOLD_MODAL_EXIT,
                                PrimaryLayerMotion.HOLD_MODAL_ENTER -> AppMotion.ViewerZoomFadeEnterMs
                                else -> AppMotion.SecondarySlideForwardMs
                            }
                            layerAProgress.snapTo(0f)
                            layerAAnimatedToken = myToken
                            try {
                                layerAProgress.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = durationMs, easing = LinearEasing)
                                )
                            } finally {
                                if (layerATransitionToken == myToken) {
                                    activeLayerAMotion = if (isPrimaryBottomTab) {
                                        PrimaryLayerMotion.IDLE_VISIBLE
                                    } else {
                                        PrimaryLayerMotion.IDLE_HIDDEN
                                    }
                                }
                            }
                        }

                        val secondaryTransition = updateTransition(
                            targetState = secondaryScreen,
                            label = "secondary_screen_motion_transition"
                        )
                        val isLayerATransitioning = activeLayerAMotion != PrimaryLayerMotion.IDLE_VISIBLE &&
                            activeLayerAMotion != PrimaryLayerMotion.IDLE_HIDDEN
                        val isSecondaryTransitioning = secondaryTransition.currentState?.canonicalKey !=
                            secondaryTransition.targetState?.canonicalKey
                        val isAnyTransitionRunning = isLayerATransitioning || isSecondaryTransitioning || isTabCrossfading

                        LaunchedEffect(isSecondaryTransitioning, currentScreen.canonicalKey, pendingEvictionKeys.size) {
                            if (!isSecondaryTransitioning && pendingEvictionKeys.isNotEmpty()) {
                                val toRemove = pendingEvictionKeys.toList()
                                pendingEvictionKeys.clear()
                                val activeKeys = setOfNotNull(
                                    currentScreen.canonicalKey,
                                    secondaryTransition.currentState?.canonicalKey,
                                    secondaryTransition.targetState?.canonicalKey
                                )
                                toRemove.forEach { key ->
                                    if (key !in activeKeys) {
                                        saveableStateHolder.removeState(key)
                                    }
                                }
                            }
                        }

                        SideEffect {
                            val settled = !isAnyTransitionRunning
                            if (screenTransitionSettledState.value != settled) {
                                screenTransitionSettledState.value = settled
                            }
                        }

                        val layerAZIndex = when (activeLayerAMotion) {
                            PrimaryLayerMotion.ENTER_SLIDE_RIGHT,
                            PrimaryLayerMotion.EXIT_SLIDE_RIGHT -> 2f
                            else -> 0f
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(palette.bg)
                                .clipToBounds()
                                .then(
                                    if (keepHazeCapture) {
                                        Modifier.haze(state = hazeState)
                                    } else {
                                        Modifier
                                    }
                                )
                        ) {
                            // Layer A: Persistent 5-Tab Host (Home, Directory, Onlyhaven, Kanime, Settings)
                            // Keeps all 5 tabs warm in memory with prominent directional GPU horizontal
                            // slide between tabs and synchronized parallax motion for secondary screens.
                            PersistentFiveTabHost(
                                viewModel = viewModel,
                                activeTab = resolvedPrimaryTab,
                                saveableStateHolder = saveableStateHolder,
                                isForegroundTabLayer = isPrimaryBottomTab,
                                isLayerPlaced = activeLayerAMotion != PrimaryLayerMotion.IDLE_HIDDEN,
                                isMemoryConstrained = isMemoryConstrained || activeVideo != null,
                                isTabDrawPassActive = startupWarmupState.isTabDrawPassActive,
                                onTabDrawPassComplete = viewModel::markTabDrawPassComplete,
                                onTabTransitionRunningChange = { isTabCrossfading = it },
                                backgroundColor = palette.bg,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(layerAZIndex)
                                    .graphicsLayer {
                                        compositingStrategy = CompositingStrategy.Auto
                                        val rawT = when (activeLayerAMotion) {
                                            PrimaryLayerMotion.IDLE_VISIBLE,
                                            PrimaryLayerMotion.IDLE_HIDDEN -> 1f
                                            else -> if (layerAAnimatedToken != layerATransitionToken) 0f else layerAProgress.value
                                        }
                                        when (activeLayerAMotion) {
                                            PrimaryLayerMotion.IDLE_VISIBLE -> {
                                                translationX = 0f
                                                scaleX = 1f
                                                scaleY = 1f
                                                alpha = 1f
                                            }
                                            PrimaryLayerMotion.IDLE_HIDDEN -> {
                                                translationX = 0f
                                                scaleX = 1f
                                                scaleY = 1f
                                                alpha = 0f
                                            }
                                            PrimaryLayerMotion.HOLD_MODAL_EXIT -> {
                                                val eased = SmoothScreenTransitionEasing.transform(rawT)
                                                translationX = 0f
                                                val s = 1f - 0.015f * eased
                                                scaleX = s
                                                scaleY = s
                                                alpha = 1f - 0.35f * eased
                                            }
                                            PrimaryLayerMotion.HOLD_MODAL_ENTER -> {
                                                val eased = SmoothScreenTransitionEasing.transform(rawT)
                                                translationX = 0f
                                                val s = 0.985f + 0.015f * eased
                                                scaleX = s
                                                scaleY = s
                                                alpha = 0.65f + 0.35f * eased
                                            }
                                            PrimaryLayerMotion.EXIT_PARALLAX_LEFT -> {
                                                val slideT = SmoothScreenTransitionEasing.transform(rawT)
                                                translationX = -(size.width * AppMotion.SecondaryParallaxRatio) * slideT
                                                val s = 1f - (1f - AppMotion.SecondaryParallaxScale) * slideT
                                                scaleX = s
                                                scaleY = s
                                                alpha = 1f - AppMotion.FadeOutEasing.transform(
                                                    (rawT * AppMotion.SecondarySlideForwardMs / AppMotion.SecondaryFadeOutForwardMs).coerceIn(0f, 1f)
                                                )
                                            }
                                            PrimaryLayerMotion.EXIT_SLIDE_RIGHT -> {
                                                val slideT = SmoothScreenTransitionEasing.transform(rawT)
                                                translationX = size.width * slideT
                                                scaleX = 1f
                                                scaleY = 1f
                                                alpha = 1f - AppMotion.FadeOutEasing.transform(
                                                    (rawT * AppMotion.SecondarySlideBackMs / AppMotion.SecondaryFadeOutBackMs).coerceIn(0f, 1f)
                                                )
                                            }
                                            PrimaryLayerMotion.ENTER_PARALLAX_LEFT -> {
                                                val slideT = SmoothScreenTransitionEasing.transform(rawT)
                                                translationX = -(size.width * AppMotion.SecondaryParallaxRatio) * (1f - slideT)
                                                val s = AppMotion.SecondaryParallaxScale + (1f - AppMotion.SecondaryParallaxScale) * slideT
                                                scaleX = s
                                                scaleY = s
                                                alpha = AppMotion.FadeInEasing.transform(
                                                    (rawT * AppMotion.SecondarySlideForwardMs / AppMotion.SecondaryFadeInMs).coerceIn(0f, 1f)
                                                )
                                            }
                                            PrimaryLayerMotion.ENTER_SLIDE_RIGHT -> {
                                                val slideT = SmoothScreenTransitionEasing.transform(rawT)
                                                translationX = size.width * (1f - slideT)
                                                scaleX = 1f
                                                scaleY = 1f
                                                alpha = AppMotion.FadeInEasing.transform(
                                                    (rawT * AppMotion.SecondarySlideForwardMs / AppMotion.SecondaryFadeInMs).coerceIn(0f, 1f)
                                                )
                                            }
                                        }
                                    }
                            )

                            // Layer B: Secondary / Detail / Modal Screens
                            // Group B & C: Horizontal slide + depth parallax
                            // Group D1 (Photoset): Zoom-Fade so it never clashes with HorizontalPager
                            // Group D2 (AddEditLink): Subtle vertical sheet-style rise
                            secondaryTransition.AnimatedContent(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(1f),
                                transitionSpec = {
                                    val latestDirection = viewModel.navDirection.value
                                    val isBack = latestDirection == MainViewModel.NavigationDirection.BACK
                                    val enteringPhotoset = targetState is ScreenState.Photoset
                                    val exitingPhotoset = initialState is ScreenState.Photoset
                                    val enteringForm = targetState is ScreenState.AddEditLink
                                    val exitingForm = initialState is ScreenState.AddEditLink

                                    val transform = when {
                                        initialState == null && targetState == null -> {
                                            EnterTransition.None togetherWith ExitTransition.None
                                        }
                                        // Group D1: Photoset fullscreen viewer — Zoom-Fade
                                        enteringPhotoset -> {
                                            (scaleIn(
                                                initialScale = AppMotion.ViewerScaleStart,
                                                animationSpec = AppMotion.DefaultFloatSpec
                                            ) + AppMotion.DefaultFadeIn).togetherWith(
                                                if (initialState == null) ExitTransition.None
                                                else AppMotion.DefaultFadeOut
                                            ).apply { targetContentZIndex = 1f }
                                        }
                                        exitingPhotoset -> {
                                            (if (targetState == null) EnterTransition.None
                                            else AppMotion.DefaultFadeIn)
                                                .togetherWith(
                                                    scaleOut(
                                                        targetScale = AppMotion.ViewerScaleStart,
                                                        animationSpec = AppMotion.DefaultFloatSpec
                                                    ) + AppMotion.DefaultFadeOut
                                                ).apply { targetContentZIndex = 0f }
                                        }
                                        // Group D2: AddEditLink form — Subtle Vertical Rise
                                        enteringForm -> {
                                            (slideInVertically(
                                                animationSpec = AppMotion.DefaultIntOffsetSpec
                                            ) { height -> (height * AppMotion.FormRiseOffsetFraction).toInt() } +
                                                AppMotion.DefaultFadeIn)
                                                .togetherWith(
                                                    if (initialState == null) ExitTransition.None
                                                    else AppMotion.DefaultFadeOut
                                                ).apply { targetContentZIndex = 1f }
                                        }
                                        exitingForm -> {
                                            (if (targetState == null) EnterTransition.None
                                            else AppMotion.DefaultFadeIn)
                                                .togetherWith(
                                                    slideOutVertically(
                                                        animationSpec = AppMotion.DefaultIntOffsetSpec
                                                    ) { height -> (height * AppMotion.FormRiseOffsetFraction).toInt() } +
                                                        AppMotion.DefaultFadeOut
                                                ).apply { targetContentZIndex = 0f }
                                        }
                                        // Group B & C: Primary -> Secondary
                                        initialState == null && targetState != null -> {
                                            if (isBack) {
                                                (slideInHorizontally(
                                                    animationSpec = AppMotion.DefaultIntOffsetSpec
                                                ) { width -> -(width * AppMotion.SecondaryParallaxRatio).toInt() } +
                                                    AppMotion.DefaultFadeIn +
                                                    scaleIn(
                                                        initialScale = AppMotion.SecondaryParallaxScale,
                                                        animationSpec = AppMotion.DefaultFloatSpec
                                                    ))
                                                    .togetherWith(ExitTransition.None)
                                                    .apply { targetContentZIndex = 0f }
                                            } else {
                                                (slideInHorizontally(
                                                    animationSpec = AppMotion.DefaultIntOffsetSpec
                                                ) { width -> width } +
                                                    AppMotion.DefaultFadeIn)
                                                    .togetherWith(ExitTransition.None)
                                                    .apply { targetContentZIndex = 1f }
                                            }
                                        }
                                        // Group B & C: Secondary -> Primary
                                        initialState != null && targetState == null -> {
                                            if (isBack) {
                                                EnterTransition.None
                                                    .togetherWith(
                                                        slideOutHorizontally(
                                                            animationSpec = AppMotion.DefaultIntOffsetSpec
                                                        ) { width -> width } +
                                                            AppMotion.DefaultFadeOut
                                                    ).apply { targetContentZIndex = 0f }
                                            } else {
                                                EnterTransition.None
                                                    .togetherWith(
                                                        slideOutHorizontally(
                                                            animationSpec = AppMotion.DefaultIntOffsetSpec
                                                        ) { width -> -(width * AppMotion.SecondaryParallaxRatio).toInt() } +
                                                            AppMotion.DefaultFadeOut +
                                                            scaleOut(
                                                                targetScale = AppMotion.SecondaryParallaxScale,
                                                                animationSpec = AppMotion.DefaultFloatSpec
                                                            )
                                                    ).apply { targetContentZIndex = 1f }
                                            }
                                        }
                                        // Group B & C: Secondary <-> Secondary (Back)
                                        isBack -> {
                                            (slideInHorizontally(
                                                animationSpec = AppMotion.DefaultIntOffsetSpec
                                            ) { width -> -(width * AppMotion.SecondaryParallaxRatio).toInt() } +
                                                AppMotion.DefaultFadeIn +
                                                scaleIn(
                                                    initialScale = AppMotion.SecondaryParallaxScale,
                                                    animationSpec = AppMotion.DefaultFloatSpec
                                                ))
                                                .togetherWith(
                                                    slideOutHorizontally(
                                                        animationSpec = AppMotion.DefaultIntOffsetSpec
                                                    ) { width -> width } +
                                                        AppMotion.DefaultFadeOut
                                                ).apply {
                                                    targetContentZIndex = 0f
                                                }
                                        }
                                        // Group B & C: Secondary <-> Secondary (Forward)
                                        else -> {
                                            (slideInHorizontally(
                                                animationSpec = AppMotion.DefaultIntOffsetSpec
                                            ) { width -> width } +
                                                AppMotion.DefaultFadeIn)
                                                .togetherWith(
                                                    slideOutHorizontally(
                                                        animationSpec = AppMotion.DefaultIntOffsetSpec
                                                    ) { width -> -(width * AppMotion.SecondaryParallaxRatio).toInt() } +
                                                        AppMotion.DefaultFadeOut +
                                                        scaleOut(
                                                            targetScale = AppMotion.SecondaryParallaxScale,
                                                            animationSpec = AppMotion.DefaultFloatSpec
                                                        )
                                                ).apply {
                                                    targetContentZIndex = 1f
                                                }
                                        }
                                    }
                                    transform.using(SizeTransform(clip = false))
                                }
                            ) { screen ->
                                if (screen == null) {
                                    Box(modifier = Modifier.fillMaxSize())
                                } else {
                                    val stateKey = remember(screen) { screen.canonicalKey }
                                    val isLayerBSlotActive = !isPrimaryBottomTab &&
                                        secondaryTransition.targetState?.canonicalKey == screen.canonicalKey
                                    CompositionLocalProvider(
                                        com.example.ui.components.LocalIsScreenRouteActive provides isLayerBSlotActive
                                    ) {
                                        saveableStateHolder.SaveableStateProvider(key = stateKey) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(palette.bg)
                                                    .graphicsLayer()
                                            ) {
                                                when (screen) {
                                                is ScreenState.Bookmarks -> BookmarksScreen(
                                                    viewModel = viewModel
                                                )
                                                is ScreenState.AddEditLink -> AddEditLinkScreen(viewModel, screen.linkId)
                                                is ScreenState.OnlyhavenCreatorDetails -> CreatorDetailsScreen(
                                                    viewModel = viewModel,
                                                    creator = screen.creator
                                                )
                                                is ScreenState.OnlyhavenSavedCreators -> SavedCreatorsScreen(
                                                    viewModel = viewModel
                                                )
                                                is ScreenState.Pawchive -> PawchiveScreen(
                                                    viewModel = viewModel
                                                )
                                                is ScreenState.PawchiveSaved -> PawchiveSavedScreen(
                                                    viewModel = viewModel
                                                )
                                                is ScreenState.KanimeCatalog -> KanimeCatalogScreen(
                                                    viewModel = viewModel,
                                                    order = screen.order,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.KanimeEpisodes -> KanimeEpisodesScreen(
                                                    viewModel = viewModel,
                                                    item = screen.item
                                                )
                                                is ScreenState.KanimeSaved -> KanimeSavedScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.KanimeHistory -> KanimeHistoryScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.Manhwa -> ManhwaScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.ManhwaCatalog -> ManhwaCatalogScreen(
                                                    viewModel = viewModel,
                                                    order = screen.order,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.ManhwaSeries -> ManhwaSeriesScreen(
                                                    viewModel = viewModel,
                                                    item = screen.item,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.ManhwaReader -> ManhwaReaderScreen(
                                                    viewModel = viewModel,
                                                    series = screen.series,
                                                    initialChapter = screen.chapter,
                                                    chapters = screen.chapters,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.ManhwaSaved -> ManhwaSavedScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.ManhwaDownloads -> ManhwaDownloadsScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.CatalogFeed -> CatalogFeedScreen(
                                                    viewModel = viewModel,
                                                    catalogType = screen.type,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.StashSceneDetails -> StashSceneDetailsScreen(
                                                    viewModel = viewModel,
                                                    scene = screen.scene,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.Photoset -> PhotosetScreen(
                                                    viewModel = viewModel,
                                                    title = screen.title,
                                                    items = screen.items,
                                                    femalePerformers = screen.femalePerformers,
                                                    isJavStash = screen.isJavStash,
                                                    initialPreviewIndex = screen.initialPreviewIndex,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.HomeActor -> ActorScreen(
                                                    viewModel = viewModel,
                                                    performer = screen.performer,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.SexMexPerformer -> SexMexPerformerScreen(
                                                    viewModel = viewModel,
                                                    performer = screen.performer,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.PornhubPerformer -> PornhubPerformerScreen(
                                                    viewModel = viewModel,
                                                    performer = screen.performer,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.PornhubFeed -> PornhubFeedScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.XhamsterPerformer -> XhamsterPerformerScreen(
                                                    viewModel = viewModel,
                                                    performer = screen.performer,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.XhamsterFeed -> XhamsterFeedScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.HomeStudio -> StudioScreen(
                                                    viewModel = viewModel,
                                                    studioId = screen.studioId,
                                                    studioName = screen.studioName,
                                                    isJavStash = screen.isJavStash,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.SubStudios -> SubStudiosScreen(
                                                    viewModel = viewModel,
                                                    parentStudioId = screen.parentStudioId,
                                                    parentStudioName = screen.parentStudioName,
                                                    isJavStash = screen.isJavStash,
                                                    preloadedSubStudios = screen.preloadedSubStudios,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.HomeSearchScenes -> HomeSearchScenesScreen(
                                                    viewModel = viewModel,
                                                    query = screen.query,
                                                    isJavStash = screen.isJavStash,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.Saved -> SavedScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.History -> HistoryScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.Notifications -> NotificationsScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                is ScreenState.Downloads -> DownloadsScreen(
                                                    viewModel = viewModel,
                                                    onBack = { viewModel.navigateBack() }
                                                )
                                                else -> Unit
                                            }
                                        }
                                    }
                                    }
                                }
                            }
                        }

                        val selectedTabId = remember(currentScreen) {
                            currentScreen.routePolicy.ownerTabId
                        }

                        AnimatedVisibility(
                            visibleState = navBarVisibleState,
                            enter = slideInVertically(animationSpec = AppMotion.DefaultIntOffsetSpec) { it } + AppMotion.DefaultFadeIn,
                            exit = slideOutVertically(animationSpec = AppMotion.DefaultIntOffsetSpec) { it } + AppMotion.DefaultFadeOut,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .onSizeChanged { size ->
                                    if (shouldShowBottomBar && size.height > 0 && measuredNavBarHeightPx != size.height) {
                                        measuredNavBarHeightPx = size.height
                                    }
                                }
                        ) {
                            LiquidGlassNavigationBar(
                                selectedId = selectedTabId,
                                onItemSelected = { item ->
                                    viewModel.navigateTo(item.targetScreen)
                                },
                                onItemReselected = { item ->
                                    if (currentScreen.routePolicy.layer == com.example.ui.RouteLayer.SECONDARY) {
                                        viewModel.navigateBack()
                                    } else {
                                        when (item.id) {
                                            "home" -> {
                                                if (viewModel.isHomeSearchExpanded.value || viewModel.searchQuery.value.isNotEmpty()) {
                                                    viewModel.collapseAndClearHomeSearch()
                                                }
                                                viewModel.triggerScrollToTop("home")
                                            }
                                            "actor_studio" -> {
                                                viewModel.triggerScrollToTop("actor_studio")
                                            }
                                            "onlyhaven" -> {
                                                if (viewModel.onlyhavenSearchQuery.value.isNotEmpty()) {
                                                    viewModel.setOnlyhavenSearchQuery("")
                                                }
                                                viewModel.triggerScrollToTop("onlyhaven")
                                            }
                                            "kanime" -> {
                                                if (viewModel.kanimeSearchQuery.value.isNotEmpty()) {
                                                    viewModel.setKanimeSearchQuery("")
                                                }
                                                viewModel.triggerScrollToTop("kanime")
                                            }
                                        }
                                    }
                                },
                                barHeightDp = currentSettings.navBarHeightDp,
                                transparency = currentSettings.navBarTransparency,
                                blurRadiusDp = currentSettings.navBarBlurDp,
                                activeTabBlurDp = currentSettings.navBarActiveTabBlurDp,
                                activeTabIntensity = currentSettings.navBarActiveTabIntensity
                            )
                        }

                        AnimatedVisibility(
                            visible = activeVideo != null,
                            enter = AppMotion.defaultScaleFadeIn(0.94f),
                            exit = AppMotion.defaultScaleFadeOut(0.94f)
                        ) {
                            activeVideo?.let { video ->
                                GoPlayer(
                                    title = video.title,
                                    qualities = video.qualities,
                                    subtitles = video.subtitles,
                                    defaultHeaders = video.headers,
                                    initialPositionMs = video.initialPositionMs,
                                    startInLandscape = video.startInLandscape,
                                    startInVrMode = video.startInVrMode,
                                    exoPlayer = viewModel.sharedPlayerManager.getPlayer(),
                                    lockInlinePortrait = currentSettings.lockInlinePlayerPortrait,
                                    onClose = { viewModel.closeVideo() },
                                    onTerminateAll = { viewModel.terminateAllVideoPlayback() }
                                )
                            }
                        }

                        if (resolvingCardId == null && !isInPipMode) {
                            resolvingStatus?.let { statusText ->
                                BackHandler {
                                    viewModel.cancelVideoResolution()
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(DialogScrim)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {},
                                    contentAlignment = Alignment.Center
                                ) {
                                    Card(
                                        modifier = Modifier
                                            .widthIn(max = 320.dp)
                                            .padding(20.dp),
                                        shape = RoundedCornerShape(20.dp),
                                        colors = CardDefaults.cardColors(containerColor = palette.cardBg)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 22.dp, bottom = 14.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            Image(
                                                painter = painterResource(id = R.drawable.ic_app_icon_full),
                                                contentDescription = "App Icon",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(54.dp)
                                                    .clip(CircleShape)
                                            )
                                            AppCircularLoadingIndicator(
                                                color = accent,
                                                trackColor = accent.copy(alpha = 0.16f),
                                                strokeWidth = 3.dp,
                                                modifier = Modifier.size(32.dp)
                                            )
                                            Text(
                                                text = statusText,
                                                color = palette.textSecondary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Normal,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                            )
                                            TextButton(
                                                onClick = { viewModel.cancelVideoResolution() },
                                                modifier = Modifier.testTag("cancel_video_resolution_button")
                                            ) {
                                                Text(
                                                    text = "Cancel",
                                                    color = accent,
                                                    fontSize = 13.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (resolvingCardId == null && !isInPipMode) {
                            videoResolutionError?.let { errText ->
                                val settingsColors = com.example.ui.components.rememberSettingsColors()
                                com.example.ui.components.SettingsModalBottomSheet(
                                    title = "Stream Playback Error",
                                    subtitle = "Unable to resolve playable video stream",
                                    onDismissRequest = { viewModel.dismissVideoError() },
                                    colors = settingsColors,
                                    leadingAction = {
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(settingsColors.danger.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = appIcon(AppIconRole.ERROR),
                                                contentDescription = null,
                                                tint = settingsColors.danger,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                ) {
                                    com.example.ui.components.GroupedCard(
                                        colors = settingsColors,
                                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)
                                    ) {
                                        Text(
                                            text = errText,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                            color = settingsColors.textSecondary
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(14.dp))
                                    Button(
                                        onClick = { viewModel.dismissVideoError() },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = accent,
                                            contentColor = Color.White
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text("OK", fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                                    }
                                }
                            }
                        }
                        if (!isInPipMode) {
                            activeSceneActionsTarget?.let { target ->
                                val savedCatalogScenes by viewModel.savedCatalogScenes.collectAsStateWithLifecycle()
                                val allSavedLinks by viewModel.allLinks.collectAsStateWithLifecycle()
                                val isTargetSceneSaved = remember(target.scene, savedCatalogScenes, allSavedLinks) {
                                    target.scene?.let { sc ->
                                        com.example.data.util.SceneSavePolicy.isSceneSaved(
                                            scene = sc,
                                            savedCatalogScenes = savedCatalogScenes,
                                            links = allSavedLinks
                                        )
                                    } == true
                                }
                                val savedCfg = landscapeLogoState.configs[target.logoStudioItem.key]
                                    ?: com.example.data.local.entity.defaultStudioLogoConfigFor(target.logoStudioItem.key)
                                val isLogoCurrentlyVisibleOnCard = landscapeLogoState.isEnabledForScene(target.logoStudioItem.isJavStash) && savedCfg.enabled
                                val effectiveInitialConfig = savedCfg.copy(
                                    enabled = isLogoCurrentlyVisibleOnCard
                                )
                                val downloadPrepState by viewModel.downloadPreparationState.collectAsStateWithLifecycle()
                                SceneCardStudioActionsBottomSheet(
                                    studioName = target.studioName,
                                    logoStudioItem = target.logoStudioItem,
                                    initialLogoConfig = effectiveInitialConfig,
                                    stashDbApiKey = if (target.logoStudioItem.isJavStash) {
                                        currentSettings.javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
                                    } else {
                                        currentSettings.stashDbApiKey
                                    },
                                    isLogoVisibleOnCard = isLogoCurrentlyVisibleOnCard,
                                    isBetaTest = com.example.ui.theme.LocalBetaTestPrivacy.current,
                                    isSceneSaved = isTargetSceneSaved,
                                    onToggleSaveScene = target.scene?.let { sc ->
                                        {
                                            val wasSaved = isTargetSceneSaved
                                            viewModel.quickSaveHomeCatalogScene(sc)
                                            android.widget.Toast.makeText(
                                                context,
                                                if (wasSaved) "Removed from Saved" else "Added to Saved",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                            activeSceneActionsTarget = null
                                        }
                                    },
                                    onEnterDownloadStep = target.scene?.let { sc ->
                                        {
                                            viewModel.prepareSceneDownloadOptions(sc)
                                        }
                                    },
                                    onExitDownloadStep = {
                                        viewModel.cancelDownloadPreparation()
                                    },
                                    inlineDownloadContent = target.scene?.let { sc ->
                                        { onBackToMenu, onClose ->
                                            val displayTitle = remember(sc) {
                                                SavedSceneSortEngine.resolveDisplayedCardTitle(sc).ifBlank { sc.title }
                                            }
                                            com.example.ui.components.DownloadQualityPickerContent(
                                                sceneTitle = displayTitle,
                                                preparationState = downloadPrepState,
                                                onDismiss = {
                                                    viewModel.cancelDownloadPreparation()
                                                    onClose()
                                                },
                                                onRetry = {
                                                    viewModel.prepareSceneDownloadOptions(sc)
                                                },
                                                onOpenStreamLinks = {
                                                    viewModel.cancelDownloadPreparation()
                                                    onClose()
                                                    viewModel.navigateTo(ScreenState.StashSceneDetails(sc))
                                                },
                                                onOpenSettings = {
                                                    viewModel.cancelDownloadPreparation()
                                                    onClose()
                                                    viewModel.navigateTo(ScreenState.Settings)
                                                },
                                                onConfirmDownload = { selectedOption, allOptions ->
                                                    viewModel.cancelDownloadPreparation()
                                                    onClose()
                                                    viewModel.enqueuePreparedDownload(
                                                        scene = sc,
                                                        selectedOption = selectedOption,
                                                        allOptions = allOptions
                                                    ) { outcome ->
                                                        val label = if (!selectedOption.isMagnet && !selectedOption.hosterName.isNullOrBlank()) {
                                                            selectedOption.hosterName
                                                        } else {
                                                            selectedOption.qualityKey
                                                        }
                                                        val msg = when (outcome) {
                                                            MainViewModel.EnqueueDownloadOutcome.QUEUED -> "Queued $label download"
                                                            MainViewModel.EnqueueDownloadOutcome.REQUEUED -> "Resumed $label download"
                                                            MainViewModel.EnqueueDownloadOutcome.ALREADY_IN_QUEUE -> "Already in Downloads queue"
                                                            MainViewModel.EnqueueDownloadOutcome.ALREADY_COMPLETED -> "Already downloaded offline"
                                                        }
                                                        android.widget.Toast.makeText(
                                                            context,
                                                            msg,
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                },
                                                onConfirmAlbumClips = { parentOption, selectedClips ->
                                                    viewModel.cancelDownloadPreparation()
                                                    onClose()
                                                    viewModel.enqueueAlbumClipsDownload(
                                                        scene = sc,
                                                        parentOption = parentOption,
                                                        selectedClips = selectedClips
                                                    ) { queuedCount, skippedCount ->
                                                        val msg = when {
                                                            queuedCount == 0 -> "Selected clips are already in Downloads"
                                                            queuedCount == 1 && skippedCount == 0 -> "Queued 1 clip for sequential download"
                                                            skippedCount > 0 -> "Queued $queuedCount clip(s) ($skippedCount already in Downloads)"
                                                            else -> "Queued $queuedCount clips sequentially"
                                                        }
                                                        android.widget.Toast.makeText(
                                                            context,
                                                            msg,
                                                            android.widget.Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                                },
                                                inlineStreamLinksContent = { onCloseStream ->
                                                    val currentStreams = remember(sc, allSavedLinks) {
                                                        viewModel.getEmbeddedStreamsForScene(sc)
                                                    }
                                                    var draftMagnetHD by remember(sc.id) { mutableStateOf(currentStreams.magnetHD) }
                                                    var draftMagnet4K by remember(sc.id) { mutableStateOf(currentStreams.magnet4K) }
                                                    var draftUrlHD by remember(sc.id) { mutableStateOf(currentStreams.urlHD) }
                                                    var draftUrl4K by remember(sc.id) { mutableStateOf(currentStreams.url4K) }
                                                    var draftMagnetVR by remember(sc.id) { mutableStateOf(currentStreams.magnetVR) }
                                                    var draftUrlVR by remember(sc.id) { mutableStateOf(currentStreams.urlVR) }

                                                    com.example.ui.components.StreamLinksSheetContent(
                                                        magnetHD = draftMagnetHD,
                                                        onMagnetHDChange = { draftMagnetHD = it },
                                                        magnet4K = draftMagnet4K,
                                                        onMagnet4KChange = { draftMagnet4K = it },
                                                        urlHD = draftUrlHD,
                                                        onUrlHDChange = { draftUrlHD = it },
                                                        url4K = draftUrl4K,
                                                        onUrl4KChange = { draftUrl4K = it },
                                                        magnetVR = draftMagnetVR,
                                                        onMagnetVRChange = { draftMagnetVR = it },
                                                        urlVR = draftUrlVR,
                                                        onUrlVRChange = { draftUrlVR = it },
                                                        onCancel = onCloseStream,
                                                        onSave = {
                                                            val updated = com.example.ui.EmbeddedSceneStreams(
                                                                magnetHD = draftMagnetHD.trim(),
                                                                magnet4K = draftMagnet4K.trim(),
                                                                urlHD = draftUrlHD.trim(),
                                                                url4K = draftUrl4K.trim(),
                                                                magnetVR = draftMagnetVR.trim(),
                                                                urlVR = draftUrlVR.trim()
                                                            )
                                                            viewModel.saveSceneWithEmbeddedStreams(sc, updated)
                                                            onCloseStream()
                                                            android.widget.Toast.makeText(
                                                                context,
                                                                "Stream links saved",
                                                                android.widget.Toast.LENGTH_SHORT
                                                            ).show()
                                                        },
                                                        applyHorizontalPadding = false
                                                    )
                                                },
                                                onBackToMenu = onBackToMenu,
                                                applyHorizontalPadding = false
                                            )
                                        }
                                    },
                                    removableCatalogTitle = target.catalogTitle,
                                    onRemoveCatalogue = target.catalogId?.takeIf { it.isNotBlank() }?.let { cid ->
                                        {
                                            val animatedHandler = target.onRequestRemoveCatalogue
                                            activeSceneActionsTarget = null
                                            if (animatedHandler != null) {
                                                animatedHandler(cid)
                                            } else {
                                                viewModel.deleteManagedCatalogue(cid)
                                            }
                                            android.widget.Toast.makeText(
                                                context,
                                                target.catalogTitle?.takeIf { it.isNotBlank() }?.let {
                                                    "Removed \"$it\" catalogue"
                                                } ?: "Catalogue removed",
                                                android.widget.Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    onSaveLogoConfig = { updatedConfig ->
                                        val updatedMap = landscapeLogoState.configs.toMutableMap()
                                        val nextLogoOnLandscape = if (updatedConfig.enabled) {
                                            true
                                        } else {
                                            currentSettings.logoOnLandscape
                                        }
                                        val nextJavstashLogoOnLandscape = if (updatedConfig.enabled && target.logoStudioItem.isJavStash) {
                                            true
                                        } else {
                                            currentSettings.javstashLogoOnLandscape
                                        }
                                        if (updatedConfig.isDefaultFor(target.logoStudioItem.key)) {
                                            updatedMap.remove(target.logoStudioItem.key)
                                        } else if (!nextLogoOnLandscape && !updatedConfig.enabled && !updatedMap.containsKey(target.logoStudioItem.key)) {
                                            // Keep map untouched when global Logo on Landscape remains Off
                                        } else {
                                            updatedMap[target.logoStudioItem.key] = updatedConfig
                                        }
                                        viewModel.updateSettings(
                                            currentSettings.copy(
                                                logoOnLandscape = nextLogoOnLandscape,
                                                javstashLogoOnLandscape = nextJavstashLogoOnLandscape,
                                                studioLogoConfigsJson = com.example.data.local.entity.serializeStudioLogoConfigs(updatedMap)
                                            )
                                        )
                                        activeSceneActionsTarget = null
                                    },
                                    onConfirmBlockStudio = {
                                        viewModel.blockStudio(
                                            studioId = target.studioId,
                                            studioName = target.studioName
                                        )
                                        android.widget.Toast.makeText(
                                            context,
                                            "${target.studioName} blocked",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                        activeSceneActionsTarget = null
                                    },
                                    onDismiss = {
                                        viewModel.cancelDownloadPreparation()
                                        activeSceneActionsTarget = null
                                    }
                                )
                            }

                            activeStudioLogoSheetTarget?.let { targetStudio ->
                                val savedConfig = landscapeLogoState.configs[targetStudio.key]
                                    ?: com.example.data.local.entity.defaultStudioLogoConfigFor(targetStudio.key)
                                val effectiveInitialConfig = savedConfig.copy(
                                    enabled = landscapeLogoState.isEnabledForScene(targetStudio.isJavStash) && savedConfig.enabled
                                )
                                StudioLogoCustomizerBottomSheet(
                                    studioItem = targetStudio,
                                    initialConfig = effectiveInitialConfig,
                                    stashDbApiKey = if (targetStudio.isJavStash) {
                                        currentSettings.javstashApiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
                                    } else {
                                        currentSettings.stashDbApiKey
                                    },
                                    isBetaTest = com.example.ui.theme.LocalBetaTestPrivacy.current,
                                    onDismiss = { activeStudioLogoSheetTarget = null },
                                    onSave = { updatedConfig ->
                                        val updatedMap = landscapeLogoState.configs.toMutableMap()
                                        val nextLogoOnLandscape = if (updatedConfig.enabled) {
                                            true
                                        } else {
                                            currentSettings.logoOnLandscape
                                        }
                                        val nextJavstashLogoOnLandscape = if (updatedConfig.enabled && targetStudio.isJavStash) {
                                            true
                                        } else {
                                            currentSettings.javstashLogoOnLandscape
                                        }
                                        if (updatedConfig.isDefaultFor(targetStudio.key)) {
                                            updatedMap.remove(targetStudio.key)
                                        } else if (!nextLogoOnLandscape && !updatedConfig.enabled && !updatedMap.containsKey(targetStudio.key)) {
                                            // Keep map untouched when global Logo on Landscape remains Off
                                        } else {
                                            updatedMap[targetStudio.key] = updatedConfig
                                        }
                                        viewModel.updateSettings(
                                            currentSettings.copy(
                                                logoOnLandscape = nextLogoOnLandscape,
                                                javstashLogoOnLandscape = nextJavstashLogoOnLandscape,
                                                studioLogoConfigsJson = com.example.data.local.entity.serializeStudioLogoConfigs(updatedMap)
                                            )
                                        )
                                        activeStudioLogoSheetTarget = null
                                    }
                                )
                            }
                        }
                    }
                }
    }
    }
}

private enum class PrimaryLayerMotion {
    IDLE_VISIBLE,
    IDLE_HIDDEN,
    HOLD_MODAL_EXIT,
    HOLD_MODAL_ENTER,
    EXIT_PARALLAX_LEFT,
    EXIT_SLIDE_RIGHT,
    ENTER_PARALLAX_LEFT,
    ENTER_SLIDE_RIGHT
}

private enum class TabSlotRole {
    IDLE_ACTIVE,
    INCOMING,
    OUTGOING,
    WARMUP_PRIMING,
    HIDDEN
}

private fun primaryTabSpatialIndex(tab: ScreenState): Int = when (tab) {
    is ScreenState.Home -> 0
    is ScreenState.ActorStudio,
    is ScreenState.Actors,
    is ScreenState.Studios -> 1
    is ScreenState.Onlyhaven -> 2
    is ScreenState.Kanime -> 3
    is ScreenState.Settings -> 4
    else -> 0
}

@Composable
private fun PersistentFiveTabHost(
    viewModel: MainViewModel,
    activeTab: ScreenState,
    saveableStateHolder: androidx.compose.runtime.saveable.SaveableStateHolder,
    isForegroundTabLayer: Boolean,
    isLayerPlaced: Boolean,
    isMemoryConstrained: Boolean,
    isTabDrawPassActive: Boolean,
    onTabDrawPassComplete: () -> Unit,
    onTabTransitionRunningChange: (Boolean) -> Unit,
    backgroundColor: Color,
    modifier: Modifier = Modifier
) {
    var displayedTab by remember { mutableStateOf(activeTab) }
    var outgoingTab by remember { mutableStateOf<ScreenState?>(null) }
    var slideDirection by remember { mutableIntStateOf(1) }
    var tabTransitionToken by remember { mutableIntStateOf(0) }
    var tabAnimatedToken by remember { mutableIntStateOf(0) }
    val tabProgress = remember { Animatable(1f) }
    var wasForeground by remember { mutableStateOf(isForegroundTabLayer) }

    // Bounded LRU warm tab pool: keeps only the active tab + 1 most-recently-used tab composed
    // (or strictly 1 tab when memory-constrained / fullscreen video playing), saving 50-80MB RAM
    // while preserving scroll & UI state for all 5 tabs via SaveableStateHolder.
    val tabLruOrder = remember { androidx.compose.runtime.mutableStateListOf(0) }
    val activeSlotIndex = primaryTabSpatialIndex(displayedTab)
    val outgoingSlotIndex = outgoingTab?.let { primaryTabSpatialIndex(it) }

    LaunchedEffect(activeSlotIndex, isMemoryConstrained, outgoingSlotIndex) {
        tabLruOrder.remove(activeSlotIndex)
        tabLruOrder.add(0, activeSlotIndex)
        val maxWarmTabs = if (isMemoryConstrained) 1 else 2
        while (tabLruOrder.size > maxWarmTabs) {
            val candidate = tabLruOrder.last()
            if (candidate == activeSlotIndex || candidate == outgoingSlotIndex) break
            tabLruOrder.removeAt(tabLruOrder.lastIndex)
        }
    }

    // Complete startup draw pass right after Home settles 2 VSYNC frames without mounting
    // all 4 hidden tabs simultaneously on cold start.
    val latestOnTabDrawPassComplete by rememberUpdatedState(onTabDrawPassComplete)
    LaunchedEffect(isTabDrawPassActive) {
        if (!isTabDrawPassActive) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        latestOnTabDrawPassComplete()
    }

    LaunchedEffect(activeTab.canonicalKey, isForegroundTabLayer) {
        if (activeTab.canonicalKey != displayedTab.canonicalKey) {
            if (isForegroundTabLayer && wasForeground) {
                val fromIndex = primaryTabSpatialIndex(displayedTab)
                val toIndex = primaryTabSpatialIndex(activeTab)
                slideDirection = if (toIndex >= fromIndex) 1 else -1
                outgoingTab = displayedTab
                displayedTab = activeTab
                val nextToken = tabTransitionToken + 1
                tabTransitionToken = nextToken
                tabProgress.snapTo(0f)
                tabAnimatedToken = nextToken
                try {
                    tabProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = AppMotion.TabSlideDurationMs,
                            easing = LinearEasing
                        )
                    )
                } finally {
                    if (tabTransitionToken == nextToken) {
                        outgoingTab = null
                    }
                }
            } else {
                outgoingTab = null
                displayedTab = activeTab
                tabAnimatedToken = tabTransitionToken
            }
        } else if (!isForegroundTabLayer && outgoingTab != null) {
            outgoingTab = null
            tabAnimatedToken = tabTransitionToken
        }
        wasForeground = isForegroundTabLayer
    }

    val isCurrentlyTransitioning = outgoingTab != null
    SideEffect {
        onTabTransitionRunningChange(isCurrentlyTransitioning)
    }

    fun isSlotMounted(slotIndex: Int): Boolean {
        return slotIndex == activeSlotIndex ||
            slotIndex == outgoingSlotIndex ||
            (!isMemoryConstrained && slotIndex in tabLruOrder)
    }

    fun resolveRole(slotIndex: Int, matchesDisplayed: Boolean, matchesOutgoing: Boolean): TabSlotRole {
        if (!isLayerPlaced) return TabSlotRole.HIDDEN
        val isTransitioning = outgoingTab != null
        return when {
            !isTransitioning && matchesDisplayed -> TabSlotRole.IDLE_ACTIVE
            isTransitioning && matchesDisplayed -> TabSlotRole.INCOMING
            isTransitioning && matchesOutgoing -> TabSlotRole.OUTGOING
            else -> TabSlotRole.HIDDEN
        }
    }

    val readTabRawProgress: () -> Float = {
        if (outgoingTab == null) 1f
        else if (tabAnimatedToken != tabTransitionToken) 0f
        else tabProgress.value
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backgroundColor)
    ) {
        if (isSlotMounted(0)) {
            PersistentTabLayerSlot(
                role = resolveRole(
                    slotIndex = 0,
                    matchesDisplayed = displayedTab is ScreenState.Home,
                    matchesOutgoing = outgoingTab is ScreenState.Home
                ),
                slideDirection = slideDirection,
                readProgress = readTabRawProgress,
                backgroundColor = backgroundColor
            ) {
                CompositionLocalProvider(
                    com.example.ui.components.LocalIsScreenRouteActive provides
                        (isForegroundTabLayer && activeSlotIndex == 0)
                ) {
                    saveableStateHolder.SaveableStateProvider("primary_tab_0") {
                        HomeScreen(
                            viewModel = viewModel,
                            screen = ScreenState.Home
                        )
                    }
                }
            }
        }

        if (isSlotMounted(1)) {
            PersistentTabLayerSlot(
                role = resolveRole(
                    slotIndex = 1,
                    matchesDisplayed = displayedTab is ScreenState.ActorStudio ||
                        displayedTab is ScreenState.Actors ||
                        displayedTab is ScreenState.Studios,
                    matchesOutgoing = outgoingTab is ScreenState.ActorStudio ||
                        outgoingTab is ScreenState.Actors ||
                        outgoingTab is ScreenState.Studios
                ),
                slideDirection = slideDirection,
                readProgress = readTabRawProgress,
                backgroundColor = backgroundColor
            ) {
                CompositionLocalProvider(
                    com.example.ui.components.LocalIsScreenRouteActive provides
                        (isForegroundTabLayer && activeSlotIndex == 1)
                ) {
                    saveableStateHolder.SaveableStateProvider("primary_tab_1") {
                        ActorStudioScreen(
                            viewModel = viewModel
                        )
                    }
                }
            }
        }

        if (isSlotMounted(2)) {
            PersistentTabLayerSlot(
                role = resolveRole(
                    slotIndex = 2,
                    matchesDisplayed = displayedTab is ScreenState.Onlyhaven,
                    matchesOutgoing = outgoingTab is ScreenState.Onlyhaven
                ),
                slideDirection = slideDirection,
                readProgress = readTabRawProgress,
                backgroundColor = backgroundColor
            ) {
                CompositionLocalProvider(
                    com.example.ui.components.LocalIsScreenRouteActive provides
                        (isForegroundTabLayer && activeSlotIndex == 2)
                ) {
                    saveableStateHolder.SaveableStateProvider("primary_tab_2") {
                        OnlyhavenScreen(
                            viewModel = viewModel
                        )
                    }
                }
            }
        }

        if (isSlotMounted(3)) {
            PersistentTabLayerSlot(
                role = resolveRole(
                    slotIndex = 3,
                    matchesDisplayed = displayedTab is ScreenState.Kanime,
                    matchesOutgoing = outgoingTab is ScreenState.Kanime
                ),
                slideDirection = slideDirection,
                readProgress = readTabRawProgress,
                backgroundColor = backgroundColor
            ) {
                CompositionLocalProvider(
                    com.example.ui.components.LocalIsScreenRouteActive provides
                        (isForegroundTabLayer && activeSlotIndex == 3)
                ) {
                    saveableStateHolder.SaveableStateProvider("primary_tab_3") {
                        KanimeScreen(
                            viewModel = viewModel
                        )
                    }
                }
            }
        }

        if (isSlotMounted(4)) {
            PersistentTabLayerSlot(
                role = resolveRole(
                    slotIndex = 4,
                    matchesDisplayed = displayedTab is ScreenState.Settings,
                    matchesOutgoing = outgoingTab is ScreenState.Settings
                ),
                slideDirection = slideDirection,
                readProgress = readTabRawProgress,
                backgroundColor = backgroundColor
            ) {
                CompositionLocalProvider(
                    com.example.ui.components.LocalIsScreenRouteActive provides
                        (isForegroundTabLayer && activeSlotIndex == 4)
                ) {
                    saveableStateHolder.SaveableStateProvider("primary_tab_4") {
                        SettingsScreen(viewModel = viewModel)
                    }
                }
            }
        }
    }
}

@Composable
private fun PersistentTabLayerSlot(
    role: TabSlotRole,
    slideDirection: Int,
    readProgress: () -> Float,
    backgroundColor: Color,
    content: @Composable () -> Unit
) {
    val shouldPlace = role != TabSlotRole.HIDDEN
    val slotZIndex = when (role) {
        TabSlotRole.IDLE_ACTIVE -> 1f
        TabSlotRole.INCOMING -> 2f
        TabSlotRole.OUTGOING -> 0f
        TabSlotRole.WARMUP_PRIMING -> -1f
        TabSlotRole.HIDDEN -> 0f
    }

    // Measure and compose every primary tab at full size so LazyLists, Pagers & Coil caches
    // stay warm, while gliding directionally across the full viewport width on the GPU.
    Box(
        modifier = Modifier
            .zIndex(slotZIndex)
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) {
                    if (shouldPlace) {
                        placeable.placeRelative(0, 0)
                    }
                }
            }
            .fillMaxSize()
            .graphicsLayer {
                compositingStrategy = if (role == TabSlotRole.WARMUP_PRIMING) {
                    CompositingStrategy.Offscreen
                } else {
                    CompositingStrategy.Auto
                }
                when (role) {
                    TabSlotRole.IDLE_ACTIVE, TabSlotRole.HIDDEN -> {
                        translationX = 0f
                        scaleX = 1f
                        scaleY = 1f
                        alpha = 1f
                    }
                    TabSlotRole.WARMUP_PRIMING -> {
                        translationX = 0f
                        scaleX = 1f
                        scaleY = 1f
                        alpha = 0.005f
                    }
                    TabSlotRole.INCOMING -> {
                        val rawT = readProgress()
                        val eased = SmoothScreenTransitionEasing.transform(rawT)
                        translationX = slideDirection * size.width * (1f - eased)
                        scaleX = 1f
                        scaleY = 1f
                        val fadeInT = AppMotion.FadeInEasing.transform((rawT * 1.45f).coerceIn(0f, 1f))
                        alpha = AppMotion.TabIncomingAlphaStart + (1f - AppMotion.TabIncomingAlphaStart) * fadeInT
                    }
                    TabSlotRole.OUTGOING -> {
                        val rawT = readProgress()
                        val eased = SmoothScreenTransitionEasing.transform(rawT)
                        translationX = -slideDirection * (size.width * AppMotion.TabOutgoingParallaxRatio) * eased
                        val s = 1f - (1f - AppMotion.TabOutgoingScaleEnd) * eased
                        scaleX = s
                        scaleY = s
                        val fadeOutT = (rawT * AppMotion.TabSlideDurationMs / AppMotion.TabFadeOutDurationMs).coerceIn(0f, 1f)
                        alpha = 1f - AppMotion.FadeOutEasing.transform(fadeOutT)
                    }
                }
            }
            .background(backgroundColor)
    ) {
        content()
    }
}

