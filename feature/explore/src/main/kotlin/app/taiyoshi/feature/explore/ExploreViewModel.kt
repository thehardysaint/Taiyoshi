package app.taiyoshi.feature.explore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.repositories.RepositoryStore
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update

data class ExploreUiState(
    val query: String = "",
    val languageFilter: String? = null,
    val includeNsfw: Boolean = false,
    val repositoryFilter: String? = null,
    val languages: List<String> = emptyList(),
    val repositoryNames: Map<String, String> = emptyMap(),
    val results: List<AvailableExtension> = emptyList(),
    val totalInCatalog: Int = 0,
    val isLoading: Boolean = true,
    val hasRepositories: Boolean = false,
)

/**
 * Catalog browsing over the last-known-good indexes. Filtering happens
 * in memory over the cached catalog — no network on this screen, so it
 * stays fast and fully offline-capable after the first sync.
 */
@OptIn(FlowPreview::class)
class ExploreViewModel(
    private val store: RepositoryStore,
) : ViewModel() {

    private val query = MutableStateFlow("")
    private val languageFilter = MutableStateFlow<String?>(null)
    private val includeNsfw = MutableStateFlow(false)
    private val repositoryFilter = MutableStateFlow<String?>(null)

    private val _state = MutableStateFlow(ExploreUiState())
    val state: StateFlow<ExploreUiState> = _state.asStateFlow()

    init {
        viewModelScope.launchCombine()
    }

    private fun launchCombine() {
        viewModelScope.let { scope ->
            scope.launch {
                combine(
                    store.observeRepositories(),
                    store.observeCachedExtensions(),
                    query.debounce(150),
                    languageFilter,
                    includeNsfw,
                    repositoryFilter,
                ) { repos, catalog, q, lang, nsfw, repoId ->
                    val repoNames = repos.associate { it.id.value to it.name }
                    val languages = catalog.map { it.language }.distinct().sorted()
                    val filtered = catalog.filter { ext ->
                        (repoId == null || ext.repositoryId == repoId) &&
                            (lang == null || ext.language == lang) &&
                            (nsfw || !ext.nsfw) &&
                            (q.isBlank() || ext.name.contains(q, ignoreCase = true) ||
                                ext.packageName.contains(q, ignoreCase = true) ||
                                ext.sources.any { it.name.contains(q, ignoreCase = true) })
                    }.sortedBy { it.name.lowercase() }

                    ExploreUiState(
                        query = q,
                        languageFilter = lang,
                        includeNsfw = nsfw,
                        repositoryFilter = repoId,
                        languages = languages,
                        repositoryNames = repoNames,
                        results = filtered,
                        totalInCatalog = catalog.size,
                        isLoading = false,
                        hasRepositories = repos.isNotEmpty(),
                    )
                }.stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5_000),
                    initialValue = ExploreUiState(),
                ).collect { combined ->
                    _state.update { combined }
                }
            }
        }
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setLanguageFilter(value: String?) {
        languageFilter.value = value
    }

    fun setIncludeNsfw(value: Boolean) {
        includeNsfw.value = value
    }

    fun setRepositoryFilter(value: String?) {
        repositoryFilter.value = value
    }

    companion object {
        fun factory(store: RepositoryStore) = viewModelFactory {
            initializer { ExploreViewModel(store) }
        }
    }
}
