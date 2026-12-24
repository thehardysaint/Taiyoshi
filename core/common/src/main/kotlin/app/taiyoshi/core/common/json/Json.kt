package app.taiyoshi.core.common.json

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Strict, bounded JSON parser for untrusted repository documents.
 *
 * Design notes:
 *  - Pure Kotlin, zero dependencies — the only JSON Taiyoshi must parse
 *    on the hot path is a well-defined index schema, and keeping it in
 *    core/common lets the security-critical parsing be unit-tested on
 *    the JVM without Android or third-party libraries.
 *  - Bounded on every hostile-input dimension: total input size, string
 *    length, nesting depth, total node count, and container fan-out are
 *    capped so malformed or bomb-shaped documents cannot exhaust memory
 *    or stack. [parse] never throws — it returns null.
 *  - Strict: invalid UTF-8 byte sequences are rejected (not replaced),
 *    duplicate object keys are rejected, unpaired surrogates are
 *    rejected, numbers follow the RFC 8259 grammar exactly, and only
 *    the four JSON whitespace bytes are accepted.
 *
 * The choice over kotlinx.serialization is evidence-based — see
 * docs/json-parser-evaluation.md for the measured comparison.
 */
object Json {
    const val MAX_INPUT_BYTES = 32 * 1024 * 1024
    const val MAX_DEPTH = 64
    const val MAX_STRING_LENGTH = 1_000_000

    /** Upper bound on parsed values per document (memory ceiling). */
    const val MAX_NODES = 1_000_000

    fun parse(bytes: ByteArray): JsonNode? {
        if (bytes.size > MAX_INPUT_BYTES) return null
        val text = decodeStrictUtf8(bytes) ?: return null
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
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * UTF-8 decode that REJECTS malformed input (overlong sequences,
     * stray continuation bytes, truncated sequences, surrogate code
     * points) instead of silently substituting U+FFFD.
     */
    private fun decodeStrictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private class Parser(private val src: String) {
        private var pos = 0
        private var nodeCount = 0

        fun skipWhitespaceAndCheckEnd(): Boolean {
            skipWhitespace()
            return pos >= src.length
        }

        fun parseValue(depth: Int): JsonNode? {
            skipWhitespace()
            if (pos >= src.length) return null
            if (++nodeCount > MAX_NODES) throw MalformedJson
            return when (val c = src[pos]) {
                '{' -> {
                    if (depth >= MAX_DEPTH) throw DepthExceededException
                    parseObject(depth)
                }
                '[' -> {
                    if (depth >= MAX_DEPTH) throw DepthExceededException
                    parseArray(depth)
                }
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
                // Reject duplicate keys: last-wins would let a hostile
                // document mask fields from validators that read earlier.
                if (fields.containsKey(key)) throw MalformedJson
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
            // [extra] chars are about to be appended; reject anything
            // that would push the string past MAX_STRING_LENGTH.
            fun guard(extra: Int) {
                if (sb.length + extra > MAX_STRING_LENGTH) throw MalformedJson
            }
            while (true) {
                if (pos >= src.length) throw MalformedJson
                when (val ch = src[pos++]) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        when (val esc = src.getOrNull(pos++) ?: throw MalformedJson) {
                            '"' -> { guard(1); sb.append('"') }
                            '\\' -> { guard(1); sb.append('\\') }
                            '/' -> { guard(1); sb.append('/') }
                            'b' -> { guard(1); sb.append('\b') }
                            'f' -> { guard(1); sb.append(0x0C.toChar()) }
                            'n' -> { guard(1); sb.append('\n') }
                            'r' -> { guard(1); sb.append('\r') }
                            't' -> { guard(1); sb.append('\t') }
                            'u' -> {
                                val code = parseHex4()
                                when {
                                    code in 0xD800..0xDBFF -> {
                                        // High surrogate: must be immediately
                                        // followed by an escaped low surrogate.
                                        if (pos + 6 > src.length ||
                                            src[pos] != '\\' || src[pos + 1] != 'u'
                                        ) {
                                            throw MalformedJson
                                        }
                                        pos += 2
                                        val low = parseHex4()
                                        if (low !in 0xDC00..0xDFFF) throw MalformedJson
                                        guard(2)
                                        sb.append(code.toChar())
                                        sb.append(low.toChar())
                                    }
                                    code in 0xDC00..0xDFFF -> throw MalformedJson // lone low
                                    else -> { guard(1); sb.append(code.toChar()) }
                                }
                            }
                            else -> throw MalformedJson
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) throw MalformedJson
                        when {
                            ch.isHighSurrogate() -> {
                                if (pos >= src.length || !src[pos].isLowSurrogate()) {
                                    throw MalformedJson
                                }
                                guard(2)
                                sb.append(ch)
                                sb.append(src[pos])
                                pos++
                            }
                            ch.isLowSurrogate() -> throw MalformedJson // unpaired
                            else -> { guard(1); sb.append(ch) }
                        }
                    }
                }
            }
        }

        private fun parseHex4(): Int {
            if (pos + 4 > src.length) throw MalformedJson
            var code = 0
            repeat(4) {
                val digit = src[pos++].digitToIntOrNull(16) ?: throw MalformedJson
                code = (code shl 4) or digit
            }
            return code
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
