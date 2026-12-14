package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.delay

/**
 * Copies a non-blank actor or studio display name to the system clipboard with haptic and Toast feedback.
 */
internal fun copyProfileNameToClipboard(
    context: Context,
    haptic: HapticFeedback,
    label: String,
    rawName: String
): Boolean {
    val cleanName = rawName.trim()
    if (cleanName.isEmpty()) return false
    val copied = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText(label, cleanName))
        true
    }.getOrDefault(false)
    if (copied) {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        Toast.makeText(context, "Copied \"$cleanName\"", Toast.LENGTH_SHORT).show()
    }
    return copied
}

/**
 * Exact horizontal fade-slide transition spec used by Home's [AppTophead] inline search mode.
 */
internal fun topheadInlineSearchTransitionSpec():
    AnimatedContentTransitionScope<Boolean>.() -> ContentTransform = {
    if (targetState) {
        (fadeIn(
            animationSpec = tween(
                durationMillis = AppMotion.HeaderSearchFadeInMs,
                easing = AppMotion.SmoothEaseOut
            )
        ) + slideInHorizontally(
            animationSpec = tween(
                durationMillis = AppMotion.HeaderSearchEnterMs,
                easing = AppMotion.SmoothEaseOut
            ),
            initialOffsetX = { fullWidth ->
                (fullWidth * AppMotion.HeaderSearchSlideOffsetFraction).toInt()
            }
        )) togetherWith (fadeOut(
            animationSpec = tween(
                durationMillis = AppMotion.HeaderSearchFadeOutMs,
                easing = AppMotion.FadeOutEasing
            )
        ) + slideOutHorizontally(
            animationSpec = tween(
                durationMillis = AppMotion.HeaderSearchExitMs,
                easing = AppMotion.FadeOutEasing
            ),
            targetOffsetX = { fullWidth ->
                -(fullWidth * AppMotion.HeaderSearchCounterSlideFraction).toInt()
            }
        ))
    } else {
        (fadeIn(
            animationSpec = tween(
                durationMillis = AppMotion.HeaderSearchFadeInMs,
                easing = AppMotion.SmoothEaseOut
            )
        ) + slideInHorizontally(
            animationSpec = tween(
                durationMillis = AppMotion.HeaderSearchEnterMs,
                easing = AppMotion.SmoothEaseOut
            ),
            initialOffsetX = { fullWidth ->
                -(fullWidth * AppMotion.HeaderSearchCounterSlideFraction).toInt()
            }
        )) togetherWith (fadeOut(
            animationSpec = tween(
                durationMillis = AppMotion.HeaderSearchFadeOutMs,
                easing = AppMotion.FadeOutEasing
            )
        ) + slideOutHorizontally(
            animationSpec = tween(
                durationMillis = AppMotion.HeaderSearchExitMs,
                easing = AppMotion.FadeOutEasing
            ),
            targetOffsetX = { fullWidth ->
                (fullWidth * AppMotion.HeaderSearchSlideOffsetFraction).toInt()
            }
        ))
    } using SizeTransform(clip = true)
}

/**
 * Shared focus & IME keyboard controller effect matching Home's [AppTophead] search bar.
 */
