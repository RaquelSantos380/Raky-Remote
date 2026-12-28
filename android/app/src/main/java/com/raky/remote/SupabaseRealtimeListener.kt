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
    private val heartbeatExecutor = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var heartbeatTask: ScheduledFuture<*>? = null
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false
    @Volatile private var joined = false
    private var ref = 1
    private val joinRef = "1"
    private var topic = ""

    fun start(accessToken: String) {
        stop()
        closed = false
        val uid = try {
            val parts = accessToken.split(".")
            val payload = String(Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            JSONObject(payload).getString("sub")
        } catch (e: Exception) {
            onStatus("Não foi possível identificar a conta para ouvir conexões.")
            return
        }
        topic = "realtime:raky-remote:" + uid
        val url = "wss://wgtckgkblzkafifdyqng.supabase.co/realtime/v1/websocket?apikey=sb_publishable_fmR6JrUZI-nZgmqx5v_Niw_5zXqYRRs&vsn=1.0.0"
        onStatus("Conectando ao canal privado...")
        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val join = JSONObject().put("topic", topic).put("event", "phx_join")
                    .put("payload", JSONObject()
                        .put("config", JSONObject().put("private", true)
                            .put("broadcast", JSONObject().put("ack", false).put("self", false))
                            .put("presence", JSONObject().put("key", ""))
                            .put("postgres_changes", org.json.JSONArray()))
                        .put("access_token", accessToken))
                    .put("ref", nextRef()).put("join_ref", joinRef)
                webSocket.send(join.toString())
                heartbeatTask?.cancel(false)
                heartbeatTask = heartbeatExecutor.scheduleAtFixedRate({
                    if (!closed && joined) {
                        val beat = JSONObject().put("topic", "phoenix").put("event", "heartbeat")
                            .put("payload", JSONObject()).put("ref", nextRef())
                        socket?.send(beat.toString())
                    }
                }, 20, 20, TimeUnit.SECONDS)
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    when (msg.optString("event")) {
                        "phx_reply" -> {
                            val status = msg.optJSONObject("payload")?.optString("status")
                            if (status == "ok") { joined = true; onStatus("Conectado. Aguardando solicitação do site.") }
                            else if (status == "error") onStatus("Canal privado recusou a conexão: " + (msg.optJSONObject("payload")?.optJSONObject("response")?.toString() ?: "erro de autorização"))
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
                if (!closed) onStatus("Sinalização desconectada: " + (t.message ?: "erro de rede"))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!closed) onStatus("Canal encerrado: " + reason)
            }
        })
    }
    @Synchronized private fun nextRef(): String = (ref++).toString()
    fun sendSignal(body: JSONObject): Boolean {
        val ws = socket ?: return false
        if (!joined) return false
        val payload = JSONObject().put("event", "signal").put("type", "broadcast").put("payload", body)
        val msg = JSONObject().put("topic", topic).put("event", "broadcast").put("payload", payload)
            .put("ref", nextRef()).put("join_ref", joinRef)
        return ws.send(msg.toString())
    }
    fun stop() { closed = true; joined = false; heartbeatTask?.cancel(false); heartbeatTask = null; socket?.close(1000, "app stopped"); socket = null }
    fun shutdown() { stop(); heartbeatExecutor.shutdownNow(); client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
}