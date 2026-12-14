package com.example.data.util

import com.example.data.local.entity.ActorEntity
import com.example.data.local.entity.LinkEntity
import com.example.network.StashDbApiService
import com.example.network.StashPerformer
import com.example.network.StashScene

/**
 * Shared rules for Saved-only scene persistence, safe scene identity matching,
 * and synchronized cascade deletion across Room (`allLinks`) and `savedCatalogScenes`.
 */
object SceneSavePolicy {

    /**
     * Builds lookup keys strictly from persistent scene identifiers (`id` and `stashDbId`),
     * avoiding raw title-only keys that cause false-positive "Saved" states across distinct scenes.
     */
    fun buildSavedSceneKeys(
        links: List<LinkEntity>,
        savedCatalogScenes: List<StashScene>
    ): Set<String> = buildSet {
        for (saved in savedCatalogScenes) {
            val sId = saved.id.trim()
            if (sId.isNotEmpty()) {
                add(sId)
                add(sId.lowercase())
            }
        }
        for (link in links) {
            val linkId = link.id.trim()
            if (linkId.isNotEmpty()) {
                add(linkId)
                add(linkId.lowercase())
            }
            link.stashDbId?.trim()?.takeIf { it.isNotEmpty() }?.let { stashId ->
                add(stashId)
                add(stashId.lowercase())
            }
        }
    }

    fun isSceneKeySaved(savedSceneKeys: Set<String>, scene: StashScene): Boolean {
        val sId = scene.id.trim()
        if (sId.isEmpty()) return false
        return savedSceneKeys.contains(sId) || savedSceneKeys.contains(sId.lowercase())
    }

    fun findMatchingSavedLink(
        scene: StashScene,
        links: List<LinkEntity>
    ): LinkEntity? {
        val sId = scene.id.trim()
        if (sId.isNotEmpty()) {
            val byId = links.firstOrNull { link ->
                link.id.trim().equals(sId, ignoreCase = true) ||
                    (!link.stashDbId.isNullOrBlank() && link.stashDbId.trim().equals(sId, ignoreCase = true))
            }
            if (byId != null) return byId
        }

        val sTitle = scene.title.trim().lowercase()
        if (sTitle.isEmpty()) return null
        val sceneDateMillis = StashDbApiService.parseDateToMillis(scene.date)

        // Fallback only for manual Add Scene entries (no external catalog ID), or exact title + date match.
        return links.firstOrNull { link ->
            val linkTitleMatches = link.title.trim().lowercase() == sTitle
            if (!linkTitleMatches) return@firstOrNull false
            val isManualLink = link.stashDbId.isNullOrBlank()
            val bothDatesMatch = sceneDateMillis != null && link.assignedDate != null && link.assignedDate == sceneDateMillis
            (isManualLink && (sceneDateMillis == null || link.assignedDate == null || bothDatesMatch)) || bothDatesMatch
        }
    }

    fun isSceneSaved(
        scene: StashScene,
        savedCatalogScenes: List<StashScene>,
        links: List<LinkEntity>
    ): Boolean {
        val sId = scene.id.trim()
        if (sId.isNotEmpty() && savedCatalogScenes.any { it.id.trim().equals(sId, ignoreCase = true) }) {
            return true
        }
        return findMatchingSavedLink(scene, links) != null
    }

    fun doesCatalogSceneMatchTarget(saved: StashScene, target: StashScene): Boolean {
        val targetId = target.id.trim()
        val savedId = saved.id.trim()
        if (targetId.isNotEmpty() && savedId.equals(targetId, ignoreCase = true)) {
            return true
        }
        return false
    }

    fun doesLinkMatchCatalogScene(link: LinkEntity, target: StashScene): Boolean {
        val targetId = target.id.trim()
        if (targetId.isNotEmpty()) {
            if (link.id.trim().equals(targetId, ignoreCase = true)) return true
            if (!link.stashDbId.isNullOrBlank() && link.stashDbId.trim().equals(targetId, ignoreCase = true)) return true
        }
        val targetTitle = target.title.trim().lowercase()
        if (targetTitle.isEmpty() || link.title.trim().lowercase() != targetTitle) return false
        val targetDateMillis = StashDbApiService.parseDateToMillis(target.date)
        return link.stashDbId.isNullOrBlank() &&
            (targetDateMillis == null || link.assignedDate == null || link.assignedDate == targetDateMillis)
    }

    data class ActorCascadeDecision(
        val shouldDeleteScene: Boolean,
        val updatedLinkActorIds: List<String>
    )

    fun performerMatchesKeys(performer: StashPerformer, targetKeysLower: Set<String>): Boolean {
        val idKey = performer.id.trim().lowercase()
        val nameKey = performer.name.trim().lowercase()
        return (idKey.isNotEmpty() && idKey in targetKeysLower) ||
            (nameKey.isNotEmpty() && nameKey in targetKeysLower)
    }

