package com.mehedi364.radiolink.audio

import kotlin.math.PI
import kotlin.math.sin

/**
 * Generates the classic two-tone "roger beep" played locally when the user
 * releases PTT. Pure PCM16 synthesis — no audio files needed.
 */
object RogerBeep {

    private const val FIRST_TONE_HZ = 880.0
    private const val SECOND_TONE_HZ = 1320.0
    private const val FIRST_TONE_MS = 80
    private const val SECOND_TONE_MS = 120
    private const val AMPLITUDE = 0.5

    /**
     * PCM16 mono bytes: 880 Hz for 80 ms, then 1320 Hz for 120 ms, with a
     * short fade-in/fade-out on each tone so there is no click.
     */
    fun toneBytes(sampleRate: Int = 16000): ByteArray {
        val firstSamples = sampleRate * FIRST_TONE_MS / 1000
        val secondSamples = sampleRate * SECOND_TONE_MS / 1000
        val totalSamples = firstSamples + secondSamples
        val out = ByteArray(totalSamples * 2)
        writeTone(out, 0, firstSamples, FIRST_TONE_HZ, sampleRate)
        writeTone(out, firstSamples * 2, secondSamples, SECOND_TONE_HZ, sampleRate)
        return out
    }

    private fun writeTone(
        out: ByteArray,
        byteOffset: Int,
        samples: Int,
        freqHz: Double,
        sampleRate: Int
    ) {
        // 5 ms fade at each end of the tone.
        val fadeSamples = (sampleRate * 5 / 1000).coerceAtLeast(1)
        for (i in 0 until samples) {
            val phase = 2.0 * PI * freqHz * i / sampleRate
            var gain = AMPLITUDE
            if (i < fadeSamples) gain *= i.toDouble() / fadeSamples
            val remaining = samples - i
            if (remaining < fadeSamples) gain *= remaining.toDouble() / fadeSamples
            val value = (sin(phase) * gain * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            val pos = byteOffset + i * 2
            out[pos] = (value and 0xFF).toByte()
            out[pos + 1] = ((value shr 8) and 0xFF).toByte()
        }
    }
}
