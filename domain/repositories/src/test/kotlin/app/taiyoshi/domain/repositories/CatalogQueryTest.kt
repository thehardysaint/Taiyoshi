package app.taiyoshi.domain.repositories

import app.taiyoshi.domain.extensions.AvailableExtension
import app.taiyoshi.domain.extensions.ExtensionSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogQueryTest {

    private fun ext(
        pkg: String,
        repo: String,
        versionCode: Long = 1,
        name: String = pkg,
        language: String = "en",
        nsfw: Boolean = false,
    ) = AvailableExtension(
        packageName = pkg,
        name = name,
        language = language,
        versionName = "1.0",
        versionCode = versionCode,
        apkName = "$pkg.apk",
        repositoryId = repo,
        nsfw = nsfw,
        sources = listOf(ExtensionSource(id = 1, name = name, language = language)),
    )

    // --- cross-repo duplicate collapse ------------------------------------

    @Test
    fun duplicatePackagesCollapseToHighestVersionCode() {
        val catalog = listOf(
            ext("com.example.a", repo = "repo-a", versionCode = 3),
            ext("com.example.a", repo = "repo-b", versionCode = 7),
            ext("com.example.b", repo = "repo-b", versionCode = 1),
        )
        val entries = CatalogQuery.assemble(catalog)
        assertEquals(2, entries.size)
        val winner = entries.first { it.extension.packageName == "com.example.a" }
        assertEquals("repo-b", winner.extension.repositoryId)
        assertTrue(winner.hasDuplicate)
        // The winner's own repository is not listed as a "duplicate of itself".
        assertEquals(listOf("repo-a"), winner.duplicateRepositoryIds)
    }

    @Test
    fun versionCodeTiebreakIsDeterministicByRepositoryId() {
        val catalog = listOf(
            ext("com.example.a", repo = "repo-z", versionCode = 5),
            ext("com.example.a", repo = "repo-a", versionCode = 5),
        )
        // Same input in both orders → same winner (stable, documented rule).
        val one = CatalogQuery.assemble(catalog).single().extension.repositoryId
        val two = CatalogQuery.assemble(catalog.reversed()).single().extension.repositoryId
        assertEquals(one, two)
        assertEquals("repo-a", one)
    }

    @Test
    fun sameRepositoryDuplicatesKeepHighestCode() {
        val catalog = listOf(
            ext("com.example.a", repo = "repo-a", versionCode = 1),
            ext("com.example.a", repo = "repo-a", versionCode = 9),
        )
        val entries = CatalogQuery.assemble(catalog)
        assertEquals(1, entries.size)
        assertEquals(9, entries.single().extension.versionCode)
        assertFalse(entries.single().hasDuplicate)
    }

    // --- filtering ---------------------------------------------------------

    @Test
    fun filtersByQueryLanguageRepositoryAndNsfw() {
        val catalog = listOf(
            ext("com.manga.one", repo = "r1", name = "Alpha Manga", language = "en"),
            ext("com.manga.two", repo = "r2", name = "Beta Comic", language = "ja"),
            ext("com.manga.three", repo = "r1", name = "Alpha Adult", language = "en", nsfw = true),
        )
        val entries = CatalogQuery.assemble(catalog)

        assertEquals(
            1,
            CatalogQuery.filter(entries, CatalogQuery.FilterSpec(query = "alpha")).size,
        )
        assertEquals(
            1,
            CatalogQuery.filter(entries, CatalogQuery.FilterSpec(query = "com.manga.two")).size,
        )
        assertEquals(
            1,
            CatalogQuery.filter(entries, CatalogQuery.FilterSpec(language = "ja")).size,
        )
        assertEquals(
            1,
            CatalogQuery.filter(entries, CatalogQuery.FilterSpec(repositoryId = "r1")).size,
        )
        // NSFW hidden unless opted in.
        assertEquals(
            1,
            CatalogQuery.filter(entries, CatalogQuery.FilterSpec(repositoryId = "r1")).size,
        )
        assertEquals(
            2,
            CatalogQuery.filter(entries, CatalogQuery.FilterSpec(repositoryId = "r1", includeNsfw = true)).size,
        )
        assertEquals(
            2,
            CatalogQuery.filter(entries, CatalogQuery.FilterSpec(includeNsfw = false)).size,
        )
    }

    @Test
    fun sortByNameAndVersionInBothDirections() {
        val catalog = listOf(
            ext("com.zeta", repo = "r", name = "Zebra", versionCode = 2),
            ext("com.alpha", repo = "r", name = "Alpha", versionCode = 9),
            ext("com.mid", repo = "r", name = "Mid", versionCode = 5),
        )
        val entries = CatalogQuery.assemble(catalog)

        fun names(sort: CatalogQuery.Sort) =
            CatalogQuery.filter(entries, CatalogQuery.FilterSpec(sort = sort)).map { it.extension.name }

        assertEquals(listOf("Alpha", "Mid", "Zebra"), names(CatalogQuery.Sort.NAME_ASC))
        assertEquals(listOf("Zebra", "Mid", "Alpha"), names(CatalogQuery.Sort.NAME_DESC))
        assertEquals(listOf("Zebra", "Mid", "Alpha"), names(CatalogQuery.Sort.VERSION_ASC))
        assertEquals(listOf("Alpha", "Mid", "Zebra"), names(CatalogQuery.Sort.VERSION_DESC))
    }

    // --- paging ------------------------------------------------------------

    @Test
    fun pagesAreBoundedAndReportTotals() {
        val catalog = (1..25).map { ext("com.pkg.$it", repo = "r", versionCode = it.toLong(), name = "Ext $it") }
        val entries = CatalogQuery.assemble(catalog)

        val page1 = CatalogQuery.page(entries, offset = 0, limit = 10)
        assertEquals(10, page1.entries.size)
        assertEquals(25, page1.totalMatched)
        assertTrue(page1.hasMore)

        val page3 = CatalogQuery.page(entries, offset = 20, limit = 10)
        assertEquals(5, page3.entries.size)
        assertEquals(25, page3.totalMatched)
        assertFalse(page3.hasMore)

        val beyond = CatalogQuery.page(entries, offset = 100, limit = 10)
        assertTrue(beyond.entries.isEmpty())
        assertEquals(25, beyond.totalMatched)
        assertFalse(beyond.hasMore)
    }

    @Test
    fun largeCatalogAssemblyStaysBoundedAndDeterministic() {
        // 10k rows across 3 repos with heavy duplication.
        val catalog = buildList {
            repeat(3) { repoIndex ->
                repeat(4000) { i ->
                    add(
                        ext(
                            pkg = "com.bulk.pkg.${i % 3500}",
                            repo = "repo-$repoIndex",
                            versionCode = (i % 7).toLong() + 1,
                            name = "Bulk $i",
                        ),
                    )
                }
            }
        }
        val entries = CatalogQuery.assemble(catalog)
        assertTrue("assembled size bounded", entries.size <= 10_000)
        assertTrue(entries.isNotEmpty())

        // Deterministic: same input → identical winner selection.
        val again = CatalogQuery.assemble(catalog)
        assertEquals(
            entries.map { it.extension.packageName to it.extension.repositoryId },
            again.map { it.extension.packageName to it.extension.repositoryId },
        )

        // Every duplicated package resolves to exactly one winner.
        val grouped = catalog.groupBy { it.packageName }
        val duplicated = grouped.filterValues { it.size > 1 }
        assertTrue(duplicated.isNotEmpty())
        duplicated.keys.forEach { pkg ->
            assertEquals(1, entries.count { it.extension.packageName == pkg })
        }
    }
}
