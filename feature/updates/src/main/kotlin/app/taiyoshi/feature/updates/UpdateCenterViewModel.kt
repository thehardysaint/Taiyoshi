package app.taiyoshi.feature.updates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.domain.compatibility.CompatibilityContext
import app.taiyoshi.domain.compatibility.CompatibilityRegistry
import app.taiyoshi.domain.compatibility.CompatibilityVerdict
import app.taiyoshi.domain.compatibility.ReaderFork
import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.InstalledExtension
import app.taiyoshi.domain.extensions.InstalledExtensionDiscovery
import app.taiyoshi.domain.extensions.InstalledReaderApp
import app.taiyoshi.domain.extensions.ReaderSelection
import app.taiyoshi.domain.repositories.CatalogQuery
import app.taiyoshi.domain.repositories.RepositoryStore
import app.taiyoshi.domain.updates.DownloadQueue
import app.taiyoshi.domain.updates.DownloadTask
import app.taiyoshi.domain.updates.GateDecision
import app.taiyoshi.domain.updates.GateLevel
import app.taiyoshi.domain.updates.UpdateCandidate
import app.taiyoshi.domain.updates.UpdateHistoryEntry
import app.taiyoshi.domain.updates.UpdateHistoryStore
import app.taiyoshi.domain.updates.UpdatePlanner
import app.taiyoshi.domain.updates.UpdateStatus
import app.taiyoshi.domain.updates.planInstall
import app.taiyoshi.data.download.DownloadCoordinator
import app.taiyoshi.data.install.InstallResult
import app.taiyoshi.data.install.InstallResultKind
import app.taiyoshi.data.install.UpdatePipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row in the Available tab. */
data class AvailableUpdateUi(
    val candidate: UpdateCandidate,
    val compatibility: CompatibilityVerdict,
    val compatibilitySubject: String?,
    /** Set once the downloaded artifact has been validated. */
    val validated: UpdatePipeline.ValidatedUpdate? = null,
)

/** One row in the Queue tab. */
data class QueueItemUi(
    val task: DownloadTask,
    /** Bytes/second estimate when measurable, else null. */
    val speedBytesPerSecond: Long? = null,
)

data class UpdateCenterUiState(
    val isLoading: Boolean = true,
    val available: List<AvailableUpdateUi> = emptyList(),
    val blocked: List<AvailableUpdateUi> = emptyList(),
    val queue: List<QueueItemUi> = emptyList(),
    val history: List<UpdateHistoryEntry> = emptyList(),
    val detectedReaders: List<InstalledReaderApp> = emptyList(),
    val selectedReaderPackage: String? = null,
    val busyPackage: String? = null,
    val message: String? = null,
    /** Launch the system confirmation sheet for this intent. */
    val pendingUserAction: android.content.Intent? = null,
    /** Redirect to install-unknown-apps settings when true. */
    val needsInstallPermission: Boolean = false,
    /** In-flight batch update count (for the button label). */
    val batchEnqueued: Int = 0,
)

/**
 * Update Center: available updates, live download queue, validation
 * gate outcomes, install hand-off, and auditable history.
 *
 * All decisions come from [UpdatePlanner] + [ValidationGate]; this VM
 * never invents status. Install always requires an explicit user tap —
 * auto-download only ever fills the queue.
 */
