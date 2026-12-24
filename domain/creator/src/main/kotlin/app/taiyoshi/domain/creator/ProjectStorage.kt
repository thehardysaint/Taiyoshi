package app.taiyoshi.domain.creator

import app.taiyoshi.core.common.TaiyoshiResult

/**
 * Persistence port for creator projects. The Android implementation
 * writes under `<filesDir>/projects`; tests use an in-memory fake.
 */
interface ProjectStorage {

    data class StoredProject(
        val slug: String,
        val rootPath: String,
        val fileCount: Int,
        val modifiedAt: Long,
    )

    fun create(descriptor: ExtensionProjectDescriptor): TaiyoshiResult<StoredProject>

    fun list(): List<StoredProject>

    fun delete(slug: String): Boolean

    /** Relative path → size, ordered for display. */
    fun readFileTree(slug: String): List<Pair<String, Long>>

    fun readFile(slug: String, relativePath: String): String?
}
