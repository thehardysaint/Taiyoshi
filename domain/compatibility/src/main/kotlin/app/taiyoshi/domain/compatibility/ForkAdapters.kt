package app.taiyoshi.domain.compatibility

import app.taiyoshi.domain.extensions.ExtensionPackageConventions

/*
 * Adapter table.
 *
 * IMPORTANT: application ids and API ranges marked "assumed" are
 * best-effort values pending on-device verification (tracked in
 * docs/compatibility.md). They are configuration, not hard-coded truth:
 * correcting them must never require touching assessment logic.
 */

class TachiyomiAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.TACHIYOMI
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    // Original Tachiyomi is frozen; its final API band is assumed 1.0..1.5.
    override fun maxSupportedApi() = ExtensionApiLevel(1, 5)
}

class MihonAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.MIHON
    override fun supportedNamespaces() = setOf(
        ExtensionPackageConventions.CANONICAL_PREFIX,
        "app.mihon.extension",
    )
    // Mihon tracks the current extension API band (assumed 1.0..1.99).
    override fun maxSupportedApi() = ExtensionApiLevel(1, 99)
}

class KomikkuAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.KOMIKKU
    override fun supportedNamespaces() = setOf(
        ExtensionPackageConventions.CANONICAL_PREFIX,
        "com.komikku.extension",
    )
    // Komikku tracks modern API levels (assumed band).
    override fun maxSupportedApi() = ExtensionApiLevel(1, 99)
}

class TachiyomiSyAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.TACHIYOMI_SY
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    // SY historically loads canonical extensions (assumed band).
    override fun maxSupportedApi() = ExtensionApiLevel(1, 99)
}

class TachiyomiJ2kAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.TACHIYOMI_J2K
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    // J2K development slowed earlier; assumed to cap below the newest API.
    override fun maxSupportedApi() = ExtensionApiLevel(1, 5)
}

class TachiyomiAzAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.TACHIYOMI_AZ
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    // AZ maintains its own cadence (assumed band).
    override fun maxSupportedApi() = ExtensionApiLevel(1, 99)
}

/**
 * Fallback adapter for readers Taiyoshi has no dedicated rules for:
 * only the canonical namespace and a conservative API band are assumed.
 */
class GenericAdapter : CompatibilityAdapter {
    override val fork = ReaderFork.GENERIC
    override fun supportedNamespaces() = setOf(ExtensionPackageConventions.CANONICAL_PREFIX)
    override fun maxSupportedApi() = ExtensionApiLevel(1, 99)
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
