package com.mehedi364.radiolink.data

import android.content.Context
import com.mehedi364.radiolink.audio.AudioEngine
import com.mehedi364.radiolink.audio.OpusCodec
import com.mehedi364.radiolink.guard.GuardDutyManager
import com.mehedi364.radiolink.offline.MeshRelay
import com.mehedi364.radiolink.offline.NsdDiscovery
import com.mehedi364.radiolink.offline.OfflineSession
import com.mehedi364.radiolink.offline.WifiDirectManager
import com.mehedi364.radiolink.online.ChannelRepository
import com.mehedi364.radiolink.online.FirebaseSignaling
import com.mehedi364.radiolink.online.RoomManager
import com.mehedi364.radiolink.online.WebRtcManager
import com.mehedi364.radiolink.service.RadioService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.util.Collections

/** An SOS alert received from a peer (online rooms). */
data class SosAlert(val peerId: String, val peerName: String, val atMillis: Long)

class AppState(
    val settings: SettingsStore,
    val audioEngine: AudioEngine,
    val opusCodec: OpusCodec,
    val online: WebRtcManager,
    val signaling: FirebaseSignaling,
    val channels: ChannelRepository,
    val rooms: RoomManager,
    val offline: OfflineSession,
    val nsd: NsdDiscovery,
    val p2p: WifiDirectManager,
    val meshRelay: MeshRelay,
    val guard: GuardDutyManager,
    private val appContext: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _mode = MutableStateFlow(RadioMode.ONLINE)
    val mode: StateFlow<RadioMode> = _mode.asStateFlow()

    private val _channel = MutableStateFlow(1)
    val channel: StateFlow<Int> = _channel.asStateFlow()

    private val _talkState = MutableStateFlow<TalkState>(TalkState.Idle)
    val talkState: StateFlow<TalkState> = _talkState.asStateFlow()

    private val _peers = MutableStateFlow<List<Peer>>(emptyList())
    val peers: StateFlow<List<Peer>> = _peers.asStateFlow()

    private val _heardChannels = MutableStateFlow<Set<Int>>(emptySet())
    val heardChannels: StateFlow<Set<Int>> = _heardChannels.asStateFlow()

    private val _handsFree = MutableStateFlow(false)
    val handsFree: StateFlow<Boolean> = _handsFree.asStateFlow()

    private val _talkMode = MutableStateFlow(TalkMode.PTT)
    /** PTT (hold-to-talk) or INTERCOM (full-duplex 2-way). Persisted. */
    val talkMode: StateFlow<TalkMode> = _talkMode.asStateFlow()

    private val _autoScanEnabled = MutableStateFlow(false)
    /** Auto channel scan on/off (re-scans CH 01..16 every 30 s). Persisted. */
    val autoScanEnabled: StateFlow<Boolean> = _autoScanEnabled.asStateFlow()

    /** Multi-hop relay on/off (offline modes). Persisted in settings. */
    private val _relayEnabled = MutableStateFlow(true)
    val relayEnabled: StateFlow<Boolean> = _relayEnabled.asStateFlow()

    /**
     * Hop count of the most recently heard offline audio packet:
     * 0 = direct, 1..3 = via relay. From [OfflineSession.lastAudioHops].
     */
    val lastAudioHops: StateFlow<Int> = offline.lastAudioHops

    private val _privateRoomCode = MutableStateFlow<String?>(null)
    val privateRoomCode: StateFlow<String?> = _privateRoomCode.asStateFlow()

    private val _sosAlerts = MutableStateFlow<List<SosAlert>>(emptyList())
    /** SOS alerts received from peers in the current online room. */
    val sosAlerts: StateFlow<List<SosAlert>> = _sosAlerts.asStateFlow()

    private val _lockedChannels = MutableStateFlow<Set<Int>>(emptySet())
    val lockedChannels: StateFlow<Set<Int>> = _lockedChannels.asStateFlow()

    private var isTalking = false
    private var started = false
    private var selfId = ""
    private var selfName = "WAFA RadioLink"
    private var peersListener: FirebaseSignaling.ListenerHandle? = null
    private val nsdPeers = MutableStateFlow<Set<Peer>>(emptySet())
    private var autoScanJob: kotlinx.coroutines.Job? = null

    init {
        guard.sosSender = { sendSos() }

        online.onSosReceived = { fromPeerId ->
            val name = _peers.value.firstOrNull { it.id == fromPeerId }?.name
                ?: fromPeerId
            val alert = SosAlert(fromPeerId, name, System.currentTimeMillis())
            _sosAlerts.value = _sosAlerts.value + alert
            playAlertTone()
        }

        online.onRingReceived = { _ ->
            playAlertTone()
        }

        offline.onSosReceived = { senderHex ->
            val alert = SosAlert(senderHex, senderHex, System.currentTimeMillis())
            _sosAlerts.value = _sosAlerts.value + alert
            playAlertTone()
        }

        offline.onRingReceived = { _ ->
            playAlertTone()
        }

        scope.launch {
            selfId = settings.ensureDeviceId()
            selfName = settings.callsign.first()
            val savedMode = runCatching {
                RadioMode.valueOf(settings.lastMode.first())
            }.getOrDefault(RadioMode.ONLINE)
            _channel.value = settings.lastChannel.first().coerceIn(1, 16)
            val savedTalkMode = runCatching {
                TalkMode.valueOf(settings.talkMode.first())
            }.getOrDefault(TalkMode.PTT)
            _talkMode.value = savedTalkMode
            _autoScanEnabled.value = settings.autoScanEnabled.first()
            if (_autoScanEnabled.value) startAutoScanLoop()
            setMode(savedMode)
            // Intercom starts transmitting only after the session exists.
            if (savedTalkMode == TalkMode.INTERCOM) beginTalking()
        }
        scope.launch {
            settings.echoCancellationEnabled.collect {
                audioEngine.echoCancellationEnabled = it
            }
        }
        scope.launch {
            settings.noiseSuppressionEnabled.collect {
                audioEngine.noiseSuppressionEnabled = it
            }
        }
        scope.launch {
            settings.callsign.collect { selfName = it }
        }
        scope.launch {
            settings.rogerBeepEnabled.collect { offline.rogerBeepEnabled = it }
        }
        scope.launch {
            settings.relayEnabled.collect {
                _relayEnabled.value = it
                meshRelay.relayEnabled = it
            }
        }
        scope.launch {
            settings.speakerMode.collect { on ->
                audioEngine.setSpeakerMode(on)
                online.setSpeakerMode(on)
            }
        }
        scope.launch {
            settings.micGain.collect { audioEngine.micGain = it }
        }
        scope.launch { offline.talkState.collect { updateTalkState() } }
        scope.launch { online.remoteSpeakers.collect { updateTalkState() } }
        scope.launch { offline.peers.collect { updatePeers() } }
        scope.launch { offline.heardChannels.collect { _heardChannels.value = it } }
        scope.launch { nsdPeers.collect { updatePeers() } }
    }

    fun setMode(m: RadioMode) {
        if (m == _mode.value && started) return
        stopCurrentSession()
        _mode.value = m
        scope.launch { settings.setLastMode(m.name) }
        startSession(m)
        started = true
        if (_talkMode.value == TalkMode.INTERCOM) beginTalking()
        RadioService.start(appContext)
    }

    fun setChannel(n: Int) {
        if (n !in 1..16 || n == _channel.value) return
        if (channels.isLocked(n)) return
        _channel.value = n
        scope.launch { settings.setLastChannel(n) }
        if (_privateRoomCode.value != null) {
            offline.channel = n
            return
        }
        when (_mode.value) {
            RadioMode.ONLINE -> {
                stopCurrentSession()
                startSession(RadioMode.ONLINE)
                if (_talkMode.value == TalkMode.INTERCOM) beginTalking()
            }
            else -> offline.channel = n
        }
    }

    fun toggleChannelLock(n: Int) {
        if (n !in 1..16) return
        val locked = !channels.isLocked(n)
        channels.setLocked(n, locked)
        _lockedChannels.value = if (locked) {
            _lockedChannels.value + n
        } else {
            _lockedChannels.value - n
        }
    }

    fun pttDown() {
        // Intercom transmits continuously; the PTT button does nothing.
        if (_talkMode.value == TalkMode.INTERCOM) return
        if (_handsFree.value) {
            if (isTalking) endTalking() else beginTalking()
            return
        }
        if (isTalking) return
        beginTalking()
    }

    fun pttUp() {
        if (_talkMode.value == TalkMode.INTERCOM) return
        if (_handsFree.value) return
        if (!isTalking) return
        endTalking()
    }

    fun toggleHandsFree() {
        val on = !_handsFree.value
        if (!on && isTalking) endTalking()
        _handsFree.value = on
    }

    /**
     * Switches between PTT (hold-to-talk) and INTERCOM (full-duplex
     * 2-way). Intercom starts transmitting immediately and keeps the
     * microphone open until the mode is switched back to PTT — like a
     * phone call. Persisted across restarts.
     */
    fun setTalkMode(mode: TalkMode) {
        if (mode == _talkMode.value) return
        _talkMode.value = mode
        scope.launch { settings.setTalkMode(mode.name) }
        if (mode == TalkMode.INTERCOM) {
            if (!isTalking) beginTalking()
        } else {
            if (isTalking) endTalking()
        }
    }

    /**
     * Auto channel scan on/off. While on, CH 01..16 is re-scanned every
     * 30 s and newly active channels are merged into [heardChannels].
     * Persisted across restarts.
     */
    fun setAutoScanEnabled(on: Boolean) {
        if (on == _autoScanEnabled.value) return
        _autoScanEnabled.value = on
        scope.launch { settings.setAutoScanEnabled(on) }
        if (on) startAutoScanLoop() else stopAutoScanLoop()
    }

    private fun startAutoScanLoop() {
        stopAutoScanLoop()
        autoScanJob = scope.launch {
            while (true) {
                scanChannels { results ->
                    val active = results.filterValues { it }.keys
                    if (active.isNotEmpty()) {
                        _heardChannels.value = _heardChannels.value + active
                    }
                }
                delay(AUTO_SCAN_INTERVAL_MS)
            }
        }
    }

    private fun stopAutoScanLoop() {
        autoScanJob?.cancel()
        autoScanJob = null
    }

    /**
     * Multi-hop relay on/off (offline modes). Takes effect immediately
     * and is persisted; the auto-bridge (Bridge mode) is unaffected.
     */
    fun setRelayEnabled(on: Boolean) {
        _relayEnabled.value = on
        meshRelay.relayEnabled = on
        scope.launch { settings.setRelayEnabled(on) }
    }

    fun sendSos() {
        if (_mode.value == RadioMode.ONLINE) {
            // Best effort: the Firebase schema has no dedicated SOS path in v1,
            // so the SOS is sent as a "sos" signal to every peer in the room.
            _peers.value.forEach { peer ->
                signaling.sendSignal(peer.id, "sos", null, null)
            }
        } else {
            offline.sendSos()
        }
    }

    /**
     * 1-tap ring alert (guard duty): sends a "ring" signal/packet to
     * every peer in the current room or channel. Receivers play a loud
     * alert tone. Unlike SOS it does not open an SOS card — it is just
     * an attention ping.
     */
    fun sendRing() {
        if (_mode.value == RadioMode.ONLINE) {
            _peers.value.forEach { peer ->
                signaling.sendSignal(peer.id, "ring", null, null)
            }
        } else {
            offline.sendRing()
        }
    }

    /** Plays the loud SOS/ring alert tone. Failure-safe: never throws. */
    private fun playAlertTone() {
        try {
            audioEngine.playAlertTone()
        } catch (_: Exception) {
        }
    }

    fun createPrivateRoom(): String {
        val code = rooms.generateRoomCode()
        joinPrivateRoom(code)
        return code
    }

    fun joinPrivateRoom(code: String) {
        if (code.length != 4 || !code.all { it.isDigit() }) return
        // Auto channel sync: every member who joins the same code lands
        // on the same channel (derived deterministically from the code),
        // so the room works without anyone picking a channel by hand.
        // Best effort — a locked sync channel is left alone.
        val syncChannel = rooms.roomChannel(code)
        if (syncChannel != _channel.value && !channels.isLocked(syncChannel)) {
            _channel.value = syncChannel
            offline.channel = syncChannel
            scope.launch { settings.setLastChannel(syncChannel) }
        }
        _privateRoomCode.value = code
        // Private-room voice uses AES-256-GCM with a PBKDF2-HMAC-SHA256
        // derived key. Honest v1 note: members who enter the same room code
        // must derive the same key without any out-of-band exchange, so the
        // salt is derived deterministically from the room code itself (the
        // first 16 bytes of SHA-256 of the code bytes). That keeps same-code
        // members in sync, at the cost that anyone who knows the 4-digit code
        // can derive the key — the code IS the shared secret.
        offline.roomKey = rooms.keyForCode(code, roomSalt(code))
        if (_mode.value == RadioMode.ONLINE) {
            stopCurrentSession()
            startSession(RadioMode.ONLINE)
            if (_talkMode.value == TalkMode.INTERCOM) beginTalking()
        }
    }

    fun leavePrivateRoom() {
        if (_privateRoomCode.value == null) return
        _privateRoomCode.value = null
        offline.roomKey = null
        if (_mode.value == RadioMode.ONLINE) {
            stopCurrentSession()
            startSession(RadioMode.ONLINE)
            if (_talkMode.value == TalkMode.INTERCOM) beginTalking()
        }
    }

    fun scanChannels(onResult: (Map<Int, Boolean>) -> Unit) {
        if (_mode.value == RadioMode.ONLINE) {
            scope.launch {
                val results = Collections.synchronizedMap(mutableMapOf<Int, Boolean>())
                channels.scanOnline { channel, active -> results[channel] = active }
                val deadline = System.currentTimeMillis() + SCAN_TIMEOUT_MS
                while (results.size < 16 && System.currentTimeMillis() < deadline) {
                    delay(200L)
                }
                onResult((1..16).associateWith { results[it] == true })
            }
        } else {
            val heard = _heardChannels.value
            onResult((1..16).associateWith { it in heard })
        }
    }

    fun startGuardDuty(office: String, post: String) {
        guard.startDuty(office, post)
        scope.launch { settings.setSpeakerMode(true) }
        audioEngine.setSpeakerMode(true)
        online.setSpeakerMode(true)
        RadioService.start(appContext)
    }

    fun endGuardDuty(pin: String): Boolean = guard.endDuty(pin)

    fun dismissSosAlert(alert: SosAlert) {
        _sosAlerts.value = _sosAlerts.value - alert
    }

    fun release() {
        stopCurrentSession()
        RadioService.stop(appContext)
        scope.cancel()
        online.release()
        audioEngine.release()
        opusCodec.release()
        p2p.release()
    }

    private fun beginTalking() {
        isTalking = true
        if (_mode.value == RadioMode.ONLINE) {
            online.setTalking(true)
            signaling.setSpeaking(true)
        } else {
            offline.startTalking()
        }
        updateTalkState()
    }

    private fun endTalking() {
        isTalking = false
        if (_mode.value == RadioMode.ONLINE) {
            online.setTalking(false)
            signaling.setSpeaking(false)
        } else {
            offline.stopTalking()
        }
        updateTalkState()
    }

    private fun stopCurrentSession() {
        if (isTalking) endTalking()
        peersListener?.let {
            signaling.removeListener(it)
            peersListener = null
        }
        when (_mode.value) {
            RadioMode.ONLINE -> {
                online.leaveRoom()
                signaling.leaveRoom()
            }
            RadioMode.OFFLINE_LAN -> {
                meshRelay.stop()
                offline.stop()
                nsd.stopAdvertising()
                nsd.stopDiscovery()
            }
            RadioMode.OFFLINE_P2P -> {
                meshRelay.stop()
                offline.stop()
                p2p.disconnect()
                p2p.removeGroup()
            }
            RadioMode.OFFLINE_BRIDGE -> {
                meshRelay.stop()
                offline.stop()
                nsd.stopAdvertising()
                nsd.stopDiscovery()
                p2p.disconnect()
                p2p.removeGroup()
            }
        }
        _peers.value = emptyList()
        nsdPeers.value = emptySet()
        _talkState.value = TalkState.Idle
    }

    private fun startSession(m: RadioMode) {
        when (m) {
            RadioMode.ONLINE -> {
                val roomId = currentOnlineRoomId()
                online.joinRoom(roomId, Peer(selfId, selfName))
                peersListener = signaling.observePeers(roomId) { list ->
                    _peers.value = list.filter { it.id != selfId }
                    updateTalkState()
                }
            }
            RadioMode.OFFLINE_LAN -> {
                offline.mode = RadioMode.OFFLINE_LAN
                offline.channel = _channel.value
                offline.start()
                // Relay runs in LAN mode too: it extends range inside the
                // segment. Bridging stays off — there is no second segment
                // to link, and bridging would only duplicate packets.
                meshRelay.bridgeEnabled = false
                meshRelay.start()
                startNsd()
            }
            RadioMode.OFFLINE_P2P -> {
                offline.mode = RadioMode.OFFLINE_P2P
                offline.channel = _channel.value
                offline.start()
                meshRelay.bridgeEnabled = false
                meshRelay.start()
                p2p.discoverPeers()
            }
            RadioMode.OFFLINE_BRIDGE -> {
                offline.mode = RadioMode.OFFLINE_LAN
                offline.channel = _channel.value
                offline.start()
                // Auto-bridge: this phone links the Wi-Fi LAN/hotspot side
                // and the Wi-Fi Direct group side, in both directions.
                meshRelay.bridgeEnabled = true
                meshRelay.start()
                startNsd()
                p2p.discoverPeers()
            }
        }
    }

    private fun startNsd() {
        nsd.startAdvertising(selfName, NSD_PORT)
        nsd.startDiscovery(
            onPeerFound = { name, _, _ ->
                nsdPeers.value = nsdPeers.value + Peer(name, name)
            },
            onPeerLost = { name ->
                nsdPeers.value = nsdPeers.value.filter { it.id != name }.toSet()
            }
        )
    }

    private fun currentOnlineRoomId(): String {
        val code = _privateRoomCode.value
        return if (code != null) {
            rooms.roomIdForCode(code)
        } else {
            "ch%02d".format(_channel.value)
        }
    }

    private fun updateTalkState() {
        if (isTalking) {
            _talkState.value = TalkState.Talking
            return
        }
        if (_mode.value == RadioMode.ONLINE) {
            val speakerId = online.remoteSpeakers.value.firstOrNull()
            _talkState.value = if (speakerId == null) {
                TalkState.Idle
            } else {
                val name = _peers.value.firstOrNull { it.id == speakerId }?.name
                    ?: speakerId
                TalkState.Listening(name)
            }
        } else {
            _talkState.value = offline.talkState.value
        }
    }

    private fun updatePeers() {
        if (_mode.value == RadioMode.ONLINE) return
        _peers.value = (offline.peers.value + nsdPeers.value)
            .distinctBy { it.id }
            .sortedBy { it.name }
    }

    private fun roomSalt(code: String): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(code.toByteArray(Charsets.UTF_8))
        return digest.copyOf(16)
    }

    private companion object {
        const val NSD_PORT = 52911
        const val SCAN_TIMEOUT_MS = 8000L
        const val AUTO_SCAN_INTERVAL_MS = 30_000L
    }
}
