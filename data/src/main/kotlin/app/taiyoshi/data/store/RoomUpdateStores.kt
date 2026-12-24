package app.taiyoshi.data.store

import app.taiyoshi.core.database.DownloadQueueDao
import app.taiyoshi.core.database.DownloadQueueEntity
import app.taiyoshi.core.database.UpdateHistoryDao
import app.taiyoshi.core.database.UpdateHistoryEntity
import app.taiyoshi.domain.updates.DownloadQueueStore
import app.taiyoshi.domain.updates.DownloadState
import app.taiyoshi.domain.updates.DownloadTask
import app.taiyoshi.domain.updates.UpdateEventKind
import app.taiyoshi.domain.updates.UpdateHistoryEntry
import app.taiyoshi.domain.updates.UpdateHistoryStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Room-backed persistence for the download queue (full snapshots). */
class RoomDownloadQueueStore(
    private val dao: DownloadQueueDao,
) : DownloadQueueStore {

    override suspend fun load(): List<DownloadTask> =
        dao.getAll().mapNotNull { row ->
            val state = runCatching { DownloadState.valueOf(row.state) }.getOrNull()
                ?: return@mapNotNull null
            DownloadTask(
                packageName = row.packageName,
                url = row.url,
                state = state,
                bytesDownloaded = row.bytesDownloaded,
                totalBytes = row.totalBytes,
                attempts = row.attempts,
                nextAttemptAt = row.nextAttemptAt,
                lastError = row.lastError,
                updatedAt = row.updatedAt,
            )
        }

    override suspend fun save(tasks: List<DownloadTask>) {
        dao.replaceAll(tasks.map { task ->
            DownloadQueueEntity(
                packageName = task.packageName,
                url = task.url,
                state = task.state.name,
                bytesDownloaded = task.bytesDownloaded,
                totalBytes = task.totalBytes,
                attempts = task.attempts,
                nextAttemptAt = task.nextAttemptAt,
                lastError = task.lastError,
                updatedAt = task.updatedAt,
            )
        })
    }
}

/** Room-backed append-only update history. */
class RoomUpdateHistoryStore(
    private val dao: UpdateHistoryDao,
    private val now: () -> Long = System::currentTimeMillis,
) : UpdateHistoryStore {

    override suspend fun record(entry: UpdateHistoryEntry): Long =
        dao.insert(
            UpdateHistoryEntity(
                id = 0,
                packageName = entry.packageName,
                kind = entry.kind.name,
                detail = entry.detail,
                at = if (entry.at != 0L) entry.at else now(),
            ),
        )

    override fun observe(limit: Int): Flow<List<UpdateHistoryEntry>> =
        dao.observe(limit).map { rows ->
            rows.mapNotNull { row ->
                val kind = runCatching { UpdateEventKind.valueOf(row.kind) }.getOrNull()
                    ?: return@mapNotNull null
                UpdateHistoryEntry(
                    id = row.id,
                    packageName = row.packageName,
                    kind = kind,
                    detail = row.detail,
                    at = row.at,
                )
            }
        }

    override suspend fun latestFor(packageName: String): UpdateHistoryEntry? =
        dao.latestFor(packageName)?.let { row ->
            val kind = runCatching { UpdateEventKind.valueOf(row.kind) }.getOrNull()
                ?: return@let null
            UpdateHistoryEntry(
                id = row.id,
                packageName = row.packageName,
                kind = kind,
                detail = row.detail,
                at = row.at,
            )
        }

    override suspend fun clear() = dao.clear()
}
