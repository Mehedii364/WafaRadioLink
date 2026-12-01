package com.mehedi364.radiolink.offline

import com.mehedi364.radiolink.net.Packet

/**
 * Multi-hop offline relay + auto-bridge for the offline mesh.
 *
 * Replaces [WifiBridge] (v1.0.0 bridged LAN <-> Wi-Fi Direct only) and
 * keeps that behaviour as a subset. Two jobs:
 *
 * 1. Multi-hop relay — a phone that hears a voice packet re-broadcasts it
 *    (multicast) so phones out of the originator's radio range can hear it
 *    through up to [Packet.MAX_TTL] (3) hops. Each relay decrements the
 *    packet TTL by 1 and drops it at TTL 0, so a packet can never loop
 *    forever. A (senderId, seq) dedup cache makes every node forward a
 *    given packet at most once.
 *
 * 2. Auto-bridge — when [bridgeEnabled] is set (Bridge mode: the phone is
 *    simultaneously on a hotspot/Wi-Fi LAN and in a Wi-Fi Direct group),
 *    packets are forwarded between the LAN transport and the Wi-Fi Direct
 *    transport in both directions, so the two sides hear each other.
 *
 * Voice travels over Wi-Fi Direct / UDP multicast only. There is NO
 * Bluetooth voice: BLE bandwidth is far too slow for real-time audio, so
 * Bluetooth Mesh voice relay is not implemented and is not claimed.
 *
 * Privacy: relayed packets are forwarded as opaque raw bytes. The payload
 * is never decrypted and the header is never rebuilt — only the TTL byte
 * is rewritten on a relayed copy ([Packet.withTtl]). Private-room audio
 * stays AES-256-GCM ciphertext end to end; only room members holding the
 * room key can decrypt it. (SHA-256 is a hash, not encryption: it is used
 * only inside PBKDF2 key derivation. Never describe it as encryption.)
 *
 * Echo guard — why a re-broadcast cannot echo forever:
 *   - Dedup: each node forwards a (senderId, seq) at most once per
 *     [SEEN_WINDOW_MS] window, so a packet already forwarded is dropped.
 *   - TTL: every forward decrements TTL; TTL 0 packets are dropped.
 *   - Own packets: a node never re-broadcasts its own packets on the
 *     segment they came from (they only cross to the other segment, so
 *     the far side hears us). Own packets arriving back are recognised
 *     by senderId and ignored by the session.
 *   - UDP multicast has no way to exclude one peer from a re-broadcast,
 *     so "never send back to the peer it came from" is enforced by the
 *     dedup cache at every node instead: the source peer already holds
 *     that (senderId, seq) and drops the copy. No echo loop is possible.
 *
 * Flooding cost (honest limit): every node in range re-broadcasts every
 * packet once, so one voice frame costs up to N transmissions for N nodes
 * in range. That is the standard flooding trade-off and is fine for small
 * groups (2–8 phones), but it is why the relay can be switched off and
 * why the hop limit is 3, not higher.
 */
