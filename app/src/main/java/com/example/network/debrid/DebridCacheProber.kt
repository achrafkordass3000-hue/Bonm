package com.example.network.debrid

import android.util.Log
import com.example.network.NetworkClient
import com.example.network.await
import com.example.network.torrent.MagnetParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight Debrid cache prober used by the Download Quality Picker Bottom Sheet.
 *
 * CRITICAL GUARANTEES:
 * 1. NEVER calls `/unrestrict/link` or `/torrents/requestdl` — zero temporary CDN download URLs
 *    are generated during quality selection!
 * 2. TorBox uses a single fast batch `/torrents/checkcached?hash=h1,h2&format=object` request.
 * 3. Real-Debrid first performs a read-only `GET /user` check (to detect Free/Expired accounts or
 *    bad tokens BEFORE writing any torrent), checks existing `/torrents?limit=100` library, and
 *    then probes remaining hashes SEQUENTIALLY (1 at a time) with clean deletion synchronized via
 *    [awaitPendingCleanup] so [RealDebridProvider] never races against a probe cleanup DELETE.
 */
object DebridCacheProber {

    private const val TAG = "DebridCacheProber"
    private const val TORBOX_BASE = "https://api.torbox.app/v1/api"
    private const val RD_BASE = "https://api.real-debrid.com/rest/1.0"

    private val activeProbeCleanups = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /**
     * Awaits any in-flight probe cleanup (`DELETE /torrents/delete/...`) for [infoHash] so
     * [RealDebridProvider.resolveStream] never grabs a temporary probe entry right as it is deleted.
     */
    suspend fun awaitPendingCleanup(infoHash: String) {
        val pending = activeProbeCleanups[infoHash.lowercase().trim()] ?: return
        withTimeoutOrNull(3_000L) {
            pending.await()
        }
    }

    data class ProbeOutcome(
        val isCached: Boolean?,          // true = Cached, false = Uncached, null = Unknown / No key
        val providerName: String? = null,
        val estimatedSizeBytes: Long? = null
    )

    private data class RdSingleProbeResult(
        val isCached: Boolean?,
        val sizeBytes: Long? = null,
        val fatalAccountError: String? = null
    )

