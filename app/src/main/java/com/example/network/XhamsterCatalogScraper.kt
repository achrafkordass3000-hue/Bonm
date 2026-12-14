package com.example.network

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class XhamsterProfileSort(
    val displayName: String,
    val pathSegment: String
) {
    TRENDING("Trending", ""),
    NEWEST("Newest", "newest"),
    BEST_VIDEOS("Best Videos", "best"),
    VIEWS("Views", "most-viewed"),
    COMMENTS("Comments", "most-commented");

    companion object {
        fun fromNameOrDefault(raw: String?): XhamsterProfileSort {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    (it.pathSegment.isNotEmpty() && it.pathSegment.equals(clean, ignoreCase = true)) ||
                    it.displayName.equals(clean, ignoreCase = true)
            } ?: NEWEST
        }
    }
}

enum class XhamsterQualityFilter(
    val displayName: String,
    val queryValue: String
) {
    ALL("All", ""),
    Q720P("720p+", "720p"),
    Q1080P("1080p+", "1080p"),
    Q2160P("2160p+", "2160p");

    companion object {
        fun fromNameOrDefault(raw: String?): XhamsterQualityFilter {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    (it.queryValue.isNotEmpty() && it.queryValue.equals(clean, ignoreCase = true)) ||
                    it.displayName.equals(clean, ignoreCase = true)
            } ?: ALL
        }
    }
}

/**
 * Official xHamster main website feed sort modes matching xhamster.com's server-side routes.
 */
enum class XhamsterFeedSort(
    val displayName: String,
    val subtitle: String,
    val pathSegment: String,
    val supportsTimeFilter: Boolean = false,
    val searchSortParam: String? = null
) {
    TRENDING(
        displayName = "Trending",
        subtitle = "xHamster's default website algorithm",
        pathSegment = "",
        supportsTimeFilter = false,
        searchSortParam = null
    ),
    NEWEST(
        displayName = "Newest",
        subtitle = "Most recently uploaded videos",
        pathSegment = "newest",
        supportsTimeFilter = false,
        searchSortParam = "newest"
    ),
    BEST(
        displayName = "Best Videos",
        subtitle = "Top-rated videos across xHamster",
        pathSegment = "best",
        supportsTimeFilter = true,
        searchSortParam = "best"
    ),
    MOST_VIEWED(
        displayName = "Most Viewed",
        subtitle = "Most watched videos on xHamster",
        pathSegment = "most-viewed",
        supportsTimeFilter = true,
        searchSortParam = "views"
    ),
    MOST_COMMENTED(
        displayName = "Most Commented",
        subtitle = "Videos with the most community comments",
        pathSegment = "most-commented",
        supportsTimeFilter = false,
        searchSortParam = null
    );

    companion object {
        fun fromNameOrDefault(raw: String?): XhamsterFeedSort {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    (it.pathSegment.isNotEmpty() && it.pathSegment.equals(clean, ignoreCase = true)) ||
                    it.displayName.equals(clean, ignoreCase = true)
            } ?: TRENDING
        }
    }
}

/**
 * Official xHamster time period filters for Best Videos and Most Viewed website feeds.
 */
enum class XhamsterFeedTimeFilter(
    val displayName: String,
    val pathSegment: String
) {
    DAILY("Today", "daily"),
    WEEKLY("This Week", "weekly"),
    MONTHLY("This Month", "monthly"),
    YEARLY("This Year", "yearly"),
    ALL_TIME("All Time", "");

    companion object {
        fun fromNameOrDefault(raw: String?): XhamsterFeedTimeFilter {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    (it.pathSegment.isNotEmpty() && it.pathSegment.equals(clean, ignoreCase = true)) ||
                    it.displayName.equals(clean, ignoreCase = true)
            } ?: WEEKLY
        }
    }
}

data class XhamsterPerformerChip(
    val name: String,
    val profileUrl: String? = null,
    val avatarUrl: String? = null
)

data class XhamsterProfileDetails(
    val name: String,
    val badgeType: String = "Pornstar",
    val profileUrl: String,
    val avatarUrl: String = "",
    val coverUrl: String = "",
    val videosCount: String = "",
    val subscribers: String = "",
    val rank: String = ""
)

data class XhamsterPerformerSearchResult(
    val name: String,
    val profileUrl: String,
    val avatarUrl: String = "",
    val badgeType: String = "Pornstar",
    val videosCount: String = "",
    val subscribers: String = ""
)

data class XhamsterPerformerSearchOutcome(
    val results: List<XhamsterPerformerSearchResult>,
    val errorMessage: String? = null,
    val isNetworkOrBlockedError: Boolean = false
)

data class CustomXhamsterCatalogue(
    val id: String,
    val modelName: String,
    val profileUrl: String,
    val avatarUrl: String = "",
    val badgeType: String = "Pornstar",
    val addedAt: Long = System.currentTimeMillis()
)

data class XhamsterVideoItem(
    val id: String,
    val title: String,
    val videoUrl: String,
    val coverUrl: String,
    val fallbackCoverUrl: String? = null,
    val previewVideoUrl: String? = null,
    val duration: String = "",
    val durationSeconds: Int? = null,
    val views: String = "",
    val rating: String = "",
    val uploadDateMillis: Long? = null,
    val formattedDate: String = "",
    val qualityLabel: String = "",
    val studioName: String = "xHamster",
    val uploaderName: String = "xHamster",
    val uploaderUrl: String? = null,
    val performers: List<XhamsterPerformerChip> = emptyList()
)

data class XhamsterFeedPage(
    val items: List<XhamsterVideoItem>,
    val hasNextPage: Boolean,
    val pageTitle: String? = null,
    val profileDetails: XhamsterProfileDetails? = null
)

object XhamsterCatalogScraper {
    private const val TAG = "XhamsterCatalogScraper"
    const val BASE_URL = "https://xhamster.com"
    const val XHAMSTER_LOGO_URL =
        "https://upload.wikimedia.org/wikipedia/fr/6/6f/XHamster_logo_2016.png?utm_source=fr.wikipedia.org&utm_campaign=index&utm_content=thumbnail_unscaled&_=20180216160047"
    const val CUSTOM_CATALOGUE_ID_PREFIX = "XHAMSTER_MODEL:"
    const val ACTOR_PROFILE_ID_PREFIX = "xh_profile:"

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
    private const val DEFAULT_CSRF_TOKEN = "1"
    private const val DEFAULT_COOKIES = "age_verified=1; lang=en; video_quality=all; x_csrf_token=$DEFAULT_CSRF_TOKEN"

    @Volatile
    private var activeBaseUrl: String = BASE_URL

    private val ALLOWED_PROFILE_SEGMENTS = setOf("pornstars", "creators", "channels")
    private val SORT_PATH_SUFFIX_REGEX =
        Regex(
            """(/(?:hd|4k)(?:/(?:newest|best|most-viewed|most-commented|videos|trending))?|/(?:newest|best|most-viewed|most-commented|videos|trending))(/\d+)?$""",
            RegexOption.IGNORE_CASE
        )
    private val TRAILING_PAGE_NUM_REGEX = Regex("""/\d+$""")
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")

    private val dateFormatter = ThreadLocal.withInitial {
        SimpleDateFormat("MMM dd, yyyy", Locale.US)
    }

    private data class HttpPageResponse(
        val body: String,
        val finalUrl: String,
        val statusCode: Int
    )