@Composable
internal fun TopheadInlineSearchFocusEffect(
    isSearchActive: Boolean,
    focusRequester: FocusRequester
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(isSearchActive) {
        if (isSearchActive) {
            delay(AppMotion.HeaderSearchFocusDelayMs)
            runCatching {
                focusRequester.requestFocus()
                keyboardController?.show()
            }
        } else {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }
}

/**
 * Shared single-row borderless inline header search input matching Home's [AppTophead]:
 * Back button on the left to close search, borderless [BasicTextField] (17.sp), and
 * animated Clear button on the right when non-empty.
 */
@Composable
internal fun TopheadInlineSearchRow(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    placeholder: String,
    focusRequester: FocusRequester,
    searchInputTestTag: String,
    closeSearchTestTag: String = "close_search_button",
    clearSearchTestTag: String = "clear_search_button",
    onSearchSubmit: (() -> Unit)? = null,
    colors: SettingsColors = rememberSettingsColors(),
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        HeaderActionIconButton(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                onCloseSearch()
            },
            colors = colors,
            modifier = Modifier.testTag(closeSearchTestTag)
        ) { resolvedIconSize, _ ->
            Icon(
                imageVector = appIcon(AppIconRole.BACK),
                contentDescription = "Close Search",
                tint = palette.textPrimary,
                modifier = Modifier.size(resolvedIconSize)
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        BasicTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = palette.textPrimary,
                fontSize = 17.sp
            ),
            cursorBrush = SolidColor(accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                focusManager.clearFocus()
                keyboardController?.hide()
                onSearchSubmit?.invoke()
            }),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focusRequester)
                .testTag(searchInputTestTag),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 17.sp,
                                color = palette.textSecondary
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    innerTextField()
                }
            }
        )

        AnimatedVisibility(
            visible = searchQuery.isNotEmpty(),
            enter = AppMotion.defaultScaleFadeIn(0.82f),
            exit = AppMotion.defaultScaleFadeOut(0.82f),
            label = "tophead_inline_clear_btn_anim"
        ) {
            HeaderActionIconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSearchQueryChange("")
                },
                colors = colors,
                modifier = Modifier.testTag(clearSearchTestTag)
            ) { resolvedIconSize, _ ->
                Icon(
                    imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                    contentDescription = "Clear Search",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(resolvedIconSize)
                )
            }
        }
    }
}

/**
 * Modifier extension to apply solid surface and optional bottom border to screen headers.
 */
@Composable
fun Modifier.topheadBackground(
    showBorder: Boolean = false
): Modifier {
    val palette = LocalVaultPalette.current
    val borderMod = if (showBorder) {
        Modifier.drawBehind {
            drawLine(
                color = palette.border,
                start = Offset(0f, size.height),
                end = Offset(size.width, size.height),
                strokeWidth = 1.dp.toPx()
            )
        }
    } else Modifier
    return this
        .background(palette.surface)
        .then(borderMod)
}

/**
 * Types of standard navigation icons supported by AppTophead.
 */
enum class NavIconType {
    NONE,
    BACK,
    CLOSE
}

/**
 * Unified Search Toggle Action Button for all screen headers using [AppTophead] / [SearchableTophead].
 * Highlights smoothly when the slide-down search tray is expanded and toggles it open/closed cleanly.
 */
@Composable
fun TopheadSearchActionButton(
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Search",
    iconSize: Dp = SettingsTokens.TopBarOpenIconSize,
    testTag: String = "search_action_button"
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val settingsColors = rememberSettingsColors()
    val haptic = LocalHapticFeedback.current

    val iconTint by animateColorAsState(
        targetValue = if (isExpanded) accent else palette.textPrimary,
        animationSpec = AppMotion.DefaultColorSpec,
        label = "tophead_search_btn_tint"
    )
    val pillBg by animateColorAsState(
        targetValue = if (isExpanded) accent.copy(alpha = 0.16f) else settingsColors.buttonContainer,
        animationSpec = AppMotion.DefaultColorSpec,
        label = "tophead_search_btn_bg"
    )

    HeaderActionIconButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onToggle()
        },
        containerColor = pillBg,
        openIconSize = iconSize,
        colors = settingsColors,
        modifier = modifier.testTag(testTag)
    ) { resolvedIconSize, _ ->
        Icon(
            imageVector = appIcon(AppIconRole.SEARCH, isActive = isExpanded),
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(resolvedIconSize)
        )
    }
}

