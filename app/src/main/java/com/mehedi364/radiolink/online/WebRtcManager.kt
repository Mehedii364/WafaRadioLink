package com.mehedi364.radiolink.online

import android.content.Context
import android.media.AudioManager
import android.util.Log
import com.mehedi364.radiolink.data.Peer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SessionDescription

/**
 * Full-mesh, audio-only WebRTC for online rooms. One PeerConnection per
 * remote peer; offer/answer/ICE flow through [FirebaseSignaling]. The
 * lexicographically smaller peer id initiates the offer.
 *
 * STUN only (stun:stun.l.google.com:19302); no TURN server, so calls may
 * fail behind strict NAT. Recommended max ~8 peers per online room (mesh
 * limitation).
 */
class WebRtcManager(
    private val context: Context,
    private val signaling: FirebaseSignaling
) {
    companion object {
        private const val TAG = "WebRtcManager"
        private const val STUN_URL = "stun:stun.l.google.com:19302"
        private const val LOCAL_TRACK_ID = "local_audio"
        private const val LOCAL_STREAM_ID = "local_stream"
        private const val SIGNAL_OFFER = "offer"
        private const val SIGNAL_ANSWER = "answer"
        private const val SIGNAL_CANDIDATE = "candidate"
        private const val SIGNAL_SOS = "sos"
        private const val SIGNAL_RING = "ring"

        @Volatile
        private var factoryInitialized = false

        private fun ensureFactoryInitialized(context: Context) {
            if (factoryInitialized) return
            synchronized(this) {
                if (factoryInitialized) return
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(context)
                        .createInitializationOptions()
                )
                factoryInitialized = true
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _remoteSpeakers = MutableStateFlow<List<String>>(emptyList())

    /** Peer ids currently flagged speaking=true in the room. */
    val remoteSpeakers: StateFlow<List<String>> = _remoteSpeakers.asStateFlow()

    /**
     * Invoked with the sender's peer id when an SOS signal arrives from a
     * peer in the current room. Set by AppState; null means SOS signals are
     * ignored.
     */
    var onSosReceived: ((fromPeerId: String) -> Unit)? = null

    /**
     * Invoked with the sender's peer id when a ring signal arrives from a
     * peer in the current room (1-tap ring alert, v1.2.0). Set by AppState.
     */
    var onRingReceived: ((fromPeerId: String) -> Unit)? = null

    private var factory: PeerConnectionFactory? = null
    private var localAudioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null

    private val connections = mutableMapOf<String, PeerConnection>()
    private val pendingCandidates = mutableMapOf<String, MutableList<IceCandidate>>()
    private val speakingPeers = mutableSetOf<String>()

    private var roomId: String? = null
    private var self: Peer? = null
    private var peersHandle: FirebaseSignaling.ListenerHandle? = null
    private var signalsHandle: FirebaseSignaling.ListenerHandle? = null
    private var speakingHandle: FirebaseSignaling.ListenerHandle? = null
    private var talking = false

    fun joinRoom(roomId: String, self: Peer) {
        if (!signaling.isConfigured) {
            Log.w(TAG, "joinRoom ignored: Firebase not configured")
            return
        }
        if (this.roomId == roomId && this.self?.id == self.id) return
        leaveRoom()
        this.roomId = roomId
        this.self = self

        ensureFactoryInitialized(context.applicationContext)
        val factory = PeerConnectionFactory.builder().createPeerConnectionFactory()
        this.factory = factory
        val audioSource = factory.createAudioSource(MediaConstraints())
        localAudioSource = audioSource
        val audioTrack = factory.createAudioTrack(LOCAL_TRACK_ID, audioSource)
        audioTrack.setEnabled(false)
        localAudioTrack = audioTrack
        talking = false

        signaling.joinRoom(roomId, self)
        peersHandle = signaling.observePeers(roomId) { peers -> onPeersChanged(peers) }
        signalsHandle = signaling.observeSignals(self.id) { from, type, sdp, candidate ->
            onSignal(from, type, sdp, candidate)
        }
        speakingHandle = signaling.observeSpeaking(roomId) { speakers ->
            val selfId = this.self?.id
            speakingPeers.clear()
            speakingPeers.addAll(speakers.filter { it != selfId })
            updateRemoteSpeakers()
        }
    }

    fun leaveRoom() {
        signaling.removeListener(peersHandle)
        signaling.removeListener(signalsHandle)
        signaling.removeListener(speakingHandle)
        peersHandle = null
        signalsHandle = null
        speakingHandle = null
        signaling.leaveRoom()
        closeAllConnections()
        localAudioTrack?.dispose()
        localAudioTrack = null
        localAudioSource?.dispose()
        localAudioSource = null
        factory?.dispose()
        factory = null
        roomId = null
        self = null
        talking = false
        speakingPeers.clear()
        _remoteSpeakers.value = emptyList()
    }

    /**
     * Enables/disables the local audio track. setTalking(false) mutes the
     * track so the channel is silent while PTT is not pressed.
     */
    fun setTalking(talking: Boolean) {
        this.talking = talking
        localAudioTrack?.setEnabled(talking)
        signaling.setSpeaking(talking)
    }

    fun setSpeakerMode(on: Boolean) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = on
    }

    fun release() {
        leaveRoom()
        scope.cancel()
    }

    private fun onPeersChanged(peers: List<Peer>) {
        val selfId = self?.id ?: return
        val remoteIds = peers.map { it.id }.filter { it != selfId }.toSet()

        // Close connections to peers that left.
        val gone = connections.keys - remoteIds
        for (id in gone) closeConnection(id)

        // The lexicographically smaller peer id initiates the offer.
        for (id in remoteIds) {
            if (!connections.containsKey(id) && selfId < id) {
                createConnection(id, initiator = true)
            }
        }
    }

    private fun createConnection(peerId: String, initiator: Boolean) {
        val factory = factory ?: return
        val config = PeerConnection.RTCConfiguration(
            listOf(PeerConnection.IceServer.builder(STUN_URL).createIceServer())
        )
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        val observer = object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                signaling.sendSignal(
                    peerId, SIGNAL_CANDIDATE, null, encodeCandidate(candidate)
                )
            }

            override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
                // Remote audio plays automatically via the default
                // AudioDeviceModule; nothing to wire up manually.
            }

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
                if (state == PeerConnection.IceConnectionState.DISCONNECTED ||
                    state == PeerConnection.IceConnectionState.FAILED ||
                    state == PeerConnection.IceConnectionState.CLOSED
                ) {
                    closeConnection(peerId)
                }
            }

            override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
            override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
            override fun onAddStream(stream: MediaStream) = Unit
            override fun onRemoveStream(stream: MediaStream) = Unit
            override fun onDataChannel(dataChannel: org.webrtc.DataChannel) = Unit
            override fun onRenegotiationNeeded() = Unit
            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) = Unit
            override fun onSelectedCandidatePairChanged(event: org.webrtc.CandidatePairChangeEvent) = Unit
            override fun onTrack(transceiver: org.webrtc.RtpTransceiver) = Unit
            override fun onRemoveTrack(receiver: RtpReceiver) = Unit
        }
        val connection = factory.createPeerConnection(config, observer) ?: return
        localAudioTrack?.let { connection.addTrack(it, listOf(LOCAL_STREAM_ID)) }
        connections[peerId] = connection
        if (initiator) {
            connection.createOffer(
                object : SimpleSdpObserver("createOffer:$peerId") {
                    override fun onCreateSuccess(desc: SessionDescription) {
                        connection.setLocalDescription(
                            SimpleSdpObserver("setLocalOffer:$peerId"), desc
                        )
                        signaling.sendSignal(peerId, SIGNAL_OFFER, desc.description, null)
                    }
                },
                MediaConstraints()
            )
        }
    }

    private fun onSignal(from: String, type: String, sdp: String?, candidate: String?) {
        when (type) {
            SIGNAL_OFFER -> {
                if (sdp == null) return
                val connection = connections[from]
                    ?: run {
                        createConnection(from, initiator = false)
                        connections[from]
                    } ?: return
                connection.setRemoteDescription(
                    object : SimpleSdpObserver("setRemoteOffer:$from") {
                        override fun onSetSuccess() {
                            connection.createAnswer(
                                object : SimpleSdpObserver("createAnswer:$from") {
                                    override fun onCreateSuccess(desc: SessionDescription) {
                                        connection.setLocalDescription(
                                            SimpleSdpObserver("setLocalAnswer:$from"), desc
                                        )
                                        signaling.sendSignal(
                                            from, SIGNAL_ANSWER, desc.description, null
                                        )
                                    }
                                },
                                MediaConstraints()
                            )
                            drainPendingCandidates(from)
                        }
                    },
                    SessionDescription(SessionDescription.Type.OFFER, sdp)
                )
            }
            SIGNAL_ANSWER -> {
                if (sdp == null) return
                val connection = connections[from] ?: return
                connection.setRemoteDescription(
                    object : SimpleSdpObserver("setRemoteAnswer:$from") {
                        override fun onSetSuccess() {
                            drainPendingCandidates(from)
                        }
                    },
                    SessionDescription(SessionDescription.Type.ANSWER, sdp)
                )
            }
            SIGNAL_CANDIDATE -> {
                if (candidate == null) return
                val ice = decodeCandidate(candidate) ?: return
                val connection = connections[from]
                if (connection == null || connection.remoteDescription == null) {
                    pendingCandidates.getOrPut(from) { mutableListOf() }.add(ice)
                } else {
                    connection.addIceCandidate(ice)
                }
            }
            SIGNAL_SOS -> {
                // An SOS alert from a peer in the room — surface it to the app.
                onSosReceived?.invoke(from)
            }
            SIGNAL_RING -> {
                // A ring alert from a peer in the room — surface it to the app.
                onRingReceived?.invoke(from)
            }
        }
    }

    private fun drainPendingCandidates(peerId: String) {
        val connection = connections[peerId] ?: return
        val queued = pendingCandidates.remove(peerId) ?: return
        for (candidate in queued) connection.addIceCandidate(candidate)
    }

    private fun closeConnection(peerId: String) {
        connections.remove(peerId)?.close()
        pendingCandidates.remove(peerId)
        speakingPeers.remove(peerId)
        updateRemoteSpeakers()
    }

    private fun closeAllConnections() {
        for (connection in connections.values) connection.close()
        connections.clear()
        pendingCandidates.clear()
    }

    private fun updateRemoteSpeakers() {
        _remoteSpeakers.value = speakingPeers.sorted()
    }

    private fun encodeCandidate(candidate: IceCandidate): String {
        return JSONObject().apply {
            put("sdpMid", candidate.sdpMid)
            put("sdpMLineIndex", candidate.sdpMLineIndex)
            put("sdp", candidate.sdp)
        }.toString()
    }

    private fun decodeCandidate(encoded: String): IceCandidate? {
        return try {
            val json = JSONObject(encoded)
            IceCandidate(
                json.getString("sdpMid"),
                json.getInt("sdpMLineIndex"),
                json.getString("sdp")
            )
        } catch (e: Exception) {
            Log.w(TAG, "Bad ICE candidate JSON: ${e.message}")
            null
        }
    }

    private open class SimpleSdpObserver(private val tag: String) :
        org.webrtc.SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String) {
            Log.w(TAG, "$tag create failed: $error")
        }

        override fun onSetFailure(error: String) {
            Log.w(TAG, "$tag set failed: $error")
        }
    }
}
