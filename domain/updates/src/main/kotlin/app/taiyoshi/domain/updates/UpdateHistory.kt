package app.taiyoshi.domain.updates

import kotlinx.coroutines.flow.Flow

/**
 * One entry in the auditable update history. Every lifecycle transition
 * is recorded here so the user (and support) can see exactly what
 * happened — a download is never conflated with an installation.
 */
enum class UpdateEventKind {
    /** Accepted into the download queue. */
    QUEUED,
    /** APK bytes finished transferring (not yet validated). */
    DOWNLOADED,
    /** Validation gate evaluated — see [UpdateHistoryEntry.detail]. */
    VALIDATED,
    /** Validation gate blocked the artifact. */
    VALIDATION_FAILED,
    /** Handed to Android's PackageInstaller (user prompt may follow). */
    INSTALL_REQUESTED,
    /** PackageInstaller confirmed the new version is active. */
    INSTALLED,
    /** PackageInstaller reported a failure. */
    INSTALL_FAILED,
    /** User dismissed/cancelled before or during installation. */
    CANCELLED,
    /** Download failed permanently (retries exhausted / hard error). */
    DOWNLOAD_FAILED,
}

data class UpdateHistoryEntry(
    val id: Long = 0L,
    val packageName: String,
    val kind: UpdateEventKind,
    val detail: String,
    val at: Long,
)

/** Append-only history port; implementations persist transactionally. */
interface UpdateHistoryStore {
    suspend fun record(entry: UpdateHistoryEntry): Long

    fun observe(limit: Int = 200): Flow<List<UpdateHistoryEntry>>

    suspend fun latestFor(packageName: String): UpdateHistoryEntry?

    suspend fun clear()
}
