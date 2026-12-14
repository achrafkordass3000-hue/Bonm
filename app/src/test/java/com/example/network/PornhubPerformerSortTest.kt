package com.example.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PornhubPerformerSortTest {

    @Test
    fun pornhubProfileSort_exposesExactFourOfficialSiteOptionsInOrder() {
        val entries = PornhubProfileSort.entries
        assertEquals(4, entries.size)
        assertEquals(
            listOf(
                "Most Recent" to "mr",
                "Most Viewed" to "mv",
                "Higher Rated" to "tr",
                "The Longest" to "lg"
            ),
            entries.map { it.displayName to it.orderParam }
        )
    }

    @Test
    fun fromNameOrDefault_parsesEnumNameOrderParamDisplayNameAndFallsBackToMostRecent() {
        assertEquals(PornhubProfileSort.MOST_RECENT, PornhubProfileSort.fromNameOrDefault("MOST_RECENT"))
        assertEquals(PornhubProfileSort.MOST_VIEWED, PornhubProfileSort.fromNameOrDefault("mv"))
        assertEquals(PornhubProfileSort.TOP_RATED, PornhubProfileSort.fromNameOrDefault("Higher Rated"))
        assertEquals(PornhubProfileSort.LONGEST, PornhubProfileSort.fromNameOrDefault("lg"))
        assertEquals(PornhubProfileSort.MOST_RECENT, PornhubProfileSort.fromNameOrDefault("unknown"))
        assertEquals(PornhubProfileSort.MOST_RECENT, PornhubProfileSort.fromNameOrDefault(null))
    }

    @Test
    fun buildProfileVideoCandidateUrls_prioritizesVideosListingWithExplicitOrderParamForAllSorts() {
        val baseUrl = "https://www.pornhub.com/pornstar/mia-malkova"

        val mostRecentUrls = PornhubScraper.buildProfileVideoCandidateUrls(
            cleanBase = baseUrl,
            profileName = "Mia Malkova",
            sort = PornhubProfileSort.MOST_RECENT,
            page = 1
        )
        assertEquals("https://www.pornhub.com/pornstar/mia-malkova/videos?o=mr", mostRecentUrls.first())
        assertTrue(mostRecentUrls.all { it.contains("o=mr") })

        val mostViewedPage2 = PornhubScraper.buildProfileVideoCandidateUrls(
            cleanBase = "$baseUrl/videos?o=tr",
            profileName = "Mia Malkova",
            sort = PornhubProfileSort.MOST_VIEWED,
            page = 2
        )
        assertEquals("https://www.pornhub.com/pornstar/mia-malkova/videos?o=mv&page=2", mostViewedPage2.first())

        val higherRatedUrls = PornhubScraper.buildProfileVideoCandidateUrls(
            cleanBase = "https://www.pornhub.com/model/sweetie-fox",
            profileName = "Sweetie Fox",
            sort = PornhubProfileSort.TOP_RATED,
            page = 1
        )
        assertEquals("https://www.pornhub.com/model/sweetie-fox/videos?o=tr", higherRatedUrls.first())

        val longestUrls = PornhubScraper.buildProfileVideoCandidateUrls(
            cleanBase = "https://www.pornhub.com/channels/brazzers",
            profileName = "Brazzers",
            sort = PornhubProfileSort.LONGEST,
            page = 3
        )
        assertEquals("https://www.pornhub.com/channels/brazzers/videos?o=lg&page=3", longestUrls.first())
    }

    @Test
    fun buildProfileSortPreferenceKey_matchesAcrossCatalogueUrlAndPerformerProfileId() {
        val fromCatalogueUrl = PornhubScraper.buildProfileSortPreferenceKey(
            profileUrl = "https://www.pornhub.com/pornstar/mia-malkova/videos?o=mv",
            profileName = "Mia Malkova"
        )
        val fromPerformerId = PornhubScraper.buildProfileSortPreferenceKey(
            profileUrl = PornhubScraper.buildActorProfilePerformerId("https://pornhub.com/pornstar/mia-malkova/"),
            profileName = "Mia Malkova"
        )
        assertEquals(fromCatalogueUrl, fromPerformerId)
        assertEquals("ph_sort:pornhub.com/pornstar/mia-malkova", fromCatalogueUrl)
    }
}
