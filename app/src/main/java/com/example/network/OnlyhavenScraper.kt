package com.example.network

import android.util.Log
import com.example.util.BoundedTtlCache
import com.example.util.CentralCacheRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

data class OnlyhavenCreator(
    val id: String,
    val name: String,
    val displayName: String,
    val service: String,
    val profileUrl: String,
    val avatarUrl: String,
    val headerUrl: String,
    val postCount: Int = 0,
    val videoCount: Int = 0,
    val imageCount: Int = 0,
    val favoritedCount: Int = 0,
    val savedAt: Long = System.currentTimeMillis(),
    val gender: String = ""
)

data class OnlyhavenMediaItem(
    val id: String,
    val sha256: String,
    val kind: String, // "image", "gif", or "video"
    val mimeType: String,
    val originalFilename: String,
    val width: Int,
    val height: Int,
    val durationMs: Long?,
    val thumbnailUrl: String,
    val originalUrl: String,
    val postCaption: String? = null,
    val postId: String = "",
    val publishedAt: Long = 0L,
    val postAttachments: List<OnlyhavenMediaItem> = emptyList()
) {
    val isMultiMedia: Boolean get() = postAttachments.size > 1
    val totalAttachmentsCount: Int get() = if (postAttachments.isNotEmpty()) postAttachments.size else 1
}

data class OnlyhavenSavedPost(
    val id: String,
    val mediaItem: OnlyhavenMediaItem,
    val creatorId: String = "",
    val creatorName: String = "",
    val creatorDisplayName: String = "",
    val creatorService: String = "",
    val creatorAvatarUrl: String = "",
    val savedAt: Long = System.currentTimeMillis()
)

enum class OnlyhavenSortMode(val apiValue: String, val displayName: String) {
    POPULARITY("bookmarked", "Popularity"),
    DATE_INDEXED("indexed", "Date Indexed"),
    DATE_UPDATED("updated", "Date Updated"),
    ALPHABETICAL("name", "Alphabetical"),
    BY_SERVICE("service", "By Service"),
    DM_COUNT("dm_count", "DM Count"),
    POST_COUNT("post_count", "Post Count")
}

enum class OnlyhavenCreatorPostSortMode(val apiValue: String, val displayName: String) {
    BEST_MATCH("relevance", "Best match"),
    MOST_RECENT("recent", "Most recent"),
    OLDEST("oldest", "Oldest"),
    IMPORT_DATE("imported", "Import date"),
    MOST_POPULAR("popular", "Most popular"),
    MOST_ATTACHMENTS("attachments", "Most attachments"),
    VIDEO_LENGTH("videos", "Video length")
}

enum class OnlyhavenDisplayMode(val apiValue: String, val displayName: String) {
    COLLAGES("collages", "Collages"),
    SEPARATE("separate", "Separate")
}

enum class OnlyhavenServiceFilter(val apiValue: String, val displayName: String) {
    ALL("", "All Services"),
    ONLYFANS("onlyfans", "OnlyFans"),
    FANSLY("fansly", "Fansly"),
    CANDFANS("candfans", "CandFans")
}

enum class OnlyhavenGenderFilter(val apiValue: String, val displayName: String) {
    WOMAN("woman", "Woman"),
    ALL("all", "All"),
    MAN("man", "Man"),
    TRANS("trans", "Trans"),
    COUPLE("couple", "Couple"),
    OTHER("other", "Other")
}

enum class OnlyhavenPostMediaFilter(val apiValue: String, val displayName: String) {
    ALL("", "All Media"),
    IMAGES("image", "Images"),
    VIDEOS("video", "Videos"),
    GIFS("gif", "GIFs")
}

