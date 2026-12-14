package com.example.network

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.BuildConfig
import com.example.data.local.AppDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

object SubtitleTranslator {
    private const val TAG = "SubtitleTranslator"
    private const val BATCH_SIZE = 40
    private const val SUB_BATCH_SIZE = 10
    private const val MAX_CONCURRENT_BATCHES = 3

    private val ARABIC_CHAR_REGEX = Regex("""[\u0600-\u06FF]""")
    private val BIDI_CLEAN_REGEX = Regex("""^[\u200E\u200F\u202A-\u202E\u2066-\u2069\s*\-•]+""")

    private val GEMINI_MODELS = listOf(
        "gemini-2.5-flash",
        "gemini-2.0-flash",
        "gemini-2.5-flash-lite",
        "gemini-1.5-flash"
    )

    suspend fun resolveApiKey(context: Context): String = withContext(Dispatchers.IO) {
        val dbKey = try {
            AppDatabase.getInstance(context).settingsDao().getSettingsOnce()?.geminiApiKey?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (dbKey.isNotEmpty()) return@withContext dbKey

        val buildConfigKey = try {
            BuildConfig.GEMINI_API_KEY.trim()
        } catch (_: Exception) {
            ""
        }
        if (buildConfigKey.isNotEmpty() &&
            !buildConfigKey.equals("your_api_key_here", ignoreCase = true) &&
            !buildConfigKey.equals("DEFAULT_VALUE", ignoreCase = true)
        ) {
            return@withContext buildConfigKey
        }
        ""
    }

    fun getCachedArabicSubtitleTrack(context: Context, sourceTrack: SubtitleTrack): SubtitleTrack? {
        val file = getTargetCacheFile(context, sourceTrack.url)
        if (file.exists() && file.length() > 32L) {
            return try {
                val content = file.readText(Charsets.UTF_8)
                // Verify the cached file actually contains translated Arabic characters (prevents poisoned English caches)
                if (ARABIC_CHAR_REGEX.containsMatchIn(content)) {
                    SubtitleTrack(
                        language = "ar",
                        label = "Arabic",
                        url = Uri.fromFile(file).toString()
                    )
                } else {
                    file.delete()
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun getTargetCacheFile(context: Context, sourceUrl: String): File {
        val dir = File(context.applicationContext.cacheDir, "translated_subtitles").apply {
            if (!exists()) mkdirs()
        }
        val cleanPath = sourceUrl.substringBefore("?").trim()
        val ext = when {
            cleanPath.endsWith(".ass", ignoreCase = true) -> "ass"
            cleanPath.endsWith(".ssa", ignoreCase = true) -> "ssa"
            cleanPath.endsWith(".vtt", ignoreCase = true) -> "vtt"
            else -> "srt"
        }
        val hash = sha256(sourceUrl).take(24)
        return File(dir, "ar_${hash}.$ext")
    }

    suspend fun translateSubtitleToArabic(
        context: Context,
        sourceTrack: SubtitleTrack,
        headers: Map<String, String> = emptyMap(),
        fallbackStreamUrl: String? = null,
        onProgress: ((percent: Int) -> Unit)? = null
    ): Result<SubtitleTrack> = withContext(Dispatchers.IO) {
        try {
            // 1. Return validated cached translation immediately if already translated
            getCachedArabicSubtitleTrack(context, sourceTrack)?.let { cached ->
                onProgress?.invoke(100)
                return@withContext Result.success(cached)
            }

            // 2. Verify Gemini API Key
            val apiKey = resolveApiKey(context)
            if (apiKey.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Please add a Gemini API key in Settings -> Captions first.")
                )
            }

            onProgress?.invoke(5)

            // 3. Download original English subtitle file (with CDN domain failover if primary CDN fails)
            val rawSubtitleContent = downloadSubtitleWithFailover(
                subtitleUrl = sourceTrack.url,
                headers = headers,
                fallbackStreamUrl = fallbackStreamUrl
            )
            if (rawSubtitleContent.isBlank()) {
                return@withContext Result.failure(
                    IllegalStateException("Failed to download the original subtitle file from the source.")
                )
            }

            onProgress?.invoke(12)

            // 4. Parse & translate according to format (.ass/.ssa vs .vtt/.srt)
            val cleanPath = sourceTrack.url.substringBefore("?").trim()
            val isAss = cleanPath.endsWith(".ass", ignoreCase = true) ||
                cleanPath.endsWith(".ssa", ignoreCase = true) ||
                rawSubtitleContent.contains("[Events]", ignoreCase = true)

            val translatedContent = if (isAss) {
                translateAssContent(rawSubtitleContent, apiKey, onProgress)
            } else {
                translateSrtOrVttContent(rawSubtitleContent, apiKey, onProgress)
            }

            // Verify that translation actually produced Arabic text before caching
            if (!ARABIC_CHAR_REGEX.containsMatchIn(translatedContent)) {
                return@withContext Result.failure(
                    IllegalStateException("Failed to translate dialogue to Arabic. Please check your Gemini API key or try again.")
                )
            }

            // 5. Save translated subtitle to cacheDir
            val outFile = getTargetCacheFile(context, sourceTrack.url)
            outFile.writeText(translatedContent, Charsets.UTF_8)

            onProgress?.invoke(100)

            Result.success(
                SubtitleTrack(
                    language = "ar",
                    label = "Arabic",
                    url = Uri.fromFile(outFile).toString()
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e(TAG, "Subtitle translation failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    private suspend fun downloadSubtitleWithFailover(
        subtitleUrl: String,
        headers: Map<String, String>,
        fallbackStreamUrl: String?
    ): String {
        val candidateUrls = LinkedHashSet<String>()
        candidateUrls.add(subtitleUrl)

        // If the active video stream is playing from an alternate CDN domain, build a matching subtitle URL on that domain
        if (!fallbackStreamUrl.isNullOrBlank() && subtitleUrl.startsWith("http", ignoreCase = true)) {
            val subHttpUrl = subtitleUrl.toHttpUrlOrNull()
            val streamHttpUrl = fallbackStreamUrl.substringBefore("#").toHttpUrlOrNull()
            if (subHttpUrl != null && streamHttpUrl != null && !subHttpUrl.host.equals(streamHttpUrl.host, ignoreCase = true)) {
                val altSubUrl = subHttpUrl.newBuilder()
                    .scheme(streamHttpUrl.scheme)
                    .host(streamHttpUrl.host)
                    .port(streamHttpUrl.port)
                    .build()
                    .toString()
                candidateUrls.add(altSubUrl)
            }
        }

        var lastException: Exception? = null
        for (candidateUrl in candidateUrls) {
            try {
                val content = downloadSubtitleContent(candidateUrl, headers)
                if (isValidSubtitlePayload(content)) {
                    return content
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                lastException = e
                Log.w(TAG, "Failed downloading subtitle from $candidateUrl: ${e.message}")
            }
        }

        if (lastException != null) throw lastException
        return ""
    }

    private fun isValidSubtitlePayload(content: String): Boolean {
        val trimmed = content.trimStart().removePrefix("\uFEFF")
        if (trimmed.length < 10) return false
        // Reject Cloudflare / HTML error pages masquerading as HTTP 200
        if (trimmed.startsWith("<!DOCTYPE", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true) ||
            trimmed.startsWith("<head", ignoreCase = true)
        ) {
            return false
        }
        return trimmed.contains("-->") ||
            trimmed.contains("Dialogue:", ignoreCase = true) ||
            trimmed.contains("[Events]", ignoreCase = true) ||
            trimmed.startsWith("WEBVTT", ignoreCase = true)
    }

    private suspend fun downloadSubtitleContent(
        url: String,
        headers: Map<String, String>
    ): String {
        if (url.startsWith("file://")) {
            val path = Uri.parse(url).path ?: return ""
            val f = File(path)
            return if (f.exists()) f.readText(Charsets.UTF_8) else ""
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                headers["User-Agent"]
                    ?: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
            .header("Accept", "*/*")

        headers.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }

        val referer = headers.entries.firstOrNull { it.key.equals("Referer", ignoreCase = true) }?.value
        if (!referer.isNullOrBlank() && headers.keys.none { it.equals("Origin", ignoreCase = true) }) {
            referer.toHttpUrlOrNull()?.let { refUrl ->
                reqBuilder.header("Origin", "${refUrl.scheme}://${refUrl.host}")
            }
        }

        val jarCookie = NetworkClient.getCookieHeader(url)
        if (!jarCookie.isNullOrBlank() && headers.keys.none { it.equals("Cookie", ignoreCase = true) }) {
            reqBuilder.header("Cookie", jarCookie)
        }

        val response = NetworkClient.okHttpClient.newCall(reqBuilder.build()).await()
        return response.use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} while downloading subtitle")
            }
            resp.body?.string().orEmpty()
        }
    }

    private data class AssDialogueEntry(
        val lineIndex: Int,
        val prefixBeforeText: String,
        val cleanTextForTranslation: String
    )

    private suspend fun translateAssContent(
        rawContent: String,
        apiKey: String,
        onProgress: ((Int) -> Unit)?
    ): String {
        val lines = rawContent.replace("\r\n", "\n").lines().toMutableList()
        val entries = mutableListOf<AssDialogueEntry>()

        var inEventsSection = false
        var expectedCommasBeforeText = 9 // Standard ASS [Events] Format has 10 fields -> 9 commas

        for (i in lines.indices) {
            val line = lines[i]
            val trimmed = line.trim()

            if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                inEventsSection = trimmed.equals("[Events]", ignoreCase = true)
                continue
            }

            if (inEventsSection && trimmed.startsWith("Format:", ignoreCase = true)) {
                val formatFields = trimmed.substringAfter(":").split(",")
                if (formatFields.size >= 5) {
                    expectedCommasBeforeText = formatFields.size - 1
                }
                continue
            }

            if (trimmed.startsWith("Dialogue:", ignoreCase = true)) {
                var targetCommaIndex = findNthCommaIndex(line, expectedCommasBeforeText)
                if (targetCommaIndex == -1 && expectedCommasBeforeText > 8) {
                    targetCommaIndex = findNthCommaIndex(line, 8)
                }
                if (targetCommaIndex != -1 && targetCommaIndex + 1 < line.length) {
                    val prefix = line.substring(0, targetCommaIndex + 1)
                    val rawText = line.substring(targetCommaIndex + 1)

                    // Skip vector drawings {\p1}...
                    if (rawText.contains("\\p1") || rawText.contains("\\p2")) continue

                    val cleanText = stripAssTags(rawText)
                    if (cleanText.isNotBlank() && cleanText.any { it.isLetter() }) {
                        entries.add(
                            AssDialogueEntry(
                                lineIndex = i,
                                prefixBeforeText = prefix,
                                cleanTextForTranslation = cleanText
                            )
                        )
                    }
                }
            }
        }

        if (entries.isEmpty()) return rawContent

        val sourceTexts = entries.map { it.cleanTextForTranslation }
        val translatedList = translateLinesInBatches(sourceTexts, apiKey, onProgress)

        for (idx in entries.indices) {
            val entry = entries[idx]
            val translated = translatedList.getOrNull(idx)?.takeIf { it.isNotBlank() }
                ?: entry.cleanTextForTranslation
            val assFormatted = translated.replace("\n", "\\N")
            lines[entry.lineIndex] = entry.prefixBeforeText + assFormatted
        }

        return lines.joinToString("\n")
    }

    private data class CueTextBlock(
        val startLineIdx: Int,
        val endLineIdxInclusive: Int,
        val cleanTextForTranslation: String
    )

    private suspend fun translateSrtOrVttContent(
        rawContent: String,
        apiKey: String,
        onProgress: ((Int) -> Unit)?
    ): String {
        val lines = rawContent.replace("\r\n", "\n").lines()
        val blocks = mutableListOf<CueTextBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.contains("-->")) {
                val startIdx = i + 1
                var endIdx = startIdx
                val textLines = mutableListOf<String>()
                while (endIdx < lines.size && lines[endIdx].trim().isNotEmpty()) {
                    textLines.add(lines[endIdx].trim())
                    endIdx++
                }
                if (textLines.isNotEmpty()) {
                    val clean = stripHtmlAndAssTags(textLines.joinToString(" "))
                    if (clean.isNotBlank() && clean.any { it.isLetter() }) {
                        blocks.add(
                            CueTextBlock(
                                startLineIdx = startIdx,
                                endLineIdxInclusive = endIdx - 1,
                                cleanTextForTranslation = clean
                            )
                        )
                    }
                }
                i = endIdx + 1
            } else {
                i++
            }
        }

        if (blocks.isEmpty()) return rawContent

        val sourceTexts = blocks.map { it.cleanTextForTranslation }
        val translatedList = translateLinesInBatches(sourceTexts, apiKey, onProgress)

        val blockByStartLine = blocks.mapIndexed { idx, block ->
            block.startLineIdx to (block to (translatedList.getOrNull(idx) ?: block.cleanTextForTranslation))
        }.toMap()

        val outputLines = mutableListOf<String>()
        var cursor = 0
        while (cursor < lines.size) {
            val match = blockByStartLine[cursor]
            if (match != null) {
                val (block, translatedText) = match
                outputLines.add(translatedText)
                cursor = block.endLineIdxInclusive + 1
            } else {
                outputLines.add(lines[cursor])
                cursor++
            }
        }

        return outputLines.joinToString("\n")
    }

    private class InvalidGeminiApiKeyException(message: String) : IllegalStateException(message)

    private suspend fun translateLinesInBatches(
        lines: List<String>,
        apiKey: String,
        onProgress: ((Int) -> Unit)?
    ): List<String> = supervisorScope {
        val total = lines.size
        val results = MutableList(total) { idx -> lines[idx] }
        val batches = lines.mapIndexed { index, text -> index to text }.chunked(BATCH_SIZE)
        val semaphore = Semaphore(MAX_CONCURRENT_BATCHES)
        val completedBatches = AtomicInteger(0)
        var fatalApiKeyError: InvalidGeminiApiKeyException? = null

        val jobs = batches.map { batch ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    if (fatalApiKeyError != null) return@withPermit
                    try {
                        val translatedBatch = translateBatchWithResilience(batch, apiKey)
                        synchronized(results) {
                            for ((originalIdx, arText) in translatedBatch) {
                                if (originalIdx in results.indices && arText.isNotBlank()) {
                                    results[originalIdx] = arText
                                }
                            }
                        }
                    } catch (e: InvalidGeminiApiKeyException) {
                        fatalApiKeyError = e
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        Log.w(TAG, "Batch translation error: ${e.message}")
                    } finally {
                        val done = completedBatches.incrementAndGet()
                        val progress = 15 + ((done.toFloat() / batches.size.coerceAtLeast(1)) * 80f).toInt()
                        onProgress?.invoke(progress.coerceIn(15, 95))
                    }
                }
            }
        }

        jobs.awaitAll()
        fatalApiKeyError?.let { throw it }
        results
    }

    /**
     * Translates a batch of lines via Gemini AI.
     * If a large batch is partially or fully blocked by Gemini's mandatory content filters on adult anime dialogue,
     * automatically subdivides the missing lines into smaller sub-batches and falls back to neural web translation
     * for any remaining blocked lines so 100% of dialogue is translated without crashing.
     */
    private suspend fun translateBatchWithResilience(
        batch: List<Pair<Int, String>>,
        apiKey: String
    ): Map<Int, String> {
        val combinedResult = mutableMapOf<Int, String>()

        try {
            val primaryMap = requestGeminiBatchTranslation(batch, apiKey)
            combinedResult.putAll(primaryMap)
        } catch (e: InvalidGeminiApiKeyException) {
            throw e
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.w(TAG, "Primary batch of ${batch.size} lines failed (${e.message}), splitting into sub-batches...")
        }

        val missingAfterPrimary = batch.filter { (idx, _) ->
            val translated = combinedResult[idx]
            translated.isNullOrBlank() || !ARABIC_CHAR_REGEX.containsMatchIn(translated)
        }

        if (missingAfterPrimary.isEmpty()) {
            return combinedResult
        }

        // Subdivide missing lines into smaller sub-batches if the primary batch was large
        if (batch.size > SUB_BATCH_SIZE && missingAfterPrimary.size > 3) {
            val subBatches = missingAfterPrimary.chunked(SUB_BATCH_SIZE)
            for (subBatch in subBatches) {
                try {
                    val subMap = requestGeminiBatchTranslation(subBatch, apiKey)
                    combinedResult.putAll(subMap)
                } catch (e: InvalidGeminiApiKeyException) {
                    throw e
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Sub-batch of ${subBatch.size} lines blocked/failed, using fallback translator for sub-batch")
                }
            }
        }

        // Translate any remaining blocked lines via Google Translate GTX fallback so adult scenes never stay in English
        val stillMissing = batch.filter { (idx, _) ->
            val translated = combinedResult[idx]
            translated.isNullOrBlank() || !ARABIC_CHAR_REGEX.containsMatchIn(translated)
        }

        if (stillMissing.isNotEmpty()) {
            val fallbackMap = requestFallbackBatchTranslation(stillMissing)
            combinedResult.putAll(fallbackMap)
        }

        return combinedResult
    }

    private suspend fun requestGeminiBatchTranslation(
        batch: List<Pair<Int, String>>,
        apiKey: String
    ): Map<Int, String> {
        val promptBuilder = StringBuilder()
        promptBuilder.append(
            "Translate each numbered English anime subtitle line below into natural, idiomatic Arabic.\n" +
                "Format requirements:\n" +
                "- Keep the exact [ID] prefix at the start of every line.\n" +
                "- Output ONLY the translated lines in the format: [ID] Arabic translation\n\n"
        )
        for ((idx, text) in batch) {
            val singleLine = text.replace("\n", " ").trim()
            promptBuilder.append("[$idx] $singleLine\n")
        }

        var lastError: Exception? = null

        for (modelName in GEMINI_MODELS) {
            try {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent?key=$apiKey"
                val requestJson = JSONObject().apply {
                    put(
                        "systemInstruction",
                        JSONObject().apply {
                            put(
                                "parts",
                                JSONArray().put(
                                    JSONObject().put(
                                        "text",
                                        "You are a professional subtitle localization processor. Translate numbered English subtitle lines into natural Arabic while preserving the exact [ID] prefix on each line."
                                    )
                                )
                            )
                        }
                    )
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().apply {
                                put("role", "user")
                                put(
                                    "parts",
                                    JSONArray().put(
                                        JSONObject().put("text", promptBuilder.toString())
                                    )
                                )
                            }
                        )
                    )
                    put(
                        "safetySettings",
                        JSONArray().apply {
                            listOf(
                                "HARM_CATEGORY_HARASSMENT",
                                "HARM_CATEGORY_HATE_SPEECH",
                                "HARM_CATEGORY_SEXUALLY_EXPLICIT",
                                "HARM_CATEGORY_DANGEROUS_CONTENT"
                            ).forEach { category ->
                                put(
                                    JSONObject().apply {
                                        put("category", category)
                                        put("threshold", "BLOCK_NONE")
                                    }
                                )
                            }
                        }
                    )
                    put(
                        "generationConfig",
                        JSONObject().apply {
                            put("temperature", 0.2)
                            put("maxOutputTokens", 8192)
                            // Disable internal thinking overhead on Gemini 2.5 models for fast, low-latency subtitle translation
                            if (modelName.startsWith("gemini-2.5")) {
                                put(
                                    "thinkingConfig",
                                    JSONObject().apply {
                                        put("thinkingBudget", 0)
                                    }
                                )
                            }
                        }
                    )
                }

                val req = Request.Builder()
                    .url(url)
                    .post(requestJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                val response = NetworkClient.apiClient.newCall(req).await()
                val bodyStr = response.use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val errMsg = try {
                            JSONObject(raw).optJSONObject("error")?.optString("message") ?: "HTTP ${resp.code}"
                        } catch (_: Exception) {
                            "HTTP ${resp.code}"
                        }
                        if (resp.code == 400 && (errMsg.contains("API key not valid", ignoreCase = true) || errMsg.contains("API_KEY_INVALID", ignoreCase = true))) {
                            throw InvalidGeminiApiKeyException("Invalid Gemini API key. Please check it in Settings.")
                        }
                        throw IllegalStateException("Gemini API Error ($modelName): $errMsg")
                    }
                    raw
                }

                val rootJson = JSONObject(bodyStr)
                val candidates = rootJson.optJSONArray("candidates")
                if (candidates == null || candidates.length() == 0) {
                    val blockReason = rootJson.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    throw IllegalStateException("Blocked or empty response from Gemini ($modelName) $blockReason")
                }

                val firstCandidate = candidates.optJSONObject(0)
                val contentObj = firstCandidate?.optJSONObject("content")
                val parts = contentObj?.optJSONArray("parts")
                val responseText = buildString {
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val partObj = parts.optJSONObject(i) ?: continue
                            // Ignore internal thinking parts if returned by 2.5 models
                            if (partObj.optBoolean("thought", false)) continue
                            append(partObj.optString("text").orEmpty())
                            append("\n")
                        }
                    }
                }

                val parsedMap = parseIndexedTranslations(responseText, batch)
                if (parsedMap.isNotEmpty()) {
                    return parsedMap
                } else {
                    val finishReason = firstCandidate?.optString("finishReason").orEmpty()
                    throw IllegalStateException("No parsable lines from $modelName (finishReason=$finishReason)")
                }
            } catch (e: InvalidGeminiApiKeyException) {
                throw e
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                lastError = e
                Log.w(TAG, "Gemini batch failed on model $modelName: ${e.message}")
                if (e.message?.contains("API key not valid", ignoreCase = true) == true ||
                    e.message?.contains("API_KEY_INVALID", ignoreCase = true) == true
                ) {
                    throw InvalidGeminiApiKeyException("Invalid Gemini API key. Please check it in Settings.")
                }
            }
        }

        throw lastError ?: IllegalStateException("Failed to translate dialogue via Gemini API.")
    }

    /**
     * Fallback neural translator for lines or sub-batches where Gemini's hard safety filter
     * refuses to output adult/explicit anime dialogue.
     */
    private suspend fun requestFallbackBatchTranslation(
        batch: List<Pair<Int, String>>
    ): Map<Int, String> {
        val result = mutableMapOf<Int, String>()
        // Group into compact chunks of 15 lines separated by newlines with index markers
        val chunks = batch.chunked(15)
        for (chunk in chunks) {
            try {
                val joinedQuery = chunk.joinToString("\n") { (idx, text) ->
                    "[$idx] ${text.replace("\n", " ").trim()}"
                }
                val encoded = URLEncoder.encode(joinedQuery, "UTF-8")
                val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=en&tl=ar&dt=t&q=$encoded"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    .build()

                val response = NetworkClient.apiClient.newCall(req).await()
                val bodyStr = response.use { resp ->
                    if (!resp.isSuccessful) return@use ""
                    resp.body?.string().orEmpty()
                }
                if (bodyStr.isNotBlank()) {
                    val outerArray = JSONArray(bodyStr)
                    val sentencesArray = outerArray.optJSONArray(0)
                    if (sentencesArray != null) {
                        val combinedTranslated = buildString {
                            for (i in 0 until sentencesArray.length()) {
                                val seg = sentencesArray.optJSONArray(i)
                                if (seg != null && seg.length() > 0) {
                                    append(seg.optString(0))
                                }
                            }
                        }
                        val parsed = parseIndexedTranslations(combinedTranslated, chunk)
                        result.putAll(parsed)

                        // If line-by-line order matched without brackets
                        if (parsed.size < chunk.size) {
                            val NonEmptyLines = combinedTranslated.lines().map { it.trim() }.filter { it.isNotEmpty() }
                            if (NonEmptyLines.size == chunk.size) {
                                for (i in chunk.indices) {
                                    val id = chunk[i].first
                                    if (!result.containsKey(id)) {
                                        val cleaned = NonEmptyLines[i]
                                            .replace(Regex("""^[\u200E\u200F\s]*\[\s*\d+\s*\]\s*[:\-]?\s*"""), "")
                                            .trim()
                                        if (cleaned.isNotEmpty()) {
                                            result[id] = cleaned
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Fallback translation chunk failed: ${e.message}")
            }
        }
        return result
    }

    private fun parseIndexedTranslations(
        responseText: String,
        expectedBatch: List<Pair<Int, String>> = emptyList()
    ): Map<Int, String> {
        val result = mutableMapOf<Int, String>()
        // Matches: [12] text, **[12]** text, [12]: text, (12) text, or 12. text
        val bracketRegex = Regex("""^\s*[\[\(]\s*(\d+)\s*[\]\)]\s*[:\-–]?\s*(.+)$""")
        val numberedRegex = Regex("""^\s*(\d+)\s*[\.\):\-]\s*(.+)$""")
        val expectedIds = expectedBatch.map { it.first }.toSet()

        for (rawLine in responseText.lines()) {
            val cleanedLine = rawLine.replace(BIDI_CLEAN_REGEX, "").replace("**", "").trim()
            if (cleanedLine.isEmpty()) continue

            val bracketMatch = bracketRegex.find(cleanedLine)
            if (bracketMatch != null) {
                val id = bracketMatch.groupValues[1].toIntOrNull()
                val translated = bracketMatch.groupValues[2].trim()
                if (id != null && translated.isNotEmpty()) {
                    result[id] = translated
                    continue
                }
            }

            val numMatch = numberedRegex.find(cleanedLine)
            if (numMatch != null) {
                val id = numMatch.groupValues[1].toIntOrNull()
                val translated = numMatch.groupValues[2].trim()
                if (id != null && (expectedIds.isEmpty() || id in expectedIds) && translated.isNotEmpty()) {
                    result[id] = translated
                }
            }
        }
        return result
    }

    private fun findNthCommaIndex(text: String, n: Int): Int {
        var count = 0
        for (i in text.indices) {
            if (text[i] == ',') {
                count++
                if (count == n) return i
            }
        }
        return -1
    }

    private fun stripAssTags(raw: String): String {
        return raw
            .replace(Regex("""\{[^}]*\}"""), "")
            .replace("\\N", " ")
            .replace("\\n", " ")
            .replace("\\h", " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun stripHtmlAndAssTags(raw: String): String {
        return raw
            .replace(Regex("""\{[^}]*\}"""), "")
            .replace(Regex("""<[^>]*>"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
