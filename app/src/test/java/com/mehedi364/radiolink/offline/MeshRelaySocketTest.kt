package com.mehedi364.radiolink.offline

import com.mehedi364.radiolink.net.Packet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Socket-level test: a real [MeshRelay] wired to two real
 * [UdpVoiceTransport] sockets, observed by a third socket.
 *
 * This test needs multicast loopback (a packet sent to the group must be
 * delivered to local sockets joined to the same group). Not every
 * environment provides it — headless CI containers often don't — so the
 * test SKIPS (does not fail) when the original packet is never observed.
 * The relay logic itself is covered without sockets in [MeshRelayTest].
 */
class MeshRelaySocketTest {

    private val port = 53913
    private val group = "239.192.7.99"

    private lateinit var lan: UdpVoiceTransport
    private lateinit var p2p: UdpVoiceTransport
    private lateinit var observer: UdpVoiceTransport
    private lateinit var relay: MeshRelay
    private val observed = CopyOnWriteArrayList<Packet.Parsed>()

    @Before
    fun setUp() {
        lan = UdpVoiceTransport(port, group)
        p2p = UdpVoiceTransport(port, group)
        observer = UdpVoiceTransport(port, group)
        observer.onPacket = { parsed, _ -> observed.add(parsed) }
        relay = MeshRelay(lan, p2p, Packet.senderIdHex("relay-owner-uuid"))
        relay.start()
    }

    @After
    fun tearDown() {
        relay.stop()
        observer.stop()
        lan.stop()
        p2p.stop()
    }

    @Test
    fun relayablePacketReachesObserverThreeTimes() {
        assertTrue("LAN transport did not start", lan.start())
        assertTrue("P2P transport did not start", p2p.start())
        assertTrue("Observer transport did not start", observer.start())

        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "talker-device-uuid", 100L,
            Packet.FLAG_RELAYABLE, byteArrayOf(1, 2, 3)
        )
        lan.send(packet)

        // Wait until the original packet is seen (or give up: the
        // environment has no multicast loopback and the test is skipped).
        waitFor { observed.any { it.seq == 100L } }
        assumeTrue(
            "Multicast loopback unavailable in this environment",
            observed.any { it.seq == 100L }
        )

        // The observer should see the original (TTL 3) plus the bridge
        // copy and the same-segment re-broadcast (both TTL 2).
        waitFor { observed.count { it.seq == 100L } >= 3 }
        val copies = observed.filter { it.seq == 100L }
        val ttls = copies.map { it.ttl }.sorted()
        assertEquals(listOf(2, 2, 3), ttls)
    }

    @Test
    fun legacyPacketIsBridgedOnceOnly() {
        assertTrue("LAN transport did not start", lan.start())
        assertTrue("P2P transport did not start", p2p.start())
        assertTrue("Observer transport did not start", observer.start())

        // v1.0.0 packet: no relay flag, TTL byte 0.
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "talker-device-uuid", 200L,
            0, byteArrayOf(4, 5, 6), ttl = 0
        )
        lan.send(packet)

        waitFor { observed.any { it.seq == 200L } }
        assumeTrue(
            "Multicast loopback unavailable in this environment",
            observed.any { it.seq == 200L }
        )

        // Original + one bridge copy, both TTL 0; no re-broadcast.
        waitFor { observed.count { it.seq == 200L } >= 2 }
        val copies = observed.filter { it.seq == 200L }
        assertEquals(listOf(0, 0), copies.map { it.ttl }.sorted())
    }

    private fun waitFor(timeoutMs: Long = 3_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(50)
        }
    }
}
