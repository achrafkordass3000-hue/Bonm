package com.example.ui.util

import com.example.network.PornhubScraper
import com.example.network.SexMexScraper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeSkeletonBlueprintTest {

    @Test
    fun resolveIsJavRatio_handlesAllCatalogTypesAccurately() {
        assertTrue(HomeSkeletonBlueprint.resolveIsJavRatio("JAVSTASH_TRENDING"))
        assertFalse(HomeSkeletonBlueprint.resolveIsJavRatio("STASHDB_TRENDING"))
        assertFalse(HomeSkeletonBlueprint.resolveIsJavRatio("SEXMEX_LATEST"))
        assertFalse(
            HomeSkeletonBlueprint.resolveIsJavRatio(
                "${PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX}mia-malkova",
                loadedFirstSceneIsJav = true
            )
        )

        // Saved JAV actress & studio use JAV 545:366 ratio before scenes finish loading
        assertTrue(
            HomeSkeletonBlueprint.resolveIsJavRatio(
                catalogId = "ACTOR:Yua Mikami",
                entityIsJavStash = true
            )
        )
        assertTrue(
            HomeSkeletonBlueprint.resolveIsJavRatio(
                catalogId = "STUDIO:S1 NO.1 STYLE",
                entityIsJavStash = true
            )
        )

        // Western actress uses 16:9 ratio
        assertFalse(
            HomeSkeletonBlueprint.resolveIsJavRatio(
                catalogId = "ACTOR:Angela White",
                entityIsJavStash = false
            )
        )

        // SexMex actor always uses 16:9 ratio regardless of flag
        assertFalse(
            HomeSkeletonBlueprint.resolveIsJavRatio(
                catalogId = "ACTOR:Giselle Montes (SexMex)",
                entityIsJavStash = true,
                actorStashDbId = SexMexScraper.buildSexMexActorId(
                    rawPerformerId = "https://sexmex.xxx/models/giselle-montes.html",
                    cleanName = "Giselle Montes"
                )
            )
        )

        // Loaded scene flag overrides entity flag for mixed studios/actors
        assertTrue(
            HomeSkeletonBlueprint.resolveIsJavRatio(
                catalogId = "STUDIO:Moodyz",
                loadedFirstSceneIsJav = true,
                entityIsJavStash = false
            )
        )

        // Previous blueprint fallback applies when neither loaded scenes nor entity metadata is available
        assertTrue(
            HomeSkeletonBlueprint.resolveIsJavRatio(
                catalogId = "ACTOR:Remu Suzumori",
                previousBlueprintIsJav = true
            )
        )
    }

    @Test
    fun jsonSerialization_roundTripsExactOrderRatiosAndWidths() {
        val original = listOf(
            HomeSkeletonBlueprint.createSlot("ACTOR:Yua Mikami", "Yua Mikami - Latest", isJavRatio = true),
            HomeSkeletonBlueprint.createSlot(
                "${PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX}sweetie-fox",
                "Sweetie Fox • Most Viewed",
                isJavRatio = false
            ),
            HomeSkeletonBlueprint.createSlot("JAVSTASH_TRENDING", "JAVStash - Trending", isJavRatio = true),
            HomeSkeletonBlueprint.createSlot("STASHDB_TRENDING", "StashDB - Trending", isJavRatio = false)
        )

        val json = HomeSkeletonBlueprint.toJson(original)
        val restored = HomeSkeletonBlueprint.fromJson(json)

        assertEquals(original.size, restored.size)
        assertEquals(original.map { it.catalogId }, restored.map { it.catalogId })
        assertEquals(original.map { it.isJavRatio }, restored.map { it.isJavRatio })
        original.zip(restored).forEach { (expected, actual) ->
            assertEquals(expected.titleWidthFraction, actual.titleWidthFraction, 0.001f)
        }
    }

    @Test
    fun fromJson_handlesNullBlankCorruptedAndCapsMaxSlots() {
        val fromNull = HomeSkeletonBlueprint.fromJson(null)
        assertEquals(listOf("STASHDB_TRENDING", "JAVSTASH_TRENDING", "SEXMEX_LATEST"), fromNull.map { it.catalogId })
        assertEquals(listOf(false, true, false), fromNull.map { it.isJavRatio })

        assertEquals(fromNull, HomeSkeletonBlueprint.fromJson("   "))
        assertEquals(fromNull, HomeSkeletonBlueprint.fromJson("{not-valid-json"))

        val oversized = (1..20).map { i ->
            HomeSkeletonCatalogSlot(
                catalogId = "ACTOR:Performer $i",
                isJavRatio = i % 2 == 0,
                titleWidthFraction = 0.45f
            )
        }
        val capped = HomeSkeletonBlueprint.fromJson(HomeSkeletonBlueprint.toJson(oversized))
        assertEquals(HomeSkeletonBlueprint.MAX_SLOTS, capped.size)
    }

    @Test
    fun estimateTitleWidthFraction_scalesProportionallyWithinSafeBounds() {
        val shortWidth = HomeSkeletonBlueprint.estimateTitleWidthFraction("SexMex")
        val mediumWidth = HomeSkeletonBlueprint.estimateTitleWidthFraction("StashDB - Trending")
        val longWidth = HomeSkeletonBlueprint.estimateTitleWidthFraction("A Very Long Studio Catalog Header Name")

        assertTrue(shortWidth in 0.28f..0.66f)
        assertTrue(mediumWidth in 0.28f..0.66f)
        assertTrue(longWidth in 0.28f..0.66f)
        assertTrue(shortWidth < mediumWidth)
        assertTrue(mediumWidth < longWidth)
    }
}
