package com.example.network

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

data class ResolvedTrailer(
    val url: String,
    val format: String = "MP4", // "MP4", "HLS", "DASH", "WEBM"
    val headers: Map<String, String> = emptyMap(),
    val qualityLabel: String = "Trailer",
    val fromWebView: Boolean = false
)

data class ScoredTrailerCandidate(
    val url: String,
    val format: String,
    val score: Int,
    val qualityLabel: String,
    val headers: Map<String, String>
)

/**
 * Identity anchor computed from the target scene URL, title, and studio/performer metadata.
 * Used across DOM, JSON tree walker, Regex scanner, and WebView Sniffer to guarantee
 * we extract the trailer for the *exact* scene requested and never pick a "Related Movie" or site-banner preview.
 */
data class SceneIdentityAnchor(
    val releaseId: String? = null,
    val urlSlug: String? = null,
    val titleSlug: String? = null,
    val rawTitle: String? = null,
    val significantTokens: List<String> = emptyList(),
    val performerTokens: List<String> = emptyList()
) {
    fun matchesTextOrUrl(text: String): Boolean {
        val lower = text.lowercase()
        if (!releaseId.isNullOrBlank() && releaseId.length >= 4 && lower.contains(releaseId.lowercase())) {
            return true
        }
        if (!urlSlug.isNullOrBlank() && urlSlug.length >= 4) {
            val slugLower = urlSlug.lowercase()
            val slugCompact = slugLower.replace("-", "").replace("_", "")
            val textCompact = lower.replace("-", "").replace("_", "")
            if (lower.contains(slugLower) || (slugCompact.length >= 8 && textCompact.contains(slugCompact))) {
                return true
            }
        }
        if (!titleSlug.isNullOrBlank() && titleSlug.length >= 4) {
            val tSlugLower = titleSlug.lowercase()
            val tSlugCompact = tSlugLower.replace("-", "").replace("_", "")
            val textCompact = lower.replace("-", "").replace("_", "")
            if (lower.contains(tSlugLower) || (tSlugCompact.length >= 8 && textCompact.contains(tSlugCompact))) {
                return true
            }
        }
        if (significantTokens.size >= 2) {
            val matchedCount = significantTokens.count { lower.contains(it) }
            if (matchedCount >= 2 && matchedCount >= (significantTokens.size + 1) / 2) {
                return true
            }
        }
        if (performerTokens.isNotEmpty() && significantTokens.isNotEmpty()) {
            val perfMatch = performerTokens.any { lower.contains(it) }
            val titleMatch = significantTokens.count { lower.contains(it) } >= 2
            if (perfMatch && titleMatch) return true
        }
        return false
    }

    fun conflictsWithOtherNumericId(urlOrPath: String): Boolean {
        val targetId = releaseId?.takeIf { it.length >= 4 } ?: return false
        // Only check explicit scene/release route segments (not CDN asset folders like /trailers/202603/ or /videos/1080/)
        val m = Pattern.compile(
            """/(?:movies?|scenes?|releases?|watch|clip)/(\d{4,12})(?:/|_|-|\.|$|\?)""",
            Pattern.CASE_INSENSITIVE
        ).matcher(urlOrPath)
        var foundOtherId = false
        while (m.find()) {
            val idInCandidate = m.group(1) ?: continue
            if (idInCandidate == targetId) return false
            foundOtherId = true
        }
        return foundOtherId
    }
}

/**
 * Multi-Layer Universal Studio Trailer Extractor.
 * Extracts playable trailer/preview streams (.mp4, .m3u8, .mpd, .webm, .mov, .m4v, Cloudflare Stream) from Studio scene links:
 * - Layer 1: Known platform resolvers & direct media links
 * - Layer 2: Fast Direct APIs:
 *     - Project1Service REST API (`brazzers`, `bangbros`, `mypervyfamily`, `realitykings`, `mofos`, `twistys`, etc.) with HTML JWT + Cookie extraction
 *     - Gamma Entertainment Algolia Direct API (`girlsway`, `cuckoldsessions`, `mommysboy`, `tabooheat`, `adulttime`, `evilangel`, `puretaboo`, etc.)
 *     - VMG GraphQL API (`vixen`, `blacked`, `tushy`, `deeper`, `slayed`, `milfy`, `wifey`)
 *     - Paper Street Media / TeamSkeet / Freeuse Cloudflare Stream & Firebase Realtime DB resolver
 * - Layer 3: Next.js (__NEXT_DATA__ & App Router __next_f RSC stream), Nuxt & SSR JSON tree walker with Scene Identity Anchoring
 * - Layer 4: JSON-LD VideoObject, OpenGraph og:video, Main-Player HTML5 <video>/<source> (excluding related/recommended grids), KVS & Embed <iframe> follower
 * - Layer 5: Headless WebView Stream & XHR/Fetch Sniffer fallback with 1280x720 viewport & IntersectionObserver bypass
 */
object StudioTrailerExtractor {
    private const val TAG = "StudioTrailerExtractor"

    internal const val DEFAULT_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    internal const val AGE_GATE_COOKIES =
        "age_verified=yes; age_verified=1; age_gate=1; over18=1; over_18=1; disclaimer=1; enter=true; enter=1; atc=1; " +
            "ageConfirmed=true; agecheck=1; age_check=1; agree=1; adult_verified=1; legal_age=1; is18=1; verified18=1; " +
            "accessAgeDisclaimerPH=1; accessPH=1; is_age_verified=true; ageVerified=true; confirm_age=1; " +
            "agreedToTerms=true; warning_accepted=1; adult_Confirmed=1; cookieconsent_status=dismissed; sfw=0"

    private const val MAX_TRAILER_CACHE_ENTRIES = 150
    private val trailerCache = ConcurrentHashMap<String, ResolvedTrailer>()
    private val instanceTokenCache = ConcurrentHashMap<String, String>()
    private val algoliaCredsCache = ConcurrentHashMap<String, Pair<String, String>>()

    private fun putCachedTrailer(key: String, value: ResolvedTrailer) {
        if (trailerCache.size >= MAX_TRAILER_CACHE_ENTRIES && !trailerCache.containsKey(key)) {
            trailerCache.keys.take(trailerCache.size - MAX_TRAILER_CACHE_ENTRIES + 1).forEach {
                trailerCache.remove(it)
            }
        }
        trailerCache[key] = value
    }

    private val BLOCKED_URL_KEYWORDS = listOf(
        "doubleclick.net", "googlesyndication", "google-analytics", "googletagmanager",
        "juicyads.", "exoclick.", "tsyndicate.", "trafficjunky.", "realsrv.", "popads.",
        "magsrv.", "adsco.re", "facebook.com", "twitter.com", "instagram.com",
        "/ads/", "/preroll", "ad_preroll", "favicon", "sprite", "waveform",
        "blank.mp4", "empty.mp4", "dummy.mp4", "placeholder", "loading.mp4",
        "header-video", "bg-video", "background-video", "hero-bg", "logo-anim",
        "site-intro", "intro-loop", "banner-video", "bannerplayer",
        "/slidervideo/", "promotion/media/sliders", "reptyle_darkmode_trailer",
        "hero_video_", "/tour/join/", "site.webm", "background_desktop", "background_mobile"
    )

