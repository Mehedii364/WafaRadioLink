# WAFA RadioLink — Architecture Spec (single source of truth)

Build a complete WAFA RadioLink-style walkie-talkie Android app. Every worker MUST
follow this spec exactly so the workstreams fit together. Do not invent
competing class names, package names, or APIs. If a conflict arises, this file
wins.

## Fixed stack

- Kotlin, Jetpack Compose (Material 3), single app module `app`
- minSdk 26, targetSdk 35, compileSdk 35, version 1.0.0 (versionCode 1)
- Gradle Kotlin DSL, Gradle 8.7, AGP 8.5.2, Kotlin 2.0.21, JDK 17
- Package: `com.mehedi364.radiolink` (deliberately different from the original
  GNGTEC app's `com.radiolink.gngtec` so it installs separately)
- App name: WAFA RadioLink. No ads, no trackers, no analytics, no crash SDKs.
- Bangla is the default language; English toggle. `values/strings.xml` =
  English, `values-bn/strings.xml` = Bangla, full coverage in both. The app
  sets Bangla locale on first launch.
- NEVER write the phrase "SHA-256 encryption" anywhere (code, comments, docs).
  SHA-256 is a hash, not encryption. Private-room voice uses AES-256-GCM with
  a PBKDF2-HMAC-SHA256 derived key. Say exactly that.
- No Bluetooth voice: Bluetooth is NOT used for voice anywhere (BLE is too
  slow for audio). Do not implement fake Bluetooth voice. Offline mesh is
  Wi-Fi-based only.
- No TODO/FIXME/placeholder code in shipped files (except the documented
  `google-services.json` placeholder, which must be clearly marked as such).
- No hardcoded secrets, API keys, or passwords anywhere.

## Dependency versions (exact — use these)

- Compose BOM 2024.09.00 (ui, material3, activity-compose 1.9.3 via BOM,
  navigation-compose 2.8.5)
- androidx appcompat 1.7.0, core-ktx 1.13.1, lifecycle-runtime-ktx 2.8.7,
  lifecycle-viewmodel-compose 2.8.7, datastore-preferences 1.1.1
- kotlinx-coroutines-android 1.8.1
- org.webrtc:google-webrtc:1.0.32006
- Firebase BOM 33.7.0 + firebase-database-ktx (via BOM)
- junit 4.13.2 (unit tests only), kotlinx-coroutines-test 1.8.1 (unit tests)

## Shared models — file: data/Models.kt (created by skeleton worker)

```kotlin
package com.mehedi364.radiolink.data

enum class RadioMode { ONLINE, OFFLINE_LAN, OFFLINE_P2P, OFFLINE_BRIDGE }

data class Peer(val id: String, val name: String, val lastSeenAt: Long = 0L)

data class ChannelInfo(val number: Int, val locked: Boolean = false, val activePeers: Int = 0)

sealed interface TalkState {
    data object Idle : TalkState
    data object Talking : TalkState
    data class Listening(val speakerName: String) : TalkState
}
```

## Audio engine — package audio/ (audio worker)

Sample rate 16000 Hz, mono, 16-bit PCM. One frame = 20 ms = 320 samples =
640 bytes.

```kotlin
class AudioEngine(private val context: Context) {
    var micGain: Float // default 1.0f, range 0.5f..3.0f, applied to captured PCM
    fun startCapture(onFrame: (pcm16: ByteArray) -> Unit): Boolean
    fun stopCapture()
    fun startPlayback()
    fun stopPlayback()
    fun playPcm(pcm: ByteArray)
    fun setSpeakerMode(on: Boolean)
    fun playRogerBeep()
    fun release()
}
```
- AudioRecord: AudioSource.VOICE_COMMUNICATION, 16kHz mono PCM16.
  Enable AcousticEchoCanceler + NoiseSuppressor when available.
- AudioTrack: STREAM_VOICE_CALL when earpiece, STREAM_MUSIC when speaker
  (or use MODE_IN_COMMUNICATION with speakerphone toggle via AudioManager).
- Handle audio focus (request on capture/playback start, abandon on stop).
- playRogerBeep() plays the tone from RogerBeep via the playback track.

```kotlin
class OpusCodec {
    val available: Boolean
    fun encode(pcm: ByteArray): ByteArray?
    fun decode(opus: ByteArray): ByteArray?
    fun release()
}
```
- MediaCodec "audio/opus", 16000 Hz, 1 channel, bitrate 20000. If the codec
  is unavailable or fails, `available` is false and encode/decode return null;
  callers fall back to raw PCM. Never crash on codec failure.

```kotlin
object RogerBeep {
    fun toneBytes(sampleRate: Int = 16000): ByteArray // PCM16, short two-tone beep
}
```

```kotlin
class AudioRouter(private val context: Context) {
    fun setSpeaker(on: Boolean)
    fun isSpeakerOn(): Boolean
}
```

## Crypto + packet format — package net/ (online worker)

```kotlin
object Crypto {
    fun deriveKey(roomCode: String, salt: ByteArray): SecretKey
        // PBKDF2WithHmacSHA256, 10_000 iterations, 256-bit output
    fun generateSalt(): ByteArray // 16 random bytes
    fun encrypt(key: SecretKey, plaintext: ByteArray): ByteArray
        // returns IV(12 bytes) || ciphertext+tag (AES/GCM/NoPadding)
    fun decrypt(key: SecretKey, data: ByteArray): ByteArray? // null on failure
}
```

Packet header = 24 bytes, big-endian:
- [0] magic 0x52 ('R'), [1] version 0x01, [2] type, [3] channel (1..16,
  0 = room/broadcast control), [4..11] senderId (8 bytes: first 8 bytes of
  the UTF-8 device UUID), [12..15] sequence (uint32 BE), [16..19] reserved 0,
  [20..21] payload length (uint16 BE), [22] flags, [23] TTL — remaining
  relay hops (0..3, see MeshRelay).
- Types: TYPE_AUDIO 0x01, TYPE_SOS 0x02, TYPE_PRESENCE 0x03, TYPE_CONTROL 0x04.
- Flags: FLAG_ENCRYPTED 0x01, FLAG_OPUS 0x02, FLAG_RELAYABLE 0x04.
  Every packet a v1.1.0 sender emits carries FLAG_RELAYABLE and TTL 3.
  v1.0.0 senders wrote TTL byte 0 and no relay flag (legacy packets).
- Encrypted payload = Crypto.encrypt output (IV prepended). Relay nodes never
  decrypt; they forward the packet bytes as-is (only the TTL byte is
  rewritten on a relayed copy, via Packet.withTtl — never rebuild through
  Packet.build, which would corrupt the senderId header bytes).

```kotlin
object Packet {
    const val MAGIC: Byte = 0x52
    const val VERSION: Byte = 0x01
    const val TYPE_AUDIO: Byte = 0x01
    const val TYPE_SOS: Byte = 0x02
    const val TYPE_PRESENCE: Byte = 0x03
    const val TYPE_CONTROL: Byte = 0x04
    const val HEADER_SIZE: Int = 24
    const val FLAG_ENCRYPTED: Int = 0x01
    const val FLAG_OPUS: Int = 0x02
    const val FLAG_RELAYABLE: Int = 0x04
    const val MAX_TTL: Int = 3
    const val TTL_INDEX: Int = 23
    data class Parsed(
        val type: Byte, val channel: Int, val senderId: String,
        val seq: Long, val flags: Int, val ttl: Int, val payload: ByteArray
    )
    fun build(type: Byte, channel: Int, senderId: String, seq: Long,
              flags: Int, payload: ByteArray): ByteArray
    fun parse(data: ByteArray, length: Int): Parsed?
}
```
- senderId in Parsed is the 8 bytes hex-encoded (16 hex chars).
- parse() returns null on bad magic/version/length. Never throw on bad input.

## Online mode — package online/ (online worker)

Firebase Realtime Database layout (all under `/radiolink/v1/`):
```
rooms/{roomId}/peers/{peerId}  = { name: String, joinedAt: Long, speaking: Boolean }
rooms/{roomId}/signals/{targetPeerId}/{pushId} = { from: String, type: String, sdp: String?, candidate: String? }
```
- roomId: "ch01".."ch16" for public channels, "room-1234" for private rooms.
- Presence entries use onDisconnect().removeValue().
- WebRTC is a full mesh: when peer A sees peer B and A.id < B.id
  (lexicographic), A creates the offer; B answers. ICE candidates flow
  through the same signals path. Audio only, no video.
- STUN: stun:stun.l.google.com:19302. No TURN server (documented limitation).
- Recommended max ~8 peers per online room (mesh limitation — document it).

```kotlin
class FirebaseSignaling {
    fun joinRoom(roomId: String, peer: Peer)
    fun leaveRoom()
    fun setSpeaking(speaking: Boolean)
    fun sendSignal(targetPeerId: String, type: String, sdp: String?, candidate: String?)
    fun observePeers(roomId: String, onPeers: (List<Peer>) -> Unit): ListenerHandle
    fun observeSignals(myPeerId: String, onSignal: (from: String, type: String, sdp: String?, candidate: String?) -> Unit): ListenerHandle
    fun removeListener(handle: ListenerHandle)
    // ListenerHandle is a small class/interface defined in this file.
}
```
- Guard every call: if Firebase is not configured (no google-services.json /
  FirebaseApp init fails), all methods become safe no-ops and
  `isConfigured: Boolean` is false. Never crash without Firebase.

```kotlin
class WebRtcManager(
    private val context: Context,
    private val signaling: FirebaseSignaling
) {
    val remoteSpeakers: StateFlow<List<String>> // peer ids with speaking=true
    fun joinRoom(roomId: String, self: Peer)
    fun leaveRoom()
    fun setTalking(talking: Boolean) // enables/disables local audio track
    fun setSpeakerMode(on: Boolean)
    fun release()
}
```
- PeerConnectionFactory with default AudioDeviceModule; one PeerConnection
  per remote peer; local AudioTrack (mic) + remote AudioTracks.
  setTalking(false) must mute the local track (setEnabled(false)) so the
  channel is silent while not pressing PTT.

```kotlin
class ChannelRepository(private val signaling: FirebaseSignaling) {
    fun channels(): List<ChannelInfo> // CH 01..16
    fun scanOnline(onResult: (channel: Int, active: Boolean) -> Unit)
        // checks /rooms/chNN/peers non-empty, one-shot, then returns
    fun setLocked(channel: Int, locked: Boolean)
    fun isLocked(channel: Int): Boolean
}
```
- Lock state is in-memory in this class; persistence is AppState's job.

```kotlin
class RoomManager {
    fun generateRoomCode(): String // exactly 4 digits, first digit != '0'
    fun roomIdForCode(code: String): String // "room-" + code
    fun keyForCode(code: String, salt: ByteArray): SecretKey // Crypto.deriveKey
}
```

Unit tests (online worker, under app/src/test/...):
- CryptoTest: round-trip encrypt/decrypt, wrong key fails, salt length.
- PacketTest: build/parse round-trip, bad magic rejected, truncated rejected.

## Offline mode — package offline/ (offline worker)

- UDP port 52911, multicast group 239.192.7.11. NSD service type
  "_radiolink._udp.".
- senderId: the same device UUID string used everywhere (from SettingsStore).

```kotlin
class UdpVoiceTransport(
    private val port: Int = 52911,
    private val multicastGroup: String = "239.192.7.11"
) {
    var onPacket: ((packet: Packet.Parsed, from: InetAddress) -> Unit)? = null
    // Raw-packet callback, exact-length copy of the datagram, delivered
    // alongside onPacket. Used by MeshRelay for byte-for-byte forwarding.
    var onRawPacket: ((packet: ByteArray, from: InetAddress) -> Unit)? = null
    fun start(): Boolean
    fun stop()
    fun send(packet: ByteArray)          // to multicast group
    fun sendTo(packet: ByteArray, address: InetAddress) // unicast
}
```
- One MulticastSocket joined to the group; a background receiver thread
  parsing with Packet.parse. start() returns false (no crash) on failure.
- v1.1.0 fix: bind() must NOT be done inside an `apply{}` on the socket —
  inside apply, `port` resolves to the socket's own (unconnected) remote
  port (-1), so start() always failed with "port out of range:-1".

```kotlin
class NsdDiscovery(private val context: Context) {
    fun startAdvertising(serviceName: String, port: Int)
    fun stopAdvertising()
    fun startDiscovery(
        onPeerFound: (name: String, host: InetAddress, port: Int) -> Unit,
        onPeerLost: (name: String) -> Unit
    )
    fun stopDiscovery()
}
```

```kotlin
class WifiDirectManager(private val context: Context) {
    sealed interface P2pState {
        data object Idle : P2pState
        data object Discovering : P2pState
        data class GroupOwner(val groupAddress: InetAddress) : P2pState
        data class Client(val groupOwnerAddress: InetAddress) : P2pState
    }
    val state: StateFlow<P2pState>
    val peers: StateFlow<List<WifiP2pDevice>>
    fun discoverPeers()
    fun createGroup()
    fun removeGroup()
    fun connect(device: WifiP2pDevice)
    fun disconnect()
    fun release() // unregister broadcast receiver
}
```
- BroadcastReceiver for WIFI_P2P_STATE_CHANGED / PEERS_CHANGED /
  CONNECTION_CHANGED / THIS_DEVICE_CHANGED. Request connection info to learn
  group owner address (group owner is 192.168.49.1 by convention; use the
  reported address, never hardcode it as the only path).

```kotlin
class MeshRelay(
    private val lanTransport: UdpVoiceTransport,
    private val p2pTransport: UdpVoiceTransport,
    private val ownSenderHex: String
) {
    enum class Segment { LAN, P2P }
    data class Stats(
        val relayed: Long, val duplicatesDropped: Long,
        val ttlExpired: Long, val legacyBridged: Long
    )
    @Volatile var relayEnabled: Boolean = true
    @Volatile var bridgeEnabled: Boolean = true
    fun start()
    fun stop()
    fun stats(): Stats
    // Pure, socket-free decision used by start() and by the unit tests:
    internal fun decide(raw: ByteArray, fromLan: Boolean): List<Pair<Segment, ByteArray>>
}
```
- Multi-hop relay (Wi-Fi Direct / UDP only — NO Bluetooth Mesh voice;
  BLE is far too slow for real-time audio): a relayable packet
  (FLAG_RELAYABLE, TTL > 0) is re-broadcast on the segment it arrived
  on with TTL decremented by 1, and — when bridging is enabled — also
  forwarded to the other segment. TTL 0 stops it: at most 3 hops.
- Auto-bridge: in Bridge mode [bridgeEnabled] is true, so packets cross
  between the LAN transport and the Wi-Fi Direct transport in both
  directions automatically. In plain LAN or Wi-Fi Direct mode bridging
  stays off (no second segment to link); relay still runs in-segment.
- Duplicate/echo guard: a (senderId, seq) dedup cache (~2 s window,
  1024 entries) forwards each packet at most once per node; own packets
  are never re-broadcast on their own segment (they only cross segments);
  TTL decrement guarantees termination. UDP multicast cannot exclude one
  peer from a re-broadcast, so "never send back to the peer it came from"
  is enforced by the dedup cache at every node instead.
- Legacy compatibility: v1.0.0 packets (no FLAG_RELAYABLE) are bridged
  byte-for-byte to the other segment when bridging is on, exactly the
  old WifiBridge behaviour, and never re-broadcast — so v1.1.0 phones
  interoperate with v1.0.0 phones without either side needing an update.
- Payloads are forwarded opaque (no decrypt, only the TTL byte rewritten).
  Private-room audio stays AES-256-GCM ciphertext end to end.
- Flooding cost (honest limit): every node re-broadcasts every packet
  once, so one voice frame costs up to N transmissions for N nodes in
  range. Fine for small groups (2–8 phones); the relay can be switched
  off per phone when it is not needed.

```kotlin
class OfflineSession(
    private val audioEngine: AudioEngine,
    private val opusCodec: OpusCodec,
    private val lanTransport: UdpVoiceTransport,
    private val p2pTransport: UdpVoiceTransport,
    private val senderId: String
) {
    var mode: RadioMode // OFFLINE_LAN or OFFLINE_P2P (bridge mode uses LAN transport + MeshRelay)
    var channel: Int // 1..16
    var roomKey: SecretKey? // null = public channel, no encryption
    val talkState: StateFlow<TalkState>
    val heardChannels: StateFlow<Set<Int>>
    val peers: StateFlow<List<Peer>> // Peer.hops: 0 = direct, 1..3 = via relay
    val lastAudioHops: StateFlow<Int> // hops of the last heard audio packet
    fun start()
    fun stop()
    fun startTalking()
    fun stopTalking() // plays roger beep locally via AudioEngine
    fun sendSos()
}
```
- start() starts BOTH transports (v1.1.0 fix — v1.0.0 never started them,
  so offline voice could neither send nor receive), attaches the packet
  handler to the active transport, starts playback, and sends presence
  every ~5s.
- Capture flow: AudioEngine.startCapture -> per 20ms frame -> Opus if
  available (FLAG_OPUS) else raw PCM -> encrypt if roomKey != null
  (FLAG_ENCRYPTED) -> FLAG_RELAYABLE + TTL 3 -> Packet.build(TYPE_AUDIO)
  -> active transport.send.
- Receive flow: onPacket -> ignore own senderId -> drop duplicates via a
  (senderId, seq) dedup cache (relayed copies arrive twice) -> ignore
  other channels (unless channel == 0 control) -> decrypt if
  FLAG_ENCRYPTED (drop on failure) -> decode Opus or raw PCM ->
  AudioEngine.playPcm; update talkState to Listening(sender name) while
  audio arrives, back to Idle after ~500ms silence; record
  heardChannels + peers (with hop count from MAX_TTL - TTL) and
  lastAudioHops (presence via TYPE_PRESENCE packets sent every ~5s
  while started).
- SOS: Packet.build(TYPE_SOS) with empty payload, sent 3 times.
- Sequence numbers: per-session AtomicLong, incremented per audio packet.

## App wiring — packages data/, guard/, service/, ui/ (UI worker)

SettingsStore (DataStore Preferences), file data/SettingsStore.kt:
```kotlin
class SettingsStore(private val context: Context) {
    val language: Flow<String> // "bn" | "en", default "bn"
    val callsign: Flow<String> // default "WAFA RadioLink"
    val deviceId: Flow<String> // persisted random UUID, created once
    val micGain: Flow<Float> // default 1.0f
    val speakerMode: Flow<Boolean> // default true
    val volumePttEnabled: Flow<Boolean> // default true
    val rogerBeepEnabled: Flow<Boolean> // default true
    val relayEnabled: Flow<Boolean> // multi-hop relay, default true
    val guardOfficeName: Flow<String>
    val guardPostName: Flow<String>
    val supervisorPinHash: Flow<String?> // SHA-256 hex of PIN, null = not set
    val lastMode: Flow<String> // RadioMode name, default "ONLINE"
    val lastChannel: Flow<Int> // default 1
    suspend fun setLanguage(v: String)
    suspend fun setCallsign(v: String)
    suspend fun ensureDeviceId(): String
    suspend fun setMicGain(v: Float)
    suspend fun setSpeakerMode(v: Boolean)
    suspend fun setVolumePttEnabled(v: Boolean)
    suspend fun setRogerBeepEnabled(v: Boolean)
    suspend fun setRelayEnabled(v: Boolean)
    suspend fun setGuardOfficeName(v: String)
    suspend fun setGuardPostName(v: String)
    suspend fun setSupervisorPinHash(v: String?)
    suspend fun setLastMode(v: String)
    suspend fun setLastChannel(v: Int)
}
```

GuardDutyManager, file guard/GuardDutyManager.kt:
```kotlin
class GuardDutyManager(private val settings: SettingsStore) {
    val isDutyActive: StateFlow<Boolean>
    fun setSupervisorPin(pin: String) // stores SHA-256 hex via settings
    fun hasPin(): Boolean // check via a suspend or cached value — implement with a StateFlow<String?> pinHash loaded at init
    fun verifyPin(pin: String): Boolean
    fun startDuty(officeName: String, postName: String)
    fun endDuty(pin: String): Boolean // false if PIN wrong; duty stays active
    var sosSender: (() -> Unit)? // set by AppState
    fun sendSos() // invokes sosSender
}
```

RadioService, file service/RadioService.kt:
- ForegroundService (type: microphone), persistent notification with channel
  name + mode + a Stop action. Actions: ACTION_START, ACTION_STOP.
  Notification channel id "radiolink_service". The service does NOT own the
  session; it only keeps the process alive. AppState starts/stops it.

AppState, file data/AppState.kt — the single wiring point. Constructor takes
all managers (created in WAFA RadioLinkApp):
```kotlin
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
    val mode: StateFlow<RadioMode>
    val channel: StateFlow<Int>
    val talkState: StateFlow<TalkState>
    val peers: StateFlow<List<Peer>>
    val heardChannels: StateFlow<Set<Int>>
    val handsFree: StateFlow<Boolean>
    val relayEnabled: StateFlow<Boolean> // multi-hop relay on/off (persisted)
    val lastAudioHops: StateFlow<Int> // hops of the last heard offline audio
    val privateRoomCode: StateFlow<String?> // null = public channel
    fun setMode(m: RadioMode) // stops current session, starts the new one
    fun setChannel(n: Int) // 1..16, ignored when channel locked (unless unlocking)
    fun pttDown()
    fun pttUp()
    fun toggleHandsFree()
    fun setRelayEnabled(on: Boolean) // immediate + persisted; bridge unaffected
    fun sendSos()
    fun createPrivateRoom(): String // returns 4-digit code; joins room
    fun joinPrivateRoom(code: String)
    fun leavePrivateRoom()
    fun scanChannels(onResult: (Map<Int, Boolean>) -> Unit)
    fun startGuardDuty(office: String, post: String)
    fun endGuardDuty(pin: String): Boolean
    fun release()
}
```
- Mode switching: ONLINE -> join online room "chNN" (or private room id);
  OFFLINE_LAN -> start OfflineSession on LAN transport + NSD advertise/discover
  + MeshRelay (relay on, bridge off);
  OFFLINE_P2P -> start OfflineSession on P2P transport + WifiDirect discover
  + MeshRelay (relay on, bridge off);
  OFFLINE_BRIDGE -> start OfflineSession on LAN transport + MeshRelay
  (relay on, bridge on = auto-bridge) + NSD + WifiDirect discover.
  Leaving a mode stops its session/signaling cleanly.
- pttDown/pttUp: online -> online.setTalking + signaling.setSpeaking;
  offline -> offline.startTalking/stopTalking. In hands-free mode PTT toggles.
- Guard duty: startDuty sets speaker mode on + locks UI (the GuardDutyScreen
  enforces "cannot leave without PIN" via endGuardDuty check; back press is
  intercepted while duty is active). SOS goes through the active session.
- Private rooms online: room id "room-XXXX"; offline: same channel packets
  but encrypted with the room key (offline.roomKey = keyForCode).
  Share text (used by the UI share intent): "WAFA RadioLink private room code:
  XXXX — join me on WAFA RadioLink!" (string resource, both languages).

WAFA RadioLinkApp (Application), file WAFA RadioLinkApp.kt:
- Creates all singletons in the order: SettingsStore -> AudioEngine ->
  OpusCodec -> Crypto (object) -> FirebaseSignaling -> WebRtcManager ->
  ChannelRepository -> RoomManager -> UdpVoiceTransport x2 -> NsdDiscovery ->
  WifiDirectManager -> MeshRelay -> OfflineSession -> GuardDutyManager ->
  AppState. Exposes `val appState: AppState`.
- Applies saved language on start (AppCompatDelegate.setApplicationLocales).
- ensureDeviceId() in a coroutine at startup.

MainActivity, file MainActivity.kt:
- ComponentActivity, setContent { WAFA RadioLinkNav(appState) }.
- Requests permissions on start: RECORD_AUDIO, POST_NOTIFICATIONS (33+),
  ACCESS_FINE_LOCATION (for Wi-Fi Direct discovery, maxSdk 32),
  NEARBY_WIFI_DEVICES (33+). Shows a simple rationale UI if denied.
- Volume keys: onKeyDown KEYCODE_VOLUME_DOWN -> if volumePttEnabled and not
  already down: appState.pttDown() and return true; onKeyUp -> pttUp().
  Volume-up behaves normally.
- Back press while guard duty active is blocked (handled in GuardDutyScreen).

UI (Compose, Material 3, dark theme by default with light support):
- ui/theme/Theme.kt (+ Color.kt, Type.kt): WAFA RadioLinkTheme, dark color scheme
  (deep navy/teal radio-console feel), light scheme.
- ui/WAFA RadioLinkNav.kt: NavHost with routes home, private_room, guard_duty,
  settings.
- ui/screens/HomeScreen.kt: mode selector chips (Online / Wi-Fi LAN /
  Wi-Fi Direct / Bridge), channel grid CH 01–16 with active/locked states,
  scan button, big PTT button (hold to talk, hands-free lock toggle),
  talking indicator (who is speaking), peer list, navigation buttons.
- ui/screens/PrivateRoomScreen.kt: create room (generates code, shows it big,
  share button via ACTION_SEND chooser), join room (4-digit input), leave.
- ui/screens/GuardDutyScreen.kt: office/post name fields, supervisor PIN
  setup (4–6 digits), start/end duty, big SOS button, duty status.
  While duty active: back navigation intercepted; exit requires PIN.
- ui/screens/SettingsScreen.kt: language toggle (বাংলা/English), callsign,
  mic gain slider, speaker/earpiece, volume-PTT toggle, roger-beep toggle,
  about section (version 1.0.0, "No ads, no trackers", honest limitations
  summary with a link to the README section — plain text is fine).
- ui/components/PttButton.kt: big circular hold-to-talk button with states
  (idle/talking/listening), haptic-ish visual press feedback.
- ui/components/TalkingIndicator.kt: shows current speaker / "Listening…".
- All user-visible strings via R.string.* (never hardcoded). Every string
  used must exist in BOTH values/strings.xml and values-bn/strings.xml.

## Skeleton worker files

- settings.gradle.kts, build.gradle.kts (root), gradle.properties,
  gradle/libs.versions.toml
- app/build.gradle.kts (plugins: com.android.application, org.jetbrains.kotlin.android,
  com.google.gms.google-services; namespace com.mehedi364.radiolink)
- gradle/wrapper/gradle-wrapper.properties (Gradle 8.7) + gradlew + gradlew.bat
  + gradle-wrapper.jar (download the real jar for Gradle 8.7 — see below)
- .github/workflows/android.yml — android-actions/setup-android@v4 (NOT v3),
  setup-java JDK 17 (temurin), gradle/actions/setup-gradle, build debug APK +
  release APK (unsigned), upload artifacts (actions/upload-artifact@v4).
  The workflow must work WITHOUT google-services.json committed: the
  google-services plugin fails the build when the file is missing, so the
  workflow copies a placeholder if absent — OR apply the plugin only when the
  file exists (use the standard `if (file("google-services.json").exists())`
  pattern in app/build.gradle.kts). Use the conditional-apply pattern and
  document it. The repo ships a placeholder google-services.json (clearly
  marked fake) so local builds work; the user replaces it with the real one.
- app/src/main/AndroidManifest.xml — permissions:
  RECORD_AUDIO, INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE,
  CHANGE_WIFI_STATE, ACCESS_FINE_LOCATION (maxSdkVersion 32),
  NEARBY_WIFI_DEVICES (only needed API 33+, no maxSdk needed),
  FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE,
  POST_NOTIFICATIONS, WAKE_LOCK, MODIFY_AUDIO_SETTINGS,
  RECEIVE_BOOT_COMPLETED (only if a boot receiver is used — do NOT add a boot
  receiver; skip this permission). Do NOT request BLUETOOTH_* permissions
  (Bluetooth is not used). Do NOT request CAMERA or READ_EXTERNAL_STORAGE.
  Application: WAFA RadioLinkApp, MainActivity (exported, MAIN/LAUNCHER),
  RadioService (foregroundServiceType="microphone"), usesCleartextTraffic
  false. Add uses-feature android.hardware.microphone required=true.
- app/src/main/res/values/themes.xml (Theme.WAFA RadioLink parent
  Theme.Material3.DayNight.NoActionBar — Compose handles the rest),
  app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml +
  ic_launcher_round.xml, app/src/main/res/drawable/ic_launcher_foreground.xml
  (simple vector walkie-talkie/antenna glyph — draw a simple radio glyph,
  no copyrighted artwork), app/google-services.json (PLACEHOLDER — every
  value clearly fake, e.g. "YOUR-PROJECT-ID", with a top comment that it
  must be replaced; JSON does not support comments, so put the warning in
  SETUP.md and use obviously fake values).
- .gitignore (standard Android: .gradle, local.properties, .idea, build/,
  *.iml; do NOT ignore google-services.json — the placeholder is committed
  intentionally).
- data/Models.kt (exact contents as specified above).
- gradle-wrapper.jar: download from
  https://github.com/gradle/gradle/raw/v8.7.0/gradle/wrapper/gradle-wrapper.jar
  (verify it is a valid zip/jar after download; if the download fails, note
  it in your report and the CI will still work via setup-gradle).

## Docs worker files (Bangla)

- README.md: what the app is, features, architecture overview, how to build
  (Android Studio + GitHub Actions), known limitations (honest list: no TURN
  server — P2P may fail behind strict NAT; online rooms are WebRTC mesh,
  best for small groups ~8; offline voice is Wi-Fi-based — no Bluetooth
  voice; Opus depends on device codec, PCM fallback is used otherwise;
  Wi-Fi Direct behavior varies by manufacturer), permissions explained,
  "no ads, no trackers" statement.
- SETUP.md: step-by-step — Firebase project setup + google-services.json
  placement, GitHub Actions APK build, installing the APK, testing online
  mode (2 phones, same channel), testing offline mode (same Wi-Fi / hotspot /
  Wi-Fi Direct), guard duty setup, troubleshooting (mic permission, no audio,
  NAT issues).
- Both in Bangla. No "SHA-256 encryption" wording anywhere.

## General rules for all workers

- Kotlin only, no Java files. No TODO/FIXME. No placeholder functions that
  do nothing (except FirebaseSignaling's documented no-op-when-unconfigured
  behavior, which must log a warning).
- Every file starts with the package declaration matching its directory.
- Imports must resolve within this tree or the declared dependencies.
- Handle Android API differences with version checks (e.g. POST_NOTIFICATIONS
  only on API 33+, NEARBY_WIFI_DEVICES only on API 33+).
- Coroutines: use lifecycleScope/viewModelScope where UI, plain CoroutineScope
  with SupervisorJob + Dispatchers.IO for managers; always cancel scopes on
  release/stop.
- Do not write files outside your assigned list. If you need a file another
  worker owns, define the dependency in your report instead of creating it.
