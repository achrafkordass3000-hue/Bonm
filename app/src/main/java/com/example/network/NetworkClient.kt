package com.example.network

import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object NetworkClient {
    const val DEFAULT_BROWSER_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()
    private val sharedConnectionPool = ConnectionPool(8, 2, TimeUnit.MINUTES)

    private val defaultDispatcher: Dispatcher by lazy {
        Dispatcher().apply {
            maxRequests = 40
            maxRequestsPerHost = 10
        }
    }

    private val graphqlDispatcher: Dispatcher by lazy {
        Dispatcher().apply {
            maxRequests = 24
            maxRequestsPerHost = 8
        }
    }

    val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val (v4, v6) = all.partition { it is Inet4Address }
            return v4 + v6
        }
    }

    fun seedCookie(urlStr: String, name: String, value: String, domain: String) {
        val httpUrl = urlStr.toHttpUrlOrNull() ?: return
        val cookie = Cookie.Builder()
            .name(name)
            .value(value)
            .domain(domain.trimStart('.'))
            .path("/")
            .expiresAt(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(30))
            .build()
        inMemoryCookieJar.saveFromResponse(httpUrl, listOf(cookie))
    }

    fun getCookieHeader(urlStr: String): String? {
        val httpUrl = urlStr.toHttpUrlOrNull() ?: return null
        val cookies = inMemoryCookieJar.loadForRequest(httpUrl)
        if (cookies.isEmpty()) return null
        return cookies.joinToString("; ") { "${it.name}=${it.value}" }
    }

    private data class ConditionalHttpCacheEntry(
        val etag: String?,
        val lastModified: String?,
        val body: String,
        val cachedAtMs: Long = System.currentTimeMillis()
    )

    private val conditionalHttpCache = com.example.util.BoundedTtlCache<String, ConditionalHttpCacheEntry>(
        maxEntries = 48,
        ttlMs = 15L * 60L * 1000L
    )

    fun clearTransientCaches() {
        conditionalHttpCache.clear()
        val now = System.currentTimeMillis()
        val iter = cookieStore.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            synchronized(entry.value) {
                entry.value.removeAll { it.expiresAt <= now }
                if (entry.value.isEmpty()) {
                    iter.remove()
                }
            }
        }
    }

    private val inMemoryCookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val now = System.currentTimeMillis()
            val list = cookieStore.getOrPut(url.host) { mutableListOf() }
            synchronized(list) {
                list.removeAll { it.expiresAt <= now }
                for (c in cookies) {
                    list.removeAll { it.name == c.name }
                    if (c.expiresAt > now) {
                        list.add(c)
                    }
                }
                if (list.size > 64) {
                    list.subList(0, list.size - 64).clear()
                }
            }
            if (cookieStore.size > 128) {
                clearTransientCaches()
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            val matched = mutableListOf<Cookie>()
            val host = url.host.lowercase()
            for ((storedHost, list) in cookieStore) {
                if (host == storedHost.lowercase() || host.endsWith(".${storedHost.lowercase()}")) {
                    synchronized(list) {
                        list.removeAll { it.expiresAt <= now }
                        matched.addAll(list)
                    }
                }
            }
            return matched.distinctBy { it.name }
        }
    }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(defaultDispatcher)
            .dns(ipv4FirstDns)
            .connectionPool(sharedConnectionPool)
            .cookieJar(inMemoryCookieJar)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val requestBuilder = original.newBuilder()
                val host = original.url.host
                val effectiveUa = original.header("User-Agent")
                    ?: if (host.contains("manhwaread", ignoreCase = true)) {
                        ManhwaReadScraper.effectiveUserAgent()
                    } else {
                        DEFAULT_BROWSER_UA
                    }
                if (original.header("User-Agent") == null) {
                    requestBuilder.header("User-Agent", effectiveUa)
                }
                val pathLower = original.url.encodedPath.lowercase()
                val isImageRequest = pathLower.endsWith(".jpg") ||
                    pathLower.endsWith(".jpeg") ||
                    pathLower.endsWith(".png") ||
                    pathLower.endsWith(".webp") ||
                    pathLower.endsWith(".gif") ||
                    pathLower.endsWith(".svg") ||
                    pathLower.contains("/contentthumbs/") ||
                    pathLower.contains("/images/")

                val isSubtitleOrManifestRequest = pathLower.endsWith(".ass") ||
                    pathLower.endsWith(".ssa") ||
                    pathLower.endsWith(".vtt") ||
                    pathLower.endsWith(".srt") ||
                    pathLower.endsWith(".m3u8") ||
                    pathLower.endsWith(".mpd")

                val existingAccept = original.header("Accept")
                val isAjaxRequest = original.header("X-Requested-With")
                    .equals("XMLHttpRequest", ignoreCase = true) ||
                    (existingAccept?.contains("application/json", ignoreCase = true) == true)

                if (existingAccept == null) {
                    if (isImageRequest) {
                        requestBuilder.header("Accept", "image/webp,image/apng,image/svg+xml,image/jpeg,image/png,image/*;q=0.8,*/*;q=0.5")
                    } else if (isSubtitleOrManifestRequest) {
                        requestBuilder.header("Accept", "*/*")
                    } else {
                        requestBuilder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,image/apng,*/*;q=0.8")
                    }
                } else if (existingAccept.contains("image/avif", ignoreCase = true) || existingAccept.contains("image/heif", ignoreCase = true)) {
                    val sanitizedAccept = existingAccept
                        .replace("image/avif,", "", ignoreCase = true)
                        .replace("image/heif,", "", ignoreCase = true)
                        .replace("image/heic,", "", ignoreCase = true)
                    requestBuilder.header("Accept", sanitizedAccept)
                }
                if (original.header("Accept-Language") == null) {
                    requestBuilder.header("Accept-Language", "en-US,en;q=0.9")
                }

                if (effectiveUa.contains("Android", ignoreCase = true)) {
                    val chromeMajor = Regex("""Chrome/(\d+)""").find(effectiveUa)?.groupValues?.getOrNull(1) ?: "128"
                    val brandName = if (effectiveUa.contains("; wv", ignoreCase = true)) {
                        "Android WebView"
                    } else {
                        "Google Chrome"
                    }
                    requestBuilder
                        .header("Sec-Ch-Ua", "\"Chromium\";v=\"$chromeMajor\", \"Not;A=Brand\";v=\"24\", \"$brandName\";v=\"$chromeMajor\"")
                        .header("Sec-Ch-Ua-Mobile", "?1")
                        .header("Sec-Ch-Ua-Platform", "\"Android\"")
                } else {
                    requestBuilder
                        .header("Sec-Ch-Ua", "\"Chromium\";v=\"128\", \"Not;A=Brand\";v=\"24\", \"Google Chrome\";v=\"128\"")
                        .header("Sec-Ch-Ua-Mobile", "?0")
                        .header("Sec-Ch-Ua-Platform", "\"Windows\"")
                }

                if (original.header("Sec-Fetch-Dest") == null && original.header("Sec-Fetch-Mode") == null) {
                    if (isImageRequest) {
                        requestBuilder
                            .header("Sec-Fetch-Dest", "image")
                            .header("Sec-Fetch-Mode", "no-cors")
                            .header("Sec-Fetch-Site", "cross-site")
                    } else if (isAjaxRequest) {
                        requestBuilder
                            .header("Sec-Fetch-Dest", "empty")
                            .header("Sec-Fetch-Mode", "cors")
                            .header("Sec-Fetch-Site", "same-origin")
                    } else if (isSubtitleOrManifestRequest) {
                        requestBuilder
                            .header("Sec-Fetch-Dest", "empty")
                            .header("Sec-Fetch-Mode", "cors")
                            .header("Sec-Fetch-Site", "cross-site")
                    } else {
                        requestBuilder
                            .header("Sec-Fetch-Dest", "document")
                            .header("Sec-Fetch-Mode", "navigate")
                            .header("Sec-Fetch-Site", "none")
                            .header("Sec-Fetch-User", "?1")
                            .header("Upgrade-Insecure-Requests", "1")
                    }
                }

                if (host.contains("sexmex", ignoreCase = true) || host.contains("sexmex-cdn", ignoreCase = true)) {
                    requestBuilder.header("Referer", "https://sexmex.xxx/")
                } else if (host.contains("phncdn", ignoreCase = true) || host.contains("pornhub", ignoreCase = true)) {
                    requestBuilder.header("Referer", "https://www.pornhub.com/")
                } else if (host.contains("dmm.co.jp", ignoreCase = true) || host.contains("r18.com", ignoreCase = true)) {
                    if (original.header("Referer") == null) {
                        requestBuilder.header("Referer", "https://www.dmm.co.jp/")
                    }
                } else if (host.contains("pawchive.pw", ignoreCase = true)) {
                    if (original.header("Referer") == null) {
                        requestBuilder.header("Referer", "https://pawchive.pw/")
                    }
                } else if (host.contains("manhwaread", ignoreCase = true)) {
                    if (original.header("Referer") == null) {
                        requestBuilder.header("Referer", "https://manhwaread.com/")
                    }
                }

                val request = requestBuilder.build()
                val response = chain.proceed(request)
                if ((response.code == 403 || response.code == 503) &&
                    isImageRequest &&
                    host.contains("manhwaread", ignoreCase = true)
                ) {
                    val webViewImageResponse = ManhwaReadScraper.tryFetchProtectedImageResponse(request, response)
                    if (webViewImageResponse != null) {
                        return@addInterceptor webViewImageResponse
                    }
                }
                response
            }
            .build()
    }

    /**
     * Dedicated streaming HTTP client for ExoPlayer and stream reachability probing.
     * Shares ipv4FirstDns and the connection pool with okHttpClient so IP-bound signed CDN tokens
     * (such as Pornhub `ipa=` HLS/MP4 URLs) always connect over the exact same IP family & TLS stack,
     * while avoiding HTML-navigation headers (e.g. Sec-Fetch-Dest: document) on binary media requests.
     */
    val mediaHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(defaultDispatcher)
            .dns(ipv4FirstDns)
            .connectionPool(sharedConnectionPool)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Dedicated clean API client for debrid and REST API requests (no browser headers interceptor).
     */
    val apiClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(defaultDispatcher)
            .dns(ipv4FirstDns)
            .connectionPool(sharedConnectionPool)
            .cookieJar(inMemoryCookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val builder = original.newBuilder()
                if (original.header("User-Agent") == null) {
                    builder.header("User-Agent", "Okb/1.0 (Android)")
                }
                if (original.header("Accept") == null) {
                    builder.header("Accept", "application/json")
                }
                chain.proceed(builder.build())
            }
            .build()
    }

    /**
     * Dedicated low-latency GraphQL search client isolated from image/media queues.
     */
    val graphqlClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(graphqlDispatcher)
            .dns(ipv4FirstDns)
            .connectionPool(sharedConnectionPool)
            .cookieJar(inMemoryCookieJar)
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(14, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val original = chain.request()
                val builder = original.newBuilder()
                if (original.header("User-Agent") == null) {
                    builder.header("User-Agent", "Okb/1.0 (Android)")
                }
                if (original.header("Accept") == null) {
                    builder.header("Accept", "application/json")
                }
                chain.proceed(builder.build())
            }
            .build()
    }

    suspend fun getHtml(
        url: String,
        headers: Map<String, String> = emptyMap(),
        useConditionalCache: Boolean = true
    ): String {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val cachedEntry = if (useConditionalCache) conditionalHttpCache.get(url) else null
            val reqBuilder = Request.Builder().url(url)
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }
            if (cachedEntry != null && cachedEntry.body.isNotEmpty()) {
                if (!cachedEntry.etag.isNullOrBlank() && !headers.containsKey("If-None-Match")) {
                    reqBuilder.header("If-None-Match", cachedEntry.etag)
                }
                if (!cachedEntry.lastModified.isNullOrBlank() && !headers.containsKey("If-Modified-Since")) {
                    reqBuilder.header("If-Modified-Since", cachedEntry.lastModified)
                }
            }
            okHttpClient.newCall(reqBuilder.build()).await().use { response: Response ->
                if (response.code == 304 && cachedEntry != null && cachedEntry.body.isNotEmpty()) {
                    return@withContext cachedEntry.body
                }
                if (!response.isSuccessful && response.code !in 300..399) {
                    throw Exception("HTTP ${response.code}: ${response.message}")
                }
                val etag = response.header("ETag")?.trim()?.takeIf { it.isNotEmpty() }
                val lastMod = response.header("Last-Modified")?.trim()?.takeIf { it.isNotEmpty() }
                val bodyStr = response.body?.string() ?: ""
                if (useConditionalCache && bodyStr.isNotEmpty() && bodyStr.length <= 512_000 && (etag != null || lastMod != null)) {
                    conditionalHttpCache.put(
                        url,
                        ConditionalHttpCacheEntry(
                            etag = etag,
                            lastModified = lastMod,
                            body = bodyStr
                        )
                    )
                }
                bodyStr
            }
        }
    }
}

