package com.example.network

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.util.BoundedTtlCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * SubtitleCat JAV subtitle resolver and WebVTT converter,
 * ported from https://github.com/jntynho/Webt (utils/javSubtitles.ts & server.ts).
 */
object SubtitleCatScraper {
    private const val TAG = "SubtitleCatScraper"
    private const val BASE_URL = "https://www.subtitlecat.com"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

    private data class RemoteSubtitleCandidate(
        val language: String,
        val label: String,
        val fullUrl: String
    )

    private val searchCandidatesCache = BoundedTtlCache<String, List<RemoteSubtitleCandidate>>(
        maxEntries = 100,
        ttlMs = 30L * 60L * 1000L
    )

    fun clearCaches() {
        searchCandidatesCache.clear()
    }

    private val SUBCAT_URL_REGEX = Regex(
        """/subs/\d+/([a-zA-Z0-9_\-%]+?)(?:-en|-orig|-id|-ar|-zh|-fr|-de|-ko)?\.(?:html|srt|vtt)""",
        RegexOption.IGNORE_CASE
    )
    private val FC2_REGEX = Regex("""FC2[-_ ]?(?:PPV)?[-_ ]?(\d{5,8})""", RegexOption.IGNORE_CASE)
    private val CARIB_REGEX = Regex("""\b(\d{6})[-_ ](\d{3})\b""")
    private val STANDARD_SEP_REGEX = Regex("""\b([a-zA-Z]{2,8})[-_ ](\d{2,6})\b""", RegexOption.IGNORE_CASE)
    private val STANDARD_NO_SEP_REGEX = Regex("""\b([a-zA-Z]{2,6})(\d{3,5})\b""", RegexOption.IGNORE_CASE)

    private val EXCLUDED_SEP_PREFIXES = setOf(
        "HTTP", "HTTPS", "HTML", "WEBM", "H264", "H265", "HEVC", "X264", "X265",
        "MPEG", "YEAR", "PART", "FILE", "LINE", "PAGE", "PORT", "SIZE", "UTF"
    )
    private val EXCLUDED_NO_SEP_PREFIXES = setOf(
        "MP", "MKV", "H", "X", "HEVC", "AAC", "EP", "AVC", "WEBM", "HTTP", "HTTPS",
        "IPV", "UTF", "ISO", "WIN", "MAC", "PORT", "HTML"
    )

    private val COMPACTED_CUE_REGEX = Regex(
        """(\d+?)(\d{2}:\d{2}:\d{2}[,\.]\d{3})\s*-->\s*(\d{2}:\d{2}:\d{2}[,\.]\d{3})([\s\S]*?)(?=(?:\d+?\d{2}:\d{2}:\d{2}[,\.]\d{3}\s*-->)|$)"""
    )
    private val SRT_TIMESTAMP_COMMA_REGEX = Regex("""(\d{2}:\d{2}:\d{2}),(\d{3})""")
    private val ORIG_ONCLICK_REGEX = Regex("""'([^']+\.srt)'\s*,\s*'([^']+)'""")
    private val ORIG_SERVER_FOLDER_REGEX = Regex(
        """translate_from_server_folder\([^\)]*,'([^']+-orig\.srt)'\s*,\s*'([^']+)'\)"""
    )
    private val SAFE_FILE_PREFIX_REGEX = Regex("""[^A-Z0-9_-]""")
    private val SUBS_PATH_REGEX = Regex("""subs/\d+/[^?#&]+""")
    private val CODE_SEP_CLEAN_REGEX = Regex("""[-_ ]""")

