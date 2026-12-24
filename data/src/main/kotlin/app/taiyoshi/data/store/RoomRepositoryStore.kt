package app.taiyoshi.data.store

import app.taiyoshi.core.database.CachedExtensionDao
import app.taiyoshi.core.database.CachedExtensionEntity
import app.taiyoshi.core.database.CachedSourceEntity
import app.taiyoshi.core.database.RepositoryDao
import app.taiyoshi.core.database.RepositoryEntity
import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.ExtensionSource
import app.taiyoshi.domain.repositories.FetchedIndex
import app.taiyoshi.domain.repositories.Repository
import app.taiyoshi.domain.repositories.RepositoryId
import app.taiyoshi.domain.repositories.RepositoryStore
import app.taiyoshi.domain.repositories.ValidatedIndex
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/**
 * Room-backed implementation of the repository persistence port.
 * Mapping stays in the data layer; the domain never sees entities.
 */
class RoomRepositoryStore(
    private val repositoryDao: RepositoryDao,
    private val extensionDao: CachedExtensionDao,
) : RepositoryStore {

    override fun observeRepositories(): Flow<List<Repository>> =
        repositoryDao.observeAll().map { list -> list.map(::toDomain) }

    override suspend fun getRepositories(): List<Repository> =
        repositoryDao.getAll().map(::toDomain)

    override suspend fun getRepository(id: RepositoryId): Repository? =
        repositoryDao.getById(id.value)?.let(::toDomain)

    override suspend fun upsertRepository(repository: Repository) {
        repositoryDao.upsert(toEntity(repository))
    }

    override suspend fun deleteRepository(id: RepositoryId) {
        repositoryDao.delete(id.value)
        extensionDao.deleteForRepository(id.value)
        extensionDao.deleteSourcesForRepository(id.value)
    }

    override suspend fun getLastGoodIndex(id: RepositoryId): ValidatedIndex? {
        val repo = repositoryDao.getById(id.value) ?: return null
        val rows = extensionDao.snapshotForRepository(id.value)
        if (rows.isEmpty()) return null
        val sources = extensionDao.snapshotSourcesForRepository(id.value).groupBy { it.packageName }
        return ValidatedIndex(
            repositoryId = id,
            repositoryName = repo.name,
            extensions = rows.map { toAvailable(it, sources[it.packageName].orEmpty()) },
        )
    }

    override suspend fun saveLastGoodIndex(index: ValidatedIndex) {
        val extensions = index.extensions.map { ext ->
            CachedExtensionEntity(
                repositoryId = index.repositoryId.value,
                packageName = ext.packageName,
                name = ext.name,
                language = ext.language,
                versionName = ext.versionName,
                versionCode = ext.versionCode,
                apkName = ext.apkName,
                nsfw = ext.nsfw,
                description = ext.description,
                iconUrl = ext.iconUrl,
                apkUrl = ext.apkUrl,
                extensionLib = ext.extensionLib,
                contentWarning = ext.contentWarning.name,
                signingKeyFingerprint = ext.signingKeyFingerprint,
            )
        }
        val sources = index.extensions.flatMap { ext ->
            ext.sources.map { src ->
                CachedSourceEntity(
                    repositoryId = index.repositoryId.value,
                    packageName = ext.packageName,
                    sourceId = src.id,
                    name = src.name,
                    language = src.language,
                    baseUrl = src.baseUrl,
                    mirrors = src.mirrors.joinToString("\n").takeIf { it.isNotEmpty() },
                    message = src.message,
                )
            }
        }
        extensionDao.replaceRepositoryIndex(index.repositoryId.value, extensions, sources)
    }

    override fun observeCachedExtensions(repositoryId: RepositoryId?): Flow<List<AvailableExtension>> {
        val extFlow = repositoryId
            ?.let { extensionDao.observeForRepository(it.value) }
            ?: extensionDao.observeAll()
        val srcFlow = repositoryId
            ?.let { extensionDao.observeSourcesForRepository(it.value) }
            ?: extensionDao.observeAllSources()
        return combine(extFlow, srcFlow) { extensions, sources ->
            val sourcesByPackage = sources.groupBy { it.packageName }
            extensions.map { row ->
                toAvailable(row, sourcesByPackage[row.packageName].orEmpty())
            }
        }
    }

    private fun toAvailable(
        row: CachedExtensionEntity,
        sources: List<CachedSourceEntity>,
    ): AvailableExtension = AvailableExtension(
        packageName = row.packageName,
        name = row.name,
        language = row.language,
        versionName = row.versionName,
        versionCode = row.versionCode,
        apkName = row.apkName,
        repositoryId = row.repositoryId,
        nsfw = row.nsfw,
        description = row.description,
        apkUrl = row.apkUrl,
        iconUrl = row.iconUrl,
        extensionLib = row.extensionLib,
        contentWarning = app.taiyoshi.domain.extensions.ContentWarning.valueOf(
            row.contentWarning ?: "UNSPECIFIED",
        ),
        signingKeyFingerprint = row.signingKeyFingerprint,
        sources = sources.map { s ->
            ExtensionSource(
                id = s.sourceId,
                name = s.name,
                language = s.language,
                baseUrl = s.baseUrl,
                mirrors = s.mirrors?.split('\n')?.filter { it.isNotBlank() }.orEmpty(),
                message = s.message,
            )
        },
    )

    private fun toDomain(entity: RepositoryEntity): Repository = Repository(
        id = RepositoryId(entity.id),
        name = entity.name,
        url = entity.url,
        enabled = entity.enabled,
        trustedFingerprints = entity.trustedFingerprints
            .split('\n')
            .filter { it.isNotBlank() }
            .toSet(),
        userTrusted = entity.userTrusted,
        lastGoodSyncAt = entity.lastGoodSyncAt,
        lastAttemptAt = entity.lastAttemptAt,
        lastError = entity.lastError,
        lastIndexFormat = entity.lastIndexFormat,
        signingKeyFingerprint = entity.signingKeyFingerprint,
    )

    private fun toEntity(repository: Repository): RepositoryEntity = RepositoryEntity(
        id = repository.id.value,
        name = repository.name,
        url = repository.url,
        enabled = repository.enabled,
        userTrusted = repository.userTrusted,
        trustedFingerprints = repository.trustedFingerprints.joinToString("\n"),
        lastGoodSyncAt = repository.lastGoodSyncAt,
        lastAttemptAt = repository.lastAttemptAt,
        lastError = repository.lastError,
        lastIndexFormat = repository.lastIndexFormat,
        signingKeyFingerprint = repository.signingKeyFingerprint,
    )
}
