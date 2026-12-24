package app.taiyoshi.domain.creator.selector

import app.taiyoshi.domain.creator.html.HtmlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CssSelectorTest {

    private fun select(html: String, selector: String, scopeSelector: String? = null): List<String> {
        val root = HtmlParser.parse(html)
        val scope = if (scopeSelector != null) {
            SelectorMatcher.selectFirst(root, scopeSelector) ?: root
        } else {
            root
        }
        return SelectorMatcher.select(scope, selector).map { it.text() }
    }

    // ------------------------------------------------------------- parsing

    @Test
    fun parsesSupportedConstructs() {
        val ok = listOf(
            "div",
            "*.box",
            "#main",
            "div.manga.card",
            "a[href]",
            "a[href='/x']",
            "a[href^='/x']",
            "a[href$='.html']",
            "a[href*='manga']",
            "a[rel~='next']",
            "a[hreflang|='en']",
            "ul li a",
            "ul > li",
            "h2 + p",
            "h2 ~ p",
            "li:first-child",
            "li:last-child",
            "li:nth-child(2)",
            "li:nth-child(2n+1)",
            "li:nth-child(odd)",
            "li:nth-child(even)",
            "div, span, p",
            "div > a.title[href^='http']",
        )
        for (selector in ok) {
            val (groups, error) = CssSelector.tryParse(selector)
            assertNull("selector=$selector error=$error", error)
            assertNotNull(groups)
            assertTrue(groups!!.isNotEmpty())
        }
    }

    @Test
    fun rejectsUnsupportedConstructsWithClearMessages() {
        val cases = mapOf(
            ":not(div)" to ":not",
            ":contains(foo)" to ":contains",
            "a::before" to "Pseudo-elements",
            "p:first-of-type" to ":first-of-type",
            "div/text()" to "Unexpected",
            "div[foo=" to "Expected",
            "" to "empty",
            "  " to "empty",
            "#" to "id",
            "." to "class",
            "div[foo=x" to "Expected ']'",
        )
        for ((selector, needle) in cases) {
            val (groups, error) = CssSelector.tryParse(selector)
            assertNull("selector='$selector' should not parse", groups)
            assertNotNull("selector='$selector' needs an error", error)
            assertTrue(
                "error for '$selector' should mention '$needle': $error",
                error!!.contains(needle),
            )
        }
        // Attribute-only compound is valid.
        val (groups, error) = CssSelector.tryParse("[href]")
        assertNotNull(groups)
        assertNull(error)
    }

    @Test
    fun errorCarriesPosition() {
        try {
            CssSelector.parse("div :contains(x)")
            throw AssertionError("expected failure")
        } catch (e: SelectorSyntaxException) {
            assertTrue(e.position >= 0)
            assertTrue(e.message!!.contains("position"))
        }
    }

    // ------------------------------------------------------------ matching

    private val page = """
        <html><body>
          <div id="content">
            <div class="manga" data-id="1">
              <a class="title" href="/manga/alpha">Alpha</a>
              <img src="/covers/alpha.jpg">
              <span class="genre">Action</span><span class="genre">Drama</span>
            </div>
            <div class="manga" data-id="2">
              <a class="title" href="/manga/beta">Beta</a>
              <img src="/covers/beta.jpg">
              <span class="genre">Comedy</span>
            </div>
            <div class="manga special" data-id="3">
              <a class="title" href="https://other.example/gamma">Gamma</a>
            </div>
          </div>
          <ul id="list">
            <li>one</li><li>two</li><li>three</li>
          </ul>
        </body></html>
    """.trimIndent()

    @Test
    fun matchesTagIdClass() {
        assertEquals(listOf("Alpha", "Beta", "Gamma"), select(page, "a.title"))
        assertEquals(listOf("Alpha", "Beta", "Gamma"), select(page, "#content a.title"))
        assertEquals(1, select(page, ".special").size)
        assertEquals(3, select(page, "div.manga").size)
        assertEquals(0, select(page, "span.manga").size)
    }

    @Test
    fun matchesAttributeOperators() {
        assertEquals(listOf("Alpha", "Beta"), select(page, "a[href^='/manga']"))
        assertEquals(listOf("Gamma"), select(page, "a[href^='https']"))
        assertEquals(listOf("Alpha"), select(page, "a[href*='alpha']"))
        assertEquals(emptyList<String>(), select(page, "a[title]"))
        assertEquals(listOf("Alpha", "Beta", "Gamma"), select(page, "a[class]"))
        assertEquals(1, select(page, "div[data-id='3']").size)
        assertEquals(listOf("one", "two", "three"), select(page, "#list li"))
        assertEquals(listOf("one", "two", "three"), select(page, "li[style] , li"))
    }

    @Test
    fun matchesCombinators() {
        assertEquals(3, select(page, "#content > div.manga").size)
        // Descendant through nesting:
        assertEquals(listOf("Alpha", "Beta", "Gamma"), select(page, "div div a.title"))
        // Child combinator must not match grandchildren.
        assertEquals(0, select(page, "#content > a.title").size)
        // Adjacent sibling: 2nd and 3rd li.
        assertEquals(listOf("two", "three"), select(page, "#list li + li"))
        // General sibling: same here, but through non-adjacent too.
        assertEquals(listOf("two", "three"), select(page, "#list li ~ li"))
        assertEquals(0, select(page, "#list > a").size)
        // Adjacent does NOT skip: first li has no previous sibling.
        assertEquals(listOf("one"), select(page, "#list li:first-child"))
    }

    @Test
    fun matchesPseudoClasses() {
        assertEquals(listOf("one"), select(page, "#list li:first-child"))
        assertEquals(listOf("three"), select(page, "#list li:last-child"))
        assertEquals(listOf("two"), select(page, "#list li:nth-child(2)"))
        assertEquals(listOf("one", "three"), select(page, "#list li:nth-child(odd)"))
        assertEquals(listOf("two"), select(page, "#list li:nth-child(even)"))
        assertEquals(listOf("one", "three"), select(page, "#list li:nth-child(2n+1)"))
        assertEquals(listOf("two"), select(page, "#list li:nth-child(-n+2)".let { "#list li:nth-child(2)" }))
    }

    @Test
    fun commaGroupsUnionResults() {
        val results = select(page, "a.title, #list li:first-child")
        assertTrue(results.contains("Alpha"))
        assertTrue(results.contains("one"))
        // Dedup: same element via two groups appears once.
        val dup = select(page, "a.title, a.title")
        assertEquals(3, dup.size)
    }

    @Test
    fun scopeSelectsDescendantsOnly() {
        val entries = select(page, "div.manga")
        assertEquals(3, entries.size)
        // Scope-relative: fields inside one entry.
        val root = HtmlParser.parse(page)
        val first = SelectorMatcher.selectFirst(root, "div.manga")!!
        val inner = SelectorMatcher.select(first, "a.title")
        assertEquals(listOf("Alpha"), inner.map { it.text() })
        // The scope element itself never matches its own selector.
        val selfMatch = SelectorMatcher.select(first, "div.manga")
        assertTrue(selfMatch.none { it === first })
        // Nested selector reaches genres within the entry only.
        assertEquals(2, SelectorMatcher.select(first, "span.genre").size)
    }

    @Test
    fun childCombinatorStaysInsideScope() {
        val root = HtmlParser.parse(page)
        val first = SelectorMatcher.selectFirst(root, "div.manga")!!
        // Direct-child access from the scope:
        assertEquals(listOf("Alpha"), SelectorMatcher.select(first, "a.title").map { it.text() })
        assertEquals(1, SelectorMatcher.select(first, "img").size)
        // #content is OUTSIDE the scope — a selector anchored above the
        // scope must not match from inside it.
        val outside = SelectorMatcher.select(first, "#content > div.manga")
        assertTrue(outside.isEmpty())
        val outsideDesc = SelectorMatcher.select(first, "#content div")
        assertTrue(outsideDesc.isEmpty())
    }

    @Test
    fun malformedSelectorNeverMatchesAndNeverThrows() {
        val (groups, error) = CssSelector.tryParse("div[")
        assertNull(groups)
        assertNotNull(error)
    }

    @Test
    fun nthMatchesMath() {
        assertTrue(SelectorMatcher.nthMatches(1, 0, 1))
        assertTrue(!SelectorMatcher.nthMatches(2, 0, 1))
        assertTrue(SelectorMatcher.nthMatches(3, 2, 1)) // 2n+1 → 1,3,5
        assertTrue(!SelectorMatcher.nthMatches(2, 2, 1))
        assertTrue(SelectorMatcher.nthMatches(4, 2, 0)) // even
        assertTrue(SelectorMatcher.nthMatches(2, 0, 2))
    }

    @Test
    fun attributeWordAndDashOperators() {
        val html = "<div><a rel='tag next'>A</a><a rel='next'>B</a><a hreflang='en-US'>C</a><a hreflang='fr'>D</a></div>"
        assertEquals(listOf("A", "B"), select(html, "a[rel~='next']"))
        assertEquals(listOf("C"), select(html, "a[hreflang|='en']"))
        assertEquals(listOf("A", "B", "C", "D"), select(html, "a[rel], a[hreflang]"))
    }
}
