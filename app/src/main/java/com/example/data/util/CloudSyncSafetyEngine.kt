package com.example.data.util

import android.content.Context
import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.LinkEntity
import com.example.data.local.entity.SettingsEntity
import com.example.data.local.entity.StudioEntity
import com.example.network.CloudVaultProbeResult
import com.example.network.KanimeSavedItem
import com.example.network.ManhwaReadScraper
import com.example.network.ManhwaSavedItem
import com.example.network.OnlyhavenCreator
import com.example.network.OnlyhavenSavedPost
import com.example.network.SexMexScraper
import com.example.network.StashScene
import com.example.network.SupabaseCloudVaultMeta
import com.example.network.SupabaseRemoteSnapshot
import com.example.network.kstreamScraper
import com.example.util.DecodedBackupData
import com.example.util.VaultUiPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.abs

object VaultSnapshotReason {
    const val BEFORE_UPLOAD = "BEFORE_UPLOAD"
    const val BEFORE_RESTORE = "BEFORE_RESTORE"
    const val BEFORE_SMART_MERGE = "BEFORE_SMART_MERGE"
    const val CLOUD_PREVIOUS = "CLOUD_PREVIOUS"
    const val MANUAL = "MANUAL"

    fun labelFor(reason: String): String = when (reason) {
        BEFORE_UPLOAD -> "Auto before upload"
        BEFORE_RESTORE -> "Auto before restore"
        BEFORE_SMART_MERGE -> "Auto before smart merge"
        CLOUD_PREVIOUS -> "Previous cloud copy"
        MANUAL -> "Manual restore point"
        else -> "Saved snapshot"
    }
}

data class VaultSnapshotEntry(
    val id: String,
    val userId: String,
    val createdAtMs: Long,
    val reason: String,
    val source: String, // "LOCAL" or "CLOUD"
    val payloadHash: String,
    val compressedBytes: Int,
    val itemsCount: Int,
    val linksCount: Int,
    val actorsCount: Int,
    val studiosCount: Int,
    val savedScenesCount: Int,
    val historyCount: Int,
    val payload: String
)

data class SupabaseSyncConflictPrompt(
    val reason: String,
    val localItemsCount: Int,
    val localRealItemsCount: Int,
    val remoteItemsCount: Int,
    val remoteCompressedBytes: Int,
    val remoteUpdatedAtMs: Long,
    val remotePayloadHash: String,
    val isInitialRestorePending: Boolean
)

sealed class CloudUploadSafetyDecision {
    object AllowUpload : CloudUploadSafetyDecision()
    object SkipIdentical : CloudUploadSafetyDecision()
    data class PullMergeBeforeUpload(val reason: String) : CloudUploadSafetyDecision()
    data class BlockSilentWipeRisk(
        val reason: String,
        val localItemsCount: Int,
        val remoteItemsCount: Int
    ) : CloudUploadSafetyDecision()

    data class RequireUserConfirmation(val conflict: SupabaseSyncConflictPrompt) : CloudUploadSafetyDecision()
}

data class MergedVaultResult(
    val mergedData: DecodedBackupData,
    val addedFromRemoteCount: Int,
    val preservedLocalCount: Int
)

object CloudSyncSafetyEngine {

    val sampleActorIds: Set<String> by lazy {
        SampleTestDataset.sampleActors.map { it.id }.toSet()
    }

    val sampleStudioIds: Set<String> by lazy {
        SampleTestDataset.sampleStudios.map { it.id }.toSet()
    }

    val sampleSceneIds: Set<String> by lazy {
        SampleTestDataset.sampleScenes.map { it.id }.toSet()
    }

    private fun hasCustomActorEdits(actor: ActorEntity): Boolean {
        return actor.id !in sampleActorIds ||
            actor.imageUrl.isNotBlank() ||
            !actor.stashDbId.isNullOrBlank() ||
            abs(actor.imagePositionX - 50f) > 0.1f ||
            abs(actor.imagePositionY - 0f) > 0.1f ||
            abs(actor.imageZoom - 1.0f) > 0.01f ||
            !actor.instagramUrl.isNullOrBlank() ||
            !actor.twitterUrl.isNullOrBlank() ||
            !actor.onlyFansUrl.isNullOrBlank()
    }

    private fun hasCustomStudioEdits(studio: StudioEntity): Boolean {
        return studio.id !in sampleStudioIds ||
            !studio.imageUrl.isNullOrBlank() ||
            !studio.logoUrl.isNullOrBlank() ||
            !studio.stashDbId.isNullOrBlank()
    }

    /**
     * Counts user-authored or user-modified records while ignoring untouched SampleTestDataset seed rows.
     * Ensures a fresh app install reports 0 real user items even after initial sample seeding finishes.
     */
    fun computeRealUserItemsCount(
        links: List<LinkEntity>,
        actors: List<ActorEntity>,
        studios: List<StudioEntity>,
        bookmarkedIds: Set<String>,
        savedCatalogScenes: List<StashScene>,
        historyScenes: List<StashScene>,
        savedOnlyhavenCreators: List<OnlyhavenCreator> = emptyList(),
        savedOnlyhavenPosts: List<OnlyhavenSavedPost> = emptyList(),
        savedPawchiveCreators: List<OnlyhavenCreator> = emptyList(),
        savedPawchivePosts: List<OnlyhavenSavedPost> = emptyList(),
        savedKanimeItems: List<KanimeSavedItem> = emptyList(),
        customPornhubCataloguesCount: Int = 0,
        customXhamsterCataloguesCount: Int = 0,
        savedManhwaItems: List<ManhwaSavedItem> = emptyList()
    ): Int {
        val realLinks = links.count { it.id !in sampleSceneIds }
        val realActors = actors.count { hasCustomActorEdits(it) }
        val realStudios = studios.count { hasCustomStudioEdits(it) }
        val realSavedCatalogScenes = savedCatalogScenes.count { it.id.trim() !in sampleSceneIds }
        return realLinks +
            realActors +
            realStudios +
            bookmarkedIds.size +
            realSavedCatalogScenes +
            historyScenes.size +
            savedOnlyhavenCreators.size +
            savedOnlyhavenPosts.size +
            savedPawchiveCreators.size +
            savedPawchivePosts.size +
            savedKanimeItems.size +
            savedManhwaItems.size +
            customPornhubCataloguesCount +
            customXhamsterCataloguesCount
    }

