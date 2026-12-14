package com.example.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import coil.size.Precision
import com.example.network.SupabaseSyncService
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import com.example.util.ProfileImageOptimizer
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private val ACCOUNT_BANNER_HEIGHT = 164.dp
private val ACCOUNT_AVATAR_SIZE = 72.dp
private val BANNER_SCRIM_BASE = Color(0xFF0E1014)

private enum class ProfileEditorFlow {
    INITIAL_SETUP,
    EDIT_PROFILE_ONLY,
    EDIT_BACKGROUND_ONLY
}

private enum class ProfileSheetStep {
    EDIT_PICKER,
    URL_INPUT,
    ADJUST_PROFILE,
    ADJUST_BACKGROUND
}

/**
 * Shared WYSIWYG Account Profile Banner Card used both in the Account screen
 * and inside the Adjust Background step of the BottomSheet so framing dimensions match 1:1.
 *
 * Layout:
 * - Full-bleed background image (when set) with a soft, stable multi-stop Gradient Mask
 * - Circular Profile Avatar on the LEFT
 * - Username to the RIGHT of the avatar
 * - Optional top-right circular Edit Pencil button
 */
@Composable
fun AccountProfileBannerCard(
    username: String,
    avatarUrl: String,
    avatarPosX: Float,
    avatarPosY: Float,
    avatarZoom: Float,
    backgroundUrl: String,
    backgroundPosX: Float,
    backgroundPosY: Float,
    backgroundZoom: Float,
    modifier: Modifier = Modifier,
    showEditButton: Boolean = true,
    isUpdating: Boolean = false,
    enabled: Boolean = true,
    onEditClick: (() -> Unit)? = null,
    colors: SettingsColors = rememberSettingsColors()
) {
    val context = LocalContext.current
    val cleanUsername = username.trim().ifBlank { "Account" }
    val avatarInitial = cleanUsername.take(1).uppercase().ifBlank { "?" }
    val cleanAvatarUrl = avatarUrl.trim()
    val cleanBackgroundUrl = backgroundUrl.trim()

    // Silently cache remote synced images locally so subsequent renders are instant & low-RAM
    var bgCacheTick by remember(cleanBackgroundUrl) { mutableIntStateOf(0) }
    var avatarCacheTick by remember(cleanAvatarUrl) { mutableIntStateOf(0) }

    LaunchedEffect(cleanBackgroundUrl) {
        if (cleanBackgroundUrl.isNotEmpty() &&
            ProfileImageOptimizer.getCachedFile(context, cleanBackgroundUrl, isBackground = true) == null
        ) {
            if (ProfileImageOptimizer.ensureCachedInBackground(context, cleanBackgroundUrl, isBackground = true) != null) {
                bgCacheTick++
            }
        }
    }

    LaunchedEffect(cleanAvatarUrl) {
        if (cleanAvatarUrl.isNotEmpty() &&
            ProfileImageOptimizer.getCachedFile(context, cleanAvatarUrl, isBackground = false) == null
        ) {
            if (ProfileImageOptimizer.ensureCachedInBackground(context, cleanAvatarUrl, isBackground = false) != null) {
                avatarCacheTick++
            }
        }
    }

    val bgModel = remember(cleanBackgroundUrl, bgCacheTick, context) {
        ProfileImageOptimizer.resolveModel(context, cleanBackgroundUrl, isBackground = true)
    }
    val bgRequest = remember(bgModel, context) {
        if (cleanBackgroundUrl.isEmpty()) null else {
            ImageRequest.Builder(context)
                .data(bgModel)
                .size(1080, 540)
                .precision(Precision.INEXACT)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .crossfade(220)
                .build()
        }
    }
    val bgPainter = if (bgRequest != null) rememberAsyncImagePainter(model = bgRequest) else null
    val hasActiveBackground = cleanBackgroundUrl.isNotEmpty() &&
        bgPainter != null &&
        bgPainter.state !is AsyncImagePainter.State.Error

    val avatarModel = remember(cleanAvatarUrl, avatarCacheTick, context) {
        ProfileImageOptimizer.resolveModel(context, cleanAvatarUrl, isBackground = false)
    }
    val avatarRequest = remember(avatarModel, context) {
        if (cleanAvatarUrl.isEmpty()) null else {
            ImageRequest.Builder(context)
                .data(avatarModel)
                .size(384, 384)
                .precision(Precision.INEXACT)
                .crossfade(180)
                .build()
        }
    }
    val avatarPainter = if (avatarRequest != null) rememberAsyncImagePainter(model = avatarRequest) else null

    val cardShape = RoundedCornerShape(SettingsTokens.CardRadius)
    val foregroundPrimary = if (hasActiveBackground) Color.White else colors.textPrimary
    val avatarRingColor = if (hasActiveBackground) Color.White.copy(alpha = 0.28f) else colors.divider

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(ACCOUNT_BANNER_HEIGHT)
            .clip(cardShape)
            .background(colors.cardContainer)
    ) {
        // 1. Background artwork layer + Soft stable Gradient Mask
        if (hasActiveBackground && bgPainter != null) {
            val bgZ = backgroundZoom.coerceIn(1f, 3f)
            val bgBx = (backgroundPosX.coerceIn(0f, 100f) - 50f) / 50f
            val bgBy = (backgroundPosY.coerceIn(0f, 100f) - 50f) / 50f
            Image(
                painter = bgPainter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = BiasAlignment(bgBx, bgBy),
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (bgZ > 1.02f) {
                            Modifier.graphicsLayer {
                                val maxX = size.width * (bgZ - 1f) / 2f
                                val maxY = size.height * (bgZ - 1f) / 2f
                                scaleX = bgZ
                                scaleY = bgZ
                                translationX = -bgBx * maxX
                                translationY = -bgBy * maxY
                            }
                        } else Modifier
                    )
            )

            // Soft left-weighted matte charcoal gradient mask for clean legibility without harsh banding
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            0.0f to BANNER_SCRIM_BASE.copy(alpha = 0.84f),
                            0.42f to BANNER_SCRIM_BASE.copy(alpha = 0.62f),
                            0.76f to BANNER_SCRIM_BASE.copy(alpha = 0.28f),
                            1.0f to BANNER_SCRIM_BASE.copy(alpha = 0.14f)
                        )
                    )
            )
            // Subtle vertical soft vignette so edges stay calm and cohesive
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to BANNER_SCRIM_BASE.copy(alpha = 0.14f),
                            0.55f to Color.Transparent,
                            1.0f to BANNER_SCRIM_BASE.copy(alpha = 0.42f)
                        )
                    )
            )
        }

        // 2. Foreground Row: Profile Circle on LEFT, Username on RIGHT
        Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth()
                .padding(
                    start = 20.dp,
                    end = if (showEditButton) 64.dp else 20.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(ACCOUNT_AVATAR_SIZE)
                    .clip(CircleShape)
                    .background(
                        if (hasActiveBackground) Color(0xFF1F2228) else colors.buttonContainer
                    )
                    .border(1.5.dp, avatarRingColor, CircleShape)
                    .then(
                        if (showEditButton && onEditClick != null) {
                            Modifier.clickable(enabled = enabled && !isUpdating, onClick = onEditClick)
                        } else Modifier
                    )
                    .testTag("supabase_avatar_circle"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = avatarInitial,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    color = foregroundPrimary
                )

                if (avatarPainter != null && avatarPainter.state !is AsyncImagePainter.State.Error) {
                    val avZ = avatarZoom.coerceIn(1f, 3f)
                    val avBx = (avatarPosX.coerceIn(0f, 100f) - 50f) / 50f
                    val avBy = (avatarPosY.coerceIn(0f, 100f) - 50f) / 50f
                    Image(
                        painter = avatarPainter,
                        contentDescription = "Profile photo",
                        contentScale = ContentScale.Crop,
                        alignment = BiasAlignment(avBx, avBy),
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (avZ > 1.02f) {
                                    Modifier.graphicsLayer {
                                        val maxX = size.width * (avZ - 1f) / 2f
                                        val maxY = size.height * (avZ - 1f) / 2f
                                        scaleX = avZ
                                        scaleY = avZ
                                        translationX = -avBx * maxX
                                        translationY = -avBy * maxY
                                    }
                                } else Modifier
                            )
                    )
                }
            }

            Spacer(modifier = Modifier.width(16.dp))

            Text(
                text = cleanUsername,
                fontSize = 19.sp,
                lineHeight = 24.sp,
                fontWeight = FontWeight.Bold,
                color = foregroundPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("supabase_profile_username")
            )
        }

        // 3. Top-Right Edit Pencil Button
        if (showEditButton && onEditClick != null) {
            IconButton(
                onClick = onEditClick,
                enabled = enabled && !isUpdating,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 8.dp, end = 8.dp)
                    .testTag("supabase_avatar_edit_button")
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(
                            if (hasActiveBackground) {
                                BANNER_SCRIM_BASE.copy(alpha = 0.62f)
                            } else {
                                colors.buttonContainer
                            }
                        )
                        .then(
                            if (hasActiveBackground) {
                                Modifier.border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                            } else Modifier
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isUpdating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 1.8.dp,
                            color = foregroundPrimary
                        )
                    } else {
                        Icon(
                            imageVector = appIcon(AppIconRole.EDIT),
                            contentDescription = "Edit profile & background",
                            tint = foregroundPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Multi-step expandable BottomSheet matching the flat matte Settings design system:
 * - First setup (neither Profile nor Background set):
 *   URL_INPUT (Profile URL + Paste, Background URL + Paste) -> Next -> Adjust Profile -> Next -> Adjust Background (WYSIWYG card preview) -> Save
 * - Subsequent edits (Profile or Background already set):
 *   EDIT_PICKER (Edit Profile picture / Edit Background picture) -> smooth expansion to single URL & Adjust flow -> Save
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountProfileEditorBottomSheet(
    username: String,
    initialAvatarUrl: String,
    initialAvatarPosX: Float,
    initialAvatarPosY: Float,
    initialAvatarZoom: Float,
    initialBackgroundUrl: String,
    initialBackgroundPosX: Float,
    initialBackgroundPosY: Float,
    initialBackgroundZoom: Float,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSaveProfileMedia: (
        avatarUrl: String,
        avatarPosX: Float,
        avatarPosY: Float,
        avatarZoom: Float,
        backgroundUrl: String,
        backgroundPosX: Float,
        backgroundPosY: Float,
        backgroundZoom: Float
    ) -> Unit,
    colors: SettingsColors = rememberSettingsColors()
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    val savedAvatarUrl = remember(initialAvatarUrl) { initialAvatarUrl.trim() }
    val savedBgUrl = remember(initialBackgroundUrl) { initialBackgroundUrl.trim() }
    val hasAnySavedMedia = savedAvatarUrl.isNotEmpty() || savedBgUrl.isNotEmpty()

    var flow by remember {
        mutableStateOf(
            if (hasAnySavedMedia) ProfileEditorFlow.EDIT_PROFILE_ONLY else ProfileEditorFlow.INITIAL_SETUP
        )
    }
    var currentStep by remember {
        mutableStateOf(
            if (hasAnySavedMedia) ProfileSheetStep.EDIT_PICKER else ProfileSheetStep.URL_INPUT
        )
    }

    var avatarUrlDraft by remember { mutableStateOf(savedAvatarUrl) }
    var draftAvatarPosX by remember { mutableFloatStateOf(initialAvatarPosX.coerceIn(0f, 100f)) }
    var draftAvatarPosY by remember { mutableFloatStateOf(initialAvatarPosY.coerceIn(0f, 100f)) }
    var draftAvatarZoom by remember { mutableFloatStateOf(initialAvatarZoom.coerceIn(1f, 3f)) }

    var bgUrlDraft by remember { mutableStateOf(savedBgUrl) }
    var draftBgPosX by remember { mutableFloatStateOf(initialBackgroundPosX.coerceIn(0f, 100f)) }
    var draftBgPosY by remember { mutableFloatStateOf(initialBackgroundPosY.coerceIn(0f, 100f)) }
    var draftBgZoom by remember { mutableFloatStateOf(initialBackgroundZoom.coerceIn(1f, 3f)) }

    var isValidating by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    var profileResetRotationTarget by remember { mutableFloatStateOf(0f) }
    val profileResetRotation by animateFloatAsState(
        targetValue = profileResetRotationTarget,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "profile_reset_spin"
    )

    var bgResetRotationTarget by remember { mutableFloatStateOf(0f) }
    val bgResetRotation by animateFloatAsState(
        targetValue = bgResetRotationTarget,
        animationSpec = AppMotion.DefaultFloatSpec,
        label = "bg_reset_spin"
    )

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    fun commitAndClose(
        finalAvatarUrl: String = avatarUrlDraft.trim(),
        finalAvatarX: Float = draftAvatarPosX,
        finalAvatarY: Float = draftAvatarPosY,
        finalAvatarZ: Float = draftAvatarZoom,
        finalBgUrl: String = bgUrlDraft.trim(),
        finalBgX: Float = draftBgPosX,
        finalBgY: Float = draftBgPosY,
        finalBgZ: Float = draftBgZoom
    ) {
        focusManager.clearFocus()
        onSaveProfileMedia(
            finalAvatarUrl,
            if (finalAvatarUrl.isEmpty()) 50f else finalAvatarX,
            if (finalAvatarUrl.isEmpty()) 50f else finalAvatarY,
            if (finalAvatarUrl.isEmpty()) 1.0f else finalAvatarZ,
            finalBgUrl,
            if (finalBgUrl.isEmpty()) 50f else finalBgX,
            if (finalBgUrl.isEmpty()) 50f else finalBgY,
            if (finalBgUrl.isEmpty()) 1.0f else finalBgZ
        )
        onDismiss()
    }

    fun validateAndContinueFromUrls() {
        if (isValidating) return
        focusManager.clearFocus()
        validationError = null

        val checkAvatar = flow == ProfileEditorFlow.INITIAL_SETUP || flow == ProfileEditorFlow.EDIT_PROFILE_ONLY
        val checkBg = flow == ProfileEditorFlow.INITIAL_SETUP || flow == ProfileEditorFlow.EDIT_BACKGROUND_ONLY

        val cleanAvatarInput = if (checkAvatar) avatarUrlDraft.trim() else savedAvatarUrl
        val cleanBgInput = if (checkBg) bgUrlDraft.trim() else savedBgUrl

        // Allow direct removal when editing an individual item and clearing its URL
        if (flow == ProfileEditorFlow.EDIT_PROFILE_ONLY && cleanAvatarInput.isEmpty()) {
            commitAndClose(finalAvatarUrl = "", finalBgUrl = savedBgUrl)
            return
        }
        if (flow == ProfileEditorFlow.EDIT_BACKGROUND_ONLY && cleanBgInput.isEmpty()) {
            commitAndClose(finalAvatarUrl = savedAvatarUrl, finalBgUrl = "")
            return
        }

        if (cleanAvatarInput.isEmpty() && cleanBgInput.isEmpty()) {
            validationError = "Please paste a Profile URL or Background URL to continue."
            return
        }

        if (checkAvatar && cleanAvatarInput.isNotEmpty() && SupabaseSyncService.sanitizeAvatarUrl(cleanAvatarInput) == null) {
            validationError = "Profile URL must start with https:// or http://"
            return
        }
        if (checkBg && cleanBgInput.isNotEmpty() && SupabaseSyncService.sanitizeAvatarUrl(cleanBgInput) == null) {
            validationError = "Background URL must start with https:// or http://"
            return
        }

        isValidating = true
        coroutineScope.launch {
            val avatarJob = if (checkAvatar && cleanAvatarInput.isNotEmpty()) {
                async { ProfileImageOptimizer.validateAndOptimizeImage(context, cleanAvatarInput, isBackground = false) }
            } else null

            val bgJob = if (checkBg && cleanBgInput.isNotEmpty()) {
                async { ProfileImageOptimizer.validateAndOptimizeImage(context, cleanBgInput, isBackground = true) }
            } else null

            val avatarRes = avatarJob?.await()
            val bgRes = bgJob?.await()

            isValidating = false

            if (avatarRes != null && avatarRes.isFailure) {
                validationError = "Profile photo: ${avatarRes.exceptionOrNull()?.message ?: "Could not load image."}"
                return@launch
            }
            if (bgRes != null && bgRes.isFailure) {
                validationError = "Background photo: ${bgRes.exceptionOrNull()?.message ?: "Could not load image."}"
                return@launch
            }

            if (checkAvatar && !cleanAvatarInput.equals(savedAvatarUrl, ignoreCase = true)) {
                draftAvatarPosX = 50f
                draftAvatarPosY = 50f
                draftAvatarZoom = 1.0f
            }
            if (checkBg && !cleanBgInput.equals(savedBgUrl, ignoreCase = true)) {
                draftBgPosX = 50f
                draftBgPosY = 50f
                draftBgZoom = 1.0f
            }

            currentStep = when (flow) {
                ProfileEditorFlow.EDIT_PROFILE_ONLY -> ProfileSheetStep.ADJUST_PROFILE
                ProfileEditorFlow.EDIT_BACKGROUND_ONLY -> ProfileSheetStep.ADJUST_BACKGROUND
                ProfileEditorFlow.INITIAL_SETUP -> {
                    if (cleanAvatarInput.isNotEmpty()) {
                        ProfileSheetStep.ADJUST_PROFILE
                    } else {
                        ProfileSheetStep.ADJUST_BACKGROUND
                    }
                }
            }
        }
    }

    UnifiedAnimatedBottomSheet(
        onDismissRequest = {
            if (!isValidating) onDismiss()
        },
        dismissEnabled = !isValidating,
        shape = sheetShape,
        containerColor = colors.cardContainer,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.54f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 38.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(colors.textSecondary.copy(alpha = 0.35f))
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(horizontal = 20.dp)
                .padding(top = 6.dp, bottom = 16.dp)
        ) {
            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    (AppMotion.DefaultFadeIn togetherWith AppMotion.DefaultFadeOut).using(
                        SizeTransform(clip = false) { _, _ ->
                            AppMotion.DefaultIntSizeSpec
                        }
                    )
                },
                label = "account_profile_sheet_step"
            ) { step ->
                when (step) {
                    ProfileSheetStep.EDIT_PICKER -> {
                        EditMediaPickerStep(
                            hasProfilePicture = savedAvatarUrl.isNotEmpty(),
                            hasBackgroundPicture = savedBgUrl.isNotEmpty(),
                            colors = colors,
                            onSelectEditProfile = {
                                flow = ProfileEditorFlow.EDIT_PROFILE_ONLY
                                avatarUrlDraft = savedAvatarUrl
                                draftAvatarPosX = initialAvatarPosX.coerceIn(0f, 100f)
                                draftAvatarPosY = initialAvatarPosY.coerceIn(0f, 100f)
                                draftAvatarZoom = initialAvatarZoom.coerceIn(1f, 3f)
                                validationError = null
                                currentStep = ProfileSheetStep.URL_INPUT
                            },
                            onSelectEditBackground = {
                                flow = ProfileEditorFlow.EDIT_BACKGROUND_ONLY
                                bgUrlDraft = savedBgUrl
                                draftBgPosX = initialBackgroundPosX.coerceIn(0f, 100f)
                                draftBgPosY = initialBackgroundPosY.coerceIn(0f, 100f)
                                draftBgZoom = initialBackgroundZoom.coerceIn(1f, 3f)
                                validationError = null
                                currentStep = ProfileSheetStep.URL_INPUT
                            }
                        )
                    }

                    ProfileSheetStep.URL_INPUT -> {
                        val showProfileField = flow == ProfileEditorFlow.INITIAL_SETUP ||
                            flow == ProfileEditorFlow.EDIT_PROFILE_ONLY
                        val showBgField = flow == ProfileEditorFlow.INITIAL_SETUP ||
                            flow == ProfileEditorFlow.EDIT_BACKGROUND_ONLY

                        val stepTitle = when (flow) {
                            ProfileEditorFlow.INITIAL_SETUP -> "Profile & Background"
                            ProfileEditorFlow.EDIT_PROFILE_ONLY -> "Edit Profile picture"
                            ProfileEditorFlow.EDIT_BACKGROUND_ONLY -> "Edit Background picture"
                        }
                        val stepSubtitle = when (flow) {
                            ProfileEditorFlow.INITIAL_SETUP -> "Paste direct image URLs to personalize your account card."
                            ProfileEditorFlow.EDIT_PROFILE_ONLY -> "Paste a new image URL or tap Next to adjust framing."
                            ProfileEditorFlow.EDIT_BACKGROUND_ONLY -> "Paste a new background URL or tap Next to adjust framing."
                        }

                        val isSingleRemoval = (flow == ProfileEditorFlow.EDIT_PROFILE_ONLY &&
                            avatarUrlDraft.trim().isEmpty() && savedAvatarUrl.isNotEmpty()) ||
                            (flow == ProfileEditorFlow.EDIT_BACKGROUND_ONLY &&
                                bgUrlDraft.trim().isEmpty() && savedBgUrl.isNotEmpty())

                        val hasEnteredAnyUrl = (showProfileField && avatarUrlDraft.trim().isNotEmpty()) ||
                            (showBgField && bgUrlDraft.trim().isNotEmpty())

                        val canContinue = !isValidating && !isSaving && (hasEnteredAnyUrl || isSingleRemoval)

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            // Header
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (hasAnySavedMedia) {
                                    SheetCircleIconButton(
                                        icon = appIcon(AppIconRole.BACK),
                                        contentDescription = "Back",
                                        colors = colors,
                                        enabled = !isValidating,
                                        onClick = {
                                            validationError = null
                                            currentStep = ProfileSheetStep.EDIT_PICKER
                                        },
                                        modifier = Modifier.testTag("profile_sheet_url_back")
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stepTitle,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = stepSubtitle,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        color = colors.textSecondary
                                    )
                                }
                            }

                            if (showProfileField) {
                                UrlInputWithPasteRow(
                                    label = "Profile URL",
                                    value = avatarUrlDraft,
                                    onValueChange = {
                                        avatarUrlDraft = it
                                        validationError = null
                                    },
                                    onPaste = {
                                        val pasted = clipboardManager.getText()?.text?.trim().orEmpty()
                                        if (pasted.isNotEmpty()) {
                                            avatarUrlDraft = pasted
                                            validationError = null
                                        }
                                    },
                                    onClear = {
                                        avatarUrlDraft = ""
                                        validationError = null
                                    },
                                    enabled = !isValidating,
                                    imeAction = if (showBgField) ImeAction.Next else ImeAction.Done,
                                    onImeAction = {
                                        if (!showBgField && canContinue) validateAndContinueFromUrls()
                                    },
                                    colors = colors,
                                    fieldTag = "profile_url_input",
                                    pasteTag = "profile_url_paste_button"
                                )
                            }

                            if (showBgField) {
                                UrlInputWithPasteRow(
                                    label = "Background URL",
                                    value = bgUrlDraft,
                                    onValueChange = {
                                        bgUrlDraft = it
                                        validationError = null
                                    },
                                    onPaste = {
                                        val pasted = clipboardManager.getText()?.text?.trim().orEmpty()
                                        if (pasted.isNotEmpty()) {
                                            bgUrlDraft = pasted
                                            validationError = null
                                        }
                                    },
                                    onClear = {
                                        bgUrlDraft = ""
                                        validationError = null
                                    },
                                    enabled = !isValidating,
                                    imeAction = ImeAction.Done,
                                    onImeAction = {
                                        if (canContinue) validateAndContinueFromUrls()
                                    },
                                    colors = colors,
                                    fieldTag = "background_url_input",
                                    pasteTag = "background_url_paste_button"
                                )
                            }

                            SettingsExpandableVisibility(
                                visible = !validationError.isNullOrBlank(),
                                label = "profile_sheet_error"
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(SettingsTokens.FieldRadius))
                                        .background(colors.fieldContainer)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.ERROR),
                                        contentDescription = null,
                                        tint = colors.danger,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = validationError.orEmpty(),
                                        fontSize = 12.5.sp,
                                        lineHeight = 17.sp,
                                        color = colors.danger,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            // Footer Buttons
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if ((flow == ProfileEditorFlow.EDIT_PROFILE_ONLY && savedAvatarUrl.isNotEmpty()) ||
                                    (flow == ProfileEditorFlow.EDIT_BACKGROUND_ONLY && savedBgUrl.isNotEmpty())
                                ) {
                                    TextButton(
                                        onClick = {
                                            if (flow == ProfileEditorFlow.EDIT_PROFILE_ONLY) {
                                                commitAndClose(finalAvatarUrl = "", finalBgUrl = savedBgUrl)
                                            } else {
                                                commitAndClose(finalAvatarUrl = savedAvatarUrl, finalBgUrl = "")
                                            }
                                        },
                                        enabled = !isValidating && !isSaving,
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                        modifier = Modifier.testTag("profile_sheet_remove_button")
                                    ) {
                                        Text(
                                            text = "Remove",
                                            color = colors.danger,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.width(1.dp))
                                }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(
                                        onClick = { if (!isValidating) onDismiss() },
                                        enabled = !isValidating,
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                        modifier = Modifier.testTag("profile_sheet_cancel_button")
                                    ) {
                                        Text(
                                            text = "Cancel",
                                            color = colors.textSecondary,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }

                                    Button(
                                        onClick = { validateAndContinueFromUrls() },
                                        enabled = canContinue,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.primaryButtonBg,
                                            contentColor = colors.primaryButtonText,
                                            disabledContainerColor = colors.buttonContainer,
                                            disabledContentColor = colors.textSecondary
                                        ),
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 11.dp),
                                        modifier = Modifier.testTag("profile_sheet_next_button")
                                    ) {
                                        if (isValidating) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp,
                                                color = colors.primaryButtonText
                                            )
                                        } else {
                                            Text(
                                                text = if (isSingleRemoval) "Save" else "Next",
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    ProfileSheetStep.ADJUST_PROFILE -> {
                        val hasNextBackgroundStep = flow == ProfileEditorFlow.INITIAL_SETUP &&
                            bgUrlDraft.trim().isNotEmpty()
                        val isModified = draftAvatarPosX != 50f || draftAvatarPosY != 50f || draftAvatarZoom != 1.0f
                        val avatarInitial = username.trim().ifBlank { "A" }.take(1).uppercase()
                        val previewUrl = avatarUrlDraft.trim()

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            // Header: Back + Adjust Profile + Reset
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SheetCircleIconButton(
                                        icon = appIcon(AppIconRole.BACK),
                                        contentDescription = "Back",
                                        colors = colors,
                                        onClick = { currentStep = ProfileSheetStep.URL_INPUT },
                                        modifier = Modifier.testTag("adjust_profile_back_button")
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = "Adjust Profile",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        profileResetRotationTarget -= 360f
                                        draftAvatarPosX = 50f
                                        draftAvatarPosY = 50f
                                        draftAvatarZoom = 1.0f
                                    },
                                    modifier = Modifier.testTag("adjust_profile_reset_button")
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.RESET),
                                        contentDescription = "Reset framing",
                                        tint = if (isModified) colors.textPrimary else colors.textSecondary,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .graphicsLayer { rotationZ = profileResetRotation }
                                    )
                                }
                            }

                            // Circular Live Preview (exact same geometry & framing as Adjust Photo)
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(156.dp)
                                        .clip(CircleShape)
                                        .background(colors.fieldContainer)
                                        .border(2.dp, colors.textPrimary.copy(alpha = 0.7f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (previewUrl.isNotEmpty()) {
                                        val model = remember(previewUrl, context) {
                                            ProfileImageOptimizer.resolveModel(context, previewUrl, isBackground = false)
                                        }
                                        val request = remember(model, context) {
                                            ImageRequest.Builder(context)
                                                .data(model)
                                                .size(512, 512)
                                                .precision(Precision.INEXACT)
                                                .crossfade(160)
                                                .build()
                                        }
                                        val painter = rememberAsyncImagePainter(model = request)
                                        val z = draftAvatarZoom.coerceIn(1f, 3f)
                                        val biasX = (draftAvatarPosX.coerceIn(0f, 100f) - 50f) / 50f
                                        val biasY = (draftAvatarPosY.coerceIn(0f, 100f) - 50f) / 50f
                                        Image(
                                            painter = painter,
                                            contentDescription = "Adjust profile photo preview",
                                            contentScale = ContentScale.Crop,
                                            alignment = BiasAlignment(biasX, biasY),
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .then(
                                                    if (z > 1.02f) {
                                                        Modifier.graphicsLayer {
                                                            val maxX = size.width * (z - 1f) / 2f
                                                            val maxY = size.height * (z - 1f) / 2f
                                                            scaleX = z
                                                            scaleY = z
                                                            translationX = -biasX * maxX
                                                            translationY = -biasY * maxY
                                                        }
                                                    } else Modifier
                                                )
                                        )
                                    } else {
                                        Text(
                                            text = avatarInitial,
                                            fontSize = 42.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.textPrimary
                                        )
                                    }
                                }
                            }

                            // X / Y / Z Sliders (exact Adjust Photo controls)
                            FramingSlidersPanel(
                                posX = draftAvatarPosX,
                                onPosXChange = { draftAvatarPosX = it },
                                posY = draftAvatarPosY,
                                onPosYChange = { draftAvatarPosY = it },
                                zoom = draftAvatarZoom,
                                onZoomChange = { draftAvatarZoom = it },
                                colors = colors
                            )

                            // Footer: Back + Next / Save
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = { currentStep = ProfileSheetStep.URL_INPUT },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                    modifier = Modifier.testTag("adjust_profile_secondary_button")
                                ) {
                                    Text(
                                        text = "Back",
                                        color = colors.textSecondary,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        if (hasNextBackgroundStep) {
                                            currentStep = ProfileSheetStep.ADJUST_BACKGROUND
                                        } else {
                                            commitAndClose(
                                                finalAvatarUrl = previewUrl,
                                                finalBgUrl = if (flow == ProfileEditorFlow.EDIT_PROFILE_ONLY) {
                                                    savedBgUrl
                                                } else {
                                                    bgUrlDraft.trim()
                                                }
                                            )
                                        }
                                    },
                                    enabled = !isSaving,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.primaryButtonBg,
                                        contentColor = colors.primaryButtonText
                                    ),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 11.dp),
                                    modifier = Modifier.testTag("adjust_profile_primary_button")
                                ) {
                                    Text(
                                        text = if (hasNextBackgroundStep) "Next" else "Save",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }

                    ProfileSheetStep.ADJUST_BACKGROUND -> {
                        val canGoBackToAdjustProfile = flow == ProfileEditorFlow.INITIAL_SETUP &&
                            avatarUrlDraft.trim().isNotEmpty()
                        val isModified = draftBgPosX != 50f || draftBgPosY != 50f || draftBgZoom != 1.0f
                        val previewAvatarUrl = if (flow == ProfileEditorFlow.EDIT_BACKGROUND_ONLY) {
                            savedAvatarUrl
                        } else {
                            avatarUrlDraft.trim()
                        }

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            // Header: Back + Adjust Background + Reset
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    SheetCircleIconButton(
                                        icon = appIcon(AppIconRole.BACK),
                                        contentDescription = "Back",
                                        colors = colors,
                                        onClick = {
                                            currentStep = if (canGoBackToAdjustProfile) {
                                                ProfileSheetStep.ADJUST_PROFILE
                                            } else {
                                                ProfileSheetStep.URL_INPUT
                                            }
                                        },
                                        modifier = Modifier.testTag("adjust_background_back_button")
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = "Adjust Background",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        bgResetRotationTarget -= 360f
                                        draftBgPosX = 50f
                                        draftBgPosY = 50f
                                        draftBgZoom = 1.0f
                                    },
                                    modifier = Modifier.testTag("adjust_background_reset_button")
                                ) {
                                    Icon(
                                        imageVector = appIcon(AppIconRole.RESET),
                                        contentDescription = "Reset background framing",
                                        tint = if (isModified) colors.textPrimary else colors.textSecondary,
                                        modifier = Modifier
                                            .size(20.dp)
                                            .graphicsLayer { rotationZ = bgResetRotation }
                                    )
                                }
                            }

                            // Live 1:1 WYSIWYG Profile Card Preview (exact Account card dimensions + left avatar + username + gradient mask)
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(
                                        width = 1.dp,
                                        color = colors.divider,
                                        shape = RoundedCornerShape(SettingsTokens.CardRadius)
                                    )
                            ) {
                                AccountProfileBannerCard(
                                    username = username,
                                    avatarUrl = previewAvatarUrl,
                                    avatarPosX = draftAvatarPosX,
                                    avatarPosY = draftAvatarPosY,
                                    avatarZoom = draftAvatarZoom,
                                    backgroundUrl = bgUrlDraft.trim(),
                                    backgroundPosX = draftBgPosX,
                                    backgroundPosY = draftBgPosY,
                                    backgroundZoom = draftBgZoom,
                                    showEditButton = false,
                                    colors = colors
                                )
                            }

                            // Exact same Adjust Photo controls (X / Y / Z) for Background
                            FramingSlidersPanel(
                                posX = draftBgPosX,
                                onPosXChange = { draftBgPosX = it },
                                posY = draftBgPosY,
                                onPosYChange = { draftBgPosY = it },
                                zoom = draftBgZoom,
                                onZoomChange = { draftBgZoom = it },
                                colors = colors
                            )

                            // Footer: Back + Save
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(
                                    onClick = {
                                        currentStep = if (canGoBackToAdjustProfile) {
                                            ProfileSheetStep.ADJUST_PROFILE
                                        } else {
                                            ProfileSheetStep.URL_INPUT
                                        }
                                    },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                    modifier = Modifier.testTag("adjust_background_secondary_button")
                                ) {
                                    Text(
                                        text = "Back",
                                        color = colors.textSecondary,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Button(
                                    onClick = {
                                        commitAndClose(
                                            finalAvatarUrl = previewAvatarUrl,
                                            finalBgUrl = bgUrlDraft.trim()
                                        )
                                    },
                                    enabled = !isSaving,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = colors.primaryButtonBg,
                                        contentColor = colors.primaryButtonText
                                    ),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 11.dp),
                                    modifier = Modifier.testTag("adjust_background_save_button")
                                ) {
                                    Text(
                                        text = "Save",
                                        fontWeight = FontWeight.SemiBold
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

@Composable
private fun EditMediaPickerStep(
    hasProfilePicture: Boolean,
    hasBackgroundPicture: Boolean,
    colors: SettingsColors,
    onSelectEditProfile: () -> Unit,
    onSelectEditBackground: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Customize Account",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = colors.textPrimary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(SettingsTokens.CardRadius))
                .background(colors.fieldContainer)
        ) {
            SheetPickerOptionRow(
                title = "Edit Profile picture",
                subtitle = if (hasProfilePicture) "Change link or adjust framing" else "Add a profile photo",
                iconRole = AppIconRole.ACTOR,
                colors = colors,
                onClick = onSelectEditProfile,
                modifier = Modifier.testTag("sheet_edit_profile_picture_option")
            )

            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 20.dp),
                thickness = 0.8.dp,
                color = colors.divider
            )

            SheetPickerOptionRow(
                title = "Edit Background picture",
                subtitle = if (hasBackgroundPicture) "Change link or adjust framing" else "Add a card background",
                iconRole = AppIconRole.GALLERY,
                colors = colors,
                onClick = onSelectEditBackground,
                modifier = Modifier.testTag("sheet_edit_background_picture_option")
            )
        }
    }
}

