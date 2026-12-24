package app.taiyoshi.domain.creator.net

import app.taiyoshi.core.common.TaiyoshiResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPatternTest {

    private fun build(
        baseUrl: String = "https://site.example",
        pattern: String,
        page: Int = 1,
        query: String? = null,
    ) = UrlPattern.build(baseUrl, pattern, page, query)

    @Test
    fun substitutesPageAndQuery() {
        val r = build(pattern = "/search?q={query}&page={page}", page = 3, query = "one piece")
        assertTrue(r is TaiyoshiResult.Success)
        assertEquals(
            "https://site.example/search?q=one%20piece&page=3",
            (r as TaiyoshiResult.Success).value,
        )
    }

    @Test
    fun resolvesPathAgainstBaseUrl() {
        val r = build(pattern = "/popular?page={page}", page = 2)
        assertEquals(
            "https://site.example/popular?page=2",
            (r as TaiyoshiResult.Success).value,
        )
    }

    @Test
    fun absolutePatternPassesThrough() {
        val r = build(pattern = "https://cdn.example/list?page={page}", page = 5)
        assertEquals(
            "https://cdn.example/list?page=5",
            (r as TaiyoshiResult.Success).value,
        )
    }

    @Test
    fun searchWithoutQueryFails() {
        val r = build(pattern = "/search?q={query}", query = null)
        assertTrue(r is TaiyoshiResult.Error)
        assertTrue((r as TaiyoshiResult.Error).failure.message.contains("query"))
    }

    @Test
    fun unknownPlaceholderFails() {
        val r = build(pattern = "/list?sort={sort}")
        assertTrue(r is TaiyoshiResult.Error)
        assertTrue((r as TaiyoshiResult.Error).failure.message.contains("{sort}"))
    }

    @Test
    fun blankPatternFails() {
        assertTrue(build(pattern = "") is TaiyoshiResult.Error)
        assertTrue(build(pattern = "   ") is TaiyoshiResult.Error)
    }

    @Test
    fun builtUrlMustPassSsrFPolicy() {
        // Private targets are rejected at build time too — the test
        // environment must never request them.
        val r = build(baseUrl = "https://site.example", pattern = "http://127.0.0.1/x")
        // pattern starts with "http" so checkPattern-style prefix passes,
        // but the resolved URL is a loopback literal → blocked.
        assertTrue(r is TaiyoshiResult.Error)
        assertTrue((r as TaiyoshiResult.Error).failure.message.contains("loopback"))
    }

    @Test
    fun queryIsEncoded() {
        val r = build(pattern = "/s?q={query}&page={page}", query = "a b&c=d")
        val url = (r as TaiyoshiResult.Success).value
        assertTrue(url.contains("q=a%20b%26c%3Dd"))
    }

    @Test
    fun checkPatternShapes() {
        assertNull(UrlPattern.checkPattern("/popular?page={page}", requirePage = true))
        assertNull(UrlPattern.checkPattern("https://x.example/list"))
        assertNotNull(UrlPattern.checkPattern("", requirePage = false))
        assertNotNull(UrlPattern.checkPattern("/has space", requirePage = false))
        assertNotNull(UrlPattern.checkPattern("/p?x={sort}", requirePage = false))
        assertNotNull(UrlPattern.checkPattern("relative-no-slash", requirePage = false))
        assertNotNull(
            UrlPattern.checkPattern("/popular", requirePage = true),
        )
    }

    @Test
    fun placeholderHelpers() {
        assertTrue(UrlPattern.hasPagePlaceholder("/x?page={page}"))
        assertTrue(UrlPattern.hasQueryPlaceholder("/x?q={query}"))
        assertTrue(!UrlPattern.hasPagePlaceholder("/x"))
        assertTrue(!UrlPattern.hasQueryPlaceholder("/x"))
    }

    @Test
    fun encodeQueryMatchesExpectations() {
        assertEquals("hello%20world", UrlPattern.encodeQuery("hello world"))
        assertEquals("a%26b", UrlPattern.encodeQuery("a&b"))
        assertEquals("%2F%3F", UrlPattern.encodeQuery("/?"))
        assertEquals("%E6%97%A5", UrlPattern.encodeQuery("日"))
    }
}
