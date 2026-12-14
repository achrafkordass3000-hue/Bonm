package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverters
import com.example.data.TestDefaults
import com.example.data.local.converters.RoomConverters

@Entity(
    tableName = "links",
    indices = [
        Index(name = "idx_links_createdAt", value = ["createdAt"]),
        Index(name = "idx_links_stashDbId", value = ["stashDbId"])
    ]
)
@TypeConverters(RoomConverters::class)
data class LinkEntity(
    @PrimaryKey val id: String,
    val stashDbId: String? = null,
    val title: String,
    val urlHD: String? = null,
    val url4K: String? = null,
    val urlVR: String? = null,
    val magnet: String? = null,
    val magnet4K: String? = null,
    val magnetVR: String? = null,
    val torrentUrlHD: String? = null,
    val torrentUrl4K: String? = null,
    val torrentUrlVR: String? = null,
    val torrentSiteName: String? = null,
    val coverImage: String = "",
    val coverOffset: Float = 50f,
    val aspectRatio: String = "16:9",
    val galleryUrls: List<String> = emptyList(),
    val originalGalleryUrls: List<String> = emptyList(),
    val qualityPreference: String = "original",
    val galleryScraperUrl: String? = null,
    val actorIds: List<String> = emptyList(),
    val studioIds: List<String> = emptyList(),
    val assignedDate: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "actors",
    indices = [
        Index(name = "idx_actors_name", value = ["name"]),
        Index(name = "idx_actors_isJavStash", value = ["isJavStash"])
    ]
)
@TypeConverters(RoomConverters::class)
data class ActorEntity(
    @PrimaryKey val id: String,
    val stashDbId: String? = null,
    val name: String,
    val imageUrl: String = "",
    val originalImageUrl: String? = null,
    val imagePositionX: Float = 50f,
    val imagePositionY: Float = 0f,
    val imageZoom: Float = 1.0f,
    val instagramUrl: String? = null,
    val twitterUrl: String? = null,
    val onlyFansUrl: String? = null,
    val isJavStash: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "studios",
    indices = [
        Index(name = "idx_studios_name", value = ["name"]),
        Index(name = "idx_studios_isJavStash", value = ["isJavStash"])
    ]
)
data class StudioEntity(
    @PrimaryKey val id: String,
    val stashDbId: String? = null,
    val name: String,
    val imageUrl: String? = null,
    val logoUrl: String? = null,
    val logoBgColor: String? = null,
    val originalImageUrl: String? = null,
    val isJavStash: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "app_settings")
