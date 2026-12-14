package com.example.network

import android.util.Log
import com.example.network.debrid.DebridManager
import com.example.network.debrid.DebridOrder
import com.example.network.debrid.DebridResult
import com.example.network.torrent.MagnetParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

data class StreamQuality(
    val quality: String, // "4K", "1080p60", "1080p", "720p", "Auto", "Source"
    val url: String,
    val format: String = "MP4", // "MP4", "HLS", "DASH", "MKV", "WEBM"
    val isDefault: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val sourcePageUrl: String? = null,
    val fallbackCandidates: List<StreamQuality> = emptyList()
)

data class SubtitleTrack(
    val language: String,
    val label: String,
    val url: String
)

data class ResolvedVideo(
    val title: String,
    val qualities: List<StreamQuality>,
    val subtitles: List<SubtitleTrack> = emptyList(),
    val coverUrl: String? = null,
    val headers: Map<String, String> = emptyMap()
)

data class PornhubSceneMetadata(
    val title: String?,
    val coverUrl: String?,
    val uploadDateMillis: Long?,
    val firstPerformerName: String?,
    val firstPerformerAvatarUrl: String?,
    val studioName: String = "PornHub",
    val performers: List<Pair<String, String?>> = emptyList(),
    val performerChips: List<PornhubPerformerChip> = emptyList(),
    val previewVideoUrl: String? = null
)

data class PornhubExtractionBundle(
    val viewKey: String?,
    val pageUrl: String,
    val metadata: PornhubSceneMetadata,
    val resolvedVideo: ResolvedVideo?,
    val previewVideoUrl: String?,
    val headers: Map<String, String>,
    val fetchedAtMs: Long,
    val expiresAtMs: Long
)

object VideoResolvers {
    private const val TAG = "VideoResolvers"

    private const val DEFAULT_BROWSER_UA = NetworkClient.DEFAULT_BROWSER_UA
    private const val PORNHUB_AGE_COOKIE = "accessAgeDisclaimerPH=1; accessPH=1; platform=pc"
    private const val PORNHUB_HTML_CACHE_MAX = 40
    private const val PORNHUB_BUNDLE_CACHE_MAX = 80
    private const val PORNHUB_CACHE_TTL_MS = 12 * 60 * 1000L

    private data class CachedHtmlEntry(
        val html: String,
        val finalUrl: String,
        val cookieHeader: String,
        val fetchedAtMs: Long
    )

