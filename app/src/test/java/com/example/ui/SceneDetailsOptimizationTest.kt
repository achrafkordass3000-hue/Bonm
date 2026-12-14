package com.example.ui

import com.example.data.local.entity.ActorEntity
import com.example.data.util.ActorLookupIndex
import com.example.data.util.ActorPhotoFraming
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.network.StashSceneLink
import com.example.ui.screens.cleanPerformerName
import com.example.ui.screens.formatDurationSeconds
import com.example.ui.screens.hasNewPhotosetSearchInputs
import com.example.ui.screens.mergeEnrichedSceneMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneDetailsOptimizationTest {

    @Test
    fun mergeEnrichedSceneMetadata_preservesPreviouslyFetchedFieldsWhenIncomingHasBlanks() {
        val enriched = StashScene(
            id = "scene-100",
            title = "Enriched Title",
            details = "Full scene description from StashDB",
            date = "2026-05-10",
            coverUrl = "https://cdn.example/cover.jpg",
            fallbackCoverUrl = "https://cdn.example/fallback.jpg",
            studioId = "studio-1",
            studioName = "Studio One",
            studioLogo = "https://cdn.example/logo.png",
            studioUrl = "https://studio.example/scene-100",
            parentStudioId = "parent-1",
            parentStudioName = "Parent Network",
            director = "Jane Director",
            code = "ABC-123",
            durationSeconds = 2450,
            femalePerformers = listOf(StashPerformer(id = "perf-1", name = "Alice Example")),
            allPerformers = listOf(StashPerformer(id = "perf-1", name = "Alice Example")),
            sceneUrls = listOf(StashSceneLink(url = "https://viper.example/1", type = "VIPER"))
        )

        val sparseReemit = StashScene(
            id = "scene-100",
            title = "Enriched Title",
            details = null,
            date = "2026-05-10",
            coverUrl = "https://cdn.example/cover.jpg",
            fallbackCoverUrl = null,
            studioId = "studio-1",
            studioName = "Studio One",
            studioLogo = null,
            studioUrl = null,
            parentStudioId = null,
            parentStudioName = null,
            director = null,
            code = "",
            durationSeconds = null,
            femalePerformers = emptyList(),
            allPerformers = emptyList(),
            sceneUrls = listOf(
                StashSceneLink(url = "https://VIPER.example/1", type = "VIPER"),
                StashSceneLink(url = "https://studio.example/watch", type = "STUDIO")
            )
        )

        val merged = mergeEnrichedSceneMetadata(existing = enriched, incoming = sparseReemit)
        assertEquals("Full scene description from StashDB", merged.details)
        assertEquals("https://cdn.example/fallback.jpg", merged.fallbackCoverUrl)
        assertEquals("https://cdn.example/logo.png", merged.studioLogo)
        assertEquals("https://studio.example/scene-100", merged.studioUrl)
        assertEquals("parent-1", merged.parentStudioId)
        assertEquals("Parent Network", merged.parentStudioName)
        assertEquals("Jane Director", merged.director)
        assertEquals("ABC-123", merged.code)
        assertEquals(2450, merged.durationSeconds)
        assertEquals(1, merged.femalePerformers.size)
        assertEquals(2, merged.sceneUrls.size)
    }

    @Test
    fun mergeEnrichedSceneMetadata_replacesWhenSceneIdChanges() {
        val prev = StashScene(id = "scene-1", title = "First", details = "Old details")
        val next = StashScene(id = "scene-2", title = "Second", details = null)
        val merged = mergeEnrichedSceneMetadata(prev, next)
        assertEquals("scene-2", merged.id)
        assertNull(merged.details)
    }

    @Test
    fun cleanPerformerName_stripsParenthesesAndBracketsAndHandlesBoundedLru() {
        assertEquals("", cleanPerformerName(""))
        assertEquals("Joseph Justice", cleanPerformerName("Joseph Justice (GI Joev)"))
        assertEquals("Yui Hatano", cleanPerformerName("Yui Hatano [JP] (Alias)"))
        assertEquals("Plain Name", cleanPerformerName("  Plain Name  "))

        // Exercise >512 unique names to verify bounded LRU eviction does not throw or corrupt output
        for (i in 1..650) {
            val raw = "Performer $i (Alias $i)"
            assertEquals("Performer $i", cleanPerformerName(raw))
        }
        assertEquals("Joseph Justice", cleanPerformerName("Joseph Justice (GI Joev)"))
    }

    @Test
    fun formatDurationSeconds_formatsEdgeCasesAndHoursCorrectly() {
        assertNull(formatDurationSeconds(null))
        assertNull(formatDurationSeconds(0))
        assertNull(formatDurationSeconds(-10))
        assertEquals("00:45", formatDurationSeconds(45))
        assertEquals("12:05", formatDurationSeconds(725))
        assertEquals("1:05:09", formatDurationSeconds(3909))
    }

    @Test
    fun actorLookupIndex_matchesByIdStashIdExactCleanAndFlippedTwoWordName() {
        val alice = ActorEntity(id = "local-1", stashDbId = "stash-10", name = "Alice Wonderland (AW)")
        val yua = ActorEntity(id = "local-2", stashDbId = "stash-20", name = "Mikami Yua")
        val index = ActorLookupIndex(listOf(alice, yua))

        assertEquals("Alice Wonderland", ActorPhotoFraming.cleanActorNameForLookup("Alice Wonderland (AW)"))
        assertEquals(alice, index.find(id = "local-1", name = "Unknown"))
        assertEquals(alice, index.find(id = "stash-10", name = "Unknown"))
        assertEquals(alice, index.find(id = null, name = "Alice Wonderland"))
        assertEquals(yua, index.find(id = null, name = "Yua Mikami"))
        assertNull(index.find(id = "missing", name = "Nobody Here"))
    }

    @Test
    fun hasNewPhotosetSearchInputs_detectsAddedPerformersOrViperUrlOnlyWhenNew() {
        val before = StashScene(
            id = "scene-5",
            title = "Scene Five",
            femalePerformers = listOf(StashPerformer(id = "p1", name = "Performer A"))
        )
        val unchangedCopy = before.copy()
        assertFalse(hasNewPhotosetSearchInputs(before, unchangedCopy))

        val withNewPerformer = before.copy(
            femalePerformers = listOf(
                StashPerformer(id = "p1", name = "Performer A"),
                StashPerformer(id = "p2", name = "Performer B (Alias)")
            )
        )
        assertTrue(hasNewPhotosetSearchInputs(before, withNewPerformer))

        val withViperUrl = before.copy(
            sceneUrls = listOf(StashSceneLink(url = "https://vipergirls.to/threads/123", type = "VIPER"))
        )
        assertTrue(hasNewPhotosetSearchInputs(before, withViperUrl))
        assertNotNull(withViperUrl.sceneUrls.firstOrNull())
    }
}
