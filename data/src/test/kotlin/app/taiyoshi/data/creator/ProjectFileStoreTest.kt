package app.taiyoshi.data.creator

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.Ecosystem
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * File-backed project store: stable ids, autosave revisions, bounded
 * history, rename/duplicate/delete, export-import, and hostile-id
 * refusal (path traversal must never reach the filesystem).
 */
class ProjectFileStoreTest {

    private lateinit var root: File
    private lateinit var store: ProjectFileStore

    @Before
    fun setUp() {
        root = File(
            System.getProperty("java.io.tmpdir"),
            "taiyoshi-store-${System.nanoTime()}",
        )
        store = ProjectFileStore(root)
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun draft(id: String = "", name: String = "Site A") = CreatorProject(
        id = id,
        name = name,
        packageName = "eu.kanade.tachiyomi.extension.en.site_a",
        language = "en",
        baseUrl = "https://site-a.example",
        ecosystem = Ecosystem.TACHYOMI_API_1_6,
    )

    private fun <T> ok(result: TaiyoshiResult<T>): T =
        (result as TaiyoshiResult.Success).value

    @Test
    fun createAssignsStableIdAndLists() {
        val created = ok(store.create(draft()))
        assertTrue(created.id.isNotBlank())
        assertEquals(1, created.revision)
        assertEquals(listOf(created.id), store.list().map { it.id })

        // Reload by id — the SAME document comes back.
        val loaded = ok(store.load(created.id))
        assertEquals(created.id, loaded.id)
        assertEquals("Site A", loaded.name)
    }

    @Test
    fun createRejectsDuplicateId() {
        val created = ok(store.create(draft(id = "11111111-1111-1111-1111-111111111111")))
        val again = store.create(draft(id = created.id))
        assertTrue(again is TaiyoshiResult.Error)
    }

    @Test
    fun saveBumpsRevisionAndRotatesHistory() {
        val created = ok(store.create(draft()))
        val saved1 = ok(store.save(created.copy(name = "Renamed once")))
        assertEquals(2, saved1.revision)
        val saved2 = ok(store.save(saved1.copy(name = "Renamed twice")))
        assertEquals(3, saved2.revision)

        val history = store.history(created.id)
        assertTrue("snapshots must exist after saves", history.isNotEmpty())
        assertTrue(history.any { it.revision == 1 })
        assertTrue(history.any { it.revision == 2 })
        // Newest first.
        assertEquals(history.sortedByDescending { it.revision }, history)
    }

    @Test
    fun restoreBringsBackOldContentAsNewRevision() {
        var p = ok(store.create(draft()))
        p = ok(store.save(p.copy(name = "good state")))
        val goodRevision = p.revision
        p = ok(store.save(p.copy(name = "bad state")))
        assertEquals("bad state", ok(store.load(p.id)).name)

        val restored = ok(store.restore(p.id, goodRevision))
        assertEquals("good state", restored.name)
        assertTrue("restore is a new save", restored.revision > goodRevision)
        assertEquals("good state", ok(store.load(p.id)).name)
    }

    @Test
    fun renameDuplicateDelete() {
        val created = ok(store.create(draft()))
        val renamed = ok(store.rename(created.id, "New name"))
        assertEquals("New name", renamed.name)

        val copy = ok(store.duplicate(created.id))
        assertNotEquals(created.id, copy.id, "duplicate gets a fresh id")
        assertTrue(copy.name.contains("copy"))
        assertEquals(2, store.list().size)

        assertTrue(store.delete(copy.id))
        assertEquals(1, store.list().size)
        assertFalse("second delete is a no-op", store.delete(copy.id))
    }

    @Test
    fun renameRejectsBlankAndOverlongNames() {
        val created = ok(store.create(draft()))
        assertTrue(store.rename(created.id, "   ") is TaiyoshiResult.Error)
        assertTrue(store.rename(created.id, "x".repeat(200)) is TaiyoshiResult.Error)
    }

    @Test
    fun exportImportRoundtripAssignsNewIdOnCollision() {
        val created = ok(store.create(draft(name = "Exported")))
        val json = ok(store.exportJson(created.id))
        assertTrue(json.contains("Exported"))

        // Same id exists → import must NOT overwrite; it gets a new id.
        val imported = ok(store.importJson(json))
        assertNotEquals(created.id, imported.id)
        assertEquals("Exported", imported.name)
        assertEquals(2, store.list().size)
        // Original untouched.
        assertEquals("Exported", ok(store.load(created.id)).name)
    }

    @Test
    fun importRejectsGarbageAndOversizedDocuments() {
        assertTrue(store.importJson("{not json") is TaiyoshiResult.Error)
        val oversized = "x".repeat(ProjectFileStore.MAX_EXPORT_BYTES + 1)
        assertTrue(store.importJson(oversized) is TaiyoshiResult.Error)
    }

    @Test
    fun hostileIdsNeverTouchTheFilesystem() {
        val traversal = "../../etc/passwd"
        assertTrue(store.load(traversal) is TaiyoshiResult.Error)
        assertFalse(store.delete(traversal))
        assertTrue(store.history(traversal).isEmpty())
        assertTrue(store.restore(traversal, 1) is TaiyoshiResult.Error)
        assertTrue(store.rename(traversal, "x") is TaiyoshiResult.Error)
        assertTrue(store.create(draft(id = traversal)) is TaiyoshiResult.Error)

        // Import with a traversal id gets a fresh UUID instead.
        val json = ok(store.exportJson(ok(store.create(draft())).id))
        val poisoned = json.replace(
            Regex("\"id\"\\s*:\\s*\"[^\"]+\""),
            "\"id\":\"../../evil\"",
        )
        val imported = ok(store.importJson(poisoned))
        assertFalse("imported id must be sanitized", imported.id.contains("/"))
        assertTrue(ProjectFileStore.ID_PATTERN.matches(imported.id))
        // Nothing escaped the root.
        assertTrue(root.listFiles().orEmpty().none { it.name.contains("evil") })
    }

    @Test
    fun corruptProjectFileFailsInsteadOfThrowing() {
        val created = ok(store.create(draft()))
        File(File(root, created.id), "project.json").writeText("{corrupt")
        assertTrue(store.load(created.id) is TaiyoshiResult.Error)
    }

    @Test
    fun listSortsByUpdatedAtDescending() {
        val a = ok(store.create(draft(name = "A")))
        Thread.sleep(25)
        ok(store.create(draft(name = "B")))
        Thread.sleep(25)
        // The save touches A last — A must now sort first.
        ok(store.save(a.copy(name = "A touched")))
        val ids = store.list().map { it.id }
        assertEquals("most recently updated first", a.id, ids.first())
    }
}
