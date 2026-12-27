package com.horadoremedio.app.data.remote

import com.horadoremedio.app.data.local.AuthSession
import com.horadoremedio.app.data.local.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant

/**
 * Handles Supabase Anonymous Auth and JWT refresh behind a single-flight Mutex.
 * Prevents concurrent background workers/UI from triggering refresh-token reuse revocation,
 * and NEVER replaces an existing paired session with a new anonymous UID on transient failure.
 */
class SupabaseAuthClient(
    private val httpClient: OkHttpClient,
    private val tokenStore: TokenStore,
    private val baseUrlProvider: () -> String,
    private val anonKeyProvider: () -> String
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun ensureValidAccessToken(): String = mutex.withLock {
        val existing = tokenStore.getSession()
        val nowSec = Instant.now().epochSecond
        if (existing != null && existing.expiresAtEpochSec > nowSec + 60L) {
            return@withLock existing.accessToken
        }

        if (existing != null && existing.refreshToken.isNotBlank()) {
            // Do NOT fall back to signInAnonymously() here: a transient 5xx/offline error
            // would permanently orphan the device from its family!
            val refreshed = refreshToken(existing.refreshToken)
            tokenStore.saveSession(refreshed)
            return@withLock refreshed.accessToken
        }

        val created = signInAnonymously()
        tokenStore.saveSession(created)
        return@withLock created.accessToken
    }

    fun currentUserId(): String? = tokenStore.getSession()?.userId

    private suspend fun signInAnonymously(): AuthSession = withContext(Dispatchers.IO) {
        val baseUrl = baseUrlProvider().trimEnd('/')
        val anonKey = anonKeyProvider()
        val request = Request.Builder()
            .url("$baseUrl/auth/v1/signup")
            .header("apikey", anonKey)
            .header("Content-Type", "application/json")
            .post("{}".toRequestBody(jsonMedia))
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Falha no login anônimo Supabase (HTTP ${resp.code}): $body")
            }
            val parsed = json.decodeFromString(SupabaseAuthResponse.serializer(), body)
            val userId = parsed.user?.id.orEmpty()
            if (parsed.accessToken.isBlank() || userId.isBlank()) {
                throw IOException("Resposta inválida do Auth Supabase")
            }
            AuthSession(
                accessToken = parsed.accessToken,
                refreshToken = parsed.refreshToken,
                userId = userId,
                expiresAtEpochSec = Instant.now().epochSecond + parsed.expiresIn
            )
        }
    }

    private suspend fun refreshToken(refreshToken: String): AuthSession = withContext(Dispatchers.IO) {
        val baseUrl = baseUrlProvider().trimEnd('/')
        val anonKey = anonKeyProvider()
        val payload = buildJsonObject { put("refresh_token", refreshToken) }.toString()
        val request = Request.Builder()
            .url("$baseUrl/auth/v1/token?grant_type=refresh_token")
            .header("apikey", anonKey)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(jsonMedia))
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Falha ao renovar sessão Supabase (HTTP ${resp.code})")
            }
            val parsed = json.decodeFromString(SupabaseAuthResponse.serializer(), body)
            val userId = parsed.user?.id.orEmpty().ifBlank { tokenStore.getSession()?.userId.orEmpty() }
            if (parsed.accessToken.isBlank() || userId.isBlank()) {
                throw IOException("Resposta inválida ao renovar token Supabase")
            }
            AuthSession(
                accessToken = parsed.accessToken,
                refreshToken = parsed.refreshToken.ifBlank { refreshToken },
                userId = userId,
                expiresAtEpochSec = Instant.now().epochSecond + parsed.expiresIn
            )
        }
    }
}
