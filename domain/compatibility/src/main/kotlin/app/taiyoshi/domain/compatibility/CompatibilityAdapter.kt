package app.taiyoshi.domain.compatibility

import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.ExtensionPackageConventions
import app.taiyoshi.domain.extensions.InstalledExtension
import app.taiyoshi.domain.extensions.InstalledReaderApp

/**
 * Extension library ("API") level, e.g. `1.6` as published in the
 * `extensionLib` field of v2 repository indexes. Null whenever the
 * repository format does not carry the field (legacy `index.min.json`)
 * — absence of evidence is never treated as compatibility.
 */
data class ExtensionApiLevel(val major: Int, val minor: Int) : Comparable<ExtensionApiLevel> {
    val ordinal: Int get() = major * 100 + minor

    override fun compareTo(other: ExtensionApiLevel): Int = ordinal.compareTo(other.ordinal)

    override fun toString(): String = "$major.$minor"

    companion object {
        /** Parses an `extensionLib` value ("1.6"); null when malformed. */
        fun fromLibString(lib: String?): ExtensionApiLevel? {
            val parts = lib?.trim()?.split(".") ?: return null
            if (parts.size != 2) return null
            val major = parts[0].toIntOrNull() ?: return null
            val minor = parts[1].toIntOrNull() ?: return null
            return ExtensionApiLevel(major, minor)
        }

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

/**
 * Outcome of a compatibility evaluation.
 *
 *  - COMPATIBLE   — all required evidence supports loading.
 *  - PARTIAL      — some evidence supports it (e.g. namespace fits and
 *                   the reader is identified) but a required dimension
 *                   (usually the extension API level) is unverified.
 *  - INCOMPATIBLE — evidence of a concrete conflict (namespace the
 *                   reader does not load, or API level outside its set).
 *  - UNKNOWN      — insufficient or contradictory evidence; stays
 *                   UNKNOWN and is never upgraded to compatible.
 *  - UNSUPPORTED  — the package belongs to an ecosystem this reader
 *                   family does not support at all.
 */
enum class CompatibilityVerdict {
    COMPATIBLE,
    PARTIAL,
    INCOMPATIBLE,
    UNKNOWN,
    UNSUPPORTED,
}

/** How much the verdict should be trusted, given the evidence behind it. */
enum class Confidence { HIGH, MEDIUM, LOW }

/** Machine-readable evidence entries attached to every verdict. */
enum class EvidenceCode {
    READER_DETECTED,
    READER_NOT_DETECTED,
    NAMESPACE_SUPPORTED,
    NAMESPACE_UNSUPPORTED,
    NAMESPACE_UNPARSEABLE,
    FOREIGN_NAMESPACE,
    LIB_SUPPORTED,
    LIB_UNSUPPORTED,
    LIB_MISSING,
    LIB_BAND_UNVERIFIED,
    READER_RULES_CITED,
    EXTENSION_INSTALLED,
}

data class Evidence(val code: EvidenceCode, val detail: String)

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
    val confidence: Confidence,
    val evidence: List<Evidence>,
    val extensionApiLevel: ExtensionApiLevel? = null,
    val detail: String = "",
) {
    val isCompatible: Boolean get() = verdict == CompatibilityVerdict.COMPATIBLE

    fun evidenceText(): String = evidence.joinToString("; ") { "${it.code}: ${it.detail}" }
}

/**
 * Ecosystem adapter — one implementation per reader fork. Adapters own
 * namespace policy and the *evidenced* set of extension-library
 * versions their fork loads; they never perform I/O.
 *
 * `supportedLibVersions() == null` means "not verified for this fork"
 * — assessments against it stay at PARTIAL/UNKNOWN confidence instead
 * of guessing. Evidence sources are cited in [evidenceCitation] and in
 * docs/compatibility.md.
 */
interface CompatibilityAdapter {
    val fork: ReaderFork

    /** Extension package namespaces this fork is known to load. */
    fun supportedNamespaces(): Set<String>

    /**
     * Extension-library levels this fork loads, exactly as its
     * `SUPPORTED_LIB_VERSIONS` declares them. Null when no source
     * evidence is available for the fork.
     */
    fun supportedLibLevels(): Set<ExtensionApiLevel>?

    /** Repository/file citation for [supportedLibVersions], if any. */
    fun evidenceCitation(): String? = null

    fun supportsNamespace(namespace: String): Boolean =
        namespace in supportedNamespaces() ||
            // Generic readers are assumed to follow the canonical namespace.
            (fork == ReaderFork.GENERIC && namespace == ExtensionPackageConventions.CANONICAL_PREFIX)