    /**
     * Central Anti-Wipe & Sync Safety Gate evaluated before every Auto Sync or manual Upload.
     */
    fun evaluateUploadSafety(
        isAutoSync: Boolean,
        allowDestructiveOverwrite: Boolean,
        isHydratedForUser: Boolean,
        localTotalItemsCount: Int,
        localRealUserItemsCount: Int,
        localPayloadHash: String,
        lastSyncedCloudHash: String,
        lastKnownCloudItemsCount: Int,
        remoteMeta: SupabaseCloudVaultMeta?,
        remoteFetchSucceeded: Boolean,
        probeResult: CloudVaultProbeResult? = null
    ): CloudUploadSafetyDecision {
        if (allowDestructiveOverwrite) {
            return CloudUploadSafetyDecision.AllowUpload
        }

        if (!remoteFetchSucceeded ||
            probeResult is CloudVaultProbeResult.TransientError ||
            probeResult is CloudVaultProbeResult.AuthExpired
        ) {
            val knownRemote = maxOf(lastKnownCloudItemsCount, 0)
            val errDetail = when (probeResult) {
                is CloudVaultProbeResult.TransientError -> " (${probeResult.message})"
                is CloudVaultProbeResult.AuthExpired -> " (${probeResult.message})"
                else -> ""
            }
            return CloudUploadSafetyDecision.BlockSilentWipeRisk(
                reason = "Auto Sync paused: could not verify your cloud backup over the network$errDetail. Please check your connection and try Restore or Upload.",
                localItemsCount = localTotalItemsCount,
                remoteItemsCount = knownRemote
            )
        }

        // Genuinely empty cloud slot (no backup uploaded yet)
        if (remoteMeta == null || remoteMeta.compressedBytes <= 0 || (remoteMeta.payloadHash.isBlank() && remoteMeta.itemsCount == 0)) {
            // Never silently auto-upload a 0-custom-item fresh/empty install, or overwrite a previously known populated cloud slot
            if (isAutoSync && (localRealUserItemsCount == 0 || lastKnownCloudItemsCount > 0)) {
                return CloudUploadSafetyDecision.BlockSilentWipeRisk(
                    reason = if (lastKnownCloudItemsCount > 0) {
                        "Auto Sync paused: cloud backup previously had $lastKnownCloudItemsCount items but now appears empty. Please verify before uploading."
                    } else {
                        "Auto Sync waiting: add or customize at least one item before creating your first cloud backup."
                    },
                    localItemsCount = localTotalItemsCount,
                    remoteItemsCount = maxOf(lastKnownCloudItemsCount, 0)
                )
            }
            return CloudUploadSafetyDecision.AllowUpload
        }

        if (remoteMeta.payloadHash.isNotBlank() && remoteMeta.payloadHash == localPayloadHash) {
            return CloudUploadSafetyDecision.SkipIdentical
        }

        fun buildConflict(reason: String, initialPending: Boolean): SupabaseSyncConflictPrompt {
            return SupabaseSyncConflictPrompt(
                reason = reason,
                localItemsCount = localTotalItemsCount,
                localRealItemsCount = localRealUserItemsCount,
                remoteItemsCount = remoteMeta.itemsCount,
                remoteCompressedBytes = remoteMeta.compressedBytes,
                remoteUpdatedAtMs = remoteMeta.updatedAtEpochMs,
                remotePayloadHash = remoteMeta.payloadHash,
                isInitialRestorePending = initialPending
            )
        }

        // Gate 1: Fresh install / newly signed-in session has not yet restored or reconciled existing cloud data
        if (!isHydratedForUser) {
            return if (isAutoSync) {
                CloudUploadSafetyDecision.BlockSilentWipeRisk(
                    reason = "Auto Sync blocked until your existing cloud backup (${remoteMeta.itemsCount} items) is restored or merged.",
                    localItemsCount = localTotalItemsCount,
                    remoteItemsCount = remoteMeta.itemsCount
                )
            } else {
                CloudUploadSafetyDecision.RequireUserConfirmation(
                    buildConflict(
                        reason = "Your cloud account already contains ${remoteMeta.itemsCount} items that have not been restored to this install yet.",
                        initialPending = true
                    )
                )
            }
        }

        // Gate 2: Fresh / empty local user library attempting to overwrite a populated cloud backup
        if (localRealUserItemsCount == 0 && remoteMeta.itemsCount > 0) {
            return if (isAutoSync) {
                CloudUploadSafetyDecision.BlockSilentWipeRisk(
                    reason = "Auto Sync paused to protect ${remoteMeta.itemsCount} cloud items from being overwritten by an empty local library.",
                    localItemsCount = localTotalItemsCount,
                    remoteItemsCount = remoteMeta.itemsCount
                )
            } else {
                CloudUploadSafetyDecision.RequireUserConfirmation(
                    buildConflict(
                        reason = "This device has no custom library data yet, while your cloud backup holds ${remoteMeta.itemsCount} items.",
                        initialPending = false
                    )
                )
            }
        }

        // Gate 3: Cloud backup hash changed externally (e.g., from another device or earlier version)
        if (lastSyncedCloudHash.isNotBlank() && remoteMeta.payloadHash.isNotBlank() && remoteMeta.payloadHash != lastSyncedCloudHash) {
            return if (isAutoSync) {
                CloudUploadSafetyDecision.PullMergeBeforeUpload(
                    reason = "Cloud backup has unmerged changes from another device or session — smart merging first."
                )
            } else {
                CloudUploadSafetyDecision.RequireUserConfirmation(
                    buildConflict(
                        reason = "Your cloud backup (${remoteMeta.itemsCount} items) has newer or unmerged changes compared to this device ($localTotalItemsCount items).",
                        initialPending = false
                    )
                )
            }
        }

        // Gate 4: Sudden sharp drop in item count (> 40% drop when cloud had >= 5 items)
        val sharpDropThreshold = (remoteMeta.itemsCount * 0.60).toInt()
        if (remoteMeta.itemsCount >= 5 && localTotalItemsCount < sharpDropThreshold) {
            return if (isAutoSync) {
                CloudUploadSafetyDecision.BlockSilentWipeRisk(
                    reason = "Auto Sync paused: local items ($localTotalItemsCount) dropped sharply below cloud backup (${remoteMeta.itemsCount} items).",
                    localItemsCount = localTotalItemsCount,
                    remoteItemsCount = remoteMeta.itemsCount
                )
            } else {
                CloudUploadSafetyDecision.RequireUserConfirmation(
                    buildConflict(
                        reason = "This device currently has $localTotalItemsCount items, significantly fewer than your cloud backup (${remoteMeta.itemsCount} items).",
                        initialPending = false
                    )
                )
            }
        }

        // Gate 5: Manual upload safety prompt whenever cloud has strictly more items than local
        if (!isAutoSync && remoteMeta.itemsCount > localTotalItemsCount) {
            return CloudUploadSafetyDecision.RequireUserConfirmation(
                buildConflict(
                    reason = "Cloud backup contains ${remoteMeta.itemsCount} items while this device has $localTotalItemsCount items.",
                    initialPending = false
                )
            )
        }

        return CloudUploadSafetyDecision.AllowUpload
    }

