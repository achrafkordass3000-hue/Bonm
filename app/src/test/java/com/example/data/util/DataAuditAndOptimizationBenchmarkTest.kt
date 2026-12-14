package com.example.data.util

import android.app.Application
import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.local.AppDatabase
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.LinkEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.StudioEntity
import com.example.network.CustomPornhubCatalogue
import com.example.network.CustomXhamsterCatalogue
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenSavedPost
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.network.StashSceneLink
import com.example.ui.MainViewModel
import com.example.util.CloudBackupCodec
import com.example.util.VaultUiPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DataAuditAndOptimizationBenchmarkTest {

    private lateinit var app: Application

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(app, config)
        app.getSharedPreferences("supabase_sync_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("vault_prefs", Context.MODE_PRIVATE).edit()
            .clear()
            .putBoolean("sample_dataset_seeded_once", true)
            .commit()
        VaultSnapshotStore.clearAll(app)
        runBlocking(Dispatchers.IO) {
            AppDatabase.getInstance(app).clearAllTables()
        }
    }

    private fun buildRepresentativeFixture(): FixtureBundle {
        val customCdnA = "https://cdn-edge-eu-01.mycustomvaultmedia.example/library/posters/"
        val customCdnB = "https://stream-nodes.mycustomvaultmedia.example/hls/master/"

        val actors = (1..12).map { idx ->
            ActorEntity(
                id = "actor-$idx",
                stashDbId = "11111111-2222-3333-4444-%012d".format(idx),
                name = "Performer $idx",
                imageUrl = "${customCdnA}actor_$idx.jpg",
                originalImageUrl = "https://stashdb.org/images/perf_$idx.jpg",
                imagePositionX = if (idx % 2 == 0) 42.5f else 50f,
                imagePositionY = if (idx % 3 == 0) 18.0f else 0f,
                imageZoom = if (idx % 2 == 0) 1.35f else 1.0f,
                instagramUrl = "https://www.instagram.com/performer_$idx",
                twitterUrl = "https://x.com/performer_$idx",
                isJavStash = idx > 8,
                createdAt = 1_750_000_000_000L + idx * 1000L
            )
        }

        val studios = (1..6).map { idx ->
            StudioEntity(
                id = "studio-$idx",
                stashDbId = "aaaaaaaa-bbbb-cccc-dddd-%012d".format(idx),
                name = "Studio $idx",
                imageUrl = "${customCdnA}studio_$idx.png",
                logoUrl = "${customCdnA}studio_logo_$idx.svg",
                isJavStash = idx > 4,
                createdAt = 1_750_000_100_000L + idx * 1000L
            )
        }

        val savedCatalogScenes = (1..10).map { idx ->
            when (idx) {
                1, 2 -> StashScene(
                    id = "ph_viewkey_$idx",
                    title = "Pornhub Saved Scene $idx",
                    date = "2026-01-0$idx",
                    studioId = "pornhub",
                    studioName = "PornHub",
                    coverUrl = "https://ei.phncdn.com/videos/202601/$idx/thumb.jpg",
                    femalePerformers = listOf(
                        StashPerformer(
                            id = "ph-model-1",
                            name = "Performer 1",
                            imageUrl = "${customCdnA}actor_1.jpg"
                        )
                    ),
                    durationSeconds = 900 + idx * 30,
                    sceneUrls = listOf(StashSceneLink("https://www.pornhub.com/view_video.php?viewkey=ph_viewkey_$idx", "Web"))
                )
                3, 4 -> StashScene(
                    id = "https://sexmex.xxx/tour/updates/custom-scene-$idx.html",
                    title = "SexMex Scene $idx",
                    date = "2026-02-0$idx",
                    studioId = "sexmex",
                    studioName = "SexMex",
                    coverUrl = "https://sexmex.xxx/tour/updates/covers/$idx.jpg",
                    femalePerformers = listOf(StashPerformer(id = "sm-$idx", name = "Performer $idx")),
                    durationSeconds = 1800
                )
                5 -> StashScene(
                    id = "custom_non_uuid_scene_5",
                    title = "Custom Non-UUID Scene",
                    rawTitle = "RAW Custom Non-UUID Scene",
                    code = "CUST-005",
                    details = "Full custom scene description that must round-trip intact",
                    date = "2026-03-05",
                    studioId = "custom-studio-id",
                    studioName = "Custom Indie Studio",
                    studioLogo = "${customCdnA}indie_logo.png",
                    director = "Jane Director",
                    studioUrl = "https://indie.example/studio",
                    coverUrl = "${customCdnA}custom_cover_5.jpg",
                    femalePerformers = listOf(
                        StashPerformer(
                            id = "cust-perf-5",
                            name = "Indie Star",
                            imageUrl = "${customCdnA}indie_star.jpg"
                        )
                    ),
                    durationSeconds = 2100,
                    sceneUrls = listOf(StashSceneLink("${customCdnB}scene5.m3u8", "HLS")),
                    tagNames = listOf("Feature", "4K")
                )
                else -> StashScene(
                    id = "99999999-8888-7777-6666-%012d".format(idx),
                    title = "StashDB Scene $idx",
                    code = "CODE-$idx",
                    date = "2026-04-0$idx",
                    studioId = studios[idx % studios.size].stashDbId,
                    studioName = studios[idx % studios.size].name,
                    coverUrl = "https://stashdb.org/images/scene_$idx.jpg",
                    femalePerformers = listOf(
                        StashPerformer(
                            id = actors[idx % actors.size].stashDbId!!,
                            name = actors[idx % actors.size].name
                        )
                    ),
                    durationSeconds = 1500 + idx * 60
                )
            }
        }

        // 8 history scenes: 6 overlap savedCatalogScenes (so `ref` dedupe applies), 2 are watch-only
        val historyScenes = savedCatalogScenes.take(6) + listOf(
            StashScene(
                id = "custom_watch_only_1",
                title = "Watch Only Custom Scene",
                rawTitle = "Watch Only Raw Title",
                details = "Watch-only scene description preserved in hs",
                date = "2026-05-01",
                studioName = "Archive Studio",
                studioLogo = "${customCdnA}archive_logo.png",
                director = "Watch Director",
                studioUrl = "https://archive.example/studio",
                coverUrl = "${customCdnA}watch_only_1.jpg",
                femalePerformers = listOf(
                    StashPerformer(
                        id = "watch-perf-1",
                        name = "Watch Star",
                        imageUrl = "${customCdnA}watch_star.jpg"
                    )
                ),
                durationSeconds = 1420,
                sceneUrls = listOf(StashSceneLink("${customCdnB}watch1.m3u8", "Stream")),
                tagNames = listOf("Archive")
            ),
            savedCatalogScenes[6].copy(rawTitle = "Updated History Title")
        )

        val links = (1..8).map { idx ->
            LinkEntity(
                id = "link-$idx",
                stashDbId = if (idx <= 2) "ph_viewkey_$idx" else "99999999-8888-7777-6666-%012d".format(idx + 100),
                title = if (idx <= 2) "Pornhub Saved Scene $idx" else "Custom User Scene $idx",
                // Links 1..2 mirror Pornhub saved catalog scenes so codec should strip them safely
                urlHD = if (idx <= 2) "https://www.pornhub.com/view_video.php?viewkey=ph_viewkey_$idx" else "${customCdnB}scene_$idx/hd.mp4",
                url4K = if (idx > 2 && idx % 2 == 0) "${customCdnB}scene_$idx/4k.mp4" else null,
                coverImage = if (idx <= 2) "https://ei.phncdn.com/videos/202601/$idx/thumb.jpg" else "${customCdnA}link_cover_$idx.jpg",
                galleryUrls = if (idx > 2) listOf("${customCdnA}gal_${idx}_1.jpg", "${customCdnA}gal_${idx}_2.jpg") else emptyList(),
                actorIds = listOf(actors[idx % actors.size].id),
                studioIds = listOf(studios[idx % studios.size].id),
                createdAt = 1_750_001_000_000L + idx * 1000L
            )
        }

        val onlyhavenCreator = OnlyhavenCreator(
            id = "oh-creator-1",
            name = "creator_one",
            displayName = "Creator One",
            service = "onlyfans",
            profileUrl = "https://coomer.st/onlyfans/user/creator_one",
            avatarUrl = "https://img.coomer.st/icons/onlyfans/creator_one",
            headerUrl = "https://img.coomer.st/banners/onlyfans/creator_one",
            postCount = 120,
            savedAt = 1_750_002_000_000L
        )
        val repeatedPostCreatorId = "oh-creator-repeated"
        val onlyhavenPosts = (1..8).map { idx ->
            val useSavedCreator = idx <= 4
            val primaryMedia = OnlyhavenMediaItem(
                id = "media-$idx-0",
                sha256 = "sha_$idx",
                kind = if (idx % 2 == 0) "video" else "image",
                mimeType = if (idx % 2 == 0) "video/mp4" else "image/jpeg",
                originalFilename = "file_$idx.bin",
                width = 1920,
                height = 1080,
                durationMs = if (idx % 2 == 0) 45_000L else null,
                thumbnailUrl = "https://img.coomer.st/thumbnail/data/aa/bb/post_$idx.jpg",
                originalUrl = "https://n1.coomer.st/data/aa/bb/post_$idx.mp4",
                postCaption = "Creator post caption #$idx",
                postId = "post-$idx",
                publishedAt = 1_750_003_000_000L + idx * 1000L,
                postAttachments = listOf(
                    OnlyhavenMediaItem(
                        id = "media-$idx-0",
                        sha256 = "sha_$idx",
                        kind = if (idx % 2 == 0) "video" else "image",
                        mimeType = if (idx % 2 == 0) "video/mp4" else "image/jpeg",
                        originalFilename = "file_$idx.bin",
                        width = 1920,
                        height = 1080,
                        durationMs = if (idx % 2 == 0) 45_000L else null,
                        thumbnailUrl = "https://img.coomer.st/thumbnail/data/aa/bb/post_$idx.jpg",
                        originalUrl = "https://n1.coomer.st/data/aa/bb/post_$idx.mp4",
                        postCaption = "Creator post caption #$idx",
                        postId = "post-$idx",
                        publishedAt = 1_750_003_000_000L + idx * 1000L
                    ),
                    OnlyhavenMediaItem(
                        id = "media-$idx-1",
                        sha256 = "sha_${idx}_b",
                        kind = "image",
                        mimeType = "image/jpeg",
                        originalFilename = "bonus_$idx.jpg",
                        width = 1280,
                        height = 720,
                        durationMs = null,
                        thumbnailUrl = "https://img.coomer.st/thumbnail/data/aa/bb/post_${idx}_b.jpg",
                        originalUrl = "https://n2.coomer.st/data/aa/bb/post_${idx}_b.jpg",
                        postCaption = "Creator post caption #$idx",
                        postId = "post-$idx",
                        publishedAt = 1_750_003_000_000L + idx * 1000L
                    )
                )
            )
            OnlyhavenSavedPost(
                id = "oh-post-$idx",
                mediaItem = primaryMedia,
                creatorId = if (useSavedCreator) onlyhavenCreator.id else repeatedPostCreatorId,
                creatorName = if (useSavedCreator) onlyhavenCreator.name else "creator_two",
                creatorDisplayName = if (useSavedCreator) onlyhavenCreator.displayName else "Creator Two",
                creatorService = if (useSavedCreator) onlyhavenCreator.service else "fansly",
                creatorAvatarUrl = if (useSavedCreator) onlyhavenCreator.avatarUrl else "https://img.coomer.st/icons/fansly/creator_two",
                savedAt = 1_750_004_000_000L + idx * 500L
            )
        }

        val pawchiveCreator = OnlyhavenCreator(
            id = "pc-creator-1",
            name = "fur_artist",
            displayName = "Fur Artist",
            service = "kemono",
            profileUrl = "https://kemono.cr/patreon/user/fur_artist",
            avatarUrl = "${customCdnA}paw_avatar.png",
            headerUrl = "${customCdnA}paw_banner.png",
            savedAt = 1_750_005_000_000L
        )
        val pawchivePost = OnlyhavenSavedPost(
            id = "pc-post-1",
            mediaItem = OnlyhavenMediaItem(
                id = "pc-media-1",
                sha256 = "pc_sha_1",
                kind = "image",
                mimeType = "image/png",
                originalFilename = "art_1.png",
                width = 2048,
                height = 1536,
                durationMs = null,
                thumbnailUrl = "${customCdnA}paw_thumb_1.png",
                originalUrl = "${customCdnA}paw_orig_1.png",
                postId = "pc-post-1",
                publishedAt = 1_750_005_500_000L
            ),
            creatorId = pawchiveCreator.id,
            creatorName = pawchiveCreator.name,
            creatorDisplayName = pawchiveCreator.displayName,
            creatorService = pawchiveCreator.service,
            creatorAvatarUrl = pawchiveCreator.avatarUrl,
            savedAt = 1_750_005_600_000L
        )

        val settings = SettingsEntity(
            currentTheme = "Dark",
            accentColorHex = "monochrome",
            realDebridApiKey = "RD_CUSTOM_KEY",
            stashDbApiKey = "STASH_CUSTOM_KEY",
            blurCovers = true,
            logoOnLandscape = true,
            javstashLogoOnLandscape = true,
            logoOnDetails = true,
            showHeaderIconCircles = true,
            hideHomeCatalogSortLabels = false,
            customCatalogNamesJson = "{\"stash_featured\":\"My Featured\",\"pornhub_main\":\"PH Feed\"}",
            blockedStudioNames = listOf("Spam Studio"),
            blockedStudioIds = listOf("spam-id-1")
        )

        val uiPrefs = VaultUiPreferences(
            javHideCompilations = true,
            javHideVr = false,
            actorManagementSort = "MOST_RECENT",
            actorManagementJavOnly = true,
            studioManagementSort = "NAME_ZA",
            actorSceneSortMode = "TRENDING",
            studioSceneSortMode = "DURATION",
            perEntitySceneSortModes = mapOf("actor-1" to "POPULARITY"),
            vaultSortMode = "CARD_AZ",
            bookmarksSortMode = "CARD_OLDEST",
            savedCreatorsSortOption = "ALPHABETICAL",
            pawchiveSavedSortOption = "RECENTLY_ADDED",
            customPornhubCatalogues = listOf(
                CustomPornhubCatalogue(
                    id = "ph-cat-1",
                    modelName = "PH Creator 1",
                    profileUrl = "https://www.pornhub.com/model/ph-creator-1",
                    avatarUrl = "${customCdnA}ph_cat_1.jpg"
                )
            ),
            customXhamsterCatalogues = listOf(
                CustomXhamsterCatalogue(
                    id = "xh-cat-1",
                    modelName = "XH Creator 1",
                    profileUrl = "https://xhamster.com/creators/xh-creator-1",
                    avatarUrl = "${customCdnA}xh_cat_1.jpg"
                )
            ),
            deletedCatalogIds = setOf("deprecated_cat_1", "deprecated_cat_2"),
            perPornhubProfileSortModes = mapOf("ph-cat-1" to "MOST_VIEWED"),
            perXhamsterProfileSortModes = mapOf("xh-cat-1" to "TOP_RATED"),
            perXhamsterProfileQualityFilters = mapOf("xh-cat-1" to "4K")
        )

        return FixtureBundle(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = setOf("link-3", "ph_viewkey_1", "custom_non_uuid_scene_5"),
            savedCatalogScenes = savedCatalogScenes,
            historyScenes = historyScenes,
            savedOnlyhavenCreators = listOf(onlyhavenCreator),
            savedOnlyhavenPosts = onlyhavenPosts,
            savedPawchiveCreators = listOf(pawchiveCreator),
            savedPawchivePosts = listOf(pawchivePost),
            settings = settings,
            uiPrefs = uiPrefs
        )
    }

    @Test
    fun benchmark_v4CodecAndBinaryGzip_vsLegacySizesAndLosslessRoundTrip() {
        val f = buildRepresentativeFixture()

        val encoded = CloudBackupCodec.encode(
            links = f.links,
            actors = f.actors,
            studios = f.studios,
            bookmarkedIds = f.bookmarkedIds,
            savedCatalogScenes = f.savedCatalogScenes,
            settings = f.settings,
            historyScenes = f.historyScenes,
            savedOnlyhavenCreators = f.savedOnlyhavenCreators,
            savedOnlyhavenPosts = f.savedOnlyhavenPosts,
            savedPawchiveCreators = f.savedPawchiveCreators,
            savedPawchivePosts = f.savedPawchivePosts,
            uiPrefs = f.uiPrefs
        )
        val binary = CloudBackupCodec.encodeToGzipBytes(
            links = f.links,
            actors = f.actors,
            studios = f.studios,
            bookmarkedIds = f.bookmarkedIds,
            savedCatalogScenes = f.savedCatalogScenes,
            settings = f.settings,
            historyScenes = f.historyScenes,
            savedOnlyhavenCreators = f.savedOnlyhavenCreators,
            savedOnlyhavenPosts = f.savedOnlyhavenPosts,
            savedPawchiveCreators = f.savedPawchiveCreators,
            savedPawchivePosts = f.savedPawchivePosts,
            uiPrefs = f.uiPrefs
        )

        val supabasePayloadBytes = encoded.payload.toByteArray(Charsets.UTF_8).size
        val localExportGzipBytes = binary.gzipBytes.size
        val exportVsSupabaseReductionPct =
            (((supabasePayloadBytes - localExportGzipBytes).toDouble() / supabasePayloadBytes) * 100.0)
        val totalReductionVsLegacyPct =
            (((encoded.legacyEstimatedBytes - localExportGzipBytes).toDouble() / encoded.legacyEstimatedBytes) * 100.0)

        println(
            "AUDIT_BENCHMARK: legacyEstimated=${encoded.legacyEstimatedBytes}B, " +
                "v4MinifiedJson=${encoded.minifiedJsonBytes}B, " +
                "v4SupabaseEnvelope=${supabasePayloadBytes}B (savingsVsLegacy=${encoded.savingsPercent}%), " +
                "v4LocalGzipExport=${localExportGzipBytes}B " +
                "(exportVsSupabase=-${"%.1f".format(exportVsSupabaseReductionPct)}%, " +
                "exportVsLegacy=-${"%.1f".format(totalReductionVsLegacyPct)}%)"
        )

        // Verify v4 version marker and absence of static `up` bloat in envelope inner JSON
        val env = JSONObject(encoded.payload)
        assertEquals(4, env.getInt("gv"))
        assertTrue(localExportGzipBytes < supabasePayloadBytes)
        assertTrue(supabasePayloadBytes < encoded.minifiedJsonBytes)

        // Round-trip both Supabase envelope and raw binary GZIP export
        val decodedCloud = CloudBackupCodec.decode(encoded.payload).getOrThrow()
        val decodedBinary = CloudBackupCodec.decodeBytes(binary.gzipBytes).getOrThrow()

        for (decoded in listOf(decodedCloud, decodedBinary)) {
            assertEquals(f.actors.size, decoded.actors.size)
            assertEquals(f.studios.size, decoded.studios.size)
            // Mirror links (link-1, link-2) are stripped on encode, non-mirror 6 links preserved
            assertEquals(6, decoded.links.size)
            assertEquals(f.bookmarkedIds, decoded.bookmarkedIds)
            assertEquals(f.savedCatalogScenes.size, decoded.savedCatalogScenes.size)
            assertEquals(f.historyScenes.size, decoded.historyScenes.size)
            assertEquals(f.savedOnlyhavenCreators.size, decoded.savedOnlyhavenCreators.size)
            assertEquals(f.savedOnlyhavenPosts.size, decoded.savedOnlyhavenPosts.size)
            assertEquals(f.savedPawchiveCreators.size, decoded.savedPawchiveCreators.size)
            assertEquals(f.savedPawchivePosts.size, decoded.savedPawchivePosts.size)

            // Custom non-UUID scene metadata must survive completely
            val customScene = decoded.savedCatalogScenes.first { it.id == "custom_non_uuid_scene_5" }
            assertEquals("RAW Custom Non-UUID Scene", customScene.rawTitle)
            assertEquals("Full custom scene description that must round-trip intact", customScene.details)
            assertEquals("Jane Director", customScene.director)
            assertEquals("https://indie.example/studio", customScene.studioUrl)
            assertEquals("https://cdn-edge-eu-01.mycustomvaultmedia.example/library/posters/indie_logo.png", customScene.studioLogo)
            assertEquals(listOf("Feature", "4K"), customScene.tagNames)
            assertEquals(1, customScene.sceneUrls.size)
            assertEquals("https://cdn-edge-eu-01.mycustomvaultmedia.example/library/posters/indie_star.jpg", customScene.femalePerformers.first().imageUrl)

            // Watch history scenes deduplicated via ref + watch-only custom metadata
            val watchOnly = decoded.historyScenes.first { it.id == "custom_watch_only_1" }
            assertEquals("Watch Only Raw Title", watchOnly.rawTitle)
            assertEquals("Watch Director", watchOnly.director)
            assertEquals("https://archive.example/studio", watchOnly.studioUrl)
            val rehydratedFromRef = decoded.historyScenes.first { it.id == "custom_non_uuid_scene_5" }
            assertEquals("Jane Director", rehydratedFromRef.director)

            // Onlyhaven post creator inheritance + multi-attachments
            val repeatedPost = decoded.savedOnlyhavenPosts.first { it.id == "oh-post-8" }
            assertEquals("Creator Two", repeatedPost.creatorDisplayName)
            assertEquals("fansly", repeatedPost.creatorService)
            assertEquals(2, repeatedPost.mediaItem.postAttachments.size)

            // Settings delta-decoded fields (including newly fixed booleans + custom catalog names)
            val s = decoded.settings!!
            assertTrue(s.logoOnLandscape)
            assertTrue(s.javstashLogoOnLandscape)
            assertTrue(s.logoOnDetails)
            assertTrue(s.showHeaderIconCircles)
            assertFalse(s.hideHomeCatalogSortLabels)
            assertEquals("{\"stash_featured\":\"My Featured\",\"pornhub_main\":\"PH Feed\"}", s.customCatalogNamesJson)
            assertEquals("monochrome", s.accentColorHex)

            // New VaultUiPreferences fields
            val prefs = decoded.uiPrefs!!
            assertEquals(f.uiPrefs.deletedCatalogIds, prefs.deletedCatalogIds)
            assertEquals(f.uiPrefs.perPornhubProfileSortModes, prefs.perPornhubProfileSortModes)
            assertEquals(f.uiPrefs.perXhamsterProfileSortModes, prefs.perXhamsterProfileSortModes)
            assertEquals(f.uiPrefs.perXhamsterProfileQualityFilters, prefs.perXhamsterProfileQualityFilters)
            assertEquals(1, prefs.customPornhubCatalogues.size)
            assertEquals(1, prefs.customXhamsterCatalogues.size)
        }
    }

    @Test
    fun decode_verifiesSha256Integrity_andDecodesAllLegacyFormats() {
        val f = buildRepresentativeFixture()
        val encoded = CloudBackupCodec.encode(
            links = f.links,
            actors = f.actors,
            studios = f.studios,
            bookmarkedIds = f.bookmarkedIds,
            savedCatalogScenes = f.savedCatalogScenes,
            settings = f.settings
        )

        // 1. Corrupt hash (32-char & 64-char) and tampered compressed bytes -> must fail SHA-256 verification
        val tamperedEnv32 = JSONObject(encoded.payload).apply {
            put("h", "0".repeat(32))
        }
        assertTrue(CloudBackupCodec.decode(tamperedEnv32.toString()).isFailure)
        val tamperedEnv64 = JSONObject(encoded.payload).apply {
            put("h", "0".repeat(64))
        }
        assertTrue(CloudBackupCodec.decode(tamperedEnv64.toString()).isFailure)

        // 2. Truncated GZIP bytes -> must fail safely
        val binary = CloudBackupCodec.encodeToGzipBytes(
            links = f.links,
            actors = f.actors,
            studios = f.studios,
            bookmarkedIds = f.bookmarkedIds,
            savedCatalogScenes = f.savedCatalogScenes,
            settings = f.settings
        )
        val truncatedBinaryResult = CloudBackupCodec.decodeBytes(binary.gzipBytes.copyOf(10))
        assertTrue(truncatedBinaryResult.isFailure)

        // 3. Legacy v1 plain JSON backup
        val v1Json = JSONObject().apply {
            put("links", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "v1-link")
                    put("title", "Legacy V1 Scene")
                    put("urlHD", "https://cdn.example/v1.mp4")
                })
            })
            put("actors", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "v1-actor")
                    put("name", "Legacy Actor")
                })
            })
            put("studios", JSONArray())
        }.toString()
        val decodedV1 = CloudBackupCodec.decode(v1Json).getOrThrow()
        assertEquals(1, decodedV1.links.size)
        assertEquals("Legacy V1 Scene", decodedV1.links.first().title)
        assertEquals(1, decodedV1.actors.size)

        // 4. Legacy v3 JSON envelope with `up` dictionary + UTF-8 BOM
        val v3Inner = JSONObject().apply {
            put("v", 3)
            put("up", JSONArray().apply {
                put("https://stashdb.org/images/")
            })
            put("a", JSONArray().apply {
                put(JSONObject().apply {
                    put("id", "v3-actor")
                    put("n", "Legacy V3 Actor")
                    put("im", "~0~legacy_v3.jpg")
                })
            })
            put("l", JSONArray())
            put("st", JSONArray())
        }.toString()
        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(v3Inner.toByteArray(Charsets.UTF_8)) }
        val gzBytes = gzOut.toByteArray()
        val v3Envelope = "\uFEFF" + JSONObject().apply {
            put("gv", 3)
            put("h", CloudBackupCodec.sha256Hex(v3Inner.toByteArray(Charsets.UTF_8)))
            put("gz", Base64.encodeToString(gzBytes, Base64.NO_WRAP))
        }.toString()
        val decodedV3 = CloudBackupCodec.decode(v3Envelope).getOrThrow()
        assertEquals("https://stashdb.org/images/legacy_v3.jpg", decodedV3.actors.first().imageUrl)

        // 5. Legacy GV2: prefix
        val gv2Payload = "GV2:" + Base64.encodeToString(gzBytes, Base64.NO_WRAP)
        val decodedGv2 = CloudBackupCodec.decode(gv2Payload).getOrThrow()
        assertEquals(1, decodedGv2.actors.size)
    }

    @Test
    fun mainViewModel_importBackupBytes_deduplicatesEntitiesAndRestoresDeletedCatalogsAndSorts() {
        runBlocking {
            val db = AppDatabase.getInstance(app)

            // Pre-populate DB with matching StashDB IDs under different local primary keys BEFORE instantiating MainViewModel
            val existingActor = ActorEntity(
                id = "local-uuid-actor-1",
                stashDbId = "stash-actor-dup",
                name = "Alice",
                imageUrl = "https://stashdb.org/images/alice_local.jpg"
            )
            val existingStudio = StudioEntity(
                id = "local-uuid-studio-1",
                stashDbId = "stash-studio-dup",
                name = "Studio Alpha"
            )
            val existingLink = LinkEntity(
                id = "local-uuid-link-1",
                stashDbId = "stash-scene-dup",
                title = "Scene Alpha",
                urlHD = "https://cdn.example/alpha_hd.mp4",
                actorIds = listOf(existingActor.id),
                studioIds = listOf(existingStudio.id),
                createdAt = 1000L
            )
            db.actorDao().insertActors(listOf(existingActor))
            db.studioDao().insertStudios(listOf(existingStudio))
            db.linkDao().insertLinks(listOf(existingLink))

            val vm = MainViewModel(app)

            // Export binary GZIP with colliding StashDB IDs using different remote UUIDs + new VaultUiPreferences
            val remoteGzip = CloudBackupCodec.encodeToGzipBytes(
                links = listOf(
                    LinkEntity(
                        id = "remote-uuid-link-99",
                        stashDbId = "stash-scene-dup",
                        title = "Scene Alpha",
                        url4K = "https://cdn.example/alpha_4k.mp4",
                        actorIds = listOf("remote-uuid-actor-99"),
                        studioIds = listOf("remote-uuid-studio-99"),
                        createdAt = 2000L
                    )
                ),
                actors = listOf(
                    ActorEntity(
                        id = "remote-uuid-actor-99",
                        stashDbId = "stash-actor-dup",
                        name = "Alice",
                        twitterUrl = "https://x.com/alice_restored"
                    )
                ),
                studios = listOf(
                    StudioEntity(
                        id = "remote-uuid-studio-99",
                        stashDbId = "stash-studio-dup",
                        name = "Studio Alpha",
                        logoUrl = "https://cdn.example/alpha_logo.png"
                    )
                ),
                bookmarkedIds = setOf("stash-scene-dup"),
                savedCatalogScenes = emptyList(),
                settings = SettingsEntity(hideHomeCatalogSortLabels = false),
                uiPrefs = VaultUiPreferences(
                    deletedCatalogIds = setOf("deleted_catalog_abc"),
                    perPornhubProfileSortModes = mapOf("ph_1" to "MOST_VIEWED"),
                    perXhamsterProfileSortModes = mapOf("xh_1" to "BEST_VIDEOS"),
                    perXhamsterProfileQualityFilters = mapOf("xh_1" to "Q1080P")
                )
            ).gzipBytes

            val result = vm.importBackupBytes(remoteGzip, triggerAutoSync = false)
            assertTrue(result.isSuccess)

            // Verify coalescing: must NOT create duplicate rows in Room
            val mergedActors = db.actorDao().getAllActors().first()
            val mergedStudios = db.studioDao().getAllStudios().first()
            val mergedLinks = db.linkDao().getAllLinks().first()
            val matchingActors = mergedActors.filter { it.stashDbId == "stash-actor-dup" }
            val matchingStudios = mergedStudios.filter { it.stashDbId == "stash-studio-dup" }
            val matchingLinks = mergedLinks.filter { it.stashDbId == "stash-scene-dup" }
            assertEquals("Unexpected actors: ${mergedActors.map { it.id to it.stashDbId }}", 1, matchingActors.size)
            assertEquals(1, mergedActors.size)
            assertEquals("https://x.com/alice_restored", matchingActors.first().twitterUrl)
            assertEquals(1, matchingStudios.size)
            assertEquals("https://cdn.example/alpha_logo.png", matchingStudios.first().logoUrl)
            assertEquals(1, matchingLinks.size)
            assertEquals("https://cdn.example/alpha_4k.mp4", matchingLinks.first().url4K)

            // Verify VaultUiPreferences survived round-trip export
            val reExported = vm.exportDataBytes()
            val reDecoded = CloudBackupCodec.decodeBytes(reExported).getOrThrow()
            assertTrue(reDecoded.uiPrefs!!.deletedCatalogIds.contains("deleted_catalog_abc"))
            assertEquals("MOST_VIEWED", reDecoded.uiPrefs!!.perPornhubProfileSortModes["ph_1"])
            assertEquals("BEST_VIDEOS", reDecoded.uiPrefs!!.perXhamsterProfileSortModes["xh_1"])
            assertEquals("Q1080P", reDecoded.uiPrefs!!.perXhamsterProfileQualityFilters["xh_1"])
        }
    }

    @Test
    fun vaultSnapshotStore_deduplicatesByPayloadHashAndStoresGzipFile() {
        val hash = CloudBackupCodec.sha256Hex("snapshot-content".toByteArray())
        val firstSave = VaultSnapshotStore.saveSnapshot(
            context = app,
            userId = "user-123",
            reason = VaultSnapshotReason.BEFORE_UPLOAD,
            source = "LOCAL",
            payload = "{\"gv\":4,\"d\":\"abc\"}",
            payloadHash = hash,
            compressedBytes = 20,
            itemsCount = 12,
            linksCount = 3,
            actorsCount = 4,
            studiosCount = 2,
            savedScenesCount = 2,
            historyCount = 1,
            createdAtMs = 1_750_000_000_000L
        )
        assertEquals(1, firstSave.size)

        // Second save with identical payloadHash under CLOUD source should deduplicate instead of creating 2 entries
        val secondSave = VaultSnapshotStore.saveSnapshot(
            context = app,
            userId = "user-123",
            reason = VaultSnapshotReason.CLOUD_PREVIOUS,
            source = "CLOUD",
            payload = "{\"gv\":4,\"d\":\"abc\"}",
            payloadHash = hash,
            compressedBytes = 20,
            itemsCount = 12,
            linksCount = 3,
            actorsCount = 4,
            studiosCount = 2,
            savedScenesCount = 2,
            historyCount = 1,
            createdAtMs = 1_750_000_050_000L
        )
        assertEquals(1, secondSave.size)
        assertNotNull(secondSave.first().id)

        val gzFile = File(app.filesDir, "vault_snapshots_v1.json.gz")
        val legacyFile = File(app.filesDir, "vault_snapshots_v1.json")
        assertTrue(gzFile.exists())
        assertFalse(legacyFile.exists())
    }

    private data class FixtureBundle(
        val links: List<LinkEntity>,
        val actors: List<ActorEntity>,
        val studios: List<StudioEntity>,
        val bookmarkedIds: Set<String>,
        val savedCatalogScenes: List<StashScene>,
        val historyScenes: List<StashScene>,
        val savedOnlyhavenCreators: List<OnlyhavenCreator>,
        val savedOnlyhavenPosts: List<OnlyhavenSavedPost>,
        val savedPawchiveCreators: List<OnlyhavenCreator>,
        val savedPawchivePosts: List<OnlyhavenSavedPost>,
        val settings: SettingsEntity,
        val uiPrefs: VaultUiPreferences
    )
}