    fun assess(extension: AvailableExtension, context: CompatibilityContext): CompatibilityAssessment {
        val evidence = mutableListOf<Evidence>()
        val api = ExtensionApiLevel.fromLibString(extension.extensionLib)
        val namespace = ExtensionPackageConventions.parse(extension.packageName)?.namespace

        if (context.installedReader != null) {
            evidence += Evidence(EvidenceCode.READER_DETECTED, "${displayName()} ${context.installedReader.versionName}")
        } else {
            evidence += Evidence(EvidenceCode.READER_NOT_DETECTED, "${displayName()} not installed")
        }
        context.installed?.let {
            evidence += Evidence(EvidenceCode.EXTENSION_INSTALLED, "installed on device as ${it.versionName}")
        }

        // 1. Namespace identity.
        if (namespace == null) {
            evidence += Evidence(EvidenceCode.NAMESPACE_UNPARSEABLE, extension.packageName)
            return assessment(
                extension, CompatibilityVerdict.UNKNOWN, Confidence.LOW, evidence, api,
                "Package name does not identify an extension namespace",
            )
        }
        if (namespace !in ExtensionPackageConventions.KNOWN_NAMESPACES) {
            evidence += Evidence(
                EvidenceCode.FOREIGN_NAMESPACE,
                "'$namespace' is not a known ecosystem namespace",
            )
            return assessment(
                extension, CompatibilityVerdict.UNSUPPORTED, Confidence.MEDIUM, evidence, api,
                "Package namespace '$namespace' is outside the supported ecosystem",
            )
        }
        if (!supportsNamespace(namespace)) {
            evidence += Evidence(
                EvidenceCode.NAMESPACE_UNSUPPORTED,
                "${displayName()} does not load '$namespace'",
            )
            return assessment(
                extension, CompatibilityVerdict.INCOMPATIBLE, Confidence.HIGH, evidence, api,
                "${displayName()} does not load namespace '$namespace'",
            )
        }
        evidence += Evidence(EvidenceCode.NAMESPACE_SUPPORTED, namespace)

        // 2. Extension library level (primary API evidence).
        val supportedLibs = supportedLibLevels()
        val citation = evidenceCitation()
        if (api == null) {
            evidence += Evidence(
                EvidenceCode.LIB_MISSING,
                "index does not declare extensionLib (legacy format)",
            )
            return if (context.installedReader != null) {
                // Namespace fits and the reader is known, but the API
                // level cannot be verified from a legacy index.
                assessment(
                    extension, CompatibilityVerdict.PARTIAL, Confidence.LOW, evidence, null,
                    "Namespace fits ${displayName()} but the index lacks extension-library evidence",
                )
            } else {
                assessment(
                    extension, CompatibilityVerdict.UNKNOWN, Confidence.LOW, evidence, null,
                    "Neither reader nor extension-library evidence available",
                )
            }
        }

        if (supportedLibs == null) {
            evidence += Evidence(
                EvidenceCode.LIB_BAND_UNVERIFIED,
                citation ?: "no verified SUPPORTED_LIB_VERSIONS for ${displayName()}",
            )
            return assessment(
                extension, CompatibilityVerdict.PARTIAL, Confidence.LOW, evidence, api,
                "Extension requires API $api; ${displayName()} support band is unverified",
            )
        }

        val libSupported = api in supportedLibs
        return if (libSupported) {
            evidence += Evidence(
                EvidenceCode.LIB_SUPPORTED,
                "$api in {${supportedLibs.joinToString()}}" + (citation?.let { " ($it)" } ?: ""),
            )
            evidence += Evidence(EvidenceCode.READER_RULES_CITED, citation ?: "adapter rules")
            val (verdict, confidence) = if (context.installedReader != null) {
                CompatibilityVerdict.COMPATIBLE to Confidence.HIGH
            } else {
                CompatibilityVerdict.COMPATIBLE to Confidence.MEDIUM
            }
            assessment(
                extension, verdict, confidence, evidence, api,
                if (context.installedReader != null) {
                    "${displayName()} loads extension API $api"
                } else {
                    "${displayName()} rules accept API $api (reader not installed)"
                },
            )
        } else {
            evidence += Evidence(
                EvidenceCode.LIB_UNSUPPORTED,
                "$api not in {${supportedLibs.joinToString()}}" + (citation?.let { " ($it)" } ?: ""),
            )
            assessment(
                extension, CompatibilityVerdict.INCOMPATIBLE, Confidence.HIGH, evidence, api,
                "${displayName()} does not load extension API $api",
            )
        }
    }

    private fun assessment(
        extension: AvailableExtension,
        verdict: CompatibilityVerdict,
        confidence: Confidence,
        evidence: List<Evidence>,
        api: ExtensionApiLevel?,
        detail: String,
    ) = CompatibilityAssessment(
        fork = fork,
        extensionPackage = extension.packageName,
        verdict = verdict,
        confidence = confidence,
        evidence = evidence,
        extensionApiLevel = api,
        detail = detail,
    )

    fun displayName(): String = fork.displayName
}
