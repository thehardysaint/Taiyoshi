package app.taiyoshi.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.extensions.InstalledExtensionDiscovery
import app.taiyoshi.domain.extensions.InstalledReaderApp
import app.taiyoshi.domain.repositories.RefreshOutcome
import app.taiyoshi.domain.repositories.RepositoryManager
import app.taiyoshi.domain.repositories.RepositoryStore
import app.taiyoshi.domain.updates.UpdatePlanner
import app.taiyoshi.domain.updates.UpdateStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RepositoryHealthUi(
    val id: String,
    val name: String,
    val status: Status,
    val detail: String,
) {
    enum class Status { OK, ERROR, NEVER_SYNCED, DISABLED }
}

data class HomeUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val installedCount: Int = 0,
    val updateCount: Int = 0,
    val blockedCount: Int = 0,
    val readerApps: List<InstalledReaderApp> = emptyList(),
    val repositories: List<RepositoryHealthUi> = emptyList(),
    val lastRefreshMessage: String? = null,
    val isRefreshing: Boolean = false,
)

class HomeViewModel(
    private val discovery: InstalledExtensionDiscovery,
    private val store: RepositoryStore,
    private val planner: UpdatePlanner,
    private val manager: RepositoryManager,
) : ViewModel() {

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isLoading = true, error = null)
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    val installed = discovery.discoverInstalledExtensions()
                    val readers = discovery.discoverReaderApps()
                    val repos = store.getRepositories()
                    val available = store.observeCachedExtensions().first()
                    val updates = planner.plan(
                        installed = installed,
                        availableByPackage = available.associateBy { it.packageName },
                        repositories = repos.associateBy { it.id.value },
                        detectedReaders = readers,
                    )
                    Triple(installed.size to readers, updates, repos)
                }
                val (installedAndReaders, updates, repos) = snapshot
                _state.value = _state.value.copy(
                    isLoading = false,
                    installedCount = installedAndReaders.first,
                    readerApps = installedAndReaders.second,
                    updateCount = updates.count { it.status == UpdateStatus.UPDATE_AVAILABLE },
                    blockedCount = updates.count { it.status == UpdateStatus.UPDATE_BLOCKED },
                    repositories = repos.map { repo ->
                        RepositoryHealthUi(
                            id = repo.id.value,
                            name = repo.name,
                            status = when {
                                !repo.enabled -> RepositoryHealthUi.Status.DISABLED
                                repo.lastError != null -> RepositoryHealthUi.Status.ERROR
                                repo.lastGoodSyncAt == null -> RepositoryHealthUi.Status.NEVER_SYNCED
                                else -> RepositoryHealthUi.Status.OK
                            },
                            detail = repo.lastError
                                ?: repo.lastGoodSyncAt?.let { "Synced" }
                                ?: "Never synced",
                        )
                    },
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = e.message ?: "Unexpected error",
                )
            }
        }
    }

    fun refreshRepositories() {
        if (_state.value.isRefreshing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isRefreshing = true, lastRefreshMessage = null)
            val outcomes = withContext(Dispatchers.IO) { manager.refreshAll() }
            val failed = outcomes.filterIsInstance<RefreshOutcome.Failed>()
            val updated = outcomes.filterIsInstance<RefreshOutcome.Updated>().size
            _state.value = _state.value.copy(
                isRefreshing = false,
                lastRefreshMessage = when {
                    failed.isEmpty() && updated > 0 -> "Refreshed $updated repositories"
                    failed.isEmpty() -> "Repositories already up to date"
                    else -> "${failed.size} repositories failed to refresh — " +
                        "last known data kept"
                },
            )
            refresh()
        }
    }

    fun addRepositoryResult(result: TaiyoshiResult<*>) {
        // Reserved for future quick-add on Home; validates immediately.
        _state.value = _state.value.copy(
            lastRefreshMessage = when (result) {
                is TaiyoshiResult.Success -> "Repository added"
                is TaiyoshiResult.Error -> result.failure.message
            },
        )
    }

    companion object {
        fun factory(
            discovery: InstalledExtensionDiscovery,
            store: RepositoryStore,
            planner: UpdatePlanner,
            manager: RepositoryManager,
        ) = viewModelFactory {
            initializer {
                HomeViewModel(discovery, store, planner, manager)
            }
        }
    }
}
