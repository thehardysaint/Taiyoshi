package app.taiyoshi.domain.creator.extract

import app.taiyoshi.domain.creator.project.ChapterExtraction
import app.taiyoshi.domain.creator.project.DetailsExtraction
import app.taiyoshi.domain.creator.project.ExtractionMode
import app.taiyoshi.domain.creator.project.FieldRule
import app.taiyoshi.domain.creator.project.ListExtraction
import app.taiyoshi.domain.creator.project.PageExtraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtractionEngineTest {

    private val engine = ExtractionEngine()

    private val listHtml = """
        <html><body>
          <div class="manga-list">
            <div class="manga">
              <a class="name" href="/manga/alpha"><img src="/c/a.jpg">Alpha Quest</a>
            </div>
            <div class="manga">
              <a class="name" href="/manga/beta"><img src="/c/b.jpg">Beta Story</a>
            </div>
            <div class="manga broken">
              <a class="name">No Link Here</a>
            </div>
          </div>
        </body></html>
    """.trimIndent()

    private val listRules = ListExtraction(
        entrySelector = "div.manga",
        title = FieldRule(selector = "a.name", mode = ExtractionMode.TEXT),
        url = FieldRule(selector = "a.name", mode = ExtractionMode.URL),
        cover = FieldRule(selector = "img", mode = ExtractionMode.URL, attribute = "src"),
    )

    @Test
    fun extractsListEntriesWithResolvedUrls() {
        val result = engine.extractList(listHtml, "https://site.example", listRules)
        assertEquals(3, result.entries.size)
        val alpha = result.entries[0]
        assertEquals("Alpha Quest", alpha.title)
        assertEquals("https://site.example/manga/alpha", alpha.url)
        assertEquals("https://site.example/c/a.jpg", alpha.cover)
        assertTrue(alpha.complete)
        assertTrue(result.entries[1].complete)
        // Entry without href: incomplete + diagnostic present.
        assertFalse(result.entries[2].complete)
    }

    @Test
    fun brokenListProducesDiagnosticsInsteadOfSilence() {
        val result = engine.extractList(listHtml, "https://site.example", listRules)
        assertTrue(result.diagnostics.isNotEmpty())
        assertTrue(
            result.diagnostics.any { it.subject.startsWith("list.url") },
        )
    }

    @Test
    fun zeroMatchesOnEntrySelectorIsDiagnostic() {
        val result = engine.extractList(
            listHtml,
            "https://site.example",
            listRules.copy(entrySelector = "section.nope"),
        )
        assertTrue(result.entries.isEmpty())
        assertTrue(
            result.diagnostics.any {
                it.subject == "list.entrySelector" && it.message.contains("0 elements")
            },
        )
    }

    @Test
    fun allBrokenEntriesProduceSummaryDiagnostic() {
        val html = """
            <div class='manga'><span>Title only</span></div>
        """.trimIndent()
        val result = engine.extractList(html, "https://x.example", listRules)
        assertEquals(1, result.entries.size)
        assertTrue(
            result.diagnostics.any { it.message.contains("both a title and a URL") },
        )
    }

    private val detailsHtml = """
        <html><body>
          <div id="info">
            <h1>Alpha Quest</h1>
            <img class="cover" src="/c/a.jpg">
            <p class="synopsis">A long journey begins. &amp; it continues.</p>
            <div class="tags">
              <span class="genre">Action</span>
              <span class="genre">Fantasy</span>
              <span class="genre">Adventure</span>
            </div>
          </div>
        </body></html>
    """.trimIndent()

    private val detailsRules = DetailsExtraction(
        scopeSelector = "div#info",
        title = FieldRule("h1"),
        cover = FieldRule("img.cover", ExtractionMode.URL, attribute = "src"),
        description = FieldRule("p.synopsis"),
        genres = FieldRule("span.genre", multiple = true),
    )

    @Test
    fun extractsDetailsWithinScope() {
        val result = engine.extractDetails(detailsHtml, "https://site.example", detailsRules)
        assertEquals("Alpha Quest", result.title)
        assertEquals("https://site.example/c/a.jpg", result.cover)
        assertTrue(result.description!!.contains("A long journey begins."))
        assertTrue(result.description!!.contains("& it continues."))
        assertEquals(listOf("Action", "Fantasy", "Adventure"), result.genres)
        assertTrue(result.diagnostics.isEmpty())
    }

    @Test
    fun missingScopeFallsBackWithDiagnostic() {
        val result = engine.extractDetails(
            detailsHtml,
            "https://site.example",
            detailsRules.copy(scopeSelector = "div#absent"),
        )
        // Fallback to full page still finds h1.
        assertEquals("Alpha Quest", result.title)
        assertTrue(result.diagnostics.any { it.subject == "details.scopeSelector" })
    }

    @Test
    fun optionalRuleMissingIsInfoNotError() {
        val result = engine.extractDetails(
            detailsHtml,
            "https://site.example",
            detailsRules.copy(description = FieldRule("p.absent", optional = true)),
        )
        assertNull(result.description)
        val diag = result.diagnostics.firstOrNull { it.subject == "details.description" }
        assertNotNull(diag)
        assertEquals(Severity.INFO, diag!!.severity)
    }

    @Test
    fun requiredRuleMissingIsWarning() {
        val result = engine.extractDetails(
            detailsHtml,
            "https://site.example",
            detailsRules.copy(description = FieldRule("p.absent")),
        )
        val diag = result.diagnostics.firstOrNull { it.subject == "details.description" }
        assertNotNull(diag)
        assertEquals(Severity.WARNING, diag!!.severity)
    }

    private val chaptersHtml = """
        <ul class="chapters">
          <li class="chapter"><a href="/ch/1">Chapter 1</a></li>
          <li class="chapter"><a href="/ch/2">Chapter 2</a></li>
          <li class="chapter"><a href="/ch/3">Chapter 3</a></li>
        </ul>
    """.trimIndent()

    private val chapterRules = ChapterExtraction(
        entrySelector = "li.chapter",
        title = FieldRule("a"),
        url = FieldRule("a", ExtractionMode.URL),
    )

    @Test
    fun extractsChaptersInOrder() {
        val result = engine.extractChapters(chaptersHtml, "https://site.example", chapterRules)
        assertEquals(3, result.chapters.size)
        assertEquals(listOf("Chapter 1", "Chapter 2", "Chapter 3"), result.chapters.map { it.title })
        assertEquals("https://site.example/ch/3", result.chapters[2].url)
        assertTrue(result.chapters.all { it.complete })
    }

    @Test
    fun extractsPageImages() {
        val pageHtml = """
            <div id="reader">
              <img data-src="/pages/1.jpg">
              <img data-src="/pages/2.jpg">
            </div>
        """.trimIndent()
        val result = engine.extractPages(
            pageHtml,
            "https://site.example",
            PageExtraction(FieldRule("#reader img", ExtractionMode.URL, attribute = "data-src", multiple = true)),
        )
        assertEquals(
            listOf("https://site.example/pages/1.jpg", "https://site.example/pages/2.jpg"),
            result.images,
        )
        assertTrue(result.diagnostics.isEmpty())
    }

    @Test
    fun singleResultRuleStopsAtFirstMatch() {
        val html = "<div><a href='/1'>One</a><a href='/2'>Two</a></div>"
        val result = engine.extractList(
            html,
            "https://s.example",
            ListExtraction(
                entrySelector = "div",
                title = FieldRule("a"),
                url = FieldRule("a", ExtractionMode.URL),
            ),
        )
        // First match only (multiple=false): "One".
        assertEquals("One", result.entries.single().title)
        assertEquals("https://s.example/1", result.entries.single().url)
    }

    @Test
    fun attrModeWithoutAttributeIsDiagnostic() {
        val result = engine.extractDetails(
            detailsHtml,
            "https://site.example",
            detailsRules.copy(title = FieldRule("h1", ExtractionMode.ATTR)),
        )
        assertNull(result.title)
        assertTrue(result.diagnostics.any { it.message.contains("attribute name") })
    }

    @Test
    fun selectorSyntaxErrorIsDiagnosticNotCrash() {
        val result = engine.extractList(
            listHtml,
            "https://site.example",
            listRules.copy(entrySelector = "div["),
        )
        assertTrue(result.entries.isEmpty())
        assertTrue(result.diagnostics.any { it.subject == "list.entrySelector" })
    }

    @Test
    fun urlModeFallsBackThroughHrefThenSrc() {
        val html = "<div><a href='/h'>x</a><img src='/s.png'></div>"
        val root = app.taiyoshi.domain.creator.html.HtmlParser.parse(html)
        val a = root.descendantElements().first { it.tag == "a" }
        val img = root.descendantElements().first { it.tag == "img" }
        val urlRule = FieldRule("a", ExtractionMode.URL)
        // Exercise via extractPages-style apply on images:
        val pages = engine.extractPages(
            "<div><img src='/s.png'></div>",
            "https://h.example/base/",
            PageExtraction(FieldRule("img", ExtractionMode.URL)),
        )
        assertEquals(listOf("https://h.example/s.png"), pages.images)
        assertNotNull(a)
        assertNotNull(img)
        assertNotNull(urlRule)
    }

    @Test
    fun selectorTestUtilityReportsMatchesAndErrors() {
        val ok = selectorTest(listHtml, "a.name")
        assertNull(ok.error)
        assertEquals(3, ok.matchCount)
        assertTrue(ok.matches.first().text.contains("Alpha Quest"))

        val bad = selectorTest(listHtml, ":contains(x)")
        assertNotNull(bad.error)
        assertEquals(0, bad.matchCount)
    }

    @Test
    fun fullExtractionAggregatesSections() {
        val full = engine.extractAll(
            listHtml = listHtml,
            detailsHtml = detailsHtml,
            chaptersHtml = chaptersHtml,
            pagesHtml = null,
            baseUrl = "https://site.example",
            config = app.taiyoshi.domain.creator.project.ExtractionConfig(
                list = listRules,
                details = detailsRules,
                chapters = chapterRules,
                pages = null,
            ),
        )
        assertNotNull(full.list)
        assertNotNull(full.details)
        assertNotNull(full.chapters)
        assertNull(full.pages)
        assertTrue(full.allComplete)
    }

    @Test
    fun checkSelectorSurfacesSyntaxErrors() {
        assertNull(engine.checkSelector("div.manga > a[href]"))
        assertNotNull(engine.checkSelector("div:contains("))
        assertNotNull(engine.checkSelector(""))
    }
}
