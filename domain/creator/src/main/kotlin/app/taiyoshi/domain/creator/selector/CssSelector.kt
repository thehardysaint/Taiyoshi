package app.taiyoshi.domain.creator.selector

/**
 * CSS selector subset parser + matcher.
 *
 * **Supported (and nothing else — no XPath, no JavaScript):**
 *  - tag names, `*`
 *  - `#id`, `.class` (repeatable)
 *  - attribute filters: `[a]`, `[a=v]`, `[a^=v]`, `[a$=v]`, `[a*=v]`,
 *    `[a~=v]`, `[a|=v]` (quoted or unquoted values)
 *  - combinators: descendant (space), child `>`, adjacent `+`, sibling `~`
 *  - comma-separated selector groups
 *  - pseudo-classes: `:first-child`, `:last-child`, `:nth-child(an+b|odd|even)`
 *
 * Unsupported constructs raise [SelectorSyntaxException] with a precise
 * position — the UI shows these verbatim. Scoping: selectors are always
 * evaluated against a scope element and match its DESCENDANTS (the scope
 * element itself never matches), which is what "relative selector"
 * means throughout the builder.
 *
 * Semantics intentionally match the subset that jsoup (used inside
 * generated extensions) implements, so preview and runtime agree.
 */
class SelectorSyntaxException(
    message: String,
    val position: Int,
) : IllegalArgumentException("$message (at position $position)")

// ------------------------------------------------------------------ model

enum class Combinator { DESCENDANT, CHILD, ADJACENT, SIBLING }

enum class AttrOp { EXISTS, EQ, STARTS, ENDS, CONTAINS, WORD, DASH }

enum class PseudoKind { FIRST_CHILD, LAST_CHILD, NTH_CHILD }

data class SimpleSelector(
    val id: String? = null,
    val classes: List<String> = emptyList(),
    val tag: String? = null, // null = any; "*" parsed to null
    val attrs: List<AttrSelector> = emptyList(),
    val pseudos: List<PseudoSelector> = emptyList(),
)

data class AttrSelector(
    val name: String,
    val op: AttrOp = AttrOp.EXISTS,
    val value: String = "",
)

data class PseudoSelector(
    val kind: PseudoKind,
    /** For NTH_CHILD: pre-parsed an+b coefficients (a, b). */
    val nthA: Int = 0,
    val nthB: Int = 0,
)

/** One compound segment plus the combinator that links it to the left. */
data class Segment(
    val combinator: Combinator,
    val selector: SimpleSelector,
)

/** Right-to-left compound chain: segments.last() matches the candidate. */
data class CompiledSelector(
    val segments: List<Segment>,
) {
    init {
        require(segments.isNotEmpty())
    }
}

// ------------------------------------------------------------------ parser

object CssSelector {

    /**
     * Parses [source] into one [CompiledSelector] per comma-separated
     * group, or throws [SelectorSyntaxException].
     */
    fun parse(source: String): List<CompiledSelector> {
        val parser = Parser(source)
        return parser.parseAll()
    }

    /** Parses, returning null + message instead of throwing. */
    fun tryParse(source: String): Pair<List<CompiledSelector>?, String?> =
        try {
            parse(source) to null
        } catch (e: SelectorSyntaxException) {
            null to (e.message ?: "Invalid selector")
        }

    private class Parser(private val src: String) {
        private var pos = 0

        fun parseAll(): List<CompiledSelector> {
            if (src.isBlank()) fail("Selector is empty")
            val all = mutableListOf(parseComplex())
            skipWs()
            while (peek() == ',') {
                pos++
                skipWs()
                all += parseComplex()
                skipWs()
            }
            if (pos < src.length) fail("Unexpected '${src[pos]}'")
            return all
        }

        private fun parseComplex(): CompiledSelector {
            val segments = mutableListOf<Segment>()
            skipWs()
            segments += Segment(Combinator.DESCENDANT, parseCompound())
            while (true) {
                val comb = peekCombinator() ?: break
                skipWs()
                segments += Segment(comb, parseCompound())
            }
            return CompiledSelector(segments)
        }

        private fun peekCombinator(): Combinator? {
            skipWs()
            return when (peek()) {
                '>' -> { pos++; Combinator.CHILD }
                '+' -> { pos++; Combinator.ADJACENT }
                '~' -> { pos++; Combinator.SIBLING }
                null -> null
                else -> {
                    // Descendant: another compound starts here.
                    if (startsCompound()) Combinator.DESCENDANT else null
                }
            }
        }

        private fun startsCompound(): Boolean {
            val c = peek() ?: return false
            return c.isLetter() || c == '*' || c == '#' || c == '.' || c == '[' || c == ':'
        }

        private fun parseCompound(): SimpleSelector {
            var tag: String? = null
            var id: String? = null
            val classes = mutableListOf<String>()
            val attrs = mutableListOf<AttrSelector>()
            val pseudos = mutableListOf<PseudoSelector>()
            var any = false

            while (true) {
                val c = peek() ?: break
                when {
                    c == '*' -> {
                        pos++
                        any = true
                    }
                    c.isLetter() || c == '_' || c == '-' -> {
                        if (tag != null || id != null || classes.isNotEmpty() ||
                            attrs.isNotEmpty() || pseudos.isNotEmpty() || any
                        ) {
                            // Bare tag after other parts (e.g. `div.class2` is
                            // invalid — a second bare identifier must be a tag
                            // only at the start; browsers treat it as error).
                            fail("Unexpected identifier '$c…' — tag name must come first")
                        }
                        tag = readIdentifier().lowercase()
                    }
                    c == '#' -> {
                        pos++
                        id = readIdentifier()
                        if (id.isEmpty()) fail("Expected id after '#'")
                    }
                    c == '.' -> {
                        pos++
                        val cls = readIdentifier()
                        if (cls.isEmpty()) fail("Expected class name after '.'")
                        classes += cls
                    }
                    c == '[' -> attrs += parseAttr()
                    c == ':' -> pseudos += parsePseudo()
                    else -> break
                }
            }
            if (tag == null && id == null && classes.isEmpty() &&
                attrs.isEmpty() && pseudos.isEmpty() && !any
            ) {
                fail("Expected a selector but found '${peek() ?: "end of input"}'")
            }
            return SimpleSelector(
                id = id,
                classes = classes,
                tag = if (any && tag == null) null else tag,
                attrs = attrs,
                pseudos = pseudos,
            )
        }

