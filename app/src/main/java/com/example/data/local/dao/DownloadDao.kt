package com.example.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.local.entity.DownloadEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    @Query("SELECT * FROM scene_downloads ORDER BY createdAt DESC")
    fun getAllDownloads(): Flow<List<DownloadEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM scene_downloads
        WHERE status IN ('QUEUED', 'RESOLVING_SOURCE', 'RESOLVING_DEBRID', 'DOWNLOADING')
        """
    )
    fun getActiveDownloadsCount(): Flow<Int>

    @Query("SELECT * FROM scene_downloads WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadEntity?

    @Query("SELECT * FROM scene_downloads WHERE sceneId = :sceneId LIMIT 1")
    suspend fun getBySceneId(sceneId: String): DownloadEntity?

    @Query("SELECT status FROM scene_downloads WHERE id = :id LIMIT 1")
    suspend fun getStatusById(id: String): String?

    @Query(
        """
        SELECT * FROM scene_downloads
        WHERE status = 'QUEUED'
        ORDER BY queueOrder ASC, createdAt ASC
        LIMIT 1
        """
    )
    suspend fun getNextQueuedOnce(): DownloadEntity?

    @Query("SELECT MIN(queueOrder) FROM scene_downloads WHERE status = 'QUEUED'")
    suspend fun getMinQueuedOrder(): Long?

    @Query("SELECT MAX(queueOrder) FROM scene_downloads")
    suspend fun getMaxQueueOrder(): Long?

    @Query(
        """
        UPDATE scene_downloads
        SET status = 'QUEUED',
            statusDetail = 'Resuming after restart...',
            speedBytesPerSec = 0,
            updatedAt = :nowMs
        WHERE status IN ('RESOLVING_SOURCE', 'RESOLVING_DEBRID', 'DOWNLOADING')
        """
    )
    suspend fun recoverInterruptedDownloads(nowMs: Long = System.currentTimeMillis()): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(download: DownloadEntity)

    @Query(
        """
        UPDATE scene_downloads
        SET status = :status,
            statusDetail = :statusDetail,
            errorMessage = :errorMessage,
            speedBytesPerSec = CASE WHEN :status = 'DOWNLOADING' THEN speedBytesPerSec ELSE 0 END,
            updatedAt = :nowMs
        WHERE id = :id
        """
    )
    suspend fun updateStatus(
        id: String,
        status: String,
        statusDetail: String = "",
        errorMessage: String? = null,
        nowMs: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE scene_downloads
        SET status = :status,
            statusDetail = :statusDetail,
            errorMessage = NULL,
            speedBytesPerSec = CASE WHEN :status = 'DOWNLOADING' THEN speedBytesPerSec ELSE 0 END,
            updatedAt = :nowMs
        WHERE id = :id
          AND status IN ('QUEUED', 'RESOLVING_SOURCE', 'RESOLVING_DEBRID', 'DOWNLOADING')
        """
    )
    suspend fun updateInFlightStatus(
        id: String,
        status: String,
        statusDetail: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE scene_downloads
        SET statusDetail = :statusDetail,
            updatedAt = :nowMs
        WHERE id = :id AND status = 'RESOLVING_DEBRID'
        """
    )
    suspend fun updateDebridStatusDetailIfResolving(
        id: String,
        statusDetail: String,
        nowMs: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE scene_downloads
        SET durableSourceUri = :durableSourceUri,
            backupSourceUri = :backupSourceUri,
            sourceType = :sourceType,
            resolvedQualityLabel = :resolvedQualityLabel,
            updatedAt = :nowMs
        WHERE id = :id
          AND status IN ('QUEUED', 'RESOLVING_SOURCE', 'RESOLVING_DEBRID', 'DOWNLOADING')
        """
    )
    suspend fun updateResolvedSource(
        id: String,
        durableSourceUri: String,
        backupSourceUri: String,
        sourceType: String,
        resolvedQualityLabel: String,
        nowMs: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE scene_downloads
        SET downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            progressPercent = :progressPercent,
            speedBytesPerSec = :speedBytesPerSec,
            tempFilePath = :tempFilePath,
            resolvedQualityLabel = CASE WHEN :resolvedQualityLabel != '' THEN :resolvedQualityLabel ELSE resolvedQualityLabel END,
            statusDetail = :statusDetail,
            updatedAt = :nowMs
        WHERE id = :id AND status = 'DOWNLOADING'
        """
    )
    suspend fun updateProgress(
        id: String,
        downloadedBytes: Long,
        totalBytes: Long,
        progressPercent: Int,
        speedBytesPerSec: Long,
        tempFilePath: String,
        resolvedQualityLabel: String = "",
        statusDetail: String = "",
        nowMs: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE scene_downloads
        SET status = 'COMPLETED',
            statusDetail = 'Offline Ready',
            downloadedBytes = :finalSizeBytes,
            totalBytes = :finalSizeBytes,
            progressPercent = 100,
            speedBytesPerSec = 0,
            localFilePath = :localFilePath,
            tempFilePath = '',
            mimeType = :mimeType,
            errorMessage = NULL,
            completedAt = :nowMs,
            updatedAt = :nowMs
        WHERE id = :id
          AND status IN ('QUEUED', 'RESOLVING_SOURCE', 'RESOLVING_DEBRID', 'DOWNLOADING')
        """
    )
    suspend fun markCompletedIfActive(
        id: String,
        localFilePath: String,
        finalSizeBytes: Long,
        mimeType: String,
        nowMs: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE scene_downloads
        SET status = 'COMPLETED',
            statusDetail = 'Offline Ready',
            downloadedBytes = :finalSizeBytes,
            totalBytes = :finalSizeBytes,
            progressPercent = 100,
            speedBytesPerSec = 0,
            localFilePath = :localFilePath,
            tempFilePath = '',
            mimeType = :mimeType,
            errorMessage = NULL,
            completedAt = :nowMs,
            updatedAt = :nowMs
        WHERE id = :id
        """
    )
    suspend fun markCompleted(
        id: String,
        localFilePath: String,
        finalSizeBytes: Long,
        mimeType: String,
        nowMs: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE scene_downloads
        SET status = 'FAILED',
            statusDetail = 'Download failed',
            errorMessage = :errorMessage,
            speedBytesPerSec = 0,
            retryCount = retryCount + 1,
            updatedAt = :nowMs
        WHERE id = :id
          AND status IN ('QUEUED', 'RESOLVING_SOURCE', 'RESOLVING_DEBRID', 'DOWNLOADING')
        """
    )
    suspend fun markFailedIfActive(
        id: String,
        errorMessage: String,
        nowMs: Long = System.currentTimeMillis()
    ): Int

    @Query(
        """
        UPDATE scene_downloads
        SET status = 'FAILED',
            statusDetail = 'Download failed',
            errorMessage = :errorMessage,
            speedBytesPerSec = 0,
            retryCount = retryCount + 1,
            updatedAt = :nowMs
        WHERE id = :id
        """
    )
    suspend fun markFailed(
        id: String,
        errorMessage: String,
        nowMs: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE scene_downloads
        SET status = 'QUEUED',
            statusDetail = 'Waiting in queue...',
            errorMessage = NULL,
            speedBytesPerSec = 0,
            localFilePath = '',
            downloadedBytes = CASE WHEN :resetProgress THEN 0 ELSE downloadedBytes END,
            progressPercent = CASE WHEN :resetProgress THEN 0 ELSE progressPercent END,
            tempFilePath = CASE WHEN :resetProgress THEN '' ELSE tempFilePath END,
            queueOrder = :queueOrder,
            updatedAt = :nowMs
        WHERE id = :id
        """
    )
    suspend fun requeue(
        id: String,
        queueOrder: Long,
        resetProgress: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE scene_downloads
        SET status = 'PAUSED',
            statusDetail = 'Paused',
            speedBytesPerSec = 0,
            updatedAt = :nowMs
        WHERE status IN ('QUEUED', 'RESOLVING_SOURCE', 'RESOLVING_DEBRID', 'DOWNLOADING')
        """
    )
    suspend fun pauseAllActive(nowMs: Long = System.currentTimeMillis())

    @Query(
        """
        UPDATE scene_downloads
        SET status = 'QUEUED',
            statusDetail = 'Waiting in queue...',
            errorMessage = NULL,
            updatedAt = :nowMs
        WHERE status = 'PAUSED'
        """
    )
    suspend fun resumeAllPaused(nowMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM scene_downloads WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("SELECT * FROM scene_downloads WHERE status = 'COMPLETED'")
    suspend fun getCompletedOnce(): List<DownloadEntity>

    @Query("DELETE FROM scene_downloads WHERE status = 'COMPLETED'")
    suspend fun deleteAllCompleted()
}