    /**
     * Performs a non-destructive smart union merge between the local vault and a remote/snapshot backup.
     * Preserves all items from both sides and keeps richer metadata (custom Adjust Photo framing, streams, URLs).
     */
    fun smartMergeBackup(
        local: DecodedBackupData,
        remote: DecodedBackupData,
        preferCloudSettingsWhenLocalUnchanged: Boolean,
        maxHistoryCount: Int = 500,
        stripUntouchedSampleDataWhenRemoteHasRealData: Boolean = false
    ): MergedVaultResult {
        var addedFromRemote = 0
        var preservedLocal = 0

        val remoteHasRealData = computeRealUserItemsCount(
            links = remote.links,
            actors = remote.actors,
            studios = remote.studios,
            bookmarkedIds = remote.bookmarkedIds,
            savedCatalogScenes = remote.savedCatalogScenes,
            historyScenes = remote.historyScenes,
            savedOnlyhavenCreators = remote.savedOnlyhavenCreators,
            savedOnlyhavenPosts = remote.savedOnlyhavenPosts,
            savedPawchiveCreators = remote.savedPawchiveCreators,
            savedPawchivePosts = remote.savedPawchivePosts,
            savedKanimeItems = remote.savedKanimeItems,
            customPornhubCataloguesCount = remote.uiPrefs?.customPornhubCatalogues?.size ?: 0,
            customXhamsterCataloguesCount = remote.uiPrefs?.customXhamsterCatalogues?.size ?: 0,
            savedManhwaItems = remote.savedManhwaItems
        ) > 0
        val stripLocalUntouchedSamples = stripUntouchedSampleDataWhenRemoteHasRealData && remoteHasRealData

        val effectiveLocalActors = if (stripLocalUntouchedSamples) {
            local.actors.filter { hasCustomActorEdits(it) }
        } else {
            local.actors
        }
        val effectiveLocalStudios = if (stripLocalUntouchedSamples) {
            local.studios.filter { hasCustomStudioEdits(it) }
        } else {
            local.studios
        }
        val effectiveLocalLinks = if (stripLocalUntouchedSamples) {
            local.links.filter { it.id !in sampleSceneIds }
        } else {
            local.links
        }
        val effectiveLocalSavedScenes = if (stripLocalUntouchedSamples) {
            local.savedCatalogScenes.filter { it.id.trim() !in sampleSceneIds }
        } else {
            local.savedCatalogScenes
        }

        // 1. Merge Actors (match by id, fallback stashDbId or normalized name; isolate SexMex from StashDB)
        val mergedActors = LinkedHashMap<String, ActorEntity>()
        val actorKeyByStashId = HashMap<String, String>()
        val actorKeyByScopedName = HashMap<String, String>()

        fun actorNameScopeKey(actor: ActorEntity): String {
            val rawStashId = actor.stashDbId?.trim().orEmpty()
            val isSexMex = SexMexScraper.isSexMexActorId(rawStashId) ||
                rawStashId.startsWith("sexmex:", ignoreCase = true) ||
                actor.name.trim().endsWith(SexMexScraper.SEXMEX_CATALOG_NAME_SUFFIX, ignoreCase = true)
            val prefix = if (isSexMex) "sexmex:" else "std:"
            return prefix + actor.name.trim().lowercase()
        }

        fun registerActorKey(key: String, actor: ActorEntity) {
            actor.stashDbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let {
                actorKeyByStashId[it] = key
            }
            actor.name.trim().takeIf { it.isNotEmpty() }?.let {
                actorKeyByScopedName.putIfAbsent(actorNameScopeKey(actor), key)
            }
        }

        for (a in effectiveLocalActors) {
            mergedActors[a.id] = a
            registerActorKey(a.id, a)
        }

        val actorIdRemap = HashMap<String, String>()
        for (r in remote.actors) {
            val scopedNameKey = actorNameScopeKey(r)
            val matchedKey = when {
                mergedActors.containsKey(r.id) -> r.id
                !r.stashDbId.isNullOrBlank() && actorKeyByStashId.containsKey(r.stashDbId.trim().lowercase()) ->
                    actorKeyByStashId[r.stashDbId.trim().lowercase()]!!
                actorKeyByScopedName.containsKey(scopedNameKey) ->
                    actorKeyByScopedName[scopedNameKey]!!
                else -> null
            }

            if (matchedKey == null) {
                mergedActors[r.id] = r
                registerActorKey(r.id, r)
                addedFromRemote++
            } else {
                if (matchedKey != r.id) {
                    actorIdRemap[r.id] = matchedKey
                }
                val existing = mergedActors[matchedKey]!!
                val mergedActor = mergeActorEntity(
                    localActor = existing,
                    remoteActor = r,
                    preferRemoteCustomizations = preferCloudSettingsWhenLocalUnchanged || !hasCustomActorEdits(existing)
                )
                mergedActors[matchedKey] = mergedActor
                registerActorKey(matchedKey, mergedActor)
                preservedLocal++
            }
        }

        // 2. Merge Studios (match by id, fallback stashDbId or normalized name)
        val mergedStudios = LinkedHashMap<String, StudioEntity>()
        val studioKeyByStashId = HashMap<String, String>()
        val studioKeyByName = HashMap<String, String>()

        fun registerStudioKey(key: String, studio: StudioEntity) {
            studio.stashDbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let {
                studioKeyByStashId[it] = key
            }
            studio.name.trim().lowercase().takeIf { it.isNotEmpty() }?.let {
                studioKeyByName.putIfAbsent(it, key)
            }
        }

        for (s in effectiveLocalStudios) {
            mergedStudios[s.id] = s
            registerStudioKey(s.id, s)
        }

        val studioIdRemap = HashMap<String, String>()
        for (r in remote.studios) {
            val matchedKey = when {
                mergedStudios.containsKey(r.id) -> r.id
                !r.stashDbId.isNullOrBlank() && studioKeyByStashId.containsKey(r.stashDbId.trim().lowercase()) ->
                    studioKeyByStashId[r.stashDbId.trim().lowercase()]!!
                studioKeyByName.containsKey(r.name.trim().lowercase()) ->
                    studioKeyByName[r.name.trim().lowercase()]!!
                else -> null
            }

            if (matchedKey == null) {
                mergedStudios[r.id] = r
                registerStudioKey(r.id, r)
                addedFromRemote++
            } else {
                if (matchedKey != r.id) {
                    studioIdRemap[r.id] = matchedKey
                }
                val existing = mergedStudios[matchedKey]!!
                val mergedCreatedAt = when {
                    existing.createdAt > 0L && r.createdAt > 0L -> minOf(existing.createdAt, r.createdAt)
                    r.createdAt > 0L -> r.createdAt
                    else -> existing.createdAt
                }
                val mergedStudio = existing.copy(
                    stashDbId = existing.stashDbId?.takeIf { it.isNotBlank() } ?: r.stashDbId,
                    logoUrl = if (preferCloudSettingsWhenLocalUnchanged && !r.logoUrl.isNullOrBlank()) r.logoUrl else (existing.logoUrl?.takeIf { it.isNotBlank() } ?: r.logoUrl),
                    logoBgColor = existing.logoBgColor?.takeIf { it.isNotBlank() } ?: r.logoBgColor,
                    imageUrl = if (preferCloudSettingsWhenLocalUnchanged && !r.imageUrl.isNullOrBlank()) r.imageUrl else (existing.imageUrl?.takeIf { it.isNotBlank() } ?: r.imageUrl),
                    originalImageUrl = existing.originalImageUrl?.takeIf { it.isNotBlank() } ?: r.originalImageUrl,
                    isJavStash = existing.isJavStash || r.isJavStash,
                    createdAt = mergedCreatedAt
                )
                mergedStudios[matchedKey] = mergedStudio
                registerStudioKey(matchedKey, mergedStudio)
                preservedLocal++
            }
        }

        // 3. Merge Links (match by id, fallback non-blank stashDbId)
        val mergedLinks = LinkedHashMap<String, LinkEntity>()
        val linkKeyByStashId = HashMap<String, String>()

        fun registerLinkKey(key: String, link: LinkEntity) {
            link.stashDbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let {
                linkKeyByStashId[it] = key
            }
        }

        for (l in effectiveLocalLinks) {
            mergedLinks[l.id] = l
            registerLinkKey(l.id, l)
        }

        val linkIdRemap = HashMap<String, String>()
        for (rawRemote in remote.links) {
            val remappedActorIds = rawRemote.actorIds.map { actorIdRemap[it] ?: it }.distinct()
            val remappedStudioIds = rawRemote.studioIds.map { studioIdRemap[it] ?: it }.distinct()
            val r = rawRemote.copy(actorIds = remappedActorIds, studioIds = remappedStudioIds)

            val matchedKey = when {
                mergedLinks.containsKey(r.id) -> r.id
                !r.stashDbId.isNullOrBlank() && linkKeyByStashId.containsKey(r.stashDbId.trim().lowercase()) ->
                    linkKeyByStashId[r.stashDbId.trim().lowercase()]!!
                else -> null
            }

            if (matchedKey == null) {
                mergedLinks[r.id] = r
                registerLinkKey(r.id, r)
                addedFromRemote++
            } else {
                if (matchedKey != r.id) {
                    linkIdRemap[r.id] = matchedKey
                }
                val existing = mergedLinks[matchedKey]!!
                mergedLinks[matchedKey] = mergeLinkEntity(existing, r)
                preservedLocal++
            }
        }

        // 4. Merge Bookmarks (remap if link id coalesced)
        val remappedRemoteBookmarks = remote.bookmarkedIds.map { linkIdRemap[it] ?: it }.toSet()
        val mergedBookmarks = local.bookmarkedIds + remappedRemoteBookmarks
        addedFromRemote += (remappedRemoteBookmarks - local.bookmarkedIds).size

        // 5. Merge Saved Catalog Scenes (union preserving order, enriching sparse fields)
        val savedByLowerId = LinkedHashMap<String, StashScene>()
        for (sc in effectiveLocalSavedScenes) {
            savedByLowerId[sc.id.trim().lowercase()] = sc
        }
        for (sc in remote.savedCatalogScenes) {
            val key = sc.id.trim().lowercase()
            val existing = savedByLowerId[key]
            if (existing == null) {
                savedByLowerId[key] = sc
                addedFromRemote++
            } else {
                savedByLowerId[key] = mergeStashScene(existing, sc)
            }
        }

        // 6. Merge Saved Onlyhaven & Pawchive Creators (strictly partitioned)
        val creatorsByKey = LinkedHashMap<String, OnlyhavenCreator>()
        val pawchiveCreatorsByKey = LinkedHashMap<String, OnlyhavenCreator>()
        fun creatorKey(c: OnlyhavenCreator): String =
            "${c.service.trim().lowercase()}_${c.id.trim().lowercase()}"

        fun mergeCreatorEntry(existing: OnlyhavenCreator, incoming: OnlyhavenCreator): OnlyhavenCreator =
            existing.copy(
                displayName = existing.displayName.ifBlank { incoming.displayName },
                profileUrl = existing.profileUrl.ifBlank { incoming.profileUrl },
                avatarUrl = existing.avatarUrl.ifBlank { incoming.avatarUrl },
                headerUrl = existing.headerUrl.ifBlank { incoming.headerUrl },
                postCount = maxOf(existing.postCount, incoming.postCount),
                videoCount = maxOf(existing.videoCount, incoming.videoCount),
                imageCount = maxOf(existing.imageCount, incoming.imageCount),
                savedAt = minOf(
                    existing.savedAt.takeIf { it > 0L } ?: incoming.savedAt,
                    incoming.savedAt.takeIf { it > 0L } ?: existing.savedAt
                )
            )

        for (c in local.savedOnlyhavenCreators) {
            val targetMap = if (com.example.network.PawchiveScraper.isPawchiveCreator(c)) pawchiveCreatorsByKey else creatorsByKey
            targetMap[creatorKey(c)] = c
        }
        for (c in local.savedPawchiveCreators) {
            pawchiveCreatorsByKey[creatorKey(c)] = c
        }
        for (c in remote.savedOnlyhavenCreators) {
            val key = creatorKey(c)
            val targetMap = if (com.example.network.PawchiveScraper.isPawchiveCreator(c)) pawchiveCreatorsByKey else creatorsByKey
            val existing = targetMap[key]
            if (existing == null) {
                targetMap[key] = c
                addedFromRemote++
            } else {
                targetMap[key] = mergeCreatorEntry(existing, c)
            }
        }
        for (c in remote.savedPawchiveCreators) {
            val key = creatorKey(c)
            val existing = pawchiveCreatorsByKey[key]
            if (existing == null) {
                pawchiveCreatorsByKey[key] = c
                addedFromRemote++
            } else {
                pawchiveCreatorsByKey[key] = mergeCreatorEntry(existing, c)
            }
        }

        // 6c. Merge Saved Onlyhaven & Pawchive Posts (strictly partitioned)
        val postsByKey = LinkedHashMap<String, OnlyhavenSavedPost>()
        val pawchivePostsByKey = LinkedHashMap<String, OnlyhavenSavedPost>()
        fun postKey(p: OnlyhavenSavedPost): String {
            val pid = p.mediaItem.postId.ifBlank { p.mediaItem.id.ifBlank { p.id } }
            return "${p.creatorService.trim().lowercase()}_${pid.trim().lowercase()}"
        }

        fun mergePostEntry(existing: OnlyhavenSavedPost, incoming: OnlyhavenSavedPost): OnlyhavenSavedPost =
            existing.copy(
                creatorAvatarUrl = existing.creatorAvatarUrl.ifBlank { incoming.creatorAvatarUrl },
                creatorDisplayName = existing.creatorDisplayName.ifBlank { incoming.creatorDisplayName },
                savedAt = minOf(
                    existing.savedAt.takeIf { it > 0L } ?: incoming.savedAt,
                    incoming.savedAt.takeIf { it > 0L } ?: existing.savedAt
                )
            )

        for (p in local.savedOnlyhavenPosts) {
            val targetMap = if (com.example.network.PawchiveScraper.isPawchiveSavedPost(p)) pawchivePostsByKey else postsByKey
            targetMap[postKey(p)] = p
        }
        for (p in local.savedPawchivePosts) {
            pawchivePostsByKey[postKey(p)] = p
        }
        for (p in remote.savedOnlyhavenPosts) {
            val key = postKey(p)
            val targetMap = if (com.example.network.PawchiveScraper.isPawchiveSavedPost(p)) pawchivePostsByKey else postsByKey
            val existing = targetMap[key]
            if (existing == null) {
                targetMap[key] = p
                addedFromRemote++
            } else {
                targetMap[key] = mergePostEntry(existing, p)
            }
        }
        for (p in remote.savedPawchivePosts) {
            val key = postKey(p)
            val existing = pawchivePostsByKey[key]
            if (existing == null) {
                pawchivePostsByKey[key] = p
                addedFromRemote++
            } else {
                pawchivePostsByKey[key] = mergePostEntry(existing, p)
            }
        }

        // 7. Merge Watch History (most recent first, deduplicated)
        val historyByLowerId = LinkedHashMap<String, StashScene>()
        for (h in local.historyScenes) {
            historyByLowerId[h.id.trim().lowercase()] = h
        }
        for (h in remote.historyScenes) {
            val key = h.id.trim().lowercase()
            val existing = historyByLowerId[key]
            if (existing == null) {
                historyByLowerId[key] = h
                addedFromRemote++
            } else {
                historyByLowerId[key] = mergeStashScene(existing, h)
            }
        }
        val mergedHistory = historyByLowerId.values.toList().take(maxHistoryCount)

        // 7b. Merge Saved Kanime Titles (union preserving richer fields; Kanime History is strictly device-local)
        val kanimeByKey = LinkedHashMap<String, KanimeSavedItem>()
        fun kanimeKey(k: KanimeSavedItem): String =
            kstreamScraper.normalizeSeriesKey(k.id, k.title, k.episodeUrl)

        for (k in local.savedKanimeItems) {
            kanimeByKey[kanimeKey(k)] = k
        }
        for (k in remote.savedKanimeItems) {
            val key = kanimeKey(k)
            val existing = kanimeByKey[key]
            if (existing == null) {
                kanimeByKey[key] = k
                addedFromRemote++
            } else {
                kanimeByKey[key] = existing.copy(
                    title = existing.title.ifBlank { k.title },
                    posterUrl = existing.posterUrl.ifBlank { k.posterUrl },
                    episodeUrl = existing.episodeUrl.ifBlank { k.episodeUrl },
                    savedAt = minOf(
                        existing.savedAt.takeIf { it > 0L } ?: k.savedAt,
                        k.savedAt.takeIf { it > 0L } ?: existing.savedAt
                    )
                )
            }
        }

        // 7c. Merge Saved Manhwa Titles (union preserving richer fields)
        val manhwaByKey = LinkedHashMap<String, ManhwaSavedItem>()
        fun manhwaKey(m: ManhwaSavedItem): String =
            ManhwaReadScraper.normalizeSeriesKey(m.id, m.title, m.seriesUrl)

        for (m in local.savedManhwaItems) {
            manhwaByKey[manhwaKey(m)] = m
        }
        for (m in remote.savedManhwaItems) {
            val key = manhwaKey(m)
            val existing = manhwaByKey[key]
            if (existing == null) {
                manhwaByKey[key] = m
                addedFromRemote++
            } else {
                manhwaByKey[key] = existing.copy(
                    title = existing.title.ifBlank { m.title },
                    posterUrl = existing.posterUrl.ifBlank { m.posterUrl },
                    seriesUrl = existing.seriesUrl.ifBlank { m.seriesUrl },
                    latestChapter = existing.latestChapter.ifBlank { m.latestChapter },
                    rating = existing.rating.ifBlank { m.rating },
                    savedAt = minOf(
                        existing.savedAt.takeIf { it > 0L } ?: m.savedAt,
                        m.savedAt.takeIf { it > 0L } ?: existing.savedAt
                    )
                )
            }
        }

        // 8. Merge Settings non-destructively
        val mergedSettings = mergeSettings(
            localSettings = local.settings,
            remoteSettings = remote.settings,
            preferCloudSettings = preferCloudSettingsWhenLocalUnchanged
        )

        // 9. Merge UI & Sort Preferences non-destructively
        val mergedUiPrefs = mergeUiPrefs(
            localUi = local.uiPrefs,
            remoteUi = remote.uiPrefs,
            preferCloudSettings = preferCloudSettingsWhenLocalUnchanged
        )

        return MergedVaultResult(
            mergedData = DecodedBackupData(
                links = mergedLinks.values.toList(),
                actors = mergedActors.values.toList(),
                studios = mergedStudios.values.toList(),
                bookmarkedIds = mergedBookmarks,
                savedCatalogScenes = savedByLowerId.values.toList(),
                historyScenes = mergedHistory,
                savedOnlyhavenCreators = creatorsByKey.values.toList(),
                savedOnlyhavenPosts = postsByKey.values.toList(),
                savedPawchiveCreators = pawchiveCreatorsByKey.values.toList(),
                savedPawchivePosts = pawchivePostsByKey.values.toList(),
                savedKanimeItems = kanimeByKey.values.toList(),
                savedManhwaItems = manhwaByKey.values.toList(),
                settings = mergedSettings,
                uiPrefs = mergedUiPrefs
            ),
            addedFromRemoteCount = addedFromRemote,
            preservedLocalCount = preservedLocal
        )
    }

