package com.example.notifications

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.NotificationEntity
import com.example.data.local.entity.SavedCatalogBaselineEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.serializeStashSceneForNotification
import com.example.data.repository.GoonyRepository
import com.example.data.util.PendingSystemNotification
import com.example.data.util.SceneNotificationHelper
import com.example.data.util.SceneReleasePolicy
import com.example.network.SexMexScraper
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.ui.screens.resolveNotificationRowPresentation
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SexMexNotificationsTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repository: GoonyRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("background_notif_sync_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = GoonyRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun parseScenesHtml_nestedUpdateThumbWithSiblingModelInfo_extractsCorrectPerformerAndTitle() {
        val html = """
            <html>
              <body>
                <nav>
                  <a href="/tour/models.html">All Models</a>
                  <a href="/tour/models/">Models</a>
                </nav>
                <div class="updates-grid">
                  <div class="col-md-4 card">
                    <div class="update_thumb">
                      <a href="/tour/updates/Late-Night-Call.html" title="Late Night Call">
                        <img src="/tour/contentthumbs/late_night.jpg" alt="Late Night Call" />
                      </a>
                    </div>
                    <div class="update_info">
                      <h3><a href="/tour/updates/Late-Night-Call.html">Late Night Call</a></h3>
                      <div class="update_models">
                        Featuring: <a href="/tour/models/CamilaCortez.html">CAMILA CORTEZ</a>
                      </div>
                      <span class="scene-date">05/12/2025</span>
                    </div>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()

        val scenes = SexMexScraper.parseScenesHtml(html, "https://sexmex.xxx/tour/categories/movies.html")
        assertEquals(1, scenes.size)
        val scene = scenes.first()
        assertEquals("Late Night Call", scene.title)
        assertEquals("2025-05-12", scene.date)
        assertEquals(listOf("Camila Cortez"), scene.femalePerformers.map { it.name })
    }

    @Test
    fun parseScenesHtml_multiCardThumbsGrid_doesNotLeakPerformersAcrossCards() {
        val html = """
            <html>
              <body>
                <div class="thumbs">
                  <div class="item">
                    <a href="/tour/updates/Scene-One.html" title="Scene One">
                      <img src="/tour/contentthumbs/scene1.jpg" alt="Scene One" />
                    </a>
                    <a class="modelnamesut" href="/tour/models/HilaryRhodes.html">Hilary Rhodes</a>
                    <span class="scene-date">06/01/2025</span>
                  </div>
                  <div class="item">
                    <a href="/tour/updates/Scene-Two.html" title="Scene Two">
                      <img src="/tour/contentthumbs/scene2.jpg" alt="Scene Two" />
                    </a>
                    <a class="modelnamesut" href="/tour/models/PamelaRios.html">Pamela Rios</a>
                    <span class="scene-date">06/02/2025</span>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()

        val scenes = SexMexScraper.parseScenesHtml(html, "https://sexmex.xxx/tour/categories/movies.html")
        assertEquals(2, scenes.size)
        assertEquals(listOf("Hilary Rhodes"), scenes[0].femalePerformers.map { it.name })
        assertEquals(listOf("Pamela Rios"), scenes[1].femalePerformers.map { it.name })
    }

    @Test
    fun parseScenesHtml_dotInTitleAndUppercaseSlug_preservesTitleAndSplitsName() {
        val html = """
            <html>
              <body>
                <div class="updates-grid">
                  <div class="col-md-4">
                    <a href="/tour/updates/Dr-Rodriguez.html" title="Dr. Rodriguez . 05/12/2025">
                      <img src="/tour/contentthumbs/dr_rodriguez.jpg" alt="Dr. Rodriguez" />
                    </a>
                    <div class="scene-models">
                      <a href="/tour/models/CAROLINACORTEZ.html">CAROLINACORTEZ</a>
                    </div>
                  </div>
                </div>
              </body>
            </html>
        """.trimIndent()

        val scenes = SexMexScraper.parseScenesHtml(html, "https://sexmex.xxx/tour/categories/movies.html")
        assertEquals(1, scenes.size)
        val scene = scenes.first()
        assertEquals("Dr. Rodriguez", scene.title)
        assertEquals("2025-05-12", scene.date)
        assertEquals(listOf("Carolina Cortez"), scene.femalePerformers.map { it.name })
    }

    @Test
    fun findMatchingFollowedSexMexActor_isolatesStashDbFromSexMex() {
        val stashOnlyActor = ActorEntity(
            id = "stash-1",
            stashDbId = "11111111-2222-3333-4444-555555555555",
            name = "Hilary Rhodes",
            imageUrl = "https://stashdb.org/hilary.jpg"
        )
        val sexMexScene = StashScene(
            id = "https://sexmex.xxx/tour/updates/Scene-1.html",
            title = "Scene 1",
            studioId = "sexmex",
            studioName = "SexMex",
            studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
            femalePerformers = listOf(
                StashPerformer(
                    id = "https://sexmex.xxx/tour/models/HilaryRhodes.html",
                    name = "Hilary Rhodes",
                    gender = "FEMALE"
                )
            )
        )

        assertNull(
            NotificationSyncEngine.findMatchingFollowedSexMexActor(
                listOf(stashOnlyActor),
                sexMexScene
            )
        )

        val sexMexActor = ActorEntity(
            id = "sexmex-1",
            stashDbId = SexMexScraper.buildSexMexActorId(
                "https://sexmex.xxx/tour/models/HilaryRhodes.html",
                "Hilary Rhodes"
            ),
            name = "Hilary Rhodes (SexMex)",
            imageUrl = "https://stashdb.org/hilary_portrait.jpg"
        )

        val matched = NotificationSyncEngine.findMatchingFollowedSexMexActor(
            listOf(stashOnlyActor, sexMexActor),
            sexMexScene
        )
        assertNotNull(matched)
        assertEquals(sexMexActor.id, matched?.id)
    }

    @Test
    fun notificationPresentation_unfollowedVsFollowedSexMexActress() {
        val scene = StashScene(
            id = "https://sexmex.xxx/tour/updates/Fiesta-Caliente.html",
            title = "Fiesta Caliente",
            date = "2026-12-12",
            studioId = "sexmex",
            studioName = "SexMex",
            studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
            coverUrl = "https://sexmex.xxx/tour/contentthumbs/fiesta.jpg",
            femalePerformers = listOf(
                StashPerformer(
                    id = "https://sexmex.xxx/tour/models/CAMILACORTEZ.html",
                    name = "CAMILACORTEZ",
                    gender = "FEMALE"
                )
            )
        )
        val catalogueNotification = NotificationEntity(
            id = "CATALOGUE_sexmex_https://sexmex.xxx/tour/updates/Fiesta-Caliente.html",
            sceneId = scene.id,
            sceneTitle = scene.title,
            sceneCoverUrl = scene.coverUrl.orEmpty(),
            sceneDate = scene.date,
            studioId = "sexmex",
            studioName = "SexMex",
            studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
            sourceType = "CATALOGUE",
            sourceId = NotificationSyncEngine.SEXMEX_CATALOG_ID,
            sourceName = "SexMex",
            sourceImageUrl = SexMexScraper.SEXMEX_LOGO_URL,
            sceneJson = serializeStashSceneForNotification(scene)
        )

        // 1. Unfollowed in SexMex -> Studio Logo + clean performer name in metadata
        val unfollowedUi = resolveNotificationRowPresentation(
            notification = catalogueNotification,
            matchedActor = null,
            matchedStudio = null
        )
        assertFalse(unfollowedUi.isPortraitAvatar)
        assertTrue(unfollowedUi.isSexMexStudio)
        assertEquals(SexMexScraper.SEXMEX_LOGO_URL, unfollowedUi.primaryImageUrl)
        assertEquals("SexMex", unfollowedUi.displaySourceName)
        assertEquals("Camila Cortez • SexMex • 2026-12-12", unfollowedUi.metaParts)

        // 2. Previously saved as ACTOR, then unfollowed -> still switches to Studio Logo + performer name
        val oldActorNotification = catalogueNotification.copy(
            id = "ACTOR_camila_cortez_${scene.id}",
            sourceType = "ACTOR",
            sourceId = SexMexScraper.buildSexMexActorId("https://sexmex.xxx/tour/models/CAMILACORTEZ.html", "Camila Cortez"),
            sourceName = "Camila Cortez (SexMex)",
            sourceImageUrl = "https://stashdb.org/camila.jpg"
        )
        val afterUnfollowUi = resolveNotificationRowPresentation(
            notification = oldActorNotification,
            matchedActor = null,
            matchedStudio = null
        )
        assertFalse(afterUnfollowUi.isPortraitAvatar)
        assertTrue(afterUnfollowUi.isSexMexStudio)
        assertEquals(SexMexScraper.SEXMEX_LOGO_URL, afterUnfollowUi.primaryImageUrl)
        assertEquals("SexMex", afterUnfollowUi.displaySourceName)
        assertEquals("Camila Cortez • SexMex • 2026-12-12", afterUnfollowUi.metaParts)

        // 3. Followed in SexMex -> Actor portrait photo + clean performer name (even on SEXMEX_LATEST row!)
        val followedSexMexActor = ActorEntity(
            id = "sm-actor-1",
            stashDbId = SexMexScraper.buildSexMexActorId("https://sexmex.xxx/tour/models/CAMILACORTEZ.html", "Camila Cortez"),
            name = "Camila Cortez (SexMex)",
            imageUrl = "https://stashdb.org/camila_portrait.jpg"
        )
        val followedUi = resolveNotificationRowPresentation(
            notification = catalogueNotification,
            matchedActor = followedSexMexActor,
            matchedStudio = null
        )
        assertTrue(followedUi.isPortraitAvatar)
        assertFalse(followedUi.isSexMexStudio)
        assertEquals("https://stashdb.org/camila_portrait.jpg", followedUi.primaryImageUrl)
        assertEquals("Camila Cortez", followedUi.displaySourceName)
        assertEquals("SexMex • 2026-12-12", followedUi.metaParts)
        assertTrue(followedUi.canBackfillFromStashDb)
    }

    @Test
    fun systemNotificationSpec_unfollowedVsFollowedSexMex() {
        val scene = StashScene(
            id = "https://sexmex.xxx/tour/updates/Pool-Party.html",
            title = "Pool Party",
            date = "2026-12-12",
            studioId = "sexmex",
            studioName = "SexMex",
            studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
            femalePerformers = listOf(
                StashPerformer(
                    id = "https://sexmex.xxx/tour/models/CAMILACORTEZ.html",
                    name = "CAMILACORTEZ",
                    gender = "FEMALE"
                )
            )
        )
        val sceneJson = serializeStashSceneForNotification(scene)

        // Unfollowed SexMex -> OS notification shows Studio Logo and performer name in body & summary
        val unfollowedEntity = NotificationEntity(
            id = "CATALOGUE_sexmex_${scene.id}",
            sceneId = scene.id,
            sceneTitle = scene.title,
            sceneCoverUrl = "",
            sceneDate = scene.date,
            studioId = "sexmex",
            studioName = "SexMex",
            studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
            sourceType = "CATALOGUE",
            sourceId = NotificationSyncEngine.SEXMEX_CATALOG_ID,
            sourceName = "SexMex",
            sourceImageUrl = SexMexScraper.SEXMEX_LOGO_URL,
            sceneJson = sceneJson
        )
        val unfollowedSpec = SceneNotificationHelper.buildSystemNotificationDisplaySpec(unfollowedEntity)
        assertFalse(unfollowedSpec.usePortraitAvatar)
        assertTrue(unfollowedSpec.isSexMexStudioAvatarFallback)
        assertEquals(SexMexScraper.SEXMEX_LOGO_URL, unfollowedSpec.avatarUrl)
        assertEquals("New Scene • SexMex", unfollowedSpec.titleText)
        assertEquals("Camila Cortez — Pool Party (2026-12-12)", unfollowedSpec.bodyText)
        assertEquals("SexMex (Camila Cortez): Pool Party", unfollowedSpec.summaryLine)

        // Followed SexMex -> OS notification shows performer portrait and clean performer name in title
        val followedEntity = NotificationEntity(
            id = "ACTOR_camila_cortez_${scene.id}",
            sceneId = scene.id,
            sceneTitle = scene.title,
            sceneCoverUrl = "",
            sceneDate = scene.date,
            studioId = "sexmex",
            studioName = "SexMex",
            studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
            sourceType = "ACTOR",
            sourceId = SexMexScraper.buildSexMexActorId("https://sexmex.xxx/tour/models/CAMILACORTEZ.html", "Camila Cortez"),
            sourceName = "Camila Cortez",
            sourceImageUrl = "https://stashdb.org/camila_portrait.jpg",
            sceneJson = sceneJson
        )
        val followedSpec = SceneNotificationHelper.buildSystemNotificationDisplaySpec(followedEntity)
        assertTrue(followedSpec.usePortraitAvatar)
        assertFalse(followedSpec.isSexMexStudioAvatarFallback)
        assertEquals("https://stashdb.org/camila_portrait.jpg", followedSpec.avatarUrl)
        assertEquals("New Scene • Camila Cortez", followedSpec.titleText)
        assertEquals("Pool Party (2026-12-12)", followedSpec.bodyText)
    }

    @Test
    fun syncBuiltInSexMexCatalogueInternal_routesFollowedToActorPhotoAndUnfollowedToStudioLogo_andReconcilesOnUnfollow() = runTest {
        val today = "2026-12-12"
        val todayKey = SceneReleasePolicy.parseDateKey(today)!!

        // Followed SexMex actor: Hilary Rhodes
        val followedSexMexActor = ActorEntity(
            id = "sexmex-actor-hilary",
            stashDbId = SexMexScraper.buildSexMexActorId(
                "https://sexmex.xxx/tour/models/HilaryRhodes.html",
                "Hilary Rhodes"
            ),
            name = "Hilary Rhodes (SexMex)",
            imageUrl = "https://stashdb.org/hilary_portrait.jpg"
        )
        repository.insertActor(followedSexMexActor)
        repository.upsertBaseline(
            SavedCatalogBaselineEntity(
                sourceKey = NotificationSyncEngine.actorBaselineKey(followedSexMexActor),
                sourceType = "ACTOR",
                sourceName = "Hilary Rhodes",
                knownSceneIds = listOf("https://sexmex.xxx/tour/updates/old-hilary.html"),
                isBaselineInitialized = true,
                updatedAt = 1L
            )
        )
        repository.upsertBaseline(
            SavedCatalogBaselineEntity(
                sourceKey = NotificationSyncEngine.catalogueBaselineKey(NotificationSyncEngine.SEXMEX_CATALOG_ID),
                sourceType = "CATALOGUE",
                sourceName = "SexMex",
                knownSceneIds = listOf("https://sexmex.xxx/tour/updates/old-catalog.html"),
                isBaselineInitialized = true,
                updatedAt = 1L
            )
        )

        val followedScene = StashScene(
            id = "https://sexmex.xxx/tour/updates/new-hilary.html",
            title = "New Hilary Scene",
            date = today,
            studioId = "sexmex",
            studioName = "SexMex",
            studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
            coverUrl = "https://sexmex.xxx/tour/contentthumbs/hilary_new.jpg",
            femalePerformers = listOf(
                StashPerformer(
                    id = "https://sexmex.xxx/tour/models/HilaryRhodes.html",
                    name = "HILARYRHODES",
                    gender = "FEMALE"
                )
            )
        )
        val unfollowedScene = StashScene(
            id = "https://sexmex.xxx/tour/updates/new-camila.html",
            title = "New Camila Scene",
            date = today,
            studioId = "sexmex",
            studioName = "SexMex",
            studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
            coverUrl = "https://sexmex.xxx/tour/contentthumbs/camila_new.jpg",
            femalePerformers = listOf(
                StashPerformer(
                    id = "https://sexmex.xxx/tour/models/CamilaCortez.html",
                    name = "Featuring: CAMILACORTEZ",
                    gender = "FEMALE"
                )
            )
        )

        val pendingAlerts = mutableListOf<PendingSystemNotification>()
        val (insertedCount, _) = NotificationSyncEngine.syncBuiltInSexMexCatalogueInternal(
            context = context,
            repository = repository,
            settings = SettingsEntity(),
            fetchedScenesOverride = listOf(followedScene, unfollowedScene),
            pendingAlertsOut = pendingAlerts,
            todayDateKey = todayKey
        )

        assertEquals(2, insertedCount)
        assertEquals(2, pendingAlerts.size)

        val stored = repository.getAllNotificationsOnce().associateBy { it.sceneId }
        val hilaryNotif = stored[followedScene.id]!!
        assertEquals("ACTOR", hilaryNotif.sourceType)
        assertEquals("Hilary Rhodes", hilaryNotif.sourceName)
        assertEquals("https://stashdb.org/hilary_portrait.jpg", hilaryNotif.sourceImageUrl)

        val camilaNotif = stored[unfollowedScene.id]!!
        assertEquals("CATALOGUE", camilaNotif.sourceType)
        assertEquals("SexMex", camilaNotif.sourceName)
        assertEquals(SexMexScraper.SEXMEX_LOGO_URL, camilaNotif.sourceImageUrl)
        assertEquals(
            listOf("Camila Cortez"),
            NotificationSyncEngine.extractCleanSexMexPerformerNames(camilaNotif.sceneJson)
        )

        // Now unfollow Hilary Rhodes and reconcile -> her notification switches to SexMex Studio Logo
        // while keeping "Hilary Rhodes" visible as performer name in metadata & OS notification!
        repository.deleteActorById(followedSexMexActor.id)
        NotificationSyncEngine.reconcileSexMexNotifications(context, repository)

        val updatedStored = repository.getAllNotificationsOnce().associateBy { it.sceneId }
        val downgradedHilary = updatedStored[followedScene.id]!!
        assertEquals("CATALOGUE", downgradedHilary.sourceType)
        assertEquals("SexMex", downgradedHilary.sourceName)
        assertEquals(SexMexScraper.SEXMEX_LOGO_URL, downgradedHilary.sourceImageUrl)
        val osSpecAfterUnfollow = SceneNotificationHelper.buildSystemNotificationDisplaySpec(downgradedHilary)
        assertFalse(osSpecAfterUnfollow.usePortraitAvatar)
        assertTrue(osSpecAfterUnfollow.isSexMexStudioAvatarFallback)
        assertEquals("Hilary Rhodes — New Hilary Scene ($today)", osSpecAfterUnfollow.bodyText)
    }
}
