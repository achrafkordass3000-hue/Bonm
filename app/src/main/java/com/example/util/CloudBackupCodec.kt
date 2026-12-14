package com.example.util

import android.util.Base64
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.LinkEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.StudioEntity
import com.example.network.CustomPornhubCatalogue
import com.example.network.CustomXhamsterCatalogue
import com.example.network.KanimeSavedItem
import com.example.network.ManhwaReadScraper
import com.example.network.ManhwaSavedItem
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenMediaItem
import com.example.network.OnlyhavenSavedPost
import com.example.network.PornhubScraper
import com.example.network.SexMexScraper
import com.example.network.StashPerformer
import com.example.network.StashScene
import com.example.network.StashSceneLink
import com.example.network.XhamsterCatalogScraper
import com.example.network.kstreamScraper
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs

data class VaultUiPreferences(
    val javHideCompilations: Boolean = false,
    val javHideVr: Boolean = false,
    val actorManagementSort: String = "NAME_AZ",
    val actorManagementJavOnly: Boolean = false,
    val studioManagementSort: String = "NAME_AZ",
    val actorSceneSortMode: String = "RELEASE_DATE",
    val studioSceneSortMode: String = "RELEASE_DATE",
    val perEntitySceneSortModes: Map<String, String> = emptyMap(),
    val vaultSortMode: String = "CARD_NEWEST",
    val bookmarksSortMode: String = "CARD_NEWEST",
    val savedCreatorsSortOption: String = "RECENTLY_ADDED",
    val pawchiveSavedSortOption: String = "RECENTLY_ADDED",
    val kanimeSavedSortOption: String = "RECENTLY_SAVED",
    val manhwaSavedSortOption: String = "RECENTLY_SAVED",
    val customPornhubCatalogues: List<CustomPornhubCatalogue> = emptyList(),
    val customXhamsterCatalogues: List<CustomXhamsterCatalogue> = emptyList(),
    val deletedCatalogIds: Set<String> = emptySet(),
    val perPornhubProfileSortModes: Map<String, String> = emptyMap(),
    val perXhamsterProfileSortModes: Map<String, String> = emptyMap(),
    val perXhamsterProfileQualityFilters: Map<String, String> = emptyMap()
)

data class BackupBinaryEncodingResult(
    val gzipBytes: ByteArray,
    val encodingResult: BackupEncodingResult
)

data class BackupEncodingResult(
    val payload: String,
    val payloadHash: String,
    val legacyEstimatedBytes: Int,
    val minifiedJsonBytes: Int,
    val compressedBytes: Int,
    val savingsPercent: Int,
    val strippedEmbeddedImagesCount: Int,
    val linksCount: Int,
    val actorsCount: Int,
    val studiosCount: Int,
    val bookmarksCount: Int,
    val savedScenesCount: Int,
    val historyScenesCount: Int = 0,
    val savedOnlyhavenCreatorsCount: Int = 0,
    val savedOnlyhavenPostsCount: Int = 0,
    val savedPawchiveCreatorsCount: Int = 0,
    val savedPawchivePostsCount: Int = 0,
    val savedKanimeCount: Int = 0,
    val savedManhwaCount: Int = 0,
    val customPornhubCataloguesCount: Int = 0,
    val customXhamsterCataloguesCount: Int = 0,
    val includesSettings: Boolean = false
) {
    val totalItemsCount: Int
        get() = linksCount +
            actorsCount +
            studiosCount +
            savedScenesCount +
            bookmarksCount +
            historyScenesCount +
            savedOnlyhavenCreatorsCount +
            savedOnlyhavenPostsCount +
            savedPawchiveCreatorsCount +
            savedPawchivePostsCount +
            savedKanimeCount +
            savedManhwaCount +
            customPornhubCataloguesCount +
            customXhamsterCataloguesCount
}

data class DecodedBackupData(
    val links: List<LinkEntity>,
    val actors: List<ActorEntity>,
    val studios: List<StudioEntity>,
    val bookmarkedIds: Set<String>,
    val savedCatalogScenes: List<StashScene>,
    val historyScenes: List<StashScene> = emptyList(),
    val savedOnlyhavenCreators: List<OnlyhavenCreator> = emptyList(),
    val savedOnlyhavenPosts: List<OnlyhavenSavedPost> = emptyList(),
    val savedPawchiveCreators: List<OnlyhavenCreator> = emptyList(),
    val savedPawchivePosts: List<OnlyhavenSavedPost> = emptyList(),
    val savedKanimeItems: List<KanimeSavedItem> = emptyList(),
    val savedManhwaItems: List<ManhwaSavedItem> = emptyList(),
    val settings: SettingsEntity? = null,
    val uiPrefs: VaultUiPreferences? = null
) {
    val totalItemCount: Int
        get() = links.size +
            actors.size +
            studios.size +
            bookmarkedIds.size +
            savedCatalogScenes.size +
            historyScenes.size +
            savedOnlyhavenCreators.size +
            savedOnlyhavenPosts.size +
            savedPawchiveCreators.size +
            savedPawchivePosts.size +
            savedKanimeItems.size +
            savedManhwaItems.size +
            (uiPrefs?.customPornhubCatalogues?.size ?: 0) +
            (uiPrefs?.customXhamsterCatalogues?.size ?: 0)
}

/**
 * Ultra-Compact URL-Only Backup Codec (v4, backward-compatible with v1/v2/v3):
 * 1. Strips all full image binaries, Base64 data URIs, and local content/file blobs — retains ONLY http(s) URLs.
 * 2. Omits the static built-in URL prefix table (~1.1 KB) from payloads while adding an optional
 *    data-driven dynamic prefix dictionary (`dup`) only for recurring non-built-in prefixes that save net bytes.
 * 3. Deduplicates Watch History scenes matching Saved Catalog Scenes (`ref`), Onlyhaven/Pawchive creator
 *    metadata across posts (`cr` + `pcr`), and self-attachments (`@`) + inherited `pi`/`pa` fields.
 * 4. Preserves full metadata on custom/non-UUID scenes & history scenes, complete App Settings delta-encoding,
 *    and complete UI Preferences (including `deletedCatalogIds` and per-profile Pornhub/xHamster sorts/qualities).
 * 5. Compresses UTF-8 JSON with maximum GZIP compression (level 9), verifies SHA-256 integrity (`h`) on decode,
 *    and supports zero-Base64 raw GZIP export files (`encodeToGzipBytes` / `decodeBytes`).
 */
object CloudBackupCodec {

    private const val MAX_URL_LENGTH = 2048
    private val STASH_UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    private val COMMON_URL_PREFIXES = listOf(
        "https://stashdb.org/images/",
        "https://javstash.org/images/",
        "https://thumb.live.mmcdn.com/riw/",
        "https://roomimg.stream.highwebmedia.com/riw/",
        "https://img.coomer.st/thumbnail/data/",
        "https://img.coomer.st/icons/",
        "https://img.coomer.st/banners/",
        "https://n1.coomer.st/data/",
        "https://n2.coomer.st/data/",
        "https://n3.coomer.st/data/",
        "https://n4.coomer.st/data/",
        "https://coomer.st/",
        "https://kemono.cr/",
        "https://www.pornhub.com/view_video.php?viewkey=",
        "https://www.pornhub.com/model/",
        "https://www.pornhub.com/pornstar/",
        "https://www.pornhub.com/",
        "https://ei.phncdn.com/videos/",
        "https://di.phncdn.com/videos/",
        "https://sexmex.xxx/tour/updates/",
        "https://sexmex.xxx/",
        "https://xhamster.com/videos/",
        "https://xhamster.com/",
        "https://ic-vt-nss.xhcdn.com/",
        "https://thumb-p0.xhcdn.com/",
        "https://thumb-p1.xhcdn.com/",
        "https://thumb-p2.xhcdn.com/",
        "https://thumb-p3.xhcdn.com/",
        "https://thumb-p4.xhcdn.com/",
        "https://thumb-p5.xhcdn.com/",
        "https://static.cdnlogo.com/logos/p/22/",
        "https://www.instagram.com/",
        "https://twitter.com/",
        "https://x.com/",
        "https://onlyfans.com/",
        "https://manhwaread.com/",
        "magnet:?xt=urn:btih:",
        "https://",
        "http://"
    )

    private fun isSexMexScene(sc: StashScene): Boolean = SexMexCoverCache.isSexMexScene(sc)

    private fun isPornhubScene(sc: StashScene): Boolean {
        val idLower = sc.id.trim().lowercase(Locale.US)
        val sid = sc.studioId?.trim()?.lowercase(Locale.US).orEmpty()
        val sname = sc.studioName?.trim()?.lowercase(Locale.US).orEmpty()
        return idLower.startsWith("ph_") ||
            sid == "pornhub" ||
            sname == "pornhub" ||
            sc.sceneUrls.any { it.url.contains("pornhub.com", ignoreCase = true) }
    }

    private fun isXhamsterScene(sc: StashScene): Boolean {
        val idLower = sc.id.trim().lowercase(Locale.US)
        val sid = sc.studioId?.trim()?.lowercase(Locale.US).orEmpty()
        val sname = sc.studioName?.trim()?.lowercase(Locale.US).orEmpty()
        return idLower.startsWith("xh_") ||
            sid == "xhamster" ||
            sname == "xhamster" ||
            sc.sceneUrls.any { it.url.contains("xhamster.com", ignoreCase = true) }
    }

    private fun extractCompactSexMexSlug(sceneId: String): String {
        val trimmed = sceneId.trim()
        val canonical = if (trimmed.startsWith("http", ignoreCase = true)) {
            SexMexScraper.canonicalizeSceneUrl(trimmed) ?: trimmed
        } else {
            trimmed
        }
        val withoutPrefix = when {
            canonical.startsWith("https://sexmex.xxx/tour/updates/", ignoreCase = true) ->
                canonical.substring("https://sexmex.xxx/tour/updates/".length)
            canonical.startsWith("http://sexmex.xxx/tour/updates/", ignoreCase = true) ->
                canonical.substring("http://sexmex.xxx/tour/updates/".length)
            canonical.startsWith("sexmex:", ignoreCase = true) ->
                canonical.substringAfter(":")
            else -> canonical
        }.trim().trimStart('/')
        return withoutPrefix.removeSuffix(".html").ifBlank { canonical }
    }

