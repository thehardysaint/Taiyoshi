package app.taiyoshi.core.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
    val buildServiceUrl: Flow<String> =
        context.dataStore.data.map { it[KEY_BUILD_SERVICE_URL] ?: "" }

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

    suspend fun setBuildServiceUrl(url: String) {
        context.dataStore.edit { prefs ->
            if (url.isBlank()) prefs.remove(KEY_BUILD_SERVICE_URL)
            else prefs[KEY_BUILD_SERVICE_URL] = url.trim()
        }
    }

    // --- Milestone 3: updater settings ------------------------------------

    /** Automatic update checks (WorkManager periodic worker). */
    val autoUpdateChecks: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_AUTO_UPDATE_CHECKS] ?: true }

    suspend fun setAutoUpdateChecks(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_UPDATE_CHECKS] = enabled }
    }

    /** Check frequency in hours (6, 12, 24). */
    val updateCheckIntervalHours: Flow<Long> =
        context.dataStore.data.map { it[KEY_UPDATE_CHECK_INTERVAL] ?: 12L }

    suspend fun setUpdateCheckIntervalHours(hours: Long) {
        context.dataStore.edit { it[KEY_UPDATE_CHECK_INTERVAL] = hours }
    }

    /** Wi-Fi-only applies to AUTOMATIC downloads; manual taps bypass it. */
    val wifiOnlyDownloads: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_WIFI_ONLY_DOWNLOADS] ?: false }

    suspend fun setWifiOnlyDownloads(enabled: Boolean) {
        context.dataStore.edit { it[KEY_WIFI_ONLY_DOWNLOADS] = enabled }
    }

    /** Download concurrency 1..4 (default 2). */
    val downloadConcurrency: Flow<Int> =
        context.dataStore.data.map { (it[KEY_DOWNLOAD_CONCURRENCY] ?: 2).coerceIn(1, 4) }

    suspend fun setDownloadConcurrency(value: Int) {
        context.dataStore.edit { it[KEY_DOWNLOAD_CONCURRENCY] = value.coerceIn(1, 4) }
    }

    /** Notify when automatic checks find updates. */
    val updateNotifications: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_UPDATE_NOTIFICATIONS] ?: true }

    suspend fun setUpdateNotifications(enabled: Boolean) {
        context.dataStore.edit { it[KEY_UPDATE_NOTIFICATIONS] = enabled }
    }

    /** Automatically download (never install) eligible updates. */
    val autoDownloadUpdates: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_AUTO_DOWNLOAD] ?: false }

    suspend fun setAutoDownloadUpdates(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_DOWNLOAD] = enabled }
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
        private val KEY_BUILD_SERVICE_URL = stringPreferencesKey("build_service_url")
        private val KEY_SELECTED_READER = stringPreferencesKey("selected_reader_package")
        private val KEY_AUTO_UPDATE_CHECKS = booleanPreferencesKey("auto_update_checks")
        private val KEY_UPDATE_CHECK_INTERVAL = longPreferencesKey("update_check_interval_hours")
        private val KEY_WIFI_ONLY_DOWNLOADS = booleanPreferencesKey("wifi_only_downloads")
        private val KEY_DOWNLOAD_CONCURRENCY = intPreferencesKey("download_concurrency")
        private val KEY_UPDATE_NOTIFICATIONS = booleanPreferencesKey("update_notifications")
        private val KEY_AUTO_DOWNLOAD = booleanPreferencesKey("auto_download_updates")
    }
}