    private fun isDefaultActorFraming(actor: ActorEntity): Boolean {
        return abs(actor.imagePositionX - 50f) <= 0.1f &&
            abs(actor.imagePositionY - 0f) <= 0.1f &&
            abs(actor.imageZoom - 1.0f) <= 0.01f
    }

    private fun mergeActorEntity(
        localActor: ActorEntity,
        remoteActor: ActorEntity,
        preferRemoteCustomizations: Boolean
    ): ActorEntity {
        val localHasImg = localActor.imageUrl.isNotBlank()
        val remoteHasImg = remoteActor.imageUrl.isNotBlank()
        val localCustomFraming = !isDefaultActorFraming(localActor)
        val remoteCustomFraming = !isDefaultActorFraming(remoteActor)

        val useRemoteVisual = when {
            !localHasImg && remoteHasImg -> true
            localHasImg && !remoteHasImg -> false
            !localCustomFraming && remoteCustomFraming -> true
            localCustomFraming && !remoteCustomFraming -> false
            else -> preferRemoteCustomizations
        }

        val chosenImageUrl = if (useRemoteVisual) {
            remoteActor.imageUrl.ifBlank { localActor.imageUrl }
        } else {
            localActor.imageUrl.ifBlank { remoteActor.imageUrl }
        }
        val chosenOriginalUrl = if (useRemoteVisual) {
            remoteActor.originalImageUrl?.takeIf { it.isNotBlank() } ?: localActor.originalImageUrl
        } else {
            localActor.originalImageUrl?.takeIf { it.isNotBlank() } ?: remoteActor.originalImageUrl
        }
        val framingSource = if (useRemoteVisual) remoteActor else localActor
        val mergedCreatedAt = when {
            localActor.createdAt > 0L && remoteActor.createdAt > 0L -> minOf(localActor.createdAt, remoteActor.createdAt)
            remoteActor.createdAt > 0L -> remoteActor.createdAt
            else -> localActor.createdAt
        }

        return localActor.copy(
            stashDbId = localActor.stashDbId?.takeIf { it.isNotBlank() } ?: remoteActor.stashDbId,
            imageUrl = chosenImageUrl,
            originalImageUrl = chosenOriginalUrl,
            imagePositionX = framingSource.imagePositionX,
            imagePositionY = framingSource.imagePositionY,
            imageZoom = framingSource.imageZoom,
            instagramUrl = localActor.instagramUrl?.takeIf { it.isNotBlank() } ?: remoteActor.instagramUrl,
            twitterUrl = localActor.twitterUrl?.takeIf { it.isNotBlank() } ?: remoteActor.twitterUrl,
            onlyFansUrl = localActor.onlyFansUrl?.takeIf { it.isNotBlank() } ?: remoteActor.onlyFansUrl,
            isJavStash = localActor.isJavStash || remoteActor.isJavStash,
            createdAt = mergedCreatedAt
        )
    }