data class SettingsEntity(
    @PrimaryKey val id: Int = 1,
    val currentTheme: String = "Dark",
    val accentColorHex: String = "solarized_dark", // Solarized Dark default
    val torboxApiKey: String = "",
    val realDebridApiKey: String = TestDefaults.RD_KEY,
    val stashDbApiKey: String = TestDefaults.STASHDB_KEY,
    val javstashApiKey: String = TestDefaults.JAVSTASH_KEY,
    val geminiApiKey: String = "",
    val blurCovers: Boolean = false,
    val betaTestPrivacy: Boolean = false,
    val defaultAspectRatio: String = "16:9",
    val adaptiveCoverAspectRatio: Boolean = true,
    val showManagementCards: Boolean = true,
    val enableVideoPlayerGestures: Boolean = true,
    val lockInlinePlayerPortrait: Boolean = true,
    val transitionStyle: Int = 0,
    val lastSyncTime: Long = 0L,
    val defaultKeysSeeded: Boolean = false,
    val debridOrder: String = "AUTO", // "AUTO", "REAL_DEBRID_FIRST", "TORBOX_FIRST"
    val enableStudioFilter: Boolean = true,
    val blockMalePerformers: Boolean = true,
    val hideStashCompilations: Boolean = false,
    val blockedStudioNames: List<String> = emptyList(),
    val blockedStudioIds: List<String> = emptyList(),
    val navBarHeightDp: Int = 70,
    val navBarTransparency: Float = 0.65f,
    val navBarBlurDp: Int = 24,
    val navBarActiveTabBlurDp: Int = 16,
    val navBarActiveTabIntensity: Float = 0.6f,
    val isPasscodeEnabled: Boolean = false,
    val passcodeHash: String = "",
    val catalogOrder: List<String> = emptyList(),
    val disabledCatalogIds: List<String> = emptyList(),
    val logoOnLandscape: Boolean = true,
    val javstashLogoOnLandscape: Boolean = false,
    val logoOnDetails: Boolean = false,
    val studioLogoConfigsJson: String = "{}",
    val cardDepthConfigJson: String = "{}",
    val edgeEffectEnabled: Boolean = false,
    val iconStyle: String = "OUTLINE",
    val enableSubtitleCat: Boolean = true,
    val preferredCaptionLang: String = "en",
    val enableAiCaptionFallback: Boolean = true,
    val translateDescriptions: Boolean = true,
    val descriptionTargetLang: String = "ar",
    val manhwaTranslationTargetLang: String = "ar",
    val manhwaTranslationProvider: String = "GOOGLE",
    val hideUpcomingJavScenes: Boolean = false,
    val highQualityJavPhotoset: Boolean = false,
    val showKanimeCatalogIcons: Boolean = false,
    val showSavedPerformerHeartBadge: Boolean = true,
    val animationDurationMs: Int = 500,
    val showHeaderIconCircles: Boolean = false,
    val hideHomeCatalogSortLabels: Boolean = true,
    val customCatalogNamesJson: String = "{}"
)

fun parseCustomCatalogNames(json: String?): Map<String, String> {
    if (json.isNullOrBlank() || json.trim() == "{}") return emptyMap()
    return try {
        val obj = org.json.JSONObject(json)
        val map = LinkedHashMap<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next().trim()
            val value = obj.optString(key, "").trim()
            if (key.isNotEmpty() && value.isNotEmpty()) {
                map[key] = value
            }
        }
        map
    } catch (_: Exception) {
        emptyMap()
    }
}

fun serializeCustomCatalogNames(names: Map<String, String>): String {
    val cleaned = names.entries
        .mapNotNull { (k, v) ->
            val ck = k.trim()
            val cv = v.trim()
            if (ck.isNotEmpty() && cv.isNotEmpty()) ck to cv else null
        }
    if (cleaned.isEmpty()) return "{}"
    return try {
        val obj = org.json.JSONObject()
        cleaned.forEach { (k, v) -> obj.put(k, v) }
        obj.toString()
    } catch (_: Exception) {
        "{}"
    }
}

fun resolveCatalogDisplayName(
    catalogId: String,
    defaultName: String,
    customNames: Map<String, String>
): String {
    return customNames[catalogId]?.trim()?.takeIf { it.isNotEmpty() } ?: defaultName
}

enum class StudioLogoCorner(val label: String, val defaultX: Float, val defaultY: Float) {
    BOTTOM_LEFT("Bottom Left", 0.0f, 1.0f),
    TOP_LEFT("Top Left", 0.0f, 0.0f),
    BOTTOM_RIGHT("Bottom Right", 1.0f, 1.0f),
    TOP_RIGHT("Top Right", 1.0f, 0.0f);

    companion object {
        fun fromName(name: String?): StudioLogoCorner {
            return entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) } ?: BOTTOM_LEFT
        }

        fun fromCoordinates(xPos: Float, yPos: Float): StudioLogoCorner {
            return if (yPos < 0.5f) {
                if (xPos < 0.5f) TOP_LEFT else TOP_RIGHT
            } else {
                if (xPos < 0.5f) BOTTOM_LEFT else BOTTOM_RIGHT
            }
        }
    }
}

