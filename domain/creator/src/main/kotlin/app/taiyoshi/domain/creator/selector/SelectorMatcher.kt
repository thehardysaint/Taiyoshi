package app.taiyoshi.domain.creator.selector

import app.taiyoshi.domain.creator.html.HtmlNode

/**
 * Matches compiled selectors against an HTML subtree.
 *
 * Semantics (pinned by tests):
 *  - Results are DESCENDANTS of the scope element only (the scope never
 *    matches its own single-compound selector), in document order,
 *    de-duplicated across comma groups.
 *  - Ancestors used while resolving combinators may include the scope
 *    element itself but never go above it (no escaping the scope).
 */
object SelectorMatcher {

    fun select(scope: HtmlNode.Element, groups: List<CompiledSelector>): List<HtmlNode.Element> {
        if (groups.isEmpty()) return emptyList()
        val candidates = scope.descendantElements()
        val out = LinkedHashSet<HtmlNode.Element>()
        for (candidate in candidates) {
            for (group in groups) {
                if (matchComplex(candidate, group.segments, scope)) {
                    out.add(candidate)
                    break
                }
            }
        }
        return out.toList()
    }

    /** Parse + select in one call (throws [SelectorSyntaxException]). */
    fun select(scope: HtmlNode.Element, selector: String): List<HtmlNode.Element> =
        select(scope, CssSelector.parse(selector))

    /** First match or null. */
    fun selectFirst(scope: HtmlNode.Element, selector: String): HtmlNode.Element? =
        select(scope, selector).firstOrNull()

    /** First match from pre-parsed groups, or null. */
    fun selectFirst(
        scope: HtmlNode.Element,
        groups: List<CompiledSelector>,
    ): HtmlNode.Element? = select(scope, groups).firstOrNull()

    // ------------------------------------------------------------ internals

    private fun matchComplex(
        candidate: HtmlNode.Element,
        segments: List<Segment>,
        scope: HtmlNode.Element,
    ): Boolean = matchAt(candidate, segments, segments.size - 1, scope)

    private fun matchAt(
        element: HtmlNode.Element?,
        segments: List<Segment>,
        index: Int,
        scope: HtmlNode.Element,
    ): Boolean {
        if (element == null) return false
        val segment = segments[index]
        if (!matchesSimple(element, segment.selector)) return false
        if (index == 0) return true

        return when (segment.combinator) {
            Combinator.DESCENDANT -> {
                var ancestor = element.parent
                while (ancestor != null) {
                    if (matchAt(ancestor, segments, index - 1, scope)) return true
                    if (ancestor === scope) break
                    ancestor = ancestor.parent
                }
                false
            }
            Combinator.CHILD -> {
                // Candidates are scope descendants, so the parent is always
                // inside the scope subtree (or is the scope anchor itself).
                matchAt(element.parent, segments, index - 1, scope)
            }
            Combinator.ADJACENT ->
                matchAt(element.previousElementSibling(), segments, index - 1, scope)
            Combinator.SIBLING -> {
                var sibling = element.previousElementSibling()
                while (sibling != null) {
                    if (matchAt(sibling, segments, index - 1, scope)) return true
                    sibling = sibling.previousElementSibling()
                }
                false
            }
        }
    }

    private fun isWithin(element: HtmlNode.Element?, scope: HtmlNode.Element): Boolean {
        var current: HtmlNode.Element? = element
        while (current != null) {
            if (current === scope) return true
            current = current.parent
        }
        return false
    }

    private fun matchesSimple(element: HtmlNode.Element, sel: SimpleSelector): Boolean {
        if (sel.tag != null && element.tag != sel.tag) return false
        if (sel.id != null && element.attr("id") != sel.id) return false
        if (sel.classes.isNotEmpty()) {
            val classes = classNames(element)
            for (cls in sel.classes) {
                if (cls !in classes) return false
            }
        }
        for (attr in sel.attrs) {
            if (!matchesAttr(element, attr)) return false
        }
        for (pseudo in sel.pseudos) {
            if (!matchesPseudo(element, pseudo)) return false
        }
        return true
    }

    private fun matchesAttr(element: HtmlNode.Element, attr: AttrSelector): Boolean {
        if (!element.hasAttr(attr.name)) return false
        if (attr.op == AttrOp.EXISTS) return true
        val actual = element.attr(attr.name)
        return when (attr.op) {
            AttrOp.EQ -> actual == attr.value
            AttrOp.STARTS -> actual.startsWith(attr.value)
            AttrOp.ENDS -> actual.endsWith(attr.value)
            AttrOp.CONTAINS -> actual.contains(attr.value)
            AttrOp.WORD ->
                actual.split(Regex("\\s+")).any { it == attr.value }
            AttrOp.DASH ->
                actual == attr.value || actual.startsWith("${attr.value}-")
            AttrOp.EXISTS -> true
        }
    }

    private fun matchesPseudo(element: HtmlNode.Element, pseudo: PseudoSelector): Boolean {
        val parent = element.parent ?: return false
        val siblings = parent.childElements()
        val index = siblings.indexOf(element) + 1 // 1-based
        if (index <= 0) return false
        return when (pseudo.kind) {
            PseudoKind.FIRST_CHILD -> index == 1
            PseudoKind.LAST_CHILD -> index == siblings.size
            PseudoKind.NTH_CHILD -> nthMatches(index, pseudo.nthA, pseudo.nthB)
        }
    }

    fun nthMatches(position: Int, a: Int, b: Int): Boolean = when {
        a == 0 -> position == b
        else -> {
            val diff = position - b
            diff % a == 0 && diff / a >= 0
        }
    }

    fun classNames(element: HtmlNode.Element): List<String> {
        val raw = element.attr("class")
        if (raw.isBlank()) return emptyList()
        return raw.split(Regex("\\s+")).filter { it.isNotEmpty() }
    }
}
