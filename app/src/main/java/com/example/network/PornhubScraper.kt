package com.example.network

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URLEncoder

enum class PornhubProfileSort(
    val displayName: String,
    val orderParam: String
) {
    MOST_RECENT("Most Recent", "mr"),
    MOST_VIEWED("Most Viewed", "mv"),
    TOP_RATED("Higher Rated", "tr"),
    LONGEST("The Longest", "lg");

    companion object {
        fun fromNameOrDefault(raw: String?): PornhubProfileSort {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    it.orderParam.equals(clean, ignoreCase = true) ||
                    it.displayName.equals(clean, ignoreCase = true)
            } ?: MOST_RECENT
        }
    }
}

/**
 * Official Pornhub website main video feed sort modes matching pornhub.com navigation & sort dropdown.
 */
enum class PornhubFeedSort(
    val displayName: String,
    val subtitle: String,
    val path: String,
    val orderParam: String?,
    val searchOrderParam: String?,
    val supportsTimeFilter: Boolean = false
) {
    RECOMMENDED(
        displayName = "Recommended",
        subtitle = "Personalized Pornhub website algorithm",
        path = "/recommended",
        orderParam = null,
        searchOrderParam = null,
        supportsTimeFilter = false
    ),
    FEATURED_RECENTLY(
        displayName = "Featured Recently",
        subtitle = "Default Pornhub video feed",
        path = "/video",
        orderParam = null,
        searchOrderParam = null,
        supportsTimeFilter = false
    ),
    HOTTEST(
        displayName = "Hottest",
        subtitle = "Trending videos right now",
        path = "/video",
        orderParam = "ht",
        searchOrderParam = null,
        supportsTimeFilter = false
    ),
    MOST_VIEWED(
        displayName = "Most Viewed",
        subtitle = "Most watched videos on Pornhub",
        path = "/video",
        orderParam = "mv",
        searchOrderParam = "mv",
        supportsTimeFilter = true
    ),
    TOP_RATED(
        displayName = "Top Rated",
        subtitle = "Highest rated videos on Pornhub",
        path = "/video",
        orderParam = "tr",
        searchOrderParam = "tr",
        supportsTimeFilter = true
    ),
    NEWEST(
        displayName = "Newest",
        subtitle = "Most recently uploaded videos",
        path = "/video",
        orderParam = "cm",
        searchOrderParam = "mr",
        supportsTimeFilter = false
    ),
    LONGEST(
        displayName = "Longest",
        subtitle = "Longest duration videos",
        path = "/video",
        orderParam = "lg",
        searchOrderParam = "lg",
        supportsTimeFilter = false
    );

    companion object {
        fun fromNameOrDefault(raw: String?): PornhubFeedSort {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    it.displayName.equals(clean, ignoreCase = true) ||
                    (it.orderParam != null && it.orderParam.equals(clean, ignoreCase = true))
            } ?: RECOMMENDED
        }
    }
}

/**
 * Official Pornhub time-range filter (`t=` query parameter) used with Most Viewed and Top Rated feeds.
 */
enum class PornhubFeedTimeFilter(
    val displayName: String,
    val paramValue: String
) {
    TODAY("Today", "t"),
    WEEKLY("This Week", "w"),
    MONTHLY("This Month", "m"),
    YEARLY("This Year", "y"),
    ALL_TIME("All Time", "a");

    companion object {
        fun fromNameOrDefault(raw: String?): PornhubFeedTimeFilter {
            val clean = raw?.trim().orEmpty()
            return entries.firstOrNull {
                it.name.equals(clean, ignoreCase = true) ||
                    it.paramValue.equals(clean, ignoreCase = true) ||
                    it.displayName.equals(clean, ignoreCase = true)
            } ?: WEEKLY
        }
    }
}

data class PornhubPerformerChip(
    val name: String,
    val profileUrl: String? = null,
    val avatarUrl: String? = null
)

data class PornhubProfileDetails(
    val name: String,
    val handleOrType: String = "PORNSTAR",
    val profileUrl: String,
    val avatarUrl: String = "",
    val coverUrl: String = "",
    val rank: String = "",
    val views: String = "",
    val subscribers: String = "",
    val videosCount: String = "",
    val bio: String = ""
)

data class PornhubSearchSuggestions(
    val queries: List<String> = emptyList(),
    val performers: List<Pair<String, String>> = emptyList(), // Pair(DisplayName, ProfileUrl)
    val performerItems: List<PornhubPerformerSearchResult> = emptyList()
) {
    val isEmpty: Boolean get() = queries.isEmpty() && performers.isEmpty() && performerItems.isEmpty()
}

data class PornhubPerformerSearchResult(
    val name: String,
    val profileUrl: String,
    val avatarUrl: String = "",
    val badgeType: String = "Pornstar",
    val videosCount: String = "",
    val rank: String = ""
)

data class PornhubPerformerSearchOutcome(
    val results: List<PornhubPerformerSearchResult>,
    val errorMessage: String? = null,
    val isNetworkOrBlockedError: Boolean = false
)

data class CustomPornhubCatalogue(
    val id: String,
    val modelName: String,
    val profileUrl: String,
    val avatarUrl: String = "",
    val badgeType: String = "Pornstar",
    val addedAt: Long = System.currentTimeMillis()
)

data class PornhubVideoItem(
    val id: String, // viewkey
    val title: String,
    val videoUrl: String,
    val coverUrl: String,
    val fallbackCoverUrl: String? = null,
    val previewVideoUrl: String? = null,
    val duration: String = "",
    val views: String = "",
    val rating: String = "",
    val uploadDateText: String = "",
    val uploadDateMillis: Long? = null,
    val formattedDate: String = "",
    val studioName: String = "PornHub",
    val uploaderName: String = "PornHub",
    val uploaderUrl: String? = null,
    val performers: List<PornhubPerformerChip> = emptyList(),
    val isMetadataEnriched: Boolean = false
)

data class PornhubFeedPage(
    val items: List<PornhubVideoItem>,
    val hasNextPage: Boolean,
    val pageTitle: String? = null,
    val profileDetails: PornhubProfileDetails? = null
)

object PornhubScraper {
    private const val TAG = "PornhubScraper"
    private const val BASE_URL = "https://www.pornhub.com"
    const val PORNHUB_LANDSCAPE_LOGO_URL = "https://static.cdnlogo.com/logos/p/22/pornhub_thumb.png"
    const val CUSTOM_CATALOGUE_ID_PREFIX = "PORNHUB_MODEL:"
    const val ACTOR_PROFILE_ID_PREFIX = "ph_profile:"

    private const val MAX_REMEMBERED_PREVIEWS = 600
    private val rememberedPreviewByViewKey = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun rememberPreviewUrl(viewKey: String?, previewUrl: String?) {
        val cleanKey = viewKey?.trim()?.removePrefix("ph_")?.removePrefix("PH_")?.lowercase().orEmpty()
        val rawUrl = previewUrl?.replace("\\/", "/")?.trim().orEmpty()
        val cleanUrl = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
        if (cleanKey.isBlank() ||
            cleanUrl.isBlank() ||
            (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) ||
            cleanUrl.contains("view_video.php", ignoreCase = true) ||
            VideoResolvers.isPornhubStreamUrlExpired(cleanUrl)
        ) {
            return
        }
        if (rememberedPreviewByViewKey.size >= MAX_REMEMBERED_PREVIEWS && !rememberedPreviewByViewKey.containsKey(cleanKey)) {
            rememberedPreviewByViewKey.keys.firstOrNull()?.let { rememberedPreviewByViewKey.remove(it) }
        }
        rememberedPreviewByViewKey[cleanKey] = cleanUrl
    }

    fun getRememberedPreviewUrl(viewKey: String?): String? {
        val cleanKey = viewKey?.trim()?.removePrefix("ph_")?.removePrefix("PH_")?.lowercase().orEmpty()
        if (cleanKey.isBlank()) return null
        val cached = rememberedPreviewByViewKey[cleanKey] ?: return null
        if (VideoResolvers.isPornhubStreamUrlExpired(cached)) {
            rememberedPreviewByViewKey.remove(cleanKey)
            return null
        }
        return cached
    }

    fun buildActorProfilePerformerId(profileUrl: String): String {
        val cleanUrl = profileUrl.trim().substringBefore('?').trimEnd('/')
        return "$ACTOR_PROFILE_ID_PREFIX$cleanUrl"
    }

    fun extractActorProfileUrl(performerId: String?): String? {
        val raw = performerId?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return when {
            raw.startsWith(ACTOR_PROFILE_ID_PREFIX, ignoreCase = true) -> {
                raw.substring(ACTOR_PROFILE_ID_PREFIX.length).trim().takeIf { it.isNotEmpty() }
            }
            raw.contains("pornhub.com/", ignoreCase = true) -> raw
            else -> null
        }
    }

    fun buildProfileSortPreferenceKey(profileUrl: String?, profileName: String): String {
        val extracted = extractActorProfileUrl(profileUrl)
            ?: profileUrl?.trim()?.takeIf { it.isNotBlank() }
        val normalizedUrl = extracted
            ?.substringBefore('?')
            ?.substringBefore('#')
            ?.replace(Regex("""/videos(/upload|/public)?$""", RegexOption.IGNORE_CASE), "")
            ?.trimEnd('/')
            ?.lowercase()
            ?.removePrefix("https://")
            ?.removePrefix("http://")
            ?.removePrefix("www.")
            ?.takeIf { it.isNotBlank() }
        return if (normalizedUrl != null) {
            "ph_sort:$normalizedUrl"
        } else {
            "ph_sort:name:${profileName.trim().lowercase()}"
        }
    }

    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
    private const val AGE_COOKIES = "accessAgeDisclaimerPH=1; accessPH=1; platform=pc"

    private data class HtmlPageResponse(
        val html: String,
        val finalUrl: String,
        val statusCode: Int = 200
    )

    @Volatile
    private var cachedAutocompleteToken: Pair<String, Long>? = null
    private val enrichedPerformerCache = java.util.concurrent.ConcurrentHashMap<String, PornhubPerformerSearchResult>()

    private val dateFormatter = ThreadLocal.withInitial {
        java.text.SimpleDateFormat("MMM dd, yyyy", java.util.Locale.US)
    }

    fun formatMillisToCardDate(millis: Long?): String {
        if (millis == null || millis <= 0L) return ""
        return try {
            dateFormatter.get()?.format(java.util.Date(millis)).orEmpty()
        } catch (_: Exception) {
            ""
        }
    }

    fun formatRawPornhubDate(rawDate: String?): Pair<Long?, String> {
        val clean = rawDate?.trim().orEmpty()
        if (clean.isEmpty()) return null to ""
        val millis = VideoResolvers.parsePornhubDateToMillis(clean)
        val formatted = formatMillisToCardDate(millis).ifBlank { clean }
        return millis to formatted
    }

    fun buildSlugProfileUrl(name: String, prefix: String = "/pornstar/"): String {
        val slug = name.trim()
            .lowercase()
            .replace(Regex("""[^a-z0-9\s-]"""), "")
            .replace(Regex("""\s+"""), "-")
            .trim('-')
        return if (slug.isNotEmpty()) "$BASE_URL$prefix$slug" else BASE_URL
    }

    fun extractViewKey(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        val urlMatch = Regex("""[?&]viewkey=([a-zA-Z0-9]+)""", RegexOption.IGNORE_CASE).find(trimmed)
        if (urlMatch != null) return urlMatch.groupValues[1]
        val embedMatch = Regex("""pornhub\.com/embed/([a-zA-Z0-9]+)""", RegexOption.IGNORE_CASE).find(trimmed)
        if (embedMatch != null) return embedMatch.groupValues[1]
        if (trimmed.matches(Regex("""^ph[0-9a-f]{10,16}$""", RegexOption.IGNORE_CASE)) ||
            trimmed.matches(Regex("""^[0-9a-f]{13}$""", RegexOption.IGNORE_CASE))
        ) {
            return trimmed
        }
        return null
    }

