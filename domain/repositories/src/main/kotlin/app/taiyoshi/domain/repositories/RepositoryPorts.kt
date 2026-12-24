package app.taiyoshi.domain.repositories

import app.taiyoshi.core.common.TaiyoshiFailure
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

/** Outcome of [RepositoryManager.probe] — validates a URL without saving it. */
data class RepositoryProbe(
    val url: String,
    val format: RepositoryFormat,
    val name: String,
    val signingKeyFingerprint: String?,
    val extensionCount: Int,
)

/**
 * High-level source manager: add, remove, trust, probe, and refresh
 * repositories while guaranteeing last-known-good preservation on sync
 * failure.
 *
 * Format handling follows the ecosystem (Mihon's ExtensionStoreService
 * behaviour): a repository URL may point at a legacy array, a combined
 * index, a gzipped protobuf index, or a descriptor (`repo.json`) that
 * redirects to a v2 index. Probes try the canonical file names in
 * order and follow at most [MAX_FOLLOW] redirects, stopping early on
 * connection-level failures so an offline network costs one request,
 * not four.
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

    /**
     * Adds a repository after a successful [probe], rejecting URLs that
     * duplicate an already-configured repository by canonical URL or by
     * (name, signing-key fingerprint) identity.
     */
    suspend fun addProbedRepository(probe: RepositoryProbe): TaiyoshiResult<Repository> {
        val existing = store.getRepositories()
        val duplicate = existing.firstOrNull { it.id == RepositoryId.fromUrl(probe.url) }
            ?: existing.firstOrNull {
                it.signingKeyFingerprint != null &&
                    it.signingKeyFingerprint == probe.signingKeyFingerprint &&
                    it.name.equals(probe.name, ignoreCase = true)
            }
        if (duplicate != null) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation(
                    "Repository already configured: ${duplicate.name} (${duplicate.url})",
                    subject = duplicate.id.value,
                ),
            )
        }
        val added = addRepository(probe.url, probe.name)
        if (added is TaiyoshiResult.Error) return added
        val repo = (added as TaiyoshiResult.Success).value.copy(
            name = probe.name.ifBlank { added.value.name },
            signingKeyFingerprint = probe.signingKeyFingerprint,
        )
        store.upsertRepository(repo)
        return TaiyoshiResult.success(repo)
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
     * Fetches and decodes the repository document(s) behind [url]
     * without persisting anything. Used by the add-repository screen to
     * show format/name before the user confirms.
     */
    suspend fun probe(url: String): TaiyoshiResult<RepositoryProbe> {
        val normalized = normalizeUrl(url)
            ?: return TaiyoshiResult.failure(TaiyoshiFailure("Repository URL must be http(s) and absolute"))
        return when (val resolved = resolveIndex(normalized)) {
            is TaiyoshiResult.Error -> resolved
            is TaiyoshiResult.Success -> {
                val parsed = resolved.value.parsed
                TaiyoshiResult.success(
                    RepositoryProbe(
                        url = normalized,
                        format = parsed.format,
                        name = parsed.meta.name?.takeIf { it.isNotBlank() }
                            ?: hostOf(resolved.value.documentUrl),
                        signingKeyFingerprint = parsed.meta.signingKeyFingerprint,
                        extensionCount = parsed.extensions.size,
                    ),
                )
            }
        }
    }

    /**
     * Fetch → parse → validate → persist. On any failure the previous
     * last-known-good index stays in place and only `lastError` changes.
     * Cancellable: each network hop and parse step runs inside the
     * caller's coroutine, so cancelling the job aborts the sync.
     */
    suspend fun refresh(id: RepositoryId): RefreshOutcome {
        val repo = store.getRepository(id)
            ?: return RefreshOutcome.Failed(id, "Repository not found")
        if (!repo.enabled) {
            return RefreshOutcome.Failed(id, "Repository is disabled")
        }

        val now = clock.nowMillis()
        val resolved = when (val result = resolveIndex(repo.url)) {
            is TaiyoshiResult.Error -> {
                val reason = result.failure.message
                store.upsertRepository(repo.copy(lastAttemptAt = now, lastError = reason))
                return RefreshOutcome.Failed(id, reason)
            }
            is TaiyoshiResult.Success -> result.value
        }
        val parsed = resolved.parsed

        // Descriptor-only documents carry no extensions; resolveIndex
        // already followed index_v2, so an empty result here means the
        // repository genuinely published an empty index.
        val indexName = parsed.meta.name?.takeIf { it.isNotBlank() } ?: repo.name
        val validated = when (
            val result = validator.validate(
                id,
                indexName,
                parsed.extensions,
                signingKeyFingerprint = parsed.meta.signingKeyFingerprint,
            )
        ) {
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
                signingKeyFingerprint = parsed.meta.signingKeyFingerprint
                    ?: repo.signingKeyFingerprint,
                lastIndexFormat = parsed.format.name,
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

    // --- document resolution ------------------------------------------------

    private data class ResolvedDocument(
        val parsed: ParsedRepository,
        val documentUrl: String,
        val fetched: FetchedIndex,
    )

    /**
     * Tries the canonical document names for a repository URL (or the
     * exact file when one was given) and follows `index_v2` /
     * `extensionListUrl` redirects with a visited-set loop guard.
     */
    private suspend fun resolveIndex(url: String): TaiyoshiResult<ResolvedDocument> {
        val visited = HashSet<String>()
        var current = url
        var attempts = 0
        var lastFailure: TaiyoshiFailure? = null
        var lastTried = ArrayList<String>()

        while (attempts < MAX_FETCHES) {
            if (!visited.add(current)) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Repository redirect loop at $current", subject = current),
                )
            }
            attempts++
            val fetched = when (val result = fetcher.fetch(current)) {
                is TaiyoshiResult.Error -> {
                    val statusCode = (result.failure as? TaiyoshiFailure.Network)?.statusCode
                    val connectionLevel = statusCode == null &&
                        result.failure is TaiyoshiFailure.Network
                    if (connectionLevel) {
                        // Network is down (or cancelled): trying the
                        // remaining candidates would just repeat the
                        // same failure.
                        return result
                    }
                    lastFailure = result.failure
                    lastTried += current
                    current = nextCandidate(url, current) ?: break
                    continue
                }
                is TaiyoshiResult.Success -> result.value
            }

            val parsed = try {
                RepositoryIndexParser.parse(fetched)
            } catch (e: IndexParseException) {
                lastFailure = TaiyoshiFailure.Validation(e.message ?: "Invalid index document", subject = current)
                lastTried += current
                current = nextCandidate(url, current) ?: break
                continue
            }

            when {
                parsed.format == RepositoryFormat.REPO_DESCRIPTOR && parsed.indexV2Url != null -> {
                    current = parsed.indexV2Url!!
                    continue
                }
                parsed.format == RepositoryFormat.REPO_DESCRIPTOR -> {
                    // Legacy descriptor: the index lives next to it.
                    val sibling = current.removeSuffix("repo.json") + "index.min.json"
                    if (sibling != current) {
                        current = sibling
                        continue
                    }
                }
                parsed.extensions.isEmpty() && parsed.extensionListUrl != null -> {
                    current = parsed.extensionListUrl!!
                    continue
                }
                else -> {
                    return TaiyoshiResult.success(ResolvedDocument(parsed, current, fetched))
                }
            }

            lastFailure = TaiyoshiFailure.Validation("Descriptor has no index pointer", subject = current)
            lastTried += current
            current = nextCandidate(url, current) ?: break
        }

        val tried = lastTried.joinToString(", ").ifEmpty { url }
        return TaiyoshiResult.failure(
            lastFailure as? TaiyoshiFailure.Network
                ?: TaiyoshiFailure.Validation(
                    "No usable repository index found (tried: $tried)",
                    subject = url,
                ),
        )
    }

    /** Next canonical file name to try, or null when exhausted. */
    private fun nextCandidate(original: String, failed: String): String? {
        // An exact file URL has no fallbacks — the user pointed at a
        // specific document and a failure there is the real failure.
        if (KNOWN_FILES.any { original.endsWith(it) }) return null
        val list = candidateList(original)
        val idx = list.indexOf(failed)
        // failed == original (bare base URL) starts the candidate list;
        // otherwise resume after the candidate that just failed.
        return if (idx >= 0) list.getOrNull(idx + 1) else list.firstOrNull()
    }

    private fun candidateList(baseUrl: String): List<String> {
        if (KNOWN_FILES.any { baseUrl.endsWith(it) }) return listOf(baseUrl)
        val base = baseUrl.trimEnd('/')
        return CANDIDATE_FILES.map { "$base/$it" }
    }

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

    companion object {
        /** Canonical document names, probed in this order for base URLs. */
        val CANDIDATE_FILES = listOf("index.json", "index.min.json", "index.pb", "repo.json")
        val KNOWN_FILES = CANDIDATE_FILES

        /** Total fetch budget per resolve (candidates + redirects). */
        const val MAX_FETCHES = 6
    }
}
