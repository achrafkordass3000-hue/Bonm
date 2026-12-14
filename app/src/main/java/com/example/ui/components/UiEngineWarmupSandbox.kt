package com.example.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import com.example.data.local.entity.SettingsEntity

/**
 * Lightweight VSYNC startup settlement bridge replacing the heavy synthetic offscreen
 * GPU/Haze/LazyGrid sandbox so cold start does not waste CPU/GPU/RAM compiling throwaway trees
 * while preserving the exact progress/completion contract for LoadingScreen.
 */
@Composable
fun UiEngineWarmupSandbox(
    settings: SettingsEntity,
    onProgressUpdate: (Float, String) -> Unit = { _, _ -> },
    onWarmupComplete: () -> Unit
) {
    val latestOnProgress by rememberUpdatedState(onProgressUpdate)
    val latestOnComplete by rememberUpdatedState(onWarmupComplete)

    LaunchedEffect(Unit) {
        latestOnProgress(0.45f, "Preparing interface…")
        withFrameNanos { }
        latestOnProgress(0.82f, "Settling frame pipeline…")
        withFrameNanos { }
        latestOnProgress(0.96f, "Ready")
        withFrameNanos { }
        latestOnComplete()
    }
}
