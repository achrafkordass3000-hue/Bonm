package com.example.ui.theme.icons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.github.yohannestz.iconsax_compose.iconsax.Iconsax

enum class AppIconStyle(val id: String, val label: String) {
    OUTLINE("OUTLINE", "Outline"),
    BROKEN("BROKEN", "Broken"),
    SOLID("SOLID", "Solid");

    companion object {
        fun fromName(raw: String?): AppIconStyle {
            val normalized = raw?.trim()
            if (normalized.equals("SOLID", ignoreCase = true)) return OUTLINE
            return entries.firstOrNull { it.id.equals(normalized, ignoreCase = true) } ?: OUTLINE
        }
    }
}

val LocalAppIconStyle = compositionLocalOf { AppIconStyle.OUTLINE }

enum class AppIconRole {
    HOME,
    DIRECTORY,
    ACTOR,
    STUDIO,
    SETTINGS,
    BOOKMARK,
    NOTIFICATION,
    SEARCH,
    SEARCH_OFF,
    SORT,
    SORT_ASC,
    SORT_DESC,
    HISTORY,
    ADD,
    ADD_CIRCLE,
    EDIT,
    DELETE,
    SAVE_CHECK,
    CHECK,
    CANCEL_CLOSE,
    BACK,
    CHEVRON_FORWARD,
    CHEVRON_DOWN,
    CHEVRON_UP,
    MENU,
    MORE_VERT,
    DRAG_HANDLE,
    PASTE,
    COPY,
    RESET,
    REFRESH,
    CALENDAR,
    BRUSH_ADJUST,
    SCROLL_TO_TOP,
    HEART,
    PLAY,
    PAUSE,
    STOP,
    REWIND_10,
    FORWARD_10,
    FULLSCREEN,
    FULLSCREEN_EXIT,
    PIP,
    EXTERNAL_PLAYER,
    CAPTIONS,
    VR,
    VR_GYRO,
    VR_RECENTER,
    VOLUME_UP,
    VOLUME_MUTE,
    BRIGHTNESS,
    MAGNET,
    URL_LINK,
    QUALITY_HD,
    QUALITY_4K,
    MOVIE,
    VIDEO_LIBRARY,
    VIDEOCAM,
    IMAGE,
    GALLERY,
    CAROUSEL,
    USER_GROUP,
    VERIFIED,
    CHAT,
    ROOM_GRID,
    STAR,
    LANGUAGE_WEB,
    INFO,
    WARNING,
    ERROR,
    VISIBILITY,
    VISIBILITY_OFF,
    LOCK,
    LOCK_OPEN,
    KEY,
    BACKSPACE,
    DARK_MODE,
    LIGHT_MODE,
    OLED_MODE,
    OPACITY,
    BLUR,
    TUNE,
    SETTINGS_DISPLAY,
    SETTINGS_PRIVACY,
    SETTINGS_CAPTIONS,
    SUBTITLE_CAT,
    TRANSLATE,
    SETTINGS_INTEGRATIONS,
    SETTINGS_FILTER,
    SETTINGS_BACKUP,
    SETTINGS_SAMPLE_DATA,
    SETTINGS_CATALOGUES,
    CLOUD_DONE,
    CLOUD_UPLOAD,
    CLOUD_DOWNLOAD,
    CLOUD_SYNC,
    CLOUD_CROSS,
    NO_SIGNAL,
    UPLOAD,
    DOWNLOAD,
    DOWNLOAD_ARROW,
    DOWNLOAD_LIST,
    FILE_DOWNLOAD,
    FILE_UPLOAD,
    COMPRESS,
    OPEN_IN_NEW,
    CHECK_CIRCLE,
    CHECK_BOX,
    MULTI_SELECT,
    STORAGE,
    PAW,
    BOOK_OPEN
}

object AppIcons {

    @Composable
    fun get(role: AppIconRole, isActive: Boolean = false): ImageVector {
        return resolve(role = role, style = LocalAppIconStyle.current, isActive = isActive)
    }

