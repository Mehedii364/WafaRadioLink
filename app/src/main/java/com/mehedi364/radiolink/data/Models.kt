package com.mehedi364.radiolink.data

/** Public channels CH 01..16. Defined once here so every module — the
 *  channel list, room sync, and tests — agrees on the count. */
const val PUBLIC_CHANNEL_COUNT = 16

enum class RadioMode { ONLINE, OFFLINE_LAN, OFFLINE_P2P, OFFLINE_BRIDGE }

/**
 * How the user talks.
 * - PTT: classic walkie-talkie — hold the button (or hands-free toggle) to
 *   transmit; otherwise only listening.
 * - INTERCOM: full-duplex 2-way — capture and playback run continuously,
 *   like a phone call. No PTT press needed. Works best with echo
 *   cancellation enabled (see AudioEngine).
 */
enum class TalkMode { PTT, INTERCOM }

data class Peer(
    val id: String,
    val name: String,
    val lastSeenAt: Long = 0L,
    /**
     * Relay hops from us to this peer (offline mesh only): 0 = heard
     * directly, 1..3 = heard via that many relays. Online peers always
     * report 0. v1.0.0 ("legacy") peers also report 0 — v1 packets carry
     * no hop information.
     */
    val hops: Int = 0
)

data class ChannelInfo(val number: Int, val locked: Boolean = false, val activePeers: Int = 0)

sealed interface TalkState {
    data object Idle : TalkState
    data object Talking : TalkState
    data class Listening(val speakerName: String) : TalkState
}