class MeshRelay(
    private val lanTransport: UdpVoiceTransport,
    private val p2pTransport: UdpVoiceTransport,
    private val ownSenderHex: String
) {
    /** Which transport a forwarded packet goes out on. */
    enum class Segment { LAN, P2P }

    /** Counters for diagnostics and tests. */
    data class Stats(
        val relayed: Long,
        val duplicatesDropped: Long,
        val ttlExpired: Long,
        val legacyBridged: Long
    )

    /**
     * Multi-hop re-broadcast on the segment a packet arrived on.
     * Default on. When off, packets still cross segments when
     * [bridgeEnabled] is set — only the same-segment re-broadcast stops.
     */
    @Volatile
    var relayEnabled: Boolean = true

    /**
     * Cross-segment bridging (LAN <-> Wi-Fi Direct). Set by the app only
     * in Bridge mode; in plain LAN or Wi-Fi Direct mode this stays false
     * so packets are not needlessly duplicated onto the other socket.
     */
    @Volatile
    var bridgeEnabled: Boolean = true

    private val lock = Any()

    /** (senderId, seq) -> first-seen wall time; entries expire after [SEEN_WINDOW_MS]. */
    private val seen = LinkedHashMap<Pair<String, Long>, Long>()

    private var relayedCount = 0L
    private var duplicatesDroppedCount = 0L
    private var ttlExpiredCount = 0L
    private var legacyBridgedCount = 0L

    @Volatile
    private var started = false

    fun start() {
        if (started) return
        started = true
        lanTransport.onRawPacket = { bytes, _ -> onRaw(bytes, fromLan = true) }
        p2pTransport.onRawPacket = { bytes, _ -> onRaw(bytes, fromLan = false) }
    }

    fun stop() {
        started = false
        lanTransport.onRawPacket = null
        p2pTransport.onRawPacket = null
        synchronized(lock) { seen.clear() }
    }

    /** Current counters. Safe to call any time. */
    fun stats(): Stats = synchronized(lock) {
        Stats(relayedCount, duplicatesDroppedCount, ttlExpiredCount, legacyBridgedCount)
    }

    private fun onRaw(raw: ByteArray, fromLan: Boolean) {
        if (!started) return
        val actions = decide(raw, fromLan)
        for ((segment, bytes) in actions) {
            when (segment) {
                Segment.LAN -> lanTransport.send(bytes)
                Segment.P2P -> p2pTransport.send(bytes)
            }
        }
    }

    /**
     * Pure relay decision for one received packet: returns the
     * (target segment, bytes) pairs to send, possibly empty.
     *
     * Kept free of sockets so the relay logic is unit-testable on the JVM.
     * The (senderId, seq) dedup state lives here and is shared with [onRaw].
     */
    internal fun decide(raw: ByteArray, fromLan: Boolean): List<Pair<Segment, ByteArray>> {
        val parsed = Packet.parse(raw, raw.size) ?: return emptyList()
        val key = parsed.senderId to parsed.seq
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val iterator = seen.entries.iterator()
            while (iterator.hasNext()) {
                if (now - iterator.next().value > SEEN_WINDOW_MS) iterator.remove()
            }
            if (seen.containsKey(key)) {
                duplicatesDroppedCount++
                return emptyList()
            }
            seen[key] = now
            while (seen.size > MAX_SEEN_ENTRIES) {
                val eldest = seen.entries.iterator()
                if (eldest.hasNext()) {
                    eldest.next()
                    eldest.remove()
                } else {
                    break
                }
            }
        }

        val other = if (fromLan) Segment.P2P else Segment.LAN
        val same = if (fromLan) Segment.LAN else Segment.P2P

        if (parsed.senderId == ownSenderHex) {
            // Own packet: bridge it to the other segment so the far side
            // hears us, but never re-broadcast it on its own segment.
            return if (bridgeEnabled) listOf(other to raw) else emptyList()
        }

        val relayable = (parsed.flags and Packet.FLAG_RELAYABLE) != 0
        if (!relayable) {
            // Legacy v1.0.0 packet (no relay flag): bridge it byte-for-byte,
            // exactly the old WifiBridge behaviour. Never re-broadcast it.
            if (!bridgeEnabled) return emptyList()
            synchronized(lock) { legacyBridgedCount++ }
            return listOf(other to raw)
        }

        if (parsed.ttl <= 0) {
            synchronized(lock) { ttlExpiredCount++ }
            return emptyList()
        }

        val forwarded = Packet.withTtl(raw, parsed.ttl - 1)
        val actions = mutableListOf<Pair<Segment, ByteArray>>()
        if (bridgeEnabled) actions += other to forwarded
        if (relayEnabled) actions += same to forwarded
        if (actions.isNotEmpty()) {
            synchronized(lock) { relayedCount++ }
        }
        return actions
    }

    companion object {
        private const val SEEN_WINDOW_MS = 2_000L
        private const val MAX_SEEN_ENTRIES = 1024
    }
}
