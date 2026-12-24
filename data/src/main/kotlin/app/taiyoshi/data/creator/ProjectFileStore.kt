package app.taiyoshi.data.creator

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.ProjectStorage
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.ProjectJson
import java.io.File
import java.util.UUID

/**
 * File-backed [ProjectStorage].
 *
 * Layout: `<root>/<id>/project.json` (+ `history/<rev>.json`).
 * Writes go through a temp file + atomic rename so a crash mid-save
 * can never truncate a project. Before each save the previous on-disk
 * revision is snapshotted into `history/`, rotated to the newest
 * [HISTORY_LIMIT] entries — that is the recovery path for bad edits.
 */
class ProjectFileStore(private val root: File) : ProjectStorage {

    companion object {
        const val HISTORY_LIMIT = 20
        const val MAX_EXPORT_BYTES = 4 * 1024 * 1024
        const val NAME_MAX = 80
        val ID_PATTERN = Regex("^[0-9a-fA-F-]{36}$")
        private const val PROJECT_FILE = "project.json"
        private const val HISTORY_DIR = "history"
    }

    override fun create(project: CreatorProject): TaiyoshiResult<CreatorProject> {
        val withId = if (project.id.isBlank()) {
            project.copy(id = UUID.randomUUID().toString())
        } else project
        val dir = dirOrNull(withId.id)
            ?: return TaiyoshiResult.failure(TaiyoshiFailure.Validation("invalid project id"))
        if (File(dir, PROJECT_FILE).exists()) {
            return TaiyoshiResult.failure(TaiyoshiFailure.Validation("project id already exists"))
        }
        val named = withId.copy(
            name = project.name.trim().ifBlank { "Untitled project" },
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            revision = 1,
        )
        return writeProject(named)
    }

    override fun save(project: CreatorProject): TaiyoshiResult<CreatorProject> {
        if (project.id.isBlank()) return TaiyoshiResult.failure(TaiyoshiFailure.Validation("missing project id"))
        if (dirOrNull(project.id) == null) {
            return TaiyoshiResult.failure(TaiyoshiFailure.Validation("invalid project id"))
        }
        val current = load(project.id).getOrNull()
        val bumped = project.copy(
            revision = (current?.revision ?: 0) + 1,
            updatedAt = System.currentTimeMillis(),
        )
        return writeProject(bumped)
    }

    override fun load(id: String): TaiyoshiResult<CreatorProject> {
        val dir = dirOrNull(id)
            ?: return TaiyoshiResult.failure(TaiyoshiFailure.Validation("invalid project id"))
        val file = File(dir, PROJECT_FILE)
        if (!file.isFile) return TaiyoshiResult.failure(TaiyoshiFailure.NotFound("no project $id"))
        val text = runCatching { file.readText() }.getOrElse {
            return TaiyoshiResult.failure(TaiyoshiFailure.Storage("unreadable project $id", cause = it))
        }
        return ProjectJson.fromJson(text).mapError { err ->
            TaiyoshiFailure.Storage("corrupt project $id: ${err::class.simpleName}")
        }
    }

    override fun list(): List<ProjectStorage.StoredProject> {
        val base = root.listFiles() ?: return emptyList()
        return base.filter { it.isDirectory && File(it, PROJECT_FILE).isFile }
            .mapNotNull { dir ->
                load(dir.name).getOrNull()?.let { p ->
                    ProjectStorage.StoredProject(
                        id = p.id,
                        name = p.name,
                        packageName = p.packageName,
                        revision = p.revision,
                        updatedAt = p.updatedAt,
                        createdAt = p.createdAt,
                    )
                }
            }
            .sortedByDescending { it.updatedAt }
    }

