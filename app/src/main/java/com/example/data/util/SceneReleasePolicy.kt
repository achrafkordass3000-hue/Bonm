package com.example.data.util

import com.example.network.StashDbApiService
import com.example.network.StashScene
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

enum class ReleaseStatus {
    RELEASED,
    UPCOMING,
    UNKNOWN
}

/**
 * Pure, timezone-safe domain policy for classifying, formatting, filtering, and ordering
 * pre-release ("Upcoming") scenes across feeds, search, details, and notifications.
 */
object SceneReleasePolicy {

    private val extraDisplayFormats = listOf(
        "MMM d, yyyy",
        "MMMM d, yyyy",
        "d MMM yyyy",
        "d MMMM yyyy",
        "yyyy/MM/dd"
    )

    fun currentLocalDateKey(
        timeZone: TimeZone = TimeZone.getDefault(),
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
        }
        return cal.get(Calendar.YEAR) * 10_000 +
            (cal.get(Calendar.MONTH) + 1) * 100 +
            cal.get(Calendar.DAY_OF_MONTH)
    }

    fun parseDateKey(dateStr: String?): Int? {
        val clean = dateStr?.trim().orEmpty()
        if (clean.isEmpty() || clean.equals("null", ignoreCase = true)) return null

        // Fast-path ISO yyyy-MM-dd or yyyy-MM-ddTHH:mm:ss...
        if (clean.length >= 10 && clean[4] == '-' && clean[7] == '-') {
            val y = clean.substring(0, 4).toIntOrNull()
            val m = clean.substring(5, 7).toIntOrNull()
            val d = clean.substring(8, 10).toIntOrNull()
            if (y != null && m in 1..12 && d in 1..31) {
                return y * 10_000 + m!! * 100 + d!!
            }
        }

        // yyyy-MM -> treat as 1st of month
        if (clean.length == 7 && clean[4] == '-') {
            val y = clean.substring(0, 4).toIntOrNull()
            val m = clean.substring(5, 7).toIntOrNull()
            if (y != null && m in 1..12) {
                return y * 10_000 + m!! * 100 + 1
            }
        }

        // yyyy -> treat as Jan 1 of year (only upcoming when year > currentYear)
        if (clean.length == 4 && clean.all { it.isDigit() }) {
            val y = clean.toIntOrNull()
            if (y != null) {
                return y * 10_000 + 101
            }
        }

        val utcTz = TimeZone.getTimeZone("UTC")
        val stashMillis = StashDbApiService.parseDateToMillis(clean)
        if (stashMillis != null) {
            val cal = Calendar.getInstance(utcTz).apply { timeInMillis = stashMillis }
            return cal.get(Calendar.YEAR) * 10_000 +
                (cal.get(Calendar.MONTH) + 1) * 100 +
                cal.get(Calendar.DAY_OF_MONTH)
        }

        for (fmt in extraDisplayFormats) {
            try {
                val sdf = SimpleDateFormat(fmt, Locale.US).apply {
                    timeZone = utcTz
                    isLenient = false
                }
                val parsed = sdf.parse(clean)
                if (parsed != null) {
                    val cal = Calendar.getInstance(utcTz).apply { timeInMillis = parsed.time }
                    return cal.get(Calendar.YEAR) * 10_000 +
                        (cal.get(Calendar.MONTH) + 1) * 100 +
                        cal.get(Calendar.DAY_OF_MONTH)
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun dateKeyToUtcMillis(dateKey: Int): Long {
        val year = dateKey / 10_000
        val month = ((dateKey / 100) % 100).coerceIn(1, 12) - 1
        val day = (dateKey % 100).coerceIn(1, 31)
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month)
            set(Calendar.DAY_OF_MONTH, day)
        }.timeInMillis
    }

    fun classifyDate(
        dateStr: String?,
        todayDateKey: Int = currentLocalDateKey()
    ): ReleaseStatus {
        val dateKey = parseDateKey(dateStr) ?: return ReleaseStatus.UNKNOWN
        return if (dateKey > todayDateKey) ReleaseStatus.UPCOMING else ReleaseStatus.RELEASED
    }

    fun classifyScene(
        scene: StashScene,
        todayDateKey: Int = currentLocalDateKey()
    ): ReleaseStatus = classifyDate(scene.date, todayDateKey)

    fun isUpcomingScene(
        scene: StashScene,
        todayDateKey: Int = currentLocalDateKey()
    ): Boolean = classifyScene(scene, todayDateKey) == ReleaseStatus.UPCOMING

    fun formatReleaseDateLabel(dateStr: String?): String {
        val clean = dateStr?.trim().orEmpty()
        if (clean.isEmpty()) return ""
        val key = parseDateKey(clean) ?: return clean
        val millis = dateKeyToUtcMillis(key)
        return try {
            SimpleDateFormat("MMM d, yyyy", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(java.util.Date(millis))
        } catch (_: Exception) {
            clean
        }
    }

    /**
     * Orders scenes for Release Date / Latest feeds:
     * All dated scenes (including upcoming pre-releases) are sorted naturally newest-first,
     * followed by scenes without a parseable date at the bottom preserving original order.
     */
    fun sortWithReleasedFirst(
        scenes: List<StashScene>,
        @Suppress("UNUSED_PARAMETER") todayDateKey: Int = currentLocalDateKey()
    ): List<StashScene> {
        if (scenes.size <= 1) return scenes
        val dated = ArrayList<IndexedValue<StashScene>>(scenes.size)
        val unknown = ArrayList<IndexedValue<StashScene>>()

        for ((index, scene) in scenes.withIndex()) {
            val key = parseDateKey(scene.date)
            if (key == null) {
                unknown.add(IndexedValue(index, scene))
            } else {
                dated.add(IndexedValue(index, scene))
            }
        }

        dated.sortWith(
            compareByDescending<IndexedValue<StashScene>> { parseDateKey(it.value.date) ?: 0 }
                .thenBy { it.index }
        )

        if (unknown.isEmpty()) {
            return dated.map { it.value }
        }

        return buildList(scenes.size) {
            dated.forEach { add(it.value) }
            unknown.forEach { add(it.value) }
        }
    }

    /**
     * Orders scenes for Oldest-first (`Old`) Release Date feeds:
     * All dated scenes are sorted chronologically oldest-first,
     * followed by scenes without a parseable date at the bottom preserving original order.
     */
    fun sortWithOldestFirst(
        scenes: List<StashScene>,
        @Suppress("UNUSED_PARAMETER") todayDateKey: Int = currentLocalDateKey()
    ): List<StashScene> {
        if (scenes.size <= 1) return scenes
        val dated = ArrayList<IndexedValue<StashScene>>(scenes.size)
        val unknown = ArrayList<IndexedValue<StashScene>>()

        for ((index, scene) in scenes.withIndex()) {
            val key = parseDateKey(scene.date)
            if (key == null) {
                unknown.add(IndexedValue(index, scene))
            } else {
                dated.add(IndexedValue(index, scene))
            }
        }

        dated.sortWith(
            compareBy<IndexedValue<StashScene>> { parseDateKey(it.value.date) ?: Int.MAX_VALUE }
                .thenBy { it.index }
        )

        if (unknown.isEmpty()) {
            return dated.map { it.value }
        }

        return buildList(scenes.size) {
            dated.forEach { add(it.value) }
            unknown.forEach { add(it.value) }
        }
    }

    /**
     * Preserves natural server/relevance order across Trending, Popularity, and Search feeds
     * without demoting upcoming releases to the bottom.
     */
    fun demoteUpcomingAfterReleased(
        scenes: List<StashScene>,
        @Suppress("UNUSED_PARAMETER") todayDateKey: Int = currentLocalDateKey()
    ): List<StashScene> = scenes
}
