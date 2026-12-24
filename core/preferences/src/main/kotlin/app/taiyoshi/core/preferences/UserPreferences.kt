package app.taiyoshi.core.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "taiyoshi_preferences")

/**
 * Typed access to user preferences. Values are exposed as Flows so the
 * UI can recompose when settings change; the theme mode is stored as a
 * string because design-system enums must not leak into this module.
 */
class UserPreferences(private val context: Context) {

    val themeMode: Flow<String> = context.dataStore.data.map { it[KEY_THEME_MODE] ?: THEME_SYSTEM }
    val dynamicColor: Flow<Boolean> = context.dataStore.data.map { it[KEY_DYNAMIC_COLOR] ?: false }
    val checkUpdatesOnStart: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_CHECK_UPDATES_ON_START] ?: true }
    val refreshReposOnStart: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_REFRESH_REPOS_ON_START] ?: true }
    val backgroundRefreshEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_BACKGROUND_REFRESH] ?: true }
    val lastUpdateCheckAt: Flow<Long> =
        context.dataStore.data.map { it[KEY_LAST_UPDATE_CHECK] ?: 0L }

    suspend fun setThemeMode(mode: String) {
        require(mode in setOf(THEME_SYSTEM, THEME_LIGHT, THEME_DARK))
        context.dataStore.edit { it[KEY_THEME_MODE] = mode }
    }

    // Block bodies (not `= dataStore.edit { … }`) so the public return
    // type stays Unit — an expression body would expose datastore's
    // Preferences type and force every consumer onto the datastore cp.
    suspend fun setDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[KEY_DYNAMIC_COLOR] = enabled }
    }

    suspend fun setCheckUpdatesOnStart(enabled: Boolean) {
        context.dataStore.edit { it[KEY_CHECK_UPDATES_ON_START] = enabled }
    }

    suspend fun setRefreshReposOnStart(enabled: Boolean) {
        context.dataStore.edit { it[KEY_REFRESH_REPOS_ON_START] = enabled }
    }

    suspend fun setBackgroundRefreshEnabled(enabled: Boolean) {
        context.dataStore.edit { it[KEY_BACKGROUND_REFRESH] = enabled }
    }

    suspend fun setLastUpdateCheckAt(millis: Long) {
        context.dataStore.edit { it[KEY_LAST_UPDATE_CHECK] = millis }
    }

    /**
     * Manually selected reader package (null = automatic detection).
     * Used when Android package visibility hides installed readers.
     */
    val selectedReaderPackage: Flow<String?> =
        context.dataStore.data.map { it[KEY_SELECTED_READER] }

    suspend fun setSelectedReaderPackage(packageName: String?) {
        context.dataStore.edit { prefs ->
            if (packageName == null) prefs.remove(KEY_SELECTED_READER)
            else prefs[KEY_SELECTED_READER] = packageName
        }
    }

    companion object {
        const val THEME_SYSTEM = "system"
        const val THEME_LIGHT = "light"
        const val THEME_DARK = "dark"

        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        private val KEY_CHECK_UPDATES_ON_START = booleanPreferencesKey("check_updates_on_start")
        private val KEY_REFRESH_REPOS_ON_START = booleanPreferencesKey("refresh_repos_on_start")
        private val KEY_BACKGROUND_REFRESH = booleanPreferencesKey("background_refresh")
        private val KEY_LAST_UPDATE_CHECK = longPreferencesKey("last_update_check_at")
        private val KEY_SELECTED_READER = stringPreferencesKey("selected_reader_package")
    }
}
