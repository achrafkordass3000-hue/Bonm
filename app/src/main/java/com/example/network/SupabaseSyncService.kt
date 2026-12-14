package com.example.network

import com.example.util.BackupEncodingResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SupabaseUserProfile(
    val username: String = "",
    val avatarUrl: String = "",
    val avatarPosX: Float = 50f,
    val avatarPosY: Float = 50f,
    val avatarZoom: Float = 1.0f,
    val backgroundUrl: String = "",
    val backgroundPosX: Float = 50f,
    val backgroundPosY: Float = 50f,
    val backgroundZoom: Float = 1.0f
)

data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val email: String,
    val username: String = "",
    val emailConfirmed: Boolean = true,
    val expiresAtEpochSec: Long = 0L,
    val avatarUrl: String = "",
    val avatarPosX: Float = 50f,
    val avatarPosY: Float = 50f,
    val avatarZoom: Float = 1.0f,
    val backgroundUrl: String = "",
    val backgroundPosX: Float = 50f,
    val backgroundPosY: Float = 50f,
    val backgroundZoom: Float = 1.0f
)

sealed class SupabaseAuthResult {
    data class Authenticated(val session: SupabaseSession) : SupabaseAuthResult()
    data class ConfirmationRequired(
        val email: String,
        val userId: String,
        val message: String
    ) : SupabaseAuthResult()
}

data class SupabaseCloudVaultMeta(
    val payloadHash: String,
    val compressedBytes: Int,
    val rawBytes: Int,
    val itemsCount: Int,
    val updatedAtEpochMs: Long,
    val storageBackend: String // "table" or "user_metadata"
)

data class SupabaseRemoteSnapshot(
    val id: String,
    val createdAtMs: Long,
    val payloadHash: String,
    val compressedBytes: Int,
    val itemsCount: Int,
    val linksCount: Int = 0,
    val actorsCount: Int = 0,
    val studiosCount: Int = 0,
    val savedScenesCount: Int = 0,
    val historyCount: Int = 0,
    val payload: String
)

data class SupabaseUploadOutcome(
    val payloadHash: String,
    val compressedBytes: Int,
    val rawBytes: Int,
    val itemsCount: Int,
    val savingsPercent: Int,
    val updatedAtEpochMs: Long,
    val skippedUnchanged: Boolean,
    val storageBackend: String,
    val previousRemotePayload: String? = null,
    val previousRemoteHash: String = "",
    val previousRemoteItemsCount: Int = 0,
    val previousRemoteUpdatedAtMs: Long = 0L,
    val cloudSnapshotsCount: Int = 0
)

data class SupabaseDownloadOutcome(
    val payload: String,
    val payloadHash: String,
    val compressedBytes: Int,
    val rawBytes: Int,
    val itemsCount: Int,
    val storageBackend: String = "table",
    val updatedAtEpochMs: Long = 0L,
    val remoteSnapshots: List<SupabaseRemoteSnapshot> = emptyList()
)

/**
 * Explicit discriminated result for cloud backup probing.
 * Eliminates silent error-swallowing that could misclassify network/server/RLS errors as an empty cloud slot.
 */
sealed class CloudVaultProbeResult {
    data class Found(val meta: SupabaseCloudVaultMeta) : CloudVaultProbeResult()
    object ConfirmedEmpty : CloudVaultProbeResult()
    data class AuthExpired(val message: String) : CloudVaultProbeResult()
    data class TransientError(val message: String, val httpCode: Int? = null) : CloudVaultProbeResult()
}

class CloudConflictException(
    val remoteHash: String,
    val expectedHash: String,
    message: String = "Cloud backup changed externally before upload. Sync aborted to protect your data."
) : IllegalStateException(message)

/**
 * Supabase Auth (Email & Password + Email Confirmation) and Ultra-Compact Vault Sync Service.
 * Uses the user's Supabase project (`https://iduroxvkdefsjcnfmttu.supabase.co`) and Publishable Key.
 */
object SupabaseSyncService {

    const val DEFAULT_PROJECT_URL = "https://iduroxvkdefsjcnfmttu.supabase.co"
    const val DEFAULT_PUBLISHABLE_KEY = "sb_publishable_km-pSAZrnRRCMHgRDEBaLA_P3vpxMVF"
    private const val MAX_SAFE_USER_METADATA_FALLBACK_BYTES = 6_000
    private const val MAX_HISTORY_TABLE_SNAPSHOTS = 15

