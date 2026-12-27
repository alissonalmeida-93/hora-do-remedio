package com.horadoremedio.app.data.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight Supabase Realtime Phoenix v1 WebSocket listener.
 * Joins postgres_changes on the family's tables and emits a change tick so the
 * repository refreshes cleanly without pulling in Ktor or heavy SDKs.
 */
class SupabaseRealtimeClient(
    private val httpClient: OkHttpClient,
    private val authClient: SupabaseAuthClient,
    private val baseUrlProvider: () -> String,
    private val anonKeyProvider: () -> String,
    private val scope: CoroutineScope,
    private val ensureConfig: suspend () -> Unit = {}
) {
    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val changes: SharedFlow<String> = _changes

    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var heartbeatJob: Job? = null
    @Volatile private var reconnectJob: Job? = null
    @Volatile private var activeFamilyId: String? = null
    @Volatile private var backoffMs = 2_000L
    private val refSeq = AtomicInteger(1)

    fun start(familyId: String) {
        if (familyId.isBlank()) return
        if (activeFamilyId == familyId && webSocket != null) return
        stop()
        activeFamilyId = familyId
        connect(familyId)
    }

    fun stop() {
        activeFamilyId = null
        heartbeatJob?.cancel()
        reconnectJob?.cancel()
        webSocket?.close(1000, "stopped")
        webSocket = null
    }

    private fun connect(familyId: String) {
        scope.launch(Dispatchers.IO) {
            ensureConfig()
            val baseUrl = baseUrlProvider().trimEnd('/')
            val anonKey = anonKeyProvider()
            if (baseUrl.isBlank() || anonKey.isBlank()) {
                scheduleReconnect(familyId)
                return@launch
            }
            val token = runCatching { authClient.ensureValidAccessToken() }.getOrNull() ?: run {
                scheduleReconnect(familyId)
                return@launch
            }
            val wsUrl = baseUrl.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") +
                "/realtime/v1/websocket?apikey=$anonKey&vsn=1.0.0"

            val request = Request.Builder().url(wsUrl).build()
            webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    backoffMs = 2_000L
                    val joinRef = refSeq.getAndIncrement().toString()
                    val tables = listOf("families", "medications", "dose_logs", "prn_logs", "pause_periods", "family_members")
                    val postgresChanges = tables.joinToString(",") { table ->
                        """{"event":"*","schema":"public","table":"$table"}"""
                    }
                    val joinMsg = """{"topic":"realtime:family-$familyId","event":"phx_join","payload":{"config":{"postgres_changes":[$postgresChanges]},"access_token":"$token"},"ref":"$joinRef"}"""
                    webSocket.send(joinMsg)

                    heartbeatJob?.cancel()
                    heartbeatJob = scope.launch(Dispatchers.IO) {
                        var ticks = 0
                        while (activeFamilyId == familyId) {
                            delay(25_000L)
                            ticks++
                            val hbRef = refSeq.getAndIncrement().toString()
                            webSocket.send("""{"topic":"phoenix","event":"heartbeat","payload":{},"ref":"$hbRef"}""")
                            // Refresh JWT on open socket every ~40 min (96 * 25s)
                            if (ticks % 96 == 0) {
                                val fresh = runCatching { authClient.ensureValidAccessToken() }.getOrNull()
                                if (fresh != null) {
                                    val tokRef = refSeq.getAndIncrement().toString()
                                    webSocket.send("""{"topic":"realtime:family-$familyId","event":"access_token","payload":{"access_token":"$fresh"},"ref":"$tokRef"}""")
                                }
                            }
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.contains("\"postgres_changes\"")) {
                        _changes.tryEmit(familyId)
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    scheduleReconnect(familyId)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    scheduleReconnect(familyId)
                }
            })
        }
    }

    private fun scheduleReconnect(familyId: String) {
        heartbeatJob?.cancel()
        if (activeFamilyId != familyId) return
        reconnectJob?.cancel()
        val wait = backoffMs
        backoffMs = (backoffMs * 2).coerceAtMost(60_000L)
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(wait)
            if (activeFamilyId == familyId) {
                connect(familyId)
            }
        }
    }
}
