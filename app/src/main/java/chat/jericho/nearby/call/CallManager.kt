package chat.jericho.nearby.call

import android.content.Context
import android.media.AudioManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

sealed interface CallState {
    data object Idle : CallState
    data class Ringing(val video: Boolean) : CallState
    data class Dialling(val video: Boolean) : CallState
    data class Active(val video: Boolean) : CallState
    data class Ended(val reason: String) : CallState
}

/**
 * One call at a time, peer to peer over the local link. Signalling travels inside the already
 * encrypted socket, and because both phones are on the same network only host candidates are used:
 * no STUN, no TURN, no server.
 */
class CallManager(
    private val context: Context,
    private val send: (String) -> Unit,
) {
    private val _state = MutableStateFlow<CallState>(CallState.Idle)
    val state: StateFlow<CallState> = _state

    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var capturer: CameraVideoCapturer? = null
    private var captureHelper: SurfaceTextureHelper? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var localView: SurfaceViewRenderer? = null
    private var remoteView: SurfaceViewRenderer? = null
    private var localBoundView: SurfaceViewRenderer? = null
    private var remoteBoundView: SurfaceViewRenderer? = null
    private var localBoundTrack: VideoTrack? = null
    private var remoteBoundTrack: VideoTrack? = null
    private val pendingCandidates = mutableListOf<IceCandidate>()
    private var remoteDescriptionSet = false
    private var videoCall = false
    private var frontCamera = true

    val isBusy: Boolean get() = _state.value is CallState.Active || _state.value is CallState.Dialling

    fun startCall(video: Boolean) {
        if (_state.value is CallState.Active || _state.value is CallState.Dialling) return
        videoCall = video
        _state.value = CallState.Dialling(video)
        try {
            prepare()
            peerConnection?.createOffer(
                sdpObserver(onCreated = { sdp ->
                    peerConnection?.setLocalDescription(sdpObserver(), sdp)
                    send("offer|" + (if (video) "1" else "0") + "|" + sdp.description)
                }),
                MediaConstraints(),
            )
        } catch (error: Exception) {
            finish("مش قادر أبدأ المكالمة: ${error.message}")
        }
    }

    fun onSignal(payload: String) {
        val parts = payload.split("|", limit = 3)
        when (parts.firstOrNull()) {
            "offer" -> handleOffer(parts.getOrNull(1) == "1", parts.getOrNull(2).orEmpty())
            "answer" -> handleAnswer(parts.getOrNull(1).orEmpty())
            "ice" -> handleIce(payload)
            "busy" -> finish("الجهاز التاني مشغول في مكالمة تانية")
            "end" -> finish("الجهاز التاني قفل المكالمة")
        }
    }

    fun accept() {
        val ringing = _state.value as? CallState.Ringing ?: return
        videoCall = ringing.video
        try {
            prepare()
            val remote = pendingOffer ?: return
            peerConnection?.setRemoteDescription(
                sdpObserver(onSet = {
                    remoteDescriptionSet = true
                    flushCandidates()
                    peerConnection?.createAnswer(
                        sdpObserver(onCreated = { sdp ->
                            peerConnection?.setLocalDescription(sdpObserver(), sdp)
                            send("answer|" + sdp.description)
                            _state.value = CallState.Active(videoCall)
                            routeAudio()
                        }),
                        MediaConstraints(),
                    )
                }),
                remote,
            )
            pendingOffer = null
        } catch (error: Exception) {
            finish("مش قادر أرد على المكالمة: ${error.message}")
        }
    }

    fun decline() {
        send("end")
        finish("اتلغت المكالمة")
    }

    fun hangup() {
        send("end")
        finish("قفلت المكالمة")
    }

    fun toggleMute() {
        _muted.value = !_muted.value
        audioTrack?.setEnabled(!_muted.value)
    }

    fun switchCamera() {
        val current = capturer ?: return
        frontCamera = !frontCamera
        current.switchCamera(null)
    }

    fun attachLocalView(view: SurfaceViewRenderer) {
        if (localView !== view) {
            localView = view
            localBoundView = null
            localBoundTrack = null
        }
        bindLocalView()
    }

    fun attachRemoteView(view: SurfaceViewRenderer) {
        if (remoteView !== view) {
            remoteView = view
            remoteBoundView = null
            remoteBoundTrack = null
        }
        bindRemoteView()
    }

    /**
     * SurfaceViewRenderer.init() may run once per view, and the Compose screen calls these attach
     * callbacks on every recomposition, so both the init and the sink are tied to the instance
     * that is actually on screen rather than to the call.
     */
    private fun bindLocalView() {
        val view = localView ?: return
        val egl = eglBase ?: return
        if (localBoundView !== view) {
            view.init(egl.eglBaseContext, null)
            localBoundView = view
            localBoundTrack = null
        }
        val track = videoTrack ?: return
        if (localBoundTrack !== track) {
            track.addSink(view)
            localBoundTrack = track
        }
    }

    private fun bindRemoteView() {
        val view = remoteView ?: return
        val egl = eglBase ?: return
        if (remoteBoundView !== view) {
            view.init(egl.eglBaseContext, null)
            remoteBoundView = view
            remoteBoundTrack = null
        }
        val track = remoteVideoTrack ?: return
        if (remoteBoundTrack !== track) {
            track.addSink(view)
            remoteBoundTrack = track
        }
    }

    private var pendingOffer: SessionDescription? = null

    private fun handleOffer(video: Boolean, sdpText: String) {
        if (_state.value is CallState.Active || _state.value is CallState.Dialling) {
            send("busy")
            return
        }
        videoCall = video
        pendingOffer = SessionDescription(SessionDescription.Type.OFFER, sdpText)
        _state.value = CallState.Ringing(video)
    }

    private fun handleAnswer(sdpText: String) {
        val description = SessionDescription(SessionDescription.Type.ANSWER, sdpText)
        peerConnection?.setRemoteDescription(
            sdpObserver(onSet = {
                remoteDescriptionSet = true
                flushCandidates()
                _state.value = CallState.Active(videoCall)
                routeAudio()
            }),
            description,
        )
    }

    private fun handleIce(payload: String) {
        val parts = payload.split("|", limit = 4)
        if (parts.size < 4) return
        val index = parts[2].toIntOrNull() ?: 0
        val candidate = IceCandidate(parts[1], index, parts[3])
        if (remoteDescriptionSet) {
            peerConnection?.addIceCandidate(candidate)
        } else {
            pendingCandidates += candidate
        }
    }

    private fun flushCandidates() {
        val connection = peerConnection ?: return
        pendingCandidates.forEach { connection.addIceCandidate(it) }
        pendingCandidates.clear()
    }

    private fun prepare() {
        ensureFactory()
        closePeerConnection()
        val connection = createPeerConnection()
        peerConnection = connection

        val source = factory?.createAudioSource(MediaConstraints())
        audioSource = source
        val track = source?.let { factory?.createAudioTrack("audio0", it) }
        audioTrack = track
        track?.let { connection.addTrack(it, listOf("stream0")) }

        if (videoCall) {
            startVideo(connection)
        }
    }

    private fun startVideo(connection: PeerConnection) {
        val videoCapturer = createCapturer() ?: return
        capturer = videoCapturer
        val source = factory?.createVideoSource(videoCapturer.isScreencast)
        videoSource = source ?: return
        val helper = SurfaceTextureHelper.create("capture", eglBase?.eglBaseContext)
        captureHelper = helper
        videoCapturer.initialize(helper, context, source.capturerObserver)
        videoCapturer.startCapture(VIDEO_WIDTH, VIDEO_HEIGHT, VIDEO_FPS)
        val track = factory?.createVideoTrack("video0", source) ?: return
        videoTrack = track
        connection.addTrack(track, listOf("stream0"))
        bindLocalView()
    }

    private fun createCapturer(): CameraVideoCapturer? {
        val enumerator = Camera2Enumerator(context)
        val names = enumerator.deviceNames
        val chosen = names.firstOrNull { enumerator.isFrontFacing(it) } ?: names.firstOrNull() ?: return null
        return enumerator.createCapturer(chosen, null)
    }

    private fun ensureFactory() {
        if (factory != null) return
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setEnableInternalTracer(false)
                .createInitializationOptions(),
        )
        val egl = EglBase.create()
        eglBase = egl
        val encoder = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
        val decoder = DefaultVideoDecoderFactory(egl.eglBaseContext)
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoder)
            .setVideoDecoderFactory(decoder)
            .createPeerConnectionFactory()
    }

    private fun createPeerConnection(): PeerConnection {
        val config = PeerConnection.RTCConfiguration(listOf<PeerConnection.IceServer>()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        return factory?.createPeerConnection(config, observer) ?: error("WebRTC مش جاهز")
    }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            if (state == PeerConnection.IceConnectionState.FAILED) {
                send("end")
                finish("الاتصال المباشر فشل")
            }
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit

        override fun onIceCandidate(candidate: IceCandidate?) {
            val ice = candidate ?: return
            send("ice|" + ice.sdpMid + "|" + ice.sdpMLineIndex + "|" + ice.sdp)
        }

        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

        override fun onAddStream(stream: MediaStream?) {
            stream?.videoTracks?.firstOrNull()?.let { attachRemote(it) }
        }

        override fun onRemoveStream(stream: MediaStream?) = Unit

        override fun onDataChannel(channel: DataChannel?) = Unit

        override fun onRenegotiationNeeded() = Unit

        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
            val track = receiver?.track()
            if (track is VideoTrack) attachRemote(track)
        }

        override fun onSelectedCandidatePairChanged(event: org.webrtc.CandidatePairChangeEvent?) = Unit
    }

    private fun attachRemote(track: VideoTrack) {
        remoteVideoTrack = track
        bindRemoteView()
    }

    private fun sdpObserver(onCreated: (SessionDescription) -> Unit = {}, onSet: () -> Unit = {}) =
        object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                if (sdp != null) onCreated(sdp)
            }

            override fun onSetSuccess() = onSet()

            override fun onCreateFailure(error: String?) = Unit

            override fun onSetFailure(error: String?) = Unit
        }

    private fun routeAudio() {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        audio.isSpeakerphoneOn = videoCall
    }

    private fun finish(reason: String) {
        _state.value = CallState.Ended(reason)
        closePeerConnection()
        stopCapture()
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audio?.mode = AudioManager.MODE_NORMAL
    }

    fun dismiss() {
        _state.value = CallState.Idle
    }

    private fun closePeerConnection() {
        try {
            peerConnection?.close()
        } catch (ignored: Exception) {
            // already closed
        }
        peerConnection = null
        remoteVideoTrack = null
        remoteBoundTrack = null
        remoteDescriptionSet = false
        pendingCandidates.clear()
    }

    private fun stopCapture() {
        try {
            capturer?.stopCapture()
            capturer?.dispose()
        } catch (ignored: Exception) {
            // already stopped
        }
        capturer = null
        captureHelper?.dispose()
        captureHelper = null
        videoSource?.dispose()
        videoSource = null
        videoTrack?.dispose()
        videoTrack = null
        audioTrack?.dispose()
        audioTrack = null
        audioSource?.dispose()
        audioSource = null
    }

    fun release() {
        finish("قفلت")
        localView?.release()
        localView = null
        remoteView?.release()
        remoteView = null
        factory?.dispose()
        factory = null
        eglBase?.release()
        eglBase = null
    }

    private companion object {
        const val VIDEO_WIDTH = 640
        const val VIDEO_HEIGHT = 480
        const val VIDEO_FPS = 24
    }
}
