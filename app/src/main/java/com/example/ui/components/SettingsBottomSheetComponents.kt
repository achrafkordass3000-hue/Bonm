package com.example.ui.components

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.launch

/**
 * Provides the animated dismiss trigger for the currently open [UnifiedAnimatedBottomSheet].
 * Callers inside a sheet can invoke `LocalBottomSheetDismiss.current?.invoke()` to play the
 * unified [AppMotion.SmoothEaseOut] slide-down exit animation before unmounting.
 */
val LocalBottomSheetDismiss = compositionLocalOf<(() -> Unit)?> { null }

val LocalBottomSheetIsDismissing = compositionLocalOf { false }

@Stable
class BottomSheetEntryState(
    val id: Long,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    containerColor: Color,
    contentColor: Color,
    shape: Shape,
    scrimColor: Color,
    dragHandle: (@Composable () -> Unit)?,
    dismissEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    var onDismissRequest by mutableStateOf(onDismissRequest)
    var modifier by mutableStateOf(modifier)
    var containerColor by mutableStateOf(containerColor)
    var contentColor by mutableStateOf(contentColor)
    var shape by mutableStateOf(shape)
    var scrimColor by mutableStateOf(scrimColor)
    var dragHandle by mutableStateOf(dragHandle)
    var dismissEnabled by mutableStateOf(dismissEnabled)
    var content by mutableStateOf(content)
}

@Stable
class BottomSheetHostState {
    internal val entries = mutableStateListOf<BottomSheetEntryState>()
    private var nextId = 0L

    internal fun nextEntryId(): Long = ++nextId

    internal fun register(entry: BottomSheetEntryState) {
        if (entries.none { it.id == entry.id }) {
            entries.add(entry)
        }
    }

    internal fun unregister(id: Long) {
        entries.removeAll { it.id == id }
    }
}

val LocalBottomSheetHost = compositionLocalOf<BottomSheetHostState?> { null }

@Composable
fun rememberBottomSheetHostState(): BottomSheetHostState = remember { BottomSheetHostState() }

/**
 * Full-bleed edge-to-edge host mounted inside [com.example.MainActivity] so every bottom sheet
 * shares the exact Activity window behind status bar & navigation bar with zero status bar tint
 * seam and zero bottom gap.
 */
@Composable
fun UnifiedBottomSheetHost(
    hostState: BottomSheetHostState,
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.fillMaxSize()) {
        hostState.entries.forEach { entry ->
            key(entry.id) {
                UnifiedAnimatedBottomSheetOverlay(
                    onDismissRequest = entry.onDismissRequest,
                    modifier = entry.modifier,
                    containerColor = entry.containerColor,
                    contentColor = entry.contentColor,
                    shape = entry.shape,
                    scrimColor = entry.scrimColor,
                    dragHandle = entry.dragHandle,
                    dismissEnabled = entry.dismissEnabled,
                    useDialogWindow = false,
                    content = entry.content
                )
            }
        }
    }
}

/**
 * Custom edge-to-edge Bottom Sheet container replacing Material 3's internal fast sheet motion.
 *
 * Renders inside [UnifiedBottomSheetHost] when available (zero window seam under status bar or
 * navigation bar), and falls back to an edge-to-edge [Dialog] outside the main host.
 */
@Composable
fun UnifiedAnimatedBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = rememberSettingsColors().background,
    contentColor: Color = rememberSettingsColors().textPrimary,
    shape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    scrimColor: Color = Color.Black.copy(alpha = 0.65f),
    dragHandle: (@Composable () -> Unit)? = { SettingsBottomSheetDragHandle() },
    dismissEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val hostState = LocalBottomSheetHost.current
    if (hostState != null) {
        val entry = remember(hostState) {
            BottomSheetEntryState(
                id = hostState.nextEntryId(),
                onDismissRequest = onDismissRequest,
                modifier = modifier,
                containerColor = containerColor,
                contentColor = contentColor,
                shape = shape,
                scrimColor = scrimColor,
                dragHandle = dragHandle,
                dismissEnabled = dismissEnabled,
                content = content
            )
        }
        SideEffect {
            entry.onDismissRequest = onDismissRequest
            entry.modifier = modifier
            entry.containerColor = containerColor
            entry.contentColor = contentColor
            entry.shape = shape
            entry.scrimColor = scrimColor
            entry.dragHandle = dragHandle
            entry.dismissEnabled = dismissEnabled
            entry.content = content
        }
        DisposableEffect(hostState, entry) {
            hostState.register(entry)
            onDispose {
                hostState.unregister(entry.id)
            }
        }
    } else {
        UnifiedAnimatedBottomSheetOverlay(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            containerColor = containerColor,
            contentColor = contentColor,
            shape = shape,
            scrimColor = scrimColor,
            dragHandle = dragHandle,
            dismissEnabled = dismissEnabled,
            useDialogWindow = true,
            content = content
        )
    }
}