data class StudioLogoConfig(
    val corner: StudioLogoCorner = StudioLogoCorner.BOTTOM_LEFT,
    val scale: Float = 1.0f,
    val shadowIntensity: Float = 0.45f,
    val shadowColorHex: String = "#000000",
    val xPos: Float = corner.defaultX,
    val yPos: Float = corner.defaultY,
    val enabled: Boolean = true,
    val circleBgColorHex: String? = null
) {
    fun isDefault(): Boolean = isDefaultFor("")

    fun isDefaultFor(studioKey: String): Boolean {
        val defaultCfg = defaultStudioLogoConfigFor(studioKey)
        return enabled == defaultCfg.enabled &&
            corner == defaultCfg.corner &&
            kotlin.math.abs(scale - defaultCfg.scale) < 0.005f &&
            kotlin.math.abs(shadowIntensity - defaultCfg.shadowIntensity) < 0.005f &&
            kotlin.math.abs(xPos - defaultCfg.xPos) < 0.005f &&
            kotlin.math.abs(yPos - defaultCfg.yPos) < 0.005f &&
            circleBgColorHex.isNullOrBlank()
    }
}

fun normalizeStudioConfigKey(studioName: String): String {
    return studioName.trim().lowercase()
}

fun defaultStudioLogoConfigFor(studioKeyOrName: String): StudioLogoConfig {
    val normKey = normalizeStudioConfigKey(studioKeyOrName)
    val compactKey = normKey.replace(Regex("[^a-z0-9]"), "")
    return if (normKey == "sexmex" || compactKey == "sexmex") {
        StudioLogoConfig(corner = StudioLogoCorner.BOTTOM_RIGHT)
    } else {
        StudioLogoConfig()
    }
}

fun parseStudioLogoConfigs(json: String?): Map<String, StudioLogoConfig> {
    if (json.isNullOrBlank() || json == "{}") return emptyMap()
    return try {
        val obj = org.json.JSONObject(json)
        val map = mutableMapOf<String, StudioLogoConfig>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val itemObj = obj.optJSONObject(key) ?: continue
            val fallbackCorner = defaultStudioLogoConfigFor(key).corner
            val corner = StudioLogoCorner.fromName(itemObj.optString("corner", fallbackCorner.name))
            val scale = itemObj.optDouble("scale", 1.0).toFloat().coerceIn(0.01f, 1.6f)
            val shadowIntensity = itemObj.optDouble("shadowIntensity", 0.45).toFloat().coerceIn(0f, 1f)
            val enabled = itemObj.optBoolean("enabled", true)
            val rawCircleBg = itemObj.optString("circleBgColorHex", "").trim().takeIf { it.isNotEmpty() }
            val rawX = if (itemObj.has("xPos")) {
                itemObj.optDouble("xPos", corner.defaultX.toDouble()).toFloat().coerceIn(0f, 1f)
            } else {
                corner.defaultX
            }
            val rawY = if (itemObj.has("yPos")) {
                itemObj.optDouble("yPos", corner.defaultY.toDouble()).toFloat().coerceIn(0f, 1f)
            } else {
                corner.defaultY
            }
            // Migrate legacy default corner offsets (0.04 / 0.92 / 0.08 / 0.96) to exact 0.0 / 1.0 corner coordinates
            val xPos = when {
                corner == StudioLogoCorner.BOTTOM_LEFT && kotlin.math.abs(rawX - 0.04f) < 0.005f -> 0.0f
                corner == StudioLogoCorner.TOP_LEFT && kotlin.math.abs(rawX - 0.04f) < 0.005f -> 0.0f
                corner == StudioLogoCorner.BOTTOM_RIGHT && kotlin.math.abs(rawX - 0.96f) < 0.005f -> 1.0f
                corner == StudioLogoCorner.TOP_RIGHT && kotlin.math.abs(rawX - 0.96f) < 0.005f -> 1.0f
                else -> rawX
            }
            val yPos = when {
                corner == StudioLogoCorner.BOTTOM_LEFT && kotlin.math.abs(rawY - 0.92f) < 0.005f -> 1.0f
                corner == StudioLogoCorner.BOTTOM_RIGHT && kotlin.math.abs(rawY - 0.92f) < 0.005f -> 1.0f
                corner == StudioLogoCorner.TOP_LEFT && kotlin.math.abs(rawY - 0.08f) < 0.005f -> 0.0f
                corner == StudioLogoCorner.TOP_RIGHT && kotlin.math.abs(rawY - 0.08f) < 0.005f -> 0.0f
                else -> rawY
            }
            map[normalizeStudioConfigKey(key)] = StudioLogoConfig(
                corner = corner,
                scale = scale,
                shadowIntensity = shadowIntensity,
                shadowColorHex = "#000000",
                xPos = xPos,
                yPos = yPos,
                enabled = enabled,
                circleBgColorHex = rawCircleBg
            )
        }
        map
    } catch (_: Exception) {
        emptyMap()
    }
}

