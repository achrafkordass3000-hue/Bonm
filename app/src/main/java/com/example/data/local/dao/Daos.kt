package com.example.data.local.dao

import androidx.room.*
import com.example.data.local.entity.*
import kotlinx.coroutines.flow.Flow

@Dao
interface LinkDao {
    @Query("SELECT * FROM links ORDER BY createdAt DESC")
    fun getAllLinks(): Flow<List<LinkEntity>>

    @Query("SELECT * FROM links WHERE id = :id")
    suspend fun getLinkById(id: String): LinkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLink(link: LinkEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLinks(links: List<LinkEntity>)

    @Update
    suspend fun updateLink(link: LinkEntity)

    @Query("DELETE FROM links WHERE id = :id")
    suspend fun deleteLinkById(id: String)

    @Query("DELETE FROM links")
    suspend fun deleteAllLinks()
}

@Dao
interface ActorDao {
    @Query("SELECT * FROM actors ORDER BY name ASC")
    fun getAllActors(): Flow<List<ActorEntity>>

    @Query("SELECT * FROM actors WHERE id = :id")
    suspend fun getActorById(id: String): ActorEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActor(actor: ActorEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActors(actors: List<ActorEntity>)

    @Update
    suspend fun updateActor(actor: ActorEntity)

    @Query("DELETE FROM actors WHERE id = :id")
    suspend fun deleteActorById(id: String)

    @Query("DELETE FROM actors")
    suspend fun deleteAllActors()
}

@Dao
interface StudioDao {
    @Query("SELECT * FROM studios ORDER BY name ASC")
    fun getAllStudios(): Flow<List<StudioEntity>>

    @Query("SELECT * FROM studios WHERE id = :id")
    suspend fun getStudioById(id: String): StudioEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStudio(studio: StudioEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStudios(studios: List<StudioEntity>)

    @Update
    suspend fun updateStudio(studio: StudioEntity)

    @Query("DELETE FROM studios WHERE id = :id")
    suspend fun deleteStudioById(id: String)

    @Query("DELETE FROM studios")
    suspend fun deleteAllStudios()
}

@Dao
interface SettingsDao {
    @Query("SELECT * FROM app_settings WHERE id = 1")
    fun getSettings(): Flow<SettingsEntity?>

    @Query("SELECT * FROM app_settings WHERE id = 1")
    suspend fun getSettingsOnce(): SettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSettings(settings: SettingsEntity)
}

@Dao
interface NotificationDao {
    @Query("SELECT * FROM notifications ORDER BY createdAt DESC")
    fun getAllNotifications(): Flow<List<NotificationEntity>>

    @Query("SELECT * FROM notifications ORDER BY createdAt DESC")
    suspend fun getAllNotificationsOnce(): List<NotificationEntity>

    @Query("SELECT COUNT(*) FROM notifications WHERE isRead = 0")
    fun getUnreadCount(): Flow<Int>

    @Query("SELECT * FROM notifications WHERE id = :id LIMIT 1")
    suspend fun getNotificationById(id: String): NotificationEntity?

    @Query("SELECT * FROM notifications WHERE sceneId = :sceneId ORDER BY createdAt DESC LIMIT 1")
    suspend fun getNotificationBySceneId(sceneId: String): NotificationEntity?

    @Query("SELECT * FROM notifications WHERE sceneId = :sceneId ORDER BY createdAt DESC")
    suspend fun getNotificationsBySceneId(sceneId: String): List<NotificationEntity>

    @Query("SELECT id FROM notifications WHERE sceneId = :sceneId")
    suspend fun getNotificationIdsForScene(sceneId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNotification(notification: NotificationEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNotification(notification: NotificationEntity): Long

    @Query("UPDATE notifications SET isRead = 1 WHERE id = :id")
    suspend fun markAsRead(id: String)

    @Query("UPDATE notifications SET isRead = 1 WHERE sceneId = :sceneId")
    suspend fun markSceneNotificationsAsRead(sceneId: String)

    @Query("UPDATE notifications SET isRead = 1")
    suspend fun markAllAsRead()

    @Query("UPDATE notifications SET sourceImageUrl = :imageUrl WHERE id = :id")
    suspend fun updateSourceImageUrl(id: String, imageUrl: String)

    @Query("DELETE FROM notifications WHERE id = :id")
    suspend fun deleteNotificationById(id: String)

    @Query("DELETE FROM notifications WHERE id IN (:ids)")
    suspend fun deleteNotificationsByIds(ids: List<String>)

    @Query("DELETE FROM notifications")
    suspend fun clearAllNotifications()

    @Query("DELETE FROM notifications WHERE id NOT IN (SELECT id FROM notifications ORDER BY createdAt DESC LIMIT :keepCount)")
    suspend fun pruneOldNotifications(keepCount: Int)
}

@Dao
interface SavedCatalogBaselineDao {
    @Query("SELECT * FROM saved_catalog_baselines WHERE sourceKey = :sourceKey LIMIT 1")
    suspend fun getBaselineByKey(sourceKey: String): SavedCatalogBaselineEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBaseline(baseline: SavedCatalogBaselineEntity)

    @Query("DELETE FROM saved_catalog_baselines WHERE sourceKey = :sourceKey")
    suspend fun deleteBaselineByKey(sourceKey: String)
}

@Dao
interface PendingUpcomingReleaseDao {
    @Query("SELECT * FROM pending_upcoming_releases WHERE sourceKey = :sourceKey")
    suspend fun getBySourceKey(sourceKey: String): List<PendingUpcomingReleaseEntity>

    @Query("SELECT * FROM pending_upcoming_releases WHERE releaseDateKey <= :todayDateKey ORDER BY releaseDateKey ASC, discoveredAt ASC")
    suspend fun getDueReleases(todayDateKey: Int): List<PendingUpcomingReleaseEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PendingUpcomingReleaseEntity>)

    @Query("DELETE FROM pending_upcoming_releases WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM pending_upcoming_releases WHERE sourceKey = :sourceKey")
    suspend fun deleteBySourceKey(sourceKey: String)
}