    fun resolve(
        role: AppIconRole,
        style: AppIconStyle,
        isActive: Boolean = false
    ): ImageVector {
        val effectiveStyle = if (isActive || style == AppIconStyle.SOLID) {
            AppIconStyle.SOLID
        } else {
            style
        }

        return when (role) {
            AppIconRole.HOME -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.HomeTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.HomeTwo
                AppIconStyle.SOLID -> Iconsax.Bold.HomeTwo
            }
            AppIconRole.DIRECTORY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ElementFour
                AppIconStyle.BROKEN -> Iconsax.Broken.ElementFour
                AppIconStyle.SOLID -> Iconsax.Bold.ElementFour
            }
            AppIconRole.ACTOR -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.User
                AppIconStyle.BROKEN -> Iconsax.Broken.User
                AppIconStyle.SOLID -> Iconsax.Bold.User
            }
            AppIconRole.STUDIO -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Video
                AppIconStyle.BROKEN -> Iconsax.Broken.Video
                AppIconStyle.SOLID -> Iconsax.Bold.Video
            }
            AppIconRole.SETTINGS -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.SettingTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.SettingTwo
                AppIconStyle.SOLID -> Iconsax.Bold.SettingTwo
            }
            AppIconRole.BOOKMARK -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Archive
                AppIconStyle.BROKEN -> Iconsax.Broken.Archive
                AppIconStyle.SOLID -> Iconsax.Bold.Archive
            }
            AppIconRole.NOTIFICATION -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.NotificationBing
                AppIconStyle.BROKEN -> Iconsax.Broken.NotificationBing
                AppIconStyle.SOLID -> Iconsax.Bold.NotificationBing
            }
            AppIconRole.SEARCH -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.SearchNormalOne
                AppIconStyle.BROKEN -> Iconsax.Broken.SearchNormalOne
                AppIconStyle.SOLID -> Iconsax.Bold.SearchNormalOne
            }
            AppIconRole.SEARCH_OFF -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.SearchStatus
                AppIconStyle.BROKEN -> Iconsax.Broken.SearchStatus
                AppIconStyle.SOLID -> Iconsax.Bold.SearchStatus
            }
            AppIconRole.SORT -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Sort
                AppIconStyle.BROKEN -> Iconsax.Broken.Sort
                AppIconStyle.SOLID -> Iconsax.Bold.Sort
            }
            AppIconRole.SORT_ASC -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ArrowUp
                AppIconStyle.BROKEN -> Iconsax.Broken.ArrowUp
                AppIconStyle.SOLID -> Iconsax.Bold.ArrowUp
            }
            AppIconRole.SORT_DESC -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ArrowDown
                AppIconStyle.BROKEN -> Iconsax.Broken.ArrowDown
                AppIconStyle.SOLID -> Iconsax.Bold.ArrowDown
            }
            AppIconRole.HISTORY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> HistoryClockOutlineIcon
                AppIconStyle.BROKEN -> HistoryClockBrokenIcon
                AppIconStyle.SOLID -> HistoryClockSolidIcon
            }
            AppIconRole.ADD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> BalancedAddOutlineIcon
                AppIconStyle.BROKEN -> BalancedAddBrokenIcon
                AppIconStyle.SOLID -> BalancedAddSolidIcon
            }
            AppIconRole.ADD_CIRCLE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.AddCircle
                AppIconStyle.BROKEN -> Iconsax.Broken.AddCircle
                AppIconStyle.SOLID -> Iconsax.Bold.AddCircle
            }
            AppIconRole.EDIT -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.EditTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.EditTwo
                AppIconStyle.SOLID -> Iconsax.Bold.EditTwo
            }
            AppIconRole.DELETE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Trash
                AppIconStyle.BROKEN -> Iconsax.Broken.Trash
                AppIconStyle.SOLID -> Iconsax.Bold.Trash
            }
            AppIconRole.SAVE_CHECK -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.TickCircle
                AppIconStyle.BROKEN -> Iconsax.Broken.TickCircle
                AppIconStyle.SOLID -> Iconsax.Bold.TickCircle
            }
            AppIconRole.CHECK -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> BareCheckOutlineIcon
                AppIconStyle.BROKEN -> BareCheckBrokenIcon
                AppIconStyle.SOLID -> BareCheckSolidIcon
            }
            AppIconRole.CANCEL_CLOSE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.CloseCircle
                AppIconStyle.BROKEN -> Iconsax.Broken.CloseCircle
                AppIconStyle.SOLID -> Iconsax.Bold.CloseCircle
            }
            AppIconRole.BACK -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ArrowLeft
                AppIconStyle.BROKEN -> Iconsax.Broken.ArrowLeft
                AppIconStyle.SOLID -> Iconsax.Bold.ArrowLeft
            }
            AppIconRole.CHEVRON_FORWARD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ArrowRightTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.ArrowRightTwo
                AppIconStyle.SOLID -> Iconsax.Bold.ArrowRightTwo
            }
            AppIconRole.CHEVRON_DOWN -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ArrowDownTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.ArrowDownTwo
                AppIconStyle.SOLID -> Iconsax.Bold.ArrowDownTwo
            }
            AppIconRole.CHEVRON_UP -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ArrowUpTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.ArrowUpTwo
                AppIconStyle.SOLID -> Iconsax.Bold.ArrowUpTwo
            }
            AppIconRole.MENU -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.HamburgerMenu
                AppIconStyle.BROKEN -> Iconsax.Broken.HamburgerMenu
                AppIconStyle.SOLID -> Iconsax.Bold.HamburgerMenu
            }
            AppIconRole.MORE_VERT -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.More
                AppIconStyle.BROKEN -> Iconsax.Broken.More
                AppIconStyle.SOLID -> Iconsax.Bold.More
            }
            AppIconRole.DRAG_HANDLE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Menu
                AppIconStyle.BROKEN -> Iconsax.Broken.Menu
                AppIconStyle.SOLID -> Iconsax.Bold.Menu
            }
            AppIconRole.PASTE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ClipboardText
                AppIconStyle.BROKEN -> Iconsax.Broken.ClipboardText
                AppIconStyle.SOLID -> Iconsax.Bold.ClipboardText
            }
            AppIconRole.COPY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Copy
                AppIconStyle.BROKEN -> Iconsax.Broken.Copy
                AppIconStyle.SOLID -> Iconsax.Bold.Copy
            }
            AppIconRole.RESET -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.RotateLeft
                AppIconStyle.BROKEN -> Iconsax.Broken.RotateLeft
                AppIconStyle.SOLID -> Iconsax.Bold.RotateLeft
            }
            AppIconRole.REFRESH -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Refresh
                AppIconStyle.BROKEN -> Iconsax.Broken.Refresh
                AppIconStyle.SOLID -> Iconsax.Bold.Refresh
            }
            AppIconRole.CALENDAR -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Calendar
                AppIconStyle.BROKEN -> Iconsax.Broken.Calendar
                AppIconStyle.SOLID -> Iconsax.Bold.Calendar
            }
            AppIconRole.BRUSH_ADJUST -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.BrushTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.BrushTwo
                AppIconStyle.SOLID -> Iconsax.Bold.BrushTwo
            }
            AppIconRole.SCROLL_TO_TOP -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ArrowUp
                AppIconStyle.BROKEN -> Iconsax.Broken.ArrowUp
                AppIconStyle.SOLID -> Iconsax.Bold.ArrowUp
            }
            AppIconRole.HEART -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Heart
                AppIconStyle.BROKEN -> Iconsax.Broken.Heart
                AppIconStyle.SOLID -> Iconsax.Bold.Heart
            }
            AppIconRole.PLAY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Play
                AppIconStyle.BROKEN -> Iconsax.Broken.Play
                AppIconStyle.SOLID -> Iconsax.Bold.Play
            }
            AppIconRole.PAUSE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Pause
                AppIconStyle.BROKEN -> Iconsax.Broken.Pause
                AppIconStyle.SOLID -> Iconsax.Outline.Pause
            }
            AppIconRole.STOP -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Stop
                AppIconStyle.BROKEN -> Iconsax.Broken.Stop
                AppIconStyle.SOLID -> Iconsax.Bold.Stop
            }
            AppIconRole.REWIND_10 -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.BackwardTenSeconds
                AppIconStyle.BROKEN -> Iconsax.Broken.BackwardTenSeconds
                AppIconStyle.SOLID -> Iconsax.Bold.BackwardTenSeconds
            }
            AppIconRole.FORWARD_10 -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ForwardTenSeconds
                AppIconStyle.BROKEN -> Iconsax.Broken.ForwardTenSeconds
                AppIconStyle.SOLID -> Iconsax.Bold.ForwardTenSeconds
            }
            AppIconRole.FULLSCREEN -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.MaximizeFour
                AppIconStyle.BROKEN -> Iconsax.Broken.MaximizeFour
                AppIconStyle.SOLID -> Iconsax.Bold.MaximizeFour
            }
            AppIconRole.FULLSCREEN_EXIT -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.MaximizeTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.MaximizeTwo
                AppIconStyle.SOLID -> Iconsax.Bold.MaximizeTwo
            }
            AppIconRole.PIP -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Screenmirroring
                AppIconStyle.BROKEN -> Iconsax.Broken.Screenmirroring
                AppIconStyle.SOLID -> Iconsax.Bold.Screenmirroring
            }
            AppIconRole.EXTERNAL_PLAYER -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ExportSquare
                AppIconStyle.BROKEN -> Iconsax.Broken.ExportSquare
                AppIconStyle.SOLID -> Iconsax.Bold.ExportSquare
            }
            AppIconRole.CAPTIONS -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Subtitle
                AppIconStyle.BROKEN -> Iconsax.Broken.Subtitle
                AppIconStyle.SOLID -> Iconsax.Bold.Subtitle
            }
            AppIconRole.VR -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> VrHeadsetOutlineIcon
                AppIconStyle.BROKEN -> VrHeadsetBrokenIcon
                AppIconStyle.SOLID -> VrHeadsetSolidIcon
            }
            AppIconRole.VR_GYRO -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Radar
                AppIconStyle.BROKEN -> Iconsax.Broken.Radar
                AppIconStyle.SOLID -> Iconsax.Bold.Radar
            }
            AppIconRole.VR_RECENTER -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Gps
                AppIconStyle.BROKEN -> Iconsax.Broken.Gps
                AppIconStyle.SOLID -> Iconsax.Bold.Gps
            }
            AppIconRole.VOLUME_UP -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> HollowVolumeUpOutlineIcon
                AppIconStyle.BROKEN -> HollowVolumeUpBrokenIcon
                AppIconStyle.SOLID -> Iconsax.Bold.VolumeHigh
            }
            AppIconRole.VOLUME_MUTE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.VolumeSlash
                AppIconStyle.BROKEN -> Iconsax.Broken.VolumeSlash
                AppIconStyle.SOLID -> Iconsax.Bold.VolumeSlash
            }
            AppIconRole.BRIGHTNESS -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.SunOne
                AppIconStyle.BROKEN -> Iconsax.Broken.SunOne
                AppIconStyle.SOLID -> Iconsax.Bold.SunOne
            }
            AppIconRole.MAGNET -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Flash
                AppIconStyle.BROKEN -> Iconsax.Broken.Flash
                AppIconStyle.SOLID -> Iconsax.Bold.Flash
            }
            AppIconRole.URL_LINK -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Link
                AppIconStyle.BROKEN -> Iconsax.Broken.Link
                AppIconStyle.SOLID -> Iconsax.Bold.Link
            }
            AppIconRole.QUALITY_HD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Video
                AppIconStyle.BROKEN -> Iconsax.Broken.Video
                AppIconStyle.SOLID -> Iconsax.Bold.Video
            }
            AppIconRole.QUALITY_4K -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.CrownOne
                AppIconStyle.BROKEN -> Iconsax.Broken.CrownOne
                AppIconStyle.SOLID -> Iconsax.Bold.CrownOne
            }
            AppIconRole.MOVIE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.VideoVertical
                AppIconStyle.BROKEN -> Iconsax.Broken.VideoVertical
                AppIconStyle.SOLID -> Iconsax.Bold.VideoVertical
            }
            AppIconRole.VIDEO_LIBRARY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.VideoSquare
                AppIconStyle.BROKEN -> Iconsax.Broken.VideoSquare
                AppIconStyle.SOLID -> Iconsax.Bold.VideoSquare
            }
            AppIconRole.VIDEOCAM -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.VideoPlay
                AppIconStyle.BROKEN -> Iconsax.Broken.VideoPlay
                AppIconStyle.SOLID -> Iconsax.Bold.VideoPlay
            }
            AppIconRole.IMAGE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Image
                AppIconStyle.BROKEN -> Iconsax.Broken.Image
                AppIconStyle.SOLID -> Iconsax.Bold.Image
            }
            AppIconRole.GALLERY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Gallery
                AppIconStyle.BROKEN -> Iconsax.Broken.Gallery
                AppIconStyle.SOLID -> Iconsax.Bold.Gallery
            }
            AppIconRole.CAROUSEL -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> InstagramLayersOutlineIcon
                AppIconStyle.BROKEN -> InstagramLayersBrokenIcon
                AppIconStyle.SOLID -> InstagramLayersSolidIcon
            }
            AppIconRole.USER_GROUP -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.People
                AppIconStyle.BROKEN -> Iconsax.Broken.People
                AppIconStyle.SOLID -> Iconsax.Bold.People
            }
            AppIconRole.VERIFIED -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Verify
                AppIconStyle.BROKEN -> Iconsax.Broken.Verify
                AppIconStyle.SOLID -> Iconsax.Bold.Verify
            }
            AppIconRole.CHAT -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Message
                AppIconStyle.BROKEN -> Iconsax.Broken.Message
                AppIconStyle.SOLID -> Iconsax.Bold.Message
            }
            AppIconRole.ROOM_GRID -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ElementFour
                AppIconStyle.BROKEN -> Iconsax.Broken.ElementFour
                AppIconStyle.SOLID -> Iconsax.Bold.ElementFour
            }
            AppIconRole.STAR -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.StarOne
                AppIconStyle.BROKEN -> Iconsax.Broken.StarOne
                AppIconStyle.SOLID -> Iconsax.Bold.StarOne
            }
            AppIconRole.LANGUAGE_WEB -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Global
                AppIconStyle.BROKEN -> Iconsax.Broken.Global
                AppIconStyle.SOLID -> Iconsax.Bold.Global
            }
            AppIconRole.INFO -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.InfoCircle
                AppIconStyle.BROKEN -> Iconsax.Broken.InfoCircle
                AppIconStyle.SOLID -> Iconsax.Bold.InfoCircle
            }
            AppIconRole.WARNING -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.WarningTwo
                AppIconStyle.BROKEN -> Iconsax.Broken.WarningTwo
                AppIconStyle.SOLID -> Iconsax.Bold.WarningTwo
            }
            AppIconRole.ERROR -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Danger
                AppIconStyle.BROKEN -> Iconsax.Broken.Danger
                AppIconStyle.SOLID -> Iconsax.Bold.Danger
            }
            AppIconRole.VISIBILITY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Eye
                AppIconStyle.BROKEN -> Iconsax.Broken.Eye
                AppIconStyle.SOLID -> Iconsax.Bold.Eye
            }
            AppIconRole.VISIBILITY_OFF -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.EyeSlash
                AppIconStyle.BROKEN -> Iconsax.Broken.EyeSlash
                AppIconStyle.SOLID -> Iconsax.Bold.EyeSlash
            }
            AppIconRole.LOCK -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Lock
                AppIconStyle.BROKEN -> Iconsax.Broken.Lock
                AppIconStyle.SOLID -> Iconsax.Bold.Lock
            }
            AppIconRole.LOCK_OPEN -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Unlock
                AppIconStyle.BROKEN -> Iconsax.Broken.Unlock
                AppIconStyle.SOLID -> Iconsax.Bold.Unlock
            }
            AppIconRole.KEY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Key
                AppIconStyle.BROKEN -> Iconsax.Broken.Key
                AppIconStyle.SOLID -> Iconsax.Bold.Key
            }
            AppIconRole.BACKSPACE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.BackSquare
                AppIconStyle.BROKEN -> Iconsax.Broken.BackSquare
                AppIconStyle.SOLID -> Iconsax.Bold.BackSquare
            }
            AppIconRole.DARK_MODE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Moon
                AppIconStyle.BROKEN -> Iconsax.Broken.Moon
                AppIconStyle.SOLID -> Iconsax.Bold.Moon
            }
            AppIconRole.LIGHT_MODE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.SunOne
                AppIconStyle.BROKEN -> Iconsax.Broken.SunOne
                AppIconStyle.SOLID -> Iconsax.Bold.SunOne
            }
            AppIconRole.OLED_MODE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.SunFog
                AppIconStyle.BROKEN -> Iconsax.Broken.SunFog
                AppIconStyle.SOLID -> Iconsax.Bold.SunFog
            }
            AppIconRole.OPACITY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Drop
                AppIconStyle.BROKEN -> Iconsax.Broken.Drop
                AppIconStyle.SOLID -> Iconsax.Bold.Drop
            }
            AppIconRole.BLUR -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Blur
                AppIconStyle.BROKEN -> Iconsax.Broken.Blur
                AppIconStyle.SOLID -> Iconsax.Bold.Blur
            }
            AppIconRole.TUNE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.SettingFour
                AppIconStyle.BROKEN -> Iconsax.Broken.SettingFour
                AppIconStyle.SOLID -> Iconsax.Bold.SettingFour
            }
            AppIconRole.SETTINGS_DISPLAY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Colorfilter
                AppIconStyle.BROKEN -> Iconsax.Broken.Colorfilter
                AppIconStyle.SOLID -> Iconsax.Bold.Colorfilter
            }
            AppIconRole.SETTINGS_PRIVACY -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ShieldSecurity
                AppIconStyle.BROKEN -> Iconsax.Broken.ShieldSecurity
                AppIconStyle.SOLID -> Iconsax.Bold.ShieldSecurity
            }
            AppIconRole.SETTINGS_CAPTIONS -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Subtitle
                AppIconStyle.BROKEN -> Iconsax.Broken.Subtitle
                AppIconStyle.SOLID -> Iconsax.Bold.Subtitle
            }
            AppIconRole.SUBTITLE_CAT -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Global
                AppIconStyle.BROKEN -> Iconsax.Broken.Global
                AppIconStyle.SOLID -> Iconsax.Bold.Global
            }
            AppIconRole.TRANSLATE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Linear.Translate
                AppIconStyle.BROKEN -> Iconsax.Broken.Translate
                AppIconStyle.SOLID -> Iconsax.Bold.Translate
            }
            AppIconRole.SETTINGS_INTEGRATIONS -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.CpuSetting
                AppIconStyle.BROKEN -> Iconsax.Broken.CpuSetting
                AppIconStyle.SOLID -> Iconsax.Bold.CpuSetting
            }
            AppIconRole.SETTINGS_FILTER -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Filter
                AppIconStyle.BROKEN -> Iconsax.Broken.Filter
                AppIconStyle.SOLID -> Iconsax.Bold.Filter
            }
            AppIconRole.SETTINGS_BACKUP -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.FolderCloud
                AppIconStyle.BROKEN -> Iconsax.Broken.FolderCloud
                AppIconStyle.SOLID -> Iconsax.Bold.FolderCloud
            }
            AppIconRole.SETTINGS_SAMPLE_DATA -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Data
                AppIconStyle.BROKEN -> Iconsax.Broken.Data
                AppIconStyle.SOLID -> Iconsax.Bold.Data
            }
            AppIconRole.SETTINGS_CATALOGUES -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Layer
                AppIconStyle.BROKEN -> Iconsax.Broken.Layer
                AppIconStyle.SOLID -> Iconsax.Bold.Layer
            }
            AppIconRole.CLOUD_DONE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.CloudPlus
                AppIconStyle.BROKEN -> Iconsax.Broken.CloudPlus
                AppIconStyle.SOLID -> Iconsax.Bold.CloudPlus
            }
            AppIconRole.CLOUD_UPLOAD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.CloudAdd
                AppIconStyle.BROKEN -> Iconsax.Broken.CloudAdd
                AppIconStyle.SOLID -> Iconsax.Bold.CloudAdd
            }
            AppIconRole.CLOUD_DOWNLOAD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.CloudConnection
                AppIconStyle.BROKEN -> Iconsax.Broken.CloudConnection
                AppIconStyle.SOLID -> Iconsax.Bold.CloudConnection
            }
            AppIconRole.CLOUD_SYNC -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.CloudChange
                AppIconStyle.BROKEN -> Iconsax.Broken.CloudChange
                AppIconStyle.SOLID -> Iconsax.Bold.CloudChange
            }
            AppIconRole.CLOUD_CROSS -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.CloudCross
                AppIconStyle.BROKEN -> Iconsax.Broken.CloudCross
                AppIconStyle.SOLID -> Iconsax.Bold.CloudCross
            }
            AppIconRole.NO_SIGNAL -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> NoSignalOutlineIcon
                AppIconStyle.BROKEN -> NoSignalBrokenIcon
                AppIconStyle.SOLID -> NoSignalSolidIcon
            }
            AppIconRole.UPLOAD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ExportCurve
                AppIconStyle.BROKEN -> Iconsax.Broken.ExportCurve
                AppIconStyle.SOLID -> Iconsax.Bold.ExportCurve
            }
            AppIconRole.DOWNLOAD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ImportCurve
                AppIconStyle.BROKEN -> Iconsax.Broken.ImportCurve
                AppIconStyle.SOLID -> Iconsax.Bold.ImportCurve
            }
            AppIconRole.DOWNLOAD_ARROW -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Receive
                AppIconStyle.BROKEN -> Iconsax.Broken.Receive
                AppIconStyle.SOLID -> Iconsax.Bold.Receive
            }
            AppIconRole.DOWNLOAD_LIST -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> DownloadListOutlineIcon
                AppIconStyle.BROKEN -> DownloadListBrokenIcon
                AppIconStyle.SOLID -> DownloadListSolidIcon
            }
            AppIconRole.FILE_DOWNLOAD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.DocumentDownload
                AppIconStyle.BROKEN -> Iconsax.Broken.DocumentDownload
                AppIconStyle.SOLID -> Iconsax.Bold.DocumentDownload
            }
            AppIconRole.FILE_UPLOAD -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.DocumentUpload
                AppIconStyle.BROKEN -> Iconsax.Broken.DocumentUpload
                AppIconStyle.SOLID -> Iconsax.Bold.DocumentUpload
            }
            AppIconRole.COMPRESS -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ArchiveBox
                AppIconStyle.BROKEN -> Iconsax.Broken.ArchiveBox
                AppIconStyle.SOLID -> Iconsax.Bold.ArchiveBox
            }
            AppIconRole.OPEN_IN_NEW -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ExportSquare
                AppIconStyle.BROKEN -> Iconsax.Broken.ExportSquare
                AppIconStyle.SOLID -> Iconsax.Bold.ExportSquare
            }
            AppIconRole.CHECK_CIRCLE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.TickCircle
                AppIconStyle.BROKEN -> Iconsax.Broken.TickCircle
                AppIconStyle.SOLID -> Iconsax.Bold.TickCircle
            }
            AppIconRole.CHECK_BOX -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.TickSquare
                AppIconStyle.BROKEN -> Iconsax.Broken.TickSquare
                AppIconStyle.SOLID -> Iconsax.Bold.TickSquare
            }
            AppIconRole.MULTI_SELECT -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.TaskSquare
                AppIconStyle.BROKEN -> Iconsax.Broken.TaskSquare
                AppIconStyle.SOLID -> Iconsax.Bold.TaskSquare
            }
            AppIconRole.STORAGE -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.ExternalDrive
                AppIconStyle.BROKEN -> Iconsax.Broken.ExternalDrive
                AppIconStyle.SOLID -> Iconsax.Bold.ExternalDrive
            }
            AppIconRole.PAW -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Pet
                AppIconStyle.BROKEN -> Iconsax.Broken.Pet
                AppIconStyle.SOLID -> Iconsax.Bold.Pet
            }
            AppIconRole.BOOK_OPEN -> when (effectiveStyle) {
                AppIconStyle.OUTLINE -> Iconsax.Outline.Book
                AppIconStyle.BROKEN -> Iconsax.Broken.Book
                AppIconStyle.SOLID -> Iconsax.Bold.Book
            }
        }
    }
}

