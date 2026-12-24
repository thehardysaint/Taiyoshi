package app.taiyoshi.domain.extensions

/**
 * A catalog entry as published by a repository index. Pure data — the
 * identity of an extension is its Android package name, which must be
 * globally unique across the ecosystem.
 */
data class AvailableExtension(
    val packageName: String,
    val name: String,
    val language: String,
    val versionName: String,
    val versionCode: Long,
    val apkName: String,
    val repositoryId: String,
    val nsfw: Boolean = false,
    val sources: List<ExtensionSource> = emptyList(),
) {
    val id: ExtensionId get() = ExtensionId(packageName)
}

data class ExtensionSource(
    val id: Long,
    val name: String,
    val language: String,
    val baseUrl: String? = null,
)

/** Stable identity of an extension across repositories and versions. */
@JvmInline
value class ExtensionId(val packageName: String) {
    override fun toString(): String = packageName
}

/**
 * An extension observed on this device, discovered through
 * [InstalledExtensionDiscovery] (PackageManager-backed in the data layer).
 */
data class InstalledExtension(
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val label: String,
    /** SHA-256 signing-certificate fingerprints, lowercase hex. */
    val signingFingerprints: List<String>,
    val enabled: Boolean = true,
    /** Whether the package matches a known extension namespace at all. */
    val looksLikeExtension: Boolean = true,
) {
    val id: ExtensionId get() = ExtensionId(packageName)
}

/**
 * A reader application (Tachiyomi, Mihon, forks) detected on the device.
 */
data class InstalledReaderApp(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
)

/**
 * Discovery port. The Android implementation queries PackageManager;
 * tests use in-memory fakes. Kept free of Android types so the domain
 * module stays pure JVM.
 */
interface InstalledExtensionDiscovery {
    fun discoverInstalledExtensions(): List<InstalledExtension>
    fun discoverReaderApps(): List<InstalledReaderApp>
}
