package com.raky.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors

class ScreenCaptureService : Service() {
    private var permissionData: Intent? = null
    private var accessToken: String? = null
    private var refreshToken: String? = null
    private var signaling: SupabaseRealtimeListener? = null
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
    private var relay: WebSocket? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val relayHandler = Handler(android.os.Looper.getMainLooper())
    private val authRefreshExecutor = Executors.newSingleThreadExecutor()
    private var authRefreshTask: Runnable? = null
    @Volatile private var relayReconnectAllowed = false
    private var relayReconnectTask: Runnable? = null
    private val connected = AtomicBoolean(false)
    @Volatile private var lastFrameAt = 0L
    @Volatile private var framesSent = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_ACCEPT_OFFER -> { startForegroundCompat("Solicitação aceita. Preparando captura e relay..."); sendOfferReply(intent?.getStringExtra("offer"), "accepted"); sendDiagnostic("offer_accept", "OFFER_ACCEPTED", "Solicitação aceita no Android."); startRelayCapture(); return START_STICKY }
            ACTION_REJECT_OFFER -> { sendOfferReply(intent?.getStringExtra("offer"), "rejected"); return START_STICKY }
            ACTION_START -> {
                permissionData = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("resultData", Intent::class.java) else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra("resultData")
                }
                accessToken = intent.getStringExtra("accessToken")
                refreshToken = intent.getStringExtra("refreshToken")
                createNotificationChannel()
                if (permissionData == null || accessToken.isNullOrBlank()) {
                    startForegroundCompat("Falha: autorização/token ausente.")
                    sendDiagnostic("service_start", "CAPTURE_AUTH_MISSING", "ACTION_START chegou sem token ou autorização MediaProjection.")
                    stopSelf(); return START_NOT_STICKY
                }
                startForegroundCompat("Autorização salva. Conectando presença e sinalização...")
                startSignaling()
                connectRelay(accessToken!!)
                scheduleAuthRefresh()
                schedulePresenceHeartbeat()
            }
        }
        return START_STICKY
    }

    private fun startForegroundCompat(message: String) {
        createNotificationChannel()
        val notification = buildNotification(message)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(NOTIFICATION_ID, notification)
    }

    private fun sendDeviceStatus() {
        if (connected.get()) relay?.send(JSONObject().put("type", "device_status")
            .put("capture", projection != null && virtualDisplay != null)
            .put("accessibility", RemoteAccessibilityService.isConnected()).toString())
    }

    private fun sendDiagnostic(stage: String, code: String, message: String) {
        relay?.send(JSONObject().put("type", "diagnostic").put("stage", stage)
            .put("code", code).put("message", message.take(500)).toString())
        updateNotification(code + ": " + message)
    }

    private fun schedulePresenceHeartbeat() {
        val heartbeat = object : Runnable {
            override fun run() {
                if (accessToken.isNullOrBlank()) return
                if (relay == null) connectRelay(accessToken!!)
                sendDeviceStatus()
                relayHandler.postDelayed(this, 15000L)
            }
        }
        relayHandler.postDelayed(heartbeat, 15000L)
    }

    private fun startSignaling() {
        signaling?.shutdown()
        signaling = SupabaseRealtimeListener(onSignal = { signal ->
            when (signal.optString("type")) {
                "offer" -> {
                    sendOfferReply(signal.toString(), "received")
                    val open = Intent(this, MainActivity::class.java).setAction(ACTION_SHOW_OFFER)
                        .putExtra("offer", signal.toString())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    showOfferNotification(signal.toString())
                    try { startActivity(open) } catch (_: Exception) { updateNotification("Solicitação recebida. Toque na notificação para abrir e aceitar.") }
                }
                "hangup" -> disconnectRelay()
            }
        }, onStatus = { updateNotification(it) })
        signaling?.start(accessToken!!)
    }

    private fun scheduleAuthRefresh() {
        authRefreshTask?.let { relayHandler.removeCallbacks(it) }
        val task = Runnable {
            val refresh = refreshToken
            if (refresh.isNullOrBlank()) {
                updateNotification("Sessão sem token de renovação. Abra o app e entre novamente.")
            } else {
                authRefreshExecutor.execute {
                    try {
                        val auth = SupabaseRemote.refresh(refresh)
                        accessToken = auth.accessToken
                        refreshToken = auth.refreshToken
                        SecureTokenStore(this).save(auth.refreshToken)
                        signaling?.updateAccessToken(auth.accessToken)
                        updateNotification("Sessão renovada. Sinalização segura ativa.")
                    } catch (e: Exception) {
                        updateNotification("Falha ao renovar sessão: " + (e.message ?: "erro desconhecido") + ". Abra o app para entrar novamente.")
                    }
                }
            }
            if (signaling != null) scheduleAuthRefresh()
        }
        authRefreshTask = task
        relayHandler.postDelayed(task, 45 * 60 * 1000L)
    }

    private fun showOfferNotification(offerJson: String) {
        val openIntent = Intent(this, MainActivity::class.java).setAction(ACTION_SHOW_OFFER)
            .putExtra("offer", offerJson).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(this, 411, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, "raky_capture") else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        val notification = builder.setContentTitle("Raky Remote — solicitação recebida")
            .setContentText("Toque para revisar e aceitar ou recusar.")
            .setSmallIcon(android.R.drawable.ic_menu_view).setContentIntent(pending).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID + 1, notification)
    }

    private fun sendOfferReply(offerJson: String?, reply: String) {
        if (offerJson.isNullOrBlank()) return
        try {
            val requestId = JSONObject(offerJson).optString("requestId")
            if (requestId.isBlank()) return
            signaling?.sendSignal(JSONObject()
                .put("from", "android")
                .put("type", reply)
                .put("requestId", requestId))
        } catch (_: Exception) { }
    }

    private fun startRelayCapture() {
        val token = accessToken
        if (token.isNullOrBlank()) { updateNotification("Entre novamente na conta para transmitir."); return }
        relayReconnectAllowed = true
        relayReconnectTask?.let { relayHandler.removeCallbacks(it) }
        if (projection != null && virtualDisplay != null && imageReader != null) {
            updateNotification("Retomando o relay sem reiniciar a captura autorizada...")
            connectRelay(token)
            return
        }
        framesSent = 0
        lastFrameAt = 0L
        val data = permissionData
        if (data == null) { sendDiagnostic("media_projection", "MEDIA_PROJECTION_TOKEN_MISSING", "O Android não tem o token de autorização. Abra o app e autorize a captura novamente."); return }
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(android.app.Activity.RESULT_OK, data)
                ?: throw IllegalStateException("O Android não liberou a captura.")
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            val width = metrics.widthPixels.coerceIn(360, 1440)
            val height = (metrics.heightPixels * (width.toFloat() / metrics.widthPixels)).toInt().coerceAtLeast(640)
            captureThread = HandlerThread("RakyJpegCapture").also { it.start() }
            captureHandler = Handler(captureThread!!.looper)
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            imageReader!!.setOnImageAvailableListener({ reader -> encodeAndSend(reader) }, captureHandler)
            projection!!.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopRelayCapture(); updateNotification("A captura foi encerrada pelo Android.") }
            }, captureHandler)
            virtualDisplay = projection!!.createVirtualDisplay(
                "RakyRemoteScreen", width, height, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader!!.surface, null, captureHandler
            ) ?: throw IllegalStateException("createVirtualDisplay retornou null")
            sendDeviceStatus()
            sendDiagnostic("media_projection", "CAPTURE_PIPELINE_READY", "MediaProjection e VirtualDisplay iniciados; aguardando primeiro quadro.")
            connectRelay(token)
        } catch (e: Exception) {
            sendDiagnostic("media_projection", "MEDIA_PROJECTION_START_FAILED", e.javaClass.simpleName + ": " + (e.message ?: "erro sem mensagem"))
            stopRelayCapture()
        }
    }

    private fun connectRelay(token: String) {
        if (relay != null) return
        updateNotification("Conectando ao canal seguro de vídeo...")
        val request = Request.Builder().url(RELAY_URL).build()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val authMessage = JSONObject().apply {
                    put("type", "auth")
                    put("role", "android")
                    put("token", token)
                    put("version", com.raky.remote.BuildConfig.VERSION_NAME)
                    put("capture", projection != null)
                    put("accessibility", RemoteAccessibilityService.isConnected())
                }
                webSocket.send(authMessage.toString())
            }
            override fun onMessage(webSocket: WebSocket, text: String) {
                try {
                    val msg = JSONObject(text)
                    when (msg.optString("type")) {
                        "ready" -> {
                            connected.set(true)
                            sendDeviceStatus()
                            sendDiagnostic("relay", "RELAY_AUTHENTICATED", "Relay autenticado; versão " + com.raky.remote.BuildConfig.VERSION_NAME + ". Aguardando quadros.")
                            updateNotification("Relay conectado. Verificando captura da tela...")
                            Handler(mainLooper).postDelayed({
                                if (connected.get() && framesSent == 0) sendDiagnostic("image_reader", "NO_FIRST_FRAME", "Relay conectado, mas o ImageReader não entregou nenhum quadro em 8 segundos. Verifique se o VirtualDisplay continua ativo.")
                            }, 8000)
                        }
                        "control" -> RemoteAccessibilityService.handleRemoteCommand(msg)
                        "error" -> updateNotification("Relay: " + msg.optString("message"))
                    }
                } catch (_: Exception) {}
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                connected.set(false)
                if (relay === webSocket) relay = null
                sendDiagnostic("relay_connect", "RELAY_SOCKET_FAILED", t.javaClass.simpleName + ": " + (t.message ?: "rede indisponível") + (response?.let { " (HTTP " + it.code + ")" } ?: ""))
                scheduleRelayReconnect(token)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                connected.set(false)
                if (relay === webSocket) relay = null
                sendDiagnostic("relay_socket", "RELAY_SOCKET_CLOSED", "WebSocket encerrado (" + code + "): " + reason)
                scheduleRelayReconnect(token)
            }
        })
        relay = socket
    }

    private fun scheduleRelayReconnect(token: String) {
        if (!relayReconnectAllowed || projection == null) return
        relayReconnectTask?.let { relayHandler.removeCallbacks(it) }
        val retry = Runnable {
            if (relayReconnectAllowed && projection != null && relay == null) connectRelay(token)
        }
        relayReconnectTask = retry
        relayHandler.postDelayed(retry, 3000)
    }

    private fun disconnectRelay() {
        relayReconnectAllowed = false
        relayReconnectTask?.let { relayHandler.removeCallbacks(it) }
        relayReconnectTask = null
        connected.set(false)
        val old = relay
        relay = null
        try { old?.close(1000, "web session ended") } catch (_: Exception) {}
        updateNotification("Captura autorizada mantida. Aguardando nova conexão do site.")
    }

    private fun encodeAndSend(reader: ImageReader) {
        val now = System.currentTimeMillis()
        if (now - lastFrameAt < 180 || !connected.get()) {
            val skipped = reader.acquireLatestImage(); skipped?.close(); return
        }
        val image = reader.acquireLatestImage() ?: return
        try {
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val paddedWidth = rowStride / pixelStride
            val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            padded.copyPixelsFromBuffer(plane.buffer)
            val frame = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
            val bytes = ByteArrayOutputStream()
            frame.compress(Bitmap.CompressFormat.JPEG, 55, bytes)
            val payload = bytes.toByteArray()
            if (payload.size < MAX_FRAME_BYTES && connected.get()) {
                if (relay?.send(okio.ByteString.of(*payload)) == true) {
                    lastFrameAt = now
                    framesSent++
                    if (framesSent == 1) {
                        relay?.send(JSONObject().put("type", "device_status").put("capture", true)
                            .put("accessibility", RemoteAccessibilityService.isConnected()).toString())
                        updateNotification("Imagem da tela capturada e enviada ao navegador.")
                    }
                }
            }
            frame.recycle()
            padded.recycle()
            bytes.close()
        } catch (e: Exception) {
            sendDiagnostic("frame_encode", "FRAME_ENCODE_FAILED", e.javaClass.simpleName + ": " + (e.message ?: "falha ao converter imagem"))
        } finally { image.close() }
    }

    private fun stopRelayCapture() {
        relayReconnectAllowed = false
        relayReconnectTask?.let { relayHandler.removeCallbacks(it) }
        relayReconnectTask = null
        connected.set(false)
        try { relay?.close(1000, "capture stopped") } catch (_: Exception) {}
        relay = null
        try { virtualDisplay?.release() } catch (_: Exception) {}
        virtualDisplay = null
        try { imageReader?.setOnImageAvailableListener(null, null); imageReader?.close() } catch (_: Exception) {}
        imageReader = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        try { captureThread?.quitSafely() } catch (_: Exception) {}
        captureThread = null
        captureHandler = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel("raky_capture", "Raky Remote", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
    private fun buildNotification(message: String): Notification {
        val stopIntent = PendingIntent.getService(this, 2, Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, "raky_capture") else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        val openIntent = PendingIntent.getActivity(this, 410, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return builder.setContentTitle("Raky Remote ativo").setContentText(message).setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(openIntent).setOngoing(true).addAction(android.R.drawable.ic_media_pause, "Parar", stopIntent).build()
    }
    private fun updateNotification(message: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }
    override fun onDestroy() {
        stopRelayCapture()
        signaling?.shutdown()
        signaling = null
        permissionData = null
        authRefreshTask?.let { relayHandler.removeCallbacks(it) }
        authRefreshTask = null
        authRefreshExecutor.shutdownNow()
        relayHandler.removeCallbacksAndMessages(null)
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object {
        const val ACTION_START = "com.raky.remote.START_CAPTURE"
        const val ACTION_ACCEPT_OFFER = "com.raky.remote.ACCEPT_OFFER"
        const val ACTION_REJECT_OFFER = "com.raky.remote.REJECT_OFFER"
        const val ACTION_SHOW_OFFER = "com.raky.remote.SHOW_OFFER"
        const val ACTION_STOP = "com.raky.remote.STOP_CAPTURE"
        private const val NOTIFICATION_ID = 410
        private const val MAX_FRAME_BYTES = 1_500_000
        private const val RELAY_URL = "wss://raky-remote-relay.onrender.com/relay"
    }
}
