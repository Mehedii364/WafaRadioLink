package com.mehedi364.radiolink.online

import com.mehedi364.radiolink.data.ChannelInfo
import com.mehedi364.radiolink.data.PUBLIC_CHANNEL_COUNT

/**
 * Public channels CH 01..16. Lock state is in-memory here; persistence
 * is AppState's job.
 */
class ChannelRepository(private val signaling: FirebaseSignaling) {

    companion object {
        const val CHANNEL_COUNT = PUBLIC_CHANNEL_COUNT
    }

    private val lockedChannels = mutableSetOf<Int>()

    /** Returns CH 01..16 with their current lock state. */
    fun channels(): List<ChannelInfo> {
        return (1..CHANNEL_COUNT).map { number ->
            ChannelInfo(number = number, locked = lockedChannels.contains(number))
        }
    }

    /**
     * One-shot online scan: checks /rooms/chNN/peers for each channel and
     * reports whether it currently has any peers. Calls [onResult] once
     * per channel. When Firebase is not configured every channel reports
     * inactive.
     */
    fun scanOnline(onResult: (channel: Int, active: Boolean) -> Unit) {
        for (number in 1..CHANNEL_COUNT) {
            val roomId = "ch%02d".format(number)
            signaling.checkRoomHasPeers(roomId) { hasPeers ->
                onResult(number, hasPeers)
            }
        }
    }

    fun setLocked(channel: Int, locked: Boolean) {
        if (channel !in 1..CHANNEL_COUNT) return
        if (locked) lockedChannels.add(channel) else lockedChannels.remove(channel)
    }

    fun isLocked(channel: Int): Boolean = lockedChannels.contains(channel)
}
