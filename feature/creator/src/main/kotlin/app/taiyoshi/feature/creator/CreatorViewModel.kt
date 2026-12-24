package app.taiyoshi.feature.creator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.CreatorMode
import app.taiyoshi.domain.creator.ExtensionProjectDescriptor
import app.taiyoshi.domain.creator.ProjectDescriptorValidator
import app.taiyoshi.domain.creator.ProjectStorage
import app.taiyoshi.domain.creator.SourceDefinition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CreatorStage { MODE_SELECT, VISUAL_BUILDER, DEVELOPER_STUDIO }

data class CreatorUiState(
    val stage: CreatorStage = CreatorStage.MODE_SELECT,
    // Visual builder form
    val displayName: String = "",
    val slug: String = "",
    val language: String = "en",
    val sourceName: String = "",
    val sourceUrl: String = "",
    val isCreating: Boolean = false,
    val formError: String? = null,
    val createdMessage: String? = null,
    // Developer studio
    val projects: List<ProjectStorage.StoredProject> = emptyList(),
    val selectedProject: ProjectStorage.StoredProject? = null,
    val projectTree: List<Pair<String, Long>> = emptyList(),
)

class CreatorViewModel(
    private val storage: ProjectStorage,
) : ViewModel() {

    private val _state = MutableStateFlow(CreatorUiState())
    val state: StateFlow<CreatorUiState> = _state.asStateFlow()

    init {
        reloadProjects()
    }

    fun selectStage(stage: CreatorStage) {
        _state.value = _state.value.copy(stage = stage, formError = null, createdMessage = null)
        if (stage == CreatorStage.DEVELOPER_STUDIO) reloadProjects()
    }

    fun setDisplayName(value: String) = _state.copy2 { it.copy(displayName = value) }

    fun setSlug(value: String) = _state.copy2 { it.copy(slug = value.lowercase()) }

    fun setLanguage(value: String) = _state.copy2 { it.copy(language = value.lowercase()) }

    fun setSourceName(value: String) = _state.copy2 { it.copy(sourceName = value) }

    fun setSourceUrl(value: String) = _state.copy2 { it.copy(sourceUrl = value) }

    fun createProject() {
        val s = _state.value
        if (s.isCreating) return
        val descriptor = ExtensionProjectDescriptor(
            displayName = s.displayName.trim(),
            slug = s.slug.trim(),
            language = s.language.trim(),
            mode = CreatorMode.VISUAL,
            sources = listOf(
                SourceDefinition(
                    id = 1L,
                    name = s.sourceName.trim().ifEmpty { s.displayName.trim() },
                    language = s.language.trim(),
                    baseUrl = s.sourceUrl.trim(),
                ),
            ),
        )
        when (val validation = ProjectDescriptorValidator.validate(descriptor)) {
            is TaiyoshiResult.Error -> {
                _state.copy2 { it.copy(formError = validation.failure.message) }
            }
            is TaiyoshiResult.Success -> {
                viewModelScope.launch {
                    _state.copy2 { it.copy(isCreating = true, formError = null) }
                    val result = withContext(Dispatchers.IO) { storage.create(validation.value) }
                    when (result) {
                        is TaiyoshiResult.Error -> _state.copy2 {
                            it.copy(isCreating = false, formError = result.failure.message)
                        }
                        is TaiyoshiResult.Success -> {
                            reloadProjects()
                            _state.copy2 {
                                it.copy(
                                    isCreating = false,
                                    createdMessage = "Project created at ${result.value.rootPath}",
                                    displayName = "",
                                    slug = "",
                                    sourceName = "",
                                    sourceUrl = "",
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun openProject(slug: String) {
        val project = _state.value.projects.firstOrNull { it.slug == slug } ?: return
        viewModelScope.launch {
            val tree = withContext(Dispatchers.IO) { storage.readFileTree(slug) }
            _state.copy2 { it.copy(selectedProject = project, projectTree = tree) }
        }
    }

    fun closeProject() {
        _state.copy2 { it.copy(selectedProject = null, projectTree = emptyList()) }
    }

    fun deleteProject(slug: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { storage.delete(slug) }
            reloadProjects()
            _state.copy2 {
                if (it.selectedProject?.slug == slug) {
                    it.copy(selectedProject = null, projectTree = emptyList())
                } else it
            }
        }
    }

    fun consumeMessage() {
        _state.copy2 { it.copy(createdMessage = null) }
    }

    private fun reloadProjects() {
        viewModelScope.launch {
            val projects = withContext(Dispatchers.IO) { storage.list() }
            _state.copy2 { it.copy(projects = projects) }
        }
    }

    private fun MutableStateFlow<CreatorUiState>.copy2(
        transform: (CreatorUiState) -> CreatorUiState,
    ) {
        value = transform(value)
    }

    companion object {
        fun factory(storage: ProjectStorage) = viewModelFactory {
            initializer { CreatorViewModel(storage) }
        }
    }
}
