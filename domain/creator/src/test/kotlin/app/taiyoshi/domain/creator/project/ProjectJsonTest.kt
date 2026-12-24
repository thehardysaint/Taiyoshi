package app.taiyoshi.domain.creator.project

import app.taiyoshi.core.common.TaiyoshiResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectJsonTest {

    private fun sampleProject(
        id: String = "11111111-2222-3333-4444-555555555555",
        extraction: ExtractionConfig? = ExtractionConfig(
            list = ListExtraction(
                entrySelector = "div.manga",
                title = FieldRule("a.title", ExtractionMode.TEXT),
                url = FieldRule("a.title", ExtractionMode.URL),
                cover = FieldRule("img", ExtractionMode.ATTR, attribute = "src", optional = true),
            ),
            details = DetailsExtraction(
                scopeSelector = "div#info",
                description = FieldRule("p.desc", optional = true),
                genres = FieldRule("span.genre", multiple = true, optional = true),
            ),
            chapters = ChapterExtraction(
                entrySelector = "li.chapter",
                title = FieldRule("a"),
                url = FieldRule("a", ExtractionMode.URL),
            ),
            pages = PageExtraction(
                image = FieldRule("#reader img", ExtractionMode.ATTR, attribute = "data-src"),
            ),
        ),
    ) = CreatorProject(
        id = id,
        name = "My Manga Site",
        packageName = "eu.kanade.tachiyomi.extension.en.my_manga_site",
        language = "en",
        author = "Tester",
        description = "A test extension",
        iconUrl = "https://example.com/icon.png",
        baseUrl = "https://manga.example",
        ecosystem = Ecosystem.TACHYOMI_API_1_6,
        capabilities = setOf(Capability.SEARCH, Capability.PAGINATION),
        searchUrlPattern = "/search?q={query}&page={page}",
        popular = ListingConfig("/popular?page={page}"),
        latest = ListingConfig("/latest?page={page}"),
        pagination = PaginationConfig(PaginationType.PAGE_PARAM, startPage = 1),
        extraction = extraction,
        createdAt = 1_000L,
        updatedAt = 2_000L,
        revision = 7,
    )

    @Test
    fun roundTripsFullProject() {
        val original = sampleProject()
        val json = ProjectJson.toJson(original)
        val parsed = ProjectJson.fromJson(json)
        assertTrue("parse failed: ${(parsed as? TaiyoshiResult.Error)?.failure?.message}",
            parsed is TaiyoshiResult.Success)
        assertEquals(original, (parsed as TaiyoshiResult.Success).value)
    }

    @Test
    fun roundTripsProjectWithoutOptionalSections() {
        val minimal = CreatorProject(
            id = "id-1",
            name = "Bare",
            packageName = "eu.kanade.tachiyomi.extension.en.bare",
            language = "en",
            baseUrl = "https://bare.example",
            ecosystem = Ecosystem.TACHYOMI_API_1_4,
        )
        val parsed = ProjectJson.fromJson(ProjectJson.toJson(minimal))
        assertTrue(parsed is TaiyoshiResult.Success)
        assertEquals(minimal, (parsed as TaiyoshiResult.Success).value)
    }

    @Test
    fun rejectsUnknownSchemaVersion() {
        val result = ProjectJson.fromJson("""{"schemaVersion":99,"id":"x"}""")
        assertTrue(result is TaiyoshiResult.Error)
        assertTrue(
            (result as TaiyoshiResult.Error).failure.message.contains("Unsupported project schema"),
        )
    }

    @Test
    fun rejectsUnknownEcosystemInsteadOfGuessing() {
        val json = ProjectJson.toJson(sampleProject())
            .replace("tachiyomi-api-1.6", "mystery-ecosystem")
        val result = ProjectJson.fromJson(json)
        assertTrue(result is TaiyoshiResult.Error)
        assertTrue((result as TaiyoshiResult.Error).failure.message.contains("Unknown ecosystem"))
    }

    @Test
    fun rejectsMissingRequiredFields() {
        for (field in listOf("name", "packageName", "baseUrl", "id", "language")) {
            val json = ProjectJson.toJson(sampleProject())
                .replace(Regex("\"$field\": \"[^\"]*\",?\\n?"), "")
            val result = ProjectJson.fromJson(json)
            assertTrue("field=$field should fail", result is TaiyoshiResult.Error)
        }
    }

    @Test
    fun migratesV1DescriptorDocument() {
        val v1 = """
            {
              "schemaVersion": 1,
              "displayName": "Old Project",
              "slug": "old_project",
              "language": "en",
              "namespace": "eu.kanade.tachiyomi.extension",
              "sources": [
                {"id": 1, "name": "Old Source", "language": "en", "baseUrl": "https://old.example"}
              ]
            }
        """.trimIndent()
        val result = ProjectJson.fromJson(v1)
        assertTrue(result is TaiyoshiResult.Success)
        val migrated = (result as TaiyoshiResult.Success).value
        assertEquals(CREATOR_PROJECT_SCHEMA_VERSION, migrated.schemaVersion)
        assertEquals("Old Project", migrated.name)
        assertEquals("eu.kanade.tachiyomi.extension.en.old_project", migrated.packageName)
        assertEquals("https://old.example", migrated.baseUrl)
        // v1 carried no extraction config — must stay null, not invented.
        assertNullCompat(migrated.extraction)
    }

    @Test
    fun migratesThenRoundTripsAsV2() {
        val v1 = """
            {"schemaVersion":1,"displayName":"D","slug":"d_src","language":"en",
             "sources":[{"id":1,"name":"S","language":"en","baseUrl":"https://d.example"}]}
        """.trimIndent()
        val migrated = (ProjectJson.fromJson(v1) as TaiyoshiResult.Success).value
        val round = ProjectJson.fromJson(ProjectJson.toJson(migrated))
        assertTrue(round is TaiyoshiResult.Success)
        assertEquals(migrated, (round as TaiyoshiResult.Success).value)
    }

    @Test
    fun rejectsOversizedDocument() {
        val huge = """{"schemaVersion":2,"pad":"${"x".repeat(1_100_000)}"}"""
        val result = ProjectJson.fromJson(huge)
        assertTrue(result is TaiyoshiResult.Error)
    }

    @Test
    fun rejectsMalformedJsonGracefully() {
        for (bad in listOf("", "null", "[]", "{", """{"schemaVersion":2""")) {
            val result = ProjectJson.fromJson(bad)
            assertTrue("input=$bad", result is TaiyoshiResult.Error)
        }
    }

    @Test
    fun unknownFieldsAreIgnoredForForwardCompatibility() {
        val json = ProjectJson.toJson(sampleProject())
            .replace("\"schemaVersion\": 2", "\"schemaVersion\": 2,\n  \"futureField\": {\"x\":1}")
        val result = ProjectJson.fromJson(json)
        assertTrue(result is TaiyoshiResult.Success)
    }

    @Test
    fun derivedCapabilitiesMatchConfiguration() {
        val full = sampleProject().copy(capabilities = emptySet())
        val caps = full.derivedCapabilities()
        assertTrue(caps.contains(Capability.SEARCH))
        assertTrue(caps.contains(Capability.POPULAR))
        assertTrue(caps.contains(Capability.LATEST))
        assertTrue(caps.contains(Capability.PAGINATION))
        assertTrue(caps.contains(Capability.MANGA_DETAILS))
        assertTrue(caps.contains(Capability.CHAPTER_LIST))
        assertTrue(caps.contains(Capability.PAGE_LIST))

        val bare = sampleProject(extraction = null).copy(
            searchUrlPattern = null,
            popular = null,
            latest = null,
        )
        assertFalse(bare.derivedCapabilities().contains(Capability.SEARCH))
        assertTrue(bare.derivedCapabilities().isEmpty())
    }

    @Test
    fun nextLinkPaginationDerivesPaginationCapability() {
        val p = sampleProject().copy(
            popular = null,
            latest = null,
            searchUrlPattern = null,
            pagination = PaginationConfig(PaginationType.NEXT_LINK, nextSelector = "a.next"),
        )
        assertTrue(p.derivedCapabilities().contains(Capability.PAGINATION))
        val noNext = p.copy(pagination = PaginationConfig(PaginationType.NEXT_LINK))
        assertFalse(noNext.derivedCapabilities().contains(Capability.PAGINATION))
    }

    private fun assertNullCompat(value: Any?) {
        assertTrue(value == null)
    }

    private fun assertNotNullCompat(value: Any?) {
        assertNotNull(value)
    }
}