@Composable
private fun UnifiedAnimatedBottomSheetOverlay(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = rememberSettingsColors().background,
    contentColor: Color = rememberSettingsColors().textPrimary,
    shape: Shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    scrimColor: Color = Color.Black.copy(alpha = 0.65f),
    dragHandle: (@Composable () -> Unit)? = { SettingsBottomSheetDragHandle() },
    dismissEnabled: Boolean = true,
    useDialogWindow: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismissRequest)
    val latestDismissEnabled by rememberUpdatedState(dismissEnabled)
    val transitionProgress = remember { Animatable(0f) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }
    var isDismissing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        transitionProgress.animateTo(1f, animationSpec = AppMotion.DefaultFloatSpec)
    }

    fun currentEffectiveProgress(): Float {
        val h = sheetHeightPx.coerceAtLeast(1f)
        return (transitionProgress.value - (dragOffsetPx / h)).coerceIn(0f, 1f)
    }

    val animateDismiss: () -> Unit = remember {
        {
            if (!isDismissing && latestDismissEnabled) {
                isDismissing = true
                scope.launch {
                    try {
                        val startProgress = currentEffectiveProgress()
                        dragOffsetPx = 0f
                        transitionProgress.snapTo(startProgress)
                        transitionProgress.animateTo(0f, animationSpec = AppMotion.DefaultFloatSpec)
                    } finally {
                        latestOnDismiss()
                    }
                }
            }
        }
    }

    val settleAfterDrag: (Float) -> Unit = remember {
        { velocityY ->
            if (!isDismissing) {
                val h = sheetHeightPx.coerceAtLeast(1f)
                val shouldDismiss = latestDismissEnabled && (dragOffsetPx > h * 0.24f || velocityY > 950f)
                val startProgress = currentEffectiveProgress()
                dragOffsetPx = 0f
                if (shouldDismiss) {
                    isDismissing = true
                    scope.launch {
                        try {
                            transitionProgress.snapTo(startProgress)
                            transitionProgress.animateTo(0f, animationSpec = AppMotion.DefaultFloatSpec)
                        } finally {
                            latestOnDismiss()
                        }
                    }
                } else {
                    scope.launch {
                        transitionProgress.snapTo(startProgress)
                        transitionProgress.animateTo(1f, animationSpec = AppMotion.DefaultFloatSpec)
                    }
                }
            }
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (isDismissing || !latestDismissEnabled) return Offset.Zero
                val deltaY = available.y
                if (deltaY < 0f && dragOffsetPx > 0f) {
                    val newOffset = (dragOffsetPx + deltaY).coerceAtLeast(0f)
                    val consumed = newOffset - dragOffsetPx
                    dragOffsetPx = newOffset
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (isDismissing || !latestDismissEnabled) return Offset.Zero
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    dragOffsetPx = (dragOffsetPx + available.y).coerceAtLeast(0f)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dragOffsetPx > 0f) {
                    settleAfterDrag(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (dragOffsetPx > 0f) {
                    settleAfterDrag(available.y)
                }
                return Velocity.Zero
            }
        }
    }

    val draggableState = rememberDraggableState { delta ->
        if (!isDismissing && latestDismissEnabled) {
            dragOffsetPx = (dragOffsetPx + delta).coerceAtLeast(0f)
        }
    }

    val sheetBody: @Composable () -> Unit = {
        val effectiveProgress = currentEffectiveProgress()

        CompositionLocalProvider(
            LocalBottomSheetDismiss provides animateDismiss,
            LocalBottomSheetIsDismissing provides isDismissing
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter
            ) {
                // Full-screen synchronized scrim covering status bar + cutouts + nav bar seamlessly
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(scrimColor.copy(alpha = scrimColor.alpha * effectiveProgress))
                        .clickable(
                            enabled = latestDismissEnabled,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { animateDismiss() }
                        )
                )

                // Sheet surface flush to the bottom edge of the screen with SmoothEaseOut motion
                Surface(
                    color = containerColor,
                    contentColor = contentColor,
                    shape = shape,
                    modifier = modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .graphicsLayer {
                            val h = size.height.coerceAtLeast(1f)
                            sheetHeightPx = h
                            val p = (transitionProgress.value - (dragOffsetPx / h)).coerceIn(0f, 1f)
                            translationY = if (p >= 0.9995f) 0f else h * (1f - p)
                        }
                        .nestedScroll(nestedScrollConnection)
                        .draggable(
                            state = draggableState,
                            orientation = Orientation.Vertical,
                            enabled = !isDismissing && latestDismissEnabled,
                            onDragStopped = { velocity -> settleAfterDrag(velocity) }
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                ) {
                    BackHandler(enabled = true) {
                        if (!isDismissing && latestDismissEnabled) {
                            animateDismiss()
                        }
                    }
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (dragHandle != null) {
                            dragHandle()
                        }
                        content()
                    }
                }
            }
        }
    }

    if (useDialogWindow) {
        Dialog(
            onDismissRequest = { if (latestDismissEnabled) animateDismiss() },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = latestDismissEnabled,
                dismissOnClickOutside = false
            )
        ) {
            val view = LocalView.current
            val isLightTheme = rememberSettingsColors().isLight
            SideEffect {
                (view.parent as? DialogWindowProvider)?.window?.let { window ->
                    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
                    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                    window.decorView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    window.decorView.setPadding(0, 0, 0, 0)
                    window.decorView.findViewById<android.view.View>(android.R.id.content)?.setPadding(0, 0, 0, 0)
                    window.setLayout(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT
                    )
                    window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    @Suppress("DEPRECATION")
                    window.clearFlags(
                        WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or
                            WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
                    )
                    @Suppress("DEPRECATION")
                    window.addFlags(
                        WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS or
                            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                            WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR
                    )
                    window.setDimAmount(0f)
                    window.setWindowAnimations(0)
                    @Suppress("DEPRECATION")
                    window.statusBarColor = android.graphics.Color.TRANSPARENT
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                    window.attributes = window.attributes.apply {
                        width = WindowManager.LayoutParams.MATCH_PARENT
                        height = WindowManager.LayoutParams.MATCH_PARENT
                        gravity = android.view.Gravity.FILL
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                            layoutInDisplayCutoutMode =
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                                } else {
                                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                                }
                        }
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                            fitInsetsTypes = 0
                            fitInsetsSides = 0
                            isFitInsetsIgnoringVisibility = true
                        }
                    }
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        window.isStatusBarContrastEnforced = false
                        window.isNavigationBarContrastEnforced = false
                    }
                    val insetsController = androidx.core.view.WindowCompat.getInsetsController(window, view)
                    insetsController.isAppearanceLightStatusBars = false
                    insetsController.isAppearanceLightNavigationBars = isLightTheme
                    window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
                }
            }
            sheetBody()
        }
    } else {
        sheetBody()
    }
}

