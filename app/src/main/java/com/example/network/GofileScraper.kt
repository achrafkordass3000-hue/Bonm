package com.example.network

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.util.regex.Pattern

/**
 * Gofile Scraper & Direct Media Resolver (gofile.io)
 * Automatically acquires guest tokens, computes Website-Token (WT) cryptographic hash,
 * and extracts all direct video download/stream links from folders or files.
 */
object GofileScraper {
    private const val TAG = "GofileScraper"

    private const val SCRAPER_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private const val GOFILE_SALT = "12af056dacea0b"

    private val sessionMutex = Mutex()
    private var cachedToken: String? = null
    private var tokenExpiryTime: Long = 0L

    data class GofileSession(val token: String, val websiteToken: String)

    data class GofileFileItem(
        val fileId: String,
        val name: String,
        val sizeBytes: Long?,
        val mimeType: String?
    )

    data class GofileInspection(
        val contentId: String,
        val title: String,
        val items: List<GofileFileItem>
    )

    data class GofileClipTarget(
        val contentId: String,
        val fileId: String,
        val nameHint: String?
    )

    private const val CLIP_SCHEME_PREFIX = "gofile-clip://"

    private val VIDEO_EXT_REGEX = Regex(
        """.*\.(mp4|m4v|mkv|webm|mov|avi|wmv|flv|ts|m2ts|mts|m3u8)$""",
        RegexOption.IGNORE_CASE
    )

    fun buildClipDurableUri(contentId: String, fileId: String, nameHint: String? = null): String {
        val cleanName = nameHint?.trim().orEmpty()
        return if (cleanName.isNotEmpty()) {
            val encoded = java.net.URLEncoder.encode(cleanName, "UTF-8")
            "$CLIP_SCHEME_PREFIX$contentId/$fileId?name=$encoded"
        } else {
            "$CLIP_SCHEME_PREFIX$contentId/$fileId"
        }
    }

