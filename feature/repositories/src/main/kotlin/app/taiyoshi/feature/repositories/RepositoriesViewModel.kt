package app.taiyoshi.feature.repositories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.repositories.RefreshOutcome
import app.taiyoshi.domain.repositories.Repository
import app.taiyoshi.domain.repositories.RepositoryId
import app.taiyoshi.domain.repositories.RepositoryManager
import app.taiyoshi.domain.repositories.RepositoryStore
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
)

class RepositoriesViewModel(
    private val store: RepositoryStore,
    private val manager: RepositoryManager,
) : ViewModel() {

    val repositories: StateFlow<List<Repository>> = store.observeRepositories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _state = MutableStateFlow(RepositoriesUiState())
    val state: StateFlow<RepositoriesUiState> = _state.asStateFlow()

    fun showAddDialog(show: Boolean) {
        _state.update {
            it.copy(showAddDialog = show, addError = null, addUrl = "", addName = "")
        }
    }

    fun setAddUrl(value: String) = _state.update { it.copy(addUrl = value, addError = null) }

    fun setAddName(value: String) = _state.update { it.copy(addName = value) }

    fun addRepository() {
        val url = _state.value.addUrl
        val name = _state.value.addName.ifBlank { null }
        if (_state.value.isBusy) return
        viewModelScope.launch {
            _state.update { it.copy(isBusy = true, addError = null) }
            val result = withContext(Dispatchers.IO) { manager.addRepository(url, name) }
            when (result) {
                is TaiyoshiResult.Success -> {
                    _state.update {
                        it.copy(
                            isBusy = false,
                            showAddDialog = false,
                            message = "Added '${result.value.name}' — refreshing now",
                        )
                    }
                    refresh(result.value.id)
                }
                is TaiyoshiResult.Error -> {
                    _state.update {
                        it.copy(isBusy = false, addError = result.failure.message)
                    }
                }
            }
        }
    }

    fun refresh(id: RepositoryId) {
        if (_state.value.isBusy) return
        viewModelScope.launch {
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

    fun refreshAll() {
        if (_state.value.isBusy) return
        viewModelScope.launch {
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
