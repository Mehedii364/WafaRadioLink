package com.mehedi364.radiolink.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log

/**
 * The voice audio engine: 16 kHz mono 16-bit PCM capture and playback.
 *
 * - Capture: AudioRecord (VOICE_COMMUNICATION) on a dedicated thread,
 *   delivering exact 20 ms frames (640 bytes) to the callback. Software
 *   mic gain is applied to the samples before delivery.
 * - Playback: a single streaming AudioTrack (voice communication usage).
 *   Speaker/earpiece routing goes through [AudioRouter] (AudioManager
 *   MODE_IN_COMMUNICATION + speakerphone toggle).
 * - Acoustic echo cancellation + noise suppression are enabled when the
 *   device supports them; their absence is not an error.
 * - Audio focus is requested while capturing or playing and abandoned
 *   when idle. Every public method is failure-safe: init failures return
 *   false or no-op instead of throwing.
 */
class AudioEngine(private val context: Context) {

    private val audioRouter = AudioRouter(context)

    private val audioManager: AudioManager? by lazy {
        try {
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Software mic gain applied to captured samples. Range 0.5..3.0,
     * default 1.0. Values outside the range are clamped.
     */
    @Volatile
    var micGain: Float = 1.0f
        set(value) {
            field = value.coerceIn(MIN_GAIN, MAX_GAIN)
        }

    /**
     * Hardware echo cancellation / noise suppression. Both default to on
     * and are only created when the device reports them as available
     * ([AcousticEchoCanceler.isAvailable] /
     * [NoiseSuppressor.isAvailable]); turning them off here simply skips
     * creation. Read at capture start, so a Settings change takes effect
     * on the next transmission. Intercom (full-duplex) mode works best
     * with echo cancellation on.
     */
    @Volatile
    var echoCancellationEnabled: Boolean = true

    @Volatile
    var noiseSuppressionEnabled: Boolean = true

    @Volatile
    private var capturing = false
    private var captureThread: Thread? = null
    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    private val playbackLock = Any()
    private var audioTrack: AudioTrack? = null

    private var focusRequest: AudioFocusRequest? = null

    /**
     * Starts microphone capture. Each delivered frame is exactly 640 bytes
     * (20 ms @ 16 kHz mono PCM16). Returns false when capture cannot start
     * (e.g. permission missing or the mic is busy) — the caller then
     * reports "not talking" instead of crashing.
     */
    fun startCapture(onFrame: (pcm16: ByteArray) -> Unit): Boolean {
        if (capturing) return true
        val minBuffer = try {
            AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord buffer size query failed", e)
            return false
        }
        if (minBuffer <= 0) {
            Log.w(TAG, "AudioRecord not supported on this device")
            return false
        }
        val record = try {
            AudioRecord(
                android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                (minBuffer * 2).coerceAtLeast(FRAME_BYTES * 4)
            )
        } catch (e: Exception) {
            Log.w(TAG, "AudioRecord creation failed (permission? mic busy?)", e)
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Log.w(TAG, "AudioRecord failed to initialise")
            try {
                record.release()
            } catch (_: Exception) {
            }
            return false
        }
        try {
            if (echoCancellationEnabled && AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(record.audioSessionId)
                    ?.also { it.enabled = true }
            }
        } catch (e: Exception) {
            Log.i(TAG, "AcousticEchoCanceler unavailable", e)
        }
        try {
            if (noiseSuppressionEnabled && NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(record.audioSessionId)
                    ?.also { it.enabled = true }
            }
        } catch (e: Exception) {
            Log.i(TAG, "NoiseSuppressor unavailable", e)
        }
        audioRecord = record
        requestFocus()
        capturing = true
        captureThread = Thread({
            android.os.Process.setThreadPriority(
                android.os.Process.THREAD_PRIORITY_URGENT_AUDIO
            )
            val frame = ByteArray(FRAME_BYTES)
            try {
                record.startRecording()
            } catch (e: Exception) {
                Log.w(TAG, "startRecording failed", e)
                capturing = false
                return@Thread
            }
            while (capturing) {
                val read = try {
                    record.read(frame, 0, FRAME_BYTES)
                } catch (e: Exception) {
                    Log.w(TAG, "AudioRecord.read failed", e)
                    break
                }
                if (read == FRAME_BYTES) {
                    applyGain(frame)
                    try {
                        onFrame(frame.copyOf())
                    } catch (e: Exception) {
                        Log.w(TAG, "Capture callback failed", e)
                    }
                } else if (read < 0) {
                    Log.w(TAG, "AudioRecord.read error: $read")
                    break
                }
                // Short reads (< 640 bytes) are dropped; the next loop
                // iteration reads a fresh full frame.
            }
        }, "radiolink-capture")
        captureThread?.start()
        return true
    }

    fun stopCapture() {
        if (!capturing && captureThread == null) return
        capturing = false
        try {
            captureThread?.join(CAPTURE_JOIN_TIMEOUT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        captureThread = null
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            echoCanceler?.release()
        } catch (_: Exception) {
        }
        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {
        }
        echoCanceler = null
        noiseSuppressor = null
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
        if (audioTrack == null) abandonFocus()
    }

    /** Creates and starts the playback track (idempotent). */
    fun startPlayback() {
        synchronized(playbackLock) {
            if (audioTrack != null) return
            val minBuffer = try {
                AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
            } catch (e: Exception) {
                Log.w(TAG, "AudioTrack buffer size query failed", e)
                return
            }
            if (minBuffer <= 0) {
                Log.w(TAG, "AudioTrack not supported on this device")
                return
            }
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(
                        (minBuffer * 2).coerceAtLeast(FRAME_BYTES * 8)
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) {
                Log.w(TAG, "AudioTrack creation failed", e)
                return
            }
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                Log.w(TAG, "AudioTrack failed to initialise")
                try {
                    track.release()
                } catch (_: Exception) {
                }
                return
            }
            audioTrack = track
            requestFocus()
            try {
                track.play()
            } catch (e: Exception) {
                Log.w(TAG, "AudioTrack.play failed", e)
            }
        }
    }

    fun stopPlayback() {
        synchronized(playbackLock) {
            val track = audioTrack ?: return
            audioTrack = null
            try {
                track.stop()
            } catch (_: Exception) {
            }
            try {
                track.flush()
            } catch (_: Exception) {
            }
            try {
                track.release()
            } catch (_: Exception) {
            }
        }
        if (!capturing) abandonFocus()
    }

    /** Writes PCM16 bytes to the playback track. No-op if playback is stopped. */
    fun playPcm(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val track = synchronized(playbackLock) { audioTrack } ?: return
        try {
            var offset = 0
            while (offset < pcm.size) {
                val written = track.write(pcm, offset, pcm.size - offset)
                if (written <= 0) break
                offset += written
            }
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack.write failed", e)
        }
    }

    /** true = loudspeaker, false = earpiece. */
    fun setSpeakerMode(on: Boolean) {
        audioRouter.setSpeaker(on)
    }

    /** Plays the two-tone roger beep through the playback track. */
    fun playRogerBeep() {
        if (synchronized(playbackLock) { audioTrack } == null) {
            startPlayback()
        }
        playPcm(RogerBeep.toneBytes(SAMPLE_RATE))
    }

    /**
     * Plays the loud SOS/ring alert tone through the playback track.
     * Starts playback first if it is not running, so an alert is heard
     * even when no voice is playing.
     */
    fun playAlertTone() {
        if (synchronized(playbackLock) { audioTrack } == null) {
            startPlayback()
        }
        playPcm(AlertTone.toneBytes(SAMPLE_RATE))
    }

    fun release() {
        stopCapture()
        stopPlayback()
        abandonFocus()
    }

    /** Applies [micGain] to 16-bit little-endian samples in place, with saturation. */
    private fun applyGain(frame: ByteArray) {
        val gain = micGain
        if (gain == 1.0f) return
        var i = 0
        while (i + 1 < frame.size) {
            var sample = (frame[i].toInt() and 0xFF) or (frame[i + 1].toInt() shl 8)
            sample = (sample * gain).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            frame[i] = (sample and 0xFF).toByte()
            frame[i + 1] = ((sample shr 8) and 0xFF).toByte()
            i += 2
        }
    }

    private fun requestFocus() {
        val manager = audioManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest != null) return
            try {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                manager.requestAudioFocus(request)
                focusRequest = request
            } catch (e: Exception) {
                Log.i(TAG, "Audio focus request failed", e)
            }
        }
    }

    private fun abandonFocus() {
        val manager = audioManager ?: return
        val request = focusRequest ?: return
        focusRequest = null
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                manager.abandonAudioFocusRequest(request)
            }
        } catch (e: Exception) {
            Log.i(TAG, "Audio focus abandon failed", e)
        }
    }

    companion object {
        private const val TAG = "AudioEngine"
        const val SAMPLE_RATE = 16000
        private const val FRAME_BYTES = 640 // 20 ms @ 16 kHz mono PCM16
        private const val MIN_GAIN = 0.5f
        private const val MAX_GAIN = 3.0f
        private const val CAPTURE_JOIN_TIMEOUT_MS = 500L
    }
}