    /**
     * Optional idempotent SQL upgrade for Supabase SQL Editor.
     * Ensures `public.user_vault_sync` exists, adds an immutable `public.user_vault_history` table (keeps newest 15 snapshots),
     * and attaches an automatic BEFORE UPDATE trigger so every overwrite is archived server-side.
     */
    const val OPTIONAL_HISTORY_SQL_SCRIPT: String = """-- 1. Primary Vault Sync Table (idempotent)
create table if not exists public.user_vault_sync (
  user_id uuid primary key references auth.users(id) on delete cascade,
  payload text not null,
  payload_hash text not null default '',
  compressed_bytes integer not null default 0,
  raw_bytes integer not null default 0,
  items_count integer not null default 0,
  revision bigint not null default 1,
  updated_at timestamptz not null default now()
);

alter table public.user_vault_sync
  add column if not exists revision bigint not null default 1;

alter table public.user_vault_sync enable row level security;

drop policy if exists "vault_sync_owner_all" on public.user_vault_sync;
create policy "vault_sync_owner_all"
  on public.user_vault_sync
  for all
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

-- 2. Immutable Cloud Snapshot History Table (survives app reinstalls & overwrites)
create table if not exists public.user_vault_history (
  id uuid primary key default gen_random_uuid(),
  user_id uuid not null references auth.users(id) on delete cascade,
  payload text not null,
  payload_hash text not null default '',
  compressed_bytes integer not null default 0,
  items_count integer not null default 0,
  links_count integer not null default 0,
  actors_count integer not null default 0,
  studios_count integer not null default 0,
  saved_scenes_count integer not null default 0,
  history_count integer not null default 0,
  reason text not null default 'AUTO_ARCHIVE',
  created_at timestamptz not null default now()
);

create index if not exists idx_user_vault_history_user_created
  on public.user_vault_history(user_id, created_at desc);

-- Deduplicate any legacy duplicate snapshots sharing (user_id, payload_hash) before enforcing unique index
delete from public.user_vault_history a
using public.user_vault_history b
where a.user_id = b.user_id
  and a.payload_hash <> ''
  and a.payload_hash = b.payload_hash
  and a.ctid < b.ctid;

create unique index if not exists idx_user_vault_history_user_hash
  on public.user_vault_history(user_id, payload_hash)
  where payload_hash <> '';

alter table public.user_vault_history enable row level security;

drop policy if exists "vault_history_owner_select" on public.user_vault_history;
create policy "vault_history_owner_select"
  on public.user_vault_history
  for select
  using (auth.uid() = user_id);

drop policy if exists "vault_history_owner_insert" on public.user_vault_history;
create policy "vault_history_owner_insert"
  on public.user_vault_history
  for insert
  with check (auth.uid() = user_id);

-- 3. Automatic Server-Side Archive Trigger Before Every Overwrite (deduplicated + pinned search_path)
create or replace function public.archive_user_vault_before_update()
returns trigger
language plpgsql
security definer
set search_path = public, pg_catalog
as $$
begin
  if old.payload is not null
     and length(trim(old.payload)) > 0
     and old.compressed_bytes > 0
     and old.payload_hash is distinct from new.payload_hash then
    if coalesce(old.payload_hash, '') = '' or not exists (
      select 1 from public.user_vault_history h
      where h.user_id = old.user_id
        and h.payload_hash = old.payload_hash
    ) then
      insert into public.user_vault_history (
        user_id, payload, payload_hash, compressed_bytes, items_count, reason, created_at
      ) values (
        old.user_id, old.payload, old.payload_hash, old.compressed_bytes, old.items_count,
        'SERVER_PRE_UPDATE', coalesce(old.updated_at, now())
      )
      on conflict do nothing;
    end if;

    -- Retain newest 15 snapshots per user
    delete from public.user_vault_history
    where id in (
      select id from public.user_vault_history
      where user_id = old.user_id
      order by created_at desc
      offset 15
    );
  end if;

  new.revision := coalesce(old.revision, 0) + 1;
  return new;
end;
$$;

drop trigger if exists trg_archive_user_vault_before_update on public.user_vault_sync;
create trigger trg_archive_user_vault_before_update
  before update on public.user_vault_sync
  for each row
  execute function public.archive_user_vault_before_update();"""

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private fun normalizeBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().removeSuffix("/")
        return if (trimmed.isNotEmpty()) trimmed else DEFAULT_PROJECT_URL
    }

    private fun normalizeApiKey(rawKey: String): String {
        val trimmed = rawKey.trim()
        return if (trimmed.isNotEmpty()) trimmed else DEFAULT_PUBLISHABLE_KEY
    }

    private fun Request.Builder.applySupabaseHeaders(
        apiKey: String,
        accessToken: String? = null
    ): Request.Builder {
        header("apikey", apiKey)
        header("Accept", "application/json")
        if (!accessToken.isNullOrBlank()) {
            header("Authorization", "Bearer ${accessToken.trim()}")
        } else if (apiKey.startsWith("eyJ")) {
            header("Authorization", "Bearer $apiKey")
        }
        return this
    }

    private fun parseErrorMessage(rawBody: String, code: Int): String {
        if (rawBody.isBlank()) return "HTTP $code"
        return runCatching {
            val obj = JSONObject(rawBody)
            obj.optString("msg")
                .ifBlank { obj.optString("error_description") }
                .ifBlank { obj.optString("message") }
                .ifBlank { obj.optString("error") }
                .ifBlank { "HTTP $code" }
        }.getOrDefault("HTTP $code")
    }

    private fun parseErrorCode(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return runCatching {
            val obj = JSONObject(rawBody)
            obj.optString("error_code").ifBlank { obj.optString("code") }
        }.getOrDefault("")
    }

    /**
     * Strictly accepts external HTTP/HTTPS image URLs only (never data URIs, base64 blobs, or local file/content URIs).
     */
    fun sanitizeAvatarUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > 2048) return null
        val lower = trimmed.lowercase(Locale.US)
        if (lower.startsWith("data:") ||
            lower.startsWith("content:") ||
            lower.startsWith("file:") ||
            lower.contains(";base64,")
        ) {
            return null
        }
        val parsed = trimmed.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        if (parsed.host.isBlank()) return null
        return trimmed
    }

    private val USERNAME_REGEX = Regex("^[a-zA-Z0-9._-]{3,24}$")

    fun sanitizeUsername(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (!USERNAME_REGEX.matches(trimmed)) return null
        return trimmed
    }

    private fun extractUserProfile(userObj: JSONObject?): SupabaseUserProfile {
        val meta = userObj?.optJSONObject("user_metadata")
        val rawUsername = meta?.optString("username").orEmpty().trim()
        val cleanUsername = sanitizeUsername(rawUsername) ?: rawUsername.takeIf { it.isNotEmpty() && !it.contains("@") }.orEmpty()
        val url = sanitizeAvatarUrl(meta?.optString("avatar_url")).orEmpty()
        val posX = (meta?.optDouble("avatar_pos_x", 50.0) ?: 50.0).toFloat().let { if (it.isNaN()) 50f else it.coerceIn(0f, 100f) }
        val posY = (meta?.optDouble("avatar_pos_y", 50.0) ?: 50.0).toFloat().let { if (it.isNaN()) 50f else it.coerceIn(0f, 100f) }
        val zoom = (meta?.optDouble("avatar_zoom", 1.0) ?: 1.0).toFloat().let { if (it.isNaN()) 1.0f else it.coerceIn(1.0f, 3.0f) }
        val bgUrl = sanitizeAvatarUrl(meta?.optString("background_url")).orEmpty()
        val bgPosX = (meta?.optDouble("background_pos_x", 50.0) ?: 50.0).toFloat().let { if (it.isNaN()) 50f else it.coerceIn(0f, 100f) }
        val bgPosY = (meta?.optDouble("background_pos_y", 50.0) ?: 50.0).toFloat().let { if (it.isNaN()) 50f else it.coerceIn(0f, 100f) }
        val bgZoom = (meta?.optDouble("background_zoom", 1.0) ?: 1.0).toFloat().let { if (it.isNaN()) 1.0f else it.coerceIn(1.0f, 3.0f) }
        return SupabaseUserProfile(
            username = cleanUsername,
            avatarUrl = url,
            avatarPosX = posX,
            avatarPosY = posY,
            avatarZoom = zoom,
            backgroundUrl = bgUrl,
            backgroundPosX = bgPosX,
            backgroundPosY = bgPosY,
            backgroundZoom = bgZoom
        )
    }

    suspend fun isUsernameAvailable(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        username: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val cleanUsername = sanitizeUsername(username)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("Username must be 3-24 characters (letters, numbers, '.', '_', '-')")
                )
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val bodyJson = JSONObject().apply {
                put("p_username", cleanUsername)
            }.toString()

            val req = Request.Builder()
                .url("$baseUrl/rest/v1/rpc/is_username_available")
                .applySupabaseHeaders(apiKey = key)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty().trim()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException(parseErrorMessage(respBody, resp.code)))
                }
                val available = respBody.equals("true", ignoreCase = true)
                Result.success(available)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    suspend fun resolveEmailByUsername(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        username: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanUsername = username.trim()
            if (cleanUsername.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Please enter your username"))
            }
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val bodyJson = JSONObject().apply {
                put("p_username", cleanUsername)
            }.toString()

            val req = Request.Builder()
                .url("$baseUrl/rest/v1/rpc/get_email_by_username")
                .applySupabaseHeaders(apiKey = key)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty().trim()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException(parseErrorMessage(respBody, resp.code)))
                }
                val resolvedEmail = runCatching {
                    val wrapper = JSONObject("{\"v\":${respBody.ifBlank { "null" }}}")
                    if (wrapper.isNull("v")) "" else wrapper.optString("v", "").trim()
                }.getOrDefault("")
                if (resolvedEmail.isBlank() || !resolvedEmail.contains("@")) {
                    return@withContext Result.failure(
                        IllegalArgumentException("No account found with username '$cleanUsername'")
                    )
                }
                Result.success(resolvedEmail)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Sign up a new user with Unique Username, Email & Password.
     * Supports Supabase's "Confirm email" requirement cleanly.
     */
    suspend fun signUpWithEmail(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        email: String,
        password: String,
        username: String = ""
    ): Result<SupabaseAuthResult> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val cleanUsername = sanitizeUsername(username)
                ?: return@withContext Result.failure(
                    IllegalArgumentException("Username must be 3-24 characters (letters, numbers, '.', '_', '-')")
                )
            val cleanEmail = email.trim()
            if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
                return@withContext Result.failure(IllegalArgumentException("Please enter a valid email address"))
            }
            if (password.length < 6) {
                return@withContext Result.failure(IllegalArgumentException("Password must be at least 6 characters"))
            }

            // Check uniqueness before triggering auth email so duplicate usernames fail cleanly & quickly
            val availabilityRes = isUsernameAvailable(
                projectUrl = baseUrl,
                apiKey = key,
                username = cleanUsername
            )
            if (availabilityRes.isSuccess && availabilityRes.getOrNull() == false) {
                return@withContext Result.failure(
                    IllegalStateException("Username '$cleanUsername' is already taken. Please choose another.")
                )
            }

            val bodyJson = JSONObject().apply {
                put("email", cleanEmail)
                put("password", password)
                put(
                    "data",
                    JSONObject().apply {
                        put("username", cleanUsername)
                    }
                )
            }.toString()

            val request = Request.Builder()
                .url("$baseUrl/auth/v1/signup")
                .applySupabaseHeaders(apiKey = key)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errMsg = parseErrorMessage(respBody, response.code)
                    val friendlyErr = if (
                        errMsg.contains("Database error saving new user", ignoreCase = true) ||
                        errMsg.contains("duplicate key", ignoreCase = true) ||
                        errMsg.contains("profiles_username", ignoreCase = true)
                    ) {
                        "Username '$cleanUsername' is already taken or invalid. Please choose another."
                    } else {
                        errMsg
                    }
                    return@withContext Result.failure(IllegalStateException(friendlyErr))
                }

                val json = JSONObject(respBody)
                val accessToken = json.optString("access_token").trim()
                val refreshToken = json.optString("refresh_token").trim()
                val userObj = json.optJSONObject("user") ?: json
                val userId = userObj.optString("id").trim()
                val userEmail = userObj.optString("email", cleanEmail).trim()

                // Check if identities array is empty (Supabase returns empty identities if user already exists when Confirm Email is on)
                val identities = userObj.optJSONArray("identities")
                if (identities != null && identities.length() == 0 && accessToken.isEmpty()) {
                    return@withContext Result.failure(
                        IllegalStateException("This email is already registered. Please sign in or confirm your email.")
                    )
                }

                if (accessToken.isNotEmpty() && userId.isNotEmpty()) {
                    val expiresAt = json.optLong(
                        "expires_at",
                        (System.currentTimeMillis() / 1000L) + json.optLong("expires_in", 3600L)
                    )
                    val profile = extractUserProfile(userObj)
                    Result.success(
                        SupabaseAuthResult.Authenticated(
                            SupabaseSession(
                                accessToken = accessToken,
                                refreshToken = refreshToken,
                                userId = userId,
                                email = userEmail,
                                username = profile.username.ifBlank { cleanUsername },
                                emailConfirmed = true,
                                expiresAtEpochSec = expiresAt,
                                avatarUrl = profile.avatarUrl,
                                avatarPosX = profile.avatarPosX,
                                avatarPosY = profile.avatarPosY,
                                avatarZoom = profile.avatarZoom,
                                backgroundUrl = profile.backgroundUrl,
                                backgroundPosX = profile.backgroundPosX,
                                backgroundPosY = profile.backgroundPosY,
                                backgroundZoom = profile.backgroundZoom
                            )
                        )
                    )
                } else {
                    Result.success(
                        SupabaseAuthResult.ConfirmationRequired(
                            email = userEmail,
                            userId = userId,
                            message = "Confirmation email sent to $userEmail! Please open your email to confirm your account (or enter the verification code below), then Sign In."
                        )
                    )
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Sign in with either a Username or an Email address.
     */
    suspend fun signInWithIdentifier(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        identifier: String,
        password: String
    ): Result<SupabaseAuthResult> = withContext(Dispatchers.IO) {
        val cleanInput = identifier.trim()
        if (cleanInput.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Please enter your username or email address"))
        }
        if (password.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Please enter your password"))
        }
        if (cleanInput.contains("@")) {
            return@withContext signInWithEmail(
                projectUrl = projectUrl,
                apiKey = apiKey,
                email = cleanInput,
                password = password
            )
        }

        val emailRes = resolveEmailByUsername(
            projectUrl = projectUrl,
            apiKey = apiKey,
            username = cleanInput
        )
        if (emailRes.isFailure) {
            return@withContext Result.failure(
                emailRes.exceptionOrNull() ?: IllegalArgumentException("No account found with username '$cleanInput'")
            )
        }

        val resolvedEmail = emailRes.getOrThrow()
        val authRes = signInWithEmail(
            projectUrl = projectUrl,
            apiKey = apiKey,
            email = resolvedEmail,
            password = password
        )
        if (authRes.isFailure) {
            val rawMsg = authRes.exceptionOrNull()?.message.orEmpty()
            val cleanMsg = if (rawMsg.contains("Invalid login credentials", ignoreCase = true)) {
                "Invalid username or password."
            } else {
                rawMsg
            }
            return@withContext Result.failure(IllegalStateException(cleanMsg))
        }
        return@withContext when (val outcome = authRes.getOrThrow()) {
            is SupabaseAuthResult.Authenticated -> {
                val s = outcome.session
                Result.success(
                    SupabaseAuthResult.Authenticated(
                        s.copy(username = s.username.ifBlank { cleanInput })
                    )
                )
            }
            is SupabaseAuthResult.ConfirmationRequired -> Result.success(outcome)
        }
    }

    /**
     * Sign in an existing user with Email & Password.
     * Detects unconfirmed emails (`email_not_confirmed`) so the UI can guide the user or resend confirmation.
     */
    suspend fun signInWithEmail(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        email: String,
        password: String
    ): Result<SupabaseAuthResult> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val cleanEmail = email.trim()
            if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
                return@withContext Result.failure(IllegalArgumentException("Please enter a valid email address"))
            }
            if (password.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Please enter your password"))
            }

            val bodyJson = JSONObject().apply {
                put("email", cleanEmail)
                put("password", password)
            }.toString()

            val request = Request.Builder()
                .url("$baseUrl/auth/v1/token?grant_type=password")
                .applySupabaseHeaders(apiKey = key)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errCode = parseErrorCode(respBody)
                    val errMsg = parseErrorMessage(respBody, response.code)
                    if (errCode.equals("email_not_confirmed", ignoreCase = true) ||
                        errMsg.contains("Email not confirmed", ignoreCase = true)
                    ) {
                        return@withContext Result.success(
                            SupabaseAuthResult.ConfirmationRequired(
                                email = cleanEmail,
                                userId = "",
                                message = "Email ($cleanEmail) is awaiting confirmation. Click the confirmation link in your email inbox (or enter the verification code) and try again."
                            )
                        )
                    }
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }

                val json = JSONObject(respBody)
                val accessToken = json.optString("access_token").trim()
                val refreshToken = json.optString("refresh_token").trim()
                val userObj = json.optJSONObject("user")
                val userId = userObj?.optString("id").orEmpty().trim()
                val userEmail = userObj?.optString("email", cleanEmail).orEmpty().trim().ifEmpty { cleanEmail }
                val expiresAt = json.optLong(
                    "expires_at",
                    (System.currentTimeMillis() / 1000L) + json.optLong("expires_in", 3600L)
                )

                if (accessToken.isEmpty() || userId.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("Invalid session response from Supabase"))
                }

                val profile = extractUserProfile(userObj)
                Result.success(
                    SupabaseAuthResult.Authenticated(
                        SupabaseSession(
                            accessToken = accessToken,
                            refreshToken = refreshToken,
                            userId = userId,
                            email = userEmail,
                            username = profile.username,
                            emailConfirmed = true,
                            expiresAtEpochSec = expiresAt,
                            avatarUrl = profile.avatarUrl,
                            avatarPosX = profile.avatarPosX,
                            avatarPosY = profile.avatarPosY,
                            avatarZoom = profile.avatarZoom,
                            backgroundUrl = profile.backgroundUrl,
                            backgroundPosX = profile.backgroundPosX,
                            backgroundPosY = profile.backgroundPosY,
                            backgroundZoom = profile.backgroundZoom
                        )
                    )
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Verify a 6-digit signup confirmation OTP code if the user received a code in their email.
     */
    suspend fun verifyEmailOtp(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        email: String,
        otpToken: String
    ): Result<SupabaseSession> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val cleanEmail = email.trim()
            val cleanToken = otpToken.trim()
            if (cleanToken.isEmpty()) {
                return@withContext Result.failure(IllegalArgumentException("Enter the verification code from your email"))
            }

            val bodyJson = JSONObject().apply {
                put("type", "signup")
                put("email", cleanEmail)
                put("token", cleanToken)
            }.toString()

            val request = Request.Builder()
                .url("$baseUrl/auth/v1/verify")
                .applySupabaseHeaders(apiKey = key)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(parseErrorMessage(respBody, response.code))
                    )
                }

                val json = JSONObject(respBody)
                val accessToken = json.optString("access_token").trim()
                val refreshToken = json.optString("refresh_token").trim()
                val userObj = json.optJSONObject("user")
                val userId = userObj?.optString("id").orEmpty().trim()
                val userEmail = userObj?.optString("email", cleanEmail).orEmpty().trim().ifEmpty { cleanEmail }
                val expiresAt = json.optLong(
                    "expires_at",
                    (System.currentTimeMillis() / 1000L) + json.optLong("expires_in", 3600L)
                )

                if (accessToken.isEmpty() || userId.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("Verification succeeded. Please Sign In now."))
                }

                val profile = extractUserProfile(userObj)
                Result.success(
                    SupabaseSession(
                        accessToken = accessToken,
                        refreshToken = refreshToken,
                        userId = userId,
                        email = userEmail,
                        username = profile.username,
                        emailConfirmed = true,
                        expiresAtEpochSec = expiresAt,
                        avatarUrl = profile.avatarUrl,
                        avatarPosX = profile.avatarPosX,
                        avatarPosY = profile.avatarPosY,
                        avatarZoom = profile.avatarZoom,
                        backgroundUrl = profile.backgroundUrl,
                        backgroundPosX = profile.backgroundPosX,
                        backgroundPosY = profile.backgroundPosY,
                        backgroundZoom = profile.backgroundZoom
                    )
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Resend the signup confirmation email.
     */
    suspend fun resendConfirmationEmail(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        email: String
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val cleanEmail = email.trim()
            if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
                return@withContext Result.failure(IllegalArgumentException("Enter a valid email address first"))
            }

            val bodyJson = JSONObject().apply {
                put("type", "signup")
                put("email", cleanEmail)
            }.toString()

            val request = Request.Builder()
                .url("$baseUrl/auth/v1/resend")
                .applySupabaseHeaders(apiKey = key)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(parseErrorMessage(respBody, response.code))
                    )
                }
                Result.success("Confirmation email resent to $cleanEmail. Please check your Inbox and Spam folder.")
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Refresh an expired or expiring Supabase session using the stored refresh_token.
     */
    suspend fun refreshSession(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        refreshToken: String
    ): Result<SupabaseSession> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            if (refreshToken.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("Missing refresh token"))
            }

            val bodyJson = JSONObject().apply {
                put("refresh_token", refreshToken.trim())
            }.toString()

            val request = Request.Builder()
                .url("$baseUrl/auth/v1/token?grant_type=refresh_token")
                .applySupabaseHeaders(apiKey = key)
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(request).execute().use { response ->
                val respBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException(parseErrorMessage(respBody, response.code))
                    )
                }
                val json = JSONObject(respBody)
                val newAccess = json.optString("access_token").trim()
                val newRefresh = json.optString("refresh_token", refreshToken).trim()
                val userObj = json.optJSONObject("user")
                val userId = userObj?.optString("id").orEmpty().trim()
                val userEmail = userObj?.optString("email").orEmpty().trim()
                val expiresAt = json.optLong(
                    "expires_at",
                    (System.currentTimeMillis() / 1000L) + json.optLong("expires_in", 3600L)
                )
                if (newAccess.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("Empty access token on refresh"))
                }
                val profile = extractUserProfile(userObj)
                Result.success(
                    SupabaseSession(
                        accessToken = newAccess,
                        refreshToken = newRefresh,
                        userId = userId,
                        email = userEmail,
                        username = profile.username,
                        emailConfirmed = true,
                        expiresAtEpochSec = expiresAt,
                        avatarUrl = profile.avatarUrl,
                        avatarPosX = profile.avatarPosX,
                        avatarPosY = profile.avatarPosY,
                        avatarZoom = profile.avatarZoom,
                        backgroundUrl = profile.backgroundUrl,
                        backgroundPosX = profile.backgroundPosX,
                        backgroundPosY = profile.backgroundPosY,
                        backgroundZoom = profile.backgroundZoom
                    )
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    suspend fun signOut(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String
    ) = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val request = Request.Builder()
                .url("$baseUrl/auth/v1/logout")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                .build()
            NetworkClient.okHttpClient.newCall(request).execute().close()
        }
    }

    /**
     * Fetches the authenticated user's profile avatar URL & framing from `user_metadata`.
     */
    suspend fun fetchUserProfile(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String
    ): Result<SupabaseUserProfile> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val req = Request.Builder()
                .url("$baseUrl/auth/v1/user")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .get()
                .build()
            var profile = NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException(parseErrorMessage(body, resp.code)))
                }
                val json = if (body.isNotBlank()) JSONObject(body) else JSONObject()
                val userId = json.optString("id").trim()
                extractUserProfile(json) to userId
            }

            if (profile.first.username.isBlank() && profile.second.isNotBlank()) {
                val encodedUid = URLEncoder.encode(profile.second, "UTF-8")
                val tableReq = Request.Builder()
                    .url("$baseUrl/rest/v1/profiles?id=eq.$encodedUid&select=username&limit=1")
                    .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                    .get()
                    .build()
                runCatching {
                    NetworkClient.okHttpClient.newCall(tableReq).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (resp.isSuccessful && body.trim().startsWith("[")) {
                            val arr = JSONArray(body)
                            if (arr.length() > 0) {
                                val dbUsername = arr.getJSONObject(0).optString("username").trim()
                                if (dbUsername.isNotEmpty()) {
                                    profile = profile.first.copy(username = dbUsername) to profile.second
                                }
                            }
                        }
                    }
                }
            }

            Result.success(profile.first)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Saves or clears profile avatar and/or background URLs and crop framing in `user_metadata`
     * using external HTTP/HTTPS URLs only. Full image file uploads and base64/data URIs are rejected.
     */
    suspend fun updateUserProfileMedia(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String,
        avatarUrl: String,
        avatarPosX: Float = 50f,
        avatarPosY: Float = 50f,
        avatarZoom: Float = 1.0f,
        backgroundUrl: String,
        backgroundPosX: Float = 50f,
        backgroundPosY: Float = 50f,
        backgroundZoom: Float = 1.0f
    ): Result<SupabaseUserProfile> = withContext(Dispatchers.IO) {
        try {
            val trimmedAvatar = avatarUrl.trim()
            val validatedAvatarUrl = if (trimmedAvatar.isEmpty()) {
                ""
            } else {
                sanitizeAvatarUrl(trimmedAvatar)
                    ?: return@withContext Result.failure(
                        IllegalArgumentException("Profile URL must be a valid HTTP/HTTPS image link.")
                    )
            }
            val trimmedBg = backgroundUrl.trim()
            val validatedBgUrl = if (trimmedBg.isEmpty()) {
                ""
            } else {
                sanitizeAvatarUrl(trimmedBg)
                    ?: return@withContext Result.failure(
                        IllegalArgumentException("Background URL must be a valid HTTP/HTTPS image link.")
                    )
            }

            val safeAvatarX = if (validatedAvatarUrl.isEmpty()) 50f else avatarPosX.coerceIn(0f, 100f)
            val safeAvatarY = if (validatedAvatarUrl.isEmpty()) 50f else avatarPosY.coerceIn(0f, 100f)
            val safeAvatarZoom = if (validatedAvatarUrl.isEmpty()) 1.0f else avatarZoom.coerceIn(1.0f, 3.0f)

            val safeBgX = if (validatedBgUrl.isEmpty()) 50f else backgroundPosX.coerceIn(0f, 100f)
            val safeBgY = if (validatedBgUrl.isEmpty()) 50f else backgroundPosY.coerceIn(0f, 100f)
            val safeBgZoom = if (validatedBgUrl.isEmpty()) 1.0f else backgroundZoom.coerceIn(1.0f, 3.0f)

            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val bodyJson = JSONObject().apply {
                put(
                    "data",
                    JSONObject().apply {
                        put("avatar_url", validatedAvatarUrl)
                        put("avatar_pos_x", safeAvatarX.toDouble())
                        put("avatar_pos_y", safeAvatarY.toDouble())
                        put("avatar_zoom", safeAvatarZoom.toDouble())
                        put("background_url", validatedBgUrl)
                        put("background_pos_x", safeBgX.toDouble())
                        put("background_pos_y", safeBgY.toDouble())
                        put("background_zoom", safeBgZoom.toDouble())
                    }
                )
            }.toString()

            val req = Request.Builder()
                .url("$baseUrl/auth/v1/user")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .put(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException(parseErrorMessage(body, resp.code)))
                }
                val parsed = runCatching { extractUserProfile(JSONObject(body)) }.getOrNull()
                Result.success(
                    parsed ?: SupabaseUserProfile(
                        avatarUrl = validatedAvatarUrl,
                        avatarPosX = safeAvatarX,
                        avatarPosY = safeAvatarY,
                        avatarZoom = safeAvatarZoom,
                        backgroundUrl = validatedBgUrl,
                        backgroundPosX = safeBgX,
                        backgroundPosY = safeBgY,
                        backgroundZoom = safeBgZoom
                    )
                )
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Re-authenticates the account password with Supabase first, then deletes all uploaded vault
     * backup data from both `public.user_vault_sync` and `user_metadata`.
     */
    suspend fun verifyPasswordForSession(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        email: String,
        password: String
    ): Result<SupabaseSession> = withContext(Dispatchers.IO) {
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Account email is missing"))
        }
        if (password.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Please enter your account password"))
        }
        val signInRes = signInWithEmail(
            projectUrl = projectUrl,
            apiKey = apiKey,
            email = cleanEmail,
            password = password
        )
        if (signInRes.isFailure) {
            val rawMsg = signInRes.exceptionOrNull()?.message.orEmpty()
            val friendlyMsg = if (rawMsg.contains("Invalid login credentials", ignoreCase = true)) {
                "Incorrect account password. Please try again."
            } else {
                rawMsg.ifBlank { "Password verification failed" }
            }
            return@withContext Result.failure(IllegalArgumentException(friendlyMsg))
        }
        when (val authRes = signInRes.getOrThrow()) {
            is SupabaseAuthResult.Authenticated -> Result.success(authRes.session)
            is SupabaseAuthResult.ConfirmationRequired ->
                Result.failure(IllegalStateException(authRes.message))
        }
    }

    /**
     * Permanently deletes the authenticated user's own account via `public.delete_own_account()`.
     */
    suspend fun deleteOwnAccount(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val req = Request.Builder()
                .url("$baseUrl/rest/v1/rpc/delete_own_account")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .post("{}".toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val isMissingRpc = body.contains("PGRST202") ||
                        body.contains("42883") ||
                        body.contains("Could not find the function", ignoreCase = true)
                    val msg = if (isMissingRpc) {
                        "Account deletion function (delete_own_account) was not found in Supabase SQL."
                    } else {
                        parseErrorMessage(body, resp.code)
                    }
                    return@withContext Result.failure(IllegalStateException(msg))
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    private fun isMissingTableError(code: Int, body: String): Boolean {
        if (code == 404 && (body.contains("PGRST205") || body.contains("Could not find the table", ignoreCase = true))) {
            return true
        }
        return body.contains("42P01") ||
            body.contains("PGRST205") ||
            body.contains("Could not find the table", ignoreCase = true) ||
            body.contains("relation \"public.user_vault_", ignoreCase = true)
    }

    /**
     * Strictly probes the cloud backup state without swallowing HTTP/network/RLS/header errors.
     * Returns [CloudVaultProbeResult.ConfirmedEmpty] ONLY when both the primary table and legacy
     * metadata endpoints explicitly confirm HTTP 200 with zero backup rows.
     */
    suspend fun probeCloudVaultMeta(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String,
        userId: String
    ): CloudVaultProbeResult = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val encodedUid = URLEncoder.encode(userId.trim(), "UTF-8")

            // 1. Probe dedicated table `public.user_vault_sync` first
            val tableUrl =
                "$baseUrl/rest/v1/user_vault_sync?user_id=eq.$encodedUid&select=payload_hash,compressed_bytes,raw_bytes,items_count,updated_at&limit=1"
            val tableReq = Request.Builder()
                .url(tableUrl)
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .get()
                .build()

            var tableMissing = false
            NetworkClient.okHttpClient.newCall(tableReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                when {
                    resp.code == 401 -> {
                        return@withContext CloudVaultProbeResult.AuthExpired(parseErrorMessage(body, resp.code))
                    }
                    resp.isSuccessful -> {
                        val trimmed = body.trim()
                        if (!trimmed.startsWith("[")) {
                            return@withContext CloudVaultProbeResult.TransientError(
                                "Unexpected response from cloud vault table",
                                resp.code
                            )
                        }
                        val arr = JSONArray(trimmed)
                        if (arr.length() > 0) {
                            val row = arr.getJSONObject(0)
                            val compBytes = row.optInt("compressed_bytes", 0)
                            val hash = row.optString("payload_hash")
                            if (compBytes > 0 || hash.isNotBlank()) {
                                return@withContext CloudVaultProbeResult.Found(
                                    SupabaseCloudVaultMeta(
                                        payloadHash = hash,
                                        compressedBytes = compBytes,
                                        rawBytes = row.optInt("raw_bytes", 0),
                                        itemsCount = row.optInt("items_count", 0),
                                        updatedAtEpochMs = parseIsoTimestamp(row.optString("updated_at")),
                                        storageBackend = "table"
                                    )
                                )
                            }
                        }
                        // HTTP 200 with empty array [] -> check legacy user_metadata before confirming empty
                    }
                    isMissingTableError(resp.code, body) -> {
                        tableMissing = true
                    }
                    else -> {
                        // CRITICAL: Never swallow 400/403/413/429/431/5xx errors as "empty cloud"!
                        return@withContext CloudVaultProbeResult.TransientError(
                            parseErrorMessage(body, resp.code),
                            resp.code
                        )
                    }
                }
            }

            // 2. Check legacy `/auth/v1/user` user_metadata (read-only migration compatibility)
            val userReq = Request.Builder()
                .url("$baseUrl/auth/v1/user")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .get()
                .build()

            NetworkClient.okHttpClient.newCall(userReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    return@withContext CloudVaultProbeResult.AuthExpired(parseErrorMessage(body, resp.code))
                }
                if (!resp.isSuccessful) {
                    return@withContext CloudVaultProbeResult.TransientError(
                        parseErrorMessage(body, resp.code),
                        resp.code
                    )
                }
                if (body.isNotBlank()) {
                    val json = JSONObject(body)
                    val meta = json.optJSONObject("user_metadata")
                    val compBytes = meta?.optInt("vault_v3_compressed_bytes", 0) ?: 0
                    val payloadStr = meta?.optString("vault_v3_payload").orEmpty().trim()
                    if (meta != null && payloadStr.isNotEmpty() && (compBytes > 0 || payloadStr.length > 2)) {
                        return@withContext CloudVaultProbeResult.Found(
                            SupabaseCloudVaultMeta(
                                payloadHash = meta.optString("vault_v3_hash"),
                                compressedBytes = compBytes.takeIf { it > 0 } ?: payloadStr.toByteArray(Charsets.UTF_8).size,
                                rawBytes = meta.optInt("vault_v3_raw_bytes", 0),
                                itemsCount = meta.optInt("vault_v3_items_count", 0),
                                updatedAtEpochMs = meta.optLong("vault_v3_updated_at", 0L),
                                storageBackend = if (tableMissing) "user_metadata" else "user_metadata_legacy"
                            )
                        )
                    }
                }
            }

            CloudVaultProbeResult.ConfirmedEmpty
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            CloudVaultProbeResult.TransientError(e.message ?: "Network error while checking cloud backup")
        }
    }

    private fun parseRemoteSnapshotsFromUserMeta(meta: JSONObject?): List<SupabaseRemoteSnapshot> {
        val rawStr = meta?.optString("vault_v3_snapshots").orEmpty().trim()
        if (rawStr.isEmpty() || !rawStr.startsWith("[")) return emptyList()
        return runCatching {
            val arr = JSONArray(rawStr)
            val result = ArrayList<SupabaseRemoteSnapshot>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val payload = obj.optString("p").trim()
                if (payload.isEmpty()) continue
                result.add(
                    SupabaseRemoteSnapshot(
                        id = obj.optString("id").ifBlank { "cloud_${obj.optLong("ts", 0L)}_$i" },
                        createdAtMs = obj.optLong("ts", 0L),
                        payloadHash = obj.optString("h"),
                        compressedBytes = obj.optInt("cb", payload.toByteArray(Charsets.UTF_8).size),
                        itemsCount = obj.optInt("ic", 0),
                        linksCount = obj.optInt("lc", 0),
                        actorsCount = obj.optInt("ac", 0),
                        studiosCount = obj.optInt("sc", 0),
                        savedScenesCount = obj.optInt("ssc", 0),
                        historyCount = obj.optInt("hc", 0),
                        payload = payload
                    )
                )
            }
            result.sortedByDescending { it.createdAtMs }
        }.getOrDefault(emptyList())
    }

    /**
     * Inserts a snapshot into `public.user_vault_history` if the optional history table exists.
     * Never throws or blocks primary sync when the optional SQL table has not been installed yet.
     */
    private fun archiveSnapshotToHistoryTable(
        baseUrl: String,
        apiKey: String,
        accessToken: String,
        userId: String,
        snapshot: SupabaseRemoteSnapshot,
        reason: String
    ): Boolean {
        if (snapshot.payload.isBlank() || userId.isBlank()) return false
        return runCatching {
            val row = JSONObject().apply {
                put("user_id", userId.trim())
                put("payload", snapshot.payload)
                put("payload_hash", snapshot.payloadHash)
                put("compressed_bytes", snapshot.compressedBytes)
                put("items_count", snapshot.itemsCount)
                put("links_count", snapshot.linksCount)
                put("actors_count", snapshot.actorsCount)
                put("studios_count", snapshot.studiosCount)
                put("saved_scenes_count", snapshot.savedScenesCount)
                put("history_count", snapshot.historyCount)
                put("reason", reason)
                if (snapshot.createdAtMs > 0L) {
                    put("created_at", formatIsoTimestamp(snapshot.createdAtMs))
                }
            }.toString()

            val req = Request.Builder()
                .url("$baseUrl/rest/v1/user_vault_history")
                .applySupabaseHeaders(apiKey = apiKey, accessToken = accessToken)
                .header("Prefer", "return=minimal")
                .post(row.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                // HTTP 409 means identical (user_id, payload_hash) already archived — treat as idempotent success
                resp.isSuccessful || resp.code == 409
            }
        }.getOrDefault(false)
    }

    /**
     * Two-phase differential snapshot fetch:
     * 1. Queries lightweight metadata headers ONLY (~150 B/row, zero payload blobs).
     * 2. Downloads full `payload` ONLY for snapshots whose `payload_hash` is missing from [knownLocalHashes].
     */
    private fun fetchHistoryTableSnapshotsInternal(
        baseUrl: String,
        apiKey: String,
        accessToken: String,
        userId: String,
        knownLocalHashes: Set<String> = emptySet()
    ): Pair<Boolean, List<SupabaseRemoteSnapshot>> {
        if (userId.isBlank()) return false to emptyList()
        return runCatching {
            val encodedUid = URLEncoder.encode(userId.trim(), "UTF-8")
            val metaUrl =
                "$baseUrl/rest/v1/user_vault_history?user_id=eq.$encodedUid&select=id,payload_hash,compressed_bytes,items_count,links_count,actors_count,studios_count,saved_scenes_count,history_count,created_at&order=created_at.desc&limit=$MAX_HISTORY_TABLE_SNAPSHOTS"
            val metaReq = Request.Builder()
                .url(metaUrl)
                .applySupabaseHeaders(apiKey = keyOrDefault(apiKey), accessToken = accessToken)
                .get()
                .build()

            data class SnapshotHeader(
                val id: String,
                val createdAtMs: Long,
                val payloadHash: String,
                val compressedBytes: Int,
                val itemsCount: Int,
                val linksCount: Int,
                val actorsCount: Int,
                val studiosCount: Int,
                val savedScenesCount: Int,
                val historyCount: Int
            )

            val headers = ArrayList<SnapshotHeader>()
            NetworkClient.okHttpClient.newCall(metaReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty().trim()
                if (!resp.isSuccessful || !body.startsWith("[")) {
                    return@runCatching false to emptyList()
                }
                val arr = JSONArray(body)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    headers.add(
                        SnapshotHeader(
                            id = id,
                            createdAtMs = parseIsoTimestamp(obj.optString("created_at")),
                            payloadHash = obj.optString("payload_hash").trim(),
                            compressedBytes = obj.optInt("compressed_bytes", 0),
                            itemsCount = obj.optInt("items_count", 0),
                            linksCount = obj.optInt("links_count", 0),
                            actorsCount = obj.optInt("actors_count", 0),
                            studiosCount = obj.optInt("studios_count", 0),
                            savedScenesCount = obj.optInt("saved_scenes_count", 0),
                            historyCount = obj.optInt("history_count", 0)
                        )
                    )
                }
            }

            if (headers.isEmpty()) return@runCatching true to emptyList()

            val missingIds = headers
                .filter { h -> h.payloadHash.isBlank() || h.payloadHash !in knownLocalHashes }
                .map { it.id }

            if (missingIds.isEmpty()) {
                return@runCatching true to emptyList()
            }

            val payloadById = HashMap<String, String>(missingIds.size)
            val inFilter = missingIds.joinToString(",") { URLEncoder.encode(it, "UTF-8") }
            val payloadUrl =
                "$baseUrl/rest/v1/user_vault_history?user_id=eq.$encodedUid&id=in.($inFilter)&select=id,payload"
            val payloadReq = Request.Builder()
                .url(payloadUrl)
                .applySupabaseHeaders(apiKey = keyOrDefault(apiKey), accessToken = accessToken)
                .get()
                .build()

            NetworkClient.okHttpClient.newCall(payloadReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty().trim()
                if (resp.isSuccessful && body.startsWith("[")) {
                    val arr = JSONArray(body)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        val payload = obj.optString("payload").trim()
                        if (id.isNotEmpty() && payload.isNotEmpty()) {
                            payloadById[id] = payload
                        }
                    }
                }
            }

            val list = ArrayList<SupabaseRemoteSnapshot>(missingIds.size)
            for (h in headers) {
                val payload = payloadById[h.id] ?: continue
                list.add(
                    SupabaseRemoteSnapshot(
                        id = h.id,
                        createdAtMs = h.createdAtMs,
                        payloadHash = h.payloadHash,
                        compressedBytes = h.compressedBytes.takeIf { it > 0 } ?: payload.toByteArray(Charsets.UTF_8).size,
                        itemsCount = h.itemsCount,
                        linksCount = h.linksCount,
                        actorsCount = h.actorsCount,
                        studiosCount = h.studiosCount,
                        savedScenesCount = h.savedScenesCount,
                        historyCount = h.historyCount,
                        payload = payload
                    )
                )
            }
            true to list.sortedByDescending { it.createdAtMs }
        }.getOrDefault(false to emptyList())
    }

    private fun keyOrDefault(apiKey: String): String = normalizeApiKey(apiKey)

    private fun fetchCurrentTablePayloadOnly(
        baseUrl: String,
        apiKey: String,
        accessToken: String,
        userId: String
    ): SupabaseDownloadOutcome? {
        if (userId.isBlank()) return null
        return runCatching {
            val encodedUid = URLEncoder.encode(userId.trim(), "UTF-8")
            val tableUrl =
                "$baseUrl/rest/v1/user_vault_sync?user_id=eq.$encodedUid&select=payload,payload_hash,compressed_bytes,raw_bytes,items_count,updated_at&limit=1"
            val req = Request.Builder()
                .url(tableUrl)
                .applySupabaseHeaders(apiKey = apiKey, accessToken = accessToken)
                .get()
                .build()
            NetworkClient.okHttpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty().trim()
                if (!resp.isSuccessful || !body.startsWith("[")) return@runCatching null
                val arr = JSONArray(body)
                if (arr.length() == 0) return@runCatching null
                val row = arr.getJSONObject(0)
                val payload = row.optString("payload").trim()
                if (payload.isEmpty()) return@runCatching null
                val compBytes = row.optInt("compressed_bytes", payload.toByteArray(Charsets.UTF_8).size)
                SupabaseDownloadOutcome(
                    payload = payload,
                    payloadHash = row.optString("payload_hash"),
                    compressedBytes = compBytes,
                    rawBytes = row.optInt("raw_bytes", compBytes),
                    itemsCount = row.optInt("items_count", 0),
                    storageBackend = "table",
                    updatedAtEpochMs = parseIsoTimestamp(row.optString("updated_at")),
                    remoteSnapshots = emptyList()
                )
            }
        }.getOrNull()
    }

    /**
     * Auto-heals bloated JWTs caused by legacy builds storing `vault_v3_payload` or `vault_v3_snapshots`
     * inside `auth.users.raw_user_meta_data`.
     * Migrates any legacy payload safely to `public.user_vault_sync` first, archives legacy snapshots
     * into `public.user_vault_history` (best-effort), and clears `vault_v3_*` metadata keys with NULL
     * only once data is confirmed safely stored in the table.
     *
     * @return true if legacy user_metadata was cleaned (caller may refresh session for a clean small JWT).
     */
    suspend fun migrateAndCleanLegacyUserMetadataIfNeeded(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String,
        userId: String
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)

            val userReq = Request.Builder()
                .url("$baseUrl/auth/v1/user")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .get()
                .build()

            var legacyPayload = ""
            var legacyHash = ""
            var legacyCompBytes = 0
            var legacyRawBytes = 0
            var legacyItemsCount = 0
            var legacyUpdatedAt = 0L
            var legacySnapshots: List<SupabaseRemoteSnapshot> = emptyList()
            var hasAnyLegacyVaultKey = false

            NetworkClient.okHttpClient.newCall(userReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful || body.isBlank()) {
                    return@withContext Result.success(false)
                }
                val meta = JSONObject(body).optJSONObject("user_metadata") ?: return@withContext Result.success(false)
                legacyPayload = meta.optString("vault_v3_payload").orEmpty().trim()
                legacyHash = meta.optString("vault_v3_hash").orEmpty()
                legacyCompBytes = meta.optInt("vault_v3_compressed_bytes", 0)
                legacyRawBytes = meta.optInt("vault_v3_raw_bytes", 0)
                legacyItemsCount = meta.optInt("vault_v3_items_count", 0)
                legacyUpdatedAt = meta.optLong("vault_v3_updated_at", 0L)
                legacySnapshots = parseRemoteSnapshotsFromUserMeta(meta)
                hasAnyLegacyVaultKey = legacyPayload.isNotEmpty() ||
                    legacySnapshots.isNotEmpty() ||
                    meta.optString("vault_v3_snapshots").orEmpty().isNotBlank()
            }

            if (!hasAnyLegacyVaultKey) {
                return@withContext Result.success(false)
            }

            // Best-effort copy of legacy snapshots into `user_vault_history`
            for (snap in legacySnapshots) {
                archiveSnapshotToHistoryTable(
                    baseUrl = baseUrl,
                    apiKey = key,
                    accessToken = accessToken,
                    userId = userId,
                    snapshot = snap,
                    reason = "MIGRATED_FROM_META"
                )
            }

            // Ensure `user_vault_sync` table has a row before clearing `vault_v3_payload` from user_metadata
            var canClearPayloadKey = legacyPayload.isEmpty()
            if (legacyPayload.isNotEmpty()) {
                val encodedUid = URLEncoder.encode(userId.trim(), "UTF-8")
                val checkReq = Request.Builder()
                    .url("$baseUrl/rest/v1/user_vault_sync?user_id=eq.$encodedUid&select=payload_hash,compressed_bytes&limit=1")
                    .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                    .get()
                    .build()

                var tableHasBackup = false
                var tableAccessible = false
                NetworkClient.okHttpClient.newCall(checkReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty().trim()
                    if (resp.isSuccessful && body.startsWith("[")) {
                        tableAccessible = true
                        val arr = JSONArray(body)
                        if (arr.length() > 0 && arr.getJSONObject(0).optInt("compressed_bytes", 0) > 0) {
                            tableHasBackup = true
                        }
                    }
                }

                if (tableHasBackup) {
                    canClearPayloadKey = true
                } else if (tableAccessible) {
                    val rowJson = JSONObject().apply {
                        put("user_id", userId.trim())
                        put("payload", legacyPayload)
                        put("payload_hash", legacyHash)
                        put("compressed_bytes", legacyCompBytes.takeIf { it > 0 } ?: legacyPayload.toByteArray(Charsets.UTF_8).size)
                        put("raw_bytes", legacyRawBytes.takeIf { it > 0 } ?: legacyCompBytes)
                        put("items_count", legacyItemsCount)
                        put("updated_at", formatIsoTimestamp(legacyUpdatedAt.takeIf { it > 0L } ?: System.currentTimeMillis()))
                    }.toString()
                    val migrateReq = Request.Builder()
                        .url("$baseUrl/rest/v1/user_vault_sync?on_conflict=user_id")
                        .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                        .header("Prefer", "resolution=merge-duplicates,return=minimal")
                        .post(rowJson.toRequestBody(JSON_MEDIA_TYPE))
                        .build()
                    NetworkClient.okHttpClient.newCall(migrateReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            canClearPayloadKey = true
                        }
                    }
                }
            }

            // Always remove bloated `vault_v3_snapshots` from user_metadata; remove payload keys only when safe
            val cleanupData = JSONObject().apply {
                put("vault_v3_snapshots", JSONObject.NULL)
                if (canClearPayloadKey) {
                    put("vault_v3_payload", JSONObject.NULL)
                    put("vault_v3_hash", JSONObject.NULL)
                    put("vault_v3_compressed_bytes", JSONObject.NULL)
                    put("vault_v3_raw_bytes", JSONObject.NULL)
                    put("vault_v3_items_count", JSONObject.NULL)
                    put("vault_v3_updated_at", JSONObject.NULL)
                }
            }
            val cleanReq = Request.Builder()
                .url("$baseUrl/auth/v1/user")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .put(JSONObject().apply { put("data", cleanupData) }.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(cleanReq).execute().use { resp ->
                Result.success(resp.isSuccessful)
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    suspend fun fetchCloudSnapshots(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String,
        userId: String = "",
        knownLocalHashes: Set<String> = emptySet()
    ): Result<List<SupabaseRemoteSnapshot>> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val combined = LinkedHashMap<String, SupabaseRemoteSnapshot>()

            // 1. Primary source: dedicated `public.user_vault_history` table (differential header-first fetch)
            var historyTableAvailable = false
            if (userId.isNotBlank()) {
                val (tableOk, tableSnaps) = fetchHistoryTableSnapshotsInternal(
                    baseUrl = baseUrl,
                    apiKey = key,
                    accessToken = accessToken,
                    userId = userId,
                    knownLocalHashes = knownLocalHashes
                )
                historyTableAvailable = tableOk
                for (snap in tableSnaps) {
                    combined[snap.payloadHash.ifBlank { snap.id }] = snap
                }
            }

            // 2. Legacy fallback ONLY when `user_vault_history` table is unavailable (saves redundant `/auth/v1/user` call)
            if (!historyTableAvailable) {
                val userReq = Request.Builder()
                    .url("$baseUrl/auth/v1/user")
                    .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                    .get()
                    .build()
                NetworkClient.okHttpClient.newCall(userReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful && combined.isEmpty()) {
                        return@withContext Result.failure(IllegalStateException(parseErrorMessage(body, resp.code)))
                    }
                    if (resp.isSuccessful && body.isNotBlank()) {
                        val json = JSONObject(body)
                        val meta = json.optJSONObject("user_metadata")
                        for (snap in parseRemoteSnapshotsFromUserMeta(meta)) {
                            if (snap.payloadHash.isBlank() || snap.payloadHash !in knownLocalHashes) {
                                combined.putIfAbsent(snap.payloadHash.ifBlank { snap.id }, snap)
                            }
                        }
                    }
                }
            }

            Result.success(combined.values.sortedByDescending { it.createdAtMs })
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Uploads the ultra-compact GZIP backup to Supabase with Zero-Loss protections:
     * 1. Strictly probes cloud state (never ignores probe errors).
     * 2. Enforces Optimistic Concurrency (Compare-And-Swap via `expectedPreviousHash`).
     * 3. Blocks empty-library overwrites against populated cloud backups unless `forceUpload = true`.
     * 4. Archives the previous cloud backup into `public.user_vault_history` (never bloats `user_metadata` JWT!).
     * 5. Stores exclusively in `public.user_vault_sync`; fails cleanly on server/RLS errors instead of falling back.
     */
    suspend fun uploadVaultBackup(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String,
        userId: String,
        encoded: BackupEncodingResult,
        forceUpload: Boolean = false,
        savePreviousSnapshot: Boolean = true,
        expectedPreviousHash: String? = null,
        realUserItemsCount: Int = -1
    ): Result<SupabaseUploadOutcome> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val nowMs = System.currentTimeMillis()

            // 1. Strict cloud probe (NEVER swallow transient/auth errors)
            val existingMeta: SupabaseCloudVaultMeta? = when (
                val probe = probeCloudVaultMeta(baseUrl, key, accessToken, userId)
            ) {
                is CloudVaultProbeResult.Found -> probe.meta
                is CloudVaultProbeResult.ConfirmedEmpty -> null
                is CloudVaultProbeResult.AuthExpired -> {
                    return@withContext Result.failure(IllegalStateException(probe.message))
                }
                is CloudVaultProbeResult.TransientError -> {
                    return@withContext Result.failure(IllegalStateException(probe.message))
                }
            }

            // 2. Delta Hash Check: Avoid redundant upload if remote hash already matches
            if (!forceUpload &&
                existingMeta != null &&
                existingMeta.payloadHash.isNotBlank() &&
                existingMeta.payloadHash == encoded.payloadHash &&
                existingMeta.compressedBytes > 0
            ) {
                return@withContext Result.success(
                    SupabaseUploadOutcome(
                        payloadHash = existingMeta.payloadHash,
                        compressedBytes = existingMeta.compressedBytes,
                        rawBytes = existingMeta.rawBytes.takeIf { it > 0 } ?: encoded.legacyEstimatedBytes,
                        itemsCount = existingMeta.itemsCount.takeIf { it > 0 } ?: encoded.totalItemsCount,
                        savingsPercent = encoded.savingsPercent,
                        updatedAtEpochMs = existingMeta.updatedAtEpochMs.takeIf { it > 0L } ?: nowMs,
                        skippedUnchanged = true,
                        storageBackend = existingMeta.storageBackend
                    )
                )
            }

            // 3. Optimistic Concurrency (Compare-And-Swap) guard
            if (!forceUpload &&
                expectedPreviousHash != null &&
                existingMeta != null &&
                existingMeta.payloadHash.isNotBlank() &&
                existingMeta.payloadHash != expectedPreviousHash
            ) {
                return@withContext Result.failure(
                    CloudConflictException(
                        remoteHash = existingMeta.payloadHash,
                        expectedHash = expectedPreviousHash
                    )
                )
            }

            // 4. Hard Anti-Empty-Overwrite Guard at service layer
            if (!forceUpload &&
                realUserItemsCount == 0 &&
                existingMeta != null &&
                existingMeta.itemsCount > 0 &&
                existingMeta.compressedBytes > 0
            ) {
                return@withContext Result.failure(
                    IllegalStateException("Upload blocked: refusing to overwrite ${existingMeta.itemsCount} cloud items with an empty library.")
                )
            }

            // 5. Capture previous cloud payload & archive to `public.user_vault_history` (NEVER into user_metadata JWT!)
            var previousRemotePayload: String? = null
            var previousRemoteHash = ""
            var previousRemoteItemsCount = 0
            var previousRemoteUpdatedAtMs = 0L
            var cloudSnapshotsCount = 0

            if (savePreviousSnapshot &&
                existingMeta != null &&
                existingMeta.compressedBytes > 0 &&
                existingMeta.payloadHash != encoded.payloadHash
            ) {
                // Fetch ONLY the single previous current vault row (never download 15 history blobs during upload!)
                val prevCurrent = if (existingMeta.storageBackend == "table") {
                    fetchCurrentTablePayloadOnly(
                        baseUrl = baseUrl,
                        apiKey = key,
                        accessToken = accessToken,
                        userId = userId
                    )
                } else {
                    downloadVaultBackup(
                        projectUrl = baseUrl,
                        apiKey = key,
                        accessToken = accessToken,
                        userId = userId,
                        includeSnapshots = false
                    ).getOrNull()
                }
                if (prevCurrent != null && prevCurrent.payload.isNotBlank()) {
                    previousRemotePayload = prevCurrent.payload
                    previousRemoteHash = prevCurrent.payloadHash.ifBlank { existingMeta.payloadHash }
                    previousRemoteItemsCount = prevCurrent.itemsCount.takeIf { it > 0 } ?: existingMeta.itemsCount
                    previousRemoteUpdatedAtMs = prevCurrent.updatedAtEpochMs.takeIf { it > 0L }
                        ?: existingMeta.updatedAtEpochMs.takeIf { it > 0L }
                        ?: (nowMs - 1000L)

                    val decodedPrev = com.example.util.CloudBackupCodec.decode(prevCurrent.payload).getOrNull()
                    val newSnapshotEntry = SupabaseRemoteSnapshot(
                        id = "snap_${previousRemoteUpdatedAtMs}_${previousRemoteHash.take(8)}",
                        createdAtMs = previousRemoteUpdatedAtMs,
                        payloadHash = previousRemoteHash,
                        compressedBytes = prevCurrent.compressedBytes,
                        itemsCount = previousRemoteItemsCount.takeIf { it > 0 } ?: (decodedPrev?.totalItemCount ?: 0),
                        linksCount = decodedPrev?.links?.size ?: 0,
                        actorsCount = decodedPrev?.actors?.size ?: 0,
                        studiosCount = decodedPrev?.studios?.size ?: 0,
                        savedScenesCount = decodedPrev?.savedCatalogScenes?.size ?: 0,
                        historyCount = decodedPrev?.historyScenes?.size ?: 0,
                        payload = prevCurrent.payload
                    )
                    val archived = archiveSnapshotToHistoryTable(
                        baseUrl = baseUrl,
                        apiKey = key,
                        accessToken = accessToken,
                        userId = userId,
                        snapshot = newSnapshotEntry,
                        reason = "PRE_UPLOAD"
                    )
                    cloudSnapshotsCount = if (archived) 1 else 0
                }
            }

            val isoNow = formatIsoTimestamp(nowMs)
            val rowJson = JSONObject().apply {
                put("user_id", userId.trim())
                put("payload", encoded.payload)
                put("payload_hash", encoded.payloadHash)
                put("compressed_bytes", encoded.compressedBytes)
                put("raw_bytes", encoded.legacyEstimatedBytes)
                put("items_count", encoded.totalItemsCount)
                put("updated_at", isoNow)
            }.toString()

            val upsertReq = Request.Builder()
                .url("$baseUrl/rest/v1/user_vault_sync?on_conflict=user_id")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .header("Prefer", "resolution=merge-duplicates,return=minimal")
                .post(rowJson.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            var storedInTable = false
            var tableMissing = false
            var tableErrMessage = ""

            NetworkClient.okHttpClient.newCall(upsertReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    storedInTable = true
                } else {
                    val errBody = resp.body?.string().orEmpty()
                    tableMissing = isMissingTableError(resp.code, errBody)
                    tableErrMessage = parseErrorMessage(errBody, resp.code)
                }
            }

            if (storedInTable) {
                return@withContext Result.success(
                    SupabaseUploadOutcome(
                        payloadHash = encoded.payloadHash,
                        compressedBytes = encoded.compressedBytes,
                        rawBytes = encoded.legacyEstimatedBytes,
                        itemsCount = encoded.totalItemsCount,
                        savingsPercent = encoded.savingsPercent,
                        updatedAtEpochMs = nowMs,
                        skippedUnchanged = false,
                        storageBackend = "table",
                        previousRemotePayload = previousRemotePayload,
                        previousRemoteHash = previousRemoteHash,
                        previousRemoteItemsCount = previousRemoteItemsCount,
                        previousRemoteUpdatedAtMs = previousRemoteUpdatedAtMs,
                        cloudSnapshotsCount = cloudSnapshotsCount
                    )
                )
            }

            // CRITICAL: Only allow fallback to `user_metadata` if the SQL table genuinely does not exist
            // AND the payload is small enough to never bloat/poison the Supabase JWT header!
            if (!tableMissing) {
                return@withContext Result.failure(
                    IllegalStateException(tableErrMessage.ifBlank { "Cloud table upload failed" })
                )
            }
            if (encoded.compressedBytes > MAX_SAFE_USER_METADATA_FALLBACK_BYTES) {
                return@withContext Result.failure(
                    IllegalStateException(
                        "Cloud backup table (user_vault_sync) is missing and backup size (${encoded.compressedBytes} B) exceeds safe metadata limit. Please run the Supabase SQL setup."
                    )
                )
            }

            val metadataBody = JSONObject().apply {
                put(
                    "data",
                    JSONObject().apply {
                        put("vault_v3_payload", encoded.payload)
                        put("vault_v3_hash", encoded.payloadHash)
                        put("vault_v3_compressed_bytes", encoded.compressedBytes)
                        put("vault_v3_raw_bytes", encoded.legacyEstimatedBytes)
                        put("vault_v3_items_count", encoded.totalItemsCount)
                        put("vault_v3_updated_at", nowMs)
                    }
                )
            }.toString()

            val metaReq = Request.Builder()
                .url("$baseUrl/auth/v1/user")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .put(metadataBody.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            NetworkClient.okHttpClient.newCall(metaReq).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val combinedErr = if (tableErrMessage.isNotBlank()) {
                        "$tableErrMessage / ${parseErrorMessage(respBody, resp.code)}"
                    } else {
                        parseErrorMessage(respBody, resp.code)
                    }
                    return@withContext Result.failure(IllegalStateException(combinedErr))
                }
            }

            Result.success(
                SupabaseUploadOutcome(
                    payloadHash = encoded.payloadHash,
                    compressedBytes = encoded.compressedBytes,
                    rawBytes = encoded.legacyEstimatedBytes,
                    itemsCount = encoded.totalItemsCount,
                    savingsPercent = encoded.savingsPercent,
                    updatedAtEpochMs = nowMs,
                    skippedUnchanged = false,
                    storageBackend = "user_metadata",
                    previousRemotePayload = previousRemotePayload,
                    previousRemoteHash = previousRemoteHash,
                    previousRemoteItemsCount = previousRemoteItemsCount,
                    previousRemoteUpdatedAtMs = previousRemoteUpdatedAtMs,
                    cloudSnapshotsCount = cloudSnapshotsCount
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    /**
     * Downloads the compressed vault backup from `public.user_vault_sync` (with read-only legacy `user_metadata` fallback),
     * together with rolling cloud snapshots from `public.user_vault_history`.
     * Never silently falls back to stale metadata on server/network/RLS errors.
     */
    suspend fun downloadVaultBackup(
        projectUrl: String = DEFAULT_PROJECT_URL,
        apiKey: String = DEFAULT_PUBLISHABLE_KEY,
        accessToken: String,
        userId: String,
        knownLocalHashes: Set<String> = emptySet(),
        includeSnapshots: Boolean = true
    ): Result<SupabaseDownloadOutcome> = withContext(Dispatchers.IO) {
        try {
            val baseUrl = normalizeBaseUrl(projectUrl)
            val key = normalizeApiKey(apiKey)
            val encodedUid = URLEncoder.encode(userId.trim(), "UTF-8")

            // 1. Fetch server-side history snapshots differentially (optional)
            val historyTableSnaps = if (includeSnapshots) {
                fetchHistoryTableSnapshotsInternal(
                    baseUrl = baseUrl,
                    apiKey = key,
                    accessToken = accessToken,
                    userId = userId,
                    knownLocalHashes = knownLocalHashes
                ).second
            } else {
                emptyList()
            }

            // 2. Try `public.user_vault_sync` table first (strict error handling)
            val tableUrl =
                "$baseUrl/rest/v1/user_vault_sync?user_id=eq.$encodedUid&select=payload,payload_hash,compressed_bytes,raw_bytes,items_count,updated_at&limit=1"
            val tableReq = Request.Builder()
                .url(tableUrl)
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .get()
                .build()

            NetworkClient.okHttpClient.newCall(tableReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    return@withContext Result.failure(IllegalStateException(parseErrorMessage(body, resp.code)))
                }
                if (resp.isSuccessful) {
                    val trimmed = body.trim()
                    if (!trimmed.startsWith("[")) {
                        return@withContext Result.failure(IllegalStateException("Unexpected response from cloud vault table"))
                    }
                    val arr = JSONArray(trimmed)
                    if (arr.length() > 0) {
                        val row = arr.getJSONObject(0)
                        val payload = row.optString("payload").trim()
                        if (payload.isNotEmpty()) {
                            val compBytes = row.optInt("compressed_bytes", payload.toByteArray(Charsets.UTF_8).size)
                            return@withContext Result.success(
                                SupabaseDownloadOutcome(
                                    payload = payload,
                                    payloadHash = row.optString("payload_hash"),
                                    compressedBytes = compBytes,
                                    rawBytes = row.optInt("raw_bytes", compBytes),
                                    itemsCount = row.optInt("items_count", 0),
                                    storageBackend = "table",
                                    updatedAtEpochMs = parseIsoTimestamp(row.optString("updated_at")),
                                    remoteSnapshots = historyTableSnaps
                                )
                            )
                        }
                    }
                } else if (!isMissingTableError(resp.code, body)) {
                    // Fail cleanly instead of silently reading stale/empty user_metadata
                    return@withContext Result.failure(IllegalStateException(parseErrorMessage(body, resp.code)))
                }
            }

            // 3. Read-only legacy fallback to `/auth/v1/user` user_metadata (only when table is empty or missing)
            val userReq = Request.Builder()
                .url("$baseUrl/auth/v1/user")
                .applySupabaseHeaders(apiKey = key, accessToken = accessToken)
                .get()
                .build()

            NetworkClient.okHttpClient.newCall(userReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException(parseErrorMessage(body, resp.code)))
                }
                if (body.isNotBlank()) {
                    val json = JSONObject(body)
                    val meta = json.optJSONObject("user_metadata")
                    val legacySnaps = parseRemoteSnapshotsFromUserMeta(meta)
                    val mergedSnaps = (historyTableSnaps + legacySnaps)
                        .distinctBy { it.payloadHash.ifBlank { it.id } }
                        .sortedByDescending { it.createdAtMs }
                    val metaPayload = meta?.optString("vault_v3_payload").orEmpty().trim()
                    if (metaPayload.isNotEmpty()) {
                        val metaCompBytes = meta?.optInt("vault_v3_compressed_bytes", metaPayload.toByteArray(Charsets.UTF_8).size)
                            ?: metaPayload.toByteArray(Charsets.UTF_8).size
                        return@withContext Result.success(
                            SupabaseDownloadOutcome(
                                payload = metaPayload,
                                payloadHash = meta?.optString("vault_v3_hash").orEmpty(),
                                compressedBytes = metaCompBytes,
                                rawBytes = meta?.optInt("vault_v3_raw_bytes", metaCompBytes) ?: metaCompBytes,
                                itemsCount = meta?.optInt("vault_v3_items_count", 0) ?: 0,
                                storageBackend = "user_metadata",
                                updatedAtEpochMs = meta?.optLong("vault_v3_updated_at", 0L) ?: 0L,
                                remoteSnapshots = mergedSnaps
                            )
                        )
                    }
                }
            }

            Result.failure(IllegalStateException("No cloud backup found for this account yet. Tap 'Upload' first."))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    private fun formatIsoTimestamp(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(epochMs))
    }

    private fun parseIsoTimestamp(iso: String?): Long {
        if (iso.isNullOrBlank()) return 0L
        return runCatching {
            val withoutFraction = iso.trim().replace(Regex("""\.\d+"""), "")
            val normalized = when {
                withoutFraction.endsWith("Z", ignoreCase = true) ->
                    withoutFraction.dropLast(1) + "+0000"
                Regex("""[+-]\d{2}:\d{2}$""").containsMatchIn(withoutFraction) ->
                    withoutFraction.dropLast(3) + withoutFraction.takeLast(2)
                else -> withoutFraction
            }
            val pattern = if (Regex("""[+-]\d{4}$""").containsMatchIn(normalized)) {
                "yyyy-MM-dd'T'HH:mm:ssZ"
            } else {
                "yyyy-MM-dd'T'HH:mm:ss"
            }
            val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            sdf.parse(normalized)?.time ?: 0L
        }.getOrDefault(0L)
    }
}
