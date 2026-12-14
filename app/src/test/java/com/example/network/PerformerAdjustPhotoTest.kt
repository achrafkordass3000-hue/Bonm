package com.example.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PerformerAdjustPhotoTest {

    @Test
    fun directIdLookup_stopsImmediatelyAndNeverTriggersNameSearchOrExtraMerges() = runBlocking {
        var searchCallCount = 0
        val singleOfficialPhoto = listOf("https://cdn.javstash.org/performers/p1-official.jpg")

        val resultWithOnePhoto = StashDbApiService.resolveOfficialPerformerImages(
            stashDbId = "jav-uuid-001",
            performerName = "Yua Mikami",
            lookupById = { id ->
                assertEquals("jav-uuid-001", id)
                singleOfficialPhoto
            },
            searchByTerm = {
                searchCallCount++
                listOf(
                    StashPerformer(
                        id = "jav-uuid-999",
                        name = "Yua Mikami",
                        images = listOf("https://cdn.javstash.org/performers/duplicate-profile-extra.jpg"),
                        isJavStash = true
                    )
                )
            }
        )

        assertEquals(singleOfficialPhoto, resultWithOnePhoto)
        assertEquals(0, searchCallCount)

        // Even when the official profile has 0 photos on the site, do NOT fall through to name search
        val resultWithZeroPhotos = StashDbApiService.resolveOfficialPerformerImages(
            stashDbId = "jav-uuid-empty",
            performerName = "Aoi Tsukasa",
            lookupById = { emptyList() },
            searchByTerm = {
                searchCallCount++
                listOf(
                    StashPerformer(
                        id = "jav-uuid-other",
                        name = "Aoi Tsukasa",
                        images = listOf("https://cdn.javstash.org/performers/should-not-appear.jpg"),
                        isJavStash = true
                    )
                )
            }
        )

        assertEquals(emptyList<String>(), resultWithZeroPhotos)
        assertEquals(0, searchCallCount)
    }

    @Test
    fun fallbackNameSearch_selectsSingleBestProfileAndNeverMergesMultipleProfiles() = runBlocking {
        val primaryProfile = StashPerformer(
            id = "perf-primary",
            name = "Remu Suzumori",
            aliases = listOf("Suzumori Remu"),
            images = listOf(
                "https://cdn.javstash.org/p/remu-1.jpg",
                "https://cdn.javstash.org/p/remu-2.jpg"
            ),
            isJavStash = true
        )
        val aliasCollisionProfile = StashPerformer(
            id = "perf-other",
            name = "Other Actress",
            aliases = listOf("Remu Suzumori"),
            images = listOf(
                "https://cdn.javstash.org/p/other-1.jpg",
                "https://cdn.javstash.org/p/other-2.jpg",
                "https://cdn.javstash.org/p/other-3.jpg"
            ),
            isJavStash = true
        )

        val lookedUpIds = mutableListOf<String>()
        val result = StashDbApiService.resolveOfficialPerformerImages(
            stashDbId = null,
            performerName = "Remu Suzumori",
            lookupById = { id ->
                lookedUpIds.add(id)
                when (id) {
                    "perf-primary" -> listOf(
                        "https://cdn.javstash.org/p/remu-1.jpg",
                        "https://cdn.javstash.org/p/remu-2.jpg"
                    )
                    "perf-other" -> aliasCollisionProfile.images
                    else -> null
                }
            },
            searchByTerm = { listOf(aliasCollisionProfile, primaryProfile) }
        )

        assertEquals(listOf("perf-primary"), lookedUpIds)
        assertEquals(
            listOf(
                "https://cdn.javstash.org/p/remu-1.jpg",
                "https://cdn.javstash.org/p/remu-2.jpg"
            ),
            result
        )
    }

    @Test
    fun selectBestSinglePerformerMatch_handlesReversedJapaneseOrderAndRanksExactAboveAlias() {
        val targets = StashDbApiService.buildPerformerMatchTargets("Yua Mikami")

        val aliasMatchWithMoreImages = StashPerformer(
            id = "alias-match",
            name = "Someone Else",
            aliases = listOf("Yua Mikami"),
            images = listOf("https://cdn.javstash.org/a.jpg", "https://cdn.javstash.org/b.jpg", "https://cdn.javstash.org/c.jpg"),
            isJavStash = true
        )
        val reversedExactNameMatch = StashPerformer(
            id = "exact-reversed",
            name = "Mikami Yua",
            aliases = emptyList(),
            images = listOf("https://cdn.javstash.org/yua-official.jpg"),
            isJavStash = true
        )

        val best = StashDbApiService.selectBestSinglePerformerMatch(
            candidates = listOf(aliasMatchWithMoreImages, reversedExactNameMatch),
            stashDbId = null,
            targetVariants = targets
        )
        assertNotNull(best)
        assertEquals("exact-reversed", best?.id)

        val unrelatedOnly = StashDbApiService.selectBestSinglePerformerMatch(
            candidates = listOf(
                StashPerformer(id = "u1", name = "Totally Different", aliases = listOf("Another Name"))
            ),
            stashDbId = null,
            targetVariants = targets
        )
        assertNull(unrelatedOnly)
    }

    @Test
    fun composeAdjustPhotoGallery_matchesOfficialCount1To1OrPrependsOnlyActiveCustomPhoto() {
        val officialFromApi = listOf(
            "https://cdn.javstash.org/img/1.jpg",
            "HTTPS://CDN.JAVSTASH.ORG/img/1.jpg/#preview",
            "https://cdn.javstash.org/img/2.jpg/",
            "https://cdn.javstash.org/img/3.jpg"
        )

        // Active photo matches official photo #2 despite trailing slash, uppercase host, and #fragment
        val galleryMatchingOfficial = StashDbApiService.composeAdjustPhotoGallery(
            officialImages = officialFromApi,
            activeSelectedUrl = "https://CDN.javstash.org/img/2.jpg#selected"
        )
        assertEquals(
            listOf(
                "https://cdn.javstash.org/img/1.jpg",
                "https://cdn.javstash.org/img/2.jpg/",
                "https://cdn.javstash.org/img/3.jpg"
            ),
            galleryMatchingOfficial
        )

        // Active photo is a custom saved image not present in the official list -> prepended only once
        val customUrl = "https://custom.host.example/my-custom-portrait.jpg"
        val galleryWithCustom = StashDbApiService.composeAdjustPhotoGallery(
            officialImages = officialFromApi,
            activeSelectedUrl = customUrl
        )
        assertEquals(
            listOf(
                customUrl,
                "https://cdn.javstash.org/img/1.jpg",
                "https://cdn.javstash.org/img/2.jpg/",
                "https://cdn.javstash.org/img/3.jpg"
            ),
            galleryWithCustom
        )
    }
}
