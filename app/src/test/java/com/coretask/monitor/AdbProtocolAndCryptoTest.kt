package com.coretask.monitor

import com.coretask.monitor.adb.AdbConnection
import com.coretask.monitor.adb.BoringSpake2Alice
import com.coretask.monitor.adb.Ed25519
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class AdbProtocolAndCryptoTest {

    @Test
    fun adbPacket_roundTripWriteAndRead() {
        val payload = "shell:id\u0000".toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        AdbConnection.writePacket(out, AdbConnection.CMD_OPEN, 7, 0, payload)

        val pkt = AdbConnection.readPacket(ByteArrayInputStream(out.toByteArray()))
        assertEquals(AdbConnection.CMD_OPEN, pkt.command)
        assertEquals(7, pkt.arg0)
        assertEquals(0, pkt.arg1)
        assertArrayEquals(payload, pkt.payload)
    }

    @Test
    fun adbPacket_corruptedMagicThrowsIOException() {
        val out = ByteArrayOutputStream()
        AdbConnection.writePacket(out, AdbConnection.CMD_OKAY, 1, 2, ByteArray(0))
        val bytes = out.toByteArray()
        // Magic-Feld (Bytes 20..23) gezielt verfälschen
        bytes[20] = (bytes[20].toInt() xor 0xFF).toByte()

        assertThrows(IOException::class.java) {
            AdbConnection.readPacket(ByteArrayInputStream(bytes))
        }
    }

    @Test
    fun ed25519_encodeDecodeRoundTrip_forGenerators() {
        listOf(Ed25519.B, Ed25519.M, Ed25519.N).forEach { pt ->
            val encoded = Ed25519.encodePoint(pt)
            assertEquals(32, encoded.size)
            val decoded = Ed25519.decodePoint(encoded)
            assertArrayEquals(encoded, Ed25519.encodePoint(decoded))
        }
    }

    @Test
    fun spake2Alice_generatesValid32ByteEd25519Point() {
        val alice = BoringSpake2Alice(
            "adb pair client".toByteArray(Charsets.UTF_8),
            "adb pair server".toByteArray(Charsets.UTF_8)
        )
        val msg = alice.generateMessage("123456".toByteArray(Charsets.UTF_8))
        assertEquals(32, msg.size)
        // Punkt muss gültig auf Ed25519 liegen
        val decoded = Ed25519.decodePoint(msg)
        assertArrayEquals(msg, Ed25519.encodePoint(decoded))
    }
}