    private fun actorMatchesPerformer(actor: ActorEntity, performer: StashPerformer): Boolean {
        val pId = performer.id.trim()
        val pName = performer.name.trim()
        if (pId.isNotEmpty() &&
            !pId.startsWith("sexmex:", ignoreCase = true) &&
            !pId.startsWith("http", ignoreCase = true)
        ) {
            if (actor.id.trim().equals(pId, ignoreCase = true)) return true
            if (!actor.stashDbId.isNullOrBlank() && actor.stashDbId.trim().equals(pId, ignoreCase = true)) return true
        }
        return pName.isNotEmpty() && actor.name.trim().equals(pName, ignoreCase = true)
    }

    /**
     * Evaluates cascade behavior when deleting a saved actor:
     * - If the scene does not reference the deleted actor, it is untouched.
     * - If another saved actor still remains linked or present on the scene (e.g., 2 saved actresses and 1 is deleted),
     *   the scene stays saved in both Room and `Saved`, with only the deleted actor unlinked.
     * - If this deleted actor was the sole actress/saved actor for the scene, the scene is deleted from both Room and `Saved`.
     */
    fun evaluateActorCascadeForScene(
        deletedActorKeysLower: Set<String>,
        link: LinkEntity?,
        savedScene: StashScene?,
        remainingSavedActors: List<ActorEntity>
    ): ActorCascadeDecision {
        val linkActorIds = link?.actorIds.orEmpty()
        val linkMatches = linkActorIds.any { it.trim().lowercase() in deletedActorKeysLower }
        val scenePerformers = savedScene?.let { sc ->
            (sc.femalePerformers + sc.allPerformers)
                .filter { it.name.isNotBlank() }
                .distinctBy { it.id.trim().lowercase().ifBlank { it.name.trim().lowercase() } }
        }.orEmpty()
        val savedSceneMatches = scenePerformers.any { performerMatchesKeys(it, deletedActorKeysLower) }

        if (!linkMatches && !savedSceneMatches) {
            return ActorCascadeDecision(
                shouldDeleteScene = false,
                updatedLinkActorIds = linkActorIds
            )
        }

        val remainingLinkActorIds = linkActorIds.filterNot { it.trim().lowercase() in deletedActorKeysLower }
        val hasOtherSavedActorInScene = remainingLinkActorIds.isNotEmpty() || scenePerformers.any { perf ->
            !performerMatchesKeys(perf, deletedActorKeysLower) &&
                remainingSavedActors.any { rem -> actorMatchesPerformer(rem, perf) }
        }

        return if (hasOtherSavedActorInScene) {
            ActorCascadeDecision(
                shouldDeleteScene = false,
                updatedLinkActorIds = remainingLinkActorIds
            )
        } else {
            ActorCascadeDecision(
                shouldDeleteScene = true,
                updatedLinkActorIds = emptyList()
            )
        }
    }

    fun doesStudioMatchKeys(
        studioId: String?,
        studioName: String?,
        targetKeysLower: Set<String>
    ): Boolean {
        val idKey = studioId?.trim()?.lowercase().orEmpty()
        val nameKey = studioName?.trim()?.lowercase().orEmpty()
        return (idKey.isNotEmpty() && idKey in targetKeysLower) ||
            (nameKey.isNotEmpty() && nameKey in targetKeysLower)
    }

    fun extractPornhubViewKey(sceneIdOrStashId: String?): String? {
        val trimmed = sceneIdOrStashId?.trim().orEmpty()
        if (!trimmed.startsWith("ph_", ignoreCase = true)) return null
        return trimmed.substring(3).lowercase().takeIf { it.isNotEmpty() }
    }

    data class CapturedMetadataLinkResolution(
        val existingStudioId: String?,
        val existingActorId: String?
    )

    /**
     * Resolves already-saved Studio/Actor IDs for captured link metadata without auto-inserting
     * new actors or studios into the user's library.
     */
    fun resolveExistingActorAndStudioForCapture(
        targetStudioName: String?,
        firstPerformerName: String?,
        existingStudios: List<com.example.data.local.entity.StudioEntity>,
        existingActors: List<ActorEntity>
    ): CapturedMetadataLinkResolution {
        val cleanStudio = targetStudioName?.trim().orEmpty()
        val matchedStudioId = if (cleanStudio.isNotEmpty()) {
            existingStudios.firstOrNull {
                it.name.trim().equals(cleanStudio, ignoreCase = true)
            }?.id
        } else {
            null
        }
        val cleanPerf = firstPerformerName?.trim().orEmpty()
        val matchedActorId = if (cleanPerf.isNotEmpty()) {
            ActorPhotoFraming.findMatchingSavedActor(
                actors = existingActors,
                name = cleanPerf
            )?.id
        } else {
            null
        }
        return CapturedMetadataLinkResolution(
            existingStudioId = matchedStudioId,
            existingActorId = matchedActorId
        )
    }
}