/**
 * AppTophead - Unified Master Top Bar Component for all screens.
 *
 * Unifies header behavior across the entire app:
 * - Standard, Drawer, Close, or Custom navigation icons with haptic feedback.
 * - Single-row in-place inline search mode directly inside the TopAppBar (zero vertical content shift)
 *   with leading Back button to close, expanded search field, conditional Clear button, and smooth
 *   horizontal fade-slide transition.
 * - Center-aligned mode (e.g. for Settings).
 * - Palette-aware flat matte container, content, and optional bottom divider line.
 * - Flexible trailing action buttons slot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTophead(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    centerTitle: Boolean = false,
    navIconType: NavIconType = NavIconType.BACK,
    onNavClick: (() -> Unit)? = null,
    navContentDescription: String? = null,
    navTestTag: String = "back_button",
    navIconSize: Dp = SettingsTokens.TopBarButtonIconSize,
    customNavigationIcon: (@Composable () -> Unit)? = null,
    // Search capability (unified slide-down tray beneath TopAppBar)
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    isSearchExpanded: Boolean = false,
    onSearchExpandedChange: ((Boolean) -> Unit)? = null,
    searchPlaceholder: String = "Search...",
    searchTestTag: String = "search_input",
    onSearchSubmit: (() -> Unit)? = null,
    enableBackHandler: Boolean = false,
    // Title styling & custom slots
    titleColor: Color? = null,
    customTitleContent: (@Composable () -> Unit)? = null,
    showBorder: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val palette = LocalVaultPalette.current
    val accent = LocalAccentColor.current
    val haptic = LocalHapticFeedback.current
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val primaryColor = titleColor ?: palette.textPrimary

    val isSearchActive = isSearchExpanded && searchQuery != null && onSearchQueryChange != null

    // Open keyboard & request focus after the horizontal cross-slide finishes; dismiss immediately on collapse.
    TopheadInlineSearchFocusEffect(
        isSearchActive = isSearchActive,
        focusRequester = focusRequester
    )

    val isRouteActive = LocalIsScreenRouteActive.current
    BackHandler(enabled = isRouteActive && enableBackHandler && isSearchExpanded && onSearchExpandedChange != null) {
        if (!searchQuery.isNullOrEmpty() && onSearchQueryChange != null) {
            onSearchQueryChange("")
        } else {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            onSearchExpandedChange?.invoke(false)
        }
    }

    val titleContentComposable: @Composable () -> Unit = {
        when {
            customTitleContent != null -> customTitleContent()
            subtitle.isNullOrBlank() -> {
                Text(
                    text = title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp
                    ),
                    color = primaryColor
                )
            }
            else -> {
                Column {
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = primaryColor
                    )
                    Text(
                        text = subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }
        }
    }

    val settingsColors = rememberSettingsColors()
    val navIconComposable: @Composable () -> Unit = {
        CompositionLocalProvider(LocalContentColor provides primaryColor) {
            when {
                customNavigationIcon != null -> customNavigationIcon()
                navIconType == NavIconType.NONE || onNavClick == null -> Unit
                navIconType == NavIconType.BACK -> {
                    HeaderActionIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onNavClick.invoke()
                        },
                        circleIconSize = navIconSize,
                        openIconSize = SettingsTokens.TopBarOpenIconSize,
                        colors = settingsColors,
                        modifier = Modifier.testTag(navTestTag)
                    ) { resolvedIconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.BACK),
                            contentDescription = navContentDescription ?: "Back",
                            tint = primaryColor,
                            modifier = Modifier.size(resolvedIconSize)
                        )
                    }
                }
                navIconType == NavIconType.CLOSE -> {
                    HeaderActionIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onNavClick.invoke()
                        },
                        circleIconSize = navIconSize,
                        openIconSize = SettingsTokens.TopBarOpenIconSize,
                        colors = settingsColors,
                        modifier = Modifier.testTag(navTestTag.ifEmpty { "close_button" })
                    ) { resolvedIconSize, _ ->
                        Icon(
                            imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                            contentDescription = navContentDescription ?: "Close",
                            tint = primaryColor,
                            modifier = Modifier.size(resolvedIconSize)
                        )
                    }
                }
            }
        }
    }

    val actionsComposable: @Composable RowScope.() -> Unit = {
        CompositionLocalProvider(LocalContentColor provides palette.textPrimary) {
            actions()
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .topheadBackground(showBorder)
            .clipToBounds()
    ) {
        AnimatedContent(
            targetState = isSearchActive,
            transitionSpec = topheadInlineSearchTransitionSpec(),
            label = "tophead_inline_search_transition"
        ) { searching ->
            if (searching && searchQuery != null && onSearchQueryChange != null) {
                TopAppBar(
                    navigationIcon = {
                        HeaderActionIconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                                onSearchQueryChange("")
                                onSearchExpandedChange?.invoke(false)
                            },
                            circleIconSize = navIconSize,
                            openIconSize = SettingsTokens.TopBarOpenIconSize,
                            colors = settingsColors,
                            modifier = Modifier.testTag("close_search_button")
                        ) { resolvedIconSize, _ ->
                            Icon(
                                imageVector = appIcon(AppIconRole.BACK),
                                contentDescription = "Close Search",
                                tint = primaryColor,
                                modifier = Modifier.size(resolvedIconSize)
                            )
                        }
                    },
                    title = {
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(
                                color = palette.textPrimary,
                                fontSize = 17.sp
                            ),
                            cursorBrush = SolidColor(accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onSearchSubmit?.invoke()
                            }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .testTag(searchTestTag),
                            decorationBox = { innerTextField ->
                                Box(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (searchQuery.isEmpty()) {
                                        Text(
                                            text = searchPlaceholder,
                                            style = MaterialTheme.typography.bodyLarge.copy(
                                                fontSize = 17.sp,
                                                color = palette.textSecondary
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    innerTextField()
                                }
                            }
                        )
                    },
                    actions = {
                        AnimatedVisibility(
                            visible = searchQuery.isNotEmpty(),
                            enter = AppMotion.defaultScaleFadeIn(0.82f),
                            exit = AppMotion.defaultScaleFadeOut(0.82f),
                            label = "tophead_inline_clear_btn_anim"
                        ) {
                            HeaderActionIconButton(
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSearchQueryChange("")
                                },
                                colors = settingsColors,
                                modifier = Modifier.testTag("clear_search_button")
                            ) { resolvedIconSize, _ ->
                                Icon(
                                    imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                                    contentDescription = "Clear Search",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(resolvedIconSize)
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = palette.textPrimary,
                        navigationIconContentColor = palette.textPrimary,
                        actionIconContentColor = palette.textPrimary
                    )
                )
            } else if (centerTitle) {
                CenterAlignedTopAppBar(
                    title = titleContentComposable,
                    navigationIcon = navIconComposable,
                    actions = actionsComposable,
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = palette.textPrimary,
                        navigationIconContentColor = palette.textPrimary,
                        actionIconContentColor = palette.textPrimary
                    )
                )
            } else {
                TopAppBar(
                    title = titleContentComposable,
                    navigationIcon = navIconComposable,
                    actions = actionsComposable,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = palette.textPrimary,
                        navigationIconContentColor = palette.textPrimary,
                        actionIconContentColor = palette.textPrimary
                    )
                )
            }
        }
    }
}

/**
 * Tophead - Convenience helper for standard screens (Add/Edit Scene, Details, etc.)
 */
