package com.mehedi364.radiolink.offline

import com.mehedi364.radiolink.net.Packet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for [MeshRelay.decide] — the pure relay decision, tested
 * without sockets. A separate socket-level test
 * ([MeshRelaySocketTest]) covers the real multicast path when the
 * environment supports multicast loopback.
 */
class MeshRelayTest {

    private val ownHex = Packet.senderIdHex("own-device-uuid")
    private val otherHex = Packet.senderIdHex("other-device-uuid")

    private fun relay(
        relayEnabled: Boolean = true,
        bridgeEnabled: Boolean = true
    ): MeshRelay {
        // Transports are never started here; decide() never touches them.
        return MeshRelay(UdpVoiceTransport(), UdpVoiceTransport(), ownHex).apply {
            this.relayEnabled = relayEnabled
            this.bridgeEnabled = bridgeEnabled
        }
    }

    private fun audioPacket(
        senderId: String = "other-device-uuid",
        seq: Long = 1L,
        flags: Int = Packet.FLAG_RELAYABLE,
        ttl: Int = Packet.MAX_TTL
    ): ByteArray = Packet.build(
        Packet.TYPE_AUDIO, 1, senderId, seq, flags, byteArrayOf(10, 20, 30), ttl
    )

    private fun ttlOf(raw: ByteArray): Int =
        Packet.parse(raw, raw.size)!!.ttl

    @Test
    fun relayablePacketIsBridgedAndRebroadcastWithDecrementedTtl() {
        val r = relay()
        val actions = r.decide(audioPacket(), fromLan = true)
        assertEquals(2, actions.size)
        // Bridge to the other segment and re-broadcast on the same one,
        // both with TTL decremented by exactly 1.
        assertTrue(actions.any { it.first == MeshRelay.Segment.P2P && ttlOf(it.second) == 2 })
        assertTrue(actions.any { it.first == MeshRelay.Segment.LAN && ttlOf(it.second) == 2 })
        // Payload and sender identity survive the relay untouched.
        val forwarded = actions.first().second
        val parsed = Packet.parse(forwarded, forwarded.size)!!
        assertEquals(otherHex, parsed.senderId)
        assertEquals(1L, parsed.seq)
        assertEquals(listOf<Byte>(10, 20, 30), parsed.payload.toList())
        assertEquals(1L, r.stats().relayed)
    }

    @Test
    fun legacyPacketIsBridgedOnlyNeverRebroadcast() {
        val r = relay()
        // v1.0.0 packet: no relay flag, TTL byte 0.
        val legacy = audioPacket(flags = 0, ttl = 0)
        val actions = r.decide(legacy, fromLan = true)
        assertEquals(1, actions.size)
        assertEquals(MeshRelay.Segment.P2P, actions[0].first)
        // Bridged byte-for-byte: TTL stays 0, nothing rewritten.
        assertTrue(legacy.contentEquals(actions[0].second))
        assertEquals(1L, r.stats().legacyBridged)
        assertEquals(0L, r.stats().relayed)
    }

    @Test
    fun legacyPacketIsNotBridgedWhenBridgeOff() {
        val r = relay(bridgeEnabled = false)
        val actions = r.decide(audioPacket(flags = 0, ttl = 0), fromLan = false)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun ttlZeroRelayablePacketIsDropped() {
        val r = relay()
        val actions = r.decide(audioPacket(ttl = 0), fromLan = true)
        assertTrue(actions.isEmpty())
        assertEquals(1L, r.stats().ttlExpired)
    }

    @Test
    fun duplicatePacketIsForwardedOnlyOnce() {
        val r = relay()
        val packet = audioPacket()
        assertEquals(2, r.decide(packet, fromLan = true).size)
        // Same packet again — from either segment — is dropped.
        assertTrue(r.decide(packet, fromLan = true).isEmpty())
        assertTrue(r.decide(packet, fromLan = false).isEmpty())
        assertEquals(2L, r.stats().duplicatesDropped)
    }

    @Test
    fun ownPacketIsBridgedButNeverRebroadcast() {
        val r = relay()
        val own = audioPacket(senderId = "own-device-uuid")
        val actions = r.decide(own, fromLan = true)
        assertEquals(1, actions.size)
        assertEquals(MeshRelay.Segment.P2P, actions[0].first)
        // Our own voice crosses segments unchanged (TTL stays 3).
        assertEquals(Packet.MAX_TTL, ttlOf(actions[0].second))
    }

    @Test
    fun ownPacketIsDroppedWhenBridgeOff() {
        val r = relay(bridgeEnabled = false)
        val own = audioPacket(senderId = "own-device-uuid")
        assertTrue(r.decide(own, fromLan = true).isEmpty())
    }

    @Test
    fun relayOffStopsRebroadcastButNotBridge() {
        val r = relay(relayEnabled = false)
        val actions = r.decide(audioPacket(), fromLan = true)
        assertEquals(1, actions.size)
        assertEquals(MeshRelay.Segment.P2P, actions[0].first)
        assertEquals(2, ttlOf(actions[0].second))
    }

    @Test
    fun bridgeOffStopsBridgeButNotRebroadcast() {
        val r = relay(bridgeEnabled = false)
        val actions = r.decide(audioPacket(), fromLan = true)
        assertEquals(1, actions.size)
        assertEquals(MeshRelay.Segment.LAN, actions[0].first)
        assertEquals(2, ttlOf(actions[0].second))
    }

    @Test
    fun bothOffForwardsNothing() {
        val r = relay(relayEnabled = false, bridgeEnabled = false)
        assertTrue(r.decide(audioPacket(), fromLan = true).isEmpty())
    }

    @Test
    fun unknownBytesAreDropped() {
        val r = relay()
        assertTrue(r.decide(byteArrayOf(1, 2, 3), fromLan = true).isEmpty())
        assertTrue(r.decide(ByteArray(24), fromLan = false).isEmpty())
    }

    @Test
    fun threeHopChainEndsAtTtlZero() {
        // Simulate A -> B -> C -> D: three separate relay nodes, each with
        // its own dedup cache, exactly like three real phones in a line.
        val nodeB = relay()
        val nodeC = relay()
        val nodeD = relay()
        val nodeE = relay()

        val fromA = audioPacket()
        val hop1 = nodeB.decide(fromA, fromLan = true)
        assertEquals(2, hop1.size)
        assertEquals(2, ttlOf(hop1.first { it.first == MeshRelay.Segment.LAN }.second))

        val hop1Bytes = hop1.first { it.first == MeshRelay.Segment.LAN }.second
        val hop2 = nodeC.decide(hop1Bytes, fromLan = true)
        assertEquals(2, hop2.size)
        assertEquals(1, ttlOf(hop2.first { it.first == MeshRelay.Segment.LAN }.second))

        val hop2Bytes = hop2.first { it.first == MeshRelay.Segment.LAN }.second
        val hop3 = nodeD.decide(hop2Bytes, fromLan = true)
        assertEquals(2, hop3.size)
        assertEquals(0, ttlOf(hop3.first { it.first == MeshRelay.Segment.LAN }.second))

        // TTL is now 0: the fourth node drops it — the packet went exactly
        // 3 hops and no further.
        val hop3Bytes = hop3.first { it.first == MeshRelay.Segment.LAN }.second
        assertTrue(nodeE.decide(hop3Bytes, fromLan = true).isEmpty())
        assertEquals(1L, nodeE.stats().ttlExpired)
    }
}