    /**
     * Extracts a standardized JAV code from a title, code, filename, or URL.
     * Supports standard prefixes (SNOS-396, SSIS-001, IPX-123), spaced/underscored variants,
     * FC2-PPV-1234567, Caribbeancom/Tokyo-Hot (110121-001), and direct subtitlecat.com URLs.
     */
    fun extractJavCode(input: String?): String? {
        if (input.isNullOrBlank()) return null
        val trimmed = input.trim()

        // 1. Direct subtitlecat URL or path
        val subCatMatch = SUBCAT_URL_REGEX.find(trimmed)
        if (subCatMatch != null) {
            runCatching {
                val decoded = URLDecoder.decode(subCatMatch.groupValues[1], "UTF-8")
                extractJavCode(decoded)?.let { return it }
            }
        }

        // 2. FC2 format (e.g. FC2-PPV-1234567, FC2 1234567)
        val fc2Match = FC2_REGEX.find(trimmed)
        if (fc2Match != null) {
            return "FC2-PPV-${fc2Match.groupValues[1]}"
        }

        // 3. Caribbeancom / Tokyo Hot numeric codes (e.g. 110121-001)
        val caribMatch = CARIB_REGEX.find(trimmed)
        if (caribMatch != null) {
            return "${caribMatch.groupValues[1]}-${caribMatch.groupValues[2]}"
        }

        // 4. Standard studio prefixes with hyphen, space, or underscore: e.g. SNOS-396, IPX-123, SSIS-001
        for (match in STANDARD_SEP_REGEX.findAll(trimmed)) {
            val prefix = match.groupValues[1].uppercase()
            val digits = match.groupValues[2]
            if (prefix !in EXCLUDED_SEP_PREFIXES) {
                return "$prefix-$digits"
            }
        }

        // 5. Studio prefixes without separator: e.g. SNOS396, IPX123, SSIS001
        for (match in STANDARD_NO_SEP_REGEX.findAll(trimmed)) {
            val prefix = match.groupValues[1].uppercase()
            val digits = match.groupValues[2]
            if (prefix !in EXCLUDED_NO_SEP_PREFIXES) {
                return "$prefix-$digits"
            }
        }

        return StashDbApiService.extractJavCode(null, trimmed)
    }

    fun extractFirstJavCode(vararg candidates: String?): String? {
        for (candidate in candidates) {
            val code = extractJavCode(candidate)
            if (!code.isNullOrBlank()) return code
        }
        return null
    }

    /**
     * Converts SubtitleCat SRT or compacted text into a clean, standard WebVTT format.
     */
    fun parseAndFormatVtt(raw: String): String {
        if (raw.isBlank()) return "WEBVTT\n\n"
        var text = raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .trim()

        if (text.startsWith("WEBVTT", ignoreCase = true) && text.contains("\n\n") && text.contains("-->")) {
            return text
        }

        val cues = mutableListOf<String>()
        var fallbackIndex = 1
        for (match in COMPACTED_CUE_REGEX.findAll(text)) {
            val cueIndex = match.groupValues[1].ifBlank { fallbackIndex.toString() }
            val start = match.groupValues[2].replace(',', '.')
            val end = match.groupValues[3].replace(',', '.')
            val cueBody = match.groupValues[4].trim()
            if (cueBody.isNotEmpty()) {
                cues.add("$cueIndex\n$start --> $end\n$cueBody")
                fallbackIndex++
            }
        }

        if (cues.isNotEmpty()) {
            return "WEBVTT\n\n${cues.joinToString("\n\n")}\n"
        }

        text = SRT_TIMESTAMP_COMMA_REGEX.replace(text, "$1.$2")
        return "WEBVTT\n\n$text\n"
    }

    /**
     * Searches SubtitleCat by JAV code, downloads available subtitle tracks (English, Arabic, Japanese),
     * converts them to standard WebVTT files in cacheDir, and optionally translates to Arabic via AI fallback.
     */
    suspend fun resolveSubtitlesForJav(
        context: Context,
        preferredLanguage: String = "en",
        enableAiFallback: Boolean = true,
        vararg candidateInputs: String?
    ): List<SubtitleTrack> = withContext(Dispatchers.IO) {
        try {
            val code = extractFirstJavCode(*candidateInputs) ?: return@withContext emptyList()
            val normalizedCode = code.trim().uppercase()

            val prefLang = preferredLanguage.trim().lowercase().ifEmpty { "en" }

            val remoteCandidates = fetchRemoteCandidatesForCode(
                code = normalizedCode,
                preferredLanguage = prefLang,
                directSubtitleCatUrl = candidateInputs.firstOrNull {
                    it?.contains("subtitlecat.com/subs/", ignoreCase = true) == true
                }
            )
            if (remoteCandidates.isEmpty()) return@withContext emptyList()

            val cacheFolder = File(context.applicationContext.cacheDir, "subtitlecat_vtt").apply {
                if (!exists()) mkdirs()
            }
            val safeCodeFilePrefix = normalizedCode.replace(SAFE_FILE_PREFIX_REGEX, "_")

            val downloadedTracks = supervisorScope {
                remoteCandidates.map { candidate ->
                    async {
                        downloadAndCacheVttTrack(
                            cacheFolder = cacheFolder,
                            safeCodePrefix = safeCodeFilePrefix,
                            candidate = candidate
                        )
                    }
                }.awaitAll().filterNotNull().toMutableList()
            }

            if (downloadedTracks.isEmpty()) return@withContext emptyList()

            // Check if Arabic track is already available or cached via SubtitleTranslator
            val hasArabicTrack = downloadedTracks.any { it.language.equals("ar", ignoreCase = true) }
            if (!hasArabicTrack) {
                val sourceTrack = downloadedTracks.firstOrNull { it.language.equals("en", ignoreCase = true) }
                    ?: downloadedTracks.firstOrNull()
                if (sourceTrack != null) {
                    val cachedAr = SubtitleTranslator.getCachedArabicSubtitleTrack(context, sourceTrack)
                    if (cachedAr != null) {
                        downloadedTracks.add(cachedAr)
                    } else if (enableAiFallback && prefLang == "ar") {
                        // User prefers Arabic and AI fallback is enabled: translate automatically
                        val apiKey = SubtitleTranslator.resolveApiKey(context)
                        if (apiKey.isNotBlank()) {
                            SubtitleTranslator.translateSubtitleToArabic(
                                context = context,
                                sourceTrack = sourceTrack
                            ).getOrNull()?.let { translatedTrack ->
                                downloadedTracks.add(translatedTrack)
                            }
                        }
                    }
                }
            }

            // Order tracks so that the user's preferred language is first (index 0 = default in player)
            downloadedTracks.sortedWith(
                compareBy<SubtitleTrack> { track ->
                    when {
                        track.language.equals(prefLang, ignoreCase = true) -> 0
                        track.language.equals("en", ignoreCase = true) -> 1
                        track.language.equals("ar", ignoreCase = true) -> 2
                        track.language.equals("ja", ignoreCase = true) -> 3
                        else -> 4
                    }
                }
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "SubtitleCat resolution error: ${e.message}")
            emptyList()
        }
    }

