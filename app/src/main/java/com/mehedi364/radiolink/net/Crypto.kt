package com.mehedi364.radiolink.net

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Private-room voice encryption: AES-256-GCM with a PBKDF2-HMAC-SHA256
 * derived key. The room code (4 digits) plus a random salt derive the key;
 * the salt is shared out-of-band with the room code by the room creator.
 */
object Crypto {
    private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val PBKDF2_ITERATIONS = 10_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_LENGTH_BYTES = 16
    private const val GCM_IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val CIPHER_ALGORITHM = "AES/GCM/NoPadding"

    private val secureRandom = SecureRandom()

    /** Derives a 256-bit AES key from a room code and salt (PBKDF2-HMAC-SHA256). */
    fun deriveKey(roomCode: String, salt: ByteArray): SecretKey {
        val spec = PBEKeySpec(roomCode.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        val factory = SecretKeyFactory.getInstance(PBKDF2_ALGORITHM)
        val derived = factory.generateSecret(spec)
        return SecretKeySpec(derived.encoded, "AES")
    }

    /** Generates 16 random salt bytes. */
    fun generateSalt(): ByteArray {
        val salt = ByteArray(SALT_LENGTH_BYTES)
        secureRandom.nextBytes(salt)
        return salt
    }

    /**
     * Encrypts with AES-256-GCM. Returns IV (12 bytes) || ciphertext+tag.
     * A fresh random IV is generated for every call.
     */
    fun encrypt(key: SecretKey, plaintext: ByteArray): ByteArray {
        val iv = ByteArray(GCM_IV_LENGTH_BYTES)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance(CIPHER_ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)
        return iv + ciphertext
    }

    /**
     * Decrypts data produced by [encrypt]. Returns null on any failure
     * (bad key, tampered data, malformed input). Never throws.
     */
    fun decrypt(key: SecretKey, data: ByteArray): ByteArray? {
        // Minimum length: 12-byte IV + 16-byte GCM tag (empty plaintext).
        if (data.size < GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BITS / 8) return null
        return try {
            val iv = data.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val ciphertext = data.copyOfRange(GCM_IV_LENGTH_BYTES, data.size)
            val cipher = Cipher.getInstance(CIPHER_ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            cipher.doFinal(ciphertext)
        } catch (e: Exception) {
            null
        }
    }
}
