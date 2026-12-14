package com.example.data.util

import com.example.data.local.entity.ActorEntity

/**
 * Single source of truth for matching saved [ActorEntity] records against online/card performers
 * and resolving normalized photo URLs, alignment bias, and zoom framing across the entire app.
 */
object ActorPhotoFraming {
    const val DEFAULT_POS_X: Float = 50f
    const val DEFAULT_POS_Y: Float = 0f
    const val DEFAULT_ZOOM: Float = 1.0f

    data class ActorFraming(
        val imageUrl: String,
        val posX: Float,
        val posY: Float,
        val zoom: Float,
        val biasX: Float,
        val biasY: Float
    )

    private val parenAliasRegex = Regex("\\s*\\([^)]*\\)")
    private val multiSpaceRegex = Regex("\\s+")

    fun cleanActorNameForLookup(raw: String): String {
        if (!raw.contains('(') && !raw.contains("  ")) {
            return raw.trim()
        }
        return raw
            .replace(parenAliasRegex, "")
            .replace(multiSpaceRegex, " ")
            .trim()
    }

    private fun normalizeIdKey(raw: String?): String? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return null
        if (clean.startsWith("sexmex:", ignoreCase = true) ||
            clean.startsWith("sexmex_actor:", ignoreCase = true) ||
            clean.startsWith("http://", ignoreCase = true) ||
            clean.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        return clean.lowercase()
    }

    private fun flippedTwoWordName(cleanLower: String): String? {
        val parts = cleanLower.split(' ').filter { it.isNotBlank() }
        if (parts.size != 2) return null
        return "${parts[1]} ${parts[0]}"
    }

    fun findMatchingSavedActor(
        actors: List<ActorEntity>,
        id: String? = null,
        name: String? = null
    ): ActorEntity? {
        if (actors.isEmpty()) return null
        return ActorLookupIndex(actors).find(id = id, name = name)
    }

    fun findMatchingNonSexMexActor(
        actors: List<ActorEntity>,
        id: String? = null,
        name: String? = null,
        isJavStash: Boolean? = null
    ): ActorEntity? {
        val standardActors = actors.filter { actor ->
            !com.example.network.SexMexScraper.isSexMexActorId(actor.stashDbId) &&
                (isJavStash == null || actor.isJavStash == isJavStash)
        }
        if (standardActors.isEmpty()) return null
        return ActorLookupIndex(standardActors).find(id = id, name = name)
    }

    fun findMatchingSexMexActor(
        actors: List<ActorEntity>,
        rawPerformerId: String? = null,
        name: String? = null
    ): ActorEntity? {
        val sexMexActors = actors.filter {
            com.example.network.SexMexScraper.isSexMexActorId(it.stashDbId)
        }
        if (sexMexActors.isEmpty()) return null
        val cleanRef = rawPerformerId?.trim()?.let { raw ->
            com.example.network.SexMexScraper.extractSexMexActorRef(raw) ?: raw
        }?.lowercase().orEmpty()
        if (cleanRef.isNotEmpty()) {
            sexMexActors.firstOrNull { actor ->
                val storedRef = com.example.network.SexMexScraper.extractSexMexActorRef(actor.stashDbId)?.lowercase()
                storedRef != null && storedRef == cleanRef
            }?.let { return it }
        }
        val cleanName = cleanActorNameForLookup(
            com.example.network.SexMexScraper.stripSexMexCatalogSuffix(name.orEmpty())
        ).lowercase()
        if (cleanName.isNotEmpty()) {
            sexMexActors.firstOrNull { actor ->
                val actorClean = cleanActorNameForLookup(
                    com.example.network.SexMexScraper.stripSexMexCatalogSuffix(actor.name)
                ).lowercase()
                actorClean == cleanName
            }?.let { return it }
        }
        return null
    }