    private fun expandSexMexSlugToSceneUrl(slugOrUrl: String): String {
        val trimmed = slugOrUrl.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return SexMexScraper.canonicalizeSceneUrl(trimmed) ?: trimmed
        }
        val clean = trimmed.removePrefix("sexmex:").trim().trimStart('/')
        val withExt = if (clean.endsWith(".html", ignoreCase = true)) clean else "$clean.html"
        return "https://sexmex.xxx/tour/updates/$withExt"
    }

    private fun isRedundantCatalogMirrorLink(
        link: LinkEntity,
        savedSceneIdKeys: Set<String>
    ): Boolean {
        val stashKey = link.stashDbId?.trim()?.lowercase(Locale.US).orEmpty()
        if (stashKey.isEmpty() || stashKey !in savedSceneIdKeys) return false
        val hasCustomStreamsOrMedia =
            !link.url4K.isNullOrBlank() ||
                !link.urlVR.isNullOrBlank() ||
                !link.magnet.isNullOrBlank() ||
                !link.magnet4K.isNullOrBlank() ||
                !link.magnetVR.isNullOrBlank() ||
                !link.torrentUrlHD.isNullOrBlank() ||
                !link.torrentUrl4K.isNullOrBlank() ||
                !link.torrentUrlVR.isNullOrBlank() ||
                !link.galleryScraperUrl.isNullOrBlank() ||
                link.galleryUrls.isNotEmpty() ||
                link.originalGalleryUrls.isNotEmpty() ||
                (link.qualityPreference.isNotBlank() && link.qualityPreference != "original") ||
                abs(link.coverOffset - 50f) > 0.01f
        if (hasCustomStreamsOrMedia) return false
        val hd = link.urlHD?.trim().orEmpty()
        if (hd.isEmpty()) return true
        // For Pornhub/xHamster mirror links, urlHD is merely the canonical video page URL already in `sc`
        val isAutoCatalogPageUrl =
            (stashKey.startsWith("ph_") && hd.contains("pornhub.com/view_video.php", ignoreCase = true)) ||
                (stashKey.startsWith("xh_") && hd.contains("xhamster.com/videos/", ignoreCase = true)) ||
                (stashKey.contains("sexmex.xxx") && hd.contains("sexmex.xxx", ignoreCase = true))
        return isAutoCatalogPageUrl
    }

    private class MaxCompressionGzipStream(out: ByteArrayOutputStream) : GZIPOutputStream(out) {
        init {
            def.setLevel(Deflater.BEST_COMPRESSION)
        }
    }

    /**
     * Retains ONLY valid external HTTP/HTTPS URLs.
     * Drops Base64 data:image payloads, raw binary strings, content://, or file:// local images.
     */
    fun sanitizeExternalUrl(raw: String?, onStripped: (() -> Unit)? = null): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (lower.startsWith("data:") ||
            lower.startsWith("content://") ||
            lower.startsWith("file://") ||
            lower.contains(";base64,") ||
            trimmed.length > MAX_URL_LENGTH
        ) {
            onStripped?.invoke()
            return null
        }
        return if (lower.startsWith("https://") || lower.startsWith("http://")) {
            trimmed
        } else {
            onStripped?.invoke()
            null
        }
    }

    private fun compressUrlToken(url: String?, prefixes: List<String>): String? {
        if (url.isNullOrBlank()) return null
        for (i in prefixes.indices) {
            val p = prefixes[i]
            if (url.startsWith(p, ignoreCase = true)) {
                return "~$i~${url.substring(p.length)}"
            }
        }
        return url
    }

    private fun expandUrlToken(token: String?, prefixes: List<String>): String? {
        val trimmed = token?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("~")) {
            val secondTilde = trimmed.indexOf('~', startIndex = 1)
            if (secondTilde in 2..4) {
                val idx = trimmed.substring(1, secondTilde).toIntOrNull()
                if (idx != null && idx in prefixes.indices) {
                    return prefixes[idx] + trimmed.substring(secondTilde + 1)
                }
            }
        }
        return trimmed
    }

    private fun sanitizeUrlList(urls: List<String>, onStripped: (() -> Unit)? = null): List<String> {
        if (urls.isEmpty()) return emptyList()
        val result = ArrayList<String>(urls.size)
        for (url in urls) {
            val clean = sanitizeExternalUrl(url, onStripped)
            if (!clean.isNullOrEmpty() && !result.contains(clean)) {
                result.add(clean)
            }
        }
        return result
    }

    fun sha256Hex(input: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    private fun extractCandidateDynamicPrefix(url: String): String? {
        if (!url.startsWith("https://", ignoreCase = true) &&
            !url.startsWith("http://", ignoreCase = true)
        ) {
            return null
        }
        for (builtIn in COMMON_URL_PREFIXES) {
            if (url.startsWith(builtIn, ignoreCase = true)) {
                return null
            }
        }
        val schemeEnd = url.indexOf("://") + 3
        val firstSlash = url.indexOf('/', startIndex = schemeEnd)
        if (firstSlash <= schemeEnd) return null
        val secondSlash = url.indexOf('/', startIndex = firstSlash + 1)
        val candidate = if (secondSlash > firstSlash && secondSlash + 1 < url.length) {
            url.substring(0, secondSlash + 1)
        } else {
            url.substring(0, firstSlash + 1)
        }
        return candidate.takeIf { it.length >= 18 }
    }

    private fun buildDynamicUrlPrefixes(candidateUrls: List<String>): List<String> {
        if (candidateUrls.size < 2) return emptyList()
        val counts = LinkedHashMap<String, Int>()
        for (raw in candidateUrls) {
            val prefix = extractCandidateDynamicPrefix(raw) ?: continue
            counts[prefix] = (counts[prefix] ?: 0) + 1
        }
        if (counts.isEmpty()) return emptyList()
        return counts.entries
            .asSequence()
            .filter { (prefix, count) ->
                count >= 2 && ((count - 1) * (prefix.length - 5) - (prefix.length + 3)) > 8
            }
            .sortedByDescending { (prefix, count) -> (count - 1) * (prefix.length - 5) }
            .take(64)
            .map { it.key }
            .toList()
    }

    private fun buildCompactRootAndMetadata(
        links: List<LinkEntity>,
        actors: List<ActorEntity>,
        studios: List<StudioEntity>,
        bookmarkedIds: Set<String>,
        savedCatalogScenes: List<StashScene>,
        settings: SettingsEntity?,
        historyScenes: List<StashScene>,
        savedOnlyhavenCreators: List<OnlyhavenCreator>,
        savedOnlyhavenPosts: List<OnlyhavenSavedPost>,
        savedPawchiveCreators: List<OnlyhavenCreator>,
        savedPawchivePosts: List<OnlyhavenSavedPost>,
        savedKanimeItems: List<KanimeSavedItem>,
        savedManhwaItems: List<ManhwaSavedItem>,
        uiPrefs: VaultUiPreferences?
    ): Triple<String, ByteArray, Pair<Int, Int>> {
        var strippedImages = 0
        val onStrip: () -> Unit = { strippedImages++ }
        val onCountOnly: () -> Unit = {}

        val savedSceneIdKeys = HashSet<String>(savedCatalogScenes.size * 2).apply {
            for (sc in savedCatalogScenes) {
                val key = sc.id.trim().lowercase(Locale.US)
                if (key.isNotEmpty()) add(key)
            }
        }
        val effectiveLinks = links.filterNot { isRedundantCatalogMirrorLink(it, savedSceneIdKeys) }

        // Pre-pass: collect external URLs so recurring custom domain prefixes get deduplicated in `dup`
        val candidateUrls = ArrayList<String>(64)
        fun collectUrl(raw: String?) {
            sanitizeExternalUrl(raw, onCountOnly)?.let { candidateUrls.add(it) }
        }
        for (l in effectiveLinks) {
            val rawCover = l.coverImage.takeUnless { SexMexCoverCache.isTemporarySexMexCoverUrl(it) }
            collectUrl(rawCover)
            collectUrl(l.urlHD)
            collectUrl(l.url4K)
            collectUrl(l.urlVR)
            collectUrl(l.torrentUrlHD)
            collectUrl(l.torrentUrl4K)
            collectUrl(l.torrentUrlVR)
            collectUrl(l.galleryScraperUrl)
            l.galleryUrls.forEach(::collectUrl)
            l.originalGalleryUrls.forEach(::collectUrl)
        }
        for (a in actors) {
            collectUrl(a.imageUrl)
            collectUrl(a.originalImageUrl)
            collectUrl(a.instagramUrl)
            collectUrl(a.twitterUrl)
            collectUrl(a.onlyFansUrl)
        }
        for (s in studios) {
            collectUrl(s.logoUrl)
            collectUrl(s.imageUrl)
            collectUrl(s.originalImageUrl)
        }
        fun collectScenesUrls(list: List<StashScene>) {
            for (sc in list) {
                collectUrl(sc.coverUrl)
                collectUrl(sc.studioUrl)
                collectUrl(sc.studioLogo)
                sc.sceneUrls.forEach { collectUrl(it.url) }
                sc.allPerformers.forEach { collectUrl(it.imageUrl) }
                sc.femalePerformers.forEach { collectUrl(it.imageUrl) }
            }
        }
        collectScenesUrls(savedCatalogScenes)
        collectScenesUrls(historyScenes)
        (savedOnlyhavenCreators + savedPawchiveCreators).forEach {
            collectUrl(it.profileUrl)
            collectUrl(it.avatarUrl)
            collectUrl(it.headerUrl)
        }
        fun collectPostUrls(posts: List<OnlyhavenSavedPost>) {
            for (p in posts) {
                collectUrl(p.creatorAvatarUrl)
                fun collectMedia(m: OnlyhavenMediaItem) {
                    collectUrl(m.thumbnailUrl)
                    collectUrl(m.originalUrl)
                    m.postAttachments.forEach(::collectMedia)
                }
                collectMedia(p.mediaItem)
            }
        }
        collectPostUrls(savedOnlyhavenPosts)
        collectPostUrls(savedPawchivePosts)
        savedKanimeItems.forEach {
            collectUrl(it.posterUrl)
            collectUrl(it.episodeUrl)
        }
        savedManhwaItems.forEach {
            collectUrl(it.posterUrl)
            collectUrl(it.seriesUrl)
        }
        uiPrefs?.customPornhubCatalogues?.forEach {
            collectUrl(it.profileUrl)
            collectUrl(it.avatarUrl)
        }
        uiPrefs?.customXhamsterCatalogues?.forEach {
            collectUrl(it.profileUrl)
            collectUrl(it.avatarUrl)
        }

        val dynamicPrefixes = buildDynamicUrlPrefixes(candidateUrls)
        val prefixes = if (dynamicPrefixes.isEmpty()) COMMON_URL_PREFIXES else COMMON_URL_PREFIXES + dynamicPrefixes

        val compactRoot = JSONObject()
        compactRoot.put("v", 4)
        if (dynamicPrefixes.isNotEmpty()) {
            compactRoot.put("dup", JSONArray(dynamicPrefixes))
        }

        // 1. Links (URL-only + prefix dictionary, omit nulls/empty/defaults, strip expiring SexMex covers,
        //    and skip redundant unmodified catalog-mirror links already represented in savedCatalogScenes)
        if (effectiveLinks.isNotEmpty()) {
            val linksArr = JSONArray()
            for (l in effectiveLinks) {
                val obj = JSONObject()
                obj.put("i", l.id)
                l.stashDbId?.takeIf { it.isNotBlank() }?.let { obj.put("si", it) }
                obj.put("t", l.title)

                val rawCover = l.coverImage.takeUnless { SexMexCoverCache.isTemporarySexMexCoverUrl(it) }
                val cleanCover = sanitizeExternalUrl(rawCover, onStrip)
                compressUrlToken(cleanCover, prefixes)?.let { obj.put("c", it) }
                if (abs(l.coverOffset - 50f) > 0.01f) obj.put("co", l.coverOffset.toDouble())
                if (l.aspectRatio != "16:9" && l.aspectRatio.isNotBlank()) obj.put("ar", l.aspectRatio)

                compressUrlToken(l.urlHD?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("uh", it) }
                compressUrlToken(l.url4K?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("u4", it) }
                compressUrlToken(l.urlVR?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("uv", it) }
                compressUrlToken(l.magnet?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("mh", it) }
                compressUrlToken(l.magnet4K?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("m4", it) }
                compressUrlToken(l.magnetVR?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("mv", it) }
                compressUrlToken(l.torrentUrlHD?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("th", it) }
                compressUrlToken(l.torrentUrl4K?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("t4", it) }
                compressUrlToken(l.torrentUrlVR?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("tv", it) }
                l.torrentSiteName?.takeIf { it.isNotBlank() }?.let { obj.put("ts", it) }
                if (l.qualityPreference != "original" && l.qualityPreference.isNotBlank()) {
                    obj.put("qp", l.qualityPreference)
                }
                compressUrlToken(sanitizeExternalUrl(l.galleryScraperUrl, onStrip), prefixes)?.let { obj.put("gs", it) }

                val cleanGallery = sanitizeUrlList(l.galleryUrls, onStrip)
                if (cleanGallery.isNotEmpty()) {
                    obj.put("g", JSONArray(cleanGallery.mapNotNull { compressUrlToken(it, prefixes) }))
                }
                val cleanOrigGallery = sanitizeUrlList(l.originalGalleryUrls, onStrip)
                if (cleanOrigGallery.isNotEmpty() && cleanOrigGallery != cleanGallery) {
                    obj.put("og", JSONArray(cleanOrigGallery.mapNotNull { compressUrlToken(it, prefixes) }))
                }

                if (l.actorIds.isNotEmpty()) obj.put("a", JSONArray(l.actorIds))
                if (l.studioIds.isNotEmpty()) obj.put("s", JSONArray(l.studioIds))
                l.assignedDate?.let { obj.put("ad", it) }
                obj.put("ca", l.createdAt)
                linksArr.put(obj)
            }
            compactRoot.put("l", linksArr)
        }

        // 2. Bookmarks
        if (bookmarkedIds.isNotEmpty()) {
            compactRoot.put("bm", JSONArray(bookmarkedIds.sorted()))
        }

        // 3. Actors (URL-only images + prefix compression + createdAt for New/Old sort)
        if (actors.isNotEmpty()) {
            val actorsArr = JSONArray()
            for (a in actors) {
                val obj = JSONObject()
                obj.put("i", a.id)
                a.stashDbId?.takeIf { it.isNotBlank() }?.let { obj.put("si", it) }
                obj.put("n", a.name)

                val cleanImg = sanitizeExternalUrl(a.imageUrl, onStrip)
                compressUrlToken(cleanImg, prefixes)?.let { obj.put("im", it) }
                val cleanOrigImg = sanitizeExternalUrl(a.originalImageUrl, onStrip)
                if (!cleanOrigImg.isNullOrEmpty() && cleanOrigImg != cleanImg) {
                    compressUrlToken(cleanOrigImg, prefixes)?.let { obj.put("oi", it) }
                }

                if (abs(a.imagePositionX - 50f) > 0.01f) obj.put("px", a.imagePositionX.toDouble())
                if (abs(a.imagePositionY - 0f) > 0.01f) obj.put("py", a.imagePositionY.toDouble())
                if (abs(a.imageZoom - 1.0f) > 0.01f) obj.put("pz", a.imageZoom.toDouble())
                compressUrlToken(a.instagramUrl?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("ig", it) }
                compressUrlToken(a.twitterUrl?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("tw", it) }
                compressUrlToken(a.onlyFansUrl?.takeIf { it.isNotBlank() }, prefixes)?.let { obj.put("of", it) }
                if (a.isJavStash) obj.put("j", true)
                if (a.createdAt > 0L) obj.put("ca", a.createdAt)
                actorsArr.put(obj)
            }
            compactRoot.put("a", actorsArr)
        }

        // 4. Studios (URL-only logo/banner + prefix compression + createdAt for New/Old sort)
        if (studios.isNotEmpty()) {
            val studiosArr = JSONArray()
            for (s in studios) {
                val obj = JSONObject()
                obj.put("i", s.id)
                s.stashDbId?.takeIf { it.isNotBlank() }?.let { obj.put("si", it) }
                obj.put("n", s.name)
                compressUrlToken(sanitizeExternalUrl(s.logoUrl, onStrip), prefixes)?.let { obj.put("lg", it) }
                s.logoBgColor?.takeIf { it.isNotBlank() }?.let { obj.put("lc", it) }
                val cleanImg = sanitizeExternalUrl(s.imageUrl, onStrip)
                compressUrlToken(cleanImg, prefixes)?.let { obj.put("im", it) }
                val cleanOrig = sanitizeExternalUrl(s.originalImageUrl, onStrip)
                if (!cleanOrig.isNullOrEmpty() && cleanOrig != cleanImg) {
                    compressUrlToken(cleanOrig, prefixes)?.let { obj.put("oi", it) }
                }
                if (s.isJavStash) obj.put("j", true)
                if (s.createdAt > 0L) obj.put("ca", s.createdAt)
                studiosArr.put(obj)
            }
            compactRoot.put("s", studiosArr)
        }

        val savedSceneIndexByLowerId = HashMap<String, Pair<Int, StashScene>>(savedCatalogScenes.size * 2).apply {
            savedCatalogScenes.forEachIndexed { index, sc ->
                val key = sc.id.trim().lowercase(Locale.US)
                if (key.isNotEmpty() && !containsKey(key)) {
                    put(key, index to sc)
                }
            }
        }

        fun encodeStashSceneArray(
            scenes: List<StashScene>,
            dedupeAgainstSavedIndex: Boolean,
            preserveCustomFields: Boolean
        ): JSONArray {
            val scArr = JSONArray()
            for (sc in scenes) {
                if (dedupeAgainstSavedIndex) {
                    val key = sc.id.trim().lowercase(Locale.US)
                    val savedEntry = savedSceneIndexByLowerId[key]
                    if (savedEntry != null) {
                        val (savedIdx, savedSc) = savedEntry
                        val savedPerfCount = maxOf(savedSc.allPerformers.size, savedSc.femalePerformers.size)
                        val histPerfCount = maxOf(sc.allPerformers.size, sc.femalePerformers.size)
                        val sameOrSubset = sc.title == savedSc.title &&
                            sc.code == savedSc.code &&
                            sc.date == savedSc.date &&
                            sc.studioId == savedSc.studioId &&
                            sc.studioName == savedSc.studioName &&
                            (sc.coverUrl.isNullOrBlank() || sc.coverUrl == savedSc.coverUrl) &&
                            sc.sceneUrls.size <= savedSc.sceneUrls.size &&
                            histPerfCount <= savedPerfCount &&
                            sc.tagNames.size <= savedSc.tagNames.size &&
                            sc.director == savedSc.director &&
                            sc.studioUrl == savedSc.studioUrl &&
                            sc.rawTitle == savedSc.rawTitle &&
                            sc.details == savedSc.details
                        if (sameOrSubset) {
                            scArr.put(JSONObject().put("ref", savedIdx))
                            continue
                        }
                    }
                }

                val obj = JSONObject()
                val perfs = if (sc.allPerformers.isNotEmpty()) sc.allPerformers else sc.femalePerformers

                when {
                    isSexMexScene(sc) -> {
                        obj.put("src", "sm")
                        obj.put("i", extractCompactSexMexSlug(sc.id))
                        obj.put("t", sc.title)
                        sc.date?.takeIf { it.isNotBlank() }?.let { obj.put("dt", it) }
                        if (perfs.isNotEmpty()) {
                            val names = perfs.map { it.name.trim() }.filter { it.isNotEmpty() }.distinct()
                            if (names.isNotEmpty()) obj.put("p", JSONArray(names))
                        }
                    }

                    isPornhubScene(sc) -> {
                        val rawId = sc.id.trim()
                        val vk = rawId.removePrefix("ph_").removePrefix("PH_").ifBlank { rawId }
                        val canonicalVideoUrl = "https://www.pornhub.com/view_video.php?viewkey=$vk"
                        obj.put("src", "ph")
                        obj.put("i", vk)
                        obj.put("t", sc.title)
                        sc.date?.takeIf { it.isNotBlank() }?.let { obj.put("dt", it) }
                        sc.durationSeconds?.takeIf { it > 0 }?.let { obj.put("dur", it) }
                        compressUrlToken(sanitizeExternalUrl(sc.coverUrl, onStrip), prefixes)?.let { obj.put("c", it) }
                        val uploaderUrl = sc.studioUrl?.trim()?.takeIf {
                            it.isNotEmpty() && !it.equals(canonicalVideoUrl, ignoreCase = true)
                        }
                        compressUrlToken(uploaderUrl, prefixes)?.let { obj.put("su", it) }
                        if (perfs.isNotEmpty()) {
                            val pArr = JSONArray()
                            for (p in perfs) {
                                val pName = p.name.trim()
                                if (pName.isEmpty()) continue
                                val profileUrl = PornhubScraper.extractActorProfileUrl(p.id)
                                if (!profileUrl.isNullOrBlank()) {
                                    val pObj = JSONObject()
                                    pObj.put("n", pName)
                                    compressUrlToken(profileUrl, prefixes)?.let { pObj.put("u", it) }
                                    pArr.put(pObj)
                                } else {
                                    pArr.put(pName)
                                }
                            }
                            if (pArr.length() > 0) obj.put("p", pArr)
                        }
                    }

                    isXhamsterScene(sc) -> {
                        val rawId = sc.id.trim()
                        val vid = rawId.removePrefix("xh_").removePrefix("XH_").ifBlank { rawId }
                        val videoUrl = sc.sceneUrls.firstOrNull {
                            it.url.contains("xhamster.com", ignoreCase = true)
                        }?.url?.trim() ?: sc.studioUrl?.trim().orEmpty()
                        obj.put("src", "xh")
                        obj.put("i", vid)
                        obj.put("t", sc.title)
                        compressUrlToken(sanitizeExternalUrl(videoUrl, onStrip), prefixes)?.let { obj.put("u", it) }
                        val uploaderUrl = sc.studioUrl?.trim()?.takeIf {
                            it.isNotEmpty() && !it.equals(videoUrl, ignoreCase = true)
                        }
                        compressUrlToken(uploaderUrl, prefixes)?.let { obj.put("su", it) }
                        sc.date?.takeIf { it.isNotBlank() }?.let { obj.put("dt", it) }
                        sc.durationSeconds?.takeIf { it > 0 }?.let { obj.put("dur", it) }
                        compressUrlToken(sanitizeExternalUrl(sc.coverUrl, onStrip), prefixes)?.let { obj.put("c", it) }
                        if (perfs.isNotEmpty()) {
                            val pArr = JSONArray()
                            for (p in perfs) {
                                val pName = p.name.trim()
                                if (pName.isEmpty()) continue
                                val profileUrl = XhamsterCatalogScraper.extractActorProfileUrl(p.id)
                                if (!profileUrl.isNullOrBlank()) {
                                    val pObj = JSONObject()
                                    pObj.put("n", pName)
                                    compressUrlToken(profileUrl, prefixes)?.let { pObj.put("u", it) }
                                    pArr.put(pObj)
                                } else {
                                    pArr.put(pName)
                                }
                            }
                            if (pArr.length() > 0) obj.put("p", pArr)
                        }
                    }

                    else -> {
                        val isStashUuid = STASH_UUID_REGEX.matches(sc.id.trim())
                        val keepExtraFields = !isStashUuid || preserveCustomFields
                        obj.put("src", if (sc.isJavStash) "jv" else "st")
                        obj.put("i", sc.id)
                        obj.put("t", sc.title)
                        sc.code?.takeIf { it.isNotBlank() }?.let { obj.put("cd", it) }
                        sc.date?.takeIf { it.isNotBlank() }?.let { obj.put("dt", it) }
                        sc.studioId?.takeIf { it.isNotBlank() }?.let { obj.put("si", it) }
                        sc.studioName?.takeIf { it.isNotBlank() }?.let { obj.put("sn", it) }
                        sc.parentStudioId?.takeIf { it.isNotBlank() }?.let { obj.put("psi", it) }
                        sc.parentStudioName?.takeIf { it.isNotBlank() }?.let { obj.put("psn", it) }
                        compressUrlToken(sanitizeExternalUrl(sc.coverUrl, onStrip), prefixes)?.let { obj.put("c", it) }
                        sc.durationSeconds?.takeIf { it > 0 }?.let { obj.put("dur", it) }
                        if (sc.isJavStash) obj.put("j", true)

                        if (keepExtraFields) {
                            sc.rawTitle?.takeIf { it.isNotBlank() && it != sc.title }?.let { obj.put("rt", it) }
                            sc.details?.takeIf { it.isNotBlank() }?.let { obj.put("det", it) }
                            sc.director?.takeIf { it.isNotBlank() }?.let { obj.put("dir", it) }
                            compressUrlToken(sanitizeExternalUrl(sc.studioUrl, onStrip), prefixes)?.let { obj.put("su", it) }
                            compressUrlToken(sanitizeExternalUrl(sc.studioLogo, onStrip), prefixes)?.let { obj.put("sl", it) }
                            if (sc.tagNames.isNotEmpty()) {
                                obj.put("tg", JSONArray(sc.tagNames.filter { it.isNotBlank() }))
                            }
                        }
                        if (keepExtraFields && sc.sceneUrls.isNotEmpty()) {
                            val suArr = JSONArray()
                            for (linkItem in sc.sceneUrls) {
                                val uToken = compressUrlToken(sanitizeExternalUrl(linkItem.url, onStrip), prefixes)
                                    ?: linkItem.url.trim().takeIf { it.isNotEmpty() }
                                    ?: continue
                                val lObj = JSONObject().put("u", uToken)
                                val tp = linkItem.type.trim()
                                if (tp.isNotEmpty() && tp != "Video") {
                                    lObj.put("tp", tp)
                                }
                                suArr.put(lObj)
                            }
                            if (suArr.length() > 0) obj.put("su2", suArr)
                        }

                        if (perfs.isNotEmpty()) {
                            val pArr = JSONArray()
                            for (p in perfs) {
                                val pName = p.name.trim()
                                if (pName.isEmpty()) continue
                                val pObj = JSONObject()
                                if (p.id.isNotBlank()) pObj.put("i", p.id)
                                pObj.put("n", pName)
                                p.gender?.takeIf { it.isNotBlank() && it != "FEMALE" }?.let { pObj.put("g", it) }
                                if (p.isJavStash != sc.isJavStash) pObj.put("j", p.isJavStash)
                                if (keepExtraFields) {
                                    compressUrlToken(sanitizeExternalUrl(p.imageUrl, onStrip), prefixes)?.let {
                                        pObj.put("im", it)
                                    }
                                }
                                pArr.put(pObj)
                            }
                            if (pArr.length() > 0) obj.put("p", pArr)
                        }
                    }
                }
                scArr.put(obj)
            }
            return scArr
        }

        // 5. Saved Catalog Scenes (compact URL-only metadata + prefix compression)
        if (savedCatalogScenes.isNotEmpty()) {
            compactRoot.put(
                "sc",
                encodeStashSceneArray(
                    scenes = savedCatalogScenes,
                    dedupeAgainstSavedIndex = false,
                    preserveCustomFields = false
                )
            )
        }

        // 5b. Watch History Scenes (references saved scenes when identical; preserves full details otherwise)
        if (historyScenes.isNotEmpty()) {
            compactRoot.put(
                "hs",
                encodeStashSceneArray(
                    scenes = historyScenes,
                    dedupeAgainstSavedIndex = true,
                    preserveCustomFields = true
                )
            )
        }

        // 6. Saved Onlyhaven & Pawchive Creators (compact URL-only metadata + prefix compression)
        fun encodeCreatorArray(creators: List<OnlyhavenCreator>): JSONArray {
            val arr = JSONArray()
            for (c in creators) {
                val obj = JSONObject()
                obj.put("i", c.id)
                obj.put("n", c.name)
                if (c.displayName.isNotBlank() && c.displayName != c.name) obj.put("dn", c.displayName)
                if (c.service.isNotBlank()) obj.put("sv", c.service)
                compressUrlToken(sanitizeExternalUrl(c.profileUrl, onStrip), prefixes)?.let { obj.put("pu", it) }
                compressUrlToken(sanitizeExternalUrl(c.avatarUrl, onStrip), prefixes)?.let { obj.put("av", it) }
                compressUrlToken(sanitizeExternalUrl(c.headerUrl, onStrip), prefixes)?.let { obj.put("hd", it) }
                if (c.postCount > 0) obj.put("pc", c.postCount)
                if (c.videoCount > 0) obj.put("vc", c.videoCount)
                if (c.imageCount > 0) obj.put("ic", c.imageCount)
                if (c.savedAt > 0L) obj.put("sa", c.savedAt)
                if (c.gender.isNotBlank()) obj.put("g", c.gender)
                arr.put(obj)
            }
            return arr
        }

        if (savedOnlyhavenCreators.isNotEmpty()) {
            compactRoot.put("oc", encodeCreatorArray(savedOnlyhavenCreators))
        }
        if (savedPawchiveCreators.isNotEmpty()) {
            compactRoot.put("pc", encodeCreatorArray(savedPawchiveCreators))
        }

        // 6b. Saved Onlyhaven & Pawchive Posts — deduplicate creator records across `oc`/`pc` and recurring post creators (`pcr`)
        fun postCreatorKey(service: String, id: String): String {
            val s = service.trim().lowercase(Locale.US)
            val i = id.trim().lowercase(Locale.US)
            return if (i.isEmpty()) "" else "${s}_$i"
        }

        val creatorLookupByKey = LinkedHashMap<String, Pair<Int, OnlyhavenCreator>>()
        val indexedCreators = savedOnlyhavenCreators + savedPawchiveCreators
        indexedCreators.forEachIndexed { idx, creator ->
            val key = postCreatorKey(creator.service, creator.id)
            if (key.isNotEmpty() && !creatorLookupByKey.containsKey(key)) {
                creatorLookupByKey[key] = idx to creator
            }
        }

        // Collect recurring creators from posts that aren't already in `oc`/`pc`
        val extraCreatorFreq = LinkedHashMap<String, Pair<Int, OnlyhavenCreator>>()
        for (p in (savedOnlyhavenPosts + savedPawchivePosts)) {
            val key = postCreatorKey(p.creatorService, p.creatorId)
            if (key.isEmpty() || creatorLookupByKey.containsKey(key)) continue
            val existing = extraCreatorFreq[key]
            val candidate = OnlyhavenCreator(
                id = p.creatorId,
                name = p.creatorName,
                displayName = p.creatorDisplayName,
                service = p.creatorService,
                profileUrl = "",
                avatarUrl = p.creatorAvatarUrl,
                headerUrl = "",
                savedAt = 0L
            )
            if (existing == null) {
                extraCreatorFreq[key] = 1 to candidate
            } else {
                val merged = existing.second.copy(
                    name = existing.second.name.ifBlank { candidate.name },
                    displayName = existing.second.displayName.ifBlank { candidate.displayName },
                    avatarUrl = existing.second.avatarUrl.ifBlank { candidate.avatarUrl }
                )
                extraCreatorFreq[key] = (existing.first + 1) to merged
            }
        }
        val extraPostCreators = ArrayList<OnlyhavenCreator>()
        for ((key, countAndCreator) in extraCreatorFreq) {
            if (countAndCreator.first >= 2) {
                val idx = indexedCreators.size + extraPostCreators.size
                extraPostCreators.add(countAndCreator.second)
                creatorLookupByKey[key] = idx to countAndCreator.second
            }
        }
        if (extraPostCreators.isNotEmpty()) {
            val pcrArr = JSONArray()
            for (c in extraPostCreators) {
                val cObj = JSONObject()
                cObj.put("i", c.id)
                if (c.name.isNotBlank()) cObj.put("n", c.name)
                if (c.displayName.isNotBlank() && c.displayName != c.name) cObj.put("dn", c.displayName)
                if (c.service.isNotBlank()) cObj.put("sv", c.service)
                compressUrlToken(sanitizeExternalUrl(c.avatarUrl, onStrip), prefixes)?.let { cObj.put("av", it) }
                pcrArr.put(cObj)
            }
            compactRoot.put("pcr", pcrArr)
        }

        fun isSelfAttachmentClone(parent: OnlyhavenMediaItem, child: OnlyhavenMediaItem): Boolean {
            return child.postAttachments.isEmpty() &&
                child.id == parent.id &&
                child.sha256 == parent.sha256 &&
                child.kind == parent.kind &&
                child.mimeType == parent.mimeType &&
                child.originalFilename == parent.originalFilename &&
                child.width == parent.width &&
                child.height == parent.height &&
                child.durationMs == parent.durationMs &&
                child.thumbnailUrl == parent.thumbnailUrl &&
                child.originalUrl == parent.originalUrl &&
                child.postCaption == parent.postCaption &&
                (child.postId == parent.postId || child.postId == parent.id) &&
                child.publishedAt == parent.publishedAt
        }

        fun encodeOnlyhavenMediaItem(
            item: OnlyhavenMediaItem,
            parentPostId: String? = null,
            parentPublishedAt: Long? = null
        ): JSONObject {
            val mObj = JSONObject()
            mObj.put("i", item.id)
            if (item.sha256.isNotBlank()) mObj.put("sh", item.sha256)
            if (item.kind.isNotBlank() && item.kind != "image") mObj.put("k", item.kind)
            if (item.mimeType.isNotBlank() && item.mimeType != "image/jpeg") mObj.put("mt", item.mimeType)
            if (item.originalFilename.isNotBlank()) mObj.put("fn", item.originalFilename)
            if (item.width > 0) mObj.put("w", item.width)
            if (item.height > 0) mObj.put("h", item.height)
            item.durationMs?.takeIf { it > 0L }?.let { mObj.put("dur", it) }
            compressUrlToken(sanitizeExternalUrl(item.thumbnailUrl, onStrip), prefixes)?.let { mObj.put("th", it) }
            compressUrlToken(sanitizeExternalUrl(item.originalUrl, onStrip), prefixes)?.let { mObj.put("ou", it) }
            item.postCaption?.takeIf { it.isNotBlank() }?.let { mObj.put("cap", it) }
            if (parentPostId == null) {
                if (item.postId.isNotBlank() && item.postId != item.id) mObj.put("pi", item.postId)
                if (item.publishedAt > 0L) mObj.put("pa", item.publishedAt)
            } else {
                val effectiveParentPostId = parentPostId.ifBlank { item.id }
                if (item.postId.isNotBlank() && item.postId != effectiveParentPostId && item.postId != item.id) {
                    mObj.put("pi", item.postId)
                }
                if (item.publishedAt > 0L && item.publishedAt != (parentPublishedAt ?: 0L)) {
                    mObj.put("pa", item.publishedAt)
                }
            }
            if (item.postAttachments.isNotEmpty()) {
                val attArr = JSONArray()
                val currentPostId = item.postId.ifBlank { item.id }
                for (att in item.postAttachments) {
                    if (isSelfAttachmentClone(item, att)) {
                        attArr.put("@")
                    } else {
                        attArr.put(
                            encodeOnlyhavenMediaItem(
                                item = att,
                                parentPostId = currentPostId,
                                parentPublishedAt = item.publishedAt
                            )
                        )
                    }
                }
                mObj.put("att", attArr)
            }
            return mObj
        }

        fun encodeSavedPostArray(posts: List<OnlyhavenSavedPost>): JSONArray {
            val arr = JSONArray()
            for (p in posts) {
                val obj = JSONObject()
                obj.put("i", p.id)
                val cKey = postCreatorKey(p.creatorService, p.creatorId)
                val creatorRef = if (cKey.isNotEmpty()) creatorLookupByKey[cKey] else null
                if (creatorRef != null &&
                    p.creatorName == creatorRef.second.name &&
                    p.creatorService == creatorRef.second.service
                ) {
                    val (refIdx, refCreator) = creatorRef
                    obj.put("cr", refIdx)
                    if (p.creatorDisplayName.isNotBlank() &&
                        p.creatorDisplayName != refCreator.displayName &&
                        p.creatorDisplayName != p.creatorName
                    ) {
                        obj.put("cd", p.creatorDisplayName)
                    }
                    val postCleanAv = sanitizeExternalUrl(p.creatorAvatarUrl, onStrip)
                    val refCleanAv = sanitizeExternalUrl(refCreator.avatarUrl, onCountOnly)
                    if (!postCleanAv.isNullOrEmpty() && postCleanAv != refCleanAv) {
                        compressUrlToken(postCleanAv, prefixes)?.let { obj.put("ca", it) }
                    }
                } else {
                    if (p.creatorId.isNotBlank()) obj.put("ci", p.creatorId)
                    if (p.creatorName.isNotBlank()) obj.put("cn", p.creatorName)
                    if (p.creatorDisplayName.isNotBlank() && p.creatorDisplayName != p.creatorName) {
                        obj.put("cd", p.creatorDisplayName)
                    }
                    if (p.creatorService.isNotBlank()) obj.put("cs", p.creatorService)
                    compressUrlToken(sanitizeExternalUrl(p.creatorAvatarUrl, onStrip), prefixes)?.let { obj.put("ca", it) }
                }
                if (p.savedAt > 0L) obj.put("sa", p.savedAt)
                obj.put("m", encodeOnlyhavenMediaItem(p.mediaItem))
                arr.put(obj)
            }
            return arr
        }

        if (savedOnlyhavenPosts.isNotEmpty()) {
            compactRoot.put("op", encodeSavedPostArray(savedOnlyhavenPosts))
        }
        if (savedPawchivePosts.isNotEmpty()) {
            compactRoot.put("pp", encodeSavedPostArray(savedPawchivePosts))
        }

        // 6c. Saved Kanime Titles (URL-only + prefix compression; Kanime History remains strictly local)
        if (savedKanimeItems.isNotEmpty()) {
            val ksArr = JSONArray()
            for (k in savedKanimeItems) {
                val obj = JSONObject()
                obj.put("i", k.id)
                obj.put("t", k.title)
                compressUrlToken(sanitizeExternalUrl(k.posterUrl, onStrip), prefixes)?.let { obj.put("p", it) }
                compressUrlToken(sanitizeExternalUrl(k.episodeUrl, onStrip), prefixes)?.let { obj.put("e", it) }
                if (k.savedAt > 0L) obj.put("sa", k.savedAt)
                ksArr.put(obj)
            }
            compactRoot.put("ks", ksArr)
        }

        // 6d. Saved Manhwa Titles (URL-only + prefix compression)
        if (savedManhwaItems.isNotEmpty()) {
            val msArr = JSONArray()
            for (m in savedManhwaItems) {
                val obj = JSONObject()
                obj.put("i", m.id)
                obj.put("t", m.title)
                compressUrlToken(sanitizeExternalUrl(m.posterUrl, onStrip), prefixes)?.let { obj.put("p", it) }
                compressUrlToken(sanitizeExternalUrl(m.seriesUrl, onStrip), prefixes)?.let { obj.put("u", it) }
                if (m.latestChapter.isNotBlank()) obj.put("lc", m.latestChapter)
                if (m.rating.isNotBlank()) obj.put("rt", m.rating)
                if (m.savedAt > 0L) obj.put("sa", m.savedAt)
                msArr.put(obj)
            }
            compactRoot.put("ms", msArr)
        }

        // 7. Complete App Settings & Customizations (fully delta-encoded against defaults)
        if (settings != null) {
            val def = SettingsEntity()
            val stObj = JSONObject()
            if (settings.currentTheme != def.currentTheme) stObj.put("th", settings.currentTheme)
            if (settings.accentColorHex != def.accentColorHex) stObj.put("ac", settings.accentColorHex)
            if (settings.iconStyle != def.iconStyle) stObj.put("ic", settings.iconStyle)
            if (settings.enableSubtitleCat != def.enableSubtitleCat) stObj.put("sc", settings.enableSubtitleCat)
            if (settings.preferredCaptionLang != def.preferredCaptionLang) stObj.put("pl", settings.preferredCaptionLang)
            if (settings.enableAiCaptionFallback != def.enableAiCaptionFallback) stObj.put("af", settings.enableAiCaptionFallback)
            if (settings.translateDescriptions != def.translateDescriptions) stObj.put("td", settings.translateDescriptions)
            if (settings.descriptionTargetLang != def.descriptionTargetLang) stObj.put("dl", settings.descriptionTargetLang)
            if (settings.manhwaTranslationTargetLang != def.manhwaTranslationTargetLang) stObj.put("mtl", settings.manhwaTranslationTargetLang)
            if (settings.manhwaTranslationProvider != def.manhwaTranslationProvider) stObj.put("mtp", settings.manhwaTranslationProvider)
            if (settings.hideUpcomingJavScenes != def.hideUpcomingJavScenes) stObj.put("hu", settings.hideUpcomingJavScenes)
            if (settings.highQualityJavPhotoset != def.highQualityJavPhotoset) stObj.put("hqjp", settings.highQualityJavPhotoset)
            if (settings.adaptiveCoverAspectRatio != def.adaptiveCoverAspectRatio) stObj.put("ar", settings.adaptiveCoverAspectRatio)
            if (settings.showManagementCards != def.showManagementCards) stObj.put("mc", settings.showManagementCards)
            if (settings.enableVideoPlayerGestures != def.enableVideoPlayerGestures) stObj.put("vg", settings.enableVideoPlayerGestures)
            if (settings.lockInlinePlayerPortrait != def.lockInlinePlayerPortrait) stObj.put("lp", settings.lockInlinePlayerPortrait)
            if (settings.debridOrder != def.debridOrder) stObj.put("do", settings.debridOrder)
            if (settings.enableStudioFilter != def.enableStudioFilter) stObj.put("sf", settings.enableStudioFilter)
            if (settings.blockMalePerformers != def.blockMalePerformers) stObj.put("bm", settings.blockMalePerformers)
            if (settings.hideStashCompilations != def.hideStashCompilations) stObj.put("hsc", settings.hideStashCompilations)
            if (settings.blockedStudioNames.isNotEmpty()) stObj.put("bsn", JSONArray(settings.blockedStudioNames))
            if (settings.blockedStudioIds.isNotEmpty()) stObj.put("bsi", JSONArray(settings.blockedStudioIds))
            if (settings.navBarHeightDp != def.navBarHeightDp) stObj.put("nh", settings.navBarHeightDp)
            if (abs(settings.navBarTransparency - def.navBarTransparency) > 0.01f) stObj.put("nt", settings.navBarTransparency.toDouble())
            if (settings.navBarBlurDp != def.navBarBlurDp) stObj.put("nb", settings.navBarBlurDp)
            if (settings.navBarActiveTabBlurDp != def.navBarActiveTabBlurDp) stObj.put("nab", settings.navBarActiveTabBlurDp)
            if (abs(settings.navBarActiveTabIntensity - def.navBarActiveTabIntensity) > 0.01f) stObj.put("nai", settings.navBarActiveTabIntensity.toDouble())
            if (settings.catalogOrder.isNotEmpty()) stObj.put("co", JSONArray(settings.catalogOrder))
            if (settings.disabledCatalogIds.isNotEmpty()) stObj.put("dc", JSONArray(settings.disabledCatalogIds))
            stObj.put("ll", settings.logoOnLandscape)
            if (settings.javstashLogoOnLandscape != def.javstashLogoOnLandscape) stObj.put("jll", settings.javstashLogoOnLandscape)
            if (settings.logoOnDetails != def.logoOnDetails) stObj.put("lod", settings.logoOnDetails)
            if (settings.blurCovers != def.blurCovers) stObj.put("bc", settings.blurCovers)
            if (settings.defaultAspectRatio != def.defaultAspectRatio) stObj.put("dar", settings.defaultAspectRatio)
            if (settings.transitionStyle != def.transitionStyle) stObj.put("ts", settings.transitionStyle)
            val cleanSlc = settings.studioLogoConfigsJson.trim().ifBlank { "{}" }
            if (cleanSlc != def.studioLogoConfigsJson && cleanSlc != "{}") {
                stObj.put("slc", cleanSlc)
            }
            if (settings.cardDepthConfigJson.isNotBlank() && settings.cardDepthConfigJson != "{}") {
                stObj.put("cdc", settings.cardDepthConfigJson)
            }
            if (settings.edgeEffectEnabled != def.edgeEffectEnabled) stObj.put("ee", settings.edgeEffectEnabled)
            if (settings.showKanimeCatalogIcons != def.showKanimeCatalogIcons) stObj.put("kci", settings.showKanimeCatalogIcons)
            if (settings.showSavedPerformerHeartBadge != def.showSavedPerformerHeartBadge) stObj.put("sphb", settings.showSavedPerformerHeartBadge)
            if (settings.animationDurationMs != def.animationDurationMs) stObj.put("adm", settings.animationDurationMs)
            if (settings.showHeaderIconCircles != def.showHeaderIconCircles) stObj.put("hic", settings.showHeaderIconCircles)
            if (settings.hideHomeCatalogSortLabels != def.hideHomeCatalogSortLabels) stObj.put("hhsl", settings.hideHomeCatalogSortLabels)
            val cleanCcn = settings.customCatalogNamesJson.trim().ifBlank { "{}" }
            if (cleanCcn != def.customCatalogNamesJson && cleanCcn != "{}") {
                stObj.put("ccn", cleanCcn)
            }
            if (settings.betaTestPrivacy != def.betaTestPrivacy) stObj.put("bp", settings.betaTestPrivacy)
            if (settings.torboxApiKey.isNotBlank() && settings.torboxApiKey != def.torboxApiKey) stObj.put("tk", settings.torboxApiKey)
            if (settings.realDebridApiKey.isNotBlank() && settings.realDebridApiKey != def.realDebridApiKey) stObj.put("rk", settings.realDebridApiKey)
            if (settings.stashDbApiKey.isNotBlank() && settings.stashDbApiKey != def.stashDbApiKey) stObj.put("sk", settings.stashDbApiKey)
            if (settings.javstashApiKey.isNotBlank() && settings.javstashApiKey != def.javstashApiKey) stObj.put("jk", settings.javstashApiKey)
            if (settings.geminiApiKey.isNotBlank()) stObj.put("gk", settings.geminiApiKey)

            compactRoot.put("st", stObj)
        }

        // 8. Complete UI, Filter & Sort Preferences (delta-encoded against defaults)
        if (uiPrefs != null) {
            val defUi = VaultUiPreferences()
            val upfObj = JSONObject()
            if (uiPrefs.javHideCompilations != defUi.javHideCompilations) upfObj.put("jhc", uiPrefs.javHideCompilations)
            if (uiPrefs.javHideVr != defUi.javHideVr) upfObj.put("jhv", uiPrefs.javHideVr)
            if (uiPrefs.actorManagementSort != defUi.actorManagementSort && uiPrefs.actorManagementSort.isNotBlank()) {
                upfObj.put("ams", uiPrefs.actorManagementSort)
            }
            if (uiPrefs.actorManagementJavOnly != defUi.actorManagementJavOnly) {
                upfObj.put("amj", uiPrefs.actorManagementJavOnly)
            }
            if (uiPrefs.studioManagementSort != defUi.studioManagementSort && uiPrefs.studioManagementSort.isNotBlank()) {
                upfObj.put("sms", uiPrefs.studioManagementSort)
            }
            if (uiPrefs.actorSceneSortMode != defUi.actorSceneSortMode && uiPrefs.actorSceneSortMode.isNotBlank()) {
                upfObj.put("ass", uiPrefs.actorSceneSortMode)
            }
            if (uiPrefs.studioSceneSortMode != defUi.studioSceneSortMode && uiPrefs.studioSceneSortMode.isNotBlank()) {
                upfObj.put("sss", uiPrefs.studioSceneSortMode)
            }
            if (uiPrefs.perEntitySceneSortModes.isNotEmpty()) {
                val pesObj = JSONObject()
                for ((k, v) in uiPrefs.perEntitySceneSortModes) {
                    if (k.isNotBlank() && v.isNotBlank() && v != "RELEASE_DATE") {
                        pesObj.put(k, v)
                    }
                }
                if (pesObj.length() > 0) upfObj.put("pes", pesObj)
            }
            if (uiPrefs.vaultSortMode != defUi.vaultSortMode && uiPrefs.vaultSortMode.isNotBlank()) {
                upfObj.put("vsm", uiPrefs.vaultSortMode)
            }
            if (uiPrefs.bookmarksSortMode != defUi.bookmarksSortMode && uiPrefs.bookmarksSortMode.isNotBlank()) {
                upfObj.put("bsm", uiPrefs.bookmarksSortMode)
            }
            if (uiPrefs.savedCreatorsSortOption != defUi.savedCreatorsSortOption && uiPrefs.savedCreatorsSortOption.isNotBlank()) {
                upfObj.put("scs", uiPrefs.savedCreatorsSortOption)
            }
            if (uiPrefs.pawchiveSavedSortOption != defUi.pawchiveSavedSortOption && uiPrefs.pawchiveSavedSortOption.isNotBlank()) {
                upfObj.put("pss", uiPrefs.pawchiveSavedSortOption)
            }
            if (uiPrefs.kanimeSavedSortOption != defUi.kanimeSavedSortOption && uiPrefs.kanimeSavedSortOption.isNotBlank()) {
                upfObj.put("kss", uiPrefs.kanimeSavedSortOption)
            }
            if (uiPrefs.manhwaSavedSortOption != defUi.manhwaSavedSortOption && uiPrefs.manhwaSavedSortOption.isNotBlank()) {
                upfObj.put("mss", uiPrefs.manhwaSavedSortOption)
            }
            if (uiPrefs.customPornhubCatalogues.isNotEmpty()) {
                val phcArr = JSONArray()
                for (cat in uiPrefs.customPornhubCatalogues) {
                    val cObj = JSONObject()
                    cObj.put("id", cat.id)
                    cObj.put("n", cat.modelName)
                    compressUrlToken(sanitizeExternalUrl(cat.profileUrl, onStrip), prefixes)?.let { cObj.put("u", it) }
                    compressUrlToken(sanitizeExternalUrl(cat.avatarUrl, onStrip), prefixes)?.let { cObj.put("a", it) }
                    if (cat.badgeType.isNotBlank() && cat.badgeType != "Pornstar") {
                        cObj.put("b", cat.badgeType)
                    }
                    if (cat.addedAt > 0L) cObj.put("ts", cat.addedAt)
                    phcArr.put(cObj)
                }
                if (phcArr.length() > 0) upfObj.put("phc", phcArr)
            }
            if (uiPrefs.customXhamsterCatalogues.isNotEmpty()) {
                val xhcArr = JSONArray()
                for (cat in uiPrefs.customXhamsterCatalogues) {
                    val cObj = JSONObject()
                    cObj.put("id", cat.id)
                    cObj.put("n", cat.modelName)
                    compressUrlToken(sanitizeExternalUrl(cat.profileUrl, onStrip), prefixes)?.let { cObj.put("u", it) }
                    compressUrlToken(sanitizeExternalUrl(cat.avatarUrl, onStrip), prefixes)?.let { cObj.put("a", it) }
                    if (cat.badgeType.isNotBlank() && cat.badgeType != "Pornstar") {
                        cObj.put("b", cat.badgeType)
                    }
                    if (cat.addedAt > 0L) cObj.put("ts", cat.addedAt)
                    xhcArr.put(cObj)
                }
                if (xhcArr.length() > 0) upfObj.put("xhc", xhcArr)
            }
            if (uiPrefs.deletedCatalogIds.isNotEmpty()) {
                val cleanDeleted = uiPrefs.deletedCatalogIds.map { it.trim() }.filter { it.isNotEmpty() }.sorted()
                if (cleanDeleted.isNotEmpty()) upfObj.put("dci", JSONArray(cleanDeleted))
            }
            if (uiPrefs.perPornhubProfileSortModes.isNotEmpty()) {
                val ppsObj = JSONObject()
                for ((k, v) in uiPrefs.perPornhubProfileSortModes) {
                    if (k.isNotBlank() && v.isNotBlank() && v != "MOST_RECENT") {
                        ppsObj.put(k, v)
                    }
                }
                if (ppsObj.length() > 0) upfObj.put("pps", ppsObj)
            }
            if (uiPrefs.perXhamsterProfileSortModes.isNotEmpty()) {
                val xpsObj = JSONObject()
                for ((k, v) in uiPrefs.perXhamsterProfileSortModes) {
                    if (k.isNotBlank() && v.isNotBlank() && v != "NEWEST") {
                        xpsObj.put(k, v)
                    }
                }
                if (xpsObj.length() > 0) upfObj.put("xps", xpsObj)
            }
            if (uiPrefs.perXhamsterProfileQualityFilters.isNotEmpty()) {
                val xpqObj = JSONObject()
                for ((k, v) in uiPrefs.perXhamsterProfileQualityFilters) {
                    if (k.isNotBlank() && v.isNotBlank() && v != "ALL") {
                        xpqObj.put(k, v)
                    }
                }
                if (xpqObj.length() > 0) upfObj.put("xpq", xpqObj)
            }
            if (upfObj.length() > 0) {
                compactRoot.put("upf", upfObj)
            }
        }

        val minifiedJson = compactRoot.toString()
        val minifiedBytes = minifiedJson.toByteArray(Charsets.UTF_8)
        val prettyOverheadEstimate = (minifiedBytes.size * 1.65).toInt() +
            (links.size * 210) + (actors.size * 110) + (studios.size * 95) +
            (savedCatalogScenes.size * 160) +
            ((savedOnlyhavenCreators.size + savedPawchiveCreators.size) * 130) +
            ((savedOnlyhavenPosts.size + savedPawchivePosts.size) * 180) +
            (savedKanimeItems.size * 110) +
            (savedManhwaItems.size * 120)
        return Triple(minifiedJson, minifiedBytes, strippedImages to prettyOverheadEstimate)
    }

    fun encode(
        links: List<LinkEntity>,
        actors: List<ActorEntity>,
        studios: List<StudioEntity>,
        bookmarkedIds: Set<String>,
        savedCatalogScenes: List<StashScene>,
        settings: SettingsEntity? = null,
        compress: Boolean = true,
        historyScenes: List<StashScene> = emptyList(),
        savedOnlyhavenCreators: List<OnlyhavenCreator> = emptyList(),
        savedOnlyhavenPosts: List<OnlyhavenSavedPost> = emptyList(),
        savedPawchiveCreators: List<OnlyhavenCreator> = emptyList(),
        savedPawchivePosts: List<OnlyhavenSavedPost> = emptyList(),
        savedKanimeItems: List<KanimeSavedItem> = emptyList(),
        uiPrefs: VaultUiPreferences? = null,
        savedManhwaItems: List<ManhwaSavedItem> = emptyList()
    ): BackupEncodingResult {
        val (minifiedJson, minifiedBytes, stats) = buildCompactRootAndMetadata(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = bookmarkedIds,
            savedCatalogScenes = savedCatalogScenes,
            settings = settings,
            historyScenes = historyScenes,
            savedOnlyhavenCreators = savedOnlyhavenCreators,
            savedOnlyhavenPosts = savedOnlyhavenPosts,
            savedPawchiveCreators = savedPawchiveCreators,
            savedPawchivePosts = savedPawchivePosts,
            savedKanimeItems = savedKanimeItems,
            savedManhwaItems = savedManhwaItems,
            uiPrefs = uiPrefs
        )
        val (strippedImages, prettyOverheadEstimate) = stats
        val contentHash = sha256Hex(minifiedBytes).take(32)

        val finalPayload: String
        val compressedByteCount: Int

        if (compress) {
            val gzOut = ByteArrayOutputStream()
            MaxCompressionGzipStream(gzOut).use { gzip ->
                gzip.write(minifiedBytes)
            }
            val gzBase64 = Base64.encodeToString(gzOut.toByteArray(), Base64.NO_WRAP)
            val wrappedJson = JSONObject().apply {
                put("gv", 4)
                put("h", contentHash)
                put("gz", gzBase64)
            }.toString()

            val wrappedBytes = wrappedJson.toByteArray(Charsets.UTF_8).size
            if (wrappedBytes < minifiedBytes.size) {
                finalPayload = wrappedJson
                compressedByteCount = wrappedBytes
            } else {
                finalPayload = minifiedJson
                compressedByteCount = minifiedBytes.size
            }
        } else {
            finalPayload = minifiedJson
            compressedByteCount = minifiedBytes.size
        }

        val baseline = maxOf(prettyOverheadEstimate, compressedByteCount)
        val savings = if (baseline > 0) {
            (((baseline - compressedByteCount).toDouble() / baseline.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 99)
        } else 0

        return BackupEncodingResult(
            payload = finalPayload,
            payloadHash = contentHash,
            legacyEstimatedBytes = baseline,
            minifiedJsonBytes = minifiedBytes.size,
            compressedBytes = compressedByteCount,
            savingsPercent = savings,
            strippedEmbeddedImagesCount = strippedImages,
            linksCount = links.size,
            actorsCount = actors.size,
            studiosCount = studios.size,
            bookmarksCount = bookmarkedIds.size,
            savedScenesCount = savedCatalogScenes.size,
            historyScenesCount = historyScenes.size,
            savedOnlyhavenCreatorsCount = savedOnlyhavenCreators.size,
            savedOnlyhavenPostsCount = savedOnlyhavenPosts.size,
            savedPawchiveCreatorsCount = savedPawchiveCreators.size,
            savedPawchivePostsCount = savedPawchivePosts.size,
            savedKanimeCount = savedKanimeItems.size,
            savedManhwaCount = savedManhwaItems.size,
            customPornhubCataloguesCount = uiPrefs?.customPornhubCatalogues?.size ?: 0,
            customXhamsterCataloguesCount = uiPrefs?.customXhamsterCatalogues?.size ?: 0,
            includesSettings = settings != null
        )
    }

    /**
     * Produces raw GZIP-compressed binary export bytes (no Base64 +33% expansion) along with
     * metadata and an equivalent string-encoded result for unified metrics reporting.
     */
    fun encodeToGzipBytes(
        links: List<LinkEntity>,
        actors: List<ActorEntity>,
        studios: List<StudioEntity>,
        bookmarkedIds: Set<String>,
        savedCatalogScenes: List<StashScene>,
        settings: SettingsEntity? = null,
        historyScenes: List<StashScene> = emptyList(),
        savedOnlyhavenCreators: List<OnlyhavenCreator> = emptyList(),
        savedOnlyhavenPosts: List<OnlyhavenSavedPost> = emptyList(),
        savedPawchiveCreators: List<OnlyhavenCreator> = emptyList(),
        savedPawchivePosts: List<OnlyhavenSavedPost> = emptyList(),
        savedKanimeItems: List<KanimeSavedItem> = emptyList(),
        uiPrefs: VaultUiPreferences? = null,
        savedManhwaItems: List<ManhwaSavedItem> = emptyList()
    ): BackupBinaryEncodingResult {
        val (minifiedJson, minifiedBytes, stats) = buildCompactRootAndMetadata(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = bookmarkedIds,
            savedCatalogScenes = savedCatalogScenes,
            settings = settings,
            historyScenes = historyScenes,
            savedOnlyhavenCreators = savedOnlyhavenCreators,
            savedOnlyhavenPosts = savedOnlyhavenPosts,
            savedPawchiveCreators = savedPawchiveCreators,
            savedPawchivePosts = savedPawchivePosts,
            savedKanimeItems = savedKanimeItems,
            savedManhwaItems = savedManhwaItems,
            uiPrefs = uiPrefs
        )
        val (strippedImages, prettyOverheadEstimate) = stats
        val contentHash = sha256Hex(minifiedBytes).take(32)

        val gzOut = ByteArrayOutputStream()
        MaxCompressionGzipStream(gzOut).use { gzip ->
            gzip.write(minifiedBytes)
        }
        val rawGzipBytes = gzOut.toByteArray()
        val gzipByteCount = rawGzipBytes.size
        val baseline = maxOf(prettyOverheadEstimate, gzipByteCount)
        val savings = if (baseline > 0) {
            (((baseline - gzipByteCount).toDouble() / baseline.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 99)
        } else 0

        val result = BackupEncodingResult(
            payload = minifiedJson,
            payloadHash = contentHash,
            legacyEstimatedBytes = baseline,
            minifiedJsonBytes = minifiedBytes.size,
            compressedBytes = gzipByteCount,
            savingsPercent = savings,
            strippedEmbeddedImagesCount = strippedImages,
            linksCount = links.size,
            actorsCount = actors.size,
            studiosCount = studios.size,
            bookmarksCount = bookmarkedIds.size,
            savedScenesCount = savedCatalogScenes.size,
            historyScenesCount = historyScenes.size,
            savedOnlyhavenCreatorsCount = savedOnlyhavenCreators.size,
            savedOnlyhavenPostsCount = savedOnlyhavenPosts.size,
            savedPawchiveCreatorsCount = savedPawchiveCreators.size,
            savedPawchivePostsCount = savedPawchivePosts.size,
            savedKanimeCount = savedKanimeItems.size,
            savedManhwaCount = savedManhwaItems.size,
            customPornhubCataloguesCount = uiPrefs?.customPornhubCatalogues?.size ?: 0,
            customXhamsterCataloguesCount = uiPrefs?.customXhamsterCatalogues?.size ?: 0,
            includesSettings = settings != null
        )
        return BackupBinaryEncodingResult(
            gzipBytes = rawGzipBytes,
            encodingResult = result
        )
    }

    /**
     * Auto-detects binary GZIP files (`.json.gz`), UTF-8 JSON envelopes (v2/v3/v4), `GV2:`/`GZIP:` strings,
     * and legacy v1 plain JSON files, verifying CRC-32/SHA-256 integrity before returning decoded data.
     */
    fun decodeBytes(rawBytes: ByteArray, baseSettings: SettingsEntity? = null): Result<DecodedBackupData> {
        return try {
            if (rawBytes.isEmpty()) {
                return Result.failure(IllegalArgumentException("Backup file is empty"))
            }
            val textPayload = if (rawBytes.size >= 2 &&
                rawBytes[0] == 0x1f.toByte() &&
                rawBytes[1] == 0x8b.toByte()
            ) {
                GZIPInputStream(ByteArrayInputStream(rawBytes)).use { gis ->
                    gis.bufferedReader(Charsets.UTF_8).readText()
                }
            } else {
                rawBytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
            }
            decode(textPayload, baseSettings)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun decode(rawInput: String, baseSettings: SettingsEntity? = null): Result<DecodedBackupData> {
        return try {
            val trimmed = rawInput.removePrefix("\uFEFF").trim()
            if (trimmed.isEmpty()) {
                return Result.failure(IllegalArgumentException("Backup payload is empty"))
            }

            val jsonText: String = when {
                trimmed.startsWith("GV2:") -> {
                    inflateBase64GzipBytes(trimmed.removePrefix("GV2:").trim()).toString(Charsets.UTF_8)
                }
                trimmed.startsWith("GZIP:") -> {
                    inflateBase64GzipBytes(trimmed.removePrefix("GZIP:").trim()).toString(Charsets.UTF_8)
                }
                else -> {
                    val outer = JSONObject(trimmed)
                    if (outer.optInt("gv", 0) in 2..4 && outer.has("gz")) {
                        val inflatedBytes = inflateBase64GzipBytes(outer.getString("gz"))
                        val expectedHash = outer.optString("h", "").trim().lowercase(Locale.US)
                        if (expectedHash.isNotEmpty()) {
                            val isHex = expectedHash.all { it in '0'..'9' || it in 'a'..'f' }
                            val actualFullHash = sha256Hex(inflatedBytes)
                            val matches = when {
                                !isHex -> false
                                expectedHash.length == 64 -> actualFullHash == expectedHash
                                expectedHash.length == 32 -> actualFullHash.take(32) == expectedHash
                                else -> false
                            }
                            require(matches) {
                                "Backup integrity verification failed: file appears corrupted or truncated"
                            }
                        }
                        inflatedBytes.toString(Charsets.UTF_8)
                    } else {
                        trimmed
                    }
                }
            }

            val root = JSONObject(jsonText)
            val version = root.optInt("v", 1)
            val decoded = if (
                version >= 2 && (
                    root.has("l") ||
                        root.has("a") ||
                        root.has("s") ||
                        root.has("sc") ||
                        root.has("hs") ||
                        root.has("cb") ||
                        root.has("oc") ||
                        root.has("op") ||
                        root.has("pc") ||
                        root.has("pp") ||
                        root.has("ks") ||
                        root.has("ms") ||
                        root.has("bm") ||
                        root.has("st") ||
                        root.has("upf")
                    )
            ) {
                parseCompactV2ToV4(root, baseSettings)
            } else {
                parseLegacyV1(root)
            }
            Result.success(decoded)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun inflateBase64GzipBytes(base64Str: String): ByteArray {
        val compressedBytes = Base64.decode(base64Str, Base64.DEFAULT)
        GZIPInputStream(ByteArrayInputStream(compressedBytes)).use { gis ->
            return gis.readBytes()
        }
    }

    private fun parseCompactV2ToV4(root: JSONObject, baseSettings: SettingsEntity?): DecodedBackupData {
        val basePrefixes = readStringList(root.optJSONArray("up")).ifEmpty { COMMON_URL_PREFIXES }
        val dynamicPrefixes = readStringList(root.optJSONArray("dup"))
        val prefixes = if (dynamicPrefixes.isEmpty()) basePrefixes else basePrefixes + dynamicPrefixes
        val fallbackBaseTime = System.currentTimeMillis()

        fun readUrl(raw: String?): String? {
            val expanded = expandUrlToken(raw, prefixes)
            return sanitizeExternalUrl(expanded)
        }

        fun readAnyUri(raw: String?): String? {
            return expandUrlToken(raw, prefixes)?.takeIf { it.isNotBlank() }
        }

        val actors = mutableListOf<ActorEntity>()
        root.optJSONArray("a")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("i").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val img = readUrl(obj.optString("im", "")) ?: ""
                val origImg = readUrl(obj.optString("oi", "")) ?: img.takeIf { it.isNotEmpty() }
                val createdAtVal = obj.optLong("ca", -1L).takeIf { it > 0L }
                    ?: (fallbackBaseTime - i * 1000L)
                actors.add(
                    ActorEntity(
                        id = id,
                        stashDbId = obj.optString("si").takeIf { it.isNotBlank() },
                        name = obj.optString("n", "Unknown Actor"),
                        imageUrl = img,
                        originalImageUrl = origImg,
                        imagePositionX = obj.optDouble("px", 50.0).toFloat().coerceIn(0f, 100f),
                        imagePositionY = obj.optDouble("py", 0.0).toFloat().coerceIn(0f, 100f),
                        imageZoom = obj.optDouble("pz", 1.0).toFloat().coerceIn(1.0f, 3.0f),
                        instagramUrl = readAnyUri(obj.optString("ig")),
                        twitterUrl = readAnyUri(obj.optString("tw")),
                        onlyFansUrl = readAnyUri(obj.optString("of")),
                        isJavStash = obj.optBoolean("j", false),
                        createdAt = createdAtVal
                    )
                )
            }
        }

        val studios = mutableListOf<StudioEntity>()
        root.optJSONArray("s")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("i").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val img = readUrl(obj.optString("im", ""))
                val orig = readUrl(obj.optString("oi", "")) ?: img
                val createdAtVal = obj.optLong("ca", -1L).takeIf { it > 0L }
                    ?: (fallbackBaseTime - i * 1000L)
                studios.add(
                    StudioEntity(
                        id = id,
                        stashDbId = obj.optString("si").takeIf { it.isNotBlank() },
                        name = obj.optString("n", "Unknown Studio"),
                        imageUrl = img,
                        logoUrl = readUrl(obj.optString("lg", "")),
                        logoBgColor = obj.optString("lc").takeIf { it.isNotBlank() },
                        originalImageUrl = orig,
                        isJavStash = obj.optBoolean("j", false),
                        createdAt = createdAtVal
                    )
                )
            }
        }

        val links = mutableListOf<LinkEntity>()
        root.optJSONArray("l")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val gallery = readStringList(obj.optJSONArray("g")).mapNotNull { readUrl(it) }
                val origGalleryRaw = readStringList(obj.optJSONArray("og")).mapNotNull { readUrl(it) }
                val origGallery = if (origGalleryRaw.isNotEmpty()) origGalleryRaw else gallery
                links.add(
                    LinkEntity(
                        id = obj.optString("i").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                        stashDbId = obj.optString("si").takeIf { it.isNotBlank() },
                        title = obj.optString("t", "Imported Scene"),
                        urlHD = readAnyUri(obj.optString("uh")),
                        url4K = readAnyUri(obj.optString("u4")),
                        urlVR = readAnyUri(obj.optString("uv")),
                        magnet = readAnyUri(obj.optString("mh")),
                        magnet4K = readAnyUri(obj.optString("m4")),
                        magnetVR = readAnyUri(obj.optString("mv")),
                        torrentUrlHD = readAnyUri(obj.optString("th")),
                        torrentUrl4K = readAnyUri(obj.optString("t4")),
                        torrentUrlVR = readAnyUri(obj.optString("tv")),
                        torrentSiteName = obj.optString("ts").takeIf { it.isNotBlank() },
                        coverImage = readUrl(obj.optString("c", "")) ?: "",
                        coverOffset = obj.optDouble("co", 50.0).toFloat().coerceIn(0f, 100f),
                        aspectRatio = obj.optString("ar", "16:9").ifBlank { "16:9" },
                        galleryUrls = gallery,
                        originalGalleryUrls = origGallery,
                        qualityPreference = obj.optString("qp", "original").ifBlank { "original" },
                        galleryScraperUrl = readUrl(obj.optString("gs", "")),
                        actorIds = readStringList(obj.optJSONArray("a")),
                        studioIds = readStringList(obj.optJSONArray("s")),
                        assignedDate = if (obj.has("ad")) obj.optLong("ad") else null,
                        createdAt = obj.optLong("ca", fallbackBaseTime - i * 1000L)
                    )
                )
            }
        }

        val bookmarks = readStringList(root.optJSONArray("bm")).toSet()

        fun parseStashSceneArray(
            arr: JSONArray?,
            savedScenesForRef: List<StashScene> = emptyList()
        ): List<StashScene> {
            if (arr == null) return emptyList()
            val savedByLowerIdForRef = if (savedScenesForRef.isEmpty()) {
                emptyMap()
            } else {
                savedScenesForRef.associateBy { it.id.trim().lowercase(Locale.US) }
            }
            val list = mutableListOf<StashScene>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.has("ref") && savedScenesForRef.isNotEmpty()) {
                    val refIdx = obj.optInt("ref", -1)
                    val resolved = if (refIdx in savedScenesForRef.indices) {
                        savedScenesForRef[refIdx]
                    } else {
                        val refId = obj.optString("ref", "").trim().lowercase(Locale.US)
                        savedByLowerIdForRef[refId]
                    }
                    if (resolved != null) {
                        list.add(resolved)
                        continue
                    }
                }
                val rawId = obj.optString("i").trim()
                val title = obj.optString("t").trim()
                if (rawId.isEmpty() || title.isEmpty()) continue
                val src = obj.optString("src", "").trim().lowercase(Locale.US)
                val isJav = src == "jv" || obj.optBoolean("j", false)

                when (src) {
                    "sm" -> {
                        val fullSceneUrl = expandSexMexSlugToSceneUrl(rawId)
                        val perfs = mutableListOf<StashPerformer>()
                        obj.optJSONArray("p")?.let { pArr ->
                            for (j in 0 until pArr.length()) {
                                val pObj = pArr.optJSONObject(j)
                                val pName = pObj?.optString("n")?.trim()
                                    ?: pArr.optString(j, "").trim()
                                if (pName.isNotEmpty()) {
                                    val slug = pName.lowercase(Locale.US)
                                        .replace(Regex("[^a-z0-9]+"), "-")
                                        .trim('-')
                                    perfs.add(
                                        StashPerformer(
                                            id = pObj?.optString("i")?.takeIf { it.isNotBlank() }
                                                ?: "sexmex:${slug.ifBlank { pName.lowercase(Locale.US) }}",
                                            name = pName,
                                            gender = "FEMALE",
                                            imageUrl = null
                                        )
                                    )
                                }
                            }
                        }
                        list.add(
                            StashScene(
                                id = fullSceneUrl,
                                title = title,
                                date = obj.optString("dt").takeIf { it.isNotBlank() },
                                studioId = "sexmex",
                                studioName = "SexMex",
                                studioLogo = SexMexScraper.SEXMEX_LOGO_URL,
                                coverUrl = readUrl(obj.optString("c", "")),
                                femalePerformers = perfs,
                                allPerformers = perfs,
                                studioUrl = fullSceneUrl,
                                isJavStash = false
                            )
                        )
                    }

                    "ph" -> {
                        val vk = rawId.removePrefix("ph_").removePrefix("PH_")
                        val sceneId = "ph_$vk"
                        val videoUrl = "https://www.pornhub.com/view_video.php?viewkey=$vk"
                        val studioUrlVal = readAnyUri(obj.optString("su")) ?: videoUrl
                        val perfs = mutableListOf<StashPerformer>()
                        obj.optJSONArray("p")?.let { pArr ->
                            for (j in 0 until pArr.length()) {
                                val pObj = pArr.optJSONObject(j)
                                val pName = pObj?.optString("n")?.trim()
                                    ?: pArr.optString(j, "").trim()
                                if (pName.isNotEmpty()) {
                                    val profileUrl = pObj?.let { readAnyUri(it.optString("u")) }
                                    val perfId = if (!profileUrl.isNullOrBlank()) {
                                        PornhubScraper.buildActorProfilePerformerId(profileUrl)
                                    } else {
                                        pObj?.optString("i")?.takeIf { it.isNotBlank() }
                                            ?: "ph_performer_${pName.lowercase(Locale.US)}"
                                    }
                                    perfs.add(
                                        StashPerformer(
                                            id = perfId,
                                            name = pName,
                                            gender = "FEMALE",
                                            imageUrl = pObj?.let { readUrl(it.optString("im", "")) }
                                        )
                                    )
                                }
                            }
                        }
                        list.add(
                            StashScene(
                                id = sceneId,
                                title = title,
                                date = obj.optString("dt").takeIf { it.isNotBlank() },
                                studioId = "pornhub",
                                studioName = "PornHub",
                                studioLogo = PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL,
                                coverUrl = readUrl(obj.optString("c", "")),
                                femalePerformers = perfs,
                                allPerformers = perfs,
                                durationSeconds = obj.optInt("dur", -1).takeIf { it > 0 },
                                studioUrl = studioUrlVal,
                                sceneUrls = listOf(StashSceneLink(url = videoUrl, type = "PornHub")),
                                isJavStash = false
                            )
                        )
                    }

                    "xh" -> {
                        val vid = rawId.removePrefix("xh_").removePrefix("XH_")
                        val sceneId = "xh_$vid"
                        val videoUrl = readAnyUri(obj.optString("u"))
                            ?: readAnyUri(obj.optString("su"))
                            ?: "https://xhamster.com/videos/$vid"
                        val studioUrlVal = readAnyUri(obj.optString("su")) ?: videoUrl
                        val perfs = mutableListOf<StashPerformer>()
                        obj.optJSONArray("p")?.let { pArr ->
                            for (j in 0 until pArr.length()) {
                                val pObj = pArr.optJSONObject(j)
                                val pName = pObj?.optString("n")?.trim()
                                    ?: pArr.optString(j, "").trim()
                                if (pName.isNotEmpty()) {
                                    val profileUrl = pObj?.let { readAnyUri(it.optString("u")) }
                                    val perfId = if (!profileUrl.isNullOrBlank()) {
                                        XhamsterCatalogScraper.buildActorProfilePerformerId(profileUrl)
                                    } else {
                                        pObj?.optString("i")?.takeIf { it.isNotBlank() }
                                            ?: "xh_performer_${pName.lowercase(Locale.US)}"
                                    }
                                    perfs.add(
                                        StashPerformer(
                                            id = perfId,
                                            name = pName,
                                            gender = "FEMALE",
                                            imageUrl = pObj?.let { readUrl(it.optString("im", "")) }
                                        )
                                    )
                                }
                            }
                        }
                        list.add(
                            StashScene(
                                id = sceneId,
                                title = title,
                                date = obj.optString("dt").takeIf { it.isNotBlank() },
                                studioId = "xhamster",
                                studioName = "xHamster",
                                studioLogo = XhamsterCatalogScraper.XHAMSTER_LOGO_URL,
                                coverUrl = readUrl(obj.optString("c", "")),
                                femalePerformers = perfs,
                                allPerformers = perfs,
                                durationSeconds = obj.optInt("dur", -1).takeIf { it > 0 },
                                studioUrl = studioUrlVal,
                                sceneUrls = listOf(StashSceneLink(url = videoUrl, type = "xHamster")),
                                isJavStash = false
                            )
                        )
                    }

                    else -> {
                        val perfs = mutableListOf<StashPerformer>()
                        obj.optJSONArray("p")?.let { pArr ->
                            for (j in 0 until pArr.length()) {
                                val pObj = pArr.optJSONObject(j)
                                if (pObj != null) {
                                    val pName = pObj.optString("n").trim()
                                    if (pName.isNotEmpty()) {
                                        perfs.add(
                                            StashPerformer(
                                                id = pObj.optString("i"),
                                                name = pName,
                                                gender = pObj.optString("g", "FEMALE").ifBlank { "FEMALE" },
                                                imageUrl = readUrl(pObj.optString("im", "")),
                                                isJavStash = pObj.optBoolean("j", isJav)
                                            )
                                        )
                                    }
                                } else {
                                    val pName = pArr.optString(j, "").trim()
                                    if (pName.isNotEmpty()) {
                                        perfs.add(
                                            StashPerformer(
                                                id = "",
                                                name = pName,
                                                gender = "FEMALE",
                                                imageUrl = null,
                                                isJavStash = isJav
                                            )
                                        )
                                    }
                                }
                            }
                        }
                        val femalePerfs = perfs.filter {
                            !it.gender.equals("MALE", ignoreCase = true) &&
                                !it.gender.equals("TRANSGENDER_MALE", ignoreCase = true)
                        }
                        val studioUrlVal = readAnyUri(obj.optString("su"))
                        val parsedLinks = mutableListOf<StashSceneLink>()
                        obj.optJSONArray("su2")?.let { suArr ->
                            for (k in 0 until suArr.length()) {
                                val lObj = suArr.optJSONObject(k) ?: continue
                                val u = readAnyUri(lObj.optString("u")) ?: continue
                                parsedLinks.add(
                                    StashSceneLink(
                                        url = u,
                                        type = lObj.optString("tp", "Video").ifBlank { "Video" }
                                    )
                                )
                            }
                        }
                        val parsedTags = readStringList(obj.optJSONArray("tg"))
                        val parsedStudioId = obj.optString("si").takeIf { it.isNotBlank() }
                        val parsedStudioName = obj.optString("sn").takeIf { it.isNotBlank() }
                        val rawLogo = readUrl(obj.optString("sl", ""))
                        val resolvedLogo = rawLogo ?: when {
                            parsedStudioId.equals("sexmex", ignoreCase = true) -> SexMexScraper.SEXMEX_LOGO_URL
                            parsedStudioId.equals("pornhub", ignoreCase = true) -> PornhubScraper.PORNHUB_LANDSCAPE_LOGO_URL
                            parsedStudioId.equals("xhamster", ignoreCase = true) -> XhamsterCatalogScraper.XHAMSTER_LOGO_URL
                            else -> null
                        }
                        list.add(
                            StashScene(
                                id = rawId,
                                title = title,
                                rawTitle = obj.optString("rt").takeIf { it.isNotBlank() },
                                code = obj.optString("cd").takeIf { it.isNotBlank() },
                                details = obj.optString("det").takeIf { it.isNotBlank() },
                                date = obj.optString("dt").takeIf { it.isNotBlank() },
                                studioId = parsedStudioId,
                                studioName = parsedStudioName,
                                studioLogo = resolvedLogo,
                                parentStudioId = obj.optString("psi").takeIf { it.isNotBlank() },
                                parentStudioName = obj.optString("psn").takeIf { it.isNotBlank() },
                                coverUrl = readUrl(obj.optString("c", "")),
                                femalePerformers = femalePerfs,
                                allPerformers = perfs,
                                durationSeconds = obj.optInt("dur", -1).takeIf { it > 0 },
                                director = obj.optString("dir").takeIf { it.isNotBlank() },
                                studioUrl = studioUrlVal,
                                sceneUrls = parsedLinks,
                                tagNames = parsedTags,
                                isJavStash = isJav
                            )
                        )
                    }
                }
            }
            return list
        }

        val savedScenes = parseStashSceneArray(root.optJSONArray("sc"))
        val historyScenes = parseStashSceneArray(root.optJSONArray("hs"), savedScenes)

        fun parseCreatorArray(arr: JSONArray?): List<OnlyhavenCreator> {
            if (arr == null || arr.length() == 0) return emptyList()
            val list = ArrayList<OnlyhavenCreator>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("i").trim()
                val name = obj.optString("n").trim()
                if (id.isEmpty() && name.isEmpty()) continue
                val disp = obj.optString("dn").trim().ifEmpty { name }
                list.add(
                    OnlyhavenCreator(
                        id = id.ifEmpty { name },
                        name = name.ifEmpty { id },
                        displayName = disp,
                        service = obj.optString("sv", ""),
                        profileUrl = readUrl(obj.optString("pu", "")) ?: "",
                        avatarUrl = readUrl(obj.optString("av", "")) ?: "",
                        headerUrl = readUrl(obj.optString("hd", "")) ?: "",
                        postCount = obj.optInt("pc", 0),
                        videoCount = obj.optInt("vc", 0),
                        imageCount = obj.optInt("ic", 0),
                        savedAt = obj.optLong("sa", fallbackBaseTime - i * 1000L),
                        gender = obj.optString("g", "")
                    )
                )
            }
            return list
        }

        val rawOcCreators = parseCreatorArray(root.optJSONArray("oc"))
        val rawPcCreators = parseCreatorArray(root.optJSONArray("pc"))
        val rawPcrCreators = parseCreatorArray(root.optJSONArray("pcr"))
        val indexedCreators = rawOcCreators + rawPcCreators + rawPcrCreators

        val onlyhavenCreators = rawOcCreators
            .filterNot { com.example.network.PawchiveScraper.isPawchiveCreator(it) }
            .distinctBy { "${it.service.lowercase()}_${it.id.lowercase()}" }
        val pawchiveCreators = (rawPcCreators + rawOcCreators.filter {
            com.example.network.PawchiveScraper.isPawchiveCreator(it)
        }).distinctBy { "${it.service.lowercase()}_${it.id.lowercase()}" }

        fun decodeOnlyhavenMediaItem(
            mObj: JSONObject,
            inheritedPostId: String? = null,
            inheritedPublishedAt: Long? = null
        ): OnlyhavenMediaItem {
            val itemId = mObj.optString("i", "")
            val resolvedPostId = mObj.optString("pi", inheritedPostId ?: itemId).ifBlank { inheritedPostId ?: itemId }
            val resolvedPublishedAt = if (mObj.has("pa")) mObj.optLong("pa", 0L) else (inheritedPublishedAt ?: 0L)
            val durationMs = mObj.optLong("dur", -1L).takeIf { it > 0L }
            val sha = mObj.optString("sh", "")
            val kind = mObj.optString("k", "image").ifBlank { "image" }
            val mimeType = mObj.optString("mt", "image/jpeg").ifBlank { "image/jpeg" }
            val origFilename = mObj.optString("fn", "")
            val width = mObj.optInt("w", 0)
            val height = mObj.optInt("h", 0)
            val thumb = readUrl(mObj.optString("th", "")) ?: ""
            val origUrl = readUrl(mObj.optString("ou", "")) ?: ""
            val caption = mObj.optString("cap").takeIf { it.isNotBlank() }

            val baseItem = OnlyhavenMediaItem(
                id = itemId,
                sha256 = sha,
                kind = kind,
                mimeType = mimeType,
                originalFilename = origFilename,
                width = width,
                height = height,
                durationMs = durationMs,
                thumbnailUrl = thumb,
                originalUrl = origUrl,
                postCaption = caption,
                postId = resolvedPostId,
                publishedAt = resolvedPublishedAt,
                postAttachments = emptyList()
            )

            val attList = mutableListOf<OnlyhavenMediaItem>()
            mObj.optJSONArray("att")?.let { attArr ->
                val childPostId = resolvedPostId.ifBlank { itemId }
                for (j in 0 until attArr.length()) {
                    val childObj = attArr.optJSONObject(j)
                    if (childObj != null) {
                        attList.add(
                            decodeOnlyhavenMediaItem(
                                mObj = childObj,
                                inheritedPostId = childPostId,
                                inheritedPublishedAt = resolvedPublishedAt
                            )
                        )
                    } else if (attArr.optString(j, "") == "@") {
                        attList.add(baseItem)
                    }
                }
            }
            return if (attList.isEmpty()) baseItem else baseItem.copy(postAttachments = attList)
        }

        fun parseSavedPostArray(arr: JSONArray?): List<OnlyhavenSavedPost> {
            if (arr == null || arr.length() == 0) return emptyList()
            val list = ArrayList<OnlyhavenSavedPost>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val mObj = obj.optJSONObject("m") ?: continue
                val mediaItem = decodeOnlyhavenMediaItem(mObj)
                val refCreator = obj.optInt("cr", -1).takeIf { it in indexedCreators.indices }?.let {
                    indexedCreators[it]
                }
                val cId = obj.optString("ci", refCreator?.id.orEmpty()).ifBlank { refCreator?.id.orEmpty() }
                val cName = obj.optString("cn", refCreator?.name.orEmpty()).ifBlank { refCreator?.name.orEmpty() }
                val cDispDefault = refCreator?.displayName?.takeIf { it.isNotBlank() } ?: cName
                val cDisp = obj.optString("cd", cDispDefault).ifBlank { cDispDefault }
                val cService = obj.optString("cs", refCreator?.service.orEmpty()).ifBlank { refCreator?.service.orEmpty() }
                val cAvatar = readUrl(obj.optString("ca", ""))?.takeIf { it.isNotBlank() }
                    ?: refCreator?.avatarUrl.orEmpty()
                list.add(
                    OnlyhavenSavedPost(
                        id = obj.optString("i", mediaItem.id).ifBlank { mediaItem.id },
                        mediaItem = mediaItem,
                        creatorId = cId,
                        creatorName = cName,
                        creatorDisplayName = cDisp,
                        creatorService = cService,
                        creatorAvatarUrl = cAvatar,
                        savedAt = obj.optLong("sa", fallbackBaseTime - i * 1000L)
                    )
                )
            }
            return list
        }

        fun decodedPostKey(p: OnlyhavenSavedPost): String {
            val s = p.creatorService.trim().lowercase()
            val pid = p.mediaItem.postId.ifBlank { p.mediaItem.id.ifBlank { p.id } }.trim().lowercase()
            return if (s.isNotEmpty()) "${s}_$pid" else pid
        }

        val rawOpPosts = parseSavedPostArray(root.optJSONArray("op"))
        val rawPpPosts = parseSavedPostArray(root.optJSONArray("pp"))
        val onlyhavenPosts = rawOpPosts
            .filterNot { com.example.network.PawchiveScraper.isPawchiveSavedPost(it) }
            .distinctBy { decodedPostKey(it) }
        val pawchivePosts = (rawPpPosts + rawOpPosts.filter {
            com.example.network.PawchiveScraper.isPawchiveSavedPost(it)
        }).distinctBy { decodedPostKey(it) }

        val savedKanimeItems = mutableListOf<KanimeSavedItem>().apply {
            root.optJSONArray("ks")?.let { ksArr ->
                for (i in 0 until ksArr.length()) {
                    val obj = ksArr.optJSONObject(i) ?: continue
                    val rawId = obj.optString("i", "").trim()
                    val title = obj.optString("t", "").trim()
                    val posterUrl = readUrl(obj.optString("p", "")).orEmpty()
                    val episodeUrl = readUrl(obj.optString("e", "")).orEmpty()
                    if (rawId.isEmpty() && title.isEmpty() && episodeUrl.isEmpty()) continue
                    add(
                        KanimeSavedItem(
                            id = rawId.ifEmpty {
                                kstreamScraper.normalizeSeriesKey(rawId, title, episodeUrl)
                            },
                            title = title.ifEmpty { rawId },
                            posterUrl = posterUrl,
                            episodeUrl = episodeUrl,
                            savedAt = obj.optLong("sa", fallbackBaseTime - i * 1000L)
                        )
                    )
                }
            }
        }.distinctBy { kstreamScraper.normalizeSeriesKey(it.id, it.title, it.episodeUrl) }

        val savedManhwaItems = mutableListOf<ManhwaSavedItem>().apply {
            root.optJSONArray("ms")?.let { msArr ->
                for (i in 0 until msArr.length()) {
                    val obj = msArr.optJSONObject(i) ?: continue
                    val rawId = obj.optString("i", "").trim()
                    val title = obj.optString("t", "").trim()
                    val posterUrl = readUrl(obj.optString("p", "")).orEmpty()
                    val seriesUrl = readUrl(obj.optString("u", "")).orEmpty()
                    if (rawId.isEmpty() && title.isEmpty() && seriesUrl.isEmpty()) continue
                    add(
                        ManhwaSavedItem(
                            id = rawId.ifEmpty {
                                ManhwaReadScraper.normalizeSeriesKey(rawId, title, seriesUrl)
                            },
                            title = title.ifEmpty { rawId },
                            posterUrl = posterUrl,
                            seriesUrl = seriesUrl,
                            latestChapter = obj.optString("lc", "").trim(),
                            rating = obj.optString("rt", "").trim(),
                            savedAt = obj.optLong("sa", fallbackBaseTime - i * 1000L)
                        )
                    )
                }
            }
        }.distinctBy { ManhwaReadScraper.normalizeSeriesKey(it.id, it.title, it.seriesUrl) }

        val restoredSettings: SettingsEntity? = root.optJSONObject("st")?.let { stObj ->
            val base = baseSettings ?: SettingsEntity()
            base.copy(
                currentTheme = stObj.optString("th", base.currentTheme).ifBlank { base.currentTheme },
                accentColorHex = stObj.optString("ac", base.accentColorHex).ifBlank { base.accentColorHex },
                iconStyle = stObj.optString("ic", base.iconStyle).ifBlank { base.iconStyle },
                enableSubtitleCat = if (stObj.has("sc")) stObj.optBoolean("sc", base.enableSubtitleCat) else base.enableSubtitleCat,
                preferredCaptionLang = stObj.optString("pl", base.preferredCaptionLang).ifBlank { base.preferredCaptionLang },
                enableAiCaptionFallback = if (stObj.has("af")) stObj.optBoolean("af", base.enableAiCaptionFallback) else base.enableAiCaptionFallback,
                translateDescriptions = if (stObj.has("td")) stObj.optBoolean("td", base.translateDescriptions) else base.translateDescriptions,
                descriptionTargetLang = stObj.optString("dl", base.descriptionTargetLang).ifBlank { base.descriptionTargetLang },
                manhwaTranslationTargetLang = stObj.optString("mtl", base.manhwaTranslationTargetLang).ifBlank { base.manhwaTranslationTargetLang },
                manhwaTranslationProvider = stObj.optString("mtp", base.manhwaTranslationProvider).ifBlank { base.manhwaTranslationProvider },
                hideUpcomingJavScenes = if (stObj.has("hu")) stObj.optBoolean("hu", base.hideUpcomingJavScenes) else base.hideUpcomingJavScenes,
                highQualityJavPhotoset = if (stObj.has("hqjp")) stObj.optBoolean("hqjp", base.highQualityJavPhotoset) else base.highQualityJavPhotoset,
                adaptiveCoverAspectRatio = if (stObj.has("ar")) stObj.optBoolean("ar", base.adaptiveCoverAspectRatio) else base.adaptiveCoverAspectRatio,
                showManagementCards = if (stObj.has("mc")) stObj.optBoolean("mc", base.showManagementCards) else base.showManagementCards,
                enableVideoPlayerGestures = if (stObj.has("vg")) stObj.optBoolean("vg", base.enableVideoPlayerGestures) else base.enableVideoPlayerGestures,
                lockInlinePlayerPortrait = if (stObj.has("lp")) stObj.optBoolean("lp", base.lockInlinePlayerPortrait) else base.lockInlinePlayerPortrait,
                debridOrder = stObj.optString("do", base.debridOrder).ifBlank { base.debridOrder },
                enableStudioFilter = if (stObj.has("sf")) stObj.optBoolean("sf", base.enableStudioFilter) else base.enableStudioFilter,
                blockMalePerformers = if (stObj.has("bm")) stObj.optBoolean("bm", base.blockMalePerformers) else base.blockMalePerformers,
                hideStashCompilations = if (stObj.has("hsc")) stObj.optBoolean("hsc", base.hideStashCompilations) else base.hideStashCompilations,
                blockedStudioNames = if (stObj.has("bsn")) readStringList(stObj.optJSONArray("bsn")) else base.blockedStudioNames,
                blockedStudioIds = if (stObj.has("bsi")) readStringList(stObj.optJSONArray("bsi")) else base.blockedStudioIds,
                navBarHeightDp = stObj.optInt("nh", base.navBarHeightDp),
                navBarTransparency = stObj.optDouble("nt", base.navBarTransparency.toDouble()).toFloat(),
                navBarBlurDp = stObj.optInt("nb", base.navBarBlurDp),
                navBarActiveTabBlurDp = stObj.optInt("nab", base.navBarActiveTabBlurDp),
                navBarActiveTabIntensity = stObj.optDouble("nai", base.navBarActiveTabIntensity.toDouble()).toFloat(),
                catalogOrder = if (stObj.has("co")) readStringList(stObj.optJSONArray("co")) else base.catalogOrder,
                disabledCatalogIds = if (stObj.has("dc")) readStringList(stObj.optJSONArray("dc")) else base.disabledCatalogIds,
                logoOnLandscape = if (stObj.has("ll")) stObj.optBoolean("ll", base.logoOnLandscape) else base.logoOnLandscape,
                javstashLogoOnLandscape = if (stObj.has("jll")) stObj.optBoolean("jll", base.javstashLogoOnLandscape) else base.javstashLogoOnLandscape,
                logoOnDetails = if (stObj.has("lod")) stObj.optBoolean("lod", base.logoOnDetails) else base.logoOnDetails,
                blurCovers = if (stObj.has("bc")) stObj.optBoolean("bc", base.blurCovers) else base.blurCovers,
                defaultAspectRatio = stObj.optString("dar", base.defaultAspectRatio).ifBlank { base.defaultAspectRatio },
                transitionStyle = if (stObj.has("ts")) stObj.optInt("ts", base.transitionStyle) else base.transitionStyle,
                studioLogoConfigsJson = if (stObj.has("slc")) {
                    stObj.optString("slc", "{}").trim().ifBlank { "{}" }
                } else {
                    base.studioLogoConfigsJson
                },
                cardDepthConfigJson = stObj.optString("cdc", base.cardDepthConfigJson).ifBlank { base.cardDepthConfigJson },
                edgeEffectEnabled = if (stObj.has("ee")) stObj.optBoolean("ee", base.edgeEffectEnabled) else base.edgeEffectEnabled,
                showKanimeCatalogIcons = if (stObj.has("kci")) stObj.optBoolean("kci", base.showKanimeCatalogIcons) else base.showKanimeCatalogIcons,
                showSavedPerformerHeartBadge = if (stObj.has("sphb")) stObj.optBoolean("sphb", base.showSavedPerformerHeartBadge) else base.showSavedPerformerHeartBadge,
                animationDurationMs = if (stObj.has("adm")) stObj.optInt("adm", base.animationDurationMs).coerceIn(100, 700) else base.animationDurationMs,
                showHeaderIconCircles = if (stObj.has("hic")) stObj.optBoolean("hic", base.showHeaderIconCircles) else base.showHeaderIconCircles,
                hideHomeCatalogSortLabels = if (stObj.has("hhsl")) stObj.optBoolean("hhsl", base.hideHomeCatalogSortLabels) else base.hideHomeCatalogSortLabels,
                customCatalogNamesJson = if (stObj.has("ccn")) {
                    stObj.optString("ccn", "{}").trim().ifBlank { "{}" }
                } else {
                    base.customCatalogNamesJson
                },
                betaTestPrivacy = if (stObj.has("bp")) stObj.optBoolean("bp", base.betaTestPrivacy) else base.betaTestPrivacy,
                torboxApiKey = stObj.optString("tk", base.torboxApiKey).ifBlank { base.torboxApiKey },
                realDebridApiKey = stObj.optString("rk", base.realDebridApiKey).ifBlank { base.realDebridApiKey },
                stashDbApiKey = stObj.optString("sk", base.stashDbApiKey).ifBlank { base.stashDbApiKey },
                javstashApiKey = stObj.optString("jk", base.javstashApiKey).ifBlank { base.javstashApiKey },
                geminiApiKey = stObj.optString("gk", base.geminiApiKey).ifBlank { base.geminiApiKey }
            )
        }

        val restoredUiPrefs: VaultUiPreferences? = root.optJSONObject("upf")?.let { upfObj ->
            val defUi = VaultUiPreferences()
            val pesMap = mutableMapOf<String, String>()
            upfObj.optJSONObject("pes")?.let { pesObj ->
                val keys = pesObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = pesObj.optString(k, "").trim()
                    if (k.isNotBlank() && v.isNotBlank()) {
                        pesMap[k] = v
                    }
                }
            }
            val phcList = mutableListOf<CustomPornhubCatalogue>()
            upfObj.optJSONArray("phc")?.let { phcArr ->
                for (i in 0 until phcArr.length()) {
                    val cObj = phcArr.optJSONObject(i) ?: continue
                    val modelName = cObj.optString("n", "").trim()
                    if (modelName.isBlank()) continue
                    val profileUrl = expandUrlToken(cObj.optString("u", ""), prefixes).orEmpty()
                    val catId = cObj.optString("id", "").trim()
                        .ifBlank { com.example.network.PornhubScraper.buildCustomCatalogueId(modelName, profileUrl) }
                    phcList.add(
                        CustomPornhubCatalogue(
                            id = catId,
                            modelName = modelName,
                            profileUrl = profileUrl,
                            avatarUrl = expandUrlToken(cObj.optString("a", ""), prefixes).orEmpty(),
                            badgeType = cObj.optString("b", "Pornstar").ifBlank { "Pornstar" },
                            addedAt = cObj.optLong("ts", System.currentTimeMillis())
                        )
                    )
                }
            }
            val xhcList = mutableListOf<CustomXhamsterCatalogue>()
            upfObj.optJSONArray("xhc")?.let { xhcArr ->
                for (i in 0 until xhcArr.length()) {
                    val cObj = xhcArr.optJSONObject(i) ?: continue
                    val modelName = cObj.optString("n", "").trim()
                    if (modelName.isBlank()) continue
                    val profileUrl = expandUrlToken(cObj.optString("u", ""), prefixes).orEmpty()
                    val catId = cObj.optString("id", "").trim()
                        .ifBlank { com.example.network.XhamsterCatalogScraper.buildCustomCatalogueId(modelName, profileUrl) }
                    xhcList.add(
                        CustomXhamsterCatalogue(
                            id = catId,
                            modelName = modelName,
                            profileUrl = profileUrl,
                            avatarUrl = expandUrlToken(cObj.optString("a", ""), prefixes).orEmpty(),
                            badgeType = cObj.optString("b", "Pornstar").ifBlank { "Pornstar" },
                            addedAt = cObj.optLong("ts", System.currentTimeMillis())
                        )
                    )
                }
            }
            val deletedCatalogIdsSet = readStringList(upfObj.optJSONArray("dci")).toSet()
            fun readStringMap(obj: JSONObject?): Map<String, String> {
                if (obj == null) return emptyMap()
                val map = LinkedHashMap<String, String>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "").trim()
                    if (k.isNotBlank() && v.isNotBlank()) map[k] = v
                }
                return map
            }
            VaultUiPreferences(
                javHideCompilations = upfObj.optBoolean("jhc", defUi.javHideCompilations),
                javHideVr = upfObj.optBoolean("jhv", defUi.javHideVr),
                actorManagementSort = upfObj.optString("ams", defUi.actorManagementSort).ifBlank { defUi.actorManagementSort },
                actorManagementJavOnly = upfObj.optBoolean("amj", defUi.actorManagementJavOnly),
                studioManagementSort = upfObj.optString("sms", defUi.studioManagementSort).ifBlank { defUi.studioManagementSort },
                actorSceneSortMode = upfObj.optString("ass", defUi.actorSceneSortMode).ifBlank { defUi.actorSceneSortMode },
                studioSceneSortMode = upfObj.optString("sss", defUi.studioSceneSortMode).ifBlank { defUi.studioSceneSortMode },
                perEntitySceneSortModes = pesMap,
                vaultSortMode = upfObj.optString("vsm", defUi.vaultSortMode).ifBlank { defUi.vaultSortMode },
                bookmarksSortMode = upfObj.optString("bsm", defUi.bookmarksSortMode).ifBlank { defUi.bookmarksSortMode },
                savedCreatorsSortOption = upfObj.optString("scs", defUi.savedCreatorsSortOption).ifBlank { defUi.savedCreatorsSortOption },
                pawchiveSavedSortOption = upfObj.optString("pss", defUi.pawchiveSavedSortOption).ifBlank { defUi.pawchiveSavedSortOption },
                kanimeSavedSortOption = upfObj.optString("kss", defUi.kanimeSavedSortOption).ifBlank { defUi.kanimeSavedSortOption },
                manhwaSavedSortOption = upfObj.optString("mss", defUi.manhwaSavedSortOption).ifBlank { defUi.manhwaSavedSortOption },
                customPornhubCatalogues = phcList.distinctBy { it.id.lowercase() },
                customXhamsterCatalogues = xhcList.distinctBy { it.id.lowercase() },
                deletedCatalogIds = deletedCatalogIdsSet,
                perPornhubProfileSortModes = readStringMap(upfObj.optJSONObject("pps")),
                perXhamsterProfileSortModes = readStringMap(upfObj.optJSONObject("xps")),
                perXhamsterProfileQualityFilters = readStringMap(upfObj.optJSONObject("xpq"))
            )
        }

        return DecodedBackupData(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = bookmarks,
            savedCatalogScenes = savedScenes,
            historyScenes = historyScenes,
            savedOnlyhavenCreators = onlyhavenCreators,
            savedOnlyhavenPosts = onlyhavenPosts,
            savedPawchiveCreators = pawchiveCreators,
            savedPawchivePosts = pawchivePosts,
            savedKanimeItems = savedKanimeItems,
            savedManhwaItems = savedManhwaItems,
            settings = restoredSettings,
            uiPrefs = restoredUiPrefs
        )
    }

    private fun parseLegacyV1(root: JSONObject): DecodedBackupData {
        val fallbackBaseTime = System.currentTimeMillis()
        val actors = mutableListOf<ActorEntity>()
        root.optJSONArray("actors")?.let { actorsArr ->
            for (i in 0 until actorsArr.length()) {
                val obj = actorsArr.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val stashDbId = if (obj.isNull("stashDbId")) null else obj.optString("stashDbId").takeIf { it.isNotBlank() }
                val name = obj.optString("name", "Unknown Actor")
                val imageUrl = sanitizeExternalUrl(obj.optString("imageUrl", "")) ?: ""
                val origRaw = if (obj.isNull("originalImageUrl")) null else obj.optString("originalImageUrl")
                val originalImageUrl = sanitizeExternalUrl(origRaw)
                val createdAtVal = obj.optLong("createdAt", -1L).takeIf { it > 0L }
                    ?: (fallbackBaseTime - i * 1000L)
                actors.add(
                    ActorEntity(
                        id = id,
                        stashDbId = stashDbId,
                        name = name,
                        imageUrl = imageUrl,
                        originalImageUrl = originalImageUrl,
                        imagePositionX = obj.optDouble("imagePositionX", 50.0).toFloat().coerceIn(0f, 100f),
                        imagePositionY = obj.optDouble("imagePositionY", 0.0).toFloat().coerceIn(0f, 100f),
                        imageZoom = obj.optDouble("imageZoom", 1.0).toFloat().coerceIn(1.0f, 3.0f),
                        createdAt = createdAtVal
                    )
                )
            }
        }

        val studios = mutableListOf<StudioEntity>()
        root.optJSONArray("studios")?.let { studiosArr ->
            for (i in 0 until studiosArr.length()) {
                val obj = studiosArr.optJSONObject(i) ?: continue
                val id = obj.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val stashDbId = if (obj.isNull("stashDbId")) null else obj.optString("stashDbId").takeIf { it.isNotBlank() }
                val name = obj.optString("name", "Unknown Studio")
                val logoUrl = if (obj.isNull("logoUrl")) null else sanitizeExternalUrl(obj.optString("logoUrl"))
                val logoBgColor = if (obj.isNull("logoBgColor")) null else obj.optString("logoBgColor").takeIf { it.isNotBlank() }
                val imageUrl = if (obj.isNull("imageUrl")) null else sanitizeExternalUrl(obj.optString("imageUrl"))
                val originalImageUrl = if (obj.isNull("originalImageUrl")) null else sanitizeExternalUrl(obj.optString("originalImageUrl"))
                val createdAtVal = obj.optLong("createdAt", -1L).takeIf { it > 0L }
                    ?: (fallbackBaseTime - i * 1000L)
                studios.add(
                    StudioEntity(
                        id = id,
                        stashDbId = stashDbId,
                        name = name,
                        logoUrl = logoUrl,
                        logoBgColor = logoBgColor,
                        imageUrl = imageUrl,
                        originalImageUrl = originalImageUrl,
                        createdAt = createdAtVal
                    )
                )
            }
        }

        val links = mutableListOf<LinkEntity>()
        root.optJSONArray("links")?.let { linksArr ->
            for (i in 0 until linksArr.length()) {
                val obj = linksArr.optJSONObject(i) ?: continue
                val gallery = readStringList(obj.optJSONArray("galleryUrls")).mapNotNull { sanitizeExternalUrl(it) }
                val origGallery = readStringList(obj.optJSONArray("originalGalleryUrls")).mapNotNull { sanitizeExternalUrl(it) }
                links.add(
                    LinkEntity(
                        id = obj.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                        stashDbId = if (obj.isNull("stashDbId")) null else obj.optString("stashDbId").takeIf { it.isNotBlank() },
                        title = obj.optString("title", "Imported Scene"),
                        coverImage = sanitizeExternalUrl(obj.optString("coverImage", "")) ?: "",
                        coverOffset = obj.optDouble("coverOffset", 50.0).toFloat().coerceIn(0f, 100f),
                        urlHD = if (obj.isNull("urlHD")) null else obj.optString("urlHD").takeIf { it.isNotBlank() },
                        url4K = if (obj.isNull("url4K")) null else obj.optString("url4K").takeIf { it.isNotBlank() },
                        urlVR = if (obj.isNull("urlVR")) null else obj.optString("urlVR").takeIf { it.isNotBlank() },
                        magnet = if (obj.isNull("magnet")) null else obj.optString("magnet").takeIf { it.isNotBlank() },
                        magnet4K = if (obj.isNull("magnet4K")) null else obj.optString("magnet4K").takeIf { it.isNotBlank() },
                        magnetVR = if (obj.isNull("magnetVR")) null else obj.optString("magnetVR").takeIf { it.isNotBlank() },
                        torrentUrlHD = if (obj.isNull("torrentUrlHD")) null else obj.optString("torrentUrlHD").takeIf { it.isNotBlank() },
                        torrentUrl4K = if (obj.isNull("torrentUrl4K")) null else obj.optString("torrentUrl4K").takeIf { it.isNotBlank() },
                        torrentUrlVR = if (obj.isNull("torrentUrlVR")) null else obj.optString("torrentUrlVR").takeIf { it.isNotBlank() },
                        torrentSiteName = if (obj.isNull("torrentSiteName")) null else obj.optString("torrentSiteName").takeIf { it.isNotBlank() },
                        aspectRatio = obj.optString("aspectRatio", "16:9").ifBlank { "16:9" },
                        galleryUrls = gallery,
                        originalGalleryUrls = origGallery,
                        assignedDate = if (obj.isNull("assignedDate")) null else obj.optLong("assignedDate"),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        actorIds = readStringList(obj.optJSONArray("actorIds")),
                        studioIds = readStringList(obj.optJSONArray("studioIds"))
                    )
                )
            }
        }

        val bookmarks = readStringList(root.optJSONArray("bookmarkedIds")).toSet()

        return DecodedBackupData(
            links = links,
            actors = actors,
            studios = studios,
            bookmarkedIds = bookmarks,
            savedCatalogScenes = emptyList(),
            settings = null
        )
    }

    private fun readStringList(arr: JSONArray?): List<String> {
        if (arr == null || arr.length() == 0) return emptyList()
        val list = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i, "").trim()
            if (s.isNotEmpty()) list.add(s)
        }
        return list
    }

    fun formatByteSize(bytes: Int): String = formatByteSize(bytes.toLong().coerceAtLeast(0L))

    fun formatByteSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f KB", safe / 1024.0)
            else -> String.format(java.util.Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
        }
    }
}
