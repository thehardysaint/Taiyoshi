package app.taiyoshi.core.security

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import java.io.File
import java.io.RandomAccessFile

/**
 * Identity and integrity checks for an extension APK *before* Android's
 * installation flow is invoked. Everything here treats the file as
 * hostile input.
 *
 * Checks performed:
 *  1. Archive sanity — required entries present, no path traversal.
 *  2. Binary manifest readable → package name + version extracted.
 *  3. Package identity matches the expected extension package.
 *  4. Signing certificate fingerprints match the previously known
 *     identity (or are recorded as new — never silently swapped).
 *  5. Optional SHA-256 matches the hash announced by the repository.
 *
 * v2/v3-only APKs (no META-INF signature block) cannot have their signer
 * identity verified from file bytes alone without an APK Signature
 * Scheme parser; such files are rejected at file level and must instead
 * be verified through the platform's PackageInfo after staging. This
 * limitation is documented in docs/security.md.
 */
class ApkValidator {

    data class Expectation(
        val expectedPackage: String,
        val expectedVersionCode: Long? = null,
        val expectedSha256: String? = null,
        /** Certificates observed from the currently installed build. */
        val knownFingerprints: Set<String> = emptySet(),
        /** When true, a certificate not in [knownFingerprints] fails. */
        val requireKnownCertificate: Boolean = knownFingerprints.isNotEmpty(),
    )

    data class Report(
        val packageName: String,
        val versionCode: Int?,
        val versionName: String?,
        val minSdkVersion: Int?,
        val sha256: String,
        val certificates: List<CertificateFingerprint>,
        val certificateWasKnown: Boolean,
        val hasV1Signature: Boolean,
        val hasV2OrV3Signature: Boolean,
    )

    fun validate(file: File, expectation: Expectation): TaiyoshiResult<Report> {
        if (!file.isFile || file.length() == 0L) {
            return TaiyoshiResult.failure(TaiyoshiFailure.Validation("APK file missing or empty"))
        }

        val sha256 = Hashing.sha256Hex(file)
        expectation.expectedSha256?.let { expected ->
            if (!Hashing.constantTimeEquals(expected.lowercase(), sha256)) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Security(
                        "APK hash mismatch — the downloaded file differs from the index",
                        expectation.expectedPackage,
                    ),
                )
            }
        }

        val archive = try {
            ZipApkArchive(file)
        } catch (e: ApkFormatException) {
            return TaiyoshiResult.failure(TaiyoshiFailure.Validation(e.message ?: "Invalid archive"))
        }

        archive.use {
            // 1. Archive sanity
            val entries = archive.entries()
            if (entries.isEmpty()) return failure("Archive has no entries")
            if (entries.any { it.contains("..") || it.startsWith("/") }) {
                return failure("Archive contains path-traversal entries")
            }
            if (ApkEntries.MANIFEST !in entries) {
                return failure("Archive has no AndroidManifest.xml")
            }

            // 2. Manifest decode
            val manifestBytes = try {
                archive.readEntry(ApkEntries.MANIFEST)
            } catch (e: ApkFormatException) {
                return failure(e.message ?: "Unreadable manifest")
            } ?: return failure("Unreadable manifest")

            val document = try {
                AxmlParser.parse(manifestBytes)
            } catch (e: AxmlParseException) {
                return failure("Malformed binary manifest: ${e.message}")
            }
            val pkg = document.packageName ?: return failure("Manifest declares no package")
            if (pkg != expectation.expectedPackage) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Security(
                        "Package identity mismatch: expected ${expectation.expectedPackage}, found $pkg",
                        pkg,
                    ),
                )
            }

            val versionCode = document.versionCode
            expectation.expectedVersionCode?.let { expected ->
                if (versionCode != null && versionCode.toLong() != expected) {
                    return TaiyoshiResult.failure(
                        TaiyoshiFailure.Validation(
                            "Version code mismatch: index says $expected, APK says $versionCode",
                            pkg,
                        ),
                    )
                }
            }

            // 3. Certificates (v1 blocks; platform fallback happens in data layer)
            val certificates = try {
                ApkCertificateReader.readV1Certificates(archive)
            } catch (e: Exception) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Security("Cannot read signing certificates: ${e.message}", pkg),
                )
            }

            val hasV1 = certificates.isNotEmpty() || entries.any { ApkEntries.isSignatureBlock(it) }
            if (!hasV1) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Security(
                        "APK has no v1 signature block; file-level identity verification unavailable",
                        pkg,
                    ),
                )
            }

            val fingerprints = certificates.map { it.value }.toSet()
            val known = expectation.knownFingerprints.map { it.lowercase() }.toSet()
            val certificateWasKnown = known.isNotEmpty() && fingerprints.any { it in known }
            if (expectation.requireKnownCertificate && !certificateWasKnown) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Security(
                        "Signing certificate changed or is unknown for $pkg",
                        pkg,
                    ),
                )
            }

            return TaiyoshiResult.success(
                Report(
                    packageName = pkg,
                    versionCode = versionCode,
                    versionName = document.versionName,
                    minSdkVersion = document.minSdkVersion,
                    sha256 = sha256,
                    certificates = certificates,
                    certificateWasKnown = certificateWasKnown,
                    hasV1Signature = hasV1,
                    hasV2OrV3Signature = detectV2OrV3Signature(file),
                ),
            )
        }
    }

    private fun failure(message: String): TaiyoshiResult<Nothing> =
        TaiyoshiResult.failure(TaiyoshiFailure.Validation(message))

    companion object {
        /** 16-byte magic at the end of an APK Signing Block (v2/v3). */
        private val V2_V3_MAGIC = "AP Sig Block 42".toByteArray(Charsets.US_ASCII)

        /**
         * Detects an APK Signing Block (v2/v3) by locating the EOCD and
         * checking for the signing-block magic immediately before the
         * central directory. Returns false for plain zip files.
         */
        fun detectV2OrV3Signature(file: File): Boolean {
            if (file.length() < 32) return false
            RandomAccessFile(file, "r").use { r ->
                val length = r.length()
                val maxComment = 0xFFFFL
                val scanStart = (length - 22 - maxComment).coerceAtLeast(0)
                val tailSize = (length - scanStart).toInt()
                val tail = ByteArray(tailSize)
                r.seek(scanStart)
                r.readFully(tail)
                for (i in tail.size - 22 downTo 0) {
                    if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4B.toByte() &&
                        tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()
                    ) {
                        val cdOffset = (tail[i + 16].toInt() and 0xFF) or
                            ((tail[i + 17].toInt() and 0xFF) shl 8) or
                            ((tail[i + 18].toInt() and 0xFF) shl 16) or
                            ((tail[i + 19].toInt() and 0xFF) shl 24)
                        if (cdOffset < V2_V3_MAGIC.size || cdOffset > length) return false
                        r.seek((cdOffset - V2_V3_MAGIC.size).toLong())
                        val magic = ByteArray(V2_V3_MAGIC.size)
                        r.readFully(magic)
                        return magic.contentEquals(V2_V3_MAGIC)
                    }
                }
                return false
            }
        }
    }
}
