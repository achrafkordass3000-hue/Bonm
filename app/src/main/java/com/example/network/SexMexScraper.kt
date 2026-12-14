package com.example.network

import android.util.Log
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class SexMexScenesPage(
    val scenes: List<StashScene>,
    val nextPageUrl: String? = null,
    val resolvedUrl: String? = null
)

data class SexMexSearchResult(
    val actors: List<StashPerformer>,
    val scenes: List<StashScene>,
    val nextPageUrl: String? = null
)

object SexMexScraper {
    private const val TAG = "SexMexScraper"
    private const val BASE_URL = "https://sexmex.xxx"
    const val SEXMEX_LOGO_URL = "https://stashdb.org/images/f55cf841-b26a-4499-83bb-fd39af87b442"
    const val ACTOR_CATALOG_ID_PREFIX = "sexmex_actor:"
    const val SEXMEX_CATALOG_NAME_SUFFIX = " (SexMex)"

    fun isSexMexActorId(id: String?): Boolean {
        return id?.trim()?.startsWith(ACTOR_CATALOG_ID_PREFIX, ignoreCase = true) == true
    }

    fun stripSexMexCatalogSuffix(name: String): String {
        val trimmed = name.trim()
        return if (trimmed.endsWith(SEXMEX_CATALOG_NAME_SUFFIX, ignoreCase = true)) {
            trimmed.dropLast(SEXMEX_CATALOG_NAME_SUFFIX.length).trim()
        } else {
            trimmed
        }
    }

    fun formatSexMexActorCatalogName(rawName: String): String {
        val clean = normalizePerformerName(stripSexMexCatalogSuffix(rawName))
            .ifBlank { stripSexMexCatalogSuffix(rawName) }
            .ifBlank { "Performer" }
        return "$clean$SEXMEX_CATALOG_NAME_SUFFIX"
    }

    fun buildSexMexActorId(rawPerformerId: String?, cleanName: String): String {
        val cleanRaw = rawPerformerId?.trim().orEmpty()
        val unwrapped = if (cleanRaw.startsWith(ACTOR_CATALOG_ID_PREFIX, ignoreCase = true)) {
            cleanRaw.substring(ACTOR_CATALOG_ID_PREFIX.length).trim()
        } else {
            cleanRaw
        }
        val ref = when {
            unwrapped.startsWith("http://", ignoreCase = true) ||
                unwrapped.startsWith("https://", ignoreCase = true) -> unwrapped
            unwrapped.startsWith("sexmex:", ignoreCase = true) -> unwrapped
            else -> {
                val slug = normalizePerformerName(stripSexMexCatalogSuffix(cleanName))
                    .lowercase()
                    .replace(Regex("[^a-z0-9]+"), "-")
                    .trim('-')
                    .ifBlank { "performer" }
                "sexmex:$slug"
            }
        }
        return "$ACTOR_CATALOG_ID_PREFIX$ref"
    }

    fun extractSexMexActorRef(actorStashDbId: String?): String? {
        val clean = actorStashDbId?.trim().orEmpty()
        if (!clean.startsWith(ACTOR_CATALOG_ID_PREFIX, ignoreCase = true)) return null
        return clean.substring(ACTOR_CATALOG_ID_PREFIX.length).trim().takeIf { it.isNotEmpty() }
    }

    // In-memory High-Performance Cache (10 min TTL for searches & scenes, 30 min for avatars)
    private data class CacheEntry<T>(val data: T, val timestamp: Long = System.currentTimeMillis()) {
        fun isValid(ttlMs: Long = 10 * 60 * 1000L): Boolean = System.currentTimeMillis() - timestamp < ttlMs
    }

    private val scenesPageCache = ConcurrentHashMap<String, CacheEntry<SexMexScenesPage>>()
    private val performerScenesCache = ConcurrentHashMap<String, CacheEntry<SexMexScenesPage>>()
    private val searchResultsCache = ConcurrentHashMap<String, CacheEntry<SexMexSearchResult>>()
    @Volatile
    private var latestScenesPageCache: CacheEntry<SexMexScenesPage>? = null

    // Pre-compiled fast Regexes to avoid full DOM overhead on single-value extractions
    private val FAST_CONTENTTHUMBS_REGEX = Regex("""src=[\"']([^\"']*contentthumbs[^\"']*)[\"']""", RegexOption.IGNORE_CASE)
    private val FAST_PICTURE_SRCSET_REGEX = Regex("""<picture[^>]*>[\s\S]*?<source[^>]+srcset=[\"']([^\"']+)[\"']""", RegexOption.IGNORE_CASE)
    private val NUMERIC_DATE_REGEX = Regex("""\b(\d{1,4})[/\.-](\d{1,2})[/\.-](\d{2,4})\b""")
    private val TEXT_MONTH_DATE_REGEX = Regex(
        """\b(?:(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\s+(\d{1,2}),?\s+(\d{4})|(\d{1,2})\s+(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?),?\s+(\d{4}))\b""",
        RegexOption.IGNORE_CASE
    )

    private fun extractCleanUrlFromSrcset(rawSrcset: String?): String? {
        if (rawSrcset.isNullOrBlank()) return null
        val candidates = rawSrcset.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (candidates.isEmpty()) return null
        val chosen = candidates.first()
            .substringBefore(" ")
            .substringBefore("\t")
            .trim()
        return chosen.ifEmpty { null }
    }

