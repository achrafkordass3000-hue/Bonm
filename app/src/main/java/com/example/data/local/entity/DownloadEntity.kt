package com.example.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.network.StashPerformer
import com.example.network.StashScene
import org.json.JSONObject
import java.util.UUID

object DownloadStatus {
    const val QUEUED = "QUEUED"
    const val RESOLVING_SOURCE = "RESOLVING_SOURCE"
    const val RESOLVING_DEBRID = "RESOLVING_DEBRID"
    const val DOWNLOADING = "DOWNLOADING"
    const val PAUSED = "PAUSED"
    const val COMPLETED = "COMPLETED"
    const val FAILED = "FAILED"

    fun isInFlight(status: String): Boolean =
        status == RESOLVING_SOURCE || status == RESOLVING_DEBRID || status == DOWNLOADING

    fun isPendingOrActive(status: String): Boolean =
        status == QUEUED || isInFlight(status)
}

object DownloadSourceType {
    const val DEBRID_MAGNET = "DEBRID_MAGNET"
    const val STASH_AUTO_TORRENT = "STASH_AUTO_TORRENT"
    const val HOSTER_URL = "HOSTER_URL"
    const val DIRECT_URL = "DIRECT_URL"
}

@Entity(
    tableName = "scene_downloads",
    indices = [
        Index(name = "idx_downloads_createdAt", value = ["createdAt"]),
        Index(name = "idx_downloads_sceneId", value = ["sceneId"]),
        Index(name = "idx_downloads_status_queue_created", value = ["status", "queueOrder", "createdAt"])
    ]
)
data class DownloadEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val sceneId: String,
    val title: String,
    val javCode: String? = null,
    val studioName: String? = null,
    val performersSummary: String = "",
    val coverUrl: String = "",
    val fallbackCoverUrl: String = "",
    val isJavStash: Boolean = false,
    val durationSeconds: Int? = null,
    val releaseDate: String? = null,
    val sceneJson: String = "",
    // Durable source identifiers (NEVER temporary Debrid CDN URLs)
    val sourceType: String = DownloadSourceType.STASH_AUTO_TORRENT,
    val durableSourceUri: String = "",
    val backupSourceUri: String = "",
    val preferredQuality: String = "AUTO", // "AUTO", "1080p", "4K"
    val resolvedQualityLabel: String = "",
    // Execution state & local app-private file paths
    val status: String = DownloadStatus.QUEUED,
    val statusDetail: String = "",
    val queueOrder: Long = System.currentTimeMillis(),
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progressPercent: Int = 0,
    val speedBytesPerSec: Long = 0L,
    val localFilePath: String = "",
    val tempFilePath: String = "",
    val mimeType: String = "video/mp4",
    val errorMessage: String? = null,
    val retryCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val completedAt: Long = 0L
)

fun DownloadEntity.toStashScene(): StashScene {
    if (sceneJson.isNotBlank()) {
        try {
            val obj = JSONObject(sceneJson)
            val perfArray = obj.optJSONArray("performers")
            val performers = mutableListOf<StashPerformer>()
            if (perfArray != null) {
                for (i in 0 until perfArray.length()) {
                    val p = perfArray.optJSONObject(i) ?: continue
                    performers.add(
                        StashPerformer(
                            id = p.optString("id"),
                            name = p.optString("name"),
                            disambiguation = p.optString("disambiguation").takeIf { it.isNotBlank() },
                            gender = p.optString("gender").takeIf { it.isNotBlank() },
                            country = p.optString("country").takeIf { it.isNotBlank() },
                            imageUrl = p.optString("imageUrl").takeIf { it.isNotBlank() },
                            isJavStash = p.optBoolean("isJavStash", isJavStash)
                        )
                    )
                }
            }
            val femalePerfs = performers.filter {
                !it.gender.equals("MALE", ignoreCase = true) &&
                    !it.gender.equals("TRANSGENDER_MALE", ignoreCase = true)
            }
            val dur = obj.optInt("durationSeconds", -1).takeIf { it > 0 }
            return StashScene(
                id = obj.optString("id").ifBlank { sceneId },
                title = obj.optString("title").ifBlank { title },
                code = obj.optString("code").takeIf { it.isNotBlank() } ?: javCode,
                details = if (obj.isNull("details")) null else obj.optString("details").trim().takeIf {
                    it.isNotEmpty() && !it.equals("null", ignoreCase = true)
                },
                date = obj.optString("date").takeIf { it.isNotBlank() } ?: releaseDate,
                studioId = obj.optString("studioId").takeIf { it.isNotBlank() },
                studioName = obj.optString("studioName").takeIf { it.isNotBlank() } ?: studioName,
                studioLogo = obj.optString("studioLogo").takeIf { it.isNotBlank() },
                parentStudioId = obj.optString("parentStudioId").takeIf { it.isNotBlank() },
                parentStudioName = obj.optString("parentStudioName").takeIf { it.isNotBlank() },
                coverUrl = obj.optString("coverUrl").takeIf { it.isNotBlank() } ?: coverUrl.takeIf { it.isNotBlank() },
                fallbackCoverUrl = fallbackCoverUrl.takeIf { it.isNotBlank() },
                femalePerformers = femalePerfs,
                allPerformers = performers,
                durationSeconds = dur ?: durationSeconds,
                director = obj.optString("director").takeIf { it.isNotBlank() },
                studioUrl = obj.optString("studioUrl").takeIf { it.isNotBlank() },
                isJavStash = obj.optBoolean("isJavStash", isJavStash),
                rawTitle = obj.optString("rawTitle").takeIf { it.isNotBlank() }
            )
        } catch (_: Exception) {
            // Fallback below
        }
    }
    return StashScene(
        id = sceneId.substringBefore("::clip_"),
        title = title,
        code = javCode,
        date = releaseDate,
        studioName = studioName,
        coverUrl = coverUrl.takeIf { it.isNotBlank() },
        fallbackCoverUrl = fallbackCoverUrl.takeIf { it.isNotBlank() },
        durationSeconds = durationSeconds,
        isJavStash = isJavStash
    )
}
