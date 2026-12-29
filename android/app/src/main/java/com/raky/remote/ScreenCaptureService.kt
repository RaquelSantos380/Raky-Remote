package com.raky.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.util.DisplayMetrics
import android.media.projection.MediaProjection
import android.os.Build
import android.os.IBinder
import android.view.WindowManager
import org.json.JSONObject
import org.webrtc.*
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ScreenCaptureService : Service() {
    private var permissionData: Intent? = null
    private var accessToken: String? = null
    private var refreshToken: String? = null
    private val tokenRefresher = Executors.newSingleThreadScheduledExecutor()
    private var signaling: SupabaseRealtimeListener? = null
    private var peer: PeerConnection? = null
    private var factory: PeerConnectionFactory? = null
    private var egl: EglBase? = null
    private var capturer: ScreenCapturerAndroid? = null
    private var surfaceHelper: SurfaceTextureHelper? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var dataChannel: DataChannel? = null
    private val pendingCandidates = mutableListOf<IceCandidate>()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { stopSelf(); return START_NOT_STICKY }
            ACTION_ACCEPT_OFFER -> {
                val offer = intent.getStringExtra("offer")
                if (!offer.isNullOrBlank()) acceptOffer(JSONObject(offer))
                return START_STICKY
            }
            ACTION_START -> {
                permissionData = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("resultData", Intent::class.java) else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra("resultData")
                }
                accessToken = intent.getStringExtra("accessToken")
                refreshToken = intent.getStringExtra("refreshToken")
                createNotificationChannel()
                startForeground(NOTIFICATION_ID, buildNotification("Aguardando solicitação de conexão no site."))
                if (permissionData == null || accessToken.isNullOrBlank()) { stopSelf(); return START_NOT_STICKY }
                startSignaling()
                scheduleTokenRefresh()
            }
        }
        return START_STICKY
    }

    private fun startSignaling() {
        signaling?.shutdown()
        signaling = SupabaseRealtimeListener(onSignal = { signal ->
            when (signal.optString("type")) {
                "offer" -> {
                    val open = Intent(this, MainActivity::class.java).setAction(ACTION_SHOW_OFFER)
                        .putExtra("offer", signal.toString())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    try { startActivity(open) } catch (_: Exception) {
                        updateNotification("Solicitação recebida. Abra o Raky Remote para aceitar.")
                    }
                }
                "candidate" -> signal.optJSONObject("candidate")?.let { addRemoteCandidate(it) }
                "hangup" -> stopCall()
            }
        }, onStatus = { updateNotification(it) })
        signaling?.start(accessToken!!)
    }


    private fun scheduleTokenRefresh() {
        tokenRefresher.scheduleWithFixedDelay({
            val currentRefresh = refreshToken ?: return@scheduleWithFixedDelay
            try {
                val auth = SupabaseRemote.refresh(currentRefresh)
                refreshToken = auth.refreshToken
                accessToken = auth.accessToken
                SecureTokenStore(this).save(auth.refreshToken)
                signaling?.start(auth.accessToken)
                updateNotification("Sessão renovada. Aguardando conexão segura.")
            } catch (e: Exception) {
                updateNotification("Não foi possível renovar a sessão. Abra o app e entre novamente.")
            }
        }, 45, 45, TimeUnit.MINUTES)
    }

    /**
     * WebRTC native initialization is process-wide. Keep the factory and EGL
     * context alive for the service lifetime instead of recreating them per offer.
     */
    private fun ensureWebRtcFactory() {
        synchronized(WEBRTC_INIT_LOCK) {
            if (!webRtcInitialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(applicationContext)
                        .createInitializationOptions()
                )
                webRtcInitialized = true
            }
        }
        if (egl == null) egl = EglBase.create()
        if (factory == null) {
            val context = egl?.eglBaseContext ?: throw IllegalStateException("Contexto EGL indisponível.")
            factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(DefaultVideoEncoderFactory(context, false, false))
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(context))
                .createPeerConnectionFactory()
                ?: throw IllegalStateException("Não foi possível criar a fábrica WebRTC.")
        }
    }

    private fun acceptOffer(signal: JSONObject) {
        val data = permissionData
        if (data == null) { updateNotification("Autorize a captura de tela no aplicativo antes de conectar."); return }
        try {
            val candidatesAlreadyReceived = synchronized(pendingCandidates) { pendingCandidates.toList() }
            stopCall()
            synchronized(pendingCandidates) { pendingCandidates.addAll(candidatesAlreadyReceived) }
            val description = signal.getJSONObject("description")
            val iceServers = listOf(
                PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
                PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
            )
            ensureWebRtcFactory()
            val activeFactory = factory ?: throw IllegalStateException("A fábrica WebRTC não foi inicializada.")
            val activeEgl = egl ?: throw IllegalStateException("O contexto gráfico WebRTC não foi inicializado.")
            val config = PeerConnection.RTCConfiguration(iceServers)
            config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            peer = activeFactory.createPeerConnection(config, object : PeerConnection.Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                    updateNotification("WebRTC: " + state.toString())
                }
                override fun onIceConnectionReceivingChange(receiving: Boolean) {}
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
                override fun onIceCandidate(candidate: IceCandidate) {
                    signaling?.sendSignal(JSONObject().put("from", "android").put("type", "candidate")
                        .put("candidate", JSONObject().put("sdpMid", candidate.sdpMid)
                            .put("sdpMLineIndex", candidate.sdpMLineIndex).put("candidate", candidate.sdp)))
                }
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
                override fun onAddStream(stream: MediaStream?) {}
                override fun onRemoveStream(stream: MediaStream?) {}
                override fun onDataChannel(channel: DataChannel?) { if (channel != null) attachDataChannel(channel) }
                override fun onRenegotiationNeeded() {}
                override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
            }) ?: throw IllegalStateException("Não foi possível criar a conexão WebRTC.")

            capturer = ScreenCapturerAndroid(data, object : MediaProjection.Callback() {
                override fun onStop() { updateNotification("A captura foi encerrada pelo Android."); stopCall() }
            })
            surfaceHelper = SurfaceTextureHelper.create("RakyScreenCapture", activeEgl.eglBaseContext)
            videoSource = activeFactory.createVideoSource(true)
            capturer!!.initialize(surfaceHelper!!, applicationContext, videoSource!!.capturerObserver)
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
            capturer!!.startCapture(metrics.widthPixels.coerceAtLeast(360), metrics.heightPixels.coerceAtLeast(640), 15)
            videoTrack = activeFactory.createVideoTrack("raky-screen", videoSource!!)
            peer!!.addTrack(videoTrack!!, listOf("raky-screen-stream"))

            val remoteSdp = SessionDescription(SessionDescription.Type.OFFER, description.getString("sdp"))
            peer!!.setRemoteDescription(object : SdpObserver {
                override fun onCreateSuccess(desc: SessionDescription?) {}
                override fun onSetSuccess() {
                    synchronized(pendingCandidates) {
                        pendingCandidates.forEach { peer?.addIceCandidate(it) }
                        pendingCandidates.clear()
                    }
                    peer?.createAnswer(object : SdpObserver {
                        override fun onCreateSuccess(answer: SessionDescription?) {
                            if (answer == null) { updateNotification("Resposta WebRTC vazia."); return }
                            peer?.setLocalDescription(object : SdpObserver {
                                override fun onCreateSuccess(desc: SessionDescription?) {}
                                override fun onSetSuccess() {
                                    signaling?.sendSignal(JSONObject().put("from", "android").put("type", "answer")
                                        .put("description", JSONObject().put("type", "answer").put("sdp", answer.description)))
                                    updateNotification("Transmitindo tela. Controle remoto conectado quando o navegador confirmar.")
                                }
                                override fun onCreateFailure(error: String?) { updateNotification("Falha ao preparar resposta: " + error) }
                                override fun onSetFailure(error: String?) { updateNotification("Falha ao ativar resposta: " + error) }
                            }, answer)
                        }
                        override fun onSetSuccess() {}
                        override fun onCreateFailure(error: String?) { updateNotification("Falha ao criar resposta: " + error) }
                        override fun onSetFailure(error: String?) {}
                    }, MediaConstraints())
                }
                override fun onCreateFailure(error: String?) {}
                override fun onSetFailure(error: String?) { updateNotification("Oferta recusada pelo WebRTC: " + error) }
            }, remoteSdp)
        } catch (e: Exception) {
            updateNotification("Não foi possível iniciar a transmissão: " + (e.message ?: "erro"))
            stopCall()
        }
    }

    private fun addRemoteCandidate(json: JSONObject) {
        try {
            val candidate = IceCandidate(json.optString("sdpMid"), json.optInt("sdpMLineIndex"), json.getString("candidate"))
            val current = peer
            if (current?.remoteDescription != null) current.addIceCandidate(candidate)
            else synchronized(pendingCandidates) { pendingCandidates.add(candidate) }
        } catch (_: Exception) {}
    }

    private fun attachDataChannel(channel: DataChannel) {
        dataChannel?.unregisterObserver()
        dataChannel = channel
        channel.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previousAmount: Long) {}
            override fun onStateChange() {
                if (channel.state() == DataChannel.State.OPEN) updateNotification("Vídeo e controle conectados.")
            }
            override fun onMessage(buffer: DataChannel.Buffer) {
                if (buffer.binary) return
                val bytes = ByteArray(buffer.data.remaining())
                buffer.data.get(bytes)
                try { RemoteAccessibilityService.handleRemoteCommand(JSONObject(String(bytes))) } catch (_: Exception) {}
            }
        })
    }

    private fun stopCall() {
        try { dataChannel?.unregisterObserver(); dataChannel?.close(); dataChannel?.dispose() } catch (_: Exception) {}
        dataChannel = null
        try { peer?.close(); peer?.dispose() } catch (_: Exception) {}
        peer = null
        try { capturer?.stopCapture(); capturer?.dispose() } catch (_: Exception) {}
        capturer = null
        try { videoTrack?.dispose(); videoSource?.dispose(); surfaceHelper?.dispose() } catch (_: Exception) {}
        videoTrack = null; videoSource = null; surfaceHelper = null
        // Factory/EGL are retained between calls and released with the service.
        synchronized(pendingCandidates) { pendingCandidates.clear() }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel("raky_capture", "Raky Remote", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
    private fun buildNotification(message: String): Notification {
        val stopIntent = PendingIntent.getService(this, 2,
            Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, "raky_capture") else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder.setContentTitle("Raky Remote ativo").setContentText(message)
            .setSmallIcon(android.R.drawable.ic_menu_view).setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Parar", stopIntent).build()
    }
    private fun updateNotification(message: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }
    override fun onDestroy() {
        stopCall()
        signaling?.shutdown()
        signaling = null
        permissionData = null
        tokenRefresher.shutdownNow()
        try { factory?.dispose() } catch (_: Exception) {}
        factory = null
        try { egl?.release() } catch (_: Exception) {}
        egl = null
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object {
        const val ACTION_START = "com.raky.remote.START_CAPTURE"
        const val ACTION_ACCEPT_OFFER = "com.raky.remote.ACCEPT_OFFER"
        const val ACTION_SHOW_OFFER = "com.raky.remote.SHOW_OFFER"
        const val ACTION_STOP = "com.raky.remote.STOP_CAPTURE"
        private const val NOTIFICATION_ID = 410
        private val WEBRTC_INIT_LOCK = Any()
        @Volatile private var webRtcInitialized = false
    }
}