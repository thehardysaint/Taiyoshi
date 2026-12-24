package app.taiyoshi.core.security

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds synthetic APK files for security tests. The signing-certificate
 * block is a real PKCS#7 document generated once for this repository
 * (src/test/resources/taiyoshi-test-cert.p7b — a throwaway self-signed
 * test certificate, NOT a secret).
 */
object ApkTestFixtures {

    const val TEST_CERT_RESOURCE = "/taiyoshi-test-cert.p7b"

    fun loadTestCertificateBlock(): ByteArray =
        ApkTestFixtures::class.java.getResourceAsStream(TEST_CERT_RESOURCE)?.readBytes()
            ?: error("missing test certificate fixture $TEST_CERT_RESOURCE")

    fun buildApk(
        target: File,
        packageName: String,
        versionCode: Int = 100,
        versionName: String = "1.0.0",
        minSdk: Int = 21,
        includeSignature: Boolean = true,
        extraEntry: Pair<String, ByteArray>? = null,
    ): File {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            putNextEntry(zip, "AndroidManifest.xml", AxmlBuilder.buildManifest(
                packageName = packageName,
                versionCode = versionCode,
                versionName = versionName,
                minSdkVersion = minSdk,
                applicationLabel = "Test Extension",
            ))
            putNextEntry(zip, "classes.dex", ByteArray(64) { 0x64 })
            putNextEntry(zip, "resources.arsc", ByteArray(16) { 0x24 })
            if (includeSignature) {
                putNextEntry(zip, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n".toByteArray())
                putNextEntry(zip, "META-INF/CERT.SF", "Signature-Version: 1.0\n".toByteArray())
                putNextEntry(zip, "META-INF/CERT.RSA", loadTestCertificateBlock())
            }
            extraEntry?.let { (name, bytes) -> putNextEntry(zip, name, bytes) }
        }
        return target
    }

    /** Builds an arbitrary zip (for archive-sanity tests). */
    fun buildZip(target: File, entries: Map<String, ByteArray>): File {
        target.parentFile?.mkdirs()
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            for ((name, bytes) in entries) putNextEntry(zip, name, bytes)
        }
        return target
    }

    private fun putNextEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    fun tempDir(prefix: String): File =
        File(System.getProperty("java.io.tmpdir"), "taiyoshi-tests-$prefix-${System.nanoTime()}")
            .apply { mkdirs() }
}