    private val NON_VIDEO_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "svg", "avif", "bmp", "ico",
        "css", "js", "mjs", "map", "json", "xml", "vtt", "srt", "ass", "ssa",
        "woff", "woff2", "ttf", "otf", "eot", "html", "htm", "php", "asp", "aspx", "pdf", "zip"
    )

    private val KNOWN_VIDEO_CDN_DOMAINS = listOf(
        "vixenmediagroup.com", "vxcdn.com", "project1content.com", "probiller.com",
        "mngcdns.com", "brazzerscontent.com", "xbangbros.com",
        "highwinds.com", "hwcdn.net", "akamaized.net", "cloudfront.net", "b-cdn.net",
        "bunnycdn.com", "jwplatform.com", "jwpcdn.com", "mux.com", "fastly.net",
        "cdn77.org", "gammacdn.com", "psmcdn.net", "videodelivery.net",
        "cloudflarestream.com", "centauricdn.com", "phncdn.com", "xhcdn.com",
        "naughtyamerica.com", "naughtymedia.com", "adultempire.com",
        "aebn.net", "aebn.com", "aebn.io", "teamskeet.com", "mylf.com",
        "familystrokes.com", "theporndb.net", "metadataapi.net", "mediadelivery.net",
        "bitmovin.com", "azureedge.net", "edgesuite.net", "edgekey.net",
        "llnwd.net", "limelight.com", "stackpathcdn.com", "vimeocdn.com"
    )

    internal val VMG_DOMAINS = listOf(
        "deeper.com", "slayed.com", "vixen.com", "blacked.com", "blackedraw.com",
        "tushy.com", "tushyraw.com", "milfy.com", "wifey.com"
    )

    internal val PROJECT1_DOMAINS = listOf(
        "brazzers.com", "bangbros.com", "mypervyfamily.com", "realitykings.com",
        "mofos.com", "twistys.com", "babes.com", "digitalplayground.com",
        "men.com", "transangels.com", "milehighmedia.com", "sweetheartvideo.com",
        "danejones.com", "fakehub.com", "sexyhub.com", "erito.com",
        "whynotbi.com", "spicevids.com", "deviante.com", "letstryanal.com",
        "metrohd.com", "familyhookups.com", "biempire.com", "squirted.com", "lesbea.com"
    )

    internal val GAMMA_DOMAINS = listOf(
        "girlsway.com", "cuckoldsessions.com", "mommysboy.com", "tabooheat.com",
        "adulttime.com", "evilangel.com", "puretaboo.com", "21sextury.com",
        "devilsfilm.com", "burningangel.com", "fantasymassage.com", "transfixed.com",
        "zerotolerancefilms.com", "wicked.com", "vivid.com", "addicted2girls.com",
        "instincto.com", "isthisreal.com", "wearehairy.com", "gentlemanboners.com"
    )

    internal val PAPER_STREET_DOMAINS = listOf(
        "freeuse.com", "teamskeet.com", "mylf.com", "pervmom.com", "reptyle.com",
        "sis.com", "sislovesme.com", "shoplyfter.com", "stepSiblings.com", "familyStrokes.com",
        "daughterSwap.com", "dadCrush.com", "thickumz.com", "dyked.com",
        "exxxtrasmall.com", "teensloveblackcocks.com", "badmilfs.com", "mylfwood.com",
        "mylfdom.com", "gotmylf.com", "milfbody.com", "momswap.com",
        "myfamilypies.com", "brattysis.com", "fostertapes.com", "tiny4k.com",
        "povlife.com", "shewillcheat.com", "badteenspunished.com", "teamskeetselects.com"
    )

    private val RELATED_CONTAINER_TOKENS = listOf(
        "related", "similar", "recommend", "more-movies", "more_movies", "more-videos",
        "more_videos", "more-scenes", "more_scenes", "other-scenes", "other-movies",
        "also-like", "you-may-like", "suggestions", "up-next", "upnext",
        "latest-releases", "recent-movies", "sidebar", "footer", "widget-grid",
        "relatedscenelistblock", "scenecard", "card-grid"
    )

    private val RELATED_JSON_BRANCH_KEYS = listOf(
        "related", "similar", "recommendations", "recommended", "moremovies",
        "morevideos", "morescenes", "otherscenes", "also_like", "youmaylike",
        "upnext", "latestreleases", "recentreleases", "popularvideos", "trendingvideos",
        "homepagegallery", "homepagecarousel", "footercarousel", "popularseries",
        "mostpopular", "newestmovies", "newestmodels", "gallerythumbs", "bannerarea"
    )

    private val CLOUDFLARE_STREAM_KEYS = setOf(
        "video", "videosrc", "videoid", "trailer", "trailerid", "trailersrc", "trailervideo",
        "streamid", "cloudflareid", "cfid", "cfvideoid", "previewid", "previewsrc",
        "previewvideo", "mediaid", "playbackid", "uid"
    )

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "from", "into", "her", "his", "she", "gets",
        "part", "scene", "video", "movie", "episode", "vol", "volume", "new", "sensations"
    )

    private val HEX_32_REGEX = Regex("^[a-f0-9]{32}$", RegexOption.IGNORE_CASE)

    fun getCachedTrailer(sceneIdOrUrl: String): ResolvedTrailer? {
        val trimmed = sceneIdOrUrl.trim()
        if (trimmed.isEmpty()) return null
        val lookupKey = when {
            trailerCache.containsKey(trimmed) -> trimmed
            !trimmed.startsWith("scene_") && !trimmed.startsWith("http", ignoreCase = true) -> "scene_$trimmed"
            else -> trimmed
        }
        val cached = trailerCache[lookupKey] ?: return null
        if (VideoResolvers.isPornhubStreamUrlExpired(cached.url)) {
            trailerCache.remove(lookupKey)
            return null
        }
        return cached
    }

    fun isPornhubScene(scene: StashScene): Boolean {
        return scene.id.startsWith("ph_", ignoreCase = true) ||
            scene.studioId.equals("pornhub", ignoreCase = true) ||
            scene.studioName.equals("PornHub", ignoreCase = true) ||
            scene.sceneUrls.any { it.url.contains("pornhub.com", ignoreCase = true) }
    }

    fun isXhamsterScene(scene: StashScene): Boolean {
        return scene.id.startsWith("xh_", ignoreCase = true) ||
            scene.studioId.equals("xhamster", ignoreCase = true) ||
            scene.studioName.equals("xHamster", ignoreCase = true) ||
            scene.sceneUrls.any { XhamsterScraper.isXhamsterUrl(it.url) }
    }

    fun purgeTrailerCacheForScene(
        context: Context,
        scene: StashScene,
        playedUrl: String? = null
    ) {
        val cleanId = scene.id.trim()
        val cacheKey = if (cleanId.startsWith("scene_")) cleanId else "scene_$cleanId"
        val evicted = trailerCache.remove(cacheKey)
        trailerCache.remove(cleanId)

        val candidateUrls = buildSet {
            playedUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            evicted?.url?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            scene.previewVideoUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
        }

        if (candidateUrls.isNotEmpty()) {
            val keysToRemove = trailerCache.entries
                .filter { (k, v) ->
                    v.url in candidateUrls ||
                        (scene.title.isNotBlank() && k.endsWith("|${scene.title}", ignoreCase = true))
                }
                .map { it.key }
            keysToRemove.forEach { trailerCache.remove(it) }
        }

        for (url in candidateUrls) {
            com.example.ui.components.PlayerFactory.purgeUrlFromCache(context, url)
        }
    }

    fun seedTrailerCacheIfPresent(
        sceneId: String,
        previewUrl: String?,
        pageUrl: String? = null
    ) {
        val raw = previewUrl?.replace("\\/", "/")?.trim().orEmpty()
        val cleanPreview = if (raw.startsWith("//")) "https:$raw" else raw
        if (cleanPreview.isBlank() ||
            (!cleanPreview.startsWith("http://", ignoreCase = true) &&
                !cleanPreview.startsWith("https://", ignoreCase = true)) ||
            cleanPreview.contains("view_video.php", ignoreCase = true) ||
            VideoResolvers.isPornhubStreamUrlExpired(cleanPreview)
        ) {
            return
        }
        val cleanId = sceneId.trim()
        if (cleanId.isBlank()) return

        val isXh = cleanId.startsWith("xh_", ignoreCase = true) ||
            pageUrl?.contains("xhamster", ignoreCase = true) == true ||
            cleanPreview.contains("xhcdn.com", ignoreCase = true)

        if (!isXh) {
            val viewKey = PornhubScraper.extractViewKey(pageUrl ?: cleanId)
                ?: cleanId.removePrefix("ph_").removePrefix("PH_")
            PornhubScraper.rememberPreviewUrl(viewKey, cleanPreview)
        }

        val cacheKey = if (cleanId.startsWith("scene_")) cleanId else "scene_$cleanId"
        val existing = trailerCache[cacheKey]
        if (existing != null && !VideoResolvers.isPornhubStreamUrlExpired(existing.url)) return

        val resolved = if (isXh) {
            val referer = pageUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: "https://xhamster.com/"
            ResolvedTrailer(
                url = cleanPreview,
                format = detectFormat(cleanPreview),
                headers = mapOf(
                    "User-Agent" to DEFAULT_UA,
                    "Referer" to referer
                ),
                qualityLabel = "xHamster Trailer",
                fromWebView = false
            )
        } else {
            val referer = pageUrl?.trim()?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: "https://www.pornhub.com/"
            ResolvedTrailer(
                url = cleanPreview,
                format = detectFormat(cleanPreview),
                headers = VideoResolvers.buildPornhubCdnHeaders(referer = referer),
                qualityLabel = "PornHub Trailer",
                fromWebView = false
            )
        }
        putCachedTrailer(cacheKey, resolved)
    }

    private suspend fun extractPornhubUnifiedTrailer(
        sceneId: String?,
        rawPageUrl: String,
        explicitPreviewUrl: String? = null
    ): ResolvedTrailer? {
        val viewKey = PornhubScraper.extractViewKey(rawPageUrl)
            ?: sceneId?.removePrefix("ph_")?.removePrefix("PH_")?.let { PornhubScraper.extractViewKey(it) ?: it }
        val canonicalReferer = if (!viewKey.isNullOrBlank()) {
            "https://www.pornhub.com/view_video.php?viewkey=$viewKey"
        } else {
            rawPageUrl.takeIf { it.startsWith("http", ignoreCase = true) } ?: "https://www.pornhub.com/"
        }
        val baseHeaders = VideoResolvers.buildPornhubCdnHeaders(referer = canonicalReferer)

        // 1. Prioritize the exact card-bound preview URL for this scene's viewkey
        val directPreview = listOfNotNull(
            explicitPreviewUrl?.replace("\\/", "/")?.trim()?.let { if (it.startsWith("//")) "https:$it" else it },
            PornhubScraper.getRememberedPreviewUrl(viewKey)
        ).firstOrNull {
            it.startsWith("http", ignoreCase = true) &&
                !it.contains("view_video.php", ignoreCase = true) &&
                !VideoResolvers.isPornhubStreamUrlExpired(it)
        }

        if (directPreview != null) {
            PornhubScraper.rememberPreviewUrl(viewKey, directPreview)
            val resolved = ResolvedTrailer(
                url = directPreview,
                format = detectFormat(directPreview),
                headers = baseHeaders,
                qualityLabel = "PornHub Preview",
                fromWebView = false
            )
            if (!sceneId.isNullOrBlank()) {
                val key = if (sceneId.startsWith("scene_")) sceneId else "scene_$sceneId"
                putCachedTrailer(key, resolved)
            }
            return resolved
        }

        // 2. Fallback to unified bundle extraction for the exact watch page
        val bundle = runCatching {
            VideoResolvers.extractPornhubBundle(rawPageUrl, includeStreams = true)
        }.getOrNull() ?: return null

        val headers = bundle.headers.ifEmpty {
            VideoResolvers.buildPornhubCdnHeaders(referer = bundle.pageUrl)
        }

        val bundlePreview = bundle.previewVideoUrl?.trim()?.takeIf {
            it.startsWith("http", ignoreCase = true) &&
                !it.contains("view_video.php", ignoreCase = true) &&
                !VideoResolvers.isPornhubStreamUrlExpired(it)
        }
        if (bundlePreview != null) {
            val previewCandidate = ScoredTrailerCandidate(
                url = bundlePreview,
                format = detectFormat(bundlePreview),
                score = 950,
                qualityLabel = "PornHub Preview",
                headers = headers
            )
            verifyPlayableStream(previewCandidate)?.let { verified ->
                if (!sceneId.isNullOrBlank()) {
                    val key = if (sceneId.startsWith("scene_")) sceneId else "scene_$sceneId"
                    putCachedTrailer(key, verified)
                }
                return verified
            }
        }

        // 3. Fallback to the target scene's own verified player stream (preferring fast-start MP4/720p/480p)
        val validStreams = bundle.resolvedVideo?.qualities.orEmpty().filter {
            !it.url.contains("view_video.php", ignoreCase = true) &&
                !VideoResolvers.isPornhubStreamUrlExpired(it.url)
        }
        val bestStream = validStreams.firstOrNull {
            it.format.equals("MP4", ignoreCase = true) &&
                (it.quality.contains("720") || it.quality.contains("480"))
        } ?: validStreams.firstOrNull {
            it.format.equals("MP4", ignoreCase = true)
        } ?: validStreams.firstOrNull()

        if (bestStream != null) {
            val resolved = ResolvedTrailer(
                url = bestStream.url,
                format = bestStream.format,
                headers = bestStream.headers.ifEmpty { headers },
                qualityLabel = bestStream.quality,
                fromWebView = false
            )
            if (!sceneId.isNullOrBlank()) {
                val key = if (sceneId.startsWith("scene_")) sceneId else "scene_$sceneId"
                putCachedTrailer(key, resolved)
            }
            return resolved
        }

        return null
    }

    internal fun buildSceneAnchor(
        pageUrl: String,
        sceneTitle: String?,
        performerNames: List<String> = emptyList()
    ): SceneIdentityAnchor {
        val releaseId = extractNumericReleaseId(pageUrl)
        val urlSlug = extractUrlSlug(pageUrl)
        val titleSlug = sceneTitle?.takeIf { it.isNotBlank() }?.let { slugifyTitle(it) }
        val tokens = (titleSlug ?: urlSlug).orEmpty()
            .split("-")
            .map { it.trim().lowercase() }
            .filter { it.length >= 3 && it !in STOP_WORDS && it.all { c -> c.isLetterOrDigit() } }
            .distinct()

        val perfTokens = performerNames
            .flatMap { name ->
                val clean = name.lowercase().replace(Regex("[^a-z0-9\\s]"), " ").trim()
                val parts = clean.split(Regex("\\s+")).filter { it.length >= 3 }
                val joined = parts.joinToString("")
                if (joined.length >= 5) parts + joined else parts
            }
            .distinct()

        return SceneIdentityAnchor(
            releaseId = releaseId,
            urlSlug = urlSlug,
            titleSlug = titleSlug,
            rawTitle = sceneTitle?.trim(),
            significantTokens = tokens,
            performerTokens = perfTokens
        )
    }

    suspend fun extractTrailerForScene(
        context: Context,
        scene: StashScene,
        forceWebView: Boolean = false
    ): ResolvedTrailer? = withContext(Dispatchers.IO) {
        val cacheKey = "scene_${scene.id}"
        if (!forceWebView) {
            getCachedTrailer(cacheKey)?.let { return@withContext it }
        }

        // Pornhub scenes: resolved via unified single-flight Pornhub bundle engine + viewkey-bound preview
        if (isPornhubScene(scene)) {
            val phVideoUrl = scene.sceneUrls.firstOrNull {
                it.url.contains("pornhub.com/view_video", ignoreCase = true) ||
                    it.url.contains("pornhub.com/embed", ignoreCase = true)
            }?.url
                ?: scene.sceneUrls.firstOrNull { it.url.contains("pornhub.com", ignoreCase = true) }?.url
                ?: scene.studioUrl?.takeIf { it.contains("pornhub.com/view_video", ignoreCase = true) }
                ?: PornhubScraper.extractViewKey(scene.id.removePrefix("ph_").removePrefix("PH_"))?.let { vk ->
                    "https://www.pornhub.com/view_video.php?viewkey=$vk"
                }
            if (!phVideoUrl.isNullOrBlank()) {
                return@withContext extractPornhubUnifiedTrailer(
                    sceneId = scene.id,
                    rawPageUrl = phVideoUrl,
                    explicitPreviewUrl = scene.previewVideoUrl
                )
            }
            return@withContext null
        }

        // xHamster scenes: use card-bound previewVideoUrl first if present, otherwise resolve stream
        if (isXhamsterScene(scene)) {
            val directXhPreview = scene.previewVideoUrl?.replace("\\/", "/")?.trim()
                ?.let { if (it.startsWith("//")) "https:$it" else it }
                ?.takeIf { it.startsWith("http", ignoreCase = true) }
            val xhPageUrl = scene.sceneUrls.firstOrNull { XhamsterScraper.isXhamsterUrl(it.url) }?.url
                ?: scene.studioUrl?.takeIf { XhamsterScraper.isXhamsterUrl(it) }
                ?: "https://xhamster.com/"
            if (!directXhPreview.isNullOrBlank()) {
                val resolved = ResolvedTrailer(
                    url = directXhPreview,
                    format = detectFormat(directXhPreview),
                    headers = mapOf(
                        "User-Agent" to DEFAULT_UA,
                        "Referer" to xhPageUrl
                    ),
                    qualityLabel = "xHamster Preview",
                    fromWebView = false
                )
                putCachedTrailer(cacheKey, resolved)
                return@withContext resolved
            }
        }

        val candidates = buildCandidateSceneUrls(scene)
        val studioName = scene.studioName ?: scene.parentStudioName
        val performerNames = (scene.allPerformers.ifEmpty { scene.femalePerformers }).map { it.name }

        // JAV scenes (JAVStash or StashDB JAV): rely completely on JavTrailers (sharing fetched page with Photoset)
        if (StashDbApiService.isJavScene(scene)) {
            extractJavTrailersTrailer(
                context = context,
                scene = scene,
                forceWebView = forceWebView
            )?.let { javTrailer ->
                putCachedTrailer(cacheKey, javTrailer)
                return@withContext javTrailer
            }
            return@withContext null
        }

        // Phase 1: Fast HTTP + Direct API + SSR JSON across all candidate URLs
        if (!forceWebView) {
            for (url in candidates) {
                val urlCacheKey = "$url|${scene.title}"
                trailerCache[urlCacheKey]?.let { cached ->
                    putCachedTrailer(cacheKey, cached)
                    return@withContext cached
                }
                try {
                    val fastResolved = extractFromHtmlAndApis(
                        rawUrl = url,
                        sceneTitle = scene.title,
                        studioName = studioName,
                        performerNames = performerNames
                    )
                    if (fastResolved != null) {
                        putCachedTrailer(urlCacheKey, fastResolved)
                        putCachedTrailer(cacheKey, fastResolved)
                        return@withContext fastResolved
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Fast HTTP trailer extraction failed for $url: ${e.message}")
                }
            }
        }

        // Phase 2: Automatic Layer 5 Headless WebView Sniffer fallback for JS-hydrated / SPA / Cloudflare / modal-player studio sites
        val webViewCandidates = candidates.take(if (forceWebView) 1 else 2)
        for (url in webViewCandidates) {
            try {
                val sniffed = HeadlessWebViewTrailerSniffer.sniffTrailer(
                    context = context,
                    targetUrl = url,
                    sceneTitle = scene.title,
                    timeoutMs = 8_500L
                )
                if (sniffed != null) {
                    putCachedTrailer("$url|${scene.title}", sniffed)
                    putCachedTrailer(cacheKey, sniffed)
                    return@withContext sniffed
                }
            } catch (e: Exception) {
                Log.w(TAG, "WebView trailer sniffer failed for $url: ${e.message}")
            }
        }

        null
    }

    private suspend fun extractJavTrailersTrailer(
        context: Context?,
        scene: StashScene,
        forceWebView: Boolean
    ): ResolvedTrailer? = withContext(Dispatchers.IO) {
        val pageData = Vipercrape.getOrFetchJavTrailersPage(scene)
        val performerNames = (scene.allPerformers.ifEmpty { scene.femalePerformers }).map { it.name }

        val dmmPrimaryHeaders = mapOf(
            "User-Agent" to DEFAULT_UA,
            "Referer" to "https://www.dmm.co.jp/",
            "Origin" to "https://www.dmm.co.jp",
            "Cookie" to "age_check_done=1; ckcy=1"
        )
        val dmmMinimalHeaders = mapOf(
            "User-Agent" to DEFAULT_UA,
            "Cookie" to "age_check_done=1; ckcy=1"
        )

        // Tier 1: Extract trailer directly from the shared JavTrailers HTML / JSON payload
        if (pageData != null && !forceWebView) {
            val javTrailersHeaders = mapOf(
                "User-Agent" to DEFAULT_UA,
                "Referer" to pageData.pageUrl,
                "Origin" to "https://javtrailers.com"
            )
            val anchor = buildSceneAnchor(pageData.pageUrl, scene.title, performerNames)

            val rawCandidates = mutableListOf<ScoredTrailerCandidate>()
            rawCandidates.addAll(
                extractFromHtmlDocument(
                    html = pageData.html,
                    pageUrl = pageData.pageUrl,
                    defaultHeaders = javTrailersHeaders,
                    sceneTitle = scene.title,
                    anchor = anchor,
                    requireStrictAnchorMatch = false
                )
            )

            // Scan unescaped HTML/scripts explicitly for DMM freepv & JavTrailers media URLs
            val unescapedHtml = pageData.html
                .replace("\\/", "/")
                .replace("\\u002F", "/")
                .replace("&amp;", "&")

            val dmmVideoRegex = Regex(
                """https?://(?:cc3001\.dmm\.co\.jp|awscc3001\.r18\.com)/litevideo/freepv/[^\s"'<>\\]+?\.mp4(?:\?[^\s"'<>\\]*)?""",
                RegexOption.IGNORE_CASE
            )
            val genericJavMediaRegex = Regex(
                """https?://[^\s"'<>\\]+?(?:\.mp4|\.m3u8)(?:\?[^\s"'<>\\]*)?""",
                RegexOption.IGNORE_CASE
            )

            dmmVideoRegex.findAll(unescapedHtml).forEach { m ->
                val rawUrl = m.value.replace("awscc3001.r18.com", "cc3001.dmm.co.jp", ignoreCase = true)
                val upgradedVariants = buildList {
                    val mhb = rawUrl.replace(Regex("_(?:sm|dm|dmb)_w\\.mp4", RegexOption.IGNORE_CASE), "_mhb_w.mp4")
                    val dmb = rawUrl.replace(Regex("_(?:sm|dm|dmb)_w\\.mp4", RegexOption.IGNORE_CASE), "_dmb_w.mp4")
                    if (mhb != rawUrl) add(mhb to 960)
                    if (dmb != rawUrl) add(dmb to 930)
                    val baseScore = when {
                        rawUrl.contains("_mhb_w", ignoreCase = true) -> 960
                        rawUrl.contains("_dmb_w", ignoreCase = true) -> 930
                        rawUrl.contains("_dm_w", ignoreCase = true) -> 900
                        else -> 860
                    }
                    add(rawUrl to baseScore)
                }
                for ((urlVariant, score) in upgradedVariants) {
                    rawCandidates.add(
                        ScoredTrailerCandidate(
                            url = urlVariant,
                            format = "MP4",
                            score = score,
                            qualityLabel = "JAV Trailer",
                            headers = dmmPrimaryHeaders
                        )
                    )
                }
            }

            genericJavMediaRegex.findAll(unescapedHtml).forEach { m ->
                val url = m.value.trim()
                if (isPlayableCandidateUrl(url)) {
                    val lower = url.lowercase(Locale.US)
                    val isJavHost = lower.contains("javtrailers") ||
                        lower.contains("dmm.co.jp") ||
                        lower.contains("cloudfront") ||
                        lower.contains("trailer") ||
                        lower.contains("sample") ||
                        lower.contains("preview")
                    if (isJavHost) {
                        rawCandidates.add(
                            ScoredTrailerCandidate(
                                url = url,
                                format = detectFormat(url),
                                score = if (lower.contains("_mhb_w")) 950 else if (lower.contains("javtrailers")) 910 else 850,
                                qualityLabel = "JAV Trailer",
                                headers = if (lower.contains("dmm.co.jp")) dmmPrimaryHeaders else javTrailersHeaders
                            )
                        )
                    }
                }
            }

            val ranked = rankCandidates(rawCandidates, anchor = null)
            for (cand in ranked.take(6)) {
                val headerTries = if (cand.url.contains("dmm.co.jp", ignoreCase = true)) {
                    listOf(dmmPrimaryHeaders, javTrailersHeaders, dmmMinimalHeaders)
                } else {
                    listOf(javTrailersHeaders, mapOf("User-Agent" to DEFAULT_UA))
                }
                for (hdrs in headerTries) {
                    verifyPlayableStream(cand.copy(headers = hdrs))?.let { verified ->
                        return@withContext verified
                    }
                }
            }
        }

        // Tier 2: Direct DMM preview probing using content IDs discovered on JavTrailers page / JAV code
        if (!forceWebView) {
            val (possibleIds, dmmPrimaryCandidates) = Vipercrape.buildJavTrailersLookupCandidates(scene)
            val orderedCids = buildList {
                pageData?.dmmCids?.forEach { add(it) }
                pageData?.videoId?.let { add(it) }
                dmmPrimaryCandidates.forEach { add(it) }
                Vipercrape.extractJavContentIds(scene).forEach { add(it) }
                possibleIds.forEach { add(it) }
            }.map { it.trim().lowercase(Locale.US) }
                .filter { it.length >= 5 }
                .distinct()
                .take(4)

            val suffixes = listOf("_mhb_w.mp4" to 960, "_dmb_w.mp4" to 930, "_dm_w.mp4" to 900, "_sm_w.mp4" to 860)
            for (cid in orderedCids) {
                val p1 = cid.take(1)
                val p3 = cid.take(3)
                val verifiedForCid = coroutineScope {
                    suffixes.map { (suffix, priorityScore) ->
                        async {
                            val url = "https://cc3001.dmm.co.jp/litevideo/freepv/$p1/$p3/$cid/$cid$suffix"
                            val cand = ScoredTrailerCandidate(
                                url = url,
                                format = "MP4",
                                score = priorityScore,
                                qualityLabel = "JAV Trailer",
                                headers = dmmPrimaryHeaders
                            )
                            val resolved = verifyPlayableStream(cand)
                                ?: verifyPlayableStream(cand.copy(headers = dmmMinimalHeaders))
                            resolved?.let { priorityScore to it }
                        }
                    }.awaitAll().filterNotNull().maxByOrNull { it.first }?.second
                }
                if (verifiedForCid != null) {
                    return@withContext verifiedForCid
                }
            }
        }

        // Tier 3: Headless WebView Sniffer on the confirmed JavTrailers page if JS hydration is needed
        if (context != null && (pageData != null || forceWebView)) {
            val targetUrl = pageData?.pageUrl
                ?: Vipercrape.buildJavTrailersLookupCandidates(scene).first.firstOrNull()?.let { "https://javtrailers.com/video/$it" }
            if (!targetUrl.isNullOrBlank()) {
                try {
                    val sniffed = HeadlessWebViewTrailerSniffer.sniffTrailer(
                        context = context,
                        targetUrl = targetUrl,
                        sceneTitle = scene.title,
                        timeoutMs = 8_500L
                    )
                    if (sniffed != null) {
                        return@withContext sniffed
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "JavTrailers WebView sniffer failed for $targetUrl: ${e.message}")
                }
            }
        }

        null
    }

    internal fun buildCandidateSceneUrls(scene: StashScene): List<String> {
        // Combine studioUrl and sceneUrls and rank them by studio name match so that e.g.
        // www.freeuse.com/movies/... is ALWAYS tried before app.reptyle.com/movies/32711 for "Freeuse Fantasy"!
        val linkObjects = mutableListOf<StashSceneLink>()
        scene.sceneUrls.forEach { link ->
            if (link.url.isNotBlank()) linkObjects.add(link)
        }
        scene.studioUrl?.trim()?.takeIf { it.isNotBlank() }?.let { sUrl ->
            if (linkObjects.none { it.url.equals(sUrl, ignoreCase = true) }) {
                linkObjects.add(0, StashSceneLink(url = sUrl, type = "STUDIO"))
            }
        }
        val rankedLinks = StashDbApiService.rankSceneLinksForStudio(
            links = linkObjects,
            studioName = scene.studioName,
            parentStudioName = scene.parentStudioName
        )

        val rawLinks = mutableListOf<String>()
        rankedLinks.mapNotNull { it.url.trim().takeIf { u -> u.isNotBlank() } }.forEach { rawLinks.add(it) }
        if (scene.id.startsWith("http://", ignoreCase = true) || scene.id.startsWith("https://", ignoreCase = true)) {
            rawLinks.add(scene.id.trim())
        }

        val slug = slugifyTitle(scene.title)
        val studioLower = (scene.studioName ?: scene.parentStudioName).orEmpty().lowercase().replace(Regex("[^a-z0-9]"), "")

        val expanded = mutableListOf<String>()
        for (link in rawLinks.distinct()) {
            val normalized = normalizePageUrl(link) ?: continue
            val isBareRoot = try {
                val u = URI(normalized)
                val p = u.path?.trim('/') ?: ""
                p.isEmpty() && u.query.isNullOrBlank()
            } catch (_: Exception) {
                false
            }

            if (isBareRoot && slug.isNotEmpty()) {
                val origin = extractOrigin(normalized)
                val hostLower = origin.lowercase()
                if (VMG_DOMAINS.any { hostLower.contains(it) }) {
                    expanded.add("$origin/videos/$slug")
                } else {
                    expanded.add("$origin/videos/$slug")
                    expanded.add("$origin/video/$slug")
                    expanded.add("$origin/movies/$slug")
                    expanded.add("$origin/scenes/$slug")
                }
                expanded.add(normalized)
            } else {
                expanded.add(normalized)
                // If link is a login-gated app.* portal (e.g. app.reptyle.com/movies/32711) and we know the studio slug,
                // synthesize the public tour URL if not already present.
                if (slug.isNotEmpty() && normalized.contains("://app.", ignoreCase = true)) {
                    if (studioLower.contains("freeuse")) {
                        expanded.add(0, "https://www.freeuse.com/movies/$slug")
                    } else if (studioLower.contains("teamskeet")) {
                        expanded.add(0, "https://www.teamskeet.com/movies/$slug")
                    } else if (studioLower.contains("mylf")) {
                        expanded.add(0, "https://www.mylf.com/movies/$slug")
                    }
                }
            }
        }

        if (expanded.isEmpty() && slug.isNotEmpty() && studioLower.isNotEmpty()) {
            val matchedVmg = VMG_DOMAINS.firstOrNull { studioLower.contains(it.substringBefore(".")) }
            if (matchedVmg != null) {
                expanded.add("https://www.$matchedVmg/videos/$slug")
            } else if (studioLower.contains("freeuse")) {
                expanded.add("https://www.freeuse.com/movies/$slug")
            } else if (studioLower.contains("oopsfamily")) {
                expanded.add("https://oopsfamily.com/video/$slug")
            }
        }

        return expanded.distinct()
    }

    suspend fun extractFromHtmlAndApis(
        rawUrl: String,
        sceneTitle: String? = null,
        studioName: String? = null,
        performerNames: List<String> = emptyList(),
        hopDepth: Int = 0
    ): ResolvedTrailer? = withContext(Dispatchers.IO) {
        val pageUrl = normalizePageUrl(rawUrl) ?: return@withContext null
        val origin = extractOrigin(pageUrl)
        val anchor = buildSceneAnchor(pageUrl, sceneTitle, performerNames)

        val baseHeaders = mapOf(
            "User-Agent" to DEFAULT_UA,
            "Referer" to "$origin/",
            "Origin" to origin
        )

        // Direct media link check
        if (isDirectMediaFileUrl(pageUrl)) {
            val directCandidate = ScoredTrailerCandidate(
                url = pageUrl,
                format = detectFormat(pageUrl),
                score = 1000,
                qualityLabel = "Direct Trailer",
                headers = baseHeaders
            )
            return@withContext verifyPlayableStream(directCandidate)
        }

        // Unified Pornhub URL resolution (shared preview & stream bundle)
        if (VideoResolvers.isPornhubUrl(pageUrl)) {
            extractPornhubUnifiedTrailer(sceneId = null, rawPageUrl = pageUrl)?.let {
                return@withContext it
            }
        }

        if (XhamsterScraper.isXhamsterUrl(pageUrl)) {
            try {
                val streams = XhamsterScraper.extractStreams(pageUrl)
                val best = streams.firstOrNull { it.isDefault } ?: streams.firstOrNull()
                if (best != null) {
                    return@withContext ResolvedTrailer(
                        url = best.url,
                        format = best.format,
                        headers = best.headers.ifEmpty { baseHeaders }
                    )
                }
            } catch (_: Exception) {}
        }

        val isVmgSite = VMG_DOMAINS.any { pageUrl.contains(it, ignoreCase = true) }
        val isProject1Site = PROJECT1_DOMAINS.any { pageUrl.contains(it, ignoreCase = true) }
        val isGammaSite = GAMMA_DOMAINS.any { pageUrl.contains(it, ignoreCase = true) }
        val isPaperStreetSite = PAPER_STREET_DOMAINS.any { pageUrl.contains(it, ignoreCase = true) }
        val releaseId = anchor.releaseId

        // Fast-path A: If we already have a cached Project1 instance_token for this origin, query API immediately!
        if (isProject1Site && releaseId != null) {
            val cachedToken = instanceTokenCache[origin]
            if (!cachedToken.isNullOrBlank()) {
                val fastP1 = queryProject1ServiceApi(
                    releaseId = releaseId,
                    sceneTitle = sceneTitle,
                    instanceToken = cachedToken,
                    origin = origin,
                    referer = pageUrl,
                    playbackHeaders = baseHeaders,
                    anchor = anchor
                )
                selectAndVerifyPlayableCandidate(fastP1, anchor)?.let { return@withContext it }
            }
        }

        // Fast-path B: If we already have cached Gamma Algolia credentials for this origin, query Algolia immediately!
        if (isGammaSite) {
            val cachedAlgolia = algoliaCredsCache[origin]
            if (cachedAlgolia != null) {
                val fastGamma = queryGammaAlgoliaApi(
                    appId = cachedAlgolia.first,
                    apiKey = cachedAlgolia.second,
                    releaseId = releaseId,
                    sceneTitle = sceneTitle,
                    origin = origin,
                    referer = pageUrl,
                    playbackHeaders = baseHeaders,
                    anchor = anchor
                )
                selectAndVerifyPlayableCandidate(fastGamma, anchor)?.let { return@withContext it }
            }
        }

        // Run VMG GraphQL API and HTML page fetch concurrently for maximum speed on VMG domains
        return@withContext coroutineScope {
            val vmgDeferred = if (isVmgSite) {
                async {
                    queryVmgGraphQlFallback(
                        pageUrl = pageUrl,
                        sceneTitle = sceneTitle,
                        playbackHeaders = baseHeaders,
                        anchor = anchor
                    )
                }
            } else {
                null
            }

            // Fetch HTML & capture Set-Cookie headers
            var html = ""
            var responseCookies = ""
            var finalPageUrl = pageUrl
            try {
                val req = Request.Builder()
                    .url(pageUrl)
                    .header("User-Agent", DEFAULT_UA)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Referer", "$origin/")
                    .header("Cookie", mergeCookieStrings(AGE_GATE_COOKIES, NetworkClient.getCookieHeader(pageUrl)))
                    .build()

                val res = NetworkClient.okHttpClient.newCall(req).await()
                finalPageUrl = res.request.url.toString()
                val setCookies = res.headers("Set-Cookie").map { it.substringBefore(';') }
                responseCookies = setCookies.joinToString("; ")
                html = res.body?.string().orEmpty()
                res.close()
            } catch (e: Exception) {
                Log.w(TAG, "HTTP fetch failed for $pageUrl: ${e.message}")
            }

            val finalOrigin = extractOrigin(finalPageUrl)
            val mergedCookies = mergeCookieStrings(
                AGE_GATE_COOKIES,
                NetworkClient.getCookieHeader(finalPageUrl),
                responseCookies
            )

            val playbackHeaders = mapOf(
                "User-Agent" to DEFAULT_UA,
                "Referer" to finalPageUrl,
                "Origin" to finalOrigin,
                "Cookie" to mergedCookies
            )

            // Preserve original anchor's releaseId and urlSlug if the page redirected to a generic /join or /verify URL
            val redirectedToGenericLanding = wasRedirectedToGenericLandingPage(pageUrl, finalPageUrl)
            val effectiveAnchor = if (redirectedToGenericLanding) {
                anchor
            } else {
                val finalPageAnchor = buildSceneAnchor(finalPageUrl, sceneTitle, performerNames)
                anchor.copy(
                    releaseId = anchor.releaseId ?: finalPageAnchor.releaseId,
                    urlSlug = anchor.urlSlug ?: finalPageAnchor.urlSlug
                )
            }

            val allCandidates = mutableListOf<ScoredTrailerCandidate>()

            // Collect concurrent VMG GraphQL results if any
            vmgDeferred?.await()?.let { vmgList ->
                allCandidates.addAll(
                    vmgList.map { it.copy(headers = playbackHeaders) }
                )
            }

            val finalReleaseId = effectiveAnchor.releaseId ?: releaseId

            // Layer 2a: Project1Service (Aylo / MindGeek / Brazzers / Bangbros / MyPervyFamily / RealityKings / Mofos / etc.)
            val detectedProject1 = isProject1Site ||
                PROJECT1_DOMAINS.any { finalPageUrl.contains(it, ignoreCase = true) } ||
                html.contains("project1service.com", ignoreCase = true) ||
                html.contains("project1content.com", ignoreCase = true) ||
                mergedCookies.contains("instance_token=", ignoreCase = true)

            if (detectedProject1) {
                val instanceToken = extractInstanceToken(mergedCookies, html, finalOrigin)
                if (!instanceToken.isNullOrBlank()) {
                    instanceTokenCache[finalOrigin] = instanceToken
                    instanceTokenCache[origin] = instanceToken
                    val p1Candidates = queryProject1ServiceApi(
                        releaseId = finalReleaseId,
                        sceneTitle = sceneTitle,
                        instanceToken = instanceToken,
                        origin = finalOrigin,
                        referer = pageUrl,
                        playbackHeaders = playbackHeaders,
                        anchor = effectiveAnchor
                    )
                    allCandidates.addAll(p1Candidates)
                }
            }

            // Layer 2b: Gamma Entertainment Algolia Direct API (Girlsway, CuckoldSessions, MommysBoy, TabooHeat, AdultTime, EvilAngel, etc.)
            val algoliaCreds = extractAlgoliaCredentials(html, finalOrigin)
                ?: if (isGammaSite) algoliaCredsCache[origin] else null
            if (algoliaCreds != null) {
                algoliaCredsCache[finalOrigin] = algoliaCreds
                algoliaCredsCache[origin] = algoliaCreds
                val gammaCandidates = queryGammaAlgoliaApi(
                    appId = algoliaCreds.first,
                    apiKey = algoliaCreds.second,
                    releaseId = finalReleaseId,
                    sceneTitle = sceneTitle,
                    origin = finalOrigin,
                    referer = pageUrl,
                    playbackHeaders = playbackHeaders,
                    anchor = effectiveAnchor
                )
                allCandidates.addAll(gammaCandidates)
            }

            // Layer 2d: ThePornDB (theporndb.net / metadataapi.net) Inertia & external studio URL hop
            if (isThePornDbSceneUrl(pageUrl) || isThePornDbSceneUrl(finalPageUrl)) {
                resolveThePornDbTrailer(
                    pageUrl = finalPageUrl,
                    html = html,
                    playbackHeaders = playbackHeaders,
                    sceneTitle = sceneTitle,
                    studioName = studioName,
                    performerNames = performerNames,
                    anchor = effectiveAnchor,
                    hopDepth = hopDepth
                )?.let { return@coroutineScope it }
            }

            // Layer 3 & 4: Parse HTML (Next.js __NEXT_DATA__, __next_f RSC, Inertia data-page, JSON-LD, OpenGraph, Main <video>/<dl8-video>, KVS/JWPlayer, Regex)
            if (html.isNotBlank()) {
                val htmlCandidates = extractFromHtmlDocument(
                    html = html,
                    pageUrl = if (redirectedToGenericLanding) pageUrl else finalPageUrl,
                    defaultHeaders = playbackHeaders,
                    sceneTitle = sceneTitle,
                    anchor = effectiveAnchor,
                    requireStrictAnchorMatch = redirectedToGenericLanding
                )
                allCandidates.addAll(htmlCandidates)
            }

            // Layer 2c: Paper Street Media / TeamSkeet / MYLF / FamilyStrokes / Freeuse Firebase Realtime DB lookup
            // Run whenever redirected OR HTML parsing did not yield a high-confidence scene-matched stream
            if (isPaperStreetSite && (redirectedToGenericLanding || allCandidates.none { it.score >= 700 })) {
                val psmCandidates = queryPaperStreetFirebaseFallback(
                    pageUrl = pageUrl,
                    studioName = studioName,
                    html = html,
                    playbackHeaders = playbackHeaders,
                    anchor = effectiveAnchor
                )
                allCandidates.addAll(psmCandidates)
            }

            // Layer 2e: AdultEmpire white-label storefronts (*-streaming-scene-video.html, jayspov.net, elegantangel.com, etc.)
            if ((isAdultEmpireStyleUrl(pageUrl) || isAdultEmpireStyleHtml(html)) && allCandidates.none { it.score >= 650 }) {
                val aeCandidates = queryAdultEmpirePreviewEndpoints(
                    pageUrl = finalPageUrl,
                    html = html,
                    releaseId = finalReleaseId,
                    mergedCookies = mergedCookies,
                    playbackHeaders = playbackHeaders,
                    sceneTitle = sceneTitle,
                    anchor = effectiveAnchor
                )
                allCandidates.addAll(aeCandidates)
            }

            // Layer 3b: VMG GraphQL API fallback if URL redirected to a VMG domain
            if (allCandidates.isEmpty() && !isVmgSite && VMG_DOMAINS.any { finalPageUrl.contains(it, ignoreCase = true) }) {
                val vmgCandidates = queryVmgGraphQlFallback(
                    pageUrl = finalPageUrl,
                    sceneTitle = sceneTitle,
                    playbackHeaders = playbackHeaders,
                    anchor = effectiveAnchor
                )
                allCandidates.addAll(vmgCandidates)
            }

            // Layer 4b: Follow embedded player <iframe> or VideoObject embedUrl if outer page had no high-confidence stream
            if (!redirectedToGenericLanding && allCandidates.none { it.score >= 550 } && html.isNotBlank()) {
                val iframeUrls = extractPlayerIframeUrls(html, finalPageUrl)
                for (iframeUrl in iframeUrls.take(3)) {
                    try {
                        val iframeReq = Request.Builder()
                            .url(iframeUrl)
                            .header("User-Agent", DEFAULT_UA)
                            .header("Referer", finalPageUrl)
                            .header("Cookie", mergedCookies)
                            .build()
                        val iframeRes = NetworkClient.okHttpClient.newCall(iframeReq).await()
                        val iframeHtml = iframeRes.body?.string().orEmpty()
                        iframeRes.close()
                        if (iframeHtml.isNotBlank()) {
                            val iframeHeaders = playbackHeaders + ("Referer" to iframeUrl)
                            allCandidates.addAll(
                                extractFromHtmlDocument(
                                    html = iframeHtml,
                                    pageUrl = iframeUrl,
                                    defaultHeaders = iframeHeaders,
                                    sceneTitle = sceneTitle,
                                    anchor = effectiveAnchor
                                )
                            )
                            if (allCandidates.any { it.score >= 550 }) break
                        }
                    } catch (_: Exception) {}
                }
            }

            selectAndVerifyPlayableCandidate(allCandidates, effectiveAnchor)
        }
    }

    /**
     * Detects when a request for a specific scene URL (e.g. `/updates/...`, `/movies/...`, `/video/...`)
     * was HTTP-redirected by the studio server to a generic `/en/join`, `/verify`, `/age-verification`, `/censorship`, or `/tour_..._sfw/` homepage.
     * On such redirected landing pages, generic site promo videos must NOT be mistaken for the scene's trailer!
     */
    internal fun wasRedirectedToGenericLandingPage(requestedUrl: String, finalUrl: String): Boolean {
        if (requestedUrl.equals(finalUrl, ignoreCase = true)) return false
        val reqPath = try { URI(requestedUrl).path?.trim('/').orEmpty() } catch (_: Exception) { "" }
        val finalPath = try { URI(finalUrl).path?.trim('/').orEmpty() } catch (_: Exception) { "" }
        if (reqPath.isEmpty()) return false

        val finalLower = finalPath.lowercase()
        if (finalLower.isEmpty() ||
            finalLower == "verify" ||
            finalLower.startsWith("verify/") ||
            finalLower.endsWith("/verify") ||
            finalLower.contains("age-verif") ||
            finalLower.contains("ageverif") ||
            finalLower.contains("age-gate") ||
            finalLower.contains("agegate") ||
            finalLower.contains("agecheck") ||
            finalLower.contains("age-check") ||
            finalLower.contains("disclaimer") ||
            finalLower.contains("18plus") ||
            finalLower.contains("over18") ||
            finalLower.contains("censorship") ||
            finalLower.endsWith("/join") ||
            finalLower == "join" ||
            finalLower.matches(Regex("^tour_[a-z0-9_]+_sfw$"))
        ) {
            return true
        }
        return false
    }

    internal fun rankCandidates(
        candidates: List<ScoredTrailerCandidate>,
        anchor: SceneIdentityAnchor? = null
    ): List<ScoredTrailerCandidate> {
        return candidates
            .filter { isPlayableCandidateUrl(it.url) }
            .filter { it.score >= 300 } // Reject heavily penalized "related movie" or conflicting-ID candidates
            .filter { cand ->
                anchor == null || !anchor.conflictsWithOtherNumericId(cand.url)
            }
            .groupBy { it.url }
            .map { (_, group) -> group.maxByOrNull { it.score }!! }
            .sortedByDescending { it.score }
    }

    internal fun pickBestCandidate(
        candidates: List<ScoredTrailerCandidate>,
        anchor: SceneIdentityAnchor? = null
    ): ResolvedTrailer? {
        val best = rankCandidates(candidates, anchor).firstOrNull() ?: return null
        return ResolvedTrailer(
            url = best.url,
            format = best.format,
            headers = best.headers,
            qualityLabel = best.qualityLabel,
            fromWebView = false
        )
    }

    /**
     * Probes top ranked candidates with a lightweight HTTP Range request (bytes=0-1023) to verify
     * that the stream is a real video/manifest (MP4, HLS, DASH, WEBM, MPEG-TS) and NOT an HTML page,
     * JSON payload, or 403/404 error page before passing it to ExoPlayer.
     */
    internal suspend fun selectAndVerifyPlayableCandidate(
        candidates: List<ScoredTrailerCandidate>,
        anchor: SceneIdentityAnchor? = null
    ): ResolvedTrailer? {
        val ranked = rankCandidates(candidates, anchor)
        if (ranked.isEmpty()) return null
        for (candidate in ranked.take(4)) {
            val verified = verifyPlayableStream(candidate)
            if (verified != null) return verified
        }
        return null
    }

    internal suspend fun verifyPlayableStream(
        candidate: ScoredTrailerCandidate,
        fromWebView: Boolean = false
    ): ResolvedTrailer? = withContext(Dispatchers.IO) {
        val isManifestUrl = candidate.format == "HLS" ||
            candidate.format == "DASH" ||
            candidate.url.contains(".m3u8", ignoreCase = true) ||
            candidate.url.contains(".mpd", ignoreCase = true) ||
            candidate.url.contains("format=m3u8", ignoreCase = true) ||
            candidate.url.contains("/manifest", ignoreCase = true)

        // Build progressive header attempts:
        // 1) Full headers (Referer + Origin + Cookie)
        // 2) Clean CDN headers (User-Agent + Referer, without foreign Cookie/Origin that many CDNs reject with 403)
        // 3) Minimal User-Agent only (works for Cloudflare Stream, signed CDN URLs, and CORS-strict hosts)
        val ua = candidate.headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            ?: DEFAULT_UA
        val referer = candidate.headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
        val hasCookieOrOrigin = candidate.headers.keys.any {
            it.equals("Cookie", ignoreCase = true) || it.equals("Origin", ignoreCase = true)
        }
        val headerAttempts = buildList {
            add(candidate.headers)
            if (hasCookieOrOrigin && !referer.isNullOrBlank()) {
                add(mapOf("User-Agent" to ua, "Referer" to referer))
            }
            if (candidate.headers.size > 1 || hasCookieOrOrigin) {
                add(mapOf("User-Agent" to ua))
            }
        }

        for (attemptHeaders in headerAttempts) {
            val probePlans = if (isManifestUrl) listOf(false) else listOf(true, false)
            for (useRange in probePlans) {
                try {
                    val reqBuilder = Request.Builder().url(candidate.url)
                    if (useRange) {
                        reqBuilder.header("Range", "bytes=0-1023")
                    }
                    var hasUa = false
                    for ((k, v) in attemptHeaders) {
                        if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
                        reqBuilder.header(k, v)
                    }
                    if (!hasUa) {
                        reqBuilder.header("User-Agent", DEFAULT_UA)
                    }

                    val res = NetworkClient.okHttpClient.newCall(reqBuilder.build()).await()
                    var shouldRetryWithoutRange = false
                    val verified = res.use { response ->
                        val code = response.code
                        if (code == 416 && useRange) {
                            shouldRetryWithoutRange = true
                            return@use null
                        }
                        if (code !in 200..299) {
                            return@use null
                        }

                        val finalUrl = response.request.url.toString()
                        val setCookies = response.headers("Set-Cookie").map { it.substringBefore(';') }
                        val existingCookie = attemptHeaders["Cookie"]
                        val mergedCookieHeader = if (existingCookie != null || setCookies.isNotEmpty()) {
                            mergeCookieStrings(
                                existingCookie,
                                setCookies.joinToString("; ")
                            )
                        } else {
                            ""
                        }
                        val verifiedHeaders = if (mergedCookieHeader.isNotBlank()) {
                            attemptHeaders + ("Cookie" to mergedCookieHeader)
                        } else {
                            attemptHeaders
                        }

                        val contentType = response.header("Content-Type")?.lowercase().orEmpty()
                        val bodySource = response.body?.source()
                        bodySource?.request(1024)
                        val peekBytes = bodySource?.buffer?.clone()?.readByteArray(
                            minOf(1024L, bodySource.buffer.size)
                        ) ?: ByteArray(0)

                        val firstText = String(
                            peekBytes,
                            0,
                            minOf(peekBytes.size, 512),
                            Charsets.UTF_8
                        ).trimStart { it <= ' ' || it == '\uFEFF' }

                        // 1. Check for HLS manifest (#EXTM3U) even if URL had no .m3u8 extension
                        if (contentType.contains("mpegurl") ||
                            contentType.contains("m3u") ||
                            firstText.startsWith("#EXTM3U", ignoreCase = true)
                        ) {
                            return@use ResolvedTrailer(
                                url = finalUrl,
                                format = "HLS",
                                headers = verifiedHeaders,
                                qualityLabel = candidate.qualityLabel,
                                fromWebView = fromWebView
                            )
                        }

                        // 2. Check for DASH manifest (<MPD)
                        if (contentType.contains("dash+xml") ||
                            firstText.contains("<MPD", ignoreCase = true)
                        ) {
                            return@use ResolvedTrailer(
                                url = finalUrl,
                                format = "DASH",
                                headers = verifiedHeaders,
                                qualityLabel = candidate.qualityLabel,
                                fromWebView = fromWebView
                            )
                        }

                        // 3. Reject HTML, JSON, XML, plain text error messages, CSS, JS, or images
                        if (contentType.startsWith("text/html") ||
                            contentType.startsWith("application/xhtml") ||
                            contentType.startsWith("application/json") ||
                            contentType.startsWith("text/plain") ||
                            contentType.startsWith("text/xml") ||
                            contentType.startsWith("application/xml") ||
                            contentType.startsWith("image/") ||
                            contentType.startsWith("text/css") ||
                            contentType.contains("javascript")
                        ) {
                            return@use null
                        }

                        if (firstText.startsWith("<!doctype", ignoreCase = true) ||
                            firstText.startsWith("<html", ignoreCase = true) ||
                            firstText.startsWith("<head", ignoreCase = true) ||
                            firstText.startsWith("<body", ignoreCase = true) ||
                            firstText.startsWith("<script", ignoreCase = true) ||
                            firstText.startsWith("<?xml", ignoreCase = true) ||
                            firstText.startsWith("<error", ignoreCase = true) ||
                            firstText.startsWith("{") ||
                            firstText.startsWith("[")
                        ) {
                            return@use null
                        }

                        // 4. Check binary container magic bytes (MP4/MOV, WebM/MKV, MPEG-TS, FLV)
                        val isWebmMagic = peekBytes.size >= 4 &&
                            peekBytes[0] == 0x1A.toByte() &&
                            peekBytes[1] == 0x45.toByte() &&
                            peekBytes[2] == 0xDF.toByte() &&
                            peekBytes[3] == 0xA3.toByte()

                        if (isWebmMagic || contentType.contains("webm")) {
                            return@use ResolvedTrailer(
                                url = finalUrl,
                                format = "WEBM",
                                headers = verifiedHeaders,
                                qualityLabel = candidate.qualityLabel,
                                fromWebView = fromWebView
                            )
                        }

                        val boxType = if (peekBytes.size >= 8) {
                            String(peekBytes, 4, 4, Charsets.US_ASCII)
                        } else {
                            ""
                        }
                        val isMp4Magic = boxType in setOf("ftyp", "moov", "mdat", "wide", "free", "skip", "styp", "pnot")
                        val isTsMagic = peekBytes.isNotEmpty() && peekBytes[0] == 0x47.toByte()
                        val isFlvMagic = peekBytes.size >= 3 &&
                            peekBytes[0] == 'F'.code.toByte() &&
                            peekBytes[1] == 'L'.code.toByte() &&
                            peekBytes[2] == 'V'.code.toByte()

                        if (isMp4Magic || isTsMagic || isFlvMagic ||
                            (contentType.startsWith("video/") && peekBytes.size >= 16) ||
                            ((contentType.contains("octet-stream") || contentType.contains("mp4")) && isDirectMediaFileUrl(finalUrl) && peekBytes.size >= 16)
                        ) {
                            val detectedFmt = when {
                                candidate.format == "HLS" || candidate.format == "DASH" || candidate.format == "WEBM" -> candidate.format
                                else -> detectFormat(finalUrl)
                            }
                            return@use ResolvedTrailer(
                                url = finalUrl,
                                format = detectedFmt,
                                headers = verifiedHeaders,
                                qualityLabel = candidate.qualityLabel,
                                fromWebView = fromWebView
                            )
                        }

                        null
                    }
                    if (verified != null) return@withContext verified
                    if (!shouldRetryWithoutRange) break
                } catch (e: Exception) {
                    Log.w(TAG, "Stream verification failed for ${candidate.url}: ${e.message}")
                    break
                }
            }
        }
        null
    }

    internal fun extractNumericReleaseId(url: String): String? {
        val m = Pattern.compile(
            """/(?:video|videos|scene|scenes|release|releases|watch|movie|movies|trailer|trailers)/(\d{3,12})(?:/|-|$|\?)""",
            Pattern.CASE_INSENSITIVE
        ).matcher(url)
        if (m.find()) return m.group(1)
        val mEnd = Pattern.compile("""/(\d{4,12})(?:/|$|\?)""").matcher(url)
        if (mEnd.find()) return mEnd.group(1)
        // Match trailing numeric ID on slug URLs (e.g. naughtyamerica.com/scene/title-slug-34079)
        val mTrailingSlug = Pattern.compile(
            """/(?:video|videos|scene|scenes|release|releases|watch|movie|movies|trailer|trailers|update|updates)/[^/?#]*?-(\d{4,10})(?:\.html?)?(?:/|$|\?)""",
            Pattern.CASE_INSENSITIVE
        ).matcher(url)
        return if (mTrailingSlug.find()) mTrailingSlug.group(1) else null
    }

    internal fun extractUrlSlug(url: String): String? {
        return try {
            val path = URI(url).path?.trim('/') ?: return null
            val segments = path.split('/').filter { it.isNotBlank() }
            if (segments.isEmpty()) return null
            val last = segments.last()
            if (last.all { it.isDigit() }) {
                // e.g. /en/video/girlsway/Presentation-Temptation/288203 -> Presentation-Temptation
                segments.dropLast(1).lastOrNull()?.takeIf {
                    !it.equals("movies", true) &&
                        !it.equals("videos", true) &&
                        !it.equals("video", true) &&
                        !it.equals("scenes", true) &&
                        !it.equals("scene", true)
                }
            } else {
                last.substringBeforeLast('.').takeIf { it.length >= 3 && !it.all { c -> c.isDigit() } }
            }
        } catch (_: Exception) {
            null
        }
    }

    internal suspend fun extractInstanceToken(
        mergedCookies: String,
        html: String,
        origin: String
    ): String? {
        instanceTokenCache[origin]?.takeIf { it.isNotBlank() }?.let { return it }

        // 1. Check cookies for instance_token
        val cookieMatcher = Pattern.compile("""(?:^|;\s*)instance_token=([^;]+)""").matcher(mergedCookies)
        if (cookieMatcher.find()) {
            val raw = cookieMatcher.group(1)?.trim().orEmpty()
            if (raw.isNotEmpty()) {
                val decoded = try {
                    URLDecoder.decode(raw, "UTF-8")
                } catch (_: Exception) {
                    raw
                }
                instanceTokenCache[origin] = decoded
                return decoded
            }
        }

        // 2. Check HTML for explicit "instance_token" key
        val htmlKeyMatcher = Pattern.compile(""""instance_token"\s*:\s*"([^"]+)"""").matcher(html)
        if (htmlKeyMatcher.find()) {
            val token = htmlKeyMatcher.group(1)?.trim()
            if (!token.isNullOrBlank()) {
                instanceTokenCache[origin] = token
                return token
            }
        }

        // 3. Scan HTML for embedded Project1/MindGeek HS256 JWT (used by Brazzers, Bangbros, MyPervyFamily, etc.)
        val jwtMatcher = Pattern.compile("""(eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9\.[a-zA-Z0-9_-]{20,}\.[a-zA-Z0-9_-]{20,})""").matcher(html)
        if (jwtMatcher.find()) {
            val jwt = jwtMatcher.group(1)?.trim()
            if (!jwt.isNullOrBlank()) {
                instanceTokenCache[origin] = jwt
                return jwt
            }
        }

        // 4. Request origin root to trigger Set-Cookie: instance_token or capture root HTML JWT
        try {
            val req = Request.Builder()
                .url("$origin/")
                .header("User-Agent", DEFAULT_UA)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()
            val res = NetworkClient.okHttpClient.newCall(req).await()
            val setCookies = res.headers("Set-Cookie")
            val rootBody = res.body?.string().orEmpty()
            res.close()
            for (sc in setCookies) {
                if (sc.contains("instance_token=")) {
                    val raw = sc.substringAfter("instance_token=").substringBefore(';').trim()
                    if (raw.isNotEmpty()) {
                        val decoded = try {
                            URLDecoder.decode(raw, "UTF-8")
                        } catch (_: Exception) {
                            raw
                        }
                        instanceTokenCache[origin] = decoded
                        return decoded
                    }
                }
            }
            val rootJwtMatcher = Pattern.compile("""(eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9\.[a-zA-Z0-9_-]{20,}\.[a-zA-Z0-9_-]{20,})""").matcher(rootBody)
            if (rootJwtMatcher.find()) {
                val jwt = rootJwtMatcher.group(1)?.trim()
                if (!jwt.isNullOrBlank()) {
                    instanceTokenCache[origin] = jwt
                    return jwt
                }
            }
        } catch (_: Exception) {}

        return null
    }

    internal suspend fun queryProject1ServiceApi(
        releaseId: String?,
        sceneTitle: String?,
        instanceToken: String,
        origin: String,
        referer: String,
        playbackHeaders: Map<String, String>,
        anchor: SceneIdentityAnchor? = null
    ): List<ScoredTrailerCandidate> {
        val endpoints = mutableListOf<String>()
        if (!releaseId.isNullOrBlank()) {
            endpoints.add("https://site-api.project1service.com/v2/releases/$releaseId")
            endpoints.add("https://site-api.project1service.com/v1/releases/$releaseId")
        }
        if (!sceneTitle.isNullOrBlank()) {
            val encoded = URLEncoder.encode(sceneTitle.trim(), "UTF-8")
            endpoints.add("https://site-api.project1service.com/v2/releases?search=$encoded&type=scene&limit=5")
        }

        val candidates = mutableListOf<ScoredTrailerCandidate>()
        for (endpoint in endpoints) {
            try {
                val req = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", DEFAULT_UA)
                    .header("Accept", "application/json")
                    .header("Instance", instanceToken)
                    .header("Origin", origin)
                    .header("Referer", referer)
                    .build()

                val res = NetworkClient.apiClient.newCall(req).await()
                val body = res.body?.string().orEmpty()
                val ok = res.isSuccessful
                res.close()

                if (ok && body.isNotBlank()) {
                    candidates.addAll(
                        extractFromJsonString(
                            jsonStr = body,
                            baseUrl = referer,
                            defaultHeaders = playbackHeaders,
                            baseKeyPath = "project1_api",
                            anchor = anchor ?: buildSceneAnchor(referer, sceneTitle)
                        )
                    )
                    if (candidates.any { it.score >= 550 }) {
                        break
                    }
                } else if (res.code == 401 || res.code == 403) {
                    instanceTokenCache.remove(origin)
                }
            } catch (e: Exception) {
                Log.d(TAG, "Project1Service API call failed ($endpoint): ${e.message}")
            }
        }
        return candidates
    }

    /**
     * Extracts Algolia `applicationID` and `apiKey` from Gamma Entertainment pages (`window.env = {...}`).
     */
    internal fun extractAlgoliaCredentials(html: String, origin: String): Pair<String, String>? {
        if (html.isNotBlank()) {
            val m = Pattern.compile(
                """"algolia"\s*:\s*\{\s*"applicationID"\s*:\s*"([^"]+)"\s*,\s*"apiKey"\s*:\s*"([^"]+)"""",
                Pattern.CASE_INSENSITIVE
            ).matcher(html)
            if (m.find()) {
                val appId = m.group(1)?.trim().orEmpty()
                val apiKey = m.group(2)?.trim().orEmpty()
                if (appId.isNotEmpty() && apiKey.isNotEmpty()) {
                    return appId to apiKey
                }
            }
        }
        return algoliaCredsCache[origin]
    }

    /**
     * Queries Gamma Entertainment's Algolia `all_scenes` index directly using the page's embedded credentials.
     * Bypasses `/en/join` and `sfw=1` redirects on Girlsway, CuckoldSessions, MommysBoy, TabooHeat, AdultTime, EvilAngel, etc.
     */
    internal suspend fun queryGammaAlgoliaApi(
        appId: String,
        apiKey: String,
        releaseId: String?,
        sceneTitle: String?,
        origin: String,
        referer: String,
        playbackHeaders: Map<String, String>,
        anchor: SceneIdentityAnchor? = null
    ): List<ScoredTrailerCandidate> {
        val effectiveAnchor = anchor ?: buildSceneAnchor(referer, sceneTitle)
        val requestsArray = JSONArray()

        if (!releaseId.isNullOrBlank() && releaseId.all { it.isDigit() }) {
            requestsArray.put(
                JSONObject()
                    .put("indexName", "all_scenes")
                    .put("params", "filters=clip_id=$releaseId&hitsPerPage=5")
            )
        }

        val searchQuery = sceneTitle?.takeIf { it.isNotBlank() }
            ?: effectiveAnchor.urlSlug?.replace("-", " ")
        if (!searchQuery.isNullOrBlank()) {
            val encodedQuery = URLEncoder.encode(searchQuery.trim(), "UTF-8")
            requestsArray.put(
                JSONObject()
                    .put("indexName", "all_scenes")
                    .put("params", "query=$encodedQuery&hitsPerPage=5")
            )
        }

        if (requestsArray.length() == 0) return emptyList()

        val payload = JSONObject().put("requests", requestsArray).toString()
        val endpoint = "https://${appId}-dsn.algolia.net/1/indexes/*/queries?x-algolia-application-id=$appId&x-algolia-api-key=${URLEncoder.encode(apiKey, "UTF-8")}"

        return try {
            val req = Request.Builder()
                .url(endpoint)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("User-Agent", DEFAULT_UA)
                .header("Accept", "application/json")
                .header("Origin", origin)
                .header("Referer", "$origin/")
                .build()

            val res = NetworkClient.apiClient.newCall(req).await()
            val body = res.body?.string().orEmpty()
            val ok = res.isSuccessful
            res.close()

            if (ok && body.isNotBlank()) {
                parseGammaAlgoliaResponse(
                    jsonStr = body,
                    baseUrl = referer,
                    defaultHeaders = playbackHeaders,
                    anchor = effectiveAnchor
                )
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Gamma Algolia API call failed: ${e.message}")
            emptyList()
        }
    }

    internal fun parseGammaAlgoliaResponse(
        jsonStr: String,
        baseUrl: String,
        defaultHeaders: Map<String, String>,
        anchor: SceneIdentityAnchor
    ): List<ScoredTrailerCandidate> {
        val out = mutableListOf<ScoredTrailerCandidate>()
        try {
            val root = JSONObject(jsonStr)
            val results = root.optJSONArray("results") ?: return out
            for (r in 0 until results.length()) {
                val resObj = results.optJSONObject(r) ?: continue
                val hits = resObj.optJSONArray("hits") ?: continue
                for (h in 0 until hits.length()) {
                    val hit = hits.optJSONObject(h) ?: continue
                    val clipId = hit.optString("clip_id").ifBlank { hit.optString("objectID") }.trim()
                    val hitTitle = hit.optString("title").trim()
                    val urlTitle = hit.optString("url_title").trim()

                    val isExactClipMatch = !anchor.releaseId.isNullOrBlank() && clipId == anchor.releaseId
                    val isSlugOrTitleMatch = (!anchor.urlSlug.isNullOrBlank() && urlTitle.equals(anchor.urlSlug, ignoreCase = true)) ||
                        (!anchor.rawTitle.isNullOrBlank() && hitTitle.equals(anchor.rawTitle, ignoreCase = true)) ||
                        anchor.matchesTextOrUrl("$hitTitle $urlTitle")

                    if (!isExactClipMatch && !isSlugOrTitleMatch) {
                        continue
                    }

                    val matchTag = if (isExactClipMatch) "gamma_algolia.scene_id_match" else "gamma_algolia.scene_slug_match"

                    // 1. Parse video_formats array: [{"format": "1080p", "trailer_url": "https://trailers-fame.gammacdn.com/..."}]
                    val videoFormats = hit.optJSONArray("video_formats")
                    if (videoFormats != null) {
                        for (i in 0 until videoFormats.length()) {
                            val vf = videoFormats.optJSONObject(i) ?: continue
                            val fmtLabel = vf.optString("format").trim()
                            val tUrl = vf.optString("trailer_url").trim()
                            val resolved = resolveStreamUrl(tUrl, baseUrl) ?: continue
                            if (isPlayableCandidateUrl(resolved)) {
                                val keyPath = "$matchTag.type_trailer.q_$fmtLabel"
                                out.add(
                                    ScoredTrailerCandidate(
                                        url = resolved,
                                        format = detectFormat(resolved),
                                        score = 550 + scoreResolutionAndKeywords(resolved, keyPath, anchor),
                                        qualityLabel = detectQualityLabel(resolved, fmtLabel),
                                        headers = defaultHeaders
                                    )
                                )
                            }
                        }
                    }

                    // 2. Parse trailers object: {"1080p": "https://...", "720p": "https://..."}
                    val trailersObj = hit.optJSONObject("trailers")
                    if (trailersObj != null) {
                        val keys = trailersObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val tUrl = trailersObj.optString(k).trim()
                            val resolved = resolveStreamUrl(tUrl, baseUrl) ?: continue
                            if (isPlayableCandidateUrl(resolved)) {
                                val keyPath = "$matchTag.type_trailer.q_$k"
                                out.add(
                                    ScoredTrailerCandidate(
                                        url = resolved,
                                        format = detectFormat(resolved),
                                        score = 550 + scoreResolutionAndKeywords(resolved, keyPath, anchor),
                                        qualityLabel = detectQualityLabel(resolved, k),
                                        headers = defaultHeaders
                                    )
                                )
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Failed parsing Gamma Algolia response: ${e.message}")
        }
        return out
    }

    /**
     * Queries Paper Street Media / TeamSkeet / MYLF / FamilyStrokes / Freeuse public Firebase Realtime Database
     * when the main tour page redirects to `/verify` or hydrates client-side.
     */
    internal suspend fun queryPaperStreetFirebaseFallback(
        pageUrl: String,
        studioName: String?,
        html: String = "",
        playbackHeaders: Map<String, String>,
        anchor: SceneIdentityAnchor
    ): List<ScoredTrailerCandidate> {
        val slug = anchor.urlSlug ?: anchor.titleSlug ?: return emptyList()
        val studioLower = studioName.orEmpty().lowercase()
        val hostLower = pageUrl.lowercase()

        // 1. Dynamically discover any firebaseio.com/<siteKey> embedded in page HTML/config
        val dynamicBases = mutableListOf<String>()
        if (html.isNotBlank()) {
            val fbMatcher = Pattern.compile(
                """https?://([a-z0-9-]+\.firebaseio\.com)(?:/([a-zA-Z0-9_-]{4,40}))?""",
                Pattern.CASE_INSENSITIVE
            ).matcher(html)
            while (fbMatcher.find()) {
                val host = fbMatcher.group(1)?.trim().orEmpty()
                val prefix = fbMatcher.group(2)?.trim().orEmpty()
                if (host.isNotEmpty()) {
                    if (prefix.isNotEmpty() && !prefix.equals("moviesContent", ignoreCase = true)) {
                        dynamicBases.add("https://$host/$prefix")
                    } else {
                        dynamicBases.add("https://$host")
                    }
                }
            }
        }

        val firebaseKeys = when {
            hostLower.contains("freeuse") || studioLower.contains("freeuse") -> listOf(
                "organic-fuf-eiBei5In",
                "organic-Freeusemilf-uug2tohT",
                "organic-fut-Nie954s3Q"
            )
            hostLower.contains("mylf") || studioLower.contains("mylf") -> listOf(
                "mylf-network-2020",
                "mylf-organic",
                "organic-mylf",
                "ts-organic-UNieTh9i"
            )
            hostLower.contains("familystrokes") || studioLower.contains("familystrokes") -> listOf(
                "ts-organic-UNieTh9i",
                "organic-fs-eiBei5In",
                "fs-organic",
                "SLM-organic-b75inmn9fu",
                "mylf-network-2020",
                "organic-fuf-eiBei5In"
            )
            else -> listOf(
                "ts-organic-UNieTh9i",
                "SLM-organic-b75inmn9fu",
                "mylf-network-2020",
                "organic-fuf-eiBei5In"
            )
        }

        val candidateEndpoints = buildList {
            for (base in dynamicBases.distinct().take(3)) {
                add("$base/moviesContent/$slug.json")
                add("$base/videosContent/$slug.json")
            }
            for (fbKey in firebaseKeys.distinct()) {
                add("https://tms-fuel-1.firebaseio.com/$fbKey/moviesContent/$slug.json")
            }
        }.distinct()

        return coroutineScope {
            candidateEndpoints.map { endpoint ->
                async {
                    try {
                        val req = Request.Builder()
                            .url(endpoint)
                            .header("User-Agent", DEFAULT_UA)
                            .header("Accept", "application/json")
                            .build()
                        val res = NetworkClient.apiClient.newCall(req).await()
                        val body = res.body?.string().orEmpty().trim()
                        res.close()
                        if (body.isNotEmpty() && body != "null" && body.startsWith("{")) {
                            extractFromJsonString(
                                jsonStr = body,
                                baseUrl = pageUrl,
                                defaultHeaders = playbackHeaders,
                                baseKeyPath = "psm_firebase.scene_slug_match",
                                anchor = anchor
                            )
                        } else {
                            emptyList()
                        }
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
        }
    }

    internal fun isThePornDbSceneUrl(url: String): Boolean {
        val lower = url.lowercase()
        return (lower.contains("theporndb.net/scenes/") || lower.contains("metadataapi.net/scenes/"))
    }

    internal fun extractThePornDbScenePayload(html: String): Pair<List<String>, String?> {
        if (html.isBlank()) return emptyList<String>() to null
        val trailerUrls = mutableListOf<String>()
        var externalStudioUrl: String? = null

        fun inspectSceneJson(obj: JSONObject) {
            val target = obj.optJSONObject("scene")
                ?: obj.optJSONObject("data")
                ?: obj.optJSONObject("props")?.optJSONObject("scene")
                ?: obj.optJSONObject("props")?.optJSONObject("data")
                ?: obj

            when (val trailerVal = target.opt("trailer")) {
                is String -> trailerVal.trim().takeIf { it.startsWith("http", ignoreCase = true) }?.let { trailerUrls.add(it) }
                is JSONObject -> {
                    listOf("src", "url", "mp4", "hls", "stream").forEach { k ->
                        trailerVal.optString(k).trim().takeIf { it.startsWith("http", ignoreCase = true) }?.let { trailerUrls.add(it) }
                    }
                }
            }

            if (externalStudioUrl == null) {
                listOf("url", "external_url", "site_url", "source_url").forEach { k ->
                    val candidateUrl = target.optString(k).trim()
                    if (externalStudioUrl == null &&
                        candidateUrl.startsWith("http", ignoreCase = true) &&
                        !isThePornDbSceneUrl(candidateUrl) &&
                        !candidateUrl.contains("theporndb.net", ignoreCase = true) &&
                        !candidateUrl.contains("metadataapi.net", ignoreCase = true)
                    ) {
                        externalStudioUrl = candidateUrl
                    }
                }
            }
        }

        try {
            val trimmed = html.trim()
            if (trimmed.startsWith("{")) {
                inspectSceneJson(JSONObject(trimmed))
            } else {
                val doc = Jsoup.parse(html)
                for (el in doc.select("[data-page]")) {
                    val raw = Parser.unescapeEntities(el.attr("data-page"), false).trim()
                    if (raw.startsWith("{")) {
                        runCatching { inspectSceneJson(JSONObject(raw)) }
                    }
                }
                for (scriptEl in doc.select("script#__NEXT_DATA__, script#__NUXT_DATA__, script[type=application/json], script[type=application/ld+json]")) {
                    val raw = scriptEl.data().trim()
                    if (raw.startsWith("{")) {
                        runCatching { inspectSceneJson(JSONObject(raw)) }
                    }
                }
            }
        } catch (_: Exception) {}

        return trailerUrls.distinct() to externalStudioUrl
    }

    private suspend fun resolveThePornDbTrailer(
        pageUrl: String,
        html: String,
        playbackHeaders: Map<String, String>,
        sceneTitle: String?,
        studioName: String?,
        performerNames: List<String>,
        anchor: SceneIdentityAnchor,
        hopDepth: Int
    ): ResolvedTrailer? {
        val (directTrailers, discoveredStudioUrl) = extractThePornDbScenePayload(html)

        // 1. Verify any direct trailer URL embedded in ThePornDB's Inertia/JSON payload
        if (directTrailers.isNotEmpty()) {
            val candidates = directTrailers.map { tUrl ->
                ScoredTrailerCandidate(
                    url = tUrl,
                    format = detectFormat(tUrl),
                    score = 780 + scoreResolutionAndKeywords(tUrl, "tpdb.type_trailer", anchor),
                    qualityLabel = detectQualityLabel(tUrl, "Trailer"),
                    headers = mapOf("User-Agent" to DEFAULT_UA)
                )
            }
            selectAndVerifyPlayableCandidate(candidates, anchor)?.let { return it }
        }

        // 2. Follow the original official studio URL discovered on ThePornDB (max 1 hop)
        if (hopDepth < 1 && !discoveredStudioUrl.isNullOrBlank()) {
            extractFromHtmlAndApis(
                rawUrl = discoveredStudioUrl,
                sceneTitle = sceneTitle,
                studioName = studioName,
                performerNames = performerNames,
                hopDepth = hopDepth + 1
            )?.let { return it }
        }

        return null
    }

    internal fun isAdultEmpireStyleUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("-streaming-scene-video.html") ||
            lower.contains("-porn-videos.html") ||
            lower.contains("-vod-scene") ||
            lower.contains("adultempire.com/") ||
            lower.contains("jayspov.net/") ||
            lower.contains("elegantangel.com/")
    }

    internal fun isAdultEmpireStyleHtml(html: String): Boolean {
        if (html.isBlank()) return false
        return html.contains("adultempire", ignoreCase = true) ||
            html.contains("imgs1cdn.adultempire", ignoreCase = true) ||
            html.contains("ageConfirmed", ignoreCase = true) ||
            html.contains("streaming-scene-video", ignoreCase = true) ||
            html.contains("/unlimited/clip", ignoreCase = true)
    }

    internal fun extractAdultEmpirePreviewUrls(
        html: String,
        pageUrl: String,
        releaseId: String?
    ): List<String> {
        val out = mutableListOf<String>()
        val origin = extractOrigin(pageUrl)

        if (html.isNotBlank()) {
            try {
                val doc = Jsoup.parse(html, pageUrl)
                val selectors = listOf(
                    "a[href*='trailer']",
                    "a[href*='preview']",
                    "a[href*='/clip']",
                    "a.btn-trailer",
                    "a.btn-preview",
                    "[data-href*='trailer']",
                    "[data-href*='preview']",
                    "[data-href*='clip']",
                    "[data-url*='trailer']",
                    "[data-url*='preview']",
                    "[data-preview-url]",
                    "[data-trailer-url]"
                )
                for (el in doc.select(selectors.joinToString(", "))) {
                    val raw = el.attr("data-trailer-url")
                        .ifBlank { el.attr("data-preview-url") }
                        .ifBlank { el.attr("data-href") }
                        .ifBlank { el.attr("data-url") }
                        .ifBlank { el.attr("href") }
                        .trim()
                    val resolved = resolveStreamUrl(raw, pageUrl) ?: continue
                    val lower = resolved.lowercase()
                    if (!lower.contains("/join") && !lower.contains("/signup") && !lower.contains("/cart") &&
                        !lower.contains("/login") && BLOCKED_URL_KEYWORDS.none { lower.contains(it) }
                    ) {
                        out.add(resolved)
                    }
                }
            } catch (_: Exception) {}
        }

        if (!releaseId.isNullOrBlank() && releaseId.all { it.isDigit() }) {
            out.add("$origin/item/trailer/$releaseId")
            out.add("$origin/movie/trailer/$releaseId")
            out.add("$origin/scene/trailer/$releaseId")
            out.add("$origin/video/trailer/$releaseId")
            out.add("$origin/Stream/Preview/$releaseId")
        }

        return out.distinct().take(6)
    }

    private suspend fun queryAdultEmpirePreviewEndpoints(
        pageUrl: String,
        html: String,
        releaseId: String?,
        mergedCookies: String,
        playbackHeaders: Map<String, String>,
        sceneTitle: String?,
        anchor: SceneIdentityAnchor
    ): List<ScoredTrailerCandidate> {
        val endpoints = extractAdultEmpirePreviewUrls(html, pageUrl, releaseId)
        if (endpoints.isEmpty()) return emptyList()

        val candidates = mutableListOf<ScoredTrailerCandidate>()
        for (endpoint in endpoints) {
            if (isDirectMediaFileUrl(endpoint)) {
                candidates.add(
                    ScoredTrailerCandidate(
                        url = endpoint,
                        format = detectFormat(endpoint),
                        score = 760 + scoreResolutionAndKeywords(endpoint, "adultempire.type_trailer", anchor),
                        qualityLabel = detectQualityLabel(endpoint, "Trailer"),
                        headers = playbackHeaders
                    )
                )
                continue
            }
            try {
                val req = Request.Builder()
                    .url(endpoint)
                    .header("User-Agent", DEFAULT_UA)
                    .header("Accept", "application/json, text/html, */*")
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Referer", pageUrl)
                    .header("Cookie", mergeCookieStrings("ageConfirmed=true", mergedCookies))
                    .build()
                val res = NetworkClient.apiClient.newCall(req).await()
                val ok = res.isSuccessful
                val body = res.body?.string().orEmpty()
                res.close()
                if (ok && body.isNotBlank()) {
                    val trimmed = body.trim()
                    val epHeaders = playbackHeaders + ("Referer" to endpoint)
                    if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                        candidates.addAll(
                            extractFromJsonString(
                                jsonStr = trimmed,
                                baseUrl = endpoint,
                                defaultHeaders = epHeaders,
                                baseKeyPath = "adultempire.type_trailer",
                                anchor = anchor
                            )
                        )
                    } else {
                        candidates.addAll(
                            extractFromHtmlDocument(
                                html = body,
                                pageUrl = endpoint,
                                defaultHeaders = epHeaders,
                                sceneTitle = sceneTitle,
                                anchor = anchor
                            )
                        )
                    }
                    if (candidates.any { it.score >= 650 }) break
                }
            } catch (_: Exception) {}
        }
        return candidates
    }

    internal fun detectVmgSiteName(pageUrl: String): String {
        val lower = pageUrl.lowercase()
        return when {
            lower.contains("blackedraw") -> "BLACKEDRAW"
            lower.contains("blacked") -> "BLACKED"
            lower.contains("tushyraw") -> "TUSHYRAW"
            lower.contains("tushy") -> "TUSHY"
            lower.contains("vixen") -> "VIXEN"
            lower.contains("deeper") -> "DEEPER"
            lower.contains("slayed") -> "SLAYED"
            lower.contains("milfy") -> "MILFY"
            lower.contains("wifey") -> "WIFEY"
            else -> "VIXEN"
        }
    }

    internal suspend fun queryVmgGraphQlFallback(
        pageUrl: String,
        sceneTitle: String?,
        playbackHeaders: Map<String, String>,
        anchor: SceneIdentityAnchor? = null
    ): List<ScoredTrailerCandidate> {
        val origin = extractOrigin(pageUrl)
        val slug = extractUrlSlug(pageUrl)
            ?: sceneTitle?.let { slugifyTitle(it) }
            ?: return emptyList()
        val siteEnum = detectVmgSiteName(pageUrl)
        val effectiveAnchor = anchor ?: buildSceneAnchor(pageUrl, sceneTitle)

        val queries = listOf(
            JSONObject().apply {
                put("operationName", "getVideo")
                put(
                    "variables",
                    JSONObject()
                        .put("videoSlug", slug)
                        .put("site", siteEnum)
                )
                put(
                    "query",
                    """
                    query getVideo(${'$'}videoSlug: String!, ${'$'}site: Site!) {
                      findOneVideo(input: { slug: ${'$'}videoSlug, site: ${'$'}site }) {
                        id
                        videoId
                        title
                        slug
                        trailer { src url }
                        previews {
                          listing { src width height type }
                          poster { src width height type }
                        }
                      }
                    }
                    """.trimIndent()
                )
            }.toString(),
            JSONObject().apply {
                put("operationName", "getVideo")
                put("variables", JSONObject().put("videoSlug", slug))
                put(
                    "query",
                    """
                    query getVideo(${'$'}videoSlug: String!) {
                      findOneVideo(input: { slug: ${'$'}videoSlug }) {
                        title
                        slug
                        previews {
                          listing { src width height type }
                          poster { src width height type }
                        }
                      }
                    }
                    """.trimIndent()
                )
            }.toString()
        )

        val out = mutableListOf<ScoredTrailerCandidate>()
        for (payload in queries) {
            try {
                val req = Request.Builder()
                    .url("$origin/graphql")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .header("User-Agent", DEFAULT_UA)
                    .header("Accept", "application/json")
                    .header("Origin", origin)
                    .header("Referer", pageUrl)
                    .header("Cookie", playbackHeaders["Cookie"] ?: AGE_GATE_COOKIES)
                    .build()
                val res = NetworkClient.apiClient.newCall(req).await()
                val body = res.body?.string().orEmpty()
                res.close()
                if (body.isNotBlank() && !body.contains("\"errors\"")) {
                    out.addAll(
                        extractFromJsonString(
                            jsonStr = body,
                            baseUrl = pageUrl,
                            defaultHeaders = playbackHeaders,
                            baseKeyPath = "vmg_graphql.trailer",
                            anchor = effectiveAnchor
                        )
                    )
                    if (out.isNotEmpty()) break
                }
            } catch (_: Exception) {}
        }
        return out
    }

    fun extractFromHtmlDocument(
        html: String,
        pageUrl: String,
        defaultHeaders: Map<String, String> = emptyMap(),
        sceneTitle: String? = null,
        anchor: SceneIdentityAnchor? = null,
        requireStrictAnchorMatch: Boolean = false
    ): List<ScoredTrailerCandidate> {
        val candidates = mutableListOf<ScoredTrailerCandidate>()
        if (html.isBlank()) return candidates

        val effectiveAnchor = anchor ?: buildSceneAnchor(pageUrl, sceneTitle)

        val doc = try {
            Jsoup.parse(html, pageUrl)
        } catch (_: Exception) {
            return candidates
        }

        // 1. JSON-LD (application/ld+json) VideoObject
        for (scriptEl in doc.select("script[type=application/ld+json]")) {
            val rawJson = scriptEl.data().trim()
            if (rawJson.isNotEmpty()) {
                candidates.addAll(
                    extractFromJsonString(
                        jsonStr = rawJson,
                        baseUrl = pageUrl,
                        defaultHeaders = defaultHeaders,
                        baseKeyPath = "jsonld.trailer",
                        anchor = effectiveAnchor
                    )
                )
            }
        }

        // 2. OpenGraph & Twitter Video Meta Tags & <link rel="preload" as="video">
        if (!requireStrictAnchorMatch) {
            val metaSelectors = listOf(
                "meta[property=og:video:secure_url]" to 680,
                "meta[property=og:video:url]" to 670,
                "meta[property=og:video]" to 660,
                "meta[name=twitter:player:stream]" to 660,
                "meta[property=video:url]" to 650,
                "link[rel=preload][as=video]" to 640
            )
            for ((selector, baseScore) in metaSelectors) {
                for (el in doc.select(selector)) {
                    val rawAttr = el.attr("content").ifBlank { el.attr("href") }.trim()
                    val resolved = resolveStreamUrl(rawAttr, pageUrl) ?: continue
                    if (isLikelyVideoStreamUrl(resolved, "og:video")) {
                        candidates.add(
                            ScoredTrailerCandidate(
                                url = resolved,
                                format = detectFormat(resolved),
                                score = baseScore + scoreResolutionAndKeywords(resolved, "og:video", effectiveAnchor),
                                qualityLabel = detectQualityLabel(resolved, "Trailer"),
                                headers = defaultHeaders
                            )
                        )
                    }
                }
            }
        }

        // 2b. Cloudflare <stream src="<32-char-hex>"> element
        for (streamEl in doc.select("stream[src]")) {
            val streamId = streamEl.attr("src").trim()
            if (HEX_32_REGEX.matches(streamId)) {
                val cfUrl = "https://videodelivery.net/$streamId/manifest/video.m3u8"
                candidates.add(
                    ScoredTrailerCandidate(
                        url = cfUrl,
                        format = "HLS",
                        score = 720,
                        qualityLabel = "HLS Trailer",
                        headers = defaultHeaders
                    )
                )
            }
        }

        // 3. Direct HTML5 <video>, <source>, <dl8-video> and data-trailer / data-preview / data-video attributes
        val domVideoElements = doc.select(
            "video, source, dl8-video, dl8-source, [data-trailer], [data-trailer-url], [data-preview], [data-preview-url], [data-video], [data-video-url], [data-video-src], [data-source], [data-file], [data-stream], [data-clip], [data-mp4], [data-hls], a[href*='.mp4'], a[href*='.m3u8']"
        )
        for (videoEl in domVideoElements) {
            val isInsideRelated = isElementInRelatedOrCardList(videoEl, effectiveAnchor)
            val isMainPlayer = isElementInMainPlayerContainer(videoEl, effectiveAnchor)

            val attrNames = listOf(
                "data-trailer", "data-trailer-url", "data-video-src", "data-video-url",
                "data-video", "data-source", "data-file", "data-stream", "data-clip",
                "data-mp4", "data-hls", "src", "data-src",
                "data-preview", "data-preview-url", "href"
            )
            val labelHint = videoEl.attr("label")
                .ifBlank { videoEl.attr("res") }
                .ifBlank { videoEl.attr("data-quality") }
                .ifBlank { videoEl.attr("size") }
                .ifBlank { videoEl.attr("title") }
            val typeHint = videoEl.attr("type")

            for (attr in attrNames) {
                val rawVal = videoEl.attr(attr).trim()
                if (rawVal.isEmpty()) continue
                if (attr == "href" && !isDirectMediaFileUrl(rawVal)) continue
                if (rawVal.startsWith("{") || rawVal.startsWith("[")) {
                    if (!isInsideRelated) {
                        candidates.addAll(
                            extractFromJsonString(
                                jsonStr = rawVal,
                                baseUrl = pageUrl,
                                defaultHeaders = defaultHeaders,
                                baseKeyPath = if (isMainPlayer) "main_player.$attr" else attr,
                                anchor = effectiveAnchor
                            )
                        )
                    }
                    continue
                }
                val resolved = resolveStreamUrl(rawVal, pageUrl) ?: continue
                if (effectiveAnchor.conflictsWithOtherNumericId(resolved)) continue
                if (requireStrictAnchorMatch && !effectiveAnchor.matchesTextOrUrl(resolved)) continue

                val hasVideoMime = typeHint.startsWith("video/", ignoreCase = true) ||
                    typeHint.contains("mpegurl", ignoreCase = true) ||
                    typeHint.contains("dash+xml", ignoreCase = true)
                if (hasVideoMime || isLikelyVideoStreamUrl(resolved, "$attr.$labelHint")) {
                    var base = when {
                        attr.contains("trailer") -> 650
                        attr.contains("preview") -> 480
                        else -> 580
                    }
                    if (isMainPlayer) base += 180
                    if (isInsideRelated) base -= 450 // Heavy penalty so related card videos are rejected

                    candidates.add(
                        ScoredTrailerCandidate(
                            url = resolved,
                            format = when {
                                typeHint.contains("mpegurl", ignoreCase = true) -> "HLS"
                                typeHint.contains("dash+xml", ignoreCase = true) -> "DASH"
                                else -> detectFormat(resolved)
                            },
                            score = base + scoreResolutionAndKeywords(resolved, "$attr.$labelHint", effectiveAnchor),
                            qualityLabel = detectQualityLabel(resolved, labelHint.ifBlank { "Trailer" }),
                            headers = defaultHeaders
                        )
                    )
                }
            }
        }

        // 4. Next.js (__NEXT_DATA__), Nuxt (__NUXT_DATA__), Inertia.js ([data-page]), and JSON script blocks
        for (scriptEl in doc.select("script#__NEXT_DATA__, script#__NUXT_DATA__, script[type=application/json]")) {
            val data = scriptEl.data().trim().ifEmpty { scriptEl.html().trim() }
            if (data.isNotEmpty()) {
                candidates.addAll(
                    extractFromJsonString(
                        jsonStr = data,
                        baseUrl = pageUrl,
                        defaultHeaders = defaultHeaders,
                        baseKeyPath = "next_data",
                        anchor = effectiveAnchor
                    )
                )
            }
        }

        for (inertiaEl in doc.select("[data-page]")) {
            val rawDataPage = Parser.unescapeEntities(inertiaEl.attr("data-page"), false).trim()
            if (rawDataPage.startsWith("{")) {
                candidates.addAll(
                    extractFromJsonString(
                        jsonStr = rawDataPage,
                        baseUrl = pageUrl,
                        defaultHeaders = defaultHeaders,
                        baseKeyPath = "inertia_page",
                        anchor = effectiveAnchor
                    )
                )
            }
        }

        // 4b. Next.js App Router (React Server Components `self.__next_f.push([1, "..."])`)
        val scriptContents = doc.select("script:not([src])").map { it.data() }.joinToString("\n")
        if (scriptContents.contains("__next_f")) {
            candidates.addAll(
                extractFromNextFlightScripts(
                    scriptText = scriptContents,
                    pageUrl = pageUrl,
                    defaultHeaders = defaultHeaders,
                    anchor = effectiveAnchor
                )
            )
        }

        // Scan the full HTML (including inline scripts AND body data-* attributes) so embedded stream URLs are never missed
        val fullSearchText = html

        // 5a. Extract balanced JSON assignments (window.__INITIAL_STATE__, window.__DATA__, flashvars, playerConfig, videoData)
        val jsonMarkers = listOf(
            "window.__INITIAL_STATE__",
            "window.__PRELOADED_STATE__",
            "window.__DATA__",
            "window.initials",
            "var flashvars",
            "playerConfig",
            "videoConfig",
            "sceneData",
            "videoData",
            "movieData"
        )
        for (marker in jsonMarkers) {
            extractBalancedJsonAfterMarker(fullSearchText, marker)?.let { jsonStr ->
                candidates.addAll(
                    extractFromJsonString(
                        jsonStr = jsonStr,
                        baseUrl = pageUrl,
                        defaultHeaders = defaultHeaders,
                        baseKeyPath = marker,
                        anchor = effectiveAnchor
                    )
                )
            }
        }

        // 5b. KVS (Kernel Video Sharing) kt_player video_url / preview_url pattern
        val kvsMatcher = Pattern.compile(
            """(video_url|video_alt_url\d*|preview_url|trailer_url)\s*:\s*['"](?:function/\d+/)?(https?://[^'"]+|//[^'"]+|/[^'"]+)['"]""",
            Pattern.CASE_INSENSITIVE
        ).matcher(fullSearchText)
        while (kvsMatcher.find()) {
            val keyName = kvsMatcher.group(1).orEmpty()
            val rawMedia = kvsMatcher.group(2).orEmpty().trimEnd('/')
            val resolved = resolveStreamUrl(rawMedia, pageUrl) ?: continue
            if (requireStrictAnchorMatch && !effectiveAnchor.matchesTextOrUrl(resolved)) continue
            if (!effectiveAnchor.conflictsWithOtherNumericId(resolved) && isLikelyVideoStreamUrl(resolved, keyName)) {
                candidates.add(
                    ScoredTrailerCandidate(
                        url = resolved,
                        format = detectFormat(resolved),
                        score = 640 + scoreResolutionAndKeywords(resolved, keyName, effectiveAnchor),
                        qualityLabel = detectQualityLabel(resolved, keyName),
                        headers = defaultHeaders
                    )
                )
            }
        }

        // 6. Universal Deep Regex Scanner across scripts & HTML
        val unescapedText = fullSearchText
            .replace("\\/", "/")
            .replace("\\\"", "\"")
            .replace("\\u0026", "&")
            .replace("\\u003d", "=")
            .replace("&amp;", "&")

        val regexPatterns = listOf(
            // Key-value pair in JS/JSON with explicit trailer/preview/video/src key
            Pattern.compile(
                """["']?([a-zA-Z0-9_]*(?:trailer|preview|video_?url|stream_?url|mp4|hls|dash|source|file|src)[a-zA-Z0-9_]*)["']?\s*[:=]\s*["']((?:https?:)?//[^"'\s<>\\]+)["']""",
                Pattern.CASE_INSENSITIVE
            ),
            // Any direct .mp4, .m3u8, .mpd, .webm, .m4v, or .mov URL
            Pattern.compile(
                """()((?:https?:)?//[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}/[^"'\s<>\\]+?\.(?:mp4|m3u8|mpd|webm|m4v|mov)(?:\?[^"'\s<>\\]*)?)""",
                Pattern.CASE_INSENSITIVE
            )
        )

        for (pattern in regexPatterns) {
            val matcher = pattern.matcher(unescapedText)
            while (matcher.find()) {
                val keyHint = matcher.group(1).orEmpty()
                val rawCandidate = matcher.group(2).orEmpty()
                val resolved = resolveStreamUrl(rawCandidate, pageUrl) ?: continue
                if (effectiveAnchor.conflictsWithOtherNumericId(resolved)) continue

                if (isLikelyVideoStreamUrl(resolved, keyHint.ifEmpty { "regex_stream" })) {
                    // Check surrounding context window (420 chars before and after match)
                    val matchStart = matcher.start()
                    val contextStart = (matchStart - 420).coerceAtLeast(0)
                    val contextEnd = (matcher.end() + 420).coerceAtMost(unescapedText.length)
                    val surroundingContext = unescapedText.substring(contextStart, contextEnd).lowercase()

                    val isRelatedContext = RELATED_JSON_BRANCH_KEYS.any { surroundingContext.contains("\"$it\"") } ||
                        RELATED_CONTAINER_TOKENS.any { surroundingContext.contains(it) } ||
                        surroundingContext.contains("data-mediabook-src") ||
                        surroundingContext.contains("data-minibite")
                    val matchesSceneContext = effectiveAnchor.matchesTextOrUrl(surroundingContext) ||
                        effectiveAnchor.matchesTextOrUrl(resolved)

                    if (requireStrictAnchorMatch && !matchesSceneContext) continue

                    var base = if (keyHint.contains("trailer", ignoreCase = true)) 600 else 450
                    if (matchesSceneContext) base += 160
                    if (isRelatedContext && !matchesSceneContext) base -= 350

                    candidates.add(
                        ScoredTrailerCandidate(
                            url = resolved,
                            format = detectFormat(resolved),
                            score = base + scoreResolutionAndKeywords(resolved, keyHint, effectiveAnchor),
                            qualityLabel = detectQualityLabel(resolved, keyHint.ifEmpty { "Trailer" }),
                            headers = defaultHeaders
                        )
                    )
                }
            }
        }

        return candidates
    }

    /**
     * Parses Next.js App Router React Server Component payloads (`self.__next_f.push([1, "..."])`)
     * used by Vixen, Tushy, Blacked, Deeper, Slayed, Wifey, Milfy, etc.
     */
    internal fun extractFromNextFlightScripts(
        scriptText: String,
        pageUrl: String,
        defaultHeaders: Map<String, String>,
        anchor: SceneIdentityAnchor
    ): List<ScoredTrailerCandidate> {
        val out = mutableListOf<ScoredTrailerCandidate>()
        val unescaped = scriptText
            .replace("\\\\", "\\")
            .replace("\\\"", "\"")
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u003d", "=")

        val markers = mutableListOf("\"trailer\"", "\"previews\"", "\"videoUrl\"", "\"streamUrl\"")
        anchor.urlSlug?.let { markers.add("\"$it\"") }
        anchor.releaseId?.let { markers.add("\"$it\"") }

        for (marker in markers) {
            var searchIdx = 0
            while (searchIdx < unescaped.length) {
                val foundIdx = unescaped.indexOf(marker, searchIdx, ignoreCase = true)
                if (foundIdx == -1) break
                searchIdx = foundIdx + marker.length

                // Walk backward through '{' characters before foundIdx until we find an enclosing object that spans PAST foundIdx
                var bracePos = unescaped.lastIndexOf('{', foundIdx)
                var attempts = 0
                while (bracePos != -1 && foundIdx - bracePos < 16000 && attempts < 12) {
                    val jsonChunk = extractBalancedJsonFromIndex(unescaped, bracePos)
                    if (jsonChunk != null && bracePos + jsonChunk.length > foundIdx) {
                        out.addAll(
                            extractFromJsonString(
                                jsonStr = jsonChunk,
                                baseUrl = pageUrl,
                                defaultHeaders = defaultHeaders,
                                baseKeyPath = "next_flight",
                                anchor = anchor
                            )
                        )
                        break
                    }
                    bracePos = if (bracePos > 0) unescaped.lastIndexOf('{', bracePos - 1) else -1
                    attempts++
                }
            }
        }
        return out
    }

    /**
     * Inspects the DOM ancestor chain of a <video> or [data-preview] element to determine
     * if it belongs to a "Related Movies / Similar Scenes / Grid Card" section rather than the main player.
     */
    private fun isElementInRelatedOrCardList(el: Element, anchor: SceneIdentityAnchor): Boolean {
        if (el.hasAttr("data-minibite") || el.hasAttr("data-setid") || el.hasAttr("data-mediabook-src")) {
            val ownHtml = el.outerHtml()
            if (!anchor.matchesTextOrUrl(ownHtml)) {
                return true
            }
        }

        var cur: Element? = el
        var depth = 0
        while (cur != null && depth < 12) {
            val tag = cur.tagName().lowercase()
            if (tag == "body" || tag == "html") break

            val idAndClass = "${cur.id()} ${cur.className()} ${cur.attr("data-testid")} ${cur.attr("data-component")} ${cur.attr("data-block")} ${cur.attr("aria-label")}".lowercase()

            if (RELATED_CONTAINER_TOKENS.any { idAndClass.contains(it) }) {
                return true
            }

            // If the video is inside an <a href="..."> card link that points to a DIFFERENT movie/video URL
            // (Ignore signup/join links wrapping the main player)
            if (tag == "a") {
                val href = cur.attr("href").trim()
                val hrefLower = href.lowercase()
                val isJoinOrAuthLink = hrefLower.contains("/join") ||
                    hrefLower.contains("signup") ||
                    hrefLower.contains("register") ||
                    hrefLower.contains("/login") ||
                    hrefLower.contains("nats=")
                if (href.isNotEmpty() && !href.startsWith("#") && !href.startsWith("javascript:") && !isJoinOrAuthLink) {
                    if (anchor.conflictsWithOtherNumericId(href)) {
                        return true
                    }
                    val hrefSlug = extractUrlSlug(href)
                    if (hrefSlug != null && anchor.urlSlug != null && !hrefSlug.equals(anchor.urlSlug, ignoreCase = true)) {
                        return true
                    }
                }
            }

            val prevHeading = cur.previousElementSibling()
            if (prevHeading != null && prevHeading.tagName().lowercase() in setOf("h2", "h3", "h4", "header", "div")) {
                val headingText = prevHeading.text().lowercase()
                if (headingText.length < 60 && RELATED_CONTAINER_TOKENS.any { headingText.contains(it.replace('-', ' ')) }) {
                    return true
                }
            }

            cur = cur.parent()
            depth++
        }
        return false
    }

    private fun isElementInMainPlayerContainer(el: Element, anchor: SceneIdentityAnchor): Boolean {
        var cur: Element? = el
        var depth = 0
        while (cur != null && depth < 8) {
            val idAndClass = "${cur.id()} ${cur.className()} ${cur.attr("data-testid")} ${cur.attr("data-block")}".lowercase()
            if (idAndClass.contains("bannerplayer") || idAndClass.contains("slider") || idAndClass.contains("bg-video")) {
                return false
            }
            if (idAndClass.contains("main-player") ||
                idAndClass.contains("video-player") ||
                idAndClass.contains("scene-player") ||
                idAndClass.contains("movie-player") ||
                idAndClass.contains("hero-player") ||
                idAndClass.contains("player-container") ||
                idAndClass.contains("player-wrapper") ||
                idAndClass.contains("trailer-player") ||
                cur.id().equals("player", ignoreCase = true) ||
                cur.id().equals("my-video", ignoreCase = true)
            ) {
                return true
            }
            if (anchor.releaseId != null && idAndClass.contains(anchor.releaseId)) {
                return true
            }
            cur = cur.parent()
            depth++
        }
        return false
    }

    fun extractFromJsonString(
        jsonStr: String,
        baseUrl: String,
        defaultHeaders: Map<String, String> = emptyMap(),
        baseKeyPath: String = "root",
        anchor: SceneIdentityAnchor? = null
    ): List<ScoredTrailerCandidate> {
        val candidates = mutableListOf<ScoredTrailerCandidate>()
        val trimmed = jsonStr.trim()
        if (trimmed.isEmpty()) return candidates
        val effectiveAnchor = anchor ?: buildSceneAnchor(baseUrl, null)

        try {
            if (trimmed.startsWith("{")) {
                walkJsonNode(JSONObject(trimmed), baseKeyPath, baseUrl, defaultHeaders, candidates, effectiveAnchor, depth = 0)
            } else if (trimmed.startsWith("[")) {
                walkJsonNode(JSONArray(trimmed), baseKeyPath, baseUrl, defaultHeaders, candidates, effectiveAnchor, depth = 0)
            }
        } catch (e: Exception) {
            Log.d(TAG, "JSON parse fallback on $baseKeyPath: ${e.message}")
        }
        return candidates
    }

    private fun walkJsonNode(
        node: Any?,
        keyPath: String,
        baseUrl: String,
        defaultHeaders: Map<String, String>,
        out: MutableList<ScoredTrailerCandidate>,
        anchor: SceneIdentityAnchor,
        depth: Int
    ) {
        if (node == null || depth > 28) return

        when (node) {
            is JSONObject -> {
                val typeField = node.optString("type").ifBlank { node.optString("@type") }.lowercase()
                val qualityField = node.optString("quality")
                    .ifBlank { node.optString("label") }
                    .ifBlank { node.optString("resolution") }
                    .ifBlank { node.optString("height") }
                val formatField = node.optString("format").lowercase()

                // Only evaluate scene-level identity match/mismatch when this JSONObject represents a Scene/Movie/Clip entity
                // (prevents child stream/file/studio/performer objects that have their own `id` or `slug` from triggering false mismatch!)
                val objId = node.optString("id")
                    .ifBlank { node.optString("movie_id") }
                    .ifBlank { node.optString("movieId") }
                    .ifBlank { node.optString("video_id") }
                    .ifBlank { node.optString("videoId") }
                    .ifBlank { node.optString("scene_id") }
                    .ifBlank { node.optString("clip_id") }
                    .ifBlank { node.optString("release_id") }
                    .trim()
                val objSlug = node.optString("slug")
                    .ifBlank { node.optString("url_slug") }
                    .ifBlank { node.optString("url_title") }
                    .trim()
                val objTitle = node.optString("title").trim()

                val isSceneLikeObject = objTitle.isNotEmpty() ||
                    node.has("videos") ||
                    node.has("previews") ||
                    node.has("trailer") ||
                    node.has("trailers") ||
                    node.has("video_formats") ||
                    node.has("videoSrc") ||
                    node.has("movie_id") ||
                    node.has("clip_id") ||
                    typeField == "scene" ||
                    typeField == "movie" ||
                    typeField == "videoobject"

                var identityTag = ""
                if (isSceneLikeObject) {
                    if (!anchor.releaseId.isNullOrBlank() && objId.isNotEmpty()) {
                        if (objId == anchor.releaseId) {
                            identityTag = ".scene_id_match"
                        } else if (objId.all { it.isDigit() } && objId.length >= 4 && !typeField.contains("trailer")) {
                            identityTag = ".scene_id_mismatch"
                        }
                    }
                    // Also check if `id` is a slug (e.g. Paper Street Media uses `"id": "office-rivalry"`)
                    if (identityTag.isEmpty() && !anchor.urlSlug.isNullOrBlank() && objId.contains("-") && objId.length >= 4) {
                        if (objId.equals(anchor.urlSlug, ignoreCase = true) ||
                            (anchor.titleSlug != null && objId.equals(anchor.titleSlug, ignoreCase = true))
                        ) {
                            identityTag = ".scene_slug_match"
                        } else {
                            identityTag = ".scene_slug_mismatch"
                        }
                    }
                    if (identityTag.isEmpty() && !anchor.urlSlug.isNullOrBlank() && objSlug.isNotEmpty()) {
                        if (objSlug.equals(anchor.urlSlug, ignoreCase = true) ||
                            (anchor.titleSlug != null && objSlug.equals(anchor.titleSlug, ignoreCase = true))
                        ) {
                            identityTag = ".scene_slug_match"
                        } else if (objSlug.length >= 4 && !typeField.contains("trailer")) {
                            identityTag = ".scene_slug_mismatch"
                        }
                    }
                    if (identityTag.isEmpty() && !anchor.rawTitle.isNullOrBlank() && objTitle.length >= 4) {
                        if (objTitle.equals(anchor.rawTitle, ignoreCase = true) || anchor.matchesTextOrUrl(objTitle)) {
                            identityTag = ".scene_title_match"
                        }
                    }
                }

                val enrichedPath = buildString {
                    append(keyPath)
                    append(identityTag)
                    if (typeField.contains("trailer") || typeField.contains("videoobject")) {
                        append(".type_trailer")
                    }
                    if (qualityField.isNotBlank()) {
                        append(".q_${qualityField}")
                    }
                    if (formatField == "hls" || formatField == "mp4" || formatField == "dash") {
                        append(".fmt_${formatField}")
                    }
                }

                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val kClean = k.lowercase().replace("_", "").replace("-", "")
                    if (RELATED_JSON_BRANCH_KEYS.any { kClean.contains(it) }) {
                        continue
                    }
                    val v = node.opt(k)
                    walkJsonNode(v, "$enrichedPath.$k", baseUrl, defaultHeaders, out, anchor, depth + 1)
                }
            }
            is JSONArray -> {
                val limit = node.length().coerceAtMost(250)
                for (i in 0 until limit) {
                    walkJsonNode(node.opt(i), "$keyPath[$i]", baseUrl, defaultHeaders, out, anchor, depth + 1)
                }
            }
            is String -> {
                val rawStr = node.trim()
                if (rawStr.length < 8) return

                // Check for 32-character Cloudflare Stream hex ID (Paper Street Media / TeamSkeet / Freeuse / MYLF)
                val leafKey = keyPath.substringAfterLast('.').substringBefore('[').lowercase().replace("_", "").replace("-", "")
                if (HEX_32_REGEX.matches(rawStr) && leafKey in CLOUDFLARE_STREAM_KEYS) {
                    val cfHlsUrl = "https://videodelivery.net/$rawStr/manifest/video.m3u8"
                    val score = 560 + scoreResolutionAndKeywords(cfHlsUrl, "$keyPath.type_trailer.fmt_hls", anchor)
                    out.add(
                        ScoredTrailerCandidate(
                            url = cfHlsUrl,
                            format = "HLS",
                            score = score,
                            qualityLabel = "HLS Trailer",
                            headers = defaultHeaders
                        )
                    )
                    return
                }

                val cleaned = if (rawStr.startsWith("function/")) {
                    rawStr.replaceFirst(Regex("^function/\\d+/"), "")
                } else {
                    rawStr
                }
                if (!cleaned.startsWith("http://", ignoreCase = true) &&
                    !cleaned.startsWith("https://", ignoreCase = true) &&
                    !cleaned.startsWith("//") &&
                    !(cleaned.startsWith("/") && hasMediaExtension(cleaned))
                ) {
                    return
                }
                val resolved = resolveStreamUrl(cleaned, baseUrl) ?: return
                if (anchor.conflictsWithOtherNumericId(resolved)) return

                if (isLikelyVideoStreamUrl(resolved, keyPath)) {
                    val score = 500 + scoreResolutionAndKeywords(resolved, keyPath, anchor)
                    val fmt = when {
                        keyPath.contains("fmt_hls") || resolved.contains(".m3u8", ignoreCase = true) -> "HLS"
                        keyPath.contains("fmt_dash") || resolved.contains(".mpd", ignoreCase = true) -> "DASH"
                        else -> detectFormat(resolved)
                    }
                    out.add(
                        ScoredTrailerCandidate(
                            url = resolved,
                            format = fmt,
                            score = score,
                            qualityLabel = detectQualityLabel(resolved, keyPath),
                            headers = defaultHeaders
                        )
                    )
                }
            }
        }
    }

    private fun extractPlayerIframeUrls(html: String, baseUrl: String): List<String> {
        val urls = mutableListOf<String>()
        try {
            val doc = Jsoup.parse(html, baseUrl)
            for (el in doc.select("iframe[src], iframe[data-src], meta[property=og:video:url], meta[name=twitter:player]")) {
                val raw = el.attr("src")
                    .ifBlank { el.attr("data-src") }
                    .ifBlank { el.attr("content") }
                    .trim()
                val resolved = resolveStreamUrl(raw, baseUrl) ?: continue
                val lower = resolved.lowercase()
                if (BLOCKED_URL_KEYWORDS.none { lower.contains(it) } &&
                    !isDirectMediaFileUrl(resolved) &&
                    (lower.contains("embed") || lower.contains("player") || lower.contains("video") || lower.contains("trailer"))
                ) {
                    urls.add(resolved)
                }
            }
        } catch (_: Exception) {}
        return urls.distinct()
    }

    private fun extractBalancedJsonAfterMarker(text: String, marker: String): String? {
        val idx = text.indexOf(marker, ignoreCase = true)
        if (idx == -1) return null
        val braceStart = text.indexOf('{', idx + marker.length)
        if (braceStart == -1 || braceStart - idx > 120) return null
        return extractBalancedJsonFromIndex(text, braceStart)
    }

    private fun extractBalancedJsonFromIndex(text: String, braceStart: Int): String? {
        if (braceStart < 0 || braceStart >= text.length || text[braceStart] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        val maxEnd = (braceStart + 500_000).coerceAtMost(text.length)

        for (i in braceStart until maxEnd) {
            val c = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            return text.substring(braceStart, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    internal fun scoreResolutionAndKeywords(
        url: String,
        keyPath: String,
        anchor: SceneIdentityAnchor? = null
    ): Int {
        val pathLower = keyPath.lowercase()
        val urlLower = url.lowercase()
        val combined = "$pathLower $urlLower"
        var score = 0

        // 1. Scene Identity Anchor bonuses & penalties
        if (pathLower.contains("scene_id_match") || pathLower.contains("scene_slug_match")) {
            score += 380
        } else if (pathLower.contains("scene_title_match")) {
            score += 260
        }
        if (pathLower.contains("scene_id_mismatch") || pathLower.contains("scene_slug_mismatch")) {
            score -= 600 // Rejects trailers belonging to other scenes/movies in the same JSON
        }
        if (anchor != null) {
            if (!anchor.releaseId.isNullOrBlank() && urlLower.contains(anchor.releaseId.lowercase())) {
                score += 240
            } else if (!anchor.urlSlug.isNullOrBlank() && anchor.urlSlug.length >= 4 && urlLower.contains(anchor.urlSlug.lowercase())) {
                score += 200
            } else if (anchor.matchesTextOrUrl(urlLower)) {
                score += 140
            }
            if (anchor.conflictsWithOtherNumericId(urlLower)) {
                score -= 700
            }
        }

        // 2. Prefer full trailers (with audio) over short hover previews, while allowing Project1 API official 720p mediabooks
        val isFromProject1Api = pathLower.contains("project1_api")
        when {
            combined.contains("type_trailer") || combined.contains("full_trailer") || combined.contains("scenetrailer") || pathLower.contains("files.trailer") -> score += 320
            combined.contains("trailer") -> score += 260
            isFromProject1Api && combined.contains("mediabook") -> score += 80
            combined.contains("mediabook") || combined.contains("hover") || combined.contains("thumb") -> score -= 120
            combined.contains("previews.listing") || combined.contains("preview") -> score += 110
            combined.contains("sample") || combined.contains("teaser") || combined.contains("clip") -> score += 120
        }

        // 3. Resolution ranking
        when {
            combined.contains("1080") || combined.contains("fhd") -> score += 140
            combined.contains("720") || combined.contains("hd") -> score += 120
            combined.contains("2160") || combined.contains("4k") -> score += 110
            combined.contains("576") || combined.contains("540") || combined.contains("480") || combined.contains("sd") -> score += 80
            combined.contains("432") || combined.contains("360") || combined.contains("320") -> score += 50
            combined.contains("288") || combined.contains("270") || combined.contains("240") -> score += 20
        }

        // 4. Format preference
        if (url.contains(".mp4", ignoreCase = true)) score += 45
        if (url.contains(".m3u8", ignoreCase = true)) score += 40
        if (url.contains(".mpd", ignoreCase = true)) score += 35

        return score
    }

    internal fun isLikelyVideoStreamUrl(url: String, keyPath: String): Boolean {
        if (!isPlayableCandidateUrl(url)) return false
        if (isDirectMediaFileUrl(url)) return true

        val pathLower = keyPath.lowercase()
        val urlLower = url.lowercase()

        val hasStrongVideoContext = pathLower.contains("trailer") ||
            pathLower.contains("preview") ||
            pathLower.contains("mediabook") ||
            pathLower.contains("video_url") ||
            pathLower.contains("videourl") ||
            pathLower.contains("stream_url") ||
            pathLower.contains("streamurl") ||
            pathLower.contains("contenturl") ||
            pathLower.contains("og:video") ||
            pathLower.contains("network_intercept") ||
            (pathLower.contains("files") && pathLower.contains("urls.view"))

        val isKnownVideoCdn = KNOWN_VIDEO_CDN_DOMAINS.any { urlLower.contains(it) }
        val hasStreamQueryIndicators = urlLower.contains("mime=video") ||
            urlLower.contains("format=mp4") ||
            urlLower.contains("format=hls") ||
            urlLower.contains("format=m3u8") ||
            urlLower.contains("m3u8-aapl") ||
            urlLower.contains("m3u8-cmaf") ||
            urlLower.contains(".ism/manifest") ||
            urlLower.contains("/hls/") ||
            urlLower.contains("/manifest") ||
            urlLower.contains("/deliver/")

        return (hasStrongVideoContext && (isKnownVideoCdn || hasStreamQueryIndicators)) ||
            (isKnownVideoCdn && hasStreamQueryIndicators)
    }

    internal fun isPlayableCandidateUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return false
        }
        val lower = trimmed.lowercase()
        if (BLOCKED_URL_KEYWORDS.any { lower.contains(it) }) return false

        val cleanPath = lower.substringBefore('?').substringBefore('#')
        val ext = cleanPath.substringAfterLast('.', "")
        if (ext in NON_VIDEO_EXTENSIONS) return false

        if (cleanPath.endsWith("/videos") || cleanPath.endsWith("/video") || cleanPath.endsWith("/trailers")) {
            return false
        }

        if (!isDirectMediaFileUrl(trimmed)) {
            val isWebpageRoute = cleanPath.contains("/en/video/") ||
                cleanPath.contains("/en/movie/") ||
                cleanPath.contains("/tour/updates/") ||
                cleanPath.contains("/models/") ||
                cleanPath.contains("/performers/") ||
                cleanPath.contains("/categories/") ||
                cleanPath.contains("/channels/") ||
                cleanPath.contains("/join") ||
                cleanPath.contains("/login") ||
                cleanPath.contains("/register")
            if (isWebpageRoute) return false
        }

        return true
    }

    internal fun isDirectMediaFileUrl(url: String): Boolean {
        val lower = url.lowercase()
        val cleanPath = lower.substringBefore('?').substringBefore('#')
        if (hasMediaExtension(cleanPath)) return true
        return lower.contains(".mp4?") ||
            lower.contains(".m3u8?") ||
            lower.contains(".mpd?") ||
            lower.contains(".webm?") ||
            lower.contains(".mov?") ||
            lower.contains(".m4v?") ||
            lower.contains("/master.m3u8") ||
            lower.contains("/playlist.m3u8") ||
            lower.contains("/index.m3u8") ||
            lower.contains("/manifest.m3u8") ||
            lower.contains("/manifest/video.m3u8") ||
            lower.contains("/manifest/video.mpd") ||
            lower.contains("format=m3u8") ||
            lower.contains("m3u8-aapl") ||
            lower.contains("m3u8-cmaf") ||
            lower.contains(".ism/manifest")
    }

    private fun hasMediaExtension(path: String): Boolean {
        val clean = path.substringBefore('?').substringBefore('#').lowercase()
        return clean.endsWith(".mp4") ||
            clean.endsWith(".m3u8") ||
            clean.endsWith(".mpd") ||
            clean.endsWith(".webm") ||
            clean.endsWith(".m4v") ||
            clean.endsWith(".mov")
    }

    internal fun detectFormat(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains(".m3u8") || lower.contains("format=hls") || lower.contains("format=m3u8") ||
                lower.contains("m3u8-aapl") || lower.contains("m3u8-cmaf") || lower.contains("/hls/") -> "HLS"
            lower.contains(".mpd") || lower.contains("format=dash") -> "DASH"
            lower.contains(".webm") -> "WEBM"
            else -> "MP4"
        }
    }

    private fun detectQualityLabel(url: String, hint: String): String {
        val combined = "$hint $url".lowercase()
        return when {
            combined.contains("2160") || combined.contains("4k") -> "4K Trailer"
            combined.contains("1080") -> "1080p Trailer"
            combined.contains("720") -> "720p Trailer"
            combined.contains("576") || combined.contains("540") || combined.contains("480") -> "480p Trailer"
            combined.contains("432") || combined.contains("360") || combined.contains("320") -> "360p Trailer"
            else -> "Trailer"
        }
    }

    internal fun resolveStreamUrl(rawUrl: String?, pageUrl: String): String? {
        if (rawUrl.isNullOrBlank()) return null
        val unescaped = Parser.unescapeEntities(
            rawUrl.trim()
                .replace("\\/", "/")
                .replace("\\\"", "")
                .replace("\\u0026", "&"),
            false
        ).trim()

        if (unescaped.isEmpty() || unescaped.startsWith("data:") || unescaped.startsWith("blob:") || unescaped.startsWith("javascript:")) {
            return null
        }

        return try {
            when {
                unescaped.startsWith("http://", ignoreCase = true) || unescaped.startsWith("https://", ignoreCase = true) -> unescaped
                unescaped.startsWith("//") -> "https:$unescaped"
                unescaped.startsWith("/") -> "${extractOrigin(pageUrl)}$unescaped"
                else -> URI(pageUrl).resolve(unescaped).toString()
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun normalizePageUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            else -> "https://$trimmed"
        }
    }

    internal fun extractOrigin(url: String): String {
        return try {
            val u = URI(url)
            val scheme = u.scheme ?: "https"
            val host = u.host ?: return "https://www.google.com"
            val port = if (u.port != -1 && u.port != 80 && u.port != 443) ":${u.port}" else ""
            "$scheme://$host$port"
        } catch (_: Exception) {
            "https://www.google.com"
        }
    }

    internal fun slugifyTitle(title: String): String {
        return title.lowercase()
            .replace("'", "")
            .replace("’", "")
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
    }

    private fun mergeCookieStrings(vararg cookieParts: String?): String {
        val map = LinkedHashMap<String, String>()
        for (part in cookieParts) {
            if (part.isNullOrBlank()) continue
            for (pair in part.split(";")) {
                val trimmed = pair.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0) {
                    val k = trimmed.substring(0, eq).trim()
                    val v = trimmed.substring(eq + 1).trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) {
                        map[k] = v
                    }
                }
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }
}
