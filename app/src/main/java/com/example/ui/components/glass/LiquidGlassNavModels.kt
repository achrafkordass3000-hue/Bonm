package com.example.ui.components.glass

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.example.R
import com.example.ui.ScreenState
import com.example.ui.theme.icons.AppIconRole

/**
 * Model representing a single item in the Liquid Glass Navigation Bar.
 */
data class LiquidGlassNavItem(
    val id: String,
    val title: String,
    @param:StringRes val titleRes: Int = 0,
    val iconRole: AppIconRole? = null,
    @param:DrawableRes val brandIconRes: Int? = null,
    val iconOpticalWidthScale: Float = 1f,
    val iconOpticalHeightScale: Float = 1f,
    val targetScreen: ScreenState
) {
    companion object {
        /**
         * The 5 core navigation items in the Bottom Bar:
         * 1. Home
         * 2. Directory (ActorStudio)
         * 3. Onlyhaven
         * 4. Kanime
         * 5. Settings
         *
         * Optical width/height scales calibrate the full-bleed custom brand vectors
         * (Onlyhaven 3:2 wide ratio and Kanime edge-to-edge 64x64) to match the
         * ~20dp optical glyph bounds of the Iconsax Home, Directory, and Settings icons.
         */
        val defaultNavItems = listOf(
            LiquidGlassNavItem(
                id = "home",
                title = "Home",
                titleRes = R.string.nav_home,
                iconRole = AppIconRole.HOME,
                iconOpticalWidthScale = 1.0f,
                iconOpticalHeightScale = 1.0f,
                targetScreen = ScreenState.Home
            ),
            LiquidGlassNavItem(
                id = "actor_studio",
                title = "Directory",
                titleRes = R.string.nav_directory,
                iconRole = AppIconRole.DIRECTORY,
                iconOpticalWidthScale = 1.0f,
                iconOpticalHeightScale = 1.0f,
                targetScreen = ScreenState.ActorStudio
            ),
            LiquidGlassNavItem(
                id = "onlyhaven",
                title = "Onlyhaven",
                titleRes = R.string.nav_onlyhaven,
                brandIconRes = R.drawable.ic_onlyhaven,
                iconOpticalWidthScale = 1.14f,
                iconOpticalHeightScale = 0.80f,
                targetScreen = ScreenState.Onlyhaven
            ),
            LiquidGlassNavItem(
                id = "kanime",
                title = "Kanime",
                titleRes = R.string.nav_kanime,
                brandIconRes = R.drawable.ic_kanime,
                iconOpticalWidthScale = 0.86f,
                iconOpticalHeightScale = 0.86f,
                targetScreen = ScreenState.Kanime
            ),
            LiquidGlassNavItem(
                id = "settings",
                title = "Settings",
                titleRes = R.string.nav_settings,
                iconRole = AppIconRole.SETTINGS,
                iconOpticalWidthScale = 1.0f,
                iconOpticalHeightScale = 1.0f,
                targetScreen = ScreenState.Settings
            )
        )
    }
}