    private suspend fun fetchRemoteCandidatesForCode(
        code: String,
        preferredLanguage: String = "en",
        directSubtitleCatUrl: String? = null
    ): List<RemoteSubtitleCandidate> {
        val cacheKey = if (directSubtitleCatUrl.isNullOrBlank()) {
            "$code:${preferredLanguage.lowercase()}"
        } else {
            "$code:${preferredLanguage.lowercase()}:$directSubtitleCatUrl"
        }
        searchCandidatesCache.get(cacheKey)?.let { return it }

        val targetPageUrl: String = if (!directSubtitleCatUrl.isNullOrBlank()) {
            val pathMatch = SUBS_PATH_REGEX.find(directSubtitleCatUrl)
            if (pathMatch != null) {
                "$BASE_URL/${pathMatch.value.removePrefix("/")}"
            } else {
                directSubtitleCatUrl
            }
        } else {
            val encodedCode = URLEncoder.encode(code, "UTF-8")
            val searchUrl = "$BASE_URL/index.php?search=$encodedCode"
            val searchHtml = executeGetText(searchUrl, referer = "$BASE_URL/")
            if (searchHtml.isBlank()) return emptyList()

            val searchDoc = Jsoup.parse(searchHtml, BASE_URL)
            val links = searchDoc.select("table tr td a[href^=subs/], table tr td a[href*=/subs/]")
            if (links.isEmpty()) {
                searchCandidatesCache.put(cacheKey, emptyList())
                return emptyList()
            }

            val cleanCode = code.replace(CODE_SEP_CLEAN_REGEX, "").uppercase()
            val bestLink = links.firstOrNull { el ->
                val textNorm = el.text().replace(CODE_SEP_CLEAN_REGEX, "").uppercase()
                val hrefNorm = el.attr("href").replace(CODE_SEP_CLEAN_REGEX, "").uppercase()
                textNorm.contains(cleanCode) || hrefNorm.contains(cleanCode)
            } ?: links.firstOrNull()

            val rawHref = bestLink?.attr("href")?.trim().orEmpty()
            if (rawHref.isBlank()) return emptyList()
            normalizeSubtitleCatUrl(rawHref)
        }

        val pageHtml = executeGetText(targetPageUrl, referer = "$BASE_URL/")
        if (pageHtml.isBlank()) return emptyList()

        val pageDoc = Jsoup.parse(pageHtml, BASE_URL)
        val candidates = mutableListOf<RemoteSubtitleCandidate>()

        // 1. English track (#download_en or *-en.srt / *-en.vtt)
        val enHref = pageDoc.selectFirst("#download_en")?.attr("href")?.takeIf { it.isNotBlank() }
            ?: pageDoc.selectFirst("a[href*=-en.srt], a[href*=-en.vtt]")?.attr("href")?.takeIf { it.isNotBlank() }
        if (!enHref.isNullOrBlank()) {
            candidates.add(
                RemoteSubtitleCandidate(
                    language = "en",
                    label = "English",
                    fullUrl = normalizeSubtitleCatUrl(enHref)
                )
            )
        }

        // 2. Direct Arabic track (#download_ar or *-ar.srt / *-ar.vtt)
        val arHref = pageDoc.selectFirst("#download_ar")?.attr("href")?.takeIf { it.isNotBlank() }
            ?: pageDoc.selectFirst("a[href*=-ar.srt], a[href*=-ar.vtt]")?.attr("href")?.takeIf { it.isNotBlank() }
        if (!arHref.isNullOrBlank()) {
            candidates.add(
                RemoteSubtitleCandidate(
                    language = "ar",
                    label = "Arabic",
                    fullUrl = normalizeSubtitleCatUrl(arHref)
                )
            )
        }

        // 3. Japanese track (#download_ja, *-ja.srt, or original *-orig.srt transcript)
        var jaHref = pageDoc.selectFirst("#download_ja")?.attr("href")?.takeIf { it.isNotBlank() }
            ?: pageDoc.selectFirst("a[href*=-ja.srt], a[href*=-ja.vtt]")?.attr("href")?.takeIf { it.isNotBlank() }

        if (jaHref.isNullOrBlank()) {
            val origBtnOnClick = pageDoc.selectFirst("button[onclick*=-orig.srt]")?.attr("onclick").orEmpty()
            val matchOrig = ORIG_ONCLICK_REGEX.find(origBtnOnClick)
            if (matchOrig != null) {
                jaHref = "${matchOrig.groupValues[2]}${matchOrig.groupValues[1]}"
            } else {
                val folderMatch = ORIG_SERVER_FOLDER_REGEX.find(pageHtml)
                if (folderMatch != null) {
                    jaHref = "${folderMatch.groupValues[2]}${folderMatch.groupValues[1]}"
                }
            }
        }

        if (!jaHref.isNullOrBlank()) {
            candidates.add(
                RemoteSubtitleCandidate(
                    language = "ja",
                    label = "Japanese",
                    fullUrl = normalizeSubtitleCatUrl(jaHref)
                )
            )
        }

        val cleanPref = preferredLanguage.trim().lowercase()
        if (cleanPref.isNotBlank() && cleanPref !in setOf("en", "ar", "ja")) {
            val prefHref = pageDoc.selectFirst("#download_$cleanPref")?.attr("href")?.takeIf { it.isNotBlank() }
                ?: pageDoc.selectFirst("a[href*=-$cleanPref.srt], a[href*=-$cleanPref.vtt]")?.attr("href")?.takeIf { it.isNotBlank() }
            if (!prefHref.isNullOrBlank()) {
                val langLabel = GoogleTranslateService.getLanguageShortName(cleanPref)
                candidates.add(
                    0,
                    RemoteSubtitleCandidate(
                        language = cleanPref,
                        label = langLabel,
                        fullUrl = normalizeSubtitleCatUrl(prefHref)
                    )
                )
            }
        }

        searchCandidatesCache.put(cacheKey, candidates)
        return candidates
    }

