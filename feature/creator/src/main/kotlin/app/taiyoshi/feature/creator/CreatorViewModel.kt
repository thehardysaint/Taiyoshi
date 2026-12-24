package app.taiyoshi.feature.creator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.preferences.UserPreferences
import app.taiyoshi.domain.creator.ProjectStorage
import app.taiyoshi.domain.creator.build.BuildEndpoint
import app.taiyoshi.domain.creator.build.BuildOrchestrator
import app.taiyoshi.domain.creator.build.BuildProvider
import app.taiyoshi.domain.creator.build.BuildState
import app.taiyoshi.domain.creator.build.BuildStatus
import app.taiyoshi.domain.creator.extract.ExtractionEngine
import app.taiyoshi.domain.creator.extract.FullExtraction
import app.taiyoshi.domain.creator.extract.SelectorTestResult
import app.taiyoshi.domain.creator.generate.ProjectGenerator
import app.taiyoshi.domain.creator.net.SourceTester
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.Ecosystem
import app.taiyoshi.domain.creator.validate.ValidationReport
import app.taiyoshi.domain.creator.validate.ProjectValidator
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Guided-flow steps (M4 §9): create → … → build. */
enum class WizardStep(val label: String, val ordinalIndex: Int) {
    LIST("Projects", 0),
    DETAILS("1 · Details", 1),
    SOURCE("2 · Source", 2),
    SELECTORS("3 · Selectors", 3),
    TEST("4 · Test", 4),
    VALIDATE("5 · Validate", 5),
    REVIEW("6 · Review", 6),
    BUILD("7 · Build", 7),
}

data class CreatorUiState(
    val step: WizardStep = WizardStep.LIST,
    val projects: List<ProjectStorage.StoredProject> = emptyList(),
    /** Active draft (null on the project list screen). */
    val project: CreatorProject? = null,
    val dirty: Boolean = false,
    val saving: Boolean = false,
    /** Generic in-flight flag for test/generate/build operations. */
    val busy: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    // Validation
    val validation: ValidationReport? = null,
    // Request testing
    val testUrl: String = "",
    val testResponse: SourceTester.TestResponse? = null,
    val selectorProbe: String = "",
    val selectorResult: SelectorTestResult? = null,
    val extractionPreview: FullExtraction? = null,
    // Generation / review
    val generated: ProjectGenerator.GenerationResult? = null,
    val selectedFile: String? = null,
    // Build
    val buildStatus: BuildStatus? = null,
    val buildServiceUrlDraft: String = "",
    // History
    val history: List<ProjectStorage.HistoryEntry> = emptyList(),
    val exportedJson: String? = null,
)

/**
 * View-model for the Visual Extension Creator wizard.
 *
 * Responsibilities: stable-id project lifecycle (open/rename/duplicate/
 * delete/export-import), debounced autosave, per-step gating driven by
 * [ProjectValidator] (a step only advances when its fields have no
 * errors — the final gate is always a full build-ready report),
 * authorized request testing through the guarded [SourceTester],
 * extraction previews against the fetched HTML, generation through
 * [ProjectGenerator], and remote-first builds via [BuildOrchestrator]
 * (honest NOT_CONFIGURED when no service is set; success never
 * auto-publishes — the APK is downloaded, zip-checked and exported).
 *
 * [injectedScope] exists so unit tests can drive the VM without a
 * Main dispatcher.
 */