fun serializeStudioLogoConfigs(configs: Map<String, StudioLogoConfig>): String {
    if (configs.isEmpty()) return "{}"
    return try {
        val root = org.json.JSONObject()
        for ((key, cfg) in configs) {
            val normKey = normalizeStudioConfigKey(key)
            if (normKey.isEmpty()) continue
            val itemObj = org.json.JSONObject().apply {
                put("corner", cfg.corner.name)
                put("scale", cfg.scale.coerceIn(0.01f, 1.6f).toDouble())
                put("shadowIntensity", cfg.shadowIntensity.coerceIn(0f, 1f).toDouble())
                put("shadowColorHex", "#000000")
                put("xPos", cfg.xPos.coerceIn(0f, 1f).toDouble())
                put("yPos", cfg.yPos.coerceIn(0f, 1f).toDouble())
                put("enabled", cfg.enabled)
                cfg.circleBgColorHex?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    put("circleBgColorHex", it)
                }
            }
            root.put(normKey, itemObj)
        }
        root.toString()
    } catch (_: Exception) {
        "{}"
    }
}

@Entity(
    tableName = "notifications",
    indices = [
        Index(name = "idx_notifications_createdAt", value = ["createdAt"]),
        Index(name = "idx_notifications_isRead", value = ["isRead"]),
        Index(name = "idx_notifications_sceneId_createdAt", value = ["sceneId", "createdAt"])
    ]
)
data class NotificationEntity(
    @PrimaryKey val id: String,
    val sceneId: String,
    val sceneTitle: String,
    val sceneCode: String? = null,
    val sceneCoverUrl: String = "",
    val sceneDate: String? = null,
    val studioId: String? = null,
    val studioName: String? = null,
    val studioLogo: String? = null,
    val durationSeconds: Int? = null,
    val sourceType: String, // "ACTOR" or "STUDIO"
    val sourceId: String,
    val sourceName: String,
    val sourceImageUrl: String = "",
    val isJavStash: Boolean = false,
    val isRead: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val sceneJson: String = ""
)

@Entity(tableName = "saved_catalog_baselines")
@TypeConverters(RoomConverters::class)
data class SavedCatalogBaselineEntity(
    @PrimaryKey val sourceKey: String,
    val sourceType: String, // "ACTOR" or "STUDIO"
    val sourceName: String,
    val knownSceneIds: List<String> = emptyList(),
    val isBaselineInitialized: Boolean = true,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "pending_upcoming_releases",
    indices = [
        Index(name = "idx_pending_releases_sourceKey", value = ["sourceKey"]),
        Index(name = "idx_pending_releases_date_discovered", value = ["releaseDateKey", "discoveredAt"])
    ]
)
data class PendingUpcomingReleaseEntity(
    @PrimaryKey val id: String, // "${sourceType}_${cleanSourceKey}_${sceneId}"
    val sourceKey: String,
    val sourceType: String, // "ACTOR" or "STUDIO"
    val sourceId: String,
    val sourceName: String,
    val sourceImageUrl: String = "",
    val sceneId: String,
    val sceneTitle: String,
    val sceneCode: String? = null,
    val sceneCoverUrl: String = "",
    val sceneDate: String? = null,
    val releaseDateKey: Int, // YYYYMMDD local/catalog calendar date key
    val studioId: String? = null,
    val studioName: String? = null,
    val studioLogo: String? = null,
    val durationSeconds: Int? = null,
    val isJavStash: Boolean = false,
    val actorPositionX: Float = 50f,
    val actorPositionY: Float = 0f,
    val actorZoom: Float = 1.0f,
    val studioBgColorHex: String? = null,
    val discoveredAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val sceneJson: String = ""
)