    fun resolveFraming(
        savedActor: ActorEntity?,
        fallbackImageUrl: String? = null
    ): ActorFraming {
        val effectiveUrl = savedActor?.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackImageUrl?.trim().orEmpty()
        val posX = (savedActor?.imagePositionX ?: DEFAULT_POS_X).coerceIn(0f, 100f)
        val posY = (savedActor?.imagePositionY ?: DEFAULT_POS_Y).coerceIn(0f, 100f)
        val zoom = (savedActor?.imageZoom ?: DEFAULT_ZOOM).coerceIn(1.0f, 3.0f)
        val biasX = (posX - 50f) / 50f
        val biasY = (posY - 50f) / 50f
        return ActorFraming(
            imageUrl = effectiveUrl,
            posX = posX,
            posY = posY,
            zoom = zoom,
            biasX = biasX,
            biasY = biasY
        )
    }

    fun toLookupIdKey(raw: String?): String? = normalizeIdKey(raw)

    fun toFlippedTwoWordKey(cleanLower: String): String? = flippedTwoWordName(cleanLower)

    const val ACTOR_CROP_MAX_WIDTH: Int = 1920
    const val ACTOR_CROP_MAX_HEIGHT: Int = 1080

    data class ActorCropRect(
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
        val targetWidth: Int,
        val targetHeight: Int,
        val residualBiasX: Float,
        val residualBiasY: Float
    )

    fun framingCacheSignature(
        cleanUrl: String,
        posX: Float = DEFAULT_POS_X,
        posY: Float = DEFAULT_POS_Y,
        zoom: Float = DEFAULT_ZOOM
    ): String {
        val nx = kotlin.math.round(posX.coerceIn(0f, 100f) * 10f).toInt()
        val ny = kotlin.math.round(posY.coerceIn(0f, 100f) * 10f).toInt()
        val nz = kotlin.math.round(zoom.coerceIn(1.0f, 3.0f) * 100f).toInt()
        return "$cleanUrl|$nx|$ny|$nz"
    }

    fun isSameFraming(a: ActorEntity?, b: ActorEntity?): Boolean {
        if (a == null || b == null) return false
        val urlA = a.imageUrl.trim()
        val urlB = b.imageUrl.trim()
        if (urlA.isEmpty() || urlA != urlB) return false
        return framingCacheSignature(urlA, a.imagePositionX, a.imagePositionY, a.imageZoom) ==
            framingCacheSignature(urlB, b.imagePositionX, b.imagePositionY, b.imageZoom)
    }

    /**
     * Maps the user's 1:1 Adjust Photo selection ([posX], [posY], [zoom]) on an EXIF-oriented
     * [sourceWidth] x [sourceHeight] image into a horizontal 16:9 expanded crop capped at
     * [maxWidth] x [maxHeight] (1920x1080 Full HD) without losing vertical coverage of the 1:1 frame.
     */
    fun computeFullHdCropRect(
        sourceWidth: Int,
        sourceHeight: Int,
        posX: Float,
        posY: Float,
        zoom: Float,
        maxWidth: Int = ACTOR_CROP_MAX_WIDTH,
        maxHeight: Int = ACTOR_CROP_MAX_HEIGHT
    ): ActorCropRect {
        val w = sourceWidth.coerceAtLeast(1)
        val h = sourceHeight.coerceAtLeast(1)
        val z = zoom.coerceIn(1.0f, 3.0f)
        val fracX = posX.coerceIn(0f, 100f) / 100f
        val fracY = posY.coerceIn(0f, 100f) / 100f

        val minSide = kotlin.math.min(w, h).toFloat()
        val squareSide = (minSide / z).coerceIn(1f, minSide)
        val squareLeft = (w.toFloat() - squareSide) * fracX
        val squareTop = (h.toFloat() - squareSide) * fracY
        val centerX = squareLeft + squareSide / 2f
        val centerY = squareTop + squareSide / 2f

        val cropHf = squareSide.coerceIn(1f, h.toFloat())
        val targetWf = cropHf * (16f / 9f)
        val cropWf = targetWf.coerceIn(kotlin.math.min(cropHf, w.toFloat()), w.toFloat())

        val maxLeft = kotlin.math.max(0f, w.toFloat() - cropWf)
        val maxTop = kotlin.math.max(0f, h.toFloat() - cropHf)
        val cropLeftF = (centerX - cropWf / 2f).coerceIn(0f, maxLeft)
        val cropTopF = (centerY - cropHf / 2f).coerceIn(0f, maxTop)

        val left = kotlin.math.round(cropLeftF).toInt().coerceIn(0, kotlin.math.max(0, w - 1))
        val top = kotlin.math.round(cropTopF).toInt().coerceIn(0, kotlin.math.max(0, h - 1))
        val cropW = kotlin.math.round(cropWf).toInt().coerceIn(1, w - left)
        val cropH = kotlin.math.round(cropHf).toInt().coerceIn(1, h - top)

        val slackX = (cropW - cropH).toFloat()
        val residualBiasX = if (slackX > 0.5f) {
            val fracInCropX = ((squareLeft - left.toFloat()) / slackX).coerceIn(0f, 1f)
            (fracInCropX * 2f - 1f).coerceIn(-1f, 1f)
        } else {
            0f
        }

        val slackY = (cropH - cropW).toFloat()
        val residualBiasY = if (slackY > 0.5f) {
            val fracInCropY = ((squareTop - top.toFloat()) / slackY).coerceIn(0f, 1f)
            (fracInCropY * 2f - 1f).coerceIn(-1f, 1f)
        } else {
            0f
        }

        val (targetWidth, targetHeight) = if (cropW > maxWidth || cropH > maxHeight) {
            val scale = kotlin.math.min(
                maxWidth.toFloat() / cropW.toFloat(),
                maxHeight.toFloat() / cropH.toFloat()
            )
            kotlin.math.max(1, kotlin.math.round(cropW * scale).toInt()) to
                kotlin.math.max(1, kotlin.math.round(cropH * scale).toInt())
        } else {
            cropW to cropH
        }

        return ActorCropRect(
            left = left,
            top = top,
            width = cropW,
            height = cropH,
            targetWidth = targetWidth,
            targetHeight = targetHeight,
            residualBiasX = residualBiasX,
            residualBiasY = residualBiasY
        )
    }
}

