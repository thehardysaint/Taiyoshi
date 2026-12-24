package app.taiyoshi.domain.compatibility

import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.ExtensionPackageConventions
import app.taiyoshi.domain.extensions.InstalledExtension
import app.taiyoshi.domain.extensions.InstalledReaderApp

/**
 * Extension API level derived from an extension's version prefix
 * (e.g. `1.4.207` → major 1, minor 4 → ordinal 104). Ordinals allow
 * simple range checks while remaining human-readable in logs.
 */
data class ExtensionApiLevel(val major: Int, val minor: Int) : Comparable<ExtensionApiLevel> {
    val ordinal: Int get() = major * 100 + minor

    override fun compareTo(other: ExtensionApiLevel): Int = ordinal.compareTo(other.ordinal)

    override fun toString(): String = "$major.$minor"

    companion object {
        /** Best-effort extraction from a version name; null when unclear. */
        fun fromVersionName(versionName: String): ExtensionApiLevel? {
            val parts = versionName.trim().split(".")
            if (parts.size < 2) return null
            val major = parts[0].toIntOrNull() ?: return null
            val minor = parts[1].takeWhile { it.isDigit() }.toIntOrNull() ?: return null
            return ExtensionApiLevel(major, minor)
        }
    }
}

enum class CompatibilityVerdict {
    COMPATIBLE,
    INCOMPATIBLE,
    UNKNOWN,
}

enum class CompatibilityReason {
    READER_NOT_DETECTED,
    NAMESPACE_SUPPORTED,
    NAMESPACE_UNSUPPORTED,
    API_LEVEL_SUPPORTED,
    API_LEVEL_OUT_OF_RANGE,
    API_LEVEL_UNDETERMINED,
    FORK_ANNOUNCED_GENERIC_SUPPORT,
}

/** Everything an adapter may consider when judging one extension. */
data class CompatibilityContext(
    /** Reader app instance for the adapter's fork, if installed. */
    val installedReader: InstalledReaderApp? = null,
    /** All reader apps detected on the device. */
    val detectedReaders: List<InstalledReaderApp> = emptyList(),
    /** The extension as installed locally, when present. */
    val installed: InstalledExtension? = null,
)

data class CompatibilityAssessment(
    val fork: ReaderFork,
    val extensionPackage: String,
    val verdict: CompatibilityVerdict,
    val reasons: List<CompatibilityReason>,
    val extensionApiLevel: ExtensionApiLevel? = null,
    val detail: String = "",
) {
    val isCompatible: Boolean get() = verdict == CompatibilityVerdict.COMPATIBLE
}

/**
 * Ecosystem adapter — one implementation per reader fork. Adapters own
 * namespace policy and extension-API ranges for their fork; they never
 * perform I/O and are trivially unit-testable.
 *
 * Ranges below encode *current assumptions*; each must be confirmed on
 * real devices (docs/compatibility.md tracks verification status).
 */
interface CompatibilityAdapter {
    val fork: ReaderFork

    /** Extension package namespaces this fork is known to load. */
    fun supportedNamespaces(): Set<String>

    /** Highest extension API ordinal this fork can load. */
    fun maxSupportedApi(): ExtensionApiLevel

    /** Lowest extension API ordinal this fork can load. */
    fun minSupportedApi(): ExtensionApiLevel = ExtensionApiLevel(1, 0)

    fun supportsNamespace(namespace: String): Boolean =
        namespace in supportedNamespaces() ||
            // Generic readers are assumed to follow the canonical namespace.
            (fork == ReaderFork.GENERIC && namespace == ExtensionPackageConventions.CANONICAL_PREFIX)

    fun assess(extension: AvailableExtension, context: CompatibilityContext): CompatibilityAssessment {
        val namespace = ExtensionPackageConventions.parse(extension.packageName)?.namespace
        val api = ExtensionApiLevel.fromVersionName(extension.versionName)

        val reasons = mutableListOf<CompatibilityReason>()
        if (context.installedReader == null) {
            reasons += CompatibilityReason.READER_NOT_DETECTED
        }

        if (namespace == null || !supportsNamespace(namespace)) {
            reasons += CompatibilityReason.NAMESPACE_UNSUPPORTED
            return CompatibilityAssessment(
                fork = fork,
                extensionPackage = extension.packageName,
                verdict = CompatibilityVerdict.INCOMPATIBLE,
                reasons = reasons,
                extensionApiLevel = api,
                detail = "Namespace not loaded by ${displayName()}",
            )
        }
        reasons += CompatibilityReason.NAMESPACE_SUPPORTED

        if (api == null) {
            reasons += CompatibilityReason.API_LEVEL_UNDETERMINED
            return CompatibilityAssessment(
                fork = fork,
                extensionPackage = extension.packageName,
                verdict = CompatibilityVerdict.UNKNOWN,
                reasons = reasons,
                extensionApiLevel = null,
                detail = "Cannot determine extension API level from '${extension.versionName}'",
            )
        }

        val supported = api.ordinal in minSupportedApi().ordinal..maxSupportedApi().ordinal
        if (!supported) {
            reasons += CompatibilityReason.API_LEVEL_OUT_OF_RANGE
            return CompatibilityAssessment(
                fork = fork,
                extensionPackage = extension.packageName,
                verdict = CompatibilityVerdict.INCOMPATIBLE,
                reasons = reasons,
                extensionApiLevel = api,
                detail = "API $api outside supported range " +
                    "${minSupportedApi()}..${maxSupportedApi()} for ${displayName()}",
            )
        }
        reasons += CompatibilityReason.API_LEVEL_SUPPORTED

        val verdict = if (context.installedReader != null) {
            CompatibilityVerdict.COMPATIBLE
        } else {
            CompatibilityVerdict.UNKNOWN
        }
        if (verdict == CompatibilityVerdict.UNKNOWN) {
            reasons += CompatibilityReason.FORK_ANNOUNCED_GENERIC_SUPPORT
        }
        return CompatibilityAssessment(
            fork = fork,
            extensionPackage = extension.packageName,
            verdict = verdict,
            reasons = reasons,
            extensionApiLevel = api,
            detail = if (verdict == CompatibilityVerdict.COMPATIBLE) {
                "Supported by ${displayName()}"
            } else {
                "${displayName()} not installed; judged from adapter rules only"
            },
        )
    }

    fun displayName(): String = fork.displayName
}