    override fun rename(id: String, newName: String): TaiyoshiResult<CreatorProject> {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed.length > NAME_MAX) {
            return TaiyoshiResult.failure(TaiyoshiFailure.Validation("name must be 1..$NAME_MAX chars"))
        }
        val project = load(id).getOrElse { return it }
        return save(project.copy(name = trimmed))
    }

    override fun duplicate(id: String): TaiyoshiResult<CreatorProject> {
        val source = load(id).getOrElse { return it }
        val copy = source.copy(
            id = UUID.randomUUID().toString(),
            name = nextCopyName(source.name),
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            revision = 1,
        )
        return writeProject(copy)
    }

    override fun delete(id: String): Boolean {
        val dir = dirOrNull(id) ?: return false
        if (!dir.isDirectory) return false
        return runCatching { dir.deleteRecursively() }.getOrDefault(false)
    }

    override fun history(id: String): List<ProjectStorage.HistoryEntry> {
        val rootDir = dirOrNull(id) ?: return emptyList()
        val dir = File(rootDir, HISTORY_DIR)
        val files = dir.listFiles { f -> f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            val revision = f.name.removeSuffix(".json").toIntOrNull() ?: return@mapNotNull null
            ProjectStorage.HistoryEntry(revision, f.lastModified(), f.length())
        }.sortedByDescending { it.revision }
    }

    override fun restore(id: String, revision: Int): TaiyoshiResult<CreatorProject> {
        val rootDir = dirOrNull(id)
            ?: return TaiyoshiResult.failure(TaiyoshiFailure.Validation("invalid project id"))
        val snap = File(File(rootDir, HISTORY_DIR), "$revision.json")
        if (!snap.isFile) return TaiyoshiResult.failure(TaiyoshiFailure.NotFound("no revision $revision"))
        val text = runCatching { snap.readText() }.getOrElse {
            return TaiyoshiResult.failure(TaiyoshiFailure.Storage("unreadable snapshot", cause = it))
        }
        val restored = ProjectJson.fromJson(text).getOrElse { return it }
        // Restoring is a NEW save — history is never rewritten in place.
        return save(restored.copy(id = id))
    }

    override fun exportJson(id: String): TaiyoshiResult<String> {
        val project = load(id).getOrElse { return it }
        val json = ProjectJson.toJson(project)
        if (json.length > MAX_EXPORT_BYTES) {
            return TaiyoshiResult.failure(TaiyoshiFailure.Storage("project too large to export"))
        }
        return TaiyoshiResult.success(json)
    }

    override fun importJson(json: String): TaiyoshiResult<CreatorProject> {
        if (json.length > MAX_EXPORT_BYTES) {
            return TaiyoshiResult.failure(TaiyoshiFailure.Storage("import document too large"))
        }
        val imported = ProjectJson.fromJson(json).getOrElse { return it }
        // Imports never overwrite, and a hostile/absent id is replaced
        // by a fresh UUID (ids never reach the filesystem unchecked).
        val idSafe = dirOrNull(imported.id)
        val unique = when {
            idSafe == null -> imported.copy(id = UUID.randomUUID().toString())
            File(idSafe, PROJECT_FILE).exists() -> imported.copy(id = UUID.randomUUID().toString())
            else -> imported
        }
        val fresh = unique.copy(
            name = unique.name.trim().ifBlank { "Imported project" },
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
            revision = 1,
        )
        return writeProject(fresh)
    }

    // ------------------------------------------------------------------

    /** Null for anything that is not a canonical UUID — hostile ids
     *  (path traversal, separators) never reach the filesystem. */
    private fun dirOrNull(id: String): File? =
        if (ID_PATTERN.matches(id)) File(root, id) else null

    private fun writeProject(project: CreatorProject): TaiyoshiResult<CreatorProject> {
        val dir = dirOrNull(project.id)
            ?: return TaiyoshiResult.failure(TaiyoshiFailure.Validation("invalid project id"))
        val json = ProjectJson.toJson(project)
        return try {
            if (!dir.isDirectory && !dir.mkdirs()) {
                return TaiyoshiResult.failure(TaiyoshiFailure.Storage("cannot create project dir"))
            }
            snapshotPrevious(dir)
            atomicWrite(File(dir, PROJECT_FILE), json)
            TaiyoshiResult.success(project)
        } catch (e: Exception) {
            TaiyoshiResult.failure(TaiyoshiFailure.Storage("write failed", cause = e))
        }
    }

    /** Copies the current on-disk revision into history before overwrite. */
    private fun snapshotPrevious(dir: File) {
        val current = File(dir, PROJECT_FILE)
        if (!current.isFile) return
        val previousRevision = runCatching {
            ProjectJson.fromJson(current.readText()).getOrNull()?.revision
        }.getOrNull() ?: return
        val history = File(dir, HISTORY_DIR)
        if (!history.isDirectory && !history.mkdirs()) return
        runCatching {
            atomicWrite(File(history, "$previousRevision.json"), current.readText())
        }
        val snapshots = history.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { f -> f.name.removeSuffix(".json").toIntOrNull() to f }
            ?.sortedByDescending { it.first }
            ?: return
        snapshots.drop(HISTORY_LIMIT).forEach { (_, f) -> runCatching { f.delete() } }
    }

    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, ".${target.name}.${System.nanoTime()}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    private fun nextCopyName(base: String): String {
        val stripped = base.removeSuffix(" (copy)").trim()
        val all = list().map { it.name }.toSet()
        var candidate = "$stripped (copy)"
        var n = 2
        while (candidate in all) {
            candidate = "$stripped (copy $n)"
            n++
        }
        return candidate.take(NAME_MAX)
    }

    /**
     * Result-style unwrap: on error, run [onError] which must NOT
     * return normally (it returns from the caller with the failure).
     */
    private inline fun <T> TaiyoshiResult<T>.getOrElse(
        onError: (TaiyoshiResult.Error) -> Nothing,
    ): T = when (this) {
        is TaiyoshiResult.Success -> value
        is TaiyoshiResult.Error -> onError(this)
    }

    private fun <T> TaiyoshiResult<T>.mapError(transform: (TaiyoshiFailure) -> TaiyoshiFailure): TaiyoshiResult<T> =
        when (this) {
            is TaiyoshiResult.Success -> this
            is TaiyoshiResult.Error -> TaiyoshiResult.failure(transform(failure))
        }
}
