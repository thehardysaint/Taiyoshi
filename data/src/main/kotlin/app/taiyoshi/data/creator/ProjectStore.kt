package app.taiyoshi.data.creator

import android.content.Context
import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.ExtensionProjectDescriptor
import app.taiyoshi.domain.creator.ProjectScaffolder
import app.taiyoshi.domain.creator.ProjectStorage
import java.io.File

/**
 * Persists creator projects under `<filesDir>/projects/<slug>/` and
 * lists them for the Creator screen. File writes are staged in a temp
 * directory and moved into place so a crash cannot leave a half-written
 * project behind.
 */
class ProjectStore(
    private val context: Context,
    private val scaffolder: ProjectScaffolder = ProjectScaffolder(),
) : ProjectStorage {

    private val root: File get() = File(context.filesDir, "projects")

    override fun create(
        descriptor: ExtensionProjectDescriptor,
    ): TaiyoshiResult<ProjectStorage.StoredProject> {
        val files = scaffolder.scaffold(descriptor)
        val target = File(root, descriptor.slug)
        if (target.exists()) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("A project named '${descriptor.slug}' already exists"),
            )
        }
        val staging = File(root, ".staging-${descriptor.slug}-${System.nanoTime()}")
        try {
            for ((relative, content) in files) {
                val out = File(staging, relative)
                val canonical = out.canonicalFile
                require(
                    canonical.path.startsWith(staging.canonicalPath + File.separator) ||
                        canonical.path == staging.canonicalPath,
                ) { "path escapes project root" }
                out.parentFile?.mkdirs()
                out.writeText(content)
            }
            if (!staging.renameTo(target)) {
                return TaiyoshiResult.failure(TaiyoshiFailure.Storage("Cannot finalize project"))
            }
        } catch (e: Exception) {
            staging.deleteRecursively()
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Storage("Project write failed: ${e.message}", e),
            )
        }
        return TaiyoshiResult.success(
            ProjectStorage.StoredProject(
                slug = descriptor.slug,
                rootPath = target.absolutePath,
                fileCount = files.size,
                modifiedAt = target.lastModified(),
            ),
        )
    }

    override fun list(): List<ProjectStorage.StoredProject> {
        val dirs = root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") } ?: return emptyList()
        return dirs
            .map { dir ->
                ProjectStorage.StoredProject(
                    slug = dir.name,
                    rootPath = dir.absolutePath,
                    fileCount = dir.walkTopDown().count { it.isFile },
                    modifiedAt = dir.lastModified(),
                )
            }
            .sortedByDescending { it.modifiedAt }
    }

    override fun delete(slug: String): Boolean {
        if (slug.isBlank() || slug.contains('/') || slug.contains("..")) return false
        val dir = File(root, slug)
        if (!dir.canonicalPath.startsWith(root.canonicalPath + File.separator)) return false
        return dir.deleteRecursively()
    }

    override fun readFileTree(slug: String): List<Pair<String, Long>> {
        val dir = File(root, slug)
        if (!dir.isDirectory) return emptyList()
        return dir.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(dir).path to it.length() }
            .sortedBy { it.first }
            .toList()
    }

    override fun readFile(slug: String, relativePath: String): String? {
        val dir = File(root, slug)
        val file = File(dir, relativePath)
        if (!file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) return null
        return if (file.isFile) file.readText() else null
    }
}
