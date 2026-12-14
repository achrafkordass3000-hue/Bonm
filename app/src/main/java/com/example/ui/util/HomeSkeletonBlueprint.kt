package com.example.ui.util

import com.example.network.PornhubScraper
import com.example.network.SexMexScraper
import com.example.network.XhamsterCatalogScraper
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight cold-start blueprint describing a single visible Home catalog row
 * so Frame 0 can render pixel-accurate skeletons (exact order, JAV 545:366 vs 16:9 ratio,
 * and proportional header width) before Room/DataStore/network finish hydrating.
 */
data class HomeSkeletonCatalogSlot(
    val catalogId: String,
    val isJavRatio: Boolean,
    val titleWidthFraction: Float = 0.44f
)

object HomeSkeletonBlueprint {
    const val PREFS_KEY = "home_skeleton_blueprint_json"
    const val MAX_SLOTS = 12

    fun defaultSlots(): List<HomeSkeletonCatalogSlot> = listOf(
        HomeSkeletonCatalogSlot(
            catalogId = "STASHDB_TRENDING",
            isJavRatio = false,
            titleWidthFraction = estimateTitleWidthFraction("StashDB - Trending")
        ),
        HomeSkeletonCatalogSlot(
            catalogId = "JAVSTASH_TRENDING",
            isJavRatio = true,
            titleWidthFraction = estimateTitleWidthFraction("JAVStash - Trending")
        ),
        HomeSkeletonCatalogSlot(
            catalogId = "SEXMEX_LATEST",
            isJavRatio = false,
            titleWidthFraction = estimateTitleWidthFraction("SexMex - Latest")
        )
    )

    /**
     * Determines whether a Home catalog row uses the taller JAV cover ratio (545:366)
     * or the standard 16:9 widescreen ratio.
     */
    fun resolveIsJavRatio(
        catalogId: String,
        loadedFirstSceneIsJav: Boolean? = null,
        entityIsJavStash: Boolean? = null,
        actorStashDbId: String? = null,
        previousBlueprintIsJav: Boolean? = null
    ): Boolean {
        val cleanId = catalogId.trim()
        return when {
            cleanId == "JAVSTASH_TRENDING" -> true
            cleanId == "STASHDB_TRENDING" -> false
            cleanId == "SEXMEX_LATEST" -> false
            cleanId.startsWith(PornhubScraper.CUSTOM_CATALOGUE_ID_PREFIX, ignoreCase = true) -> false
            cleanId.startsWith(XhamsterCatalogScraper.CUSTOM_CATALOGUE_ID_PREFIX, ignoreCase = true) -> false
            cleanId.startsWith("ACTOR:", ignoreCase = true) && SexMexScraper.isSexMexActorId(actorStashDbId) -> false
            loadedFirstSceneIsJav != null -> loadedFirstSceneIsJav
            entityIsJavStash != null -> entityIsJavStash
            previousBlueprintIsJav != null -> previousBlueprintIsJav
            else -> false
        }
    }

    fun estimateTitleWidthFraction(headerText: String): Float {
        val len = headerText.trim().length
        val raw = when {
            len <= 0 -> 0.42f
            len <= 10 -> 0.30f
            len <= 16 -> 0.38f
            len <= 22 -> 0.46f
            len <= 28 -> 0.54f
            else -> 0.62f
        }
        return raw.coerceIn(0.28f, 0.66f)
    }

    fun createSlot(
        catalogId: String,
        headerText: String,
        isJavRatio: Boolean
    ): HomeSkeletonCatalogSlot {
        return HomeSkeletonCatalogSlot(
            catalogId = catalogId.trim(),
            isJavRatio = isJavRatio,
            titleWidthFraction = estimateTitleWidthFraction(headerText)
        )
    }

    fun toJson(slots: List<HomeSkeletonCatalogSlot>): String {
        val arr = JSONArray()
        slots
            .filter { it.catalogId.isNotBlank() }
            .distinctBy { it.catalogId }
            .take(MAX_SLOTS)
            .forEach { slot ->
                arr.put(
                    JSONObject().apply {
                        put("id", slot.catalogId)
                        put("jav", slot.isJavRatio)
                        put("tw", slot.titleWidthFraction.toDouble())
                    }
                )
            }
        return arr.toString()
    }

    fun fromJson(rawJson: String?): List<HomeSkeletonCatalogSlot> {
        val trimmed = rawJson?.trim().orEmpty()
        if (trimmed.isEmpty()) return defaultSlots()
        return runCatching {
            val arr = JSONArray(trimmed)
            val parsed = ArrayList<HomeSkeletonCatalogSlot>(arr.length())
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (id.isEmpty() || !seen.add(id)) continue
                val isJav = obj.optBoolean("jav", id == "JAVSTASH_TRENDING")
                val tw = obj.optDouble("tw", 0.44).toFloat().coerceIn(0.28f, 0.66f)
                parsed.add(
                    HomeSkeletonCatalogSlot(
                        catalogId = id,
                        isJavRatio = isJav,
                        titleWidthFraction = tw
                    )
                )
                if (parsed.size >= MAX_SLOTS) break
            }
            parsed.ifEmpty { defaultSlots() }
        }.getOrElse { defaultSlots() }
    }
}
