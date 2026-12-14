package com.example.network

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class StashPerformer(
    val id: String,
    val name: String,
    val disambiguation: String? = null,
    val aliases: List<String> = emptyList(),
    val gender: String? = null,
    val country: String? = null,
    val imageUrl: String? = null,
    val images: List<String> = emptyList(),
    val isJavStash: Boolean = false
)

data class StashStudioRef(
    val id: String,
    val name: String,
    val logoUrl: String? = null,
    val isJavStash: Boolean = false,
    val hasChildStudios: Boolean = false
)

data class StashStudio(
    val id: String,
    val name: String,
    val parentName: String? = null,
    val logoUrl: String? = null,
    val childIds: List<String> = emptyList(),
    val isJavStash: Boolean = false,
    val parentId: String? = null,
    val parentLogoUrl: String? = null,
    val childStudios: List<StashStudioRef> = emptyList()
)

data class StashSceneLink(
    val url: String,
    val type: String = "Studio"
)

data class StashScene(
    val id: String,
    val title: String,
    val code: String? = null,
    val details: String? = null,
    val date: String? = null,
    val studioId: String? = null,
    val studioName: String? = null,
    val studioLogo: String? = null,
    val parentStudioId: String? = null,
    val parentStudioName: String? = null,
    val coverUrl: String? = null,
    val femalePerformers: List<StashPerformer> = emptyList(),
    val allPerformers: List<StashPerformer> = femalePerformers,
    val durationSeconds: Int? = null,
    val director: String? = null,
    val studioUrl: String? = null,
    val sceneUrls: List<StashSceneLink> = emptyList(),
    val tagNames: List<String> = emptyList(),
    val isJavStash: Boolean = false,
    val rawTitle: String? = null,
    val fallbackCoverUrl: String? = null,
    val previewVideoUrl: String? = null
)

fun isPornhubCatalogScene(scene: StashScene): Boolean {
    if (scene.id.startsWith("ph_", ignoreCase = true)) return true
    if (scene.studioId.equals("pornhub", ignoreCase = true)) return true
    if (scene.studioName.equals("PornHub", ignoreCase = true)) return true
    if (scene.studioUrl?.contains("pornhub.com", ignoreCase = true) == true) return true
    return scene.sceneUrls.any {
        it.type.equals("PornHub", ignoreCase = true) ||
            it.url.contains("pornhub.com", ignoreCase = true)
    }
}

fun isXhamsterCatalogScene(scene: StashScene): Boolean {
    if (scene.id.startsWith("xh_", ignoreCase = true)) return true
    if (scene.studioId.equals("xhamster", ignoreCase = true)) return true
    if (scene.studioName.equals("xHamster", ignoreCase = true)) return true
    if (scene.studioUrl?.contains("xhamster", ignoreCase = true) == true) return true
    return scene.sceneUrls.any {
        it.type.equals("xHamster", ignoreCase = true) ||
            XhamsterScraper.isXhamsterUrl(it.url)
    }
}

fun isPornhubOrXhamsterCatalogScene(scene: StashScene): Boolean {
    return isPornhubCatalogScene(scene) || isXhamsterCatalogScene(scene)
}

fun isStashDbOrJavStashAvatarUrl(url: String?): Boolean {
    val clean = url?.trim().orEmpty()
    if (clean.isEmpty()) return false
    return clean.contains("stashdb.org", ignoreCase = true) ||
        clean.contains("javstash.org", ignoreCase = true)
}

data class SceneProbeEntry(
    val id: String,
    val date: String? = null
)

data class SceneProbeResult(
    val entries: List<SceneProbeEntry> = emptyList()
) {
    val sceneIds: List<String> get() = entries.map { it.id }
}

data class BatchProbeSourceRequest(
    val sourceKey: String,
    val targetId: String,
    val isStudio: Boolean,
    val providedChildIds: List<String>? = null,
    val perPageOverride: Int? = null
)

data class StashSceneQueryResult(
    val count: Int = 0,
    val scenes: List<StashScene> = emptyList(),
    val rawFetchedCount: Int = scenes.size
)

enum class StashSceneSortMode(
    val displayName: String,
    val graphQlSort: String,
    val defaultDirection: String = "DESC"
) {
    RELEASE_DATE("New", "DATE", "DESC"),
    RELEASE_DATE_ASC("Old", "DATE", "ASC"),
    TITLE("Title", "TITLE", "ASC"),
    TRENDING("Trending", "TRENDING", "DESC"),
    POPULARITY("Popularity", "POPULARITY", "DESC"),
    CREATED_AT("Created At", "CREATED_AT", "DESC"),
    UPDATED_AT("Updated At", "UPDATED_AT", "DESC"),
    DURATION("Duration", "DURATION", "DESC");

    companion object {
        fun fromNameOrDefault(
            raw: String?,
            default: StashSceneSortMode = RELEASE_DATE
        ): StashSceneSortMode {
            val clean = raw?.trim().orEmpty()
            if (clean.isEmpty()) return default
            return when (clean.uppercase()) {
                "NEW", "NEWEST", "RELEASE_DATE", "RELEASE DATE" -> RELEASE_DATE
                "OLD", "OLDEST", "RELEASE_DATE_ASC", "OLDEST_DATE" -> RELEASE_DATE_ASC
                else -> entries.firstOrNull {
                    it.name.equals(clean, ignoreCase = true) ||
                        it.displayName.equals(clean, ignoreCase = true)
                } ?: default
            }
        }
    }
}

object StashDbApiService {
    private const val GRAPHQL_ENDPOINT = "https://stashdb.org/graphql"
    private const val JAVSTASH_GRAPHQL_ENDPOINT = "https://javstash.org/graphql"
    const val JAVSTASH_COVER_ASPECT_RATIO = 545f / 366f
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private const val STUDIO_HIERARCHY_PREFS = "studio_hierarchy_cache_prefs"
    private const val STUDIO_HIERARCHY_TTL_MS = 7L * 24L * 60L * 60L * 1000L
    @Volatile
    private var appPrefsContext: Context? = null
    private val studioHierarchyCache = com.example.util.BoundedTtlCache<String, List<String>>(200, STUDIO_HIERARCHY_TTL_MS)
    private val javTagIdCache = ConcurrentHashMap<String, Set<String>>()
    private val javTagDiscoveryDone = ConcurrentHashMap<String, Boolean>()
    private val javSchemaMutex = Mutex()
    private val javTagDiscoveryMutex = Mutex()

    fun initialize(context: Context) {
        if (appPrefsContext == null) {
            appPrefsContext = context.applicationContext
        }
    }

    private data class JavStashSchemaCapabilities(
        val searchTagField: String? = "searchTag",
        val hasQueryTags: Boolean = true,
        val tagInputFilterField: String = "name",
        val tagInputHasPage: Boolean = true,
        val sceneInputHasTags: Boolean = true,
        val tagsTypeName: String = "MultiIDCriterionInput",
        val tagsHasExcludesField: Boolean = false,
        val criterionHasExcludes: Boolean = true,
        val compilationBoolField: String? = null,
        val vrBoolField: String? = null
    )

    @Volatile
    private var javSchemaCapabilities: JavStashSchemaCapabilities? = null
    @Volatile
    private var javAllTagsScanned = false

    private const val SEARCH_CACHE_TTL_MS = 180_000L
    private const val MAX_SEARCH_CACHE_ENTRIES = 80
    private val performerSearchCache = com.example.util.BoundedTtlCache<String, List<StashPerformer>>(MAX_SEARCH_CACHE_ENTRIES, SEARCH_CACHE_TTL_MS)
    private val performerImagesGalleryCache = com.example.util.BoundedTtlCache<String, List<String>>(MAX_SEARCH_CACHE_ENTRIES, SEARCH_CACHE_TTL_MS)
    private val studioSearchCache = com.example.util.BoundedTtlCache<String, List<StashStudio>>(MAX_SEARCH_CACHE_ENTRIES, SEARCH_CACHE_TTL_MS)
    private val studioDetailCache = com.example.util.BoundedTtlCache<String, StashStudio>(MAX_SEARCH_CACHE_ENTRIES, SEARCH_CACHE_TTL_MS)
    private val sceneTermSearchCache = com.example.util.BoundedTtlCache<String, StashSceneQueryResult>(MAX_SEARCH_CACHE_ENTRIES, SEARCH_CACHE_TTL_MS)
    private val performerScenesPreviewCache = com.example.util.BoundedTtlCache<String, StashSceneQueryResult>(MAX_SEARCH_CACHE_ENTRIES, SEARCH_CACHE_TTL_MS)
    private val studioScenesPreviewCache = com.example.util.BoundedTtlCache<String, StashSceneQueryResult>(MAX_SEARCH_CACHE_ENTRIES, SEARCH_CACHE_TTL_MS)

    private fun <T : Any> getCachedSearchValue(
        cache: com.example.util.BoundedTtlCache<String, T>,
        key: String
    ): T? = cache.get(key)

    private fun <T : Any> putCachedSearchValue(
        cache: com.example.util.BoundedTtlCache<String, T>,
        key: String,
        value: T
    ) {
        cache.put(key, value)
    }

