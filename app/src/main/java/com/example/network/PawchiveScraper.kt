package com.example.network

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStreamReader
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

enum class PawchiveCreatorSortMode(val apiValue: String, val displayName: String) {
    POPULARITY("favorited", "Popularity"),
    DATE_UPDATED("updated", "Date Updated"),
    DATE_INDEXED("indexed", "Date Indexed"),
    ALPHABETICAL("name", "Alphabetical"),
    BY_SERVICE("service", "By Service")
}

enum class PawchiveServiceFilter(val apiValue: String, val displayName: String) {
    ALL("", "All Services"),
    PATREON("patreon", "Patreon"),
    FANBOX("fanbox", "Pixiv Fanbox"),
    SUBSCRIBESTAR("subscribestar", "SubscribeStar")
}

enum class PawchivePostSortMode(val apiValue: String, val displayName: String) {
    RECENT("recent", "Most Recent"),
    POPULAR_DAY("day", "Popular (24 Hours)"),
    POPULAR_WEEK("week", "Popular (This Week)"),
    POPULAR_MONTH("month", "Popular (This Month)")
}

data class PawchivePostEntry(
    val postId: String,
    val creatorId: String,
    val creatorName: String,
    val creatorAvatarUrl: String,
    val service: String,
    val title: String,
    val excerpt: String,
    val publishedAt: Long,
    val attachmentCount: Int,
    val hasTemporaryMedia: Boolean,
    val mediaItem: OnlyhavenMediaItem
)

private data class RawPawchiveCreator(
    val id: String,
    val name: String,
    val publicId: String,
    val service: String,
    val indexed: Long,
    val updated: Long,
    val favorited: Int,
    val everImported: Boolean
)

object PawchiveScraper {
    private const val TAG = "PawchiveScraper"
    const val WEB_BASE = "https://pawchive.pw"
    private const val API_BASE = "https://pawchive.pw/api/v1"
    private const val IMG_THUMB_BASE = "https://img.pawchive.pw/thumbnail/data"
    private const val PAGE_SIZE = 50

    private val creatorsMutex = Mutex()
    private val requestPacingMutex = Mutex()
    @Volatile
    private var lastNetworkRequestAtMs: Long = 0L
    private const val MIN_REQUEST_INTERVAL_MS = 450L

    @Volatile
    private var cachedRawCreators: List<RawPawchiveCreator> = emptyList()
    @Volatile
    private var creatorNameLookup: Map<String, String> = emptyMap()
    @Volatile
    private var cachedCreatorsTimestampMs: Long = 0L
    private const val CREATORS_CACHE_TTL_MS = 30 * 60 * 1000L
    private const val POSTS_PAGE_CACHE_TTL_MS = 5 * 60 * 1000L

    // Bounded fast lookup of creator display names by "${service}_${id}" for Posts feed enrichment
    private val creatorNameMap = com.example.util.BoundedTtlCache<String, String>(
        maxEntries = 2048,
        ttlMs = CREATORS_CACHE_TTL_MS
    )

    // Bounded in-memory cache of paginated post results by "sort|service|query|page"
    private val postsPageCache = com.example.util.BoundedTtlCache<String, Pair<List<PawchivePostEntry>, Boolean>>(
        maxEntries = 48,
        ttlMs = POSTS_PAGE_CACHE_TTL_MS
    )

    // Bounded in-memory cache of creator media pages by "service|creatorId|query|page"
    private val creatorMediaCache = com.example.util.BoundedTtlCache<String, List<OnlyhavenMediaItem>>(
        maxEntries = 48,
        ttlMs = POSTS_PAGE_CACHE_TTL_MS
    )

    // Bounded in-memory cache of resolved full post details by "${service}_${creatorId}_${postId}"
    private val resolvedPostCache = com.example.util.BoundedTtlCache<String, OnlyhavenMediaItem>(
        maxEntries = 128,
        ttlMs = 20 * 60 * 1000L
    )

    private val scraperScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightPosts = ConcurrentHashMap<String, Deferred<Pair<List<PawchivePostEntry>, Boolean>>>()
    private val inFlightCreatorMedia = ConcurrentHashMap<String, Deferred<List<OnlyhavenMediaItem>>>()
    private val inFlightResolvedPosts = ConcurrentHashMap<String, Deferred<OnlyhavenMediaItem?>>()

