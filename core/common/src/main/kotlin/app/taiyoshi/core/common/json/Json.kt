package app.taiyoshi.core.common.json

/**
 * Strict, bounded JSON parser for repository documents.
 *
 * Design notes:
 *  - Pure Kotlin, zero dependencies — the only JSON Taiyoshi must parse
 *    on the hot path is a well-defined index schema, and keeping it in
 *    core/common lets the security-critical parsing be unit-tested on
 *    the JVM without Android or third-party libraries.
 *  - Bounded: input size, nesting depth, and string lengths are capped
 *    so hostile documents cannot exhaust memory or stack.
 *  - Never throws on malformed input: returns null; callers map that to
 *    a validation failure.
 */
object Json {
    const val MAX_INPUT_BYTES = 32 * 1024 * 1024
    const val MAX_DEPTH = 64
    const val MAX_STRING_LENGTH = 1_000_000

    fun parse(bytes: ByteArray): JsonNode? {
        if (bytes.size > MAX_INPUT_BYTES) return null
        val text = try {
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            return null
        }
        return parse(text)
    }

    fun parse(text: String): JsonNode? {
        if (text.length > MAX_INPUT_BYTES) return null
        return try {
            val parser = Parser(text)
            val node = parser.parseValue(0)
            if (node != null && parser.skipWhitespaceAndCheckEnd()) node else null
        } catch (_: StackOverflowError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private class Parser(private val src: String) {
        private var pos = 0

        fun skipWhitespaceAndCheckEnd(): Boolean {
            skipWhitespace()
            return pos >= src.length
        }

        fun parseValue(depth: Int): JsonNode? {
            if (depth > MAX_DEPTH) throw DepthExceededException
            skipWhitespace()
            if (pos >= src.length) return null
            return when (val c = src[pos]) {
                '{' -> parseObject(depth)
                '[' -> parseArray(depth)
                '"' -> JsonNode.Str(parseString())
                't' -> parseLiteral("true", JsonNode.Bool(true))
                'f' -> parseLiteral("false", JsonNode.Bool(false))
                'n' -> parseLiteral("null", JsonNode.Null)
                '-', in '0'..'9' -> parseNumber()
                else -> null
            }
        }

        private fun parseObject(depth: Int): JsonNode.ObjectNode {
            expect('{')
            skipWhitespace()
            val fields = LinkedHashMap<String, JsonNode>()
            if (peek() == '}') {
                pos++
                return JsonNode.ObjectNode(fields)
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') throw MalformedJson
                val key = parseString()
                skipWhitespace()
                expect(':')
                val value = parseValue(depth + 1) ?: throw MalformedJson
                fields[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return JsonNode.ObjectNode(fields)
                    }
                    else -> throw MalformedJson
                }
            }
        }

        private fun parseArray(depth: Int): JsonNode.ListNode {
            expect('[')
            skipWhitespace()
            val items = ArrayList<JsonNode>()
            if (peek() == ']') {
                pos++
                return JsonNode.ListNode(items)
            }
            while (true) {
                val value = parseValue(depth + 1) ?: throw MalformedJson
                items += value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return JsonNode.ListNode(items)
                    }
                    else -> throw MalformedJson
                }
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                if (pos >= src.length) throw MalformedJson
                when (val ch = src[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (sb.length > MAX_STRING_LENGTH) throw MalformedJson
                        when (val esc = src.getOrNull(pos++) ?: throw MalformedJson) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append(0x0C.toChar())
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw MalformedJson
                                val hex = src.substring(pos, pos + 4)
                                pos += 4
                                val code = hex.toIntOrNull(16) ?: throw MalformedJson
                                sb.append(code.toChar())
                            }
                            else -> throw MalformedJson
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) throw MalformedJson
                        sb.append(ch)
                    }
                }
            }
        }

        private fun parseNumber(): JsonNode.Num {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && (src[pos].isDigit() || src[pos] in ".eE+-")) pos++
            val raw = src.substring(start, pos)
            if (raw.isEmpty() || !NUMBER_REGEX.matches(raw)) {
                pos = start
                throw MalformedJson
            }
            return JsonNode.Num(raw)
        }

        private fun parseLiteral(literal: String, node: JsonNode): JsonNode {
            if (!src.startsWith(literal, pos)) throw MalformedJson
            pos += literal.length
            return node
        }

        private fun expect(c: Char) {
            if (pos >= src.length || src[pos] != c) throw MalformedJson
            pos++
        }

        private fun peek(): Char {
            if (pos >= src.length) throw MalformedJson
            return src[pos]
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos] in " \t\n\r") pos++
        }
    }

    private object MalformedJson : RuntimeException()
    private object DepthExceededException : RuntimeException()

    private val NUMBER_REGEX = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
}

/** Minimal JSON value model shared by parsers and consumers. */
sealed interface JsonNode {
    data class Str(val value: String) : JsonNode
    data class Num(val value: String) : JsonNode
    data class Bool(val value: Boolean) : JsonNode
    data object Null : JsonNode
    data class ListNode(val items: List<JsonNode>) : JsonNode
    data class ObjectNode(val fields: Map<String, JsonNode>) : JsonNode
}

fun JsonNode.asStringOrNull(): String? = (this as? JsonNode.Str)?.value

fun JsonNode.asLongOrNull(): Long? = when (this) {
    is JsonNode.Num -> value.toLongOrNull()
    is JsonNode.Str -> value.toLongOrNull()
    else -> null
}
