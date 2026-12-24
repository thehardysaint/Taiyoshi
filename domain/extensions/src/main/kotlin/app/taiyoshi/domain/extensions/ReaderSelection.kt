package app.taiyoshi.domain.extensions

import kotlinx.coroutines.flow.Flow

/**
 * Port for the user's manual reader choice. Android package visibility
 * can hide installed readers in edge cases, so the user may always
 * select one explicitly; automatic detection stays the default when
 * available.
 */
interface ReaderSelection {
    /** Currently selected reader package; null = automatic. */
    fun observe(): Flow<String?>

    suspend fun set(packageName: String?)

    suspend fun get(): String?
}
