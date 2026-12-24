package app.taiyoshi.domain.creator

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.project.CreatorProject

/**
 * Persistence port for visual-builder projects.
 *
 * Every operation is keyed by the stable project [CreatorProject.id]
 * (UUID) — never by display name — so renames cannot orphan history,
 * autosaves or build requests. The Android implementation writes under
 * `<filesDir>/creator-projects/<id>/`; tests use an in-memory fake.
 *
 * Writes are atomic (temp file + rename) and every successful save
 * rotates a bounded history snapshot so users can recover from bad
 * edits.
 */
interface ProjectStorage {

    /** One project as stored on disk (metadata only). */
    data class StoredProject(
        val id: String,
        val name: String,
        val packageName: String,
        val revision: Int,
        val updatedAt: Long,
        val createdAt: Long,
    )

    /** A recoverable historical revision. */
    data class HistoryEntry(
        val revision: Int,
        val savedAt: Long,
        val sizeBytes: Long,
    )

    /** Creates a new project, assigning a fresh id if [project.id] is blank. */
    fun create(project: CreatorProject): TaiyoshiResult<CreatorProject>

    /**
     * Persists [project], bumping its revision and rotating a history
     * snapshot. This is the autosave path — it must be safe to call
     * repeatedly.
     */
    fun save(project: CreatorProject): TaiyoshiResult<CreatorProject>

    fun load(id: String): TaiyoshiResult<CreatorProject>

    fun list(): List<StoredProject>

    fun rename(id: String, newName: String): TaiyoshiResult<CreatorProject>

    /** Deep copy with a new id/name suffix; original is untouched. */
    fun duplicate(id: String): TaiyoshiResult<CreatorProject>

    fun delete(id: String): Boolean

    fun history(id: String): List<HistoryEntry>

    /** Restores snapshot [revision] as a NEW save (revision bumped). */
    fun restore(id: String, revision: Int): TaiyoshiResult<CreatorProject>

    /** Portable single-file JSON export. */
    fun exportJson(id: String): TaiyoshiResult<String>

    /**
     * Imports an exported document. If its id already exists a NEW id
     * is assigned (imports never overwrite silently).
     */
    fun importJson(json: String): TaiyoshiResult<CreatorProject>
}
