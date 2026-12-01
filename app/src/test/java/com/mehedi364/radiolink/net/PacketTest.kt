package com.mehedi364.radiolink.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PacketTest {

    @Test
    fun buildParseRoundTripPreservesAllFields() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val packet = Packet.build(
            type = Packet.TYPE_AUDIO,
            channel = 7,
            senderId = "device-uuid-1234",
            seq = 123456789L,
            flags = Packet.FLAG_ENCRYPTED or Packet.FLAG_OPUS,
            payload = payload
        )
        val parsed = Packet.parse(packet, packet.size)!!
        assertEquals(Packet.TYPE_AUDIO, parsed.type)
        assertEquals(7, parsed.channel)
        assertEquals("6465766963652d75", parsed.senderId)
        assertEquals(123456789L, parsed.seq)
        assertEquals(Packet.FLAG_ENCRYPTED or Packet.FLAG_OPUS, parsed.flags)
        assertArrayEquals(payload, parsed.payload)
    }

    @Test
    fun badMagicRejected() {
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "device-uuid-1234", 1L, 0, byteArrayOf(9)
        )
        packet[0] = 0x00
        assertNull(Packet.parse(packet, packet.size))
    }

    @Test
    fun badVersionRejected() {
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "device-uuid-1234", 1L, 0, byteArrayOf(9)
        )
        packet[1] = 0x02
        assertNull(Packet.parse(packet, packet.size))
    }

    @Test
    fun truncatedPacketRejected() {
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "device-uuid-1234", 1L, 0, byteArrayOf(1, 2, 3, 4)
        )
        // Header says 4 payload bytes; only 2 are present.
        assertNull(Packet.parse(packet, Packet.HEADER_SIZE + 2))
        // Shorter than the header itself.
        assertNull(Packet.parse(packet, 10))
    }

    @Test
    fun emptyPayloadRoundTrip() {
        val packet = Packet.build(
            Packet.TYPE_SOS, 0, "device-uuid-1234", 42L, 0, byteArrayOf()
        )
        val parsed = Packet.parse(packet, packet.size)!!
        assertEquals(Packet.TYPE_SOS, parsed.type)
        assertEquals(0, parsed.channel)
        assertEquals(42L, parsed.seq)
        assertEquals(0, parsed.payload.size)
    }

    @Test
    fun defaultTtlIsMaxTtl() {
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "device-uuid-1234", 1L, 0, byteArrayOf(9)
        )
        val parsed = Packet.parse(packet, packet.size)!!
        assertEquals(Packet.MAX_TTL, parsed.ttl)
        assertEquals(0, Packet.hopsOf(parsed))
    }

    @Test
    fun ttlRoundTripAndHopCount() {
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "device-uuid-1234", 7L,
            Packet.FLAG_RELAYABLE, byteArrayOf(9), ttl = 2
        )
        val parsed = Packet.parse(packet, packet.size)!!
        assertEquals(2, parsed.ttl)
        assertEquals(Packet.FLAG_RELAYABLE, parsed.flags)
        // Sent with TTL 3, now at TTL 2: one relay hop taken.
        assertEquals(1, Packet.hopsOf(parsed))
    }

    @Test
    fun withTtlRewritesOnlyTheTtlByte() {
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 7, "device-uuid-1234", 123456789L,
            Packet.FLAG_ENCRYPTED or Packet.FLAG_OPUS or Packet.FLAG_RELAYABLE,
            byteArrayOf(1, 2, 3, 4, 5)
        )
        val decremented = Packet.withTtl(packet, 2)
        assertEquals(packet.size, decremented.size)
        // Every byte identical except the TTL byte (index 23).
        for (i in packet.indices) {
            if (i == Packet.TTL_INDEX) continue
            assertEquals(packet[i], decremented[i])
        }
        val parsed = Packet.parse(decremented, decremented.size)!!
        assertEquals(2, parsed.ttl)
        assertEquals("6465766963652d75", parsed.senderId)
        assertEquals(123456789L, parsed.seq)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), parsed.payload)
    }

    @Test
    fun withTtlClampsToRange() {
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "device-uuid-1234", 1L, 0, byteArrayOf(9)
        )
        assertEquals(Packet.MAX_TTL, Packet.parse(Packet.withTtl(packet, 99), packet.size)!!.ttl)
        assertEquals(0, Packet.parse(Packet.withTtl(packet, -5), packet.size)!!.ttl)
    }

    @Test
    fun legacyPacketHasNoHopInformation() {
        // v1.0.0 senders wrote TTL byte 0 and no relay flag.
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "device-uuid-1234", 1L, 0, byteArrayOf(9), ttl = 0
        )
        val parsed = Packet.parse(packet, packet.size)!!
        assertEquals(0, parsed.ttl)
        assertEquals(0, parsed.flags and Packet.FLAG_RELAYABLE)
        assertEquals(0, Packet.hopsOf(parsed))
    }

    @Test
    fun ringPacketRoundTrip() {
        val packet = Packet.build(
            Packet.TYPE_RING, 5, "device-uuid-1234", 77L,
            Packet.FLAG_RELAYABLE, ByteArray(0)
        )
        val parsed = Packet.parse(packet, packet.size)!!
        assertEquals(Packet.TYPE_RING, parsed.type)
        assertEquals(5, parsed.channel)
        assertEquals(77L, parsed.seq)
        assertEquals(0, parsed.payload.size)
        assertEquals(Packet.MAX_TTL, parsed.ttl)
        assertEquals(0, Packet.hopsOf(parsed))
    }

    @Test
    fun senderIdHexMatchesBuildAndParse() {
        val hex = Packet.senderIdHex("device-uuid-1234")
        val packet = Packet.build(
            Packet.TYPE_AUDIO, 1, "device-uuid-1234", 1L, 0, byteArrayOf(9)
        )
        assertEquals(hex, Packet.parse(packet, packet.size)!!.senderId)
    }
}
