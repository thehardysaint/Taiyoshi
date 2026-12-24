package app.taiyoshi.domain.creator.html

/**
 * Lenient HTML parser.
 *
 * Recovery rules (documented so tests pin them):
 *  - Tag and attribute names are lower-cased.
 *  - Unclosed tags are closed at end of input.
 *  - A stray `</x>` with no matching open tag is ignored.
 *  - Stray `<` that does not start a tag/comment/doctype is text.
 *  - Implied closes: `li`, `dd`/`dt`, `td`/`th`, `tr`, `p`, `option`,
 *    `a`-in-`a`, `thead`/`tbody`/`tfoot` close the corresponding open
 *    elements (browser-style, good enough for extraction targets).
 *  - `<script>`/`<style>` contents are raw text until the close tag.
 *  - Entities are decoded in text and attribute values.
 *  - Never throws.
 */
object HtmlParser {

    fun parse(html: String): HtmlNode.Element {
        val root = HtmlNode.Element("#root")
        val stack = ArrayDeque<HtmlNode.Element>()
        stack.addLast(root)

        var i = 0
        val n = html.length
        while (i < n) {
            val lt = html.indexOf('<', i)
            if (lt < 0) {
                appendText(stack.last(), html.substring(i))
                break
            }
            if (lt > i) {
                appendText(stack.last(), html.substring(i, lt))
            }
            i = when {
                html.startsWith("<!--", lt) -> {
                    val end = html.indexOf("-->", lt + 4)
                    val body = if (end >= 0) html.substring(lt + 4, end) else html.substring(lt + 4)
                    stack.last().appendChild(HtmlNode.Comment(body))
                    if (end >= 0) end + 3 else n
                }
                html.startsWith("<!", lt) -> {
                    val end = html.indexOf('>', lt + 2)
                    if (end >= 0) end + 1 else n
                }
                html.startsWith("</", lt) -> {
                    val end = html.indexOf('>', lt + 2)
                    val name = if (end >= 0) {
                        html.substring(lt + 2, end).trim().lowercase()
                    } else ""
                    closeElement(stack, name)
                    if (end >= 0) end + 1 else n
                }
                lt + 1 < n && html[lt + 1].isLetter() -> {
                    parseOpenTag(html, lt, stack)
                }
                else -> {
                    // Stray '<' — literal text.
                    stack.last().appendChild(HtmlNode.Text("<"))
                    lt + 1
                }
            }
        }
        return root
    }

    /** Returns index just past the consumed tag (or end of input). */
    private fun parseOpenTag(
        html: String,
        start: Int,
        stack: ArrayDeque<HtmlNode.Element>,
    ): Int {
        var i = start + 1
        val n = html.length
        // Tag name
        val nameStart = i
        while (i < n && (html[i].isLetterOrDigit() || html[i] == '-' || html[i] == ':')) i++
        val tag = html.substring(nameStart, i).lowercase()
        if (tag.isEmpty()) {
            // Not actually a tag (e.g. `<123>`); treat '<' as text.
            stack.last().appendChild(HtmlNode.Text("<"))
            return start + 1
        }

        // Attributes
        val attributes = LinkedHashMap<String, String>()
        var selfClosing = false
        while (i < n) {
            while (i < n && html[i].isWhitespace()) i++
            if (i >= n) break
            when (html[i]) {
                '>' -> {
                    i++
                    break
                }
                '/' -> {
                    i++
                    if (i < n && html[i] == '>') {
                        selfClosing = true
                        i++
                        break
                    }
                }
                else -> {
                    val attrNameStart = i
                    while (i < n && !html[i].isWhitespace() &&
                        html[i] != '=' && html[i] != '>' && html[i] != '/'
                    ) {
                        i++
                    }
                    val attrName = html.substring(attrNameStart, i).lowercase()
                    if (attrName.isEmpty()) {
                        i++ // safety: never loop forever
                        continue
                    }
                    var attrValue = ""
                    var j = i
                    while (j < n && html[j].isWhitespace()) j++
                    if (j < n && html[j] == '=') {
                        j++
                        while (j < n && html[j].isWhitespace()) j++
                        if (j < n && (html[j] == '"' || html[j] == '\'')) {
                            val quote = html[j]
                            j++
                            val valueStart = j
                            while (j < n && html[j] != quote) j++
                            attrValue = html.substring(valueStart, j)
                            if (j < n) j++ // closing quote
                        } else {
                            val valueStart = j
                            while (j < n && !html[j].isWhitespace() && html[j] != '>') j++
                            attrValue = html.substring(valueStart, j)
                        }
                        i = j
                    }
                    attributes.putIfAbsent(attrName, decodeEntities(attrValue))
                }
            }
        }

        val element = HtmlNode.Element(tag, attributes)

        // Implied closes before attaching the new element.
        applyImpliedCloses(stack, tag)

        val parent = stack.last()
        parent.appendChild(element)

        val isVoid = tag in HtmlNode.VOID_TAGS || selfClosing
        if (!isVoid) {
            if (tag == "script" || tag == "style") {
                // Raw text until matching close tag.
                val closeIdx = indexOfCloseTag(html, i, tag)
                val body = if (closeIdx != null) {
                    html.substring(i, closeIdx.first)
                } else {
                    html.substring(i)
                }
                if (body.isNotEmpty()) {
                    element.appendChild(HtmlNode.Text(body))
                }
                return closeIdx?.second ?: n
            }
            stack.addLast(element)
        }
        return i
    }

