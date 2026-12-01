package com.mehedi364.radiolink.offline

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.net.InetAddress

/**
 * Network Service Discovery for the offline LAN mode: advertises this device
 * as a WAFA RadioLink peer and discovers other peers on the same Wi-Fi network.
 * Found services are resolved to host + port before [onPeerFound] is invoked.
 * All calls are safe no-ops when NSD is unavailable, and every failure is
 * logged rather than thrown.
 */
class NsdDiscovery(context: Context) {
    private val appContext = context.applicationContext
    private val nsdManager: NsdManager? =
        appContext.getSystemService(Context.NSD_SERVICE) as? NsdManager

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var advertisedName: String? = null

    private val lock = Any()
    private val resolving = mutableSetOf<String>()
    private val resolved = mutableSetOf<String>()

    @Volatile
    private var advertising = false

    @Volatile
    private var discovering = false

    /** Advertises this device under [serviceName] on [port]. Restarts any current ad. */
    fun startAdvertising(serviceName: String, port: Int) {
        val manager = nsdManager ?: return
        stopAdvertising()
        val serviceInfo = NsdServiceInfo().apply {
            this.serviceName = serviceName
            serviceType = SERVICE_TYPE
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                // The system may rename the service on a name clash; remember
                // the registered name so discovery can skip our own service.
                advertisedName = info.serviceName
                advertising = true
            }

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed: $errorCode")
                advertising = false
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) {
                advertising = false
                advertisedName = null
            }

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD unregistration failed: $errorCode")
                advertising = false
            }
        }
        registrationListener = listener
        try {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD registerService failed", e)
            registrationListener = null
        }
    }

    fun stopAdvertising() {
        val manager = nsdManager ?: return
        val listener = registrationListener ?: return
        registrationListener = null
        advertising = false
        advertisedName = null
        try {
            manager.unregisterService(listener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD unregisterService failed", e)
        }
    }

    /**
     * Discovers WAFA RadioLink peers. [onPeerFound] is invoked only after the
     * service has been resolved to a host address and port; [onPeerLost]
     * fires when a previously found service disappears. Restarts any
     * current discovery.
     */
    fun startDiscovery(
        onPeerFound: (name: String, host: InetAddress, port: Int) -> Unit,
        onPeerLost: (name: String) -> Unit
    ) {
        val manager = nsdManager ?: return
        stopDiscovery()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                discovering = true
            }

            override fun onDiscoveryStopped(serviceType: String) {
                discovering = false
            }

            override fun onServiceFound(service: NsdServiceInfo) {
                val name = service.serviceName ?: return
                if (name == advertisedName) return
                synchronized(lock) {
                    if (name in resolved || !resolving.add(name)) return
                }
                try {
                    manager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            synchronized(lock) {
                                resolving.remove(name)
                                resolved.add(name)
                            }
                            val host = info.host ?: return
                            try {
                                onPeerFound(info.serviceName, host, info.port)
                            } catch (_: Exception) {
                            }
                        }

                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                            synchronized(lock) { resolving.remove(name) }
                            Log.w(TAG, "NSD resolve failed for $name: $errorCode")
                        }
                    })
                } catch (e: Exception) {
                    synchronized(lock) { resolving.remove(name) }
                    Log.w(TAG, "NSD resolveService failed for $name", e)
                }
            }

            override fun onServiceLost(service: NsdServiceInfo) {
                val name = service.serviceName ?: return
                synchronized(lock) {
                    resolving.remove(name)
                    resolved.remove(name)
                }
                try {
                    onPeerLost(name)
                } catch (_: Exception) {
                }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD discovery start failed: $errorCode")
                discovering = false
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "NSD discovery stop failed: $errorCode")
                discovering = false
            }
        }
        discoveryListener = listener
        try {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD discoverServices failed", e)
            discoveryListener = null
        }
    }

    fun stopDiscovery() {
        val manager = nsdManager ?: return
        val listener = discoveryListener ?: return
        discoveryListener = null
        discovering = false
        synchronized(lock) {
            resolving.clear()
            resolved.clear()
        }
        try {
            manager.stopServiceDiscovery(listener)
        } catch (e: Exception) {
            Log.w(TAG, "NSD stopServiceDiscovery failed", e)
        }
    }

    companion object {
        const val SERVICE_TYPE = "_radiolink._udp."
        private const val TAG = "NsdDiscovery"
    }
}
