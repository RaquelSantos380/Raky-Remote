package com.raky.remote

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Listens on the same private, user-scoped Realtime topic used by the website.
 * It only reports incoming connection offers; it does not claim to accept/negotiate
 * a WebRTC call until the Android peer implementation is installed.
 */
class SupabaseRealtimeListener(
    private val onOffer: (JSONObject) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val client = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false
    private var ref = 1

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
        val url = "wss://wgtckgkblzkafifdyqng.supabase.co/realtime/v1/websocket?apikey=sb_publishable_fmR6JrUZI-nZgmqx5v_Niw_5zXqYRRs&vsn=1.0.0"
        val request = Request.Builder().url(url).build()
        onStatus("Conectando ao canal privado...")
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val join = JSONObject()
                    .put("topic", "realtime:raky-remote:$uid")
                    .put("event", "phx_join")
                    .put("payload", JSONObject()
                        .put("config", JSONObject()
                            .put("private", true)
                            .put("broadcast", JSONObject().put("ack", false).put("self", false))
                            .put("presence", JSONObject().put("key", ""))
                            .put("postgres_changes", org.json.JSONArray()))
                        .put("access_token", accessToken))
                    .put("ref", (ref++).toString())
                webSocket.send(join.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    when (msg.optString("event")) {
                        "phx_reply" -> {
                            val status = msg.optJSONObject("payload")?.optString("status")
                            if (status == "ok") onStatus("Conectado. Aguardando solicitação do site.")
                            else if (status == "error") onStatus("Canal privado recusou a conexão: " + (msg.optJSONObject("payload")?.optJSONObject("response")?.toString() ?: "erro de autorização"))
                        }
                        "broadcast" -> {
                            val p = msg.optJSONObject("payload") ?: return
                            val event = p.optString("event")
                            val body = p.optJSONObject("payload") ?: JSONObject()
                            if (event == "signal" && body.optString("from") == "web" && body.optString("type") == "offer") {
                                onOffer(body)
                            }
                        }
                    }
                } catch (_: Exception) { }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!closed) onStatus("Sinalização desconectada: " + (t.message ?: "erro de rede"))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!closed) onStatus("Canal encerrado: $reason")
            }
        })
    }

    fun stop() {
        closed = true
        socket?.close(1000, "app stopped")
        socket = null
    }

    fun shutdown() {
        stop()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}
