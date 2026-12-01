package com.mehedi364.radiolink.offline

import android.util.Log
import com.mehedi364.radiolink.audio.AudioEngine
import com.mehedi364.radiolink.audio.OpusCodec
import com.mehedi364.radiolink.data.Peer
import com.mehedi364.radiolink.data.RadioMode
import com.mehedi364.radiolink.data.TalkState
import com.mehedi364.radiolink.net.Crypto
import com.mehedi364.radiolink.net.Packet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.SecretKey

/**
 * Offline voice session: capture -> Opus (when available) -> AES-256-GCM
 * encryption (private rooms only) -> UDP multicast, and the reverse on
 * receive. Works over the Wi-Fi LAN transport, the Wi-Fi Direct transport,
 * or — in bridge mode — the LAN transport with [MeshRelay] bridging to
 * the P2P group and multi-hop relaying to out-of-range phones.
 *
 * The active transport is the P2P transport only in [RadioMode.OFFLINE_P2P];
 * every other offline mode uses the LAN transport. Changing [mode] while
 * started re-attaches the packet handler to the new active transport.
 *
 * v1.1.0 fix: [start] now starts BOTH transports. In v1.0.0 the transports
 * were constructed but never started, so their sockets stayed null and
 * offline voice could neither send nor receive. Starting both is safe —
 * the two sockets share the port (SO_REUSEADDR) and join the same
 * multicast group on every interface, exactly as [UdpVoiceTransport]
 * documents; the session listens on the active transport only, and the
 * duplicate deliveries between the two sockets are filtered by the
 * (senderId, seq) dedup in [handlePacket] and in [MeshRelay].
 *
 * The session also dedups incoming packets itself: [MeshRelay] re-broadcasts
 * every packet once per node, so the session would otherwise play a
 * relayed copy of a frame it already played directly. Duplicates are
 * dropped before any playback or peer bookkeeping.
 *
 * Every packet this session emits carries [Packet.FLAG_RELAYABLE] and
 * TTL [Packet.MAX_TTL], so the mesh can relay it up to 3 hops.
 */
