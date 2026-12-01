package com.mehedi364.radiolink.audio

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import java.nio.ByteBuffer

/**
 * Opus encode/decode through the device's hardware/software MediaCodec
 * ("audio/opus", 16 kHz mono, 20 kbps). One frame = 20 ms = 320 samples
 * = 640 bytes of PCM16.
 *
 * Opus streams carry a standard identification header (OpusHead) that the
 * decoder needs before any audio packet. Because encoder and decoder live
 * on different phones in this app, the decoder is configured with a
 * locally-constructed standard OpusHead (48 kHz internal rate, 1 channel)
 * plus a minimal OpusTags block — no header exchange over the network.
 *
 * If either the encoder or the decoder fails to initialise on a device,
 * [available] is false and callers fall back to raw PCM. Never crashes.
 */
class OpusCodec {

    @Volatile
    var available: Boolean = false
        private set

    private val encodeLock = Any()
    private val decodeLock = Any()

    private var encoder: MediaCodec? = null
    private var decoder: MediaCodec? = null

    init {
        try {
            val enc = MediaCodec.createEncoderByType(MIME_OPUS)
            val encFormat = MediaFormat.createAudioFormat(MIME_OPUS, SAMPLE_RATE, CHANNELS)
            encFormat.setInteger(MediaFormat.KEY_BIT_RATE, BITRATE_BPS)
            encFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAME_BYTES)
            enc.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()

            val dec = MediaCodec.createDecoderByType(MIME_OPUS)
            val decFormat = MediaFormat.createAudioFormat(MIME_OPUS, SAMPLE_RATE, CHANNELS)
            decFormat.setByteBuffer("csd-0", ByteBuffer.wrap(opusHead()))
            decFormat.setByteBuffer("csd-1", ByteBuffer.wrap(opusTags()))
            dec.configure(decFormat, null, null, 0)
            dec.start()

            encoder = enc
            decoder = dec
            available = true
        } catch (e: Exception) {
            Log.w(TAG, "Opus codec unavailable on this device, PCM fallback will be used", e)
            releaseQuietly(encoder)
            releaseQuietly(decoder)
            encoder = null
            decoder = null
            available = false
        }
    }

    /**
     * Encodes exactly one 20 ms PCM16 frame (640 bytes). Returns the Opus
     * packet, or null when the codec is unavailable, the input is not one
     * frame, or encoding produced no output. Returns null (never throws)
     * on any codec error; the caller then falls back to raw PCM for that
     * frame and marks the codec unavailable if the failure repeats.
     */
    fun encode(pcm: ByteArray): ByteArray? {
        if (!available || pcm.size != FRAME_BYTES) return null
        val codec = encoder ?: return null
        synchronized(encodeLock) {
            return try {
                val inputIndex = codec.dequeueInputBuffer(BUFFER_TIMEOUT_US)
                if (inputIndex < 0) return null
                val inputBuffer = codec.getInputBuffer(inputIndex) ?: return null
                inputBuffer.clear()
                inputBuffer.put(pcm)
                codec.queueInputBuffer(
                    inputIndex, 0, pcm.size, presentationTimeUs(), 0
                )
                drainOutput(codec, skipCodecConfig = true)
            } catch (e: Exception) {
                Log.w(TAG, "Opus encode failed", e)
                null
            }
        }
    }

    /** Decodes one Opus packet back to PCM16 (usually 640 bytes). Null on any failure. */
    fun decode(opus: ByteArray): ByteArray? {
        if (!available || opus.isEmpty()) return null
        val codec = decoder ?: return null
        synchronized(decodeLock) {
            return try {
                val inputIndex = codec.dequeueInputBuffer(BUFFER_TIMEOUT_US)
                if (inputIndex < 0) return null
                val inputBuffer = codec.getInputBuffer(inputIndex) ?: return null
                inputBuffer.clear()
                inputBuffer.put(opus)
                codec.queueInputBuffer(
                    inputIndex, 0, opus.size, presentationTimeUs(), 0
                )
                drainOutput(codec, skipCodecConfig = false)
            } catch (e: Exception) {
                Log.w(TAG, "Opus decode failed", e)
                null
            }
        }
    }

    fun release() {
        available = false
        synchronized(encodeLock) {
            releaseQuietly(encoder)
            encoder = null
        }
        synchronized(decodeLock) {
            releaseQuietly(decoder)
            decoder = null
        }
    }

    private fun drainOutput(codec: MediaCodec, skipCodecConfig: Boolean): ByteArray? {
        val info = MediaCodec.BufferInfo()
        val collected = mutableListOf<Byte>()
        // A single input frame normally yields at most one output buffer;
        // loop briefly to collect any split output, then stop.
        repeat(MAX_DRAIN_LOOPS) {
            val outIndex = codec.dequeueOutputBuffer(info, BUFFER_TIMEOUT_US)
            if (outIndex < 0) return@repeat
            try {
                if (info.size > 0) {
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (!skipCodecConfig || !isConfig) {
                        val buffer = codec.getOutputBuffer(outIndex)
                        if (buffer != null) {
                            val chunk = ByteArray(info.size)
                            buffer.position(info.offset)
                            buffer.get(chunk)
                            collected.addAll(chunk.asList())
                        }
                    }
                }
            } finally {
                codec.releaseOutputBuffer(outIndex, false)
            }
            if (info.size > 0) return@repeat
        }
        return if (collected.isEmpty()) null else collected.toByteArray()
    }

    private fun presentationTimeUs(): Long = System.nanoTime() / 1000L

    private fun releaseQuietly(codec: MediaCodec?) {
        try {
            codec?.stop()
        } catch (_: Exception) {
        }
        try {
            codec?.release()
        } catch (_: Exception) {
        }
    }

    /**
     * Standard 19-byte Opus identification header ("OpusHead"): version 1,
     * 1 channel, pre-skip 0, 48000 Hz input sample rate (the Opus stream
     * rate — Opus always operates at 48 kHz internally), output gain 0,
     * channel mapping family 0.
     */
    private fun opusHead(): ByteArray {
        val head = ByteArray(19)
        "OpusHead".toByteArray(Charsets.US_ASCII).copyInto(head, 0)
        head[8] = 1 // version
        head[9] = 1 // channel count
        // bytes 10-11: pre-skip (0)
        // bytes 12-15: input sample rate, little-endian 48000
        head[12] = (48000 and 0xFF).toByte()
        head[13] = ((48000 shr 8) and 0xFF).toByte()
        head[14] = ((48000 shr 16) and 0xFF).toByte()
        head[15] = ((48000 shr 24) and 0xFF).toByte()
        // bytes 16-17: output gain (0); byte 18: mapping family (0)
        return head
    }

    /** Minimal 16-byte OpusTags block: "OpusTags" + empty vendor + 0 comments. */
    private fun opusTags(): ByteArray {
        val tags = ByteArray(16)
        "OpusTags".toByteArray(Charsets.US_ASCII).copyInto(tags, 0)
        return tags
    }

    companion object {
        private const val TAG = "OpusCodec"
        private const val MIME_OPUS = "audio/opus"
        private const val SAMPLE_RATE = 16000
        private const val CHANNELS = 1
        private const val BITRATE_BPS = 20000
        private const val FRAME_BYTES = 640 // 20 ms @ 16 kHz mono PCM16
        private const val BUFFER_TIMEOUT_US = 10_000L
        private const val MAX_DRAIN_LOOPS = 4
    }
}
