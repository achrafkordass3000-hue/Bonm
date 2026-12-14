package com.example.ui.components

import android.content.Context
import android.os.Build
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillNode
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAutofill
import androidx.compose.ui.platform.LocalAutofillTree
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/**
 * Connects a Jetpack Compose text field to Android's Autofill Framework (Bitwarden, Google Password Manager, etc.)
 * via [AutofillNode] and [LocalAutofillTree], while synchronizing manual input values and platform save sessions
 * through [AutofillManager] on Android 8.0 (API 26)+.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.autofill(
    autofillTypes: List<AutofillType>,
    value: String,
    onFill: (String) -> Unit
): Modifier = composed {
    val autofill = LocalAutofill.current
    val autofillTree = LocalAutofillTree.current
    val context = LocalContext.current
    val view = LocalView.current
    val latestOnFill by rememberUpdatedState(onFill)

    val autofillNode = remember(autofillTypes) {
        AutofillNode(
            autofillTypes = autofillTypes,
            onFill = { filledValue -> latestOnFill(filledValue) }
        )
    }

    val platformAutofillManager = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(AutofillManager::class.java)
        } else {
            null
        }
    }

    DisposableEffect(autofillTree, autofillNode, autofill) {
        autofillTree += autofillNode
        onDispose {
            autofill?.cancelAutofillForNode(autofillNode)
            autofillTree.children.remove(autofillNode.id)
        }
    }

    LaunchedEffect(autofillNode, value, platformAutofillManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && platformAutofillManager?.isEnabled == true) {
            runCatching {
                platformAutofillManager.notifyValueChanged(
                    view,
                    autofillNode.id,
                    AutofillValue.forText(value)
                )
            }
        }
    }

    this
        .onGloballyPositioned { coordinates ->
            autofillNode.boundingBox = coordinates.boundsInWindow()
        }
        .onFocusChanged { focusState ->
            if (focusState.isFocused) {
                autofill?.requestAutofillForNode(autofillNode)
            } else {
                autofill?.cancelAutofillForNode(autofillNode)
            }
        }
}

/**
 * Commits the active platform Autofill context after a confirmed Sign In so services like Bitwarden
 * can prompt the user to save new or updated credentials.
 */
fun commitPlatformAutofillSession(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        runCatching {
            val afm = context.getSystemService(AutofillManager::class.java)
            if (afm?.isEnabled == true) {
                afm.commit()
            }
        }
    }
}

/**
 * Cancels any pending platform Autofill context (for example when switching to Create Account mode
 * or abandoning Sign In) so non-login forms are never treated as credential save submissions.
 */
fun cancelPlatformAutofillSession(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        runCatching {
            val afm = context.getSystemService(AutofillManager::class.java)
            if (afm?.isEnabled == true) {
                afm.cancel()
            }
        }
    }
}
