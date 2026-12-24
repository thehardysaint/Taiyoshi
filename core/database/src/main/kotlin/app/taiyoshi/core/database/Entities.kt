package app.taiyoshi.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * Persistent state of a configured repository. Domain `Repository`
 * rows are mapped to/from these entities in the data layer.
 */
@Entity(tableName = "repositories")
data class RepositoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val userTrusted: Boolean,
    /** Newline-separated SHA-256 certificate fingerprints. */
    val trustedFingerprints: String,
    val lastGoodSyncAt: Long?,
    val lastAttemptAt: Long?,
    val lastError: String?,
    /** Index format detected at the last successful sync (RepositoryFormat.name). */
    val lastIndexFormat: String? = null,
    /** SHA-256 signing-key fingerprint published by the repository, when valid. */
    val signingKeyFingerprint: String? = null,
)

/**
 * One row per extension in a repository's last-known-good index.
 * Failed syncs never touch these rows — they survive as the fallback
 * catalog (transactional replace happens only after validation).
 */
@Entity(
    tableName = "cached_extensions",
    primaryKeys = ["repositoryId", "packageName"],
    indices = [Index("repositoryId"), Index("packageName")],
)
data class CachedExtensionEntity(
    val repositoryId: String,
    val packageName: String,
    val name: String,
    val language: String,
    val versionName: String,
    val versionCode: Long,
    val apkName: String,
    val nsfw: Boolean,
    /** Optional metadata — only populated when the index format provides it. */
    val description: String? = null,
    val iconUrl: String? = null,
    val apkUrl: String? = null,
    val extensionLib: String? = null,
    /** ContentWarning enum name (UNSPECIFIED/SAFE/MIXED/NSFW). */
    val contentWarning: String? = null,
    val signingKeyFingerprint: String? = null,
)

/** Sources belonging to a cached extension row. */
@Entity(
    tableName = "cached_sources",
    indices = [Index("repositoryId", "packageName")],
)
data class CachedSourceEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val repositoryId: String,
    val packageName: String,
    val sourceId: Long,
    val name: String,
    val language: String,
    val baseUrl: String?,
    /** Newline-separated mirror base URLs declared by the repository. */
    val mirrors: String? = null,
    val message: String? = null,
)

@Dao
interface RepositoryDao {
    @Query("SELECT * FROM repositories ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<RepositoryEntity>>

    @Query("SELECT * FROM repositories WHERE id = :id")
    suspend fun getById(id: String): RepositoryEntity?

    @Query("SELECT * FROM repositories ORDER BY name COLLATE NOCASE")
    suspend fun getAll(): List<RepositoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RepositoryEntity)

    @Query("DELETE FROM repositories WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE repositories SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)
}

@Dao
interface CachedExtensionDao {
    @Query("SELECT * FROM cached_extensions WHERE repositoryId = :repoId ORDER BY name COLLATE NOCASE")
    fun observeForRepository(repoId: String): Flow<List<CachedExtensionEntity>>

    @Query("SELECT * FROM cached_extensions WHERE repositoryId = :repoId ORDER BY name COLLATE NOCASE")
    suspend fun snapshotForRepository(repoId: String): List<CachedExtensionEntity>

    @Query("SELECT * FROM cached_extensions ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<CachedExtensionEntity>>

    @Query("SELECT * FROM cached_extensions WHERE packageName = :pkg")
    suspend fun getByPackage(pkg: String): List<CachedExtensionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(extensions: List<CachedExtensionEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSources(sources: List<CachedSourceEntity>)

    @Query("DELETE FROM cached_extensions WHERE repositoryId = :repoId")
    suspend fun deleteForRepository(repoId: String)

    @Query("DELETE FROM cached_sources WHERE repositoryId = :repoId")
    suspend fun deleteSourcesForRepository(repoId: String)

    @Query("SELECT * FROM cached_sources WHERE repositoryId = :repoId")
    suspend fun sourcesForRepository(repoId: String): List<CachedSourceEntity>

    @Query("SELECT * FROM cached_sources ORDER BY repositoryId")
    fun observeAllSources(): Flow<List<CachedSourceEntity>>

    @Query("SELECT * FROM cached_sources WHERE repositoryId = :repoId")
    fun observeSourcesForRepository(repoId: String): Flow<List<CachedSourceEntity>>

    @Query("SELECT * FROM cached_sources WHERE repositoryId = :repoId")
    suspend fun snapshotSourcesForRepository(repoId: String): List<CachedSourceEntity>

    /**
     * Atomically replaces a repository's cached index: the previous rows
     * are only removed once the new set is written inside one transaction.
     */
    @Transaction
    suspend fun replaceRepositoryIndex(
        repoId: String,
        extensions: List<CachedExtensionEntity>,
        sources: List<CachedSourceEntity>,
    ) {
        deleteForRepository(repoId)
        deleteSourcesForRepository(repoId)
        upsertAll(extensions)
        upsertSources(sources)
    }
}