/**
 * Unified flat-matte ModalBottomSheet styled in the Settings design language:
 * - Consistent unified theme background (Dark / AMOLED / Light) via [SettingsColors]
 * - 28dp rounded top corners + minimalist drag handle
 * - Mandatory title header (with optional subtitle, leading badge, and trailing close/back action)
 * - Unified symmetric [AppMotion.SmoothEaseOut] sheet presentation, dismiss, and content expansion
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsModalBottomSheet(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @Suppress("UNUSED_PARAMETER")
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    colors: SettingsColors = rememberSettingsColors(),
    leadingAction: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    showCloseButton: Boolean = true,
    showHeader: Boolean = true,
    dismissEnabled: Boolean = true,
    contentPaddingHorizontal: Dp = SettingsTokens.PageGutter,
    content: @Composable ColumnScope.() -> Unit
) {
    UnifiedAnimatedBottomSheet(
        onDismissRequest = onDismissRequest,
        containerColor = colors.background,
        contentColor = colors.textPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        scrimColor = Color.Black.copy(alpha = if (colors.isLight) 0.40f else 0.65f),
        dragHandle = { SettingsBottomSheetDragHandle(colors = colors) },
        dismissEnabled = dismissEnabled,
        modifier = modifier
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismissRequest
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = AppMotion.DefaultIntSizeSpec)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = contentPaddingHorizontal)
                .padding(bottom = 16.dp)
        ) {
            if (showHeader) {
                SettingsBottomSheetHeader(
                    title = title,
                    subtitle = subtitle,
                    leadingAction = leadingAction,
                    trailingAction = trailingAction,
                    showCloseButton = showCloseButton && dismissEnabled,
                    onClose = animatedDismiss,
                    colors = colors
                )
                Spacer(modifier = Modifier.height(14.dp))
            }
            content()
        }
    }
}

/**
 * Standardized side-by-side rounded pill action buttons for Settings-styled bottom sheets.
 */