    private val pornhubHtmlCache: MutableMap<String, CachedHtmlEntry> = Collections.synchronizedMap(
        object : LinkedHashMap<String, CachedHtmlEntry>(PORNHUB_HTML_CACHE_MAX, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedHtmlEntry>?): Boolean {
                return size > PORNHUB_HTML_CACHE_MAX
            }
        }
    )

    private val pornhubBundleCache: MutableMap<String, PornhubExtractionBundle> = Collections.synchronizedMap(
        object : LinkedHashMap<String, PornhubExtractionBundle>(PORNHUB_BUNDLE_CACHE_MAX, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PornhubExtractionBundle>?): Boolean {
                return size > PORNHUB_BUNDLE_CACHE_MAX
            }
        }
    )

    private val pornhubInFlightBundles = ConcurrentHashMap<String, CompletableDeferred<PornhubExtractionBundle?>>()

    fun isPornhubUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim().lowercase()
        return trimmed.contains("pornhub.com") ||
                trimmed.contains("pornhubpremium.com") ||
                trimmed.matches(Regex(".*[?&]viewkey=[a-zA-Z0-9]+.*"))
    }

    fun isPornhubStreamUrlExpired(url: String?, nowSeconds: Long = System.currentTimeMillis() / 1000L): Boolean {
        val clean = url?.trim().orEmpty()
        if (clean.isEmpty()) return false
        val validToMatch = Regex("""[?&]validto=(\d+)""", RegexOption.IGNORE_CASE).find(clean)
        val validTo = validToMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
        if (validTo != null && validTo > 0L && nowSeconds >= (validTo - 45L)) {
            return true
        }
        val ttlMatch = Regex("""[?&]ttl=(\d+)""", RegexOption.IGNORE_CASE).find(clean)
        val ttlEpoch = ttlMatch?.groupValues?.getOrNull(1)?.toLongOrNull()
        if (ttlEpoch != null && ttlEpoch > 1_000_000_000L && nowSeconds >= (ttlEpoch - 45L)) {
            return true
        }
        return false
    }

    fun invalidatePornhubCache(urlOrViewKey: String?) {
        val clean = urlOrViewKey?.trim().orEmpty()
        if (clean.isEmpty()) return
        val key = (PornhubScraper.extractViewKey(clean) ?: clean).lowercase()
        pornhubHtmlCache.remove(key)
        pornhubBundleCache.remove(key)
    }

    private fun seedPornhubSessionCookies() {
        listOf(
            "https://www.pornhub.com/" to "pornhub.com",
            "https://www.pornhubpremium.com/" to "pornhubpremium.com"
        ).forEach { (url, domain) ->
            NetworkClient.seedCookie(url, "accessAgeDisclaimerPH", "1", domain)
            NetworkClient.seedCookie(url, "accessPH", "1", domain)
            NetworkClient.seedCookie(url, "platform", "pc", domain)
        }
    }

    private fun mergeCookieStrings(vararg rawCookieHeaders: String?): String {
        val cookieMap = LinkedHashMap<String, String>()
        for (raw in rawCookieHeaders) {
            if (raw.isNullOrBlank()) continue
            raw.split(';').forEach { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val name = trimmed.substring(0, eq).trim()
                    val value = trimmed.substring(eq + 1).trim()
                    if (name.isNotEmpty() && !name.equals("path", ignoreCase = true) &&
                        !name.equals("domain", ignoreCase = true) &&
                        !name.equals("expires", ignoreCase = true) &&
                        !name.equals("max-age", ignoreCase = true) &&
                        !name.equals("samesite", ignoreCase = true)
                    ) {
                        cookieMap[name] = value
                    }
                }
            }
        }
        return cookieMap.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    internal fun isPornhubRemoteEndpointUrl(url: String?): Boolean {
        val clean = url?.trim().orEmpty()
        if (clean.isEmpty()) return false
        return clean.contains("/media/mp4?", ignoreCase = true) ||
            clean.contains("/media/hls?", ignoreCase = true) ||
            clean.contains("get_media?", ignoreCase = true) ||
            clean.contains("view_video.php", ignoreCase = true) ||
            clean.contains("/embed/", ignoreCase = true)
    }

    internal fun buildPornhubCdnHeaders(
        referer: String = "https://www.pornhub.com/"
    ): Map<String, String> {
        val cleanReferer = referer.trim().takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        } ?: "https://www.pornhub.com/"
        return mapOf(
            "User-Agent" to DEFAULT_BROWSER_UA,
            "Referer" to cleanReferer,
            "Origin" to "https://www.pornhub.com",
            "Accept" to "*/*"
        )
    }

    internal fun buildPornhubBrowserHeaders(
        referer: String = "https://www.pornhub.com/",
        extraCookies: String? = null
    ): Map<String, String> {
        seedPornhubSessionCookies()
        val jarCookies = NetworkClient.getCookieHeader(referer)
            ?: NetworkClient.getCookieHeader("https://www.pornhub.com/")
        val mergedCookie = mergeCookieStrings(PORNHUB_AGE_COOKIE, jarCookies, extraCookies)
        return mapOf(
            "User-Agent" to DEFAULT_BROWSER_UA,
            "Referer" to referer,
            "Origin" to "https://www.pornhub.com",
            "Cookie" to mergedCookie
        )
    }

    private fun normalizePornhubAssetUrl(raw: String?, baseUrl: String = "https://www.pornhub.com"): String? {
        val clean = raw?.replace("\\/", "/")?.trim().orEmpty()
        if (clean.isEmpty() || clean.startsWith("data:", ignoreCase = true) || clean.startsWith("javascript:", ignoreCase = true)) {
            return null
        }
        return when {
            clean.startsWith("http://", ignoreCase = true) || clean.startsWith("https://", ignoreCase = true) -> clean
            clean.startsWith("//") -> "https:$clean"
            clean.startsWith("/") -> "${baseUrl.trimEnd('/')}$clean"
            else -> null
        }
    }

    private fun isInvalidOrBlockedPornhubHtml(html: String): Boolean {
        if (html.isBlank() || html.length < 400) return true
        val hasFlashvars = html.contains("flashvars_", ignoreCase = true) ||
            html.contains("FLASHVARS", ignoreCase = false)
        if (hasFlashvars) return false
        val lower = html.lowercase()
        val isChallenge = lower.contains("just a moment...") ||
            lower.contains("cf-browser-verification") ||
            lower.contains("verify you are human") ||
            lower.contains("access denied") && lower.contains("cloudflare")
        return isChallenge
    }

    /**
     * String-aware balanced-brace JSON extraction for Pornhub `flashvars_<id>` or `window.FLASHVARS` objects.
     * Avoids early truncation when `};` appears inside titles or descriptions.
     */
    internal fun extractBalancedFlashvarsJson(html: String): JSONObject? {
        val startPatterns = listOf(
            Regex("""(?:var\s+)?flashvars_\d+\s*=\s*\{"""),
            Regex("""window\.FLASHVARS\s*=\s*\{""")
        )
        for (pattern in startPatterns) {
            for (match in pattern.findAll(html)) {
                val braceStart = match.range.last
                if (braceStart < 0 || braceStart >= html.length || html[braceStart] != '{') continue
                var depth = 0
                var inString = false
                var escapeNext = false
                var endIdx = -1
                for (i in braceStart until html.length) {
                    val ch = html[i]
                    if (escapeNext) {
                        escapeNext = false
                        continue
                    }
                    if (ch == '\\' && inString) {
                        escapeNext = true
                        continue
                    }
                    if (ch == '"') {
                        inString = !inString
                        continue
                    }
                    if (!inString) {
                        if (ch == '{') {
                            depth++
                        } else if (ch == '}') {
                            depth--
                            if (depth == 0) {
                                endIdx = i
                                break
                            }
                        }
                    }
                }
                if (endIdx > braceStart) {
                    val candidate = html.substring(braceStart, endIdx + 1)
                    try {
                        return JSONObject(candidate)
                    } catch (e: Exception) {
                        Log.w(TAG, "Balanced flashvars JSON parse error: ${e.message}")
                    }
                }
            }
        }
        return null
    }

    private fun extractPreviewUrlFromDocAndFlashvars(
        doc: org.jsoup.nodes.Document,
        flashvarsJson: JSONObject?,
        pageUrl: String
    ): String? {
        val targetViewKey = PornhubScraper.extractViewKey(pageUrl)?.lowercase()

        if (flashvarsJson != null) {
            val candidates = listOf(
                flashvarsJson.optString("preview_url"),
                flashvarsJson.optString("trailer_url"),
                flashvarsJson.optString("webm_preview_url"),
                flashvarsJson.optString("mediabook")
            )
            for (cand in candidates) {
                val normalized = normalizePornhubAssetUrl(cand, pageUrl)
                if (normalized != null && !normalized.contains("view_video.php", ignoreCase = true)) {
                    PornhubScraper.rememberPreviewUrl(targetViewKey, normalized)
                    return normalized
                }
            }
        }

        // Only inspect elements inside the main video player container OR elements whose own/ancestor viewkey matches targetViewKey.
        // Never use an unscoped doc.selectFirst("[data-mediabook]") because on watch pages that matches related/sidebar video cards!
        val mainPlayerSelectors = listOf(
            "#player [data-mediabook]",
            "#player [data-mediabook-src]",
            "#player video[data-src]",
            ".playerFlvContainer [data-mediabook]",
            ".playerFlvContainer video[data-src]"
        )
        for (selector in mainPlayerSelectors) {
            val el = doc.selectFirst(selector) ?: continue
            val raw = el.attr("data-mediabook").ifBlank {
                el.attr("data-mediabook-src").ifBlank { el.attr("data-src") }
            }
            val normalized = normalizePornhubAssetUrl(raw, pageUrl)
            if (normalized != null && !normalized.contains("view_video.php", ignoreCase = true)) {
                PornhubScraper.rememberPreviewUrl(targetViewKey, normalized)
                return normalized
            }
        }

        if (!targetViewKey.isNullOrBlank()) {
            val vkeyScopedElements = doc.select("[data-mediabook], [data-mediabook-src]")
            for (el in vkeyScopedElements) {
                val ownerVkey = generateSequence(el) { it.parent() }
                    .mapNotNull { anc ->
                        anc.attr("data-video-vkey").trim()
                            .ifEmpty { anc.attr("_vkey").trim() }
                            .ifEmpty { anc.attr("vkey").trim() }
                            .ifEmpty {
                                if (anc.tagName().equals("a", ignoreCase = true)) {
                                    PornhubScraper.extractViewKey(anc.attr("href")).orEmpty()
                                } else ""
                            }
                            .takeIf { it.isNotEmpty() }
                    }
                    .firstOrNull()
                if (ownerVkey != null && ownerVkey.equals(targetViewKey, ignoreCase = true)) {
                    val raw = el.attr("data-mediabook").ifBlank { el.attr("data-mediabook-src") }
                    val normalized = normalizePornhubAssetUrl(raw, pageUrl)
                    if (normalized != null && !normalized.contains("view_video.php", ignoreCase = true)) {
                        PornhubScraper.rememberPreviewUrl(targetViewKey, normalized)
                        return normalized
                    }
                }
            }

            PornhubScraper.getRememberedPreviewUrl(targetViewKey)?.let { remembered ->
                return remembered
            }
        }

        return null
    }

    private fun isBundleFresh(bundle: PornhubExtractionBundle, requireStreams: Boolean): Boolean {
        val nowMs = System.currentTimeMillis()
        if (nowMs >= bundle.expiresAtMs) return false
        if (bundle.previewVideoUrl != null && isPornhubStreamUrlExpired(bundle.previewVideoUrl, nowMs / 1000L)) {
            return false
        }
        if (requireStreams) {
            val qualities = bundle.resolvedVideo?.qualities.orEmpty()
            if (qualities.isEmpty()) return false
            if (qualities.any { isPornhubStreamUrlExpired(it.url, nowMs / 1000L) }) return false
        }
        return true
    }

    /**
     * Unified single-flight Pornhub extractor used across video playback, trailer/preview resolution,
     * and card/details metadata enrichment so concurrent requests never duplicate HTTP calls or conflict.
     */
    suspend fun extractPornhubBundle(
        rawUrl: String,
        includeStreams: Boolean = true,
        forceRefresh: Boolean = false
    ): PornhubExtractionBundle? = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        if (!isPornhubUrl(trimmed)) return@withContext null

        val viewKey = PornhubScraper.extractViewKey(trimmed)?.lowercase()
        val canonicalPageUrl = when {
            trimmed.startsWith("http", ignoreCase = true) -> trimmed
            !viewKey.isNullOrBlank() -> "https://www.pornhub.com/view_video.php?viewkey=$viewKey"
            else -> trimmed
        }
        val cacheKey = (viewKey ?: canonicalPageUrl).lowercase()

        if (forceRefresh) {
            pornhubHtmlCache.remove(cacheKey)
            pornhubBundleCache.remove(cacheKey)
        } else {
            pornhubBundleCache[cacheKey]?.let { cached ->
                if (isBundleFresh(cached, requireStreams = includeStreams)) {
                    return@withContext cached
                }
            }
        }

        // Coalesce concurrent extractions for the same video (bypass coalescing on explicit forceRefresh).
        val flightKey = if (includeStreams) "$cacheKey|streams" else "$cacheKey|meta"
        if (!forceRefresh) {
            val existingStreamsFlight = pornhubInFlightBundles["$cacheKey|streams"]
            if (existingStreamsFlight != null && existingStreamsFlight.isActive) {
                return@withContext runCatching { existingStreamsFlight.await() }.getOrNull()
            }
            if (!includeStreams) {
                val existingMetaFlight = pornhubInFlightBundles[flightKey]
                if (existingMetaFlight != null && existingMetaFlight.isActive) {
                    return@withContext runCatching { existingMetaFlight.await() }.getOrNull()
                }
            }
        }

        val deferred = CompletableDeferred<PornhubExtractionBundle?>()
        val effectiveFlightKey = if (forceRefresh) "$flightKey|refresh_${System.nanoTime()}" else flightKey
        val prior = pornhubInFlightBundles.putIfAbsent(effectiveFlightKey, deferred)
        if (prior != null && prior.isActive) {
            return@withContext runCatching { prior.await() }.getOrNull()
        }

        try {
            val bundle = executePornhubBundleExtraction(
                cacheKey = cacheKey,
                viewKey = viewKey,
                pageUrl = canonicalPageUrl,
                includeStreams = includeStreams,
                forceRefresh = forceRefresh
            )
            if (bundle != null) {
                pornhubBundleCache[cacheKey] = bundle
            }
            deferred.complete(bundle)
            bundle
        } catch (e: Exception) {
            deferred.complete(null)
            Log.e(TAG, "Unified Pornhub extraction failed for $canonicalPageUrl: ${e.message}", e)
            null
        } finally {
            pornhubInFlightBundles.remove(effectiveFlightKey, deferred)
        }
    }

    private suspend fun fetchPornhubHtml(
        pageUrl: String,
        referer: String = "https://www.pornhub.com/"
    ): CachedHtmlEntry? {
        seedPornhubSessionCookies()
        val req = Request.Builder()
            .url(pageUrl)
            .header("User-Agent", DEFAULT_BROWSER_UA)
            .header("Referer", referer)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8")
            .build()

        return try {
            NetworkClient.okHttpClient.newCall(req).await().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful || isInvalidOrBlockedPornhubHtml(body)) {
                    return null
                }
                val setCookies = res.headers("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
                val jarCookies = NetworkClient.getCookieHeader(res.request.url.toString())
                    ?: NetworkClient.getCookieHeader(pageUrl)
                val mergedCookie = mergeCookieStrings(PORNHUB_AGE_COOKIE, jarCookies, setCookies)
                CachedHtmlEntry(
                    html = body,
                    finalUrl = res.request.url.toString(),
                    cookieHeader = mergedCookie,
                    fetchedAtMs = System.currentTimeMillis()
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Pornhub HTML fetch failed ($pageUrl): ${e.message}")
            null
        }
    }

    /**
     * Lightweight reachability probe using NetworkClient.mediaHttpClient (the exact same
     * ipv4FirstDns + HTTP/2 client that ExoPlayer's OkHttpMediaDataSource uses).
     * Rejects HTTP 4xx/5xx responses, HTML error pages, and non-EXTM3U HLS payloads.
     */
    private suspend fun verifyPornhubStreamReachable(stream: StreamQuality): Boolean = withContext(Dispatchers.IO) {
        val url = stream.url.trim()
        if (url.isBlank() || isPornhubRemoteEndpointUrl(url) || isPornhubStreamUrlExpired(url)) {
            return@withContext false
        }
        val isHls = stream.format.equals("HLS", ignoreCase = true) || url.contains(".m3u8", ignoreCase = true)
        val effectiveHeaders = com.example.ui.components.OkHttpMediaDataSource.buildEffectiveHeaders(
            requestUrl = url,
            userAgent = DEFAULT_BROWSER_UA,
            defaultHeaders = stream.headers
        )
        val reqBuilder = Request.Builder().url(url)
        effectiveHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
        if (!isHls) {
            reqBuilder.header("Range", "bytes=0-1023")
        }
        reqBuilder.header("Accept-Encoding", "identity")

        return@withContext try {
            NetworkClient.mediaHttpClient.newCall(reqBuilder.build()).await().use { res ->
                if (!res.isSuccessful && res.code != 206) {
                    Log.w(TAG, "Pornhub stream probe rejected HTTP ${res.code} for ${stream.quality}/${stream.format}")
                    return@use false
                }
                val contentType = res.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("text/html") || contentType.contains("application/json")) {
                    Log.w(TAG, "Pornhub stream probe rejected non-media Content-Type ($contentType)")
                    return@use false
                }
                if (isHls) {
                    val source = res.body?.source() ?: return@use false
                    val peek = source.peek()
                    val headBytes = ByteArray(512)
                    val readCount = peek.read(headBytes, 0, headBytes.size)
                    val previewText = if (readCount > 0) String(headBytes, 0, readCount) else ""
                    val looksLikePlaylist = previewText.trimStart().startsWith("#EXTM3U", ignoreCase = true)
                    if (!looksLikePlaylist) {
                        Log.w(TAG, "Pornhub HLS probe rejected non-M3U8 body for ${stream.quality}")
                    }
                    looksLikePlaylist
                } else {
                    true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Pornhub stream probe failed (${stream.quality}/${stream.format}): ${e.message}")
            false
        }
    }

    private fun qualityRankOf(quality: String): Int = when {
        quality.contains("2160") || quality.contains("4k", ignoreCase = true) -> 2160
        quality.contains("1440") || quality.contains("2k", ignoreCase = true) -> 1440
        quality.contains("1080") -> 1080
        quality.contains("720") -> 720
        quality.contains("480") -> 480
        quality.contains("360") -> 360
        quality.contains("240") -> 240
        else -> 100
    }

    private suspend fun verifyAndOrderPornhubQualities(
        rawCandidates: List<StreamQuality>,
        sourcePageUrl: String
    ): List<StreamQuality> {
        val validQualities = rawCandidates
            .filter { q ->
                q.url.startsWith("http", ignoreCase = true) &&
                    !isPornhubRemoteEndpointUrl(q.url) &&
                    !isPornhubStreamUrlExpired(q.url)
            }
            .distinctBy { "${it.quality.lowercase()}|${it.format.uppercase()}|${it.url}" }

        if (validQualities.isEmpty()) return emptyList()

        // Sort highest resolution first; keep both MP4 and HLS variants available for probing.
        val sortedCandidates = validQualities.sortedWith(
            compareByDescending<StreamQuality> { qualityRankOf(it.quality) }
                .thenByDescending { if (it.format.equals("MP4", ignoreCase = true)) 1 else 0 }
        )

        // Probe distinct stream URLs in parallel (up to 6 unique URLs) to verify HTTP 200/206 reachability.
        val distinctUrlsToProbe = sortedCandidates
            .distinctBy { it.url }
            .take(6)

        val verifiedUrlSet = coroutineScope {
            distinctUrlsToProbe.map { candidate ->
                async {
                    if (verifyPornhubStreamReachable(candidate)) candidate.url else null
                }
            }.awaitAll().filterNotNull().toSet()
        }

        // Only keep streams whose URL was verified reachable (or if probe wasn't run on lower-tier duplicates, prefer verified).
        val usable = if (verifiedUrlSet.isNotEmpty()) {
            sortedCandidates.filter { it.url in verifiedUrlSet }
        } else {
            emptyList()
        }

        if (usable.isEmpty()) return emptyList()

        // Group by resolution tier, attaching alternate format/mirror as fallbackCandidates on the primary tier item.
        val groupedByTier = usable
            .groupBy { it.quality.lowercase() }
            .values
            .map { tierGroup ->
                val orderedTier = tierGroup.sortedWith(
                    compareByDescending<StreamQuality> { if (it.format.equals("MP4", ignoreCase = true)) 1 else 0 }
                        .thenByDescending { if (it.isDefault) 1 else 0 }
                )
                val primary = orderedTier.first()
                val backups = orderedTier.drop(1).map { it.copy(sourcePageUrl = sourcePageUrl) }
                primary.copy(
                    sourcePageUrl = sourcePageUrl,
                    fallbackCandidates = backups
                )
            }
            .sortedByDescending { qualityRankOf(it.quality) }

        val defaultIdx = groupedByTier.indexOfFirst { it.quality.contains("1080") }
            .let { if (it != -1) it else 0 }

        return groupedByTier.mapIndexed { index, q ->
            q.copy(isDefault = index == defaultIdx)
        }
    }

    private suspend fun executePornhubBundleExtraction(
        cacheKey: String,
        viewKey: String?,
        pageUrl: String,
        includeStreams: Boolean,
        forceRefresh: Boolean = false
    ): PornhubExtractionBundle? {
        val nowMs = System.currentTimeMillis()
        val usedCachedHtml: Boolean
        val cachedHtml = if (forceRefresh) {
            null
        } else {
            pornhubHtmlCache[cacheKey]?.takeIf {
                (nowMs - it.fetchedAtMs) < PORNHUB_CACHE_TTL_MS && !isInvalidOrBlockedPornhubHtml(it.html)
            }
        }
        val initialEntry = if (cachedHtml != null) {
            usedCachedHtml = true
            cachedHtml
        } else {
            usedCachedHtml = false
            fetchPornhubHtml(pageUrl)?.also { pornhubHtmlCache[cacheKey] = it } ?: return null
        }

        var htmlEntry = initialEntry
        var html = htmlEntry.html
        var effectiveUrl = htmlEntry.finalUrl.ifBlank { pageUrl }
        var doc = org.jsoup.Jsoup.parse(html, effectiveUrl)
        var flashvarsJson = extractBalancedFlashvarsJson(html)
        var pageBrowserHeaders = buildPornhubBrowserHeaders(referer = effectiveUrl, extraCookies = htmlEntry.cookieHeader)
        var cdnPlaybackHeaders = buildPornhubCdnHeaders(referer = effectiveUrl)
        var mergedCookie = pageBrowserHeaders["Cookie"] ?: PORNHUB_AGE_COOKIE

        val metadata = parsePornhubMetadataFromDoc(
            doc = doc,
            flashvarsJson = flashvarsJson,
            pageUrl = effectiveUrl
        )

        var resolvedVideo: ResolvedVideo? = null
        if (includeStreams) {
            var streamTitle = metadata.title ?: "Pornhub Video"
            var streamCover = metadata.coverUrl

            suspend fun extractAndVerifyFromEntry(entry: CachedHtmlEntry): List<StreamQuality> {
                val entryUrl = entry.finalUrl.ifBlank { pageUrl }
                val entryFlashvars = extractBalancedFlashvarsJson(entry.html)
                val entryBrowserHeaders = buildPornhubBrowserHeaders(referer = entryUrl, extraCookies = entry.cookieHeader)
                val entryCdnHeaders = buildPornhubCdnHeaders(referer = entryUrl)
                val entryCookie = entryBrowserHeaders["Cookie"] ?: PORNHUB_AGE_COOKIE

                val rawQualities = mutableListOf<StreamQuality>()
                val (parsedTitle, parsedCover) = extractStreamsFromPornhubHtml(
                    html = entry.html,
                    flashvarsJson = entryFlashvars,
                    pageUrl = entryUrl,
                    streamHeaders = entryCdnHeaders,
                    mergedCookie = entryCookie,
                    qualities = rawQualities
                )
                if (!parsedTitle.isNullOrBlank() && streamTitle == "Pornhub Video") streamTitle = parsedTitle
                if (!parsedCover.isNullOrBlank() && streamCover.isNullOrBlank()) streamCover = parsedCover

                val verified = verifyAndOrderPornhubQualities(rawQualities, sourcePageUrl = entryUrl)
                if (verified.isNotEmpty()) return verified

                // Fallback to /embed/<viewkey> if main page streams failed HTTP verification or were empty
                if (!viewKey.isNullOrBlank()) {
                    val embedUrl = "https://www.pornhub.com/embed/$viewKey"
                    val embedEntry = fetchPornhubHtml(embedUrl, referer = entryUrl)
                    if (embedEntry != null) {
                        val embedFlashvars = extractBalancedFlashvarsJson(embedEntry.html)
                        val embedBrowserHeaders = buildPornhubBrowserHeaders(
                            referer = embedUrl,
                            extraCookies = embedEntry.cookieHeader
                        )
                        val embedCdnHeaders = buildPornhubCdnHeaders(referer = embedUrl)
                        val embedQualities = mutableListOf<StreamQuality>()
                        val (embedTitle, embedCover) = extractStreamsFromPornhubHtml(
                            html = embedEntry.html,
                            flashvarsJson = embedFlashvars,
                            pageUrl = embedUrl,
                            streamHeaders = embedCdnHeaders,
                            mergedCookie = embedBrowserHeaders["Cookie"] ?: entryCookie,
                            qualities = embedQualities
                        )
                        if (streamTitle == "Pornhub Video" && !embedTitle.isNullOrBlank()) streamTitle = embedTitle
                        if (streamCover.isNullOrBlank() && !embedCover.isNullOrBlank()) streamCover = embedCover

                        val verifiedEmbed = verifyAndOrderPornhubQualities(embedQualities, sourcePageUrl = entryUrl)
                        if (verifiedEmbed.isNotEmpty()) return verifiedEmbed
                    }
                }
                return emptyList()
            }

            var finalQualities = extractAndVerifyFromEntry(htmlEntry)

            // If cached HTML yielded expired/403/410 CDN URLs, automatically evict cached HTML and do a fresh fetch!
            if (finalQualities.isEmpty() && usedCachedHtml) {
                Log.w(TAG, "Cached Pornhub HTML yielded no reachable streams for $cacheKey; refreshing page...")
                pornhubHtmlCache.remove(cacheKey)
                val freshEntry = fetchPornhubHtml(pageUrl)?.also { pornhubHtmlCache[cacheKey] = it }
                if (freshEntry != null) {
                    htmlEntry = freshEntry
                    html = freshEntry.html
                    effectiveUrl = freshEntry.finalUrl.ifBlank { pageUrl }
                    doc = org.jsoup.Jsoup.parse(html, effectiveUrl)
                    flashvarsJson = extractBalancedFlashvarsJson(html)
                    pageBrowserHeaders = buildPornhubBrowserHeaders(referer = effectiveUrl, extraCookies = freshEntry.cookieHeader)
                    cdnPlaybackHeaders = buildPornhubCdnHeaders(referer = effectiveUrl)
                    mergedCookie = pageBrowserHeaders["Cookie"] ?: PORNHUB_AGE_COOKIE
                    finalQualities = extractAndVerifyFromEntry(freshEntry)
                }
            }

            resolvedVideo = ResolvedVideo(
                title = streamTitle,
                qualities = finalQualities,
                coverUrl = streamCover,
                headers = cdnPlaybackHeaders
            )
        } else {
            // Preserve previously extracted valid streams when doing metadata-only refresh
            pornhubBundleCache[cacheKey]?.resolvedVideo?.takeIf {
                it.qualities.isNotEmpty() && it.qualities.none { q -> isPornhubStreamUrlExpired(q.url) }
            }?.let { existingVideo ->
                resolvedVideo = existingVideo
            }
        }

        val fetchedAt = System.currentTimeMillis()
        val earliestExpirySec = buildList {
            metadata.previewVideoUrl?.let { add(it) }
            resolvedVideo?.qualities?.forEach { add(it.url) }
        }.mapNotNull { url ->
            Regex("""[?&]validto=(\d+)""", RegexOption.IGNORE_CASE)
                .find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
        }.minOrNull()

        val computedExpiryMs = if (earliestExpirySec != null && earliestExpirySec > 0L) {
            minOf(fetchedAt + PORNHUB_CACHE_TTL_MS, (earliestExpirySec - 45L) * 1000L)
                .coerceAtLeast(fetchedAt + 30_000L)
        } else {
            fetchedAt + PORNHUB_CACHE_TTL_MS
        }

        return PornhubExtractionBundle(
            viewKey = viewKey,
            pageUrl = effectiveUrl,
            metadata = metadata,
            resolvedVideo = resolvedVideo,
            previewVideoUrl = metadata.previewVideoUrl,
            headers = cdnPlaybackHeaders,
            fetchedAtMs = fetchedAt,
            expiresAtMs = computedExpiryMs
        )
    }

    private fun parsePornhubMetadataFromDoc(
        doc: org.jsoup.nodes.Document,
        flashvarsJson: JSONObject?,
        pageUrl: String
    ): PornhubSceneMetadata {
        var extractedTitle: String? = null
        var extractedCover: String? = null
        var extractedDateStr: String? = null
        val allPerformers = mutableListOf<Pair<String, String?>>()
        val allPerformerChips = mutableListOf<PornhubPerformerChip>()
        val seenPerformerNames = HashSet<String>()

        val blockedPerformerWords = setOf(
            "pornstars", "models", "suggest", "add a pornstar", "verified", "channels", "categories"
        )

        fun addPerformerCandidate(nameRaw: String?, avatarRaw: String?, hrefRaw: String? = null) {
            val cleanName = nameRaw
                ?.replace(Regex("""\s+\d+(\.\d+)?[KMB]?\s*$""", RegexOption.IGNORE_CASE), "")
                ?.trim()
                ?: return
            if (cleanName.length < 2 || cleanName.lowercase() in blockedPerformerWords) return
            val cleanAvatar = avatarRaw?.trim()?.takeIf {
                it.isNotBlank() && !it.startsWith("data:") && !it.contains("blank.gif")
            }
            val cleanHref = hrefRaw?.trim()?.takeIf { it.isNotBlank() }?.let {
                if (it.startsWith("http", ignoreCase = true)) it else "https://www.pornhub.com$it"
            } ?: PornhubScraper.buildSlugProfileUrl(cleanName, "/pornstar/")

            if (seenPerformerNames.add(cleanName.lowercase())) {
                allPerformers.add(cleanName to cleanAvatar)
                allPerformerChips.add(
                    PornhubPerformerChip(
                        name = cleanName,
                        profileUrl = cleanHref,
                        avatarUrl = cleanAvatar
                    )
                )
            }
        }

        // 1. Parse JSON-LD (application/ld+json) if available
        val ldJsonElements = doc.select("script[type=application/ld+json]")
        for (scriptEl in ldJsonElements) {
            val rawJson = scriptEl.data().trim()
            if (rawJson.isEmpty()) continue
            try {
                val jsonObj = if (rawJson.startsWith("[")) {
                    val arr = JSONArray(rawJson)
                    (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                        .firstOrNull { it.optString("@type").contains("VideoObject", ignoreCase = true) }
                        ?: arr.optJSONObject(0)
                } else {
                    JSONObject(rawJson)
                }
                if (jsonObj != null) {
                    if (extractedTitle.isNullOrBlank()) {
                        extractedTitle = jsonObj.optString("name").takeIf { it.isNotBlank() }
                    }
                    if (extractedCover.isNullOrBlank()) {
                        val thumbAny = jsonObj.opt("thumbnailUrl")
                        extractedCover = when (thumbAny) {
                            is String -> normalizePornhubAssetUrl(thumbAny, pageUrl)
                            is JSONArray -> (0 until thumbAny.length())
                                .mapNotNull { normalizePornhubAssetUrl(thumbAny.optString(it), pageUrl) }
                                .firstOrNull()
                            else -> null
                        }
                    }
                    if (extractedDateStr.isNullOrBlank()) {
                        extractedDateStr = jsonObj.optString("uploadDate").takeIf { it.isNotBlank() }
                            ?: jsonObj.optString("datePublished").takeIf { it.isNotBlank() }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse Pornhub JSON-LD: ${e.message}")
            }
        }

        // 2. Parse balanced flashvars JSON
        if (flashvarsJson != null) {
            if (extractedTitle.isNullOrBlank()) {
                val vTitle = flashvarsJson.optString("video_title")
                if (vTitle.isNotBlank()) {
                    extractedTitle = vTitle.replace("+", " ").trim()
                }
            }
            if (extractedCover.isNullOrBlank()) {
                extractedCover = normalizePornhubAssetUrl(flashvarsJson.optString("image_url"), pageUrl)
            }
        }

        val extractedPreviewUrl = extractPreviewUrlFromDocAndFlashvars(doc, flashvarsJson, pageUrl)

        // 3. DOM & Meta Tag Fallbacks for Title & Cover & Date
        if (extractedTitle.isNullOrBlank()) {
            extractedTitle = doc.selectFirst("h1.title span.inlineFree, h1.title")?.text()?.trim()
                ?: doc.selectFirst("meta[property=og:title], meta[name=twitter:title]")?.attr("content")?.trim()
                ?: doc.title()
        }
        extractedTitle = extractedTitle
            ?.let { org.jsoup.parser.Parser.unescapeEntities(it, false) }
            ?.replace(Regex("(?i)\\s*-\\s*Pornhub(\\.com|Premium\\.com)?\\s*$"), "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        if (extractedCover.isNullOrBlank()) {
            extractedCover = normalizePornhubAssetUrl(
                doc.selectFirst("meta[property=og:image], meta[name=twitter:image]")?.attr("content"),
                pageUrl
            )
        }

        if (extractedDateStr.isNullOrBlank()) {
            extractedDateStr = doc.selectFirst("meta[property=video:release_date]")?.attr("content")?.trim()
                ?.ifBlank { null }
                ?: doc.selectFirst(".video-info-row .added, span.added, var.added")?.text()?.trim()
                    ?.ifBlank { null }
                ?: Regex("""Added on\s*:?\s*([A-Za-z]+\s+\d{1,2},\s*\d{4}|\d{4}-\d{2}-\d{2}|\d+\s+[A-Za-z]+\s+ago)""", RegexOption.IGNORE_CASE)
                    .find(doc.text())?.groupValues?.getOrNull(1)
        }

        val parsedDateMillis = parsePornhubDateToMillis(extractedDateStr)

        // 4. Extract All Performers (Pornstars / Models) with their official profile URLs
        val performerSelectors = listOf(
            ".pornstarsWrapper a.pstar-list-btn",
            "div.pornstarsWrapper a[href*='/pornstar/']",
            "div.pornstarsWrapper a[href*='/model/']",
            "a.pstar-list-btn[href*='/pornstar/']",
            "a.pstar-list-btn[href*='/model/']",
            ".video-detailed-info a[href*='/pornstar/']",
            ".video-detailed-info a[href*='/model/']"
        )

        for (selector in performerSelectors) {
            val elements = doc.select(selector)
            for (el in elements) {
                val candidateRaw = el.attr("data-mxptext").trim()
                    .ifEmpty { el.ownText().trim() }
                    .ifEmpty { el.text().trim() }
                val imgEl = el.selectFirst("img")
                val avatarCandidate = imgEl?.attr("data-src")?.takeIf { it.isNotBlank() }
                    ?: imgEl?.attr("src")?.takeIf { it.isNotBlank() }
                val hrefCandidate = el.attr("href").trim().takeIf { it.isNotBlank() }
                addPerformerCandidate(candidateRaw, avatarCandidate, hrefCandidate)
            }
        }

        if (allPerformers.isEmpty()) {
            val uploaderEl = doc.selectFirst(".userInfo .usernameBadgesWrapper a, .userInfo .usernameWrap a")
            val uploaderName = uploaderEl?.text()?.trim()
            val uploaderHref = uploaderEl?.attr("href")?.trim()
            val uploaderImg = doc.selectFirst(".userInfo .userAvatar img")
            val uploaderAvatar = uploaderImg?.attr("data-src")?.takeIf { it.isNotBlank() }
                ?: uploaderImg?.attr("src")?.takeIf { it.isNotBlank() && !it.startsWith("data:") }
            addPerformerCandidate(uploaderName, uploaderAvatar, uploaderHref)
        }

        val firstPerf = allPerformers.firstOrNull()
        return PornhubSceneMetadata(
            title = extractedTitle,
            coverUrl = extractedCover,
            uploadDateMillis = parsedDateMillis,
            firstPerformerName = firstPerf?.first,
            firstPerformerAvatarUrl = firstPerf?.second,
            studioName = "PornHub",
            performers = allPerformers,
            performerChips = allPerformerChips,
            previewVideoUrl = extractedPreviewUrl
        )
    }

    /**
     * Extracts rich scene metadata from a PornHub video URL via the unified Pornhub extractor.
     */
    suspend fun extractPornhubMetadata(rawUrl: String): PornhubSceneMetadata? {
        return extractPornhubBundle(rawUrl, includeStreams = false)?.metadata
    }

    internal fun parsePornhubDateToMillis(rawDate: String?): Long? {
        if (rawDate.isNullOrBlank()) return null
        val trimmed = rawDate.trim()

        // 1. Try YYYY-MM-DD prefix first (covers ISO-8601 like "2024-05-14T10:20:30+00:00" and "2024-05-14")
        val isoMatch = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(trimmed)
        if (isoMatch != null) {
            val datePrefix = isoMatch.value
            val millis = StashDbApiService.parseDateToMillis(datePrefix)
            if (millis != null) return millis
        }

        // 2. Try relative date expressions ("yesterday", "today", "2 days ago", "3 weeks ago", "5 months ago", "1 year ago")
        val lower = trimmed.lowercase()
        val now = System.currentTimeMillis()
        val dayMs = 86_400_000L
        if (lower == "today" || lower == "just now" || lower.endsWith("hours ago") || lower.endsWith("hour ago") || lower.endsWith("minutes ago")) {
            return now
        }
        if (lower == "yesterday") {
            return now - dayMs
        }
        val relMatch = Regex("""(\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago""").find(lower)
        if (relMatch != null) {
            val amount = relMatch.groupValues[1].toLongOrNull() ?: 0L
            val unit = relMatch.groupValues[2]
            if (amount > 0L) {
                val delta = when (unit) {
                    "day" -> amount * dayMs
                    "week" -> amount * 7L * dayMs
                    "month" -> amount * 30L * dayMs
                    "year" -> amount * 365L * dayMs
                    else -> 0L
                }
                return now - delta
            }
        }

        // 3. Try human-readable formats like "May 14, 2024" or "14 May 2024"
        val formats = listOf("MMM dd, yyyy", "MMMM dd, yyyy", "dd MMM yyyy", "yyyy/MM/dd")
        for (pattern in formats) {
            try {
                val sdf = java.text.SimpleDateFormat(pattern, java.util.Locale.US)
                val parsed = sdf.parse(trimmed)
                if (parsed != null) {
                    val cal = java.util.Calendar.getInstance().apply {
                        time = parsed
                        set(java.util.Calendar.HOUR_OF_DAY, 12)
                        set(java.util.Calendar.MINUTE, 0)
                        set(java.util.Calendar.SECOND, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }
                    return cal.timeInMillis
                }
            } catch (_: Exception) {}
        }

        return StashDbApiService.parseDateToMillis(trimmed)
    }

    private suspend fun extractStreamsFromPornhubHtml(
        html: String,
        flashvarsJson: JSONObject?,
        pageUrl: String,
        streamHeaders: Map<String, String>,
        mergedCookie: String,
        qualities: MutableList<StreamQuality>
    ): Pair<String?, String?> {
        var extractedTitle: String? = null
        var extractedCover: String? = null

        val titleMatcher = Pattern.compile("<title>(.*?)</title>", Pattern.CASE_INSENSITIVE).matcher(html)
        if (titleMatcher.find()) {
            extractedTitle = titleMatcher.group(1)
                ?.replace(Regex("(?i)\\s*-\\s*Pornhub(\\.com|Premium\\.com)?\\s*$"), "")
                ?.trim()
        }

        fun addResolvedQuality(rawQuality: String, rawVideoUrl: String, isHls: Boolean, isDefault: Boolean = false) {
            val cleanUrl = normalizePornhubAssetUrl(rawVideoUrl, pageUrl) ?: return
            // Never allow Pornhub JSON API endpoints or HTML pages into playable stream qualities
            if (isPornhubRemoteEndpointUrl(cleanUrl)) return
            val qLabel = when {
                rawQuality.matches(Regex("^\\d+$")) -> "${rawQuality}p"
                rawQuality.matches(Regex("^\\d+p$", RegexOption.IGNORE_CASE)) -> rawQuality.lowercase()
                isHls -> "1080p"
                else -> rawQuality.ifBlank { "720p" }
            }
            val fmt = if (isHls || cleanUrl.contains(".m3u8", ignoreCase = true)) "HLS" else "MP4"
            if (qualities.none { it.url == cleanUrl && it.quality.equals(qLabel, ignoreCase = true) }) {
                qualities.add(
                    StreamQuality(
                        quality = qLabel,
                        url = cleanUrl,
                        format = fmt,
                        isDefault = isDefault,
                        headers = streamHeaders,
                        sourcePageUrl = pageUrl
                    )
                )
            }
        }

        suspend fun processMediaDefinitionsArray(mediaDefs: JSONArray) {
            val remoteEndpoints = mutableListOf<Pair<String, String>>() // url to format

            for (i in 0 until mediaDefs.length()) {
                val item = mediaDefs.optJSONObject(i) ?: continue
                val format = item.optString("format").trim()
                val vUrl = normalizePornhubAssetUrl(item.optString("videoUrl"), pageUrl) ?: continue

                val isRemoteEndpoint = item.optBoolean("remote", false) || isPornhubRemoteEndpointUrl(vUrl)

                if (isRemoteEndpoint) {
                    if (!vUrl.contains("view_video.php", ignoreCase = true) &&
                        !vUrl.contains("/embed/", ignoreCase = true) &&
                        remoteEndpoints.none { it.first == vUrl }
                    ) {
                        remoteEndpoints.add(vUrl to format)
                    }
                } else {
                    val isHls = format.equals("hls", ignoreCase = true) || vUrl.contains(".m3u8", ignoreCase = true)
                    val isDef = item.optBoolean("defaultQuality", false)
                    val rawQualityObj = item.opt("quality")
                    when (rawQualityObj) {
                        is JSONArray -> {
                            val numericQualities = (0 until rawQualityObj.length())
                                .mapNotNull { rawQualityObj.optString(it).toIntOrNull() }
                                .sortedDescending()
                            if (numericQualities.isNotEmpty()) {
                                numericQualities.forEachIndexed { idx, qNum ->
                                    addResolvedQuality(qNum.toString(), vUrl, isHls, isDef && idx == 0)
                                }
                            } else {
                                addResolvedQuality("1080", vUrl, isHls, isDef)
                            }
                        }
                        else -> {
                            val qStr = item.optString("quality").trim()
                            addResolvedQuality(qStr, vUrl, isHls, isDef)
                        }
                    }
                }
            }

            // Fetch all remote get_media / /media/mp4 / /media/hls endpoints via okHttpClient + XHR headers
            for ((endpointUrl, hintFormat) in remoteEndpoints) {
                try {
                    val mediaReq = Request.Builder()
                        .url(endpointUrl)
                        .header("User-Agent", DEFAULT_BROWSER_UA)
                        .header("Accept", "application/json, text/javascript, */*; q=0.01")
                        .header("Referer", pageUrl)
                        .header("Origin", "https://www.pornhub.com")
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Sec-Fetch-Dest", "empty")
                        .header("Sec-Fetch-Mode", "cors")
                        .header("Sec-Fetch-Site", "same-origin")
                        .header("Cookie", mergedCookie)
                        .build()

                    val mediaBody = NetworkClient.okHttpClient.newCall(mediaReq).await().use { mediaRes ->
                        if (!mediaRes.isSuccessful) "" else mediaRes.body?.string().orEmpty().trim()
                    }

                    if (mediaBody.startsWith("[")) {
                        val mediaArray = JSONArray(mediaBody)
                        for (j in 0 until mediaArray.length()) {
                            val mObj = mediaArray.optJSONObject(j) ?: continue
                            val vUrl = normalizePornhubAssetUrl(mObj.optString("videoUrl"), pageUrl) ?: continue
                            val fmt = mObj.optString("format").ifBlank { hintFormat }
                            val isHls = fmt.equals("hls", ignoreCase = true) || vUrl.contains(".m3u8", ignoreCase = true)
                            val isDef = mObj.optBoolean("defaultQuality", false)
                            val qAny = mObj.opt("quality")
                            when (qAny) {
                                is JSONArray -> {
                                    val nums = (0 until qAny.length())
                                        .mapNotNull { qAny.optString(it).toIntOrNull() }
                                        .sortedDescending()
                                    if (nums.isNotEmpty()) {
                                        nums.forEachIndexed { idx, num ->
                                            addResolvedQuality(num.toString(), vUrl, isHls, isDef && idx == 0)
                                        }
                                    } else {
                                        addResolvedQuality("1080", vUrl, isHls, isDef)
                                    }
                                }
                                else -> {
                                    addResolvedQuality(mObj.optString("quality"), vUrl, isHls, isDef)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Pornhub remote media endpoint failed ($endpointUrl): ${e.message}")
                }
            }
        }

        if (flashvarsJson != null) {
            extractedCover = normalizePornhubAssetUrl(flashvarsJson.optString("image_url"), pageUrl)
            val videoTitle = flashvarsJson.optString("video_title")
            if (videoTitle.isNotBlank()) {
                extractedTitle = videoTitle.replace("+", " ").trim()
            }

            val mediaDefs = flashvarsJson.optJSONArray("mediaDefinitions")
            if (mediaDefs != null) {
                processMediaDefinitionsArray(mediaDefs)
            }
        }

        // 2. Fallback: Deobfuscate JS string-concatenated variables (var ra... = ...; media_0 = ...)
        if (qualities.isEmpty()) {
            try {
                val varMap = HashMap<String, String>()
                val varDeclMatcher = Pattern.compile("""var\s+([a-zA-Z0-9_]+)\s*=\s*([^;]+);""").matcher(html)
                while (varDeclMatcher.find()) {
                    val varName = varDeclMatcher.group(1) ?: continue
                    val rawExpr = varDeclMatcher.group(2) ?: continue
                    if (varName.startsWith("flashvars_")) continue
                    val cleanedExpr = rawExpr.replace(Regex("""/\*.*?\*/"""), "")
                    if (cleanedExpr.contains("\"") || cleanedExpr.contains("'")) {
                        val sb = StringBuilder()
                        for (part in cleanedExpr.split("+")) {
                            val token = part.trim().trim('"', '\'')
                            sb.append(varMap[token] ?: token)
                        }
                        val evaluated = sb.toString()
                        if (evaluated.isNotEmpty() && evaluated.length < 600) {
                            varMap[varName] = evaluated
                        }
                    }
                }

                val mediaVarMatcher = Pattern.compile("""(media_\d+|quality_\d+p)\s*=\s*([^;]+);""").matcher(html)
                while (mediaVarMatcher.find()) {
                    val mName = mediaVarMatcher.group(1) ?: continue
                    val rawExpr = mediaVarMatcher.group(2)?.replace(Regex("""/\*.*?\*/"""), "") ?: continue
                    val sb = StringBuilder()
                    for (part in rawExpr.split("+")) {
                        val token = part.trim().trim('"', '\'')
                        sb.append(varMap[token] ?: token)
                    }
                    val urlCandidate = sb.toString().replace("\\/", "/").trim()
                    if (urlCandidate.startsWith("http", ignoreCase = true)) {
                        val isHls = urlCandidate.contains(".m3u8", ignoreCase = true)
                        val qHint = Regex("""(\d{3,4})p""").find(mName)?.groupValues?.getOrNull(1)
                            ?: Regex("""(\d{3,4})P""").find(urlCandidate)?.groupValues?.getOrNull(1)
                            ?: "1080"
                        addResolvedQuality(qHint, urlCandidate, isHls)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "JS variable deobfuscation fallback failed: ${e.message}")
            }
        }

        // 3. Fallback: Direct HTML5 <video> / <source> tags
        if (qualities.isEmpty()) {
            val doc = org.jsoup.Jsoup.parse(html, pageUrl)
            val videoSrcs = doc.select("video source[src], video[src]")
            for (el in videoSrcs) {
                val src = el.attr("src").trim()
                if (src.isNotBlank()) {
                    val isHls = src.contains(".m3u8", ignoreCase = true)
                    addResolvedQuality("1080", src, isHls)
                }
            }
        }

        // 4. Fallback: Direct mediaDefinitions JSON array regex (properly resolves remote endpoints too!)
        if (qualities.isEmpty()) {
            try {
                val mediaDefPattern = Pattern.compile(""""mediaDefinitions"\s*:\s*(\[\s*\{.+?\}\s*\])""", Pattern.DOTALL)
                val mediaDefMatcher = mediaDefPattern.matcher(html)
                if (mediaDefMatcher.find()) {
                    val mediaDefsJsonStr = mediaDefMatcher.group(1)
                    if (!mediaDefsJsonStr.isNullOrBlank()) {
                        processMediaDefinitionsArray(JSONArray(mediaDefsJsonStr))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Fallback mediaDefinitions regex parse failed: ${e.message}")
            }
        }

        // 5. Fallback: Direct HLS master playlist URL regex in scripts
        if (qualities.isEmpty()) {
            val m3u8Matcher = Pattern.compile("""https?:\\?/\\?/[^"'\s<>]+\.m3u8(?:\?[^"'\s<>]*)?""").matcher(html)
            while (m3u8Matcher.find()) {
                val m3u8Url = m3u8Matcher.group(0)?.replace("\\/", "/")?.trim() ?: continue
                addResolvedQuality("1080", m3u8Url, isHls = true, isDefault = true)
            }
        }

        return extractedTitle to extractedCover
    }

    // 1. Pornhub Resolver capturing available qualities via the unified extraction engine
    suspend fun resolvePornhub(url: String, forceRefresh: Boolean = false): ResolvedVideo {
        val trimmed = url.trim()
        val bundle = extractPornhubBundle(trimmed, includeStreams = true, forceRefresh = forceRefresh)
        if (bundle?.resolvedVideo != null) {
            return bundle.resolvedVideo
        }
        return ResolvedVideo(
            title = bundle?.metadata?.title ?: "Pornhub Video",
            qualities = emptyList(),
            coverUrl = bundle?.metadata?.coverUrl,
            headers = bundle?.headers ?: buildPornhubCdnHeaders()
        )
    }

    // 2. Debrid Resolver (Torbox & Real-Debrid)
    suspend fun resolveDebrid(
        queryOrMagnet: String,
        torboxApiKey: String,
        realDebridApiKey: String,
        debridOrder: DebridOrder = DebridOrder.AUTO,
        episodeHint: String? = null,
        onProgressUpdate: ((String) -> Unit)? = null
    ): ResolvedVideo {
        val debridManager = DebridManager(
            torboxKeyProvider = { torboxApiKey },
            realDebridKeyProvider = { realDebridApiKey },
            debridOrderProvider = { debridOrder }
        )

        val result = debridManager.resolve(
            queryOrMagnet = queryOrMagnet,
            episodeHint = episodeHint,
            onProgressUpdate = onProgressUpdate
        )
        when (result) {
            is DebridResult.Success -> {
                val filename = result.filename ?: "Debrid Stream"
                val ext = MediaUrlValidator.mediaExtensionOf(filename)
                    ?: MediaUrlValidator.mediaExtensionOf(result.streamUrl)
                val format = when (ext) {
                    "mkv" -> "MKV"
                    "webm" -> "WEBM"
                    "m3u8" -> "HLS"
                    "mpd" -> "DASH"
                    "ts", "m2ts", "mts" -> "TS"
                    "mov" -> "MOV"
                    "avi" -> "AVI"
                    "flv" -> "FLV"
                    "wmv" -> "WMV"
                    "mp4", "m4v" -> "MP4"
                    else -> "AUTO"
                }

                val qualityLabel = when {
                    filename.contains("2160p", ignoreCase = true) || filename.contains("4k", ignoreCase = true) -> "4K Stream"
                    filename.contains("1080p", ignoreCase = true) -> "1080p Stream"
                    filename.contains("720p", ignoreCase = true) -> "720p Stream"
                    else -> "Source Stream"
                }

                return ResolvedVideo(
                    title = filename,
                    qualities = listOf(
                        StreamQuality(
                            quality = qualityLabel,
                            url = result.streamUrl,
                            format = format,
                            isDefault = true,
                            headers = result.headers
                        )
                    ),
                    headers = result.headers
                )
            }
            is DebridResult.Error -> {
                throw Exception("${result.providerName}: ${result.message}")
            }
        }
    }

    fun isHosterUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.trim().lowercase()
        val hosterDomains = listOf("1fichier.com", "rapidgator.net", "mega.nz", "turbobit.net", "uploaded.net", "uptobox.com", "katfile.com", "nitroflare.com", "ddownload.com", " hexupload.net".trim())
        return hosterDomains.any { lower.contains(it) }
    }

    // 3. Master Universal Resolver Dispatcher
    suspend fun resolve(
        rawUrl: String,
        torboxApiKey: String = "",
        realDebridApiKey: String = "",
        debridOrder: DebridOrder = DebridOrder.AUTO,
        episodeHint: String? = null,
        forceRefresh: Boolean = false,
        onProgressUpdate: ((String) -> Unit)? = null
    ): ResolvedVideo {
        val trimmed = rawUrl.trim()

        return when {
            MagnetParser.parseHash(trimmed) != null || isHosterUrl(trimmed) -> {
                resolveDebrid(
                    queryOrMagnet = trimmed,
                    torboxApiKey = torboxApiKey,
                    realDebridApiKey = realDebridApiKey,
                    debridOrder = debridOrder,
                    episodeHint = episodeHint,
                    onProgressUpdate = onProgressUpdate
                )
            }
            GofileScraper.isGofileUrl(trimmed) -> {
                val streams = GofileScraper.extractStreams(trimmed)
                val primaryHeaders = streams.firstOrNull { it.isDefault }?.headers ?: streams.firstOrNull()?.headers ?: emptyMap()
                ResolvedVideo(
                    title = streams.firstOrNull()?.quality ?: "Gofile Video",
                    qualities = streams,
                    headers = primaryHeaders
                )
            }
            CyberFileScraper.isCyberfileUrl(trimmed) -> {
                val streams = CyberFileScraper.extractStreams(trimmed)
                val primaryHeaders = streams.firstOrNull { it.isDefault }?.headers ?: streams.firstOrNull()?.headers ?: emptyMap()
                ResolvedVideo(
                    title = streams.firstOrNull()?.quality ?: "CyberFile Video",
                    qualities = streams,
                    headers = primaryHeaders
                )
            }
            isPornhubUrl(trimmed) -> {
                resolvePornhub(trimmed, forceRefresh = forceRefresh)
            }
            Scraping.isSupportedUrl(trimmed) -> {
                val streams = Scraping.extractStreams(trimmed)
                val primaryHeaders = streams.firstOrNull { it.isDefault }?.headers
                    ?: streams.firstOrNull()?.headers
                    ?: emptyMap()
                ResolvedVideo(
                    title = "Media Stream",
                    qualities = streams,
                    headers = primaryHeaders
                )
            }
            trimmed.contains(".mpd", ignoreCase = true) -> {
                ResolvedVideo("DASH Stream", listOf(StreamQuality("DASH 1080p", trimmed, "DASH", true)))
            }
            trimmed.contains(".m3u8", ignoreCase = true) -> {
                ResolvedVideo("HLS Stream", listOf(StreamQuality("HLS Stream", trimmed, "HLS", true)))
            }
            else -> {
                val headers = mapOf("User-Agent" to DEFAULT_BROWSER_UA)
                val ext = MediaUrlValidator.mediaExtensionOf(trimmed)
                val format = when (ext) {
                    "mkv" -> "MKV"
                    "webm" -> "WEBM"
                    "ts", "m2ts", "mts" -> "TS"
                    "mp4", "m4v" -> "MP4"
                    else -> "AUTO"
                }
                ResolvedVideo(
                    "Media Stream",
                    listOf(StreamQuality("Direct Stream", trimmed, format, true, headers = headers)),
                    headers = headers
                )
            }
        }
    }
}
