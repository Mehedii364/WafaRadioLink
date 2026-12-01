package com.mehedi364.radiolink

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.mehedi364.radiolink.audio.AudioEngine
import com.mehedi364.radiolink.audio.OpusCodec
import com.mehedi364.radiolink.data.AppState
import com.mehedi364.radiolink.data.SettingsStore
import com.mehedi364.radiolink.guard.GuardDutyManager
import com.mehedi364.radiolink.net.Packet
import com.mehedi364.radiolink.offline.MeshRelay
import com.mehedi364.radiolink.offline.NsdDiscovery
import com.mehedi364.radiolink.offline.OfflineSession
import com.mehedi364.radiolink.offline.UdpVoiceTransport
import com.mehedi364.radiolink.offline.WifiDirectManager
import com.mehedi364.radiolink.online.ChannelRepository
import com.mehedi364.radiolink.online.FirebaseSignaling
import com.mehedi364.radiolink.online.RoomManager
import com.mehedi364.radiolink.online.WebRtcManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class RadioLinkApp : Application() {

    private lateinit var _appState: AppState
    val appState: AppState get() = _appState

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate() {
        super.onCreate()

        val settings = SettingsStore(applicationContext)
        val audioEngine = AudioEngine(applicationContext)
        val opusCodec = OpusCodec()
        val signaling = FirebaseSignaling()
        val webRtcManager = WebRtcManager(applicationContext, signaling)
        val channelRepository = ChannelRepository(signaling)
        val roomManager = RoomManager()
        val lanTransport = UdpVoiceTransport()
        val p2pTransport = UdpVoiceTransport()
        val nsdDiscovery = NsdDiscovery(applicationContext)
        val wifiDirectManager = WifiDirectManager(applicationContext)
        // OfflineSession needs the device id at construction, so resolve it
        // synchronously once here (a DataStore first read; ensureDeviceId is
        // idempotent, so this is safe and fast).
        val deviceId = runBlocking(Dispatchers.IO) { settings.ensureDeviceId() }
        // Multi-hop relay + auto-bridge (v1.1.0). The relay needs our own
        // sender id in hex form to recognise (and not re-broadcast) our
        // own packets.
        val meshRelay = MeshRelay(
            lanTransport, p2pTransport, Packet.senderIdHex(deviceId)
        )
        val offlineSession = OfflineSession(
            audioEngine,
            opusCodec,
            lanTransport,
            p2pTransport,
            deviceId
        )
        val guardDutyManager = GuardDutyManager(settings)
        _appState = AppState(
            settings,
            audioEngine,
            opusCodec,
            webRtcManager,
            signaling,
            channelRepository,
            roomManager,
            offlineSession,
            nsdDiscovery,
            wifiDirectManager,
            meshRelay,
            guardDutyManager,
            applicationContext
        )

        appScope.launch {
            val language = settings.language.first()
            AppCompatDelegate.setApplicationLocales(
                LocaleListCompat.forLanguageTags(language)
            )
        }
    }
}
