package com.mehedi364.radiolink.online

import com.mehedi364.radiolink.data.PUBLIC_CHANNEL_COUNT
import com.mehedi364.radiolink.net.Crypto
import java.security.SecureRandom
import javax.crypto.SecretKey

/** Private-room codes and keys. A room code is exactly 4 digits. */
class RoomManager {

    private val random = SecureRandom()

    /** Generates a random 4-digit code; the first digit is never '0'. */
    fun generateRoomCode(): String {
        val first = random.nextInt(9) + 1
        val rest = random.nextInt(1000)
        return "$first%03d".format(rest)
    }

    /** Room id for a code, e.g. "room-1234". */
    fun roomIdForCode(code: String): String = "room-$code"

    /**
     * The public channel a room syncs to, so every member who joins the
     * same code lands on the same channel automatically (auto channel
     * sync). Deterministic: the same code always maps to the same channel
     * 1..16. Pure function — no device state involved.
     */
    fun roomChannel(code: String): Int {
        val numeric = code.toIntOrNull() ?: 0
        return (numeric % PUBLIC_CHANNEL_COUNT) + 1
    }

    /**
     * The text shared when inviting friends to a room (WhatsApp,
     * Messenger, or any share target). The room code is the only thing a
     * friend needs to join.
     */
    fun shareText(code: String): String =
        "WAFA RadioLink private room code: $code — join me on WAFA RadioLink!"

    /** Derives the room's AES key from its code and salt. */
    fun keyForCode(code: String, salt: ByteArray): SecretKey =
        Crypto.deriveKey(code, salt)
}
