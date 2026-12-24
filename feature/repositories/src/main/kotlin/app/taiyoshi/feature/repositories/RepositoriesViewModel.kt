package app.taiyoshi.feature.repositories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.repositories.RefreshOutcome
import app.taiyoshi.domain.repositories.Repository
import app.taiyoshi.domain.repositories.RepositoryProbe
import app.taiyoshi.domain.repositories.Repository
import app.taiyoshi.domain.repositories.RepositoryProbeId
import app.taiyoshi.domain.repositories.Repository
import app.taiyoshi.domain.repositories.RepositoryProbeManager
import app.taiyoshi.domain.repositories.Repository
import app.taiyoshi.domain.repositories.RepositoryProbeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class RepositoriesUiState(
    val repositories: List<Repository> = emptyList(),
    val isBusy: Boolean = false,
    val message: String? = null,
    val showAddDialog: Boolean = false,
    val addUrl: String = "",
    val addName: String = "",
    val addError: String? = null,
    /** Set after a successful probe; the user confirms before saving. */
    val probe: RepositoryProbe? = null,
    val isProbing: Boolean = false,
)

class RepositoriesViewModel(
    private val store: RepositoryStore,
    private val manager: RepositoryManager,
) : ViewModel() {

    private var operationJob: kotlinx.coroutines.Job? = null
    private var addJob: kotlinx.coroutines.Job? = null

    val repositories: StateFlow<List<Repository>> = store.observeRepositories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _state = MutableStateFlow(RepositoriesUiState())
    val state: StateFlow<RepositoriesUiState> = _state.asStateFlow()

    fun showAddDialog(show: Boolean) {
        if (!show) addJob?.cancel()
        _state.update {
            it.copy(
                showAddDialog = show,
                addError = null,
                addUrl = "",
                addName = "",
                probe = null,
                isProbing = false,
            )
        }
    }

    fun setAddUrl(value: String) = _state.update { it.copy(addUrl = value, addError = null) }

    fun setAddName(value: String) = _state.update { it.copy(addName = value) }

    /**
     * Step 1: probe the URL (fetch + format detection, nothing saved).
     * The dialog then shows what was found and asks for confirmation.
     */
    fun probeRepository() {
        val url = _state.value.addUrl
        if (_state.value.isBusy || _state.value.isProbing || url.isBlank()) return
        addJob?.cancel()
        addJob = viewModelScope.launch {
            _state.update { it.copy(isProbing = true, addError = null, probe = null) }
            val result = withContext(Dispatchers.IO) { manager.probe(url) }
            when (result) {
                is TaiyoshiResult.Success -> _state.update {
                    it.copy(isProbing = false, probe = result.value)
                }
                is TaiyoshiResult.Error -> _state.update {
                    it.copy(isProbing = false, addError = result.failure.message)
                }
            }
        }
    }

    /** Step 2: persist the probed repository and sync it. */
    fun confirmAddRepository() {
        val probe = _state.value.probe ?: return
        if (_state.value.isBusy) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, addError = null) }
            val result = withContext(Dispatchers.IO) { manager.addProbedRepository(probe) }
            when (result) {
                is TaiyoshiResult.Success -> {
                    _state.update {
                        it.copy(
                            isBusy = false,
                            showAddDialog = false,
                            probe = null,
                            message = "Added '${result.value.name}' — refreshing now",
                        )
                    }
                    refresh(result.value.id)
                }
                is TaiyoshiResult.Error -> {
                    _state.update {
                        it.copy(isBusy = false, probe = null, addError = result.failure.message)
                    }
                }
            }
        }
    }

    fun refresh(id: RepositoryId) {
        if (_state.value.isBusy) return
        operationJob = viewModelScope.launch {
            _state.update { it.copy(isBusy = true, message = null) }
            val outcome = withContext(Dispatchers.IO) { manager.refresh(id) }
            _state.update {
                it.copy(
                    isBusy = false,
                    message = when (outcome) {
                        is RefreshOutcome.Updated ->
                            "Synced ${outcome.extensionCount} extensions"
                        is RefreshOutcome.Unchanged -> "Already up to date"
                        is RefreshOutcome.Failed ->
                            "Refresh failed: ${outcome.reason} — previous data kept"
                    },
                )
            }
        }
    }

    /** Cancels the in-flight refresh; last-known-good data is untouched. */
    fun cancelOperation() {
        operationJob?.cancel()
        operationJob = null
        _state.update {
            it.copy(isBusy = false, isProbing = false, message = "Cancelled — previous data kept")
        }
    }

    fun refreshAll() {
        if (_state.value.isBusy) return
        operationJob = viewModelScope.launch {
            _state.update { it.copy(isBusy = true, message = null) }
            val outcomes = withContext(Dispatchers.IO) { manager.refreshAll() }
            val failed = outcomes.count { it is RefreshOutcome.Failed }
            val updated = outcomes.count { it is RefreshOutcome.Updated }
            _state.update {
                it.copy(
                    isBusy = false,
                    message = when {
                        failed == 0 && updated > 0 -> "Synced $updated repositories"
                        failed == 0 -> "All repositories up to date"
                        else -> "$failed failed, $updated synced — previous data kept"
                    },
                )
            }
        }
    }

    fun setEnabled(id: RepositoryId, enabled: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { manager.setEnabled(id, enabled) }
        }
    }

    fun setTrusted(id: RepositoryId, trusted: Boolean) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { manager.setTrusted(id, trusted) }
            _state.update { it.copy(message = if (trusted) "Repository trusted" else "Trust removed") }
        }
    }

    fun remove(id: RepositoryId) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { manager.removeRepository(id) }
            _state.update { it.copy(message = "Repository removed") }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    companion object {
        fun factory(store: RepositoryStore, manager: RepositoryManager) = viewModelFactory {
            initializer { RepositoriesViewModel(store, manager) }
        }
    }
}
