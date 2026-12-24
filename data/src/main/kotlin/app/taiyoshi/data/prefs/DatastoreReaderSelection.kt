package app.taiyoshi.data.prefs

import app.taiyoshi.core.preferences.UserPreferences
import app.taiyoshi.domain.extensions.ReaderSelection
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/** [ReaderSelection] backed by DataStore via [UserPreferences]. */
class DatastoreReaderSelection(
    private val preferences: UserPreferences,
) : ReaderSelection {
    override fun observe(): Flow<String?> = preferences.selectedReaderPackage

    override suspend fun set(packageName: String?) {
        preferences.setSelectedReaderPackage(packageName)
    }

    override suspend fun get(): String? = preferences.selectedReaderPackage.first()
}