@Composable
fun SettingsBottomSheetActionRow(
    secondaryLabel: String,
    onSecondaryClick: () -> Unit,
    primaryLabel: String,
    onPrimaryClick: () -> Unit,
    modifier: Modifier = Modifier,
    primaryEnabled: Boolean = true,
    secondaryEnabled: Boolean = true,
    isPrimaryDanger: Boolean = false,
    useAccentPrimary: Boolean = false,
    isPrimaryLoading: Boolean = false,
    secondaryTestTag: String? = null,
    primaryTestTag: String? = null,
    colors: SettingsColors = rememberSettingsColors()
) {
    val accent = LocalAccentColor.current
    val primaryBg = when {
        isPrimaryDanger -> colors.danger
        useAccentPrimary -> accent
        else -> colors.primaryButtonBg
    }
    val primaryContent = when {
        isPrimaryDanger -> Color.White
        useAccentPrimary -> Color.White
        else -> colors.primaryButtonText
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = onSecondaryClick,
            enabled = secondaryEnabled,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.buttonContainer,
                contentColor = colors.textPrimary,
                disabledContainerColor = colors.buttonContainer.copy(alpha = 0.5f),
                disabledContentColor = colors.textSecondary.copy(alpha = 0.6f)
            ),
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .then(if (secondaryTestTag != null) Modifier.testTag(secondaryTestTag) else Modifier)
        ) {
            Text(
                text = secondaryLabel,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Button(
            onClick = onPrimaryClick,
            enabled = primaryEnabled,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = primaryBg,
                contentColor = primaryContent,
                disabledContainerColor = colors.buttonContainer.copy(alpha = 0.6f),
                disabledContentColor = colors.textSecondary.copy(alpha = 0.6f)
            ),
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .then(if (primaryTestTag != null) Modifier.testTag(primaryTestTag) else Modifier)
        ) {
            if (isPrimaryLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = primaryContent
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            Text(
                text = primaryLabel,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Reusable Settings-styled confirmation ModalBottomSheet replacing legacy AlertDialogs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsConfirmBottomSheet(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    cancelLabel: String = "Cancel",
    isDanger: Boolean = false,
    useAccentConfirm: Boolean = false,
    confirmEnabled: Boolean = true,
    dismissOnConfirm: Boolean = false,
    iconRole: AppIconRole? = null,
    cancelTestTag: String? = null,
    confirmTestTag: String? = null,
    colors: SettingsColors = rememberSettingsColors(),
    extraContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    SettingsModalBottomSheet(
        title = title,
        subtitle = subtitle,
        onDismissRequest = onDismissRequest,
        colors = colors,
        leadingAction = if (iconRole != null) {
            {
                Box(
                    modifier = Modifier
                        .size(SettingsTokens.TopBarButtonSize)
                        .clip(CircleShape)
                        .background(
                            if (isDanger) colors.danger.copy(alpha = 0.14f) else colors.buttonContainer
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIcon(iconRole),
                        contentDescription = null,
                        tint = if (isDanger) colors.danger else colors.textPrimary,
                        modifier = Modifier.size(SettingsTokens.TopBarButtonIconSize)
                    )
                }
            }
        } else null,
        modifier = modifier
    ) {
        val animatedDismiss = LocalBottomSheetDismiss.current ?: onDismissRequest
        if (message.isNotBlank()) {
            GroupedCard(
                colors = colors,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 18.dp,
                    vertical = 16.dp
                )
            ) {
                Text(
                    text = message,
                    color = colors.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Normal
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        if (extraContent != null) {
            extraContent()
            Spacer(modifier = Modifier.height(14.dp))
        }

        SettingsBottomSheetActionRow(
            secondaryLabel = cancelLabel,
            onSecondaryClick = animatedDismiss,
            primaryLabel = confirmLabel,
            onPrimaryClick = if (dismissOnConfirm) {
                {
                    onConfirm()
                    animatedDismiss()
                }
            } else {
                onConfirm
            },
            primaryEnabled = confirmEnabled,
            isPrimaryDanger = isDanger,
            useAccentPrimary = useAccentConfirm,
            secondaryTestTag = cancelTestTag,
            primaryTestTag = confirmTestTag,
            colors = colors
        )
    }
}

@Composable
fun SettingsBottomSheetDragHandle(
    colors: SettingsColors = rememberSettingsColors()
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.textSecondary.copy(alpha = 0.28f))
        )
    }
}

@Composable
fun SettingsBottomSheetHeader(
    title: String,
    subtitle: String? = null,
    leadingAction: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    showCloseButton: Boolean = true,
    onClose: (() -> Unit)? = null,
    colors: SettingsColors = rememberSettingsColors(),
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (leadingAction != null) {
            leadingAction()
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 19.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (trailingAction != null) {
            trailingAction()
        } else if (showCloseButton && onClose != null) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.buttonContainer)
                    .clickable(role = Role.Button, onClick = onClose),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                    contentDescription = "Close",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/**
 * Clean flat-matte option row inside a [GroupedCard] within any Settings-styled BottomSheet.
 * Uses a bare [AppIconRole.CHECK] glyph (no backing circle) for selected states.
 */
@Composable
fun SettingsBottomSheetOptionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    iconRole: AppIconRole? = null,
    iconVector: ImageVector? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    selected: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    showChevron: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    colors: SettingsColors = rememberSettingsColors()
) {
    val accent = LocalAccentColor.current
    val resolvedIcon = iconVector ?: iconRole?.let { appIcon(it, isActive = selected) }
    val primaryColor = when {
        !enabled -> colors.textSecondary.copy(alpha = 0.5f)
        danger -> colors.danger
        selected -> accent
        else -> colors.textPrimary
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = SettingsTokens.RowHorizontalPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (leadingContent != null) {
            leadingContent()
        } else if (resolvedIcon != null) {
            Box(
                modifier = Modifier.size(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = resolvedIcon,
                    contentDescription = null,
                    tint = primaryColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                color = primaryColor,
                fontSize = 15.5.sp,
                lineHeight = 20.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = colors.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        when {
            trailing != null -> trailing()
            selected -> {
                Icon(
                    imageVector = appIcon(AppIconRole.CHECK),
                    contentDescription = "Selected",
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            showChevron -> SettingsNavigationChevron()
        }
    }
}

/**
 * Circular studio PNG logo container for BottomSheets (replaces rectangular studio logo cards).
 * Uses a clean neutral circular badge so transparent light/dark studio PNGs stay crisp and centered.
 */
@Composable
fun SettingsStudioCircleLogo(
    logoUrl: String?,
    studioName: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    innerPadding: Dp = 8.dp,
    isCircularPhoto: Boolean = false,
    colors: SettingsColors = rememberSettingsColors()
) {
    val context = LocalContext.current
    val cleanUrl = logoUrl?.trim().orEmpty()
    val circleBg = if (colors.isLight) Color(0xFF1F222A) else Color(0xFF1A1C22)

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(circleBg)
            .border(1.dp, colors.divider, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (cleanUrl.isNotEmpty()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(cleanUrl)
                    .crossfade(true)
                    .build(),
                contentDescription = studioName,
                contentScale = if (isCircularPhoto) ContentScale.Crop else ContentScale.Fit,
                modifier = if (isCircularPhoto) {
                    Modifier.fillMaxSize()
                } else {
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                }
            )
        } else {
            Text(
                text = studioName.trim().take(2).uppercase().ifBlank { "ST" },
                color = Color.White,
                fontSize = (size.value * 0.30f).coerceIn(11f, 18f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}
