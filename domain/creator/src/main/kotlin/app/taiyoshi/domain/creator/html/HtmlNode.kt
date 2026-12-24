package app.taiyoshi.domain.creator.html

/**
 * Minimal HTML document model for extraction.
 *
 * Deliberately small: elements, text and comments. Parsing is lenient
 * (browser-style recovery) and never throws on malformed input —
 * real-world pages are routinely invalid.
 */
sealed interface HtmlNode {

    val parent: Element?

    /** Plain text content with entities decoded and whitespace collapsed. */
    fun text(): String

    /** Serialized markup of this node (escaping text appropriately). */
    fun html(): String

    data class Text(
        val value: String,
        override val parent: Element? = null,
    ) : HtmlNode {
        override fun text(): String = collapseWhitespace(value)
        override fun html(): String = escapeHtml(value)
    }

    data class Comment(
        val value: String,
        override val parent: Element? = null,
    ) : HtmlNode {
        override fun text(): String = ""
        override fun html(): String = "<!--$value-->"
    }

    class Element(
        val tag: String,
        attributes: Map<String, String> = emptyMap(),
    ) : HtmlNode {
        override var parent: Element? = null
            internal set

        /** Attribute names are lower-cased at parse time. */
        val attributes: MutableMap<String, String> = LinkedHashMap(attributes)
        val children: MutableList<HtmlNode> = mutableListOf()

        fun attr(name: String): String = attributes[name.lowercase()] ?: ""

        fun hasAttr(name: String): Boolean = attributes.containsKey(name.lowercase())

        /**
         * Attribute value resolved against [base] when it looks like a
         * URL/href/src (absolute URLs are returned unchanged).
         */
        fun absUrl(name: String, base: String): String {
            val raw = attr(name)
            if (raw.isEmpty()) return ""
            return resolveUrl(base, raw)
        }

        /** First descendant-or-self... no: descendants only (scoped select). */
        fun appendChild(node: HtmlNode) {
            when (node) {
                is Text -> children.add(node.copy(parent = this))
                is Comment -> children.add(node.copy(parent = this))
                is Element -> {
                    node.parent?.removeChild(node)
                    node.parent = this
                    children.add(node)
                }
            }
        }

        internal fun removeChild(node: HtmlNode) {
            children.remove(node)
        }

        /** Depth-first list of descendant elements (excludes this element). */
        fun descendantElements(): List<Element> {
            val out = mutableListOf<Element>()
            fun walk(e: Element) {
                for (child in e.children) {
                    if (child is Element) {
                        out.add(child)
                        walk(child)
                    }
                }
            }
            walk(this)
            return out
        }

        /** This element plus all descendants, document order. */
        fun selfAndDescendants(): List<Element> = listOf(this) + descendantElements()

        /** Element children only. */
        fun childElements(): List<Element> = children.filterIsInstance<Element>()

        /** Previous/next sibling elements (for sibling combinators). */
        fun previousElementSibling(): Element? {
            val siblings = parent?.childElements() ?: return null
            val idx = siblings.indexOf(this)
            return if (idx > 0) siblings[idx - 1] else null
        }

        fun nextElementSibling(): Element? {
            val siblings = parent?.childElements() ?: return null
            val idx = siblings.indexOf(this)
            return if (idx in 0 until siblings.size - 1) siblings[idx + 1] else null
        }

        /** 1-based index among element siblings (for :nth-child). */
        fun elementSiblingIndex(): Int {
            val siblings = parent?.childElements() ?: return 1
            return siblings.indexOf(this) + 1
        }

        override fun text(): String {
            val sb = StringBuilder()
            collectText(this, sb)
            return collapseWhitespace(sb.toString())
        }

        override fun html(): String {
            val sb = StringBuilder()
            if (tag == "script" || tag == "style") {
                for (child in children) {
                    if (child is Text) sb.append(child.value)
                }
            } else {
                serializeChildren(this, sb)
            }
            return sb.toString()
        }

        /** Outer markup including this element's own tag. */
        fun outerHtml(): String {
            val sb = StringBuilder()
            serializeElement(this, sb)
            return sb.toString()
        }

        private fun collectText(node: HtmlNode, sb: StringBuilder) {
            when (node) {
                is Text -> sb.append(node.value).append(' ')
                is Comment -> Unit
                is Element -> {
                    if (node.tag == "script" || node.tag == "style") return
                    for (child in node.children) collectText(child, sb)
                }
            }
        }

        private fun serializeChildren(element: Element, sb: StringBuilder) {
            for (child in element.children) {
                when (child) {
                    is Text -> sb.append(escapeHtml(child.value))
                    is Comment -> sb.append("<!--").append(child.value).append("-->")
                    is Element -> serializeElement(child, sb)
                }
            }
        }

        private fun serializeElement(element: Element, sb: StringBuilder) {
            sb.append('<').append(element.tag)
            for ((name, value) in element.attributes) {
                sb.append(' ').append(name).append("=\"").append(escapeAttr(value)).append('"')
            }
            if (element.tag in VOID_TAGS) {
                sb.append(" />")
                return
            }
            sb.append('>')
            if (element.tag == "script" || element.tag == "style") {
                // Raw text elements: content is not escaped.
                for (child in element.children) {
                    if (child is Text) sb.append(child.value)
                }
            } else {
                serializeChildren(element, sb)
            }
            sb.append("</").append(element.tag).append('>')
        }

        override fun toString(): String = outerHtml().take(200)
    }

    companion object {
        val VOID_TAGS: Set<String> = setOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input",
            "link", "meta", "param", "source", "track", "wbr",
        )

        fun collapseWhitespace(value: String): String =
            value.replace(Regex("\\s+"), " ").trim()

        fun escapeHtml(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    else -> append(ch)
                }
            }
        }

        fun escapeAttr(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '&' -> append("&amp;")
                    '"' -> append("&quot;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    else -> append(ch)
                }
            }
        }

        /** Resolve [raw] against [base]; absolute URLs pass through. */
        fun resolveUrl(base: String, raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("//")) {
                val scheme = base.substringBefore(":", "https")
                return "$scheme:$trimmed"
            }
            if (SCHEME_REGEX.matches(trimmed)) return trimmed
            return try {
                java.net.URI(base.trim()).resolve(trimmed).normalize().toString()
            } catch (_: Exception) {
                // Still try a naive join for bases URIs rejects (spaces etc).
                if (trimmed.startsWith("/")) {
                    val schemeEnd = base.indexOf("://")
                    if (schemeEnd > 0) {
                        val authorityEnd = base.indexOf('/', schemeEnd + 3)
                        val origin = if (authorityEnd > 0) {
                            base.substring(0, authorityEnd)
                        } else {
                            base.trimEnd('/')
                        }
                        origin + trimmed
                    } else {
                        trimmed
                    }
                } else {
                    base.trimEnd('/') + "/" + trimmed.trimStart('/')
                }
            }
        }

        private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    }
}
