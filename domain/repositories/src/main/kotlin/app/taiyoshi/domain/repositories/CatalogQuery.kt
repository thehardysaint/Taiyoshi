package app.taiyoshi.domain.repositories

import app.taiyoshi.domain.extensions.AvailableExtension

/**
 * Read-side assembly of the extension catalog across repositories.
 *
 * Persistence keeps every repository's last-known-good index intact;
 * presentation reads through this layer which:
 *  - deterministically resolves duplicate package identifiers that span
 *    repositories (highest versionCode wins; ties break by repository
 *    id so the winner never flickers),
 *  - reports the duplicates it collapsed,
 *  - applies search / language / repository / NSFW filters and sorting,
 *  - serves bounded pages so large catalogs never load at once.
 *
 * No popularity or engagement statistics are ever synthesised — sorts
 * are name- and version-based only.
 */
object CatalogQuery {

    enum class Sort { NAME_ASC, NAME_DESC, VERSION_DESC, VERSION_ASC }

    data class FilterSpec(
        val query: String = "",
        val language: String? = null,
        val repositoryId: String? = null,
        val includeNsfw: Boolean = false,
        val sort: Sort = Sort.NAME_ASC,
    )

    /** One extension as presented to the UI, with its provenance. */
    data class CatalogEntry(
        val extension: AvailableExtension,
        /** True when another repository publishes the same package. */
        val hasDuplicate: Boolean = false,
        /** Packages of the same extension in other repositories. */
        val duplicateRepositoryIds: List<String> = emptyList(),
    )

    data class Page(
        val entries: List<CatalogEntry>,
        val totalMatched: Int,
        val offset: Int,
        val hasMore: Boolean,
    )

    /** Deterministic winner for a package published by several repos. */
    fun resolveWinner(candidates: List<AvailableExtension>): AvailableExtension =
        candidates.sortedWith(
            compareByDescending<AvailableExtension> { it.versionCode }
                .thenBy { it.repositoryId },
        ).first()

    /**
     * Collapses duplicate packages across repositories and indexes the
     * result by package name. All repository rows are retained in the
     * inputs; only the read model is deduplicated.
     */
    fun assemble(extensions: List<AvailableExtension>): List<CatalogEntry> {
        if (extensions.isEmpty()) return emptyList()
        val byPackage = HashMap<String, MutableList<AvailableExtension>>(extensions.size)
        for (ext in extensions) {
            byPackage.getOrPut(ext.packageName) { ArrayList() }.add(ext)
        }
        return byPackage.values.map { group ->
            val winner = resolveWinner(group)
            val otherRepos = group.map { it.repositoryId }
                .filter { it != winner.repositoryId }
                .distinct()
                .sorted()
            CatalogEntry(
                extension = winner,
                // "Duplicate" = the same package offered by ANOTHER
                // repository. Same-repo repeats are index noise: they
                // still collapse to the highest versionCode above but
                // are not surfaced as cross-repo duplicates.
                hasDuplicate = otherRepos.isNotEmpty(),
                duplicateRepositoryIds = otherRepos,
            )
        }
    }

    fun filter(entries: List<CatalogEntry>, spec: FilterSpec): List<CatalogEntry> {
        val needle = spec.query.trim().lowercase()
        val filtered = entries.asSequence()
            .filter { entry ->
                val ext = entry.extension
                spec.includeNsfw || !ext.nsfw
            }
            .filter { entry ->
                spec.language == null ||
                    entry.extension.language.equals(spec.language, ignoreCase = true)
            }
            .filter { entry ->
                spec.repositoryId == null ||
                    entry.extension.repositoryId == spec.repositoryId ||
                    entry.duplicateRepositoryIds.contains(spec.repositoryId)
            }
            .filter { entry ->
                needle.isEmpty() ||
                    entry.extension.name.lowercase().contains(needle) ||
                    entry.extension.packageName.lowercase().contains(needle) ||
                    entry.extension.sources.any {
                        it.name.lowercase().contains(needle) ||
                            it.baseUrl?.lowercase()?.contains(needle) == true
                    }
            }
            .toList()

        return when (spec.sort) {
            Sort.NAME_ASC -> filtered.sortedBy { it.extension.name.lowercase() }
            Sort.NAME_DESC -> filtered.sortedByDescending { it.extension.name.lowercase() }
            Sort.VERSION_DESC -> filtered.sortedWith(
                compareByDescending<CatalogEntry> { it.extension.versionCode }
                    .thenBy { it.extension.name.lowercase() },
            )
            Sort.VERSION_ASC -> filtered.sortedWith(
                compareBy<CatalogEntry> { it.extension.versionCode }
                    .thenBy { it.extension.name.lowercase() },
            )
        }
    }

    /** Bounded page over an already-filtered list. */
    fun page(entries: List<CatalogEntry>, offset: Int, limit: Int): Page {
        require(limit > 0) { "limit must be positive" }
        val safeOffset = offset.coerceAtLeast(0)
        if (safeOffset >= entries.size) {
            return Page(emptyList(), entries.size, safeOffset, hasMore = false)
        }
        val slice = entries.subList(safeOffset, minOf(safeOffset + limit, entries.size))
        return Page(
            entries = slice,
            totalMatched = entries.size,
            offset = safeOffset,
            hasMore = safeOffset + limit < entries.size,
        )
    }

}
