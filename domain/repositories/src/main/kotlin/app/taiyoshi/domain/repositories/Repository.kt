package app.taiyoshi.domain.repositories

import app.taiyoshi.domain.extensions.AvailableExtension

/**
 * A configured extension repository. The id is a stable hash of the URL
 * so re-adding the same URL never duplicates rows.
 */
data class Repository(
    val id: RepositoryId,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    /** Certificates the user explicitly trusted for this repository. */
    val trustedFingerprints: Set<String> = emptySet(),
    /** True once the user has explicitly vouched for this repository. */
    val userTrusted: Boolean = false,
    /** Epoch millis of the last *successful* index sync. */
    val lastGoodSyncAt: Long? = null,
    val lastAttemptAt: Long? = null,
    val lastError: String? = null,
    /** Index format detected at the last successful sync (`RepositoryFormat.name`). */
    val lastIndexFormat: String? = null,
    /** SHA-256 signing-key fingerprint published by the repository, when valid. */
    val signingKeyFingerprint: String? = null,
) {
    val isTrusted: Boolean get() = userTrusted
}

@JvmInline
value class RepositoryId(val value: String) {
    override fun toString(): String = value

    companion object {
        fun fromUrl(url: String): RepositoryId {
            val normalized = url.trim().trimEnd('/')
            // FNV-1a 64-bit: stable, dependency-free, good enough for ids.
            var hash = -0x340d634b7d7fb13L
            for (b in normalized.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (b.toLong() and 0xFF)
                hash *= 0x100000001b3L
            }
            return RepositoryId(java.lang.Long.toUnsignedString(hash, 36))
        }
    }
}

/** A fetched, still-unvalidated index document. */
data class FetchedIndex(
    val repositoryId: RepositoryId,
    val url: String,
    val body: ByteArray,
    val fetchedAt: Long,
) {
    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

/** Result of parsing + validating an index document. */
data class ValidatedIndex(
    val repositoryId: RepositoryId,
    val repositoryName: String,
    val extensions: List<AvailableExtension>,
)

sealed interface RefreshOutcome {
    data class Updated(
        val repositoryId: RepositoryId,
        val extensionCount: Int,
        val at: Long,
    ) : RefreshOutcome

    data class Unchanged(val repositoryId: RepositoryId, val at: Long) : RefreshOutcome

    /** Sync failed — callers must keep serving the last-known-good index. */
    data class Failed(val repositoryId: RepositoryId, val reason: String) : RefreshOutcome
}