@Composable
fun appIcon(role: AppIconRole, isActive: Boolean = false): ImageVector {
    return AppIcons.get(role = role, isActive = isActive)
}

/**
 * Optically balanced 24x24 Iconsax-style Add (+) icons.
 * Standard Iconsax.Outline.Add spans only 6..18 (12dp) inside a 24dp viewport,
 * which appears visually smaller next to Sort (3..21 = 18dp) and Search (2..22 = 20dp).
 * Spanning 4.0..20.0 (16dp) with matching stroke weight aligns its visual presence across all headers.
 */
private val BalancedAddOutlineIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BalancedAddOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            moveTo(12f, 4f)
            lineTo(12f, 20f)
        }
    }.build()
}

private val BalancedAddBrokenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BalancedAddBroken",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4f, 12f)
            lineTo(8.5f, 12f)
            moveTo(12f, 12f)
            lineTo(20f, 12f)
            moveTo(12f, 4f)
            lineTo(12f, 20f)
        }
    }.build()
}

private val BalancedAddSolidIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BalancedAddSolid",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            moveTo(12f, 4f)
            lineTo(12f, 20f)
        }
    }.build()
}

private val HistoryClockOutlineIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HistoryClockOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Counter-clockwise arc around 12,12 (r = 8.5)
            moveTo(3.8f, 9.5f)
            curveTo(4.9f, 5.9f, 8.2f, 3.5f, 12f, 3.5f)
            curveTo(16.7f, 3.5f, 20.5f, 7.3f, 20.5f, 12f)
            curveTo(20.5f, 16.7f, 16.7f, 20.5f, 12f, 20.5f)
            curveTo(7.9f, 20.5f, 4.4f, 17.6f, 3.65f, 13.7f)
            // Counter-clockwise arrow head at top-left
            moveTo(3.4f, 5.8f)
            lineTo(3.6f, 9.8f)
            lineTo(7.6f, 9.4f)
            // Clock hands
            moveTo(12f, 7.8f)
            lineTo(12f, 12.2f)
            lineTo(15.2f, 14.1f)
        }
    }.build()
}