class ActorLookupIndex(val actors: List<ActorEntity>) {
    private val byLocalId = HashMap<String, ActorEntity>(actors.size * 2)
    private val byStashId = HashMap<String, ActorEntity>(actors.size * 2)
    private val byExactName = HashMap<String, ActorEntity>(actors.size * 2)
    private val byCleanName = HashMap<String, ActorEntity>(actors.size * 2)

    init {
        for (actor in actors) {
            ActorPhotoFraming.toLookupIdKey(actor.id)?.let { key ->
                byLocalId.putIfAbsent(key, actor)
            }
            ActorPhotoFraming.toLookupIdKey(actor.stashDbId)?.let { key ->
                byStashId.putIfAbsent(key, actor)
            }
            val exactLower = actor.name.trim().lowercase()
            if (exactLower.isNotEmpty()) {
                byExactName.putIfAbsent(exactLower, actor)
            }
            val cleanLower = ActorPhotoFraming.cleanActorNameForLookup(actor.name).lowercase()
            if (cleanLower.isNotEmpty()) {
                byCleanName.putIfAbsent(cleanLower, actor)
            }
        }
    }

    fun find(id: String? = null, name: String? = null): ActorEntity? {
        if (actors.isEmpty()) return null

        val idKey = ActorPhotoFraming.toLookupIdKey(id)
        if (idKey != null) {
            byLocalId[idKey]?.let { return it }
            byStashId[idKey]?.let { return it }
        }

        val rawNameLower = name?.trim()?.lowercase().orEmpty()
        if (rawNameLower.isNotEmpty()) {
            byExactName[rawNameLower]?.let { return it }
            val cleanLower = ActorPhotoFraming.cleanActorNameForLookup(rawNameLower).lowercase()
            if (cleanLower.isNotEmpty()) {
                byCleanName[cleanLower]?.let { return it }
                byExactName[cleanLower]?.let { return it }
                ActorPhotoFraming.toFlippedTwoWordKey(cleanLower)?.let { flipped ->
                    byCleanName[flipped]?.let { return it }
                    byExactName[flipped]?.let { return it }
                }
            }
        }

        return null
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ActorLookupIndex) return false
        return actors == other.actors
    }

    override fun hashCode(): Int = actors.hashCode()
}
