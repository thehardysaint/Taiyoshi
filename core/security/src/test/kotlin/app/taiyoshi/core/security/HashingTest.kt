package app.taiyoshi.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HashingTest {

    @Test
    fun sha256KnownVector() {
        // NIST vector for "abc"
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Hashing.sha256Hex("abc"),
        )
    }

    @Test
    fun fileHashMatchesByteArrayHash() {
        val dir = ApkTestFixtures.tempDir("hash")
        try {
            val file = File(dir, "payload.bin")
            val payload = ByteArray(200_000) { (it % 251).toByte() }
            file.writeBytes(payload)
            assertEquals(Hashing.sha256Hex(payload), Hashing.sha256Hex(file))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun streamHashMatches() {
        val bytes = "stream me".toByteArray()
        assertEquals(
            Hashing.sha256Hex(bytes),
            Hashing.sha256Hex(bytes.inputStream()),
        )
    }

    @Test
    fun constantTimeEquals() {
        val a = Hashing.sha256Hex("x")
        val b = Hashing.sha256Hex("x")
        val c = Hashing.sha256Hex("y")
        assertTrue(Hashing.constantTimeEquals(a, b))
        assertFalse(Hashing.constantTimeEquals(a, c))
        assertFalse(Hashing.constantTimeEquals(a, a.dropLast(1)))
    }

    @Test
    fun hexEncodingIsLowercase() {
        val hex = Hashing.sha256Hex(ByteArray(0))
        assertEquals(64, hex.length)
        assertTrue(hex.all { it in "0123456789abcdef" })
    }
}
