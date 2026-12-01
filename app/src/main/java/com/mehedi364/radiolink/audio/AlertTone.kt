package com.mehedi364.radiolink.audio

import kotlin.math.PI
import kotlin.math.sin

/**
 * Generates the loud attention tone played when an SOS or ring alert
 * arrives from a peer. Three short 1000 Hz bursts, louder than the
 * roger beep, so a guard hears it even with the phone in a pocket.
 * Pure PCM16 synthesis — no audio files needed.
 */
object AlertTone {

    private const val TONE_HZ = 1000.0
    private const val BURST_MS = 150
    private const val GAP_MS = 100
    private const val BURSTS = 3
    private const val AMPLITUDE = 0.8

    /**
     * PCM16 mono bytes: [BURSTS] bursts of [TONE_HZ] with [GAP_MS]
     * silence between them, with a short fade on each burst edge so
     * there is no click.
     */
    fun toneBytes(sampleRate: Int = 16000): ByteArray {
        val burstSamples = sampleRate * BURST_MS / 1000
        val gapSamples = sampleRate * GAP_MS / 1000
        val totalSamples = burstSamples * BURSTS + gapSamples * (BURSTS - 1)
        val out = ByteArray(totalSamples * 2)
        var offset = 0
        repeat(BURSTS) { burst ->
            writeTone(out, offset * 2, burstSamples, sampleRate)
            offset += burstSamples
            if (burst < BURSTS - 1) offset += gapSamples // silence stays 0
        }
        return out
    }

    private fun writeTone(
        out: ByteArray,
        byteOffset: Int,
        samples: Int,
        sampleRate: Int
    ) {
        // 5 ms fade at each end of the burst.
        val fadeSamples = (sampleRate * 5 / 1000).coerceAtLeast(1)
        for (i in 0 until samples) {
            val phase = 2.0 * PI * TONE_HZ * i / sampleRate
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