    fun formatMillisToCardDate(millis: Long?): String {
        if (millis == null || millis <= 0L) return ""
        return try {
            dateFormatter.get()?.format(Date(millis)).orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun formatDurationSeconds(seconds: Int?): String {
        if (seconds == null || seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun parseDurationToSeconds(duration: String?): Int? {
        val clean = duration?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val parts = clean.split(":").mapNotNull { it.trim().toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> null
        }
    }

    fun inferBadgeLabel(profileUrl: String): String {
        val lower = profileUrl.lowercase(Locale.US)
        return when {
            lower.contains("/creators/") -> "Creator"
            lower.contains("/channels/") -> "Channel"
            lower.contains("/pornstars/") -> "Pornstar"
            else -> "Pornstar"
        }
    }

    fun isAllowedProfileUrl(url: String?): Boolean {
        val clean = normalizeProfileBaseUrl(url) ?: return false
        val path = clean.removePrefix(BASE_URL).trimStart('/')
        val parts = path.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return false
        val section = parts[0].lowercase(Locale.US)
        val slug = parts[1].lowercase(Locale.US)
        if (section !in ALLOWED_PROFILE_SEGMENTS) return false
        if (slug in setOf("search", "popular", "trending", "newest", "best", "all", "female", "male", "top", "index")) {
            return false
        }
        return slug.length >= 2 && !slug.all { it.isDigit() }
    }

    /**
     * Normalizes any xHamster Pornstar, Creator, or Channel URL to its canonical base form:
     * `https://xhamster.com/{pornstars|creators|channels}/{slug}`
     */
    fun normalizeProfileBaseUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val absolute = when {
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "$BASE_URL$trimmed"
            trimmed.contains("xhamster", ignoreCase = true) -> "https://$trimmed"
            else -> return null
        }
        val withoutQuery = absolute.substringBefore('?').substringBefore('#').trimEnd('/')
        val pathMatch = Regex(
            """https?://(?:[^/]*xhamster[^/]*)/(pornstars|creators|channels)/([^/?#]+)""",
            RegexOption.IGNORE_CASE
        ).find(withoutQuery) ?: return null
        val section = pathMatch.groupValues[1].lowercase(Locale.US)
        val slug = pathMatch.groupValues[2].trim().trimEnd('/')
        if (slug.isEmpty()) return null
        return "$BASE_URL/$section/$slug"
    }

    fun buildSlugProfileUrl(name: String, section: String = "pornstars"): String {
        val normalizedSection = section.trim('/').lowercase(Locale.US).takeIf { it in ALLOWED_PROFILE_SEGMENTS }
            ?: "pornstars"
        val slug = name.trim()
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9\s-]"""), "")
            .replace(Regex("""\s+"""), "-")
            .trim('-')
        return if (slug.isNotEmpty()) "$BASE_URL/$normalizedSection/$slug" else BASE_URL
    }

    fun buildActorProfilePerformerId(profileUrl: String): String {
        val cleanUrl = normalizeProfileBaseUrl(profileUrl)
            ?: profileUrl.trim().substringBefore('?').substringBefore('#').trimEnd('/')
        return "$ACTOR_PROFILE_ID_PREFIX$cleanUrl"
    }

    fun extractActorProfileUrl(performerId: String?): String? {
        val raw = performerId?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return when {
            raw.startsWith(ACTOR_PROFILE_ID_PREFIX, ignoreCase = true) -> {
                raw.substring(ACTOR_PROFILE_ID_PREFIX.length).trim().takeIf { it.isNotEmpty() }
            }
            XhamsterScraper.isXhamsterUrl(raw) -> normalizeProfileBaseUrl(raw) ?: raw
            else -> null
        }
    }

    fun buildCustomCatalogueId(modelName: String, profileUrl: String?): String {
        val canonical = normalizeProfileBaseUrl(profileUrl)
        if (canonical != null) {
            val parts = canonical.removePrefix("$BASE_URL/").split('/')
            if (parts.size >= 2) {
                val section = parts[0].lowercase(Locale.US).replace(Regex("""[^a-z0-9]"""), "")
                val slug = parts[1].lowercase(Locale.US).replace(Regex("""[^a-z0-9_-]"""), "")
                if (section.isNotBlank() && slug.isNotBlank()) {
                    return "$CUSTOM_CATALOGUE_ID_PREFIX${section}_$slug"
                }
            }
        }
        val nameSlug = modelName.trim()
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')
            .ifBlank { "profile" }
        return "$CUSTOM_CATALOGUE_ID_PREFIX$nameSlug"
    }

    fun buildProfilePreferenceKey(profileUrl: String?, profileName: String): String {
        val extracted = extractActorProfileUrl(profileUrl)
            ?: profileUrl?.trim()?.takeIf { it.isNotBlank() }
        val canonical = normalizeProfileBaseUrl(extracted)
        val normalized = (canonical ?: extracted)
            ?.substringBefore('?')
            ?.substringBefore('#')
            ?.replace(SORT_PATH_SUFFIX_REGEX, "")
            ?.replace(TRAILING_PAGE_NUM_REGEX, "")
            ?.trimEnd('/')
            ?.lowercase(Locale.US)
            ?.removePrefix("https://")
            ?.removePrefix("http://")
            ?.removePrefix("www.")
            ?.removePrefix("m.")
            ?.takeIf { it.isNotBlank() }
        return if (normalized != null) {
            "xh_pref:$normalized"
        } else {
            "xh_pref:name:${profileName.trim().lowercase(Locale.US)}"
        }
    }

    /**
     * Builds the exact official xHamster profile listing URL for any combination of:
     * - Profile type: Pornstar (`/pornstars/<slug>`), Creator (`/creators/<slug>`), Channel (`/channels/<slug>`)
     * - Quality: All (no prefix), 720p+ (`/hd`), 1080p+ (`/hd` + `?quality=1080p`), 2160p+ (`/4k`)
     * - Sort: Trending (root), Newest (`/newest`), Best Videos (`/best`), Views (`/most-viewed`), Comments (`/most-commented`)
     * - Pagination: page 1 (omitted), page >= 2 (`/<page>`)
     */
    fun buildProfilePageUrl(
        profileUrl: String,
        sort: XhamsterProfileSort = XhamsterProfileSort.NEWEST,
        quality: XhamsterQualityFilter = XhamsterQualityFilter.ALL,
        page: Int = 1
    ): String {
        val base = normalizeProfileBaseUrl(profileUrl)
            ?: profileUrl.trim()
                .substringBefore('?')
                .substringBefore('#')
                .replace(SORT_PATH_SUFFIX_REGEX, "")
                .replace(TRAILING_PAGE_NUM_REGEX, "")
                .trimEnd('/')
        val sb = StringBuilder(base)
        when (quality) {
            XhamsterQualityFilter.ALL -> Unit
            XhamsterQualityFilter.Q720P, XhamsterQualityFilter.Q1080P -> sb.append("/hd")
            XhamsterQualityFilter.Q2160P -> sb.append("/4k")
        }
        if (sort.pathSegment.isNotBlank()) {
            sb.append('/').append(sort.pathSegment)
        }
        if (page > 1) {
            sb.append('/').append(page)
        }
        if (quality == XhamsterQualityFilter.Q1080P) {
            sb.append("?quality=1080p")
        }
        return sb.toString()
    }

    private fun normalizeLookupKey(name: String, profileUrl: String): String {
        val canonical = normalizeProfileBaseUrl(profileUrl)
        if (canonical != null) {
            return canonical.removePrefix("$BASE_URL/").lowercase(Locale.US)
        }
        return name.trim().lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "")
    }

    private fun decodeMediaUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.startsWith("data:", ignoreCase = true)) return ""
        val decoded = XhamsterScraper.decodeXhamsterUrl(trimmed) ?: trimmed
        return when {
            decoded.startsWith("http://", ignoreCase = true) ||
                decoded.startsWith("https://", ignoreCase = true) -> decoded
            decoded.startsWith("//") -> "https:$decoded"
            else -> ""
        }
    }

    private fun extractOrigin(url: String): String {
        val match = Regex("""^(https?://[^/?#]+)""", RegexOption.IGNORE_CASE).find(url.trim())
        return match?.groupValues?.getOrNull(1)?.trimEnd('/') ?: BASE_URL
    }

    private fun extractCsrfTokenFromCookieHeader(cookieHeader: String): String {
        val match = Regex("""(?:^|;\s*)x_csrf_token=([^;\s]+)""", RegexOption.IGNORE_CASE).find(cookieHeader)
        return match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_CSRF_TOKEN
    }

    private fun extractHost(url: String): String {
        val match = Regex("""^https?://([^/?#:]+)""", RegexOption.IGNORE_CASE).find(url.trim())
        return match?.groupValues?.getOrNull(1)?.lowercase(Locale.US) ?: "xhamster.com"
    }

    /**
     * OkHttp's BridgeInterceptor overwrites manual `Cookie` headers whenever the CookieJar
     * contains any cookie for the host (such as `stick_uid` saved after the first response).
     * Seeding required cookies directly into NetworkClient's CookieJar ensures `x_csrf_token`,
     * `age_verified`, `lang`, and `video_quality` are preserved on every request.
     */
    private fun ensureCookiesSeededForUrl(url: String): String {
        val host = extractHost(url)
        val existing = NetworkClient.getCookieHeader(url).orEmpty()
        if (!existing.contains("age_verified=", ignoreCase = true)) {
            NetworkClient.seedCookie(url, "age_verified", "1", host)
        }
        if (!existing.contains("lang=", ignoreCase = true)) {
            NetworkClient.seedCookie(url, "lang", "en", host)
        }
        if (!existing.contains("video_quality=", ignoreCase = true)) {
            NetworkClient.seedCookie(url, "video_quality", "all", host)
        }
        if (!existing.contains("x_csrf_token=", ignoreCase = true)) {
            NetworkClient.seedCookie(url, "x_csrf_token", DEFAULT_CSRF_TOKEN, host)
        }
        return NetworkClient.getCookieHeader(url).orEmpty().ifBlank { DEFAULT_COOKIES }
    }

    private fun isBlockedResponse(statusCode: Int, body: String): Boolean {
        if (statusCode == 403 || statusCode == 429 || statusCode == 503) return true
        if (body.isBlank()) return statusCode !in 200..299
        val sample = body.take(4096)
        return sample.contains("cf-browser-verification", ignoreCase = true) ||
            sample.contains("Attention Required! | Cloudflare", ignoreCase = true) ||
            sample.contains("<title>Just a moment", ignoreCase = true)
    }

    private suspend fun requestPage(
        url: String,
        acceptJson: Boolean = false
    ): HttpPageResponse = withContext(Dispatchers.IO) {
        val effectiveUrl = if (activeBaseUrl != BASE_URL && url.startsWith(BASE_URL, ignoreCase = true)) {
            activeBaseUrl + url.substring(BASE_URL.length)
        } else {
            url
        }
        val origin = extractOrigin(effectiveUrl)
        val cookieHeader = ensureCookiesSeededForUrl(effectiveUrl)
        val csrfToken = extractCsrfTokenFromCookieHeader(cookieHeader)

        val reqBuilder = Request.Builder()
            .url(effectiveUrl)
            .header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", "$origin/")
            .header("Cookie", cookieHeader)
        if (acceptJson) {
            reqBuilder
                .header("Accept", "application/json, text/plain, */*")
                .header("Origin", origin)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("x-csrf-token", csrfToken)
        } else {
            reqBuilder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
        }
        val res = NetworkClient.okHttpClient.newCall(reqBuilder.build()).await()
        val body = res.body?.string().orEmpty()
        val finalUrl = res.request.url.toString()
        val code = res.code
        res.close()

        // Track regional xHamster mirror redirects (e.g. xhamster42.desi / ar.xhamster.com)
        val finalOrigin = extractOrigin(finalUrl)
        if (code in 200..299 && finalOrigin.contains("xhamster", ignoreCase = true)) {
            activeBaseUrl = finalOrigin
        }

        HttpPageResponse(body = body, finalUrl = finalUrl, statusCode = code)
    }

    suspend fun searchPerformers(query: String): List<XhamsterPerformerSearchResult> {
        return searchPerformersWithStatus(query).results
    }

    /**
     * Live search replicating xHamster's search bar strictly scoped to Pornstars, Creators, and Channels.
     * Combines autocomplete JSON endpoints, xHamster search/directory pages (`window.initials` + DOM),
     * and exact slug probing so results remain stable and complete.
     */
    suspend fun searchPerformersWithStatus(query: String): XhamsterPerformerSearchOutcome = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            return@withContext XhamsterPerformerSearchOutcome(emptyList())
        }

        // Direct profile URL support (e.g. https://xhamster.com/pornstars/eva-elfie)
        val directCanonical = normalizeProfileBaseUrl(trimmed)
        if (directCanonical != null && isAllowedProfileUrl(directCanonical)) {
            val directOutcome = runCatching {
                val resp = requestPage(directCanonical)
                if (isBlockedResponse(resp.statusCode, resp.body)) {
                    return@runCatching XhamsterPerformerSearchOutcome(
                        results = emptyList(),
                        errorMessage = "xHamster blocked or rate-limited this request (HTTP ${resp.statusCode}). Tap Retry shortly.",
                        isNetworkOrBlockedError = true
                    )
                }
                if (resp.statusCode in 200..299 && resp.body.isNotBlank()) {
                    val details = parseProfileDetailsFromHtml(
                        html = resp.body,
                        fallbackName = directCanonical.substringAfterLast('/').replace('-', ' '),
                        profileUrl = normalizeProfileBaseUrl(resp.finalUrl) ?: directCanonical
                    )
                    return@runCatching XhamsterPerformerSearchOutcome(
                        results = listOf(
                            XhamsterPerformerSearchResult(
                                name = details.name,
                                profileUrl = details.profileUrl,
                                avatarUrl = details.avatarUrl,
                                badgeType = details.badgeType,
                                videosCount = details.videosCount,
                                subscribers = details.subscribers
                            )
                        )
                    )
                }
                XhamsterPerformerSearchOutcome(emptyList())
            }.getOrElse { err ->
                XhamsterPerformerSearchOutcome(
                    results = emptyList(),
                    errorMessage = "Network error while loading profile: ${err.localizedMessage ?: "Connection failed"}",
                    isNetworkOrBlockedError = true
                )
            }
            if (directOutcome.results.isNotEmpty() || directOutcome.isNetworkOrBlockedError) {
                return@withContext directOutcome
            }
        }

        val hadNetworkOrBlockError = AtomicBoolean(false)
        val hadSuccessfulHttpResponse = AtomicBoolean(false)

        coroutineScope {
            // 1. Primary: Official xHamster main search-bar suggest API
            //    Returns Pornstars, Creators, and Channels in exact website search-bar order with avatars & counts.
            val autoResults = fetchAutocompleteEntities(
                query = trimmed,
                onSuccess = { hadSuccessfulHttpResponse.set(true) },
                onError = { hadNetworkOrBlockError.set(true) }
            )

            val merged = LinkedHashMap<String, XhamsterPerformerSearchResult>()

            fun mergeCandidate(item: XhamsterPerformerSearchResult) {
                val canonicalUrl = normalizeProfileBaseUrl(item.profileUrl) ?: return
                if (!isAllowedProfileUrl(canonicalUrl)) return
                val cleanName = Parser.unescapeEntities(item.name, false)
                    .replace(HTML_TAG_REGEX, "")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (cleanName.isBlank()) return
                val normalizedItem = item.copy(
                    name = cleanName,
                    profileUrl = canonicalUrl,
                    avatarUrl = decodeMediaUrl(item.avatarUrl),
                    badgeType = item.badgeType.ifBlank { inferBadgeLabel(canonicalUrl) }
                )
                val key = normalizeLookupKey(normalizedItem.name, canonicalUrl)
                val existing = merged[key]
                if (existing == null) {
                    merged[key] = normalizedItem
                } else {
                    merged[key] = existing.copy(
                        name = if (existing.name.contains(" ") || !normalizedItem.name.contains(" ")) existing.name else normalizedItem.name,
                        avatarUrl = existing.avatarUrl.ifBlank { normalizedItem.avatarUrl },
                        badgeType = existing.badgeType.ifBlank { normalizedItem.badgeType },
                        videosCount = existing.videosCount.ifBlank { normalizedItem.videosCount },
                        subscribers = existing.subscribers.ifBlank { normalizedItem.subscribers }
                    )
                }
            }

            // When official search-bar suggest returns profiles, preserve its exact website order
            // without polluting it with unrelated /search/ sidebar links.
            autoResults.forEach(::mergeCandidate)

            val orderedResults: List<XhamsterPerformerSearchResult> = if (merged.isNotEmpty()) {
                merged.values.toList().take(30)
            } else {
                // 2. Fallback only when official suggest returned no matching profiles:
                //    query /search/<query> structured suggestions and exact slug probes in parallel.
                val searchPageDeferred = async {
                    fetchSearchPageEntities(
                        query = trimmed,
                        onSuccess = { hadSuccessfulHttpResponse.set(true) },
                        onError = { hadNetworkOrBlockError.set(true) }
                    )
                }
                val slugDeferred = async {
                    probeDirectSlugProfiles(
                        query = trimmed,
                        onSuccess = { hadSuccessfulHttpResponse.set(true) },
                        onError = { hadNetworkOrBlockError.set(true) }
                    )
                }
                slugDeferred.await().forEach(::mergeCandidate)
                searchPageDeferred.await().forEach(::mergeCandidate)
                rankSearchResults(merged.values.toList(), trimmed).take(30)
            }

            if (orderedResults.isEmpty()) {
                val isBlockedOrNet = hadNetworkOrBlockError.get() && !hadSuccessfulHttpResponse.get()
                val msg = if (isBlockedOrNet) {
                    "Could not reach xHamster search right now. Check your connection or paste a profile URL."
                } else {
                    "No pornstars, creators, or channels found for \"$trimmed\""
                }
                return@coroutineScope XhamsterPerformerSearchOutcome(
                    results = emptyList(),
                    errorMessage = msg,
                    isNetworkOrBlockedError = isBlockedOrNet
                )
            }

            // Enrich up to top 4 results missing avatars from their profile page
            val toEnrichIndices = orderedResults.indices
                .filter { orderedResults[it].avatarUrl.isBlank() }
                .take(4)

            val finalResults = if (toEnrichIndices.isEmpty()) {
                orderedResults
            } else {
                val enrichedMap = toEnrichIndices.map { idx ->
                    async { idx to enrichSinglePerformerResult(orderedResults[idx]) }
                }.awaitAll().toMap()
                orderedResults.mapIndexed { idx, item -> enrichedMap[idx] ?: item }
            }

            XhamsterPerformerSearchOutcome(results = finalResults)
        }
    }

    private suspend fun fetchAutocompleteEntities(
        query: String,
        onSuccess: () -> Unit,
        onError: () -> Unit
    ): List<XhamsterPerformerSearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val suggestPath = "/api/front/search/suggest?searchValue=$encoded&searchScope=video&orientation=straight"

        suspend fun attemptSuggest(): HttpPageResponse {
            return requestPage("$activeBaseUrl$suggestPath", acceptJson = true)
        }

        try {
            var resp = attemptSuggest()

            // If session cookies or regional mirror redirect are required (e.g., 403/401), warm up homepage once & retry
            if (resp.statusCode == 403 || resp.statusCode == 401 || resp.body.trimStart().startsWith("<")) {
                runCatching { requestPage("$activeBaseUrl/", acceptJson = false) }
                resp = attemptSuggest()
            }

            if (isBlockedResponse(resp.statusCode, resp.body)) {
                onError()
                return emptyList()
            }
            if (resp.statusCode in 200..299 && resp.body.isNotBlank()) {
                onSuccess()
                val parsed = parseAutocompleteJson(resp.body)
                if (parsed.isNotEmpty()) return parsed
            }
        } catch (e: Exception) {
            Log.d(TAG, "Official xHamster suggest API failed: ${e.message}")
            onError()
        }
        return emptyList()
    }

