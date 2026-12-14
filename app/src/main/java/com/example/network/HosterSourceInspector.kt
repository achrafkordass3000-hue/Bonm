package com.example.network

import android.util.Log
import com.example.network.torrent.MagnetParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.jsoup.Jsoup
import java.security.MessageDigest
import java.util.Locale

/**
 * Unified lightweight source & album inspector for all supported stream hosters
 * (Pixeldrain, Bunkr, Gofile, Filester, CyberFile, PornHub, xHamster, Eporner, PornTrex, Direct).
 *
 * CRITICAL GUARANTEE:
 * This inspector ONLY gathers lightweight metadata (hoster identity, online availability,
 * filename, file size, and multi-clip album inventory). It NEVER mints or caches temporary
 * signed CDN download links upfront — those are extracted Just-In-Time inside
 * SequentialDownloadEngine right when each queued item reaches the front of the FIFO queue.
 */
object HosterSourceInspector {

    private const val TAG = "HosterSourceInspector"
    private const val PROBE_TIMEOUT_MS = 12_000L

    private val SIZE_REGEX = Regex("""(\d+(?:\.\d+)?)\s*(TB|GB|MB|KB|B)\b""", RegexOption.IGNORE_CASE)

    enum class SupportedHoster(val displayName: String) {
        PIXELDRAIN("Pixeldrain"),
        BUNKR("Bunkr"),
        GOFILE("Gofile"),
        FILESTER("Filester"),
        CYBERFILE("CyberFile"),
        PORNHUB("PornHub"),
        XHAMSTER("xHamster"),
        EPORNER("Eporner"),
        PORNTREX("PornTrex"),
        DEBRID_HOSTER("Debrid Hoster"),
        DIRECT("Direct")
    }

    data class InspectedClip(
        val index: Int,
        val title: String,
        val durableUri: String,
        val sizeBytes: Long?,
        val hosterName: String
    )

    data class InspectedSource(
        val hoster: SupportedHoster,
        val canonicalDurableUri: String,
        val isOnline: Boolean,
        val filenameHint: String? = null,
        val estimatedSizeBytes: Long? = null,
        val albumTitle: String? = null,
        val clips: List<InspectedClip> = emptyList(),
        val statusNote: String? = null
    ) {
        val isAlbum: Boolean get() = clips.size > 1
    }

