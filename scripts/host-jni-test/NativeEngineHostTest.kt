package app.taiyoshi.core.security

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Host-side proof that the Kotlin→Rust bridge is callable: the same
 * `NativeEngine` object the Android app uses is loaded into a plain JVM
 * against a host-built `libtaiyoshi-engine.so` and exercised end to end.
 *
 * Run via scripts/host-jni-test.sh (CI); skipped when cargo is absent.
 */
class NativeEngineHostTest {

    @Test
    fun nativeLibraryLoads() {
        assertTrue(
            "NativeEngine.available should be true — the host .so failed to load",
            NativeEngine.available,
        )
        assertTrue(
            "version should look like semver, got: ${NativeEngine.version}",
            Regex("""\d+\.\d+\.\d+""").matches(NativeEngine.version),
        )
    }

    @Test
    fun sha256RoundTripMatchesKotlinImplementation() {
        val file = File.createTempFile("taiyoshi-bridge", ".bin")
        try {
            file.writeBytes(ByteArray(3 * 1024 * 1024) { (it % 251).toByte() })
            val native = NativeEngine.sha256File(file.absolutePath)
            val kotlin = Hashing.sha256Hex(file)
            assertNotNull("native sha256 returned null", native)
            assertEquals(
                "native and Kotlin SHA-256 must agree",
                kotlin,
                native!!.lowercase(),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun sha256KnownVector() {
        val file = File.createTempFile("taiyoshi-abc", ".txt")
        try {
            file.writeText("abc")
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                NativeEngine.sha256File(file.absolutePath),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun archiveInspectionReportsStructure() {
        val zip = File.createTempFile("taiyoshi-inspect", ".apk")
        try {
            ZipOutputStream(zip.outputStream()).use { out ->
                out.putNextEntry(ZipEntry("AndroidManifest.xml"))
                out.write(ByteArray(64) { 1 })
                out.closeEntry()
                out.putNextEntry(ZipEntry("classes.dex"))
                out.write(ByteArray(128) { 2 })
                out.closeEntry()
                out.putNextEntry(ZipEntry("META-INF/CERT.RSA"))
                out.write(ByteArray(16) { 3 })
                out.closeEntry()
                out.putNextEntry(ZipEntry("../evil.txt"))
                out.write(byteArrayOf(4))
                out.closeEntry()
            }
            val json = NativeEngine.inspectArchive(zip.absolutePath)
            assertNotNull("inspectArchive returned null", json)
            assertTrue(json!!.contains("\"entryCount\":4"))
            assertTrue(json.contains("\"hasManifest\":true"))
            assertTrue(json.contains("\"hasClassesDex\":true"))
            assertTrue(json.contains("\"hasSignatureBlock\":true"))
            assertTrue(json.contains("\"suspiciousPaths\":1"))
        } finally {
            zip.delete()
        }
    }

    @Test
    fun errorPathsReturnNullInsteadOfThrowing() {
        assertNull(NativeEngine.sha256File("/nonexistent/taiyoshi/nope.bin"))
        assertNull(NativeEngine.inspectArchive("/nonexistent/taiyoshi/nope.zip"))
        val notZip = File.createTempFile("taiyoshi-notzip", ".bin")
        try {
            notZip.writeBytes("definitely not a zip".toByteArray())
            assertNull(NativeEngine.inspectArchive(notZip.absolutePath))
        } finally {
            notZip.delete()
        }
    }
}