    /** Case-insensitive search for `</tag`; returns (bodyEnd, indexAfterClose). */
    private fun indexOfCloseTag(html: String, from: Int, tag: String): Pair<Int, Int>? {
        val lower = html.lowercase()
        val idx = lower.indexOf("</$tag", from)
        if (idx < 0) return null
        val gt = html.indexOf('>', idx)
        val bodyEnd = idx
        val after = if (gt >= 0) gt + 1 else html.length
        return bodyEnd to after
    }

    private fun applyImpliedCloses(stack: ArrayDeque<HtmlNode.Element>, incoming: String) {
        fun topIs(vararg tags: String): Boolean =
            stack.size > 1 && stack.last().tag in tags

        when (incoming) {
            "li" -> while (topIs("li")) stack.removeLast()
            "dd", "dt" -> while (topIs("dd", "dt")) stack.removeLast()
            "td", "th" -> while (topIs("td", "th")) stack.removeLast()
            "tr" -> while (topIs("td", "th", "tr")) stack.removeLast()
            "p" -> while (topIs("p")) stack.removeLast()
            "option" -> while (topIs("option")) stack.removeLast()
            "thead", "tbody", "tfoot" ->
                while (topIs("td", "th", "tr", "thead", "tbody", "tfoot")) stack.removeLast()
            "a" -> while (topIs("a")) stack.removeLast()
            "h1", "h2", "h3", "h4", "h5", "h6" ->
                while (stack.size > 1 && Regex("h[1-6]").matches(stack.last().tag)) stack.removeLast()
        }
    }

    private fun closeElement(stack: ArrayDeque<HtmlNode.Element>, name: String) {
        if (name.isEmpty()) return
        // Find nearest matching open tag; ignore stray closes.
        val it = stack.listIterator(stack.size)
        while (it.hasPrevious()) {
            val el = it.previous()
            if (el.tag == name) {
                // Pop down to and including it.
                while (stack.isNotEmpty() && stack.last().tag != name) stack.removeLast()
                if (stack.isNotEmpty()) stack.removeLast()
                return
            }
        }
    }

    private fun appendText(parent: HtmlNode.Element, raw: String) {
        if (raw.isEmpty()) return
        parent.appendChild(HtmlNode.Text(decodeEntities(raw)))
    }

    // ------------------------------------------------------------- entities

    private val NAMED_ENTITIES: Map<String, String> = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to "\u00A0",
        "copy" to "\u00A9",
        "mdash" to "\u2014",
        "ndash" to "\u2013",
        "hellip" to "\u2026",
        "rsquo" to "\u2019",
        "lsquo" to "\u2018",
        "rdquo" to "\u201D",
        "ldquo" to "\u201C",
        "times" to "\u00D7",
        "eacute" to "\u00E9",
        "egrave" to "\u00E8",
        "agrave" to "\u00E0",
        "ntilde" to "\u00F1",
        "uuml" to "\u00FC",
        "ouml" to "\u00F6",
        "auml" to "\u00E4",
        "szlig" to "\u00DF",
    )

    internal fun decodeEntities(input: String): String {
        if (input.indexOf('&') < 0) return input
        val sb = StringBuilder(input.length)
        var i = 0
        val n = input.length
        while (i < n) {
            val c = input[i]
            if (c != '&') {
                sb.append(c)
                i++
                continue
            }
            val semicolon = input.indexOf(';', i + 1)
            if (semicolon < 0 || semicolon - i > 12) {
                sb.append('&')
                i++
                continue
            }
            val body = input.substring(i + 1, semicolon)
            val decoded: String? = when {
                body.startsWith("#x") || body.startsWith("#X") ->
                    body.substring(2).toIntOrNull(16)?.toChar()?.toString()
                body.startsWith("#") ->
                    body.substring(1).toIntOrNull()?.toChar()?.toString()
                else -> NAMED_ENTITIES[body]
            }
            if (decoded != null) {
                sb.append(decoded)
                i = semicolon + 1
            } else {
                sb.append('&')
                i++
            }
        }
        return sb.toString()
    }
}