fun serializeStashSceneForNotification(scene: com.example.network.StashScene): String {
    return try {
        fun org.json.JSONObject.putIfNotBlank(key: String, value: String?) {
            val clean = value?.trim()
            if (!clean.isNullOrEmpty()) {
                put(key, clean)
            }
        }
        val obj = org.json.JSONObject().apply {
            put("id", scene.id.trim())
            put("title", scene.title.trim())
            putIfNotBlank("code", scene.code)
            putIfNotBlank("details", scene.details)
            putIfNotBlank("date", scene.date)
            putIfNotBlank("studioId", scene.studioId)
            putIfNotBlank("studioName", scene.studioName)
            putIfNotBlank("studioLogo", scene.studioLogo)
            putIfNotBlank("parentStudioId", scene.parentStudioId)
            putIfNotBlank("parentStudioName", scene.parentStudioName)
            putIfNotBlank("coverUrl", scene.coverUrl)
            putIfNotBlank("fallbackCoverUrl", scene.fallbackCoverUrl)
            putIfNotBlank("previewVideoUrl", scene.previewVideoUrl)
            scene.durationSeconds?.takeIf { it > 0 }?.let { put("durationSeconds", it) }
            putIfNotBlank("director", scene.director)
            putIfNotBlank("studioUrl", scene.studioUrl)
            if (scene.isJavStash) put("isJavStash", true)
            if (!scene.rawTitle.isNullOrBlank() && scene.rawTitle.trim() != scene.title.trim()) {
                put("rawTitle", scene.rawTitle.trim())
            }
            if (scene.sceneUrls.isNotEmpty()) {
                val urlsArray = org.json.JSONArray()
                scene.sceneUrls
                    .filter { it.url.isNotBlank() }
                    .distinctBy { it.url.trim() }
                    .forEach { link ->
                        urlsArray.put(
                            org.json.JSONObject().apply {
                                put("url", link.url.trim())
                                putIfNotBlank("type", link.type)
                            }
                        )
                    }
                if (urlsArray.length() > 0) {
                    put("sceneUrls", urlsArray)
                }
            }
            val perfArray = org.json.JSONArray()
            (scene.femalePerformers + scene.allPerformers)
                .distinctBy { it.id.ifBlank { it.name.trim().lowercase() } }
                .forEach { perf ->
                    perfArray.put(
                        org.json.JSONObject().apply {
                            putIfNotBlank("id", perf.id)
                            put("name", perf.name.trim())
                            putIfNotBlank("disambiguation", perf.disambiguation)
                            putIfNotBlank("gender", perf.gender)
                            putIfNotBlank("country", perf.country)
                            putIfNotBlank("imageUrl", perf.imageUrl)
                            if (perf.isJavStash) put("isJavStash", true)
                        }
                    )
                }
            if (perfArray.length() > 0) {
                put("performers", perfArray)
            }
        }
        obj.toString()
    } catch (_: Exception) {
        ""
    }
}

