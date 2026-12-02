package com.nova.messenger

import android.content.Context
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
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

/**
 * WebRTC media session. Signaling is supplied by CallSignalingClient.
 * TURN servers must be supplied by a trusted deployment; STUN alone cannot
 * guarantee connectivity across carrier NATs.
 */
class WebRtcCallSession(
    context: Context,
    private val iceServers: List<PeerConnection.IceServer>,
    private val onLocalVideo: (VideoTrack?) -> Unit,
    private val onRemoteVideo: (VideoTrack?) -> Unit,
    private val onLocalAudio: (AudioTrack?) -> Unit,
    private val onLocalOffer: (String) -> Unit,
    private val onLocalAnswer: (String) -> Unit,
    private val onLocalIce: (String, Int, String) -> Unit,
    private val onState: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private val egl = EglBase.create()
    val eglContext: EglBase.Context get() = egl.eglBaseContext
    private val factory: PeerConnectionFactory
    private val peer: PeerConnection
    private val audioSource: AudioSource
    private val audioTrack: AudioTrack
    private val videoSource: VideoSource
    private val videoTrack: VideoTrack
    private val capturer: CameraVideoCapturer?
    private val textureHelper: SurfaceTextureHelper
    private var closed = false
    private var remoteDescriptionSet = false
    private val pendingRemoteCandidates = mutableListOf<IceCandidate>()

    init {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(appContext)
                .createInitializationOptions()
        )
        val encoder = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
        val decoder = DefaultVideoDecoderFactory(egl.eglBaseContext)
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoder)
            .setVideoDecoderFactory(decoder)
            .createPeerConnectionFactory()

        audioSource = factory.createAudioSource(MediaConstraints())
        audioTrack = factory.createAudioTrack("nova_audio", audioSource)
        audioTrack.setEnabled(true)

        videoSource = factory.createVideoSource(false)
        videoTrack = factory.createVideoTrack("nova_video", videoSource)
        videoTrack.setEnabled(true)
        textureHelper = SurfaceTextureHelper.create("NOVA-Camera", egl.eglBaseContext)
        capturer = createCameraCapturer()

        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }
        peer = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState) { }
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                onState("ice:${state.name.lowercase()}")
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) { }
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) { }
            override fun onIceCandidate(candidate: IceCandidate) {
                onLocalIce(candidate.sdp, candidate.sdpMLineIndex, candidate.sdpMid ?: "0")
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) { }
            override fun onAddStream(stream: org.webrtc.MediaStream) {
                stream.videoTracks.firstOrNull()?.let(onRemoteVideo)
            }
            override fun onRemoveStream(stream: org.webrtc.MediaStream) { onRemoteVideo(null) }
            override fun onDataChannel(channel: DataChannel) { }
            override fun onRenegotiationNeeded() { }
            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out org.webrtc.MediaStream>) {
                (receiver.track() as? VideoTrack)?.let(onRemoteVideo)
            }
            override fun onTrack(transceiver: org.webrtc.RtpTransceiver) {
                (transceiver.receiver.track() as? VideoTrack)?.let(onRemoteVideo)
            }
        }) ?: throw IllegalStateException("Unable to create WebRTC peer connection")

        peer.addTrack(audioTrack, listOf("nova_stream"))
        peer.addTrack(videoTrack, listOf("nova_stream"))
        onLocalAudio(audioTrack)
        onLocalVideo(videoTrack)
    }

    private fun createCameraCapturer(): CameraVideoCapturer? {
        val enumerator = Camera2Enumerator(appContext)
        val camera = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: return null
        return enumerator.createCapturer(camera, null)
    }

    fun startCamera(width: Int = 640, height: Int = 480, fps: Int = 24): Boolean {
        val camera = capturer ?: return false
        return try {
            camera.initialize(textureHelper, appContext, videoSource.capturerObserver)
            camera.startCapture(width, height, fps)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun createOffer() {
        peer.createOffer(object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) {
                peer.setLocalDescription(object : SdpObserver {
                    override fun onSetSuccess() { onLocalOffer(description.description) }
                    override fun onSetFailure(error: String) { onState("sdp-error:$error") }
                    override fun onCreateSuccess(value: SessionDescription) { }
                    override fun onCreateFailure(error: String) { onState("sdp-error:$error") }
                }, description)
            }
            override fun onSetSuccess() { }
            override fun onCreateFailure(error: String) { onState("offer-error:$error") }
            override fun onSetFailure(error: String) { onState("offer-error:$error") }
        }, MediaConstraints())
    }

    fun acceptOffer(sdp: String) {
        val offer = SessionDescription(SessionDescription.Type.OFFER, sdp)
        peer.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                synchronized(pendingRemoteCandidates) {
                    pendingRemoteCandidates.forEach { peer.addIceCandidate(it) }
                    pendingRemoteCandidates.clear()
                }
                peer.createAnswer(object : SdpObserver {
                    override fun onCreateSuccess(description: SessionDescription) {
                        peer.setLocalDescription(object : SdpObserver {
                            override fun onSetSuccess() { onLocalAnswer(description.description) }
                            override fun onSetFailure(error: String) { onState("answer-error:$error") }
                            override fun onCreateSuccess(value: SessionDescription) { }
                            override fun onCreateFailure(error: String) { onState("answer-error:$error") }
                        }, description)
                    }
                    override fun onSetSuccess() { }
                    override fun onCreateFailure(error: String) { onState("answer-error:$error") }
                    override fun onSetFailure(error: String) { onState("answer-error:$error") }
                }, MediaConstraints())
            }
            override fun onSetFailure(error: String) { onState("remote-offer-error:$error") }
            override fun onCreateSuccess(value: SessionDescription) { }
            override fun onCreateFailure(error: String) { onState("remote-offer-error:$error") }
        }, offer)
    }

    fun acceptAnswer(sdp: String) {
        peer.setRemoteDescription(object : SdpObserver {
            override fun onSetSuccess() {
                remoteDescriptionSet = true
                synchronized(pendingRemoteCandidates) {
                    pendingRemoteCandidates.forEach { peer.addIceCandidate(it) }
                    pendingRemoteCandidates.clear()
                }
                onState("remote-answer-set")
            }
            override fun onSetFailure(error: String) { onState("remote-answer-error:$error") }
            override fun onCreateSuccess(value: SessionDescription) { }
            override fun onCreateFailure(error: String) { onState("remote-answer-error:$error") }
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    fun addRemoteIce(sdp: String, lineIndex: Int, mid: String) {
        val candidate = IceCandidate(mid, lineIndex, sdp)
        if (remoteDescriptionSet) peer.addIceCandidate(candidate)
        else synchronized(pendingRemoteCandidates) { pendingRemoteCandidates.add(candidate) }
    }

    fun setMicrophoneEnabled(enabled: Boolean) { audioTrack.setEnabled(enabled) }
    fun setCameraEnabled(enabled: Boolean) { videoTrack.setEnabled(enabled) }

    fun close() {
        if (closed) return
        closed = true
        try { capturer?.stopCapture() } catch (_: Exception) { }
        try { capturer?.dispose() } catch (_: Exception) { }
        peer.close()
        peer.dispose()
        audioTrack.dispose()
        audioSource.dispose()
        videoTrack.dispose()
        videoSource.dispose()
        textureHelper.dispose()
        factory.dispose()
        egl.release()
        onLocalVideo(null)
        onRemoteVideo(null)
        onLocalAudio(null)
    }
}
