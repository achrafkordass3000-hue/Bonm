package com.example.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAccentColor
import com.example.ui.theme.LocalVaultPalette
import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.appIcon
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class PasscodeDialogMode {
    SETUP_NEW,        // Step 1: Enter new passcode, Step 2: Confirm new passcode
    VERIFY_TO_DISABLE,// Verify current passcode before turning off
    CHANGE_OLD,       // Verify current passcode before allowing change
    CHANGE_NEW        // Enter and confirm new passcode
}

/**
 * Aesthetic Dialog for setting up, confirming, changing or disabling
 * the 4-digit numeric passcode.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasscodeSetupDialog(
    mode: PasscodeDialogMode,
    storedHash: String,
    onSuccess: (newPasscode: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalVaultPalette.current
    val accentColor = LocalAccentColor.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()

    // Steps state keyed by dialog mode so reused compositions never carry stale step state
    var currentStep by remember(mode) {
        mutableStateOf(
            when (mode) {
                PasscodeDialogMode.SETUP_NEW -> "ENTER_NEW"
                PasscodeDialogMode.VERIFY_TO_DISABLE -> "VERIFY_CURRENT"
                PasscodeDialogMode.CHANGE_OLD -> "VERIFY_CURRENT_FOR_CHANGE"
                PasscodeDialogMode.CHANGE_NEW -> "ENTER_NEW"
            }
        )
    }

    var firstEnteredPin by remember(mode) { mutableStateOf("") }
    var currentPinInput by remember(mode) { mutableStateOf("") }
    var isError by remember(mode) { mutableStateOf(false) }
    var statusMessage by remember(mode) { mutableStateOf<String?>(null) }
    val shakeOffset = remember { Animatable(0f) }
    var shakeJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            shakeJob?.cancel()
            shakeJob = null
        }
    }

    fun clearErrorState() {
        if (isError || statusMessage != null) {
            shakeJob?.cancel()
            shakeJob = null
            coroutineScope.launch { shakeOffset.snapTo(0f) }
            currentPinInput = ""
            isError = false
            statusMessage = null
        }
    }

    fun triggerShake(msg: String) {
        shakeJob?.cancel()
        shakeJob = coroutineScope.launch {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            isError = true
            statusMessage = msg
            shakeOffset.snapTo(0f)
            shakeOffset.animateTo(
                targetValue = 0f,
                animationSpec = keyframes {
                    durationMillis = 350
                    0f at 0
                    -20f at 50
                    20f at 100
                    -15f at 150
                    15f at 200
                    -8f at 250
                    8f at 300
                    0f at 350
                }
            )
            delay(1200L)
            currentPinInput = ""
            isError = false
            statusMessage = null
            shakeJob = null
        }
    }

    fun handlePinComplete(pin: String) {
        when (currentStep) {
            "VERIFY_CURRENT" -> {
                if (com.example.util.PasscodeManager.verifyPasscode(pin, storedHash)) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSuccess(null) // Disabling
                } else {
                    triggerShake("Incorrect Current Passcode")
                }
            }
            "VERIFY_CURRENT_FOR_CHANGE" -> {
                if (com.example.util.PasscodeManager.verifyPasscode(pin, storedHash)) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentPinInput = ""
                    currentStep = "ENTER_NEW"
                } else {
                    triggerShake("Incorrect Current Passcode")
                }
            }
            "ENTER_NEW" -> {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                firstEnteredPin = pin
                currentPinInput = ""
                currentStep = "CONFIRM_NEW"
            }
            "CONFIRM_NEW" -> {
                if (pin == firstEnteredPin) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onSuccess(pin)
                } else {
                    triggerShake("Passcodes don't match. Try again.")
                    firstEnteredPin = ""
                    currentStep = "ENTER_NEW"
                }
            }
        }
    }

    fun onDigit(digit: String) {
        if (isError) {
            clearErrorState()
        }
        if (currentPinInput.length < 4) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val updated = currentPinInput + digit
            currentPinInput = updated
            if (updated.length == 4) {
                handlePinComplete(updated)
            }
        }
    }

    fun onDel() {
        if (isError) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            clearErrorState()
            return
        }
        if (currentPinInput.isNotEmpty()) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            currentPinInput = currentPinInput.dropLast(1)
            statusMessage = null
        }
    }

    val settingsColors = rememberSettingsColors()
    val keypadButtonBg = settingsColors.buttonContainer
    val sheetTitle = when (currentStep) {
        "VERIFY_CURRENT", "VERIFY_CURRENT_FOR_CHANGE" -> "Verify Passcode"
        "ENTER_NEW" -> "Set New Passcode"
        "CONFIRM_NEW" -> "Confirm Passcode"
        else -> "App Security"
    }
    val sheetSubtitle = statusMessage ?: when (currentStep) {
        "VERIFY_CURRENT" -> "Enter your current 4-digit code to disable protection"
        "VERIFY_CURRENT_FOR_CHANGE" -> "Enter your current 4-digit code to proceed"
        "ENTER_NEW" -> "Choose a 4-digit security code for the app"
        "CONFIRM_NEW" -> "Re-enter the 4-digit security code to confirm"
        else -> null
    }

    SettingsModalBottomSheet(
        title = sheetTitle,
        subtitle = sheetSubtitle,
        onDismissRequest = onDismiss,
        colors = settingsColors,
        modifier = Modifier.testTag("passcode_dialog")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .offset(x = shakeOffset.value.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (isError && statusMessage != null) {
                Text(
                    text = statusMessage!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = settingsColors.danger,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Pin Dots in flat monochrome Settings style
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (i in 0 until 4) {
                    val isFilled = i < currentPinInput.length
                    val dotScale by animateFloatAsState(
                        targetValue = if (isFilled) 1.12f else 1.0f,
                        animationSpec = SettingsMotion.MicroSpringFloat,
                        label = "DialogDotScale_$i"
                    )
                    val dotColor by animateColorAsState(
                        targetValue = when {
                            isError -> settingsColors.danger
                            isFilled -> settingsColors.textPrimary
                            else -> Color.Transparent
                        },
                        animationSpec = AppMotion.DefaultColorSpec,
                        label = "DialogDotColor_$i"
                    )
                    val dotBorderColor by animateColorAsState(
                        targetValue = when {
                            isError -> settingsColors.danger
                            isFilled -> settingsColors.textPrimary
                            else -> settingsColors.textSecondary.copy(alpha = 0.55f)
                        },
                        animationSpec = AppMotion.DefaultColorSpec,
                        label = "DialogDotBorder_$i"
                    )

                    Box(
                        modifier = Modifier
                            .size((16 * dotScale).dp)
                            .clip(CircleShape)
                            .background(dotColor)
                            .border(
                                BorderStroke(1.5.dp, dotBorderColor),
                                shape = CircleShape
                            )
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Keypad matching AppLockScreen circular button style inside GroupedCard
            val rows = remember {
                listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("", "0", "DEL")
                )
            }

            GroupedCard(
                colors = settingsColors,
                contentPadding = PaddingValues(vertical = 18.dp, horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    for (row in rows) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            for (btn in row) {
                                when (btn) {
                                    "" -> Spacer(modifier = Modifier.size(66.dp))
                                    "DEL" -> {
                                        Surface(
                                            modifier = Modifier
                                                .size(66.dp)
                                                .clip(CircleShape)
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = ripple(bounded = true)
                                                ) { onDel() }
                                                .testTag("dialog_keypad_del"),
                                            shape = CircleShape,
                                            color = keypadButtonBg
                                        ) {
                                            Box(
                                                modifier = Modifier.fillMaxSize(),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = appIcon(AppIconRole.BACKSPACE),
                                                    contentDescription = "Backspace",
                                                    tint = settingsColors.textPrimary,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            }
                                        }
                                    }
                                    else -> {
                                        Surface(
                                            modifier = Modifier
                                                .size(66.dp)
                                                .clip(CircleShape)
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = ripple(bounded = true)
                                                ) { onDigit(btn) }
                                                .testTag("dialog_keypad_$btn"),
                                            shape = CircleShape,
                                            color = keypadButtonBg
                                        ) {
                                            Box(
                                                modifier = Modifier.fillMaxSize(),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = btn,
                                                    style = MaterialTheme.typography.headlineMedium.copy(
                                                        fontSize = 24.sp,
                                                        platformStyle = PlatformTextStyle(
                                                            includeFontPadding = false
                                                        ),
                                                        lineHeightStyle = LineHeightStyle(
                                                            alignment = LineHeightStyle.Alignment.Center,
                                                            trim = LineHeightStyle.Trim.Both
                                                        )
                                                    ),
                                                    fontWeight = FontWeight.SemiBold,
                                                    textAlign = TextAlign.Center,
                                                    color = settingsColors.textPrimary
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