data class OnlyhavenGlobalPost(
    val mediaItem: OnlyhavenMediaItem,
    val creatorId: String,
    val creatorName: String,
    val creatorDisplayName: String,
    val creatorService: String,
    val creatorAvatarUrl: String,
    val creatorProfileUrl: String
) {
    val postId: String get() = mediaItem.postId.ifEmpty { mediaItem.id }
    val attachmentCount: Int get() = mediaItem.totalAttachmentsCount

    fun toCreator(): OnlyhavenCreator {
        val safeService = creatorService.ifBlank { "onlyfans" }
        val safeName = creatorName.ifBlank { creatorDisplayName.ifBlank { creatorId } }
        return OnlyhavenCreator(
            id = creatorId,
            name = safeName,
            displayName = creatorDisplayName.ifBlank { safeName },
            service = safeService,
            profileUrl = creatorProfileUrl.ifBlank {
                if (creatorId.isNotBlank()) "https://cum.st/creators/$safeService/$creatorId?display=collages" else ""
            },
            avatarUrl = creatorAvatarUrl,
            headerUrl = if (creatorId.isNotBlank()) {
                "https://img.cum.st/creator/$safeService/$creatorId/header.webp"
            } else ""
        )
    }
}

object OnlyhavenScraper {
    private const val TAG = "OnlyhavenScraper"
    private const val API_BASE = "https://cum.st/api/v1/creators"
    private const val POSTS_API = "https://cum.st/api/v1/posts"
    private const val WEB_BASE = "https://cum.st"
    private const val IMG_BASE = "https://img.cum.st"
    private const val MEDIA_BASE = "https://cdn.cum.st/media"
    const val DEFAULT_GENDER = "woman"

    private val scraperScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val creatorsCache = BoundedTtlCache<String, List<OnlyhavenCreator>>(
        maxEntries = 32,
        ttlMs = 5L * 60L * 1000L
    )
    private val postsCache = BoundedTtlCache<String, List<OnlyhavenGlobalPost>>(
        maxEntries = 32,
        ttlMs = 3L * 60L * 1000L
    )
    private val creatorMediaCache = BoundedTtlCache<String, List<OnlyhavenMediaItem>>(
        maxEntries = 48,
        ttlMs = 5L * 60L * 1000L
    )

    private val inFlightCreators = ConcurrentHashMap<String, Deferred<List<OnlyhavenCreator>>>()
    private val inFlightPosts = ConcurrentHashMap<String, Deferred<List<OnlyhavenGlobalPost>>>()
    private val inFlightCreatorMedia = ConcurrentHashMap<String, Deferred<List<OnlyhavenMediaItem>>>()

    private val isoDateFormatters: ThreadLocal<List<SimpleDateFormat>> = ThreadLocal.withInitial {
        listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd"
        ).map { pattern ->
            SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    }

    init {
        CentralCacheRegistry.registerClearable {
            clearMemoryCache()
        }
    }

    fun clearMemoryCache() {
        creatorsCache.clear()
        postsCache.clear()
        creatorMediaCache.clear()
    }

    private suspend fun <T> coalesceInFlight(
        map: ConcurrentHashMap<String, Deferred<T>>,
        key: String,
        block: suspend () -> T
    ): T {
        val existing = map[key]
        if (existing != null && existing.isActive) {
            return existing.await()
        }
        val deferred = scraperScope.async { block() }
        val prev = map.putIfAbsent(key, deferred)
        if (prev != null && prev.isActive) {
            deferred.cancel()
            return prev.await()
        }
        if (prev != null) {
            map[key] = deferred
        }
        deferred.invokeOnCompletion {
            map.remove(key, deferred)
        }
        return deferred.await()
    }

    private fun JSONObject?.optCleanString(key: String, fallback: String = ""): String {
        if (this == null || !has(key) || isNull(key)) return fallback
        val value = optString(key, fallback)
        return if (value.equals("null", ignoreCase = true)) fallback else value
    }

