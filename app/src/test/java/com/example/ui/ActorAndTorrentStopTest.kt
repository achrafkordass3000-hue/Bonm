package com.example.ui

import com.example.ui.theme.icons.AppIconRole
import com.example.ui.theme.icons.AppIconStyle
import com.example.ui.theme.icons.AppIcons
import org.junit.Assert.assertNotNull
import org.junit.Test

class ActorAndTorrentStopTest {

    @Test
    fun stopIconRole_resolvesAcrossAllIconStyles() {
        assertNotNull(AppIcons.resolve(AppIconRole.STOP, AppIconStyle.OUTLINE, isActive = false))
        assertNotNull(AppIcons.resolve(AppIconRole.STOP, AppIconStyle.BROKEN, isActive = false))
        assertNotNull(AppIcons.resolve(AppIconRole.STOP, AppIconStyle.SOLID, isActive = true))
    }
}