    fun parseClipDurableUri(url: String?): GofileClipTarget? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()
        if (!trimmed.startsWith(CLIP_SCHEME_PREFIX, ignoreCase = true)) return null
        val withoutScheme = trimmed.substring(CLIP_SCHEME_PREFIX.length)
        val pathPart = withoutScheme.substringBefore("?")
        val queryPart = withoutScheme.substringAfter("?", "")
        val segments = pathPart.split("/").filter { it.isNotBlank() }
        if (segments.size < 2) return null
        val nameHint = queryPart.split("&")
            .firstOrNull { it.startsWith("name=", ignoreCase = true) }
            ?.substringAfter("=")
            ?.let { raw -> runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw) }
            ?.takeIf { it.isNotBlank() }
        return GofileClipTarget(
            contentId = segments[0],
            fileId = segments[1],
            nameHint = nameHint
        )
    }

    fun isGofileUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim().lowercase()
        return trimmed.startsWith(CLIP_SCHEME_PREFIX) ||
                trimmed.contains("gofile.io/d/") ||
                trimmed.contains("gofile.io/download/web/") ||
                trimmed.contains("/api/gofile")
    }

    fun parseContentId(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()

        parseClipDurableUri(trimmed)?.let { return it.contentId }

        val matchD = Pattern.compile("gofile\\.io/d/([a-zA-Z0-9_-]+)", Pattern.CASE_INSENSITIVE).matcher(trimmed)
        if (matchD.find()) return matchD.group(1)

        val directMatch = Pattern.compile("gofile\\.io/download/web/([a-zA-Z0-9_-]+)", Pattern.CASE_INSENSITIVE).matcher(trimmed)
        if (directMatch.find()) return directMatch.group(1)

        return null
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return hashBytes.joinToString("") { "%02x".format(it) }
    }

    private fun generateWebsiteToken(token: String): String {
        val timeBucket = (System.currentTimeMillis() / 1000L / 14400L).toString()
        val preHash = "$SCRAPER_USER_AGENT::::$token::$timeBucket::$GOFILE_SALT"
        return sha256Hex(preHash)
    }

    suspend fun getSession(forceRefresh: Boolean = false): GofileSession = sessionMutex.withLock {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedToken != null && now < tokenExpiryTime) {
            val token = cachedToken!!
            return@withLock GofileSession(token, generateWebsiteToken(token))
        }

        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url("https://api.gofile.io/accounts")
                    .post("{}".toRequestBody("application/json".toMediaType()))
                    .header("User-Agent", SCRAPER_USER_AGENT)
                    .header("Origin", "https://gofile.io")
                    .header("Referer", "https://gofile.io/")
                    .header("Accept", "application/json")
                    .build()

                val res = NetworkClient.apiClient.newCall(req).await()
                val bodyStr = res.body?.string().orEmpty()
                res.close()

                if (res.isSuccessful && bodyStr.isNotBlank()) {
                    val json = JSONObject(bodyStr)
                    if (json.optString("status") == "ok") {
                        val dataObj = json.optJSONObject("data")
                        val token = dataObj?.optString("token").orEmpty()
                        if (token.isNotBlank()) {
                            cachedToken = token
                            tokenExpiryTime = now + (2 * 60 * 60 * 1000L) // 2 hours cache
                            return@withContext GofileSession(token, generateWebsiteToken(token))
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Gofile guest account creation failed: ${e.message}")
            }

            val fallbackToken = cachedToken ?: ""
            GofileSession(fallbackToken, if (fallbackToken.isNotBlank()) generateWebsiteToken(fallbackToken) else "")
        }
    }

    private suspend fun fetchContentsJson(
        contentId: String,
        forceRefreshSession: Boolean = false
    ): Pair<GofileSession, JSONObject> {
        var session = getSession(forceRefresh = forceRefreshSession)
        if (session.token.isBlank()) {
            session = getSession(forceRefresh = true)
        }

        suspend fun fetchOnce(tok: String, wt: String): JSONObject? {
            val contentUrl = "https://api.gofile.io/contents/$contentId?page=1&pageSize=100&sortField=name&sortDirection=1"
            val req = Request.Builder()
                .url(contentUrl)
                .header("Authorization", "Bearer $tok")
                .header("X-Website-Token", wt)
                .header("User-Agent", SCRAPER_USER_AGENT)
                .header("Origin", "https://gofile.io")
                .header("Referer", "https://gofile.io/d/$contentId")
                .header("Accept", "application/json")
                .build()

            val res = NetworkClient.apiClient.newCall(req).await()
            val body = res.body?.string().orEmpty()
            res.close()
            return if (body.isNotBlank()) JSONObject(body) else null
        }

        var json = fetchOnce(session.token, session.websiteToken)
        val status = json?.optString("status")

        if (status == "error-token" || status == "error-wrongToken" || status == "error-notPremium") {
            session = getSession(forceRefresh = true)
            json = fetchOnce(session.token, session.websiteToken)
        }

        if (json == null || json.optString("status") != "ok" || !json.has("data")) {
            val err = json?.optString("status") ?: "Unknown Gofile error"
            throw Exception("Failed to retrieve Gofile content metadata: $err")
        }

        return session to json.getJSONObject("data")
    }

    private fun isLikelyVideoFile(name: String, mime: String): Boolean {
        if (mime.startsWith("video/", ignoreCase = true)) return true
        if (mime.isNotBlank() && (mime.startsWith("image/", ignoreCase = true) || mime.startsWith("text/", ignoreCase = true))) {
            return false
        }
        return VIDEO_EXT_REGEX.matches(name.trim())
    }

    /**
     * Lightweight metadata inspection for Gofile folders and files.
     * Returns durable clip identifiers (fileId, name, byte size) WITHOUT storing temporary signed links.
     */
    suspend fun inspectContent(url: String): GofileInspection = withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        val clipTarget = parseClipDurableUri(trimmed)
        val contentId = clipTarget?.contentId ?: parseContentId(trimmed)
            ?: throw Exception("Could not extract Gofile content ID from $trimmed")

        val (_, data) = fetchContentsJson(contentId, forceRefreshSession = false)
        val folderTitle = data.optString("name").trim().ifBlank { "Gofile Folder" }

        val allFiles = mutableListOf<GofileFileItem>()
        if (data.optString("type") == "file") {
            val id = data.optString("id").ifBlank { contentId }
            val name = data.optString("name", "Gofile Video")
            val size = data.optLong("size", -1L).takeIf { it > 0L }
            val mime = data.optString("mimetype").takeIf { it.isNotBlank() }
            allFiles.add(GofileFileItem(fileId = id, name = name, sizeBytes = size, mimeType = mime))
        }

        val children = data.optJSONObject("children")
        if (children != null) {
            val keys = children.keys()
            while (keys.hasNext()) {
                val childKey = keys.next()
                val child = children.optJSONObject(childKey) ?: continue
                if (child.optString("type") == "file") {
                    val id = child.optString("id").ifBlank { childKey }
                    val name = child.optString("name", "Gofile File")
                    val size = child.optLong("size", -1L).takeIf { it > 0L }
                    val mime = child.optString("mimetype").takeIf { it.isNotBlank() }
                    allFiles.add(GofileFileItem(fileId = id, name = name, sizeBytes = size, mimeType = mime))
                }
            }
        }

        val filtered = if (clipTarget != null) {
            allFiles.filter { it.fileId.equals(clipTarget.fileId, ignoreCase = true) }.ifEmpty { allFiles }
        } else {
            val videosOnly = allFiles.filter { isLikelyVideoFile(it.name, it.mimeType.orEmpty()) }
            videosOnly.ifEmpty { allFiles }
        }

        GofileInspection(
            contentId = contentId,
            title = folderTitle,
            items = filtered
        )
    }

    suspend fun extractStreams(
        url: String,
        targetFileId: String? = null,
        forceRefreshSession: Boolean = false
    ): List<StreamQuality> = withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        val parsedClipTarget = parseClipDurableUri(trimmed)
        val effectiveTargetFileId = targetFileId?.takeIf { it.isNotBlank() } ?: parsedClipTarget?.fileId

        // Direct web download stream URL (e.g. store*.gofile.io/download/web/...)
        if (trimmed.contains("gofile.io/download/web/")) {
            var session = getSession(forceRefresh = forceRefreshSession)
            if (session.token.isBlank()) {
                session = getSession(forceRefresh = true)
            }
            val streamHeaders = mapOf(
                "Authorization" to "Bearer ${session.token}",
                "User-Agent" to SCRAPER_USER_AGENT,
                "Referer" to "https://gofile.io/"
            )
            return@withContext listOf(
                StreamQuality(
                    quality = "Direct Stream",
                    url = trimmed,
                    format = "MP4",
                    isDefault = true,
                    headers = streamHeaders
                )
            )
        }

        val contentId = parsedClipTarget?.contentId ?: parseContentId(trimmed)
            ?: throw Exception("Could not extract Gofile content ID from $trimmed")

        val (session, data) = fetchContentsJson(contentId, forceRefreshSession = forceRefreshSession)
        val streamHeaders = mapOf(
            "Authorization" to "Bearer ${session.token}",
            "User-Agent" to SCRAPER_USER_AGENT,
            "Referer" to "https://gofile.io/d/$contentId"
        )

        val streams = mutableListOf<StreamQuality>()

        // Case A: Single file item
        if (data.optString("type") == "file") {
            val link = data.optString("link")
            val name = data.optString("name", "Gofile Video")
            if (link.isNotBlank()) {
                streams.add(
                    StreamQuality(
                        quality = name,
                        url = link,
                        format = detectFormatFromName(name),
                        isDefault = true,
                        headers = streamHeaders
                    )
                )
            }
        }

        // Case B: Folder containing children files
        val children = data.optJSONObject("children")
        if (children != null) {
            val keys = children.keys()
            var index = 0
            while (keys.hasNext()) {
                val childKey = keys.next()
                val child = children.optJSONObject(childKey) ?: continue
                if (child.optString("type") == "file") {
                    val childId = child.optString("id").ifBlank { childKey }
                    val link = child.optString("link")
                    val name = child.optString("name", "Gofile File")
                    if (link.isNotBlank()) {
                        if (effectiveTargetFileId != null &&
                            !childId.equals(effectiveTargetFileId, ignoreCase = true) &&
                            !childKey.equals(effectiveTargetFileId, ignoreCase = true)
                        ) {
                            continue
                        }
                        streams.add(
                            StreamQuality(
                                quality = name,
                                url = link,
                                format = detectFormatFromName(name),
                                isDefault = index == 0,
                                headers = streamHeaders
                            )
                        )
                        index++
                    }
                }
            }
        }

        if (streams.isEmpty()) {
            throw Exception("No playable video files found in Gofile directory: $trimmed")
        }

        streams
    }

    private fun detectFormatFromName(name: String): String {
        val ext = MediaUrlValidator.mediaExtensionOf(name)
        return when (ext) {
            "mkv" -> "MKV"
            "webm" -> "WEBM"
            "mov" -> "MOV"
            "ts", "m2ts", "mts" -> "TS"
            "m3u8" -> "HLS"
            else -> "MP4"
        }
    }
}
