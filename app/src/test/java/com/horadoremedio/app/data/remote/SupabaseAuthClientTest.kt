package com.horadoremedio.app.data.remote

import com.horadoremedio.app.data.local.AuthSession
import com.horadoremedio.app.data.local.TokenStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.Instant

class SupabaseAuthClientTest {

    private lateinit var server: MockWebServer

    private class InMemoryTokenStore(private var current: AuthSession?) : TokenStore {
        private var fcm: String? = null
        override fun getSession(): AuthSession? = current
        override fun saveSession(session: AuthSession) {
            current = session
        }
        override fun clearSession() {
            current = null
        }
        override fun getFcmToken(): String? = fcm
        override fun saveFcmToken(token: String) {
            fcm = token
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun concurrentEnsureValidAccessToken_refreshesOnlyOnceWithSingleFlightMutex() = runTest {
        val expiredSession = AuthSession(
            accessToken = "old-access",
            refreshToken = "old-refresh",
            userId = "user-123",
            expiresAtEpochSec = Instant.now().epochSecond - 30
        )
        val tokenStore = InMemoryTokenStore(expiredSession)
        val client = SupabaseAuthClient(
            httpClient = OkHttpClient(),
            tokenStore = tokenStore,
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            anonKeyProvider = { "test-anon-key" }
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "access_token": "new-access-token",
                      "refresh_token": "new-refresh-token",
                      "expires_in": 3600,
                      "user": { "id": "user-123" }
                    }
                    """.trimIndent()
                )
        )

        val results = (1..5).map {
            async { client.ensureValidAccessToken() }
        }.awaitAll()

        assertEquals(1, server.requestCount)
        assertEquals(listOf("new-access-token", "new-access-token", "new-access-token", "new-access-token", "new-access-token"), results)
        assertEquals("new-refresh-token", tokenStore.getSession()?.refreshToken)
    }

    @Test
    fun transientRefreshFailure_preservesExistingSessionAndDoesNotSignupAnonymously() = runTest {
        val expiredSession = AuthSession(
            accessToken = "old-access",
            refreshToken = "keep-this-refresh",
            userId = "original-uid",
            expiresAtEpochSec = Instant.now().epochSecond - 30
        )
        val tokenStore = InMemoryTokenStore(expiredSession)
        val client = SupabaseAuthClient(
            httpClient = OkHttpClient(),
            tokenStore = tokenStore,
            baseUrlProvider = { server.url("/").toString().trimEnd('/') },
            anonKeyProvider = { "test-anon-key" }
        )

        server.enqueue(MockResponse().setResponseCode(503).setBody("Service Unavailable"))

        var threw = false
        try {
            client.ensureValidAccessToken()
        } catch (_: Exception) {
            threw = true
        }

        assertEquals(true, threw)
        assertEquals(1, server.requestCount)
        assertEquals("original-uid", tokenStore.getSession()?.userId)
        assertEquals("keep-this-refresh", tokenStore.getSession()?.refreshToken)
    }
}
