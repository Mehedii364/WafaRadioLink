package com.mehedi364.radiolink.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CryptoTest {

    @Test
    fun encryptDecryptRoundTrip() {
        val salt = Crypto.generateSalt()
        val key = Crypto.deriveKey("1234", salt)
        val plaintext = "hello radiolink".toByteArray(Charsets.UTF_8)
        val encrypted = Crypto.encrypt(key, plaintext)
        val decrypted = Crypto.decrypt(key, encrypted)
        assertArrayEquals(plaintext, decrypted)
    }

    @Test
    fun deriveKeyIsDeterministicForSameCodeAndSalt() {
        val salt = Crypto.generateSalt()
        val keyA = Crypto.deriveKey("1234", salt)
        val keyB = Crypto.deriveKey("1234", salt)
        assertArrayEquals(keyA.encoded, keyB.encoded)
    }

    @Test
    fun differentSaltProducesDifferentKey() {
        val keyA = Crypto.deriveKey("1234", Crypto.generateSalt())
        val keyB = Crypto.deriveKey("1234", Crypto.generateSalt())
        assert(!keyA.encoded.contentEquals(keyB.encoded))
    }

    @Test
    fun wrongKeyDecryptFails() {
        val salt = Crypto.generateSalt()
        val key = Crypto.deriveKey("1234", salt)
        val wrongKey = Crypto.deriveKey("9999", salt)
        val encrypted = Crypto.encrypt(key, "secret".toByteArray(Charsets.UTF_8))
        assertNull(Crypto.decrypt(wrongKey, encrypted))
    }

    @Test
    fun tamperedCiphertextDecryptFails() {
        val key = Crypto.deriveKey("1234", Crypto.generateSalt())
        val encrypted = Crypto.encrypt(key, "secret".toByteArray(Charsets.UTF_8))
        encrypted[encrypted.size - 1] = (encrypted[encrypted.size - 1].toInt() xor 0x01).toByte()
        assertNull(Crypto.decrypt(key, encrypted))
    }

    @Test
    fun saltIs16Bytes() {
        assertEquals(16, Crypto.generateSalt().size)
    }

    @Test
    fun encryptionIsRandomized() {
        val key = Crypto.deriveKey("1234", Crypto.generateSalt())
        val plaintext = "same".toByteArray(Charsets.UTF_8)
        val first = Crypto.encrypt(key, plaintext)
        val second = Crypto.encrypt(key, plaintext)
        assert(!first.contentEquals(second))
    }

    @Test
    fun keyIs256BitAes() {
        val key = Crypto.deriveKey("1234", Crypto.generateSalt())
        assertEquals(32, key.encoded.size)
        assertEquals("AES", key.algorithm)
    }
}
