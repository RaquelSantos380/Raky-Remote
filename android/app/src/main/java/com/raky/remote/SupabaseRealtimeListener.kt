package com.raky.remote

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture

class SupabaseRealtimeListener(
    private val onSignal: (JSONObject) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false
    @Volatile private var joined = false
    @Volatile private var token: String? = null
    @Volatile private var retryDelay = 2000L
    @Volatile private var retry: ScheduledFuture<*>? = null
    @Volatile private var heartbeat: ScheduledFuture<*>? = null
    private var ref = 1
    private val joinRef = "1"
    private var topic = ""

    @Synchronized fun start(accessToken: String) {
        token = accessToken
        closed = false
        retry?.cancel(false)
        openSocket()
    }

    @Synchronized private fun openSocket() {
        if (closed || socket != null) return
        val current = token ?: return
        val uid = try {
            val parts = current.split(".")
            val payload = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            JSONObject(payload).getString("sub")
        } catch (e: Exception) {
            onStatus("Token de sinalização inválido: " + (e.message ?: "não foi possível ler a sessão"))
            scheduleReconnect()
            return
        }
        topic = "realtime:raky-remote:" + uid
        val url = "wss://wgtckgkblzkafifdyqng.supabase.co/realtime/v1/websocket?apikey=sb_publishable_fmR6JrUZI-nZgmqx5v_Niw_5zXqYRRs&vsn=1.0.0"
        onStatus("Conectando à sinalização segura...")
        val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val join = JSONObject().put("topic", topic).put("event", "phx_join")
                    .put("payload", JSONObject()
                        .put("config", JSONObject().put("private", true)
                            .put("broadcast", JSONObject().put("ack", false).put("self", false))
                            .put("presence", JSONObject().put("key", ""))
                            .put("postgres_changes", org.json.JSONArray()))
                        .put("access_token", current))
                    .put("ref", nextRef()).put("join_ref", joinRef)
                webSocket.send(join.toString())
                heartbeat?.cancel(false)
                heartbeat = scheduler.scheduleAtFixedRate({
                    if (!closed && joined) socket?.send(JSONObject().put("topic", "phoenix").put("event", "heartbeat").put("payload", JSONObject()).put("ref", nextRef()).toString())
                }, 20, 20, TimeUnit.SECONDS)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    when (msg.optString("event")) {
                        "phx_reply" -> {
                            val status = msg.optJSONObject("payload")?.optString("status")
                            if (status == "ok") { joined = true; retryDelay = 2000L; onStatus("Sinalização online. Aguardando solicitação.") }
                            else if (status == "error") { onStatus("Canal privado recusou conexão: " + (msg.optJSONObject("payload")?.optJSONObject("response")?.toString() ?: "erro de autorização")); webSocket.close(4003, "channel rejected") }
                        }
                        "broadcast" -> {
                            val p = msg.optJSONObject("payload") ?: return
                            val body = p.optJSONObject("payload") ?: return
                            if (p.optString("event") == "signal" && body.optString("from") == "web") onSignal(body)
                        }
                    }
                } catch (e: Exception) { onStatus("Falha ao ler sinalização: " + (e.message ?: "mensagem inválida")) }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (socket === webSocket) socket = null
                joined = false
                if (!closed) { onStatus("Sinalização desconectada: " + (t.message ?: "erro de rede") + (response?.let { " (HTTP " + it.code + ")" } ?: "")); scheduleReconnect() }
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket === webSocket) socket = null
                joined = false
                if (!closed) { onStatus("Sinalização encerrada (" + code + "): " + reason); scheduleReconnect() }
            }
        })
        socket = ws
    }

    @Synchronized private fun scheduleReconnect() {
        if (closed || retry?.isDone == false) return
        val delay = retryDelay
        retryDelay = (retryDelay * 2).coerceAtMost(30000L)
        retry = scheduler.schedule({ synchronized(this) { if (!closed && socket == null) openSocket() } }, delay, TimeUnit.MILLISECONDS)
    }

    @Synchronized fun updateAccessToken(accessToken: String) {
        token = accessToken
        val old = socket
        socket = null
        joined = false
        old?.close(1000, "access token refreshed")
        retry?.cancel(false)
        retry = null
        openSocket()
    }

    @Synchronized private fun nextRef(): String = (ref++).toString()
    fun sendSignal(body: JSONObject): Boolean {
        val ws = socket ?: return false
        if (!joined) return false
        val payload = JSONObject().put("event", "signal").put("type", "broadcast").put("payload", body)
        return ws.send(JSONObject().put("topic", topic).put("event", "broadcast").put("payload", payload).put("ref", nextRef()).put("join_ref", joinRef).toString())
    }
    @Synchronized fun stop() {
        closed = true; joined = false
        heartbeat?.cancel(false); heartbeat = null
        retry?.cancel(false); retry = null
        val old = socket; socket = null; old?.close(1000, "app stopped")
    }
    fun shutdown() { stop(); scheduler.shutdownNow(); client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
}