    private fun mergeLinkEntity(local: LinkEntity, remote: LinkEntity): LinkEntity {
        return local.copy(
            stashDbId = local.stashDbId?.takeIf { it.isNotBlank() } ?: remote.stashDbId,
            title = local.title.ifBlank { remote.title },
            urlHD = local.urlHD?.takeIf { it.isNotBlank() } ?: remote.urlHD,
            url4K = local.url4K?.takeIf { it.isNotBlank() } ?: remote.url4K,
            urlVR = local.urlVR?.takeIf { it.isNotBlank() } ?: remote.urlVR,
            magnet = local.magnet?.takeIf { it.isNotBlank() } ?: remote.magnet,
            magnet4K = local.magnet4K?.takeIf { it.isNotBlank() } ?: remote.magnet4K,
            magnetVR = local.magnetVR?.takeIf { it.isNotBlank() } ?: remote.magnetVR,
            torrentUrlHD = local.torrentUrlHD?.takeIf { it.isNotBlank() } ?: remote.torrentUrlHD,
            torrentUrl4K = local.torrentUrl4K?.takeIf { it.isNotBlank() } ?: remote.torrentUrl4K,
            torrentUrlVR = local.torrentUrlVR?.takeIf { it.isNotBlank() } ?: remote.torrentUrlVR,
            torrentSiteName = local.torrentSiteName?.takeIf { it.isNotBlank() } ?: remote.torrentSiteName,
            coverImage = local.coverImage.ifBlank { remote.coverImage },
            galleryUrls = (local.galleryUrls + remote.galleryUrls).distinct(),
            originalGalleryUrls = (local.originalGalleryUrls + remote.originalGalleryUrls).distinct(),
            galleryScraperUrl = local.galleryScraperUrl?.takeIf { it.isNotBlank() } ?: remote.galleryScraperUrl,
            actorIds = (local.actorIds + remote.actorIds).distinct(),
            studioIds = (local.studioIds + remote.studioIds).distinct(),
            assignedDate = local.assignedDate ?: remote.assignedDate,
            createdAt = minOf(local.createdAt, remote.createdAt)
        )
    }

