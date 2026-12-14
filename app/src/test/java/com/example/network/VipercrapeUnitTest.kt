package com.example.network

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VipercrapeUnitTest {

    @Test
    fun `converts thumbnail and original URLs across all supported image hosts including pixhost cc`() {
        val imxThumb = "https://image.imx.to/u/t/2026/09/07/75ayva.jpg"
        val imxOrig = "https://image.imx.to/u/i/2026/09/07/75ayva.jpg"
        assertEquals(imxThumb, Vipercrape.getThumbnailUrl(imxOrig))
        assertEquals(imxOrig, Vipercrape.getOriginalUrl(imxThumb))

        val pixCcThumb = "https://t3.pixhost.cc/thumbs/6970/799895069_001.jpg"
        val pixCcOrig = "https://img3.pixhost.cc/images/6970/799895069_001.jpg"
        assertEquals(pixCcThumb, Vipercrape.getThumbnailUrl(pixCcOrig))
        assertEquals(pixCcOrig, Vipercrape.getOriginalUrl(pixCcThumb))
    }

    @Test
    fun `extracts photosets from Hardcore Photo Sets and Lesbian Photo Sets forums via Vipercrape`() = runBlocking {
        // Test 1: Siri Dahl - A Picture-Perfect Nuru Massage (Nuru Massage)
        val scene1 = StashScene(
            id = "test-siri-nuru",
            title = "A Picture-Perfect Nuru Massage",
            details = null,
            date = null,
            studioId = "nuru-massage",
            studioName = "Nuru Massage",
            studioLogo = null,
            parentStudioId = null,
            parentStudioName = null,
            coverUrl = null,
            femalePerformers = listOf(StashPerformer(id = "p1", name = "Siri Dahl", imageUrl = null, gender = "FEMALE")),
            allPerformers = listOf(StashPerformer(id = "p1", name = "Siri Dahl", imageUrl = null, gender = "FEMALE"))
        )
        val res1 = Vipercrape.extractPhotosetForScene(scene1)
        assertNotNull("Expected photoset for Siri Dahl - A Picture-Perfect Nuru Massage", res1)
        assertTrue(res1!!.items.size >= 20)

        // Test 2: Remido - All For Me, All In Me (OnlyTarts)
        val scene2 = StashScene(
            id = "test-remido-onlytarts",
            title = "All For Me, All In Me",
            details = null,
            date = null,
            studioId = "onlytarts",
            studioName = "OnlyTarts",
            studioLogo = null,
            parentStudioId = null,
            parentStudioName = null,
            coverUrl = null,
            femalePerformers = listOf(StashPerformer(id = "p2", name = "Remido", imageUrl = null, gender = "FEMALE")),
            allPerformers = listOf(StashPerformer(id = "p2", name = "Remido", imageUrl = null, gender = "FEMALE"))
        )
        val res2 = Vipercrape.extractPhotosetForScene(scene2)
        assertNotNull("Expected photoset for Remido - All For Me, All In Me", res2)
        assertTrue(res2!!.items.size >= 100)

        // Test 3: Jenna starr - Juicy Blondes In Hot Pink (LesbianX)
        val scene3 = StashScene(
            id = "test-jenna-lesbianx",
            title = "Juicy Blondes In Hot Pink",
            details = null,
            date = null,
            studioId = "lesbianx",
            studioName = "LesbianX",
            studioLogo = null,
            parentStudioId = null,
            parentStudioName = null,
            coverUrl = null,
            femalePerformers = listOf(StashPerformer(id = "p3", name = "Jenna starr", imageUrl = null, gender = "FEMALE")),
            allPerformers = listOf(StashPerformer(id = "p3", name = "Jenna starr", imageUrl = null, gender = "FEMALE"))
        )
        val res3 = Vipercrape.extractPhotosetForScene(scene3)
        assertNotNull("Expected photoset for Jenna starr - Juicy Blondes In Hot Pink", res3)
        assertTrue(res3!!.items.size >= 30)
    }
}
