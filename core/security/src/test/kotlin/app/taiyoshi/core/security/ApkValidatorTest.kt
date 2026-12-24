package app.taiyoshi.core.security

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

class ApkValidatorTest {

    private val validator = ApkValidator()

    private val pkg = "eu.kanade.tachiyomi.extension.en.example"

    private val testCertFingerprint: String by lazy {
        val certs = CertificateFactory.getInstance("X.509")
            .generateCertificates(ApkTestFixtures.loadTestCertificateBlock().inputStream())
        val cert = certs.first() as X509Certificate
        CertificateFingerprint.of(cert).value
    }

    private fun apk(
        name: String,
        packageName: String = pkg,
        versionCode: Int = 100,
        includeSignature: Boolean = true,
        extra: Pair<String, ByteArray>? = null,
    ): File {
        val dir = ApkTestFixtures.tempDir("validator")
        return ApkTestFixtures.buildApk(
            target = File(dir, name),
            packageName = packageName,
            versionCode = versionCode,
            includeSignature = includeSignature,
            extraEntry = extra,
        )
    }

    @Test
    fun acceptsValidApk() {
        val file = apk("valid.apk")
        val result = validator.validate(
            file,
            ApkValidator.Expectation(expectedPackage = pkg, expectedVersionCode = 100),
        )
        val report = (result as TaiyoshiResult.Success).value
        assertEquals(pkg, report.packageName)
        assertEquals(100, report.versionCode)
        assertEquals("1.0.0", report.versionName)
        assertEquals(21, report.minSdkVersion)
        assertEquals(1, report.certificates.size)
        assertTrue(report.hasV1Signature)
        assertFalse(report.hasV2OrV3Signature)
        assertFalse(report.certificateWasKnown)
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun rejectsPackageIdentityMismatch() {
        val file = apk("wrong-pkg.apk", packageName = "eu.kanade.tachiyomi.extension.en.attacker")
        val result = validator.validate(file, ApkValidator.Expectation(expectedPackage = pkg))
        val failure = (result as TaiyoshiResult.Error).failure
        assertTrue(failure is TaiyoshiFailure.Security)
        assertTrue(failure.message.contains("identity mismatch"))
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun rejectsHashMismatch() {
        val file = apk("hash.apk")
        val result = validator.validate(
            file,
            ApkValidator.Expectation(
                expectedPackage = pkg,
                expectedSha256 = "0".repeat(64),
            ),
        )
        val failure = (result as TaiyoshiResult.Error).failure
        assertTrue(failure is TaiyoshiFailure.Security)
        assertTrue(failure.message.contains("hash mismatch"))
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun acceptsMatchingHash() {
        val file = apk("hash-ok.apk")
        val hash = Hashing.sha256Hex(file)
        val result = validator.validate(
            file,
            ApkValidator.Expectation(expectedPackage = pkg, expectedSha256 = hash),
        )
        assertTrue(result is TaiyoshiResult.Success)
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun rejectsUnknownCertificateWhenRequired() {
        val file = apk("cert-change.apk")
        val result = validator.validate(
            file,
            ApkValidator.Expectation(
                expectedPackage = pkg,
                knownFingerprints = setOf("ab".repeat(32)),
                requireKnownCertificate = true,
            ),
        )
        val failure = (result as TaiyoshiResult.Error).failure
        assertTrue(failure is TaiyoshiFailure.Security)
        assertTrue(failure.message.contains("certificate"))
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun acceptsKnownCertificate() {
        val file = apk("cert-ok.apk")
        val result = validator.validate(
            file,
            ApkValidator.Expectation(
                expectedPackage = pkg,
                knownFingerprints = setOf(testCertFingerprint),
                requireKnownCertificate = true,
            ),
        )
        val report = (result as TaiyoshiResult.Success).value
        assertTrue(report.certificateWasKnown)
        assertEquals(testCertFingerprint, report.certificates.first().value)
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun rejectsVersionCodeMismatch() {
        val file = apk("version.apk", versionCode = 5)
        val result = validator.validate(
            file,
            ApkValidator.Expectation(expectedPackage = pkg, expectedVersionCode = 999),
        )
        val failure = (result as TaiyoshiResult.Error).failure
        assertTrue(failure.message.contains("Version code mismatch"))
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun rejectsArchiveWithoutManifest() {
        val dir = ApkTestFixtures.tempDir("nomanifest")
        val file = ApkTestFixtures.buildZip(
            File(dir, "no-manifest.apk"),
            mapOf("classes.dex" to ByteArray(8)),
        )
        val result = validator.validate(file, ApkValidator.Expectation(expectedPackage = pkg))
        assertTrue(result is TaiyoshiResult.Error)
        dir.deleteRecursively()
    }

    @Test
    fun rejectsPathTraversalEntries() {
        val dir = ApkTestFixtures.tempDir("traversal")
        val file = ApkTestFixtures.buildZip(
            File(dir, "evil.apk"),
            mapOf(
                "AndroidManifest.xml" to AxmlBuilder.buildManifest(pkg),
                "../evil.txt" to ByteArray(4),
            ),
        )
        val result = validator.validate(file, ApkValidator.Expectation(expectedPackage = pkg))
        val failure = (result as TaiyoshiResult.Error).failure
        assertTrue(failure.message.contains("path-traversal"))
        dir.deleteRecursively()
    }

    @Test
    fun rejectsMissingFile() {
        val result = validator.validate(
            File("/nonexistent/nowhere.apk"),
            ApkValidator.Expectation(expectedPackage = pkg),
        )
        assertTrue(result is TaiyoshiResult.Error)
    }

    @Test
    fun certificateFingerprintParseRoundtrip() {
        val fp = CertificateFingerprint.parse(testCertFingerprint)!!
        val formatted = fp.formatted()
        assertTrue(formatted.contains(":"))
        val parsed = CertificateFingerprint.parse(formatted)
        assertNotNull(parsed)
        assertEquals(fp.value, parsed!!.value)
        assertEquals(null, CertificateFingerprint.parse("not-a-fingerprint!!"))
    }
}
