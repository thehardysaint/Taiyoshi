package app.taiyoshi.domain.creator.html

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlParserTest {

    @Test
    fun parsesNestedStructure() {
        val root = HtmlParser.parse("<div id='a'><p>Hello <b>world</b></p></div>")
        val div = root.childElements().single()
        assertEquals("div", div.tag)
        assertEquals("a", div.attr("id"))
        val p = div.childElements().single()
        assertEquals("p", p.tag)
        assertEquals("Hello world", p.text())
        val b = p.childElements().single()
        assertEquals("b", b.tag)
    }

    @Test
    fun lowercasesTagsAndAttributes() {
        val root = HtmlParser.parse("<DIV CLASS=\"Foo\"><IMG SRC=x></DIV>")
        val div = root.childElements().single()
        assertEquals("div", div.tag)
        assertTrue(div.hasAttr("class"))
        assertEquals("Foo", div.attr("class"))
        assertEquals("img", div.childElements().single().tag)
    }

    @Test
    fun decodesEntitiesInTextAndAttributes() {
        val root = HtmlParser.parse(
            "<p>a &amp; b &lt;tag&gt; &copy; &#65; &#x42; unknown &bogus;</p>",
        )
        val text = root.childElements().single().text()
        assertEquals("a & b <tag> © A B unknown &bogus;", text)

        val img = HtmlParser.parse("<img alt=\"x &amp; y\">").childElements().single()
        assertEquals("x & y", img.attr("alt"))
    }

    @Test
    fun voidElementsDoNotSwallowSiblings() {
        val root = HtmlParser.parse("<p>one<br>two<img src='a.png'>three</p>")
        val p = root.childElements().single()
        assertEquals("one two three", p.text())
        assertEquals(1, p.childElements().count { it.tag == "img" })
    }

    @Test
    fun impliedClosesLiAndTr() {
        val root = HtmlParser.parse("<ul><li>a<li>b<li>c</ul>")
        val ul = root.childElements().single()
        assertEquals(3, ul.childElements().size)
        assertEquals(listOf("a", "b", "c"), ul.childElements().map { it.text() })

        val table = HtmlParser.parse(
            "<table><tr><td>1<td>2<tr><td>3<td>4</table>",
        ).childElements().single()
        val rows = table.childElements().filter { it.tag == "tr" }
        assertEquals(2, rows.size)
        assertEquals(2, rows[0].childElements().size)
    }

    @Test
    fun unclosedTagsCloseAtEof() {
        val root = HtmlParser.parse("<div><span>text")
        val div = root.childElements().single()
        assertEquals("text", div.childElements().single().text())
    }

    @Test
    fun strayCloseTagIsIgnored() {
        val root = HtmlParser.parse("</div><p>ok</p></span>")
        assertEquals("p", root.childElements().single().tag)
        assertEquals("ok", root.childElements().single().text())
    }

    @Test
    fun strayLtIsText() {
        val root = HtmlParser.parse("<p>1 < 2 and a<b</p>")
        val p = root.childElements().single()
        assertTrue(p.text().contains("1 < 2"))
    }

    @Test
    fun scriptContentIsRawText() {
        val root = HtmlParser.parse(
            "<div><script>if (a < b) { x = '</p>'; }</script><p>after</p></div>",
        )
        val div = root.childElements().single()
        assertEquals(2, div.childElements().size)
        assertEquals("after", div.childElements()[1].text())
        val script = div.childElements()[0]
        assertTrue(script.text().isEmpty()) // script text not part of text()
        // Raw text is preserved unescaped in serialization.
        assertTrue(script.html().contains("if (a < b)"))
    }

    @Test
    fun commentsAndDoctypeAreSkipped() {
        val root = HtmlParser.parse(
            "<!DOCTYPE html><!-- comment --><p>hi</p>",
        )
        assertEquals(1, root.childElements().size)
        assertEquals("hi", root.childElements().single().text())
    }

    @Test
    fun malformedInputNeverThrows() {
        val samples = listOf(
            "",
            "<",
            "<<>>",
            "<div",
            "<div class=",
            "<div class='unclosed>",
            "<p><a href='x'>link</p>",
            "<a><a>nested anchors</a>",
            "\u0000\u0001<p>weird</p>",
            "<table><tr><td><table><tr><td>nested</table>",
            "text only",
            "<h1>one<h2>two",
        )
        for (sample in samples) {
            val root = HtmlParser.parse(sample) // must not throw
            assertTrue(root.tag == "#root")
        }
    }

    @Test
    fun textCollapsesWhitespaceLikeJsoup() {
        val root = HtmlParser.parse("<p>  hello\n\n   world  </p>")
        assertEquals("hello world", root.childElements().single().text())
    }

    @Test
    fun outerHtmlRoundTripsStructure() {
        val src = "<div class=\"x\"><p>hi &amp; bye</p></div>"
        val root = HtmlParser.parse(src)
        val out = root.childElements().single().outerHtml()
        val reparsed = HtmlParser.parse(out).childElements().single()
        assertEquals("hi & bye", reparsed.text())
        assertEquals("x", reparsed.attr("class"))
    }

    @Test
    fun resolveUrlHandlesRelativeForms() {
        val base = "https://site.example/manga/list/"
        assertEquals(
            "https://site.example/other",
            HtmlNode.resolveUrl(base, "/other"),
        )
        // RFC 3986: base path ends with a segment, so "other" appends.
        assertEquals(
            "https://site.example/manga/list/other",
            HtmlNode.resolveUrl(base, "other"),
        )
        assertEquals(
            "https://cdn.example/i.png",
            HtmlNode.resolveUrl(base, "https://cdn.example/i.png"),
        )
        assertEquals(
            "https://site.example/i.png",
            HtmlNode.resolveUrl(base, "//site.example/i.png"),
        )
    }

    @Test
    fun siblingAndIndexHelpersWork() {
        val root = HtmlParser.parse("<ul><li>1</li><li>2</li><li>3</li></ul>")
        val items = root.descendantElements().filter { it.tag == "li" }
        assertEquals(1, items[0].elementSiblingIndex())
        assertEquals(3, items[2].elementSiblingIndex())
        assertEquals(items[0], items[1].previousElementSibling())
        assertEquals(items[2], items[1].nextElementSibling())
        assertEquals(null, items[0].previousElementSibling())
    }

    @Test
    fun descendantElementsExcludesSelf() {
        val root = HtmlParser.parse("<div id='self'><span>a</span></div>")
        val div = root.childElements().single()
        assertFalse(div.descendantElements().contains(div))
        assertTrue(div.selfAndDescendants().contains(div))
        assertEquals(1, div.descendantElements().size)
    }
}