    internal fun buildCreatorsUrl(
        page: Int = 1,
        limit: Int = 50,
        query: String = "",
        sort: String = "bookmarked",
        gender: String = DEFAULT_GENDER,
        service: String = ""
    ): String {
        val cleanQuery = query.trim()
        val offset = (page - 1).coerceAtLeast(0) * limit
        val urlBuilder = StringBuilder(API_BASE)
        urlBuilder.append("?o=").append(offset)
        urlBuilder.append("&n=").append(limit)
        val cleanGender = gender.trim().lowercase()
        if (cleanGender.isNotEmpty() && cleanGender != "all") {
            urlBuilder.append("&gender=").append(URLEncoder.encode(cleanGender, "UTF-8"))
        }
        val cleanService = service.trim().lowercase()
        if (cleanService.isNotEmpty() && cleanService != "all") {
            urlBuilder.append("&service=").append(URLEncoder.encode(cleanService, "UTF-8"))
        }
        if (sort.isNotBlank()) {
            urlBuilder.append("&sort=").append(URLEncoder.encode(sort.trim(), "UTF-8"))
        }
        if (cleanQuery.isNotEmpty()) {
            urlBuilder.append("&q=").append(URLEncoder.encode(cleanQuery, "UTF-8"))
        }
        return urlBuilder.toString()
    }

    internal fun buildPostsUrl(
        page: Int = 1,
        limit: Int = 40,
        query: String = "",
        sort: String = OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue,
        service: String = "",
        gender: String = DEFAULT_GENDER,
        media: String = ""
    ): String {
        val cleanQuery = query.trim()
        val offset = (page - 1).coerceAtLeast(0) * limit
        val urlBuilder = StringBuilder(POSTS_API)
        urlBuilder.append("?o=").append(offset)
        urlBuilder.append("&n=").append(limit)
        urlBuilder.append("&compact=1")
        val cleanSort = sort.trim().ifEmpty { OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue }
        urlBuilder.append("&sort=").append(URLEncoder.encode(cleanSort, "UTF-8"))
        val cleanService = service.trim().lowercase()
        if (cleanService.isNotEmpty() && cleanService != "all") {
            urlBuilder.append("&service=").append(URLEncoder.encode(cleanService, "UTF-8"))
        }
        val cleanGender = gender.trim().lowercase()
        if (cleanGender.isNotEmpty() && cleanGender != "all") {
            urlBuilder.append("&gender=").append(URLEncoder.encode(cleanGender, "UTF-8"))
        }
        val cleanMedia = media.trim().lowercase()
        if (cleanMedia.isNotEmpty() && cleanMedia != "all") {
            urlBuilder.append("&media=").append(URLEncoder.encode(cleanMedia, "UTF-8"))
        }
        if (cleanQuery.isNotEmpty()) {
            urlBuilder.append("&q=").append(URLEncoder.encode(cleanQuery, "UTF-8"))
        }
        return urlBuilder.toString()
    }

    internal fun buildCreatorPostsUrl(
        service: String,
        creatorId: String,
        page: Int = 1,
        limit: Int = 40,
        sort: String = OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue
    ): String {
        val offset = (page - 1).coerceAtLeast(0) * limit
        val cleanService = service.trim().lowercase().ifEmpty { "onlyfans" }
        val cleanId = creatorId.trim()
        val cleanSort = sort.trim().ifEmpty { OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue }
        return "$WEB_BASE/api/v1/$cleanService/user/$cleanId/posts?o=$offset&n=$limit&compact=1&sort=${URLEncoder.encode(cleanSort, "UTF-8")}"
    }

