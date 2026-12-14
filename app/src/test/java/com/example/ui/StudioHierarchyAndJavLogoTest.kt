package com.example.ui

import com.example.data.local.entity.SettingsEntity
import com.example.network.StashDbApiService
import com.example.ui.screens.LandscapeLogoOverlayState
import com.example.util.CloudBackupCodec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StudioHierarchyAndJavLogoTest {

    @Test
    fun settingsDefaultAndLandscapeLogoOverlayState_suppressesJavStashUnlessEnabled() {
        val defaultSettings = SettingsEntity()
        assertTrue(defaultSettings.logoOnLandscape)
        assertFalse(defaultSettings.javstashLogoOnLandscape)

        val stashOnlyState = LandscapeLogoOverlayState(
            enabled = true,
            javstashEnabled = defaultSettings.javstashLogoOnLandscape
        )
        assertTrue(stashOnlyState.isEnabledForScene(isJavStash = false))
        assertFalse(stashOnlyState.isEnabledForScene(isJavStash = true))

        val bothEnabledState = LandscapeLogoOverlayState(
            enabled = true,
            javstashEnabled = true
        )
        assertTrue(bothEnabledState.isEnabledForScene(isJavStash = false))
        assertTrue(bothEnabledState.isEnabledForScene(isJavStash = true))

        val masterDisabledState = LandscapeLogoOverlayState(
            enabled = false,
            javstashEnabled = true
        )
        assertFalse(masterDisabledState.isEnabledForScene(isJavStash = false))
        assertFalse(masterDisabledState.isEnabledForScene(isJavStash = true))
    }

    @Test
    fun cloudBackupCodec_roundTripsJavstashAndExplicitFalseLogoOnLandscapeSetting() {
        val original = SettingsEntity(
            logoOnLandscape = true,
            javstashLogoOnLandscape = true,
            logoOnDetails = false
        )
        val encoded = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = original,
            compress = false
        )
        val restored = CloudBackupCodec.decode(encoded.payload, SettingsEntity()).getOrThrow()
        val restoredSettings = restored.settings
        assertNotNull(restoredSettings)
        assertTrue(restoredSettings!!.logoOnLandscape)
        assertTrue(restoredSettings.javstashLogoOnLandscape)
        assertFalse(restoredSettings.logoOnDetails)

        val disabledOriginal = SettingsEntity(
            logoOnLandscape = false,
            javstashLogoOnLandscape = false
        )
        val encodedDisabled = CloudBackupCodec.encode(
            links = emptyList(),
            actors = emptyList(),
            studios = emptyList(),
            bookmarkedIds = emptySet(),
            savedCatalogScenes = emptyList(),
            settings = disabledOriginal,
            compress = false
        )
        val restoredDisabled = CloudBackupCodec.decode(encodedDisabled.payload).getOrThrow()
        assertNotNull(restoredDisabled.settings)
        assertFalse(restoredDisabled.settings!!.logoOnLandscape)
        assertFalse(restoredDisabled.settings!!.javstashLogoOnLandscape)
    }

    @Test
    fun parseStudioJsonObject_parsesParentAndSortedSubStudiosWithLogosAndNestedFlags() {
        val parentJson = JSONObject(
            """
            {
              "id": "parent-1",
              "name": "MindGeek Network",
              "images": [{"url": "https://cdn.example/mindgeek.png"}],
              "child_studios": [
                {
                  "id": "sub-b",
                  "name": "Brazzers Exxtra",
                  "images": [{"url": "https://cdn.example/bzx.png"}],
                  "child_studios": [{"id": "sub-b-1"}]
                },
                {
                  "id": "sub-a",
                  "name": "Adult Time Originals",
                  "images": [],
                  "child_studios": []
                },
                {
                  "id": "sub-b",
                  "name": "Brazzers Exxtra Duplicate",
                  "images": []
                }
              ]
            }
            """.trimIndent()
        )

        val parsedParent = StashDbApiService.parseStudioJsonObject(parentJson, isJavStash = false)
        assertNotNull(parsedParent)
        assertEquals("parent-1", parsedParent!!.id)
        assertEquals("MindGeek Network", parsedParent.name)
        assertNull(parsedParent.parentId)
        assertNull(parsedParent.parentName)
        assertEquals(2, parsedParent.childStudios.size)

        // Sorted alphabetically by name and deduplicated by id
        assertEquals("sub-a", parsedParent.childStudios[0].id)
        assertEquals("Adult Time Originals", parsedParent.childStudios[0].name)
        assertNull(parsedParent.childStudios[0].logoUrl)
        assertFalse(parsedParent.childStudios[0].hasChildStudios)

        assertEquals("sub-b", parsedParent.childStudios[1].id)
        assertEquals("Brazzers Exxtra", parsedParent.childStudios[1].name)
        assertEquals("https://cdn.example/bzx.png", parsedParent.childStudios[1].logoUrl)
        assertTrue(parsedParent.childStudios[1].hasChildStudios)
        assertEquals(listOf("sub-b", "sub-b-1", "sub-a"), parsedParent.childIds)

        val childJson = JSONObject(
            """
            {
              "id": "jav-sub-1",
              "name": "Moodyz Diva",
              "images": [],
              "parent": {
                "id": "jav-parent-1",
                "name": "MOODYZ",
                "images": [{"url": "https://javstash.org/images/moodyz.png"}]
              },
              "child_studios": []
            }
            """.trimIndent()
        )

        val parsedChild = StashDbApiService.parseStudioJsonObject(childJson, isJavStash = true)
        assertNotNull(parsedChild)
        assertEquals("jav-parent-1", parsedChild!!.parentId)
        assertEquals("MOODYZ", parsedChild.parentName)
        assertEquals("https://javstash.org/images/moodyz.png", parsedChild.parentLogoUrl)
        assertTrue(parsedChild.isJavStash)
        assertTrue(parsedChild.childStudios.isEmpty())
    }
}