    suspend fun probeBatch(
        magnetsById: Map<String, String>,
        torboxApiKey: String,
        realDebridApiKey: String,
        debridOrder: DebridOrder,
        onAccountWarning: (String) -> Unit = {},
        onSingleResult: (id: String, outcome: ProbeOutcome) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (magnetsById.isEmpty()) return@withContext

        val tbKey = RealDebridProvider.sanitizeApiKey(torboxApiKey)
        val rdKey = RealDebridProvider.sanitizeApiKey(realDebridApiKey)
        val hasTb = tbKey.isNotEmpty()
        val hasRd = rdKey.isNotEmpty()

        val hashById = magnetsById.mapValues { (_, uri) ->
            MagnetParser.parseHash(uri)?.lowercase()
        }

        if (!hasTb && !hasRd) {
            magnetsById.keys.forEach { id ->
                onSingleResult(id, ProbeOutcome(isCached = null, providerName = null, estimatedSizeBytes = null))
            }
            return@withContext
        }

        // Step 1: Single ultra-fast batch check on TorBox (~150-300ms for all qualities at once)
        val tbResults: Map<String, Pair<Boolean, Long?>> = if (hasTb) {
            val validHashes = hashById.values.filterNotNull().distinct()
            if (validHashes.isNotEmpty()) {
                checkTorboxBatch(validHashes, tbKey)
            } else {
                emptyMap()
            }
        } else {
            emptyMap()
        }

        // Emit immediate TorBox hits (or final results if RD isn't configured)
        val pendingForRd = mutableListOf<Triple<String, String, String>>() // (id, magnetUri, infoHash)
        for ((id, uri) in magnetsById) {
            val hash = hashById[id]
            if (hash == null) {
                onSingleResult(id, ProbeOutcome(isCached = null))
                continue
            }

            val tbHit = tbResults[hash]
            val tbCached = tbHit?.first == true
            val tbSize = tbHit?.second

            when {
                tbCached && debridOrder != DebridOrder.REAL_DEBRID_FIRST -> {
                    onSingleResult(
                        id,
                        ProbeOutcome(
                            isCached = true,
                            providerName = "TorBox",
                            estimatedSizeBytes = tbSize
                        )
                    )
                }
                !hasRd -> {
                    onSingleResult(
                        id,
                        ProbeOutcome(
                            isCached = if (tbHit != null) tbCached else null,
                            providerName = if (tbCached) "TorBox" else null,
                            estimatedSizeBytes = tbSize
                        )
                    )
                }
                else -> {
                    pendingForRd.add(Triple(id, uri, hash))
                }
            }
        }

        if (pendingForRd.isEmpty() || !hasRd) return@withContext

        // Step 2: Single fast read-only GET /user check on Real-Debrid BEFORE attempting any addMagnet
        // Prevents spamming addMagnet and immediately surfaces Free/Expired/Invalid Token issues!
        val rdAccount = RealDebridProvider.inspectAccountStatus(rdKey)
        if (rdAccount.isReachable && (!rdAccount.isAuthorized || !rdAccount.isPremium)) {
            val warning = when {
                !rdAccount.isAuthorized ->
                    "Real-Debrid token rejected (${rdAccount.errorMessage}). Refresh your API token at real-debrid.com/apitoken in Settings."
                else -> {
                    val userTag = rdAccount.username.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    "Real-Debrid account$userTag is Free / Premium expired. Downloads require an active Real-Debrid Premium subscription."
                }
            }
            onAccountWarning(warning)
            for ((id, _, hash) in pendingForRd) {
                val tbHit = tbResults[hash]
                val tbCached = tbHit?.first == true
                onSingleResult(
                    id,
                    ProbeOutcome(
                        isCached = if (tbCached) true else if (tbHit != null) false else null,
                        providerName = if (tbCached) "TorBox" else null,
                        estimatedSizeBytes = tbHit?.second
                    )
                )
            }
            return@withContext
        }

        // Step 3: Single GET on user's Real-Debrid /torrents library to catch already-ready hashes in 1 request
        val rdLibrary = fetchRealDebridLibrary(rdKey)

        // Step 4: Probe remaining hashes SEQUENTIALLY (1 at a time) so we never trigger Real-Debrid burst limits
        var rdAbortedByError = false
        for ((id, magnetUri, hash) in pendingForRd) {
            val tbHit = tbResults[hash]
            val tbCached = tbHit?.first == true
            val tbSize = tbHit?.second

            // Check existing RD library first (0 additional write calls)
            val libEntry = rdLibrary[hash]
            if (libEntry != null && libEntry.first) {
                RealDebridProvider.markHashCached(hash)
                onSingleResult(
                    id,
                    ProbeOutcome(
                        isCached = true,
                        providerName = "Real-Debrid",
                        estimatedSizeBytes = libEntry.second ?: tbSize
                    )
                )
                continue
            }

            if (rdAbortedByError) {
                onSingleResult(
                    id,
                    ProbeOutcome(
                        isCached = if (tbCached) true else if (tbHit != null) false else null,
                        providerName = if (tbCached) "TorBox" else null,
                        estimatedSizeBytes = tbSize
                    )
                )
                continue
            }

            // Fast clean sequential RD probe (bounded to 5.5s, strictly cleaned up)
            val rdProbe = withTimeoutOrNull(5_500L) {
                probeRealDebridSingle(hash, magnetUri, rdKey)
            }

            if (rdProbe?.fatalAccountError != null) {
                rdAbortedByError = true
                onAccountWarning(rdProbe.fatalAccountError)
            }

            if (rdProbe?.isCached == true) {
                RealDebridProvider.markHashCached(hash)
            }

            val finalOutcome = when {
                rdProbe?.isCached == true -> ProbeOutcome(
                    isCached = true,
                    providerName = "Real-Debrid",
                    estimatedSizeBytes = rdProbe.sizeBytes ?: tbSize
                )
                tbCached -> ProbeOutcome(
                    isCached = true,
                    providerName = "TorBox",
                    estimatedSizeBytes = tbSize ?: rdProbe?.sizeBytes
                )
                rdProbe?.isCached == false || tbHit != null -> ProbeOutcome(
                    isCached = false,
                    providerName = null,
                    estimatedSizeBytes = rdProbe?.sizeBytes ?: tbSize
                )
                else -> ProbeOutcome(
                    isCached = null,
                    providerName = null,
                    estimatedSizeBytes = rdProbe?.sizeBytes ?: tbSize
                )
            }
            onSingleResult(id, finalOutcome)
        }
    }

