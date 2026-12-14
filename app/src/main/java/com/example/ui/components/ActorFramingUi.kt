package com.example.ui.components

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.example.data.util.ActorLookupIndex

val LocalSavedActorIndex = compositionLocalOf { ActorLookupIndex(emptyList()) }

fun Modifier.applyActorZoomAndPan(
    zoom: Float,
    biasX: Float,
    biasY: Float
): Modifier {
    val z = zoom.coerceIn(1.0f, 3.0f)
    if (z <= 1.02f) return this
    return this.graphicsLayer {
        val maxX = size.width * (z - 1f) / 2f
        val maxY = size.height * (z - 1f) / 2f
        scaleX = z
        scaleY = z
        translationX = -biasX * maxX
        translationY = -biasY * maxY
    }
}
