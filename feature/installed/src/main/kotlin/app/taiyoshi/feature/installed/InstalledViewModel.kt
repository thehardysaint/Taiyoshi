package app.taiyoshi.feature.installed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.domain.extensions.InstalledExtension
import app.taiyoshi.domain.extensions.InstalledExtensionDiscovery
import app.taiyoshi.domain.extensions.InstalledReaderApp
import app.taiyoshi.domain.repositories.RepositoryStore
import app.taiyoshi.domain.updates.UpdateCandidate
import app.taiyoshi.domain.updates.UpdateInstaller
import app.taiyoshi.domain.updates.UpdatePlanner
import app.taiyoshi.domain.updates.UpdateStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InstalledEntry(
    val extension: InstalledExtension,
    val status: UpdateStatus,
    val candidate: UpdateCandidate? = null,
    val blockedReasons: List<String> = emptyList(),
)

/** Emitted when an update is staged and ready for the system installer. */
data class InstallRequest(
    val contentUri: String,
    val label: String,
    val sha256: String,
)

data class InstalledUiState(
    val isLoading: Boolean = true,
    val error: String? = null,
    val entries: List<InstalledEntry> = emptyList(),
    val readerApps: List<InstalledReaderApp> = emptyList(),
    /** True when Android package visibility limits extension discovery. */
    val discoveryLimited: Boolean = false,
    /** Manually selected reader package; null = automatic detection. */
    val selectedReaderPackage: String? = null,
    val isChecking: Boolean = false,
    val checkMessage: String? = null,
    val installingPackage: String? = null,
    val installRequest: InstallRequest? = null,
    val installError: String? = null,
)

class InstalledViewModel(
    private val discovery: InstalledExtensionDiscovery,
    private val store: RepositoryStore,
    private val planner: UpdatePlanner,
    private val installer: UpdateInstaller,
    private val manager: app.taiyoshi.domain.repositories.RepositoryManager,
    private val readerSelection: app.taiyoshi.domain.extensions.ReaderSelection,
) : ViewModel() {

    private val _state = MutableStateFlow(InstalledUiState())
    val state: StateFlow<InstalledUiState> = _state.asStateFlow()

    init {
        refresh()
        viewModelScope.launch {
            readerSelection.observe().collect { pkg ->
                _state.value = _state.value.copy(selectedReaderPackage = pkg)
            }
        }
    }

    /** Manual reader selection (fallback when automatic discovery fails). */
    fun selectReader(packageName: String?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { readerSelection.set(packageName) }
            refresh()
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _state.value = _state.value.copy(isLoading = true, error = null)
            try {
                val entries = withContext(Dispatchers.IO) { loadEntries() }
                _state.value = _state.value.copy(
                    isLoading = false,
                    entries = entries,
                    readerApps = withContext(Dispatchers.IO) { discovery.discoverReaderApps() },
                    discoveryLimited = discovery.isDiscoveryLimited(),
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = e.message ?: "Unexpected error",
                )
            }
        }
    }

    private suspend fun loadEntries(): List<InstalledEntry> {
        val installed = discovery.discoverInstalledExtensions()
        val readers = discovery.discoverReaderApps()
        val repos = store.getRepositories().associateBy { it.id.value }
        val available = store.observeCachedExtensions().first()
            .associateBy { it.packageName }

        return installed.map { ext ->
            val avail = available[ext.packageName]
            if (avail == null) {
                InstalledEntry(ext, UpdateStatus.NOT_IN_INDEX)
            } else {
                val repo = repos[avail.repositoryId]
                if (repo == null) {
                    InstalledEntry(ext, UpdateStatus.UNKNOWN)
                } else {
                    val candidate = planner.buildCandidate(ext, avail, repo, readers)
                    InstalledEntry(
                        extension = ext,
                        status = candidate.status,
                        candidate = candidate,
                        blockedReasons = candidate.blockedReasons,
                    )
                }
            }
        }.sortedBy { it.extension.label.lowercase() }
    }

    fun checkForUpdates() {
        if (_state.value.isChecking) return
        viewModelScope.launch {
            _state.value = _state.value.copy(isChecking = true, checkMessage = null)
            val refreshed = withContext(Dispatchers.IO) { managerRefresh() }
            val entries = withContext(Dispatchers.IO) { loadEntries() }
            val available = entries.count { it.status == UpdateStatus.UPDATE_AVAILABLE }
            _state.value = _state.value.copy(
                isChecking = false,
                checkMessage = if (refreshed) {
                    if (available > 0) "$available update(s) available"
                    else "All extensions are up to date"
                } else {
                    "Repository refresh failed — showing last known data"
                },
                entries = entries,
            )
        }
    }

    private suspend fun managerRefresh(): Boolean = try {
        val outcomes = manager.refreshAll()
        outcomes.none { it is app.taiyoshi.domain.repositories.RefreshOutcome.Failed }
    } catch (_: Exception) {
        false
    }

    fun install(entry: InstalledEntry) {
        val candidate = entry.candidate ?: return
        if (_state.value.installingPackage != null) return
        viewModelScope.launch {
            _state.value = _state.value.copy(
                installingPackage = candidate.installed.packageName,
                installError = null,
            )
            when (val outcome = installer.prepare(candidate)) {
                is UpdateInstaller.Outcome.Failed -> {
                    _state.value = _state.value.copy(
                        installingPackage = null,
                        installError = outcome.failure.message,
                    )
                }
                is UpdateInstaller.Outcome.ReadyToInstall -> {
                    _state.value = _state.value.copy(
                        installingPackage = null,
                        installRequest = InstallRequest(
                            contentUri = outcome.contentUri,
                            label = candidate.available.name,
                            sha256 = outcome.sha256,
                        ),
                    )
                }
            }
        }
    }

    fun consumeInstallRequest() {
        _state.value = _state.value.copy(installRequest = null)
    }

    fun dismissInstallError() {
        _state.value = _state.value.copy(installError = null)
    }

    companion object {
        fun factory(
            discovery: InstalledExtensionDiscovery,
            store: RepositoryStore,
            planner: UpdatePlanner,
            installer: UpdateInstaller,
            manager: app.taiyoshi.domain.repositories.RepositoryManager,
            readerSelection: app.taiyoshi.domain.extensions.ReaderSelection,
        ) = viewModelFactory {
            initializer {
                InstalledViewModel(discovery, store, planner, installer, manager, readerSelection)
            }
        }
    }
}
