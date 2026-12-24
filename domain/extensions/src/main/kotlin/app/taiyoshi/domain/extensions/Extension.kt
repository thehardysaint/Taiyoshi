package app.taiyoshi.domain.extensions

/**
 * A catalog entry as published by a repository index. Pure data — the
 * identity of an extension is its Android package name, which must be
 * globally unique across the ecosystem.
 *
 * Optional metadata is present only where the repository format
 * provides it (v2 `index.json`/`index.pb` carry icon URLs, absolute
 * download URLs and the extension-library level; legacy
 * `index.min.json` does not). Absent fields are never invented.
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
    /** Short description when the repository provides one; usually null. */
    val description: String? = null,
    /** Absolute APK download URL when the repository provides one. */
    val apkUrl: String? = null,
    /** Icon image URL when the repository provides one. */
    val iconUrl: String? = null,
    /**
     * Extension library ("API") level declared by the repository, e.g.
     * `"1.6"`. This is the primary compatibility evidence; it is absent
     * in legacy `index.min.json` documents and must stay null there.
     */
    val extensionLib: String? = null,
    /** Ecosystem content-warning label when provided by the format. */
    val contentWarning: ContentWarning = ContentWarning.UNSPECIFIED,
    /** SHA-256 signing-key fingerprint of the publishing repository. */
    val signingKeyFingerprint: String? = null,
) {
    val id: ExtensionId get() = ExtensionId(packageName)
}

/**
 * Ecosystem content warning as published by v2 indexes (proto enum
 * `ContentWarning` / JSON `CONTENT_WARNING_*` labels).
 */
enum class ContentWarning {
    UNSPECIFIED,
    SAFE,
    MIXED,
    NSFW;

    companion object {
        /** Accepts both proto enum names and JSON `CONTENT_WARNING_*` labels. */
        fun fromLabel(raw: String?): ContentWarning = when (raw?.trim()?.uppercase()) {
            "CONTENT_WARNING_SAFE", "SAFE" -> SAFE
            "CONTENT_WARNING_MIXED", "MIXED" -> MIXED
            "CONTENT_WARNING_NSFW", "NSFW" -> NSFW
            else -> UNSPECIFIED
        }
    }
}

data class ExtensionSource(
    val id: Long,
    val name: String,
    val language: String,
    val baseUrl: String? = null,
    /** Alternate mirror base URLs declared by the repository. */
    val mirrors: List<String> = emptyList(),
    /** Repository-provided per-source message, if any. */
    val message: String? = null,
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

    /**
     * True when Android package-visibility filtering may be hiding
     * packages (API 30+ without QUERY_ALL_PACKAGES, which Taiyoshi
     * deliberately does not request). Lets the UI explain an empty
     * result instead of implying "no extensions installed".
     */
    fun isDiscoveryLimited(): Boolean = false
}
