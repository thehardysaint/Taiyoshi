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
        // GET_CONFIGURATIONS|GET_META_DATA exposes `uses-feature
        // tachiyomi.extension` (reqFeatures) — the ecosystem's official
        // extension marker — with a package-name heuristic as fallback.
        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_CONFIGURATIONS or PackageManager.GET_META_DATA
        val packages = packageManager.getInstalledPackages(flags)
        return packages.mapNotNull { info ->
            val byFeature = info.reqFeatures?.any { it.name == EXTENSION_FEATURE } == true
            if (!byFeature && !ExtensionPackageConventions.isExtensionPackage(info.packageName)) {
                return@mapNotNull null
            }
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
        val seen = HashSet<String>()
        return ReaderFork.entries
            .flatMap { fork -> fork.applicationIds }
            .distinct()
            .mapNotNull { pkg ->
                if (!seen.add(pkg)) return@mapNotNull null
                val info = try {
                    packageManager.getPackageInfo(pkg, 0)
                } catch (_: PackageManager.NameNotFoundException) {
                    null
                } ?: return@mapNotNull null
                val fork = ReaderFork.fromApplicationId(pkg)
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

    /**
     * On API 30+ Taiyoshi declares only targeted `<queries>` entries
     * (known reader packages) and deliberately does NOT request
     * QUERY_ALL_PACKAGES, so extension packages installed by readers
     * are usually invisible to `getInstalledPackages`. The UI must
     * explain this instead of implying "nothing installed".
     */
    override fun isDiscoveryLimited(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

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
        /** Ecosystem uses-feature marker declared by every extension APK. */
        const val EXTENSION_FEATURE = "tachiyomi.extension"

        /** Exposed for tests: formats a raw certificate SHA-256. */
        fun fingerprintOf(certificateBytes: ByteArray): String =
            CertificateFingerprint(CertificateFingerprint.SHA_256, Hashing.sha256Hex(certificateBytes)).value
    }
}