private val HistoryClockBrokenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HistoryClockBroken",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(3.8f, 9.5f)
            curveTo(4.9f, 5.9f, 8.2f, 3.5f, 12f, 3.5f)
            curveTo(16.7f, 3.5f, 20.5f, 7.3f, 20.5f, 12f)
            moveTo(19.6f, 15.8f)
            curveTo(18.2f, 18.6f, 15.3f, 20.5f, 12f, 20.5f)
            curveTo(7.9f, 20.5f, 4.4f, 17.6f, 3.65f, 13.7f)
            moveTo(3.4f, 5.8f)
            lineTo(3.6f, 9.8f)
            lineTo(7.6f, 9.4f)
            moveTo(12f, 7.8f)
            lineTo(12f, 12.2f)
            lineTo(15.2f, 14.1f)
        }
    }.build()
}

private val HistoryClockSolidIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HistoryClockSolid",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(3.8f, 9.5f)
            curveTo(4.9f, 5.9f, 8.2f, 3.5f, 12f, 3.5f)
            curveTo(16.7f, 3.5f, 20.5f, 7.3f, 20.5f, 12f)
            curveTo(20.5f, 16.7f, 16.7f, 20.5f, 12f, 20.5f)
            curveTo(7.9f, 20.5f, 4.4f, 17.6f, 3.65f, 13.7f)
            moveTo(3.4f, 5.8f)
            lineTo(3.6f, 9.8f)
            lineTo(7.6f, 9.4f)
            moveTo(12f, 7.8f)
            lineTo(12f, 12.2f)
            lineTo(15.2f, 14.1f)
        }
    }.build()
}

private val HollowVolumeUpOutlineIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HollowVolumeUpOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(2f, 10f)
            verticalLineTo(14f)
            curveTo(2f, 16f, 3f, 17f, 5f, 17f)
            horizontalLineTo(6.43f)
            curveTo(6.8f, 17f, 7.17f, 17.11f, 7.49f, 17.3f)
            lineTo(10.41f, 19.13f)
            curveTo(12.93f, 20.71f, 15f, 19.56f, 15f, 16.59f)
            verticalLineTo(7.41f)
            curveTo(15f, 4.43f, 12.93f, 3.29f, 10.41f, 4.87f)
            lineTo(7.49f, 6.7f)
            curveTo(7.17f, 6.89f, 6.8f, 7f, 6.43f, 7f)
            horizontalLineTo(5f)
            curveTo(3f, 7f, 2f, 8f, 2f, 10f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(18f, 8.2f)
            curveTo(19.6f, 10.35f, 19.6f, 13.65f, 18f, 15.8f)
            moveTo(20.6f, 6f)
            curveTo(22.9f, 9.5f, 22.9f, 14.5f, 20.6f, 18f)
        }
    }.build()
}

private val HollowVolumeUpBrokenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "HollowVolumeUpBroken",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(2f, 13.8f)
            verticalLineTo(14f)
            curveTo(2f, 16f, 3f, 17f, 5f, 17f)
            horizontalLineTo(6.43f)
            curveTo(6.8f, 17f, 7.17f, 17.11f, 7.49f, 17.3f)
            lineTo(10.41f, 19.13f)
            curveTo(12.93f, 20.71f, 15f, 19.56f, 15f, 16.59f)
            verticalLineTo(7.41f)
            curveTo(15f, 4.43f, 12.93f, 3.29f, 10.41f, 4.87f)
            lineTo(7.49f, 6.7f)
            curveTo(7.17f, 6.89f, 6.8f, 7f, 6.43f, 7f)
            horizontalLineTo(5f)
            curveTo(3f, 7f, 2f, 8f, 2f, 10f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(18f, 8.2f)
            curveTo(19.6f, 10.35f, 19.6f, 13.65f, 18f, 15.8f)
            moveTo(20.6f, 6f)
            curveTo(21.45f, 7.3f, 21.95f, 8.85f, 22.12f, 10.4f)
            moveTo(21.95f, 14.3f)
            curveTo(21.7f, 15.65f, 21.25f, 16.95f, 20.6f, 18f)
        }
    }.build()
}