        private fun parseAttr(): AttrSelector {
            pos++ // '['
            skipWs()
            val name = readIdentifier()
            if (name.isEmpty()) fail("Expected attribute name")
            skipWs()
            if (peek() == ']') {
                pos++
                return AttrSelector(name)
            }
            val op = when {
                match("~=") -> AttrOp.WORD
                match("|=") -> AttrOp.DASH
                match("^=") -> AttrOp.STARTS
                match("$=") -> AttrOp.ENDS
                match("*=") -> AttrOp.CONTAINS
                match("=") -> AttrOp.EQ
                else -> fail("Expected one of ^= \$= *= ~= |= = or ']' after attribute name")
            }
            skipWs()
            val value = readAttrValue()
            skipWs()
            if (peek() != ']') fail("Expected ']' to close attribute selector")
            pos++
            return AttrSelector(name, op, value)
        }

        private fun readAttrValue(): String {
            val c = peek()
            if (c == '"' || c == '\'') {
                pos++
                val sb = StringBuilder()
                while (true) {
                    val ch = peek() ?: fail("Unterminated quoted attribute value")
                    pos++
                    if (ch == c) break
                    if (ch == '\\') {
                        val esc = peek() ?: fail("Dangling escape in attribute value")
                        pos++
                        sb.append(esc)
                    } else {
                        sb.append(ch)
                    }
                }
                return sb.toString()
            }
            val sb = StringBuilder()
            while (true) {
                val ch = peek() ?: break
                if (ch.isWhitespace() || ch == ']') break
                pos++
                sb.append(ch)
            }
            if (sb.isEmpty()) fail("Expected attribute value")
            return sb.toString()
        }

        private fun parsePseudo(): PseudoSelector {
            pos++ // ':'
            // Reject ::pseudo-elements loudly (unsupported).
            if (peek() == ':') fail("Pseudo-elements (::…) are not supported")
            val name = readIdentifier().lowercase()
            return when (name) {
                "first-child" -> PseudoSelector(PseudoKind.FIRST_CHILD)
                "last-child" -> PseudoSelector(PseudoKind.LAST_CHILD)
                "nth-child" -> {
                    if (peek() != '(') fail("Expected '(' after :nth-child")
                    pos++
                    val argStart = pos
                    while (peek() != null && peek() != ')') pos++
                    if (peek() == null) fail("Unterminated :nth-child(")
                    val arg = src.substring(argStart, pos)
                    pos++ // ')'
                    val (a, b) = parseNth(arg.trim())
                    PseudoSelector(PseudoKind.NTH_CHILD, a, b)
                }
                "not", "contains", "matches", "has", "lt", "gt", "eq",
                "first-of-type", "last-of-type", "nth-of-type", "root",
                "empty", "only-child",
                -> fail(
                    "Pseudo-class ':$name' is not supported — supported: " +
                        ":first-child, :last-child, :nth-child",
                )
                else -> fail(
                    "Unknown pseudo-class ':$name' — supported: " +
                        ":first-child, :last-child, :nth-child",
                )
            }
        }

        private fun parseNth(arg: String): Pair<Int, Int> {
            val normalized = arg.lowercase().replace(" ", "")
            return when (normalized) {
                "odd" -> 2 to 1
                "even" -> 2 to 0
                else -> {
                    val m = Regex("""^([+-]?\d*)n([+-]\d+)?$""").matchEntire(normalized)
                    if (m != null) {
                        val aStr = m.groupValues[1]
                        val a = when (aStr) {
                            "" -> 1
                            "+" -> 1
                            "-" -> -1
                            else -> aStr.toIntOrNull() ?: fail("Bad :nth-child argument '$arg'")
                        }
                        val b = m.groupValues[2].toIntOrNull() ?: 0
                        a to b
                    } else {
                        val b = normalized.toIntOrNull()
                            ?: fail("Bad :nth-child argument '$arg' — use an+b, odd or even")
                        0 to b
                    }
                }
            }
        }

        // -------------------------------------------------------- helpers

        private fun readIdentifier(): String {
            val start = pos
            while (true) {
                val c = peek() ?: break
                // NOTE: '.' is NOT part of an identifier — it introduces a
                // class selector. Consuming it here silently broke every
                // compound like `a.title`.
                if (c.isLetterOrDigit() || c == '_' || c == '-') pos++ else break
            }
            return src.substring(start, pos)
        }

        private fun peek(): Char? = src.getOrNull(pos)

        private fun match(token: String): Boolean {
            if (src.startsWith(token, pos)) {
                pos += token.length
                return true
            }
            return false
        }

        private fun skipWs() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun fail(message: String): Nothing =
            throw SelectorSyntaxException(message, pos)
    }

}