    fun prewarmConnections() {
        listOf(GRAPHQL_ENDPOINT, JAVSTASH_GRAPHQL_ENDPOINT).forEach { endpoint ->
            try {
                val req = Request.Builder()
                    .url(endpoint)
                    .head()
                    .build()
                NetworkClient.graphqlClient.newCall(req).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = Unit
                    override fun onResponse(call: Call, response: Response) {
                        response.close()
                    }
                })
            } catch (_: Exception) {
            }
        }
    }

    private val JAV_CODE_REGEX = Regex("""\b([A-Za-z0-9]{2,8})-([A-Za-z0-9_]{2,12})\b""")
    private val STRICT_JAV_CODE_EXACT_REGEX = Regex("""^([A-Za-z0-9]{2,8}[-_ ]\d{2,6}[A-Za-z]?|fc2[-_ ]?(?:ppv[-_ ]?)?\d{4,8})$""", RegexOption.IGNORE_CASE)
    private val STRICT_JAV_TITLE_CODE_REGEX = Regex("""\b((?:[A-Za-z]{2,7}|\d{1,3}[A-Za-z]{2,6})[-_]\d{2,6}[A-Za-z]?)\b""")
    private val STRICT_JAV_SPACED_CODE_REGEX = Regex("""\b([A-Za-z]{3,6})\s+(\d{3,5})\b""")
    private val FC2_CODE_IN_TEXT_REGEX = Regex("""\bfc2[-_ ]?(?:ppv[-_ ]?)?(\d{4,8})\b""", RegexOption.IGNORE_CASE)
    private val CARIB_CODE_IN_TEXT_REGEX = Regex("""\b(\d{6}[-_]\d{2,4})\b""")
    private val VR_CODE_REGEX = Regex("""^(?:[A-Z0-9]*VR|DSVR|SIVR|KVR|IPVR|MIVR|PRVR|CAWDVR|KMVR|EBVR|CRVR|SAVR|JUVR|HNVR|AVVR|BZVR|MDVR|PMAXVR|TMVR|SSVR|PXVR|VRTM|WVR|FSVR|ROVR|KIWVR|VRKM|HQVR|EXVR|WAVR|KAVR|NHVR|OKVR|TUVR|SCVR|NKVR|MTVR|SHVR|TMAVR|MMVR|3DSVR|CBIKMV)[-_\s]?\d*""")
    private val VR_CID_CODE_REGEX = Regex("""(?i)(?:^|[^a-z])(?:\d{1,3})?(?:dsvr|sivr|kmvr|ipvr|mivr|prvr|cawdvr|ebvr|crvr|savr|juvr|hnvr|avvr|bzvr|mdvr|pmaxvr|tmvr|ssvr|pxvr|vrtm|fsvr|rovr|kiwvr|vrkm|hqvr|exvr|wavr|kavr|nhvr|okvr|tuvr|scvr|nkvr|mtvr|shvr|tmavr|mmvr|3dsvr)\d{2,}""")
    private val STANDALONE_VR_REGEX = Regex("""(?i)(?:^|[\s\[(\-【（［])(?:VR|8K\s*VR|3D\s*VR|VR\s*180|VR180|HQ\s*VR|VR専用|Virtual\s+Reality)(?:$|[\s\])\-:】）］！!])""")

    val JAV_STUDIO_KEYWORDS = listOf(
        "s1 no.1 style", "moodyz", "idea pocket", "soft on demand", "faleno", "attackers", "madonna",
        "fanza", "dmm", "prestige", "kawaii*", "wanz", "honnaka", "das!", "muteki",
        "e-body", "oppai", "dogma", "glory quest", "caribbeancom", "1pondo", "pacopacomama",
        "heyzo", "tokyohot", "tokyo-hot", "fc2", "alice japan", "max-a", "km produce", "h.m.p",
        "tameike goro", "fitch", "ippai", "aroma planning", "crystal-eizou", "waap entertainment",
        "natural high", "hibino", "deep's", "hajime-kikaku", "sod create", "planetplus", "nanpa japan",
        "mgstage", "shirouto", "mousouzoku", "kirakira", "takara visual", "center village", "s-cute"
    )

    private val JAV_EXACT_STUDIO_NAMES = setOf(
        "sod", "premium", "kawaii", "rookie", "beast", "venus", "hunter", "bazooka", "doc", "muku"
    )

    fun isKnownJavStudioName(studioName: String?, parentStudioName: String? = null): Boolean {
        val studioLower = studioName?.trim()?.lowercase(Locale.US).orEmpty()
        val parentLower = parentStudioName?.trim()?.lowercase(Locale.US).orEmpty()
        if (studioLower.isEmpty() && parentLower.isEmpty()) return false
        if (studioLower in JAV_EXACT_STUDIO_NAMES || parentLower in JAV_EXACT_STUDIO_NAMES) return true
        return JAV_STUDIO_KEYWORDS.any { k ->
            (studioLower.isNotEmpty() && studioLower.contains(k)) ||
                (parentLower.isNotEmpty() && parentLower.contains(k))
        }
    }

    private val NON_JAV_ENGLISH_PREFIXES = setOf(
        "PART", "SCENE", "EPISODE", "VOL", "VOLUME", "CHAPTER", "DAY", "ROOM", "CLUB", "AREA", "CASE",
        "RULE", "TYPE", "YEAR", "AGE", "TOP", "HOT", "NEW", "BIG", "RAW", "SEX", "POV", "ASS", "CUM",
        "ANAL", "MILF", "TEEN", "GIRL", "GIRLS", "BOYS", "WIFE", "STEP", "LOVE", "FUCK", "SUCK", "DEEP",
        "HARD", "FAST", "SLOW", "FOUR", "FIVE", "NINE", "ZERO", "TEST", "BEST", "LAST", "NEXT", "ONLY",
        "REAL", "TRUE", "FULL", "HIGH", "DARK", "BLUE", "PINK", "GOLD", "LIVE", "BACK", "MEGA", "MINI",
        "PURE", "WILD", "SOFT", "BDSM", "SOLO", "CLIP", "TAPE", "SHOW", "TOUR", "TIME", "ZONE", "LINE",
        "MODE", "CODE", "FILE", "PAGE", "SITE", "USER", "ITEM", "LIST", "HOME", "WORK", "PLAY", "GAME",
        "TEAM", "PASS", "SIZE", "RATE", "DATE", "WEEK", "HOUR", "MALE", "MAID", "BOSS", "COCK", "DICK",
        "SLUT", "PORN", "XXX", "HTTP", "HTTPS", "HTML", "MPEG", "X264", "X265", "HEVC", "H264", "H265",
        "UTF", "WIN", "IOS", "APK", "APP", "WEB", "NET", "ORG", "COM", "PORNHUB", "XHAMSTER", "STASH",
        "STASHDB", "MONTH", "SEASON", "SERIES", "MOVIE", "VIDEO", "AUDIO", "TRACK", "DISC", "DISK",
        "COVID", "STUDIO", "HOTEL", "MODEL", "AGENT", "LEVEL", "STAGE", "ROUND", "MATCH", "GROUP",
        "CLASS", "GRADE", "FLOOR", "BLOCK", "SUITE", "HOUSE", "PARTY", "NIGHT", "SUMMER", "WINTER",
        "SPRING", "AUTUMN", "FALL", "NORTH", "SOUTH", "EAST", "WEST", "SUPER", "ULTRA", "EXTRA",
        "HYPER", "CYBER", "ALPHA", "BETA", "DELTA", "OMEGA", "PRIME", "TOTAL", "FINAL", "FIRST",
        "THIRD", "SEVEN", "EIGHT", "THREE", "BLACK", "WHITE", "GREEN", "SWEET", "DIRTY", "NASTY",
        "HORNY", "BUSTY", "CURVY", "PETITE", "BLONDE", "LATINA", "EBONY", "ASIAN", "XVIDEOS", "XNXX",
        "BRAZZERS", "BANG", "VIXEN", "TUSHY", "BLACKED", "NUBILES", "SEXMEX", "REALITY", "KINGS",
        "MOFO", "MOFOS", "BABES", "TWISTYS", "DORCEL", "PRIVATE", "EVIL", "ANGEL", "WICKED", "VIVID",
        "HUSTLER", "PLAYBOY", "PENTHOUSE", "KINK", "METART", "HEGRE", "FEMJOY", "WOWGIRLS", "ATK",
        "ATKGIRLS", "PASSION", "FANTASY", "DREAM", "SECRET", "HIDDEN", "PUBLIC", "STREET", "BEACH",
        "POOL", "SHOWER", "OFFICE", "SCHOOL", "NURSE", "DOCTOR", "TEACHER", "COACH", "SISTER",
        "MOTHER", "MOMMY", "DADDY", "FAMILY", "COUPLE", "CASTING", "COUCH", "MASSAGE", "FITNESS",
        "YOGA", "GYM", "CATCH", "BLINK", "APOLLO", "SECTOR", "UNIT"
    )

    fun parseDurationToSeconds(rawDuration: String?): Int? {
        val trimmed = rawDuration?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        trimmed.toIntOrNull()?.takeIf { it > 0 }?.let { return it }
        val parts = trimmed.split(":").mapNotNull { it.trim().toIntOrNull() }
        val total = when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> 0
        }
        return total.takeIf { it > 0 }
    }

    data class JavSearchCodeSpec(
        val canonicalCode: String,
        val candidateCodes: List<String>
    )

    private val JAV_FILENAME_NOISE_REGEX = Regex(
        """(?i)(?:^[a-z0-9._-]+\.(?:com|net|org|la|cc|me|tv|xyz)@|\.(?:mp4|mkv|avi|wmv|mov|flv|ts|m4v)$|[-_\s]+(?:uncensored|uncen|leaked|ch|chs|cht|eng|sub|subtitle|fhd|uhd|4k|1080p|720p|2160p|hevc|x264|x265|h264|h265|aac)(?=$|[-_\s.\]]))"""
    )

    private val EXPLICIT_DELIMITED_JAV_CODE_REGEX = Regex(
        """(?i)(?:^|[\s\[\](【（［/_.-])(?:h_\d{1,4})?(\d{0,3}[A-Za-z]{2,7}|T\d{2}|3DSVR)[-_ ](\d{2,6})(?:[-_ ]?(?:C|U|UC|A|B|CD\d))?(?=$|[\s\[\])】）］/_.-])"""
    )

    private val COMPACT_SINGLE_TOKEN_JAV_CODE_REGEX = Regex(
        """(?i)^(?:h_\d{1,4})?(\d{0,3})([A-Za-z]{2,7}|T\d{2}|3DSVR)[-_ ]?(\d{3,6})(?:[-_ ]?(?:C|U|UC))?$"""
    )

    private val HEYZO_CODE_REGEX = Regex("""(?i)\bheyzo[-_ ]?(\d{4})\b""")
    private val TOKYOHOT_CODE_REGEX = Regex("""(?i)\btokyo[-_ ]?hot[-_ ]+([nk]\d{4})\b""")

    private fun buildStandardJavCodeCandidates(
        leadingDigits: String,
        alphaPrefixRaw: String,
        numberRaw: String
    ): JavSearchCodeSpec? {
        val alphaPrefix = alphaPrefixRaw.uppercase(Locale.US)
        val combinedPrefix = (leadingDigits + alphaPrefix).uppercase(Locale.US)
        if (alphaPrefix in NON_JAV_ENGLISH_PREFIXES || combinedPrefix in NON_JAV_ENGLISH_PREFIXES) {
            return null
        }
        // Reject pure resolution/codec tokens like 1080P, 2160P, 720P, 4K
        if (numberRaw.isEmpty() || !numberRaw.all { it.isDigit() }) return null

        val strippedZeros = numberRaw.trimStart('0').ifEmpty { "0" }
        val normalizedThreeDigit = if (strippedZeros.length < 3) {
            strippedZeros.padStart(3, '0')
        } else {
            strippedZeros
        }
        // Standard release number: if input had 5+ digits starting with "00" (DMM CID format like 00123 -> 123),
        // or 2 digits (12 -> 012), prefer the standard 3+ digit release number first.
        val primaryNumber = when {
            numberRaw.length >= 5 && numberRaw.startsWith("00") -> normalizedThreeDigit
            numberRaw.length == 4 && numberRaw.startsWith("0") && normalizedThreeDigit.length == 3 -> normalizedThreeDigit
            numberRaw.length == 2 -> normalizedThreeDigit
            else -> numberRaw
        }
        val dmmPaddedNumber = if (normalizedThreeDigit.length == 3) {
            normalizedThreeDigit.padStart(5, '0')
        } else {
            numberRaw
        }

        // Known amateur/series prefixes that keep their leading digits in JAVStash (e.g. 259LUXU, 200GANA, 300MAAN, 3DSVR, T28)
        val keepLeadingDigitsPrimary = leadingDigits.isNotEmpty() && (
            combinedPrefix == "3DSVR" ||
                combinedPrefix.startsWith("T2") ||
                combinedPrefix.startsWith("T3") ||
                alphaPrefix in setOf("LUXU", "GANA", "MAAN", "MIUM", "NTK", "JAC", "HOI", "ARA", "SIRO", "OREC", "scute".uppercase(Locale.US))
            )

        val primaryPrefix = if (keepLeadingDigitsPrimary) combinedPrefix else alphaPrefix
        val secondaryPrefix = if (leadingDigits.isNotEmpty()) {
            if (keepLeadingDigitsPrimary) alphaPrefix else combinedPrefix
        } else {
            null
        }

        val candidates = linkedSetOf<String>()
        candidates.add("$primaryPrefix-$primaryNumber")
        if (numberRaw != primaryNumber) {
            candidates.add("$primaryPrefix-$numberRaw")
        }
        if (normalizedThreeDigit != primaryNumber && normalizedThreeDigit != numberRaw) {
            candidates.add("$primaryPrefix-$normalizedThreeDigit")
        }
        if (dmmPaddedNumber != primaryNumber && dmmPaddedNumber != numberRaw) {
            candidates.add("$primaryPrefix-$dmmPaddedNumber")
        }
        if (strippedZeros != primaryNumber && strippedZeros.length >= 2) {
            candidates.add("$primaryPrefix-$strippedZeros")
        }
        if (!secondaryPrefix.isNullOrBlank() && secondaryPrefix != primaryPrefix) {
            candidates.add("$secondaryPrefix-$primaryNumber")
            if (numberRaw != primaryNumber) {
                candidates.add("$secondaryPrefix-$numberRaw")
            }
        }

        val canonical = candidates.first()
        return JavSearchCodeSpec(
            canonicalCode = canonical,
            candidateCodes = candidates.toList()
        )
    }

    /**
     * Detects and normalizes a JAV code from a user search query (supporting hyphenated, space/underscore-separated,
     * unhyphenated/DMM CID codes like `sone123` or `sone00123` or `118abp123`, `FC2-PPV`, `Caribbeancom`, `HEYZO`,
     * and extracting codes from pasted titles/filenames). Returns `null` for general performer/studio/title queries.
     */
    fun detectJavSearchCode(rawQuery: String?): JavSearchCodeSpec? {
        val raw = rawQuery?.trim().orEmpty()
        if (raw.length < 4) return null

        // Clean common torrent/filename wrappers
        val cleaned = raw
            .replace(JAV_FILENAME_NOISE_REGEX, " ")
            .trim()
            .trim('[', ']', '(', ')', '【', '】', '（', '）', '［', '］', '"', '\'')
            .trim()
        if (cleaned.length < 4) return null

        // 1. FC2-PPV codes (e.g. "FC2-PPV-1234567", "fc2 1234567", "fc2ppv1234567")
        val fc2Match = FC2_CODE_IN_TEXT_REGEX.find(cleaned)
        if (fc2Match != null) {
            val digits = fc2Match.groupValues[1]
            val canonical = "FC2-PPV-$digits"
            return JavSearchCodeSpec(
                canonicalCode = canonical,
                candidateCodes = listOf(canonical, "FC2-$digits", digits)
            )
        }

        // 2. HEYZO codes (e.g. "HEYZO-1234", "heyzo 1234", "heyzo1234")
        val heyzoMatch = HEYZO_CODE_REGEX.find(cleaned)
        if (heyzoMatch != null) {
            val digits = heyzoMatch.groupValues[1]
            val canonical = "HEYZO-$digits"
            return JavSearchCodeSpec(
                canonicalCode = canonical,
                candidateCodes = listOf(canonical, digits)
            )
        }

        // 3. Tokyo-Hot codes (e.g. "Tokyo-Hot n1234")
        val tokyoHotMatch = TOKYOHOT_CODE_REGEX.find(cleaned)
        if (tokyoHotMatch != null) {
            val code = tokyoHotMatch.groupValues[1].lowercase(Locale.US)
            return JavSearchCodeSpec(
                canonicalCode = code.uppercase(Locale.US),
                candidateCodes = listOf(code.uppercase(Locale.US), code)
            )
        }

        // 4. Caribbeancom / 1Pondo date-style codes (e.g. "050124-001", "050124_001")
        val caribMatch = CARIB_CODE_IN_TEXT_REGEX.find(cleaned)
        if (caribMatch != null) {
            val rawCarib = caribMatch.groupValues[1]
            val hyphenated = rawCarib.replace('_', '-')
            val underscored = rawCarib.replace('-', '_')
            return JavSearchCodeSpec(
                canonicalCode = hyphenated,
                candidateCodes = listOf(hyphenated, underscored).distinct()
            )
        }

        // 5. Compact single-token code (e.g. "sone123", "sone00123", "118abp123", "SONE-123", "T28-612", "sone-123-c")
        val compactToken = cleaned.replace(Regex("""^\[[^\]]+\]\s*"""), "").trim()
        val compactMatch = COMPACT_SINGLE_TOKEN_JAV_CODE_REGEX.matchEntire(compactToken)
        if (compactMatch != null) {
            val leadingDigits = compactMatch.groupValues[1]
            val alphaPrefix = compactMatch.groupValues[2]
            val numberPart = compactMatch.groupValues[3]
            buildStandardJavCodeCandidates(leadingDigits, alphaPrefix, numberPart)?.let { return it }
        }

        // 6. Explicit delimited JAV code inside a longer pasted title/text (e.g. "[SONE-123] Title..." or "SONE 123")
        val delimitedMatches = EXPLICIT_DELIMITED_JAV_CODE_REGEX.findAll(cleaned)
        for (match in delimitedMatches) {
            val rawPrefix = match.groupValues[1]
            val numberPart = match.groupValues[2]
            // Separate optional leading digits from alpha prefix (unless it's T28/3DSVR)
            val isSpecialAlphaNum = rawPrefix.equals("3DSVR", ignoreCase = true) ||
                rawPrefix.matches(Regex("""(?i)^T\d{2}$"""))
            val leadingDigits = if (isSpecialAlphaNum) "" else rawPrefix.takeWhile { it.isDigit() }
            val alphaPrefix = if (isSpecialAlphaNum) rawPrefix else rawPrefix.dropWhile { it.isDigit() }
            if (alphaPrefix.length >= 2) {
                buildStandardJavCodeCandidates(leadingDigits, alphaPrefix, numberPart)?.let { return it }
            }
        }

        return null
    }

    fun rankScenesByJavCodeMatch(scenes: List<StashScene>, spec: JavSearchCodeSpec): List<StashScene> {
        if (scenes.size <= 1) return scenes
        val candidateSetUpper = spec.candidateCodes.map { it.uppercase(Locale.US) }.toSet()
        val strippedCandidates = candidateSetUpper.map { it.replace(Regex("[-_\\s]"), "") }.toSet()

        fun matchTier(scene: StashScene): Int {
            val rawCodeUpper = scene.code?.trim()?.uppercase(Locale.US).orEmpty()
            val extractedUpper = extractJavCode(scene.code, scene.title)?.uppercase(Locale.US).orEmpty()
            val rawStripped = rawCodeUpper.replace(Regex("[-_\\s]"), "")
            val extractedStripped = extractedUpper.replace(Regex("[-_\\s]"), "")

            if (rawCodeUpper == spec.canonicalCode) return 4
            if (rawCodeUpper in candidateSetUpper || extractedUpper == spec.canonicalCode) return 3
            if (extractedUpper in candidateSetUpper || rawStripped in strippedCandidates || extractedStripped in strippedCandidates) return 2
            val titleUpper = scene.title.uppercase(Locale.US)
            if (candidateSetUpper.any { titleUpper.contains(it) }) return 1
            return 0
        }

        return scenes.sortedByDescending { matchTier(it) }
    }

    fun extractJavCode(code: String?, title: String?): String? {
        val cleanCode = code?.trim().orEmpty()
        if (cleanCode.isNotEmpty()) {
            detectJavSearchCode(cleanCode)?.let { return it.canonicalCode }
            if (STRICT_JAV_CODE_EXACT_REGEX.matches(cleanCode)) {
                return cleanCode.replace(Regex("[_\\s]+"), "-").uppercase(Locale.US)
            }
            val match = JAV_CODE_REGEX.find(cleanCode)
            if (match != null && match.groupValues[2].any { it.isDigit() }) {
                return "${match.groupValues[1].uppercase(Locale.US)}-${match.groupValues[2].uppercase(Locale.US)}"
            }
            return cleanCode.uppercase(Locale.US)
        }
        val cleanTitle = title?.trim().orEmpty()
        if (cleanTitle.isNotEmpty()) {
            detectJavSearchCode(cleanTitle)?.let { return it.canonicalCode }
            val fc2Match = FC2_CODE_IN_TEXT_REGEX.find(cleanTitle)
            if (fc2Match != null) {
                return "FC2-PPV-${fc2Match.groupValues[1]}"
            }
            val match = JAV_CODE_REGEX.find(cleanTitle)
            if (match != null && match.groupValues[2].any { it.isDigit() }) {
                val prefix = match.groupValues[1].uppercase(Locale.US)
                if (prefix !in NON_JAV_ENGLISH_PREFIXES) {
                    return "$prefix-${match.groupValues[2].uppercase(Locale.US)}"
                }
            }
            val caribMatch = CARIB_CODE_IN_TEXT_REGEX.find(cleanTitle)
            if (caribMatch != null) {
                return caribMatch.groupValues[1].replace('_', '-')
            }
        }
        return null
    }

    private val JAV_SIGNAL_DOMAINS = listOf(
        "javstash.org", "dmm.co.jp", "r18.com", "javtrailers.com",
        "javdb.com", "javlibrary.com", "mgstage.com",
        "caribbeancom.com", "1pondo.tv", "heyzo.com", "tokyo-hot.com", "pacopacomama.com"
    )

    private val WESTERN_NON_JAV_STUDIO_KEYWORDS = listOf(
        "bangbros", "bang bros", "milf hunter", "monsters of cock", "big tits round asses",
        "bang bus", "ass parade", "brown bunnies", "8th street latinas", "mom is horny",
        "living with anna", "can he score", "facial fest", "step mom lessons", "dorm invasion",
        "tugjobs", "my dirty maid", "big mouthfuls", "brazzers", "reality kings",
        "mofos", "twistys", "digital playground", "my pervy family", "vixen", "blacked",
        "tushy", "slayed", "naughty america", "teamskeet", "team skeet", "adult time",
        "evil angel", "jules jordan", "pure taboo", "dorcel", "legalporno", "nubiles",
        "fake hub", "fakehub", "fake taxi", "faketaxi", "pornhub", "xhamster", "sexmex"
    )

    private val WESTERN_NON_JAV_EXACT_STUDIOS = setOf(
        "pat studio", "patstudio", "babes", "deeper", "kink", "milfy", "wifey", "private", "score"
    )

    private val WESTERN_NON_JAV_DOMAINS = listOf(
        "bangbros.com", "xbangbros.com", "bangbus.com", "milfhunter.com", "monstersofcock.com",
        "project1content.com", "vixenmediagroup.com", "vixen.com", "blacked.com", "tushy.com",
        "deeper.com", "slayed.com", "brazzers.com", "realitykings.com", "mofos.com",
        "twistys.com", "babes.com", "digitalplayground.com", "naughtyamerica.com",
        "teamskeet.com", "kink.com", "adulttime.com", "evilangel.com", "julesjordan.com",
        "dorcel.com", "nubiles.net", "pornhub.com", "xhamster.com", "sexmex.xxx"
    )

    private fun containsJapaneseScript(text: String?): Boolean {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return false
        return raw.any { ch ->
            val code = ch.code
            (code in 0x3040..0x309F) ||
                (code in 0x30A0..0x30FF) ||
                (code in 0x4E00..0x9FFF) ||
                (code in 0x3400..0x4DBF) ||
                (code in 0xFF66..0xFF9F)
        }
    }

    fun hasExplicitJavSignal(scene: StashScene): Boolean {
        if (isKnownJavStudioName(scene.studioName, scene.parentStudioName)) return true
        if (containsJapaneseScript(scene.title) ||
            containsJapaneseScript(scene.rawTitle) ||
            containsJapaneseScript(scene.studioName) ||
            containsJapaneseScript(scene.parentStudioName)
        ) {
            return true
        }
        val urls = buildList {
            scene.sceneUrls.forEach { add(it.url) }
            scene.studioUrl?.let { add(it) }
            scene.coverUrl?.let { add(it) }
            scene.fallbackCoverUrl?.let { add(it) }
            scene.studioLogo?.let { add(it) }
            scene.femalePerformers.forEach { it.imageUrl?.let(::add) }
            scene.allPerformers.forEach { it.imageUrl?.let(::add) }
        }
        return urls.any { url ->
            val u = url.lowercase(Locale.US)
            JAV_SIGNAL_DOMAINS.any { domain -> u.contains(domain) }
        }
    }

    fun hasStashDbAssetOrigin(scene: StashScene): Boolean {
        val urls = buildList {
            scene.sceneUrls.forEach { add(it.url) }
            scene.studioUrl?.let { add(it) }
            scene.coverUrl?.let { add(it) }
            scene.fallbackCoverUrl?.let { add(it) }
            scene.studioLogo?.let { add(it) }
            scene.femalePerformers.forEach { it.imageUrl?.let(::add) }
            scene.allPerformers.forEach { it.imageUrl?.let(::add) }
        }
        return urls.any { it.contains("stashdb.org", ignoreCase = true) }
    }

    fun isKnownWesternStudioOrDomain(scene: StashScene): Boolean {
        val studioNames = listOfNotNull(
            scene.studioName?.trim()?.lowercase(Locale.US),
            scene.parentStudioName?.trim()?.lowercase(Locale.US),
            scene.studioId?.trim()?.lowercase(Locale.US)
        ).filter { it.isNotEmpty() }

        if (studioNames.any { s ->
                s in WESTERN_NON_JAV_EXACT_STUDIOS ||
                    WESTERN_NON_JAV_STUDIO_KEYWORDS.any { kw -> s.contains(kw) }
            }
        ) {
            return true
        }

        val urls = buildList {
            scene.sceneUrls.forEach { add(it.url) }
            scene.studioUrl?.let { add(it) }
            scene.coverUrl?.let { add(it) }
            scene.fallbackCoverUrl?.let { add(it) }
            scene.studioLogo?.let { add(it) }
        }
        return urls.any { url ->
            val u = url.lowercase(Locale.US)
            WESTERN_NON_JAV_DOMAINS.any { domain -> u.contains(domain) }
        }
    }

    fun isExplicitlyNonJavSource(scene: StashScene): Boolean {
        val idLower = scene.id.trim().lowercase(Locale.US)
        val studioIdLower = scene.studioId?.trim()?.lowercase(Locale.US).orEmpty()
        val studioNameLower = scene.studioName?.trim()?.lowercase(Locale.US).orEmpty()
        if (idLower.startsWith("ph_") || studioIdLower == "pornhub" || studioNameLower == "pornhub") {
            return true
        }
        if (idLower.startsWith("xh_") || studioIdLower == "xhamster" || studioNameLower == "xhamster") {
            return true
        }
        if (idLower.startsWith("sexmex:") || studioIdLower == "sexmex" || studioNameLower == "sexmex") {
            return true
        }
        if (hasExplicitJavSignal(scene)) return false
        if (isKnownWesternStudioOrDomain(scene)) return true
        if (hasStashDbAssetOrigin(scene)) {
            return extractStrictJavCodeInternal(scene, trustJavStashFlag = false) == null
        }
        return false
    }

    /**
     * Strictly extracts a valid JAV studio code from a scene (works on JAVStash, StashDB, and manual scenes)
     * without misidentifying Western StashDB production codes (e.g. BangBros "mih19337") or English title words with numbers.
     */
    fun extractStrictJavCode(scene: StashScene): String? {
        if (isExplicitlyNonJavSource(scene)) return null
        val trustJavStashFlag = scene.isJavStash && !hasStashDbAssetOrigin(scene)
        return extractStrictJavCodeInternal(scene, trustJavStashFlag = trustJavStashFlag)
    }

    private fun isPlausibleUnconfirmedJavDigits(
        digits: String,
        trustJavStashFlag: Boolean,
        hasExplicitJav: Boolean
    ): Boolean {
        if (trustJavStashFlag || hasExplicitJav) return true
        // Standard DVD release numbers without JAVStash/studio/URL corroboration have 2-4 digits
        // or 5+ digits padded with leading "00" (DMM CID format like 00456).
        // Rejects 5+ digit Western studio production codes like MIH-19337.
        if (digits.length >= 5 && !digits.startsWith("00")) return false
        return true
    }

    private fun extractStrictJavCodeInternal(
        scene: StashScene,
        trustJavStashFlag: Boolean
    ): String? {
        val hasExplicitJav = hasExplicitJavSignal(scene)
        val allowCompactCodeField = trustJavStashFlag || hasExplicitJav

        val cleanCode = scene.code?.trim().orEmpty()
        if (cleanCode.isNotEmpty()) {
            val fc2Match = FC2_CODE_IN_TEXT_REGEX.find(cleanCode)
            if (fc2Match != null) {
                return "FC2-PPV-${fc2Match.groupValues[1]}"
            }
            val heyzoMatch = HEYZO_CODE_REGEX.find(cleanCode)
            if (heyzoMatch != null) {
                return "HEYZO-${heyzoMatch.groupValues[1]}"
            }
            val tokyoHotMatch = TOKYOHOT_CODE_REGEX.find(cleanCode)
            if (tokyoHotMatch != null) {
                return tokyoHotMatch.groupValues[1].uppercase(Locale.US)
            }
            val caribCode = CARIB_CODE_IN_TEXT_REGEX.find(cleanCode)
            if (caribCode != null) {
                return caribCode.groupValues[1].replace('_', '-')
            }
            if (allowCompactCodeField) {
                val compactMatch = COMPACT_SINGLE_TOKEN_JAV_CODE_REGEX.matchEntire(cleanCode)
                if (compactMatch != null) {
                    val leadingDigits = compactMatch.groupValues[1]
                    val alphaPrefix = compactMatch.groupValues[2]
                    val numberPart = compactMatch.groupValues[3]
                    buildStandardJavCodeCandidates(leadingDigits, alphaPrefix, numberPart)?.let {
                        return it.canonicalCode
                    }
                }
            }
            if (STRICT_JAV_CODE_EXACT_REGEX.matches(cleanCode)) {
                val normalized = cleanCode.replace(Regex("[_\\s]+"), "-").uppercase(Locale.US)
                val prefix = normalized.substringBefore('-')
                val alphaOnly = prefix.dropWhile { it.isDigit() }
                val suffixDigits = normalized.substringAfter('-', "").filter { it.isDigit() }
                if (alphaOnly.length >= 2 &&
                    prefix !in NON_JAV_ENGLISH_PREFIXES &&
                    alphaOnly !in NON_JAV_ENGLISH_PREFIXES &&
                    isPlausibleUnconfirmedJavDigits(suffixDigits, trustJavStashFlag, hasExplicitJav)
                ) {
                    return normalized
                }
            }
        }

        val candidates = listOfNotNull(
            scene.code?.let { it to true },
            scene.title to false,
            scene.rawTitle?.let { it to false }
        )
        for ((text, isCodeField) in candidates) {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) continue

            val fc2Match = FC2_CODE_IN_TEXT_REGEX.find(trimmed)
            if (fc2Match != null) {
                return "FC2-PPV-${fc2Match.groupValues[1]}"
            }

            val heyzoMatch = HEYZO_CODE_REGEX.find(trimmed)
            if (heyzoMatch != null) {
                return "HEYZO-${heyzoMatch.groupValues[1]}"
            }

            val tokyoHotMatch = TOKYOHOT_CODE_REGEX.find(trimmed)
            if (tokyoHotMatch != null) {
                return tokyoHotMatch.groupValues[1].uppercase(Locale.US)
            }

            val carib = CARIB_CODE_IN_TEXT_REGEX.find(trimmed)
            if (carib != null) {
                return carib.groupValues[1].replace('_', '-')
            }

            // Single-token title/code (e.g. user manually added a scene titled "sone123" or "118abp123" or "SONE 123");
            // do not match unhyphenated StashDB scene.code unless explicitly JAV-corroborated.
            if (!isCodeField || allowCompactCodeField) {
                val cleanedToken = trimmed
                    .replace(JAV_FILENAME_NOISE_REGEX, " ")
                    .trim()
                    .trim('[', ']', '(', ')', '【', '】', '（', '）', '［', '］', '"', '\'')
                    .trim()
                val compactMatch = COMPACT_SINGLE_TOKEN_JAV_CODE_REGEX.matchEntire(cleanedToken)
                if (compactMatch != null) {
                    val leadingDigits = compactMatch.groupValues[1]
                    val alphaPrefix = compactMatch.groupValues[2]
                    val numberPart = compactMatch.groupValues[3]
                    buildStandardJavCodeCandidates(leadingDigits, alphaPrefix, numberPart)?.let {
                        return it.canonicalCode
                    }
                }
            }

            for (m in STRICT_JAV_TITLE_CODE_REGEX.findAll(trimmed)) {
                val raw = m.groupValues[1].replace('_', '-').uppercase(Locale.US)
                val prefix = raw.substringBefore('-')
                val alphaOnly = prefix.dropWhile { it.isDigit() }
                val suffix = raw.substringAfter('-', "")
                val suffixDigits = suffix.filter { it.isDigit() }
                val digitCount = suffixDigits.length
                val isSpecialPrefix = prefix == "3DSVR" || prefix.matches(Regex("""^T\d{2}$"""))
                val minDigitsRequired = if (trustJavStashFlag || hasExplicitJav || isSpecialPrefix) 2 else 3

                if (alphaOnly.length >= 2 &&
                    digitCount >= minDigitsRequired &&
                    prefix !in NON_JAV_ENGLISH_PREFIXES &&
                    alphaOnly !in NON_JAV_ENGLISH_PREFIXES &&
                    isPlausibleUnconfirmedJavDigits(suffixDigits, trustJavStashFlag, hasExplicitJav)
                ) {
                    return raw
                }
            }

            if (trustJavStashFlag || hasExplicitJav) {
                val spaced = STRICT_JAV_SPACED_CODE_REGEX.find(trimmed)
                if (spaced != null) {
                    val prefix = spaced.groupValues[1].uppercase(Locale.US)
                    val num = spaced.groupValues[2]
                    if (prefix !in NON_JAV_ENGLISH_PREFIXES) {
                        return "$prefix-$num"
                    }
                }
            }
        }
        return null
    }

    /**
     * Determines whether a StashScene is a JAV scene (whether from JAVStash, StashDB, or manual entry),
     * while strictly rejecting PornHub, SexMex, xHamster, and Western StashDB scenes (e.g. BangBros codes).
     */
    fun isJavScene(scene: StashScene): Boolean {
        if (isExplicitlyNonJavSource(scene)) return false
        if (scene.isJavStash) return true
        if (extractStrictJavCode(scene) != null) return true
        if (hasExplicitJavSignal(scene)) return true
        return false
    }

    private fun isLatinAsciiName(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.any { it in 'a'..'z' || it in 'A'..'Z' } &&
            trimmed.none { ch ->
                val code = ch.code
                (code in 0x3040..0x309F) ||
                    (code in 0x30A0..0x30FF) ||
                    (code in 0x4E00..0x9FFF) ||
                    (code in 0x3400..0x4DBF) ||
                    (code in 0xFF66..0xFF9F)
            }
    }

    fun resolveEnglishPerformerName(name: String, aliases: List<String>): String {
        val clean = name.trim()
        if (isLatinAsciiName(clean)) return clean
        val latinAlias = aliases.firstOrNull { isLatinAsciiName(it) }?.trim()
        return if (!latinAlias.isNullOrBlank()) latinAlias else clean
    }

    private const val SCENE_QUERY = """
        query QueryScenes(${'$'}input: SceneQueryInput!) {
          queryScenes(input: ${'$'}input) {
            count
            scenes {
              id
              title
              code
              details
              date
              duration
              director
              urls {
                url
                type
              }
              images { url }
              studio {
                id
                name
                urls { url type }
                images { url }
                parent {
                  id
                  name
                  urls { url type }
                  images { url }
                }
              }
              tags {
                id
                name
              }
              performers {
                as
                performer {
                  id
                  name
                  disambiguation
                  aliases
                  gender
                  images { url }
                }
              }
            }
          }
        }
    """

    private const val PROBE_SCENE_IDS_QUERY =
        "query ProbeSceneIds(\$input:SceneQueryInput!){queryScenes(input:\$input){scenes{id date}}}"

    private const val SCENE_FAST_QUERY = """
        query QueryScenesFast(${'$'}input: SceneQueryInput!) {
          queryScenes(input: ${'$'}input) {
            count
            scenes {
              id
              title
              code
              date
              duration
              images { url }
              studio {
                id
                name
                images { url }
                parent {
                  id
                  name
                  images { url }
                }
              }
              tags {
                id
                name
              }
              performers {
                performer {
                  id
                  name
                  gender
                  images { url }
                }
              }
            }
          }
        }
    """

    private const val SEARCH_SCENES_FAST_QUERY = """
        query SearchScenesFast(${'$'}term: String!, ${'$'}page: Int!, ${'$'}perPage: Int!) {
          searchScenes(term: ${'$'}term, page: ${'$'}page, per_page: ${'$'}perPage) {
            count
            scenes {
              id
              title
              code
              date
              duration
              images { url }
              studio {
                id
                name
                images { url }
                parent {
                  id
                  name
                  images { url }
                }
              }
              tags {
                id
                name
              }
              performers {
                performer {
                  id
                  name
                  gender
                  images { url }
                }
              }
            }
          }
        }
    """

    private const val SEARCH_SCENES_QUERY = """
        query SearchScenes(${'$'}term: String!, ${'$'}page: Int!, ${'$'}perPage: Int!) {
          searchScenes(term: ${'$'}term, page: ${'$'}page, per_page: ${'$'}perPage) {
            count
            scenes {
              id
              title
              code
              details
              date
              duration
              director
              urls {
                url
                type
              }
              images { url }
              studio {
                id
                name
                urls { url type }
                images { url }
                parent {
                  id
                  name
                  urls { url type }
                  images { url }
                }
              }
              tags {
                id
                name
              }
              performers {
                as
                performer {
                  id
                  name
                  disambiguation
                  aliases
                  gender
                  images { url }
                }
              }
            }
          }
        }
    """

    private const val SEARCH_TAGS_QUERY = """
        query SearchTags(${'$'}term: String!) {
          searchTags(term: ${'$'}term, limit: 25) {
            id
            name
          }
        }
    """

    private const val SEARCH_TAG_SINGULAR_QUERY = """
        query SearchTag(${'$'}term: String!) {
          searchTag(term: ${'$'}term, limit: 25) {
            id
            name
          }
        }
    """

    private const val QUERY_TAGS_QUERY = """
        query QueryTags(${'$'}input: TagQueryInput!) {
          queryTags(input: ${'$'}input) {
            count
            tags {
              id
              name
            }
          }
        }
    """

    private const val INTROSPECT_JAVSTASH_QUERY = """
        query IntrospectJavStash {
          queryType: __type(name: "Query") {
            fields {
              name
            }
          }
          sceneInput: __type(name: "SceneQueryInput") {
            inputFields {
              name
              type {
                name
                kind
                ofType {
                  name
                  kind
                  ofType {
                    name
                    kind
                  }
                }
              }
            }
          }
          tagInput: __type(name: "TagQueryInput") {
            inputFields {
              name
            }
          }
          criterionEnum: __type(name: "CriterionModifier") {
            enumValues {
              name
            }
          }
          hierarchicalInput: __type(name: "HierarchicalMultiIDCriterionInput") {
            inputFields {
              name
            }
          }
        }
    """

    private const val SEARCH_PERFORMERS_QUERY = """
        query SearchPerformers(${'$'}term: String!) {
          searchPerformers(term: ${'$'}term, limit: 30) {
            count
            performers {
              id
              name
              disambiguation
              aliases
              gender
              country
              images { url }
            }
          }
        }
    """

    private const val FIND_PERFORMER_QUERY = """
        query FindPerformer(${'$'}id: ID!) {
          findPerformer(id: ${'$'}id) {
            id
            name
            disambiguation
            aliases
            images { url }
          }
        }
    """

    private const val SEARCH_STUDIOS_QUERY = """
        query SearchStudios(${'$'}term: String!) {
          searchStudio(term: ${'$'}term, limit: 30) {
            id
            name
            urls { url type }
            images { url }
            parent {
              id
              name
              urls { url type }
              images { url }
              parent {
                id
                name
                images { url }
              }
            }
            child_studios {
              id
              name
              images { url }
              child_studios {
                id
              }
            }
          }
        }
    """

    private const val FIND_STUDIO_QUERY = """
        query FindStudio(${'$'}id: ID!) {
          findStudio(id: ${'$'}id) {
            id
            name
            urls { url type }
            images { url }
            parent {
              id
              name
              urls { url type }
              images { url }
            }
            child_studios {
              id
              name
              images { url }
              child_studios {
                id
              }
            }
          }
        }
    """

    private const val STUDIO_HIERARCHY_QUERY = """
        query FindStudioHierarchy(${'$'}id: ID!) {
          findStudio(id: ${'$'}id) {
            id
            child_studios {
              id
              child_studios { id }
            }
          }
        }
    """

    private val dateFormats = arrayOf(
        "yyyy-MM-dd",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM",
        "yyyy"
    )

    private val parsedDateCache = com.example.util.BoundedTtlCache<String, Long>(2000, ttlMs = 0L)
    private const val INVALID_DATE_SENTINEL = Long.MIN_VALUE

    private val threadLocalDateFormats = object : ThreadLocal<Array<SimpleDateFormat>>() {
        override fun initialValue(): Array<SimpleDateFormat> {
            val utc = TimeZone.getTimeZone("UTC")
            return Array(dateFormats.size) { i ->
                SimpleDateFormat(dateFormats[i], Locale.US).apply { timeZone = utc }
            }
        }
    }

    fun parseDateToMillis(dateStr: String?): Long? {
        if (dateStr.isNullOrBlank()) return null
        val clean = dateStr.trim()
        parsedDateCache.get(clean)?.let { cached ->
            return if (cached == INVALID_DATE_SENTINEL) null else cached
        }

        if (clean.length == 10 && clean[4] == '-' && clean[7] == '-') {
            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    val millis = java.time.LocalDate.parse(clean)
                        .atStartOfDay(java.time.ZoneOffset.UTC)
                        .toInstant()
                        .toEpochMilli()
                    parsedDateCache.put(clean, millis)
                    return millis
                }
            } catch (_: Exception) {}
        }
        val formatters = threadLocalDateFormats.get()
        if (formatters != null) {
            for (sdf in formatters) {
                try {
                    val parsed = sdf.parse(clean)
                    if (parsed != null) {
                        parsedDateCache.put(clean, parsed.time)
                        return parsed.time
                    }
                } catch (_: Exception) {}
            }
        }
        parsedDateCache.put(clean, INVALID_DATE_SENTINEL)
        return null
    }

    private fun extractDomain(urlStr: String): String? {
        return try {
            val cleanUrl = if (!urlStr.startsWith("http://") && !urlStr.startsWith("https://")) {
                "https://$urlStr"
            } else urlStr
            val uri = java.net.URI(cleanUrl)
            val host = uri.host ?: return null
            if (host.startsWith("www.")) host.substring(4) else host
        } catch (_: Exception) {
            null
        }
    }

    private fun extractStudioLogo(studioObj: JSONObject?): String? {
        if (studioObj == null) return null

        val directImages = studioObj.optJSONArray("images")
        if (directImages != null && directImages.length() > 0) {
            val url = directImages.optJSONObject(0)?.optString("url")?.trim()
            if (!url.isNullOrBlank()) return url
        }

        val parentObj = studioObj.optJSONObject("parent")
        if (parentObj != null) {
            val parentImages = parentObj.optJSONArray("images")
            if (parentImages != null && parentImages.length() > 0) {
                val url = parentImages.optJSONObject(0)?.optString("url")?.trim()
                if (!url.isNullOrBlank()) return url
            }

            val grandParentObj = parentObj.optJSONObject("parent")
            if (grandParentObj != null) {
                val grandParentImages = grandParentObj.optJSONArray("images")
                if (grandParentImages != null && grandParentImages.length() > 0) {
                    val url = grandParentImages.optJSONObject(0)?.optString("url")?.trim()
                    if (!url.isNullOrBlank()) return url
                }
            }
        }

        val urlsArray = studioObj.optJSONArray("urls") ?: parentObj?.optJSONArray("urls")
        if (urlsArray != null) {
            for (i in 0 until urlsArray.length()) {
                val urlItem = urlsArray.optJSONObject(i)?.optString("url")
                if (!urlItem.isNullOrBlank()) {
                    val domain = extractDomain(urlItem)
                    if (!domain.isNullOrBlank() && !domain.contains("stashdb.org") && !domain.contains("javstash.org")) {
                        return "https://www.google.com/s2/favicons?domain=$domain&sz=128"
                    }
                }
            }
        }
        return null
    }

    private suspend fun executeGraphQL(
        query: String,
        variables: JSONObject,
        apiKey: String,
        isJavStash: Boolean = false
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        val providerLabel = if (isJavStash) "JAVStash.org" else "StashDB"
        val endpoint = if (isJavStash) JAVSTASH_GRAPHQL_ENDPOINT else GRAPHQL_ENDPOINT
        if (apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("$providerLabel API Key is required"))
        }
        val bodyString = try {
            val minifiedQuery = query
                .trimIndent()
                .replace(Regex("\\s+"), " ")
                .trim()
            JSONObject().apply {
                put("query", minifiedQuery)
                put("variables", variables)
            }.toString()
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        var lastException: Exception? = null
        for (attempt in 0..1) {
            if (attempt > 0) {
                delay(180L)
            }
            try {
                val request = Request.Builder()
                    .url(endpoint)
                    .header("ApiKey", apiKey.trim())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .post(bodyString.toRequestBody(JSON_MEDIA_TYPE))
                    .build()

                val call = NetworkClient.graphqlClient.newCall(request)
                val (code, rawBody, isSuccessful) = suspendCancellableCoroutine<Triple<Int, String, Boolean>> { cont ->
                    cont.invokeOnCancellation {
                        call.cancel()
                    }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) {
                                cont.resumeWithException(e)
                            }
                        }

                        override fun onResponse(call: Call, response: Response) {
                            response.use { resp ->
                                val statusCode = resp.code
                                val ok = resp.isSuccessful
                                val body = try {
                                    resp.body?.string().orEmpty()
                                } catch (e: IOException) {
                                    if (cont.isActive) cont.resumeWithException(e)
                                    return
                                }
                                if (cont.isActive) {
                                    cont.resume(Triple(statusCode, body, ok))
                                }
                            }
                        }
                    })
                }

                if (!isSuccessful) {
                    val httpErr = Exception("$providerLabel Error: HTTP $code")
                    if (attempt == 0 && (code == 429 || code == 502 || code == 503 || code == 504)) {
                        lastException = httpErr
                    } else {
                        return@withContext Result.failure(httpErr)
                    }
                } else {
                    val json = JSONObject(rawBody)
                    val errors = json.optJSONArray("errors")
                    if (errors != null && errors.length() > 0) {
                        val errorMsg = errors.optJSONObject(0)?.optString("message") ?: "GraphQL query error"
                        return@withContext Result.failure(Exception(errorMsg))
                    }

                    val dataObj = json.optJSONObject("data") ?: JSONObject()
                    return@withContext Result.success(dataObj)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                lastException = e
                if (attempt == 1) {
                    return@withContext Result.failure(e)
                }
            } catch (e: Exception) {
                return@withContext Result.failure(e)
            }
        }
        Result.failure(lastException ?: Exception("Failed to execute $providerLabel GraphQL query"))
    }

    suspend fun searchPerformers(
        query: String,
        apiKey: String,
        blockMalePerformers: Boolean = true,
        isJavStash: Boolean = false
    ): Result<List<StashPerformer>> {
        val clean = query.trim()
        if (clean.isEmpty()) return Result.success(emptyList())
        val cacheKey = "perf:$isJavStash:$blockMalePerformers:${clean.lowercase()}"
        getCachedSearchValue(performerSearchCache, cacheKey)?.let { cached ->
            return Result.success(cached)
        }
        inFlightPerformerSearchTasks[cacheKey]?.takeIf { !it.isCancelled }?.let { existing ->
            return existing.await()
        }
        val task = sharedMetadataLookupScope.async {
            val vars = JSONObject().apply { put("term", clean) }
            executeGraphQL(SEARCH_PERFORMERS_QUERY, vars, apiKey, isJavStash).map { dataObj ->
            val performersArray = dataObj.optJSONObject("searchPerformers")?.optJSONArray("performers") ?: JSONArray()
            val results = mutableListOf<StashPerformer>()
            for (i in 0 until performersArray.length()) {
                val item = performersArray.optJSONObject(i) ?: continue
                val gender = extractNormalizedGender(item)
                if (blockMalePerformers && gender != "FEMALE") continue

                val id = item.optString("id")
                val rawName = item.optString("name")
                if (id.isBlank() || rawName.isBlank()) continue

                val disambiguation = item.optString("disambiguation").ifBlank { null }
                val country = item.optString("country").ifBlank { null }

                val aliasesList = mutableListOf<String>()
                val aliasesArray = item.optJSONArray("aliases")
                if (aliasesArray != null) {
                    for (j in 0 until aliasesArray.length()) {
                        val alias = aliasesArray.optString(j)
                        if (alias.isNotBlank()) aliasesList.add(alias)
                    }
                }

                val displayName = if (isJavStash) resolveEnglishPerformerName(rawName, aliasesList) else rawName
                if (isJavStash && displayName != rawName && !aliasesList.contains(rawName)) {
                    aliasesList.add(0, rawName)
                }

                val imagesSet = LinkedHashSet<String>()
                val imagesArray = item.optJSONArray("images")
                if (imagesArray != null) {
                    for (j in 0 until imagesArray.length()) {
                        val url = imagesArray.optJSONObject(j)?.optString("url")?.trim()
                        if (!url.isNullOrBlank()) imagesSet.add(url)
                    }
                }

                results.add(
                    StashPerformer(
                        id = id,
                        name = displayName,
                        disambiguation = disambiguation,
                        aliases = aliasesList,
                        gender = gender,
                        country = country,
                        imageUrl = imagesSet.firstOrNull(),
                        images = imagesSet.toList(),
                        isJavStash = isJavStash
                    )
                )
            }
                val deduped = results.distinctBy { it.id }
                putCachedSearchValue(performerSearchCache, cacheKey, deduped)
                deduped
            }
        }
        val prev = inFlightPerformerSearchTasks.putIfAbsent(cacheKey, task)
        if (prev != null) {
            task.cancel()
            return prev.await()
        }
        task.invokeOnCompletion {
            inFlightPerformerSearchTasks.remove(cacheKey, task)
        }
        return task.await()
    }

    internal fun buildPerformerMatchTargets(
        primaryName: String,
        extraNames: Collection<String> = emptyList()
    ): List<String> {
        val ordered = LinkedHashSet<String>()
        fun addVariant(raw: String) {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return
            ordered.add(trimmed)
            val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (tokens.size == 2) {
                ordered.add("${tokens[1]} ${tokens[0]}")
            }
        }
        addVariant(primaryName)
        extraNames.forEach { addVariant(it) }
        return ordered.toList()
    }

    internal fun doesPerformerMatchAnyTarget(
        performer: StashPerformer,
        stashDbId: String?,
        targetVariants: List<String>
    ): Boolean {
        if (!stashDbId.isNullOrBlank() && performer.id.equals(stashDbId.trim(), ignoreCase = true)) {
            return true
        }
        val normalizedTargets = targetVariants.mapNotNull { variant ->
            variant.trim().lowercase(Locale.US).takeIf { it.isNotEmpty() }
        }.toSet()
        val collapsedTargets = targetVariants.mapNotNull { variant ->
            variant.lowercase(Locale.US).replace(Regex("[^a-z0-9\\p{L}]"), "").takeIf { it.length >= 2 }
        }.toSet()

        val candidateStrings = listOf(performer.name) + performer.aliases
        for (candidate in candidateStrings) {
            val lower = candidate.trim().lowercase(Locale.US)
            if (lower in normalizedTargets) return true
            val collapsed = lower.replace(Regex("[^a-z0-9\\p{L}]"), "")
            if (collapsed.length >= 2 && collapsed in collapsedTargets) return true
        }
        return false
    }

    internal fun normalizeGalleryImageUrlKey(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val withoutFragment = trimmed.substringBefore('#').trim()
        val schemeIdx = withoutFragment.indexOf("://")
        if (schemeIdx <= 0) return withoutFragment
        val scheme = withoutFragment.substring(0, schemeIdx).lowercase(Locale.US)
        val rest = withoutFragment.substring(schemeIdx + 3)
        val slashIdx = rest.indexOf('/')
        val queryIdx = rest.indexOf('?')
        val authorityEnd = when {
            slashIdx >= 0 && queryIdx >= 0 -> minOf(slashIdx, queryIdx)
            slashIdx >= 0 -> slashIdx
            queryIdx >= 0 -> queryIdx
            else -> rest.length
        }
        val authority = rest.substring(0, authorityEnd).lowercase(Locale.US)
        val pathAndQuery = rest.substring(authorityEnd)
        val normalizedPathAndQuery = if (pathAndQuery.contains('?')) {
            val pathPart = pathAndQuery.substringBefore('?').trimEnd('/')
            val queryPart = pathAndQuery.substringAfter('?')
            "$pathPart?$queryPart"
        } else {
            pathAndQuery.trimEnd('/')
        }
        return "$scheme://$authority$normalizedPathAndQuery"
    }

    internal fun deduplicateOfficialImages(urls: Collection<String>): List<String> {
        val seenKeys = HashSet<String>()
        val result = ArrayList<String>(urls.size)
        for (raw in urls) {
            val clean = raw.trim()
            if (clean.isEmpty()) continue
            val key = normalizeGalleryImageUrlKey(clean)
            if (key.isNotEmpty() && seenKeys.add(key)) {
                result.add(clean)
            }
        }
        return result
    }

    /**
     * Composes the final Adjust Photo gallery:
     * - Exact official performer images in authoritative website order.
     * - Prepends ONLY the currently selected custom image if it is not already in the official list.
     * - Never injects stale originalImageUrl values or scene-scraped images.
     */
    fun composeAdjustPhotoGallery(
        officialImages: List<String>,
        activeSelectedUrl: String?
    ): List<String> {
        val cleanOfficial = deduplicateOfficialImages(officialImages)
        val cleanActive = activeSelectedUrl?.trim().orEmpty()
        if (cleanActive.isEmpty()) return cleanOfficial
        val activeKey = normalizeGalleryImageUrlKey(cleanActive)
        val alreadyInOfficial = cleanOfficial.any { normalizeGalleryImageUrlKey(it) == activeKey }
        return if (alreadyInOfficial) {
            cleanOfficial
        } else {
            listOf(cleanActive) + cleanOfficial
        }
    }

    /**
     * Picks at most ONE single best matching performer from search results on the same endpoint
     * so multiple profiles sharing a partial name or alias are never merged together.
     */
    internal fun selectBestSinglePerformerMatch(
        candidates: List<StashPerformer>,
        stashDbId: String?,
        targetVariants: List<String>
    ): StashPerformer? {
        if (candidates.isEmpty()) return null
        val cleanId = stashDbId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanId != null) {
            candidates.firstOrNull { it.id.equals(cleanId, ignoreCase = true) }?.let { return it }
        }

        val normalizedTargets = targetVariants.mapNotNull { variant ->
            variant.trim().lowercase(Locale.US).takeIf { it.isNotEmpty() }
        }.toSet()
        val collapsedTargets = targetVariants.mapNotNull { variant ->
            variant.lowercase(Locale.US).replace(Regex("[^a-z0-9\\p{L}]"), "").takeIf { it.length >= 2 }
        }.toSet()

        fun scoreCandidate(candidate: StashPerformer): Int {
            val lowerName = candidate.name.trim().lowercase(Locale.US)
            if (lowerName in normalizedTargets) return 4
            val collapsedName = lowerName.replace(Regex("[^a-z0-9\\p{L}]"), "")
            if (collapsedName.length >= 2 && collapsedName in collapsedTargets) return 3
            for (alias in candidate.aliases) {
                val lowerAlias = alias.trim().lowercase(Locale.US)
                if (lowerAlias in normalizedTargets) return 2
                val collapsedAlias = lowerAlias.replace(Regex("[^a-z0-9\\p{L}]"), "")
                if (collapsedAlias.length >= 2 && collapsedAlias in collapsedTargets) return 1
            }
            return 0
        }

        return candidates
            .map { it to scoreCandidate(it) }
            .filter { it.second > 0 }
            .maxWithOrNull(
                compareBy<Pair<StashPerformer, Int>> { it.second }
                    .thenBy { it.first.images.size }
            )
            ?.first
    }

    internal suspend fun resolveOfficialPerformerImages(
        stashDbId: String?,
        performerName: String,
        lookupById: suspend (String) -> List<String>?,
        searchByTerm: suspend (String) -> List<StashPerformer>
    ): List<String> {
        val cleanId = stashDbId?.trim()?.takeIf { it.isNotBlank() }
        val cleanName = performerName.trim()

        // 1. Authoritative direct ID lookup on the actor's single source:
        //    If the profile exists on the official site (even with 0, 1, or 2 images), stop immediately.
        if (cleanId != null) {
            val directImages = lookupById(cleanId)
            if (directImages != null) {
                return deduplicateOfficialImages(directImages)
            }
        }

        // 2. Fallback ONLY when ID is absent or not found on the authoritative source:
        //    Search the SAME source, pick ONE single best exact match, and return its exact images.
        val targets = buildPerformerMatchTargets(cleanName)
        if (targets.isEmpty()) return emptyList()

        val candidates = ArrayList<StashPerformer>()
        val seenIds = HashSet<String>()
        for (term in targets.take(2)) {
            val found = searchByTerm(term)
            for (perf in found) {
                if (seenIds.add(perf.id)) {
                    candidates.add(perf)
                }
            }
            // Stop searching extra name variants as soon as an exact primary-name match is found
            val earlyBest = selectBestSinglePerformerMatch(candidates, cleanId, targets)
            if (earlyBest != null && earlyBest.name.trim().lowercase(Locale.US) in targets.map { it.lowercase(Locale.US) }) {
                break
            }
        }

        val bestMatch = selectBestSinglePerformerMatch(candidates, cleanId, targets) ?: return emptyList()
        val fullProfileImages = if (bestMatch.id.isNotBlank()) {
            lookupById(bestMatch.id)
        } else {
            null
        }
        val rawImages = fullProfileImages ?: buildList {
            addAll(bestMatch.images)
            if (!bestMatch.imageUrl.isNullOrBlank()) add(bestMatch.imageUrl)
        }
        return deduplicateOfficialImages(rawImages)
    }

    suspend fun fetchPerformerAllImages(
        stashDbId: String?,
        performerName: String,
        apiKey: String,
        isJavStash: Boolean = false,
        @Suppress("UNUSED_PARAMETER") secondaryApiKey: String = ""
    ): List<String> = coroutineScope {
        val cleanId = stashDbId?.trim()?.takeIf { it.isNotBlank() }
        val cleanName = performerName.trim()
        val cacheKey = "official_gallery_v2:$isJavStash:${cleanId.orEmpty().lowercase(Locale.US)}:${cleanName.lowercase(Locale.US)}"
        getCachedSearchValue(performerImagesGalleryCache, cacheKey)?.let { cached ->
            return@coroutineScope cached
        }
        if (apiKey.isBlank()) return@coroutineScope emptyList()

        suspend fun fetchProfileImagesById(targetId: String): List<String>? {
            val vars = JSONObject().apply { put("id", targetId) }
            val result = executeGraphQL(FIND_PERFORMER_QUERY, vars, apiKey, isJavStash)
            val dataObj = result.getOrNull() ?: return null
            val perfObj = dataObj.optJSONObject("findPerformer") ?: return null
            val imagesArr = perfObj.optJSONArray("images")
            val urls = ArrayList<String>()
            if (imagesArr != null) {
                for (i in 0 until imagesArr.length()) {
                    val url = imagesArr.optJSONObject(i)?.optString("url")?.trim()
                    if (!url.isNullOrBlank()) urls.add(url)
                }
            }
            return urls
        }

        val finalImages = resolveOfficialPerformerImages(
            stashDbId = cleanId,
            performerName = cleanName,
            lookupById = { id -> fetchProfileImagesById(id) },
            searchByTerm = { term ->
                searchPerformers(
                    query = term,
                    apiKey = apiKey,
                    blockMalePerformers = false,
                    isJavStash = isJavStash
                ).getOrNull().orEmpty()
            }
        )

        if (finalImages.isNotEmpty()) {
            putCachedSearchValue(performerImagesGalleryCache, cacheKey, finalImages)
        }
        finalImages
    }

    private fun hierarchyCacheKey(studioId: String, isJavStash: Boolean): String {
        return if (isJavStash) "jav:$studioId" else "stash:$studioId"
    }

    private fun getCachedStudioHierarchy(hKey: String): List<String>? {
        studioHierarchyCache.get(hKey)?.let { return it }
        val ctx = appPrefsContext ?: return null
        return runCatching {
            val prefs = ctx.getSharedPreferences(STUDIO_HIERARCHY_PREFS, Context.MODE_PRIVATE)
            val raw = prefs.getString(hKey, null) ?: return null
            val obj = JSONObject(raw)
            val cachedAt = obj.optLong("ts", 0L)
            if (System.currentTimeMillis() - cachedAt > STUDIO_HIERARCHY_TTL_MS) {
                prefs.edit().remove(hKey).apply()
                return null
            }
            val arr = obj.optJSONArray("ids") ?: return null
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "").trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
            if (list.isNotEmpty()) {
                studioHierarchyCache.put(hKey, list)
                list
            } else {
                null
            }
        }.getOrNull()
    }

    private fun putCachedStudioHierarchy(hKey: String, ids: List<String>) {
        if (ids.isEmpty()) return
        studioHierarchyCache.put(hKey, ids)
        val ctx = appPrefsContext ?: return
        runCatching {
            val payload = JSONObject().apply {
                put("ts", System.currentTimeMillis())
                put("ids", JSONArray().apply { ids.forEach { put(it) } })
            }.toString()
            ctx.getSharedPreferences(STUDIO_HIERARCHY_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(hKey, payload)
                .apply()
        }
    }

    private fun studioDetailCacheKey(id: String, isJavStash: Boolean): String =
        "${if (isJavStash) "jav" else "stash"}:${id.trim().lowercase()}"

    fun getCachedStudioDetail(id: String, isJavStash: Boolean = false): StashStudio? {
        val clean = id.trim()
        if (clean.isEmpty()) return null
        return getCachedSearchValue(studioDetailCache, studioDetailCacheKey(clean, isJavStash))
    }

    internal fun parseStudioJsonObject(
        studioObj: JSONObject,
        isJavStash: Boolean = false,
        fallbackId: String? = null
    ): StashStudio? {
        val id = studioObj.optString("id").trim().ifBlank { fallbackId?.trim().orEmpty() }
        val name = studioObj.optString("name").trim()
        if (id.isBlank() || name.isBlank()) return null

        val parentObj = studioObj.optJSONObject("parent")
        val parentId = parentObj?.optString("id")?.trim()?.ifBlank { null }
        val parentName = parentObj?.optString("name")?.trim()?.ifBlank { null }
        val parentLogoUrl = extractStudioLogo(parentObj)
        val logoUrl = extractStudioLogo(studioObj)

        if (!parentName.isNullOrBlank() && !parentLogoUrl.isNullOrBlank()) {
            cacheResolvedStudioLogo(parentName, parentLogoUrl, isJavStash)
        }
        if (!logoUrl.isNullOrBlank()) {
            cacheResolvedStudioLogo(name, logoUrl, isJavStash)
        }

        val childIds = LinkedHashSet<String>()
        val childStudios = mutableListOf<StashStudioRef>()
        val seenChildKeys = HashSet<String>()
        val childArray = studioObj.optJSONArray("child_studios")
        if (childArray != null) {
            for (c in 0 until childArray.length()) {
                val childObj = childArray.optJSONObject(c) ?: continue
                val cId = childObj.optString("id").trim()
                val cName = childObj.optString("name").trim()
                if (cId.isNotBlank()) childIds.add(cId)

                val directChildImages = childObj.optJSONArray("images")
                val childLogo = directChildImages?.optJSONObject(0)?.optString("url")?.trim()?.takeIf { it.isNotEmpty() }
                if (cName.isNotBlank() && !childLogo.isNullOrBlank()) {
                    cacheResolvedStudioLogo(cName, childLogo, isJavStash)
                }

                val subChildArr = childObj.optJSONArray("child_studios")
                var hasNestedChildren = false
                if (subChildArr != null) {
                    for (j in 0 until subChildArr.length()) {
                        val subId = subChildArr.optJSONObject(j)?.optString("id")?.trim()
                        if (!subId.isNullOrBlank()) {
                            childIds.add(subId)
                            hasNestedChildren = true
                        }
                    }
                }

                if (cId.isNotBlank() && cName.isNotBlank()) {
                    val dedupKey = cId.lowercase()
                    if (seenChildKeys.add(dedupKey)) {
                        childStudios.add(
                            StashStudioRef(
                                id = cId,
                                name = cName,
                                logoUrl = childLogo,
                                isJavStash = isJavStash,
                                hasChildStudios = hasNestedChildren
                            )
                        )
                    }
                }
            }
        }

        val childIdList = childIds.toList()
        putCachedStudioHierarchy(hierarchyCacheKey(id, isJavStash), (listOf(id) + childIdList).distinct())

        return StashStudio(
            id = id,
            name = name,
            parentName = parentName,
            logoUrl = logoUrl,
            childIds = childIdList,
            isJavStash = isJavStash,
            parentId = parentId,
            parentLogoUrl = parentLogoUrl,
            childStudios = childStudios.sortedBy { it.name.lowercase() }
        )
    }

    private fun cacheResolvedStudioLogo(studioName: String, logoUrl: String, isJavStash: Boolean) {
        val baseKey = studioName.trim().lowercase().replace(nonAlphaNumRegex, "")
        if (baseKey.length < 2 || logoUrl.isBlank()) return
        val cacheKey = if (isJavStash) "jav:$baseKey" else baseKey
        studioStashLogoCache.put(cacheKey, logoUrl)
    }

    suspend fun searchStudios(
        query: String,
        apiKey: String,
        isJavStash: Boolean = false
    ): Result<List<StashStudio>> {
        val clean = query.trim()
        if (clean.isEmpty()) return Result.success(emptyList())
        val cacheKey = "studio:$isJavStash:${clean.lowercase()}"
        getCachedSearchValue(studioSearchCache, cacheKey)?.let { cached ->
            return Result.success(cached)
        }
        inFlightStudioSearchTasks[cacheKey]?.takeIf { !it.isCancelled }?.let { existing ->
            return existing.await()
        }
        val task = sharedMetadataLookupScope.async {
            val vars = JSONObject().apply { put("term", clean) }
            executeGraphQL(SEARCH_STUDIOS_QUERY, vars, apiKey, isJavStash).map { dataObj ->
                val studiosArray = dataObj.optJSONArray("searchStudio") ?: JSONArray()
                val results = mutableListOf<StashStudio>()

                for (i in 0 until studiosArray.length()) {
                    val item = studiosArray.optJSONObject(i) ?: continue
                    val parsed = parseStudioJsonObject(item, isJavStash = isJavStash) ?: continue
                    results.add(parsed)
                    putCachedSearchValue(studioDetailCache, studioDetailCacheKey(parsed.id, isJavStash), parsed)
                }
                val deduped = results.distinctBy { it.id }
                putCachedSearchValue(studioSearchCache, cacheKey, deduped)
                deduped
            }
        }
        val prev = inFlightStudioSearchTasks.putIfAbsent(cacheKey, task)
        if (prev != null) {
            task.cancel()
            return prev.await()
        }
        task.invokeOnCompletion {
            inFlightStudioSearchTasks.remove(cacheKey, task)
        }
        return task.await()
    }

    suspend fun findStudio(
        id: String,
        apiKey: String = "",
        isJavStash: Boolean = false,
        forceRefresh: Boolean = false
    ): StashStudio? {
        val cleanId = id.trim()
        if (cleanId.isBlank()) return null
        if (!forceRefresh) {
            getCachedStudioDetail(cleanId, isJavStash)?.let { return it }
        }
        val cacheKey = studioDetailCacheKey(cleanId, isJavStash)
        if (!forceRefresh) {
            inFlightFindStudioTasks[cacheKey]?.takeIf { !it.isCancelled }?.let { existing ->
                return existing.await()
            }
        }
        val task = sharedMetadataLookupScope.async {
            val vars = JSONObject().apply { put("id", cleanId) }
            val result = executeGraphQL(FIND_STUDIO_QUERY, vars, apiKey, isJavStash)
            val studioObj = result.getOrNull()?.optJSONObject("findStudio") ?: return@async null
            val parsed = parseStudioJsonObject(studioObj, isJavStash = isJavStash, fallbackId = cleanId) ?: return@async null
            putCachedSearchValue(studioDetailCache, cacheKey, parsed)
            parsed
        }
        val prev = if (!forceRefresh) inFlightFindStudioTasks.putIfAbsent(cacheKey, task) else null
        if (prev != null) {
            task.cancel()
            return prev.await()
        }
        task.invokeOnCompletion {
            inFlightFindStudioTasks.remove(cacheKey, task)
        }
        return task.await()
    }

    suspend fun resolveStudioHierarchy(
        studioId: String?,
        studioName: String,
        apiKey: String,
        isJavStash: Boolean = false,
        forceRefresh: Boolean = false
    ): StashStudio? {
        val cleanId = studioId?.trim().orEmpty()
        val isRemoteId = cleanId.isNotEmpty() &&
            !cleanId.equals("sexmex", ignoreCase = true) &&
            !cleanId.equals("pornhub", ignoreCase = true) &&
            !cleanId.equals("xhamster", ignoreCase = true) &&
            !cleanId.startsWith("http", ignoreCase = true) &&
            !cleanId.startsWith("studio_", ignoreCase = true)
        if (isRemoteId) {
            val found = findStudio(
                id = cleanId,
                apiKey = apiKey,
                isJavStash = isJavStash,
                forceRefresh = forceRefresh
            )
            if (found != null) return found
        }

        val cleanName = studioName.trim()
        if (cleanName.isBlank() || cleanName.equals("SexMex", ignoreCase = true)) return null
        val searchList = searchStudios(
            query = cleanName,
            apiKey = apiKey,
            isJavStash = isJavStash
        ).getOrNull().orEmpty()
        val matched = searchList.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
            ?: searchList.firstOrNull {
                it.name.lowercase().replace(nonAlphaNumRegex, "") ==
                    cleanName.lowercase().replace(nonAlphaNumRegex, "")
            }
            ?: return null
        return findStudio(
            id = matched.id,
            apiKey = apiKey,
            isJavStash = isJavStash,
            forceRefresh = forceRefresh
        ) ?: matched
    }

    private suspend fun fetchStudioHierarchyIds(
        studioId: String,
        apiKey: String,
        isJavStash: Boolean = false
    ): List<String> {
        val hKey = hierarchyCacheKey(studioId, isJavStash)
        getCachedStudioHierarchy(hKey)?.let { return it }
        val vars = JSONObject().apply { put("id", studioId) }
        val result = executeGraphQL(STUDIO_HIERARCHY_QUERY, vars, apiKey, isJavStash)
        val studioObj = result.getOrNull()?.optJSONObject("findStudio") ?: return listOf(studioId)

        val idsList = LinkedHashSet<String>().apply { add(studioId) }
        val childArray = studioObj.optJSONArray("child_studios")
        if (childArray != null) {
            for (i in 0 until childArray.length()) {
                val child = childArray.optJSONObject(i) ?: continue
                val cId = child.optString("id")
                if (cId.isNotBlank()) idsList.add(cId)
                val subChildArr = child.optJSONArray("child_studios")
                if (subChildArr != null) {
                    for (j in 0 until subChildArr.length()) {
                        val subId = subChildArr.optJSONObject(j)?.optString("id")
                        if (!subId.isNullOrBlank()) idsList.add(subId)
                    }
                }
            }
        }
        return idsList.toList().also { putCachedStudioHierarchy(hKey, it) }
    }

    private val STASHDB_COMPILATION_WORD_REGEX = Regex("\\bcompilations?\\b", RegexOption.IGNORE_CASE)

    fun isCompilationTitle(title: String?): Boolean {
        val clean = title?.trim().orEmpty()
        if (clean.isEmpty()) return false
        return STASHDB_COMPILATION_WORD_REGEX.containsMatchIn(clean)
    }

    fun isStashDbScene(scene: StashScene): Boolean {
        if (scene.isJavStash) return false
        if (isPornhubOrXhamsterCatalogScene(scene)) return false
        if (com.example.util.SexMexCoverCache.isSexMexScene(scene)) return false
        return true
    }

    fun isStashDbCompilationTitleScene(scene: StashScene): Boolean {
        if (!isStashDbScene(scene)) return false
        return isCompilationTitle(scene.rawTitle) || isCompilationTitle(scene.title)
    }

    private fun extractRawTitleFromSceneJson(sceneJson: String): String? {
        if (sceneJson.isBlank() || !sceneJson.contains("compilation", ignoreCase = true)) return null
        return runCatching {
            JSONObject(sceneJson).optString("rawTitle").takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun isNonStashDbNotificationOrPending(
        isJavStash: Boolean,
        sourceType: String,
        sourceId: String,
        studioId: String?,
        studioName: String?,
        sceneId: String
    ): Boolean {
        if (isJavStash) return true
        if (sourceType.equals("ONLYHAVEN_CREATOR", ignoreCase = true)) return true
        if (sourceType.equals("CATALOGUE", ignoreCase = true)) return true
        val sIdLower = sourceId.trim().lowercase()
        val stIdLower = studioId?.trim()?.lowercase().orEmpty()
        val stNameLower = studioName?.trim()?.lowercase().orEmpty()
        val scIdLower = sceneId.trim().lowercase()
        if (stIdLower == "sexmex" || stNameLower == "sexmex" ||
            sIdLower.startsWith("sexmex") || sIdLower.contains("sexmex.xxx") ||
            scIdLower.contains("sexmex.xxx") || scIdLower.startsWith("sexmex:")
        ) {
            return true
        }
        if (stIdLower == "pornhub" || stNameLower == "pornhub" ||
            sIdLower.startsWith("ph_") || sIdLower.startsWith("pornhub") || scIdLower.startsWith("ph_")
        ) {
            return true
        }
        if (stIdLower == "xhamster" || stNameLower == "xhamster" ||
            sIdLower.startsWith("xh_") || sIdLower.startsWith("xhamster") || scIdLower.startsWith("xh_")
        ) {
            return true
        }
        return false
    }

    fun isStashDbCompilationTitleNotification(entity: com.example.data.local.entity.NotificationEntity): Boolean {
        if (isNonStashDbNotificationOrPending(
                isJavStash = entity.isJavStash,
                sourceType = entity.sourceType,
                sourceId = entity.sourceId,
                studioId = entity.studioId,
                studioName = entity.studioName,
                sceneId = entity.sceneId
            )
        ) {
            return false
        }
        if (isCompilationTitle(entity.sceneTitle)) return true
        return isCompilationTitle(extractRawTitleFromSceneJson(entity.sceneJson))
    }

    fun isStashDbCompilationTitlePendingRelease(item: com.example.data.local.entity.PendingUpcomingReleaseEntity): Boolean {
        if (isNonStashDbNotificationOrPending(
                isJavStash = item.isJavStash,
                sourceType = item.sourceType,
                sourceId = item.sourceId,
                studioId = item.studioId,
                studioName = item.studioName,
                sceneId = item.sceneId
            )
        ) {
            return false
        }
        if (isCompilationTitle(item.sceneTitle)) return true
        return isCompilationTitle(extractRawTitleFromSceneJson(item.sceneJson))
    }

    fun isCompilationScene(scene: StashScene): Boolean {
        val hasCompilationTag = scene.tagNames.any { tag ->
            val t = tag.trim().lowercase()
            t == "compilation" || t == "compilations" || t == "omnibus" ||
                t == "anthology" || t == "clip show" || t == "box set" ||
                t == "best" || t == "best of" || t == "collection" || t == "digest" ||
                t.contains("compilation") || t.contains("omnibus") ||
                t.contains("anthology") || t.contains("best of") ||
                t.contains("総集編") || t.contains("ベスト")
        }
        if (hasCompilationTag) return true

        val combinedText = listOfNotNull(scene.rawTitle, scene.title, scene.details, scene.code)
            .joinToString(" ")
            .lowercase()

        if (combinedText.contains("compilation") ||
            combinedText.contains("omnibus") ||
            combinedText.contains("anthology") ||
            combinedText.contains("clip show") ||
            combinedText.contains("best of ") ||
            combinedText.contains("best selection") ||
            combinedText.contains("complete collection") ||
            combinedText.contains("complete best") ||
            combinedText.contains("memorial best") ||
            combinedText.contains("super best") ||
            combinedText.contains("special best") ||
            combinedText.contains("history best") ||
            combinedText.contains("golden best") ||
            combinedText.contains("anniversary best") ||
            combinedText.contains("box set") ||
            combinedText.contains("4 hours") ||
            combinedText.contains("5 hours") ||
            combinedText.contains("6 hours") ||
            combinedText.contains("8 hours") ||
            combinedText.contains("10 hours") ||
            combinedText.contains("12 hours") ||
            combinedText.contains("16 hours") ||
            combinedText.contains("24 hours") ||
            combinedText.contains("総集編") ||
            combinedText.contains("ベスト") ||
            combinedText.contains("傑作選") ||
            combinedText.contains("永久保存版") ||
            combinedText.contains("コンプリート") ||
            combinedText.contains("ダイジェスト") ||
            combinedText.contains("全集") ||
            combinedText.contains("4時間") ||
            combinedText.contains("5時間") ||
            combinedText.contains("6時間") ||
            combinedText.contains("8時間") ||
            combinedText.contains("10時間") ||
            combinedText.contains("12時間") ||
            combinedText.contains("16時間") ||
            combinedText.contains("24時間")
        ) {
            return true
        }

        // In JAVStash, single scenes rarely exceed 4.5 hours; >= 5 hours (18,000s) reliably indicates a compilation/best release
        val duration = scene.durationSeconds
        return scene.isJavStash && duration != null && duration >= 18_000
    }

    fun isVrScene(scene: StashScene): Boolean {
        val hasVrTag = scene.tagNames.any { tag ->
            val t = tag.trim().lowercase()
            t == "vr" || t == "3d vr" || t == "vr 180" || t == "vr180" ||
                t == "8k vr" || t == "8kvr" || t == "vr video" ||
                t.contains("virtual reality") ||
                STANDALONE_VR_REGEX.containsMatchIn(tag)
        }
        if (hasVrTag) return true

        val cleanCode = (scene.code?.trim() ?: extractJavCode(null, scene.rawTitle) ?: "").uppercase()
        if (cleanCode.isNotEmpty() && (VR_CODE_REGEX.containsMatchIn(cleanCode) || VR_CID_CODE_REGEX.containsMatchIn(cleanCode))) {
            return true
        }

        val studioName = scene.studioName?.trim().orEmpty()
        if (studioName.isNotEmpty() && (
                STANDALONE_VR_REGEX.containsMatchIn(studioName) ||
                    studioName.contains("virtual reality", ignoreCase = true) ||
                    studioName.lowercase().endsWith("vr")
                )
        ) {
            return true
        }

        val parentStudioName = scene.parentStudioName?.trim().orEmpty()
        if (parentStudioName.isNotEmpty() && (
                STANDALONE_VR_REGEX.containsMatchIn(parentStudioName) ||
                    parentStudioName.contains("virtual reality", ignoreCase = true)
                )
        ) {
            return true
        }

        val textCandidates = listOfNotNull(scene.rawTitle, scene.title, scene.details)
        for (candidate in textCandidates) {
            val trimmed = candidate.trim()
            if (trimmed.isNotEmpty() && (
                    STANDALONE_VR_REGEX.containsMatchIn(trimmed) ||
                        trimmed.contains("virtual reality", ignoreCase = true) ||
                        trimmed.contains("vr専用", ignoreCase = true) ||
                        trimmed.contains("8kvr", ignoreCase = true) ||
                        VR_CID_CODE_REGEX.containsMatchIn(trimmed)
                    )
            ) {
                return true
            }
        }

        val urlCandidates = listOfNotNull(scene.studioUrl) + scene.sceneUrls.map { it.url }
        return urlCandidates.any { url ->
            VR_CID_CODE_REGEX.containsMatchIn(url) || url.contains("/vr/", ignoreCase = true)
        }
    }

    private fun learnTagForFilterCache(tagId: String, tagName: String, isJavStash: Boolean) {
        if (!isJavStash || tagId.isBlank() || tagName.isBlank()) return
        val lower = tagName.trim().lowercase()
        if (lower == "compilation" || lower == "compilations" || lower == "omnibus" ||
            lower == "anthology" || lower == "clip show" || lower == "box set" ||
            lower == "best" || lower == "best of" || lower == "collection" || lower == "digest" ||
            lower.contains("compilation") || lower.contains("omnibus") ||
            lower.contains("anthology") || lower.contains("best of") ||
            lower.contains("総集編") || lower.contains("ベスト")
        ) {
            javTagIdCache.compute("compilation") { _, existing -> (existing ?: emptySet()) + tagId }
        }
        if (lower == "vr" || lower == "virtual reality" || lower == "3d vr" ||
            lower == "vr 180" || lower == "vr180" || lower == "8k vr" ||
            lower == "8kvr" || lower == "vr video" ||
            lower.contains("virtual reality") ||
            STANDALONE_VR_REGEX.containsMatchIn(tagName)
        ) {
            javTagIdCache.compute("vr") { _, existing -> (existing ?: emptySet()) + tagId }
        }
    }

    private suspend fun introspectJavStashSchema(apiKey: String): JavStashSchemaCapabilities {
        javSchemaCapabilities?.let { return it }
        return javSchemaMutex.withLock {
            javSchemaCapabilities?.let { return@withLock it }
            val result = executeGraphQL(INTROSPECT_JAVSTASH_QUERY, JSONObject(), apiKey, isJavStash = true)
            val data = result.getOrNull()
            if (data == null) {
                val fallback = JavStashSchemaCapabilities()
                return@withLock fallback
            }

            val queryFieldNames = buildSet {
                val fields = data.optJSONObject("queryType")?.optJSONArray("fields")
                if (fields != null) {
                    for (i in 0 until fields.length()) {
                        val name = fields.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                        if (name.isNotEmpty()) add(name)
                    }
                }
            }

            val searchTagField = when {
                "searchTag" in queryFieldNames -> "searchTag"
                "searchTags" in queryFieldNames -> "searchTags"
                else -> null
            }
            val hasQueryTags = "queryTags" in queryFieldNames

            val tagInputFieldNames = buildSet {
                val fields = data.optJSONObject("tagInput")?.optJSONArray("inputFields")
                if (fields != null) {
                    for (i in 0 until fields.length()) {
                        val name = fields.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                        if (name.isNotEmpty()) add(name)
                    }
                }
            }
            val tagInputFilterField = when {
                "name" in tagInputFieldNames -> "name"
                "names" in tagInputFieldNames -> "names"
                "text" in tagInputFieldNames -> "text"
                else -> "name"
            }
            val tagInputHasPage = tagInputFieldNames.isEmpty() || "page" in tagInputFieldNames

            var sceneInputHasTags = true
            var tagsTypeName = "MultiIDCriterionInput"
            var compilationBoolField: String? = null
            var vrBoolField: String? = null
            val sceneFields = data.optJSONObject("sceneInput")?.optJSONArray("inputFields")
            if (sceneFields != null && sceneFields.length() > 0) {
                sceneInputHasTags = false
                for (i in 0 until sceneFields.length()) {
                    val fObj = sceneFields.optJSONObject(i) ?: continue
                    val fName = fObj.optString("name").trim()
                    val fLower = fName.lowercase()
                    if (fName == "tags") {
                        sceneInputHasTags = true
                        var tObj = fObj.optJSONObject("type")
                        while (tObj != null) {
                            val tName = tObj.optString("name").trim()
                            if (tName.isNotEmpty()) {
                                tagsTypeName = tName
                                break
                            }
                            tObj = tObj.optJSONObject("ofType")
                        }
                    } else if (fLower.contains("compilation") && (fLower.contains("hide") || fLower.contains("exclude") || fLower == "compilation" || fLower == "compilations")) {
                        compilationBoolField = fName
                    } else if ((fLower == "vr" || fLower.contains("hide_vr") || fLower.contains("exclude_vr")) && !fLower.contains("sort")) {
                        vrBoolField = fName
                    }
                }
            }

            val hierarchicalFields = buildSet {
                val fields = data.optJSONObject("hierarchicalInput")?.optJSONArray("inputFields")
                if (fields != null) {
                    for (i in 0 until fields.length()) {
                        val name = fields.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                        if (name.isNotEmpty()) add(name)
                    }
                }
            }

            val criterionHasExcludes = buildSet {
                val vals = data.optJSONObject("criterionEnum")?.optJSONArray("enumValues")
                if (vals != null) {
                    for (i in 0 until vals.length()) {
                        val name = vals.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                        if (name.isNotEmpty()) add(name)
                    }
                }
            }.let { enums -> enums.isEmpty() || "EXCLUDES" in enums }

            val caps = JavStashSchemaCapabilities(
                searchTagField = searchTagField,
                hasQueryTags = hasQueryTags,
                tagInputFilterField = tagInputFilterField,
                tagInputHasPage = tagInputHasPage,
                sceneInputHasTags = sceneInputHasTags,
                tagsTypeName = tagsTypeName,
                tagsHasExcludesField = tagsTypeName.contains("Hierarchical", ignoreCase = true) && "excludes" in hierarchicalFields,
                criterionHasExcludes = criterionHasExcludes,
                compilationBoolField = compilationBoolField,
                vrBoolField = vrBoolField
            )
            javSchemaCapabilities = caps
            caps
        }
    }

    private fun parseTagListAndLearn(arr: JSONArray?) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            val name = obj.optString("name").trim()
            if (id.isNotBlank() && name.isNotBlank()) {
                learnTagForFilterCache(id, name, isJavStash = true)
            }
        }
    }

    private suspend fun fetchAndCacheTagIdsByTerms(
        terms: List<String>,
        cacheBucket: String,
        apiKey: String,
        schema: JavStashSchemaCapabilities
    ) {
        javTagDiscoveryMutex.withLock {
            if (javTagDiscoveryDone[cacheBucket] == true) return

            var anySuccessfulCall = false
            coroutineScope {
                val tasks = mutableListOf<Deferred<Boolean>>()

                for (term in terms) {
                    if (schema.searchTagField == "searchTag" || schema.searchTagField == null) {
                        tasks.add(async {
                            val res = executeGraphQL(
                                SEARCH_TAG_SINGULAR_QUERY,
                                JSONObject().apply { put("term", term) },
                                apiKey,
                                isJavStash = true
                            )
                            val arr = res.getOrNull()?.optJSONArray("searchTag")
                            parseTagListAndLearn(arr)
                            res.isSuccess
                        })
                    }
                    if (schema.searchTagField == "searchTags") {
                        tasks.add(async {
                            val res = executeGraphQL(
                                SEARCH_TAGS_QUERY,
                                JSONObject().apply { put("term", term) },
                                apiKey,
                                isJavStash = true
                            )
                            val arr = res.getOrNull()?.optJSONArray("searchTags")
                            parseTagListAndLearn(arr)
                            res.isSuccess
                        })
                    }
                    if (schema.hasQueryTags) {
                        tasks.add(async {
                            val inputVars = JSONObject().apply {
                                put("input", JSONObject().apply {
                                    put(schema.tagInputFilterField, term)
                                    if (schema.tagInputHasPage) {
                                        put("page", 1)
                                        put("per_page", 25)
                                    }
                                })
                            }
                            val res = executeGraphQL(QUERY_TAGS_QUERY, inputVars, apiKey, isJavStash = true)
                            val arr = res.getOrNull()?.optJSONObject("queryTags")?.optJSONArray("tags")
                            parseTagListAndLearn(arr)
                            res.isSuccess
                        })
                    }
                }

                // Broad scan once across top tags on JAVStash in case names differ (e.g. "Best Of", Japanese tags, etc.)
                if (schema.hasQueryTags && !javAllTagsScanned) {
                    javAllTagsScanned = true
                    tasks.add(async {
                        val broadVars = JSONObject().apply {
                            put("input", JSONObject().apply {
                                if (schema.tagInputHasPage) {
                                    put("page", 1)
                                    put("per_page", 250)
                                }
                            })
                        }
                        val res = executeGraphQL(QUERY_TAGS_QUERY, broadVars, apiKey, isJavStash = true)
                        val arr = res.getOrNull()?.optJSONObject("queryTags")?.optJSONArray("tags")
                        parseTagListAndLearn(arr)
                        res.isSuccess
                    })
                }

                val outcomes = tasks.awaitAll()
                anySuccessfulCall = outcomes.any { it }
            }

            if (anySuccessfulCall || !javTagIdCache[cacheBucket].isNullOrEmpty()) {
                javTagDiscoveryDone[cacheBucket] = true
            }
        }
    }

    private suspend fun resolveJavExcludedTagIds(
        apiKey: String,
        hideCompilations: Boolean,
        hideVr: Boolean,
        schema: JavStashSchemaCapabilities
    ): List<String> {
        val ids = linkedSetOf<String>()
        if (hideCompilations) {
            if (javTagDiscoveryDone["compilation"] != true) {
                fetchAndCacheTagIdsByTerms(
                    terms = listOf("Compilation", "Compilations", "Omnibus", "Anthology", "Best", "Best Of", "Digest"),
                    cacheBucket = "compilation",
                    apiKey = apiKey,
                    schema = schema
                )
            }
            javTagIdCache["compilation"]?.let { ids.addAll(it) }
        }
        if (hideVr) {
            if (javTagDiscoveryDone["vr"] != true) {
                fetchAndCacheTagIdsByTerms(
                    terms = listOf("VR", "Virtual Reality", "3D VR", "VR 180", "8K VR"),
                    cacheBucket = "vr",
                    apiKey = apiKey,
                    schema = schema
                )
            }
            javTagIdCache["vr"]?.let { ids.addAll(it) }
        }
        return ids.toList()
    }

    private fun applyJavSceneExclusionInputs(
        inputObj: JSONObject,
        excludedTagIds: List<String>,
        hideCompilations: Boolean,
        hideVr: Boolean,
        schema: JavStashSchemaCapabilities
    ) {
        if (hideCompilations && !schema.compilationBoolField.isNullOrBlank()) {
            val f = schema.compilationBoolField
            val valBool = !(f.contains("hide", ignoreCase = true) || f.contains("exclude", ignoreCase = true))
            inputObj.put(f, valBool)
        }
        if (hideVr && !schema.vrBoolField.isNullOrBlank()) {
            val f = schema.vrBoolField
            val valBool = !(f.contains("hide", ignoreCase = true) || f.contains("exclude", ignoreCase = true))
            inputObj.put(f, valBool)
        }
        if (excludedTagIds.isNotEmpty() && schema.sceneInputHasTags) {
            val tagArr = JSONArray().apply { excludedTagIds.forEach { put(it) } }
            when {
                schema.tagsHasExcludesField -> {
                    inputObj.put("tags", JSONObject().apply {
                        put("value", JSONArray())
                        put("excludes", tagArr)
                        put("modifier", "INCLUDES")
                    })
                }
                schema.criterionHasExcludes -> {
                    inputObj.put("tags", JSONObject().apply {
                        put("value", tagArr)
                        put("modifier", "EXCLUDES")
                    })
                }
            }
        }
    }

    private suspend fun queryScenesInternal(
        inputObj: JSONObject,
        apiKey: String,
        blockMalePerformers: Boolean = true,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false,
        hideCompilations: Boolean = false,
        hideVr: Boolean = false,
        lightweight: Boolean = false
    ): Result<StashSceneQueryResult> {
        val sceneQueryDoc = if (lightweight) SCENE_FAST_QUERY else SCENE_QUERY
        val hadTagFilter = inputObj.has("tags")
        val vars = JSONObject().apply { put("input", inputObj) }
        var effectiveDataResult = executeGraphQL(sceneQueryDoc, vars, apiKey, isJavStash)

        // If server rejected tag EXCLUDES criterion in GraphQL, retry cleanly without "tags" and rely on client filter
        if (effectiveDataResult.isFailure && hadTagFilter) {
            val noTagInput = JSONObject(inputObj.toString()).apply { remove("tags") }
            effectiveDataResult = executeGraphQL(
                sceneQueryDoc,
                JSONObject().apply { put("input", noTagInput) },
                apiKey,
                isJavStash
            )
        }

        if (effectiveDataResult.isFailure && sortMode == StashSceneSortMode.POPULARITY) {
            // Fallback to TRENDING if the remote GraphQL schema aliases Popularity under TRENDING
            val fallbackInput = JSONObject(inputObj.toString()).apply {
                put("sort", StashSceneSortMode.TRENDING.graphQlSort)
                put("direction", StashSceneSortMode.TRENDING.defaultDirection)
            }
            val fallbackVars = JSONObject().apply { put("input", fallbackInput) }
            var trendingResult = executeGraphQL(sceneQueryDoc, fallbackVars, apiKey, isJavStash)
            if (trendingResult.isFailure && hadTagFilter) {
                fallbackInput.remove("tags")
                trendingResult = executeGraphQL(
                    sceneQueryDoc,
                    JSONObject().apply { put("input", fallbackInput) },
                    apiKey,
                    isJavStash
                )
            }
            effectiveDataResult = trendingResult
        }

        return effectiveDataResult.map { dataObj ->
            val queryScenesObj = dataObj.optJSONObject("queryScenes")
            val count = queryScenesObj?.optInt("count", 0) ?: 0
            val scenesArray = queryScenesObj?.optJSONArray("scenes") ?: JSONArray()
            val parsed = parseScenesJson(scenesArray, blockMalePerformers, isJavStash)
            val filtered = if (isJavStash && (hideCompilations || hideVr)) {
                parsed.filterNot { scene ->
                    (hideCompilations && isCompilationScene(scene)) ||
                        (hideVr && isVrScene(scene))
                }
            } else {
                parsed
            }
            StashSceneQueryResult(
                count = count,
                scenes = filtered,
                rawFetchedCount = parsed.size
            )
        }
    }

    suspend fun queryTrendingScenes(
        apiKey: String,
        page: Int = 1,
        perPage: Int = 20,
        blockMalePerformers: Boolean = true,
        isJavStash: Boolean = false
    ): Result<StashSceneQueryResult> {
        val providerLabel = if (isJavStash) "JAVStash.org" else "StashDB"
        if (apiKey.isBlank()) return Result.failure(IllegalArgumentException("$providerLabel API Key is required"))
        val inputObj = JSONObject().apply {
            put("page", page)
            put("per_page", perPage)
            put("direction", StashSceneSortMode.TRENDING.defaultDirection)
            put("sort", StashSceneSortMode.TRENDING.graphQlSort)
        }
        val primary = queryScenesInternal(inputObj, apiKey, blockMalePerformers, StashSceneSortMode.TRENDING, isJavStash)
        if (primary.isSuccess && primary.getOrNull()?.scenes?.isNotEmpty() == true) {
            return primary
        }
        val fallbackInput = JSONObject().apply {
            put("page", page)
            put("per_page", perPage)
            put("direction", StashSceneSortMode.RELEASE_DATE.defaultDirection)
            put("sort", StashSceneSortMode.RELEASE_DATE.graphQlSort)
        }
        return queryScenesInternal(fallbackInput, apiKey, blockMalePerformers, StashSceneSortMode.RELEASE_DATE, isJavStash)
    }

    suspend fun queryScenesByTerm(
        query: String,
        apiKey: String,
        page: Int = 1,
        perPage: Int = 20,
        blockMalePerformers: Boolean = true,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false,
        lightweight: Boolean = false
    ): Result<StashSceneQueryResult> {
        val clean = query.trim()
        if (clean.isEmpty()) return Result.success(StashSceneQueryResult(0, emptyList()))
        val providerLabel = if (isJavStash) "JAVStash.org" else "StashDB"
        if (apiKey.isBlank()) return Result.failure(IllegalArgumentException("$providerLabel API Key is required"))

        val javSpec = if (isJavStash) detectJavSearchCode(clean) else null
        val normalizedCacheQuery = javSpec?.canonicalCode?.lowercase(Locale.US) ?: clean.lowercase(Locale.US)
        val cacheKey = "term:$isJavStash:$blockMalePerformers:$page:$perPage:$lightweight:$normalizedCacheQuery"
        getCachedSearchValue(sceneTermSearchCache, cacheKey)?.let { cached ->
            return Result.success(cached)
        }

        val searchQueryDoc = if (lightweight) SEARCH_SCENES_FAST_QUERY else SEARCH_SCENES_QUERY
        val primarySearchTerm = javSpec?.canonicalCode ?: clean
        val searchVars = JSONObject().apply {
            put("term", primarySearchTerm)
            put("page", page)
            put("perPage", perPage)
        }

        // 1. Primary Stash-Box searchScenes query matching StashDB & JAVStash website search engine
        val searchResult = executeGraphQL(searchQueryDoc, searchVars, apiKey, isJavStash).map { dataObj ->
            val searchScenesObj = dataObj.optJSONObject("searchScenes")
            val count = searchScenesObj?.optInt("count", 0) ?: 0
            val scenesArray = searchScenesObj?.optJSONArray("scenes") ?: JSONArray()
            val parsed = parseScenesJson(scenesArray, blockMalePerformers, isJavStash)
            val ranked = if (javSpec != null) rankScenesByJavCodeMatch(parsed, javSpec) else parsed
            StashSceneQueryResult(
                count = count,
                scenes = ranked,
                rawFetchedCount = ranked.size
            )
        }
        val primaryData = searchResult.getOrNull()

        if (javSpec == null) {
            if (searchResult.isSuccess && primaryData != null && primaryData.scenes.isNotEmpty()) {
                putCachedSearchValue(sceneTermSearchCache, cacheKey, primaryData)
                return searchResult
            }
        } else {
            // For JAVStash code queries, ensure we have an exact code match; if searchScenes returned empty or no exact code match on page 1,
            // query the exact code filter across candidate variants and merge/rank exact matches at the top.
            val candidateUpperSet = javSpec.candidateCodes.map { it.uppercase(Locale.US) }.toSet()
            val primaryScenes = primaryData?.scenes.orEmpty()
            val hasExactMatchInPrimary = primaryScenes.any { scene ->
                val c1 = scene.code?.trim()?.uppercase(Locale.US).orEmpty()
                val c2 = extractJavCode(scene.code, scene.title)?.uppercase(Locale.US).orEmpty()
                c1 in candidateUpperSet || c2 in candidateUpperSet
            }

            if (searchResult.isSuccess && primaryData != null && primaryScenes.isNotEmpty() && (hasExactMatchInPrimary || page > 1)) {
                putCachedSearchValue(sceneTermSearchCache, cacheKey, primaryData)
                return Result.success(primaryData)
            }

            var lastError: Throwable? = searchResult.exceptionOrNull()
            val combinedScenes = mutableListOf<StashScene>()
            var bestServerCount = primaryData?.count ?: 0

            // Try code filter across normalized candidate variants (e.g. SONE-123, SONE-00123, ABP-123, 118ABP-123)
            for (candidate in javSpec.candidateCodes.take(3)) {
                val codeInputObj = JSONObject().apply {
                    put("code", JSONObject().apply {
                        put("value", candidate)
                        put("modifier", "INCLUDES")
                    })
                    put("page", page)
                    put("per_page", perPage)
                    put("direction", sortMode.defaultDirection)
                    put("sort", sortMode.graphQlSort)
                }
                val codeRes = queryScenesInternal(
                    inputObj = codeInputObj,
                    apiKey = apiKey,
                    blockMalePerformers = blockMalePerformers,
                    sortMode = sortMode,
                    isJavStash = true,
                    lightweight = lightweight
                )
                val codeData = codeRes.getOrNull()
                if (codeRes.isSuccess && codeData != null && codeData.scenes.isNotEmpty()) {
                    combinedScenes.addAll(codeData.scenes)
                    bestServerCount = maxOf(bestServerCount, codeData.count)
                    break
                } else if (codeRes.isFailure && lastError == null) {
                    lastError = codeRes.exceptionOrNull()
                }
            }

            // If still empty and there are alternative candidate terms, try searchScenes on the second candidate
            if (combinedScenes.isEmpty() && primaryScenes.isEmpty() && javSpec.candidateCodes.size > 1) {
                for (altTerm in javSpec.candidateCodes.drop(1).take(2)) {
                    val altVars = JSONObject().apply {
                        put("term", altTerm)
                        put("page", page)
                        put("perPage", perPage)
                    }
                    val altRes = executeGraphQL(searchQueryDoc, altVars, apiKey, isJavStash = true)
                    val altObj = altRes.getOrNull()?.optJSONObject("searchScenes")
                    val altArr = altObj?.optJSONArray("scenes") ?: JSONArray()
                    val altParsed = parseScenesJson(altArr, blockMalePerformers, isJavStash = true)
                    if (altParsed.isNotEmpty()) {
                        combinedScenes.addAll(altParsed)
                        bestServerCount = maxOf(bestServerCount, altObj?.optInt("count", 0) ?: altParsed.size)
                        break
                    }
                }
            }

            val merged = rankScenesByJavCodeMatch(
                (combinedScenes + primaryScenes).distinctBy { it.id },
                javSpec
            )
            if (merged.isNotEmpty()) {
                val finalResult = StashSceneQueryResult(
                    count = maxOf(bestServerCount, merged.size),
                    scenes = merged,
                    rawFetchedCount = merged.size
                )
                putCachedSearchValue(sceneTermSearchCache, cacheKey, finalResult)
                return Result.success(finalResult)
            }
            if (searchResult.isSuccess && primaryData != null) {
                putCachedSearchValue(sceneTermSearchCache, cacheKey, primaryData)
                return searchResult
            }
            return Result.failure(lastError ?: Exception("Failed to query JAVStash for ${javSpec.canonicalCode}"))
        }

        // Optional single fallback for multi-word direct title queries when not in lightweight mode
        if (!lightweight && clean.contains(' ')) {
            val textInputObj = JSONObject().apply {
                put("text", clean)
                put("page", page)
                put("per_page", perPage)
                put("direction", sortMode.defaultDirection)
                put("sort", sortMode.graphQlSort)
            }
            val fallbackRes = queryScenesInternal(textInputObj, apiKey, blockMalePerformers, sortMode, isJavStash, lightweight = false)
            fallbackRes.getOrNull()?.let { putCachedSearchValue(sceneTermSearchCache, cacheKey, it) }
            return fallbackRes
        }

        if (searchResult.isSuccess && primaryData != null) {
            putCachedSearchValue(sceneTermSearchCache, cacheKey, primaryData)
        }
        return searchResult
    }

    suspend fun queryPerformerScenes(
        performerId: String,
        apiKey: String,
        page: Int = 1,
        perPage: Int = 20,
        blockMalePerformers: Boolean = true,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false,
        hideCompilations: Boolean = false,
        hideVr: Boolean = false,
        lightweight: Boolean = false,
        bypassCache: Boolean = false
    ): Result<StashSceneQueryResult> {
        val useCache = page == 1 && !hideCompilations && !hideVr && sortMode == StashSceneSortMode.RELEASE_DATE
        val cacheKey = "perf_sc:$isJavStash:$performerId:$perPage:$blockMalePerformers:$lightweight"
        if (useCache && !bypassCache) {
            getCachedSearchValue(performerScenesPreviewCache, cacheKey)?.let { cached ->
                return Result.success(cached)
            }
        }

        val schema = if (isJavStash && (hideCompilations || hideVr)) {
            introspectJavStashSchema(apiKey)
        } else {
            null
        }
        val excludedTagIds = if (schema != null) {
            resolveJavExcludedTagIds(apiKey, hideCompilations, hideVr, schema)
        } else {
            emptyList()
        }
        val inputObj = JSONObject().apply {
            put("performers", JSONObject().apply {
                put("value", JSONArray().apply { put(performerId) })
                put("modifier", "INCLUDES")
            })
            if (schema != null) {
                applyJavSceneExclusionInputs(this, excludedTagIds, hideCompilations, hideVr, schema)
            }
            put("page", page)
            put("per_page", perPage)
            put("direction", sortMode.defaultDirection)
            put("sort", sortMode.graphQlSort)
        }
        return queryScenesInternal(
            inputObj = inputObj,
            apiKey = apiKey,
            blockMalePerformers = blockMalePerformers,
            sortMode = sortMode,
            isJavStash = isJavStash,
            hideCompilations = hideCompilations,
            hideVr = hideVr,
            lightweight = lightweight
        ).also { res ->
            if (useCache) {
                res.getOrNull()?.let { putCachedSearchValue(performerScenesPreviewCache, cacheKey, it) }
            }
        }
    }

    suspend fun probePerformerSceneIds(
        performerId: String,
        apiKey: String,
        perPage: Int = 5,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false
    ): Result<SceneProbeResult> {
        val providerLabel = if (isJavStash) "JAVStash.org" else "StashDB"
        if (apiKey.isBlank()) return Result.failure(IllegalArgumentException("$providerLabel API Key is required"))
        val inputObj = JSONObject().apply {
            put("performers", JSONObject().apply {
                put("value", JSONArray().apply { put(performerId) })
                put("modifier", "INCLUDES")
            })
            put("page", 1)
            put("per_page", perPage)
            put("direction", sortMode.defaultDirection)
            put("sort", sortMode.graphQlSort)
        }
        return executeProbeSceneIds(inputObj, apiKey, isJavStash)
    }

    suspend fun probeStudioSceneIds(
        studioId: String,
        apiKey: String,
        perPage: Int = 5,
        providedChildIds: List<String>? = null,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false
    ): Result<SceneProbeResult> {
        val providerLabel = if (isJavStash) "JAVStash.org" else "StashDB"
        if (apiKey.isBlank()) return Result.failure(IllegalArgumentException("$providerLabel API Key is required"))
        val hKey = hierarchyCacheKey(studioId, isJavStash)
        val allStudioIds = if (providedChildIds != null) {
            (listOf(studioId) + providedChildIds).distinct().also {
                putCachedStudioHierarchy(hKey, it)
            }
        } else {
            getCachedStudioHierarchy(hKey) ?: fetchStudioHierarchyIds(studioId, apiKey, isJavStash)
        }
        val inputObj = JSONObject().apply {
            put("studios", JSONObject().apply {
                val idsArray = JSONArray()
                allStudioIds.forEach { idsArray.put(it) }
                put("value", idsArray)
                put("modifier", "INCLUDES")
            })
            put("page", 1)
            put("per_page", perPage)
            put("direction", sortMode.defaultDirection)
            put("sort", sortMode.graphQlSort)
        }
        return executeProbeSceneIds(inputObj, apiKey, isJavStash)
    }

    private suspend fun executeProbeSceneIds(
        inputObj: JSONObject,
        apiKey: String,
        isJavStash: Boolean
    ): Result<SceneProbeResult> {
        val vars = JSONObject().apply { put("input", inputObj) }
        return executeGraphQL(PROBE_SCENE_IDS_QUERY, vars, apiKey, isJavStash).map { dataObj ->
            val queryScenesObj = dataObj.optJSONObject("queryScenes")
            SceneProbeResult(entries = parseProbeScenesObject(queryScenesObj))
        }
    }

    private fun parseProbeScenesObject(queryScenesObj: JSONObject?): List<SceneProbeEntry> {
        val scenesArr = queryScenesObj?.optJSONArray("scenes") ?: return emptyList()
        return buildList {
            for (i in 0 until scenesArr.length()) {
                val obj = scenesArr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (id.isNotEmpty()) {
                    val date = obj.optString("date", "").trim().takeIf {
                        it.isNotEmpty() && !it.equals("null", ignoreCase = true)
                    }
                    add(SceneProbeEntry(id = id, date = date))
                }
            }
        }
    }

    /**
     * Multi-source GraphQL alias batching for periodic/manual notification probes.
     * Collapses up to 20 performer/studio probes per provider into a single HTTP round-trip,
     * falling back gracefully to individual probes if a chunk encounters a schema/ID error.
     */
    suspend fun probeSceneIdsBatch(
        requests: List<BatchProbeSourceRequest>,
        apiKey: String,
        perPage: Int = 5,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false
    ): Map<String, SceneProbeResult> {
        if (requests.isEmpty() || apiKey.isBlank()) return emptyMap()
        val distinctRequests = requests.distinctBy { it.sourceKey }
        if (distinctRequests.size == 1) {
            val single = distinctRequests.first()
            val singlePerPage = single.perPageOverride ?: if (single.isStudio) maxOf(perPage, 8) else perPage
            val res = if (single.isStudio) {
                probeStudioSceneIds(
                    studioId = single.targetId,
                    apiKey = apiKey,
                    perPage = singlePerPage,
                    providedChildIds = single.providedChildIds,
                    sortMode = sortMode,
                    isJavStash = isJavStash
                )
            } else {
                probePerformerSceneIds(
                    performerId = single.targetId,
                    apiKey = apiKey,
                    perPage = singlePerPage,
                    sortMode = sortMode,
                    isJavStash = isJavStash
                )
            }.getOrNull()
            return if (res != null) mapOf(single.sourceKey to res) else emptyMap()
        }

        // Pre-resolve studio hierarchy IDs using persistent cache
        val resolvedStudioIdsByKey = mutableMapOf<String, List<String>>()
        for (req in distinctRequests) {
            if (req.isStudio) {
                val hKey = hierarchyCacheKey(req.targetId, isJavStash)
                val allIds = if (req.providedChildIds != null) {
                    (listOf(req.targetId) + req.providedChildIds).distinct().also {
                        putCachedStudioHierarchy(hKey, it)
                    }
                } else {
                    getCachedStudioHierarchy(hKey) ?: fetchStudioHierarchyIds(req.targetId, apiKey, isJavStash)
                }
                resolvedStudioIdsByKey[req.sourceKey] = allIds
            }
        }

        val results = ConcurrentHashMap<String, SceneProbeResult>()
        val chunks = distinctRequests.chunked(20)

        for (chunk in chunks) {
            val varDefs = StringBuilder()
            val bodyFields = StringBuilder()
            val varsObj = JSONObject()

            chunk.forEachIndexed { idx, req ->
                val varName = "in$idx"
                val aliasName = "s$idx"
                val reqPerPage = req.perPageOverride ?: if (req.isStudio) maxOf(perPage, 8) else perPage
                if (idx > 0) varDefs.append(',')
                varDefs.append('$').append(varName).append(":SceneQueryInput!")
                bodyFields.append(aliasName).append(":queryScenes(input:$").append(varName).append("){scenes{id date}} ")

                val inputObj = JSONObject().apply {
                    if (req.isStudio) {
                        val allStudioIds = resolvedStudioIdsByKey[req.sourceKey] ?: listOf(req.targetId)
                        put("studios", JSONObject().apply {
                            val idsArray = JSONArray()
                            allStudioIds.forEach { idsArray.put(it) }
                            put("value", idsArray)
                            put("modifier", "INCLUDES")
                        })
                    } else {
                        put("performers", JSONObject().apply {
                            put("value", JSONArray().apply { put(req.targetId) })
                            put("modifier", "INCLUDES")
                        })
                    }
                    put("page", 1)
                    put("per_page", reqPerPage)
                    put("direction", sortMode.defaultDirection)
                    put("sort", sortMode.graphQlSort)
                }
                varsObj.put(varName, inputObj)
            }

            val batchedQuery = "query BatchProbe($varDefs){$bodyFields}"
            val batchOutcome = executeGraphQL(batchedQuery, varsObj, apiKey, isJavStash).getOrNull()

            if (batchOutcome != null) {
                chunk.forEachIndexed { idx, req ->
                    val aliasObj = batchOutcome.optJSONObject("s$idx")
                    if (aliasObj != null) {
                        results[req.sourceKey] = SceneProbeResult(entries = parseProbeScenesObject(aliasObj))
                    }
                }
            } else {
                // Fallback to individual probes for this chunk so one bad UUID never drops valid sources
                for (req in chunk) {
                    val reqPerPage = req.perPageOverride ?: if (req.isStudio) maxOf(perPage, 8) else perPage
                    val singleRes = if (req.isStudio) {
                        probeStudioSceneIds(
                            studioId = req.targetId,
                            apiKey = apiKey,
                            perPage = reqPerPage,
                            providedChildIds = resolvedStudioIdsByKey[req.sourceKey],
                            sortMode = sortMode,
                            isJavStash = isJavStash
                        )
                    } else {
                        probePerformerSceneIds(
                            performerId = req.targetId,
                            apiKey = apiKey,
                            perPage = reqPerPage,
                            sortMode = sortMode,
                            isJavStash = isJavStash
                        )
                    }.getOrNull()
                    if (singleRes != null) {
                        results[req.sourceKey] = singleRes
                    }
                }
            }
        }
        return results
    }

    suspend fun queryStudioScenes(
        studioId: String,
        apiKey: String,
        page: Int = 1,
        perPage: Int = 20,
        providedChildIds: List<String>? = null,
        blockMalePerformers: Boolean = true,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false,
        lightweight: Boolean = false,
        bypassCache: Boolean = false,
        excludedStudioIds: Set<String> = emptySet()
    ): Result<StashSceneQueryResult> {
        val providerLabel = if (isJavStash) "JAVStash.org" else "StashDB"
        if (apiKey.isBlank()) return Result.failure(IllegalArgumentException("$providerLabel API Key is required"))

        val useCache = page == 1 && sortMode == StashSceneSortMode.RELEASE_DATE && excludedStudioIds.isEmpty()
        val cacheKey = "studio_sc:$isJavStash:$studioId:$perPage:$blockMalePerformers:$lightweight"
        if (useCache && !bypassCache) {
            getCachedSearchValue(studioScenesPreviewCache, cacheKey)?.let { cached ->
                return Result.success(cached)
            }
        }

        val hKey = hierarchyCacheKey(studioId, isJavStash)
        val rawStudioIds = if (providedChildIds != null) {
            (listOf(studioId) + providedChildIds).distinct().also {
                putCachedStudioHierarchy(hKey, it)
            }
        } else {
            getCachedStudioHierarchy(hKey) ?: fetchStudioHierarchyIds(studioId, apiKey, isJavStash)
        }
        val allStudioIds = if (excludedStudioIds.isEmpty()) {
            rawStudioIds
        } else {
            rawStudioIds.filter { it == studioId || it !in excludedStudioIds }
        }

        val inputObj = JSONObject().apply {
            put("studios", JSONObject().apply {
                val idsArray = JSONArray()
                allStudioIds.forEach { idsArray.put(it) }
                put("value", idsArray)
                put("modifier", "INCLUDES")
            })
            put("page", page)
            put("per_page", perPage)
            put("direction", sortMode.defaultDirection)
            put("sort", sortMode.graphQlSort)
        }
        return queryScenesInternal(
            inputObj = inputObj,
            apiKey = apiKey,
            blockMalePerformers = blockMalePerformers,
            sortMode = sortMode,
            isJavStash = isJavStash,
            lightweight = lightweight
        ).also { res ->
            if (useCache) {
                res.getOrNull()?.let { putCachedSearchValue(studioScenesPreviewCache, cacheKey, it) }
            }
        }
    }

    suspend fun queryStudioScenesWithPerformerFilter(
        studioId: String,
        performerQuery: String,
        apiKey: String,
        page: Int = 1,
        perPage: Int = 20,
        providedChildIds: List<String>? = null,
        blockMalePerformers: Boolean = true,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false,
        excludedStudioIds: Set<String> = emptySet()
    ): Result<StashSceneQueryResult> {
        val cleanQuery = performerQuery.trim()
        if (cleanQuery.isEmpty()) {
            return queryStudioScenes(
                studioId = studioId,
                apiKey = apiKey,
                page = page,
                perPage = perPage,
                providedChildIds = providedChildIds,
                blockMalePerformers = blockMalePerformers,
                sortMode = sortMode,
                isJavStash = isJavStash,
                excludedStudioIds = excludedStudioIds
            )
        }
        val providerLabel = if (isJavStash) "JAVStash.org" else "StashDB"
        if (apiKey.isBlank()) return Result.failure(IllegalArgumentException("$providerLabel API Key is required"))

        val performersRes = searchPerformers(cleanQuery, apiKey, blockMalePerformers = blockMalePerformers, isJavStash = isJavStash)
        val matchedPerformerIds = performersRes.getOrNull()?.map { it.id }?.filter { it.isNotBlank() }.orEmpty()
        if (matchedPerformerIds.isEmpty()) {
            return Result.success(StashSceneQueryResult(count = 0, scenes = emptyList()))
        }

        val hKey = hierarchyCacheKey(studioId, isJavStash)
        val rawStudioIds = if (providedChildIds != null) {
            (listOf(studioId) + providedChildIds).distinct().also {
                putCachedStudioHierarchy(hKey, it)
            }
        } else {
            getCachedStudioHierarchy(hKey) ?: fetchStudioHierarchyIds(studioId, apiKey, isJavStash)
        }
        val allStudioIds = if (excludedStudioIds.isEmpty()) {
            rawStudioIds
        } else {
            rawStudioIds.filter { it == studioId || it !in excludedStudioIds }
        }

        val inputObj = JSONObject().apply {
            put("studios", JSONObject().apply {
                val idsArray = JSONArray()
                allStudioIds.forEach { idsArray.put(it) }
                put("value", idsArray)
                put("modifier", "INCLUDES")
            })
            put("performers", JSONObject().apply {
                val perfIdsArray = JSONArray()
                matchedPerformerIds.forEach { perfIdsArray.put(it) }
                put("value", perfIdsArray)
                put("modifier", "INCLUDES")
            })
            put("page", page)
            put("per_page", perPage)
            put("direction", sortMode.defaultDirection)
            put("sort", sortMode.graphQlSort)
        }
        return queryScenesInternal(inputObj, apiKey, blockMalePerformers, sortMode, isJavStash)
    }

    suspend fun queryPerformerScenesWithStudioFilter(
        performerId: String,
        studioQuery: String,
        apiKey: String,
        page: Int = 1,
        perPage: Int = 20,
        blockMalePerformers: Boolean = true,
        sortMode: StashSceneSortMode = StashSceneSortMode.RELEASE_DATE,
        isJavStash: Boolean = false,
        hideCompilations: Boolean = false,
        hideVr: Boolean = false
    ): Result<StashSceneQueryResult> {
        val cleanQuery = studioQuery.trim()
        if (cleanQuery.isEmpty()) {
            return queryPerformerScenes(
                performerId = performerId,
                apiKey = apiKey,
                page = page,
                perPage = perPage,
                blockMalePerformers = blockMalePerformers,
                sortMode = sortMode,
                isJavStash = isJavStash,
                hideCompilations = hideCompilations,
                hideVr = hideVr
            )
        }
        val providerLabel = if (isJavStash) "JAVStash.org" else "StashDB"
        if (apiKey.isBlank()) return Result.failure(IllegalArgumentException("$providerLabel API Key is required"))

        val studiosRes = searchStudios(cleanQuery, apiKey, isJavStash = isJavStash)
        val matchedStudios = studiosRes.getOrNull().orEmpty()
        val matchedStudioIds = matchedStudios.flatMap { listOf(it.id) + it.childIds }
            .filter { it.isNotBlank() }
            .distinct()

        if (matchedStudioIds.isEmpty()) {
            return Result.success(StashSceneQueryResult(count = 0, scenes = emptyList()))
        }

        val schema = if (isJavStash && (hideCompilations || hideVr)) {
            introspectJavStashSchema(apiKey)
        } else {
            null
        }
        val excludedTagIds = if (schema != null) {
            resolveJavExcludedTagIds(apiKey, hideCompilations, hideVr, schema)
        } else {
            emptyList()
        }

        val inputObj = JSONObject().apply {
            put("performers", JSONObject().apply {
                put("value", JSONArray().apply { put(performerId) })
                put("modifier", "INCLUDES")
            })
            put("studios", JSONObject().apply {
                val idsArray = JSONArray()
                matchedStudioIds.forEach { idsArray.put(it) }
                put("value", idsArray)
                put("modifier", "INCLUDES")
            })
            if (schema != null) {
                applyJavSceneExclusionInputs(this, excludedTagIds, hideCompilations, hideVr, schema)
            }
            put("page", page)
            put("per_page", perPage)
            put("direction", sortMode.defaultDirection)
            put("sort", sortMode.graphQlSort)
        }
        return queryScenesInternal(
            inputObj = inputObj,
            apiKey = apiKey,
            blockMalePerformers = blockMalePerformers,
            sortMode = sortMode,
            isJavStash = isJavStash,
            hideCompilations = hideCompilations,
            hideVr = hideVr
        )
    }

    private fun parseScenesJson(
        scenesArray: JSONArray,
        blockMalePerformers: Boolean = true,
        isJavStash: Boolean = false
    ): List<StashScene> {
        val results = mutableListOf<StashScene>()
        for (i in 0 until scenesArray.length()) {
            val item = scenesArray.optJSONObject(i) ?: continue
            val id = item.optString("id")
            val rawTitle = item.optString("title").trim()
            val rawCode = item.optString("code").trim().ifBlank { null }
            val javCode = if (isJavStash) extractJavCode(rawCode, rawTitle) else rawCode
            val title = if (isJavStash && !javCode.isNullOrBlank()) {
                javCode
            } else {
                rawTitle
            }
            if (id.isBlank() || title.isBlank()) continue

            val details = if (item.isNull("details")) {
                null
            } else {
                item.optString("details").trim().takeIf {
                    it.isNotEmpty() && !it.equals("null", ignoreCase = true)
                }
            }
            val date = item.optString("date").ifBlank { null }

            val imagesArray = item.optJSONArray("images")
            val coverUrl = if (imagesArray != null && imagesArray.length() > 0) {
                imagesArray.optJSONObject(0)?.optString("url")?.ifBlank { null }
            } else null

            val studioObj = item.optJSONObject("studio")
            val studioId = studioObj?.optString("id")?.ifBlank { null }
            val studioName = studioObj?.optString("name")?.ifBlank { null }
            val studioLogo = extractStudioLogo(studioObj)
            if (!isJavStash && !studioName.isNullOrBlank() && !studioLogo.isNullOrBlank()) {
                val sKey = studioName.lowercase().replace(nonAlphaNumRegex, "")
                if (sKey.length >= 2) {
                    studioStashLogoCache.put(sKey, studioLogo)
                    studioLogoMissingCache.remove(sKey)
                }
            }
            val parentStudioObj = studioObj?.optJSONObject("parent")
            val parentStudioId = parentStudioObj?.optString("id")?.ifBlank { null }
            val parentStudioName = parentStudioObj?.optString("name")?.ifBlank { null }
            val parentStudioLogo = extractStudioLogo(parentStudioObj)
            if (!isJavStash && !parentStudioName.isNullOrBlank() && !parentStudioLogo.isNullOrBlank()) {
                val pKey = parentStudioName.lowercase().replace(nonAlphaNumRegex, "")
                if (pKey.length >= 2) {
                    studioStashLogoCache.put(pKey, parentStudioLogo)
                    studioLogoMissingCache.remove(pKey)
                }
            }

            val femalePerformers = mutableListOf<StashPerformer>()
            val allPerformers = mutableListOf<StashPerformer>()
            val performersArray = item.optJSONArray("performers")
            if (performersArray != null) {
                for (j in 0 until performersArray.length()) {
                    val perfEntry = performersArray.optJSONObject(j) ?: continue
                    val perfObj = perfEntry.optJSONObject("performer") ?: continue
                    val gender = extractNormalizedGender(perfObj)

                    val perfId = perfObj.optString("id")
                    val rawPerfName = perfObj.optString("name")
                    if (perfId.isBlank() || rawPerfName.isBlank()) continue

                    val perfDisambiguation = perfObj.optString("disambiguation").ifBlank { null }
                    val perfAliases = mutableListOf<String>()
                    val perfAliasesArr = perfObj.optJSONArray("aliases")
                    if (perfAliasesArr != null) {
                        for (a in 0 until perfAliasesArr.length()) {
                            val alias = perfAliasesArr.optString(a)
                            if (alias.isNotBlank()) perfAliases.add(alias)
                        }
                    }
                    val perfName = if (isJavStash) resolveEnglishPerformerName(rawPerfName, perfAliases) else rawPerfName
                    if (isJavStash && perfName != rawPerfName && !perfAliases.contains(rawPerfName)) {
                        perfAliases.add(0, rawPerfName)
                    }

                    val perfImages = perfObj.optJSONArray("images")
                    val perfImage = if (perfImages != null && perfImages.length() > 0) {
                        perfImages.optJSONObject(0)?.optString("url")?.ifBlank { null }
                    } else null

                    val performer = StashPerformer(
                        id = perfId,
                        name = perfName,
                        disambiguation = perfDisambiguation,
                        aliases = perfAliases,
                        gender = gender,
                        imageUrl = perfImage,
                        isJavStash = isJavStash
                    )
                    allPerformers.add(performer)
                    if (gender == "FEMALE") {
                        femalePerformers.add(performer)
                    }
                }
            }

            val durationSeconds = item.optInt("duration", -1).takeIf { it > 0 }
            val director = item.optString("director").ifBlank { null }

            val sceneUrlsList = mutableListOf<StashSceneLink>()
            val sceneUrlsArray = item.optJSONArray("urls")
            if (sceneUrlsArray != null) {
                for (u in 0 until sceneUrlsArray.length()) {
                    val uObj = sceneUrlsArray.optJSONObject(u) ?: continue
                    val uUrl = uObj.optString("url").trim()
                    val uType = uObj.optString("type").trim()
                    if (uUrl.isNotBlank()) {
                        sceneUrlsList.add(StashSceneLink(url = uUrl, type = if (uType.isNotBlank()) uType else "Studio"))
                    }
                }
            }

            val studioHomeUrls = mutableListOf<String>()
            val studioUrlsArr = studioObj?.optJSONArray("urls")
            if (studioUrlsArr != null) {
                for (u in 0 until studioUrlsArr.length()) {
                    val sUrl = studioUrlsArr.optJSONObject(u)?.optString("url")?.trim().orEmpty()
                    if (sUrl.isNotBlank()) studioHomeUrls.add(sUrl)
                }
            }

            val rankedSceneUrls = rankSceneLinksForStudio(
                links = sceneUrlsList,
                studioName = studioName,
                parentStudioName = parentStudioName,
                studioHomeUrls = studioHomeUrls
            )

            // Studio scene link: Pick highest-ranked scene URL (prioritizing exact studio domain match over generic member portals like app.reptyle.com)
            val studioSceneUrl = rankedSceneUrls.firstOrNull()?.url
                ?: studioHomeUrls.firstOrNull()

            val tagNamesList = mutableListOf<String>()
            val tagsArray = item.optJSONArray("tags")
            if (tagsArray != null) {
                for (t in 0 until tagsArray.length()) {
                    val tObj = tagsArray.optJSONObject(t) ?: continue
                    val tId = tObj.optString("id").trim()
                    val tName = tObj.optString("name").trim()
                    if (tName.isNotBlank()) {
                        tagNamesList.add(tName)
                        if (tId.isNotBlank()) {
                            learnTagForFilterCache(tId, tName, isJavStash)
                        }
                    }
                }
            }

            results.add(
                StashScene(
                    id = id,
                    title = title,
                    code = javCode,
                    details = details,
                    date = date,
                    studioId = studioId,
                    studioName = studioName,
                    studioLogo = studioLogo,
                    parentStudioId = parentStudioId,
                    parentStudioName = parentStudioName,
                    coverUrl = coverUrl,
                    femalePerformers = if (blockMalePerformers) femalePerformers else allPerformers,
                    allPerformers = allPerformers,
                    durationSeconds = durationSeconds,
                    director = director,
                    studioUrl = studioSceneUrl,
                    sceneUrls = rankedSceneUrls,
                    tagNames = tagNamesList,
                    isJavStash = isJavStash,
                    rawTitle = rawTitle.ifBlank { null }
                )
            )
        }
        return results.distinctBy { it.id }
    }

    /**
     * Ranks scene links so that a URL whose domain matches the scene's `studioName` (e.g., `www.freeuse.com`
     * for studio `"Freeuse Fantasy"`) or official studio home URL is always prioritized ahead of generic
     * parent/member-area portals (such as `app.reptyle.com`).
     */
    fun rankSceneLinksForStudio(
        links: List<StashSceneLink>,
        studioName: String?,
        parentStudioName: String? = null,
        studioHomeUrls: List<String> = emptyList()
    ): List<StashSceneLink> {
        if (links.size <= 1) return links

        val studioClean = studioName.orEmpty().lowercase().replace(Regex("[^a-z0-9]"), "")
        val studioWords = studioName.orEmpty()
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in setOf("the", "and", "network", "studios", "studio", "media", "productions", "films", "video", "videos", "com", "xxx") }

        val parentClean = parentStudioName.orEmpty().lowercase().replace(Regex("[^a-z0-9]"), "")
        val parentWords = parentStudioName.orEmpty()
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in setOf("the", "and", "network", "studios", "studio", "media", "productions", "films", "video", "videos", "com", "xxx") }

        val studioHomeDomains = studioHomeUrls.mapNotNull { extractCoreDomain(it) }.toSet()

        return links.sortedByDescending { link ->
            scoreSceneLinkForStudio(
                url = link.url,
                type = link.type,
                studioClean = studioClean,
                studioWords = studioWords,
                parentClean = parentClean,
                parentWords = parentWords,
                studioHomeDomains = studioHomeDomains
            )
        }
    }

    fun selectBestStudioUrlForScene(scene: StashScene): String? {
        val candidates = mutableListOf<StashSceneLink>()
        scene.sceneUrls.forEach { if (it.url.isNotBlank()) candidates.add(it) }
        scene.studioUrl?.trim()?.takeIf { it.isNotBlank() }?.let { sUrl ->
            if (candidates.none { it.url.equals(sUrl, ignoreCase = true) }) {
                candidates.add(0, StashSceneLink(url = sUrl, type = "STUDIO"))
            }
        }
        if (candidates.isEmpty()) {
            return scene.id.takeIf { it.startsWith("http", ignoreCase = true) }
        }
        return rankSceneLinksForStudio(
            links = candidates,
            studioName = scene.studioName,
            parentStudioName = scene.parentStudioName
        ).firstOrNull()?.url
    }

    private fun extractCoreDomain(rawUrl: String): String? {
        return try {
            val host = java.net.URI(rawUrl.trim()).host?.lowercase() ?: return null
            host.removePrefix("www.").removePrefix("tour.").removePrefix("app.").removePrefix("members.")
        } catch (_: Exception) {
            null
        }
    }

    private fun scoreSceneLinkForStudio(
        url: String,
        type: String,
        studioClean: String,
        studioWords: List<String>,
        parentClean: String,
        parentWords: List<String>,
        studioHomeDomains: Set<String>
    ): Int {
        var score = 0
        if (type.equals("STUDIO", ignoreCase = true)) {
            score += 100
        }

        val host = try {
            java.net.URI(url.trim()).host?.lowercase().orEmpty()
        } catch (_: Exception) {
            url.lowercase()
        }
        val hostClean = host.replace(Regex("[^a-z0-9]"), "")
        val coreDomain = extractCoreDomain(url).orEmpty()

        // 1. Official Studio Home URL domain match
        if (coreDomain.isNotEmpty() && coreDomain in studioHomeDomains) {
            score += 500
        }

        // 2. Sub-studio name match (e.g., "Freeuse Fantasy" -> "freeuse" matches www.freeuse.com)
        if (studioClean.length >= 3 && hostClean.contains(studioClean)) {
            score += 420
        } else if (studioWords.isNotEmpty()) {
            val firstWord = studioWords.first()
            if (firstWord.length >= 4 && hostClean.contains(firstWord)) {
                score += 340
            } else if (studioWords.any { it.length >= 4 && hostClean.contains(it) }) {
                score += 260
            }
        }

        // 3. Parent studio name match (lower weight than sub-studio match)
        if (parentClean.length >= 3 && hostClean.contains(parentClean)) {
            score += 120
        } else if (parentWords.any { it.length >= 4 && hostClean.contains(it) }) {
            score += 80
        }

        // 4. Deprioritize login-walled member portals (e.g., app.reptyle.com, members.*) behind public tour URLs
        if (host.startsWith("app.") || host.startsWith("members.") || host.startsWith("member.")) {
            score -= 180
        }

        // 5. Prefer descriptive slug paths over bare numeric IDs when both exist
        val path = try {
            java.net.URI(url.trim()).path?.trim('/').orEmpty()
        } catch (_: Exception) {
            ""
        }
        val lastSeg = path.substringAfterLast('/')
        if (lastSeg.contains('-') && lastSeg.length >= 12) {
            score += 40
        }

        return score
    }

    suspend fun fetchSceneById(
        id: String,
        apiKey: String,
        isJavStash: Boolean = false,
        blockMalePerformers: Boolean = true
    ): Result<StashScene?> {
        if (id.isBlank()) return Result.success(null)
        val query = """
            query FindScene(${'$'}id: ID!) {
              findScene(id: ${'$'}id) {
                id
                title
                code
                details
                date
                duration
                director
                urls {
                  url
                  type
                }
                images { url }
                studio {
                  id
                  name
                  urls { url type }
                  images { url }
                  parent {
                    id
                    name
                    urls { url type }
                    images { url }
                  }
                }
                performers {
                  as
                  performer {
                    id
                    name
                    disambiguation
                    aliases
                    gender
                    images { url }
                  }
                }
              }
            }
        """.trimIndent()
        val variables = JSONObject().apply { put("id", id) }
        val body = JSONObject().apply {
            put("query", query)
            put("variables", variables)
        }
        val endpoint = if (isJavStash) JAVSTASH_GRAPHQL_ENDPOINT else GRAPHQL_ENDPOINT
        val requestBuilder = Request.Builder()
            .url(endpoint)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
        if (apiKey.isNotBlank()) {
            requestBuilder.header("ApiKey", apiKey.trim())
        }
        return withContext(Dispatchers.IO) {
            try {
                NetworkClient.okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                    val respString = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(Exception("HTTP ${response.code}: $respString"))
                    }
                    val json = JSONObject(respString)
                    val sceneObj = json.optJSONObject("data")?.optJSONObject("findScene") ?: return@withContext Result.success(null)
                    val scenes = parseScenesJson(
                        JSONArray().put(sceneObj),
                        blockMalePerformers = blockMalePerformers,
                        isJavStash = isJavStash
                    )
                    Result.success(scenes.firstOrNull())
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    /**
     * Batched GraphQL alias `findScene` hydration for exact scene IDs discovered during Phase-1 micro-probe.
     * Fetches ONLY the 1..N changed scene IDs in a single HTTP request (~1.5–2.5 KB gzipped) instead of
     * fetching a full 4..20 scene page via `queryPerformerScenes`/`queryStudioScenes`.
     */
    suspend fun fetchScenesByIdsBatch(
        ids: List<String>,
        apiKey: String,
        isJavStash: Boolean = false,
        blockMalePerformers: Boolean = true
    ): Result<List<StashScene>> {
        val cleanIds = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanIds.isEmpty()) return Result.success(emptyList())
        if (cleanIds.size == 1) {
            return fetchSceneById(
                id = cleanIds.first(),
                apiKey = apiKey,
                isJavStash = isJavStash,
                blockMalePerformers = blockMalePerformers
            ).map { single -> if (single != null) listOf(single) else emptyList() }
        }

        val sceneFields = """
            id
            title
            code
            details
            date
            duration
            director
            urls { url type }
            images { url }
            studio {
              id
              name
              urls { url type }
              images { url }
              parent {
                id
                name
                urls { url type }
                images { url }
              }
            }
            performers {
              as
              performer {
                id
                name
                disambiguation
                aliases
                gender
                images { url }
              }
            }
        """.trimIndent()

        val allScenes = mutableListOf<StashScene>()
        for (chunk in cleanIds.chunked(10)) {
            val varDefs = StringBuilder()
            val bodyFields = StringBuilder()
            val varsObj = JSONObject()
            chunk.forEachIndexed { idx, sceneId ->
                val varName = "id$idx"
                val aliasName = "f$idx"
                if (idx > 0) varDefs.append(',')
                varDefs.append('$').append(varName).append(":ID!")
                bodyFields.append(aliasName).append(":findScene(id:$").append(varName).append("){").append(sceneFields).append("} ")
                varsObj.put(varName, sceneId)
            }
            val query = "query BatchFindScenes($varDefs){$bodyFields}"
            val dataObj = executeGraphQL(query, varsObj, apiKey, isJavStash).getOrNull()
                ?: return Result.failure(Exception("Failed to batch-hydrate scenes"))
            val rawArr = JSONArray()
            chunk.indices.forEach { idx ->
                val sceneObj = dataObj.optJSONObject("f$idx")
                if (sceneObj != null) rawArr.put(sceneObj)
            }
            allScenes.addAll(
                parseScenesJson(
                    scenesArray = rawArr,
                    blockMalePerformers = blockMalePerformers,
                    isJavStash = isJavStash
                )
            )
        }
        return Result.success(allScenes)
    }

    private fun extractNormalizedGender(obj: JSONObject?): String {
        if (obj == null || obj.isNull("gender")) return ""
        val raw = obj.optString("gender", "").trim()
        return if (raw.equals("null", ignoreCase = true)) "" else raw.uppercase(Locale.US)
    }

    fun isPerformerAllowed(performer: StashPerformer, blockMalePerformers: Boolean): Boolean {
        if (!blockMalePerformers) return true
        val rawGender = performer.gender?.trim()?.uppercase(Locale.US) ?: return true
        if (rawGender == "MALE" || rawGender == "TRANSGENDER_MALE") return false
        return rawGender == "FEMALE"
    }

    fun applyBlockMalePerformersToScene(scene: StashScene, blockMalePerformers: Boolean): StashScene {
        val masterPerformers = if (scene.allPerformers.isNotEmpty()) scene.allPerformers else scene.femalePerformers
        val updatedFemalePerformers = if (blockMalePerformers) {
            masterPerformers.filter { isPerformerAllowed(it, blockMalePerformers = true) }
        } else {
            masterPerformers
        }
        return if (scene.femalePerformers == updatedFemalePerformers && scene.allPerformers == masterPerformers) {
            scene
        } else {
            scene.copy(
                femalePerformers = updatedFemalePerformers,
                allPerformers = masterPerformers
            )
        }
    }

    private const val POSITIVE_METADATA_CACHE_TTL_MS = 30L * 60L * 1000L
    private const val NEGATIVE_METADATA_CACHE_TTL_MS = 120_000L
    private val performerStashAvatarCache = com.example.util.BoundedTtlCache<String, String>(500, POSITIVE_METADATA_CACHE_TTL_MS)
    private val studioStashLogoCache = com.example.util.BoundedTtlCache<String, String>(500, POSITIVE_METADATA_CACHE_TTL_MS)
    private val studioLatestCoverCache = com.example.util.BoundedTtlCache<String, String>(400, POSITIVE_METADATA_CACHE_TTL_MS)
    private val performerAvatarMissingCache = com.example.util.BoundedTtlCache<String, Boolean>(500, NEGATIVE_METADATA_CACHE_TTL_MS)
    private val studioLogoMissingCache = com.example.util.BoundedTtlCache<String, Boolean>(500, NEGATIVE_METADATA_CACHE_TTL_MS)
    private val studioLatestCoverMissingCache = com.example.util.BoundedTtlCache<String, Boolean>(400, NEGATIVE_METADATA_CACHE_TTL_MS)

    fun getCachedStudioLogo(studioName: String): String? {
        val clean = studioName.trim()
        if (clean.isBlank()) return null
        val cacheKey = clean.lowercase().replace(nonAlphaNumRegex, "")
        if (cacheKey.length < 2) return null
        studioStashLogoCache.get(cacheKey)?.let { return it }
        return if (cacheKey == "sexmex") SexMexScraper.SEXMEX_LOGO_URL else null
    }

    fun getCachedStudioLatestCover(studioName: String): String? {
        val clean = studioName.trim()
        if (clean.isBlank()) return null
        val cacheKey = clean.lowercase().replace(nonAlphaNumRegex, "")
        if (cacheKey.length < 2) return null
        return studioLatestCoverCache.get(cacheKey)
    }

    suspend fun resolveStudioLatestSceneCoverFromStashDb(
        studioName: String,
        apiKey: String = com.example.data.TestDefaults.STASHDB_KEY,
        isJavStash: Boolean = false
    ): String? {
        val clean = studioName.trim()
        if (clean.isBlank()) return null
        val cacheKey = clean.lowercase().replace(nonAlphaNumRegex, "")
        if (cacheKey.length < 2) return null

        studioLatestCoverCache.get(cacheKey)?.let { return it }
        if (studioLatestCoverMissingCache.get(cacheKey) == true) return null

        val effectiveKey = if (isJavStash) {
            apiKey.ifBlank { com.example.data.TestDefaults.JAVSTASH_KEY }
        } else {
            apiKey.ifBlank { com.example.data.TestDefaults.STASHDB_KEY }
        }
        val studios = searchStudios(clean, effectiveKey, isJavStash = isJavStash).getOrNull().orEmpty()
        val matched = studios.firstOrNull {
            it.name.trim().equals(clean, ignoreCase = true)
        } ?: studios.firstOrNull {
            it.name.lowercase().replace(nonAlphaNumRegex, "") == cacheKey
        } ?: studios.firstOrNull()

        if (matched != null) {
            matched.logoUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { logo ->
                studioStashLogoCache.put(cacheKey, logo)
                studioLogoMissingCache.remove(cacheKey)
            }
            val scenesRes = queryStudioScenes(
                studioId = matched.id,
                apiKey = effectiveKey,
                page = 1,
                perPage = 5,
                providedChildIds = matched.childIds,
                blockMalePerformers = false,
                sortMode = StashSceneSortMode.RELEASE_DATE,
                isJavStash = isJavStash
            ).getOrNull()

            val latestCover = scenesRes?.scenes
                ?.firstOrNull { !it.coverUrl.isNullOrBlank() }
                ?.coverUrl
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

            if (latestCover != null) {
                studioLatestCoverCache.put(cacheKey, latestCover)
                studioLatestCoverMissingCache.remove(cacheKey)
                return latestCover
            }
        }

        if (clean.equals("SexMex", ignoreCase = true)) {
            val sexMexScenes = try {
                SexMexScraper.getLatestSexMexScenes()
            } catch (_: Exception) {
                emptyList()
            }
            val sexMexCover = sexMexScenes
                .firstOrNull { !it.coverUrl.isNullOrBlank() }
                ?.coverUrl
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (sexMexCover != null) {
                studioLatestCoverCache.put(cacheKey, sexMexCover)
                studioLatestCoverMissingCache.remove(cacheKey)
                return sexMexCover
            }
        }

        studioLatestCoverMissingCache.put(cacheKey, true)
        return null
    }

    private val sharedMetadataLookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val backgroundMetadataLookupSemaphore = kotlinx.coroutines.sync.Semaphore(3)
    private val inFlightPerformerSearchTasks = ConcurrentHashMap<String, Deferred<Result<List<StashPerformer>>>>()
    private val inFlightStudioSearchTasks = ConcurrentHashMap<String, Deferred<Result<List<StashStudio>>>>()
    private val inFlightFindStudioTasks = ConcurrentHashMap<String, Deferred<StashStudio?>>()
    private val inFlightStudioLogoTasks = ConcurrentHashMap<String, Deferred<String?>>()
    private val inFlightPerformerAvatarTasks = ConcurrentHashMap<String, Deferred<String?>>()
    private val nonAlphaNumRegex = Regex("[^a-z0-9]")

    suspend fun resolveStudioLogoFromStashDb(
        studioName: String,
        apiKey: String = com.example.data.TestDefaults.STASHDB_KEY,
        isJavStash: Boolean = false
    ): String? {
        val clean = studioName.trim()
        if (clean.isBlank()) return null
        val baseKey = clean.lowercase().replace(nonAlphaNumRegex, "")
        if (baseKey.length < 2) return null
        val cacheKey = if (isJavStash) "jav:$baseKey" else baseKey

        studioStashLogoCache.get(cacheKey)?.let { return it }
        if (studioLogoMissingCache.get(cacheKey) == true) return null

        if (!isJavStash && baseKey == "sexmex") {
            studioStashLogoCache.put(cacheKey, SexMexScraper.SEXMEX_LOGO_URL)
            return SexMexScraper.SEXMEX_LOGO_URL
        }

        inFlightStudioLogoTasks[cacheKey]?.takeIf { !it.isCancelled }?.let { existing ->
            return existing.await()
        }

        val effectiveKey = apiKey.ifBlank {
            if (isJavStash) com.example.data.TestDefaults.JAVSTASH_KEY else com.example.data.TestDefaults.STASHDB_KEY
        }
        val task = sharedMetadataLookupScope.async {
            backgroundMetadataLookupSemaphore.acquire()
            try {
                val res = searchStudios(clean, effectiveKey, isJavStash = isJavStash)
                if (res.isFailure) return@async null
                val studios = res.getOrNull().orEmpty()
                val matched = studios.firstOrNull {
                    it.name.trim().equals(clean, ignoreCase = true) && !it.logoUrl.isNullOrBlank()
                } ?: studios.firstOrNull {
                    it.name.lowercase().replace(nonAlphaNumRegex, "") == baseKey && !it.logoUrl.isNullOrBlank()
                } ?: studios.firstOrNull {
                    !it.logoUrl.isNullOrBlank()
                }

                val resolvedLogo = matched?.logoUrl?.trim()?.takeIf { it.isNotEmpty() }
                if (resolvedLogo != null) {
                    studioStashLogoCache.put(cacheKey, resolvedLogo)
                    studioLogoMissingCache.remove(cacheKey)
                } else {
                    studioLogoMissingCache.put(cacheKey, true)
                }
                resolvedLogo
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } finally {
                backgroundMetadataLookupSemaphore.release()
            }
        }
        val prev = inFlightStudioLogoTasks.putIfAbsent(cacheKey, task)
        if (prev != null) {
            task.cancel()
            return prev.await()
        }
        task.invokeOnCompletion {
            inFlightStudioLogoTasks.remove(cacheKey, task)
        }
        return task.await()
    }

    suspend fun resolvePerformerAvatarFromStashDb(
        performerName: String,
        apiKey: String = com.example.data.TestDefaults.STASHDB_KEY,
        isJavStash: Boolean = false
    ): String? {
        val normalized = SexMexScraper.normalizePerformerName(performerName).trim()
        if (normalized.isBlank()) return null
        val baseKey = normalized.lowercase().replace(nonAlphaNumRegex, "")
        if (baseKey.length < 3) return null
        val cacheKey = if (isJavStash) "jav:$baseKey" else baseKey

        performerStashAvatarCache.get(cacheKey)?.let { return it }
        if (performerAvatarMissingCache.get(cacheKey) == true) return null

        inFlightPerformerAvatarTasks[cacheKey]?.takeIf { !it.isCancelled }?.let { existing ->
            return existing.await()
        }

        val effectiveKey = apiKey.ifBlank {
            if (isJavStash) com.example.data.TestDefaults.JAVSTASH_KEY else com.example.data.TestDefaults.STASHDB_KEY
        }
        val task = sharedMetadataLookupScope.async {
            backgroundMetadataLookupSemaphore.acquire()
            try {
                val res = searchPerformers(
                    query = normalized,
                    apiKey = effectiveKey,
                    blockMalePerformers = false,
                    isJavStash = isJavStash
                )
                if (res.isFailure) return@async null
                val results = res.getOrNull().orEmpty()
                val matched = results.firstOrNull {
                    it.name.trim().equals(normalized, ignoreCase = true) && !it.imageUrl.isNullOrBlank()
                } ?: results.firstOrNull {
                    it.name.lowercase().replace(nonAlphaNumRegex, "") == baseKey && !it.imageUrl.isNullOrBlank()
                } ?: results.firstOrNull {
                    !it.imageUrl.isNullOrBlank()
                }

                val resolvedUrl = matched?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
                if (resolvedUrl != null) {
                    performerStashAvatarCache.put(cacheKey, resolvedUrl)
                    performerAvatarMissingCache.remove(cacheKey)
                } else {
                    performerAvatarMissingCache.put(cacheKey, true)
                }
                resolvedUrl
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            } finally {
                backgroundMetadataLookupSemaphore.release()
            }
        }
        val prev = inFlightPerformerAvatarTasks.putIfAbsent(cacheKey, task)
        if (prev != null) {
            task.cancel()
            return prev.await()
        }
        task.invokeOnCompletion {
            inFlightPerformerAvatarTasks.remove(cacheKey, task)
        }
        return task.await()
    }

    suspend fun enrichScenePerformersFromStashDb(
        scene: StashScene,
        apiKey: String = com.example.data.TestDefaults.STASHDB_KEY
    ): StashScene = coroutineScope {
        val isSexMexScene = scene.studioId.equals("sexmex", ignoreCase = true) ||
            scene.studioName.equals("SexMex", ignoreCase = true) ||
            scene.id.contains("sexmex", ignoreCase = true)

        suspend fun enrichList(list: List<StashPerformer>): List<StashPerformer> = coroutineScope {
            if (list.isEmpty()) return@coroutineScope list
            list.map { perf ->
                async(Dispatchers.IO) {
                    val existingImg = perf.imageUrl?.trim().orEmpty()
                    val isStashImg = existingImg.isNotEmpty() && !existingImg.contains("sexmex", ignoreCase = true)
                    if (!isSexMexScene && isStashImg) {
                        perf
                    } else if (isStashImg && existingImg.contains("stashdb", ignoreCase = true)) {
                        perf
                    } else {
                        val stashImg = resolvePerformerAvatarFromStashDb(perf.name, apiKey)
                        perf.copy(imageUrl = stashImg)
                    }
                }
            }.awaitAll()
        }

        val studioLogoDeferred = async(Dispatchers.IO) {
            val existingLogo = scene.studioLogo?.trim().orEmpty()
            if (existingLogo.isNotEmpty()) {
                existingLogo
            } else {
                val sName = scene.studioName?.trim().orEmpty().ifEmpty { if (isSexMexScene) "SexMex" else "" }
                if (sName.isNotEmpty()) resolveStudioLogoFromStashDb(sName, apiKey) else null
            }
        }

        val enrichedFemales = enrichList(scene.femalePerformers)
        val enrichedAll = if (scene.allPerformers.isNotEmpty()) {
            enrichList(scene.allPerformers)
        } else {
            enrichedFemales
        }
        scene.copy(
            studioLogo = studioLogoDeferred.await() ?: scene.studioLogo,
            femalePerformers = enrichedFemales,
            allPerformers = enrichedAll
        )
    }

    suspend fun enrichScenesPerformersFromStashDb(
        scenes: List<StashScene>,
        apiKey: String = com.example.data.TestDefaults.STASHDB_KEY
    ): List<StashScene> = coroutineScope {
        if (scenes.isEmpty()) return@coroutineScope scenes
        scenes.map { scene ->
            async(Dispatchers.IO) {
                enrichScenePerformersFromStashDb(scene, apiKey)
            }
        }.awaitAll()
    }
}

