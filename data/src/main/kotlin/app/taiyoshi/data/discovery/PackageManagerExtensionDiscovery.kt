package app.taiyoshi.data.discovery

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import app.taiyoshi.core.security.CertificateFingerprint
import app.taiyoshi.core.security.Hashing
import app.taiyoshi.core.security.toHex
import app.taiyoshi.domain.compatibility.ReaderFork
import app.taiyoshi.domain.extensions.ExtensionPackageConventions
import app.taiyoshi.domain.extensions.InstalledExtension
import app.taiyoshi.domain.extensions.InstalledExtensionDiscovery
import app.taiyoshi.domain.extensions.InstalledReaderApp

/**
 * PackageManager-backed discovery of installed extensions and reader
 * applications. Runs on the caller's dispatcher; queries are cheap
 * enough for on-demand use (VMs wrap it in withContext(io)).
 */
class PackageManagerExtensionDiscovery(
    private val context: Context,
) : InstalledExtensionDiscovery {

    private val packageManager: PackageManager get() = context.packageManager

    override fun discoverInstalledExtensions(): List<InstalledExtension> {
        val packages = packageManager.getInstalledPackages(0)
        return packages.mapNotNull { info ->
            if (!ExtensionPackageConventions.isExtensionPackage(info.packageName)) return@mapNotNull null
            val label = try {
                info.applicationInfo?.let { packageManager.getApplicationLabel(it).toString() }
                    ?: info.packageName
            } catch (_: Exception) {
                info.packageName
            }
            InstalledExtension(
                packageName = info.packageName,
                versionName = info.versionName ?: "",
                versionCode = versionCodeOf(info),
                label = label,
                signingFingerprints = signingFingerprints(info),
                enabled = info.applicationInfo?.enabled ?: true,
                looksLikeExtension = true,
            )
        }.sortedBy { it.label.lowercase() }
    }

    override fun discoverReaderApps(): List<InstalledReaderApp> {
        return ReaderFork.entries
            .filter { it.applicationId.isNotEmpty() }
            .mapNotNull { fork ->
                val info = try {
                    packageManager.getPackageInfo(fork.applicationId, 0)
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                } ?: return@mapNotNull null
                val label = try {
                    info.applicationInfo?.let { packageManager.getApplicationLabel(it).toString() }
                        ?: fork.displayName
                } catch (_: Exception) {
                    fork.displayName
                }
                InstalledReaderApp(
                    packageName = info.packageName,
                    label = label,
                    versionName = info.versionName ?: "",
                    versionCode = versionCodeOf(info),
                )
            }
    }

    private fun versionCodeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun signingFingerprints(info: PackageInfo): List<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptyList()
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.apkContentsSigners
            }
        } else {
            @Suppress("DEPRECATION")
            info.signatures ?: emptyArray()
        }
        return signatures
            .map { signature -> Hashing.sha256Hex(signature.toByteArray()) }
            .distinct()
    }

    companion object {
        /** Exposed for tests: formats a raw certificate SHA-256. */
        fun fingerprintOf(certificateBytes: ByteArray): String =
            CertificateFingerprint(CertificateFingerprint.SHA_256, Hashing.sha256Hex(certificateBytes)).value
    }
}
