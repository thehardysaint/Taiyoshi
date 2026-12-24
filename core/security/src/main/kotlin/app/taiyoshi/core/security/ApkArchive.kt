package app.taiyoshi.core.security

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Read-only view over an APK/ZIP archive used by the security engine.
 * Implemented with java.util.zip; kept as an interface so tests can
 * substitute in-memory archives.
 */
interface ApkArchive : AutoCloseable {
    /** Entry names, in archive order. */
    fun entries(): List<String>

    /** Full decompressed bytes of an entry, or null when absent. */
    fun readEntry(name: String): ByteArray?

    /** Streaming read of an entry, or null when absent. */
    fun openEntry(name: String): InputStream?

    fun entrySize(name: String): Long?

    override fun close()
}

class ZipApkArchive(private val file: File) : ApkArchive {
    private val zip: ZipFile = try {
        ZipFile(file)
    } catch (e: IOException) {
        throw ApkFormatException("Not a readable zip/APK: ${e.message}", e)
    }

    override fun entries(): List<String> =
        zip.entries().asSequence().map { it.name }.toList()

    override fun readEntry(name: String): ByteArray? {
        val entry = zip.getEntry(name) ?: return null
        zip.getInputStream(entry).use { input ->
            // Guard against zip-bombs: refuse entries over 64 MiB when
            // the caller asked for the whole entry at once.
            if (entry.size > MAX_SINGLE_ENTRY_BYTES) {
                throw ApkFormatException("Entry too large: $name (${entry.size} bytes)")
            }
            val buffer = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream(
                if (entry.size > 0) entry.size.toInt().coerceAtMost(1 shl 20) else 8192,
            )
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > MAX_SINGLE_ENTRY_BYTES) {
                    throw ApkFormatException("Entry too large: $name")
                }
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }

    override fun openEntry(name: String): InputStream? {
        val entry = zip.getEntry(name) ?: return null
        return zip.getInputStream(entry)
    }

    override fun entrySize(name: String): Long? = zip.getEntry(name)?.size

    override fun close() {
        zip.close()
    }

    companion object {
        const val MAX_SINGLE_ENTRY_BYTES = 64L * 1024 * 1024
    }
}

class ApkFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Convenience helpers shared by validators. */
object ApkEntries {
    const val MANIFEST = "AndroidManifest.xml"
    const val CLASSES_DEX = "classes.dex"
    const val META_INF = "META-INF/"

    fun isSignatureBlock(name: String): Boolean {
        if (!name.startsWith(META_INF, ignoreCase = true)) return false
        val ext = name.substringAfterLast('.', "").uppercase()
        return ext == "RSA" || ext == "DSA" || ext == "EC"
    }
}