    private fun mergeStashScene(local: StashScene, remote: StashScene): StashScene {
        val mergedFemale = if (local.femalePerformers.size >= remote.femalePerformers.size) {
            local.femalePerformers
        } else {
            remote.femalePerformers
        }
        val mergedAll = if (local.allPerformers.size >= remote.allPerformers.size) {
            local.allPerformers
        } else {
            remote.allPerformers
        }
        return local.copy(
            title = local.title.ifBlank { remote.title },
            rawTitle = local.rawTitle?.takeIf { it.isNotBlank() } ?: remote.rawTitle,
            code = local.code?.takeIf { it.isNotBlank() } ?: remote.code,
            details = local.details?.takeIf { it.isNotBlank() } ?: remote.details,
            date = local.date?.takeIf { it.isNotBlank() } ?: remote.date,
            studioId = local.studioId?.takeIf { it.isNotBlank() } ?: remote.studioId,
            studioName = local.studioName?.takeIf { it.isNotBlank() } ?: remote.studioName,
            studioLogo = local.studioLogo?.takeIf { it.isNotBlank() } ?: remote.studioLogo,
            parentStudioId = local.parentStudioId?.takeIf { it.isNotBlank() } ?: remote.parentStudioId,
            parentStudioName = local.parentStudioName?.takeIf { it.isNotBlank() } ?: remote.parentStudioName,
            coverUrl = local.coverUrl?.takeIf { it.isNotBlank() } ?: remote.coverUrl,
            femalePerformers = mergedFemale,
            allPerformers = mergedAll,
            durationSeconds = local.durationSeconds ?: remote.durationSeconds,
            director = local.director?.takeIf { it.isNotBlank() } ?: remote.director,
            studioUrl = local.studioUrl?.takeIf { it.isNotBlank() } ?: remote.studioUrl,
            sceneUrls = local.sceneUrls.ifEmpty { remote.sceneUrls },
            tagNames = (local.tagNames + remote.tagNames).distinct(),
            isJavStash = local.isJavStash || remote.isJavStash
        )
    }

