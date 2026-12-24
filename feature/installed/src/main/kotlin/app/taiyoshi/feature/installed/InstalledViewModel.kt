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
import app.taiyoshi.data.download.DownloadCoordinator
import app.taiyoshi.domain.updates.DownloadState
import app.taiyoshi.domain.updates.EnqueueResult
import app.taiyoshi.domain.updates.UpdateCandidate
import app.taiyoshi.domain.updates.UpdatePlanner
import app.taiyoshi.domain.updates.UpdateStatus
import app.taiyoshi.domain.updates.planInstall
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
    /** Non-null when an update download is in flight for this package. */
    val downloadState: DownloadState? = null,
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
    val installError: String? = null,
    /** True when any update is queued — install lives in Update Center. */
    val hasQueuedUpdates: Boolean = false,
    /** Number of planner-eligible updates (for the header action). */
    val availableCount: Int = 0,
)

class InstalledViewModel(
    private val discovery: InstalledExtensionDiscovery,
    private val store: RepositoryStore,
    private val planner: UpdatePlanner,
    private val coordinator: DownloadCoordinator,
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
        viewModelScope.launch {
            coordinator.observeQueue().collect { tasks ->
                _state.value = _state.value.copy(
                    hasQueuedUpdates = tasks.any {
                        it.state != DownloadState.COMPLETED
                    },
                )
                // Re-map entry download states against the live queue.
                val byPkg = tasks.associateBy { it.packageName }
                _state.value = _state.value.copy(
                    entries = _state.value.entries.map { entry ->
                        entry.copy(downloadState = byPkg[entry.extension.packageName]?.state)
                    },
                )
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
                    availableCount = entries.count { it.status == UpdateStatus.UPDATE_AVAILABLE },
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

        val queueByPkg = coordinator.observeQueue().value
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
                        downloadState = queueByPkg[ext.packageName]?.state,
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
                availableCount = available,
            )
        }
    }

    private suspend fun managerRefresh(): Boolean = try {
        val outcomes = manager.refreshAll()
        outcomes.none { it is app.taiyoshi.domain.repositories.RefreshOutcome.Failed }
    } catch (_: Exception) {
        false
    }

    /**
     * Update = download enqueue only. Download, validation and
     * installation are separate operations — installation itself is
     * performed from the Update Center with explicit confirmation.
     */
    fun install(entry: InstalledEntry) {
        val candidate = entry.candidate ?: return
        if (_state.value.installingPackage != null) return
        val plan = planInstall(candidate)
        when (plan) {
            is app.taiyoshi.domain.updates.InstallPlanResult.Rejected -> {
                _state.value = _state.value.copy(installError = plan.reason)
            }
            is app.taiyoshi.domain.updates.InstallPlanResult.Ready -> {
                viewModelScope.launch {
                    _state.value = _state.value.copy(installingPackage = candidate.installed.packageName)
                    val result = coordinator.enqueue(
                        candidate.available.packageName,
                        plan.url,
                    )
                    _state.value = _state.value.copy(
                        installingPackage = null,
                        installError = when (result) {
                            EnqueueResult.ADDED -> null
                            EnqueueResult.DUPLICATE -> "Already downloading"
                            EnqueueResult.ALREADY_COMPLETED -> "Already downloaded — install in Update Center"
                            EnqueueResult.REJECTED -> "Queue rejected the request"
                        },
                    )
                }
            }
        }
    }

    fun dismissInstallError() {
        _state.value = _state.value.copy(installError = null)
    }

    companion object {
        fun factory(
            discovery: InstalledExtensionDiscovery,
            store: RepositoryStore,
            planner: UpdatePlanner,
            coordinator: DownloadCoordinator,
            manager: app.taiyoshi.domain.repositories.RepositoryManager,
            readerSelection: app.taiyoshi.domain.extensions.ReaderSelection,
        ) = viewModelFactory {
            initializer {
                InstalledViewModel(discovery, store, planner, coordinator, manager, readerSelection)
            }
        }
    }
}