    fun detectHoster(url: String?): SupportedHoster {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty()) return SupportedHoster.DIRECT
        return when {
            PixeldrainScraper.isPixeldrainUrl(trimmed) -> SupportedHoster.PIXELDRAIN
            BunkrScraper.isBunkrUrl(trimmed) -> SupportedHoster.BUNKR
            GofileScraper.isGofileUrl(trimmed) -> SupportedHoster.GOFILE
            FilesterScraper.isFilesterUrl(trimmed) -> SupportedHoster.FILESTER
            CyberFileScraper.isCyberfileUrl(trimmed) -> SupportedHoster.CYBERFILE
            VideoResolvers.isPornhubUrl(trimmed) -> SupportedHoster.PORNHUB
            XhamsterScraper.isXhamsterUrl(trimmed) -> SupportedHoster.XHAMSTER
            EpornerScraper.isEpornerUrl(trimmed) -> SupportedHoster.EPORNER
            PorntrexScraper.isPorntrexUrl(trimmed) -> SupportedHoster.PORNTREX
            VideoResolvers.isHosterUrl(trimmed) -> SupportedHoster.DEBRID_HOSTER
            else -> SupportedHoster.DIRECT
        }
    }

    fun isSupportedStreamHoster(url: String?): Boolean {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty() || MagnetParser.parseHash(trimmed) != null) return false
        return detectHoster(trimmed) != SupportedHoster.DIRECT
    }

    fun detectHosterLabel(url: String?): String? {
        val trimmed = url?.trim().orEmpty()
        if (trimmed.isEmpty() || MagnetParser.parseHash(trimmed) != null) return null
        val hoster = detectHoster(trimmed)
        return if (hoster == SupportedHoster.DIRECT) {
            runCatching {
                val host = java.net.URI(trimmed).host?.removePrefix("www.").orEmpty()
                if (host.isNotBlank()) "Direct" else null
            }.getOrNull()
        } else {
            hoster.displayName
        }
    }

    /**
     * Deterministic per-clip composite sceneId so multi-clip albums enqueue side-by-side
     * without overwriting each other and preserve duplicate detection across sheet openings.
     */
    fun buildCompositeClipSceneId(parentSceneId: String, durableClipUri: String): String {
        val normalized = durableClipUri.trim().lowercase(Locale.US)
        val digest = MessageDigest.getInstance("SHA-1").digest(normalized.toByteArray(Charsets.UTF_8))
        val shortHex = digest.take(5).joinToString("") { "%02x".format(it) }
        return "${parentSceneId}::clip_$shortHex"
    }

    /**
     * Runs a fast, metadata-only probe on any supported stream hoster or direct URL.
     * Never mints or downloads media streams.
     */
    suspend fun inspectSource(rawUrl: String): InspectedSource = withContext(Dispatchers.IO) {
        val trimmed = rawUrl.trim()
        val hoster = detectHoster(trimmed)

        val inspected = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            runCatching {
                when (hoster) {
                    SupportedHoster.PIXELDRAIN -> inspectPixeldrain(trimmed)
                    SupportedHoster.BUNKR -> inspectBunkr(trimmed)
                    SupportedHoster.GOFILE -> inspectGofile(trimmed)
                    SupportedHoster.FILESTER -> inspectFilester(trimmed)
                    SupportedHoster.CYBERFILE -> inspectCyberFile(trimmed)
                    SupportedHoster.PORNHUB,
                    SupportedHoster.XHAMSTER,
                    SupportedHoster.EPORNER,
                    SupportedHoster.PORNTREX -> InspectedSource(
                        hoster = hoster,
                        canonicalDurableUri = trimmed,
                        isOnline = true,
                        statusNote = "Fresh stream extracted on turn"
                    )
                    SupportedHoster.DEBRID_HOSTER -> InspectedSource(
                        hoster = hoster,
                        canonicalDurableUri = trimmed,
                        isOnline = true,
                        statusNote = "Unrestricted via Debrid on turn"
                    )
                    SupportedHoster.DIRECT -> inspectDirectUrl(trimmed)
                }
            }.onFailure { err ->
                Log.w(TAG, "Lightweight probe failed for ${hoster.displayName} ($trimmed): ${err.message}")
            }.getOrNull()
        }

        inspected ?: InspectedSource(
            hoster = hoster,
            canonicalDurableUri = trimmed,
            isOnline = true,
            statusNote = "Source will be extracted on turn"
        )
    }

    private suspend fun inspectPixeldrain(url: String): InspectedSource {
        val listId = PixeldrainScraper.parseListId(url)
        if (!listId.isNullOrBlank()) {
            val (albumTitle, items) = PixeldrainScraper.inspectList(listId)
            if (items.isEmpty()) {
                return InspectedSource(
                    hoster = SupportedHoster.PIXELDRAIN,
                    canonicalDurableUri = url,
                    isOnline = false,
                    albumTitle = albumTitle,
                    statusNote = "No video files found in Pixeldrain list"
                )
            }
            if (items.size == 1) {
                val single = items.first()
                return InspectedSource(
                    hoster = SupportedHoster.PIXELDRAIN,
                    canonicalDurableUri = "https://pixeldrain.com/u/${single.fileId}",
                    isOnline = single.isAvailable,
                    filenameHint = single.name,
                    estimatedSizeBytes = single.sizeBytes
                )
            }
            val clips = items.mapIndexed { idx, info ->
                InspectedClip(
                    index = idx + 1,
                    title = cleanClipTitle(info.name, idx + 1),
                    durableUri = "https://pixeldrain.com/u/${info.fileId}",
                    sizeBytes = info.sizeBytes,
                    hosterName = SupportedHoster.PIXELDRAIN.displayName
                )
            }
            return InspectedSource(
                hoster = SupportedHoster.PIXELDRAIN,
                canonicalDurableUri = url,
                isOnline = true,
                albumTitle = albumTitle,
                estimatedSizeBytes = clips.mapNotNull { it.sizeBytes }.takeIf { it.isNotEmpty() }?.sum(),
                clips = clips
            )
        }

        val fileId = PixeldrainScraper.parseFileId(url)
        if (!fileId.isNullOrBlank()) {
            val info = PixeldrainScraper.inspectFileInfo(fileId)
            val canonicalUri = "https://pixeldrain.com/u/$fileId"
            return if (info != null) {
                InspectedSource(
                    hoster = SupportedHoster.PIXELDRAIN,
                    canonicalDurableUri = canonicalUri,
                    isOnline = info.isAvailable,
                    filenameHint = info.name,
                    estimatedSizeBytes = info.sizeBytes
                )
            } else {
                InspectedSource(
                    hoster = SupportedHoster.PIXELDRAIN,
                    canonicalDurableUri = canonicalUri,
                    isOnline = true
                )
            }
        }

        return InspectedSource(
            hoster = SupportedHoster.PIXELDRAIN,
            canonicalDurableUri = url,
            isOnline = true
        )
    }

    private suspend fun inspectBunkr(url: String): InspectedSource {
        if (BunkrScraper.isAlbumUrl(url)) {
            val (albumTitle, items) = BunkrScraper.inspectAlbum(url)
            if (items.isEmpty()) {
                return InspectedSource(
                    hoster = SupportedHoster.BUNKR,
                    canonicalDurableUri = url,
                    isOnline = false,
                    albumTitle = albumTitle,
                    statusNote = "No video clips found in Bunkr album"
                )
            }
            if (items.size == 1) {
                val single = items.first()
                return InspectedSource(
                    hoster = SupportedHoster.BUNKR,
                    canonicalDurableUri = single.pageUrl,
                    isOnline = true,
                    filenameHint = single.title,
                    estimatedSizeBytes = single.sizeBytes
                )
            }
            val clips = items.mapIndexed { idx, clip ->
                InspectedClip(
                    index = idx + 1,
                    title = cleanClipTitle(clip.title, idx + 1),
                    durableUri = clip.pageUrl,
                    sizeBytes = clip.sizeBytes,
                    hosterName = SupportedHoster.BUNKR.displayName
                )
            }
            return InspectedSource(
                hoster = SupportedHoster.BUNKR,
                canonicalDurableUri = url,
                isOnline = true,
                albumTitle = albumTitle,
                estimatedSizeBytes = clips.mapNotNull { it.sizeBytes }.takeIf { it.isNotEmpty() }?.sum(),
                clips = clips
            )
        }

        val singleInfo = BunkrScraper.inspectSingleClip(url)
        return if (singleInfo != null) {
            InspectedSource(
                hoster = SupportedHoster.BUNKR,
                canonicalDurableUri = url,
                isOnline = true,
                filenameHint = singleInfo.title,
                estimatedSizeBytes = singleInfo.sizeBytes
            )
        } else {
            InspectedSource(
                hoster = SupportedHoster.BUNKR,
                canonicalDurableUri = url,
                isOnline = false,
                statusNote = "Bunkr file unavailable or removed"
            )
        }
    }

    private suspend fun inspectGofile(url: String): InspectedSource {
        if (url.contains("gofile.io/download/web/", ignoreCase = true)) {
            return InspectedSource(
                hoster = SupportedHoster.GOFILE,
                canonicalDurableUri = url,
                isOnline = true
            )
        }
        val inspection = GofileScraper.inspectContent(url)
        if (inspection.items.isEmpty()) {
            return InspectedSource(
                hoster = SupportedHoster.GOFILE,
                canonicalDurableUri = url,
                isOnline = false,
                albumTitle = inspection.title,
                statusNote = "No video files found in Gofile folder"
            )
        }
        if (inspection.items.size == 1) {
            val single = inspection.items.first()
            return InspectedSource(
                hoster = SupportedHoster.GOFILE,
                canonicalDurableUri = GofileScraper.buildClipDurableUri(
                    contentId = inspection.contentId,
                    fileId = single.fileId,
                    nameHint = single.name
                ),
                isOnline = true,
                filenameHint = single.name,
                estimatedSizeBytes = single.sizeBytes
            )
        }
        val clips = inspection.items.mapIndexed { idx, file ->
            InspectedClip(
                index = idx + 1,
                title = cleanClipTitle(file.name, idx + 1),
                durableUri = GofileScraper.buildClipDurableUri(
                    contentId = inspection.contentId,
                    fileId = file.fileId,
                    nameHint = file.name
                ),
                sizeBytes = file.sizeBytes,
                hosterName = SupportedHoster.GOFILE.displayName
            )
        }
        return InspectedSource(
            hoster = SupportedHoster.GOFILE,
            canonicalDurableUri = url,
            isOnline = true,
            albumTitle = inspection.title,
            estimatedSizeBytes = clips.mapNotNull { it.sizeBytes }.takeIf { it.isNotEmpty() }?.sum(),
            clips = clips
        )
    }

    private suspend fun inspectFilester(url: String): InspectedSource {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()

        return NetworkClient.okHttpClient.newCall(req).await().use { res ->
            val html = res.body?.string().orEmpty()
            val ok = res.code in 200..299 && html.isNotBlank() &&
                !html.contains("File not found", ignoreCase = true)
            if (!ok) {
                InspectedSource(
                    hoster = SupportedHoster.FILESTER,
                    canonicalDurableUri = url,
                    isOnline = false,
                    statusNote = "Filester link unavailable (HTTP ${res.code})"
                )
            } else {
                val doc = Jsoup.parse(html, url)
                val title = doc.selectFirst("h1, meta[property=og:title]")?.let {
                    if (it.tagName() == "meta") it.attr("content") else it.text()
                }?.trim()?.takeIf { it.isNotBlank() }
                    ?: doc.title().replace(Regex("(?i)\\s*[-|•]\\s*filester.*$"), "").trim().takeIf { it.isNotBlank() }
                val sizeBytes = parseHumanSizeBytes(doc.body()?.text()?.take(1800))
                InspectedSource(
                    hoster = SupportedHoster.FILESTER,
                    canonicalDurableUri = url,
                    isOnline = true,
                    filenameHint = title,
                    estimatedSizeBytes = sizeBytes
                )
            }
        }
    }

    private suspend fun inspectCyberFile(url: String): InspectedSource {
        val code = CyberFileScraper.parseCode(url)
        val pageUrl = if (!code.isNullOrBlank()) "https://cyberfile.me/$code" else url
        val req = Request.Builder()
            .url(pageUrl)
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()

        return NetworkClient.apiClient.newCall(req).await().use { res ->
            val html = res.body?.string().orEmpty()
            val ok = res.code in 200..299 && html.isNotBlank() &&
                !html.contains("File has been removed", ignoreCase = true)
            if (!ok) {
                InspectedSource(
                    hoster = SupportedHoster.CYBERFILE,
                    canonicalDurableUri = pageUrl,
                    isOnline = false,
                    statusNote = "CyberFile link unavailable (HTTP ${res.code})"
                )
            } else {
                val doc = Jsoup.parse(html, pageUrl)
                val title = doc.title()
                    .replace(Regex("(?i)\\s*-\\s*CyberFile\\s*$"), "")
                    .trim()
                    .takeIf { it.isNotBlank() }
                val sizeBytes = parseHumanSizeBytes(doc.body()?.text()?.take(1800))
                InspectedSource(
                    hoster = SupportedHoster.CYBERFILE,
                    canonicalDurableUri = pageUrl,
                    isOnline = true,
                    filenameHint = title,
                    estimatedSizeBytes = sizeBytes
                )
            }
        }
    }

    private suspend fun inspectDirectUrl(url: String): InspectedSource {
        val req = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", NetworkClient.DEFAULT_BROWSER_UA)
            .build()

        return runCatching {
            NetworkClient.apiClient.newCall(req).await().use { res ->
                val size = res.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                val online = res.code in 200..399 || res.code == 405
                val filename = runCatching {
                    java.net.URI(url).path?.substringAfterLast("/")?.takeIf { it.contains(".") }
                }.getOrNull()
                InspectedSource(
                    hoster = SupportedHoster.DIRECT,
                    canonicalDurableUri = url,
                    isOnline = online,
                    filenameHint = filename,
                    estimatedSizeBytes = size
                )
            }
        }.getOrElse {
            InspectedSource(
                hoster = SupportedHoster.DIRECT,
                canonicalDurableUri = url,
                isOnline = true
            )
        }
    }

    private fun cleanClipTitle(raw: String, index: Int): String {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty()) "Clip $index" else trimmed
    }

    private fun parseHumanSizeBytes(text: String?): Long? {
        if (text.isNullOrBlank()) return null
        val m = SIZE_REGEX.find(text) ?: return null
        val value = m.groupValues[1].toDoubleOrNull() ?: return null
        val unit = m.groupValues[2].uppercase(Locale.US)
        val mult = when (unit) {
            "TB" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
            "GB" -> 1024.0 * 1024.0 * 1024.0
            "MB" -> 1024.0 * 1024.0
            "KB" -> 1024.0
            else -> 1.0
        }
        return (value * mult).toLong().takeIf { it > 0L }
    }
}