    private fun mergeJsonObjectStrings(primaryJson: String, secondaryJson: String): String {
        val pClean = primaryJson.trim()
        val sClean = secondaryJson.trim()
        val pEmpty = pClean.isEmpty() || pClean == "{}"
        val sEmpty = sClean.isEmpty() || sClean == "{}"
        if (pEmpty && sEmpty) return "{}"
        if (pEmpty) return sClean
        if (sEmpty) return pClean
        return runCatching {
            val merged = JSONObject(sClean)
            val primaryObj = JSONObject(pClean)
            val keys = primaryObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                merged.put(k, primaryObj.get(k))
            }
            merged.toString()
        }.getOrDefault(pClean)
    }

    private fun mergeSettings(
        localSettings: SettingsEntity?,
        remoteSettings: SettingsEntity?,
        preferCloudSettings: Boolean
    ): SettingsEntity? {
        if (remoteSettings == null) return localSettings
        val local = localSettings ?: SettingsEntity()
        val primary = if (preferCloudSettings) remoteSettings else local
        val secondary = if (preferCloudSettings) local else remoteSettings

        val mergedCatalogOrder = if (primary.catalogOrder.isNotEmpty()) {
            (primary.catalogOrder + secondary.catalogOrder).distinct()
        } else {
            secondary.catalogOrder
        }
        val mergedDisabledCatalogs = if (primary.disabledCatalogIds.isNotEmpty()) {
            primary.disabledCatalogIds
        } else if (preferCloudSettings) {
            primary.disabledCatalogIds
        } else {
            secondary.disabledCatalogIds
        }

        return primary.copy(
            id = 1,
            // Passcode remains strictly device-local
            isPasscodeEnabled = local.isPasscodeEnabled,
            passcodeHash = local.passcodeHash,
            // Preserve catalog ordering, disabled catalogs, studio logos & card depth configs cleanly
            catalogOrder = mergedCatalogOrder,
            disabledCatalogIds = mergedDisabledCatalogs,
            studioLogoConfigsJson = mergeJsonObjectStrings(primary.studioLogoConfigsJson, secondary.studioLogoConfigsJson),
            customCatalogNamesJson = mergeJsonObjectStrings(primary.customCatalogNamesJson, secondary.customCatalogNamesJson),
            cardDepthConfigJson = mergeJsonObjectStrings(primary.cardDepthConfigJson, secondary.cardDepthConfigJson),
            // Preserve blocked studios union so filters never silently disappear
            blockedStudioNames = (primary.blockedStudioNames + secondary.blockedStudioNames).distinct(),
            blockedStudioIds = (primary.blockedStudioIds + secondary.blockedStudioIds).distinct(),
            // Never overwrite populated API keys with empty strings
            realDebridApiKey = primary.realDebridApiKey.ifBlank { secondary.realDebridApiKey },
            torboxApiKey = primary.torboxApiKey.ifBlank { secondary.torboxApiKey },
            stashDbApiKey = primary.stashDbApiKey.ifBlank { secondary.stashDbApiKey },
            javstashApiKey = primary.javstashApiKey.ifBlank { secondary.javstashApiKey },
            geminiApiKey = primary.geminiApiKey.ifBlank { secondary.geminiApiKey },
            defaultKeysSeeded = true
        )
    }

    private fun mergeUiPrefs(
        localUi: VaultUiPreferences?,
        remoteUi: VaultUiPreferences?,
        preferCloudSettings: Boolean
    ): VaultUiPreferences? {
        if (remoteUi == null) return localUi
        if (localUi == null) return remoteUi
        val def = VaultUiPreferences()
        val primary = if (preferCloudSettings) remoteUi else localUi
        val secondary = if (preferCloudSettings) localUi else remoteUi

        fun pickStr(p: String, s: String, defaultVal: String): String {
            return if (p != defaultVal && p.isNotBlank()) p else if (s != defaultVal && s.isNotBlank()) s else defaultVal
        }

        val mergedPerEntity = LinkedHashMap<String, String>()
        mergedPerEntity.putAll(secondary.perEntitySceneSortModes)
        mergedPerEntity.putAll(primary.perEntitySceneSortModes)

        val mergedPhCatalogues = LinkedHashMap<String, com.example.network.CustomPornhubCatalogue>()
        for (cat in (primary.customPornhubCatalogues + secondary.customPornhubCatalogues)) {
            val key = cat.id.trim().lowercase()
            if (key.isEmpty()) continue
            val existing = mergedPhCatalogues[key]
            mergedPhCatalogues[key] = if (existing == null) {
                cat
            } else {
                existing.copy(
                    profileUrl = existing.profileUrl.ifBlank { cat.profileUrl },
                    avatarUrl = existing.avatarUrl.ifBlank { cat.avatarUrl },
                    badgeType = existing.badgeType.ifBlank { cat.badgeType },
                    addedAt = minOf(
                        existing.addedAt.takeIf { it > 0L } ?: Long.MAX_VALUE,
                        cat.addedAt.takeIf { it > 0L } ?: Long.MAX_VALUE
                    ).let { if (it == Long.MAX_VALUE) System.currentTimeMillis() else it }
                )
            }
        }

        val mergedXhCatalogues = LinkedHashMap<String, com.example.network.CustomXhamsterCatalogue>()
        for (cat in (primary.customXhamsterCatalogues + secondary.customXhamsterCatalogues)) {
            val key = cat.id.trim().lowercase()
            if (key.isEmpty()) continue
            val existing = mergedXhCatalogues[key]
            mergedXhCatalogues[key] = if (existing == null) {
                cat
            } else {
                existing.copy(
                    profileUrl = existing.profileUrl.ifBlank { cat.profileUrl },
                    avatarUrl = existing.avatarUrl.ifBlank { cat.avatarUrl },
                    badgeType = existing.badgeType.ifBlank { cat.badgeType },
                    addedAt = minOf(
                        existing.addedAt.takeIf { it > 0L } ?: Long.MAX_VALUE,
                        cat.addedAt.takeIf { it > 0L } ?: Long.MAX_VALUE
                    ).let { if (it == Long.MAX_VALUE) System.currentTimeMillis() else it }
                )
            }
        }

        val mergedPhProfileSorts = LinkedHashMap<String, String>()
        mergedPhProfileSorts.putAll(secondary.perPornhubProfileSortModes)
        mergedPhProfileSorts.putAll(primary.perPornhubProfileSortModes)

        val mergedXhProfileSorts = LinkedHashMap<String, String>()
        mergedXhProfileSorts.putAll(secondary.perXhamsterProfileSortModes)
        mergedXhProfileSorts.putAll(primary.perXhamsterProfileSortModes)

        val mergedXhProfileQualities = LinkedHashMap<String, String>()
        mergedXhProfileQualities.putAll(secondary.perXhamsterProfileQualityFilters)
        mergedXhProfileQualities.putAll(primary.perXhamsterProfileQualityFilters)

        val mergedDeletedCatalogs = (primary.deletedCatalogIds + secondary.deletedCatalogIds)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

        return VaultUiPreferences(
            javHideCompilations = if (primary.javHideCompilations != def.javHideCompilations) primary.javHideCompilations else secondary.javHideCompilations,
            javHideVr = if (primary.javHideVr != def.javHideVr) primary.javHideVr else secondary.javHideVr,
            actorManagementSort = pickStr(primary.actorManagementSort, secondary.actorManagementSort, def.actorManagementSort),
            actorManagementJavOnly = if (primary.actorManagementJavOnly != def.actorManagementJavOnly) primary.actorManagementJavOnly else secondary.actorManagementJavOnly,
            studioManagementSort = pickStr(primary.studioManagementSort, secondary.studioManagementSort, def.studioManagementSort),
            actorSceneSortMode = pickStr(primary.actorSceneSortMode, secondary.actorSceneSortMode, def.actorSceneSortMode),
            studioSceneSortMode = pickStr(primary.studioSceneSortMode, secondary.studioSceneSortMode, def.studioSceneSortMode),
            perEntitySceneSortModes = mergedPerEntity,
            vaultSortMode = pickStr(primary.vaultSortMode, secondary.vaultSortMode, def.vaultSortMode),
            bookmarksSortMode = pickStr(primary.bookmarksSortMode, secondary.bookmarksSortMode, def.bookmarksSortMode),
            savedCreatorsSortOption = pickStr(primary.savedCreatorsSortOption, secondary.savedCreatorsSortOption, def.savedCreatorsSortOption),
            pawchiveSavedSortOption = pickStr(primary.pawchiveSavedSortOption, secondary.pawchiveSavedSortOption, def.pawchiveSavedSortOption),
            kanimeSavedSortOption = pickStr(primary.kanimeSavedSortOption, secondary.kanimeSavedSortOption, def.kanimeSavedSortOption),
            manhwaSavedSortOption = pickStr(primary.manhwaSavedSortOption, secondary.manhwaSavedSortOption, def.manhwaSavedSortOption),
            customPornhubCatalogues = mergedPhCatalogues.values.toList(),
            customXhamsterCatalogues = mergedXhCatalogues.values.toList(),
            deletedCatalogIds = mergedDeletedCatalogs,
            perPornhubProfileSortModes = mergedPhProfileSorts,
            perXhamsterProfileSortModes = mergedXhProfileSorts,
            perXhamsterProfileQualityFilters = mergedXhProfileQualities
        )
    }
}

/**
 * Persistent Rolling Snapshot Ring Buffer stored safely in app filesDir.
 * Retains up to 8 compressed backup restore points so accidental overwrites or restores remain 100% reversible.
 */
object VaultSnapshotStore {
    private const val LEGACY_FILE_NAME = "vault_snapshots_v1.json"
    private const val FILE_NAME_GZ = "vault_snapshots_v1.json.gz"
    private const val MAX_SNAPSHOTS = 8
    private val ioLock = Any()

    private fun dedupeKey(entry: VaultSnapshotEntry): String {
        return if (entry.payloadHash.isNotBlank()) {
            "${entry.payloadHash}_${entry.userId}"
        } else {
            entry.id
        }
    }