    private suspend fun downloadAndCacheVttTrack(
        cacheFolder: File,
        safeCodePrefix: String,
        candidate: RemoteSubtitleCandidate
    ): SubtitleTrack? {
        val outFile = File(cacheFolder, "subcat_${safeCodePrefix}_${candidate.language}.vtt")
        if (outFile.exists() && outFile.length() > 32L) {
            val existing = runCatching { outFile.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
            if (existing.contains("-->")) {
                return SubtitleTrack(
                    language = candidate.language,
                    label = candidate.label,
                    url = Uri.fromFile(outFile).toString()
                )
            }
        }

        val rawContent = executeGetText(candidate.fullUrl, referer = "$BASE_URL/")
        if (rawContent.isBlank() ||
            rawContent.startsWith("<!DOCTYPE", ignoreCase = true) ||
            rawContent.startsWith("<html", ignoreCase = true) ||
            !rawContent.contains("-->")
        ) {
            return null
        }

        val formattedVtt = parseAndFormatVtt(rawContent)
        if (!formattedVtt.contains("-->")) return null

        return runCatching {
            outFile.writeText(formattedVtt, Charsets.UTF_8)
            SubtitleTrack(
                language = candidate.language,
                label = candidate.label,
                url = Uri.fromFile(outFile).toString()
            )
        }.getOrNull()
    }

    private fun normalizeSubtitleCatUrl(href: String): String {
        val trimmed = href.trim()
        return when {
            trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("/") -> "$BASE_URL$trimmed"
            else -> "$BASE_URL/$trimmed"
        }
    }

    private suspend fun executeGetText(url: String, referer: String): String {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Referer", referer)
                .build()
            NetworkClient.okHttpClient.newCall(request).await().use { response ->
                if (!response.isSuccessful) ""
                else response.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            ""
        }
    }
}
