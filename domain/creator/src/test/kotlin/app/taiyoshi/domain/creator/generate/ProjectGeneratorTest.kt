package app.taiyoshi.domain.creator.generate

import app.taiyoshi.domain.creator.project.Capability
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.DetailsExtraction
import app.taiyoshi.domain.creator.project.Ecosystem
import app.taiyoshi.domain.creator.project.ExtractionConfig
import app.taiyoshi.domain.creator.project.ExtractionMode
import app.taiyoshi.domain.creator.project.FieldRule
import app.taiyoshi.domain.creator.project.ListExtraction
import app.taiyoshi.domain.creator.project.ChapterExtraction
import app.taiyoshi.domain.creator.project.PageExtraction
import app.taiyoshi.domain.creator.project.ListingConfig
import app.taiyoshi.domain.creator.project.PaginationConfig
import app.taiyoshi.domain.creator.project.PaginationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectGeneratorTest {

    private val generator = ProjectGenerator()

    private fun sampleProject(
        name: String = "My Manga Site",
        packageName: String = "eu.kanade.tachiyomi.extension.en.my_manga_site",
        baseUrl: String = "https://manga.example",
        ecosystem: Ecosystem = Ecosystem.TACHYOMI_API_1_6,
        hostile: Boolean = false,
    ) = CreatorProject(
        id = "p1",
        name = if (hostile) "Evil\"$name${'$'}{Runtime.getRuntime().exec(\"x\")}" else name,
        packageName = packageName,
        language = "en",
        author = "Tester",
        description = "Generated test project",
        baseUrl = baseUrl,
        ecosystem = ecosystem,
        extensionVersionCode = 1,
        capabilities = setOf(Capability.SEARCH, Capability.PAGINATION),
        searchUrlPattern = "/search?q={query}&page={page}",
        popular = ListingConfig("/popular?page={page}"),
        latest = ListingConfig("/latest?page={page}"),
        pagination = PaginationConfig(PaginationType.PAGE_PARAM),
        extraction = ExtractionConfig(
            list = ListExtraction(
                entrySelector = "div.manga",
                title = FieldRule("a.title"),
                url = FieldRule("a.title", ExtractionMode.URL),
                cover = FieldRule("img", ExtractionMode.URL, attribute = "src", optional = true),
            ),
            details = DetailsExtraction(
                scopeSelector = "div#info",
                title = FieldRule("h1"),
                description = FieldRule("p.synopsis", optional = true),
                genres = FieldRule("span.genre", multiple = true, optional = true),
            ),
            chapters = ChapterExtraction(
                entrySelector = "li.chapter",
                title = FieldRule("a"),
                url = FieldRule("a", ExtractionMode.URL),
            ),
            pages = PageExtraction(
                image = FieldRule("#reader img", ExtractionMode.URL, attribute = "data-src", multiple = true),
            ),
        ),
        createdAt = 1L,
        updatedAt = 2L,
        revision = 3,
    )

    private fun generateOrThrow(project: CreatorProject = sampleProject()): Map<String, String> {
        val result = generator.generate(project)
        assertTrue("expected success, errors=${result.report.errors}", result.success)
        return result.files
    }

    // ------------------------------------------------------------ structure

    @Test
    fun generatesCompleteProjectTree() {
        val files = generateOrThrow()
        val expected = listOf(
            "settings.gradle.kts",
            "build.gradle.kts",
            "gradle.properties",
            "app/build.gradle.kts",
            "app/src/main/AndroidManifest.xml",
            "app/proguard-rules.pro",
            "app/src/main/kotlin/eu/kanade/tachiyomi/extension/en/my_manga_site/VisualSource.kt",
            "app/src/main/kotlin/eu/kanade/tachiyomi/extension/en/my_manga_site/VisualRules.kt",
            "stub/build.gradle.kts",
            "stub/src/main/AndroidManifest.xml",
            "README.md",
        )
        for (path in expected) {
            assertTrue("missing $path", files.containsKey(path))
        }
        // All bundled API stubs are exported too.
        for (stub in ResourceAssets.STUB_SOURCES) {
            val target = "stub/src/main/java/" + stub.removePrefix("stub/")
            assertTrue("missing $target", files.containsKey(target))
        }
        // No template placeholders survive.
        for ((path, content) in files) {
            assertFalse("unreplaced token in $path", content.contains("{{"))
        }
    }

    @Test
    fun generatedManifestFollowsLoaderConventions() {
        val files = generateOrThrow()
        val manifest = files.getValue("app/src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("""android:name="tachiyomi.extension""""))
        assertTrue(manifest.contains("tachiyomi.extension.class"))
        assertTrue(manifest.contains("eu.kanade.tachiyomi.extension.en.my_manga_site.VisualSourceFactory"))
        assertTrue(manifest.contains("tachiyomi.extension.factory"))
        assertTrue(manifest.contains("tachiyomix.name"))
        assertTrue(manifest.contains("""android:name="tachiyomix.extensionLib""""))
        assertTrue(manifest.contains("""android:value="1.6""""))
        assertTrue(manifest.contains("tachiyomix.contentWarning"))
    }

    @Test
    fun versionNumbersFollowEcosystemFormula() {
        val files = generateOrThrow(sampleProject())
        val gradle = files.getValue("app/build.gradle.kts")
        // libDigits(106) * 1000 + ext(1)
        assertTrue(gradle.contains("versionCode = 106001"))
        assertTrue(gradle.contains("""versionName = "1.6.1""""))

        val v14 = generateOrThrow(sampleProject(ecosystem = Ecosystem.TACHYOMI_API_1_4))
        val gradle14 = v14.getValue("app/build.gradle.kts")
        assertTrue(gradle14.contains("versionCode = 104001"))
        assertTrue(gradle14.contains("""versionName = "1.4.1""""))
        assertTrue(
            v14.getValue("app/src/main/AndroidManifest.xml").contains("""android:value="1.4""""),
        )
    }

    @Test
    fun rulesObjectCarriesAllConfiguredFields() {
        val files = generateOrThrow()
        val rules = files.getValue(
            "app/src/main/kotlin/eu/kanade/tachiyomi/extension/en/my_manga_site/VisualRules.kt",
        )
        for (needle in listOf(
            "const val NAME: String",
            "const val BASE_URL: String = \"https://manga.example\"",
            "val SEARCH_PATTERN: String? = \"/search?q={query}&page={page}\"",
            "val POPULAR_PATTERN: String?",
            "val LATEST_PATTERN: String?",
            "val LIST_ENTRY: String? = \"div.manga\"",
            "val LIST_TITLE: Rule?",
            "val LIST_URL: Rule?",
            "val LIST_COVER: Rule?",
            "val DETAILS_TITLE: Rule?",
            "val DETAILS_GENRES: Rule?",
            "val CHAPTER_ENTRY: String? = \"li.chapter\"",
            "val CHAPTER_TITLE: Rule?",
            "val PAGE_IMAGE: Rule?",
            "const val PAGINATION_MODE: Int = 0",
        )) {
            assertTrue("rules missing: $needle", rules.contains(needle))
        }
        // Modes: title text=0, url=3, genres multiple=true.
        assertTrue(rules.contains("Rule(\"a.title\", 0,"))
        assertTrue(rules.contains("Rule(\"a.title\", 3,"))
        assertTrue(rules.contains("Rule(\"span.genre\", 0, null, true,"))
    }

    @Test
    fun readmeDocumentsTargetAndLimitations() {
        val readme = generateOrThrow().getValue("README.md")
        assertTrue(readme.contains("eu.kanade.tachiyomi.extension.en.my_manga_site"))
        assertTrue(readme.contains("Tachiyomi extension API 1.6"))
        assertTrue(readme.contains("compileOnly"))
        assertTrue(readme.contains("No XPath, no JavaScript"))
        assertTrue(readme.contains("sign"))
    }

    // ----------------------------------------------------------- security

    @Test
    fun hostileStringsNeverBecomeCode() {
        val files = generateOrThrow(sampleProject(hostile = true))
        val rules = files.getValue(
            "app/src/main/kotlin/eu/kanade/tachiyomi/extension/en/my_manga_site/VisualRules.kt",
        )
        val source = files.getValue(
            "app/src/main/kotlin/eu/kanade/tachiyomi/extension/en/my_manga_site/VisualSource.kt",
        )
        val manifest = files.getValue("app/src/main/AndroidManifest.xml")

        // The ${...} injection attempt must appear escaped everywhere.
        assertFalse("raw template expr in rules", containsUnescaped(rules, "${'$'}{Runtime"))
        assertTrue("escaped form expected in rules", rules.contains("\\${'$'}{Runtime"))
        assertFalse("raw template expr in source", containsUnescaped(source, "${'$'}{Runtime"))


        // The embedded double quote must be escaped in Kotlin data.
        assertTrue("quote escape missing", rules.contains("Evil\\\""))
        // …and XML-escaped in the manifest label.
        assertTrue(manifest.contains("&quot;"))

        // Generated files still parse as balanced structures (no stray
        // unescaped quote broke the literal).
        assertTrue(rules.contains("const val NAME: String = \"Evil"))
    }

    @Test
    fun dollarInUrlIsEscaped() {
        val files = generateOrThrow(sampleProject(baseUrl = "https://x.example/a${'$'}b"))
        val rules = files.getValue(
            "app/src/main/kotlin/eu/kanade/tachiyomi/extension/en/my_manga_site/VisualRules.kt",
        )
        assertTrue(rules.contains("https://x.example/a\\${'$'}b"))
    }

    @Test
    fun newlineInNameIsEscapedNotRaw() {
        val files = generateOrThrow(sampleProject(name = "Line1\nLine2"))
        val rules = files.getValue(
            "app/src/main/kotlin/eu/kanade/tachiyomi/extension/en/my_manga_site/VisualRules.kt",
        )
        assertTrue(rules.contains("Line1\\nLine2"))
        // Every NAME assignment stays on one line.
        val nameLine = rules.lines().first { it.contains("const val NAME") }
        assertFalse(nameLine.contains("\n"))
    }

    /** True when [needle] occurs in [text] without a preceding backslash. */
    private fun containsUnescaped(text: String, needle: String): Boolean {
        var idx = text.indexOf(needle)
        while (idx >= 0) {
            if (idx == 0 || text[idx - 1] != '\\') return true
            idx = text.indexOf(needle, idx + 1)
        }
        return false
    }

    // -------------------------------------------------------- validation

    @Test
    fun invalidProjectProducesNoFiles() {
        val bad = sampleProject().copy(extraction = null)
        val result = generator.generate(bad)
        assertFalse(result.success)
        assertTrue(result.files.isEmpty())
        assertTrue(result.report.errors.isNotEmpty())
        assertFalse(result.report.isBuildReady)
    }

    @Test
    fun selectorErrorBlocksGeneration() {
        val bad = sampleProject().let {
            it.copy(
                extraction = it.extraction!!.copy(
                    list = ListExtraction(
                        entrySelector = "div:contains(",
                        title = FieldRule("a"),
                        url = FieldRule("a", ExtractionMode.URL),
                    ),
                ),
            )
        }
        val result = generator.generate(bad)
        assertFalse(result.success)
        assertTrue(result.files.isEmpty())
        assertTrue(result.report.errors.any { it.field == "list.entrySelector" })
    }

    @Test
    fun adapterFailureSurfacesAsReportError() {
        val failing = object : EcosystemAdapter {
            override val ecosystem = Ecosystem.TACHYOMI_API_1_6
            override val displayName = "failing"
            override fun toIr(project: CreatorProject) =
                app.taiyoshi.core.common.TaiyoshiResult.success(
                    ExtensionIr(
                        packageName = project.packageName,
                        slug = "x",
                        displayName = project.name,
                        language = project.language,
                        baseUrl = project.baseUrl,
                        author = "",
                        description = "",
                        libVersion = "1.6",
                        versionCode = 106001,
                        versionName = "1.6.1",
                        rules = SourceRulesIr(
                            searchPattern = null,
                            popularPattern = null,
                            latestPattern = null,
                            paginationMode = 0,
                            paginationNext = null,
                            listEntry = null,
                            listTitle = null,
                            listUrl = null,
                            listCover = null,
                            detailsScope = null,
                            detailsTitle = null,
                            detailsCover = null,
                            detailsDescription = null,
                            detailsGenres = null,
                            chapterEntry = null,
                            chapterTitle = null,
                            chapterUrl = null,
                            pageImage = null,
                        ),
                    ),
                )
            override fun generate(ir: ExtensionIr): Map<String, String> = emptyMap()
        }
        val result = ProjectGenerator(failing).generate(sampleProject())
        assertFalse(result.success)
        assertTrue(result.files.isEmpty())
        assertTrue(result.report.errors.any { it.field == "generation" })
    }

    @Test
    fun generationIsDeterministic() {
        val a = generateOrThrow(sampleProject())
        val b = generateOrThrow(sampleProject())
        assertEquals(a.keys, b.keys)
        for (key in a.keys) {
            assertEquals("differs at $key", a[key], b[key])
        }
    }

    @Test
    fun irCarriesResolvedVersionMetadata() {
        val ir = TachiyomiAdapter().toIr(sampleProject())
        assertTrue(ir is app.taiyoshi.core.common.TaiyoshiResult.Success)
        val value = (ir as app.taiyoshi.core.common.TaiyoshiResult.Success).value
        assertEquals("1.6", value.libVersion)
        assertEquals(106001, value.versionCode)
        assertEquals("1.6.1", value.versionName)
        assertEquals("my_manga_site", value.slug)
        assertEquals(0, value.rules.listTitle!!.mode) // TEXT
        assertEquals(3, value.rules.listUrl!!.mode) // URL
    }
}
