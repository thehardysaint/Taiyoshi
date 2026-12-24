package app.taiyoshi.domain.creator.validate

import app.taiyoshi.domain.creator.project.Capability
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.DetailsExtraction
import app.taiyoshi.domain.creator.project.Ecosystem
import app.taiyoshi.domain.creator.project.ExtractionConfig
import app.taiyoshi.domain.creator.project.ExtractionMode
import app.taiyoshi.domain.creator.project.FieldRule
import app.taiyoshi.domain.creator.project.ListExtraction
import app.taiyoshi.domain.creator.project.PaginationConfig
import app.taiyoshi.domain.creator.project.PaginationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectValidatorTest {

    private fun validProject(
        extraction: ExtractionConfig? = ExtractionConfig(
            list = ListExtraction(
                entrySelector = "div.manga",
                title = FieldRule("a.title"),
                url = FieldRule("a.title", ExtractionMode.URL),
            ),
            details = DetailsExtraction(
                description = FieldRule("p.desc", optional = true),
                genres = FieldRule("span.genre", multiple = true, optional = true),
            ),
        ),
        capabilities: Set<Capability> = emptySet(),
        popular: app.taiyoshi.domain.creator.project.ListingConfig? =
            app.taiyoshi.domain.creator.project.ListingConfig("/popular?page={page}"),
    ) = CreatorProject(
        id = "p1",
        name = "Good Project",
        packageName = "eu.kanade.tachiyomi.extension.en.good_project",
        language = "en",
        author = "A",
        description = "D",
        baseUrl = "https://good.example",
        ecosystem = Ecosystem.TACHYOMI_API_1_6,
        capabilities = capabilities,
        popular = popular,
        extraction = extraction,
    )

    private fun report(project: CreatorProject) = ProjectValidator.validate(project)

    // -------------------------------------------------------- build ready

    @Test
    fun completeProjectIsBuildReady() {
        val r = report(validProject())
        assertTrue("errors=${r.errors}", r.isBuildReady)
        assertTrue(r.errors.isEmpty())
    }

    @Test
    fun missingExtractionIsNeverBuildReady() {
        val r = report(validProject(extraction = null))
        assertFalse(r.isBuildReady)
        assertTrue(r.errors.any { it.field == "extraction" })
        assertTrue(r.errors.any { it.message.contains("cannot be built") })
    }

    @Test
    fun missingMandatoryMetadataBlocksBuildReadiness() {
        val r = report(validProject().copy(name = "  ", packageName = "not a package"))
        assertFalse(r.isBuildReady)
        assertTrue(r.errors.any { it.field == "name" })
        assertTrue(r.errors.any { it.field == "packageName" })
    }

    // ------------------------------------------------------ identity rules

    @Test
    fun badPackageIdentifiersAreErrors() {
        for (pkg in listOf(
            "",
            "NoDots",
            "UPPER.case",
            "single",
            "a..b",
            "1start.bad",
            "has space.pkg",
        )) {
            val r = report(validProject().copy(packageName = pkg))
            assertTrue("pkg=$pkg", r.errors.any { it.field == "packageName" })
        }
    }

    @Test
    fun nonCanonicalPackageIsWarningNotError() {
        val r = report(validProject().copy(packageName = "com.example.myext.source"))
        assertTrue(r.errors.none { it.field == "packageName" })
        assertTrue(r.warnings.any { it.field == "packageName" })
        // Warning alone does not block readiness.
        assertTrue(r.isBuildReady)
    }

    @Test
    fun badLanguageIsError() {
        val r = report(validProject().copy(language = "english!!"))
        assertTrue(r.errors.any { it.field == "language" })
    }

    @Test
    fun missingAuthorAndDescriptionAreInfoOnly() {
        val r = report(validProject().copy(author = "", description = ""))
        assertTrue(r.infos.any { it.field == "author" })
        assertTrue(r.infos.any { it.field == "description" })
        assertTrue(r.isBuildReady)
    }

    // ------------------------------------------------------------- URLs

    @Test
    fun baseUrlMustBeHttp() {
        for (url in listOf("", "ftp://x.example", "example.com", "javascript:alert(1)")) {
            val r = report(validProject().copy(baseUrl = url))
            assertTrue("url=$url", r.errors.any { it.field == "baseUrl" })
        }
    }

    @Test
    fun privateBaseUrlIsWarningWithExplanation() {
        val r = report(validProject().copy(baseUrl = "http://127.0.0.1:8080"))
        assertTrue(r.errors.none { it.field == "baseUrl" })
        val w = r.warnings.firstOrNull { it.field == "baseUrl" }
        assertNotNull(w)
        assertTrue(w!!.message.contains("refuse"))
        assertTrue(r.isBuildReady)
    }

    @Test
    fun searchPatternMustHaveQueryAndPage() {
        val noQuery = report(
            validProject().copy(searchUrlPattern = "/search?page={page}"),
        )
        assertTrue(noQuery.errors.any { it.field == "searchUrlPattern" })

        val noPage = report(
            validProject().copy(searchUrlPattern = "/search?q={query}"),
        )
        assertTrue(noPage.errors.any { it.field == "searchUrlPattern" })

        val good = report(
            validProject().copy(searchUrlPattern = "/search?q={query}&page={page}"),
        )
        assertTrue(good.errors.none { it.field == "searchUrlPattern" })
    }

    @Test
    fun unknownPlaceholderIsError() {
        val r = report(
            validProject().copy(
                popular = app.taiyoshi.domain.creator.project.ListingConfig("/p?x={sort}"),
            ),
        )
        assertTrue(r.errors.any { it.message.contains("{sort}") })
    }

    // ------------------------------------------------------- capabilities

    @Test
    fun claimedButUnconfiguredCapabilityIsError() {
        val r = report(validProject(capabilities = setOf(Capability.SEARCH)))
        assertTrue(r.errors.any { it.field == "searchUrlPattern" })

        val r2 = report(validProject(capabilities = setOf(Capability.CHAPTER_LIST)))
        assertTrue(r2.errors.any { it.field == "chapters" })
    }

    @Test
    fun configuredButUnclaimedCapabilityIsInfo() {
        val r = report(validProject()) // popular configured, not claimed
        assertTrue(r.infos.any { it.message.contains("Popular") })
        assertTrue(r.isBuildReady)
    }

    @Test
    fun claimedPopularWithoutConfigIsError() {
        val r = report(
            validProject(
                popular = null,
                capabilities = setOf(Capability.POPULAR),
            ),
        )
        assertTrue(r.errors.any { it.field == "popular" })
    }

    // -------------------------------------------------------- selectors

    @Test
    fun invalidSelectorIsErrorWithMessage() {
        val extraction = ExtractionConfig(
            list = ListExtraction(
                entrySelector = "div:contains(",
                title = FieldRule("a"),
                url = FieldRule("a", ExtractionMode.URL),
            ),
        )
        val r = report(validProject(extraction = extraction))
        val issue = r.errors.firstOrNull { it.field == "list.entrySelector" }
        assertNotNull(issue)
        assertTrue(issue!!.message.contains("Invalid selector"))
    }

    @Test
    fun attrModeWithoutAttributeIsError() {
        val extraction = ExtractionConfig(
            list = ListExtraction(
                entrySelector = "div.manga",
                title = FieldRule("a", ExtractionMode.ATTR),
                url = FieldRule("a", ExtractionMode.URL),
            ),
        )
        val r = report(validProject(extraction = extraction))
        assertTrue(r.errors.any { it.field == "list.title" && it.message.contains("attribute") })
    }

    @Test
    fun emptySelectorIsError() {
        val extraction = ExtractionConfig(
            list = ListExtraction(
                entrySelector = "div",
                title = FieldRule("  "),
                url = FieldRule("a", ExtractionMode.URL),
            ),
        )
        val r = report(validProject(extraction = extraction))
        assertTrue(r.errors.any { it.field == "list.title" })
    }

    // ------------------------------------------------------ pagination

    @Test
    fun nextLinkPaginationNeedsSelector() {
        val r = report(
            validProject().copy(
                pagination = PaginationConfig(PaginationType.NEXT_LINK, nextSelector = null),
            ),
        )
        assertTrue(r.errors.any { it.field == "pagination" })

        val good = report(
            validProject().copy(
                pagination = PaginationConfig(PaginationType.NEXT_LINK, nextSelector = "a.next"),
            ),
        )
        assertTrue(good.errors.none { it.field == "pagination" })
    }

    @Test
    fun pageParamWithoutPagePlaceholderIsWarning() {
        val r = report(
            validProject().copy(
                popular = app.taiyoshi.domain.creator.project.ListingConfig("/popular"),
            ),
        )
        assertTrue(r.warnings.any { it.field == "pagination" && it.message.contains("{page}") })
        // Warning does not block.
        assertTrue(r.isBuildReady)
    }

    @Test
    fun nextPageInvalidSelectorIsError() {
        val r = report(
            validProject().copy(
                pagination = PaginationConfig(
                    PaginationType.NEXT_LINK,
                    nextSelector = "a::before",
                ),
            ),
        )
        assertTrue(r.errors.any { it.field == "pagination.nextSelector" })
    }

    // -------------------------------------------------------- endpoints

    @Test
    fun noEndpointsAtAllIsWarning() {
        val r = report(
            validProject(popular = null).copy(searchUrlPattern = null, latest = null),
        )
        assertTrue(r.warnings.any { it.field == "endpoints" })
    }

    @Test
    fun listEndpointsWithoutListRulesIsError() {
        val extraction = ExtractionConfig(
            details = DetailsExtraction(description = FieldRule("p", optional = true)),
        )
        val r = report(validProject(extraction = extraction))
        assertTrue(r.errors.any { it.field == "list" })
    }

    // ------------------------------------------------- report separation

    @Test
    fun severitiesAreSeparated() {
        val r = report(
            validProject(
                extraction = null,
                capabilities = setOf(Capability.SEARCH),
            ).copy(author = "", description = ""),
        )
        assertTrue(r.errors.isNotEmpty())
        assertTrue(r.warnings.isNotEmpty() || r.infos.isNotEmpty())
        // No ERROR appears in warnings/infos lists and vice versa.
        assertTrue(r.errors.all { it.severity == IssueSeverity.ERROR })
        assertTrue(r.warnings.all { it.severity == IssueSeverity.WARNING })
        assertTrue(r.infos.all { it.severity == IssueSeverity.INFO })
        assertFalse(r.isBuildReady)
    }

    @Test
    fun selectorErrorHelper() {
        assertNull(ProjectValidator.selectorError("div.manga > a[href]"))
        assertNotNull(ProjectValidator.selectorError(":not(x)"))
        assertNotNull(ProjectValidator.selectorError(""))
    }

    @Test
    fun versionBoundsChecked() {
        val r = report(validProject().copy(extensionVersionCode = 0))
        assertTrue(r.errors.any { it.field == "extensionVersionCode" })
        val r2 = report(validProject().copy(extensionVersionName = ""))
        assertTrue(r2.errors.any { it.field == "extensionVersionName" })
    }
}