private val VrHeadsetOutlineIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "VrHeadsetOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Outer VR visor frame with curved nose bridge notch
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6f, 6.5f)
            horizontalLineTo(18f)
            curveTo(20.2f, 6.5f, 21.5f, 7.8f, 21.5f, 10f)
            verticalLineTo(14.5f)
            curveTo(21.5f, 16.7f, 20.2f, 18f, 18f, 18f)
            horizontalLineTo(15.2f)
            curveTo(14.3f, 18f, 13.7f, 17.5f, 13.2f, 16.4f)
            curveTo(12.8f, 15.5f, 12.45f, 15.1f, 12f, 15.1f)
            curveTo(11.55f, 15.1f, 11.2f, 15.5f, 10.8f, 16.4f)
            curveTo(10.3f, 17.5f, 9.7f, 18f, 8.8f, 18f)
            horizontalLineTo(6f)
            curveTo(3.8f, 18f, 2.5f, 16.7f, 2.5f, 14.5f)
            verticalLineTo(10f)
            curveTo(2.5f, 7.8f, 3.8f, 6.5f, 6f, 6.5f)
            close()
        }
        // Subtle dual lens rings inside visor
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.55f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.75f, 12.25f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 9.75f, 12.25f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 5.75f, 12.25f)
            close()
            moveTo(14.25f, 12.25f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 18.25f, 12.25f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.25f, 12.25f)
            close()
        }
        // Side strap lugs
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(1.2f, 11f)
            verticalLineTo(13.5f)
            moveTo(22.8f, 11f)
            verticalLineTo(13.5f)
        }
    }.build()
}