    private fun normalizeUrl(rawUrl: String?): String? {
        val cleaned = rawUrl?.trim()?.replace("&amp;", "&")?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true) -> cleaned
            cleaned.startsWith("//") -> "https:$cleaned"
            cleaned.startsWith("/") -> "$BASE_URL$cleaned"
            else -> "$BASE_URL/$cleaned"
        }
    }

    /**
     * Canonicalizes a SexMex scene URL into a stable, deterministic identifier:
     * forces https://sexmex.xxx host, strips query params/fragments, and trims trailing slashes.
     */
    fun canonicalizeSceneUrl(rawUrl: String?): String? {
        val normalized = normalizeUrl(rawUrl) ?: return null
        val noFragment = normalized.substringBefore("#").substringBefore("?").trim()
        val httpsUrl = when {
            noFragment.startsWith("http://", ignoreCase = true) -> "https://" + noFragment.substring(7)
            noFragment.startsWith("https://", ignoreCase = true) -> "https://" + noFragment.substring(8)
            else -> noFragment
        }
        val withoutScheme = httpsUrl.removePrefix("https://")
        val slashIdx = withoutScheme.indexOf('/')
        val rawHost = (if (slashIdx >= 0) withoutScheme.substring(0, slashIdx) else withoutScheme)
            .lowercase()
            .removePrefix("www.")
        val rawPath = if (slashIdx >= 0) withoutScheme.substring(slashIdx) else ""
        val cleanPath = rawPath.replace(Regex("/{2,}"), "/").trimEnd('/')
        return if (rawHost.isNotBlank()) "https://$rawHost$cleanPath" else httpsUrl.trimEnd('/')
    }

    private fun monthNameToNumber(monthName: String): String? {
        return when (monthName.take(3).lowercase()) {
            "jan" -> "01"
            "feb" -> "02"
            "mar" -> "03"
            "apr" -> "04"
            "may" -> "05"
            "jun" -> "06"
            "jul" -> "07"
            "aug" -> "08"
            "sep" -> "09"
            "oct" -> "10"
            "nov" -> "11"
            "dec" -> "12"
            else -> null
        }
    }

    private fun formatToYyyyMmDd(raw: String): String {
        val numericMatch = NUMERIC_DATE_REGEX.find(raw)
        if (numericMatch != null) {
            val p1 = numericMatch.groupValues[1]
            val p2 = numericMatch.groupValues[2]
            val p3 = numericMatch.groupValues[3]

            return if (p1.length == 4) {
                val n2 = p2.toIntOrNull() ?: 1
                val n3 = p3.toIntOrNull() ?: 1
                val (month, day) = if (n2 > 12 && n3 <= 12) Pair(p3, p2) else Pair(p2, p3)
                "$p1-${month.padStart(2, '0')}-${day.padStart(2, '0')}"
            } else if (p3.length == 4 || p3.length == 2) {
                val year = if (p3.length == 2) "20$p3" else p3
                val n1 = p1.toIntOrNull() ?: 1
                val n2 = p2.toIntOrNull() ?: 1
                val (month, day) = if (n1 > 12 && n2 <= 12) Pair(p2, p1) else Pair(p1, p2)
                "$year-${month.padStart(2, '0')}-${day.padStart(2, '0')}"
            } else {
                raw
            }
        }

        val textMatch = TEXT_MONTH_DATE_REGEX.find(raw)
        if (textMatch != null) {
            val m1 = textMatch.groupValues[1]
            if (m1.isNotEmpty()) {
                val month = monthNameToNumber(m1) ?: return raw
                val day = textMatch.groupValues[2].padStart(2, '0')
                val year = textMatch.groupValues[3]
                return "$year-$month-$day"
            } else {
                val day = textMatch.groupValues[4].padStart(2, '0')
                val month = monthNameToNumber(textMatch.groupValues[5]) ?: return raw
                val year = textMatch.groupValues[6]
                return "$year-$month-$day"
            }
        }

        return raw
    }

    private fun containsDatePattern(text: String): Boolean {
        return NUMERIC_DATE_REGEX.containsMatchIn(text) || TEXT_MONTH_DATE_REGEX.containsMatchIn(text)
    }

    private fun extractNextPageUrl(doc: org.jsoup.nodes.Document, currentUrl: String): String? {
        val selectors = listOf(
            "a[rel=next]",
            "ul.pagination li.active + li a",
            ".pagination li.active + li a",
            "a.next",
            "a.page-link[aria-label*=Next]",
            ".pagination a:containsOwn(Next)",
            ".pagination a:containsOwn(»)",
            ".pagination a:containsOwn(>)"
        )
        val normalizedCurrent = currentUrl.substringBefore("#").trimEnd('/')
        for (selector in selectors) {
            val el = doc.selectFirst(selector) ?: continue
            val rawHref = el.attr("abs:href").ifBlank { el.attr("href") }.trim()
            if (rawHref.isBlank() || rawHref == "#" || rawHref.startsWith("javascript:", ignoreCase = true)) continue
            val fullUrl = normalizeUrl(rawHref) ?: continue
            if (fullUrl.substringBefore("#").trimEnd('/') != normalizedCurrent) {
                return fullUrl
            }
        }
        return null
    }

    // Common first/last name tokens to split unspaced single-token model slugs when context text is absent
    private val KNOWN_NAME_TOKENS = setOf(
        "hilary", "hillary", "rhodes", "pamela", "rios", "karely", "ruiz", "mia", "marin",
        "alex", "alexa", "alexia", "coal", "luna", "bell", "bella", "violet", "myers",
        "veronica", "leal", "daniela", "andrea", "camila", "valeria", "sofia", "sophia",
        "natalia", "natalie", "gabriela", "fernanda", "paola", "karla", "carla", "laura",
        "monica", "jessica", "vanessa", "melissa", "stephanie", "victoria", "alejandra",
        "mariana", "carolina", "adriana", "diana", "elena", "lucia", "sara", "sarah",
        "claudia", "patricia", "veronika", "katya", "alison", "allison", "ashley", "amber",
        "amanda", "nicole", "rachel", "rebecca", "samantha", "tiffany", "wendy", "yvonne",
        "zoe", "angie", "angel", "brenda", "carmen", "cecilia", "celeste", "cynthia",
        "dalila", "deborah", "dulce", "erika", "esmeralda", "estefania", "estrelita",
        "estrella", "eva", "fabiola", "fatima", "florencia", "genesis", "giselle", "gloria",
        "guadalupe", "helena", "irene", "isabela", "isabella", "ivanna", "jacqueline",
        "jimena", "ximena", "julieta", "juliana", "karen", "karina", "kimberly", "leticia",
        "liliana", "lorena", "lourdes", "lucero", "magdalena", "maite", "marcela",
        "margarita", "maria", "marisol", "martha", "mayra", "michelle", "miriam", "nadia",
        "nancy", "naomi", "noemi", "olga", "paloma", "pauline", "paulina", "perla", "pilar",
        "raquel", "regina", "renata", "rocio", "rosa", "rosario", "roxana", "rubi", "ruby",
        "sabrina", "salma", "sandra", "selena", "silvia", "sonia", "susana", "tamara",
        "tatiana", "teresa", "valentina", "viviana", "wanda", "wendolyn", "yazmin", "yasmin",
        "yesenia", "yolanda", "zaira", "zulema", "alba", "aria", "chloe", "crystal",
        "krystal", "elisa", "gina", "kendra", "misty", "sienna", "sierra", "stella",
        "tania", "tanya", "yuri", "nappi", "calvo", "stone", "blair", "morgan", "monroe",
        "garcia", "martinez", "lopez", "gonzalez", "hernandez", "perez", "sanchez",
        "ramirez", "torres", "flores", "rivera", "gomez", "diaz", "cruz", "morales",
        "reyes", "gutierrez", "ortiz", "chavez", "ramos", "vargas", "castillo", "jimenez",
        "moreno", "romero", "herrera", "medina", "aguilar", "vega", "castro", "mendoza",
        "alvarez", "silva", "rojas", "contreras", "delgado", "cervantes", "cortez", "cortes",
        "rodriguez", "rodrigues", "campos", "mendez", "navarro", "molina", "cabrera",
        "ortega", "soto", "solis", "salazar", "ibarra", "villanueva", "santos", "guerrero",
        "love", "star", "rose", "jade", "sky", "skye", "marie", "lynn", "lee", "mae",
        "rae", "ann", "anne", "jane", "jean", "kay", "leigh", "lou", "sue", "joy",
        "grace", "faith", "hope", "rey", "gold"
    )

    private val ROLE_PREFIX_REGEX = Regex(
        "^(?:featuring|feat\\.?|ft\\.?|starring|with|models?|performers?|actress(?:es)?|cast)\\s*[:\\-]?\\s+",
        RegexOption.IGNORE_CASE
    )

    private val NON_PERFORMER_LABELS = setOf(
        "model", "models", "all models", "view all models", "more models", "top models",
        "featured models", "sexmex", "sex mex", "updates", "all updates", "videos",
        "movies", "scenes", "tags", "categories", "join", "join now", "login", "sign in",
        "tour", "home", "latest", "popular", "search", "more", "next", "prev", "previous",
        "watch now", "full video", "trailer"
    )

    internal fun isGenericNonPerformerLabel(input: String): Boolean {
        val clean = input.replace(Regex("\\s+"), " ").trim().lowercase()
        if (clean.length < 3) return true
        if (clean in NON_PERFORMER_LABELS) return true
        if (clean.all { it.isDigit() || !it.isLetterOrDigit() }) return true
        if (containsDatePattern(clean)) return true
        return false
    }

    internal fun isNonPerformerModelHref(rawHref: String): Boolean {
        val clean = rawHref.trim().substringBefore("#").lowercase()
        if (clean.isEmpty()) return false
        val withoutQuery = clean.substringBefore("?").trimEnd('/')
        if (withoutQuery.endsWith("/models") ||
            withoutQuery.endsWith("/models.html") ||
            withoutQuery.endsWith("/model") ||
            withoutQuery.endsWith("/model.html")
        ) {
            return true
        }
        val query = clean.substringAfter("?", "")
        if (query.isNotEmpty() &&
            !withoutQuery.substringAfterLast("/").let { it.isNotBlank() && it != "models" && it != "models.html" && it != "model" }
        ) {
            return true
        }
        return false
    }

    private fun collapseAlphanumeric(input: String): String {
        return input.lowercase().replace(Regex("[^a-z0-9]"), "")
    }

    private fun toCleanTitleCase(input: String): String {
        return input.trim()
            .replace(Regex("\\s+"), " ")
            .split(" ")
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.lowercase().replaceFirstChar { c -> c.uppercase() }
            }
    }

    /**
     * Normalizes a raw performer name (whether from URL slug, link text, or DB) and splits
     * concatenated single-word names (e.g. "HILARYRHODES" or "hilaryrhodes" -> "Hilary Rhodes")
     * using context text, lookup dictionaries, camelCase, and known name token boundaries.
     */
    fun normalizePerformerName(
        rawInput: String,
        spacedLookup: Map<String, String> = emptyMap(),
        contextTexts: List<String> = emptyList()
    ): String {
        val decoded = try {
            java.net.URLDecoder.decode(rawInput, "UTF-8")
        } catch (_: Exception) {
            rawInput
        }.replace(ROLE_PREFIX_REGEX, "").trim()

        // 1. Replace separators and split camelCase (e.g., "HilaryRhodes" -> "Hilary Rhodes")
        val preCleaned = decoded
            .replace("-", " ")
            .replace("_", " ")
            .replace(".", " ")
            .replace("+", " ")
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1 $2")
            .replace(Regex("\\s+"), " ")
            .trim()
            .replace(ROLE_PREFIX_REGEX, "")
            .trim()

        if (preCleaned.isEmpty()) return ""

        // If it already has a space between words, format cleanly in Title Case
        if (preCleaned.contains(" ")) {
            return toCleanTitleCase(preCleaned)
        }

        val collapsed = collapseAlphanumeric(preCleaned)
        if (collapsed.length < 5) {
            return toCleanTitleCase(preCleaned)
        }

        // 2. Check page/title spaced lookup dictionary
        spacedLookup[collapsed]?.let { matchedSpaced ->
            if (matchedSpaced.contains(" ")) {
                return toCleanTitleCase(matchedSpaced)
            }
        }

        // 3. Search context texts (scene title, description, full page text) for any valid split point
        for (i in 3..(preCleaned.length - 3)) {
            val left = preCleaned.substring(0, i)
            val right = preCleaned.substring(i)
            val spacedPattern = Regex("""\b${Regex.escape(left)}[\s\-_]+${Regex.escape(right)}\b""", RegexOption.IGNORE_CASE)
            if (contextTexts.any { ctx -> ctx.isNotBlank() && spacedPattern.containsMatchIn(ctx) }) {
                return toCleanTitleCase("$left $right")
            }
        }

        // 4. Check known first/last name token boundary (e.g., "hilary" + "rhodes")
        val lower = collapsed
        var bestSplitIndex = -1
        var bestScore = 0
        for (i in 3..(lower.length - 3)) {
            val left = lower.substring(0, i)
            val right = lower.substring(i)
            val leftKnown = left in KNOWN_NAME_TOKENS
            val rightKnown = right in KNOWN_NAME_TOKENS
            val score = when {
                leftKnown && rightKnown -> 3
                leftKnown && left.length >= 4 -> 2
                rightKnown && right.length >= 4 -> 2
                else -> 0
            }
            if (score > bestScore) {
                bestScore = score
                bestSplitIndex = i
            }
        }
        if (bestSplitIndex > 0) {
            val left = lower.substring(0, bestSplitIndex)
            val right = lower.substring(bestSplitIndex)
            return toCleanTitleCase("$left $right")
        }

        return toCleanTitleCase(preCleaned)
    }

    private fun extractCandidateNameFromLink(
        linkEl: org.jsoup.nodes.Element,
        spacedLookup: Map<String, String> = emptyMap(),
        contextTexts: List<String> = emptyList()
    ): String? {
        val href = linkEl.attr("abs:href").ifBlank { linkEl.attr("href") }
        if (isNonPerformerModelHref(href) && !linkEl.hasClass("modelnamesut")) return null

        val linkText = linkEl.wholeText().replace(Regex("\\s+"), " ").trim()
            .ifEmpty { linkEl.text().trim() }
            .replace(ROLE_PREFIX_REGEX, "")
            .trim()
            .takeIf { it.length > 1 && !isGenericNonPerformerLabel(it) }

        val titleAttr = linkEl.attr("title").replace(Regex("\\s+"), " ").trim()
            .replace(ROLE_PREFIX_REGEX, "")
            .trim()
            .takeIf { it.length > 1 && !isGenericNonPerformerLabel(it) }

        val imgAlt = linkEl.selectFirst("img")?.attr("alt")?.replace(Regex("\\s+"), " ")?.trim()
            ?.replace(ROLE_PREFIX_REGEX, "")
            ?.trim()
            ?.takeIf { it.length > 1 && !isGenericNonPerformerLabel(it) }

        val slugCandidate = if ((href.contains("/models/", ignoreCase = true) || href.contains("/model/", ignoreCase = true)) &&
            !isNonPerformerModelHref(href)
        ) {
            href.substringBefore("?").trimEnd('/')
                .substringAfterLast("/")
                .substringBefore(".html")
                .takeIf { it.isNotBlank() && !isGenericNonPerformerLabel(it) && !it.all { ch -> ch.isDigit() } }
        } else null

        val rawCandidates = listOfNotNull(linkText, titleAttr, imgAlt, slugCandidate)
        if (rawCandidates.isEmpty()) return null

        // Normalize all candidates and prefer one that resolves with a space between first & last name
        val normalizedCandidates = rawCandidates
            .map { normalizePerformerName(it, spacedLookup, contextTexts) }
            .filter { it.length > 2 && !isGenericNonPerformerLabel(it) }

        return normalizedCandidates.firstOrNull { it.contains(" ") }
            ?: normalizedCandidates.firstOrNull()
    }

    suspend fun scrapeSexMexPageWithPagination(
        pageUrl: String,
        forceRefresh: Boolean = false
    ): SexMexScenesPage {
        return scrapeSexMexPageWithPaginationInternal(
            pageUrl = pageUrl,
            forceRefresh = forceRefresh,
            extraSpacedLookup = emptyMap()
        )
    }

    private suspend fun scrapeSexMexPageWithPaginationInternal(
        pageUrl: String,
        forceRefresh: Boolean = false,
        extraSpacedLookup: Map<String, String> = emptyMap()
    ): SexMexScenesPage {
        if (!forceRefresh && extraSpacedLookup.isEmpty()) {
            scenesPageCache[pageUrl]?.takeIf { it.isValid() }?.let {
                return it.data
            }
        }

        val scenes = mutableListOf<StashScene>()
        var nextPageUrl: String? = null
        try {
            val html = NetworkClient.getHtml(pageUrl)
            if (html.isNotEmpty()) {
                val doc = Jsoup.parse(html, pageUrl)
                scenes.addAll(parseScenesFromHtml(doc, pageUrl, extraSpacedLookup))
                nextPageUrl = extractNextPageUrl(doc, pageUrl)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error scraping SexMex page: $pageUrl", e)
        }

        val distinctScenes = scenes.distinctBy { it.id }
        val pageResult = SexMexScenesPage(distinctScenes, nextPageUrl)
        if (distinctScenes.isNotEmpty() && extraSpacedLookup.isEmpty()) {
            scenesPageCache[pageUrl] = CacheEntry(pageResult)
        }
        return pageResult
    }

    internal fun resolveBestModelUrlFromSearchHtml(
        html: String,
        baseUrl: String,
        performerName: String
    ): String? {
        if (html.isBlank() || performerName.isBlank()) return null
        val cleanName = normalizePerformerName(performerName).ifBlank { performerName.trim() }
        val normQuery = collapseAlphanumeric(cleanName)
        if (normQuery.length < 2) return null

        val doc = Jsoup.parse(html, baseUrl)
        val pageText = doc.text()
        val spacedLookup = mutableMapOf<String, String>()
        if (cleanName.contains(" ")) {
            spacedLookup[normQuery] = toCleanTitleCase(cleanName)
        }

        val candidates = mutableListOf<Pair<Int, String>>()
        for (link in doc.select("a[href*='/models/'], a[href*='/model/'], a.modelnamesut")) {
            val href = link.attr("abs:href").ifBlank { link.attr("href") }
            if (isNonPerformerModelHref(href)) continue
            val fullUrl = normalizeUrl(href) ?: continue
            val resolvedName = extractCandidateNameFromLink(link, spacedLookup, listOf(cleanName, pageText)).orEmpty()
            val slug = fullUrl.substringBefore("?").substringBefore("#").trimEnd('/')
                .substringAfterLast("/").substringBefore(".html")
            val normName = collapseAlphanumeric(resolvedName)
            val normSlug = collapseAlphanumeric(slug)

            val score = when {
                normName == normQuery || normSlug == normQuery -> 100
                (normName.contains(normQuery) || normSlug.contains(normQuery)) && normQuery.length >= 3 -> 70
                (normQuery.contains(normName) && normName.length >= 4) ||
                    (normQuery.contains(normSlug) && normSlug.length >= 4) -> 50
                else -> 0
            }
            if (score > 0) {
                candidates.add(score to fullUrl)
            }
        }

        return candidates.maxByOrNull { it.first }?.second
    }

    private fun ensurePerformerPresentOnScenes(
        scenes: List<StashScene>,
        cleanPerformerName: String,
        resolvedModelUrl: String? = null
    ): List<StashScene> {
        if (cleanPerformerName.isBlank()) return scenes
        val targetCollapsed = collapseAlphanumeric(cleanPerformerName)
        val slug = cleanPerformerName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        val fallbackId = resolvedModelUrl?.takeIf { it.isNotBlank() }
            ?: "sexmex:${slug.ifBlank { UUID.randomUUID().toString() }}"
        val fallbackPerformer = StashPerformer(
            id = fallbackId,
            name = cleanPerformerName,
            gender = "FEMALE",
            imageUrl = null
        )
        return scenes.map { scene ->
            if (scene.femalePerformers.isEmpty()) {
                scene.copy(femalePerformers = listOf(fallbackPerformer))
            } else if (cleanPerformerName.contains(" ") && targetCollapsed.length >= 4) {
                val upgraded = scene.femalePerformers.map { perf ->
                    if (collapseAlphanumeric(perf.name) == targetCollapsed && !perf.name.contains(" ")) {
                        perf.copy(name = cleanPerformerName)
                    } else {
                        perf
                    }
                }
                if (upgraded != scene.femalePerformers) scene.copy(femalePerformers = upgraded) else scene
            } else {
                scene
            }
        }
    }

    suspend fun scrapePerformerScenes(
        performerName: String,
        rawPerformerId: String? = null,
        forceRefresh: Boolean = false
    ): SexMexScenesPage {
        val cleanName = normalizePerformerName(performerName).ifBlank { performerName.trim() }
        if (cleanName.isBlank()) return SexMexScenesPage(emptyList(), null, null)

        val directUrlCandidate = rawPerformerId?.trim()
            ?.takeIf {
                (it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)) &&
                    it.contains("sexmex", ignoreCase = true)
            }

        val performerSpacedLookup = buildMap {
            if (cleanName.contains(" ")) {
                val key = collapseAlphanumeric(cleanName)
                if (key.length >= 4) put(key, toCleanTitleCase(cleanName))
            }
        }

        val cacheKey = "${cleanName.lowercase()}|${directUrlCandidate.orEmpty().lowercase()}"
        if (!forceRefresh) {
            performerScenesCache[cacheKey]?.takeIf { it.isValid() }?.let {
                return it.data
            }
        }

        // 1. Direct SexMex performer profile URL if already known
        if (!directUrlCandidate.isNullOrBlank()) {
            val directPage = scrapeSexMexPageWithPaginationInternal(
                pageUrl = directUrlCandidate,
                forceRefresh = forceRefresh,
                extraSpacedLookup = performerSpacedLookup
            )
            if (directPage.scenes.isNotEmpty()) {
                val result = SexMexScenesPage(
                    scenes = ensurePerformerPresentOnScenes(directPage.scenes, cleanName, directUrlCandidate),
                    nextPageUrl = directPage.nextPageUrl,
                    resolvedUrl = directUrlCandidate
                )
                performerScenesCache[cacheKey] = CacheEntry(result)
                return result
            }
        }

        val normQuery = collapseAlphanumeric(cleanName)
        var searchDirectScenes: List<StashScene> = emptyList()
        var searchDirectNextPage: String? = null

        // 2. Search SexMex tour/search.php and resolve best matching /models/ profile URL
        try {
            val searchUrl = "$BASE_URL/tour/search.php?query=${URLEncoder.encode(cleanName, "UTF-8")}"
            Log.d(TAG, "Searching SexMex performer scenes: $searchUrl")
            val html = NetworkClient.getHtml(searchUrl)
            if (html.isNotEmpty()) {
                val matchedModelUrl = resolveBestModelUrlFromSearchHtml(html, searchUrl, cleanName)
                if (!matchedModelUrl.isNullOrBlank()) {
                    val modelPage = scrapeSexMexPageWithPaginationInternal(
                        pageUrl = matchedModelUrl,
                        forceRefresh = forceRefresh,
                        extraSpacedLookup = performerSpacedLookup
                    )
                    if (modelPage.scenes.isNotEmpty()) {
                        val result = SexMexScenesPage(
                            scenes = ensurePerformerPresentOnScenes(modelPage.scenes, cleanName, matchedModelUrl),
                            nextPageUrl = modelPage.nextPageUrl,
                            resolvedUrl = matchedModelUrl
                        )
                        performerScenesCache[cacheKey] = CacheEntry(result)
                        return result
                    }
                }
                val doc = Jsoup.parse(html, searchUrl)
                searchDirectScenes = parseScenesFromHtml(doc, searchUrl, performerSpacedLookup).distinctBy { it.id }
                searchDirectNextPage = extractNextPageUrl(doc, searchUrl)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error searching SexMex performer '$cleanName'", e)
        }

        // 3. Direct slug URL fallbacks (e.g., /tour/models/hilaryrhodes.html)
        val collapsedSlug = normQuery
        val hyphenSlug = cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        val underscoreSlug = cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        val candidateModelUrls = linkedSetOf<String>().apply {
            if (collapsedSlug.isNotBlank()) add("$BASE_URL/tour/models/$collapsedSlug.html")
            if (hyphenSlug.isNotBlank()) add("$BASE_URL/tour/models/$hyphenSlug.html")
            if (underscoreSlug.isNotBlank()) add("$BASE_URL/tour/models/$underscoreSlug.html")
            if (collapsedSlug.isNotBlank()) add("$BASE_URL/tour/models/$collapsedSlug/")
        }

        for (candidateUrl in candidateModelUrls) {
            val page = scrapeSexMexPageWithPaginationInternal(
                pageUrl = candidateUrl,
                forceRefresh = forceRefresh,
                extraSpacedLookup = performerSpacedLookup
            )
            if (page.scenes.isNotEmpty()) {
                val result = SexMexScenesPage(
                    scenes = ensurePerformerPresentOnScenes(page.scenes, cleanName, candidateUrl),
                    nextPageUrl = page.nextPageUrl,
                    resolvedUrl = candidateUrl
                )
                performerScenesCache[cacheKey] = CacheEntry(result)
                return result
            }
        }

        // 4. Fallback to verified matching scenes parsed from SexMex search page
        val filteredSearchScenes = if (normQuery.length >= 3) {
            searchDirectScenes.filter { scene ->
                scene.femalePerformers.any { perf ->
                    val normPerf = collapseAlphanumeric(perf.name)
                    normPerf == normQuery || normPerf.contains(normQuery) || normQuery.contains(normPerf)
                } || (scene.femalePerformers.isEmpty() && (
                    collapseAlphanumeric(scene.title).contains(normQuery) ||
                        collapseAlphanumeric(scene.details.orEmpty()).contains(normQuery)
                    ))
            }
        } else {
            searchDirectScenes
        }

        val finalPage = SexMexScenesPage(
            scenes = ensurePerformerPresentOnScenes(filteredSearchScenes, cleanName),
            nextPageUrl = searchDirectNextPage,
            resolvedUrl = null
        )
        if (finalPage.scenes.isNotEmpty()) {
            performerScenesCache[cacheKey] = CacheEntry(finalPage)
        }
        return finalPage
    }

    internal fun parseSexMexSearchHtml(
        html: String,
        baseUrl: String,
        query: String
    ): SexMexSearchResult {
        if (html.isBlank()) return SexMexSearchResult(emptyList(), emptyList(), null)
        val doc = Jsoup.parse(html, baseUrl)
        val scenes = parseScenesFromHtml(doc, baseUrl).distinctBy { it.id }
        val nextPageUrl = extractNextPageUrl(doc, baseUrl)

        val cleanQuery = query.trim()
        val normQuery = collapseAlphanumeric(cleanQuery)
        val queryTokens = cleanQuery.lowercase()
            .split(Regex("\\s+"))
            .map { collapseAlphanumeric(it) }
            .filter { it.length >= 2 }

        val pageText = doc.text()
        val spacedLookup = mutableMapOf<String, String>()
        if (cleanQuery.contains(" ")) {
            spacedLookup[normQuery] = toCleanTitleCase(cleanQuery)
        }

        // Collect all performers with relevance scores (keyed by collapsed alphanumeric name)
        data class ActorCandidate(
            val performer: StashPerformer,
            val score: Int,
            val hasDirectProfileUrl: Boolean
        )
        val actorMap = LinkedHashMap<String, ActorCandidate>()

        fun computeActorScore(name: String, slugOrUrl: String = ""): Int {
            val normName = collapseAlphanumeric(name)
            val normSlug = collapseAlphanumeric(slugOrUrl)
            if (normName.length < 2) return 0
            if (normQuery.isEmpty()) return 10
            return when {
                normName == normQuery || normSlug == normQuery -> 100
                normName.startsWith(normQuery) || normSlug.startsWith(normQuery) -> 85
                normQuery.length >= 2 && (normName.contains(normQuery) || normSlug.contains(normQuery)) -> 70
                queryTokens.isNotEmpty() && queryTokens.all { tok -> normName.contains(tok) || normSlug.contains(tok) } -> 65
                queryTokens.any { tok -> tok.length >= 3 && (normName.contains(tok) || normSlug.contains(tok)) } -> 45
                normQuery.length >= 4 && (normQuery.contains(normName) && normName.length >= 4) -> 40
                else -> 0
            }
        }

        fun offerActor(name: String, profileUrl: String?, avatarUrl: String?, fromDirectModelLink: Boolean) {
            val cleanName = normalizePerformerName(name, spacedLookup, listOf(cleanQuery, pageText)).trim()
            val key = collapseAlphanumeric(cleanName)
            if (cleanName.length <= 2 || key.length < 3 || isGenericNonPerformerLabel(cleanName)) return

            val slugFromUrl = profileUrl?.substringAfterLast("/")?.substringBefore(".html")?.substringBefore("?").orEmpty()
            val relevance = computeActorScore(cleanName, slugFromUrl)
            // Keep actors that either match the query OR came directly from a dedicated /models/ search result card
            val effectiveScore = when {
                relevance > 0 -> relevance + if (fromDirectModelLink) 5 else 0
                fromDirectModelLink && scenes.isEmpty() -> 20
                else -> 0
            }
            if (effectiveScore <= 0) return

            val slug = cleanName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            val performerId = profileUrl?.takeIf { it.isNotBlank() } ?: "sexmex:${slug.ifBlank { key }}"
            val candidate = ActorCandidate(
                performer = StashPerformer(
                    id = performerId,
                    name = cleanName,
                    gender = "FEMALE",
                    imageUrl = avatarUrl?.takeIf { it.isNotBlank() },
                    isJavStash = false
                ),
                score = effectiveScore,
                hasDirectProfileUrl = !profileUrl.isNullOrBlank()
            )
            val existing = actorMap[key]
            if (existing == null ||
                candidate.score > existing.score ||
                (candidate.hasDirectProfileUrl && !existing.hasDirectProfileUrl) ||
                (existing.performer.imageUrl.isNullOrBlank() && !candidate.performer.imageUrl.isNullOrBlank())
            ) {
                val mergedAvatar = candidate.performer.imageUrl ?: existing?.performer?.imageUrl
                val mergedId = if (candidate.hasDirectProfileUrl) {
                    candidate.performer.id
                } else {
                    existing?.performer?.id ?: candidate.performer.id
                }
                val mergedName = if (cleanName.contains(" ")) cleanName else (existing?.performer?.name ?: cleanName)
                actorMap[key] = ActorCandidate(
                    performer = candidate.performer.copy(id = mergedId, name = mergedName, imageUrl = mergedAvatar),
                    score = maxOf(candidate.score, existing?.score ?: 0),
                    hasDirectProfileUrl = candidate.hasDirectProfileUrl || (existing?.hasDirectProfileUrl == true)
                )
            }
        }

        // 1. Extract model links directly from search HTML
        for (link in doc.select("a[href*='/models/'], a.modelnamesut")) {
            val href = link.attr("abs:href").ifBlank { link.attr("href") }
            if (href.isBlank() || isNonPerformerModelHref(href) || href.contains("/updates/", ignoreCase = true)) {
                continue
            }
            val fullUrl = normalizeUrl(href)
            val resolvedName = extractCandidateNameFromLink(link, spacedLookup, listOf(cleanQuery, pageText)) ?: continue
            val rawImg = extractCleanUrlFromSrcset(link.selectFirst("picture source")?.attr("srcset"))
                ?: link.selectFirst("img")?.let { img -> img.attr("data-src").ifBlank { img.attr("src") } }
            val avatarUrl = normalizeUrl(rawImg)
            offerActor(
                name = resolvedName,
                profileUrl = fullUrl,
                avatarUrl = avatarUrl,
                fromDirectModelLink = true
            )
        }

        // 2. Also include matching performers parsed from returned scenes
        for (scene in scenes) {
            for (perf in scene.femalePerformers) {
                offerActor(
                    name = perf.name,
                    profileUrl = perf.id.takeIf { it.startsWith("http", ignoreCase = true) },
                    avatarUrl = perf.imageUrl,
                    fromDirectModelLink = false
                )
            }
        }

        val rankedActors = actorMap.values
            .sortedWith(
                compareByDescending<ActorCandidate> { it.score }
                    .thenByDescending { it.hasDirectProfileUrl }
                    .thenBy { it.performer.name.lowercase() }
            )
            .map { it.performer }

        return SexMexSearchResult(
            actors = rankedActors,
            scenes = scenes,
            nextPageUrl = nextPageUrl
        )
    }

    suspend fun searchSexMexActorsAndScenes(query: String): SexMexSearchResult {
        val cleanQuery = query.trim()
        if (cleanQuery.length < 2) return SexMexSearchResult(emptyList(), emptyList(), null)

        val cacheKey = cleanQuery.lowercase()
        searchResultsCache[cacheKey]?.takeIf { it.isValid() }?.let {
            return it.data
        }

        val searchUrl = "$BASE_URL/tour/search.php?query=${URLEncoder.encode(cleanQuery, "UTF-8")}"
        Log.d(TAG, "Searching SexMex actors & scenes: $searchUrl")
        val html = NetworkClient.getHtml(searchUrl)
        if (html.isBlank()) {
            return SexMexSearchResult(emptyList(), emptyList(), null)
        }

        val result = parseSexMexSearchHtml(html, searchUrl, cleanQuery)
        if (result.actors.isNotEmpty() || result.scenes.isNotEmpty()) {
            searchResultsCache[cacheKey] = CacheEntry(result)
        }
        return result
    }

    suspend fun getSexMexScenesWithPagination(forceRefresh: Boolean = false): SexMexScenesPage {
        if (!forceRefresh) {
            latestScenesPageCache?.takeIf { it.isValid(5 * 60 * 1000L) }?.let {
                return it.data
            }
        }

        val scenes = mutableListOf<StashScene>()
        var nextPageUrl: String? = null
        val candidateUrls = listOf(
            "$BASE_URL/tour/categories/movies.html",
            "$BASE_URL/tour/"
        )
        for (url in candidateUrls) {
            try {
                Log.d(TAG, "Fetching latest SexMex scenes from: $url")
                val html = NetworkClient.getHtml(url)
                if (html.isNotEmpty()) {
                    val doc = Jsoup.parse(html, url)
                    val parsed = parseScenesFromHtml(doc, url)
                    if (parsed.isNotEmpty()) {
                        scenes.addAll(parsed)
                        nextPageUrl = extractNextPageUrl(doc, url)
                        break
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error fetching latest SexMex scenes from $url", e)
            }
        }

        val distinct = scenes.distinctBy { it.id }
        val pageResult = SexMexScenesPage(distinct, nextPageUrl)
        if (distinct.isNotEmpty()) {
            latestScenesPageCache = CacheEntry(pageResult)
        }
        return pageResult
    }

    suspend fun getLatestSexMexScenes(forceRefresh: Boolean = false): List<StashScene> {
        return getSexMexScenesWithPagination(forceRefresh = forceRefresh).scenes
    }

    internal fun parseScenesHtml(
        html: String,
        sourceUrl: String,
        extraSpacedLookup: Map<String, String> = emptyMap()
    ): List<StashScene> {
        if (html.isBlank()) return emptyList()
        return parseScenesFromHtml(Jsoup.parse(html, sourceUrl), sourceUrl, extraSpacedLookup)
    }

    private fun resolveSingleSceneCardContainer(
        link: org.jsoup.nodes.Element,
        targetSceneUrl: String
    ): org.jsoup.nodes.Element? {
        var bestContainer: org.jsoup.nodes.Element? = null
        var bestScore = Int.MIN_VALUE

        for (parent in link.parents()) {
            val tag = parent.tagName().lowercase()
            if (tag in setOf("html", "body", "main", "header", "nav", "footer", "form")) break

            val sceneLinksInParent = parent.select("a[href*='/updates/'], a[href*='/tour/updates/']")
            val distinctSceneUrls = HashSet<String>(4)
            var exceedsSingleScene = false
            for (sLink in sceneLinksInParent) {
                val sHref = sLink.attr("abs:href").ifEmpty { sLink.attr("href") }
                val canon = canonicalizeSceneUrl(sHref) ?: continue
                distinctSceneUrls.add(canon)
                if (distinctSceneUrls.size > 1) {
                    exceedsSingleScene = true
                    break
                }
            }
            if (exceedsSingleScene) break
            if (targetSceneUrl !in distinctSceneUrls) continue

            val classNames = parent.classNames()
            val hasMultiGridClass = classNames.any { cls ->
                val c = cls.lowercase()
                c == "thumbs" || c == "updates-grid" || c == "models-grid" || c == "row"
            }
            if (hasMultiGridClass) break

            val isCardCandidate = tag == "article" ||
                tag == "li" ||
                classNames.any { cls ->
                    val c = cls.lowercase()
                    c.startsWith("col-") ||
                        c.contains("scene-card") ||
                        c.contains("update_block") ||
                        c.contains("update-block") ||
                        c.contains("update_item") ||
                        c.contains("update-item") ||
                        c.contains("update_box") ||
                        c.contains("video-card") ||
                        c == "card" ||
                        c == "item" ||
                        c == "update" ||
                        c == "thumb" ||
                        c == "update_thumb"
                } ||
                parent.selectFirst(".scene-date, .update-date, a[href*='/models/'], a[href*='/model/'], a.modelnamesut") != null

            if (!isCardCandidate) continue

            val hasModelMetadata = parent.selectFirst(
                "a[href*='/models/'], a[href*='/model/'], a.modelnamesut, .modelnamesut, .update_models, .scene-models"
            ) != null
            val hasDateOrTitle = parent.selectFirst(
                ".scene-date, .update-date, time, .date, h3, h4, h5, .scene-title, .update-title"
            ) != null
            val isInnerThumbOnly = classNames.any { it.equals("update_thumb", ignoreCase = true) || it.equals("thumb", ignoreCase = true) }

            var score = 0
            if (hasModelMetadata) score += 4
            if (hasDateOrTitle) score += 2
            if (tag == "article" || classNames.any {
                    val c = it.lowercase()
                    c.startsWith("col-") || c.contains("card") || c.contains("update_block") || c.contains("update_item") || c == "item"
                }
            ) {
                score += 3
            }
            if (isInnerThumbOnly && !hasModelMetadata) score -= 2

            if (score >= bestScore) {
                bestScore = score
                bestContainer = parent
            }
        }

        val safeDirectParent = link.parent()?.takeIf { parentEl ->
            val parentLinks = parentEl.select("a[href*='/updates/'], a[href*='/tour/updates/']")
            val urls = HashSet<String>(4)
            for (sLink in parentLinks) {
                val canon = canonicalizeSceneUrl(sLink.attr("abs:href").ifEmpty { sLink.attr("href") }) ?: continue
                urls.add(canon)
                if (urls.size > 1) return@takeIf false
            }
            true
        }
        return bestContainer ?: safeDirectParent ?: link
    }

    private fun parseScenesFromHtml(
        doc: org.jsoup.nodes.Document,
        sourceUrl: String,
        extraSpacedLookup: Map<String, String> = emptyMap()
    ): List<StashScene> {
        val scenes = mutableListOf<StashScene>()
        val updateLinks = doc.select("a[href*='/updates/'], a[href*='/tour/updates/']")
        val seenUrls = mutableSetOf<String>()
        val pageText = doc.text()

        // Build a page-wide lookup of spaced model names -> collapsed alphanumeric key
        val pageSpacedLookup = HashMap<String, String>(extraSpacedLookup)
        for (modelEl in doc.select("a[href*='/models/'], a[href*='/model/'], a.modelnamesut")) {
            val href = modelEl.attr("abs:href").ifBlank { modelEl.attr("href") }
            if (isNonPerformerModelHref(href) && !modelEl.hasClass("modelnamesut")) continue
            val candidates = listOf(
                modelEl.text().trim(),
                modelEl.attr("title").trim(),
                modelEl.selectFirst("img")?.attr("alt")?.trim().orEmpty()
            )
            for (cand in candidates) {
                val cleanedCand = cand.replace(ROLE_PREFIX_REGEX, "").trim()
                if (cleanedCand.contains(" ") && cleanedCand.length in 4..60 && !isGenericNonPerformerLabel(cleanedCand)) {
                    val splitParts = cleanedCand.split(Regex(",|\\s+&\\s+|\\s+and\\s+|\\s+And\\s+|\\s+feat\\.?\\s+|\\s*-\\s*"))
                    for (part in splitParts) {
                        val trimmed = part.trim()
                        if (trimmed.contains(" ") && trimmed.length in 4..40 && !isGenericNonPerformerLabel(trimmed)) {
                            val key = collapseAlphanumeric(trimmed)
                            if (key.length >= 4) {
                                pageSpacedLookup[key] = toCleanTitleCase(trimmed)
                            }
                        }
                    }
                }
            }
        }

        for (link in updateLinks) {
            val rawHref = link.attr("abs:href").ifEmpty { link.attr("href") }
            val sceneUrl = canonicalizeSceneUrl(rawHref) ?: continue
            if (sceneUrl.isBlank() || seenUrls.contains(sceneUrl)) continue

            // Resolve the single-scene card container cleanly (neither stopping inside .update_thumb nor climbing into grid .thumbs)
            val container = resolveSingleSceneCardContainer(link, sceneUrl)

            // Determine title from link or its enclosing card container
            var rawTitle = link.attr("title").trim()
            if (rawTitle.isEmpty()) {
                rawTitle = link.selectFirst("h3, h4, h5, .scene-title, .update-title")?.text()?.trim()
                    ?.ifEmpty { link.selectFirst("img")?.attr("alt")?.trim() }
                    ?: ""
            }
            if (rawTitle.isEmpty() && container != null) {
                rawTitle = container.selectFirst("h3, h4, h5, .scene-title, .update-title, a[href*='/updates/'][title]")?.let { el ->
                    el.attr("title").trim().ifEmpty { el.text().trim() }
                }?.ifEmpty {
                    container.select("a[href*='/updates/'], a[href*='/tour/updates/']")
                        .map { it.text().trim() }
                        .firstOrNull { it.isNotEmpty() }
                        ?: container.selectFirst("img[alt]")?.attr("alt")?.trim()
                } ?: ""
            }

            // Decode basic HTML entities that might appear in title
            rawTitle = rawTitle
                .replace("&rsquo;", "'")
                .replace("&lsquo;", "'")
                .replace("&rdquo;", "\"")
                .replace("&ldquo;", "\"")
                .replace("&amp;", "&")

            var cleanTitle = rawTitle
            val actorsFromTitleList = mutableListOf<String>()
            var extractedDateFromTitle: String? = null

            fun processPart(part: String) {
                val trimmed = part.trim()
                if (containsDatePattern(trimmed)) {
                    extractedDateFromTitle = formatToYyyyMmDd(trimmed)
                } else if (trimmed.isNotEmpty()) {
                    actorsFromTitleList.add(trimmed)
                }
            }

            // Split rawTitle ONLY by explicit spaced dot separators (" . " or " ."), never splitting "Dr. Rodriguez" or "A.J."
            val titleParts = if (rawTitle.contains(" . ")) {
                rawTitle.split(" . ")
            } else if (rawTitle.contains(" .")) {
                rawTitle.split(" .")
            } else {
                listOf(rawTitle)
            }

            if (titleParts.size > 1) {
                for (part in titleParts) {
                    processPart(part)
                }

                // Determine the clean title: first part that is not a date
                val nonDateParts = titleParts.filter { !containsDatePattern(it) && it.isNotBlank() }
                if (nonDateParts.isNotEmpty()) {
                    cleanTitle = nonDateParts[0].trim()
                }
            } else {
                // Single part, check if it contains a date
                val m = NUMERIC_DATE_REGEX.find(rawTitle) ?: TEXT_MONTH_DATE_REGEX.find(rawTitle)
                if (m != null) {
                    extractedDateFromTitle = formatToYyyyMmDd(m.value)
                    cleanTitle = rawTitle.replace(m.value, "").replace(Regex("""\s+-\s+|\s+\.\s+|\s+&\s+"""), " ").trim()
                }
            }

            // Cover thumbnail (supports srcset with multiple descriptors + container fallback)
            val rawCoverCandidate = extractCleanUrlFromSrcset(link.selectFirst("picture source")?.attr("srcset"))
                ?: link.selectFirst("img")?.let { img ->
                    img.attr("data-src").ifBlank { img.attr("src") }
                }?.takeIf { it.isNotBlank() }
                ?: extractCleanUrlFromSrcset(container?.selectFirst("picture source")?.attr("srcset"))
                ?: container?.selectFirst("img")?.let { img ->
                    img.attr("data-src").ifBlank { img.attr("src") }
                }?.takeIf { it.isNotBlank() }

            val cleanCoverUrl = normalizeUrl(rawCoverCandidate)

            // Date and details from card container
            var dateStr = container?.selectFirst(".scene-date, time, .date, .update-date")?.text()?.trim()
            val descr = container?.selectFirst(".scene-descr, .description, p")?.text()?.trim()

            // Process and format extracted date
            if (!dateStr.isNullOrBlank()) {
                dateStr = formatToYyyyMmDd(dateStr)
            } else if (!extractedDateFromTitle.isNullOrBlank()) {
                dateStr = extractedDateFromTitle
            }

            // Enrich lookup with spaced actor names found in the scene's title parts
            val cardSpacedLookup = HashMap(pageSpacedLookup)
            for (actorPart in actorsFromTitleList) {
                val splitActors = actorPart.split(Regex(",|\\s+&\\s+|\\s+and\\s+|\\s+And\\s+"))
                for (a in splitActors) {
                    val trimmed = a.trim()
                    if (trimmed.contains(" ") && !trimmed.equals(cleanTitle, ignoreCase = true)) {
                        val key = collapseAlphanumeric(trimmed)
                        if (key.length >= 4) {
                            cardSpacedLookup[key] = toCleanTitleCase(trimmed)
                        }
                    }
                }
            }

            val cardContextTexts = buildList {
                if (rawTitle.isNotBlank()) add(rawTitle)
                if (!descr.isNullOrBlank()) add(descr)
                if (container != null) add(container.text())
                add(pageText)
            }

            // Performers in scene - collect direct model links cleanly inside single-scene card container
            val performerElements = container?.select(
                "a[href*='/models/'], a[href*='/model/'], a.modelnamesut, .modelnamesut a, .update_models a, .models a, .scene-models a"
            )?.filter { el ->
                val href = el.attr("abs:href").ifBlank { el.attr("href") }
                !isNonPerformerModelHref(href) || el.hasClass("modelnamesut")
            } ?: emptyList()

            val performersList = mutableListOf<String>()
            val seenPerformerKeys = mutableSetOf<String>()
            val modelUrlByPerformerKey = HashMap<String, String>()

            fun addNormalizedPerformer(rawCandidate: String, modelHref: String? = null) {
                val cleanedRaw = rawCandidate.replace(ROLE_PREFIX_REGEX, "").trim()
                val splitNames = cleanedRaw.split(Regex(",|\\s+&\\s+|\\s+and\\s+|\\s+And\\s+"))
                for (name in splitNames) {
                    val cleanName = normalizePerformerName(
                        rawInput = name.trim(),
                        spacedLookup = cardSpacedLookup,
                        contextTexts = cardContextTexts
                    )
                    val key = collapseAlphanumeric(cleanName)
                    if (
                        cleanName.isNotBlank() &&
                        cleanName.length > 2 &&
                        key.length >= 3 &&
                        !cleanName.equals(cleanTitle, ignoreCase = true) &&
                        !isGenericNonPerformerLabel(cleanName)
                    ) {
                        if (!modelHref.isNullOrBlank()) {
                            modelUrlByPerformerKey.putIfAbsent(key, modelHref)
                        }
                        if (seenPerformerKeys.add(key)) {
                            performersList.add(cleanName)
                        }
                    }
                }
            }

            for (linkEl in performerElements) {
                val href = linkEl.attr("abs:href").ifBlank { linkEl.attr("href") }
                val resolvedModelUrl = normalizeUrl(href)?.takeIf { !isNonPerformerModelHref(it) }
                val rawName = extractCandidateNameFromLink(
                    linkEl = linkEl,
                    spacedLookup = cardSpacedLookup,
                    contextTexts = cardContextTexts
                )
                if (!rawName.isNullOrBlank()) {
                    addNormalizedPerformer(rawName, resolvedModelUrl)
                }
            }

            // Fallback: plain-text model containers without nested anchor links inside card
            if (performersList.isEmpty() && container != null) {
                val textModelEls = container.select(".modelnamesut, .update_models, .scene-models, .models")
                for (el in textModelEls) {
                    val text = el.text().trim()
                    if (text.isNotBlank() && !isGenericNonPerformerLabel(text)) {
                        addNormalizedPerformer(text)
                    }
                }
            }

            // Fallback: check extra segments parsed from dot-separated title (excluding cleanTitle)
            if (performersList.isEmpty()) {
                for (name in actorsFromTitleList) {
                    if (!name.trim().equals(cleanTitle, ignoreCase = true)) {
                        addNormalizedPerformer(name)
                    }
                }
            }

            val performers = performersList.map { perfName ->
                val key = collapseAlphanumeric(perfName)
                val slug = perfName.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
                val perfId = modelUrlByPerformerKey[key]
                    ?: "sexmex:${slug.ifBlank { UUID.randomUUID().toString() }}"
                StashPerformer(
                    id = perfId,
                    name = perfName,
                    gender = "FEMALE",
                    imageUrl = null
                )
            }

            if (cleanTitle.isNotBlank() && !cleanCoverUrl.isNullOrBlank()) {
                seenUrls.add(sceneUrl)
                scenes.add(
                    StashScene(
                        id = sceneUrl,
                        title = cleanTitle,
                        details = descr?.trim()?.takeIf { it.isNotEmpty() },
                        date = dateStr?.ifBlank { null },
                        studioId = "sexmex",
                        studioName = "SexMex",
                        studioLogo = SEXMEX_LOGO_URL,
                        coverUrl = cleanCoverUrl,
                        femalePerformers = performers
                    )
                )
            }
        }
        return scenes
    }

    suspend fun fetchFreshCoverUrl(sceneUrl: String): String? {
        try {
            val html = NetworkClient.getHtml(sceneUrl)
            if (html.isEmpty()) return null

            // 1. Fast Regex attempt (0.1 ms)
            var coverUrl = extractCleanUrlFromSrcset(FAST_PICTURE_SRCSET_REGEX.find(html)?.groupValues?.getOrNull(1))
                ?: FAST_CONTENTTHUMBS_REGEX.find(html)?.groupValues?.getOrNull(1)

            // 2. Jsoup Fallback
            if (coverUrl.isNullOrEmpty()) {
                val doc = Jsoup.parse(html, sceneUrl)
                coverUrl = extractCleanUrlFromSrcset(doc.selectFirst("picture source")?.attr("srcset"))
                if (coverUrl.isNullOrEmpty()) {
                    coverUrl = doc.selectFirst("img[src*='contentthumbs'], .update_thumb img, img.scene-cover")?.attr("src")
                }
                if (coverUrl.isNullOrEmpty()) {
                    coverUrl = doc.selectFirst("meta[property='og:image']")?.attr("content")
                }
            }

            return normalizeUrl(coverUrl)
        } catch (e: Exception) {
            Log.e(TAG, "Error fetching fresh cover for $sceneUrl", e)
            return null
        }
    }
}
