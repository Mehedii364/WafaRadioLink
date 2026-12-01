package com.mehedi364.radiolink.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertToneTest {

    @Test
    fun toneLengthMatchesBurstsAndGapsAt16kHz() {
        // 3 bursts x 150 ms + 2 gaps x 100 ms = 650 ms = 10400 samples.
        val bytes = AlertTone.toneBytes(16000)
        assertEquals(10400 * 2, bytes.size)
    }

    @Test
    fun toneLengthScalesWithSampleRate() {
        val bytes = AlertTone.toneBytes(8000)
        assertEquals(5200 * 2, bytes.size)
    }

    @Test
    fun toneIsNotSilent() {
        val bytes = AlertTone.toneBytes(16000)
        var maxAbs = 0
        var i = 0
        while (i + 1 < bytes.size) {
            var sample = (bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)
            if (sample > Short.MAX_VALUE) sample -= 65536
            val abs = kotlin.math.abs(sample)
            if (abs > maxAbs) maxAbs = abs
            i += 2
        }
        // 0.8 amplitude sine: peak should be close to 0.8 * 32767.
        assertTrue("peak $maxAbs too quiet", maxAbs > 20000)
        assertTrue("peak $maxAbs clips", maxAbs <= Short.MAX_VALUE)
    }

    @Test
    fun gapsBetweenBurstsAreSilent() {
        // Burst 1 occupies samples 0..2399, gap 2400..3999 must be zero.
        val bytes = AlertTone.toneBytes(16000)
        for (sample in 2400 until 4000) {
            assertEquals(0.toByte(), bytes[sample * 2])
            assertEquals(0.toByte(), bytes[sample * 2 + 1])
        }
    }

    @Test
    fun toneIsDeterministic() {
        val first = AlertTone.toneBytes(16000)
        val second = AlertTone.toneBytes(16000)
        assertEquals(first.size, second.size)
        for (i in first.indices) assertEquals(first[i], second[i])
    }
}