    private suspend fun fetchSearchPageEntities(
        query: String,
        onSuccess: () -> Unit,
        onError: () -> Unit
    ): List<XhamsterPerformerSearchResult> {
        return try {
            val encodedPath = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
            val url = "$activeBaseUrl/search/$encodedPath"
            val resp = requestPage(url, acceptJson = false)
            if (isBlockedResponse(resp.statusCode, resp.body)) {
                onError()
                emptyList()
            } else if (resp.statusCode in 200..299 && resp.body.isNotBlank()) {
                onSuccess()
                parseEntitiesFromHtml(resp.body, query)
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Main search page fetch failed: ${e.message}")
            onError()
            emptyList()
        }
    }

    private suspend fun probeDirectSlugProfiles(
        query: String,
        onSuccess: () -> Unit,
        onError: () -> Unit
    ): List<XhamsterPerformerSearchResult> = coroutineScope {
        val hyphenSlug = query.trim()
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9\s-]+"""), "")
            .replace(Regex("""\s+"""), "-")
            .trim('-')
        if (hyphenSlug.length < 2) return@coroutineScope emptyList()

        val candidateUrls = listOf(
            "$BASE_URL/pornstars/$hyphenSlug",
            "$BASE_URL/creators/$hyphenSlug",
            "$BASE_URL/channels/$hyphenSlug"
        )

        candidateUrls.map { candidateUrl ->
            async {
                try {
                    val resp = requestPage(candidateUrl, acceptJson = false)
                    if (isBlockedResponse(resp.statusCode, resp.body)) {
                        onError()
                        return@async null
                    }
                    if (resp.statusCode !in 200..299 || resp.body.isBlank()) {
                        if (resp.statusCode == 404) onSuccess()
                        return@async null
                    }
                    onSuccess()
                    val canonical = normalizeProfileBaseUrl(resp.finalUrl) ?: candidateUrl
                    if (!isAllowedProfileUrl(canonical)) return@async null
                    val doc = Jsoup.parse(resp.body, BASE_URL)
                    val titleLower = doc.title().lowercase(Locale.US)
                    if (titleLower.contains("404") || titleLower.contains("not found")) return@async null
                    val details = parseProfileDetailsFromHtml(
                        html = resp.body,
                        fallbackName = query.trim(),
                        profileUrl = canonical
                    )
                    if (details.name.isBlank()) return@async null
                    XhamsterPerformerSearchResult(
                        name = details.name,
                        profileUrl = details.profileUrl,
                        avatarUrl = details.avatarUrl,
                        badgeType = details.badgeType,
                        videosCount = details.videosCount,
                        subscribers = details.subscribers
                    )
                } catch (e: Exception) {
                    Log.d(TAG, "Direct slug probe failed ($candidateUrl): ${e.message}")
                    onError()
                    null
                }
            }
        }.awaitAll().filterNotNull()
    }

    private suspend fun enrichSinglePerformerResult(
        item: XhamsterPerformerSearchResult
    ): XhamsterPerformerSearchResult {
        if (item.profileUrl.isBlank()) return item
        return runCatching {
            val resp = requestPage(item.profileUrl, acceptJson = false)
            if (resp.statusCode !in 200..299 || resp.body.isBlank()) return@runCatching item
            val details = parseProfileDetailsFromHtml(
                html = resp.body,
                fallbackName = item.name,
                profileUrl = normalizeProfileBaseUrl(resp.finalUrl) ?: item.profileUrl
            )
            item.copy(
                name = details.name.ifBlank { item.name },
                profileUrl = details.profileUrl.ifBlank { item.profileUrl },
                avatarUrl = details.avatarUrl.ifBlank { item.avatarUrl },
                badgeType = details.badgeType.ifBlank { item.badgeType },
                videosCount = item.videosCount.ifBlank { details.videosCount },
                subscribers = item.subscribers.ifBlank { details.subscribers }
            )
        }.getOrDefault(item)
    }

    /**
     * Parses xHamster search-bar autocomplete JSON payloads (supporting multiple known shapes)
     * strictly filtered to Pornstars, Creators, and Channels.
     */
    internal fun parseAutocompleteJson(rawJson: String): List<XhamsterPerformerSearchResult> {
        val trimmed = rawJson.trim()
        if (trimmed.isBlank() || (!trimmed.startsWith("{") && !trimmed.startsWith("["))) {
            return emptyList()
        }
        val collected = mutableListOf<XhamsterPerformerSearchResult>()
        val seenKeys = HashSet<String>()

        fun addEntity(
            nameRaw: String,
            urlRaw: String,
            typeRaw: String,
            avatarRaw: String,
            videosCountRaw: String,
            subscribersRaw: String
        ) {
            val cleanName = Parser.unescapeEntities(nameRaw, false)
                .replace(HTML_TAG_REGEX, "")
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (cleanName.isBlank()) return

            val typeLower = typeRaw.trim().lowercase(Locale.US)
            // Skip tag-filtered sub-suggestions (e.g. "Angela White Lesbian" -> ?tag=lesbian, type2="exactPornstar")
            if (typeLower.startsWith("exact") || urlRaw.contains("?tag=", ignoreCase = true) || urlRaw.contains("&tag=", ignoreCase = true)) {
                return
            }

            val inferredSection = when {
                typeLower.contains("pornstar") || typeLower == "model" || typeLower == "models" -> "pornstars"
                typeLower.contains("creator") -> "creators"
                typeLower.contains("channel") -> "channels"
                else -> null
            }

            val resolvedUrl = normalizeProfileBaseUrl(urlRaw)
                ?: if (inferredSection != null) {
                    val slugCandidate = urlRaw.trim().trim('/')
                        .takeIf { it.isNotBlank() && !it.contains('/') && !it.contains('?') }
                    if (slugCandidate != null) "$BASE_URL/$inferredSection/$slugCandidate"
                    else buildSlugProfileUrl(cleanName, inferredSection)
                } else {
                    null
                }

            if (resolvedUrl == null || !isAllowedProfileUrl(resolvedUrl)) return
            val key = normalizeLookupKey(cleanName, resolvedUrl)
            if (seenKeys.add(key)) {
                collected.add(
                    XhamsterPerformerSearchResult(
                        name = cleanName,
                        profileUrl = resolvedUrl,
                        avatarUrl = decodeMediaUrl(avatarRaw),
                        badgeType = inferBadgeLabel(resolvedUrl),
                        videosCount = videosCountRaw.trim(),
                        subscribers = subscribersRaw.trim()
                    )
                )
            }
        }

        fun inspectEntityObject(obj: JSONObject, fallbackType: String) {
            val urlRaw = listOf(
                obj.optString("pageURL"),
                obj.optString("link"),
                obj.optString("url"),
                obj.optString("href"),
                obj.optString("slug")
            ).firstOrNull { it.isNotBlank() }.orEmpty()

            val type2Raw = obj.optString("type2").trim()
            val typeRaw = listOf(
                type2Raw,
                obj.optString("entityType"),
                obj.optString("type").takeIf { !it.all(Char::isDigit) }.orEmpty(),
                obj.optString("kind"),
                obj.optString("category"),
                fallbackType
            ).firstOrNull { it.isNotBlank() }.orEmpty()

            // Skip non-profile suggest items (search tags, categories, exact-tag filters)
            if (type2Raw.equals("search", ignoreCase = true) ||
                type2Raw.equals("category", ignoreCase = true) ||
                type2Raw.startsWith("exact", ignoreCase = true)
            ) {
                return
            }

            val nameRaw = listOf(
                obj.optString("plainText"),
                obj.optString("name"),
                obj.optString("title"),
                obj.optString("displayName"),
                obj.optString("label"),
                obj.optString("text")
            ).firstOrNull { it.isNotBlank() }.orEmpty()

            val avatarRaw = extractAvatarFromJsonObject(obj)
            val videosCountRaw = extractVideosCountString(obj)
            val subsRaw = extractSubscribersString(obj)

            if (nameRaw.isNotBlank() && (urlRaw.isNotBlank() || typeRaw.isNotBlank())) {
                addEntity(nameRaw, urlRaw, typeRaw, avatarRaw, videosCountRaw, subsRaw)
            }
        }

        fun walkJson(node: Any?, hintKey: String, depth: Int) {
            if (node == null || depth > 7) return
            when (node) {
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        val el = node.opt(i)
                        if (el is JSONObject) {
                            inspectEntityObject(el, hintKey)
                            walkJson(el, hintKey, depth + 1)
                        } else if (el is JSONArray) {
                            walkJson(el, hintKey, depth + 1)
                        }
                    }
                }
                is JSONObject -> {
                    val namedBuckets = listOf(
                        "pornstars" to "pornstar",
                        "models" to "pornstar",
                        "creators" to "creator",
                        "channels" to "channel",
                        "entities" to "",
                        "items" to hintKey,
                        "suggestions" to hintKey,
                        "results" to hintKey,
                        "data" to hintKey,
                        "response" to hintKey,
                        "matchedEntities" to "",
                        "relatedEntities" to ""
                    )
                    var hitKnownBucket = false
                    for ((bucketKey, bucketType) in namedBuckets) {
                        if (node.has(bucketKey)) {
                            hitKnownBucket = true
                            walkJson(node.opt(bucketKey), bucketType, depth + 1)
                        }
                    }
                    if (!hitKnownBucket) {
                        val keys = node.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val child = node.opt(k)
                            if (child is JSONObject || child is JSONArray) {
                                val nextHint = when {
                                    k.contains("pornstar", ignoreCase = true) || k.contains("model", ignoreCase = true) -> "pornstar"
                                    k.contains("creator", ignoreCase = true) -> "creator"
                                    k.contains("channel", ignoreCase = true) -> "channel"
                                    else -> hintKey
                                }
                                walkJson(child, nextHint, depth + 1)
                            }
                        }
                    }
                }
            }
        }

        runCatching {
            if (trimmed.startsWith("{")) {
                walkJson(JSONObject(trimmed), "", 0)
            } else {
                walkJson(JSONArray(trimmed), "", 0)
            }
        }

        return collected
    }

    /**
     * Extracts Pornstar, Creator, and Channel profiles from an xHamster search or directory HTML page,
     * reading both embedded `window.initials` JSON and DOM anchor/card structures.
     */
    internal fun parseEntitiesFromHtml(
        html: String,
        query: String
    ): List<XhamsterPerformerSearchResult> {
        if (html.isBlank()) return emptyList()
        val collected = LinkedHashMap<String, XhamsterPerformerSearchResult>()

        fun addCandidate(item: XhamsterPerformerSearchResult) {
            val canonical = normalizeProfileBaseUrl(item.profileUrl) ?: return
            if (!isAllowedProfileUrl(canonical)) return
            val key = normalizeLookupKey(item.name, canonical)
            val existing = collected[key]
            if (existing == null) {
                collected[key] = item.copy(
                    profileUrl = canonical,
                    avatarUrl = decodeMediaUrl(item.avatarUrl),
                    badgeType = item.badgeType.ifBlank { inferBadgeLabel(canonical) }
                )
            } else {
                collected[key] = existing.copy(
                    avatarUrl = existing.avatarUrl.ifBlank { decodeMediaUrl(item.avatarUrl) },
                    videosCount = existing.videosCount.ifBlank { item.videosCount },
                    subscribers = existing.subscribers.ifBlank { item.subscribers }
                )
            }
        }

        // 1. Structured window.initials JSON extraction (strictly scoped to search/entity lists, never generic navigation)
        val initials = XhamsterScraper.extractWindowInitialsJson(html)
        if (initials != null) {
            val entityBuckets = listOf(
                initials.optJSONObject("searchVideoSuggestions"),
                initials.optJSONObject("pornstarsListComponent"),
                initials.optJSONObject("creatorsListComponent"),
                initials.optJSONObject("channelsListComponent"),
                initials.optJSONObject("entityListComponent")
            ).filterNotNull()
            for (bucket in entityBuckets) {
                parseAutocompleteJson(bucket.toString()).forEach(::addCandidate)
            }
        }

        // 2. HTML DOM card & anchor fallback (excluding header/nav/footer/sidebar chrome, strictly matching query)
        val doc = Jsoup.parse(html, BASE_URL)
        doc.select("header, nav, footer, aside, script, style").remove()

        val normQuery = query.trim().lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "")
        val queryTokens = query.trim().lowercase(Locale.US).split(Regex("""\s+""")).filter { it.length >= 2 }
        val anchors = doc.select("a[href*='/pornstars/'], a[href*='/creators/'], a[href*='/channels/']")
        for (anchor in anchors) {
            val rawHref = anchor.attr("href").trim()
            val canonical = normalizeProfileBaseUrl(rawHref) ?: continue
            if (!isAllowedProfileUrl(canonical)) continue

            val container = anchor.closest("div.pornstar-thumb-container, div.channel-thumb-container, div.creator-thumb-container, li, article")
                ?: anchor.parent()
                ?: anchor

            val imgEl = anchor.selectFirst("img") ?: container.selectFirst("img")
            val rawName = listOf(
                container.selectFirst(".pornstar-thumb-container__info-name, .channel-thumb-container__name, .creator-thumb-container__name")?.text(),
                anchor.attr("title"),
                imgEl?.attr("alt"),
                anchor.text()
            ).mapNotNull { it?.trim() }
                .firstOrNull {
                    it.isNotBlank() &&
                        it.length in 2..80 &&
                        !it.all(Char::isDigit) &&
                        !it.contains("Porn Videos", ignoreCase = true) &&
                        !it.contains("Results", ignoreCase = true)
                }
                ?: canonical.substringAfterLast('/')
                    .replace('-', ' ')
                    .split(' ')
                    .joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.US) } }

            val cleanName = Parser.unescapeEntities(rawName, false)
                .replace(Regex("""\s+"""), " ")
                .trim()
            if (cleanName.isBlank()) continue

            if (normQuery.length >= 2) {
                val nName = cleanName.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "")
                val nSlug = canonical.substringAfterLast('/').lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "")
                val matchesQuery = nName.contains(normQuery) ||
                    nSlug.contains(normQuery) ||
                    (queryTokens.size >= 2 && queryTokens.all { t -> nName.contains(t) || nSlug.contains(t) })
                if (!matchesQuery) continue
            }

            val avatar = listOfNotNull(
                imgEl?.attr("data-src"),
                imgEl?.attr("data-original"),
                imgEl?.attr("src")
            ).map { decodeMediaUrl(it) }
                .firstOrNull { it.isNotBlank() && !it.contains("blank.", ignoreCase = true) }
                .orEmpty()

            val countText = container.selectFirst(".pornstar-thumb-container__info-videos, .channel-thumb-container__videos, .creator-thumb-container__videos")
                ?.text()?.trim()?.takeIf { it.contains(Regex("""\d""")) && !it.contains("Results", ignoreCase = true) }.orEmpty()

            addCandidate(
                XhamsterPerformerSearchResult(
                    name = cleanName,
                    profileUrl = canonical,
                    avatarUrl = avatar,
                    badgeType = inferBadgeLabel(canonical),
                    videosCount = countText
                )
            )
        }

        return collected.values.toList()
    }

    internal fun rankSearchResults(
        results: List<XhamsterPerformerSearchResult>,
        query: String
    ): List<XhamsterPerformerSearchResult> {
        val normQuery = query.trim().lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "")
        if (normQuery.isEmpty() || results.size <= 1) return results

        return results.sortedByDescending { item ->
            val normName = item.name.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), "")
            val normSlug = item.profileUrl.substringAfterLast('/')
                .lowercase(Locale.US)
                .replace(Regex("""[^a-z0-9]+"""), "")

            val matchScore = when {
                normName == normQuery || normSlug == normQuery -> 1000
                normName.startsWith(normQuery) || normSlug.startsWith(normQuery) -> 520
                normName.contains(normQuery) || normSlug.contains(normQuery) -> 240
                else -> 40
            }
            val typeBonus = when (item.badgeType.lowercase(Locale.US)) {
                "pornstar" -> 60
                "creator" -> 55
                "channel" -> 45
                else -> 20
            }
            val avatarBonus = if (item.avatarUrl.isNotBlank()) 30 else 0
            val countBonus = if (item.videosCount.isNotBlank()) 12 else 0
            matchScore + typeBonus + avatarBonus + countBonus
        }
    }

    /**
     * Fetches videos for a specific xHamster Pornstar, Creator, or Channel preserving the exact
     * server-side order for the selected official Sort and Quality filter.
     */
    suspend fun fetchProfileVideos(
        profileName: String,
        profileUrl: String?,
        sort: XhamsterProfileSort = XhamsterProfileSort.NEWEST,
        quality: XhamsterQualityFilter = XhamsterQualityFilter.ALL,
        page: Int = 1
    ): XhamsterFeedPage = withContext(Dispatchers.IO) {
        val resolvedBase = normalizeProfileBaseUrl(profileUrl)
            ?: buildSlugProfileUrl(profileName.ifBlank { "xhamster" }, "pornstars")

        val candidateBases = if (normalizeProfileBaseUrl(profileUrl) != null) {
            listOf(resolvedBase)
        } else {
            listOf(
                buildSlugProfileUrl(profileName, "pornstars"),
                buildSlugProfileUrl(profileName, "creators"),
                buildSlugProfileUrl(profileName, "channels")
            ).distinct()
        }

        var lastError: Exception? = null
        for (base in candidateBases) {
            val targetUrl = buildProfilePageUrl(base, sort = sort, quality = quality, page = page)
            try {
                val resp = requestPage(targetUrl, acceptJson = false)
                if (resp.statusCode == 404 && candidateBases.size > 1) {
                    continue
                }
                if (isBlockedResponse(resp.statusCode, resp.body)) {
                    throw Exception("xHamster blocked or rate-limited request (HTTP ${resp.statusCode})")
                }
                if (resp.statusCode !in 200..299 || resp.body.isBlank()) {
                    throw Exception("Failed to load xHamster page (HTTP ${resp.statusCode})")
                }
                val finalCanonical = normalizeProfileBaseUrl(resp.finalUrl) ?: base
                val parsed = parseProfileFeedFromHtml(
                    html = resp.body,
                    fallbackName = profileName,
                    canonicalProfileUrl = finalCanonical,
                    currentPage = page
                )
                return@withContext parsed
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Profile fetch failed for $targetUrl: ${e.message}")
            }
        }

        if (lastError != null) throw lastError
        XhamsterFeedPage(items = emptyList(), hasNextPage = false)
    }

    /**
     * Builds the exact official xHamster website feed or search URL:
     * - Homepage / Trending: `https://xhamster.com/` (page 2+: `/2`), `/hd`, `/hd/2`, `/4k`, `/4k/2`
     * - Newest / Most Commented: `/newest`, `/newest/2`, `/hd/newest/2`, `/4k/newest/2`
     * - Best / Most Viewed: `/best/{daily|weekly|monthly|yearly}`, `/best/{period}/2`, `/hd/best/{period}/2`
     * - 1080p+ filter: uses `/hd` path + `?quality=1080p`
     * - Live Site Search: `/search/<query>` with `sort`, `quality`, and `page` query params
     */
    fun buildWebsiteFeedUrl(
        sort: XhamsterFeedSort = XhamsterFeedSort.TRENDING,
        quality: XhamsterQualityFilter = XhamsterQualityFilter.ALL,
        timeFilter: XhamsterFeedTimeFilter = XhamsterFeedTimeFilter.WEEKLY,
        page: Int = 1,
        searchQuery: String = ""
    ): String {
        val safePage = page.coerceAtLeast(1)
        val trimmedQuery = searchQuery.trim()
        if (trimmedQuery.isNotEmpty()) {
            val encodedQuery = URLEncoder.encode(trimmedQuery, "UTF-8")
            val params = mutableListOf<String>()
            sort.searchSortParam?.let { params.add("sort=$it") }
            if (quality.queryValue.isNotBlank()) {
                params.add("quality=${quality.queryValue}")
            }
            if (safePage > 1) {
                params.add("page=$safePage")
            }
            val querySuffix = if (params.isNotEmpty()) "?${params.joinToString("&")}" else ""
            return "$BASE_URL/search/$encodedQuery$querySuffix"
        }

        val sb = StringBuilder(BASE_URL)
        when (quality) {
            XhamsterQualityFilter.ALL -> Unit
            XhamsterQualityFilter.Q720P, XhamsterQualityFilter.Q1080P -> sb.append("/hd")
            XhamsterQualityFilter.Q2160P -> sb.append("/4k")
        }
        if (sort.pathSegment.isNotBlank()) {
            sb.append('/').append(sort.pathSegment)
            if (sort.supportsTimeFilter && timeFilter.pathSegment.isNotBlank()) {
                sb.append('/').append(timeFilter.pathSegment)
            }
        }
        if (safePage > 1) {
            sb.append('/').append(safePage)
        } else if (sb.length == BASE_URL.length) {
            sb.append('/')
        }
        if (quality == XhamsterQualityFilter.Q1080P) {
            sb.append("?quality=1080p")
        }
        return sb.toString()
    }

    /**
     * Fetches xHamster's live main website feed preserving xHamster's exact server-side ordering,
     * session cookies, regional mirror redirects, official Sort/Quality/Time filters, and search.
     */
    suspend fun fetchMainWebsiteFeed(
        sort: XhamsterFeedSort = XhamsterFeedSort.TRENDING,
        quality: XhamsterQualityFilter = XhamsterQualityFilter.ALL,
        timeFilter: XhamsterFeedTimeFilter = XhamsterFeedTimeFilter.WEEKLY,
        page: Int = 1,
        searchQuery: String = ""
    ): XhamsterFeedPage = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val trimmedQuery = searchQuery.trim()
        val isSearch = trimmedQuery.isNotEmpty()
        val primaryUrl = buildWebsiteFeedUrl(
            sort = sort,
            quality = quality,
            timeFilter = timeFilter,
            page = safePage,
            searchQuery = trimmedQuery
        )

        suspend fun fetchUrlOnce(targetUrl: String): HttpPageResponse {
            val firstResp = requestPage(targetUrl, acceptJson = false)
            if ((isBlockedResponse(firstResp.statusCode, firstResp.body) || firstResp.statusCode >= 500) &&
                activeBaseUrl != BASE_URL
            ) {
                // Mirror may have rotated or expired; reset to canonical domain and retry once
                activeBaseUrl = BASE_URL
                return requestPage(targetUrl, acceptJson = false)
            }
            return firstResp
        }

        val primaryResp = fetchUrlOnce(primaryUrl)
        if (primaryResp.statusCode == 404 && !isSearch && sort.supportsTimeFilter && timeFilter != XhamsterFeedTimeFilter.ALL_TIME) {
            val fallbackUrl = buildWebsiteFeedUrl(
                sort = sort,
                quality = quality,
                timeFilter = XhamsterFeedTimeFilter.ALL_TIME,
                page = safePage,
                searchQuery = ""
            )
            val fallbackResp = fetchUrlOnce(fallbackUrl)
            if (isBlockedResponse(fallbackResp.statusCode, fallbackResp.body)) {
                throw Exception("xHamster blocked or rate-limited request (HTTP ${fallbackResp.statusCode})")
            }
            if (fallbackResp.statusCode !in 200..299 || fallbackResp.body.isBlank()) {
                throw Exception("Failed to load xHamster feed (HTTP ${fallbackResp.statusCode})")
            }
            return@withContext parseMainWebsiteFeedFromHtml(
                html = fallbackResp.body,
                sort = sort,
                isSearch = false,
                currentPage = safePage
            )
        }

        if (isBlockedResponse(primaryResp.statusCode, primaryResp.body)) {
            throw Exception("xHamster blocked or rate-limited request (HTTP ${primaryResp.statusCode})")
        }
        if (primaryResp.statusCode !in 200..299 || primaryResp.body.isBlank()) {
            throw Exception("Failed to load xHamster feed (HTTP ${primaryResp.statusCode})")
        }

        val parsed = parseMainWebsiteFeedFromHtml(
            html = primaryResp.body,
            sort = sort,
            isSearch = isSearch,
            currentPage = safePage
        )
        if (parsed.items.isNotEmpty() || isSearch || safePage > 1) {
            return@withContext parsed
        }

        // If a time-filtered page 1 returned 0 items (e.g. narrow 4K + Today combination),
        // fall back cleanly to the timeless route for that sort/quality so the feed stays usable.
        if (sort.supportsTimeFilter && timeFilter != XhamsterFeedTimeFilter.ALL_TIME) {
            val fallbackUrl = buildWebsiteFeedUrl(
                sort = sort,
                quality = quality,
                timeFilter = XhamsterFeedTimeFilter.ALL_TIME,
                page = 1,
                searchQuery = ""
            )
            val fallbackResp = runCatching { fetchUrlOnce(fallbackUrl) }.getOrNull()
            if (fallbackResp != null && fallbackResp.statusCode in 200..299 && fallbackResp.body.isNotBlank()) {
                val fallbackParsed = parseMainWebsiteFeedFromHtml(
                    html = fallbackResp.body,
                    sort = sort,
                    isSearch = false,
                    currentPage = 1
                )
                if (fallbackParsed.items.isNotEmpty()) {
                    return@withContext fallbackParsed
                }
            }
        }

        parsed
    }

    internal fun parseMainWebsiteFeedFromHtml(
        html: String,
        sort: XhamsterFeedSort,
        isSearch: Boolean,
        currentPage: Int = 1
    ): XhamsterFeedPage {
        val initials = XhamsterScraper.extractWindowInitialsJson(html)
        val doc = Jsoup.parse(html, BASE_URL)

        val itemsFromJson = if (initials != null) {
            extractMainFeedVideosFromInitialsJson(
                initials = initials,
                sort = sort,
                isSearch = isSearch
            )
        } else {
            emptyList()
        }

        val rawItems = if (itemsFromJson.isNotEmpty()) {
            itemsFromJson
        } else {
            extractWebsiteFeedVideosFromHtmlDom(doc = doc)
        }

        val videoCoverUrls = rawItems
            .flatMap { listOfNotNull(it.coverUrl, it.fallbackCoverUrl) }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val items = rawItems.map { video ->
            val sanitizedPerformers = video.performers.map { chip ->
                val chipAvatar = chip.avatarUrl?.trim().orEmpty()
                if (chipAvatar.isNotEmpty() && chipAvatar in videoCoverUrls) {
                    chip.copy(avatarUrl = null)
                } else {
                    chip
                }
            }
            video.copy(performers = sanitizedPerformers)
        }

        val hasNextPage = detectHasNextPage(initials, doc, currentPage, items.size)
        return XhamsterFeedPage(
            items = items,
            hasNextPage = hasNextPage,
            pageTitle = "xHamster"
        )
    }

    private fun extractMainFeedVideosFromInitialsJson(
        initials: JSONObject,
        sort: XhamsterFeedSort,
        isSearch: Boolean
    ): List<XhamsterVideoItem> {
        fun parseVideoArray(arr: JSONArray): List<XhamsterVideoItem> {
            val result = mutableListOf<XhamsterVideoItem>()
            val seenIds = HashSet<String>()
            for (i in 0 until arr.length()) {
                val vObj = arr.optJSONObject(i) ?: continue
                val item = parseVideoJsonObject(
                    vObj = vObj,
                    fallbackProfileName = "",
                    fallbackProfileUrl = "",
                    fallbackProfileAvatar = ""
                ) ?: continue
                if (seenIds.add(item.id)) {
                    result.add(item)
                }
            }
            return result
        }

        fun extractArrayFromComponent(componentName: String): JSONArray? {
            val comp = initials.optJSONObject(componentName) ?: return null
            return comp.optJSONObject("videoListProps")?.optJSONArray("videoThumbProps")
                ?: comp.optJSONObject("trendingVideoListProps")?.optJSONArray("videoThumbProps")
                ?: comp.optJSONArray("videoThumbProps")
        }

        val prioritizedCandidates = mutableListOf<JSONArray>()
        if (isSearch) {
            listOfNotNull(
                extractArrayFromComponent("searchResult"),
                initials.optJSONObject("searchResult")?.optJSONArray("videoThumbProps"),
                extractArrayFromComponent("layoutPage"),
                extractArrayFromComponent("pagesCategoryComponent"),
                extractArrayFromComponent("videoListProps")
            ).forEach { prioritizedCandidates.add(it) }
        } else {
            val primaryComponents = when (sort) {
                XhamsterFeedSort.TRENDING -> listOf(
                    "trendingVideoSectionComponent",
                    "pagesCategoryComponent",
                    "layoutPage",
                    "recommendedVideoSectionComponent",
                    "videoListProps",
                    "newestVideoSectionComponent"
                )
                XhamsterFeedSort.NEWEST -> listOf(
                    "newestVideoSectionComponent",
                    "pagesCategoryComponent",
                    "layoutPage",
                    "trendingVideoSectionComponent",
                    "videoListProps"
                )
                XhamsterFeedSort.BEST -> listOf(
                    "bestVideoSectionComponent",
                    "pagesCategoryComponent",
                    "layoutPage",
                    "trendingVideoSectionComponent",
                    "videoListProps"
                )
                XhamsterFeedSort.MOST_VIEWED -> listOf(
                    "mostViewedVideoSectionComponent",
                    "pagesCategoryComponent",
                    "layoutPage",
                    "trendingVideoSectionComponent",
                    "videoListProps"
                )
                XhamsterFeedSort.MOST_COMMENTED -> listOf(
                    "mostCommentedVideoSectionComponent",
                    "pagesCategoryComponent",
                    "layoutPage",
                    "trendingVideoSectionComponent",
                    "videoListProps"
                )
            }
            for (comp in primaryComponents) {
                extractArrayFromComponent(comp)?.let { prioritizedCandidates.add(it) }
            }
            initials.optJSONObject("trendingVideoListProps")?.optJSONArray("videoThumbProps")
                ?.let { prioritizedCandidates.add(it) }
            initials.optJSONArray("videoThumbProps")?.let { prioritizedCandidates.add(it) }
        }

        for (candidate in prioritizedCandidates) {
            val parsed = parseVideoArray(candidate)
            if (parsed.isNotEmpty()) return parsed
        }

        // Recursive fallback across window.initials skipping shorts, galleries, cams, promos, and sidebars
        val fallbackArrays = mutableListOf<JSONArray>()
        fun findVideoThumbArrays(node: Any?, depth: Int) {
            if (node == null || depth > 6) return
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k.contains("related", ignoreCase = true) ||
                            k.contains("promo", ignoreCase = true) ||
                            k.contains("sidebar", ignoreCase = true) ||
                            k.contains("moments", ignoreCase = true) ||
                            k.contains("shorts", ignoreCase = true) ||
                            k.contains("galler", ignoreCase = true) ||
                            k.contains("photo", ignoreCase = true) ||
                            k.contains("live", ignoreCase = true) ||
                            k.contains("cams", ignoreCase = true)
                        ) {
                            continue
                        }
                        val v = node.opt(k)
                        if (k == "videoThumbProps" && v is JSONArray && v.length() > 0) {
                            fallbackArrays.add(v)
                        } else if (v is JSONObject || v is JSONArray) {
                            findVideoThumbArrays(v, depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        val el = node.opt(i)
                        if (el is JSONObject) findVideoThumbArrays(el, depth + 1)
                    }
                }
            }
        }
        findVideoThumbArrays(initials, 0)

        return fallbackArrays
            .map { parseVideoArray(it) }
            .maxByOrNull { it.size }
            .orEmpty()
    }

    private fun extractWebsiteFeedVideosFromHtmlDom(doc: Document): List<XhamsterVideoItem> {
        val cards = doc.select("div.video-thumb, div[data-video-id], article[data-video-id]")
        val items = mutableListOf<XhamsterVideoItem>()
        val seen = HashSet<String>()

        for (card in cards) {
            if (card.closest(".related-videos, [class*='moments'], [class*='shorts'], [class*='promo'], [class*='cams'], aside") != null) {
                continue
            }
            val anchor = card.selectFirst("a[href*='/videos/']") ?: continue
            val rawHref = anchor.attr("href").trim()
            if (rawHref.contains("/shorts/", ignoreCase = true) || rawHref.contains("/moments/", ignoreCase = true)) {
                continue
            }
            val videoUrl = when {
                rawHref.startsWith("http", ignoreCase = true) -> rawHref
                rawHref.startsWith("//") -> "https:$rawHref"
                rawHref.startsWith("/") -> "$BASE_URL$rawHref"
                else -> "$BASE_URL/$rawHref"
            }
            val id = card.attr("data-video-id").trim()
                .ifBlank {
                    Regex("""-([a-zA-Z0-9]+)$""").find(videoUrl.substringBefore('?').trimEnd('/'))?.groupValues?.getOrNull(1).orEmpty()
                }
                .ifBlank { videoUrl.hashCode().toUInt().toString(16) }
            if (!seen.add(id)) continue

            val titleEl = card.selectFirst("a.video-thumb-info__name, .video-thumb__title, a[title]")
            val title = Parser.unescapeEntities(
                titleEl?.text()?.trim()?.ifBlank { titleEl.attr("title").trim() }
                    ?: anchor.attr("title").trim()
                    ?: card.selectFirst("img")?.attr("alt")?.trim().orEmpty(),
                false
            ).replace(Regex("""\s+"""), " ").trim()
            if (title.isBlank()) continue

            val imgEl = card.selectFirst("img")
            val coverUrl = listOfNotNull(
                imgEl?.attr("data-src"),
                imgEl?.attr("data-original"),
                imgEl?.attr("src")
            ).map { decodeMediaUrl(it) }.firstOrNull { it.isNotBlank() }.orEmpty()

            val previewUrl = decodeMediaUrl(
                card.attr("data-previewvideo").ifBlank { anchor.attr("data-previewvideo") }
            ).takeIf { it.isNotBlank() }

            val durText = card.selectFirst("[data-role=video-duration], .thumb-image-container__duration, .duration")
                ?.text()?.trim().orEmpty()
            val durSec = parseDurationToSeconds(durText)

            val uploaderAnchor = card.selectFirst(
                "a[href*='/pornstars/'], a[href*='/creators/'], a[href*='/channels/'], a.video-thumb-uploader__link"
            )
            val uploaderName = uploaderAnchor?.text()?.trim()?.takeIf { it.isNotBlank() } ?: "xHamster"
            val uploaderUrl = normalizeProfileBaseUrl(uploaderAnchor?.attr("href"))
            val chips = if (!uploaderName.equals("xHamster", ignoreCase = true)) {
                listOf(
                    XhamsterPerformerChip(
                        name = uploaderName,
                        profileUrl = uploaderUrl,
                        avatarUrl = null
                    )
                )
            } else {
                emptyList()
            }

            items.add(
                XhamsterVideoItem(
                    id = id,
                    title = title,
                    videoUrl = videoUrl,
                    coverUrl = coverUrl,
                    previewVideoUrl = previewUrl,
                    duration = durText,
                    durationSeconds = durSec,
                    studioName = "xHamster",
                    uploaderName = uploaderName,
                    uploaderUrl = uploaderUrl,
                    performers = chips
                )
            )
        }
        return items
    }

    internal fun parseProfileFeedFromHtml(
        html: String,
        fallbackName: String,
        canonicalProfileUrl: String,
        currentPage: Int = 1
    ): XhamsterFeedPage {
        val details = parseProfileDetailsFromHtml(html, fallbackName, canonicalProfileUrl)
        val initials = XhamsterScraper.extractWindowInitialsJson(html)
        val doc = Jsoup.parse(html, BASE_URL)

        val itemsFromJson = if (initials != null) {
            extractVideosFromInitialsJson(
                initials = initials,
                profileName = details.name,
                profileUrl = details.profileUrl,
                profileAvatar = details.avatarUrl
            )
        } else {
            emptyList()
        }

        val rawItems = if (itemsFromJson.isNotEmpty()) {
            itemsFromJson
        } else {
            extractVideosFromHtmlDom(
                doc = doc,
                profileName = details.name,
                profileUrl = details.profileUrl,
                profileAvatar = details.avatarUrl
            )
        }

        val videoCoverUrls = rawItems
            .flatMap { listOfNotNull(it.coverUrl, it.fallbackCoverUrl) }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        val cleanDetails = if (details.avatarUrl.isNotBlank() && details.avatarUrl.trim() in videoCoverUrls) {
            details.copy(avatarUrl = "")
        } else {
            details
        }

        val items = rawItems.map { video ->
            val sanitizedPerformers = video.performers.map { chip ->
                val chipAvatar = chip.avatarUrl?.trim().orEmpty()
                if (chipAvatar.isNotEmpty() && chipAvatar in videoCoverUrls) {
                    chip.copy(avatarUrl = null)
                } else {
                    chip
                }
            }
            video.copy(performers = sanitizedPerformers)
        }

        val hasNextPage = detectHasNextPage(initials, doc, currentPage, items.size)
        return XhamsterFeedPage(
            items = items,
            hasNextPage = hasNextPage,
            pageTitle = cleanDetails.name.ifBlank { fallbackName },
            profileDetails = cleanDetails
        )
    }

    internal fun parseProfileDetailsFromHtml(
        html: String,
        fallbackName: String,
        profileUrl: String
    ): XhamsterProfileDetails {
        val canonical = normalizeProfileBaseUrl(profileUrl) ?: profileUrl.trim().substringBefore('?')
        val badgeType = inferBadgeLabel(canonical)
        val initials = XhamsterScraper.extractWindowInitialsJson(html)

        var name = ""
        var avatar = ""
        var cover = ""
        var videosCount = ""
        var subscribers = ""
        var rank = ""

        if (initials != null) {
            val candidateObjs = listOfNotNull(
                initials.optJSONObject("entity"),
                initials.optJSONObject("pornstarEntity"),
                initials.optJSONObject("creatorEntity"),
                initials.optJSONObject("channelEntity"),
                initials.optJSONObject("modelEntity"),
                initials.optJSONObject("pornstarModel"),
                initials.optJSONObject("creatorModel"),
                initials.optJSONObject("channelModel"),
                initials.optJSONObject("layoutPage")?.optJSONObject("entity"),
                initials.optJSONObject("layoutPage")?.optJSONObject("pageHeader"),
                initials.optJSONObject("pageHeader"),
                initials.optJSONObject("pagesCategoryComponent")?.optJSONObject("entity"),
                initials.optJSONObject("pagesCategoryComponent")?.optJSONObject("header")
            )
            for (obj in candidateObjs) {
                if (name.isBlank()) {
                    name = listOf(
                        obj.optString("name"),
                        obj.optString("title"),
                        obj.optString("displayName"),
                        obj.optString("pageTitle")
                    ).firstOrNull { it.isNotBlank() }.orEmpty()
                }
                if (avatar.isBlank()) {
                    avatar = decodeMediaUrl(extractAvatarFromJsonObject(obj))
                }
                if (cover.isBlank()) {
                    cover = decodeMediaUrl(
                        obj.optString("coverURL")
                            .ifBlank { obj.optString("cover") }
                            .ifBlank { obj.optString("bannerURL") }
                    )
                }
                if (videosCount.isBlank()) videosCount = extractVideosCountString(obj)
                if (subscribers.isBlank()) subscribers = extractSubscribersString(obj)
                if (rank.isBlank()) {
                    val r = obj.optInt("rank", 0)
                    if (r > 0) rank = "#$r"
                }
            }
        }

        val doc = Jsoup.parse(html, BASE_URL)
        if (name.isBlank()) {
            name = doc.selectFirst("h1")?.text()?.trim().orEmpty()
                .replace(Regex("""\s*(Porn Videos|Videos|Channel|Pornstar|Creator)\s*$""", RegexOption.IGNORE_CASE), "")
                .trim()
        }
        if (name.isBlank()) {
            name = doc.selectFirst("meta[property=og:title]")?.attr("content")?.trim().orEmpty()
                .substringBefore(" - ")
                .substringBefore(" | ")
                .replace(Regex("""\s*(Porn Videos|Videos)\s*$""", RegexOption.IGNORE_CASE), "")
                .trim()
        }
        if (name.isBlank()) {
            name = fallbackName.trim().ifBlank {
                canonical.substringAfterLast('/').replace('-', ' ')
                    .split(' ')
                    .joinToString(" ") { w -> w.replaceFirstChar { it.titlecase(Locale.US) } }
            }
        }
        if (avatar.isBlank()) {
            val headerImg = doc.select(
                ".pornstar-page-header img, .channel-header img, .creator-header img, [class*='page-header'] img, [class*='profile-header'] img, img[class*='avatar']"
            ).firstOrNull { el ->
                el.closest("div.video-thumb, div[data-video-id], article[data-video-id]") == null
            }?.let { el ->
                el.attr("data-src").ifBlank { el.attr("src") }
            }.orEmpty()
            val candidateHeader = decodeMediaUrl(headerImg)
            if (candidateHeader.isNotBlank() && !candidateHeader.contains("blank.", ignoreCase = true)) {
                avatar = candidateHeader
            }
        }

        val cleanName = Parser.unescapeEntities(name, false).replace(Regex("""\s+"""), " ").trim()
        return XhamsterProfileDetails(
            name = cleanName,
            badgeType = badgeType,
            profileUrl = canonical,
            avatarUrl = avatar,
            coverUrl = cover,
            videosCount = videosCount,
            subscribers = subscribers,
            rank = rank
        )
    }

    private fun extractVideosFromInitialsJson(
        initials: JSONObject,
        profileName: String,
        profileUrl: String,
        profileAvatar: String
    ): List<XhamsterVideoItem> {
        fun parseVideoArray(arr: JSONArray): List<XhamsterVideoItem> {
            val result = mutableListOf<XhamsterVideoItem>()
            val seenIds = HashSet<String>()
            for (i in 0 until arr.length()) {
                val vObj = arr.optJSONObject(i) ?: continue
                val item = parseVideoJsonObject(
                    vObj = vObj,
                    fallbackProfileName = profileName,
                    fallbackProfileUrl = profileUrl,
                    fallbackProfileAvatar = profileAvatar
                ) ?: continue
                if (seenIds.add(item.id)) {
                    result.add(item)
                }
            }
            return result
        }

        // 1. Live Creator & Pornstar profile pages expose full videos inside
        //    `newestVideoSectionComponent` (top strip on root Trending) and
        //    `trendingVideoSectionComponent` (main grid across all tabs & pages).
        //    Merge both when present while ignoring `momentsListComponent` (vertical Shorts).
        val sectionArrays = listOfNotNull(
            initials.optJSONObject("newestVideoSectionComponent")
                ?.let { it.optJSONObject("videoListProps")?.optJSONArray("videoThumbProps") ?: it.optJSONArray("videoThumbProps") },
            initials.optJSONObject("trendingVideoSectionComponent")
                ?.let { it.optJSONObject("videoListProps")?.optJSONArray("videoThumbProps") ?: it.optJSONArray("videoThumbProps") }
        )
        if (sectionArrays.isNotEmpty()) {
            val merged = mutableListOf<XhamsterVideoItem>()
            val seenIds = HashSet<String>()
            for (arr in sectionArrays) {
                for (item in parseVideoArray(arr)) {
                    if (seenIds.add(item.id)) {
                        merged.add(item)
                    }
                }
            }
            if (merged.isNotEmpty()) return merged
        }

        // 2. Known primary video list paths on Channel, Category, and legacy profile pages
        val directCandidates = listOfNotNull(
            initials.optJSONObject("layoutPage")
                ?.optJSONObject("videoListProps")
                ?.optJSONArray("videoThumbProps"),
            initials.optJSONObject("layoutPage")
                ?.optJSONObject("trendingVideoListProps")
                ?.optJSONArray("videoThumbProps"),
            initials.optJSONObject("pagesCategoryComponent")
                ?.optJSONObject("trendingVideoListProps")
                ?.optJSONArray("videoThumbProps"),
            initials.optJSONObject("pagesCategoryComponent")
                ?.optJSONObject("videoListProps")
                ?.optJSONArray("videoThumbProps"),
            initials.optJSONObject("videoListProps")
                ?.optJSONArray("videoThumbProps"),
            initials.optJSONObject("trendingVideoListProps")
                ?.optJSONArray("videoThumbProps"),
            initials.optJSONObject("searchResult")
                ?.optJSONArray("videoThumbProps"),
            initials.optJSONArray("videoThumbProps")
        )
        for (candidate in directCandidates) {
            val parsed = parseVideoArray(candidate)
            if (parsed.isNotEmpty()) return parsed
        }

        // 3. Recursive fallback to locate any `videoThumbProps` array if xHamster renames wrapper component.
        //    Explicitly skips Shorts/Moments, galleries, live cams, related, and promo sections, and picks
        //    the candidate yielding the largest number of valid `/videos/` items.
        val fallbackArrays = mutableListOf<JSONArray>()
        fun findVideoThumbArrays(node: Any?, keyName: String, depth: Int) {
            if (node == null || depth > 6) return
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k.contains("related", ignoreCase = true) ||
                            k.contains("recommended", ignoreCase = true) ||
                            k.contains("promo", ignoreCase = true) ||
                            k.contains("sidebar", ignoreCase = true) ||
                            k.contains("moments", ignoreCase = true) ||
                            k.contains("shorts", ignoreCase = true) ||
                            k.contains("galler", ignoreCase = true) ||
                            k.contains("photo", ignoreCase = true) ||
                            k.contains("live", ignoreCase = true) ||
                            k.contains("cams", ignoreCase = true)
                        ) {
                            continue
                        }
                        val v = node.opt(k)
                        if (k == "videoThumbProps" && v is JSONArray && v.length() > 0) {
                            fallbackArrays.add(v)
                        } else if (v is JSONObject || v is JSONArray) {
                            findVideoThumbArrays(v, k, depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        val el = node.opt(i)
                        if (el is JSONObject) findVideoThumbArrays(el, keyName, depth + 1)
                    }
                }
            }
        }
        findVideoThumbArrays(initials, "", 0)

        return fallbackArrays
            .map { parseVideoArray(it) }
            .maxByOrNull { it.size }
            .orEmpty()
    }

    private fun parseVideoJsonObject(
        vObj: JSONObject,
        fallbackProfileName: String,
        fallbackProfileUrl: String,
        fallbackProfileAvatar: String
    ): XhamsterVideoItem? {
        val rawUrl = vObj.optString("pageURL")
            .ifBlank { vObj.optString("url") }
            .ifBlank { vObj.optString("link") }
            .trim()
        val videoUrl = when {
            rawUrl.startsWith("http://", ignoreCase = true) || rawUrl.startsWith("https://", ignoreCase = true) -> rawUrl
            rawUrl.startsWith("//") -> "https:$rawUrl"
            rawUrl.startsWith("/") -> "$BASE_URL$rawUrl"
            else -> ""
        }
        if (videoUrl.isBlank() ||
            videoUrl.contains("/shorts/", ignoreCase = true) ||
            videoUrl.contains("/moments/", ignoreCase = true) ||
            !videoUrl.contains("/videos/", ignoreCase = true)
        ) {
            return null
        }

        val rawId = vObj.optString("id").trim()
            .ifBlank { vObj.optLong("id", 0L).takeIf { it > 0L }?.toString().orEmpty() }
            .ifBlank {
                Regex("""-([a-zA-Z0-9]+)$""").find(videoUrl.substringBefore('?').trimEnd('/'))?.groupValues?.getOrNull(1).orEmpty()
            }
            .ifBlank { videoUrl.hashCode().toUInt().toString(16) }

        val rawTitle = vObj.optString("title").trim()
            .ifBlank { vObj.optString("name").trim() }
        if (rawTitle.isBlank()) return null
        val title = Parser.unescapeEntities(rawTitle, false).replace(Regex("""\s+"""), " ").trim()

        val coverUrl = listOf(
            vObj.optString("thumbURL"),
            vObj.optString("imageURL"),
            vObj.optString("thumb"),
            vObj.optString("landing")?.takeIf { it.startsWith("http") }
        ).map { decodeMediaUrl(it) }.firstOrNull { it.isNotBlank() }.orEmpty()

        val fallbackCover = listOf(
            vObj.optString("fallbackThumbURL"),
            vObj.optString("spriteURL")
        ).map { decodeMediaUrl(it) }.firstOrNull { it.isNotBlank() && it != coverUrl }

        val previewUrl = listOf(
            vObj.optString("trailerURL"),
            vObj.optString("previewURL"),
            vObj.optString("mp4Preview")
        ).map { decodeMediaUrl(it) }.firstOrNull { it.isNotBlank() }

        val durationSec = vObj.optInt("duration", 0).takeIf { it > 0 }
            ?: parseDurationToSeconds(vObj.optString("durationText"))
        val durationStr = formatDurationSeconds(durationSec)
            .ifBlank { vObj.optString("durationText").trim() }

        val createdEpoch = vObj.optLong("created", 0L).takeIf { it > 0L }
            ?: vObj.optLong("publishedAt", 0L).takeIf { it > 0L }
        val uploadMillis = createdEpoch?.let { if (it < 10_000_000_000L) it * 1000L else it }
        val formattedDate = formatMillisToCardDate(uploadMillis)

        val viewsNum = vObj.optLong("views", 0L)
        val viewsStr = when {
            viewsNum >= 1_000_000L -> String.format(Locale.US, "%.1fM", viewsNum / 1_000_000.0)
            viewsNum >= 1_000L -> String.format(Locale.US, "%.1fK", viewsNum / 1_000.0)
            viewsNum > 0L -> viewsNum.toString()
            else -> vObj.optString("viewsText").trim()
        }

        val ratingObj = vObj.optJSONObject("rating")
        val ratingValue = ratingObj?.optInt("value", -1)?.takeIf { it >= 0 }
            ?: vObj.optInt("rating", -1).takeIf { it >= 0 }
        val ratingStr = ratingValue?.let { "$it%" }.orEmpty()

        val isUhd = vObj.optBoolean("isUHD", false) || vObj.optBoolean("is4K", false)
        val isHd = vObj.optBoolean("isHD", false)
        val qualityLabel = when {
            isUhd -> "4K"
            isHd -> "HD"
            else -> ""
        }

        val landingObj = vObj.optJSONObject("landing")
        val uploaderName = landingObj?.optString("name")?.trim()?.takeIf { it.isNotBlank() }
            ?: vObj.optString("uploaderName").trim().takeIf { it.isNotBlank() }
            ?: fallbackProfileName.ifBlank { "xHamster" }
        val uploaderUrl = normalizeProfileBaseUrl(landingObj?.optString("link"))
            ?: fallbackProfileUrl.takeIf { it.isNotBlank() }

        val chips = mutableListOf<XhamsterPerformerChip>()
        if (fallbackProfileName.isNotBlank()) {
            chips.add(
                XhamsterPerformerChip(
                    name = fallbackProfileName,
                    profileUrl = fallbackProfileUrl.takeIf { it.isNotBlank() },
                    avatarUrl = fallbackProfileAvatar.takeIf { it.isNotBlank() }
                )
            )
        }
        if (uploaderName.isNotBlank() &&
            !uploaderName.equals("xHamster", ignoreCase = true) &&
            chips.none { it.name.equals(uploaderName, ignoreCase = true) }
        ) {
            chips.add(
                XhamsterPerformerChip(
                    name = uploaderName,
                    profileUrl = uploaderUrl,
                    avatarUrl = decodeMediaUrl(landingObj?.optString("logo")).takeIf { it.isNotBlank() }
                )
            )
        }

        return XhamsterVideoItem(
            id = rawId,
            title = title,
            videoUrl = videoUrl,
            coverUrl = coverUrl,
            fallbackCoverUrl = fallbackCover,
            previewVideoUrl = previewUrl,
            duration = durationStr,
            durationSeconds = durationSec,
            views = viewsStr,
            rating = ratingStr,
            uploadDateMillis = uploadMillis,
            formattedDate = formattedDate,
            qualityLabel = qualityLabel,
            studioName = "xHamster",
            uploaderName = uploaderName,
            uploaderUrl = uploaderUrl,
            performers = chips
        )
    }

    private fun extractVideosFromHtmlDom(
        doc: Document,
        profileName: String,
        profileUrl: String,
        profileAvatar: String
    ): List<XhamsterVideoItem> {
        val cards = doc.select("div.video-thumb, div[data-video-id], article[data-video-id]")
        val items = mutableListOf<XhamsterVideoItem>()
        val seen = HashSet<String>()

        for (card in cards) {
            val anchor = card.selectFirst("a[href*='/videos/']") ?: continue
            val rawHref = anchor.attr("href").trim()
            val videoUrl = when {
                rawHref.startsWith("http", ignoreCase = true) -> rawHref
                rawHref.startsWith("/") -> "$BASE_URL$rawHref"
                else -> "$BASE_URL/$rawHref"
            }
            val id = card.attr("data-video-id").trim()
                .ifBlank {
                    Regex("""-([a-zA-Z0-9]+)$""").find(videoUrl.substringBefore('?').trimEnd('/'))?.groupValues?.getOrNull(1).orEmpty()
                }
                .ifBlank { videoUrl.hashCode().toUInt().toString(16) }
            if (!seen.add(id)) continue

            val titleEl = card.selectFirst("a.video-thumb-info__name, .video-thumb__title, a[title]")
            val title = Parser.unescapeEntities(
                titleEl?.text()?.trim()?.ifBlank { titleEl.attr("title").trim() }
                    ?: anchor.attr("title").trim()
                    ?: card.selectFirst("img")?.attr("alt")?.trim().orEmpty(),
                false
            ).replace(Regex("""\s+"""), " ").trim()
            if (title.isBlank()) continue

            val imgEl = card.selectFirst("img")
            val coverUrl = listOfNotNull(
                imgEl?.attr("data-src"),
                imgEl?.attr("data-original"),
                imgEl?.attr("src")
            ).map { decodeMediaUrl(it) }.firstOrNull { it.isNotBlank() }.orEmpty()

            val previewUrl = decodeMediaUrl(
                card.attr("data-previewvideo").ifBlank { anchor.attr("data-previewvideo") }
            ).takeIf { it.isNotBlank() }

            val durText = card.selectFirst("[data-role=video-duration], .thumb-image-container__duration, .duration")
                ?.text()?.trim().orEmpty()
            val durSec = parseDurationToSeconds(durText)

            val chips = if (profileName.isNotBlank()) {
                listOf(
                    XhamsterPerformerChip(
                        name = profileName,
                        profileUrl = profileUrl.takeIf { it.isNotBlank() },
                        avatarUrl = profileAvatar.takeIf { it.isNotBlank() }
                    )
                )
            } else {
                emptyList()
            }

            items.add(
                XhamsterVideoItem(
                    id = id,
                    title = title,
                    videoUrl = videoUrl,
                    coverUrl = coverUrl,
                    previewVideoUrl = previewUrl,
                    duration = durText,
                    durationSeconds = durSec,
                    studioName = "xHamster",
                    uploaderName = profileName.ifBlank { "xHamster" },
                    uploaderUrl = profileUrl.takeIf { it.isNotBlank() },
                    performers = chips
                )
            )
        }
        return items
    }

    private fun detectHasNextPage(
        initials: JSONObject?,
        doc: Document,
        currentPage: Int,
        parsedItemsCount: Int
    ): Boolean {
        if (parsedItemsCount == 0) return false
        if (initials != null) {
            val pagObj = initials.optJSONObject("paginationComponent")
                ?: initials.optJSONObject("layoutPage")?.optJSONObject("paginationProps")
                ?: initials.optJSONObject("layoutPage")?.optJSONObject("pagination")
                ?: initials.optJSONObject("pagesCategoryComponent")?.optJSONObject("paginationProps")
                ?: initials.optJSONObject("trendingVideoSectionComponent")?.optJSONObject("paginationProps")
                ?: initials.optJSONObject("newestVideoSectionComponent")?.optJSONObject("paginationProps")
                ?: initials.optJSONObject("bestVideoSectionComponent")?.optJSONObject("paginationProps")
                ?: initials.optJSONObject("mostViewedVideoSectionComponent")?.optJSONObject("paginationProps")
                ?: initials.optJSONObject("mostCommentedVideoSectionComponent")?.optJSONObject("paginationProps")
                ?: initials.optJSONObject("searchResult")?.optJSONObject("paginationProps")
                ?: initials.optJSONObject("pagination")
                ?: initials.optJSONObject("paginationProps")
            if (pagObj != null) {
                val maxPages = pagObj.optInt("lastPageNumber", -1).takeIf { it > 0 }
                    ?: pagObj.optInt("maxPages", -1).takeIf { it > 0 }
                    ?: pagObj.optInt("maxPage", -1).takeIf { it > 0 }
                    ?: pagObj.optInt("lastPage", -1).takeIf { it > 0 }
                if (maxPages != null) return currentPage < maxPages
                if (pagObj.has("nextPageLink") && pagObj.optString("nextPageLink").isNotBlank()) return true
                if (pagObj.has("next") && pagObj.optString("next").isNotBlank()) return true
            }
        }
        val nextPage = currentPage + 1
        if (doc.selectFirst(
                "link[rel=next], a[rel=next], a[data-page=$nextPage], li.next a, a[href*='page=$nextPage'], a[href$='/$nextPage']"
            ) != null
        ) {
            return true
        }
        return parsedItemsCount >= 12
    }

    private fun extractAvatarFromJsonObject(obj: JSONObject): String {
        val direct = listOf(
            obj.optString("avatar"),
            obj.optString("avatarURL"),
            obj.optString("avatarUrl"),
            obj.optString("thumb"),
            obj.optString("thumbURL"),
            obj.optString("thumbUrl"),
            obj.optString("image"),
            obj.optString("imageURL"),
            obj.optString("imageUrl"),
            obj.optString("icon"),
            obj.optString("logo"),
            obj.optString("logoURL")
        ).firstOrNull { it.isNotBlank() && !it.startsWith("{") }
        if (!direct.isNullOrBlank()) return direct

        val nestedObjs = listOfNotNull(
            obj.optJSONObject("avatar"),
            obj.optJSONObject("image"),
            obj.optJSONObject("thumb"),
            obj.optJSONObject("icon"),
            obj.optJSONObject("logo")
        )
        for (nested in nestedObjs) {
            val u = listOf(
                nested.optString("url"),
                nested.optString("src"),
                nested.optString("large"),
                nested.optString("medium"),
                nested.optString("small"),
                nested.optString("x2"),
                nested.optString("x1")
            ).firstOrNull { it.isNotBlank() }
            if (!u.isNullOrBlank()) return u
        }
        return ""
    }

    private fun extractVideosCountString(obj: JSONObject): String {
        val countInt = listOf(
            obj.optInt("videosCount", -1),
            obj.optInt("videoCount", -1),
            obj.optInt("videos", -1),
            obj.optInt("count", -1),
            obj.optJSONObject("counters")?.optInt("videos", -1) ?: -1
        ).firstOrNull { it > 0 }
        if (countInt != null) return "$countInt videos"
        return obj.optString("videosCountText").trim()
    }

    private fun extractSubscribersString(obj: JSONObject): String {
        val subsInt = listOf(
            obj.optInt("subscribers", -1),
            obj.optInt("subscribersCount", -1),
            obj.optJSONObject("counters")?.optInt("subscribers", -1) ?: -1
        ).firstOrNull { it > 0 }
        if (subsInt != null) {
            return when {
                subsInt >= 1_000_000 -> String.format(Locale.US, "%.1fM subs", subsInt / 1_000_000.0)
                subsInt >= 1_000 -> String.format(Locale.US, "%.1fK subs", subsInt / 1_000.0)
                else -> "$subsInt subs"
            }
        }
        return ""
    }
}