fun deserializeStashSceneFromNotification(entity: NotificationEntity): com.example.network.StashScene {
    if (entity.sceneJson.isNotBlank()) {
        try {
            val obj = org.json.JSONObject(entity.sceneJson)
            val perfArray = obj.optJSONArray("performers")
            val performers = mutableListOf<com.example.network.StashPerformer>()
            if (perfArray != null) {
                for (i in 0 until perfArray.length()) {
                    val p = perfArray.optJSONObject(i) ?: continue
                    performers.add(
                        com.example.network.StashPerformer(
                            id = p.optString("id"),
                            name = p.optString("name"),
                            disambiguation = p.optString("disambiguation").takeIf { it.isNotBlank() },
                            gender = p.optString("gender").takeIf { it.isNotBlank() },
                            country = p.optString("country").takeIf { it.isNotBlank() },
                            imageUrl = p.optString("imageUrl").takeIf { it.isNotBlank() },
                            isJavStash = p.optBoolean("isJavStash", entity.isJavStash)
                        )
                    )
                }
            }
            val femalePerfs = performers.filter {
                !it.gender.equals("MALE", ignoreCase = true) &&
                    !it.gender.equals("TRANSGENDER_MALE", ignoreCase = true)
            }
            val urlsArray = obj.optJSONArray("sceneUrls")
            val sceneUrls = mutableListOf<com.example.network.StashSceneLink>()
            if (urlsArray != null) {
                for (i in 0 until urlsArray.length()) {
                    val u = urlsArray.optJSONObject(i) ?: continue
                    val linkUrl = u.optString("url").trim()
                    if (linkUrl.isNotEmpty()) {
                        sceneUrls.add(
                            com.example.network.StashSceneLink(
                                url = linkUrl,
                                type = u.optString("type").trim().ifBlank { "STUDIO" }
                            )
                        )
                    }
                }
            }
            val dur = obj.optInt("durationSeconds", -1).takeIf { it > 0 }
            return com.example.network.StashScene(
                id = obj.optString("id").ifBlank { entity.sceneId },
                title = obj.optString("title").ifBlank { entity.sceneTitle },
                code = obj.optString("code").takeIf { it.isNotBlank() } ?: entity.sceneCode,
                details = if (obj.isNull("details")) null else obj.optString("details").trim().takeIf {
                    it.isNotEmpty() && !it.equals("null", ignoreCase = true)
                },
                date = obj.optString("date").takeIf { it.isNotBlank() } ?: entity.sceneDate,
                studioId = obj.optString("studioId").takeIf { it.isNotBlank() } ?: entity.studioId,
                studioName = obj.optString("studioName").takeIf { it.isNotBlank() } ?: entity.studioName,
                studioLogo = obj.optString("studioLogo").takeIf { it.isNotBlank() } ?: entity.studioLogo,
                parentStudioId = obj.optString("parentStudioId").takeIf { it.isNotBlank() },
                parentStudioName = obj.optString("parentStudioName").takeIf { it.isNotBlank() },
                coverUrl = obj.optString("coverUrl").takeIf { it.isNotBlank() } ?: entity.sceneCoverUrl.takeIf { it.isNotBlank() },
                fallbackCoverUrl = obj.optString("fallbackCoverUrl").takeIf { it.isNotBlank() },
                femalePerformers = femalePerfs,
                allPerformers = performers,
                durationSeconds = dur ?: entity.durationSeconds,
                director = obj.optString("director").takeIf { it.isNotBlank() },
                studioUrl = obj.optString("studioUrl").takeIf { it.isNotBlank() },
                sceneUrls = sceneUrls,
                isJavStash = obj.optBoolean("isJavStash", entity.isJavStash),
                rawTitle = obj.optString("rawTitle").takeIf { it.isNotBlank() },
                previewVideoUrl = obj.optString("previewVideoUrl").takeIf { it.isNotBlank() }
            )
        } catch (_: Exception) {
            // Fallback below
        }
    }
    val fallbackPerformers = if (entity.sourceType == "ACTOR") {
        listOf(
            com.example.network.StashPerformer(
                id = entity.sourceId,
                name = entity.sourceName,
                imageUrl = entity.sourceImageUrl.takeIf { it.isNotBlank() },
                isJavStash = entity.isJavStash
            )
        )
    } else {
        emptyList()
    }
    return com.example.network.StashScene(
        id = entity.sceneId,
        title = entity.sceneTitle,
        code = entity.sceneCode,
        date = entity.sceneDate,
        studioId = entity.studioId,
        studioName = entity.studioName ?: if (entity.sourceType == "STUDIO") entity.sourceName else null,
        studioLogo = entity.studioLogo ?: if (entity.sourceType == "STUDIO") entity.sourceImageUrl.takeIf { it.isNotBlank() } else null,
        coverUrl = entity.sceneCoverUrl.takeIf { it.isNotBlank() },
        femalePerformers = fallbackPerformers,
        allPerformers = fallbackPerformers,
        durationSeconds = entity.durationSeconds,
        isJavStash = entity.isJavStash
    )
}