private val VrHeadsetBrokenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "VrHeadsetBroken",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(10.5f, 6.5f)
            horizontalLineTo(18f)
            curveTo(20.2f, 6.5f, 21.5f, 7.8f, 21.5f, 10f)
            verticalLineTo(14.5f)
            curveTo(21.5f, 16.7f, 20.2f, 18f, 18f, 18f)
            horizontalLineTo(15.2f)
            curveTo(14.3f, 18f, 13.7f, 17.5f, 13.2f, 16.4f)
            curveTo(12.8f, 15.5f, 12.45f, 15.1f, 12f, 15.1f)
            curveTo(11.55f, 15.1f, 11.2f, 15.5f, 10.8f, 16.4f)
            curveTo(10.3f, 17.5f, 9.7f, 18f, 8.8f, 18f)
            horizontalLineTo(6f)
            curveTo(3.8f, 18f, 2.5f, 16.7f, 2.5f, 14.5f)
            verticalLineTo(10f)
            curveTo(2.5f, 7.8f, 3.8f, 6.5f, 6f, 6.5f)
            horizontalLineTo(7f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.55f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.75f, 12.25f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 9.75f, 12.25f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 5.75f, 12.25f)
            close()
            moveTo(14.25f, 12.25f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 18.25f, 12.25f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 14.25f, 12.25f)
            close()
        }
    }.build()
}

private val VrHeadsetSolidIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "VrHeadsetSolid",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
        ) {
            // Outer solid visor shell
            moveTo(6f, 6.5f)
            horizontalLineTo(18f)
            curveTo(20.2f, 6.5f, 21.5f, 7.8f, 21.5f, 10f)
            verticalLineTo(14.5f)
            curveTo(21.5f, 16.7f, 20.2f, 18f, 18f, 18f)
            horizontalLineTo(15.2f)
            curveTo(14.3f, 18f, 13.7f, 17.5f, 13.2f, 16.4f)
            curveTo(12.8f, 15.5f, 12.45f, 15.1f, 12f, 15.1f)
            curveTo(11.55f, 15.1f, 11.2f, 15.5f, 10.8f, 16.4f)
            curveTo(10.3f, 17.5f, 9.7f, 18f, 8.8f, 18f)
            horizontalLineTo(6f)
            curveTo(3.8f, 18f, 2.5f, 16.7f, 2.5f, 14.5f)
            verticalLineTo(10f)
            curveTo(2.5f, 7.8f, 3.8f, 6.5f, 6f, 6.5f)
            close()
            // Cutout left eye lens
            moveTo(5.65f, 12.25f)
            arcTo(2.1f, 2.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 9.85f, 12.25f)
            arcTo(2.1f, 2.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 5.65f, 12.25f)
            close()
            // Cutout right eye lens
            moveTo(14.15f, 12.25f)
            arcTo(2.1f, 2.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 18.35f, 12.25f)
            arcTo(2.1f, 2.1f, 0f, isMoreThanHalf = false, isPositiveArc = false, 14.15f, 12.25f)
            close()
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round
        ) {
            moveTo(1.2f, 11f)
            verticalLineTo(13.5f)
            moveTo(22.8f, 11f)
            verticalLineTo(13.5f)
        }
    }.build()
}

private val InstagramLayersOutlineIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "InstagramLayersOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Front rounded square
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6.5f, 3f)
            horizontalLineTo(14.5f)
            curveTo(16.43f, 3f, 17.5f, 4.07f, 17.5f, 6f)
            verticalLineTo(14f)
            curveTo(17.5f, 15.93f, 16.43f, 17f, 14.5f, 17f)
            horizontalLineTo(6.5f)
            curveTo(4.57f, 17f, 3.5f, 15.93f, 3.5f, 14f)
            verticalLineTo(6f)
            curveTo(3.5f, 4.07f, 4.57f, 3f, 6.5f, 3f)
            close()
        }
        // Back stacked layer (bottom-right offset L-curve like Instagram)
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(20.5f, 7.5f)
            verticalLineTo(16.2f)
            curveTo(20.5f, 18.8f, 18.8f, 20.5f, 16.2f, 20.5f)
            horizontalLineTo(7.5f)
        }
    }.build()
}

private val InstagramLayersBrokenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "InstagramLayersBroken",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(10f, 3f)
            horizontalLineTo(14.5f)
            curveTo(16.43f, 3f, 17.5f, 4.07f, 17.5f, 6f)
            verticalLineTo(14f)
            curveTo(17.5f, 15.93f, 16.43f, 17f, 14.5f, 17f)
            horizontalLineTo(6.5f)
            curveTo(4.57f, 17f, 3.5f, 15.93f, 3.5f, 14f)
            verticalLineTo(6f)
            curveTo(3.5f, 4.07f, 4.57f, 3f, 6.5f, 3f)
        }
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(20.5f, 7.5f)
            verticalLineTo(16.2f)
            curveTo(20.5f, 18.8f, 18.8f, 20.5f, 16.2f, 20.5f)
            horizontalLineTo(7.5f)
        }
    }.build()
}

private val InstagramLayersSolidIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "InstagramLayersSolid",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Solid front rounded card matching Instagram carousel badge
        path(fill = SolidColor(Color.Black)) {
            moveTo(6.2f, 2.8f)
            horizontalLineTo(14.6f)
            curveTo(16.65f, 2.8f, 17.7f, 3.85f, 17.7f, 5.9f)
            verticalLineTo(14.3f)
            curveTo(17.7f, 16.35f, 16.65f, 17.4f, 14.6f, 17.4f)
            horizontalLineTo(6.2f)
            curveTo(4.15f, 17.4f, 3.1f, 16.35f, 3.1f, 14.3f)
            verticalLineTo(5.9f)
            curveTo(3.1f, 3.85f, 4.15f, 2.8f, 6.2f, 2.8f)
            close()
        }
        // Crisp rear stacked layer arc
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(20.7f, 7.4f)
            verticalLineTo(16.4f)
            curveTo(20.7f, 19.0f, 19.0f, 20.7f, 16.4f, 20.7f)
            horizontalLineTo(7.4f)
        }
    }.build()
}