    suspend fun getCreators(
        page: Int = 1,
        query: String = "",
        sort: String = "bookmarked",
        gender: String = DEFAULT_GENDER,
        service: String = ""
    ): List<OnlyhavenCreator> {
        val requestUrl = buildCreatorsUrl(
            page = page,
            limit = 50,
            query = query,
            sort = sort,
            gender = gender,
            service = service
        )
        creatorsCache.get(requestUrl)?.let { return it }

        return coalesceInFlight(inFlightCreators, requestUrl) {
            creatorsCache.get(requestUrl)?.let { return@coalesceInFlight it }

            Log.d(TAG, "Fetching Onlyhaven API: $requestUrl")
            val referer = if (gender.equals(DEFAULT_GENDER, ignoreCase = true)) {
                "$WEB_BASE/creators?cgender=woman"
            } else {
                "$WEB_BASE/creators"
            }
            val headers = mapOf(
                "Accept" to "application/json",
                "Referer" to referer
            )

            val jsonStr = NetworkClient.getHtml(requestUrl, headers)
            if (jsonStr.isBlank()) return@coalesceInFlight emptyList()

            val jsonObject = JSONObject(jsonStr)
            val creatorsArray = jsonObject.optJSONArray("creators") ?: return@coalesceInFlight emptyList()
            val creators = ArrayList<OnlyhavenCreator>(creatorsArray.length())

            for (i in 0 until creatorsArray.length()) {
                val item = creatorsArray.optJSONObject(i) ?: continue
                val id = item.optCleanString("id")
                val name = item.optCleanString("name")
                val displayName = item.optCleanString("displayName", name).ifEmpty { name }
                val itemService = item.optCleanString("service", "onlyfans").ifEmpty { "onlyfans" }
                val updated = item.optLong("updated", 0L)
                val postCount = item.optInt("postCount", 0)
                val videoCount = item.optInt("videoCount", 0)
                val imageCount = item.optInt("imageCount", 0)
                val itemGender = item.optCleanString("gender")

                val profileUrl = "$WEB_BASE/creators/$itemService/$id?display=collages"
                val avatarUrl = if (updated > 0) {
                    "$IMG_BASE/creator/$itemService/$id/avatar.webp?v=$updated"
                } else {
                    "$IMG_BASE/creator/$itemService/$id/avatar.webp"
                }
                val headerUrl = if (updated > 0) {
                    "$IMG_BASE/creator/$itemService/$id/header.webp?v=$updated"
                } else {
                    "$IMG_BASE/creator/$itemService/$id/header.webp"
                }

                creators.add(
                    OnlyhavenCreator(
                        id = id,
                        name = name,
                        displayName = displayName,
                        service = itemService,
                        profileUrl = profileUrl,
                        avatarUrl = avatarUrl,
                        headerUrl = headerUrl,
                        postCount = postCount,
                        videoCount = videoCount,
                        imageCount = imageCount,
                        gender = itemGender
                    )
                )
            }
            if (creators.isNotEmpty()) {
                creatorsCache.put(requestUrl, creators)
            }
            creators
        }
    }

