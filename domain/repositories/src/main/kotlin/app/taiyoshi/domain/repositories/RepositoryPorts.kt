package app.taiyoshi.domain.repositories

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.extensions.AvailableExtension
import kotlinx.coroutines.flow.Flow

/**
 * Persistence port for repositories and their last-known-good indexes.
 * Implemented by the Room-backed store in the data module.
 */
interface RepositoryStore {
    fun observeRepositories(): Flow<List<Repository>>

    /** Snapshot used by bulk operations (e.g. refresh-all). */
    suspend fun getRepositories(): List<Repository>
    suspend fun getRepository(id: RepositoryId): Repository?
    suspend fun upsertRepository(repository: Repository)
    suspend fun deleteRepository(id: RepositoryId)

    /** Last successfully validated index, kept across failed syncs. */
    suspend fun getLastGoodIndex(id: RepositoryId): ValidatedIndex?
    suspend fun saveLastGoodIndex(index: ValidatedIndex)

    /**
     * Observable stream of the cached catalog (last-known-good indexes).
     * [repositoryId] limits the stream to one repository when non-null.
     */
    fun observeCachedExtensions(repositoryId: RepositoryId? = null): Flow<List<AvailableExtension>>
}

/** Network port for fetching raw index documents. */
interface IndexFetcher {
    suspend fun fetch(url: String): TaiyoshiResult<FetchedIndex>
}

/**
 * High-level source manager: add, remove, trust, and refresh repositories
 * while guaranteeing last-known-good preservation on sync failure.
 */
class RepositoryManager(
    private val store: RepositoryStore,
    private val fetcher: IndexFetcher,
    private val validator: RepositoryIndexValidator = RepositoryIndexValidator(),
    private val clock: app.taiyoshi.core.common.Clock = app.taiyoshi.core.common.Clock.System,
) {
    fun observeRepositories(): Flow<List<Repository>> = store.observeRepositories()

    suspend fun addRepository(url: String, name: String? = null): TaiyoshiResult<Repository> {
        val normalized = normalizeUrl(url)
            ?: return TaiyoshiResult.failure(TaiyoshiFailure("Repository URL must be http(s) and absolute"))
        val id = RepositoryId.fromUrl(normalized)
        val existing = store.getRepository(id)
        if (existing != null) {
            return TaiyoshiResult.success(existing)
        }
        val repository = Repository(
            id = id,
            name = name?.trim()?.takeIf { it.isNotEmpty() } ?: hostOf(normalized),
            url = normalized,
        )
        store.upsertRepository(repository)
        return TaiyoshiResult.success(repository)
    }

    suspend fun removeRepository(id: RepositoryId) = store.deleteRepository(id)

    suspend fun setEnabled(id: RepositoryId, enabled: Boolean) {
        val repo = store.getRepository(id) ?: return
        store.upsertRepository(repo.copy(enabled = enabled))
    }

    suspend fun setTrusted(id: RepositoryId, trusted: Boolean) {
        val repo = store.getRepository(id) ?: return
        store.upsertRepository(repo.copy(userTrusted = trusted))
    }

    /**
     * Fetch → parse → validate → persist. On any failure the previous
     * last-known-good index stays in place and only `lastError` changes.
     */
    suspend fun refresh(id: RepositoryId): RefreshOutcome {
        val repo = store.getRepository(id)
            ?: return RefreshOutcome.Failed(id, "Repository not found")
        if (!repo.enabled) {
            return RefreshOutcome.Failed(id, "Repository is disabled")
        }

        val now = clock.nowMillis()
        val fetched = when (val result = fetcher.fetch(repo.url)) {
            is TaiyoshiResult.Error -> {
                val reason = result.failure.message
                store.upsertRepository(repo.copy(lastAttemptAt = now, lastError = reason))
                return RefreshOutcome.Failed(id, reason)
            }
            is TaiyoshiResult.Success -> result.value
        }

        val parsed = try {
            RepositoryIndexParser.parse(fetched)
        } catch (e: IndexParseException) {
            store.upsertRepository(repo.copy(lastAttemptAt = now, lastError = e.message))
            return RefreshOutcome.Failed(id, e.message ?: "Invalid index document")
        }

        // Array-form indexes carry no repository name — fall back to the
        // configured name so validation never rejects a healthy repo.
        val indexName = parsed.name?.takeIf { it.isNotBlank() } ?: repo.name
        val validated = when (val result = validator.validate(id, indexName, parsed.extensions)) {
            is TaiyoshiResult.Error -> {
                store.upsertRepository(repo.copy(lastAttemptAt = now, lastError = result.failure.message))
                return RefreshOutcome.Failed(id, result.failure.message)
            }
            is TaiyoshiResult.Success -> result.value
        }

        val previous = store.getLastGoodIndex(id)
        store.saveLastGoodIndex(validated)
        store.upsertRepository(
            repo.copy(
                name = validated.repositoryName.ifBlank { repo.name },
                lastGoodSyncAt = now,
                lastAttemptAt = now,
                lastError = null,
            ),
        )
        return if (previous == null || previous.extensions != validated.extensions) {
            RefreshOutcome.Updated(id, validated.extensions.size, now)
        } else {
            RefreshOutcome.Unchanged(id, now)
        }
    }

    suspend fun refreshAll(): List<RefreshOutcome> =
        store.getRepositories().filter { it.enabled }.map { refresh(it.id) }

    private fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        val uri = try {
            java.net.URI(trimmed)
        } catch (_: Exception) {
            return null
        }
        if (uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) return null
        return trimmed
    }

    private fun hostOf(url: String): String = try {
        java.net.URI(url).host ?: url
    } catch (_: Exception) {
        url
    }

    private fun TaiyoshiFailure(message: String) =
        app.taiyoshi.core.common.TaiyoshiFailure.Validation(message)
}
