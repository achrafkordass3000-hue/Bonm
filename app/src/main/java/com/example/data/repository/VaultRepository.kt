package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.local.AppDatabase
import com.example.data.local.entity.*
import kotlinx.coroutines.flow.Flow

class GoonyRepository(private val db: AppDatabase) {

    suspend fun <R> runInTransaction(block: suspend () -> R): R = db.withTransaction(block)

    // Links / Scenes
    val allLinks: Flow<List<LinkEntity>> = db.linkDao().getAllLinks()
    suspend fun getLinkById(id: String): LinkEntity? = db.linkDao().getLinkById(id)
    suspend fun insertLink(link: LinkEntity) = db.linkDao().insertLink(link)
    suspend fun insertLinks(links: List<LinkEntity>) = db.linkDao().insertLinks(links)
    suspend fun updateLink(link: LinkEntity) = db.linkDao().updateLink(link)
    suspend fun deleteLinkById(id: String) = db.linkDao().deleteLinkById(id)
    suspend fun deleteAllLinks() = db.linkDao().deleteAllLinks()

    // Actors / Performers
    val allActors: Flow<List<ActorEntity>> = db.actorDao().getAllActors()
    suspend fun getActorById(id: String): ActorEntity? = db.actorDao().getActorById(id)
    suspend fun insertActor(actor: ActorEntity) = db.actorDao().insertActor(actor)
    suspend fun insertActors(actors: List<ActorEntity>) = db.actorDao().insertActors(actors)
    suspend fun updateActor(actor: ActorEntity) = db.actorDao().updateActor(actor)
    suspend fun deleteActorById(id: String) = db.actorDao().deleteActorById(id)
    suspend fun deleteAllActors() = db.actorDao().deleteAllActors()

    // Studios
    val allStudios: Flow<List<StudioEntity>> = db.studioDao().getAllStudios()
    suspend fun getStudioById(id: String): StudioEntity? = db.studioDao().getStudioById(id)
    suspend fun insertStudio(studio: StudioEntity) = db.studioDao().insertStudio(studio)
    suspend fun insertStudios(studios: List<StudioEntity>) = db.studioDao().insertStudios(studios)
    suspend fun updateStudio(studio: StudioEntity) = db.studioDao().updateStudio(studio)
    suspend fun deleteStudioById(id: String) = db.studioDao().deleteStudioById(id)
    suspend fun deleteAllStudios() = db.studioDao().deleteAllStudios()

    // Settings
    val settings: Flow<SettingsEntity?> = db.settingsDao().getSettings()
    suspend fun getSettingsOnce(): SettingsEntity = db.settingsDao().getSettingsOnce() ?: SettingsEntity()
    suspend fun updateSettings(settings: SettingsEntity) = db.settingsDao().insertSettings(settings)

    // Notifications & Saved Catalog Baselines
    val allNotifications: Flow<List<NotificationEntity>> = db.notificationDao().getAllNotifications()
    val unreadNotificationsCount: Flow<Int> = db.notificationDao().getUnreadCount()
    suspend fun getAllNotificationsOnce(): List<NotificationEntity> = db.notificationDao().getAllNotificationsOnce()
    suspend fun getNotificationById(id: String): NotificationEntity? = db.notificationDao().getNotificationById(id)
    suspend fun getNotificationBySceneId(sceneId: String): NotificationEntity? = db.notificationDao().getNotificationBySceneId(sceneId)
    suspend fun getNotificationsBySceneId(sceneId: String): List<NotificationEntity> = db.notificationDao().getNotificationsBySceneId(sceneId)
    suspend fun getNotificationIdsForScene(sceneId: String): List<String> = db.notificationDao().getNotificationIdsForScene(sceneId)
    suspend fun insertNotification(notification: NotificationEntity): Long = db.notificationDao().insertNotification(notification)
    suspend fun upsertNotification(notification: NotificationEntity): Long = db.notificationDao().upsertNotification(notification)
    suspend fun markNotificationAsRead(id: String) = db.notificationDao().markAsRead(id)
    suspend fun markSceneNotificationsAsRead(sceneId: String) = db.notificationDao().markSceneNotificationsAsRead(sceneId)
    suspend fun markAllNotificationsAsRead() = db.notificationDao().markAllAsRead()
    suspend fun updateNotificationSourceImageUrl(id: String, imageUrl: String) =
        db.notificationDao().updateSourceImageUrl(id, imageUrl)
    suspend fun deleteNotificationById(id: String) = db.notificationDao().deleteNotificationById(id)
    suspend fun deleteNotificationsByIds(ids: List<String>) {
        if (ids.isNotEmpty()) db.notificationDao().deleteNotificationsByIds(ids)
    }
    suspend fun clearAllNotifications() = db.notificationDao().clearAllNotifications()
    suspend fun pruneOldNotifications(keepCount: Int) = db.notificationDao().pruneOldNotifications(keepCount)

