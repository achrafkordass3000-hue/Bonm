package com.example.ui

import com.example.data.local.entity.StudioEntity
import com.example.network.StashScene
import com.example.ui.screens.ManageableCatalogItem
import com.example.ui.screens.buildFollowedCustomizableStudios
import com.example.ui.screens.filterManageableCatalogItems
import com.example.ui.screens.moveCatalogItemToRank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CataloguesManagementEnhancementsTest {

    private val sampleCatalogs = listOf(
        ManageableCatalogItem(id = "stash_latest", title = "StashDB Latest", subtitle = "StashDB", badge = "S", defaultName = "StashDB Latest"),
        ManageableCatalogItem(id = "jav_popular", title = "JAVStash Popular", subtitle = "JAVStash", badge = "J", defaultName = "JAVStash Popular"),
        ManageableCatalogItem(id = "sexmex", title = "SexMex", subtitle = "SexMex", badge = "X", defaultName = "SexMex"),
        ManageableCatalogItem(id = "ph_custom_1", title = "My Custom Feed", subtitle = "Pornhub", badge = "P", defaultName = "Pornhub Feed"),
        ManageableCatalogItem(id = "xh_custom_1", title = "Archive Stream", subtitle = "xHamster", badge = "H", defaultName = "Archive Stream")
    )

    @Test
    fun filterManageableCatalogItems_preservesRealFullListIndexAndMatchesCustomNames() {
        val customNames = mapOf("ph_custom_1" to "Studio Favorites")

        // Blank query returns full list with matching indices
        val allEntries = filterManageableCatalogItems(sampleCatalogs, customNames, "   ")
        assertEquals(5, allEntries.size)
        assertEquals(listOf(0, 1, 2, 3, 4), allEntries.map { it.fullIndex })

        // Matches by custom display name (case-insensitive) and preserves real 0-based index (3 -> rank 4)
        val customMatch = filterManageableCatalogItems(sampleCatalogs, customNames, "favorites")
        assertEquals(1, customMatch.size)
        assertEquals("ph_custom_1", customMatch.first().item.id)
        assertEquals(3, customMatch.first().fullIndex)

        // Matches by subtitle or defaultName across sparse indices
        val stashMatches = filterManageableCatalogItems(sampleCatalogs, customNames, "stash")
        assertEquals(listOf("stash_latest", "jav_popular"), stashMatches.map { it.item.id })
        assertEquals(listOf(0, 1), stashMatches.map { it.fullIndex })

        // Non-matching returns empty list
        val none = filterManageableCatalogItems(sampleCatalogs, customNames, "nonexistent_xyz")
        assertTrue(none.isEmpty())
    }

    @Test
    fun moveCatalogItemToRank_movesAccuratelyWithinFullListAndClampsOutOfRange() {
        val list = sampleCatalogs.toMutableList()

        // Move bottom item ("xh_custom_1", rank 5) to rank 2
        assertTrue(moveCatalogItemToRank(list, "xh_custom_1", 2))
        assertEquals(
            listOf("stash_latest", "xh_custom_1", "jav_popular", "sexmex", "ph_custom_1"),
            list.map { it.id }
        )

        // Clamp negative/zero rank to 1 (index 0)
        assertTrue(moveCatalogItemToRank(list, "sexmex", 0))
        assertEquals("sexmex", list.first().id)

        // Clamp oversized rank to lastIndex
        assertTrue(moveCatalogItemToRank(list, "sexmex", 999))
        assertEquals("sexmex", list.last().id)

        // Same rank returns false and leaves order untouched
        val beforeSame = list.map { it.id }
        assertFalse(moveCatalogItemToRank(list, "sexmex", list.size))
        assertEquals(beforeSame, list.map { it.id })

        // Unknown item returns false
        assertFalse(moveCatalogItemToRank(list, "missing_id", 1))
    }

    @Test
    fun buildFollowedCustomizableStudios_showsOnlyFollowedStudiosAndEnrichesPreviewCovers() {
        val followed = listOf(
            StudioEntity(
                id = "st_1",
                name = "Blacked",
                logoUrl = "https://cdn.example/blacked-logo.png",
                isJavStash = false
            ),
            StudioEntity(
                id = "st_2",
                name = "Moodyz",
                imageUrl = "https://cdn.example/moodyz-logo.png",
                isJavStash = true
            )
        )

        val homeStash = listOf(
            StashScene(
                id = "sc_1",
                title = "Scene 1",
                studioName = "Blacked",
                studioLogo = "https://cdn.example/blacked-scene-logo.png",
                coverUrl = "https://cdn.example/blacked-cover.jpg"
            ),
            StashScene(
                id = "sc_2",
                title = "Unfollowed Scene",
                studioName = "Vixen",
                studioLogo = "https://cdn.example/vixen-logo.png",
                coverUrl = "https://cdn.example/vixen-cover.jpg"
            )
        )

        val savedStudioCatalogs = mapOf(
            "Moodyz" to listOf(
                StashScene(
                    id = "jav_1",
                    title = "JAV 1",
                    studioName = "Moodyz",
                    coverUrl = "https://cdn.example/moodyz-cover.jpg",
                    isJavStash = true
                )
            ),
            "UnfollowedSaved" to listOf(
                StashScene(
                    id = "sc_3",
                    title = "Saved Only",
                    studioName = "UnfollowedSaved",
                    coverUrl = "https://cdn.example/unfollowed.jpg"
                )
            )
        )

        val result = buildFollowedCustomizableStudios(
            followedStudios = followed,
            savedStudioCatalogs = savedStudioCatalogs,
            homeStashScenes = homeStash,
            homeJavStashScenes = listOf(
                StashScene(id = "jav_u", title = "Unfollowed JAV", studioName = "S1", studioLogo = "https://cdn.example/s1.png", isJavStash = true)
            )
        )

        assertEquals(2, result.size)
        assertEquals(listOf("Blacked", "Moodyz"), result.map { it.name })
        assertEquals("https://cdn.example/blacked-cover.jpg", result[0].previewCoverUrl)
        assertEquals("https://cdn.example/blacked-logo.png", result[0].logoUrl)
        assertFalse(result[0].isJavStash)

        assertEquals("https://cdn.example/moodyz-cover.jpg", result[1].previewCoverUrl)
        assertEquals("https://cdn.example/moodyz-logo.png", result[1].logoUrl)
        assertTrue(result[1].isJavStash)
    }

    @Test
    fun buildFollowedCustomizableStudios_returnsEmptyWhenNoStudiosFollowedEvenIfHomeHasStudios() {
        val result = buildFollowedCustomizableStudios(
            followedStudios = emptyList(),
            homeStashScenes = listOf(
                StashScene(
                    id = "sc_1",
                    title = "Scene",
                    studioName = "Brazzers",
                    studioLogo = "https://cdn.example/brazzers.png",
                    coverUrl = "https://cdn.example/brazzers-cover.jpg"
                )
            )
        )
        assertTrue(result.isEmpty())
        assertNull(result.firstOrNull())
    }
}