class OfflineSession(
    private val audioEngine: AudioEngine,
    private val opusCodec: OpusCodec,
    private val lanTransport: UdpVoiceTransport,
    private val p2pTransport: UdpVoiceTransport,
    private val senderId: String
) {
    var mode: RadioMode = RadioMode.OFFLINE_LAN
        set(value) {
            field = value
            if (started) attachPacketHandler()
        }

    var channel: Int = DEFAULT_CHANNEL
        set(value) {
            field = value.coerceIn(MIN_CHANNEL, MAX_CHANNEL)
        }

    /** Null = public channel, no encryption. Set for private rooms. */
    var roomKey: SecretKey? = null

    /** Whether the roger beep plays locally on PTT release. Set by AppState
     *  from the user's settings toggle. */
    @Volatile
    var rogerBeepEnabled: Boolean = true

    private val _talkState = MutableStateFlow<TalkState>(TalkState.Idle)
    val talkState: StateFlow<TalkState> = _talkState.asStateFlow()

    private val _heardChannels = MutableStateFlow<Set<Int>>(emptySet())
    val heardChannels: StateFlow<Set<Int>> = _heardChannels.asStateFlow()

    private val _peers = MutableStateFlow<List<Peer>>(emptyList())
    val peers: StateFlow<List<Peer>> = _peers.asStateFlow()

    /**
     * Hop count of the most recently heard audio packet on the current
     * channel: 0 = heard directly, 1..3 = heard via that many relays.
     * The UI shows this as "Direct" or "Relay: N hops".
     */
    private val _lastAudioHops = MutableStateFlow(0)
    val lastAudioHops: StateFlow<Int> = _lastAudioHops.asStateFlow()

    /** Hex form of our own senderId, as it appears in parsed packets. */
    private val ownSenderHex: String = Packet.senderIdHex(senderId)

    /**
     * Invoked (sender id hex) when an SOS or ring packet arrives from a
     * peer on the current channel. Set by AppState; null means the
     * packet is only recorded as a peer, with no alert. v1.1.0 had no
     * offline SOS callback at all — offline SOS packets were silently
     * recorded as presence.
     */
    var onSosReceived: ((senderIdHex: String) -> Unit)? = null
    var onRingReceived: ((senderIdHex: String) -> Unit)? = null

    private val seq = AtomicLong(0L)

    /** (senderId, seq) -> first-seen wall time; dedups relayed copies. */
    private val seenPackets = LinkedHashMap<Pair<String, Long>, Long>()
    private val seenLock = Any()

    @Volatile
    private var started = false

    @Volatile
    private var talking = false

    private var scope: CoroutineScope? = null
    private var silenceJob: Job? = null

    fun start() {
        if (started) return
        started = true
        // v1.1.0: the transports must be started, or no offline voice
        // flows at all (v1.0.0 never started them). Both are started even
        // in single-segment modes: the relay needs both sockets to bridge
        // and to re-broadcast, and starting an idle socket is harmless.
        if (!lanTransport.start()) {
            Log.w(TAG, "LAN UDP transport failed to start; offline voice degraded")
        }
        if (!p2pTransport.start()) {
            Log.w(TAG, "P2P UDP transport failed to start; offline voice degraded")
        }
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        _heardChannels.value = emptySet()
        _peers.value = emptyList()
        _lastAudioHops.value = 0
        _talkState.value = TalkState.Idle
        attachPacketHandler()
        audioEngine.startPlayback()
        scope?.launch {
            while (isActive) {
                sendPresence()
                pruneStalePeers()
                delay(PRESENCE_INTERVAL_MS)
            }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        talking = false
        silenceJob?.cancel()
        silenceJob = null
        scope?.cancel()
        scope = null
        try {
            audioEngine.stopCapture()
        } catch (_: Exception) {
        }
        try {
            audioEngine.stopPlayback()
        } catch (_: Exception) {
        }
        lanTransport.onPacket = null
        p2pTransport.onPacket = null
        lanTransport.stop()
        p2pTransport.stop()
        synchronized(seenLock) { seenPackets.clear() }
        _talkState.value = TalkState.Idle
    }

    fun startTalking() {
        if (!started || talking) return
        talking = true
        _talkState.value = TalkState.Talking
        val captureStarted = try {
            audioEngine.startCapture { pcm -> onCaptureFrame(pcm) }
        } catch (_: Exception) {
            false
        }
        if (!captureStarted) {
            talking = false
            _talkState.value = TalkState.Idle
        }
    }

    /** Stops capture and plays the roger beep locally via [AudioEngine]. */
    fun stopTalking() {
        if (!talking) return
        talking = false
        try {
            audioEngine.stopCapture()
        } catch (_: Exception) {
        }
        if (rogerBeepEnabled) {
            try {
                audioEngine.playRogerBeep()
            } catch (_: Exception) {
            }
        }
        _talkState.value = TalkState.Idle
    }

    /** Sends a TYPE_SOS packet 3 times, unencrypted, on the current channel. */
    fun sendSos() {
        if (!started) return
        val currentScope = scope ?: return
        currentScope.launch {
            repeat(SOS_REPEAT_COUNT) { index ->
                val packet = Packet.build(
                    Packet.TYPE_SOS, channel, senderId,
                    seq.getAndIncrement(), Packet.FLAG_RELAYABLE, ByteArray(0)
                )
                activeTransport().send(packet)
                if (index < SOS_REPEAT_COUNT - 1) delay(SOS_REPEAT_DELAY_MS)
            }
        }
    }

    /**
     * Sends a TYPE_RING packet 3 times, unencrypted, on the current
     * channel — the 1-tap ring alert (guard duty). Receivers play a loud
     * alert tone. Same repeat/delay as SOS so it survives one dropped
     * UDP packet.
     */
    fun sendRing() {
        if (!started) return
        val currentScope = scope ?: return
        currentScope.launch {
            repeat(SOS_REPEAT_COUNT) { index ->
                val packet = Packet.build(
                    Packet.TYPE_RING, channel, senderId,
                    seq.getAndIncrement(), Packet.FLAG_RELAYABLE, ByteArray(0)
                )
                activeTransport().send(packet)
                if (index < SOS_REPEAT_COUNT - 1) delay(SOS_REPEAT_DELAY_MS)
            }
        }
    }

    private fun activeTransport(): UdpVoiceTransport =
        if (mode == RadioMode.OFFLINE_P2P) p2pTransport else lanTransport

    private fun attachPacketHandler() {
        lanTransport.onPacket = null
        p2pTransport.onPacket = null
        activeTransport().onPacket = ::handlePacket
    }

    private fun onCaptureFrame(pcm: ByteArray) {
        if (!talking || !started) return
        try {
            var payload = pcm
            var flags = NO_FLAGS
            if (opusCodec.available) {
                val encoded = opusCodec.encode(pcm)
                if (encoded != null) {
                    payload = encoded
                    flags = flags or Packet.FLAG_OPUS
                }
            }
            val key = roomKey
            if (key != null) {
                payload = Crypto.encrypt(key, payload)
                flags = flags or Packet.FLAG_ENCRYPTED
            }
            flags = flags or Packet.FLAG_RELAYABLE
            val packet = Packet.build(
                Packet.TYPE_AUDIO, channel, senderId,
                seq.getAndIncrement(), flags, payload
            )
            activeTransport().send(packet)
        } catch (_: Exception) {
            // Drop this frame; never crash the capture thread.
        }
    }

    private fun handlePacket(packet: Packet.Parsed, _from: InetAddress) {
        if (!started) return
        if (packet.senderId == ownSenderHex) return
        if (!markSeen(packet)) return
        // Channel 0 is room/broadcast control and is accepted on any channel.
        // Audio and presence on other channels are noted for channel
        // scanning but never played and never listed as peers here.
        if (packet.channel != CONTROL_CHANNEL && packet.channel != channel) {
            if (packet.channel in MIN_CHANNEL..MAX_CHANNEL) {
                _heardChannels.update { it + packet.channel }
            }
            return
        }
        when (packet.type) {
            Packet.TYPE_AUDIO -> handleAudio(packet)
            Packet.TYPE_SOS -> {
                recordPeer(packet.senderId, Packet.hopsOf(packet))
                if (packet.channel in MIN_CHANNEL..MAX_CHANNEL) {
                    _heardChannels.update { it + packet.channel }
                }
                onSosReceived?.invoke(packet.senderId)
            }
            Packet.TYPE_RING -> {
                recordPeer(packet.senderId, Packet.hopsOf(packet))
                if (packet.channel in MIN_CHANNEL..MAX_CHANNEL) {
                    _heardChannels.update { it + packet.channel }
                }
                onRingReceived?.invoke(packet.senderId)
            }
            Packet.TYPE_PRESENCE, Packet.TYPE_CONTROL -> {
                recordPeer(packet.senderId, Packet.hopsOf(packet))
                if (packet.channel in MIN_CHANNEL..MAX_CHANNEL) {
                    _heardChannels.update { it + packet.channel }
                }
            }

            else -> {
                // Unknown packet type: ignore.
            }
        }
    }

    /**
     * Records (senderId, seq) and returns false when this exact packet
     * was already handled — the mesh relay re-broadcasts every packet
     * once per node, so without this the session would play a relayed
     * copy of a frame it already played directly.
     */
    private fun markSeen(packet: Packet.Parsed): Boolean {
        val key = packet.senderId to packet.seq
        val now = System.currentTimeMillis()
        synchronized(seenLock) {
            val iterator = seenPackets.entries.iterator()
            while (iterator.hasNext()) {
                if (now - iterator.next().value > SEEN_WINDOW_MS) iterator.remove()
            }
            if (seenPackets.containsKey(key)) return false
            seenPackets[key] = now
            while (seenPackets.size > MAX_SEEN_ENTRIES) {
                val eldest = seenPackets.entries.iterator()
                if (eldest.hasNext()) {
                    eldest.next()
                    eldest.remove()
                } else {
                    break
                }
            }
            return true
        }
    }

    private fun handleAudio(packet: Packet.Parsed) {
        var payload = packet.payload
        if (packet.flags and Packet.FLAG_ENCRYPTED != 0) {
            val key = roomKey ?: return
            payload = Crypto.decrypt(key, payload) ?: return
        }
        val pcm: ByteArray = if (packet.flags and Packet.FLAG_OPUS != 0) {
            opusCodec.decode(payload) ?: return
        } else {
            payload
        }
        try {
            audioEngine.playPcm(pcm)
        } catch (_: Exception) {
            return
        }
        val hops = Packet.hopsOf(packet)
        _lastAudioHops.value = hops
        recordPeer(packet.senderId, hops)
        if (packet.channel in MIN_CHANNEL..MAX_CHANNEL) {
            _heardChannels.update { it + packet.channel }
        }
        onAudioReceived(packet.senderId)
    }

    private fun onAudioReceived(senderIdHex: String) {
        if (talking) return
        _talkState.value = TalkState.Listening(senderIdHex)
        silenceJob?.cancel()
        silenceJob = scope?.launch {
            delay(LISTENING_SILENCE_MS)
            if (_talkState.value is TalkState.Listening) {
                _talkState.value = TalkState.Idle
            }
        }
    }

    private fun sendPresence() {
        if (!started) return
        try {
            // Presence carries an empty payload: the sender identity and
            // channel are already in the (unencrypted) packet header.
            // Relayable, so far peers learn about us through the mesh.
            val packet = Packet.build(
                Packet.TYPE_PRESENCE, channel, senderId,
                seq.getAndIncrement(), Packet.FLAG_RELAYABLE, ByteArray(0)
            )
            activeTransport().send(packet)
        } catch (_: Exception) {
            // Presence is best-effort.
        }
    }

    private fun recordPeer(id: String, hops: Int = 0) {
        // Offline packets carry no display name, so the peer id doubles as
        // the name; the UI layer may resolve friendlier names.
        val now = System.currentTimeMillis()
        _peers.update { current ->
            current.filterNot { it.id == id } +
                Peer(id = id, name = id, lastSeenAt = now, hops = hops)
        }
    }

    private fun pruneStalePeers() {
        val cutoff = System.currentTimeMillis() - PEER_STALE_MS
        _peers.update { current -> current.filter { it.lastSeenAt >= cutoff } }
    }

    companion object {
        private const val TAG = "OfflineSession"
        private const val MIN_CHANNEL = 1
        private const val MAX_CHANNEL = 16
        private const val DEFAULT_CHANNEL = 1
        private const val CONTROL_CHANNEL = 0
        private const val NO_FLAGS = 0
        private const val PRESENCE_INTERVAL_MS = 5_000L
        private const val LISTENING_SILENCE_MS = 500L
        private const val PEER_STALE_MS = 15_000L
        private const val SOS_REPEAT_COUNT = 3
        private const val SOS_REPEAT_DELAY_MS = 100L

        /**
         * Dedup window for incoming packets (same values as [MeshRelay]):
         * a relayed copy arrives within milliseconds of the original, so
         * 2 seconds is ample; the cap bounds memory under heavy traffic.
         */
        private const val SEEN_WINDOW_MS = 2_000L
        private const val MAX_SEEN_ENTRIES = 1024
    }
}
