package app.taiyoshi.domain.extensions

/**
 * Package-name conventions used by the extension ecosystem.
 *
 * The canonical namespace is `eu.kanade.tachiyomi.extension.<lang>.<name>`
 * (original Tachiyomi and most forks continue to consume it). Forks that
 * publish under their own namespace are modelled here as data; unknown
 * namespaces fall back to a generic heuristic instead of being rejected.
 *
 * NOTE: namespace lists beyond the canonical one are best-effort and must
 * be verified against real devices before being treated as facts — see
 * docs/compatibility.md.
 */
object ExtensionPackageConventions {
    const val CANONICAL_PREFIX = "eu.kanade.tachiyomi.extension"

    /** Known extension namespaces (fork-specific where applicable). */
    val KNOWN_NAMESPACES: Set<String> = setOf(
        CANONICAL_PREFIX,
        // Candidate fork namespaces — verified against devices in M2.
        "app.mihon.extension",
        "com.komikku.extension",
    )

    data class Parsed(val namespace: String, val language: String, val slug: String)

    /** Returns non-null when [packageName] looks like an extension package. */
    fun parse(packageName: String): Parsed? {
        val ns = KNOWN_NAMESPACES.firstOrNull { packageName.startsWith("$it.") }
            ?: fallbackNamespace(packageName) ?: return null
        val remainder = packageName.removePrefix("$ns.")
        val parts = remainder.split('.')
        if (parts.size < 2 || parts.any { it.isEmpty() }) return null
        return Parsed(ns, parts.first(), parts.drop(1).joinToString("."))
    }

    fun isExtensionPackage(packageName: String): Boolean = parse(packageName) != null

    /**
     * Generic fallback: any package containing an `.extension.` segment is
     * treated as an extension candidate so the app can still *display*
     * unknown-namespace packages rather than silently hiding them.
     * The returned namespace includes the `.extension` segment itself so
     * it is shape-compatible with [KNOWN_NAMESPACES] entries.
     */
    private fun fallbackNamespace(packageName: String): String? {
        val idx = packageName.indexOf(".extension.")
        if (idx <= 0) return null
        return packageName.substring(0, idx + ".extension".length)
    }

    /** Builds the canonical package name for a new extension. */
    fun buildPackage(language: String, slug: String, namespace: String = CANONICAL_PREFIX): String {
        require(language.isNotBlank() && slug.isNotBlank()) { "language and slug are required" }
        require(language.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "invalid language code" }
        require(slug.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "invalid slug" }
        return "$namespace.$language.$slug"
    }
}
