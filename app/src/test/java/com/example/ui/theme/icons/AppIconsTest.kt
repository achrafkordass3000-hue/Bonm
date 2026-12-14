package com.example.ui.theme.icons

import com.example.data.local.entity.SettingsEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class AppIconsTest {

    @Test
    fun `default settings iconStyle is OUTLINE`() {
        val defaultSettings = SettingsEntity()
        assertEquals("OUTLINE", defaultSettings.iconStyle)
        assertEquals(AppIconStyle.OUTLINE, AppIconStyle.fromName(defaultSettings.iconStyle))
    }

    @Test
    fun `fromName parses all styles case-insensitively and falls back to OUTLINE`() {
        assertEquals(AppIconStyle.OUTLINE, AppIconStyle.fromName("OUTLINE"))
        assertEquals(AppIconStyle.OUTLINE, AppIconStyle.fromName("outline"))
        assertEquals(AppIconStyle.BROKEN, AppIconStyle.fromName("broken"))
        assertEquals(AppIconStyle.OUTLINE, AppIconStyle.fromName("Solid"))
        assertEquals(AppIconStyle.OUTLINE, AppIconStyle.fromName(null))
        assertEquals(AppIconStyle.OUTLINE, AppIconStyle.fromName("invalid_style"))
    }

    @Test
    fun `resolve maps every role in every style without throwing`() {
        AppIconRole.entries.forEach { role ->
            AppIconStyle.entries.forEach { style ->
                val inactiveVector = AppIcons.resolve(role = role, style = style, isActive = false)
                val activeVector = AppIcons.resolve(role = role, style = style, isActive = true)
                assertNotNull("Inactive icon should exist for $role / $style", inactiveVector)
                assertNotNull("Active icon should exist for $role / $style", activeVector)
            }
        }
    }

    @Test
    fun `active icons resolve to SOLID variant even when OUTLINE or BROKEN is selected`() {
        val sampleActiveRoles = listOf(
            AppIconRole.HOME,
            AppIconRole.STUDIO,
            AppIconRole.VR,
            AppIconRole.HEART,
            AppIconRole.BOOKMARK,
            AppIconRole.NOTIFICATION,
            AppIconRole.SETTINGS,
            AppIconRole.PLAY
        )

        sampleActiveRoles.forEach { role ->
            val solidVector = AppIcons.resolve(role = role, style = AppIconStyle.SOLID, isActive = false)
            val activeFromOutline = AppIcons.resolve(role = role, style = AppIconStyle.OUTLINE, isActive = true)
            val activeFromBroken = AppIcons.resolve(role = role, style = AppIconStyle.BROKEN, isActive = true)
            val outlineInactive = AppIcons.resolve(role = role, style = AppIconStyle.OUTLINE, isActive = false)
            val brokenInactive = AppIcons.resolve(role = role, style = AppIconStyle.BROKEN, isActive = false)

            assertEquals("Active OUTLINE should match SOLID for $role", solidVector, activeFromOutline)
            assertEquals("Active BROKEN should match SOLID for $role", solidVector, activeFromBroken)
            assertNotEquals("Inactive OUTLINE and SOLID vectors should differ for $role", outlineInactive, solidVector)
            assertNotEquals("Inactive BROKEN and SOLID vectors should differ for $role", brokenInactive, solidVector)
            assertNotEquals("Inactive OUTLINE and BROKEN vectors should differ for $role", outlineInactive, brokenInactive)
        }
    }
}