fun serializeOnlyhavenCreatorForNotification(
    creator: com.example.network.OnlyhavenCreator,
    postId: String = "",
    postCaption: String? = null,
    mediaKind: String = "",
    attachmentsCount: Int = 1
): String {
    return try {
        org.json.JSONObject().apply {
            put("type", "ONLYHAVEN_CREATOR")
            put("id", creator.id.trim())
            put("name", creator.name.trim())
            put("displayName", creator.displayName.trim().ifBlank { creator.name.trim() })
            put("service", creator.service.trim().ifBlank { "onlyfans" })
            put("profileUrl", creator.profileUrl.trim())
            put("avatarUrl", creator.avatarUrl.trim())
            put("headerUrl", creator.headerUrl.trim())
            put("postCount", creator.postCount)
            put("videoCount", creator.videoCount)
            put("imageCount", creator.imageCount)
            if (postId.isNotBlank()) put("postId", postId.trim())
            if (!postCaption.isNullOrBlank()) put("postCaption", postCaption.trim())
            if (mediaKind.isNotBlank()) put("mediaKind", mediaKind.trim())
            put("attachmentsCount", attachmentsCount.coerceAtLeast(1))
        }.toString()
    } catch (_: Exception) {
        ""
    }
}

fun deserializeOnlyhavenCreatorFromNotification(entity: NotificationEntity): com.example.network.OnlyhavenCreator {
    if (entity.sceneJson.isNotBlank()) {
        try {
            val obj = org.json.JSONObject(entity.sceneJson)
            val id = obj.optString("id").trim().ifBlank { entity.sourceId.substringAfter("_", entity.sourceId) }
            val service = obj.optString("service").trim().ifBlank {
                entity.sourceId.substringBefore("_", "onlyfans").ifBlank { "onlyfans" }
            }
            val name = obj.optString("name").trim().ifBlank { entity.sourceName.trim() }
            val displayName = obj.optString("displayName").trim().ifBlank { name }
            val avatarUrl = obj.optString("avatarUrl").trim().ifBlank { entity.sourceImageUrl.trim() }
            val headerUrl = obj.optString("headerUrl").trim().ifBlank {
                "https://img.cum.st/creator/$service/$id/header.webp"
            }
            val profileUrl = obj.optString("profileUrl").trim().ifBlank {
                "https://cum.st/creators/$service/$id?display=collages"
            }
            return com.example.network.OnlyhavenCreator(
                id = id,
                name = name,
                displayName = displayName,
                service = service,
                profileUrl = profileUrl,
                avatarUrl = avatarUrl,
                headerUrl = headerUrl,
                postCount = obj.optInt("postCount", 0),
                videoCount = obj.optInt("videoCount", 0),
                imageCount = obj.optInt("imageCount", 0)
            )
        } catch (_: Exception) {
            // Fallback below
        }
    }
    val rawSourceId = entity.sourceId.trim()
    val service = if (rawSourceId.contains('_')) rawSourceId.substringBefore('_').ifBlank { "onlyfans" } else "onlyfans"
    val creatorId = if (rawSourceId.contains('_')) rawSourceId.substringAfter('_').ifBlank { rawSourceId } else rawSourceId
    val name = entity.sourceName.trim()
    return com.example.network.OnlyhavenCreator(
        id = creatorId,
        name = name,
        displayName = name,
        service = service,
        profileUrl = "https://cum.st/creators/$service/$creatorId?display=collages",
        avatarUrl = entity.sourceImageUrl.trim().ifBlank { "https://img.cum.st/creator/$service/$creatorId/avatar.webp" },
        headerUrl = "https://img.cum.st/creator/$service/$creatorId/header.webp"
    )
}

