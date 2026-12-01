package com.mehedi364.radiolink.net

/**
 * Wire packet format shared by the online and offline transports.
 *
 * 24-byte big-endian header:
 *   [0]    magic 0x52 ('R')
 *   [1]    version 0x01
 *   [2]    type
 *   [3]    channel (1..16, 0 = room/broadcast control)
 *   [4..11]  senderId (8 bytes: first 8 bytes of the UTF-8 device UUID)
 *   [12..15] sequence (uint32 BE)
 *   [16..19] reserved (0)
 *   [20..21] payload length (uint16 BE)
 *   [22]   flags
 *   [23]   TTL — remaining relay hops (0..[MAX_TTL])
 *
 * Flags (byte [22]):
 *   FLAG_ENCRYPTED  payload is AES-256-GCM ciphertext (Crypto.encrypt output)
 *   FLAG_OPUS       payload is Opus-encoded audio (otherwise raw PCM)
 *   FLAG_RELAYABLE  this packet may be multi-hop relayed by [MeshRelay].
 *                   Packets without the flag are v1.0.0 ("legacy") packets:
 *                   a relay bridges them to the other segment, byte-for-byte,
 *                   but never re-broadcasts them on the same segment.
 *
 * TTL rules (see MeshRelay):
 *   - The originator sends TTL = [MAX_TTL] (3). A directly received packet
 *     therefore has TTL 3 (0 hops); each relay decrements TTL by 1, so the
 *     hop count of a received packet is MAX_TTL - TTL.
 *   - A relay drops a relayable packet whose TTL is already 0.
 *   - Legacy packets (no FLAG_RELAYABLE) carry TTL 0 from v1.0.0 senders
 *     and are bridged, never re-broadcast — that keeps v1.1.0 compatible
 *     with v1.0.0 phones.
 *
 * Encrypted payloads are Crypto.encrypt output (IV prepended). Relay nodes
 * never decrypt; they forward the packet bytes as-is (only the TTL byte is
 * rewritten on a relayed copy), so a relay cannot hear private-room audio.
 */
object Packet {
    const val MAGIC: Byte = 0x52
    const val VERSION: Byte = 0x01
    const val TYPE_AUDIO: Byte = 0x01
    const val TYPE_SOS: Byte = 0x02
    const val TYPE_PRESENCE: Byte = 0x03
    const val TYPE_CONTROL: Byte = 0x04
    /**
     * Ring alert (v1.2.0): a 1-tap "ring" from a guard on duty — an
     * attention signal, not voice. Receivers play a loud alert tone.
     * Sent unencrypted like SOS so any peer on the channel hears it,
     * relayable up to [MAX_TTL] hops.
     */
    const val TYPE_RING: Byte = 0x05
    const val HEADER_SIZE: Int = 24
    const val FLAG_ENCRYPTED: Int = 0x01
    const val FLAG_OPUS: Int = 0x02
    const val FLAG_RELAYABLE: Int = 0x04

    /** Maximum relay hops for one packet (originator TTL). */
    const val MAX_TTL: Int = 3

    /** Header byte index of the TTL field. */
    const val TTL_INDEX: Int = 23

