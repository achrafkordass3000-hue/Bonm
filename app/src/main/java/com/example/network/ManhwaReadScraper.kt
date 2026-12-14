package com.example.network

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.http.SslError
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.example.util.BoundedTtlCache
import com.example.util.CentralCacheRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Exact sort orders matching https://manhwaread.com/ `sortby` & `order` query parameters.
 */
enum class ManhwaSortOrder(
    val apiValue: String,
    val orderValue: String,
    val displayName: String
) {
    LATEST_RELEASE("release", "desc", "Latest Releases"),
    DAILY_TOP("daily_top", "desc", "Daily Top"),
    WEEKLY_TOP("weekly_top", "desc", "Weekly Popular"),
    MONTHLY_TOP("monthly_top", "desc", "Monthly Top"),
    ALL_TIME_TOP("all_top", "desc", "All Time Views"),
    TOP_RATED("rating", "desc", "Top Rated"),
    NEW_SERIES("new", "desc", "New Series"),
    MOST_BOOKMARKED("bookmarks", "desc", "Most Bookmarked"),
    MOST_CHAPTERS("chapters", "desc", "Most Chapters"),
    AZ("alphabet", "asc", "A - Z")
}

/**
 * Exact status filters matching https://manhwaread.com/ `status` query parameter.
 */
enum class ManhwaStatusFilter(val apiValue: String, val displayName: String) {
    ALL("", "All Status"),
    ONGOING("ongoing", "Ongoing"),
    COMPLETED("completed", "Completed"),
    HIATUS("on-hold", "Hiatus"),
    CANCELLED("canceled", "Cancelled"),
    INCOMPLETE("incomplete", "Incomplete")
}

/**
 * Official genre filters matching https://manhwaread.com/ `genres[]` query parameter.
 */
data class ManhwaGenre(val id: String, val name: String)

data class ManhwaMediaItem(
    val id: String,
    val title: String,
    val posterUrl: String,
    val seriesUrl: String,
    val latestChapter: String = "",
    val rating: String = ""
)

data class ManhwaFeedPage(
    val items: List<ManhwaMediaItem>,
    val hasNextPage: Boolean
)

data class ManhwaChapterItem(
    val id: String,
    val chapterNumber: Double,
    val numberLabel: String,
    val title: String,
    val chapterUrl: String,
    val releaseDate: String = ""
)

data class ManhwaSeriesDetails(
    val id: String,
    val title: String,
    val alternativeTitles: String = "",
    val posterUrl: String,
    val seriesUrl: String,
    val description: String = "",
    val authors: List<String> = emptyList(),
    val artists: List<String> = emptyList(),
    val status: String = "",
    val genres: List<String> = emptyList(),
    val rating: String = "",
    val chapters: List<ManhwaChapterItem> = emptyList()
)

data class ManhwaChapterPages(
    val chapterUrl: String,
    val chapterTitle: String,
    val imageUrls: List<String>
)

data class ManhwaSavedItem(
    val id: String,
    val title: String,
    val posterUrl: String,
    val seriesUrl: String,
    val latestChapter: String = "",
    val rating: String = "",
    val savedAt: Long = System.currentTimeMillis()
) {
    fun toMediaItem(): ManhwaMediaItem = ManhwaMediaItem(
        id = id,
        title = title,
        posterUrl = posterUrl,
        seriesUrl = seriesUrl,
        latestChapter = latestChapter,
        rating = rating
    )
}

object ManhwaReadScraper {
    private const val TAG = "ManhwaReadScraper"
    const val BASE_URL = "https://manhwaread.com"
    const val MIRROR_BASE_URL = "https://manhwaread.org"

    val AVAILABLE_GENRES: List<ManhwaGenre> = listOf(
        ManhwaGenre("650", "Action"),
        ManhwaGenre("645", "Adventure"),
        ManhwaGenre("536", "Comedy"),
        ManhwaGenre("530", "Drama"),
        ManhwaGenre("537", "Ecchi"),
        ManhwaGenre("646", "Fantasy"),
        ManhwaGenre("531", "Hentai"),
        ManhwaGenre("590", "Horror"),
        ManhwaGenre("2735", "Isekai"),
        ManhwaGenre("2696", "Mahou Shoujo"),
        ManhwaGenre("626", "Mystery"),
        ManhwaGenre("591", "Psychological"),
        ManhwaGenre("538", "Romance"),
        ManhwaGenre("688", "Sci-Fi"),
        ManhwaGenre("532", "Slice of Life"),
        ManhwaGenre("677", "Sports"),
        ManhwaGenre("544", "Supernatural"),
        ManhwaGenre("580", "Thriller")
    )

    private const val FEED_CACHE_TTL_MS = 10L * 60L * 1000L
    private const val DETAILS_CACHE_TTL_MS = 15L * 60L * 1000L
    private const val CHAPTER_PAGES_CACHE_TTL_MS = 30L * 60L * 1000L
    private const val STALE_RETENTION_MS = 60L * 60L * 1000L
    private const val CF_PREFS_NAME = "manhwa_cf_session_v1"
    private const val KEY_SOLVED_UA = "solved_user_agent"
    private const val KEY_SOLVED_AT_MS = "solved_at_ms"
    private const val PERSISTED_SESSION_MAX_AGE_MS = 24L * 60L * 60L * 1000L

    private class CloudflareChallengeException(message: String) : Exception(message)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var webViewSolvedUserAgent: String? = null

    @Volatile
    private var lastWebViewSessionSolvedAtMs: Long = 0L

    @Volatile
    private var lastHeadlessCfFailureAtMs: Long = 0L

    private val scraperScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cfBypassMutex = Mutex()
    private val webViewSemaphore = Semaphore(1)
    private val warmWebViewMutex = Mutex()
    private val activityCallbackRegistered = AtomicBoolean(false)
    private val sessionRestoreAttempted = AtomicBoolean(false)

    @Volatile
    private var activeActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var warmWebView: WebView? = null

    @Volatile
    private var warmWebViewOrigin: String = ""

    private val warmBridgeCallbacks = ConcurrentHashMap<String, CompletableDeferred<Pair<Int, String>>>()
    private val warmReqCounter = AtomicInteger(0)

    private class WarmNetBridge {
        @JavascriptInterface
        fun onFetchResult(reqId: String, status: Int, body: String) {
            warmBridgeCallbacks.remove(reqId)?.complete(status to body)
        }
    }

    private data class CacheEntry<T>(
        val value: T,
        val timestampMs: Long = System.currentTimeMillis()
    ) {
        fun isFresh(ttlMs: Long): Boolean = (System.currentTimeMillis() - timestampMs) < ttlMs
    }

    private val feedCache = BoundedTtlCache<String, CacheEntry<ManhwaFeedPage>>(
        maxEntries = 100,
        ttlMs = STALE_RETENTION_MS
    )
    private val detailsCache = BoundedTtlCache<String, CacheEntry<ManhwaSeriesDetails>>(
        maxEntries = 160,
        ttlMs = STALE_RETENTION_MS
    )
    private val chapterPagesCache = BoundedTtlCache<String, CacheEntry<ManhwaChapterPages>>(
        maxEntries = 200,
        ttlMs = STALE_RETENTION_MS
    )
    private val verifiedHtmlBypassCache = BoundedTtlCache<String, String>(
        maxEntries = 16,
        ttlMs = 60_000L
    )

    private val inFlightFeeds = ConcurrentHashMap<String, Deferred<ManhwaFeedPage>>()
    private val inFlightDetails = ConcurrentHashMap<String, Deferred<ManhwaSeriesDetails>>()
    private val inFlightChapterPages = ConcurrentHashMap<String, Deferred<ManhwaChapterPages>>()

    private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val CHAPTER_NUM_REGEX = Regex("""(?:chapter|chap|ch)[.\-_\s]*(\d+(?:[.,\-]\d+)?)""", RegexOption.IGNORE_CASE)
    private val TRAILING_NUM_REGEX = Regex("""(\d+(?:\.\d+)?)\s*$""")
    private val CHAPTER_DATA_REGEX = Regex("""var\s+chapterData\s*=\s*(\{.*?\})\s*;?""", RegexOption.DOT_MATCHES_ALL)
    private val CHAPTER_DATA_FALLBACK_REGEX = Regex("""var\s+chapterData\s*=\s*(\{[^\n\r]*\})""")
    private val TS_READER_REGEX = Regex("""ts_reader\.run\(\s*(\{.*?\})\s*\);?""", RegexOption.DOT_MATCHES_ALL)
    private val PRELOADED_IMAGES_REGEX = Regex("""chapter_preloaded_images\s*=\s*(\[.*?\])""", RegexOption.DOT_MATCHES_ALL)
    private val POST_ID_REGEX = Regex("""(?:manga_id|post_id|manga-chapters-holder[^>]+data-id)\D+(\d+)""")
    private val MANGA_ID_SCRIPT_REGEX = Regex("""["']manga_id["']\s*:\s*["']?(\d+)["']?""")
    private val CSS_BG_URL_REGEX = Regex("""background-image\s*:\s*url\(\s*['"]?([^'")]+)['"]?\s*\)""", RegexOption.IGNORE_CASE)

    private val IGNORED_IMAGE_TOKENS = listOf(
        "logo",
        "avatar",
        "favicon",
        "banner",
        "icon-",
        "wp-content/themes/",
        "gravatar.com",
        "doubleclick.net",
        "googlesyndication",
        "placeholder",
        "loader",
        "spinner"
    )

    init {
        CentralCacheRegistry.registerClearable {
            clearCaches()
        }
    }

    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        appContext = appCtx
        val app = appCtx as? Application
        if (app != null && activityCallbackRegistered.compareAndSet(false, true)) {
            app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                    activeActivityRef = WeakReference(activity)
                }

                override fun onActivityStarted(activity: Activity) {
                    activeActivityRef = WeakReference(activity)
                }

                override fun onActivityResumed(activity: Activity) {
                    activeActivityRef = WeakReference(activity)
                }

                override fun onActivityPaused(activity: Activity) {}
                override fun onActivityStopped(activity: Activity) {}
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

