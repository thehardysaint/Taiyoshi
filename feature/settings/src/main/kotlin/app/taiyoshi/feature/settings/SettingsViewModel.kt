package app.taiyoshi.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.taiyoshi.core.preferences.UserPreferences
import app.taiyoshi.core.security.NativeEngine
import app.taiyoshi.domain.repositories.BackgroundRefreshScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val themeMode: String = UserPreferences.THEME_SYSTEM,
    val dynamicColor: Boolean = false,
    val checkUpdatesOnStart: Boolean = true,
    val refreshReposOnStart: Boolean = true,
    val backgroundRefresh: Boolean = true,
    val nativeEngineAvailable: Boolean = false,
    val nativeEngineVersion: String = "…",
)

class SettingsViewModel(
    private val preferences: UserPreferences,
    private val scheduler: BackgroundRefreshScheduler,
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            preferences.themeMode.collect { mode ->
                _state.update { it.copy(themeMode = mode) }
            }
        }
        viewModelScope.launch {
            preferences.dynamicColor.collect { value ->
                _state.update { it.copy(dynamicColor = value) }
            }
        }
        viewModelScope.launch {
            preferences.checkUpdatesOnStart.collect { value ->
                _state.update { it.copy(checkUpdatesOnStart = value) }
            }
        }
        viewModelScope.launch {
            preferences.refreshReposOnStart.collect { value ->
                _state.update { it.copy(refreshReposOnStart = value) }
            }
        }
        viewModelScope.launch {
            preferences.backgroundRefreshEnabled.collect { value ->
                _state.update { it.copy(backgroundRefresh = value) }
            }
        }
        _state.update {
            it.copy(
                nativeEngineAvailable = NativeEngine.available,
                nativeEngineVersion = NativeEngine.version,
            )
        }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { preferences.setThemeMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { preferences.setDynamicColor(enabled) }
    }

    fun setCheckUpdatesOnStart(enabled: Boolean) {
        viewModelScope.launch { preferences.setCheckUpdatesOnStart(enabled) }
    }

    fun setRefreshReposOnStart(enabled: Boolean) {
        viewModelScope.launch { preferences.setRefreshReposOnStart(enabled) }
    }

    fun setBackgroundRefresh(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setBackgroundRefreshEnabled(enabled)
            if (enabled) scheduler.schedule() else scheduler.cancel()
        }
    }

    companion object {
        fun factory(
            preferences: UserPreferences,
            scheduler: BackgroundRefreshScheduler,
        ) = viewModelFactory {
            initializer { SettingsViewModel(preferences, scheduler) }
        }
    }
}
