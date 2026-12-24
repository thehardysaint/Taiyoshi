package app.taiyoshi.core.security

import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * Signing-certificate identity. Two APKs are only allowed to replace one
 * another when their certificate fingerprints match — this is the primary
 * guard against silent publisher identity changes.
 */
data class CertificateFingerprint(val algorithm: String, val value: String) {
    /** Colon-separated lowercase form, e.g. `ab:cd:ef:...`. */
    fun formatted(): String =
        value.chunked(2).joinToString(":")

    companion object {
        const val SHA_256 = "SHA-256"

        fun of(certificate: X509Certificate, algorithm: String = SHA_256): CertificateFingerprint {
            val digest = MessageDigest.getInstance(algorithm)
            return CertificateFingerprint(algorithm, digest.digest(certificate.encoded).toHex())
        }

        fun parse(raw: String, algorithm: String = SHA_256): CertificateFingerprint? {
            val normalized = raw.trim().replace(":", "").lowercase()
            if (normalized.length !in 32..128 || !normalized.all { it in "0123456789abcdef" }) {
                return null
            }
            return CertificateFingerprint(algorithm, normalized)
        }
    }
}

/**
 * Extracts X.509 certificates from APK v1 (JAR) signature blocks under
 * META-INF (extensions RSA, DSA, EC) using the JDK's PKCS#7 parser.
 *
 * v2/v3-only APKs have no META-INF block; callers must fall back to the
 * installed [android.content.pm.PackageInfo] signatures, which the
 * platform resolves for any signature scheme. That fallback lives in the
 * Android data layer, keeping this class pure JVM and unit-testable.
 */
object ApkCertificateReader {
    private val BLOCK_EXTENSIONS = setOf("RSA", "DSA", "EC")
    private val certificateFactory = CertificateFactory.getInstance("X.509")

    fun readV1Certificates(archive: ApkArchive): List<CertificateFingerprint> {
        val fingerprints = linkedSetOf<CertificateFingerprint>()
        for (entry in archive.entries()) {
            if (!entry.startsWith("META-INF/", ignoreCase = true)) continue
            val ext = entry.substringAfterLast('.', "").uppercase()
            if (ext !in BLOCK_EXTENSIONS) continue
            val bytes = archive.readEntry(entry) ?: continue
            val certs = certificateFactory.generateCertificates(bytes.inputStream())
            for (cert in certs) {
                if (cert is X509Certificate) fingerprints += CertificateFingerprint.of(cert)
            }
        }
        return fingerprints.toList()
    }
}
