package app.taiyoshi.feature.explore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.domain.compatibility.CompatibilityContext
import app.taiyoshi.domain.compatibility.CompatibilityRegistry
import app.taiyoshi.domain.compatibility.CompatibilityVerdict
import app.taiyoshi.domain.compatibility.Confidence
import app.taiyoshi.domain.compatibility.ReaderFork
import app.taiyoshi.domain.extensions.InstalledExtensionDiscovery
import app.taiyoshi.domain.extensions.InstalledReaderApp
import app.taiyoshi.domain.extensions.ReaderSelection
import app.taiyoshi.domain.repositories.CatalogQuery
import app.taiyoshi.domain.repositories.RepositoryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One catalog row plus the compatibility badge for the active reader. */
data class ExploreItem(
    val entry: CatalogQuery.CatalogEntry,
    /** Null when no reader context exists yet (nothing to judge against). */
    val verdict: CompatibilityVerdict? = null,
    val confidence: Confidence? = null,
)

data class ExploreUiState(
    val query: String = "",
    val languageFilter: String? = null,
    val includeNsfw: Boolean = false,
    val repositoryFilter: String? = null,
    val sort: CatalogQuery.Sort = CatalogQuery.Sort.NAME_ASC,
    val languages: List<String> = emptyList(),
    val repositoryNames: Map<String, String> = emptyMap(),
    val items: List<ExploreItem> = emptyList(),
    val totalInCatalog: Int = 0,
    val duplicateCount: Int = 0,
    val isLoading: Boolean = true,
    val hasRepositories: Boolean = false,
    /** Reader used for the badge: manual selection first, else first detected. */
    val activeReader: InstalledReaderApp? = null,
    val selectedReaderPackage: String? = null,
    val detectedReaders: List<InstalledReaderApp> = emptyList(),
    val discoveryLimited: Boolean = false,
)

/**
 * Catalog browsing over the last-known-good indexes, assembled through
 * [CatalogQuery] so duplicate packages across repositories collapse
 * deterministically. Compatibility badges are evaluated against the
 * selected (or first detected) reader with the evidenced adapter
 * rules — never from package-name familiarity alone.
 */
@OptIn(FlowPreview::class)
class ExploreViewModel(
    private val store: RepositoryStore,
    private val registry: CompatibilityRegistry,
    private val discovery: InstalledExtensionDiscovery,
    private val readerSelection: ReaderSelection,
) : ViewModel() {

    /** Filter inputs grouped so `combine` stays within the 5-flow limit. */
    private data class Filters(
        val language: String? = null,
        val includeNsfw: Boolean = false,
        val repositoryId: String? = null,
        val sort: CatalogQuery.Sort = CatalogQuery.Sort.NAME_ASC,
    )

    private val query = MutableStateFlow("")
    private val filters = MutableStateFlow(Filters())

    /** Reader context: detected once ( PackageManager is blocking ). */
    private data class ReaderState(
        val detected: List<InstalledReaderApp> = emptyList(),
        val selectedPackage: String? = null,
        val limited: Boolean = false,
    )

    private val readerState = MutableStateFlow(ReaderState())

    init {
        viewModelScope.let { scope ->
            scope.launch {
                val detected = withContext(Dispatchers.IO) { discovery.discoverReaderApps() }
                val limited = discovery.isDiscoveryLimited()
                readerState.update { it.copy(detected = detected, limited = limited) }
            }
            scope.launch {
                readerSelection.observe().collect { pkg ->
                    readerState.update { it.copy(selectedPackage = pkg) }
                }
            }
        }
    }

    val state: StateFlow<ExploreUiState> = combine(
        store.observeRepositories(),
        store.observeCachedExtensions(),
        query.debounce(150),
        filters,
        readerState,
    ) { repos, catalog, q, f, readers ->
        val repoNames = repos.associate { it.id.value to it.name }
        val languages = catalog.map { it.language }.distinct().sorted()

        val assembled = CatalogQuery.assemble(catalog)
        val filtered = CatalogQuery.filter(
            assembled,
            CatalogQuery.FilterSpec(
                query = q,
                language = f.language,
                repositoryId = f.repositoryId,
                includeNsfw = f.includeNsfw,
                sort = f.sort,
            ),
        )

        val activeReader = readers.selectedPackage
            ?.let { sel -> readers.detected.firstOrNull { it.packageName == sel } }
            ?: readers.detected.firstOrNull()
        val fork = activeReader?.let { ReaderFork.fromApplicationId(it.packageName) }

        val items = filtered.map { entry ->
            if (activeReader == null || fork == null) {
                // No reader context: badge stays null (rendered as
                // "unknown" — never assumed compatible).
                ExploreItem(entry = entry, verdict = null, confidence = null)
            } else {
                val assessment = registry.adapterFor(fork).assess(
                    entry.extension,
                    CompatibilityContext(installedReader = activeReader, detectedReaders = readers.detected),
                )
                ExploreItem(entry = entry, verdict = assessment.verdict, confidence = assessment.confidence)
            }
        }

        ExploreUiState(
            query = q,
            languageFilter = f.language,
            includeNsfw = f.includeNsfw,
            repositoryFilter = f.repositoryId,
            sort = f.sort,
            languages = languages,
            repositoryNames = repoNames,
            items = items,
            totalInCatalog = assembled.size,
            duplicateCount = assembled.count { it.hasDuplicate },
            isLoading = false,
            hasRepositories = repos.isNotEmpty(),
            activeReader = activeReader,
            selectedReaderPackage = readers.selectedPackage,
            detectedReaders = readers.detected,
            discoveryLimited = readers.limited,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ExploreUiState(),
    )

    fun setQuery(value: String) {
        query.value = value
    }

    fun setLanguageFilter(value: String?) {
        filters.update { it.copy(language = value) }
    }

    fun setIncludeNsfw(value: Boolean) {
        filters.update { it.copy(includeNsfw = value) }
    }

    fun setRepositoryFilter(value: String?) {
        filters.update { it.copy(repositoryId = value) }
    }

    fun setSort(value: CatalogQuery.Sort) {
        filters.update { it.copy(sort = value) }
    }

    companion object {
        fun factory(
            store: RepositoryStore,
            registry: CompatibilityRegistry,
            discovery: InstalledExtensionDiscovery,
            readerSelection: ReaderSelection,
        ) = viewModelFactory {
            initializer { ExploreViewModel(store, registry, discovery, readerSelection) }
        }
    }
}
