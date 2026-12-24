package app.taiyoshi.core.security

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * Streaming hashing helpers. Kotlin/JDK MessageDigest is used on purpose:
 * it is allocation-light, hardware-accelerated on Android, and needs no
 * native code (per project policy: no Rust where Kotlin is equally good).
 */
object Hashing {
    const val SHA_256 = "SHA-256"

    fun sha256Hex(input: ByteArray): String = digest(input).toHex()

    fun sha256Hex(input: String): String = sha256Hex(input.toByteArray(Charsets.UTF_8))

    /** Streams the file in 64 KiB chunks; safe for multi-hundred-MB APKs. */
    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance(SHA_256)
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHex()
    }

    fun sha256Hex(input: InputStream): String {
        val digest = MessageDigest.getInstance(SHA_256)
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().toHex()
    }

    /**
     * Timing-attack-safe comparison of two hex digests.
     */
    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].code xor b[i].code)
        return diff == 0
    }

    private fun digest(input: ByteArray): ByteArray =
        MessageDigest.getInstance(SHA_256).digest(input)
}

fun ByteArray.toHex(): String {
    val out = CharArray(size * 2)
    val digits = "0123456789abcdef"
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        out[i * 2] = digits[v ushr 4]
        out[i * 2 + 1] = digits[v and 0x0F]
    }
    return String(out)
}