    private val tempHostRegex = Regex("""^https?://t\d*\.pawchive\.pw/""", RegexOption.IGNORE_CASE)
    private val dateFormatters: ThreadLocal<List<SimpleDateFormat>> = ThreadLocal.withInitial {
        listOf(
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd HH:mm",
            "yyyy-MM-dd"
        ).map { pattern ->
            SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    }

    init {
        com.example.util.CentralCacheRegistry.registerClearable {
            clearDirectoryMemoryCache()
        }
    }

    fun clearDirectoryMemoryCache() {
        cachedRawCreators = emptyList()
        creatorNameLookup = emptyMap()
        cachedCreatorsTimestampMs = 0L
        creatorNameMap.clear()
        postsPageCache.clear()
        creatorMediaCache.clear()
        resolvedPostCache.clear()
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

    fun isThumbnailOnlyUrl(url: String): Boolean {
        return url.contains("img.pawchive.pw/thumbnail/", ignoreCase = true)
    }

    private val pawchiveServices = setOf("patreon", "fanbox", "subscribestar")

    private suspend fun paceRequest(minIntervalMs: Long = MIN_REQUEST_INTERVAL_MS) {
        requestPacingMutex.withLock {
            val now = System.currentTimeMillis()
            val elapsed = now - lastNetworkRequestAtMs
            if (elapsed in 0 until minIntervalMs) {
                kotlinx.coroutines.delay(minIntervalMs - elapsed)
            }
            lastNetworkRequestAtMs = System.currentTimeMillis()
        }
    }

    /**
     * Fetches text/JSON/HTML from `pawchive.pw` with request pacing and automatic retry + backoff
     * on HTTP 429 (Too Many Requests) or transient 502/503/504 responses.
     */
    private suspend fun fetchPawchiveBody(
        url: String,
        referer: String = "$WEB_BASE/",
        maxAttempts: Int = 3
    ): String = withContext(Dispatchers.IO) {
        var lastException: Exception? = null
        for (attempt in 0 until maxAttempts) {
            paceRequest(if (attempt == 0) MIN_REQUEST_INTERVAL_MS else 600L)
            var retryDelayMs = 0L
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "text/css")
                    .header("Referer", referer)
                    .build()

                val bodyText = NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        response.body?.string().orEmpty()
                    } else if (response.code == 429 || response.code in 502..504) {
                        val retryAfterHeader = response.header("Retry-After")?.trim()?.toLongOrNull()
                        retryDelayMs = if (retryAfterHeader != null && retryAfterHeader > 0L) {
                            (retryAfterHeader * 1000L).coerceIn(900L, 4500L)
                        } else {
                            1000L * (attempt + 1)
                        }
                        throw IllegalStateException("HTTP ${response.code}: ${response.message}")
                    } else {
                        throw IllegalStateException("HTTP ${response.code}: ${response.message}")
                    }
                }
                return@withContext bodyText
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                lastException = e
                if (attempt < maxAttempts - 1 && retryDelayMs > 0L) {
                    Log.w(TAG, "Pawchive transient ${e.message} on $url (attempt ${attempt + 1}/$maxAttempts), retrying in ${retryDelayMs}ms")
                    kotlinx.coroutines.delay(retryDelayMs)
                } else {
                    break
                }
            }
        }
        throw (lastException ?: IllegalStateException("Failed to fetch $url"))
    }

    fun isPawchiveService(service: String): Boolean {
        return service.trim().lowercase() in pawchiveServices
    }

    fun isPawchiveCreator(creator: OnlyhavenCreator): Boolean {
        if (creator.profileUrl.contains("pawchive.pw", ignoreCase = true) ||
            creator.avatarUrl.contains("pawchive.pw", ignoreCase = true) ||
            creator.headerUrl.contains("pawchive.pw", ignoreCase = true)
        ) {
            return true
        }
        val isExplicitOnlyhavenHost = creator.profileUrl.contains("cum.st", ignoreCase = true) ||
            creator.profileUrl.contains("coomer.st", ignoreCase = true) ||
            creator.avatarUrl.contains("cum.st", ignoreCase = true)
        if (isExplicitOnlyhavenHost) return false
        return isPawchiveService(creator.service)
    }

    fun isPawchiveMedia(item: OnlyhavenMediaItem, service: String = ""): Boolean {
        if (item.thumbnailUrl.contains("pawchive.pw", ignoreCase = true) ||
            item.originalUrl.contains("pawchive.pw", ignoreCase = true) ||
            (item.originalUrl.startsWith("file://") && item.originalUrl.contains("pawchive_saved_media")) ||
            item.sha256.startsWith("pawchive_") ||
            item.sha256.startsWith("temp_") ||
            item.sha256.startsWith("deferred_") ||
            item.sha256.startsWith("popular_stub_")
        ) {
            return true
        }
        val isExplicitOnlyhavenHost = item.thumbnailUrl.contains("cum.st", ignoreCase = true) ||
            item.originalUrl.contains("cum.st", ignoreCase = true) ||
            item.thumbnailUrl.contains("coomer.st", ignoreCase = true) ||
            item.originalUrl.contains("coomer.st", ignoreCase = true)
        if (isExplicitOnlyhavenHost) return false
        return isPawchiveService(service)
    }

    fun isPawchiveSavedPost(post: OnlyhavenSavedPost): Boolean {
        if (post.creatorAvatarUrl.contains("pawchive.pw", ignoreCase = true)) return true
        return isPawchiveMedia(post.mediaItem, post.creatorService)
    }

    fun buildCreatorAvatarUrl(service: String, creatorId: String): String {
        return "$WEB_BASE/icons/${service.trim().lowercase()}/${creatorId.trim()}"
    }

    fun buildCreatorBannerUrl(service: String, creatorId: String): String {
        return "$WEB_BASE/banners/${service.trim().lowercase()}/${creatorId.trim()}"
    }

    fun buildCreatorProfileUrl(service: String, creatorId: String): String {
        return "$WEB_BASE/${service.trim().lowercase()}/user/${creatorId.trim()}"
    }

    fun lookupCreatorName(service: String, creatorId: String): String {
        val key = "${service.trim().lowercase()}_${creatorId.trim()}"
        return creatorNameMap.get(key)?.takeIf { it.isNotBlank() }
            ?: creatorNameLookup[key]?.takeIf { it.isNotBlank() }
            ?: creatorId
    }

    /**
     * Builds the permanent thumbnail URL on `https://img.pawchive.pw/thumbnail/data/{h1}/{h2}/{filename}`.
     * Works for both permanent archived files (`/208/b6/08b6...png`) and `preview_only: true` temporary
     * files (`/96/82/9682...png`), and never expires even after temporary signed tokens expire.
     */
    internal fun buildPermanentThumbnailUrl(rawPath: String): String {
        val clean = rawPath.trim()
        if (clean.isEmpty()) return ""
        if (clean.startsWith("http://") || clean.startsWith("https://")) {
            return clean
        }
        val filename = clean.substringAfterLast('/').substringBefore('?')
        if (filename.length >= 4) {
            val h1 = filename.substring(0, 2)
            val h2 = filename.substring(2, 4)
            return "$IMG_THUMB_BASE/$h1/$h2/$filename"
        }
        val normalizedPath = if (clean.startsWith("/")) clean else "/$clean"
        return "$IMG_THUMB_BASE$normalizedPath"
    }

    internal fun buildPermanentFullMediaUrl(server: String, rawPath: String): String {
        val cleanServer = server.trim().trimEnd('/')
        val cleanPath = rawPath.trim()
        if (cleanServer.isEmpty() || cleanPath.isEmpty()) return ""
        val normalizedPath = if (cleanPath.startsWith("/")) cleanPath else "/$cleanPath"
        return if (normalizedPath.startsWith("/data/")) {
            "$cleanServer$normalizedPath"
        } else {
            "$cleanServer/data$normalizedPath"
        }
    }

    /**
     * Checks whether a temporary signed URL (`https://t1..t4.pawchive.pw/...?e=1796462743&s=...`)
     * is missing, expired, or about to expire within 5 minutes.
     */
    fun isSignedTempUrlExpiredOrUnresolved(url: String): Boolean {
        if (url.isBlank()) return true
        if (url.startsWith("file://")) {
            val file = runCatching { File(Uri.parse(url).path ?: "") }.getOrNull()
            return file == null || !file.exists() || file.length() == 0L
        }
        // If originalUrl is still pointing at the thumbnail endpoint, it hasn't been resolved via post detail yet
        if (url.contains("img.pawchive.pw/thumbnail/", ignoreCase = true)) {
            return true
        }
        if (url.contains(".pawchive.pw/", ignoreCase = true) && (url.contains("/f/") || url.contains("/v/") || url.contains("/d/"))) {
            val expiresSec = Regex("[?&]e=(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
            if (expiresSec != null) {
                val nowSec = System.currentTimeMillis() / 1000L
                if (nowSec >= expiresSec - 300L) {
                    return true
                }
            }
        }
        return false
    }

    fun needsPostDetailResolution(mediaItem: OnlyhavenMediaItem, service: String = ""): Boolean {
        if (!isPawchiveMedia(mediaItem, service)) return false
        val attachments = mediaItem.postAttachments.ifEmpty { listOf(mediaItem) }
        return attachments.any { att ->
            isSignedTempUrlExpiredOrUnresolved(att.originalUrl) ||
                att.sha256.startsWith("temp_") ||
                att.sha256.startsWith("deferred_") ||
                att.sha256.startsWith("popular_stub_")
        }
    }

    /**
     * Loads and caches the full creator directory from `/api/v1/creators` using a streaming
     * [JsonReader] so the 16MB decompressed response is never loaded as a single String in memory.
     */
    private suspend fun ensureCreatorsDirectoryLoaded(forceRefresh: Boolean = false): List<RawPawchiveCreator> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (!forceRefresh && cachedRawCreators.isNotEmpty() && now - cachedCreatorsTimestampMs < CREATORS_CACHE_TTL_MS) {
                return@withContext cachedRawCreators
            }
            creatorsMutex.withLock {
                val checkNow = System.currentTimeMillis()
                if (!forceRefresh && cachedRawCreators.isNotEmpty() && checkNow - cachedCreatorsTimestampMs < CREATORS_CACHE_TTL_MS) {
                    return@withLock cachedRawCreators
                }

                var lastErr: Exception? = null
                for (attempt in 0 until 2) {
                    paceRequest(if (attempt == 0) MIN_REQUEST_INTERVAL_MS else 1100L)
                    var shouldRetry = false
                    try {
                        val parsedList = ArrayList<RawPawchiveCreator>(24000)
                        val parsedNames = HashMap<String, String>(24000)
                        val request = Request.Builder()
                            .url("$API_BASE/creators")
                            .header("Accept", "text/css")
                            .header("Referer", "$WEB_BASE/artists")
                            .build()

                        NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                            if (response.code == 429 || response.code in 502..504) {
                                shouldRetry = true
                                throw IllegalStateException("Pawchive creators HTTP ${response.code}")
                            }
                            if (!response.isSuccessful) {
                                throw IllegalStateException("Pawchive creators HTTP ${response.code}")
                            }
                            val body = response.body ?: return@use
                            JsonReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                                if (reader.peek() != JsonToken.BEGIN_ARRAY) return@use
                                reader.beginArray()
                                while (reader.hasNext()) {
                                    if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                                        reader.skipValue()
                                        continue
                                    }
                                    var id = ""
                                    var name = ""
                                    var publicId = ""
                                    var service = "patreon"
                                    var indexed = 0L
                                    var updated = 0L
                                    var favorited = 0
                                    var everImported = false

                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        when (reader.nextName()) {
                                            "id" -> id = if (reader.peek() != JsonToken.NULL) reader.nextString() else { reader.nextNull(); "" }
                                            "name" -> name = if (reader.peek() != JsonToken.NULL) reader.nextString() else { reader.nextNull(); "" }
                                            "public_id" -> publicId = if (reader.peek() != JsonToken.NULL) reader.nextString() else { reader.nextNull(); "" }
                                            "service" -> service = if (reader.peek() != JsonToken.NULL) reader.nextString() else { reader.nextNull(); "patreon" }
                                            "indexed" -> indexed = if (reader.peek() != JsonToken.NULL) reader.nextLong() else { reader.nextNull(); 0L }
                                            "updated" -> updated = if (reader.peek() != JsonToken.NULL) reader.nextLong() else { reader.nextNull(); 0L }
                                            "favorited" -> favorited = if (reader.peek() != JsonToken.NULL) reader.nextInt() else { reader.nextNull(); 0 }
                                            "ever_imported" -> everImported = if (reader.peek() != JsonToken.NULL) reader.nextBoolean() else { reader.nextNull(); false }
                                            else -> reader.skipValue()
                                        }
                                    }
                                    reader.endObject()

                                    if (id.isNotEmpty() && name.isNotEmpty()) {
                                        val key = "${service.lowercase()}_$id"
                                        parsedNames[key] = name
                                        if (everImported) {
                                            parsedList.add(
                                                RawPawchiveCreator(
                                                    id = id,
                                                    name = name,
                                                    publicId = publicId,
                                                    service = service,
                                                    indexed = indexed,
                                                    updated = updated,
                                                    favorited = favorited,
                                                    everImported = true
                                                )
                                            )
                                        }
                                    }
                                }
                                reader.endArray()
                            }
                        }

                        if (parsedList.isNotEmpty()) {
                            parsedList.trimToSize()
                            cachedRawCreators = parsedList
                            creatorNameLookup = parsedNames
                            cachedCreatorsTimestampMs = System.currentTimeMillis()
                            return@withLock cachedRawCreators
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        lastErr = e
                        if (shouldRetry && attempt == 0) {
                            kotlinx.coroutines.delay(1100L)
                        } else {
                            break
                        }
                    }
                }
                if (cachedRawCreators.isNotEmpty()) {
                    return@withLock cachedRawCreators
                }
                throw (lastErr ?: IllegalStateException("Failed to load Pawchive creators"))
            }
        }

    suspend fun getCreators(
        page: Int = 1,
        query: String = "",
        sortMode: PawchiveCreatorSortMode = PawchiveCreatorSortMode.POPULARITY,
        serviceFilter: PawchiveServiceFilter = PawchiveServiceFilter.ALL
    ): Pair<List<OnlyhavenCreator>, Boolean> = withContext(Dispatchers.IO) {
        try {
            val allCreators = ensureCreatorsDirectoryLoaded()
            val cleanQuery = query.trim()
            val cleanService = serviceFilter.apiValue.trim()

            val filtered = allCreators.asSequence()
                .filter { creator ->
                    (cleanService.isEmpty() || creator.service.equals(cleanService, ignoreCase = true)) &&
                        (cleanQuery.isEmpty() ||
                            creator.name.contains(cleanQuery, ignoreCase = true) ||
                            creator.publicId.contains(cleanQuery, ignoreCase = true) ||
                            creator.id.contains(cleanQuery, ignoreCase = true))
                }
                .toList()

            val sorted = when (sortMode) {
                PawchiveCreatorSortMode.POPULARITY -> filtered.sortedWith(
                    compareByDescending<RawPawchiveCreator> { it.favorited }.thenByDescending { it.updated }
                )
                PawchiveCreatorSortMode.DATE_UPDATED -> filtered.sortedWith(
                    compareByDescending<RawPawchiveCreator> { it.updated }.thenByDescending { it.favorited }
                )
                PawchiveCreatorSortMode.DATE_INDEXED -> filtered.sortedWith(
                    compareByDescending<RawPawchiveCreator> { it.indexed }.thenByDescending { it.favorited }
                )
                PawchiveCreatorSortMode.ALPHABETICAL -> filtered.sortedWith(
                    compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                )
                PawchiveCreatorSortMode.BY_SERVICE -> filtered.sortedWith(
                    compareBy<RawPawchiveCreator, String>(String.CASE_INSENSITIVE_ORDER) { it.service }
                        .thenByDescending { it.favorited }
                )
            }

            val fromIndex = ((page - 1).coerceAtLeast(0) * PAGE_SIZE).coerceAtMost(sorted.size)
            val toIndex = (fromIndex + PAGE_SIZE).coerceAtMost(sorted.size)
            val pageSlice = if (fromIndex < toIndex) sorted.subList(fromIndex, toIndex) else emptyList()
            val hasMore = toIndex < sorted.size

            val mapped = pageSlice.map { raw ->
                val displayName = raw.name
                val handle = raw.publicId.takeIf { it.isNotBlank() && !it.equals(raw.name, ignoreCase = true) } ?: raw.name
                OnlyhavenCreator(
                    id = raw.id,
                    name = handle,
                    displayName = displayName,
                    service = raw.service,
                    profileUrl = buildCreatorProfileUrl(raw.service, raw.id),
                    avatarUrl = buildCreatorAvatarUrl(raw.service, raw.id),
                    headerUrl = buildCreatorBannerUrl(raw.service, raw.id),
                    favoritedCount = raw.favorited
                )
            }
            mapped to hasMore
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Error loading Pawchive creators, attempting HTML fallback", e)
            if (page == 1) {
                val fallback = fetchCreatorsHtmlFallback(sortMode)
                if (fallback.isNotEmpty()) {
                    return@withContext fallback to false
                }
            }
            throw e
        }
    }

    private suspend fun fetchCreatorsHtmlFallback(sortMode: PawchiveCreatorSortMode): List<OnlyhavenCreator> {
        val url = if (sortMode == PawchiveCreatorSortMode.DATE_UPDATED) {
            "$WEB_BASE/artists/updated"
        } else {
            "$WEB_BASE/artists"
        }
        val html = fetchPawchiveBody(url, referer = "$WEB_BASE/")
        if (html.isEmpty()) return emptyList()
        val cardRegex = Regex(
            """<a\s+[^>]*class=["'][^"']*user-card[^"']*["'][^>]*data-id=["']([^"']+)["'][^>]*data-service=["']([^"']+)["'][\s\S]*?<div\s+class=["']user-card__name["']>([^<]+)</div>[\s\S]*?</a>"""
        )
        return cardRegex.findAll(html).map { m ->
            val id = m.groupValues[1].trim()
            val service = m.groupValues[2].trim()
            val name = decodeHtmlEntities(m.groupValues[3].trim())
            creatorNameMap.put("${service.lowercase()}_$id", name)
            OnlyhavenCreator(
                id = id,
                name = name,
                displayName = name,
                service = service,
                profileUrl = buildCreatorProfileUrl(service, id),
                avatarUrl = buildCreatorAvatarUrl(service, id),
                headerUrl = buildCreatorBannerUrl(service, id)
            )
        }.toList()
    }

    /**
     * Fetches paginated posts for the `Posts` section of `Pawchive.kt`.
     * Supports Recent (`/api/v1/posts`) and Popular (24h, Week, Month via `/posts/popular`),
     * plus search queries and service filtering.
     */
    suspend fun getPosts(
        page: Int = 1,
        query: String = "",
        sortMode: PawchivePostSortMode = PawchivePostSortMode.RECENT,
        serviceFilter: PawchiveServiceFilter = PawchiveServiceFilter.ALL
    ): Pair<List<PawchivePostEntry>, Boolean> = withContext(Dispatchers.IO) {
        val offset = (page - 1).coerceAtLeast(0) * PAGE_SIZE
        val combinedQuery = buildString {
            val cleanQ = query.trim()
            if (cleanQ.isNotEmpty()) append(cleanQ)
            val svc = serviceFilter.apiValue.trim()
            if (svc.isNotEmpty() && !cleanQ.contains("service:", ignoreCase = true)) {
                if (isNotEmpty()) append(" ")
                append("service:").append(svc)
            }
        }.trim()

        val cacheKey = "${sortMode.apiValue}|${serviceFilter.apiValue}|${combinedQuery.lowercase()}|$page"
        postsPageCache.get(cacheKey)?.let { cachedResult ->
            if (cachedResult.first.isNotEmpty()) {
                val refreshedNames = cachedResult.first.map { entry ->
                    val latestName = lookupCreatorName(entry.service, entry.creatorId)
                    if (latestName != entry.creatorName) entry.copy(creatorName = latestName) else entry
                }
                return@withContext refreshedNames to cachedResult.second
            }
        }

        coalesceInFlight(inFlightPosts, cacheKey) {
            postsPageCache.get(cacheKey)?.let { cachedResult ->
                if (cachedResult.first.isNotEmpty()) {
                    val refreshedNames = cachedResult.first.map { entry ->
                        val latestName = lookupCreatorName(entry.service, entry.creatorId)
                        if (latestName != entry.creatorName) entry.copy(creatorName = latestName) else entry
                    }
                    return@coalesceInFlight refreshedNames to cachedResult.second
                }
            }

            if (sortMode != PawchivePostSortMode.RECENT && combinedQuery.isEmpty()) {
                val popularUrl = "$WEB_BASE/posts/popular?period=${URLEncoder.encode(sortMode.apiValue, "UTF-8")}&o=$offset"
                val popularRes = parsePostsHtmlPage(popularUrl, referer = "$WEB_BASE/posts/popular")
                if (popularRes.first.isNotEmpty()) {
                    postsPageCache.put(cacheKey, popularRes)
                }
                return@coalesceInFlight popularRes
            }

            val urlBuilder = StringBuilder("$API_BASE/posts?o=$offset")
            if (combinedQuery.isNotEmpty()) {
                urlBuilder.append("&q=").append(URLEncoder.encode(combinedQuery, "UTF-8"))
            }

            try {
                val jsonStr = fetchPawchiveBody(
                    url = urlBuilder.toString(),
                    referer = "$WEB_BASE/posts"
                )
                if (jsonStr.isBlank()) return@coalesceInFlight emptyList<PawchivePostEntry>() to false

                val postsArray = when {
                    jsonStr.trimStart().startsWith("[") -> JSONArray(jsonStr)
                    jsonStr.trimStart().startsWith("{") -> JSONObject(jsonStr).optJSONArray("posts") ?: JSONArray()
                    else -> JSONArray()
                }

                val results = mutableListOf<PawchivePostEntry>()
                for (i in 0 until postsArray.length()) {
                    val postObj = postsArray.optJSONObject(i) ?: continue
                    parsePostEntry(postObj)?.let { results.add(it) }
                }

                val hasMore = postsArray.length() >= PAGE_SIZE
                val pair = results to hasMore
                if (results.isNotEmpty()) {
                    postsPageCache.put(cacheKey, pair)
                }
                pair
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "API posts fetch failed (${e.message}), falling back to HTML /posts endpoint")
                val htmlFallbackUrl = buildString {
                    append("$WEB_BASE/posts?o=$offset")
                    if (combinedQuery.isNotEmpty()) {
                        append("&q=").append(URLEncoder.encode(combinedQuery, "UTF-8"))
                    }
                }
                val fallbackRes = parsePostsHtmlPage(htmlFallbackUrl, referer = "$WEB_BASE/posts")
                if (fallbackRes.first.isNotEmpty()) {
                    postsPageCache.put(cacheKey, fallbackRes)
                    return@coalesceInFlight fallbackRes
                }
                throw e
            }
        }
    }

    private suspend fun parsePostsHtmlPage(
        url: String,
        referer: String
    ): Pair<List<PawchivePostEntry>, Boolean> {
        val html = fetchPawchiveBody(url, referer = referer)
        if (html.isBlank()) return emptyList<PawchivePostEntry>() to false

        val articleRegex = Regex(
            """<article\s+[^>]*class=["'][^"']*post-card[^"']*["'][^>]*data-id=["']([^"']+)["'][^>]*data-service=["']([^"']+)["'][^>]*data-user=["']([^"']+)["'][\s\S]*?</article>"""
        )
        val headerRegex = Regex("""<header\s+class=["']post-card__header["']>([\s\S]*?)</header>""")
        val imgRegex = Regex("""<img\s+[^>]*class=["']post-card__image["'][^>]*src=["']([^"']+)["']""")
        val timeRegex = Regex("""<time\s+[^>]*datetime=["']([^"']+)["']""")
        val attCountRegex = Regex("""(\d+)\s+attachment""", RegexOption.IGNORE_CASE)

        val entries = mutableListOf<PawchivePostEntry>()
        val matches = articleRegex.findAll(html).toList()
        for (match in matches) {
            val block = match.value
            val postId = match.groupValues[1].trim()
            val service = match.groupValues[2].trim()
            val creatorId = match.groupValues[3].trim()
            val rawTitle = headerRegex.find(block)?.groupValues?.getOrNull(1).orEmpty()
            val title = decodeHtmlEntities(stripHtmlTags(rawTitle)).ifBlank { "Untitled Post" }
            val thumbUrl = imgRegex.find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (thumbUrl.isEmpty()) continue

            val dateStr = timeRegex.find(block)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val publishedAt = parseIsoOrSpaceDateMillis(dateStr)
            val attCount = attCountRegex.find(block)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1

            val creatorName = lookupCreatorName(service, creatorId)
            val creatorAvatar = buildCreatorAvatarUrl(service, creatorId)
            val isGif = thumbUrl.endsWith(".gif", ignoreCase = true)
            val kind = if (isGif) "gif" else "image"
            val mimeType = if (isGif) "image/gif" else "image/jpeg"

            val placeholderAttachments = if (attCount > 1) {
                (0 until attCount).map { idx ->
                    OnlyhavenMediaItem(
                        id = "${postId}_$idx",
                        sha256 = "popular_stub_${service}_${creatorId}_${postId}_$idx",
                        kind = kind,
                        mimeType = mimeType,
                        originalFilename = thumbUrl.substringAfterLast('/'),
                        width = 0,
                        height = 0,
                        durationMs = null,
                        thumbnailUrl = thumbUrl,
                        originalUrl = thumbUrl,
                        postCaption = title,
                        postId = postId,
                        publishedAt = publishedAt
                    )
                }
            } else {
                emptyList()
            }

            val mediaItem = OnlyhavenMediaItem(
                id = "${postId}_0",
                sha256 = "popular_stub_${service}_${creatorId}_${postId}_0",
                kind = kind,
                mimeType = mimeType,
                originalFilename = thumbUrl.substringAfterLast('/'),
                width = 0,
                height = 0,
                durationMs = null,
                thumbnailUrl = thumbUrl,
                originalUrl = thumbUrl,
                postCaption = title,
                postId = postId,
                publishedAt = publishedAt,
                postAttachments = placeholderAttachments
            )

            entries.add(
                PawchivePostEntry(
                    postId = postId,
                    creatorId = creatorId,
                    creatorName = creatorName,
                    creatorAvatarUrl = creatorAvatar,
                    service = service,
                    title = title,
                    excerpt = "",
                    publishedAt = publishedAt,
                    attachmentCount = attCount.coerceAtLeast(1),
                    hasTemporaryMedia = true,
                    mediaItem = mediaItem
                )
            )
        }

        val hasMore = matches.size >= PAGE_SIZE
        return entries to hasMore
    }

    /**
     * Fetches paginated media posts for a specific Pawchive creator (`/api/v1/{service}/user/{creatorId}/posts`).
     * Used by `CreatorDetailsScreen` when viewing a Pawchive creator.
     */
    suspend fun getCreatorMedia(
        service: String,
        creatorId: String,
        page: Int = 1,
        query: String = ""
    ): List<OnlyhavenMediaItem> = withContext(Dispatchers.IO) {
        val cleanService = service.trim().lowercase().ifEmpty { "patreon" }
        val cleanId = creatorId.trim()
        if (cleanId.isEmpty()) return@withContext emptyList()

        val cacheKey = "$cleanService|$cleanId|${query.trim().lowercase()}|$page"
        creatorMediaCache.get(cacheKey)?.let { cachedItems ->
            if (cachedItems.isNotEmpty()) {
                return@withContext cachedItems
            }
        }

        coalesceInFlight(inFlightCreatorMedia, cacheKey) {
            creatorMediaCache.get(cacheKey)?.let { cachedItems ->
                if (cachedItems.isNotEmpty()) {
                    return@coalesceInFlight cachedItems
                }
            }

            val offset = (page - 1).coerceAtLeast(0) * PAGE_SIZE
            val urlBuilder = StringBuilder("$API_BASE/$cleanService/user/$cleanId/posts?o=$offset")
            if (query.isNotBlank()) {
                urlBuilder.append("&q=").append(URLEncoder.encode(query.trim(), "UTF-8"))
            }

            try {
                val jsonStr = fetchPawchiveBody(
                    url = urlBuilder.toString(),
                    referer = "$WEB_BASE/$cleanService/user/$cleanId"
                )
                if (jsonStr.isBlank()) return@coalesceInFlight emptyList()

                val postsArray = when {
                    jsonStr.trimStart().startsWith("[") -> JSONArray(jsonStr)
                    jsonStr.trimStart().startsWith("{") -> JSONObject(jsonStr).optJSONArray("posts") ?: JSONArray()
                    else -> JSONArray()
                }

                val items = mutableListOf<OnlyhavenMediaItem>()
                for (i in 0 until postsArray.length()) {
                    val postObj = postsArray.optJSONObject(i) ?: continue
                    parsePostEntry(postObj)?.mediaItem?.let { items.add(it) }
                }
                if (items.isNotEmpty()) {
                    creatorMediaCache.put(cacheKey, items)
                }
                items
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "API creator media fetch failed (${e.message}), trying HTML creator page fallback")
                val htmlUrl = buildString {
                    append("$WEB_BASE/$cleanService/user/$cleanId?o=$offset")
                    if (query.isNotBlank()) {
                        append("&q=").append(URLEncoder.encode(query.trim(), "UTF-8"))
                    }
                }
                val fallbackEntries = parsePostsHtmlPage(htmlUrl, referer = "$WEB_BASE/$cleanService/user/$cleanId").first
                val fallbackItems = fallbackEntries.map { it.mediaItem }
                if (fallbackItems.isNotEmpty()) {
                    creatorMediaCache.put(cacheKey, fallbackItems)
                    return@coalesceInFlight fallbackItems
                }
                throw e
            }
        }
    }

    /**
     * Resolves full post details from `/api/v1/{service}/user/{creatorId}/post/{postId}` to obtain
     * all post attachments, CDN storage servers (`n1..n4.pawchive.pw`), and fresh signed `temp_url`s
     * for `preview_only: true` images and `deferred: true` videos.
     */
    suspend fun resolveFullPostMedia(
        service: String,
        creatorId: String,
        postId: String,
        fallback: OnlyhavenMediaItem? = null,
        forceRefresh: Boolean = false
    ): OnlyhavenMediaItem? = withContext(Dispatchers.IO) {
        val cleanService = service.trim().lowercase()
        val cleanCreatorId = creatorId.trim()
        val cleanPostId = postId.trim().substringBefore('_')
        if (cleanService.isEmpty() || cleanCreatorId.isEmpty() || cleanPostId.isEmpty()) {
            return@withContext fallback
        }

        val cacheKey = "${cleanService}_${cleanCreatorId}_$cleanPostId"
        if (!forceRefresh) {
            val cached = resolvedPostCache.get(cacheKey)
            if (cached != null && !needsPostDetailResolution(cached, cleanService)) {
                return@withContext cached
            }
        }

        val inFlightKey = if (forceRefresh) "$cacheKey|refresh" else cacheKey
        coalesceInFlight(inFlightResolvedPosts, inFlightKey) {
            if (!forceRefresh) {
                val cached = resolvedPostCache.get(cacheKey)
                if (cached != null && !needsPostDetailResolution(cached, cleanService)) {
                    return@coalesceInFlight cached
                }
            }
            val pageReferer = "$WEB_BASE/$cleanService/user/$cleanCreatorId/post/$cleanPostId"
            try {
                val detailUrl = "$API_BASE/$cleanService/user/$cleanCreatorId/post/$cleanPostId"
                val jsonStr = fetchPawchiveBody(
                    url = detailUrl,
                    referer = pageReferer
                )
                if (jsonStr.isNotBlank()) {
                    val root = JSONObject(jsonStr)
                    val postObj = root.optJSONObject("post") ?: root
                    val parsed = parsePostEntry(postObj, detailRoot = root)?.mediaItem
                    if (parsed != null) {
                        resolvedPostCache.put(cacheKey, parsed)
                        return@coalesceInFlight parsed
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to resolve full post detail JSON for $cacheKey (${e.message}), trying HTML post fallback")
                val htmlFallback = runCatching {
                    parseSinglePostHtmlFallback(
                        service = cleanService,
                        creatorId = cleanCreatorId,
                        postId = cleanPostId,
                        fallback = fallback
                    )
                }.getOrNull()
                if (htmlFallback != null) {
                    resolvedPostCache.put(cacheKey, htmlFallback)
                    return@coalesceInFlight htmlFallback
                }
            }
            fallback
        }
    }

    private suspend fun parseSinglePostHtmlFallback(
        service: String,
        creatorId: String,
        postId: String,
        fallback: OnlyhavenMediaItem?
    ): OnlyhavenMediaItem? {
        val url = "$WEB_BASE/$service/user/$creatorId/post/$postId"
        val html = fetchPawchiveBody(url, referer = "$WEB_BASE/$service/user/$creatorId")
        if (html.isBlank()) return fallback

        val linkRegex = Regex(
            """<a\s+[^>]*class=["'][^"']*fileThumb[^"']*["'][^>]*href=["']([^"']+)["'][\s\S]*?<img\s+[^>]*src=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        val matches = linkRegex.findAll(html).toList()
        if (matches.isEmpty()) return fallback

        val caption = fallback?.postCaption
        val publishedAt = fallback?.publishedAt ?: 0L
        val attachments = matches.mapIndexed { idx, match ->
            val rawFull = decodeHtmlEntities(match.groupValues[1].trim())
            val rawThumb = decodeHtmlEntities(match.groupValues[2].trim())
            val fullUrl = when {
                rawFull.startsWith("http://") || rawFull.startsWith("https://") -> rawFull
                rawFull.startsWith("//") -> "https:$rawFull"
                rawFull.startsWith("/") -> "$WEB_BASE$rawFull"
                else -> rawFull
            }
            val thumbUrl = when {
                rawThumb.startsWith("http://") || rawThumb.startsWith("https://") -> rawThumb
                rawThumb.startsWith("//") -> "https:$rawThumb"
                rawThumb.startsWith("/") -> "$WEB_BASE$rawThumb"
                else -> rawThumb.ifBlank { fullUrl }
            }
            val filename = fullUrl.substringAfterLast('/').substringBefore('?')
            val isGif = filename.endsWith(".gif", ignoreCase = true)
            val kind = if (isGif) "gif" else "image"
            val mimeType = when {
                isGif -> "image/gif"
                filename.endsWith(".png", ignoreCase = true) -> "image/png"
                filename.endsWith(".webp", ignoreCase = true) -> "image/webp"
                else -> "image/jpeg"
            }
            OnlyhavenMediaItem(
                id = "${postId}_$idx",
                sha256 = "pawchive_${service}_${creatorId}_${postId}_$idx",
                kind = kind,
                mimeType = mimeType,
                originalFilename = filename.ifEmpty { "post_${postId}_$idx" },
                width = 0,
                height = 0,
                durationMs = null,
                thumbnailUrl = thumbUrl.ifBlank { fullUrl },
                originalUrl = fullUrl.ifBlank { thumbUrl },
                postCaption = caption,
                postId = postId,
                publishedAt = publishedAt
            )
        }
        val cover = attachments.firstOrNull() ?: return fallback
        return cover.copy(postAttachments = attachments)
    }

    /**
     * Snapshots temporary (`t1..t4.pawchive.pw` or `preview_only`) images to permanent local files
     * inside `filesDir/pawchive_saved_media/` when a user saves a Pawchive post, ensuring that saved
     * posts remain viewable forever even after the remote `temp_expires` window elapses.
     */
    suspend fun persistTemporaryMediaForSavedPost(
        context: Context,
        mediaItem: OnlyhavenMediaItem,
        service: String,
        creatorId: String
    ): OnlyhavenMediaItem = withContext(Dispatchers.IO) {
        val postId = mediaItem.postId.ifEmpty { mediaItem.id }
        val resolved = if (needsPostDetailResolution(mediaItem, service)) {
            resolveFullPostMedia(
                service = service,
                creatorId = creatorId,
                postId = postId,
                fallback = mediaItem
            ) ?: mediaItem
        } else {
            mediaItem
        }

        val savedDir = File(context.filesDir, "pawchive_saved_media").apply {
            if (!exists()) mkdirs()
        }

        val attachments = resolved.postAttachments.ifEmpty { listOf(resolved) }
        val updatedAttachments = attachments.mapIndexed { idx, att ->
            if (att.kind.equals("video", ignoreCase = true)) {
                att
            } else {
                val isTempSource = tempHostRegex.containsMatchIn(att.originalUrl) ||
                    att.sha256.startsWith("temp_") ||
                    att.originalUrl.contains("?e=", ignoreCase = true) ||
                    att.originalUrl.contains("&e=", ignoreCase = true)
                if (!isTempSource) {
                    att
                } else {
                    val ext = determineExtension(att.originalFilename, att.mimeType, att.thumbnailUrl)
                    val safeKey = "${service}_${creatorId}_${postId}_$idx.$ext"
                        .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val targetFile = File(savedDir, safeKey)

                    if (!targetFile.exists() || targetFile.length() == 0L) {
                        val downloadCandidates = listOfNotNull(
                            att.originalUrl.takeIf { it.startsWith("http") },
                            att.thumbnailUrl.takeIf { it.startsWith("http") }
                        ).distinct()

                        for (candidateUrl in downloadCandidates) {
                            val downloaded = runCatching {
                                val req = Request.Builder()
                                    .url(candidateUrl)
                                    .header("Referer", "$WEB_BASE/")
                                    .build()
                                NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                                    if (resp.isSuccessful) {
                                        val body = resp.body
                                        if (body != null) {
                                            targetFile.outputStream().use { out ->
                                                body.byteStream().copyTo(out)
                                            }
                                            targetFile.length() > 0L
                                        } else false
                                    } else false
                                }
                            }.getOrDefault(false)
                            if (downloaded) break
                            if (targetFile.exists() && targetFile.length() == 0L) {
                                targetFile.delete()
                            }
                        }
                    }

                    if (targetFile.exists() && targetFile.length() > 0L) {
                        val localUri = Uri.fromFile(targetFile).toString()
                        att.copy(originalUrl = localUri)
                    } else {
                        if (targetFile.exists() && targetFile.length() == 0L) {
                            targetFile.delete()
                        }
                        att
                    }
                }
            }
        }

        val cover = updatedAttachments.firstOrNull() ?: resolved
        cover.copy(postAttachments = updatedAttachments)
    }

    fun deletePersistedMediaForSavedPost(
        context: Context,
        post: OnlyhavenSavedPost
    ) {
        runCatching {
            val savedDir = File(context.filesDir, "pawchive_saved_media")
            if (!savedDir.exists()) return
            val canonicalSavedDir = savedDir.canonicalFile
            val attachments = post.mediaItem.postAttachments.ifEmpty { listOf(post.mediaItem) }
            attachments.forEach { att ->
                if (att.originalUrl.startsWith("file://")) {
                    val path = Uri.parse(att.originalUrl).path
                    if (!path.isNullOrBlank()) {
                        val file = File(path).canonicalFile
                        if (file.parentFile == canonicalSavedDir && file.exists()) {
                            file.delete()
                        }
                    }
                }
            }
        }
    }

    internal fun parsePostEntry(
        post: JSONObject,
        detailRoot: JSONObject? = null
    ): PawchivePostEntry? {
        val postId = post.optCleanString("id").trim()
        if (postId.isEmpty()) return null

        val creatorId = post.optCleanString("user").trim()
        val service = post.optCleanString("service", "patreon").trim().lowercase().ifEmpty { "patreon" }
        val rawTitle = post.optCleanString("title").trim()
        val title = decodeHtmlEntities(rawTitle).ifBlank { "Untitled Post" }

        val rawBody = post.optCleanString("content").ifBlank { post.optCleanString("substring") }
        val cleanExcerpt = decodeHtmlEntities(stripHtmlTags(rawBody))
            .replace(Regex("\\s+"), " ")
            .trim()

        val caption = buildString {
            if (title.isNotBlank() && !title.equals("Untitled Post", ignoreCase = true)) {
                append(title)
            }
            if (cleanExcerpt.isNotBlank() && !cleanExcerpt.equals(title, ignoreCase = true)) {
                if (isNotEmpty()) append("\n\n")
                append(cleanExcerpt)
            }
        }.takeIf { it.isNotBlank() }

        val publishedStr = post.optCleanString("published").ifBlank { post.optCleanString("added") }
        val publishedAt = parseIsoOrSpaceDateMillis(publishedStr)

        // Build lookup maps from top-level detailRoot arrays (`previews`, `attachments`, `videos`)
        // when parsing a single post detail endpoint (`/api/v1/{service}/user/{creatorId}/post/{postId}`).
        val detailMetaByPath = HashMap<String, JSONObject>()
        val detailMetaByName = HashMap<String, JSONObject>()
        if (detailRoot != null) {
            listOf("previews", "attachments", "videos").forEach { arrayKey ->
                val arr = detailRoot.optJSONArray(arrayKey) ?: return@forEach
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val p = item.optCleanString("path").trim()
                    val n = item.optCleanString("name").trim()
                    if (p.isNotEmpty()) {
                        val existing = detailMetaByPath[p]
                        if (existing == null ||
                            item.optCleanString("temp_url").isNotBlank() ||
                            item.optCleanString("server").isNotBlank()
                        ) {
                            detailMetaByPath[p] = item
                        }
                    }
                    if (n.isNotEmpty()) {
                        val existing = detailMetaByName[n]
                        if (existing == null ||
                            item.optCleanString("temp_url").isNotBlank() ||
                            item.optCleanString("server").isNotBlank()
                        ) {
                            detailMetaByName[n] = item
                        }
                    }
                }
            }
        }

        val fileObj = post.optJSONObject("file")
        val attachmentsArr = post.optJSONArray("attachments") ?: JSONArray()

        // Collect all raw file objects
        val rawFiles = mutableListOf<JSONObject>()
        if (fileObj != null && (fileObj.has("path") || fileObj.has("temp_url") || fileObj.has("name"))) {
            rawFiles.add(fileObj)
        }
        for (i in 0 until attachmentsArr.length()) {
            attachmentsArr.optJSONObject(i)?.let { rawFiles.add(it) }
        }
        if (rawFiles.isEmpty()) return null

        // Determine if `file` is purely a cover thumbnail for a video attachment
        // (e.g., file="thumbnail.jpg" or "797435419.jpg" paired with attachment="797435419.mp4")
        val hasVideoAttachment = (0 until attachmentsArr.length()).any { idx ->
            val att = attachmentsArr.optJSONObject(idx) ?: return@any false
            isVideoFilename(att.optCleanString("name").ifBlank { att.optCleanString("path") })
        }
        val firstVideoBaseName = (0 until attachmentsArr.length()).asSequence()
            .mapNotNull { attachmentsArr.optJSONObject(it)?.optCleanString("name") }
            .firstOrNull { isVideoFilename(it) }
            ?.substringBeforeLast('.')
            ?.lowercase()

        val filePath = fileObj.optCleanString("path")
        val fileName = fileObj.optCleanString("name")
        val fileBaseName = fileName.substringBeforeLast('.').lowercase()
        val postCoverThumbUrl = if (filePath.isNotBlank()) buildPermanentThumbnailUrl(filePath) else ""

        val isFileCoverOnlyForVideo = hasVideoAttachment && fileObj != null && !isVideoFilename(fileName) && (
            fileBaseName in setOf("thumbnail", "thumb", "cover", "poster", "preview") ||
                (firstVideoBaseName != null && fileBaseName == firstVideoBaseName)
        )

        var hasTempMedia = post.optCleanString("preview_state") == "pending"
        val mediaAttachments = mutableListOf<OnlyhavenMediaItem>()

        for ((index, raw) in rawFiles.withIndex()) {
            if (index == 0 && isFileCoverOnlyForVideo) {
                if (raw.optBoolean("preview_only", false)) hasTempMedia = true
                continue
            }

            val name = raw.optCleanString("name").trim()
            val path = raw.optCleanString("path").trim()
            val detailMeta = (if (path.isNotEmpty()) detailMetaByPath[path] else null)
                ?: (if (name.isNotEmpty()) detailMetaByName[name] else null)

            val server = raw.optCleanString("server").trim()
                .ifEmpty { detailMeta.optCleanString("server").trim() }
            val tempUrl = raw.optCleanString("temp_url").trim()
                .ifEmpty { detailMeta.optCleanString("temp_url").trim() }
            val tempDownloadUrl = raw.optCleanString("temp_download_url").trim()
                .ifEmpty { detailMeta.optCleanString("temp_download_url").trim() }
            val isPreviewOnly = raw.optBoolean("preview_only", false) ||
                (detailMeta?.optBoolean("preview_only", false) == true)
            val isDeferred = raw.optBoolean("deferred", false) ||
                (detailMeta?.optBoolean("deferred", false) == true)

            if (isPreviewOnly || isDeferred || tempUrl.isNotEmpty()) {
                hasTempMedia = true
            }

            val candidateName = name.ifEmpty { path.substringAfterLast('/') }
            val isVideo = isVideoFilename(candidateName) || tempUrl.contains(".m3u8", ignoreCase = true)
            val isImageOrGif = isImageFilename(candidateName) || (!isVideo && path.isNotEmpty() && isImageFilename(path))

            // Skip non-media archives (.zip, .rar, .pdf, .mp3, .7z, .psd, .clip)
            if (!isVideo && !isImageOrGif) continue

            val isGif = candidateName.endsWith(".gif", ignoreCase = true) || path.endsWith(".gif", ignoreCase = true)
            val kind = when {
                isVideo -> "video"
                isGif -> "gif"
                else -> "image"
            }
            val mimeType = when (kind) {
                "video" -> if (tempUrl.contains(".m3u8", ignoreCase = true)) "application/x-mpegURL" else "video/mp4"
                "gif" -> "image/gif"
                else -> if (candidateName.endsWith(".png", ignoreCase = true)) "image/png" else "image/jpeg"
            }

            val permanentThumb = when {
                path.isNotBlank() && !isVideo -> buildPermanentThumbnailUrl(path)
                postCoverThumbUrl.isNotBlank() -> postCoverThumbUrl
                else -> ""
            }

            val fullUrl = when {
                tempUrl.isNotBlank() -> tempUrl
                tempDownloadUrl.isNotBlank() -> tempDownloadUrl
                server.isNotBlank() && path.isNotBlank() -> buildPermanentFullMediaUrl(server, path)
                detailRoot != null && !isPreviewOnly && !isDeferred && path.isNotBlank() -> buildPermanentFullMediaUrl(WEB_BASE, path)
                permanentThumb.isNotBlank() -> permanentThumb
                else -> ""
            }

            // If we have neither a thumbnail nor a playable/viewable URL, skip
            if (permanentThumb.isBlank() && fullUrl.isBlank()) continue

            val sha256Hash = extractHashFromPath(path) ?: when {
                isDeferred -> "deferred_${service}_${creatorId}_${postId}_$index"
                isPreviewOnly -> "temp_${service}_${creatorId}_${postId}_$index"
                else -> "pawchive_${service}_${creatorId}_${postId}_$index"
            }

            val effectiveSha = if (isPreviewOnly && !tempUrl.startsWith("http")) {
                "temp_${sha256Hash}"
            } else if (isDeferred && !tempUrl.startsWith("http")) {
                "deferred_${sha256Hash}"
            } else {
                sha256Hash
            }

            mediaAttachments.add(
                OnlyhavenMediaItem(
                    id = "${postId}_$index",
                    sha256 = effectiveSha,
                    kind = kind,
                    mimeType = mimeType,
                    originalFilename = candidateName.ifEmpty { "post_${postId}_$index" },
                    width = 0,
                    height = 0,
                    durationMs = null,
                    thumbnailUrl = permanentThumb.ifBlank { fullUrl },
                    originalUrl = fullUrl.ifBlank { permanentThumb },
                    postCaption = caption,
                    postId = postId,
                    publishedAt = publishedAt
                )
            )
        }

        if (mediaAttachments.isEmpty()) return null

        val cover = mediaAttachments.first()
        val hydratedCover = cover.copy(postAttachments = mediaAttachments)
        val creatorName = lookupCreatorName(service, creatorId)

        return PawchivePostEntry(
            postId = postId,
            creatorId = creatorId,
            creatorName = creatorName,
            creatorAvatarUrl = buildCreatorAvatarUrl(service, creatorId),
            service = service,
            title = title,
            excerpt = cleanExcerpt,
            publishedAt = publishedAt,
            attachmentCount = mediaAttachments.size,
            hasTemporaryMedia = hasTempMedia,
            mediaItem = hydratedCover
        )
    }

    private fun extractHashFromPath(path: String): String? {
        if (path.isBlank()) return null
        val filePart = path.substringAfterLast('/').substringBefore('.')
        return filePart.takeIf { it.length >= 16 }
    }

    private fun isVideoFilename(name: String): Boolean {
        val lower = name.trim().lowercase().substringBefore('?')
        return lower.endsWith(".mp4") ||
            lower.endsWith(".m4v") ||
            lower.endsWith(".webm") ||
            lower.endsWith(".mov") ||
            lower.endsWith(".m3u8") ||
            lower.endsWith(".mkv")
    }

    private fun isImageFilename(name: String): Boolean {
        val lower = name.trim().lowercase().substringBefore('?')
        return lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".png") ||
            lower.endsWith(".webp") ||
            lower.endsWith(".gif") ||
            lower.endsWith(".avif")
    }

    private fun determineExtension(filename: String, mimeType: String, fallbackUrl: String): String {
        val src = filename.ifBlank { fallbackUrl }.lowercase().substringBefore('?')
        return when {
            src.endsWith(".png") || mimeType.contains("png", ignoreCase = true) -> "png"
            src.endsWith(".webp") || mimeType.contains("webp", ignoreCase = true) -> "webp"
            src.endsWith(".gif") || mimeType.contains("gif", ignoreCase = true) -> "gif"
            else -> "jpg"
        }
    }

    private fun stripHtmlTags(input: String): String {
        if (input.isBlank()) return ""
        return input
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
    }

    private fun decodeHtmlEntities(input: String): String {
        if (input.isBlank() || !input.contains("&")) return input
        return input
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&nbsp;", " ")
    }

    private fun parseIsoOrSpaceDateMillis(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return 0L
        val normalized = if (trimmed.length >= 19) trimmed.substring(0, 19) else trimmed
        val formatters = dateFormatters.get() ?: return 0L
        for (sdf in formatters) {
            try {
                val parsed = sdf.parse(normalized)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }
}
