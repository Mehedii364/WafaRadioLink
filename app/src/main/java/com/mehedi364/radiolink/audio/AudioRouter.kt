package com.mehedi364.radiolink.audio

import android.content.Context
import android.media.AudioManager

/**
 * Routes voice audio between the loudspeaker and the earpiece using
 * AudioManager in MODE_IN_COMMUNICATION. Never throws: every call is
 * guarded because audio routing varies by manufacturer.
 */
class AudioRouter(private val context: Context) {

    private val audioManager: AudioManager? by lazy {
        try {
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        } catch (_: Exception) {
            null
        }
    }

    fun setSpeaker(on: Boolean) {
        val manager = audioManager ?: return
        try {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
            manager.isSpeakerphoneOn = on
        } catch (_: Exception) {
            // Routing failure is non-fatal; audio still plays somewhere.
        }
    }

    fun isSpeakerOn(): Boolean {
        return try {
            audioManager?.isSpeakerphoneOn ?: true
        } catch (_: Exception) {
            true
        }
    }
}
