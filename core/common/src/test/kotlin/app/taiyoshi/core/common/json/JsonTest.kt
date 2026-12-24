package app.taiyoshi.core.common.json

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonTest {

    @Test
    fun parsesArrayOfObjects() {
        val json = """
            [{"pkg":"a.b.c","code":12,"nsfw":true,"name":"x"},
             {"pkg":"d.e.f","code":"13","nsfw":0,"name":"y"}]
        """.trimIndent()
        val node = Json.parse(json) as JsonNode.ListNode
        assertEquals(2, node.items.size)
        val first = node.items[0] as JsonNode.ObjectNode
        assertEquals("a.b.c", (first.fields["pkg"] as JsonNode.Str).value)
        assertEquals("12", (first.fields["code"] as JsonNode.Num).value)
        assertEquals(true, (first.fields["nsfw"] as JsonNode.Bool).value)
    }

    @Test
    fun parsesNestedStructuresAndEscapes() {
        val json = """{"a":{"b":[1,-2.5,3e2,null,"é\n\"q\""]}}"""
        val node = Json.parse(json) as JsonNode.ObjectNode
        val inner = node.fields["a"] as JsonNode.ObjectNode
        val arr = inner.fields["b"] as JsonNode.ListNode
        assertEquals(5, arr.items.size)
        assertEquals("1", (arr.items[0] as JsonNode.Num).value)
        assertEquals("-2.5", (arr.items[1] as JsonNode.Num).value)
        assertEquals("3e2", (arr.items[2] as JsonNode.Num).value)
        assertEquals(JsonNode.Null, arr.items[3])
        assertEquals("é\n\"q\"", (arr.items[4] as JsonNode.Str).value)
    }

    @Test
    fun parsesUnicodeEscapes() {
        val node = Json.parse("""{"k":"Aé"}""") as JsonNode.ObjectNode
        assertEquals("Aé", (node.fields["k"] as JsonNode.Str).value)
    }

    @Test
    fun rejectsMalformedInput() {
        assertNull(Json.parse(""))
        assertNull(Json.parse("{"))
        assertNull(Json.parse("[1,]"))
        assertNull(Json.parse("{\"a\":}"))
        assertNull(Json.parse("{'a':1}"))
        assertNull(Json.parse("01"))
        assertNull(Json.parse("[1] trailing"))
        assertNull(Json.parse("tru"))
        assertNull(Json.parse("\"unterminated"))
    }

    @Test
    fun rejectsExcessiveNesting() {
        val depth = Json.MAX_DEPTH + 10
        val bomb = "[".repeat(depth) + "]".repeat(depth)
        assertNull(Json.parse(bomb))
    }

    @Test
    fun depthBoundaryIsExactlyMaxDepth() {
        // MAX_DEPTH nested containers must parse…
        val ok = "[".repeat(Json.MAX_DEPTH) + "]".repeat(Json.MAX_DEPTH)
        assertNotNull(Json.parse(ok))
        // …one more must be rejected.
        val tooDeep = "[".repeat(Json.MAX_DEPTH + 1) + "]".repeat(Json.MAX_DEPTH + 1)
        assertNull(Json.parse(tooDeep))
        // A scalar inside a MAX_DEPTH-deep container is still allowed.
        val deepScalar = "[".repeat(Json.MAX_DEPTH - 1) + "\"x\"" +
            "]".repeat(Json.MAX_DEPTH - 1)
        assertNotNull(Json.parse(deepScalar))
    }

    @Test
    fun parsesBytesWithUtf8() {
        val bytes = """[{"name":"Манга"}]""".toByteArray(Charsets.UTF_8)
        val node = Json.parse(bytes) as JsonNode.ListNode
        val obj = node.items[0] as JsonNode.ObjectNode
        assertEquals("Манга", (obj.fields["name"] as JsonNode.Str).value)
    }

    @Test
    fun helperAccessorsWork() {
        val node = Json.parse("""{"s":"x","n":5,"bad":"NaN"}""") as JsonNode.ObjectNode
        assertEquals("x", node.fields["s"]!!.asStringOrNull())
        assertEquals(5L, node.fields["n"]!!.asLongOrNull())
        assertNull(node.fields["bad"]!!.asLongOrNull())
        assertTrue(JsonNode.Null is JsonNode)
    }

    // ------------------------------------------------------------------
    // Regression tests: issues found in the Milestone 1 audit
    // ------------------------------------------------------------------

    @Test
    fun rejectsInvalidUtf8Bytes() {
        // Malformed 2-byte sequence (0xC3 followed by ASCII '('):
        // must be REJECTED, not silently replaced with U+FFFD.
        val bad = "{\"a\":\"".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0xC3.toByte(), 0x28) +
            "\"}".toByteArray(Charsets.UTF_8)
        assertNull(Json.parse(bad))

        // Stray continuation byte.
        val stray = "{\"a\":\"".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0x80.toByte()) +
            "\"}".toByteArray(Charsets.UTF_8)
        assertNull(Json.parse(stray))

        // Truncated 3-byte sequence.
        val truncated = "{\"a\":\"".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0xE2.toByte(), 0x82.toByte()) +
            "\"}".toByteArray(Charsets.UTF_8)
        assertNull(Json.parse(truncated))

        // Overlong encoding of '/' (C0 AF) must be rejected.
        val overlong = "{\"a\":\"".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0xC0.toByte(), 0xAF.toByte()) +
            "\"}".toByteArray(Charsets.UTF_8)
        assertNull(Json.parse(overlong))

        // Encoded surrogate code point (ED A0 80 = U+D800) must be rejected.
        val surrogateBytes = "{\"a\":\"".toByteArray(Charsets.UTF_8) +
            byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()) +
            "\"}".toByteArray(Charsets.UTF_8)
        assertNull(Json.parse(surrogateBytes))
    }

    @Test
    fun acceptsValidUtf8EdgeSequences() {
        // 2-byte, 3-byte, and 4-byte (emoji) sequences decode correctly.
        val json = """{"a":"é☃😀"}"""
        val node = Json.parse(json.toByteArray(Charsets.UTF_8)) as JsonNode.ObjectNode
        assertEquals("é☃😀", (node.fields["a"] as JsonNode.Str).value)
    }

    @Test
    fun rejectsDuplicateObjectKeys() {
        // Last-wins would let a hostile document mask fields already
        // seen by a validator.
        assertNull(Json.parse("""{"a":1,"a":2}"""))
        assertNull(Json.parse("""{"pkg":"x","pkg":"evil","name":"n"}"""))
        // Duplicates at depth.
        assertNull(Json.parse("""{"o":{"k":1,"k":2}}"""))
        // Distinguishable from legit repeated keys in separate objects.
        assertNotNull(Json.parse("""[{"a":1},{"a":2}]"""))
        // Keys that differ only by escape form decode to the same string
        // and therefore still collide.
        assertNull(Json.parse("{\"a\":1,\"\\u0061\":2}"))
        assertNotNull(Json.parse("""{"a":1,"b":2}"""))
    }

    @Test
    fun rejectsUnpairedSurrogates() {
        // Escaped lone high surrogate.
        assertNull(Json.parse("""{"k":"\uD800"}"""))
        // Escaped lone low surrogate.
        assertNull(Json.parse("""{"k":"\uDC00"}"""))
        // High surrogate not followed by an escape.
        assertNull(Json.parse("""{"k":"\uD800x"}"""))
        // High surrogate followed by a non-low escape.
        assertNull(Json.parse("""{"k":"\uD800\u0041"}"""))
        // Two highs in a row.
        assertNull(Json.parse("""{"k":"\uD800\uD800"}"""))
        // Raw lone surrogate passed via the String API.
        assertNull(Json.parse("{\"k\":\"" + "\uD800" + "\"}"))
        assertNull(Json.parse("{\"k\":\"" + "\uDC00" + "\"}"))
        // Raw unpaired high followed by non-surrogate.
        assertNull(Json.parse("{\"k\":\"" + "\uD800" + "x\"}"))
    }

    @Test
    fun acceptsWellFormedSurrogates() {
        // Escaped pair (emoji).
        val node = Json.parse("""{"k":"😀"}""") as JsonNode.ObjectNode
        val value = (node.fields["k"] as JsonNode.Str).value
        assertEquals(1, value.codePointCount(0, value.length))
        assertEquals(0x1F600, value.codePointAt(0))
        // Raw pair via String API.
        val raw = Json.parse("""{"k":"😀"}""") as JsonNode.ObjectNode
        assertEquals("😀", (raw.fields["k"] as JsonNode.Str).value)
        // BMP non-surrogate escapes still work.
        val bmp = Json.parse("""{"k":"é"}""") as JsonNode.ObjectNode
        assertEquals("é", (bmp.fields["k"] as JsonNode.Str).value)
    }

    @Test
    fun enforcesStringLengthLimit() {
        // Exactly MAX_STRING_LENGTH characters is accepted.
        val atLimit = "\"" + "a".repeat(Json.MAX_STRING_LENGTH) + "\""
        val node = Json.parse(atLimit) as JsonNode.Str
        assertEquals(Json.MAX_STRING_LENGTH, node.value.length)

        // One past the limit is rejected.
        val overLimit = "\"" + "a".repeat(Json.MAX_STRING_LENGTH + 1) + "\""
        assertNull(Json.parse(overLimit))

        // The limit also applies to object keys (one past → rejected).
        val longKey = "{\"" + "a".repeat(Json.MAX_STRING_LENGTH + 1) + "\":1}"
        assertNull(Json.parse(longKey))
    }

    @Test
    fun enforcesNodeBudget() {
        // MAX_NODES values plus the root container exceeds the budget.
        val bomb = (1..Json.MAX_NODES).joinToString(",", "[", "]")
        assertNull(Json.parse(bomb))

        // A comfortably large but legal document still parses.
        val ok = (1..100_000).joinToString(",", "[", "]")
        val node = Json.parse(ok) as JsonNode.ListNode
        assertEquals(100_000, node.items.size)
    }

    @Test
    fun rejectsOversizedInputBytes() {
        val oversized = ByteArray(Json.MAX_INPUT_BYTES + 1) { 0x20 }
        assertNull(Json.parse(oversized))
    }

    @Test
    fun rejectsMalformedNumbers() {
        for (bad in listOf("01", "-01", "1.", ".5", "+1", "1e", "1e+", "1e-", "0x1F",
            "Infinity", "NaN", "-", "1.2.3", "1-2", "00", "1_", "١٢٣")
        ) {
            assertNull("expected rejection for: $bad", Json.parse(bad))
            assertNull("expected rejection in array for: $bad", Json.parse("[$bad]"))
        }
        // Valid edge numbers still parse.
        for (good in listOf("0", "-0", "12", "-12.5", "1e10", "1E+10", "0.5e-3",
            "9007199254740993")
        ) {
            assertNotNull("expected acceptance for: $good", Json.parse(good))
        }
        // Huge-but-legal integers stay raw strings (no overflow).
        val node = Json.parse("""{"n":999999999999999999999999999999}""") as JsonNode.ObjectNode
        assertNull(node.fields["n"]!!.asLongOrNull())
    }

    @Test
    fun rejectsMalformedLiterals() {
        for (bad in listOf("nulll", "true1", "falsey", "[fals]", "{\"a\":nul}",
            "[truex]", "NULL", "True")) {
            assertNull("expected rejection for: $bad", Json.parse(bad))
        }
        assertNotNull(Json.parse("true"))
        assertNotNull(Json.parse("false"))
        assertNotNull(Json.parse("null"))
    }

    @Test
    fun rejectsMalformedEscapes() {
        for (bad in listOf(
            """{"k":"\x"}""",
            """{"k":"\u12G4"}""",
            """{"k":"\u123"}""",
            """{"k":"\u12"}""",
            """{"k":"\"""",          // trailing backslash
            """{"k":"\a"}""",
            """{"k":"\ud800\n"}""",
        )) {
            assertNull("expected rejection for: $bad", Json.parse(bad))
        }
        // Valid escapes: {"k":"\/\b\f\n\r\t\""}
        assertNotNull(Json.parse("{\"k\":\"\\/\\b\\f\\n\\r\\t\\\"\"}"))
    }

    @Test
    fun rejectsRawControlCharactersInStrings() {
        assertNull(Json.parse("{\"k\":\"a" + "\n" + "b\"}"))
        assertNull(Json.parse("{\"k\":\"a" + "\u0000" + "b\"}"))
        assertNull(Json.parse("{\"k\":\"a" + "\u001F" + "b\"}"))
        // Tab raw is also forbidden (must be \t).
        assertNull(Json.parse("{\"k\":\"a" + "\t" + "b\"}"))
    }

    @Test
    fun rejectsByteOrderMark() {
        assertNull(Json.parse("\uFEFF{}"))
        assertNull(Json.parse("\uFEFF[]".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun rejectsTrailingContentAndWrongTopLevel() {
        assertNull(Json.parse("{} {}"))
        assertNull(Json.parse("[] []"))
        assertNull(Json.parse("123 456"))
        assertNull(Json.parse("\"a\" \"b\""))
    }

    @Test
    fun rejectsNonUtf8BytesForByteArrayApi() {
        // Latin-1 bytes are not valid UTF-8 for this document.
        val latin1 = "{\"a\":\"café\"}".toByteArray(Charsets.ISO_8859_1)
        assertNull(Json.parse(latin1))
        // Same document in real UTF-8 parses.
        assertNotNull(Json.parse("{\"a\":\"café\"}".toByteArray(Charsets.UTF_8)))
    }
}
