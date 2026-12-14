package com.example.network

import com.example.data.local.entity.StudioLogoConfig
import com.example.data.local.entity.StudioLogoCorner
import com.example.data.local.entity.defaultStudioLogoConfigFor
import com.example.data.local.entity.parseStudioLogoConfigs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SexMexEnhancementsTest {

    @Test
    fun sexMexLogoOnLandscapeDefaultsToBottomRight() {
        val sexMexDefault = defaultStudioLogoConfigFor("SexMex")
        assertEquals(StudioLogoCorner.BOTTOM_RIGHT, sexMexDefault.corner)
        assertEquals(1.0f, sexMexDefault.xPos, 0.001f)
        assertEquals(1.0f, sexMexDefault.yPos, 0.001f)
        assertTrue(sexMexDefault.isDefaultFor("SexMex"))
        assertTrue(sexMexDefault.isDefaultFor("sexmex"))
        assertTrue(sexMexDefault.isDefaultFor("SEX MEX"))

        val customizedSexMex = sexMexDefault.copy(corner = StudioLogoCorner.TOP_LEFT)
        assertFalse(customizedSexMex.isDefaultFor("sexmex"))

        val otherDefault = defaultStudioLogoConfigFor("Brazzers")
        assertEquals(StudioLogoCorner.BOTTOM_LEFT, otherDefault.corner)
        assertEquals(0.0f, otherDefault.xPos, 0.001f)
        assertEquals(1.0f, otherDefault.yPos, 0.001f)
        assertTrue(otherDefault.isDefaultFor("Brazzers"))
    }

    @Test
    fun parseStudioLogoConfigsFallsBackToBottomRightForSexMex() {
        val json = """{"sexmex":{"enabled":true,"scale":1.2}}"""
        val parsed = parseStudioLogoConfigs(json)
        val config = parsed["sexmex"]!!
        assertTrue(config.enabled)
        assertEquals(1.2f, config.scale, 0.001f)
        assertEquals(StudioLogoCorner.BOTTOM_RIGHT, config.corner)

        val explicitOverrideJson = """{"sexmex":{"enabled":true,"corner":"TOP_LEFT"}}"""
        val overrideConfig = parseStudioLogoConfigs(explicitOverrideJson)["sexmex"]!!
        assertEquals(StudioLogoCorner.TOP_LEFT, overrideConfig.corner)
    }

    @Test
    fun parseSexMexSearchHtmlExtractsActorsScenesAndNextPage() {
        val html = """
            <html>
              <body>
                <div class="models-grid">
                  <a href="/tour/models/MiaMarin.html" title="Mia Marin">
                    <img src="/tour/contentthumbs/mia_marin.jpg" alt="Mia Marin" />
                    <span>Mia Marin</span>
                  </a>
                </div>
                <div class="updates-grid">
                  <div class="col-lg-4 col-md-4 col-sm-6">
                    <a href="/tour/updates/Mia-Marin-Poolside.html" title="Mia Marin Poolside . 05/12/2025">
                      <img src="/tour/contentthumbs/poolside.jpg" alt="Mia Marin Poolside" />
                    </a>
                    <a class="modelnamesut" href="/tour/models/MiaMarin.html">Mia Marin</a>
                    <span class="scene-date">05/12/2025</span>
                  </div>
                  <div class="col-lg-4 col-md-4 col-sm-6">
                    <a href="/tour/updates/Mia-Marin-Fiesta.html" title="Mia Marin Fiesta . 04/20/2025">
                      <img src="/tour/contentthumbs/fiesta.jpg" alt="Mia Marin Fiesta" />
                    </a>
                    <a class="modelnamesut" href="/tour/models/MiaMarin.html">Mia Marin</a>
                    <span class="scene-date">04/20/2025</span>
                  </div>
                </div>
                <ul class="pagination">
                  <li><a rel="next" href="/tour/search.php?query=Mia+Marin&page=2">Next</a></li>
                </ul>
              </body>
            </html>
        """.trimIndent()

        val result = SexMexScraper.parseSexMexSearchHtml(
            html = html,
            baseUrl = "https://sexmex.xxx/tour/search.php?query=Mia+Marin",
            query = "Mia Marin"
        )

        assertTrue("Expected Mia Marin in actors", result.actors.any { it.name.equals("Mia Marin", ignoreCase = true) })
        assertEquals(2, result.scenes.size)
        assertTrue(result.scenes.any { it.title.contains("Poolside", ignoreCase = true) })
        assertTrue(result.scenes.any { it.title.contains("Fiesta", ignoreCase = true) })
        assertEquals("https://sexmex.xxx/tour/search.php?query=Mia+Marin&page=2", result.nextPageUrl)
    }

    @Test
    fun sexMexActorCatalogIdentityIsIsolatedFromStashDbActor() {
        val modelUrl = "https://sexmex.xxx/tour/models/MiaMarin.html"
        val sexMexId = SexMexScraper.buildSexMexActorId(modelUrl, "Mia Marin")
        assertTrue(SexMexScraper.isSexMexActorId(sexMexId))
        assertEquals(modelUrl, SexMexScraper.extractSexMexActorRef(sexMexId))

        val formattedName = SexMexScraper.formatSexMexActorCatalogName("Mia Marin")
        assertEquals("Mia Marin (SexMex)", formattedName)
        assertEquals("Mia Marin", SexMexScraper.stripSexMexCatalogSuffix(formattedName))

        val stashActor = com.example.data.local.entity.ActorEntity(
            id = "local-stash-1",
            stashDbId = "11111111-2222-3333-4444-555555555555",
            name = "Mia Marin",
            imageUrl = "https://stashdb.org/img/mia.jpg"
        )
        val sexMexActor = com.example.data.local.entity.ActorEntity(
            id = "local-sexmex-1",
            stashDbId = sexMexId,
            name = formattedName,
            imageUrl = "https://stashdb.org/img/mia_custom.jpg"
        )
        val allActors = listOf(stashActor, sexMexActor)

        val matchedSexMex = com.example.data.util.ActorPhotoFraming.findMatchingSexMexActor(
            actors = allActors,
            rawPerformerId = modelUrl,
            name = "Mia Marin"
        )
        val matchedStash = com.example.data.util.ActorPhotoFraming.findMatchingNonSexMexActor(
            actors = allActors,
            id = stashActor.stashDbId,
            name = "Mia Marin"
        )

        assertEquals(sexMexActor.id, matchedSexMex?.id)
        assertEquals(stashActor.id, matchedStash?.id)

        val sexMexBaseline = com.example.notifications.NotificationSyncEngine.actorBaselineKey(sexMexActor)
        val stashBaseline = com.example.notifications.NotificationSyncEngine.actorBaselineKey(stashActor)
        assertEquals("SEXMEX_ACTOR:mia marin", sexMexBaseline)
        assertEquals("ACTOR:mia marin", stashBaseline)

        assertEquals("Mia Marin", com.example.ui.screens.resolveDirectoryActorDisplayName(sexMexActor))
        assertEquals("Mia Marin", com.example.ui.screens.resolveDirectoryActorDisplayName(stashActor))
    }
}