    suspend fun getBaselineByKey(sourceKey: String): SavedCatalogBaselineEntity? =
        db.savedCatalogBaselineDao().getBaselineByKey(sourceKey)
    suspend fun upsertBaseline(baseline: SavedCatalogBaselineEntity) =
        db.savedCatalogBaselineDao().upsertBaseline(baseline)
    suspend fun deleteBaselineByKey(sourceKey: String) =
        db.savedCatalogBaselineDao().deleteBaselineByKey(sourceKey)

    // Pending Upcoming Pre-Release Notifications Queue
    suspend fun getPendingUpcomingBySourceKey(sourceKey: String): List<PendingUpcomingReleaseEntity> =
        db.pendingUpcomingReleaseDao().getBySourceKey(sourceKey)
    suspend fun getDueUpcomingReleases(todayDateKey: Int): List<PendingUpcomingReleaseEntity> =
        db.pendingUpcomingReleaseDao().getDueReleases(todayDateKey)
    suspend fun upsertAllPendingUpcoming(items: List<PendingUpcomingReleaseEntity>) =
        db.pendingUpcomingReleaseDao().upsertAll(items)
    suspend fun deletePendingUpcomingById(id: String) =
        db.pendingUpcomingReleaseDao().deleteById(id)
    suspend fun deletePendingUpcomingBySourceKey(sourceKey: String) =
        db.pendingUpcomingReleaseDao().deleteBySourceKey(sourceKey)

    // Scene Downloads Queue & Offline Files
    val allDownloads: Flow<List<DownloadEntity>> = db.downloadDao().getAllDownloads()
    val activeDownloadsCount: Flow<Int> = db.downloadDao().getActiveDownloadsCount()
    suspend fun getDownloadById(id: String): DownloadEntity? = db.downloadDao().getById(id)
    suspend fun getDownloadBySceneId(sceneId: String): DownloadEntity? = db.downloadDao().getBySceneId(sceneId)
    suspend fun getMinQueuedDownloadOrder(): Long? = db.downloadDao().getMinQueuedOrder()
    suspend fun getMaxDownloadQueueOrder(): Long? = db.downloadDao().getMaxQueueOrder()
    suspend fun upsertDownload(download: DownloadEntity) = db.downloadDao().upsert(download)
    suspend fun updateDownloadStatus(id: String, status: String, statusDetail: String = "", errorMessage: String? = null) =
        db.downloadDao().updateStatus(id, status, statusDetail, errorMessage)
    suspend fun requeueDownload(id: String, queueOrder: Long, resetProgress: Boolean = false) =
        db.downloadDao().requeue(id, queueOrder, resetProgress)
    suspend fun pauseAllActiveDownloads() = db.downloadDao().pauseAllActive()
    suspend fun resumeAllPausedDownloads() = db.downloadDao().resumeAllPaused()
    suspend fun deleteDownloadById(id: String) = db.downloadDao().deleteById(id)
    suspend fun getCompletedDownloadsOnce(): List<DownloadEntity> = db.downloadDao().getCompletedOnce()
    suspend fun deleteAllCompletedDownloads() = db.downloadDao().deleteAllCompleted()
}

// Backward-compatible alias for existing components
typealias VaultRepository = GoonyRepository