class CreatorViewModel(
    private val storage: ProjectStorage,
    private val tester: SourceTester,
    private val buildProvider: BuildProvider,
    private val buildEndpoint: BuildEndpoint,
    private val preferences: UserPreferences,
    private val exportDir: File,
    injectedScope: CoroutineScope? = null,
) : ViewModel() {

    private val scope: CoroutineScope = injectedScope ?: viewModelScope
    private val generator = ProjectGenerator()
    private val engine = ExtractionEngine()

    private val _state = MutableStateFlow(CreatorUiState())
    val state: StateFlow<CreatorUiState> = _state.asStateFlow()

    private var autosaveJob: Job? = null

    init {
        reloadProjects()
        scope.launch {
            preferences.buildServiceUrl.collect { url ->
                buildEndpoint.url = url
                if (_state.value.buildServiceUrlDraft.isEmpty() && url.isNotEmpty()) {
                    update { it.copy(buildServiceUrlDraft = url) }
                }
            }
        }
    }

    // ------------------------------------------------------------ list

    fun reloadProjects() {
        scope.launch {
            val projects = withContext(Dispatchers.IO) { storage.list() }
            update { it.copy(projects = projects) }
        }
    }

    fun newProject() {
        val draft = CreatorProject(
            id = UUID.randomUUID().toString(),
            name = "",
            packageName = "",
            language = "en",
            baseUrl = "",
            ecosystem = Ecosystem.TACHYOMI_API_1_6,
        )
        scope.launch {
            val created = withContext(Dispatchers.IO) { storage.create(draft) }
            when (created) {
                is TaiyoshiResult.Error -> update { it.copy(error = created.failure.message) }
                is TaiyoshiResult.Success -> {
                    reloadProjects()
                    update {
                        it.copy(
                            step = WizardStep.DETAILS,
                            project = created.value,
                            dirty = false,
                            validation = null,
                            generated = null,
                            testResponse = null,
                            extractionPreview = null,
                            buildStatus = null,
                            error = null,
                        )
                    }
                }
            }
        }
    }

    fun openProject(id: String) {
        scope.launch {
            when (val loaded = withContext(Dispatchers.IO) { storage.load(id) }) {
                is TaiyoshiResult.Error -> update { it.copy(error = loaded.failure.message) }
                is TaiyoshiResult.Success -> {
                    refreshHistory(id)
                    update {
                        it.copy(
                            step = WizardStep.DETAILS,
                            project = loaded.value,
                            dirty = false,
                            validation = null,
                            generated = null,
                            testResponse = null,
                            extractionPreview = null,
                            selectorResult = null,
                            buildStatus = null,
                            error = null,
                        )
                    }
                }
            }
        }
    }

    fun closeProject() {
        autosaveJob?.cancel()
        update {
            it.copy(
                step = WizardStep.LIST,
                project = null,
                dirty = false,
                validation = null,
                generated = null,
                testResponse = null,
                extractionPreview = null,
                buildStatus = null,
                error = null,
            )
        }
        reloadProjects()
    }

    fun renameProject(id: String, newName: String) {
        scope.launch {
            when (val res = withContext(Dispatchers.IO) { storage.rename(id, newName) }) {
                is TaiyoshiResult.Error -> update { it.copy(error = res.failure.message) }
                is TaiyoshiResult.Success -> {
                    update { s ->
                        if (s.project?.id == id) s.copy(project = res.value) else s
                    }
                    reloadProjects()
                    update { it.copy(message = "Renamed") }
                }
            }
        }
    }

    fun duplicateProject(id: String) {
        scope.launch {
            when (val res = withContext(Dispatchers.IO) { storage.duplicate(id) }) {
                is TaiyoshiResult.Error -> update { it.copy(error = res.failure.message) }
                is TaiyoshiResult.Success -> {
                    reloadProjects()
                    update { it.copy(message = "Duplicated as “${res.value.name}”") }
                }
            }
        }
    }

    fun deleteProject(id: String) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { storage.delete(id) }
            if (!ok) {
                update { it.copy(error = "Could not delete project") }
                return@launch
            }
            update { s ->
                val closing = s.project?.id == id
                s.copy(
                    project = if (closing) null else s.project,
                    step = if (closing) WizardStep.LIST else s.step,
                    message = "Project deleted",
                )
            }
            reloadProjects()
        }
    }

    fun exportProject() {
        val id = _state.value.project?.id ?: return
        scope.launch {
            when (val json = withContext(Dispatchers.IO) { storage.exportJson(id) }) {
                is TaiyoshiResult.Error -> update { it.copy(error = json.failure.message) }
                is TaiyoshiResult.Success -> {
                    val safe = (_state.value.project?.name ?: "project")
                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val target = File(exportDir, "$safe.taiyoshi.json")
                    val written = runCatching {
                        exportDir.mkdirs()
                        target.writeText(json.value)
                        target
                    }
                    update {
                        it.copy(
                            exportedJson = json.value,
                            message = written.fold(
                                { f -> "Exported ${f.length()} bytes to ${f.name}" },
                                { e -> "Export text ready (file write failed: ${e.message})" },
                            ),
                        )
                    }
                }
            }
        }
    }

    fun importProject(json: String) {
        scope.launch {
            when (val res = withContext(Dispatchers.IO) { storage.importJson(json) }) {
                is TaiyoshiResult.Error -> update { it.copy(error = res.failure.message) }
                is TaiyoshiResult.Success -> {
                    reloadProjects()
                    update {
                        it.copy(
                            message = "Imported “${res.value.name}”",
                            step = WizardStep.DETAILS,
                            project = res.value,
                            validation = null,
                            generated = null,
                        )
                    }
                }
            }
        }
    }

    fun consumeMessage() = update { it.copy(message = null) }
    fun clearError() = update { it.copy(error = null) }
    fun dismissExport() = update { it.copy(exportedJson = null) }

    fun refreshHistory(id: String) {
        scope.launch {
            val history = withContext(Dispatchers.IO) { storage.history(id) }
            update { it.copy(history = history) }
        }
    }

    fun restoreRevision(revision: Int) {
        val id = _state.value.project?.id ?: return
        scope.launch {
            when (val res = withContext(Dispatchers.IO) { storage.restore(id, revision) }) {
                is TaiyoshiResult.Error -> update { it.copy(error = res.failure.message) }
                is TaiyoshiResult.Success -> {
                    refreshHistory(id)
                    update { it.copy(project = res.value, message = "Restored revision $revision") }
                }
            }
        }
    }

    // ------------------------------------------------------- editing

    /**
     * Single mutation path for draft edits: updates the in-memory
     * project, marks it dirty, and schedules a debounced autosave
     * (M4 §1 autosave).
     */
    /** Plain state setter for UI-driven, non-persisted changes. */
    fun update(transform: (CreatorUiState) -> CreatorUiState) {
        _state.value = transform(_state.value)
    }

    fun editProject(transform: (CreatorProject) -> CreatorProject) {
        val current = _state.value.project ?: return
        val updated = transform(current)
        if (updated == current) return
        update {
            it.copy(
                project = updated,
                dirty = true,
                // Draft edits invalidate previous validation/generation.
                validation = null,
                generated = null,
                selectedFile = null,
            )
        }
        scheduleAutosave(updated)
    }

    private fun scheduleAutosave(project: CreatorProject) {
        autosaveJob?.cancel()
        autosaveJob = scope.launch {
            delay(AUTOSAVE_DELAY_MS)
            update { it.copy(saving = true) }
            when (val saved = withContext(Dispatchers.IO) { storage.save(project) }) {
                is TaiyoshiResult.Error -> update { it.copy(saving = false, error = saved.failure.message) }
                is TaiyoshiResult.Success -> {
                    val s = _state.value
                    val current = s.project
                    update {
                        if (current != null && current.copy(
                                revision = saved.value.revision,
                                updatedAt = saved.value.updatedAt,
                            ) == saved.value
                        ) {
                            it.copy(project = saved.value, dirty = false, saving = false)
                        } else {
                            // Newer edits arrived; their autosave is pending.
                            it.copy(saving = false)
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------- navigation

    fun selectStep(target: WizardStep) {
        val current = _state.value.step
        if (target == current) return
        if (target.ordinalIndex < current.ordinalIndex) {
            update { it.copy(step = target) }
            if (target == WizardStep.VALIDATE) runValidation()
            if (target == WizardStep.LIST) closeProject()
            return
        }
        // Forward: every intermediate step must pass its gate.
        var reached = current
        for (step in WizardStep.entries) {
            if (step.ordinalIndex <= current.ordinalIndex) continue
            if (step.ordinalIndex > target.ordinalIndex) break
            if (!gateFor(step)) {
                update { it.copy(step = reached, error = gateMessage(step)) }
                return
            }
            reached = step
        }
        enterStep(target)
    }

    fun nextStep() {
        val current = _state.value.step
        val next = WizardStep.entries.firstOrNull { it.ordinalIndex == current.ordinalIndex + 1 }
            ?: return
        if (!gateFor(next)) {
            update { it.copy(error = gateMessage(next)) }
            return
        }
        enterStep(next)
    }

    fun backStep() {
        val current = _state.value.step
        if (current == WizardStep.LIST) return
        val prev = WizardStep.entries.lastOrNull { it.ordinalIndex == current.ordinalIndex - 1 }
            ?: return
        if (prev == WizardStep.LIST) {
            closeProject()
        } else {
            update { it.copy(step = prev, error = null) }
            if (prev == WizardStep.VALIDATE) runValidation()
        }
    }

    private fun enterStep(step: WizardStep) {
        update { it.copy(step = step, error = null) }
        when (step) {
            WizardStep.VALIDATE -> runValidation()
            WizardStep.BUILD -> refreshBuildDraft()
            else -> Unit
        }
    }

    private fun refreshBuildDraft() {
        val url = _state.value.buildServiceUrlDraft
        if (url.isEmpty()) {
            scope.launch {
                preferences.buildServiceUrl.firstOrNull()?.let { current ->
                    update { it.copy(buildServiceUrlDraft = current) }
                }
            }
        }
    }

    /**
     * Per-step gating: a step's forward move is allowed only when the
     * validator reports no ERROR issues for that step's fields. The
     * VALIDATE→REVIEW gate is full build-ready (errors AND mandatory).
     */
    private fun gateFor(step: WizardStep): Boolean {
        val project = _state.value.project ?: return false
        return when (step) {
            WizardStep.LIST -> true
            WizardStep.DETAILS -> true
            WizardStep.SOURCE -> noErrors(project) { f -> f in SOURCE_FIELDS }
            WizardStep.SELECTORS -> noErrors(project) { f ->
                f == "extraction" || SELECTOR_PREFIXES.any { p -> f.startsWith(p) }
            }
            WizardStep.TEST -> true // advisory: never blocks the flow
            WizardStep.VALIDATE -> true
            WizardStep.REVIEW -> ProjectValidator.validate(project).isBuildReady
            WizardStep.BUILD -> _state.value.generated?.files?.isNotEmpty() == true
        }
    }

    private fun gateMessage(step: WizardStep): String = when (step) {
        WizardStep.SOURCE -> "Fix the source configuration errors first (see the Details step)."
        WizardStep.SELECTORS -> "Fix the extraction/selector errors first."
        WizardStep.REVIEW ->
            "Validation must be build-ready (no errors, all mandatory fields) before review."
        WizardStep.BUILD -> "Generate the project first (Review step)."
        else -> "Complete the previous step first."
    }

    private fun noErrors(project: CreatorProject, fieldMatches: (String) -> Boolean): Boolean =
        ProjectValidator.validate(project).errors.none { fieldMatches(it.field) }

    // ---------------------------------------------------- validation

    fun runValidation() {
        val project = _state.value.project ?: return
        scope.launch {
            val report = withContext(Dispatchers.Default) { ProjectValidator.validate(project) }
            update { it.copy(validation = report) }
        }
    }

    // -------------------------------------------------------- testing

    fun setTestUrl(url: String) = update { it.copy(testUrl = url) }
    fun setSelectorProbe(selector: String) = update { it.copy(selectorProbe = selector) }
    fun setBuildServiceUrlDraft(url: String) = update { it.copy(buildServiceUrlDraft = url) }

    fun runRequestTest() {
        val url = _state.value.testUrl.trim()
        if (url.isEmpty()) {
            update { it.copy(error = "Enter a URL to test") }
            return
        }
        update { it.copy(busy = true, error = null) }
        scope.launch {
            when (val res = tester.fetch(url)) {
                is TaiyoshiResult.Error -> update { it.copy(busy = false, error = res.failure.message) }
                is TaiyoshiResult.Success -> update {
                    it.copy(busy = false, testResponse = res.value, selectorResult = null, extractionPreview = null)
                }
            }
        }
    }

    fun runSelectorProbe() {
        val html = _state.value.testResponse?.bodyPreview
        val selector = _state.value.selectorProbe.trim()
        when {
            html == null -> update { it.copy(error = "Run a request test first") }
            selector.isEmpty() -> update { it.copy(error = "Enter a CSS selector to probe") }
            else -> {
                val result = tester.testSelector(html, selector)
                update { it.copy(selectorResult = result, error = null) }
            }
        }
    }

    /**
     * Runs the project's extraction rules against the HTML fetched in
     * the test step (details/chapters/pages sections see that document;
     * the list section is skipped unless the URL was a listing page —
     * which the preview makes visible via missing sections).
     */
    fun runExtractionPreview() {
        val project = _state.value.project ?: return
        val config = project.extraction
        val html = _state.value.testResponse?.bodyPreview
        when {
            config == null -> update { it.copy(error = "Configure extraction rules first") }
            html == null -> update { it.copy(error = "Run a request test first") }
            else -> {
                update { it.copy(busy = true, error = null) }
                scope.launch {
                    val full = withContext(Dispatchers.Default) {
                        engine.extractAll(
                            listHtml = html,
                            detailsHtml = html,
                            chaptersHtml = html,
                            pagesHtml = html,
                            baseUrl = project.baseUrl,
                            config = config,
                        )
                    }
                    update { it.copy(busy = false, extractionPreview = full) }
                }
            }
        }
    }

    // ---------------------------------------------------- generation

    fun generateProject() {
        val project = _state.value.project ?: return
        update { it.copy(busy = true, error = null) }
        scope.launch {
            val result = withContext(Dispatchers.Default) { generator.generate(project) }
            update {
                it.copy(
                    busy = false,
                    generated = result,
                    selectedFile = result.files.keys.sorted().firstOrNull(),
                    message = if (result.files.isNotEmpty()) {
                        "Generated ${result.files.size} files"
                    } else null,
                    error = if (result.files.isEmpty()) {
                        "Generation blocked — fix the validation errors first"
                    } else null,
                )
            }
        }
    }

    fun selectGeneratedFile(path: String) = update { it.copy(selectedFile = path) }

    // --------------------------------------------------------- build

    fun saveBuildServiceUrl() {
        val url = _state.value.buildServiceUrlDraft.trim()
        scope.launch {
            preferences.setBuildServiceUrl(url)
            buildEndpoint.url = url
            update { it.copy(message = if (url.isEmpty()) "Build service cleared" else "Build service saved") }
        }
    }

    fun runBuild() {
        val project = _state.value.project ?: return
        val files = _state.value.generated?.files
        if (files == null || files.isEmpty()) {
            update { it.copy(error = "Generate the project first") }
            return
        }
        update { it.copy(busy = true, error = null, buildStatus = null) }
        scope.launch {
            val orchestrator = BuildOrchestrator(buildProvider)
            // Providers are blocking-by-design; keep them off the main
            // thread so progress polls never freeze the UI.
            val result = withContext(Dispatchers.IO) {
                orchestrator.build(project.id, files) { status ->
                    update { it.copy(buildStatus = status) }
                }
            }
            update {
                it.copy(
                    busy = false,
                    buildStatus = result.getOrNull() ?: it.buildStatus,
                    message = when (val s = result.getOrNull()) {
                        null -> null
                        else -> when (s.state) {
                            BuildState.SUCCEEDED -> "Build succeeded — download the APK below"
                            BuildState.FAILED -> "Build failed — see the logs"
                            BuildState.NOT_CONFIGURED -> s.message
                            else -> null
                        }
                    },
                    error = when (result) {
                        is TaiyoshiResult.Error -> result.failure.message
                        else -> null
                    },
                )
            }
        }
    }

    fun downloadBuildArtifact() {
        val buildId = _state.value.buildStatus?.buildId ?: return
        val name = (_state.value.project?.name ?: "extension")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        update { it.copy(busy = true, error = null) }
        scope.launch {
            val target = withContext(Dispatchers.IO) {
                exportDir.mkdirs()
                File(exportDir, "$name.apk")
            }
            val result = withContext(Dispatchers.IO) { buildProvider.download(buildId, target) }
            when (result) {
                is TaiyoshiResult.Error -> update { it.copy(busy = false, error = result.failure.message) }
                is TaiyoshiResult.Success -> update {
                    it.copy(
                        busy = false,
                        message = "APK verified and exported: ${result.value.name} " +
                            "(${result.value.length()} bytes) — install only after you inspect it",
                    )
                }
            }
        }
    }

    // ------------------------------------------------------- plumbing

    companion object {
        const val AUTOSAVE_DELAY_MS = 600L

        private val SOURCE_FIELDS = setOf(
            "searchUrlPattern", "popular", "latest", "capabilities",
            "extensionVersionCode", "extensionVersionName",
        )
        private val SELECTOR_PREFIXES = listOf(
            "list.", "details.", "chapters.", "pages.",
        )

        fun factory(
            storage: ProjectStorage,
            tester: SourceTester,
            buildProvider: BuildProvider,
            buildEndpoint: BuildEndpoint,
            preferences: UserPreferences,
            exportDir: File,
        ) = viewModelFactory {
            initializer {
                CreatorViewModel(
                    storage = storage,
                    tester = tester,
                    buildProvider = buildProvider,
                    buildEndpoint = buildEndpoint,
                    preferences = preferences,
                    exportDir = exportDir,
                )
            }
        }
    }
}
