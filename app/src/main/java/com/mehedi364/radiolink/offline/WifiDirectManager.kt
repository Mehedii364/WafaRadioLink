package com.mehedi364.radiolink.offline

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkInfo
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress

/**
 * Wi-Fi Direct (Wi-Fi P2P) manager for the offline P2P mode: peer discovery,
 * group creation, and connection handling. The group owner address always
 * comes from the framework-reported connection info, never from a hardcoded
 * address. Every call is a safe no-op when Wi-Fi Direct is unavailable or
 * the required permission is missing.
 */
class WifiDirectManager(context: Context) {
    sealed interface P2pState {
        data object Idle : P2pState
        data object Discovering : P2pState
        data class GroupOwner(val groupAddress: InetAddress) : P2pState
        data class Client(val groupOwnerAddress: InetAddress) : P2pState
    }

    private val appContext = context.applicationContext
    private val manager: WifiP2pManager? =
        appContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel: WifiP2pManager.Channel? =
        manager?.initialize(appContext, Looper.getMainLooper(), null)

    private val _state = MutableStateFlow<P2pState>(P2pState.Idle)
    val state: StateFlow<P2pState> = _state.asStateFlow()

    private val _peers = MutableStateFlow<List<WifiP2pDevice>>(emptyList())
    val peers: StateFlow<List<WifiP2pDevice>> = _peers.asStateFlow()

    @Volatile
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val wifiState =
                        intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    if (wifiState == WifiP2pManager.WIFI_P2P_STATE_DISABLED) {
                        _state.value = P2pState.Idle
                        _peers.value = emptyList()
                    }
                }

                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    requestPeers()
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    @Suppress("DEPRECATION")
                    val networkInfo: NetworkInfo? =
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO)
                    if (networkInfo?.isConnected == true) {
                        requestConnectionInfo()
                    } else {
                        _state.value = P2pState.Idle
                    }
                }

                WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION -> {
                    // This device's details changed; no exposed state depends on it.
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(receiver, filter)
            }
            receiverRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register Wi-Fi Direct receiver", e)
        }
    }

    fun discoverPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.discoverPeers(
                ch,
                actionListener(
                    onSuccess = {
                        if (_state.value is P2pState.Idle) {
                            _state.value = P2pState.Discovering
                        }
                    },
                    onFailure = { reason ->
                        Log.w(TAG, "Wi-Fi Direct discovery failed: $reason")
                    }
                )
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct discoverPeers denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct discoverPeers failed", e)
        }
    }

    fun createGroup() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.createGroup(
                ch,
                actionListener(
                    // The connection-changed broadcast reports the GroupOwner state.
                    onSuccess = {},
                    onFailure = { reason ->
                        Log.w(TAG, "Wi-Fi Direct createGroup failed: $reason")
                    }
                )
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct createGroup denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct createGroup failed", e)
        }
    }

    fun removeGroup() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.removeGroup(
                ch,
                actionListener(
                    onSuccess = { _state.value = P2pState.Idle },
                    onFailure = { reason ->
                        Log.w(TAG, "Wi-Fi Direct removeGroup failed: $reason")
                    }
                )
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct removeGroup denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct removeGroup failed", e)
        }
    }

    fun connect(device: WifiP2pDevice) {
        val mgr = manager ?: return
        val ch = channel ?: return
        val config = WifiP2pConfig().apply {
            deviceAddress = device.deviceAddress
            wps.setup = WpsInfo.PBC
        }
        try {
            mgr.connect(
                ch,
                config,
                actionListener(
                    // The connection-changed broadcast reports the group state.
                    onSuccess = {},
                    onFailure = { reason ->
                        Log.w(TAG, "Wi-Fi Direct connect failed: $reason")
                    }
                )
            )
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct connect denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct connect failed", e)
        }
    }

    /** Leaves the current group, if any. */
    fun disconnect() {
        removeGroup()
    }

    /** Unregisters the broadcast receiver. Safe to call twice. */
    fun release() {
        if (!receiverRegistered) return
        receiverRegistered = false
        try {
            appContext.unregisterReceiver(receiver)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to unregister Wi-Fi Direct receiver", e)
        }
    }

    private fun requestPeers() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.requestPeers(ch) { peerList ->
                _peers.value = peerList.deviceList.toList()
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct requestPeers denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct requestPeers failed", e)
        }
    }

    private fun requestConnectionInfo() {
        val mgr = manager ?: return
        val ch = channel ?: return
        try {
            mgr.requestConnectionInfo(ch) { info: WifiP2pInfo? ->
                if (info == null || !info.groupFormed) {
                    _state.value = P2pState.Idle
                    return@requestConnectionInfo
                }
                // Use the group owner address reported by the framework; never
                // assume a fixed address.
                val ownerAddress = info.groupOwnerAddress
                _state.value = if (info.isGroupOwner) {
                    P2pState.GroupOwner(ownerAddress)
                } else {
                    P2pState.Client(ownerAddress)
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi Direct requestConnectionInfo denied", e)
        } catch (e: Exception) {
            Log.w(TAG, "Wi-Fi Direct requestConnectionInfo failed", e)
        }
    }

    private fun actionListener(
        onSuccess: () -> Unit,
        onFailure: (reason: Int) -> Unit
    ): WifiP2pManager.ActionListener = object : WifiP2pManager.ActionListener {
        override fun onSuccess() = onSuccess.invoke()
        override fun onFailure(reason: Int) = onFailure.invoke(reason)
    }

    companion object {
        private const val TAG = "WifiDirectManager"
    }
}
