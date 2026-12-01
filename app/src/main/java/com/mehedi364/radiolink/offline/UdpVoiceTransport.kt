package com.mehedi364.radiolink.offline

import android.util.Log
import com.mehedi364.radiolink.net.Packet
import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException
import java.net.SocketTimeoutException

/**
 * UDP voice transport: one [MulticastSocket] joined to the WAFA RadioLink
 * multicast group, with a background receiver thread that parses incoming
 * datagrams with [Packet.parse].
 *
 * Two instances share the same port (one for the Wi-Fi LAN interface set,
 * one for the Wi-Fi Direct group); both set SO_REUSEADDR so they can bind
 * together, and both join the group on every multicast-capable interface,
 * since the transports are constructed identically and cannot know which
 * interface is LAN and which is Wi-Fi Direct. Duplicate delivery between
 * the two sockets is filtered by the relay's (senderId, seq) guard and by
 * the session ignoring its own senderId.
 */
class UdpVoiceTransport(
    private val port: Int = 52911,
    private val multicastGroup: String = "239.192.7.11"
) {
    /** Parsed packets, delivered on the receiver thread. */
    var onPacket: ((packet: Packet.Parsed, from: InetAddress) -> Unit)? = null

    /**
     * Raw-packet callback, delivered alongside [onPacket] with an
     * exact-length copy of the received datagram. Used by [MeshRelay] so
     * relayed packets are forwarded byte-for-byte: rebuilding through
     * [Packet.build] would corrupt the senderId header bytes, because
     * [Packet.Parsed] carries the senderId hex-encoded while build()
     * re-encodes the string form. Additive only; the spec API is unchanged.
     */
    var onRawPacket: ((packet: ByteArray, from: InetAddress) -> Unit)? = null

    @Volatile
    private var running = false

    @Volatile
    private var socket: MulticastSocket? = null

    @Volatile
    private var groupAddress: InetAddress? = null

    private var receiverThread: Thread? = null

    /**
     * Binds the socket and joins the multicast group. Returns false on any
     * failure; never throws.
     */
    @Synchronized
    fun start(): Boolean {
        if (running) return true
        var sock: MulticastSocket? = null
        try {
            val group = InetAddress.getByName(multicastGroup)
            // NOTE: bind() is NOT done inside an apply{} on the socket:
            // inside apply, `port` would resolve to the socket's own
            // (unconnected) remote port (-1) instead of this transport's
            // port, and start() would always fail with "port out of
            // range:-1". That shadowing bug is what v1.1.0 fixed here.
            sock = MulticastSocket(null)
            sock.reuseAddress = true
            sock.bind(InetSocketAddress(port))
            sock.soTimeout = RECEIVE_TIMEOUT_MS
            joinOnAllInterfaces(sock, group)
            groupAddress = group
            socket = sock
            running = true
            receiverThread = Thread(::receiveLoop, "radiolink-udp-$port").apply {
                isDaemon = true
                start()
            }
            return true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start UDP transport on port $port", e)
            try {
                sock?.close()
            } catch (_: Exception) {
            }
            socket = null
            groupAddress = null
            running = false
            return false
        }
    }

    /** Stops the receiver thread and closes the socket. Safe to call twice. */
    @Synchronized
    fun stop() {
        if (!running && socket == null) return
        running = false
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        groupAddress = null
        val thread = receiverThread
        receiverThread = null
        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join(RECEIVER_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    /** Sends [packet] to the multicast group. No-op when not started. */
    fun send(packet: ByteArray) {
        val sock = socket ?: return
        val group = groupAddress ?: return
        if (!running) return
        try {
            sock.send(DatagramPacket(packet, packet.size, group, port))
        } catch (_: Exception) {
        }
    }

    /** Sends [packet] to one peer by unicast. No-op when not started. */
    fun sendTo(packet: ByteArray, address: InetAddress) {
        val sock = socket ?: return
        if (!running) return
        try {
            sock.send(DatagramPacket(packet, packet.size, address, port))
        } catch (_: Exception) {
        }
    }

    private fun joinOnAllInterfaces(sock: MulticastSocket, group: InetAddress) {
        var joined = false
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            for (networkInterface in interfaces) {
                try {
                    if (!networkInterface.isUp || !networkInterface.supportsMulticast() ||
                        networkInterface.isLoopback
                    ) {
                        continue
                    }
                    sock.joinGroup(InetSocketAddress(group, port), networkInterface)
                    joined = true
                } catch (_: Exception) {
                    // Try the next interface.
                }
            }
        } catch (_: Exception) {
            // Fall through to the default join below.
        }
        if (!joined) {
            @Suppress("DEPRECATION")
            sock.joinGroup(group)
        }
    }

    private fun receiveLoop() {
        val buffer = ByteArray(MAX_DATAGRAM_SIZE)
        while (running) {
            try {
                val sock = socket ?: break
                val datagram = DatagramPacket(buffer, buffer.size)
                sock.receive(datagram)
                val length = datagram.length
                if (length <= 0) continue
                val bytes = buffer.copyOf(length)
                val parsed = Packet.parse(bytes, length)
                if (parsed != null) {
                    try {
                        onPacket?.invoke(parsed, datagram.address)
                    } catch (_: Exception) {
                    }
                }
                try {
                    onRawPacket?.invoke(bytes, datagram.address)
                } catch (_: Exception) {
                }
            } catch (_: SocketTimeoutException) {
                // Expected: the timeout lets the loop notice stop() promptly.
            } catch (_: SocketException) {
                // Socket closed; exit the loop.
                break
            } catch (_: IOException) {
                if (!running) break
            } catch (_: Exception) {
                if (!running) break
            }
        }
    }

    companion object {
        private const val TAG = "UdpVoiceTransport"
        private const val RECEIVE_TIMEOUT_MS = 500
        private const val RECEIVER_JOIN_TIMEOUT_MS = 1000L
        // Largest voice packet: 24-byte header + 640-byte PCM frame + 28 bytes
        // of AES-GCM overhead is under 700 bytes; 4096 leaves ample margin.
        private const val MAX_DATAGRAM_SIZE = 4096
    }
}