private val BareCheckOutlineIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BareCheckOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.2f, 12.6f)
            lineTo(9.8f, 17.2f)
            lineTo(19.0f, 7.6f)
        }
    }.build()
}

private val BareCheckBrokenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BareCheckBroken",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.2f, 12.6f)
            lineTo(9.8f, 17.2f)
            lineTo(15.2f, 11.55f)
            moveTo(17.6f, 9.05f)
            lineTo(19.0f, 7.6f)
        }
    }.build()
}

private val BareCheckSolidIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "BareCheckSolid",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.45f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(5.2f, 12.6f)
            lineTo(9.8f, 17.2f)
            lineTo(19.0f, 7.6f)
        }
    }.build()
}

/**
 * Clean Iconsax-proportioned download-list vector (3 list bars + download arrow on the right).
 */
private val DownloadListOutlineIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "DownloadListOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Top list bar
            moveTo(3.5f, 6.2f)
            horizontalLineTo(18.5f)
            // Middle list bar
            moveTo(3.5f, 11.4f)
            horizontalLineTo(12.2f)
            // Bottom list bar
            moveTo(3.5f, 16.6f)
            horizontalLineTo(10.0f)
            // Download arrow stem
            moveTo(16.8f, 10.6f)
            verticalLineTo(18.2f)
            // Download arrow chevron
            moveTo(14.1f, 15.6f)
            lineTo(16.8f, 18.3f)
            lineTo(19.5f, 15.6f)
        }
    }.build()
}

private val DownloadListBrokenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "DownloadListBroken",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Broken top bar
            moveTo(3.5f, 6.2f)
            horizontalLineTo(13.2f)
            moveTo(16.2f, 6.2f)
            horizontalLineTo(18.5f)
            // Middle bar
            moveTo(3.5f, 11.4f)
            horizontalLineTo(12.2f)
            // Bottom bar
            moveTo(3.5f, 16.6f)
            horizontalLineTo(9.8f)
            // Download arrow
            moveTo(16.8f, 10.6f)
            verticalLineTo(18.2f)
            moveTo(14.1f, 15.6f)
            lineTo(16.8f, 18.3f)
            lineTo(19.5f, 15.6f)
        }
    }.build()
}

private val DownloadListSolidIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "DownloadListSolid",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(3.5f, 6.2f)
            horizontalLineTo(18.5f)
            moveTo(3.5f, 11.4f)
            horizontalLineTo(11.8f)
            moveTo(3.5f, 16.6f)
            horizontalLineTo(9.8f)
            moveTo(16.8f, 10.6f)
            verticalLineTo(18.2f)
            moveTo(14.1f, 15.6f)
            lineTo(16.8f, 18.3f)
            lineTo(19.5f, 15.6f)
        }
    }.build()
}

private val NoSignalOutlineIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "NoSignalOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.6f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Outer signal arc (split cleanly around diagonal slash)
            moveTo(2.4f, 9.2f)
            quadTo(5.2f, 6.7f, 8.6f, 5.9f)
            moveTo(13.2f, 5.7f)
            quadTo(17.8f, 6.1f, 21.6f, 9.2f)
            // Middle signal arc
            moveTo(5.6f, 12.7f)
            quadTo(8.1f, 10.7f, 11.1f, 10.4f)
            moveTo(15.3f, 10.9f)
            quadTo(17.0f, 11.5f, 18.4f, 12.7f)
            // Inner signal arc
            moveTo(8.9f, 16.0f)
            quadTo(10.5f, 14.8f, 12.6f, 14.9f)
            // Diagonal disconnected slash
            moveTo(4.0f, 4.0f)
            lineTo(20.0f, 20.0f)
        }
        // Center anchor dot
        path(
            fill = SolidColor(Color.Black)
        ) {
            moveTo(12.0f, 18.6f)
            arcToRelative(1.35f, 1.35f, 0f, true, false, 0.01f, 0f)
            close()
        }
    }.build()
}

private val NoSignalBrokenIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "NoSignalBroken",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.65f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            // Outer broken arc
            moveTo(2.4f, 9.2f)
            quadTo(4.9f, 6.9f, 8.0f, 6.0f)
            moveTo(14.0f, 5.8f)
            quadTo(17.8f, 6.3f, 21.6f, 9.2f)
            // Middle broken arc
            moveTo(5.8f, 12.7f)
            quadTo(7.9f, 10.9f, 10.6f, 10.5f)
            moveTo(15.6f, 11.1f)
            quadTo(17.1f, 11.7f, 18.4f, 12.7f)
            // Inner arc
            moveTo(9.0f, 16.0f)
            quadTo(10.5f, 14.9f, 12.4f, 14.9f)
            // Broken diagonal slash
            moveTo(4.0f, 4.0f)
            lineTo(13.2f, 13.2f)
            moveTo(15.6f, 15.6f)
            lineTo(20.0f, 20.0f)
        }
        path(
            fill = SolidColor(Color.Black)
        ) {
            moveTo(12.0f, 18.6f)
            arcToRelative(1.35f, 1.35f, 0f, true, false, 0.01f, 0f)
            close()
        }
    }.build()
}

private val NoSignalSolidIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "NoSignalSolid",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2.15f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(2.4f, 9.2f)
            quadTo(5.2f, 6.7f, 8.6f, 5.9f)
            moveTo(13.2f, 5.7f)
            quadTo(17.8f, 6.1f, 21.6f, 9.2f)
            moveTo(5.6f, 12.7f)
            quadTo(8.1f, 10.7f, 11.1f, 10.4f)
            moveTo(15.3f, 10.9f)
            quadTo(17.0f, 11.5f, 18.4f, 12.7f)
            moveTo(8.9f, 16.0f)
            quadTo(10.5f, 14.8f, 12.6f, 14.9f)
            moveTo(4.0f, 4.0f)
            lineTo(20.0f, 20.0f)
        }
        path(
            fill = SolidColor(Color.Black)
        ) {
            moveTo(12.0f, 18.6f)
            arcToRelative(1.6f, 1.6f, 0f, true, false, 0.01f, 0f)
            close()
        }
    }.build()
}