    suspend fun getGlobalPosts(
        page: Int = 1,
        limit: Int = 40,
        query: String = "",
        sort: String = OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue,
        service: String = "",
        gender: String = DEFAULT_GENDER,
        media: String = ""
    ): List<OnlyhavenGlobalPost> {
        val requestUrl = buildPostsUrl(
            page = page,
            limit = limit,
            query = query,
            sort = sort,
            service = service,
            gender = gender,
            media = media
        )
        postsCache.get(requestUrl)?.let { return it }

        return coalesceInFlight(inFlightPosts, requestUrl) {
            postsCache.get(requestUrl)?.let { return@coalesceInFlight it }

            Log.d(TAG, "Fetching Onlyhaven global posts API: $requestUrl")
            val headers = mapOf(
                "Accept" to "application/json",
                "Referer" to "$WEB_BASE/posts"
            )
            val jsonStr = NetworkClient.getHtml(requestUrl, headers)
            if (jsonStr.isBlank()) return@coalesceInFlight emptyList()

            val jsonObject = JSONObject(jsonStr)
            val postsArray = jsonObject.optJSONArray("posts") ?: return@coalesceInFlight emptyList()
            val cleanMedia = media.trim().lowercase()
            val results = ArrayList<OnlyhavenGlobalPost>(postsArray.length())

            for (i in 0 until postsArray.length()) {
                val postObj = postsArray.optJSONObject(i) ?: continue
                val parsed = parseGlobalPostObject(postObj) ?: continue
                val matched = when (cleanMedia) {
                    "video" -> {
                        val atts = parsed.mediaItem.postAttachments.ifEmpty { listOf(parsed.mediaItem) }
                        val firstVid = atts.firstOrNull { it.kind.equals("video", ignoreCase = true) }
                        firstVid?.let { cover ->
                            parsed.copy(mediaItem = cover.copy(postAttachments = atts))
                        }
                    }
                    "gif" -> {
                        val atts = parsed.mediaItem.postAttachments.ifEmpty { listOf(parsed.mediaItem) }
                        val firstGif = atts.firstOrNull {
                            it.kind.equals("gif", ignoreCase = true) ||
                                it.mimeType.contains("gif", ignoreCase = true) ||
                                it.originalFilename.endsWith(".gif", ignoreCase = true)
                        }
                        firstGif?.let { cover ->
                            parsed.copy(mediaItem = cover.copy(postAttachments = atts))
                        }
                    }
                    "image" -> {
                        val atts = parsed.mediaItem.postAttachments.ifEmpty { listOf(parsed.mediaItem) }
                        val firstImg = atts.firstOrNull { it.kind.equals("image", ignoreCase = true) }
                        firstImg?.let { cover ->
                            parsed.copy(mediaItem = cover.copy(postAttachments = atts))
                        }
                    }
                    else -> parsed
                }
                if (matched != null) {
                    results.add(matched)
                }
            }
            if (results.isNotEmpty()) {
                postsCache.put(requestUrl, results)
            }
            results
        }
    }