    private suspend fun checkTorboxBatch(
        hashes: List<String>,
        apiKey: String
    ): Map<String, Pair<Boolean, Long?>> {
        val result = HashMap<String, Pair<Boolean, Long?>>()
        try {
            val joined = hashes.joinToString(",")
            val url = "$TORBOX_BASE/torrents/checkcached?hash=$joined&format=object&list_files=false"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $apiKey")
                .build()

            val resp = withTimeoutOrNull(4_500L) {
                NetworkClient.apiClient.newCall(req).await()
            } ?: return result

            val body = resp.body?.string().orEmpty()
            val code = resp.code
            resp.close()

            if (code in 200..299 && body.isNotEmpty()) {
                val json = JSONObject(body)
                val success = json.optBoolean("success", false)
                val data = json.optJSONObject("data")
                if (success) {
                    for (hash in hashes) {
                        val entry = data?.opt(hash) ?: data?.opt(hash.uppercase())
                        val cached = entry != null && entry != JSONObject.NULL && entry != false
                        val sizeBytes = (entry as? JSONObject)
                            ?.optLong("size", 0L)
                            ?.takeIf { it > 0L }
                        result[hash] = cached to sizeBytes
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "TorBox batch cache check failed: ${e.message}")
        }
        return result
    }

    private suspend fun fetchRealDebridLibrary(apiKey: String): Map<String, Pair<Boolean, Long?>> {
        val map = HashMap<String, Pair<Boolean, Long?>>()
        try {
            val req = Request.Builder()
                .url("$RD_BASE/torrents?limit=100")
                .header("Authorization", "Bearer $apiKey")
                .build()
            val resp = withTimeoutOrNull(3_500L) {
                NetworkClient.apiClient.newCall(req).await()
            } ?: return map

            val body = resp.body?.string().orEmpty()
            val ok = resp.isSuccessful
            resp.close()

            if (ok && body.isNotEmpty()) {
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val hash = obj.optString("hash", "").lowercase().trim()
                    if (hash.isEmpty()) continue
                    val status = obj.optString("status", "")
                    val bytes = obj.optLong("bytes", 0L).takeIf { it > 0L }
                    if (status.equals("downloaded", ignoreCase = true)) {
                        map[hash] = true to bytes
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "RD library check failed: ${e.message}")
        }
        return map
    }

    private suspend fun probeRealDebridSingle(
        infoHash: String,
        magnetUri: String,
        apiKey: String
    ): RdSingleProbeResult {
        val normalizedHash = infoHash.lowercase().trim()
        val cleanupSignal = CompletableDeferred<Unit>()
        activeProbeCleanups[normalizedHash] = cleanupSignal

        var addedId: String? = null
        var largestVideoBytes: Long? = null
        try {
            val canonicalMagnet = if (magnetUri.startsWith("magnet:", ignoreCase = true)) {
                magnetUri
            } else {
                MagnetParser.toCanonicalMagnet(normalizedHash)
            }

            val addReq = Request.Builder()
                .url("$RD_BASE/torrents/addMagnet")
                .header("Authorization", "Bearer $apiKey")
                .post(FormBody.Builder().add("magnet", canonicalMagnet).build())
                .build()
            val addResp = NetworkClient.apiClient.newCall(addReq).await()
            val addBody = addResp.body?.string().orEmpty()
            val addCode = addResp.code
            addResp.close()

            if (addCode !in 200..299 || addBody.isEmpty()) {
                val errJson = runCatching { JSONObject(addBody) }.getOrNull()
                val errStr = errJson?.optString("error", "").orEmpty()
                val errCode = errJson?.optInt("error_code", -1) ?: -1
                if (addCode in listOf(401, 403) || errCode in listOf(8, 9, 20, 22)) {
                    val friendly = when {
                        errCode == 8 || errStr.equals("bad_token", ignoreCase = true) || addCode == 401 ->
                            "Real-Debrid API token is invalid. Update it in Settings."
                        errCode == 9 || errStr.equals("permission_denied", ignoreCase = true) ->
                            "Real-Debrid permission_denied (code 9): Premium expired, VPN/datacenter IP blocked, or token needs refresh in Settings."
                        errCode == 20 || errStr.contains("premium", ignoreCase = true) ->
                            "Real-Debrid Premium subscription is required."
                        errCode == 22 || errStr.equals("ip_not_allowed", ignoreCase = true) ->
                            "Real-Debrid blocked this IP/VPN (ip_not_allowed). Disable VPN or change network."
                        else -> "Real-Debrid error ($addCode): ${errStr.ifBlank { "Access denied" }}"
                    }
                    return RdSingleProbeResult(isCached = null, fatalAccountError = friendly)
                }
                return RdSingleProbeResult(isCached = null)
            }

            addedId = runCatching { JSONObject(addBody).optString("id", "") }.getOrDefault("")
            if (addedId.isNullOrBlank()) return RdSingleProbeResult(isCached = null)

            var filesSelected = false
            val startMs = System.currentTimeMillis()
            while (System.currentTimeMillis() - startMs < 4_200L) {
                val infoReq = Request.Builder()
                    .url("$RD_BASE/torrents/info/$addedId")
                    .header("Authorization", "Bearer $apiKey")
                    .build()
                val infoResp = NetworkClient.apiClient.newCall(infoReq).await()
                val infoBody = infoResp.body?.string().orEmpty()
                val infoCode = infoResp.code
                infoResp.close()

                if (infoCode != 200 || infoBody.isEmpty()) {
                    delay(180L)
                    continue
                }

                val infoJson = JSONObject(infoBody)
                val status = infoJson.optString("status", "")
                val totalBytes = infoJson.optLong("bytes", 0L).takeIf { it > 0L }
                if (largestVideoBytes == null && totalBytes != null) {
                    largestVideoBytes = totalBytes
                }

                if (status.equals("downloaded", ignoreCase = true)) {
                    return RdSingleProbeResult(isCached = true, sizeBytes = largestVideoBytes)
                }

                if (status in listOf("magnet_error", "error", "virus", "dead")) {
                    return RdSingleProbeResult(isCached = false, sizeBytes = largestVideoBytes)
                }

                if (!filesSelected && status.equals("waiting_files_selection", ignoreCase = true)) {
                    val filesArr = infoJson.optJSONArray("files")
                    val files = mutableListOf<DebridFileInfo>()
                    if (filesArr != null) {
                        for (i in 0 until filesArr.length()) {
                            val f = filesArr.optJSONObject(i) ?: continue
                            val fId = f.opt("id")?.toString() ?: (i + 1).toString()
                            val fPath = f.optString("path", "")
                            val fBytes = f.optLong("bytes", 0L)
                            files.add(DebridFileInfo(fId, fPath, fBytes))
                        }
                    }
                    val best = VideoFilePicker.pickBestVideoFile(files, null)
                    if (best != null && best.sizeBytes > 0L) {
                        largestVideoBytes = best.sizeBytes
                    }
                    val selectParam = best?.id ?: "all"
                    val selReq = Request.Builder()
                        .url("$RD_BASE/torrents/selectFiles/$addedId")
                        .header("Authorization", "Bearer $apiKey")
                        .post(FormBody.Builder().add("files", selectParam).build())
                        .build()
                    val selResp = NetworkClient.apiClient.newCall(selReq).await()
                    selResp.close()
                    filesSelected = true
                    delay(220L)
                    continue
                }

                if (filesSelected && status in listOf("downloading", "queued", "compressing", "uploading")) {
                    if (System.currentTimeMillis() - startMs > 900L) {
                        return RdSingleProbeResult(isCached = false, sizeBytes = largestVideoBytes)
                    }
                }

                delay(220L)
            }
            return RdSingleProbeResult(isCached = false, sizeBytes = largestVideoBytes)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Log.w(TAG, "RD fast probe error: ${e.message}")
            return RdSingleProbeResult(isCached = null, sizeBytes = largestVideoBytes)
        } finally {
            try {
                if (!addedId.isNullOrBlank()) {
                    withContext(NonCancellable) {
                        runCatching {
                            val delReq = Request.Builder()
                                .url("$RD_BASE/torrents/delete/$addedId")
                                .header("Authorization", "Bearer $apiKey")
                                .delete()
                                .build()
                            NetworkClient.apiClient.newCall(delReq).await().close()
                        }
                    }
                }
            } finally {
                cleanupSignal.complete(Unit)
                activeProbeCleanups.remove(normalizedHash, cleanupSignal)
            }
        }
    }
}