                override fun onActivityDestroyed(activity: Activity) {
                    if (activeActivityRef?.get() === activity) {
                        activeActivityRef = null
                    }
                }
            })
        }
        if (context is Activity) {
            activeActivityRef = WeakReference(context)
        }
        runCatching {
            val prefs = appCtx.getSharedPreferences(CF_PREFS_NAME, Context.MODE_PRIVATE)
            val savedUa = sanitizeWebViewUserAgent(prefs.getString(KEY_SOLVED_UA, null))
            val savedAt = prefs.getLong(KEY_SOLVED_AT_MS, 0L)
            if (!savedUa.isNullOrBlank() && webViewSolvedUserAgent == null) {
                webViewSolvedUserAgent = savedUa
            }
            if (savedAt > 0L && (System.currentTimeMillis() - savedAt) < PERSISTED_SESSION_MAX_AGE_MS && lastWebViewSessionSolvedAtMs == 0L) {
                lastWebViewSessionSolvedAtMs = savedAt
            }
        }
    }

    private fun getLiveActivity(): Activity? =
        activeActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }

    fun sanitizeWebViewUserAgent(rawUa: String?): String? {
        val trimmed = rawUa?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trimmed
            .replace("; wv)", ")", ignoreCase = true)
            .replace("; wv;", ";", ignoreCase = true)
            .replace("Version/4.0 ", "", ignoreCase = true)
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    fun isCloudflareErrorMessage(message: String?): Boolean {
        val msg = message.orEmpty()
        return msg.contains("cloudflare", ignoreCase = true) ||
            msg.contains("verify site", ignoreCase = true) ||
            msg.contains("403", ignoreCase = true)
    }

    fun effectiveUserAgent(): String = webViewSolvedUserAgent ?: NetworkClient.DEFAULT_BROWSER_UA

    fun clearCaches() {
        feedCache.clear()
        detailsCache.clear()
        chapterPagesCache.clear()
        verifiedHtmlBypassCache.clear()
        lastHeadlessCfFailureAtMs = 0L
        destroyWarmWebViewAsync()
    }

    @androidx.annotation.VisibleForTesting
    internal fun resetSessionStateForTesting() {
        webViewSolvedUserAgent = null
        lastWebViewSessionSolvedAtMs = 0L
        lastHeadlessCfFailureAtMs = 0L
        sessionRestoreAttempted.set(false)
        destroyWarmWebViewAsync()
    }

    fun normalizeSeriesKey(
        id: String,
        title: String,
        seriesUrl: String
    ): String {
        val cleanUrl = seriesUrl.trim().lowercase().trimEnd('/')
        val slugFromUrl = cleanUrl
            .substringAfter("/manhwa/", "")
            .ifBlank { cleanUrl.substringAfter("/manga/", "") }
            .ifBlank { cleanUrl.substringAfter("/comic/", "") }
            .ifBlank { cleanUrl.substringAfter("/series/", "") }
            .substringBefore('/')
            .substringBefore('?')
        val candidate = slugFromUrl.ifBlank { id.ifBlank { title } }
        return candidate.lowercase()
            .replace(NON_ALNUM_REGEX, "_")
            .trim('_')
            .ifBlank { "manhwa_${title.hashCode()}" }
    }

    fun normalizeSeriesKey(item: ManhwaMediaItem): String =
        normalizeSeriesKey(item.id, item.title, item.seriesUrl)

    private suspend fun <T> coalesceInFlight(
        inFlightMap: ConcurrentHashMap<String, Deferred<T>>,
        key: String,
        block: suspend () -> T
    ): T {
        while (true) {
            val existing = inFlightMap[key]
            if (existing != null && !existing.isCancelled) {
                try {
                    return existing.await()
                } catch (e: CancellationException) {
                    if (inFlightMap[key] !== existing) continue
                    throw e
                }
            }
            val created = scraperScope.async {
                try {
                    block()
                } finally {
                    inFlightMap.remove(key)
                }
            }
            val prev = inFlightMap.putIfAbsent(key, created)
            if (prev == null) {
                try {
                    return created.await()
                } catch (t: Throwable) {
                    inFlightMap.remove(key, created)
                    throw t
                }
            } else {
                created.cancel()
            }
        }
    }

    suspend fun getFeed(
        page: Int = 1,
        query: String = "",
        order: ManhwaSortOrder = ManhwaSortOrder.LATEST_RELEASE,
        status: ManhwaStatusFilter = ManhwaStatusFilter.ALL,
        genreIds: Set<String> = emptySet(),
        context: Context? = appContext
    ): List<ManhwaMediaItem> {
        return getFeedPage(
            page = page,
            query = query,
            order = order,
            status = status,
            genreIds = genreIds,
            context = context
        ).items
    }

    suspend fun getFeedPage(
        page: Int = 1,
        query: String = "",
        order: ManhwaSortOrder = ManhwaSortOrder.LATEST_RELEASE,
        status: ManhwaStatusFilter = ManhwaStatusFilter.ALL,
        genreIds: Set<String> = emptySet(),
        forceRefresh: Boolean = false,
        context: Context? = appContext
    ): ManhwaFeedPage = withContext(Dispatchers.IO) {
        if (context != null && appContext == null) {
            appContext = context.applicationContext
        }
        val safePage = page.coerceAtLeast(1)
        val cleanQuery = query.trim()
        val sortedGenres = genreIds.map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString(",")
        val cacheKey = "feed_${safePage}_${order.apiValue}_${order.orderValue}_${status.apiValue}_${sortedGenres}_${cleanQuery.lowercase()}"

        if (!forceRefresh) {
            feedCache.get(cacheKey)?.let { cached ->
                if (cached.isFresh(FEED_CACHE_TTL_MS) && cached.value.items.isNotEmpty()) {
                    return@withContext cached.value
                }
            }
        }

        coalesceInFlight(inFlightFeeds, cacheKey) {
            if (!forceRefresh) {
                feedCache.get(cacheKey)?.let { cached ->
                    if (cached.isFresh(FEED_CACHE_TTL_MS) && cached.value.items.isNotEmpty()) {
                        return@coalesceInFlight cached.value
                    }
                }
            }

            val candidateUrls = buildFeedCandidateUrls(
                page = safePage,
                cleanQuery = cleanQuery,
                order = order,
                status = status,
                genreIds = genreIds
            )

            var lastError: Exception? = null
            var validEmptySearchPage = false
            var sawValidNonCfEmpty = false
            var sawChallenge = false
            for (url in candidateUrls) {
                try {
                    val html = fetchHtmlResilient(
                        url = url,
                        referer = "$BASE_URL/",
                        context = context ?: appContext
                    )
                    if (isCloudflareChallengeHtml(html)) {
                        sawChallenge = true
                        continue
                    }
                    val parsed = parseCatalogPageHtml(html, baseUrl = BASE_URL)
                    if (parsed.items.isNotEmpty()) {
                        feedCache.put(cacheKey, CacheEntry(parsed))
                        return@coalesceInFlight parsed
                    } else if (isValidManhwaReadDocument(html)) {
                        if (cleanQuery.isNotEmpty() || genreIds.isNotEmpty() || status != ManhwaStatusFilter.ALL) {
                            validEmptySearchPage = true
                            return@coalesceInFlight parsed
                        } else {
                            sawValidNonCfEmpty = true
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    lastError = e
                    Log.w(TAG, "Feed candidate $url failed: ${e.message}")
                    if (e is CloudflareChallengeException) {
                        sawChallenge = true
                        // Avoid stalling 4 x 15s waiting on identical headless WebView challenges
                        break
                    }
                }
            }

            if (validEmptySearchPage) {
                return@coalesceInFlight ManhwaFeedPage(emptyList(), hasNextPage = false)
            }

            feedCache.get(cacheKey)?.value?.takeIf { it.items.isNotEmpty() }?.let { stale ->
                return@coalesceInFlight stale
            }

            if (lastError != null) {
                throw lastError
            }
            if (cleanQuery.isEmpty() && genreIds.isEmpty() && status == ManhwaStatusFilter.ALL) {
                if (sawChallenge || !sawValidNonCfEmpty) {
                    throw CloudflareChallengeException("Cloudflare verification required on manhwaread.com. Tap Verify Site to continue.")
                }
            }
            ManhwaFeedPage(emptyList(), hasNextPage = false)
        }
    }

    fun buildPrimaryFeedUrl(
        page: Int = 1,
        query: String = "",
        order: ManhwaSortOrder = ManhwaSortOrder.LATEST_RELEASE,
        status: ManhwaStatusFilter = ManhwaStatusFilter.ALL,
        genreIds: Set<String> = emptySet()
    ): String {
        return buildFeedCandidateUrls(
            page = page,
            cleanQuery = query.trim(),
            order = order,
            status = status,
            genreIds = genreIds
        ).firstOrNull() ?: "$BASE_URL/"
    }

    fun ingestVerifiedFeedHtml(
        url: String,
        html: String,
        order: ManhwaSortOrder = ManhwaSortOrder.LATEST_RELEASE,
        query: String = "",
        status: ManhwaStatusFilter = ManhwaStatusFilter.ALL,
        genreIds: Set<String> = emptySet()
    ): Boolean {
        if (html.isBlank() || isCloudflareChallengeHtml(html)) return false
        lastHeadlessCfFailureAtMs = 0L
        verifiedHtmlBypassCache.put(url.trim().trimEnd('/'), html)
        val parsed = parseCatalogPageHtml(html, baseUrl = BASE_URL)
        if (parsed.items.isNotEmpty()) {
            val cleanQuery = query.trim()
            val sortedGenres = genreIds.map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString(",")
            val cacheKey = "feed_1_${order.apiValue}_${order.orderValue}_${status.apiValue}_${sortedGenres}_${cleanQuery.lowercase()}"
            feedCache.put(cacheKey, CacheEntry(parsed))
            if (url.trim().trimEnd('/') == BASE_URL) {
                feedCache.put("feed_1_release_desc___", CacheEntry(parsed))
            }
            return true
        }
        return false
    }

    fun ingestVerifiedHtml(url: String, html: String): Boolean {
        if (html.isBlank() || isCloudflareChallengeHtml(html)) return false
        lastHeadlessCfFailureAtMs = 0L
        verifiedHtmlBypassCache.put(url.trim().trimEnd('/'), html)
        return true
    }

    /**
     * Builds exact URLs matching https://manhwaread.com/:
     * `/?sortby=<apiValue>&order=<asc|desc>&status=<status>&genres[]=<id>`
     * `/?s=<query>&sortby=<apiValue>&order=<asc|desc>&status=<status>&genres[]=<id>`
     * and `/page/<page>/...` for pagination.
     */
    internal fun buildFeedCandidateUrls(
        page: Int,
        cleanQuery: String,
        order: ManhwaSortOrder,
        status: ManhwaStatusFilter = ManhwaStatusFilter.ALL,
        genreIds: Set<String> = emptySet()
    ): List<String> {
        val safePage = page.coerceAtLeast(1)
        val encodedQuery = URLEncoder.encode(cleanQuery, "UTF-8")

        fun buildQueryForBase(base: String, includeSearchParam: Boolean): String {
            val pathPrefix = if (safePage <= 1) "$base/" else "$base/page/$safePage/"
            val params = mutableListOf<String>()
            if (includeSearchParam || cleanQuery.isNotEmpty()) {
                params.add("s=$encodedQuery")
            }
            params.add("sortby=${order.apiValue}")
            params.add("order=${order.orderValue}")
            if (status != ManhwaStatusFilter.ALL && status.apiValue.isNotBlank()) {
                params.add("status=${URLEncoder.encode(status.apiValue, "UTF-8")}")
            }
            genreIds.map { it.trim() }.filter { it.isNotEmpty() }.sorted().forEach { gid ->
                params.add("genres[]=${URLEncoder.encode(gid, "UTF-8")}")
            }
            return "$pathPrefix?${params.joinToString("&")}"
        }

        return linkedSetOf<String>().apply {
            if (cleanQuery.isEmpty()) {
                add(buildQueryForBase(BASE_URL, includeSearchParam = false))
            }
            add(buildQueryForBase(BASE_URL, includeSearchParam = true))
            if (cleanQuery.isEmpty() &&
                order == ManhwaSortOrder.LATEST_RELEASE &&
                status == ManhwaStatusFilter.ALL &&
                genreIds.isEmpty()
            ) {
                if (safePage == 1) {
                    add("$BASE_URL/")
                    add("$BASE_URL/manhwa/")
                } else {
                    add("$BASE_URL/manhwa/page/$safePage/")
                }
            }
            add(buildQueryForBase(MIRROR_BASE_URL, includeSearchParam = cleanQuery.isNotEmpty()))
        }.toList()
    }

    suspend fun getSeriesDetails(
        item: ManhwaMediaItem,
        forceRefresh: Boolean = false,
        context: Context? = appContext
    ): ManhwaSeriesDetails = withContext(Dispatchers.IO) {
        if (context != null && appContext == null) {
            appContext = context.applicationContext
        }
        val targetUrl = normalizeAbsoluteUrl(item.seriesUrl, BASE_URL)
        val cacheKey = normalizeSeriesKey(item)

        if (!forceRefresh) {
            detailsCache.get(cacheKey)?.let { cached ->
                if (cached.isFresh(DETAILS_CACHE_TTL_MS)) {
                    return@withContext cached.value
                }
            }
        }

        coalesceInFlight(inFlightDetails, cacheKey) {
            if (!forceRefresh) {
                detailsCache.get(cacheKey)?.let { cached ->
                    if (cached.isFresh(DETAILS_CACHE_TTL_MS)) {
                        return@coalesceInFlight cached.value
                    }
                }
            }

            val html = fetchHtmlResilient(
                url = targetUrl,
                referer = "$BASE_URL/",
                context = context ?: appContext
            )
            var details = parseSeriesDetailsHtml(
                html = html,
                fallbackItem = item,
                baseUrl = BASE_URL
            )

            // Fallback for alternate Madara AJAX chapters only if primary #chaptersList was empty
            if (details.chapters.isEmpty()) {
                val ajaxChapters = fetchMadaraAjaxChapters(
                    seriesUrl = targetUrl,
                    seriesHtml = html,
                    baseUrl = BASE_URL
                )
                if (ajaxChapters.isNotEmpty()) {
                    details = details.copy(chapters = ajaxChapters)
                }
            }

            detailsCache.put(cacheKey, CacheEntry(details))
            details
        }
    }

    private suspend fun fetchMadaraAjaxChapters(
        seriesUrl: String,
        seriesHtml: String,
        baseUrl: String
    ): List<ManhwaChapterItem> {
        val doc = Jsoup.parse(seriesHtml, baseUrl)
        val postId = doc.selectFirst("#manga-chapters-holder[data-id]")?.attr("data-id")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: doc.selectFirst("[data-manga-id]")?.attr("data-manga-id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: POST_ID_REGEX.find(seriesHtml)?.groupValues?.getOrNull(1)
            ?: MANGA_ID_SCRIPT_REGEX.find(seriesHtml)?.groupValues?.getOrNull(1)

        if (!postId.isNullOrBlank()) {
            try {
                val adminAjaxHtml = postForm(
                    url = "${baseUrl.trimEnd('/')}/wp-admin/admin-ajax.php",
                    referer = seriesUrl,
                    formFields = mapOf(
                        "action" to "manga_get_chapters",
                        "manga" to postId
                    )
                )
                val parsed = parseChaptersFromDocument(Jsoup.parse(adminAjaxHtml, baseUrl), baseUrl)
                if (parsed.isNotEmpty()) return parsed
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "admin-ajax manga_get_chapters failed for $postId: ${e.message}")
            }
        }
        return emptyList()
    }

    suspend fun getChapterPages(
        chapterUrl: String,
        seriesUrl: String = BASE_URL,
        forceRefresh: Boolean = false,
        context: Context? = appContext
    ): ManhwaChapterPages = withContext(Dispatchers.IO) {
        if (context != null && appContext == null) {
            appContext = context.applicationContext
        }
        val normalizedUrl = normalizeAbsoluteUrl(chapterUrl, BASE_URL)
        val cacheKey = normalizedUrl.lowercase()

        if (!forceRefresh) {
            chapterPagesCache.get(cacheKey)?.let { cached ->
                if (cached.isFresh(CHAPTER_PAGES_CACHE_TTL_MS) && cached.value.imageUrls.isNotEmpty()) {
                    return@withContext cached.value
                }
            }
        }

        coalesceInFlight(inFlightChapterPages, cacheKey) {
            if (!forceRefresh) {
                chapterPagesCache.get(cacheKey)?.let { cached ->
                    if (cached.isFresh(CHAPTER_PAGES_CACHE_TTL_MS) && cached.value.imageUrls.isNotEmpty()) {
                        return@coalesceInFlight cached.value
                    }
                }
            }

            val referer = seriesUrl.takeIf { it.isNotBlank() } ?: "$BASE_URL/"
            val html = fetchHtmlResilient(
                url = normalizedUrl,
                referer = referer,
                context = context ?: appContext
            )
            var pages = parseChapterPagesHtml(
                html = html,
                chapterUrl = normalizedUrl,
                baseUrl = BASE_URL
            )

            // Fallback to WebView DOM extraction if static HTML lacked chapterData or rendered images
            val resolvedCtx = context ?: appContext
            if (pages.imageUrls.isEmpty() && resolvedCtx != null) {
                val webHtml = fetchHtmlWithWebView(url = normalizedUrl, context = resolvedCtx)
                if (webHtml.isNotBlank()) {
                    val webParsed = parseChapterPagesHtml(
                        html = webHtml,
                        chapterUrl = normalizedUrl,
                        baseUrl = BASE_URL
                    )
                    if (webParsed.imageUrls.isNotEmpty()) {
                        pages = webParsed
                    }
                }
            }

            if (pages.imageUrls.isNotEmpty()) {
                chapterPagesCache.put(cacheKey, CacheEntry(pages))
            }
            pages
        }
    }

    internal fun parseCatalogHtml(
        html: String,
        baseUrl: String = BASE_URL
    ): List<ManhwaMediaItem> = parseCatalogPageHtml(html, baseUrl).items

    internal fun parseCatalogPageHtml(
        html: String,
        baseUrl: String = BASE_URL
    ): ManhwaFeedPage {
        if (html.isBlank() || isCloudflareChallengeHtml(html)) {
            return ManhwaFeedPage(emptyList(), hasNextPage = false)
        }
        val doc = Jsoup.parse(html, baseUrl)

        val candidateCards = linkedSetOf<Element>()
        // 1. Primary real https://manhwaread.com/ catalog cards
        val primaryCards = doc.select(".main-container .manga-item, .manga-item")
        if (primaryCards.isNotEmpty()) {
            candidateCards.addAll(primaryCards)
        } else {
            // 2. Fallback selectors if mirror uses secondary template
            val fallbackSelectors = listOf(
                ".page-item-detail",
                ".c-tabs-item__content",
                ".manga__item",
                ".bs .bsx",
                ".utao .uta",
                ".listupd .bsx"
            )
            for (selector in fallbackSelectors) {
                val found = doc.select(selector)
                if (found.isNotEmpty()) {
                    candidateCards.addAll(found)
                }
            }
        }

        if (candidateCards.isEmpty()) {
            doc.select("a[href]").forEach { link ->
                val href = link.attr("href")
                if (isLikelySeriesUrl(href)) {
                    val parentCard = link.closest(
                        "article, li, .card, .item, div[class*=card], div[class*=item], div[class*=manga], div[class*=series], div[class*=comic]"
                    ) ?: link.parent()?.takeIf { it.selectFirst("img") != null }
                        ?: link.takeIf { it.selectFirst("img") != null }
                    if (parentCard != null && parentCard.selectFirst("img, picture source") != null) {
                        candidateCards.add(parentCard)
                    }
                }
            }
        }

        val items = mutableListOf<ManhwaMediaItem>()
        val seenIds = mutableSetOf<String>()

        for (card in candidateCards) {
            val primaryLink = card.selectFirst("a.manga-item__link, .manga-item__title a, .manga-item__img a")
            val linkEl = primaryLink
                ?: card.selectFirst(".post-title h3 a, .post-title h4 a, .post-title h2 a, .post-title a, .item-thumb a, .thumb a, a[title], a[href]")
                ?: continue
            val rawHref = linkEl.attr("href").trim()
            val isExplicitCatalogCard = primaryLink != null || card.hasClass("manga-item")
            if (rawHref.isEmpty() || rawHref == "#" || rawHref.startsWith("javascript:", ignoreCase = true)) continue
            if (!isExplicitCatalogCard && !isLikelySeriesUrl(rawHref)) continue
            val absoluteSeriesUrl = normalizeAbsoluteUrl(rawHref, baseUrl)

            val rawTitle = listOfNotNull(
                card.selectFirst("a.manga-item__link")?.text(),
                card.selectFirst(".manga-item__title a, .manga-item__title, .post-title h3 a, .post-title h4 a, .post-title h2 a, .post-title a, .tt, h3, h4, h2")?.text(),
                linkEl.attr("title"),
                card.selectFirst("img")?.attr("alt"),
                linkEl.text()
            ).firstOrNull { it.isNotBlank() }?.let { cleanText(it) }.orEmpty()

            if (rawTitle.isBlank()) continue

            val posterContainer = card.selectFirst(".manga-item__img") ?: card
            val posterUrl = extractBestImageUrl(
                container = posterContainer,
                baseUrl = baseUrl
            )

            val latestChapter = cleanText(
                card.selectFirst(".manga-item__chapters a, .manga-item__chapter, .manga-item__latest, .chapter-item .chapter a, .chapter a, .epxs, .latest-chap")
                    ?.text().orEmpty()
            )
            val rating = cleanText(
                card.selectFirst(".manga-item__rating, .rating__current, .score, .rating .total_votes, .numscore")
                    ?.text().orEmpty()
            )

            val seriesId = normalizeSeriesKey(id = "", title = rawTitle, seriesUrl = absoluteSeriesUrl)
            if (seenIds.add(seriesId)) {
                items.add(
                    ManhwaMediaItem(
                        id = seriesId,
                        title = rawTitle,
                        posterUrl = posterUrl,
                        seriesUrl = absoluteSeriesUrl,
                        latestChapter = latestChapter,
                        rating = rating
                    )
                )
            }
        }

        val hasNextPage = doc.selectFirst(
            ".wp-pagenavi a.last, .wp-pagenavi a.nextpostslink, .wp-pagenavi a.next, a.next.page-numbers, a[rel=next], .pagination a.next"
        ) != null
        return ManhwaFeedPage(items = items, hasNextPage = hasNextPage)
    }

    internal fun parseSeriesDetailsHtml(
        html: String,
        fallbackItem: ManhwaMediaItem,
        baseUrl: String = BASE_URL
    ): ManhwaSeriesDetails {
        val doc = Jsoup.parse(html, baseUrl)

        val title = cleanText(
            doc.selectFirst("#mangaSummary .manga-titles h1, .manga-titles h1, .post-title h1, h1.entry-title, h1")
                ?.text()
                .orEmpty()
        ).ifBlank { fallbackItem.title }

        val alternativeTitles = cleanText(
            doc.selectFirst("#mangaSummary .manga-titles h2")?.text().orEmpty()
        ).ifBlank {
            extractMetaContentRow(doc, listOf("alternative", "other name", "synonym"))
        }

        val ogPoster = doc.selectFirst("head meta[property=og:image]")?.attr("content")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { normalizeAbsoluteUrl(it, baseUrl) }
            .orEmpty()
        val domPoster = extractBestImageUrl(
            container = doc.selectFirst("#mangaSummary, .summary_image, .thumb, .series-thumb, .manga-cover") ?: doc.body(),
            baseUrl = baseUrl
        )
        val posterUrl = ogPoster.ifBlank { domPoster }.ifBlank { fallbackItem.posterUrl }

        val description = cleanText(
            doc.selectFirst("#mangaDesc > .manga-desc__content, #mangaDesc, .summary__content .description-summary, .summary__content p, .manga-excerpt, .entry-content[itemprop=description]")
                ?.text()
                .orEmpty()
        )

        val realAuthors = doc.select("#mangaSummary .text-primary:contains(Author:) + .flex a span:first-child")
            .map { cleanText(it.text()) }.filter { it.isNotEmpty() }
        val authors = realAuthors.ifEmpty {
            doc.select(".author-content a, .manga-authors a").map { cleanText(it.text()) }.filter { it.isNotEmpty() }
        }

        val realArtists = doc.select("#mangaSummary .text-primary:contains(Artist:) + .flex a span:first-child")
            .map { cleanText(it.text()) }.filter { it.isNotEmpty() }
        val artists = realArtists.ifEmpty {
            doc.select(".artist-content a").map { cleanText(it.text()) }.filter { it.isNotEmpty() }
        }

        val rawStatusAttr = doc.selectFirst("#mangaSummary .manga-status")?.attr("data-status")?.trim().orEmpty()
        val status = when (rawStatusAttr.lowercase()) {
            "ongoing" -> "Ongoing"
            "completed" -> "Completed"
            "canceled" -> "Cancelled"
            "on-hold" -> "Hiatus"
            "incomplete" -> "Incomplete"
            else -> cleanText(
                doc.selectFirst("#mangaSummary .manga-status")?.text()
                    ?: extractMetaContentRow(doc, listOf("status"))
            )
        }

        val siteGenres = doc.select("#mangaSummary .manga-genres a").map { cleanText(it.text()) }.filter { it.isNotEmpty() }
        val siteTags = doc.select("#mangaSummary .text-primary:contains(Tags:) + .flex a span:first-child")
            .map { cleanText(it.text()) }.filter { it.isNotEmpty() }
        val genres = (siteGenres + siteTags).ifEmpty {
            doc.select(".genres-content a, .mgen a").map { cleanText(it.text()) }.filter { it.isNotEmpty() }
        }.distinct()

        val rating = cleanText(
            doc.selectFirst("#mangaRating .rating__current, #averagerate, .post-total-rating .score, .num[itemprop=ratingValue]")
                ?.text()
                .orEmpty()
        ).ifBlank { fallbackItem.rating }

        val chapters = parseChaptersFromDocument(doc, baseUrl)

        return ManhwaSeriesDetails(
            id = normalizeSeriesKey(fallbackItem.id, title, fallbackItem.seriesUrl),
            title = title,
            alternativeTitles = alternativeTitles,
            posterUrl = posterUrl,
            seriesUrl = normalizeAbsoluteUrl(fallbackItem.seriesUrl, baseUrl),
            description = description,
            authors = authors.distinct(),
            artists = artists.distinct(),
            status = status,
            genres = genres,
            rating = rating,
            chapters = chapters
        )
    }

    private fun extractMetaContentRow(doc: Document, headingKeywords: List<String>): String {
        val rows = doc.select(".post-content_item, .tsinfo .imptdt, .fmed")
        for (row in rows) {
            val heading = row.selectFirst(".summary-heading, h5, b, span")?.text()?.lowercase().orEmpty()
            if (headingKeywords.any { heading.contains(it) }) {
                val content = row.selectFirst(".summary-content, i, span:last-child, a")?.text()
                    ?: row.text().substringAfter(':')
                val cleaned = cleanText(content)
                if (cleaned.isNotBlank() && !headingKeywords.any { cleaned.equals(it, ignoreCase = true) }) {
                    return cleaned
                }
            }
        }
        return ""
    }

    internal fun parseChaptersFromDocument(
        doc: Document,
        baseUrl: String = BASE_URL
    ): List<ManhwaChapterItem> {
        val rawLinks = linkedMapOf<String, Element>()

        // 1. Primary real https://manhwaread.com/ chapters selector
        val realChapters = doc.select("#chaptersList > a.chapter-item, #chaptersList a.chapter-item")
        if (realChapters.isNotEmpty()) {
            for (anchor in realChapters) {
                val href = anchor.attr("href").trim()
                if (href.isNotEmpty() && !href.startsWith("#") && !href.startsWith("javascript:", ignoreCase = true)) {
                    rawLinks.putIfAbsent(normalizeAbsoluteUrl(href, baseUrl), anchor)
                }
            }
        } else {
            // 2. Fallback chapter list containers
            val fallbackSelectors = listOf(
                "li.wp-manga-chapter",
                "#chapterlist li",
                ".listing-chapters_wrap li",
                ".version-chap li",
                ".chapter-list li",
                ".eplister li"
            )
            for (selector in fallbackSelectors) {
                val elements = doc.select(selector)
                if (elements.isNotEmpty()) {
                    for (li in elements) {
                        val anchor = li.selectFirst("a[href]") ?: continue
                        val href = anchor.attr("href").trim()
                        if (href.isNotEmpty() && !href.startsWith("#") && !href.startsWith("javascript:", ignoreCase = true)) {
                            rawLinks.putIfAbsent(normalizeAbsoluteUrl(href, baseUrl), li)
                        }
                    }
                }
            }
        }

        if (rawLinks.isEmpty()) {
            doc.select("a[href]").forEach { anchor ->
                val href = anchor.attr("href").trim()
                if (href.contains("chapter", ignoreCase = true) || href.contains("/ch-", ignoreCase = true)) {
                    rawLinks.putIfAbsent(normalizeAbsoluteUrl(href, baseUrl), anchor.parent() ?: anchor)
                }
            }
        }

        val items = mutableListOf<ManhwaChapterItem>()
        val seenUrls = mutableSetOf<String>()
        var fallbackCounter = rawLinks.size.toDouble()

        for ((chapterUrl, container) in rawLinks) {
            val urlKey = chapterUrl.trimEnd('/').lowercase()
            if (!seenUrls.add(urlKey)) continue

            val anchor = if (container.tagName() == "a") container else (container.selectFirst("a[href]") ?: container)
            val rawTitle = cleanText(
                container.selectFirst("span.chapter-item__name")?.text()
                    ?: container.selectFirst(".chapternum")?.text()
                    ?: anchor.text()
            ).ifBlank {
                extractChapterFallbackTitle(chapterUrl)
            }
            val releaseDate = cleanText(
                container.selectFirst("span.chapter-item__date, .chapter-release-date i, .chapter-release-date, .chapterdate")
                    ?.text().orEmpty()
            )
            val parsedNum = extractChapterNumber(rawTitle, chapterUrl) ?: fallbackCounter.also {
                fallbackCounter = (fallbackCounter - 1.0).coerceAtLeast(1.0)
            }
            val numLabel = formatChapterNumberLabel(parsedNum)
            val chapterId = urlKey.substringAfter("://", urlKey)
                .replace(NON_ALNUM_REGEX, "_")
                .trim('_')

            items.add(
                ManhwaChapterItem(
                    id = chapterId,
                    chapterNumber = parsedNum,
                    numberLabel = numLabel,
                    title = rawTitle,
                    chapterUrl = chapterUrl,
                    releaseDate = releaseDate
                )
            )
        }

        return items.sortedWith(compareByDescending<ManhwaChapterItem> { it.chapterNumber }.thenBy { it.title })
    }

    /**
     * Parses chapter pages from https://manhwaread.com/!
     * Primary source: `var chapterData = {"data":"<base64 json array>","base":"<cdn base>"}`
     * Fallbacks: DOM reader img tags, Themesia `ts_reader.run`, and `chapter_preloaded_images`.
     */
    internal fun parseChapterPagesHtml(
        html: String,
        chapterUrl: String,
        baseUrl: String = BASE_URL
    ): ManhwaChapterPages {
        if (html.isBlank() || isCloudflareChallengeHtml(html)) {
            return ManhwaChapterPages(
                chapterUrl = chapterUrl,
                chapterTitle = extractChapterFallbackTitle(chapterUrl),
                imageUrls = emptyList()
            )
        }
        val doc = Jsoup.parse(html, baseUrl)
        val chapterTitle = cleanText(
            doc.selectFirst("#chapter-heading, h1.entry-title, .entry-title, h1")
                ?.text().orEmpty()
        ).ifBlank { extractChapterFallbackTitle(chapterUrl) }

        val urls = linkedSetOf<String>()

        // 1. Primary real https://manhwaread.com/ format: `var chapterData = {"data":"...","base":"..."}`
        val chapterDataMatch = CHAPTER_DATA_FALLBACK_REGEX.find(html) ?: CHAPTER_DATA_REGEX.find(html)
        chapterDataMatch?.groupValues?.getOrNull(1)?.let { rawJson ->
            runCatching {
                val obj = JSONObject(rawJson)
                val encodedData = obj.optString("data", "").trim()
                val cdnBase = obj.optString("base", "").trim()
                if (encodedData.isNotEmpty()) {
                    val decodedBytes = Base64.getDecoder().decode(encodedData)
                    val decodedStr = String(decodedBytes, StandardCharsets.UTF_8)
                    val arr = JSONArray(decodedStr)
                    for (i in 0 until arr.length()) {
                        val pageObj = arr.optJSONObject(i)
                        val src = pageObj?.optString("src", "")?.trim()
                            ?: arr.optString(i, "").trim()
                        if (src.isNotEmpty()) {
                            val resolved = when {
                                src.startsWith("http://", ignoreCase = true) ||
                                    src.startsWith("https://", ignoreCase = true) -> src
                                src.startsWith("//") -> "https:$src"
                                cdnBase.isNotEmpty() -> "${cdnBase.trimEnd('/')}/${src.trimStart('/')}"
                                else -> normalizeAbsoluteUrl(src, baseUrl)
                            }
                            if (isValidChapterPageImage(resolved)) {
                                urls.add(resolved)
                            }
                        }
                    }
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed decoding chapterData JSON: ${err.message}")
            }
        }

        // 2. Standard DOM reader containers (fallback / WebView-hydrated DOM)
        if (urls.isEmpty()) {
            val readerSelectors = listOf(
                ".reading-content img",
                ".page-break img",
                "#readerarea img",
                ".reader-area img",
                ".chapter-content img",
                ".entry-content .wp-manga-chapter-img",
                "img.wp-manga-chapter-img"
            )
            for (selector in readerSelectors) {
                val imgs = doc.select(selector)
                if (imgs.isNotEmpty()) {
                    for (img in imgs) {
                        val imgUrl = extractImageUrlFromImgTag(img, baseUrl)
                        if (imgUrl.isNotEmpty() && isValidChapterPageImage(imgUrl)) {
                            urls.add(imgUrl)
                        }
                    }
                }
            }
        }

        // 3. Embedded Themesia ts_reader.run / chapter_preloaded_images fallbacks
        if (urls.isEmpty()) {
            TS_READER_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { jsonStr ->
                runCatching {
                    val obj = JSONObject(jsonStr)
                    val sources = obj.optJSONArray("sources")
                    if (sources != null) {
                        for (i in 0 until sources.length()) {
                            val srcObj = sources.optJSONObject(i) ?: continue
                            val images = srcObj.optJSONArray("images") ?: continue
                            for (j in 0 until images.length()) {
                                val u = images.optString(j, "").trim()
                                if (u.isNotEmpty()) {
                                    val resolved = normalizeAbsoluteUrl(u, baseUrl)
                                    if (isValidChapterPageImage(resolved)) {
                                        urls.add(resolved)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (urls.isEmpty()) {
            PRELOADED_IMAGES_REGEX.find(html)?.groupValues?.getOrNull(1)?.let { arrStr ->
                runCatching {
                    val arr = JSONArray(arrStr)
                    for (i in 0 until arr.length()) {
                        val u = arr.optString(i, "").trim()
                        if (u.isNotEmpty()) {
                            val resolved = normalizeAbsoluteUrl(u, baseUrl)
                            if (isValidChapterPageImage(resolved)) {
                                urls.add(resolved)
                            }
                        }
                    }
                }
            }
        }

        return ManhwaChapterPages(
            chapterUrl = chapterUrl,
            chapterTitle = chapterTitle,
            imageUrls = urls.toList()
        )
    }

    internal fun extractChapterNumber(title: String, url: String): Double? {
        CHAPTER_NUM_REGEX.find(title)?.groupValues?.getOrNull(1)
            ?.replace('-', '.')
            ?.toDoubleOrNull()
            ?.let { return it }
        CHAPTER_NUM_REGEX.find(url)?.groupValues?.getOrNull(1)
            ?.replace('-', '.')
            ?.toDoubleOrNull()
            ?.let { return it }
        return TRAILING_NUM_REGEX.find(title.trim())?.groupValues?.getOrNull(1)?.toDoubleOrNull()
    }

    private fun formatChapterNumberLabel(num: Double): String {
        val asLong = num.toLong()
        return if (num == asLong.toDouble()) {
            "Ch. $asLong"
        } else {
            "Ch. $num"
        }
    }

    private fun extractChapterFallbackTitle(chapterUrl: String): String {
        val slug = chapterUrl.trimEnd('/').substringAfterLast('/', "Chapter")
        return slug.replace('-', ' ').replaceFirstChar { it.uppercase() }
    }

    private fun isLikelySeriesUrl(rawHref: String): Boolean {
        val lower = rawHref.trim().lowercase()
        if (lower.isEmpty() || lower == "#" || lower.startsWith("javascript:")) return false
        if (lower.contains("/manga-genre/") ||
            lower.contains("/manhwa-genre/") ||
            lower.contains("/genres/") ||
            lower.contains("/manga-tag/") ||
            lower.contains("/manga-author/") ||
            lower.contains("/manga-artist/") ||
            lower.contains("/wp-login") ||
            lower.contains("/wp-admin") ||
            lower.contains("/chapter-") ||
            lower.contains("/ch-")
        ) {
            return false
        }
        return lower.contains("/manhwa/") ||
            lower.contains("/manga/") ||
            lower.contains("/comic/") ||
            lower.contains("/series/") ||
            lower.contains("/webtoon/")
    }

    private fun extractBestImageUrl(container: Element, baseUrl: String): String {
        val imgs = container.select("img")
        for (img in imgs) {
            val candidate = extractImageUrlFromImgTag(img, baseUrl)
            if (candidate.isNotEmpty() && isValidChapterPageImage(candidate)) {
                return candidate
            }
        }
        val pictureSources = container.select("picture source[srcset], picture source[data-srcset]")
        for (srcEl in pictureSources) {
            val rawSet = srcEl.attr("data-srcset").ifBlank { srcEl.attr("srcset") }.trim()
            val candidate = rawSet.split(',').lastOrNull()?.trim()?.substringBefore(' ')?.trim().orEmpty()
            if (candidate.isNotEmpty()) {
                val resolved = normalizeAbsoluteUrl(candidate, baseUrl)
                if (isValidChapterPageImage(resolved)) return resolved
            }
        }
        val bgAttrEls = container.select("[data-bg], [data-background], [data-background-image], [style*=background-image]")
        for (el in bgAttrEls) {
            val rawAttrUrl = listOf(
                el.attr("data-bg"),
                el.attr("data-background"),
                el.attr("data-background-image")
            ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            val candidateUrl = if (rawAttrUrl.isNotEmpty()) {
                rawAttrUrl
            } else {
                CSS_BG_URL_REGEX.find(el.attr("style"))?.groupValues?.getOrNull(1)?.trim().orEmpty()
            }
            if (candidateUrl.isNotEmpty()) {
                val resolved = normalizeAbsoluteUrl(candidateUrl, baseUrl)
                if (isValidChapterPageImage(resolved)) return resolved
            }
        }
        return ""
    }

    private fun extractImageUrlFromImgTag(img: Element, baseUrl: String): String {
        val attrCandidates = listOf(
            "data-src",
            "data-lazy-src",
            "data-original",
            "data-cfsrc",
            "data-url",
            "data-echo",
            "data-bg",
            "data-background-image",
            "src",
            "data-srcset",
            "srcset"
        )
        for (attr in attrCandidates) {
            val raw = img.attr(attr).trim()
            if (raw.isEmpty() || raw.startsWith("data:image", ignoreCase = true)) continue
            val chosen = if (attr.contains("srcset", ignoreCase = true)) {
                raw.split(',').lastOrNull()?.trim()?.substringBefore(' ')?.trim().orEmpty()
            } else {
                raw
            }
            if (chosen.isNotEmpty() && !chosen.startsWith("data:image", ignoreCase = true)) {
                return normalizeAbsoluteUrl(chosen, baseUrl)
            }
        }
        return ""
    }

    private fun isValidChapterPageImage(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.isBlank() || lower.startsWith("data:image")) return false
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        return IGNORED_IMAGE_TOKENS.none { lower.contains(it) }
    }

    internal fun normalizeAbsoluteUrl(raw: String, baseUrl: String = BASE_URL): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val cleanBase = baseUrl.trimEnd('/')
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("/") -> "$cleanBase$trimmed"
            else -> "$cleanBase/$trimmed"
        }
    }

    private fun cleanText(raw: String): String =
        raw.replace(WHITESPACE_REGEX, " ").trim()

    internal fun isValidManhwaReadDocument(html: String): Boolean {
        if (html.isBlank()) return false
        val lower = html.lowercase()
        return lower.contains("manhwaread") ||
            lower.contains("manga-item") ||
            lower.contains("chapterslist") ||
            lower.contains("wp-content") ||
            lower.contains("wp-pagenavi") ||
            lower.contains("wp-manga")
    }

    internal fun isCloudflareChallengeHtml(html: String): Boolean {
        if (html.isBlank()) return false
        val lower = html.lowercase()
        val isInterstitialTitle = (lower.contains("<title") && lower.contains("just a moment")) ||
            lower.contains("attention required! | cloudflare")
        if (isInterstitialTitle) return true

        val hasRealSiteContent = lower.contains("manga-item") ||
            lower.contains("chapterslist") ||
            lower.contains("chapter-item") ||
            lower.contains("chapterdata") ||
            lower.contains("mangasummary") ||
            lower.contains("wp-manga-chapter")
        if (hasRealSiteContent) return false

        return lower.contains("cf-browser-verification") ||
            lower.contains("cf-turnstile") ||
            lower.contains("cf-chl-widget") ||
            lower.contains("challenge-running") ||
            lower.contains("challenge-form") ||
            lower.contains("challenge-stage") ||
            lower.contains("turnstile-wrapper") ||
            lower.contains("cdn-cgi/challenge-platform") ||
            lower.contains("_cf_chl_opt") ||
            lower.contains("challenges.cloudflare.com") ||
            lower.contains("checking if the site connection is secure") ||
            lower.contains("enable javascript and cookies to continue") ||
            lower.contains("verify you are human")
    }

    private fun isInteractiveTurnstileHtml(html: String): Boolean {
        if (!isCloudflareChallengeHtml(html)) return false
        val lower = html.lowercase()
        return lower.contains("cf-turnstile") ||
            lower.contains("cf-chl-widget") ||
            lower.contains("challenges.cloudflare.com/turnstile") ||
            lower.contains("verify you are human")
    }

    private fun looksLikeLoadedPage(html: String): Boolean {
        if (html.isBlank() || isCloudflareChallengeHtml(html)) return false
        if (isValidManhwaReadDocument(html)) return true
        return html.length > 1500 && html.contains("<a", ignoreCase = true)
    }

    private fun manhwaHeaders(referer: String): Map<String, String> = mapOf(
        "Referer" to referer,
        "User-Agent" to effectiveUserAgent()
    )

    fun saveWebViewSession(url: String, userAgent: String?) {
        val cleanUa = sanitizeWebViewUserAgent(userAgent)
        if (!cleanUa.isNullOrBlank()) {
            webViewSolvedUserAgent = cleanUa
        }
        val solvedAt = System.currentTimeMillis()
        lastWebViewSessionSolvedAtMs = solvedAt
        lastHeadlessCfFailureAtMs = 0L
        appContext?.let { ctx ->
            runCatching {
                val prefs = ctx.getSharedPreferences(CF_PREFS_NAME, Context.MODE_PRIVATE)
                val editor = prefs.edit().putLong(KEY_SOLVED_AT_MS, solvedAt)
                if (!cleanUa.isNullOrBlank()) {
                    editor.putString(KEY_SOLVED_UA, cleanUa)
                }
                editor.apply()
            }
        }
        syncCookieManagerToOkHttp(url)
    }

    private fun syncCookieManagerToOkHttp(url: String): Boolean {
        var foundClearance = false
        runCatching {
            val cm = CookieManager.getInstance()
            cm.flush()
            val urlsToSync = listOfNotNull(
                url.takeIf { it.isNotBlank() },
                "$BASE_URL/",
                "$MIRROR_BASE_URL/",
                "https://cdn.manhwaread.com/"
            ).distinct()
            for (target in urlsToSync) {
                val cookieStr = cm.getCookie(target) ?: continue
                if (cookieStr.contains("cf_clearance=", ignoreCase = true)) {
                    foundClearance = true
                }
                val httpUrl = target.toHttpUrlOrNull() ?: continue
                val cookiesList = cookieStr.split(";").mapNotNull {
                    Cookie.parse(httpUrl, it.trim())
                }
                if (cookiesList.isNotEmpty()) {
                    NetworkClient.okHttpClient.cookieJar.saveFromResponse(httpUrl, cookiesList)
                }
            }
        }
        return foundClearance
    }

    private fun restorePersistedSessionIfNeeded(context: Context) {
        if (!sessionRestoreAttempted.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        if (appContext == null) {
            appContext = appCtx
        }
        var savedAt = 0L
        runCatching {
            val prefs = appCtx.getSharedPreferences(CF_PREFS_NAME, Context.MODE_PRIVATE)
            val savedUa = sanitizeWebViewUserAgent(prefs.getString(KEY_SOLVED_UA, null))
            savedAt = prefs.getLong(KEY_SOLVED_AT_MS, 0L)
            if (!savedUa.isNullOrBlank() && webViewSolvedUserAgent == null) {
                webViewSolvedUserAgent = savedUa
            }
        }
        val hasClearanceOnDisk = syncCookieManagerToOkHttp("$BASE_URL/")
        if (hasClearanceOnDisk) {
            val now = System.currentTimeMillis()
            val isFresh = savedAt > 0L && (now - savedAt) < PERSISTED_SESSION_MAX_AGE_MS
            lastWebViewSessionSolvedAtMs = if (isFresh) savedAt else (now - 60_000L)
        } else {
            lastWebViewSessionSolvedAtMs = 0L
        }
    }

    private fun invalidateExpiredSession() {
        lastWebViewSessionSolvedAtMs = 0L
        appContext?.let { ctx ->
            runCatching {
                ctx.getSharedPreferences(CF_PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_SOLVED_AT_MS)
                    .apply()
            }
        }
        destroyWarmWebViewAsync()
    }

    private fun destroyWarmWebViewAsync() {
        val existing = warmWebView
        warmWebView = null
        warmWebViewOrigin = ""
        warmBridgeCallbacks.values.forEach { it.cancel() }
        warmBridgeCallbacks.clear()
        if (existing != null) {
            Handler(Looper.getMainLooper()).post {
                runCatching { existing.stopLoading() }
                runCatching {
                    existing.webViewClient = WebViewClient()
                    existing.webChromeClient = null
                    existing.removeJavascriptInterface("__ManhwaNetBridge")
                    existing.removeAllViews()
                    existing.destroy()
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWarmWebView(
        originBase: String,
        context: Context
    ): WebView? = warmWebViewMutex.withLock {
        val current = warmWebView
        if (current != null && warmWebViewOrigin.equals(originBase, ignoreCase = true)) {
            return@withLock current
        }

        val ready = withContext(Dispatchers.Main) {
            if (warmWebView != null) {
                runCatching {
                    warmWebView?.stopLoading()
                    warmWebView?.destroy()
                }
                warmWebView = null
                warmWebViewOrigin = ""
            }
            suspendCancellableCoroutine<WebView?> { continuation ->
                var wvRef: WebView? = null
                var completed = false
                val handler = Handler(Looper.getMainLooper())
                val timeoutRunnable = Runnable {
                    if (!completed) {
                        completed = true
                        runCatching { wvRef?.stopLoading(); wvRef?.destroy() }
                        wvRef = null
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
                try {
                    val wv = WebView(context.applicationContext)
                    wvRef = wv
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(wv, true)

                    val settings = wv.settings
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.loadsImagesAutomatically = false
                    settings.blockNetworkImage = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    sanitizeWebViewUserAgent(settings.userAgentString)?.let { cleanUa ->
                        settings.userAgentString = cleanUa
                    }

                    wv.addJavascriptInterface(WarmNetBridge(), "__ManhwaNetBridge")
                    wv.webChromeClient = android.webkit.WebChromeClient()

                    handler.postDelayed(timeoutRunnable, 8_000L)

                    wv.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                            if (completed || view == null || loadedUrl == "about:blank") return
                            val title = runCatching { view.title.orEmpty() }.getOrDefault("")
                            if (title.contains("Just a moment", ignoreCase = true) ||
                                title.contains("Attention Required", ignoreCase = true)
                            ) {
                                return
                            }
                            view.evaluateJavascript(
                                "(function(){ return document.documentElement ? document.documentElement.outerHTML : ''; })();"
                            ) { htmlJson ->
                                if (completed) return@evaluateJavascript
                                val rawHtml = decodeJsString(htmlJson)
                                if (rawHtml.isNotBlank() && !isCloudflareChallengeHtml(rawHtml)) {
                                    completed = true
                                    handler.removeCallbacks(timeoutRunnable)
                                    warmWebView = view
                                    warmWebViewOrigin = originBase
                                    saveWebViewSession(loadedUrl ?: originBase, runCatching { view.settings.userAgentString }.getOrNull())
                                    if (continuation.isActive) continuation.resume(view)
                                } else if (isCloudflareChallengeHtml(rawHtml)) {
                                    invalidateExpiredSession()
                                    completed = true
                                    handler.removeCallbacks(timeoutRunnable)
                                    runCatching { view.stopLoading(); view.destroy() }
                                    if (continuation.isActive) continuation.resume(null)
                                }
                            }
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: android.webkit.RenderProcessGoneDetail?
                        ): Boolean {
                            if (!completed) {
                                completed = true
                                handler.removeCallbacks(timeoutRunnable)
                                if (continuation.isActive) continuation.resume(null)
                            }
                            destroyWarmWebViewAsync()
                            return true
                        }
                    }

                    continuation.invokeOnCancellation {
                        handler.removeCallbacks(timeoutRunnable)
                        handler.post {
                            if (!completed) {
                                runCatching { wvRef?.stopLoading(); wvRef?.destroy() }
                            }
                        }
                    }

                    wv.loadUrl("${originBase.trimEnd('/')}/")
                } catch (_: Throwable) {
                    handler.removeCallbacks(timeoutRunnable)
                    runCatching { wvRef?.destroy() }
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
        ready
    }

    private suspend fun fetchViaWarmWebView(
        url: String,
        method: String = "GET",
        formFields: Map<String, String>? = null,
        context: Context,
        timeoutMs: Long = 9_500L
    ): String? {
        val originBase = when {
            url.startsWith(BASE_URL, ignoreCase = true) -> BASE_URL
            url.startsWith(MIRROR_BASE_URL, ignoreCase = true) -> MIRROR_BASE_URL
            else -> return null
        }
        val wv = ensureWarmWebView(originBase, context) ?: return null
        val reqId = "m_${warmReqCounter.incrementAndGet()}"
        val deferred = CompletableDeferred<Pair<Int, String>>()
        warmBridgeCallbacks[reqId] = deferred

        val bodyEncoded = formFields?.entries?.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }.orEmpty()

        val js = if (method.equals("POST", ignoreCase = true)) {
            """
            (function() {
                fetch(${JSONObject.quote(url)}, {
                    method: 'POST',
                    credentials: 'include',
                    headers: {
                        'Content-Type': 'application/x-www-form-urlencoded; charset=UTF-8',
                        'X-Requested-With': 'XMLHttpRequest'
                    },
                    body: ${JSONObject.quote(bodyEncoded)}
                }).then(function(r) {
                    return r.text().then(function(t) {
                        window.__ManhwaNetBridge.onFetchResult(${JSONObject.quote(reqId)}, r.status, t || '');
                    });
                }).catch(function() {
                    window.__ManhwaNetBridge.onFetchResult(${JSONObject.quote(reqId)}, 0, '');
                });
            })();
            """.trimIndent()
        } else {
            """
            (function() {
                fetch(${JSONObject.quote(url)}, {
                    method: 'GET',
                    credentials: 'include'
                }).then(function(r) {
                    return r.text().then(function(t) {
                        window.__ManhwaNetBridge.onFetchResult(${JSONObject.quote(reqId)}, r.status, t || '');
                    });
                }).catch(function() {
                    window.__ManhwaNetBridge.onFetchResult(${JSONObject.quote(reqId)}, 0, '');
                });
            })();
            """.trimIndent()
        }

        withContext(Dispatchers.Main) {
            runCatching {
                wv.evaluateJavascript(js, null)
            }.onFailure {
                warmBridgeCallbacks.remove(reqId)?.complete(0 to "")
            }
        }

        val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
        warmBridgeCallbacks.remove(reqId)
        val status = result?.first ?: 0
        val body = result?.second.orEmpty()
        if (status in 200..299 && body.isNotBlank() && !isCloudflareChallengeHtml(body)) {
            return body
        }
        if (status == 403 || status == 503 || isCloudflareChallengeHtml(body)) {
            invalidateExpiredSession()
        }
        return null
    }

    internal fun tryFetchProtectedImageResponse(
        request: Request,
        failedResponse: Response
    ): Response? {
        val ctx = appContext ?: return null
        restorePersistedSessionIfNeeded(ctx)
        if (lastWebViewSessionSolvedAtMs <= 0L) return null
        val url = request.url.toString()
        val originBase = when {
            url.startsWith(BASE_URL, ignoreCase = true) -> BASE_URL
            url.startsWith(MIRROR_BASE_URL, ignoreCase = true) -> MIRROR_BASE_URL
            else -> return null
        }

        val fetched = runCatching {
            runBlocking {
                withTimeoutOrNull(8_000L) {
                    val wv = ensureWarmWebView(originBase, ctx) ?: return@withTimeoutOrNull null
                    val reqId = "img_${warmReqCounter.incrementAndGet()}"
                    val deferred = CompletableDeferred<Pair<Int, String>>()
                    warmBridgeCallbacks[reqId] = deferred
                    val js = """
                        (function() {
                            fetch(${JSONObject.quote(url)}, {
                                method: 'GET',
                                credentials: 'include'
                            }).then(function(r) {
                                if (!r.ok) {
                                    window.__ManhwaNetBridge.onFetchResult(${JSONObject.quote(reqId)}, r.status, '');
                                    return;
                                }
                                var ct = r.headers.get('content-type') || 'image/jpeg';
                                return r.blob().then(function(blob) {
                                    var reader = new FileReader();
                                    reader.onloadend = function() {
                                        var res = reader.result || '';
                                        window.__ManhwaNetBridge.onFetchResult(${JSONObject.quote(reqId)}, r.status, ct + '|' + res);
                                    };
                                    reader.onerror = function() {
                                        window.__ManhwaNetBridge.onFetchResult(${JSONObject.quote(reqId)}, 0, '');
                                    };
                                    reader.readAsDataURL(blob);
                                });
                            }).catch(function() {
                                window.__ManhwaNetBridge.onFetchResult(${JSONObject.quote(reqId)}, 0, '');
                            });
                        })();
                    """.trimIndent()
                    withContext(Dispatchers.Main) {
                        runCatching { wv.evaluateJavascript(js, null) }
                            .onFailure { warmBridgeCallbacks.remove(reqId)?.complete(0 to "") }
                    }
                    val res = deferred.await()
                    warmBridgeCallbacks.remove(reqId)
                    res
                }
            }
        }.getOrNull() ?: return null

        val status = fetched.first
        val payload = fetched.second
        if (status !in 200..299 || !payload.contains("|")) return null
        val ct = payload.substringBefore("|").trim().ifBlank { "image/jpeg" }
        val dataUrl = payload.substringAfter("|")
        val base64Part = dataUrl.substringAfter("base64,", "")
        if (base64Part.isBlank()) return null
        val bytes = runCatching { Base64.getDecoder().decode(base64Part) }.getOrNull() ?: return null
        if (bytes.size <= 64) return null

        runCatching { failedResponse.close() }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .header("Content-Type", ct)
            .body(bytes.toResponseBody(ct.toMediaTypeOrNull()))
            .build()
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return if (raw.startsWith("\"") && raw.endsWith("\"")) {
            runCatching {
                org.json.JSONTokener(raw).nextValue().toString()
            }.getOrDefault(raw)
        } else {
            raw
        }
    }

    private suspend fun fetchHtmlResilient(
        url: String,
        referer: String,
        context: Context?
    ): String {
        if (context != null) {
            restorePersistedSessionIfNeeded(context)
        }
        val bypassKey = url.trim().trimEnd('/')
        verifiedHtmlBypassCache.get(bypassKey)?.let { preVerified ->
            if (!isCloudflareChallengeHtml(preVerified)) {
                verifiedHtmlBypassCache.remove(bypassKey)
                return preVerified
            }
        }

        var httpFailure: Exception? = null
        try {
            val html = NetworkClient.getHtml(url = url, headers = manhwaHeaders(referer))
            if (html.isNotBlank() && !isCloudflareChallengeHtml(html)) {
                return html
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            httpFailure = e
        }

        if (context != null) {
            // Fast path: if a WebView session was already solved, reuse warm WebView same-origin fetch()
            // so we share Chromium's TLS fingerprint + cf_clearance without spawning a new WebView.
            if (lastWebViewSessionSolvedAtMs > 0L) {
                val warmHtml = fetchViaWarmWebView(url = url, context = context)
                if (!warmHtml.isNullOrBlank() && !isCloudflareChallengeHtml(warmHtml)) {
                    lastHeadlessCfFailureAtMs = 0L
                    return warmHtml
                }
            }

            val webHtml = cfBypassMutex.withLock {
                verifiedHtmlBypassCache.get(bypassKey)?.let { preVerified ->
                    if (!isCloudflareChallengeHtml(preVerified)) {
                        verifiedHtmlBypassCache.remove(bypassKey)
                        return@withLock preVerified
                    }
                }

                val retryDirect = runCatching {
                    NetworkClient.getHtml(url = url, headers = manhwaHeaders(referer), useConditionalCache = false)
                }.getOrNull()
                if (!retryDirect.isNullOrBlank() && !isCloudflareChallengeHtml(retryDirect)) {
                    retryDirect
                } else {
                    if (lastWebViewSessionSolvedAtMs > 0L) {
                        val warmHtml = fetchViaWarmWebView(url = url, context = context)
                        if (!warmHtml.isNullOrBlank() && !isCloudflareChallengeHtml(warmHtml)) {
                            lastHeadlessCfFailureAtMs = 0L
                            return@withLock warmHtml
                        }
                    }

                    val now = System.currentTimeMillis()
                    val recentlyFailedCf = (now - lastHeadlessCfFailureAtMs) < 12_000L &&
                        lastWebViewSessionSolvedAtMs < lastHeadlessCfFailureAtMs
                    if (recentlyFailedCf) {
                        throw CloudflareChallengeException(
                            "Cloudflare verification required on manhwaread.com. Tap Verify Site to continue."
                        )
                    }
                    val loaded = fetchHtmlWithWebView(url = url, context = context)
                    if (loaded.isNotBlank() && !isCloudflareChallengeHtml(loaded)) {
                        lastHeadlessCfFailureAtMs = 0L
                        loaded
                    } else {
                        lastHeadlessCfFailureAtMs = System.currentTimeMillis()
                        throw CloudflareChallengeException(
                            "Cloudflare verification required on manhwaread.com. Tap Verify Site to continue."
                        )
                    }
                }
            }
            if (webHtml.isNotBlank() && !isCloudflareChallengeHtml(webHtml)) {
                return webHtml
            }
        }

        val errMsg = httpFailure?.message.orEmpty()
        if (errMsg.contains("403") || errMsg.contains("503") || httpFailure == null) {
            throw CloudflareChallengeException("Cloudflare verification required on manhwaread.com. Tap Verify Site to continue.")
        }
        throw httpFailure
    }

    private suspend fun postForm(
        url: String,
        referer: String,
        formFields: Map<String, String>
    ): String = withContext(Dispatchers.IO) {
        val formBuilder = FormBody.Builder()
        formFields.forEach { (k, v) -> formBuilder.add(k, v) }
        val request = Request.Builder()
            .url(url)
            .post(formBuilder.build())
            .header("Referer", referer)
            .header("Origin", BASE_URL)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Accept", "*/*")
            .header("User-Agent", effectiveUserAgent())
            .build()

        val client = NetworkClient.okHttpClient.newBuilder()
            .callTimeout(18, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .build()
        try {
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) {
                    throw Exception("HTTP ${response.code}")
                }
                response.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val ctx = appContext
            if (ctx != null && lastWebViewSessionSolvedAtMs > 0L) {
                val warmResult = fetchViaWarmWebView(
                    url = url,
                    method = "POST",
                    formFields = formFields,
                    context = ctx
                )
                if (!warmResult.isNullOrBlank()) {
                    return@withContext warmResult
                }
            }
            throw e
        }
    }

    private fun promoteToWarmWebView(
        webView: WebView,
        host: FrameLayout?,
        resolvedUrl: String
    ): Boolean {
        val targetOrigin = when {
            resolvedUrl.startsWith(BASE_URL, ignoreCase = true) -> BASE_URL
            resolvedUrl.startsWith(MIRROR_BASE_URL, ignoreCase = true) -> MIRROR_BASE_URL
            else -> return false
        }
        return runCatching {
            runCatching { (webView.parent as? ViewGroup)?.removeView(webView) }
            if (host != null) {
                runCatching { (host.parent as? ViewGroup)?.removeView(host) }
            }
            webView.webChromeClient = null
            webView.settings.loadsImagesAutomatically = false
            webView.settings.blockNetworkImage = true
            runCatching { webView.removeJavascriptInterface("__ManhwaNetBridge") }
            webView.addJavascriptInterface(WarmNetBridge(), "__ManhwaNetBridge")
            webView.webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: android.webkit.RenderProcessGoneDetail?
                ): Boolean {
                    destroyWarmWebViewAsync()
                    return true
                }
            }
            val previousWarm = warmWebView
            warmWebView = webView
            warmWebViewOrigin = targetOrigin
            if (previousWarm != null && previousWarm !== webView) {
                runCatching {
                    previousWarm.stopLoading()
                    previousWarm.webViewClient = WebViewClient()
                    previousWarm.webChromeClient = null
                    previousWarm.removeJavascriptInterface("__ManhwaNetBridge")
                    previousWarm.removeAllViews()
                    previousWarm.destroy()
                }
            }
            true
        }.getOrDefault(false)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun fetchHtmlWithWebView(
        url: String,
        context: Context
    ): String = webViewSemaphore.withPermit {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                var webViewRef: WebView? = null
                var hostContainerRef: FrameLayout? = null
                var isDestroyed = false
                var isCompleted = false
                var pollGeneration = 0
                val handler = Handler(Looper.getMainLooper())

                fun safeCleanup() {
                    if (isDestroyed) return
                    isDestroyed = true
                    val wv = webViewRef
                    webViewRef = null
                    val host = hostContainerRef
                    hostContainerRef = null
                    if (wv != null) {
                        runCatching { wv.stopLoading() }
                        runCatching {
                            wv.webViewClient = WebViewClient()
                            wv.webChromeClient = null
                            wv.removeAllViews()
                            (wv.parent as? ViewGroup)?.removeView(wv)
                            wv.destroy()
                        }
                    }
                    if (host != null) {
                        runCatching {
                            (host.parent as? ViewGroup)?.removeView(host)
                        }
                    }
                }

                val timeoutRunnable = Runnable {
                    if (!isCompleted) {
                        isCompleted = true
                        safeCleanup()
                        if (continuation.isActive) continuation.resume("")
                    }
                }

                fun extractReadyDom(view: WebView?, loadedUrl: String?, attempt: Int, generation: Int) {
                    if (isCompleted || isDestroyed || view == null || generation != pollGeneration) return
                    val title = runCatching { view.title.orEmpty() }.getOrDefault("")
                    if (title.contains("Just a moment", ignoreCase = true) ||
                        title.contains("cf-browser-verification", ignoreCase = true) ||
                        title.contains("Attention Required", ignoreCase = true)
                    ) {
                        if (attempt >= 14) {
                            // Inspect DOM after Managed Challenge PoW window to detect stuck interactive Turnstile
                            runCatching {
                                view.evaluateJavascript(
                                    "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
                                ) { htmlJson ->
                                    if (isCompleted || isDestroyed || generation != pollGeneration) return@evaluateJavascript
                                    val probeHtml = decodeJsString(htmlJson)
                                    if (isInteractiveTurnstileHtml(probeHtml)) {
                                        isCompleted = true
                                        handler.removeCallbacks(timeoutRunnable)
                                        safeCleanup()
                                        if (continuation.isActive) continuation.resume("")
                                    } else if (attempt < 20) {
                                        handler.postDelayed(
                                            { extractReadyDom(view, loadedUrl, attempt + 1, generation) },
                                            750L
                                        )
                                    } else {
                                        isCompleted = true
                                        handler.removeCallbacks(timeoutRunnable)
                                        safeCleanup()
                                        if (continuation.isActive) continuation.resume("")
                                    }
                                }
                            }.onFailure {
                                if (attempt < 20) {
                                    handler.postDelayed(
                                        { extractReadyDom(view, loadedUrl, attempt + 1, generation) },
                                        750L
                                    )
                                }
                            }
                        } else {
                            handler.postDelayed(
                                { extractReadyDom(view, loadedUrl, attempt + 1, generation) },
                                750L
                            )
                        }
                        return
                    }

                    runCatching {
                        view.evaluateJavascript(
                            "(function() { return document.documentElement ? document.documentElement.outerHTML : ''; })();"
                        ) { htmlJson ->
                            if (isCompleted || isDestroyed || generation != pollGeneration) return@evaluateJavascript
                            val rawHtml = decodeJsString(htmlJson)

                            if (!looksLikeLoadedPage(rawHtml)) {
                                if (attempt >= 14 && isInteractiveTurnstileHtml(rawHtml)) {
                                    isCompleted = true
                                    handler.removeCallbacks(timeoutRunnable)
                                    safeCleanup()
                                    if (continuation.isActive) continuation.resume("")
                                    return@evaluateJavascript
                                }
                                if (attempt < 20) {
                                    handler.postDelayed(
                                        { extractReadyDom(view, loadedUrl, attempt + 1, generation) },
                                        750L
                                    )
                                } else {
                                    isCompleted = true
                                    handler.removeCallbacks(timeoutRunnable)
                                    safeCleanup()
                                    if (continuation.isActive) continuation.resume("")
                                }
                                return@evaluateJavascript
                            }

                            isCompleted = true
                            handler.removeCallbacks(timeoutRunnable)

                            val nativeUa = runCatching { view.settings.userAgentString }.getOrNull()
                            val resolvedUrl = loadedUrl ?: url
                            val promoted = promoteToWarmWebView(view, hostContainerRef, resolvedUrl)
                            if (promoted) {
                                webViewRef = null
                                hostContainerRef = null
                            } else {
                                safeCleanup()
                            }
                            saveWebViewSession(resolvedUrl, nativeUa)

                            if (continuation.isActive) continuation.resume(rawHtml)
                        }
                    }.onFailure {
                        if (!isCompleted) {
                            isCompleted = true
                            handler.removeCallbacks(timeoutRunnable)
                            safeCleanup()
                            if (continuation.isActive) continuation.resume("")
                        }
                    }
                }

                try {
                    val webView = WebView(context.applicationContext)
                    webViewRef = webView

                    val liveActivity = getLiveActivity()
                    val contentRoot = liveActivity?.findViewById<ViewGroup>(android.R.id.content)
                    val decorGroup = liveActivity?.window?.decorView as? ViewGroup
                    if (contentRoot != null && contentRoot.childCount > 0) {
                        val host = FrameLayout(context.applicationContext).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            alpha = 1.0f
                            translationX = 0f
                            isFocusable = false
                            isFocusableInTouchMode = false
                            isClickable = false
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }
                        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        host.addView(
                            webView,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        )
                        contentRoot.addView(host, 0)
                        hostContainerRef = host
                    } else if (decorGroup != null) {
                        val host = FrameLayout(context.applicationContext).apply {
                            layoutParams = ViewGroup.LayoutParams(1080, 1920)
                            translationX = -2000f
                            alpha = 1.0f
                            isFocusable = false
                            isFocusableInTouchMode = false
                            isClickable = false
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        }
                        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        host.addView(webView, ViewGroup.LayoutParams(1080, 1920))
                        decorGroup.addView(host)
                        hostContainerRef = host
                    } else {
                        webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                        webView.measure(
                            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY)
                        )
                        webView.layout(0, 0, 1080, 1920)
                    }

                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)
                    cookieManager.setAcceptThirdPartyCookies(webView, true)

                    val settings: WebSettings = webView.settings
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.loadsImagesAutomatically = true
                    settings.blockNetworkImage = false
                    settings.mediaPlaybackRequiresUserGesture = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                    sanitizeWebViewUserAgent(settings.userAgentString)?.let { cleanUa ->
                        settings.userAgentString = cleanUa
                    }

                    webView.webChromeClient = android.webkit.WebChromeClient()

                    handler.postDelayed(timeoutRunnable, 17_000L)

                    webView.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                            if (isCompleted || isDestroyed) return
                            if (loadedUrl == "about:blank") return
                            val gen = ++pollGeneration
                            extractReadyDom(view, loadedUrl, 0, gen)
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?
                        ) {
                            val errCode = error?.errorCode ?: 0
                            // Ignore -1 / -3 (ERR_ABORTED) triggered during normal JS challenge redirects
                            if (request?.isForMainFrame == true &&
                                errCode != ERROR_CONNECT &&
                                errCode != ERROR_HOST_LOOKUP &&
                                errCode != ERROR_TIMEOUT
                            ) {
                                return
                            }
                            if (request?.isForMainFrame == true && !isCompleted) {
                                isCompleted = true
                                handler.removeCallbacks(timeoutRunnable)
                                safeCleanup()
                                if (continuation.isActive) continuation.resume("")
                            }
                        }

                        @SuppressLint("WebViewClientOnReceivedSslError")
                        override fun onReceivedSslError(
                            view: WebView?,
                            handlerSsl: SslErrorHandler?,
                            error: SslError?
                        ) {
                            handlerSsl?.cancel()
                        }

                        override fun onRenderProcessGone(
                            view: WebView?,
                            detail: android.webkit.RenderProcessGoneDetail?
                        ): Boolean {
                            if (!isCompleted) {
                                isCompleted = true
                                handler.removeCallbacks(timeoutRunnable)
                                safeCleanup()
                                if (continuation.isActive) continuation.resume("")
                            }
                            return true
                        }
                    }

                    continuation.invokeOnCancellation {
                        handler.removeCallbacks(timeoutRunnable)
                        handler.post { safeCleanup() }
                    }

                    webView.loadUrl(url)
                } catch (_: Throwable) {
                    handler.removeCallbacks(timeoutRunnable)
                    safeCleanup()
                    if (continuation.isActive) continuation.resume("")
                }
            }
        }
    }
}