    private suspend fun searchProfileFallbackVideos(
        query: String,
        orderParam: String,
        page: Int
    ): PornhubFeedPage = withContext(Dispatchers.IO) {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) return@withContext PornhubFeedPage(emptyList(), false)
        val encoded = URLEncoder.encode(trimmedQuery, "UTF-8")
        val sortParam = if (orderParam.isNotBlank()) "&o=$orderParam" else ""
        val pageParam = if (page > 1) "&page=$page" else ""
        val url = "$BASE_URL/video/search?search=$encoded$sortParam$pageParam"
        fetchAndParseVideoListing(url)
    }

    private fun buildCookieHeaderForUrl(url: String): String {
        val jarCookies = NetworkClient.getCookieHeader(url).orEmpty()
        if (!jarCookies.contains("accessAgeDisclaimerPH=1", ignoreCase = true)) {
            NetworkClient.seedCookie(url, "accessAgeDisclaimerPH", "1", "pornhub.com")
        }
        if (!jarCookies.contains("accessPH=1", ignoreCase = true)) {
            NetworkClient.seedCookie(url, "accessPH", "1", "pornhub.com")
        }
        if (!jarCookies.contains("platform=", ignoreCase = true)) {
            NetworkClient.seedCookie(url, "platform", "pc", "pornhub.com")
        }
        return NetworkClient.getCookieHeader(url).orEmpty().ifBlank { AGE_COOKIES }
    }

    private fun isChallengeOrBlockedHtml(statusCode: Int, html: String): Boolean {
        if (statusCode == 403 || statusCode == 429 || statusCode == 503) return true
        if (html.isBlank()) return statusCode !in 200..299
        val sample = html.take(4096)
        return sample.contains("cf-browser-verification", ignoreCase = true) ||
            sample.contains("Attention Required! | Cloudflare", ignoreCase = true) ||
            (sample.contains("<title>Just a moment", ignoreCase = true))
    }

    private suspend fun getAutocompleteTokenIfNeeded(forceRefresh: Boolean = false): String? {
        val cached = cachedAutocompleteToken
        if (!forceRefresh && cached != null && System.currentTimeMillis() - cached.second < 10 * 60_000L) {
            return cached.first
        }
        return runCatching {
            val resp = requestHtmlWithUrl("$BASE_URL/")
            if (resp.html.isBlank()) return@runCatching null
            val dataTokenMatch = Regex(
                """data-token=["']([A-Za-z0-9._=-]{12,})["']""",
                RegexOption.IGNORE_CASE
            ).find(resp.html)?.groupValues?.getOrNull(1)
            val paramTokenMatch = Regex(
                """[?&]token=([A-Za-z0-9._=-]{12,})""",
                RegexOption.IGNORE_CASE
            ).find(resp.html)?.groupValues?.getOrNull(1)
            val metaMatch = Regex(
                """<meta[^>]+name=["']csrf-token["'][^>]+content=["']([^"']+)["']""",
                RegexOption.IGNORE_CASE
            ).find(resp.html)?.groupValues?.getOrNull(1)
            val jsMatch = Regex(
                """(?:autocompleteToken|token)\s*[:=]\s*["']([A-Za-z0-9._-]{12,})["']"""
            ).find(resp.html)?.groupValues?.getOrNull(1)
            val token = (dataTokenMatch ?: paramTokenMatch ?: metaMatch ?: jsMatch)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            if (token != null) {
                cachedAutocompleteToken = token to System.currentTimeMillis()
            }
            token
        }.getOrNull()
    }

    internal fun parseSearchSuggestionsJson(body: String): PornhubSearchSuggestions {
        val trimmedBody = body.trim()
        if (trimmedBody.isBlank() || (!trimmedBody.startsWith("{") && !trimmedBody.startsWith("["))) {
            return PornhubSearchSuggestions()
        }

        val queries = mutableListOf<String>()
        val performers = mutableListOf<Pair<String, String>>()
        val performerItems = mutableListOf<PornhubPerformerSearchResult>()
        val seenPerformerKeys = HashSet<String>()

        if (trimmedBody.startsWith("{")) {
            val root = JSONObject(trimmedBody)

            // 1. Parse search term queries
            val queriesArr = root.optJSONArray("queries") ?: root.optJSONArray("results")
            if (queriesArr != null) {
                for (i in 0 until queriesArr.length()) {
                    val qItem = queriesArr.optString(i).trim().ifEmpty {
                        queriesArr.optJSONObject(i)?.optString("query")?.trim().orEmpty()
                    }
                    if (qItem.isNotBlank() && queries.size < 8 && queries.none { it.equals(qItem, ignoreCase = true) }) {
                        queries.add(Parser.unescapeEntities(qItem, false))
                    }
                }
            }

            // 2. Parse pornstars / models / amateurs / channels / users with exact category path prefixes
            val performerArrays = listOf(
                root.optJSONArray("pornstars") to "/pornstar/",
                root.optJSONArray("models") to "/model/",
                root.optJSONArray("amateurs") to "/model/",
                root.optJSONArray("channels") to "/channels/",
                root.optJSONArray("users") to "/users/"
            )

            for ((arr, defaultPrefix) in performerArrays) {
                if (arr == null) continue
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i)
                    val (rawName, slugOrUrl, rankStr) = if (obj != null) {
                        val name = obj.optString("name").trim()
                            .ifEmpty { obj.optString("title").trim() }
                            .ifEmpty { obj.optString("username").trim() }
                        val target = obj.optString("url").trim()
                            .ifEmpty { obj.optString("link").trim() }
                            .ifEmpty { obj.optString("slug").trim() }
                        val rankNum = obj.optInt("rank", -1)
                        val rankLabel = if (rankNum > 0) "#$rankNum" else ""
                        Triple(name, target, rankLabel)
                    } else {
                        val strVal = arr.optString(i).trim()
                        Triple(strVal, "", "")
                    }

                    if (rawName.isBlank()) continue
                    val cleanName = Parser.unescapeEntities(rawName, false)
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                    val fullProfileUrl = when {
                        slugOrUrl.startsWith("http", ignoreCase = true) -> slugOrUrl
                        slugOrUrl.startsWith("/") -> "$BASE_URL$slugOrUrl"
                        slugOrUrl.isNotBlank() -> "$BASE_URL$defaultPrefix$slugOrUrl"
                        else -> buildSlugProfileUrl(cleanName, defaultPrefix)
                    }.substringBefore('?').trimEnd('/')

                    val dedupKey = normalizePerformerLookupKey(cleanName, fullProfileUrl)
                    if (dedupKey.isNotBlank() && seenPerformerKeys.add(dedupKey)) {
                        if (performers.size < 16) {
                            performers.add(cleanName to fullProfileUrl)
                        }
                        performerItems.add(
                            PornhubPerformerSearchResult(
                                name = cleanName,
                                profileUrl = fullProfileUrl,
                                avatarUrl = "",
                                badgeType = inferBadgeLabel(fullProfileUrl),
                                rank = rankStr
                            )
                        )
                    }
                }
            }
        }

        return PornhubSearchSuggestions(
            queries = queries,
            performers = performers,
            performerItems = performerItems
        )
    }

    suspend fun fetchSearchSuggestions(query: String): PornhubSearchSuggestions = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2 || extractViewKey(trimmed) != null) {
            return@withContext PornhubSearchSuggestions()
        }

        suspend fun requestSuggestions(token: String?): PornhubSearchSuggestions {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val tokenParam = if (!token.isNullOrBlank()) "&token=${URLEncoder.encode(token, "UTF-8")}" else ""
            val url = "$BASE_URL/api/v1/video/search_autocomplete?q=$encoded&orientation=straight&pornstars=true&alt=0$tokenParam"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", "$BASE_URL/")
                .header("Cookie", buildCookieHeaderForUrl(url))
                .build()

            val res = NetworkClient.okHttpClient.newCall(req).await()
            val code = res.code
            val body = res.body?.string().orEmpty().trim()
            res.close()
            if (code !in 200..299 || !body.startsWith("{")) {
                return PornhubSearchSuggestions()
            }
            return parseSearchSuggestionsJson(body)
        }

        try {
            val initialToken = getAutocompleteTokenIfNeeded(forceRefresh = false)
            val initial = requestSuggestions(initialToken)
            if (!initial.isEmpty) return@withContext initial
            val refreshedToken = getAutocompleteTokenIfNeeded(forceRefresh = true)
            if (!refreshedToken.isNullOrBlank() && refreshedToken != initialToken) {
                return@withContext requestSuggestions(refreshedToken)
            }
            initial
        } catch (e: Exception) {
            Log.w(TAG, "Autocomplete suggestion fetch failed: ${e.message}")
            PornhubSearchSuggestions()
        }
    }

    fun buildCustomCatalogueId(modelName: String, profileUrl: String?): String {
        val urlSegment = profileUrl
            ?.substringBefore('?')
            ?.trimEnd('/')
            ?.substringAfterLast('/')
            ?.lowercase()
            ?.replace(Regex("""[^a-z0-9_-]"""), "")
            ?.takeIf { it.isNotBlank() }
        val nameSlug = modelName.trim()
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')
            .ifBlank { "model" }
        return "$CUSTOM_CATALOGUE_ID_PREFIX${urlSegment ?: nameSlug}"
    }

    private fun normalizePerformerLookupKey(name: String, profileUrl: String): String {
        val urlSlug = profileUrl.substringBefore('?')
            .trimEnd('/')
            .substringAfterLast('/')
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), "")
        if (urlSlug.isNotBlank()) return urlSlug
        return name.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
    }

    private fun inferBadgeLabel(profileUrl: String): String {
        val lower = profileUrl.lowercase()
        return when {
            lower.contains("/channels/") -> "Channel"
            lower.contains("/model/") -> "Model"
            lower.contains("/user") -> "Creator"
            else -> "Pornstar"
        }
    }

    suspend fun searchPerformers(query: String): List<PornhubPerformerSearchResult> {
        return searchPerformersWithStatus(query).results
    }

    suspend fun searchPerformersWithStatus(query: String): PornhubPerformerSearchOutcome = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            return@withContext PornhubPerformerSearchOutcome(emptyList())
        }

        // Direct profile URL support (e.g. https://www.pornhub.com/model/comatozze)
        val normalizedDirectInput = if (!trimmed.startsWith("http", ignoreCase = true) &&
            trimmed.contains("pornhub.com/", ignoreCase = true)
        ) {
            "https://$trimmed"
        } else {
            trimmed
        }
        if (normalizedDirectInput.contains("pornhub.com/", ignoreCase = true) &&
            (normalizedDirectInput.contains("/pornstar/", ignoreCase = true) ||
                normalizedDirectInput.contains("/model/", ignoreCase = true) ||
                normalizedDirectInput.contains("/channels/", ignoreCase = true) ||
                normalizedDirectInput.contains("/user", ignoreCase = true))
        ) {
            val cleanUrl = normalizedDirectInput.substringBefore('?').trimEnd('/')
            val directOutcome = runCatching {
                val pageResp = requestHtmlWithUrl(cleanUrl)
                if (isChallengeOrBlockedHtml(pageResp.statusCode, pageResp.html)) {
                    return@runCatching PornhubPerformerSearchOutcome(
                        results = emptyList(),
                        errorMessage = "Pornhub blocked or rate-limited this request (HTTP ${pageResp.statusCode}). Tap Retry or try again shortly.",
                        isNetworkOrBlockedError = true
                    )
                }
                if (pageResp.statusCode in 200..299 &&
                    pageResp.html.isNotBlank() &&
                    !isRedirectedToGenericDirectory(pageResp.finalUrl)
                ) {
                    val doc = Jsoup.parse(pageResp.html, BASE_URL)
                    val isErrorPage = doc.selectFirst("#errorPage, .errorPage, div.removed") != null ||
                        doc.title().contains("Page Not Found", ignoreCase = true)
                    if (!isErrorPage) {
                        val details = parseProfileDetailsFromDoc(
                            doc = doc,
                            fallbackName = cleanUrl.substringAfterLast('/').replace("-", " "),
                            profileUrl = pageResp.finalUrl.substringBefore('?')
                        )
                        return@runCatching PornhubPerformerSearchOutcome(
                            results = listOf(
                                PornhubPerformerSearchResult(
                                    name = details.name,
                                    profileUrl = details.profileUrl,
                                    avatarUrl = details.avatarUrl,
                                    badgeType = inferBadgeLabel(details.profileUrl),
                                    videosCount = details.videosCount,
                                    rank = details.rank
                                )
                            )
                        )
                    }
                }
                PornhubPerformerSearchOutcome(emptyList())
            }.getOrElse { err ->
                PornhubPerformerSearchOutcome(
                    results = emptyList(),
                    errorMessage = "Network error while loading profile: ${err.localizedMessage ?: "Connection failed"}",
                    isNetworkOrBlockedError = true
                )
            }
            if (directOutcome.results.isNotEmpty() || directOutcome.isNetworkOrBlockedError) {
                return@withContext directOutcome
            }
        }

        val hadNetworkOrBlockError = java.util.concurrent.atomic.AtomicBoolean(false)
        val hadSuccessfulHttpResponse = java.util.concurrent.atomic.AtomicBoolean(false)

        coroutineScope {
            // 1. Primary: Official Pornhub main search-bar autocomplete API (`/api/v1/video/search_autocomplete`)
            //    Returns exact Pornstars, Models, and Channels directly from Pornhub's main search bar.
            val suggestionResults = runCatching { fetchSearchSuggestions(trimmed) }
                .getOrDefault(PornhubSearchSuggestions())
            if (!suggestionResults.isEmpty) {
                hadSuccessfulHttpResponse.set(true)
            }

            val officialAutoItems = orderAutocompletePerformers(suggestionResults.performerItems, trimmed)
            val orderedCandidates: List<PornhubPerformerSearchResult> = if (officialAutoItems.isNotEmpty()) {
                officialAutoItems.take(24)
            } else {
                // 2. Fallback only when official autocomplete returned no profiles:
                //    directory search + direct slug probe + video search extraction.
                val directoryDeferred = async {
                    fetchPerformerDirectorySearchInternal(
                        query = trimmed,
                        onSuccess = { hadSuccessfulHttpResponse.set(true) },
                        onError = { hadNetworkOrBlockError.set(true) }
                    )
                }
                val directSlugDeferred = async {
                    probeDirectSlugProfiles(
                        query = trimmed,
                        onSuccess = { hadSuccessfulHttpResponse.set(true) },
                        onError = { hadNetworkOrBlockError.set(true) }
                    )
                }

                val directoryResults = directoryDeferred.await()
                val directSlugResults = directSlugDeferred.await()

                val merged = LinkedHashMap<String, PornhubPerformerSearchResult>()

                fun mergeCandidate(item: PornhubPerformerSearchResult) {
                    val key = normalizePerformerLookupKey(item.name, item.profileUrl)
                    if (key.isBlank()) return
                    val existing = merged[key]
                    if (existing == null) {
                        merged[key] = item
                    } else {
                        val preferModelUrl = item.profileUrl.contains("/model/", ignoreCase = true) &&
                            !existing.profileUrl.contains("/model/", ignoreCase = true)
                        val chosenUrl = if (preferModelUrl) item.profileUrl else existing.profileUrl.ifBlank { item.profileUrl }
                        val chosenBadge = if (preferModelUrl) item.badgeType else existing.badgeType.ifBlank { item.badgeType }
                        merged[key] = existing.copy(
                            name = if (existing.name.contains(" ") || !item.name.contains(" ")) existing.name else item.name,
                            profileUrl = chosenUrl,
                            avatarUrl = existing.avatarUrl.ifBlank { item.avatarUrl },
                            badgeType = chosenBadge,
                            videosCount = existing.videosCount.ifBlank { item.videosCount },
                            rank = existing.rank.ifBlank { item.rank }
                        )
                    }
                }

                directSlugResults.forEach(::mergeCandidate)
                directoryResults.forEach(::mergeCandidate)

                val normalizedQueryKey = trimmed.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
                val hasExactHighConfidenceMatch = merged.values.any { cand ->
                    val nKey = normalizePerformerLookupKey(cand.name, cand.profileUrl)
                    val nameKey = cand.name.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
                    (nKey == normalizedQueryKey || nameKey == normalizedQueryKey) &&
                        (cand.profileUrl.contains("/model/", ignoreCase = true) || cand.profileUrl.contains("/pornstar/", ignoreCase = true))
                }

                if (merged.isEmpty() || !hasExactHighConfidenceMatch) {
                    val videoExtracted = extractPerformersFromVideoSearch(
                        query = trimmed,
                        onSuccess = { hadSuccessfulHttpResponse.set(true) },
                        onError = { hadNetworkOrBlockError.set(true) }
                    )
                    videoExtracted.forEach(::mergeCandidate)
                }

                rankPerformerSearchResults(merged.values.toList(), trimmed).take(24)
            }

            if (orderedCandidates.isEmpty()) {
                val isBlockedOrNet = hadNetworkOrBlockError.get() && !hadSuccessfulHttpResponse.get()
                val msg = if (isBlockedOrNet) {
                    "Could not reach Pornhub search right now. Check your connection or paste the performer's direct URL."
                } else {
                    "No models or performers found for \"$trimmed\""
                }
                return@coroutineScope PornhubPerformerSearchOutcome(
                    results = emptyList(),
                    errorMessage = msg,
                    isNetworkOrBlockedError = isBlockedOrNet
                )
            }

            // Apply cached avatars/metadata immediately, then enrich up to 4 uncached top results in parallel
            val withCachedAvatars = orderedCandidates.map { item ->
                val cached = enrichedPerformerCache[item.profileUrl.lowercase()]
                if (cached != null) {
                    item.copy(
                        avatarUrl = item.avatarUrl.ifBlank { cached.avatarUrl },
                        videosCount = item.videosCount.ifBlank { cached.videosCount },
                        rank = item.rank.ifBlank { cached.rank }
                    )
                } else {
                    item
                }
            }
            val toEnrichIndices = withCachedAvatars.indices
                .filter { idx -> withCachedAvatars[idx].avatarUrl.isBlank() }
                .take(4)

            val enrichedList = if (toEnrichIndices.isEmpty()) {
                withCachedAvatars
            } else {
                val enrichedByIdx = toEnrichIndices.map { idx ->
                    async {
                        val item = withCachedAvatars[idx]
                        idx to enrichSinglePerformerResult(item)
                    }
                }.awaitAll().toMap()

                withCachedAvatars.mapIndexed { idx, item -> enrichedByIdx[idx] ?: item }
            }

            PornhubPerformerSearchOutcome(results = enrichedList)
        }
    }

    /**
     * Orders official Pornhub main search-bar autocomplete results (`pornstars`, `models`, `channels`)
     * to match how Pornhub's website search bar presents them: exact matches first, then prefix
     * matches ranked by Pornhub popularity rank (e.g. #8 Mia Khalifa, #15 Mia Malkova, #0 Sweetie Fox),
     * while filtering out unrelated fuzzy channels that don't match the query.
     */
    internal fun orderAutocompletePerformers(
        items: List<PornhubPerformerSearchResult>,
        query: String
    ): List<PornhubPerformerSearchResult> {
        if (items.isEmpty()) return emptyList()
        val normQuery = query.trim().lowercase().replace(Regex("""[^a-z0-9]+"""), "")
        val queryTokens = query.trim().lowercase().split(Regex("""\s+""")).filter { it.length >= 2 }

        val filtered = items.filter { item ->
            if (normQuery.length < 2) return@filter true
            val isChannel = item.profileUrl.contains("/channels/", ignoreCase = true)
            if (!isChannel) return@filter true
            val normName = item.name.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
            val normSlug = item.profileUrl.substringAfterLast('/').lowercase().replace(Regex("""[^a-z0-9]+"""), "")
            normName.contains(normQuery) ||
                normSlug.contains(normQuery) ||
                (queryTokens.isNotEmpty() && queryTokens.all { t -> normName.contains(t) || normSlug.contains(t) })
        }

        if (filtered.size <= 1 || normQuery.isEmpty()) return filtered

        return filtered.mapIndexed { idx, item -> idx to item }
            .sortedWith(
                compareByDescending<Pair<Int, PornhubPerformerSearchResult>> { (_, item) ->
                    val normName = item.name.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
                    val normSlug = item.profileUrl.substringAfterLast('/').lowercase().replace(Regex("""[^a-z0-9]+"""), "")
                    val matchTier = when {
                        normName == normQuery || normSlug == normQuery -> 3000
                        normName.startsWith(normQuery) || normSlug.startsWith(normQuery) -> 2000
                        normName.contains(normQuery) || normSlug.contains(normQuery) -> 1000
                        else -> 500
                    }
                    val rankNum = item.rank.removePrefix("#").toIntOrNull()
                    val isModel = item.profileUrl.contains("/model/", ignoreCase = true)
                    val isPornstar = item.profileUrl.contains("/pornstar/", ignoreCase = true)
                    val isChannel = item.profileUrl.contains("/channels/", ignoreCase = true)
                    val popularityBonus = when {
                        // Top Pornhub models returned with rank 0 (first in models bucket) are #1 trending matches like Sweetie Fox / comatozze
                        isModel && rankNum == null -> 450
                        isPornstar && rankNum != null -> (500 - (rankNum.coerceAtMost(5000) / 12)).coerceAtLeast(80)
                        isChannel && rankNum != null -> (460 - (rankNum.coerceAtMost(5000) / 12)).coerceAtLeast(60)
                        isModel -> 300
                        isPornstar -> 260
                        else -> 120
                    }
                    matchTier + popularityBonus
                }.thenBy { (idx, _) -> idx }
            )
            .map { it.second }
    }

    private suspend fun enrichSinglePerformerResult(item: PornhubPerformerSearchResult): PornhubPerformerSearchResult {
        if (item.profileUrl.isBlank()) return item
        return runCatching {
            val resp = requestHtmlWithUrl(item.profileUrl)
            if (resp.statusCode !in 200..299 || resp.html.isBlank() || isRedirectedToGenericDirectory(resp.finalUrl)) {
                return@runCatching item
            }
            val doc = Jsoup.parse(resp.html, BASE_URL)
            val details = parseProfileDetailsFromDoc(
                doc = doc,
                fallbackName = item.name,
                profileUrl = resp.finalUrl.substringBefore('?')
            )
            val enriched = item.copy(
                name = details.name.ifBlank { item.name },
                profileUrl = details.profileUrl.ifBlank { item.profileUrl },
                avatarUrl = details.avatarUrl.ifBlank { item.avatarUrl },
                badgeType = inferBadgeLabel(details.profileUrl),
                videosCount = item.videosCount.ifBlank { details.videosCount },
                rank = item.rank.ifBlank { details.rank }
            )
            if (enriched.avatarUrl.isNotBlank()) {
                enrichedPerformerCache[item.profileUrl.lowercase()] = enriched
                enrichedPerformerCache[enriched.profileUrl.lowercase()] = enriched
            }
            enriched
        }.getOrDefault(item)
    }

    private suspend fun probeDirectSlugProfiles(
        query: String,
        onSuccess: () -> Unit,
        onError: () -> Unit
    ): List<PornhubPerformerSearchResult> = coroutineScope {
        val hyphenSlug = query.trim()
            .lowercase()
            .replace(Regex("""[^a-z0-9\s-]+"""), "")
            .replace(Regex("""\s+"""), "-")
            .trim('-')
        val compactSlug = query.trim()
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), "")
        if (hyphenSlug.length < 2 && compactSlug.length < 2) return@coroutineScope emptyList()

        val candidateUrls = linkedSetOf<String>().apply {
            if (hyphenSlug.length >= 2) {
                add("$BASE_URL/model/$hyphenSlug")
                add("$BASE_URL/pornstar/$hyphenSlug")
            }
            if (compactSlug.length >= 2 && compactSlug != hyphenSlug) {
                add("$BASE_URL/model/$compactSlug")
                add("$BASE_URL/pornstar/$compactSlug")
            }
        }.toList()

        candidateUrls.map { candidateUrl ->
            async {
                try {
                    val resp = requestHtmlWithUrl(candidateUrl)
                    if (isChallengeOrBlockedHtml(resp.statusCode, resp.html)) {
                        onError()
                        return@async null
                    }
                    if (resp.statusCode !in 200..299 || resp.html.isBlank() || isRedirectedToGenericDirectory(resp.finalUrl)) {
                        onSuccess()
                        return@async null
                    }
                    onSuccess()
                    val doc = Jsoup.parse(resp.html, BASE_URL)
                    val isErrorPage = doc.selectFirst("#errorPage, .errorPage, div.removed") != null ||
                        doc.title().contains("Page Not Found", ignoreCase = true)
                    if (isErrorPage) return@async null

                    if (!verifyProfileIdentityOnPage(doc, resp.finalUrl, query)) {
                        return@async null
                    }
                    val details = parseProfileDetailsFromDoc(
                        doc = doc,
                        fallbackName = query.trim(),
                        profileUrl = resp.finalUrl.substringBefore('?')
                    )
                    val hasProfileEvidence = details.avatarUrl.isNotBlank() ||
                        details.videosCount.isNotBlank() ||
                        parseProfileVideosStrictly(doc).isNotEmpty()
                    if (!hasProfileEvidence) return@async null

                    PornhubPerformerSearchResult(
                        name = details.name,
                        profileUrl = details.profileUrl,
                        avatarUrl = details.avatarUrl,
                        badgeType = inferBadgeLabel(details.profileUrl),
                        videosCount = details.videosCount,
                        rank = details.rank
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Direct slug probe failed ($candidateUrl): ${e.message}")
                    onError()
                    null
                }
            }
        }.awaitAll().filterNotNull()
    }

    internal fun parsePerformerDirectoryFromHtml(
        html: String,
        query: String
    ): List<PornhubPerformerSearchResult> {
        if (html.isBlank()) return emptyList()
        val doc = Jsoup.parse(html, BASE_URL)
        val workingDoc = doc.clone()
        workingDoc.select("header, #header, #headerWrapper, #headerContainer, #headerMenuContainer, nav, footer, script, style").remove()

        val collected = mutableListOf<PornhubPerformerSearchResult>()
        val seenKeys = HashSet<String>()

        fun addPerformerMatch(
            cleanName: String,
            fullUrl: String,
            avatar: String,
            videosCount: String,
            rank: String
        ) {
            if (cleanName.isBlank() || fullUrl.isBlank()) return
            if (isRedirectedToGenericDirectory(fullUrl)) return
            val key = normalizePerformerLookupKey(cleanName, fullUrl)
            if (key.isNotBlank() && seenKeys.add(key)) {
                collected.add(
                    PornhubPerformerSearchResult(
                        name = cleanName,
                        profileUrl = fullUrl,
                        avatarUrl = avatar,
                        badgeType = inferBadgeLabel(fullUrl),
                        videosCount = videosCount,
                        rank = rank
                    )
                )
            }
        }

        val cards = workingDoc.select(
            "ul#pornstarsSearchResult li, ul#pornstarsFilterResult li, ul.pornstarList li, ul.modelList li, " +
                "div.performerCard, li.performerCard, li.modelLi, ul.searchResultPornstars li, li[data-id], " +
                "div.wrap:has(a[href*='/model/']), div.wrap:has(a[href*='/pornstar/'])"
        )
        for (card in cards) {
            val anchor = card.selectFirst(
                "a[href*='/model/'], a[href*='/pornstar/'], a[href*='/channels/'], a[href*='/users/'], a[href*='/user/']"
            ) ?: continue
            val rawHref = anchor.attr("href").trim()
            if (rawHref.isBlank() || rawHref.contains("search?", ignoreCase = true)) continue
            val fullUrl = when {
                rawHref.startsWith("http", ignoreCase = true) -> rawHref
                rawHref.startsWith("/") -> "$BASE_URL$rawHref"
                else -> "$BASE_URL/$rawHref"
            }.substringBefore('?').trimEnd('/')

            val rawName = card.selectFirst(".performerCardName, .title a, span.title, .modelName, .pornStarName, .thumbnail-info-wrapper a")
                ?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: anchor.attr("title").trim().takeIf { it.isNotBlank() }
                ?: card.selectFirst("img")?.attr("alt")?.trim()?.takeIf { it.isNotBlank() }
                ?: anchor.text().trim()
            val cleanName = Parser.unescapeEntities(rawName, false)
                .replace(Regex("""\s+"""), " ")
                .trim()

            val imgEl = card.selectFirst("img")
            val avatar = listOfNotNull(
                imgEl?.attr("data-src"),
                imgEl?.attr("data-thumb_url"),
                imgEl?.attr("data-mediumthumb"),
                imgEl?.attr("src")
            ).map { it.trim() }
                .firstOrNull { it.isNotBlank() && !it.startsWith("data:") && !it.contains("blank.gif") }
                .orEmpty()

            val videosCount = card.selectFirst(".videosNumber, .videoCount, span.videos")
                ?.text()?.trim()
                ?.replace(Regex("""\s+"""), " ")
                .orEmpty()
            val rank = card.selectFirst(".rank_number, .rankNumber, .rank")
                ?.text()?.trim()
                .orEmpty()

            addPerformerMatch(cleanName, fullUrl, avatar, videosCount, rank)
        }

        // Broad anchor fallback inside stripped content in case Model cards use unexpected container wrappers
        val queryNorm = query.trim().lowercase().replace(Regex("""[^a-z0-9]+"""), "")
        if (queryNorm.length >= 2) {
            val allLinks = workingDoc.select("a[href*='/model/'], a[href*='/pornstar/'], a[href*='/channels/'], a[href*='/users/']")
            for (anchor in allLinks) {
                val rawHref = anchor.attr("href").trim()
                if (rawHref.isBlank() || rawHref.contains("search?", ignoreCase = true) || rawHref.contains("view_video.php", ignoreCase = true)) {
                    continue
                }
                val fullUrl = when {
                    rawHref.startsWith("http", ignoreCase = true) -> rawHref
                    rawHref.startsWith("/") -> "$BASE_URL$rawHref"
                    else -> "$BASE_URL/$rawHref"
                }.substringBefore('?').trimEnd('/')
                if (isRedirectedToGenericDirectory(fullUrl)) continue

                val slugPart = fullUrl.substringAfterLast('/').lowercase().replace(Regex("""[^a-z0-9]+"""), "")
                val rawText = anchor.attr("title").trim()
                    .ifEmpty { anchor.text().trim() }
                    .ifEmpty { anchor.selectFirst("img")?.attr("alt")?.trim().orEmpty() }
                val cleanName = Parser.unescapeEntities(rawText, false)
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .ifBlank {
                        fullUrl.substringAfterLast('/')
                            .replace("-", " ")
                            .replace("_", " ")
                            .trim()
                    }
                val nameNorm = cleanName.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
                val matchesQuery = slugPart.contains(queryNorm) ||
                    nameNorm.contains(queryNorm) ||
                    (slugPart.length >= 4 && queryNorm.contains(slugPart))
                if (!matchesQuery) continue

                val imgEl = anchor.selectFirst("img") ?: anchor.parent()?.selectFirst("img")
                val avatar = listOfNotNull(
                    imgEl?.attr("data-src"),
                    imgEl?.attr("data-thumb_url"),
                    imgEl?.attr("data-mediumthumb"),
                    imgEl?.attr("src")
                ).map { it.trim() }
                    .firstOrNull { it.isNotBlank() && !it.startsWith("data:") && !it.contains("blank.gif") }
                    .orEmpty()

                addPerformerMatch(cleanName, fullUrl, avatar, "", "")
            }
        }

        return collected
    }

    internal fun extractPerformersFromVideoSearchHtml(
        html: String,
        query: String
    ): List<PornhubPerformerSearchResult> {
        if (html.isBlank() || query.trim().length < 2) return emptyList()
        val doc = Jsoup.parse(html, BASE_URL)
        val videoItems = parseVideoCardsFromDocument(doc, allowSidebar = false)
        if (videoItems.isEmpty()) return emptyList()

        val normQuery = query.trim().lowercase().replace(Regex("""[^a-z0-9]+"""), "")
        val queryTokens = query.trim().lowercase().split(Regex("""\s+""")).filter { it.length >= 2 }

        data class Tally(
            val result: PornhubPerformerSearchResult,
            var count: Int
        )
        val tallies = LinkedHashMap<String, Tally>()

        for (video in videoItems) {
            for (chip in video.performers) {
                val pUrl = chip.profileUrl?.substringBefore('?')?.trimEnd('/').orEmpty()
                if (pUrl.isBlank() || isRedirectedToGenericDirectory(pUrl)) continue
                val cleanName = chip.name.trim()
                if (cleanName.isBlank() || cleanName.equals("Scene", ignoreCase = true) || cleanName.equals("PornHub", ignoreCase = true)) {
                    continue
                }
                val nameNorm = cleanName.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
                val slugNorm = pUrl.substringAfterLast('/').lowercase().replace(Regex("""[^a-z0-9]+"""), "")
                val matches = (normQuery.length >= 2 && (nameNorm.contains(normQuery) || slugNorm.contains(normQuery))) ||
                    (queryTokens.size >= 2 && queryTokens.all { tok -> cleanName.lowercase().contains(tok) || slugNorm.contains(tok) })
                if (!matches) continue

                val key = normalizePerformerLookupKey(cleanName, pUrl)
                val existing = tallies[key]
                if (existing == null) {
                    tallies[key] = Tally(
                        result = PornhubPerformerSearchResult(
                            name = cleanName,
                            profileUrl = pUrl,
                            avatarUrl = chip.avatarUrl.orEmpty(),
                            badgeType = inferBadgeLabel(pUrl)
                        ),
                        count = 1
                    )
                } else {
                    existing.count += 1
                }
            }
        }

        return tallies.values
            .sortedByDescending { it.count }
            .map { it.result }
    }

    internal fun rankPerformerSearchResults(
        results: List<PornhubPerformerSearchResult>,
        query: String
    ): List<PornhubPerformerSearchResult> {
        val normQuery = query.trim().lowercase().replace(Regex("""[^a-z0-9]+"""), "")
        if (normQuery.isEmpty() || results.size <= 1) return results

        return results.sortedByDescending { item ->
            val normName = item.name.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
            val normSlug = item.profileUrl.substringBefore('?').trimEnd('/').substringAfterLast('/')
                .lowercase().replace(Regex("""[^a-z0-9]+"""), "")

            val matchScore = when {
                normName == normQuery || normSlug == normQuery -> 1000
                normName.startsWith(normQuery) || normSlug.startsWith(normQuery) -> 500
                normName.contains(normQuery) || normSlug.contains(normQuery) -> 220
                else -> 50
            }
            val profileBonus = when {
                item.profileUrl.contains("/model/", ignoreCase = true) -> 70
                item.profileUrl.contains("/pornstar/", ignoreCase = true) -> 65
                item.profileUrl.contains("/channels/", ignoreCase = true) -> 40
                else -> 20
            }
            val avatarBonus = if (item.avatarUrl.isNotBlank()) 30 else 0
            val countBonus = if (item.videosCount.isNotBlank()) 10 else 0

            matchScore + profileBonus + avatarBonus + countBonus
        }
    }

    private suspend fun extractPerformersFromVideoSearch(
        query: String,
        onSuccess: () -> Unit,
        onError: () -> Unit
    ): List<PornhubPerformerSearchResult> {
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val searchUrl = "$BASE_URL/video/search?search=$encoded"
            val resp = requestHtmlWithUrl(searchUrl)
            if (isChallengeOrBlockedHtml(resp.statusCode, resp.html)) {
                onError()
                emptyList()
            } else if (resp.statusCode in 200..299 && resp.html.isNotBlank()) {
                onSuccess()
                extractPerformersFromVideoSearchHtml(resp.html, query)
            } else {
                onError()
                emptyList()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Video search performer extraction failed: ${e.message}")
            onError()
            emptyList()
        }
    }

    private suspend fun fetchPerformerDirectorySearchInternal(
        query: String,
        onSuccess: () -> Unit,
        onError: () -> Unit
    ): List<PornhubPerformerSearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val searchUrls = listOf(
            "$BASE_URL/pornstars/search?search=$encoded",
            "$BASE_URL/pornstars?search=$encoded",
            "$BASE_URL/user/search?username=$encoded"
        )
        val collected = mutableListOf<PornhubPerformerSearchResult>()
        val seenKeys = HashSet<String>()
        val normQuery = query.trim().lowercase().replace(Regex("""[^a-z0-9]+"""), "")

        for (url in searchUrls) {
            try {
                val resp = requestHtmlWithUrl(url)
                if (isChallengeOrBlockedHtml(resp.statusCode, resp.html)) {
                    onError()
                    continue
                }
                if (resp.statusCode !in 200..299 || resp.html.isBlank()) {
                    if (resp.statusCode >= 500) onError()
                    continue
                }
                onSuccess()
                val parsed = parsePerformerDirectoryFromHtml(resp.html, query)
                for (item in parsed) {
                    val key = normalizePerformerLookupKey(item.name, item.profileUrl)
                    if (key.isNotBlank() && seenKeys.add(key)) {
                        collected.add(item)
                    }
                }
                val hasExact = collected.any {
                    normalizePerformerLookupKey(it.name, it.profileUrl) == normQuery ||
                        it.name.lowercase().replace(Regex("""[^a-z0-9]+"""), "") == normQuery
                }
                if (collected.size >= 8 && hasExact) break
            } catch (e: Exception) {
                Log.w(TAG, "Performer directory search failed ($url): ${e.message}")
                onError()
            }
        }
        return collected
    }

    private suspend fun resolvePerformerOfficialUrl(
        name: String,
        hintUrl: String?
    ): String {
        val cleanHint = hintUrl?.trim().orEmpty()
        if (cleanHint.isNotBlank() &&
            !cleanHint.equals(BASE_URL, ignoreCase = true) &&
            !cleanHint.equals("$BASE_URL/", ignoreCase = true) &&
            !cleanHint.contains("view_video.php", ignoreCase = true)
        ) {
            return when {
                cleanHint.startsWith("http://", ignoreCase = true) ||
                    cleanHint.startsWith("https://", ignoreCase = true) -> cleanHint
                cleanHint.startsWith("/") -> "$BASE_URL$cleanHint"
                else -> "$BASE_URL/$cleanHint"
            }.substringBefore('?').trimEnd('/')
        }

        val cleanName = name.trim()
        if (cleanName.isNotBlank() && !cleanName.equals("PornHub", ignoreCase = true)) {
            val suggestions = fetchSearchSuggestions(cleanName)
            // Require exact case-insensitive match or normalized slug match so we never pick a wrong performer
            val targetSlug = cleanName.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
            val exactMatch = suggestions.performers.firstOrNull { (sugName, _) ->
                sugName.equals(cleanName, ignoreCase = true) ||
                    sugName.lowercase().replace(Regex("""[^a-z0-9]+"""), "") == targetSlug
            }
            if (exactMatch != null && exactMatch.second.isNotBlank()) {
                return exactMatch.second.substringBefore('?').trimEnd('/')
            }
        }

        return buildSlugProfileUrl(cleanName.ifBlank { "pornhub" }, "/pornstar/")
    }

    private fun isRedirectedToGenericDirectory(finalUrl: String): Boolean {
        val path = finalUrl.substringBefore('?').trimEnd('/').lowercase()
        return path == BASE_URL.lowercase() ||
            path.endsWith("/pornstars") ||
            path.endsWith("/video") ||
            path.endsWith("/categories") ||
            path.endsWith("/channels") ||
            path.endsWith("/recommended") ||
            path.endsWith("/model") ||
            path.endsWith("/models")
    }

    private fun verifyProfileIdentityOnPage(
        doc: Document,
        finalUrl: String,
        targetName: String
    ): Boolean {
        if (isRedirectedToGenericDirectory(finalUrl)) return false

        val cleanTarget = targetName.trim()
        if (cleanTarget.isBlank() || cleanTarget.equals("PornHub", ignoreCase = true)) return true

        val targetNormalized = cleanTarget.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
        if (targetNormalized.isEmpty()) return true

        // 1. Check URL path slug
        val urlPathLower = finalUrl.substringBefore('?').lowercase()
        val urlNormalized = urlPathLower.substringAfterLast('/').replace(Regex("""[^a-z0-9]+"""), "")
        val parentNormalized = urlPathLower.substringBeforeLast('/').substringAfterLast('/').replace(Regex("""[^a-z0-9]+"""), "")
        if (urlNormalized.contains(targetNormalized) ||
            targetNormalized.contains(urlNormalized.takeIf { it.length >= 3 } ?: "___") ||
            parentNormalized.contains(targetNormalized)
        ) {
            // Also verify it didn't land on a generic "Pornhub Pornstars" directory header
            val h1Text = doc.selectFirst("h1")?.text()?.trim().orEmpty()
            if (h1Text.equals("Pornhub Pornstars", ignoreCase = true) ||
                h1Text.equals("Pornstars", ignoreCase = true) ||
                h1Text.equals("Channels", ignoreCase = true)
            ) {
                return false
            }
            return true
        }

        // 2. Check Profile Header H1 / Title
        val headerName = doc.selectFirst(
            "h1[itemprop=name], .nameSubscribe h1, .headerProfile .title h1, .topProfileHeader h1, .profileUserName a, #channelsProfile .title h1, h1"
        )?.text()?.trim().orEmpty()
        val headerNormalized = headerName.lowercase().replace(Regex("""[^a-z0-9]+"""), "")
        return headerNormalized.contains(targetNormalized) ||
            (headerNormalized.length >= 3 && targetNormalized.contains(headerNormalized))
    }

    private fun parseProfileVideosStrictly(doc: Document): List<PornhubVideoItem> {
        val workingDoc = doc.clone()
        // Strip all global navigation mega-menus, sidebars, ads, and "recommended/related/featured" widgets
        workingDoc.select(
            "header, #header, #headerWrapper, #headerContainer, #headerMenuContainer, nav, footer, aside, " +
                ".hd-rightCol, #hd-rightColVideoPage, #recommendedVideos, .recommendedVideos, " +
                "#relatedVideosCenter, #relatedVideosVPage, .relatedVideos, .adsbytrafficjunky, " +
                ".sniperModeEngaged, .underThumb, #featuredVideos, .moreRecommendedVideos, " +
                ".streamateModels, #PornstarsAlsoLiked, .videosBeingWatched, .pornstarsRecommend"
        ).remove()

        // Test official profile containers in strict sequential order (NOT a union with ul.videos)
        val orderedProfileSelectors = listOf(
            "ul#mostRecentVideosSection li.pcVideoListItem, #mostRecentVideosSection li.pcVideoListItem",
            "ul#pornstarVideoSection li.pcVideoListItem, #pornstarVideoSection li.pcVideoListItem, .pornstarVideosVPage li.pcVideoListItem",
            "ul#claimedMostRecentVideosSection li.pcVideoListItem, #claimedMostRecentVideosSection li.pcVideoListItem",
            "ul#modelMostRecentVideosSection li.pcVideoListItem, #modelMostRecentVideosSection li.pcVideoListItem",
            "ul#uploadedVideosSection li.pcVideoListItem, #uploadedVideosSection li.pcVideoListItem",
            "ul#showAllChanelVideos li.pcVideoListItem, #showAllChanelVideos li.pcVideoListItem, #channelsBody li.pcVideoListItem",
            "ul#moreData li.pcVideoListItem",
            "div.videoUList li.pcVideoListItem, section.videosDP li.pcVideoListItem"
        )

        val results = mutableListOf<PornhubVideoItem>()
        val seenKeys = HashSet<String>()

        for (selector in orderedProfileSelectors) {
            val elements = workingDoc.select(selector)
            if (elements.isNotEmpty()) {
                for (el in elements) {
                    val item = parseSingleVideoElement(el) ?: continue
                    if (seenKeys.add(item.id.lowercase())) {
                        results.add(item)
                    }
                }
                if (results.isNotEmpty()) {
                    return results
                }
            }
        }

        return emptyList()
    }

    private fun attachProfileActorToItems(
        items: List<PornhubVideoItem>,
        actorName: String,
        actorUrl: String,
        actorAvatar: String?
    ): List<PornhubVideoItem> {
        val cleanActor = actorName.trim()
        if (cleanActor.isBlank() || cleanActor.equals("PornHub", ignoreCase = true)) return items
        val profileChip = PornhubPerformerChip(
            name = cleanActor,
            profileUrl = actorUrl,
            avatarUrl = actorAvatar?.takeIf { it.isNotBlank() }
        )
        return items.map { item ->
            val updatedPerformers = if (item.performers.any { it.name.equals(cleanActor, ignoreCase = true) }) {
                // Move the selected profile actor to the first position so Top-Left Actor matches the profile
                val matching = item.performers.first { it.name.equals(cleanActor, ignoreCase = true) }
                val others = item.performers.filterNot { it.name.equals(cleanActor, ignoreCase = true) }
                listOf(matching.copy(profileUrl = matching.profileUrl ?: actorUrl, avatarUrl = matching.avatarUrl ?: actorAvatar)) + others
            } else {
                listOf(profileChip) + item.performers
            }
            item.copy(
                uploaderName = cleanActor,
                uploaderUrl = actorUrl,
                performers = updatedPerformers
            )
        }
    }

    private fun filterSearchItemsForActorRelevance(
        items: List<PornhubVideoItem>,
        actorName: String
    ): List<PornhubVideoItem> {
        val cleanName = actorName.trim().lowercase()
        if (cleanName.isBlank()) return items
        val tokens = cleanName.split(Regex("""\s+""")).filter { it.length >= 2 }
        if (tokens.isEmpty()) return items
        val compactSlug = cleanName.replace(Regex("""[^a-z0-9]+"""), "")

        val matched = items.filter { item ->
            val haystack = buildString {
                append(item.title.lowercase()).append(' ')
                append(item.uploaderName.lowercase()).append(' ')
                append(item.uploaderUrl.orEmpty().lowercase()).append(' ')
                item.performers.forEach { p ->
                    append(p.name.lowercase()).append(' ')
                    append(p.profileUrl.orEmpty().lowercase()).append(' ')
                }
            }
            val compactHaystack = haystack.replace(Regex("""[^a-z0-9]+"""), "")
            haystack.contains(cleanName) ||
                (compactSlug.length >= 4 && compactHaystack.contains(compactSlug)) ||
                (tokens.size >= 2 && tokens.all { token -> haystack.contains(token) })
        }

        return if (matched.isNotEmpty()) matched else items
    }

    internal fun buildProfileVideoCandidateUrls(
        cleanBase: String,
        profileName: String,
        sort: PornhubProfileSort,
        page: Int
    ): List<String> {
        val normalizedBase = cleanBase
            .trim()
            .substringBefore('?')
            .replace(Regex("""/videos(/upload|/public)?$""", RegexOption.IGNORE_CASE), "")
            .trimEnd('/')
        val lowerBase = normalizedBase.lowercase()
        val slug = profileName.trim().lowercase()
            .replace(Regex("""[^a-z0-9\s-]"""), "")
            .replace(Regex("""\s+"""), "-")
            .trim('-')

        // Always prioritize the dedicated /videos listing with explicit ?o=<orderParam>
        // (including o=mr for Most Recent) because root profile overview pages often show
        // featured/popular highlights instead of strict chronological or chosen sort order.
        val baseCandidates = buildList {
            when {
                lowerBase.contains("/pornstar/") -> {
                    add("$normalizedBase/videos")
                    add(normalizedBase)
                    add("$normalizedBase/videos/upload")
                    if (slug.isNotEmpty()) {
                        add("$BASE_URL/model/$slug/videos")
                        add("$BASE_URL/model/$slug")
                        add("$BASE_URL/channels/$slug/videos")
                    }
                }
                lowerBase.contains("/model/") -> {
                    add("$normalizedBase/videos")
                    add(normalizedBase)
                    add("$normalizedBase/videos/upload")
                    if (slug.isNotEmpty()) {
                        add("$BASE_URL/pornstar/$slug/videos")
                        add("$BASE_URL/pornstar/$slug")
                    }
                }
                lowerBase.contains("/channels/") -> {
                    add("$normalizedBase/videos")
                    add(normalizedBase)
                }
                lowerBase.contains("/user/") || lowerBase.contains("/users/") -> {
                    add("$normalizedBase/videos/public")
                    add("$normalizedBase/videos")
                    add(normalizedBase)
                }
                else -> {
                    add("$normalizedBase/videos")
                    add(normalizedBase)
                    if (slug.isNotEmpty()) {
                        add("$BASE_URL/pornstar/$slug/videos")
                        add("$BASE_URL/pornstar/$slug")
                        add("$BASE_URL/model/$slug/videos")
                        add("$BASE_URL/model/$slug")
                        add("$BASE_URL/channels/$slug/videos")
                    }
                }
            }
        }.distinct()

        val queryParams = buildList {
            add("o=${sort.orderParam}")
            if (page > 1) {
                add("page=$page")
            }
        }
        val queryString = queryParams.joinToString("&")
        return baseCandidates.map { candidate -> "$candidate?$queryString" }
    }

    suspend fun fetchProfileVideos(
        profileName: String,
        profileUrl: String?,
        sort: PornhubProfileSort = PornhubProfileSort.MOST_RECENT,
        page: Int = 1
    ): PornhubFeedPage = withContext(Dispatchers.IO) {
        val resolvedBase = resolvePerformerOfficialUrl(profileName, profileUrl)
        val cleanBase = resolvedBase
            .replace(Regex("""/videos(/upload|/public)?$""", RegexOption.IGNORE_CASE), "")
            .trimEnd('/')

        val candidateUrls = buildProfileVideoCandidateUrls(
            cleanBase = cleanBase,
            profileName = profileName,
            sort = sort,
            page = page
        )

        var extractedProfileDetails: PornhubProfileDetails? = null
        var bestResult: PornhubFeedPage? = null

        for (fullUrl in candidateUrls) {
            try {
                val pageResp = requestHtmlWithUrl(fullUrl)
                if (pageResp.html.isBlank()) continue

                // Reject immediately if Pornhub redirected to generic /pornstars or /video directory
                if (isRedirectedToGenericDirectory(pageResp.finalUrl)) {
                    continue
                }

                val doc = Jsoup.parse(pageResp.html, BASE_URL)

                // Check if Pornhub returned a 404 / error page
                val isErrorPage = doc.selectFirst("#errorPage, .errorPage, div.removed") != null ||
                    doc.title().contains("Page Not Found", ignoreCase = true)
                if (isErrorPage) continue

                // Verify that the page actually belongs to the requested actor/creator
                if (!verifyProfileIdentityOnPage(doc, pageResp.finalUrl, profileName)) {
                    continue
                }

                val parsedDetails = parseProfileDetailsFromDoc(
                    doc = doc,
                    fallbackName = profileName,
                    profileUrl = pageResp.finalUrl.substringBefore('?')
                )
                if (extractedProfileDetails == null ||
                    (extractedProfileDetails.avatarUrl.isBlank() && parsedDetails.avatarUrl.isNotBlank())
                ) {
                    extractedProfileDetails = parsedDetails
                }

                // Strictly parse ONLY dedicated profile video containers (excluding recommended/header widgets)
                val rawItems = parseProfileVideosStrictly(doc)
                if (rawItems.isNotEmpty()) {
                    val effectiveName = extractedProfileDetails?.name ?: profileName
                    val effectiveUrl = extractedProfileDetails?.profileUrl ?: cleanBase
                    val effectiveAvatar = extractedProfileDetails?.avatarUrl
                    val enrichedItems = attachProfileActorToItems(
                        items = rawItems,
                        actorName = effectiveName,
                        actorUrl = effectiveUrl,
                        actorAvatar = effectiveAvatar
                    )
                    val hasNext = doc.selectFirst("li.page_next a, a.orangeButton[rel=next], link[rel=next]") != null ||
                        enrichedItems.size >= 16

                    val pageRes = PornhubFeedPage(
                        items = enrichedItems,
                        hasNextPage = hasNext,
                        pageTitle = effectiveName,
                        profileDetails = extractedProfileDetails
                    )
                    val hasExplicitVerifiedUrl = !profileUrl.isNullOrBlank() &&
                        (profileUrl.contains("/pornstar/", ignoreCase = true) ||
                            profileUrl.contains("/model/", ignoreCase = true) ||
                            profileUrl.contains("/channels/", ignoreCase = true) ||
                            profileUrl.contains("/users/", ignoreCase = true))
                    if (enrichedItems.size >= 6 || hasExplicitVerifiedUrl) {
                        return@withContext pageRes
                    }
                    if (bestResult == null || enrichedItems.size > bestResult.items.size) {
                        bestResult = pageRes
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Profile candidate failed ($fullUrl): ${e.message}")
            }
        }

        if (bestResult != null && bestResult.items.isNotEmpty()) {
            return@withContext bestResult.copy(
                profileDetails = bestResult.profileDetails ?: extractedProfileDetails
            )
        }

        // Smart Relevance-Filtered Fallback: if actor has no dedicated profile container,
        // search their scenes and strictly filter by actor relevance so unrelated videos are excluded.
        val cleanSearchName = (extractedProfileDetails?.name ?: profileName).trim().takeIf {
            it.isNotBlank() && !it.equals("PornHub", ignoreCase = true)
        }
        if (cleanSearchName != null) {
            val fallbackSearch = searchProfileFallbackVideos(
                query = cleanSearchName,
                orderParam = sort.orderParam,
                page = page
            )
            val relevantItems = filterSearchItemsForActorRelevance(
                items = fallbackSearch.items,
                actorName = cleanSearchName
            )
            val fallbackAvatar = extractedProfileDetails?.avatarUrl
                ?.takeIf { it.isNotBlank() }
                ?: relevantItems.firstOrNull()?.coverUrl.orEmpty()

            val fallbackProfile = extractedProfileDetails?.copy(
                avatarUrl = extractedProfileDetails.avatarUrl.ifBlank { fallbackAvatar }
            ) ?: PornhubProfileDetails(
                name = cleanSearchName,
                handleOrType = inferAccountTypeFromUrl(cleanBase),
                profileUrl = cleanBase,
                avatarUrl = fallbackAvatar,
                videosCount = if (relevantItems.isNotEmpty()) "${relevantItems.size}+" else ""
            )

            val attachedItems = attachProfileActorToItems(
                items = relevantItems,
                actorName = fallbackProfile.name,
                actorUrl = fallbackProfile.profileUrl,
                actorAvatar = fallbackProfile.avatarUrl
            )

            return@withContext fallbackSearch.copy(
                items = attachedItems,
                pageTitle = fallbackProfile.name,
                profileDetails = fallbackProfile
            )
        }

        PornhubFeedPage(
            items = emptyList(),
            hasNextPage = false,
            pageTitle = profileName,
            profileDetails = extractedProfileDetails
        )
    }

    private fun inferAccountTypeFromUrl(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("/channels/") -> "CHANNEL"
            lower.contains("/model/") -> "MODEL"
            lower.contains("/pornstar/") -> "PORNSTAR"
            lower.contains("/user") -> "USER"
            else -> "CREATOR"
        }
    }

    private fun parseProfileDetailsFromDoc(
        doc: Document,
        fallbackName: String,
        profileUrl: String
    ): PornhubProfileDetails {
        val rawHeaderName = doc.selectFirst(
            "h1[itemprop=name], .nameSubscribe h1, .headerProfile .title h1, .topProfileHeader h1, .profileUserName a, #channelsProfile .title h1"
        )?.text()?.trim().orEmpty()

        val cleanName = rawHeaderName
            .replace(Regex("""\s*Videos$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^Pornstar\s+""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { fallbackName.trim().ifBlank { "Creator" } }

        val avatarEl = doc.selectFirst(
            "img#getAvatar, .thumbImage img, .avatarWrapper img, .profileHeader img[itemprop=image], .SubHeaderLeft img, #channelsProfile img.avatar, .userAvatar img"
        )
        val rawAvatar = listOfNotNull(
            avatarEl?.attr("data-src"),
            avatarEl?.attr("src"),
            doc.selectFirst("meta[property=og:image]")?.attr("content")
        ).map { it.trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("data:") && !it.contains("blank.gif") }
            .orEmpty()

        val coverEl = doc.selectFirst(
            "img#coverPictureDefault, .coverImage img, .bannerImage img, #channelsProfile .cover img"
        )
        val rawCover = listOfNotNull(
            coverEl?.attr("data-src"),
            coverEl?.attr("src")
        ).map { it.trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("data:") && !it.contains("blank.gif") }
            .orEmpty()

        var rank = ""
        var views = ""
        var subscribers = ""
        var videosCount = ""

        val infoBoxes = doc.select(".infoBoxes .infoBox, .rankingInfo .infoBox, .statsNode .infoBox, .infoPiece, .pstarInfo .infoBox")
        for (box in infoBoxes) {
            val boxText = box.text().trim()
            val valueText = box.selectFirst(".big, .number, var, span.value")?.text()?.trim()
                ?: boxText.replace(Regex("""[A-Za-z\s:]+"""), "").trim()
            if (valueText.isBlank()) continue
            when {
                boxText.contains("Rank", ignoreCase = true) && rank.isBlank() -> rank = valueText
                boxText.contains("View", ignoreCase = true) && views.isBlank() -> views = valueText
                (boxText.contains("Subscriber", ignoreCase = true) || boxText.contains("Sub", ignoreCase = true)) && subscribers.isBlank() -> subscribers = valueText
                boxText.contains("Video", ignoreCase = true) && videosCount.isBlank() -> videosCount = valueText
            }
        }

        val bio = doc.selectFirst(".bio, .aboutMeSection, .text.bio, [itemprop=description], #channelsProfile .description")
            ?.text()
            ?.replace(Regex("""^Bio:?\s*""", RegexOption.IGNORE_CASE), "")
            ?.trim()
            .orEmpty()

        return PornhubProfileDetails(
            name = Parser.unescapeEntities(cleanName, false),
            handleOrType = inferAccountTypeFromUrl(profileUrl),
            profileUrl = profileUrl,
            avatarUrl = rawAvatar,
            coverUrl = rawCover,
            rank = rank,
            views = views,
            subscribers = subscribers,
            videosCount = videosCount,
            bio = bio
        )
    }

    internal fun buildWebsiteFeedUrl(
        sort: PornhubFeedSort,
        timeFilter: PornhubFeedTimeFilter,
        page: Int,
        searchQuery: String = ""
    ): String {
        val safePage = page.coerceAtLeast(1)
        val trimmedQuery = searchQuery.trim()
        if (trimmedQuery.isNotEmpty()) {
            val encoded = URLEncoder.encode(trimmedQuery, "UTF-8")
            val params = buildList {
                add("search=$encoded")
                sort.searchOrderParam?.let { add("o=$it") }
                if (sort.supportsTimeFilter) {
                    add("t=${timeFilter.paramValue}")
                }
                if (safePage > 1) {
                    add("page=$safePage")
                }
            }
            return "$BASE_URL/video/search?${params.joinToString("&")}"
        }

        val params = buildList {
            sort.orderParam?.let { add("o=$it") }
            if (sort.supportsTimeFilter) {
                add("t=${timeFilter.paramValue}")
            }
            if (safePage > 1) {
                add("page=$safePage")
            }
        }
        return if (params.isEmpty()) {
            "$BASE_URL${sort.path}"
        } else {
            "$BASE_URL${sort.path}?${params.joinToString("&")}"
        }
    }

    /**
     * Fetches Pornhub's live website main video feed (or live site search) preserving the exact
     * server-side ordering, session-cookie recommendation algorithm, and pagination returned by pornhub.com.
     */
    suspend fun fetchMainWebsiteFeed(
        sort: PornhubFeedSort = PornhubFeedSort.RECOMMENDED,
        timeFilter: PornhubFeedTimeFilter = PornhubFeedTimeFilter.WEEKLY,
        page: Int = 1,
        searchQuery: String = ""
    ): PornhubFeedPage = withContext(Dispatchers.IO) {
        val safePage = page.coerceAtLeast(1)
        val trimmedQuery = searchQuery.trim()
        val isSearch = trimmedQuery.isNotEmpty()
        val primaryUrl = buildWebsiteFeedUrl(
            sort = sort,
            timeFilter = timeFilter,
            page = safePage,
            searchQuery = trimmedQuery
        )

        val primaryPage = fetchAndParseWebsiteFeedUrl(
            url = primaryUrl,
            page = safePage,
            isRecommendedFeed = !isSearch && sort == PornhubFeedSort.RECOMMENDED,
            isSearchFeed = isSearch
        )

        if (primaryPage.items.isNotEmpty()) {
            return@withContext primaryPage
        }

        // On a cold cookie session or if /recommended redirects/returns empty, fall back seamlessly
        // to Pornhub's main /video feed so the user always sees Pornhub's real website feed.
        if (!isSearch && sort == PornhubFeedSort.RECOMMENDED) {
            val fallbackUrl = buildWebsiteFeedUrl(
                sort = PornhubFeedSort.FEATURED_RECENTLY,
                timeFilter = timeFilter,
                page = safePage
            )
            val fallbackPage = fetchAndParseWebsiteFeedUrl(
                url = fallbackUrl,
                page = safePage,
                isRecommendedFeed = false,
                isSearchFeed = false
            )
            if (fallbackPage.items.isNotEmpty()) {
                return@withContext fallbackPage
            }
        }

        primaryPage
    }

    private suspend fun fetchAndParseWebsiteFeedUrl(
        url: String,
        page: Int,
        isRecommendedFeed: Boolean,
        isSearchFeed: Boolean
    ): PornhubFeedPage {
        val pageResp = requestHtmlWithUrl(url)
        if (isChallengeOrBlockedHtml(pageResp.statusCode, pageResp.html)) {
            throw Exception("Pornhub temporarily limited this request (HTTP ${pageResp.statusCode}). Tap Retry to try again.")
        }
        if (pageResp.html.isBlank()) {
            throw Exception("Empty response from Pornhub")
        }

        val doc = Jsoup.parse(pageResp.html, BASE_URL)
        val items = parseWebsiteFeedCardsFromDocument(
            doc = doc,
            isRecommendedFeed = isRecommendedFeed,
            isSearchFeed = isSearchFeed
        )

        val nextPageNum = page + 1
        val hasExplicitNextLink = doc.selectFirst(
            "li.page_next:not(.disabled) a, " +
                "a.orangeButton[rel=next], " +
                "link[rel=next], " +
                "li.page_number a[href*='page=$nextPageNum'], " +
                ".pagination3 li.page_next a"
        ) != null
        val hasDisabledNext = doc.selectFirst("li.page_next.disabled") != null && !hasExplicitNextLink
        val hasNext = when {
            items.isEmpty() -> false
            hasExplicitNextLink -> true
            hasDisabledNext -> false
            else -> items.size >= 12
        }

        val headerTitle = doc.selectFirst("h1.searchPageTitle, .sectionTitle h1, .headerTitle h1")
            ?.text()
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        return PornhubFeedPage(
            items = items,
            hasNextPage = hasNext,
            pageTitle = headerTitle
        )
    }

    private fun parseWebsiteFeedCardsFromDocument(
        doc: Document,
        isRecommendedFeed: Boolean,
        isSearchFeed: Boolean
    ): List<PornhubVideoItem> {
        val workingDoc = doc.clone()
        // Always remove global chrome, navigation menus, sidebars, and ad blocks
        workingDoc.select(
            "header, #header, #headerWrapper, #headerContainer, #headerMenuContainer, nav, footer, aside, " +
                ".hd-rightCol, #hd-rightColVideoPage, .adsbytrafficjunky, .sniperModeEngaged, " +
                ".videoblock_ad, li.alpha, li[data-ad-id], .streamateModels, .underThumb, .js-pop.ad-link"
        ).remove()

        // Strip cross-promo / secondary widgets that shouldn't pollute sorted feeds or search results
        if (!isRecommendedFeed) {
            workingDoc.select(
                ".videosBeingWatched, #beingWatched, #recommendedVideos, .recommendedVideos, " +
                    "#relatedVideosCenter, #relatedVideosVPage, .relatedVideos"
            ).remove()
        } else {
            workingDoc.select(".videosBeingWatched, #beingWatched").remove()
        }

        val orderedSelectors = when {
            isSearchFeed -> listOf(
                "ul#videoSearchResult li.pcVideoListItem",
                "ul.videos.search-video-thumbs li.pcVideoListItem",
                "ul#videoCategory li.pcVideoListItem",
                "li.pcVideoListItem[data-video-vkey], li.videoblock[data-video-vkey], div.videoblock[data-video-vkey]"
            )
            isRecommendedFeed -> listOf(
                "ul#recommendedVideos li.pcVideoListItem",
                "ul#singleFeedSection li.pcVideoListItem",
                "ul#hotVideosSection li.pcVideoListItem",
                "ul#videoCategory li.pcVideoListItem",
                "ul.videos li.pcVideoListItem[data-video-vkey]",
                "li.pcVideoListItem[data-video-vkey], li.videoblock[data-video-vkey], div.videoblock[data-video-vkey]"
            )
            else -> listOf(
                "ul#videoCategory li.pcVideoListItem",
                "ul#hotVideosSection li.pcVideoListItem",
                "ul#mostRecentVideosSection li.pcVideoListItem",
                "ul#singleFeedSection li.pcVideoListItem",
                "ul.videos.search-video-thumbs li.pcVideoListItem",
                "ul.videos li.pcVideoListItem[data-video-vkey]",
                "li.pcVideoListItem[data-video-vkey], li.videoblock[data-video-vkey], div.videoblock[data-video-vkey]"
            )
        }

        val results = mutableListOf<PornhubVideoItem>()
        val seenKeys = HashSet<String>()

        for (selector in orderedSelectors) {
            val elements = workingDoc.select(selector)
            if (elements.isEmpty()) continue
            for (el in elements) {
                val item = parseSingleVideoElement(el) ?: continue
                if (seenKeys.add(item.id.lowercase())) {
                    results.add(item)
                }
            }
            if (results.size >= 8) {
                return results
            }
        }

        return results
    }

    private suspend fun fetchAndParseVideoListing(
        url: String
    ): PornhubFeedPage {
        val html = requestHtml(url)
        if (html.isBlank()) {
            throw Exception("Empty response from Pornhub")
        }
        val doc = Jsoup.parse(html, BASE_URL)
        val items = parseVideoCardsFromDocument(doc, allowSidebar = false)
        val hasNext = doc.selectFirst("li.page_next a, a.orangeButton[rel=next], link[rel=next]") != null ||
            items.size >= 20
        val headerTitle = doc.selectFirst("h1.searchPageTitle, .sectionTitle h1, .headerTitle h1, .profileUserName a")
            ?.text()
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        return PornhubFeedPage(
            items = items,
            hasNextPage = hasNext,
            pageTitle = headerTitle
        )
    }

    private suspend fun requestHtml(url: String): String {
        return requestHtmlWithUrl(url).html
    }

    private suspend fun requestHtmlWithUrl(url: String): HtmlPageResponse {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", "$BASE_URL/")
            .header("Cookie", buildCookieHeaderForUrl(url))
            .build()

        val res = NetworkClient.okHttpClient.newCall(req).await()
        val finalUrl = res.request.url.toString()
        val statusCode = res.code
        val body = res.body?.string().orEmpty()
        res.close()
        return HtmlPageResponse(html = body, finalUrl = finalUrl, statusCode = statusCode)
    }

    private fun parseVideoCardsFromDocument(
        doc: Document,
        allowSidebar: Boolean = false
    ): List<PornhubVideoItem> {
        val workingDoc = doc.clone()
        workingDoc.select("header, #header, #headerWrapper, #headerContainer, #headerMenuContainer, nav, footer").remove()
        if (!allowSidebar) {
            workingDoc.select(
                "aside, .hd-rightCol, #hd-rightColVideoPage, .adsbytrafficjunky, .sniperModeEngaged, " +
                    ".videosBeingWatched, #recommendedVideos, .recommendedVideos"
            ).remove()
        }

        val orderedFeedSelectors = listOf(
            "ul#videoSearchResult li.pcVideoListItem",
            "ul.videos.search-video-thumbs li.pcVideoListItem",
            "ul#videoCategory li.pcVideoListItem",
            "ul#mostRecentVideosSection li.pcVideoListItem",
            "li.pcVideoListItem[data-video-vkey], li.videoblock[data-video-vkey], div.videoblock[data-video-vkey]"
        )

        val results = mutableListOf<PornhubVideoItem>()
        val seenKeys = HashSet<String>()

        for (selector in orderedFeedSelectors) {
            val elements = workingDoc.select(selector)
            if (elements.isNotEmpty()) {
                for (el in elements) {
                    val item = parseSingleVideoElement(el) ?: continue
                    val keyLower = item.id.lowercase()
                    if (seenKeys.add(keyLower)) {
                        results.add(item)
                    }
                }
                if (results.size >= 8) {
                    return results
                }
            }
        }

        return results
    }

    private fun parseSingleVideoElement(el: Element): PornhubVideoItem? {
        // Skip spicevids / paid advertisement blocks
        if (el.hasClass("adsbytrafficjunky") ||
            el.hasClass("sniperModeEngaged") ||
            el.selectFirst("a[href*='spicevids']") != null
        ) {
            return null
        }

        val linkEl = el.selectFirst("a[href*='view_video.php?viewkey=']")
            ?: el.selectFirst(".phimage a[href], span.title a[href]")
            ?: return null

        val rawHref = linkEl.attr("href").trim()
        val vkey = el.attr("data-video-vkey").trim()
            .ifEmpty { el.attr("_vkey").trim() }
            .ifEmpty { el.attr("vkey").trim() }
            .ifEmpty { extractViewKey(rawHref).orEmpty() }
        if (vkey.isBlank()) return null

        val fullVideoUrl = if (rawHref.startsWith("http", ignoreCase = true)) {
            rawHref
        } else {
            "$BASE_URL/view_video.php?viewkey=$vkey"
        }

        val imgEl = el.selectFirst("img")
        val rawTitle = el.selectFirst("span.title a")?.attr("title")?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: el.selectFirst("span.title a")?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: linkEl.attr("title").trim().takeIf { it.isNotBlank() }
            ?: imgEl?.attr("alt")?.trim()?.takeIf { it.isNotBlank() }
            ?: imgEl?.attr("title")?.trim()?.takeIf { it.isNotBlank() }
            ?: return null

        val cleanTitle = Parser.unescapeEntities(rawTitle, false).trim()
        if (cleanTitle.isBlank()) return null

        val highResCandidates = listOfNotNull(
            imgEl?.attr("data-highresthumb"),
            imgEl?.attr("data-poster"),
            imgEl?.attr("data-image"),
            imgEl?.attr("data-thumb_url"),
            imgEl?.attr("data-bkg"),
            imgEl?.attr("data-src"),
            imgEl?.attr("src")
        ).map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("data:") && !it.contains("blank.gif") }

        val mediumResCandidates = listOfNotNull(
            imgEl?.attr("data-mediumthumb")
        ).map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("data:") && !it.contains("blank.gif") }

        val rawBestCover = (highResCandidates + mediumResCandidates).firstOrNull().orEmpty()
        if (rawBestCover.isBlank()) return null

        val upgradedCover = upgradeThumbnailToHighRes(rawBestCover)
        val primaryCover = upgradedCover.ifBlank { rawBestCover }
        val backupCover = when {
            rawBestCover != primaryCover -> rawBestCover
            else -> (mediumResCandidates + highResCandidates).firstOrNull { it != primaryCover }
        }

        fun findScopedMediabookAttr(attrName: String): String? {
            for (node in el.select("[$attrName]")) {
                val rawVal = node.attr(attrName).trim()
                if (rawVal.isBlank()) continue
                val ownerVkey = generateSequence(node) { if (it == el) null else it.parent() }
                    .mapNotNull { anc ->
                        anc.attr("data-video-vkey").trim()
                            .ifEmpty { anc.attr("_vkey").trim() }
                            .ifEmpty { anc.attr("vkey").trim() }
                            .ifEmpty {
                                if (anc.tagName().equals("a", ignoreCase = true)) {
                                    extractViewKey(anc.attr("href")).orEmpty()
                                } else ""
                            }
                            .takeIf { it.isNotEmpty() }
                    }
                    .firstOrNull()
                if (ownerVkey == null || ownerVkey.equals(vkey, ignoreCase = true)) {
                    return rawVal
                }
            }
            return null
        }

        val previewVideoUrl = listOfNotNull(
            imgEl?.attr("data-mediabook"),
            linkEl.attr("data-mediabook"),
            el.attr("data-mediabook"),
            findScopedMediabookAttr("data-mediabook"),
            findScopedMediabookAttr("data-mediabook-src"),
            imgEl?.attr("data-preview"),
            imgEl?.attr("data-trailer"),
            imgEl?.attr("data-video-preview"),
            findScopedMediabookAttr("data-preview")
        ).map { raw ->
            val trimmed = raw.replace("\\/", "/").trim()
            if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        }.firstOrNull {
            it.isNotBlank() &&
                (it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)) &&
                !it.contains("view_video.php", ignoreCase = true)
        }

        rememberPreviewUrl(vkey, previewVideoUrl)

        val duration = el.selectFirst("var.duration, .marker-overlays var.duration, span.duration")
            ?.text()
            ?.trim()
            .orEmpty()

        val views = el.selectFirst("span.views var, .views var, span.views")
            ?.text()
            ?.replace("views", "", ignoreCase = true)
            ?.trim()
            .orEmpty()

        val rating = el.selectFirst(".rating-container .value, div.value")
            ?.text()
            ?.trim()
            ?.let { if (it.isNotEmpty() && !it.endsWith("%")) "$it%" else it }
            .orEmpty()

        val uploadDateText = el.selectFirst("var.added, .added")
            ?.text()
            ?.trim()
            .orEmpty()

        val (parsedMillis, formattedCardDate) = formatRawPornhubDate(uploadDateText)

        // Extract all non-blank performer / uploader links inside the card, prioritizing /pornstar/ and /model/ over /channels/
        val pornstarLinks = el.select("a[href*='/pornstar/'], a[href*='/model/']")
        val uploaderLinks = el.select(".usernameWrap a, .usernameBadgesWrapper a, a.usernameLink, a[href*='/channels/'], a[href*='/user/'], a[href*='/users/']")

        val performerChips = mutableListOf<PornhubPerformerChip>()
        for (aEl in (pornstarLinks + uploaderLinks)) {
            val href = aEl.attr("href").trim()
            if (href.isBlank() || href.contains("view_video.php", ignoreCase = true)) continue
            val text = aEl.text().trim()
                .ifEmpty { aEl.attr("title").trim() }
            if (text.isBlank()) continue
            val fullUrl = if (href.startsWith("http", ignoreCase = true)) href else "$BASE_URL$href"
            if (performerChips.none { it.name.equals(text, ignoreCase = true) }) {
                performerChips.add(
                    PornhubPerformerChip(
                        name = Parser.unescapeEntities(text, false),
                        profileUrl = fullUrl
                    )
                )
            }
        }

        val primaryUploader = performerChips.firstOrNull()
        val uploaderName = primaryUploader?.name ?: "Scene"
        val uploaderHref = primaryUploader?.profileUrl

        return PornhubVideoItem(
            id = vkey,
            title = cleanTitle,
            videoUrl = fullVideoUrl,
            coverUrl = primaryCover,
            fallbackCoverUrl = backupCover,
            previewVideoUrl = previewVideoUrl,
            duration = duration,
            views = views,
            rating = rating,
            uploadDateText = uploadDateText,
            uploadDateMillis = parsedMillis,
            formattedDate = formattedCardDate,
            studioName = "PornHub",
            uploaderName = uploaderName,
            uploaderUrl = uploaderHref,
            performers = performerChips,
            isMetadataEnriched = false
        )
    }

    private val PH_TRANSFORM_TOKEN_REGEX = Regex("""\((?:m|mh)=[^/)]+\)""", RegexOption.IGNORE_CASE)
    private val PH_SMALL_DIM_PATH_REGEX = Regex("""/(?:160x120|240x180|320x180|320x240|420x236|460x260|480x270|534x300|640x360|medium|small)/""", RegexOption.IGNORE_CASE)

    /**
     * Upgrades compressed Pornhub CDN (`phncdn.com`) listing thumbnail URLs (which typically carry
     * low-res resize directives such as `(m=eaf8Ggaaaa)(mh=...)` or `/240x180/`) to their full-resolution
     * original poster URLs. Non-phncdn URLs are returned unchanged.
     */
    fun upgradeThumbnailToHighRes(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        val normalized = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            else -> trimmed
        }
        if (!normalized.contains("phncdn.com", ignoreCase = true)) {
            return normalized
        }

        val queryIdx = normalized.indexOf('?')
        val pathPart = if (queryIdx >= 0) normalized.substring(0, queryIdx) else normalized
        val queryPart = if (queryIdx >= 0) normalized.substring(queryIdx) else ""

        var upgradedPath = PH_TRANSFORM_TOKEN_REGEX.replace(pathPart, "")
        upgradedPath = PH_SMALL_DIM_PATH_REGEX.replace(upgradedPath, "/original/")
        // Collapse any accidental double slashes after the scheme (`https://`)
        val schemeIdx = upgradedPath.indexOf("://")
        if (schemeIdx >= 0) {
            val scheme = upgradedPath.substring(0, schemeIdx + 3)
            val rest = upgradedPath.substring(schemeIdx + 3).replace(Regex("""/{2,}"""), "/")
            upgradedPath = scheme + rest
        }
        return upgradedPath + queryPart
    }

    /**
     * Resolves a fresh, non-expired cover image URL pair (high-res primary and fallback)
     * for a Pornhub scene using its viewkey or page URL.
     */
    suspend fun fetchFreshCoverUrls(viewKeyOrUrl: String): Pair<String, String?>? = withContext(Dispatchers.IO) {
        val trimmed = viewKeyOrUrl.trim()
        if (trimmed.isEmpty()) return@withContext null
        val vk = extractViewKey(trimmed) ?: trimmed.removePrefix("ph_").removePrefix("PH_")
        val pageUrl = if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            trimmed
        } else {
            "$BASE_URL/view_video.php?viewkey=$vk"
        }
        try {
            val html = NetworkClient.getHtml(pageUrl)
            if (html.isEmpty()) return@withContext null

            // 1. Fast Regex attempt for og:image or twitter:image
            var rawCover = Regex("""<meta\s+property=["']og:image["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.trim()
                ?: Regex("""<meta\s+name=["']twitter:image["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)?.trim()

            // 2. Jsoup fallback
            if (rawCover.isNullOrBlank()) {
                val doc = Jsoup.parse(html, pageUrl)
                rawCover = doc.selectFirst("meta[property=og:image], meta[name=twitter:image]")?.attr("content")?.trim()
                if (rawCover.isNullOrBlank()) {
                    rawCover = doc.selectFirst("link[rel=image_src]")?.attr("href")?.trim()
                }
                if (rawCover.isNullOrBlank()) {
                    rawCover = doc.selectFirst("img.poster, .phimage img, #player img")?.attr("src")?.trim()
                }
            }

            // 3. Fallback from flashvars
            if (rawCover.isNullOrBlank()) {
                rawCover = Regex("""image_url["']?\s*[:=]\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)?.replace("\\/", "/")?.trim()
            }

            val cleanRaw = rawCover?.takeIf {
                it.isNotBlank() &&
                    (it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) || it.startsWith("//"))
            }?.let { if (it.startsWith("//")) "https:$it" else it } ?: return@withContext null

            val upgraded = upgradeThumbnailToHighRes(cleanRaw).ifBlank { cleanRaw }
            val fallback = if (upgraded != cleanRaw) cleanRaw else null
            Pair(upgraded, fallback)
        } catch (e: Exception) {
            Log.w(TAG, "Error fetching fresh Pornhub cover for $trimmed: ${e.message}")
            null
        }
    }
}


