package app.taiyoshi.domain.compatibility

import app.taiyoshi.domain.extensions.ExtensionPackageConventions

/*
 * Adapter table.
 *
 * `supportedLibLevels` values are transcribed from each fork's
 * ExtensionLoader `SUPPORTED_LIB_VERSIONS` (evidence citations below;
 * verification status tracked in docs/compatibility.md). Forks without
 * a verified value return null — their assessments degrade to
 * PARTIAL/UNKNOWN instead of guessing.
 *
 * Namespace policy: every evidenced fork loads the canonical
 * `eu.kanade.tachiyomi.extension` namespace (their loaders key off the
 * `tachiyomi.extension` uses-feature, not the package prefix); fork
 * namespace candidates live in ExtensionPackageConventions.
 */

class TachiyomiAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.TACHIYOMI
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    // The original project was discontinued and its repository removed;
    // no SUPPORTED_LIB_VERSIONS source could be verified for its final
    // release, so the band stays unverified (null).
    override fun supportedLibLevels(): Set<ExtensionApiLevel>? = null
    override fun evidenceCitation(): String? = null
}

class MihonAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.MIHON
    override fun supportedNamespaces() = setOf(
        ExtensionPackageConventions.CANONICAL_PREFIX,
        "app.mihon.extension",
    )
    // mihonapp/mihon ExtensionLoader.kt: SUPPORTED_LIB_VERSIONS = listOf(1.6)
    override fun supportedLibLevels(): Set<ExtensionApiLevel>? =
        setOf(ExtensionApiLevel(1, 6))

    override fun evidenceCitation(): String =
        "mihonapp/mihon ExtensionLoader.kt SUPPORTED_LIB_VERSIONS=[1.6]"
}

class KomikkuAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.KOMIKKU
    override fun supportedNamespaces() = setOf(
        ExtensionPackageConventions.CANONICAL_PREFIX,
        "com.komikku.extension",
    )
    // komikku-app/komikku ExtensionLoader.kt: listOf(1.4, 1.6)
    override fun supportedLibLevels(): Set<ExtensionApiLevel>? =
        setOf(ExtensionApiLevel(1, 4), ExtensionApiLevel(1, 6))

    override fun evidenceCitation(): String =
        "komikku-app/komikku ExtensionLoader.kt SUPPORTED_LIB_VERSIONS=[1.4, 1.6]"
}

class TachiyomiSyAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.TACHIYOMI_SY
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    // jobobby04/TachiyomiSY ExtensionLoader.kt: listOf(1.4, 1.6)
    override fun supportedLibLevels(): Set<ExtensionApiLevel>? =
        setOf(ExtensionApiLevel(1, 4), ExtensionApiLevel(1, 6))

    override fun evidenceCitation(): String =
        "jobobby04/TachiyomiSY ExtensionLoader.kt SUPPORTED_LIB_VERSIONS=[1.4, 1.6]"
}

class TachiyomiJ2kAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.TACHIYOMI_J2K
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    // No verified SUPPORTED_LIB_VERSIONS yet (loader lives at a
    // non-standard path in Jays2Kings/tachiyomiJ2K); unverified = null.
    override fun supportedLibLevels(): Set<ExtensionApiLevel>? = null
    override fun evidenceCitation(): String? = null
}

class TachiyomiAzAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.TACHIYOMI_AZ
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    // No verified SUPPORTED_LIB_VERSIONS yet (az4521/TachiyomiAZ layout
    // differs from Mihon); unverified = null.
    override fun supportedLibLevels(): Set<ExtensionApiLevel>? = null
    override fun evidenceCitation(): String? = null
}

/**
 * Fallback adapter for readers Taiyoshi has no dedicated rules for:
 * only the canonical namespace is assumed, no lib band is claimed.
 */
class GenericAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.GENERIC
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    override fun supportedLibLevels(): Set<ExtensionApiLevel>? = null
    override fun evidenceCitation(): String? = null
}

/** All adapters, keyed by fork. */
class CompatibilityRegistry(
    adapters: List<CompatibilityAdapter> = defaultAdapters(),
) {
    private val byFork: Map<ReaderFork, CompatibilityAdapter> = adapters.associateBy { it.fork }

    val all: List<CompatibilityAdapter> = adapters

    fun adapterFor(fork: ReaderFork): CompatibilityAdapter =
        byFork.getValue(fork)

    /** Adapters whose namespace policy accepts this package. */
    fun adaptersForPackage(packageName: String): List<CompatibilityAdapter> =
        all.filter { it.supportsNamespace(namespaceOf(packageName) ?: return@filter false) }

    private fun namespaceOf(packageName: String): String? =
        ExtensionPackageConventions.parse(packageName)?.namespace

    companion object {
        fun defaultAdapters(): List<CompatibilityAdapter> = listOf(
            MihonAdapter(),
            TachiyomiAdapter(),
            KomikkuAdapter(),
            TachiyomiSyAdapter(),
            TachiyomiJ2kAdapter(),
            TachiyomiAzAdapter(),
            GenericAdapter(),
        )
    }
}