class UpdateCenterViewModel(
    private val store: RepositoryStore,
    private val discovery: InstalledExtensionDiscovery,
    private val planner: UpdatePlanner,
    private val registry: CompatibilityRegistry,
    private val readerSelection: ReaderSelection,
    private val queue: DownloadQueue,
    private val coordinator: DownloadCoordinator,
    private val pipeline: UpdatePipeline,
    private val history: UpdateHistoryStore,
) : ViewModel() {

    private val installed = MutableStateFlow<List<InstalledExtension>>(emptyList())
    private val readers = MutableStateFlow<List<InstalledReaderApp>>(emptyList())
    private val validated = MutableStateFlow<Map<String, UpdatePipeline.ValidatedUpdate>>(emptyMap())
    private val speedTracker = MutableStateFlow<Map<String, SpeedSample>>(emptyMap())

    private data class SpeedSample(val bytes: Long, val atMs: Long)

    private val _state = MutableStateFlow(UpdateCenterUiState())
    val state: StateFlow<UpdateCenterUiState> = _state.asStateFlow()

    init {
        coordinator.start()
        refresh()

        viewModelScope.launch {
            readerSelection.observe().collect { pkg ->
                _state.update { it.copy(selectedReaderPackage = pkg) }
                recompute()
            }
        }

        viewModelScope.launch {
            combine(
                store.observeRepositories(),
                store.observeCachedExtensions(),
                coordinator.observeQueue(),
                history.observe(),
            ) { repos, catalog, tasks, entries ->
                Triple(repos to catalog, tasks, entries)
            }.collect { (pair, tasks, entries) ->
                assemble(pair.first, pair.second, tasks, entries)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val (inst, rds) = withContext(Dispatchers.IO) {
                discovery.discoverInstalledExtensions() to discovery.discoverReaderApps()
            }
            installed.value = inst
            readers.value = rds
            _state.update {
                it.copy(
                    isLoading = false,
                    detectedReaders = rds,
                    needsInstallPermission = !pipeline.canInstall() && hasQueuedWork(),
                )
            }
            recompute()
        }
    }

    /** Last-seen flow values so reader changes can reassemble immediately. */
    private var lastRepos: List<app.taiyoshi.domain.repositories.Repository> = emptyList()
    private var lastCatalog: List<AvailableExtension> = emptyList()
    private var lastTasks: List<DownloadTask> = emptyList()
    private var lastHistory: List<UpdateHistoryEntry> = emptyList()

    private fun recompute() {
        assemble(lastRepos to lastCatalog, lastTasks, lastHistory)
    }

    private fun assemble(
        reposCatalog: Pair<List<app.taiyoshi.domain.repositories.Repository>, List<AvailableExtension>>,
        tasks: List<DownloadTask>,
        entries: List<UpdateHistoryEntry>,
    ) {
        val (repos, catalog) = reposCatalog
        lastRepos = repos
        lastCatalog = catalog
        lastTasks = tasks
        lastHistory = entries
        val repoMap = repos.associateBy { it.id.value }
        val assembled = CatalogQuery.assemble(catalog)
        val availableByPackage = assembled.associate { it.extension.packageName to it.extension }
        val duplicates = assembled.associate {
            it.extension.packageName to it.duplicateRepositoryIds
        }
        val rds = readers.value
        val selected = _state.value.selectedReaderPackage
        val activeReaders = rds

        val candidates = planner.plan(
            installed = installed.value,
            availableByPackage = availableByPackage,
            repositories = repoMap,
            detectedReaders = activeReaders,
            duplicatesByPackage = duplicates,
        )

        // Compatibility for the ACTIVE reader (first detected or selected).
        val primaryReader = activeReaders.firstOrNull {
            selected == null || it.packageName == selected
        } ?: activeReaders.firstOrNull()

        val available = mutableListOf<AvailableUpdateUi>()
        val blocked = mutableListOf<AvailableUpdateUi>()
        for (candidate in candidates) {
            when (candidate.status) {
                UpdateStatus.UPDATE_AVAILABLE, UpdateStatus.UPDATE_BLOCKED -> {
                    val fork = primaryReader?.let { ReaderFork.fromApplicationId(it.packageName) }
                    val verdict = if (fork == null || primaryReader == null) {
                        CompatibilityVerdict.UNKNOWN
                    } else {
                        registry.adapterFor(fork).assess(
                            candidate.available,
                            CompatibilityContext(
                                installedReader = primaryReader,
                                detectedReaders = activeReaders,
                                installed = candidate.installed,
                            ),
                        ).verdict
                    }
                    val ui = AvailableUpdateUi(
                        candidate = candidate,
                        compatibility = verdict,
                        compatibilitySubject = primaryReader?.label,
                        validated = validated.value[candidate.available.packageName],
                    )
                    if (candidate.status == UpdateStatus.UPDATE_AVAILABLE) available += ui
                    else blocked += ui
                }
                else -> Unit
            }
        }

        val now = System.currentTimeMillis()
        val queueUi = tasks.map { task ->
            val sample = speedTracker.value[task.packageName]
            val speed = if (sample != null && task.bytesDownloaded > sample.bytes) {
                val dt = (now - sample.atMs).coerceAtLeast(1L)
                (task.bytesDownloaded - sample.bytes) * 1000 / dt
            } else {
                null
            }
            QueueItemUi(task, speed)
        }

        _state.update {
            it.copy(
                isLoading = false,
                available = available,
                blocked = blocked,
                queue = queueUi,
                history = entries,
                detectedReaders = activeReaders,
            )
        }
        // Track speed samples.
        speedTracker.update { prev ->
            prev + tasks.filter { it.state == app.taiyoshi.domain.updates.DownloadState.DOWNLOADING }
                .associate { it.packageName to SpeedSample(it.bytesDownloaded, now) }
        }
    }

    // --- actions -----------------------------------------------------------

    fun enqueueUpdate(ui: AvailableUpdateUi) {
        val plan = planInstall(ui.candidate)
        when (plan) {
            is app.taiyoshi.domain.updates.InstallPlanResult.Rejected -> {
                _state.update { it.copy(message = plan.reason) }
            }
            is app.taiyoshi.domain.updates.InstallPlanResult.Ready -> {
                viewModelScope.launch {
                    val result = coordinator.enqueue(
                        ui.candidate.available.packageName,
                        plan.url,
                    )
                    _state.update {
                        it.copy(
                            message = when (result) {
                                app.taiyoshi.domain.updates.EnqueueResult.ADDED ->
                                    "Downloading ${ui.candidate.available.name}"
                                app.taiyoshi.domain.updates.EnqueueResult.DUPLICATE ->
                                    "Already in the queue"
                                app.taiyoshi.domain.updates.EnqueueResult.ALREADY_COMPLETED ->
                                    "Already downloaded"
                                app.taiyoshi.domain.updates.EnqueueResult.REJECTED ->
                                    "Queue rejected the request"
                            },
                        )
                    }
                    refresh()
                }
            }
        }
    }

    /** Batch: enqueue every eligible update (dedup + concurrency apply). */
    fun enqueueAll() {
        val targets = _state.value.available.filter { it.validated == null }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            var added = 0
            for (ui in targets) {
                val plan = planInstall(ui.candidate)
                if (plan is app.taiyoshi.domain.updates.InstallPlanResult.Ready) {
                    val r = coordinator.enqueue(ui.candidate.available.packageName, plan.url)
                    if (r == app.taiyoshi.domain.updates.EnqueueResult.ADDED) added++
                }
            }
            _state.update {
                it.copy(
                    batchEnqueued = added,
                    message = "Queued $added download(s)",
                )
            }
            refresh()
        }
    }

    fun pause(packageName: String) = viewModelScope.launch { coordinator.pause(packageName) }
    fun resume(packageName: String) = viewModelScope.launch { coordinator.resume(packageName) }
    fun cancel(packageName: String) = viewModelScope.launch { coordinator.cancel(packageName) }
    fun retry(packageName: String) = viewModelScope.launch { coordinator.retry(packageName) }
    fun clear(packageName: String) = viewModelScope.launch { coordinator.clear(packageName) }

    /**
     * Validates a completed download against the gate, then (on user
     * tap) requests installation. Two steps so confirmation dialogs can
     * sit between them for [GateDecision.RequiresConfirmation].
     */
    fun validateCompleted(packageName: String) {
        val task = queue.get(packageName) ?: return
        if (task.state != app.taiyoshi.domain.updates.DownloadState.COMPLETED) return
        val ui = findUi(packageName) ?: return
        viewModelScope.launch {
            _state.update { it.copy(busyPackage = packageName) }
            doValidate(ui, packageName)
        }
    }

    private suspend fun doValidate(ui: AvailableUpdateUi, packageName: String) {
        val file = coordinator.fileFor(packageName)
        if (file == null) {
            _state.update {
                it.copy(
                    busyPackage = null,
                    message = "Downloaded file missing — retry the download",
                )
            }
            return
        }
        val assessment = pipeline.validate(
            file = file,
            candidate = ui.candidate,
            compatibility = ui.compatibility,
            compatibilitySubject = ui.compatibilitySubject,
            level = GateLevel.MANUAL,
        )
        validated.update { it + (packageName to assessment) }
        _state.update {
            it.copy(
                busyPackage = null,
                message = when (val d = assessment.decision) {
                    GateDecision.Allowed -> "Validated — ready to install"
                    is GateDecision.Blocked -> "Blocked: ${d.reasons.joinToString("; ")}"
                    is GateDecision.RequiresConfirmation ->
                        "Needs confirmation: ${d.reasons.joinToString("; ")}"
                },
            )
        }
        recompute()
    }

    /** User confirmed the outstanding gate reasons → install now. */
    fun confirmAndInstall(packageName: String) {
        val v = validated.value[packageName] ?: return
        if (v.decision !is GateDecision.RequiresConfirmation) {
            install(packageName)
            return
        }
        // Re-validate with confirmations accepted (per-artifact flags).
        val ui = findUi(packageName) ?: return
        viewModelScope.launch {
            _state.update { it.copy(busyPackage = packageName) }
            val revalidated = pipeline.validate(
                file = v.file,
                candidate = ui.candidate,
                compatibility = ui.compatibility,
                compatibilitySubject = ui.compatibilitySubject,
                level = GateLevel.MANUAL,
                certificateChangeApproved = true,
                unverifiedCompatibilityAccepted = true,
            )
            if (revalidated.decision == GateDecision.Allowed) {
                validated.update { it + (packageName to revalidated) }
                _state.update { it.copy(busyPackage = null) }
                install(packageName)
            } else {
                _state.update {
                    it.copy(
                        busyPackage = null,
                        message = "Still blocked: " +
                            (revalidated.decision as? GateDecision.Blocked)
                                ?.reasons?.joinToString("; ").orEmpty(),
                    )
                }
            }
        }
    }

    fun install(packageName: String) {
        val v = validated.value[packageName] ?: return
        if (v.decision != GateDecision.Allowed) {
            confirmAndInstall(packageName)
            return
        }
        if (!pipeline.canInstall()) {
            _state.update { it.copy(needsInstallPermission = true) }
            return
        }
        val ui = findUi(packageName) ?: return
        viewModelScope.launch {
            _state.update { it.copy(busyPackage = packageName, message = null) }
            val result = withContext(Dispatchers.IO) {
                pipeline.install(v.file, ui.candidate) { intent ->
                    _state.update { it.copy(pendingUserAction = intent) }
                }
            }
            _state.update {
                it.copy(
                    busyPackage = null,
                    message = when (result.kind) {
                        InstallResultKind.SUCCESS -> "Installed ${ui.candidate.available.name}"
                        InstallResultKind.CANCELLED -> "Installation cancelled"
                        InstallResultKind.PENDING_USER_ACTION -> "Waiting for your confirmation"
                        else -> "Install failed: ${result.message}"
                    },
                )
            }
            if (result.isSuccess) {
                validated.update { it - packageName }
                coordinator.clear(packageName)
                refresh() // observe installation results → refresh state
            }
        }
    }

    fun consumePendingUserAction() {
        _state.update { it.copy(pendingUserAction = null) }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun openInstallPermissionSettings(): android.content.Intent =
        pipeline.permissionSettingsIntent()

    fun dismissInstallPermission() {
        _state.update { it.copy(needsInstallPermission = false) }
    }

    private fun findUi(packageName: String): AvailableUpdateUi? =
        (_state.value.available + _state.value.blocked)
            .firstOrNull { it.candidate.available.packageName == packageName }

    private fun hasQueuedWork(): Boolean =
        queue.snapshot().any {
            it.state == app.taiyoshi.domain.updates.DownloadState.COMPLETED
        }

    companion object {
        fun factory(
            store: RepositoryStore,
            discovery: InstalledExtensionDiscovery,
            planner: UpdatePlanner,
            registry: CompatibilityRegistry,
            readerSelection: ReaderSelection,
            queue: DownloadQueue,
            coordinator: DownloadCoordinator,
            pipeline: UpdatePipeline,
            history: UpdateHistoryStore,
        ) = viewModelFactory {
            initializer {
                UpdateCenterViewModel(
                    store, discovery, planner, registry, readerSelection,
                    queue, coordinator, pipeline, history,
                )
            }
        }
    }
}