    internal fun parseGlobalPostObject(post: JSONObject): OnlyhavenGlobalPost? {
        val mediaItem = parsePostObject(post) ?: return null
        val creatorObj = post.optJSONObject("creator")
        val service = creatorObj.optCleanString("service").takeIf { it.isNotBlank() }
            ?: post.optCleanString("service").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creatorService").takeIf { it.isNotBlank() }
            ?: "onlyfans"
        val creatorId = creatorObj.optCleanString("id").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creatorId").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creator_id").takeIf { it.isNotBlank() }
            ?: post.optCleanString("user").takeIf { it.isNotBlank() }
            ?: ""
        val creatorName = creatorObj.optCleanString("name").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creatorName").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creator_name").takeIf { it.isNotBlank() }
            ?: post.optCleanString("username").takeIf { it.isNotBlank() }
            ?: creatorId
        val creatorDisplayName = creatorObj.optCleanString("displayName").takeIf { it.isNotBlank() }
            ?: creatorObj.optCleanString("display_name").takeIf { it.isNotBlank() }
            ?: post.optCleanString("creatorDisplayName").takeIf { it.isNotBlank() }
            ?: post.optCleanString("displayName").takeIf { it.isNotBlank() }
            ?: creatorName
        val updated = creatorObj?.optLong("updated", 0L) ?: 0L
        val avatarUrl = if (creatorId.isNotBlank()) {
            if (updated > 0L) {
                "$IMG_BASE/creator/$service/$creatorId/avatar.webp?v=$updated"
            } else {
                "$IMG_BASE/creator/$service/$creatorId/avatar.webp"
            }
        } else ""
        val profileUrl = if (creatorId.isNotBlank()) {
            "$WEB_BASE/creators/$service/$creatorId?display=collages"
        } else ""

        return OnlyhavenGlobalPost(
            mediaItem = mediaItem,
            creatorId = creatorId,
            creatorName = creatorName,
            creatorDisplayName = creatorDisplayName,
            creatorService = service,
            creatorAvatarUrl = avatarUrl,
            creatorProfileUrl = profileUrl
        )
    }

    suspend fun getCreatorMedia(
        service: String = "onlyfans",
        creatorId: String = "",
        creatorName: String = "",
        page: Int = 1,
        limit: Int = 40,
        sort: String = OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue,
        profileUrl: String = ""
    ): List<OnlyhavenMediaItem> {
        if (profileUrl.contains("pawchive.pw", ignoreCase = true) ||
            PawchiveScraper.isPawchiveService(service)
        ) {
            return PawchiveScraper.getCreatorMedia(
                service = service,
                creatorId = creatorId,
                page = page
            )
        }
        val offset = (page - 1).coerceAtLeast(0) * limit
        val cleanService = service.trim().lowercase().ifEmpty { "onlyfans" }
        val cleanId = creatorId.trim()
        val cleanName = creatorName.trim()
        val cleanSort = sort.trim().ifEmpty { OnlyhavenCreatorPostSortMode.MOST_RECENT.apiValue }
        val cacheKey = "$cleanService|$cleanId|${cleanName.lowercase()}|$page|$limit|$cleanSort"

        creatorMediaCache.get(cacheKey)?.let { return it }

        return coalesceInFlight(inFlightCreatorMedia, cacheKey) {
            creatorMediaCache.get(cacheKey)?.let { return@coalesceInFlight it }

            val directUrl = if (cleanId.isNotEmpty()) {
                buildCreatorPostsUrl(
                    service = cleanService,
                    creatorId = cleanId,
                    page = page,
                    limit = limit,
                    sort = cleanSort
                )
            } else null

            val headers = mapOf(
                "Accept" to "application/json",
                "Referer" to "$WEB_BASE/creators"
            )

            var directError: Exception? = null
            var jsonStr = ""

            if (directUrl != null) {
                Log.d(TAG, "Fetching creator posts by ID: $directUrl")
                jsonStr = try {
                    NetworkClient.getHtml(directUrl, headers)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    directError = e
                    Log.w(TAG, "Direct creator posts call failed: ${e.message}")
                    ""
                }
            }

            if (jsonStr.isBlank() && directError != null && cleanName.isNotEmpty()) {
                val searchUrl = "$POSTS_API?q=${URLEncoder.encode(cleanName, "UTF-8")}&o=$offset&n=$limit&compact=1&sort=${URLEncoder.encode(cleanSort, "UTF-8")}"
                Log.d(TAG, "Fetching creator posts fallback: $searchUrl")
                jsonStr = try {
                    NetworkClient.getHtml(searchUrl, headers)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    throw directError
                }
            } else if (jsonStr.isBlank() && directError != null) {
                throw directError
            } else if (directUrl == null && cleanName.isNotEmpty()) {
                val searchUrl = "$POSTS_API?q=${URLEncoder.encode(cleanName, "UTF-8")}&o=$offset&n=$limit&compact=1&sort=${URLEncoder.encode(cleanSort, "UTF-8")}"
                Log.d(TAG, "Fetching creator posts by name: $searchUrl")
                jsonStr = NetworkClient.getHtml(searchUrl, headers)
            }

            if (jsonStr.isBlank()) return@coalesceInFlight emptyList()

            val jsonObject = JSONObject(jsonStr)
            val postsArray = jsonObject.optJSONArray("posts") ?: return@coalesceInFlight emptyList()
            val items = ArrayList<OnlyhavenMediaItem>(postsArray.length())

            for (i in 0 until postsArray.length()) {
                val post = postsArray.optJSONObject(i) ?: continue
                parsePostObject(post)?.let { items.add(it) }
            }
            if (items.isNotEmpty()) {
                creatorMediaCache.put(cacheKey, items)
            }
            items
        }
    }

    internal fun parseTimestampMillis(post: JSONObject): Long {
        val candidateKeys = listOf("published", "publishedAt", "added", "createdAt", "imported")
        for (key in candidateKeys) {
            if (!post.has(key) || post.isNull(key)) continue
            val raw = post.opt(key)
            when (raw) {
                is Number -> {
                    val value = raw.toLong()
                    if (value > 0L) {
                        // Unix epoch seconds (< 10^11) -> convert to millis
                        return if (value < 100_000_000_000L) value * 1000L else value
                    }
                }
                is String -> {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) continue
                    trimmed.toLongOrNull()?.let { numeric ->
                        if (numeric > 0L) {
                            return if (numeric < 100_000_000_000L) numeric * 1000L else numeric
                        }
                    }
                    parseIsoDateMillis(trimmed)?.let { if (it > 0L) return it }
                }
            }
        }
        return 0L
    }

    private fun parseIsoDateMillis(value: String): Long? {
        val formatters = isoDateFormatters.get() ?: return null
        for (sdf in formatters) {
            try {
                val parsed = sdf.parse(value)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    internal fun parsePostObject(post: JSONObject): OnlyhavenMediaItem? {
        val postId = post.optCleanString("id")
        val caption = post.optCleanString("captionText").takeIf { it.isNotBlank() }
        val publishedAtMillis = parseTimestampMillis(post)
        val attachments = post.optJSONArray("attachments") ?: return null
        val postMediaList = mutableListOf<OnlyhavenMediaItem>()

        for (j in 0 until attachments.length()) {
            val att = attachments.optJSONObject(j) ?: continue
            val isLocked = att.optBoolean("locked", false)
            if (isLocked) continue

            val sha256 = att.optCleanString("sha256")
            if (sha256.isEmpty()) continue

            val attId = att.optCleanString("id").ifEmpty { "${postId}_$j" }
            val kind = att.optCleanString("kind", "image").ifEmpty { "image" }
            val mimeType = att.optCleanString("mimeType", if (kind == "video") "video/mp4" else "image/jpeg")
                .ifEmpty { if (kind == "video") "video/mp4" else "image/jpeg" }
            val originalFilename = att.optCleanString("originalFilename")
            val width = att.optInt("width", 0)
            val height = att.optInt("height", 0)
            val durationMs = if (att.has("durationMs") && !att.isNull("durationMs")) att.optLong("durationMs") else null

            val thumbUrl = "$IMG_BASE/thumbnail/$sha256/preview.webp"
            val ext = when {
                mimeType.contains("png", ignoreCase = true) || originalFilename.endsWith(".png", ignoreCase = true) -> "png"
                mimeType.contains("webp", ignoreCase = true) || originalFilename.endsWith(".webp", ignoreCase = true) -> "webp"
                mimeType.contains("gif", ignoreCase = true) || originalFilename.endsWith(".gif", ignoreCase = true) -> "gif"
                else -> "jpg"
            }
            val variantName = if (att.has("variants") && !att.isNull("variants")) {
                val varArr = att.optJSONArray("variants")
                if (varArr != null && varArr.length() > 0) {
                    varArr.optJSONObject(0).optCleanString("name")
                } else ""
            } else ""

            val origUrl = if (variantName.isNotBlank()) {
                "$MEDIA_BASE/$sha256/$variantName"
            } else if (kind == "video") {
                "$MEDIA_BASE/$sha256/original.mp4"
            } else {
                "$MEDIA_BASE/$sha256/original.$ext"
            }

            postMediaList.add(
                OnlyhavenMediaItem(
                    id = attId,
                    sha256 = sha256,
                    kind = kind,
                    mimeType = mimeType,
                    originalFilename = originalFilename,
                    width = width,
                    height = height,
                    durationMs = durationMs,
                    thumbnailUrl = thumbUrl,
                    originalUrl = origUrl,
                    postCaption = caption,
                    postId = postId,
                    publishedAt = publishedAtMillis
                )
            )
        }

        if (postMediaList.isEmpty()) return null
        val cover = postMediaList.first()
        return cover.copy(postAttachments = postMediaList)
    }
}