    data class Parsed(
        val type: Byte,
        val channel: Int,
        val senderId: String,
        val seq: Long,
        val flags: Int,
        val ttl: Int,
        val payload: ByteArray
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Parsed) return false
            return type == other.type && channel == other.channel &&
                senderId == other.senderId && seq == other.seq &&
                flags == other.flags && ttl == other.ttl &&
                payload.contentEquals(other.payload)
        }

        override fun hashCode(): Int {
            var result = type.toInt()
            result = 31 * result + channel
            result = 31 * result + senderId.hashCode()
            result = 31 * result + seq.hashCode()
            result = 31 * result + flags
            result = 31 * result + ttl
            result = 31 * result + payload.contentHashCode()
            return result
        }
    }

    /**
     * Builds a packet. [ttl] is clamped to 0..[MAX_TTL] and defaults to
     * [MAX_TTL], so every packet a v1.1.0 sender emits is relayable for up
     * to 3 hops (callers must also set [FLAG_RELAYABLE] in [flags] for the
     * relay to multi-hop it — see [FLAG_RELAYABLE]).
     */
    fun build(
        type: Byte,
        channel: Int,
        senderId: String,
        seq: Long,
        flags: Int,
        payload: ByteArray,
        ttl: Int = MAX_TTL
    ): ByteArray {
        require(payload.size <= 0xFFFF) { "Payload exceeds uint16 length" }
        val out = ByteArray(HEADER_SIZE + payload.size)
        out[0] = MAGIC
        out[1] = VERSION
        out[2] = type
        out[3] = channel.toByte()
        val idBytes = senderId.toByteArray(Charsets.UTF_8)
        val copyLen = minOf(idBytes.size, 8)
        idBytes.copyInto(out, 4, 0, copyLen)
        // Remaining senderId bytes stay 0 when the id is shorter than 8 bytes.
        out[12] = (seq shr 24).toByte()
        out[13] = (seq shr 16).toByte()
        out[14] = (seq shr 8).toByte()
        out[15] = seq.toByte()
        // [16..19] reserved 0.
        out[20] = (payload.size shr 8).toByte()
        out[21] = payload.size.toByte()
        out[22] = flags.toByte()
        out[TTL_INDEX] = ttl.coerceIn(0, MAX_TTL).toByte()
        payload.copyInto(out, HEADER_SIZE)
        return out
    }

    /**
     * Returns a copy of [raw] with the TTL byte replaced by [ttl]
     * (clamped to 0..[MAX_TTL]). Relays use this to decrement TTL without
     * rebuilding the packet, so the senderId header bytes survive exactly —
     * rebuilding through [build] would corrupt them, because [Parsed]
     * carries the senderId hex-encoded while build() re-encodes the string
     * form. Returns a copy of [raw] unchanged when it is not a valid
     * packet.
     */
    fun withTtl(raw: ByteArray, ttl: Int): ByteArray {
        if (raw.size < HEADER_SIZE) return raw.copyOf()
        if (raw[0] != MAGIC || raw[1] != VERSION) return raw.copyOf()
        val copy = raw.copyOf()
        copy[TTL_INDEX] = ttl.coerceIn(0, MAX_TTL).toByte()
        return copy
    }

    /**
     * Parses [length] bytes of [data]. Returns null on bad magic, bad
     * version, or a length shorter than the header plus declared payload.
     * Never throws on bad input.
     */
    fun parse(data: ByteArray, length: Int): Parsed? {
        if (length < HEADER_SIZE || length > data.size) return null
        if (data[0] != MAGIC) return null
        if (data[1] != VERSION) return null
        val payloadLength = ((data[20].toInt() and 0xFF) shl 8) or
            (data[21].toInt() and 0xFF)
        if (length < HEADER_SIZE + payloadLength) return null
        val type = data[2]
        val channel = data[3].toInt() and 0xFF
        val senderId = data.copyOfRange(4, 12).joinToString("") { "%02x".format(it) }
        val seq = ((data[12].toLong() and 0xFF) shl 24) or
            ((data[13].toLong() and 0xFF) shl 16) or
            ((data[14].toLong() and 0xFF) shl 8) or
            (data[15].toLong() and 0xFF)
        val flags = data[22].toInt() and 0xFF
        val ttl = data[TTL_INDEX].toInt() and 0xFF
        val payload = data.copyOfRange(HEADER_SIZE, HEADER_SIZE + payloadLength)
        return Parsed(type, channel, senderId, seq, flags, ttl, payload)
    }

    /**
     * Hex-encodes the first 8 UTF-8 bytes of [senderId] (zero-padded),
     * matching how [build] writes the senderId header field and how
     * [parse] reports it, so a device can recognise its own packets.
     */
    fun senderIdHex(senderId: String): String {
        val raw = senderId.toByteArray(Charsets.UTF_8)
        val bytes = ByteArray(8) { index -> if (index < raw.size) raw[index] else 0 }
        val hexChars = "0123456789abcdef"
        return buildString(16) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(hexChars[value shr 4])
                append(hexChars[value and 0x0F])
            }
        }
    }

    /**
     * Hop count of a received packet: how many relays it already passed.
     * A directly received packet has TTL [MAX_TTL] (0 hops). Legacy
     * (v1.0.0) packets carry no hop information and report 0.
     */
    fun hopsOf(parsed: Parsed): Int {
        if (parsed.flags and FLAG_RELAYABLE == 0) return 0
        return (MAX_TTL - parsed.ttl).coerceIn(0, MAX_TTL)
    }
}