@Composable
fun Tophead(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backContentDescription: String = "Back",
    showBorder: Boolean = false,
    titleColor: Color? = null,
    actions: @Composable (RowScope.() -> Unit) = {}
) {
    AppTophead(
        title = title,
        modifier = modifier,
        subtitle = subtitle,
        navIconType = if (onBack != null) NavIconType.BACK else NavIconType.NONE,
        onNavClick = onBack,
        navContentDescription = backContentDescription,
        showBorder = showBorder,
        titleColor = titleColor,
        actions = actions
    )
}

/**
 * SearchableTophead - Convenience helper for searchable management screens (Actors, Studios, Bookmarks)
 */
@Composable
fun SearchableTophead(
    title: String,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    isSearchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search...",
    testTag: String = "search_input",
    onBack: (() -> Unit)? = null,
    showBorder: Boolean = false,
    customTitleContent: (@Composable () -> Unit)? = null,
    actions: @Composable (RowScope.() -> Unit) = {}
) {
    AppTophead(
        title = title,
        modifier = modifier,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        isSearchExpanded = isSearchExpanded,
        onSearchExpandedChange = onSearchExpandedChange,
        searchPlaceholder = placeholder,
        searchTestTag = testTag,
        navIconType = if (onBack != null) NavIconType.BACK else NavIconType.NONE,
        onNavClick = onBack,
        showBorder = showBorder,
        customTitleContent = customTitleContent,
        actions = actions
    )
}