    fun saveSnapshot(
        context: Context,
        userId: String,
        reason: String,
        source: String,
        payload: String,
        payloadHash: String,
        compressedBytes: Int,
        itemsCount: Int,
        linksCount: Int,
        actorsCount: Int,
        studiosCount: Int,
        savedScenesCount: Int,
        historyCount: Int,
        createdAtMs: Long = System.currentTimeMillis()
    ): List<VaultSnapshotEntry> = synchronized(ioLock) {
        if (payload.isBlank() || itemsCount <= 0) {
            return loadAllInternal(context)
        }
        val cleanUid = userId.trim()
        val existing = loadAllInternal(context).toMutableList()

        // Skip duplicate snapshots with identical payloadHash for the same user (regardless of LOCAL/CLOUD source)
        val duplicateIndex = if (payloadHash.isNotBlank()) {
            existing.indexOfFirst { it.payloadHash == payloadHash && it.userId == cleanUid }
        } else {
            existing.indexOfFirst {
                it.payloadHash == payloadHash &&
                    it.userId == cleanUid &&
                    it.reason == reason &&
                    it.source == source
            }
        }
        if (duplicateIndex >= 0) {
            existing.removeAt(duplicateIndex)
        }

        val entry = VaultSnapshotEntry(
            id = UUID.randomUUID().toString(),
            userId = cleanUid,
            createdAtMs = createdAtMs,
            reason = reason,
            source = source,
            payloadHash = payloadHash,
            compressedBytes = compressedBytes,
            itemsCount = itemsCount,
            linksCount = linksCount,
            actorsCount = actorsCount,
            studiosCount = studiosCount,
            savedScenesCount = savedScenesCount,
            historyCount = historyCount,
            payload = payload
        )

        existing.add(0, entry)
        val trimmed = existing
            .sortedByDescending { it.createdAtMs }
            .distinctBy(::dedupeKey)
            .take(MAX_SNAPSHOTS)

        writeAllInternal(context, trimmed)
        filterForUser(trimmed, cleanUid)
    }

    fun mergeRemoteSnapshots(
        context: Context,
        userId: String,
        remoteSnapshots: List<SupabaseRemoteSnapshot>
    ): List<VaultSnapshotEntry> = synchronized(ioLock) {
        if (remoteSnapshots.isEmpty()) return loadForUser(context, userId)
        val cleanUid = userId.trim()
        val existing = loadAllInternal(context).toMutableList()
        for (remote in remoteSnapshots) {
            if (remote.payload.isBlank()) continue
            val alreadyExists = existing.any {
                it.payloadHash.isNotBlank() &&
                    it.payloadHash == remote.payloadHash &&
                    it.userId == cleanUid
            }
            if (!alreadyExists) {
                existing.add(
                    VaultSnapshotEntry(
                        id = remote.id.ifBlank { UUID.randomUUID().toString() },
                        userId = cleanUid,
                        createdAtMs = remote.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        reason = VaultSnapshotReason.CLOUD_PREVIOUS,
                        source = "CLOUD",
                        payloadHash = remote.payloadHash,
                        compressedBytes = remote.compressedBytes,
                        itemsCount = remote.itemsCount,
                        linksCount = remote.linksCount,
                        actorsCount = remote.actorsCount,
                        studiosCount = remote.studiosCount,
                        savedScenesCount = remote.savedScenesCount,
                        historyCount = remote.historyCount,
                        payload = remote.payload
                    )
                )
            }
        }
        val trimmed = existing
            .sortedByDescending { it.createdAtMs }
            .distinctBy(::dedupeKey)
            .take(MAX_SNAPSHOTS)
        writeAllInternal(context, trimmed)
        filterForUser(trimmed, cleanUid)
    }

    fun loadForUser(context: Context, userId: String): List<VaultSnapshotEntry> = synchronized(ioLock) {
        filterForUser(loadAllInternal(context), userId.trim())
    }

    fun getById(context: Context, snapshotId: String): VaultSnapshotEntry? = synchronized(ioLock) {
        loadAllInternal(context).firstOrNull { it.id == snapshotId }
    }

    fun deleteById(context: Context, snapshotId: String, userId: String): List<VaultSnapshotEntry> = synchronized(ioLock) {
        val updated = loadAllInternal(context).filterNot { it.id == snapshotId }
        writeAllInternal(context, updated)
        filterForUser(updated, userId.trim())
    }

    fun clearAll(context: Context) = synchronized(ioLock) {
        runCatching {
            File(context.filesDir, FILE_NAME_GZ).delete()
            File(context.filesDir, LEGACY_FILE_NAME).delete()
        }
    }

    private fun filterForUser(entries: List<VaultSnapshotEntry>, cleanUid: String): List<VaultSnapshotEntry> {
        return entries.filter { it.userId.isBlank() || cleanUid.isBlank() || it.userId == cleanUid }
            .sortedByDescending { it.createdAtMs }
    }

    private fun loadAllInternal(context: Context): List<VaultSnapshotEntry> {
        return try {
            val gzFile = File(context.filesDir, FILE_NAME_GZ)
            val legacyFile = File(context.filesDir, LEGACY_FILE_NAME)
            val raw: String = when {
                gzFile.exists() -> {
                    java.util.zip.GZIPInputStream(gzFile.inputStream().buffered()).use { gis ->
                        gis.bufferedReader(Charsets.UTF_8).readText()
                    }
                }
                legacyFile.exists() -> legacyFile.readText(Charsets.UTF_8)
                else -> return emptyList()
            }
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val list = ArrayList<VaultSnapshotEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val payload = obj.optString("payload").trim()
                if (payload.isEmpty()) continue
                list.add(
                    VaultSnapshotEntry(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        userId = obj.optString("userId"),
                        createdAtMs = obj.optLong("createdAtMs", 0L),
                        reason = obj.optString("reason", VaultSnapshotReason.MANUAL),
                        source = obj.optString("source", "LOCAL"),
                        payloadHash = obj.optString("payloadHash"),
                        compressedBytes = obj.optInt("compressedBytes", payload.toByteArray(Charsets.UTF_8).size),
                        itemsCount = obj.optInt("itemsCount", 0),
                        linksCount = obj.optInt("linksCount", 0),
                        actorsCount = obj.optInt("actorsCount", 0),
                        studiosCount = obj.optInt("studiosCount", 0),
                        savedScenesCount = obj.optInt("savedScenesCount", 0),
                        historyCount = obj.optInt("historyCount", 0),
                        payload = payload
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeAllInternal(context: Context, entries: List<VaultSnapshotEntry>) {
        try {
            val arr = JSONArray()
            for (e in entries) {
                arr.put(
                    JSONObject().apply {
                        put("id", e.id)
                        put("userId", e.userId)
                        put("createdAtMs", e.createdAtMs)
                        put("reason", e.reason)
                        put("source", e.source)
                        put("payloadHash", e.payloadHash)
                        put("compressedBytes", e.compressedBytes)
                        put("itemsCount", e.itemsCount)
                        put("linksCount", e.linksCount)
                        put("actorsCount", e.actorsCount)
                        put("studiosCount", e.studiosCount)
                        put("savedScenesCount", e.savedScenesCount)
                        put("historyCount", e.historyCount)
                        put("payload", e.payload)
                    }
                )
            }
            val gzFile = File(context.filesDir, FILE_NAME_GZ)
            java.util.zip.GZIPOutputStream(gzFile.outputStream().buffered()).use { gos ->
                gos.write(arr.toString().toByteArray(Charsets.UTF_8))
            }
            val legacyFile = File(context.filesDir, LEGACY_FILE_NAME)
            if (legacyFile.exists()) {
                legacyFile.delete()
            }
        } catch (_: Exception) {
        }
    }
}
