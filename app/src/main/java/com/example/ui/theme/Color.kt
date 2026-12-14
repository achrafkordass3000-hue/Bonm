package com.example.ui.theme

import androidx.compose.ui.graphics.Color

open class GoonyThemePalette(
    open val name: String,
    open val bg: Color,
    open val surface: Color,
    open val cardBg: Color,
    open val textPrimary: Color,
    open val textSecondary: Color,
    open val textMuted: Color,
    open val border: Color,
    open val skeletonBg: Color,
    open val dialogBg: Color = bg
) {
    class Dynamic(
        override val name: String,
        override val bg: Color,
        override val surface: Color,
        override val cardBg: Color,
        override val textPrimary: Color,
        override val textSecondary: Color,
        override val textMuted: Color,
        override val border: Color,
        override val skeletonBg: Color,
        override val dialogBg: Color = bg
    ) : GoonyThemePalette(name, bg, surface, cardBg, textPrimary, textSecondary, textMuted, border, skeletonBg, dialogBg)

    object Dark : GoonyThemePalette(
        name = "Dark",
        bg = Color(0xFF151618),
        surface = Color(0xFF151618),
        cardBg = Color(0xFF232426),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xFF9A9BA0),
        textMuted = Color(0xFF7A7B80),
        border = Color(0x14FFFFFF),
        skeletonBg = Color(0xFF222326),
        dialogBg = Color(0xFF232426)
    )

    object Amoled : GoonyThemePalette(
        name = "Amoled",
        bg = Color(0xFF000000),
        surface = Color(0xFF000000),
        cardBg = Color(0xFF161719),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xFF9A9BA0),
        textMuted = Color(0xFF7A7B80),
        border = Color(0x14FFFFFF),
        skeletonBg = Color(0xFF18191C),
        dialogBg = Color(0xFF161719)
    )

    object Light : GoonyThemePalette(
        name = "Light",
        bg = Color(0xFFF2F2F7),
        surface = Color(0xFFF2F2F7),
        cardBg = Color(0xFFFCFCFE),
        textPrimary = Color(0xFF1C1C1E),
        textSecondary = Color(0xFF636366),
        textMuted = Color(0xFF8E8E93),
        border = Color(0x1A3C3C43),
        skeletonBg = Color(0xFFE5E5EA),
        dialogBg = Color(0xFFFCFCFE)
    )

    companion object {
        fun fromName(name: String): GoonyThemePalette {
            return when (name.lowercase()) {
                "amoled" -> Amoled
                "light" -> Light
                else -> Dark
            }
        }
    }
}
