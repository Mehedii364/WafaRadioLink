package com.mehedi364.radiolink.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomManagerTest {

    private val rooms = RoomManager()

    @Test
    fun generatedCodeIsFourDigitsWithNonZeroFirst() {
        repeat(200) {
            val code = rooms.generateRoomCode()
            assertEquals(4, code.length)
            assertTrue(code.all { it.isDigit() })
            assertNotEquals('0', code[0])
        }
    }

    @Test
    fun roomIdForCodePrefixesRoom() {
        assertEquals("room-1234", rooms.roomIdForCode("1234"))
        assertEquals("room-0007", rooms.roomIdForCode("0007"))
    }

    @Test
    fun roomChannelIsAlwaysInRange() {
        // Every possible 4-digit code maps to a channel 1..16.
        for (code in listOf("0000", "0001", "0015", "0016", "0017", "1234", "9999", "1000")) {
            val channel = rooms.roomChannel(code)
            assertTrue("channel $channel for code $code", channel in 1..16)
        }
        // Spot-check the whole range deterministically.
        for (n in 0..9999 step 37) {
            val code = "%04d".format(n)
            assertTrue(rooms.roomChannel(code) in 1..16)
        }
    }

    @Test
    fun roomChannelIsDeterministic() {
        assertEquals(rooms.roomChannel("1234"), rooms.roomChannel("1234"))
        assertEquals(rooms.roomChannel("0007"), rooms.roomChannel("0007"))
    }

    @Test
    fun roomChannelCoversMoreThanOneChannel() {
        // The mapping must not collapse every code onto one channel,
        // or auto channel sync would be pointless.
        val channels = (1000..1999).map { rooms.roomChannel("%04d".format(it)) }.toSet()
        assertTrue("expected several distinct channels, got $channels", channels.size > 4)
    }

    @Test
    fun roomChannelFormula() {
        // 1234 % 16 = 2, so channel 3. 1000 % 16 = 8, so channel 9.
        assertEquals(3, rooms.roomChannel("1234"))
        assertEquals(9, rooms.roomChannel("1000"))
        assertEquals(1, rooms.roomChannel("0016"))
        assertEquals(16, rooms.roomChannel("0015"))
    }

    @Test
    fun roomChannelIgnoresNonNumericInput() {
        assertEquals(1, rooms.roomChannel(""))
        assertEquals(1, rooms.roomChannel("abcd"))
    }

    @Test
    fun shareTextContainsTheCode() {
        val text = rooms.shareText("4821")
        assertTrue(text.contains("4821"))
        assertTrue(text.contains("RadioLink"))
    }
}