@Composable
private fun SheetPickerOptionRow(
    title: String,
    subtitle: String,
    iconRole: AppIconRole,
    colors: SettingsColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.buttonContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = appIcon(iconRole),
                    contentDescription = null,
                    tint = colors.textPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        SettingsNavigationChevron()
    }
}

@Composable
private fun UrlInputWithPasteRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    enabled: Boolean,
    imeAction: ImeAction,
    onImeAction: () -> Unit,
    colors: SettingsColors,
    fieldTag: String,
    pasteTag: String
) {
    val fieldShape = RoundedCornerShape(18.dp)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 6.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                placeholder = {
                    Text(
                        text = "https://example.com/image.jpg",
                        fontSize = 14.sp,
                        color = colors.textSecondary.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                trailingIcon = if (value.isNotEmpty() && enabled) {
                    {
                        IconButton(
                            onClick = onClear,
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = appIcon(AppIconRole.CANCEL_CLOSE),
                                contentDescription = "Clear $label",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                } else null,
                shape = fieldShape,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = imeAction
                ),
                keyboardActions = KeyboardActions(
                    onDone = { onImeAction() },
                    onNext = { onImeAction() }
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.fieldContainer,
                    unfocusedContainerColor = colors.fieldContainer,
                    disabledContainerColor = colors.fieldContainer,
                    focusedBorderColor = colors.textPrimary.copy(alpha = 0.35f),
                    unfocusedBorderColor = colors.divider,
                    disabledBorderColor = colors.divider,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    cursorColor = colors.textPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag(fieldTag)
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .height(54.dp)
                    .clip(fieldShape)
                    .background(colors.buttonContainer)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onPaste)
                    .padding(horizontal = 14.dp)
                    .testTag(pasteTag)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = appIcon(AppIconRole.PASTE),
                        contentDescription = "Paste $label",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Paste",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
private fun FramingSlidersPanel(
    posX: Float,
    onPosXChange: (Float) -> Unit,
    posY: Float,
    onPosYChange: (Float) -> Unit,
    zoom: Float,
    onZoomChange: (Float) -> Unit,
    colors: SettingsColors
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "X",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
                modifier = Modifier.width(16.dp)
            )
            SleekSlimSlider(
                value = posX,
                onValueChange = onPosXChange,
                valueRange = 0f..100f,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${posX.roundToInt()}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                textAlign = TextAlign.End,
                modifier = Modifier.width(38.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Y",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
                modifier = Modifier.width(16.dp)
            )
            SleekSlimSlider(
                value = posY,
                onValueChange = onPosYChange,
                valueRange = 0f..100f,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${posY.roundToInt()}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                textAlign = TextAlign.End,
                modifier = Modifier.width(38.dp)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Z",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textSecondary,
                modifier = Modifier.width(16.dp)
            )
            SleekSlimSlider(
                value = zoom,
                onValueChange = onZoomChange,
                valueRange = 1.0f..3.0f,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format(Locale.US, "%.1fx", zoom),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                textAlign = TextAlign.End,
                modifier = Modifier.width(38.dp)
            )
        }
    }
}

@Composable
private fun SheetCircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    colors: SettingsColors,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(SettingsTokens.TopBarButtonSize)
            .clip(CircleShape)
            .background(colors.buttonContainer)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = colors.textPrimary,
            modifier = Modifier.size(SettingsTokens.TopBarButtonIconSize)
        )
    }
}
