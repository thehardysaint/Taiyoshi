package app.taiyoshi.core.common.json

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsonWriterTest {

    @Test
    fun roundTripsScalars() {
        val node = Json.parse("""{"a":"x","b":42,"c":true,"d":null,"e":1.5}""")
        val out = JsonWriter.write(node!!)
        assertEquals("""{"a":"x","b":42,"c":true,"d":null,"e":1.5}""", out)
        // Parsed output must equal the input structure.
        val again = Json.parse(out)
        assertEquals(node, again)
    }

    @Test
    fun escapesControlAndQuoteCharacters() {
        val s = "a\"b\\c\nd\te\u0001f"
        val written = JsonWriter.write(JsonWriter.str(s))
        assertEquals("\"a\\\"b\\\\c\\nd\\te\\u0001f\"", written)
        val parsed = Json.parse(written) as JsonNode.Str
        assertEquals(s, parsed.value)
    }

    @Test
    fun preservesObjectInsertionOrder() {
        val node = JsonWriter.obj(
            linkedMapOf(
                "z" to JsonWriter.num(1),
                "a" to JsonWriter.num(2),
            ),
        )
        assertEquals("""{"z":1,"a":2}""", JsonWriter.write(node))
    }

    @Test
    fun prettyOutputReparsesToSameValue() {
        val node = Json.parse(
            """{"list":[1,2,{"k":"v"}],"empty":{},"none":[]}""",
        )!!
        val pretty = JsonWriter.write(node, pretty = true)
        assertTrue(pretty.contains("\n"))
        assertEquals(node, Json.parse(pretty))
    }

    @Test
    fun emptyContainersStayCompact() {
        assertEquals("[]", JsonWriter.write(JsonWriter.arr(emptyList())))
        assertEquals("{}", JsonWriter.write(JsonWriter.obj(emptyMap())))
    }

    @Test
    fun unicodeIsWrittenLiterally() {
        val written = JsonWriter.write(JsonWriter.str("日本語"))
        assertEquals("\"日本語\"", written)
        assertEquals("日本語", (Json.parse(written) as JsonNode.Str).value)
    }

    @Test
    fun numKeepsLiteralForm() {
        assertEquals("1000000", JsonWriter.write(JsonNode.Num("1000000")))
        assertEquals("0.5", JsonWriter.write(JsonNode.Num("0.5")))
    }

    @Test
    fun parseOfWriterOutputNeverReturnsNullForValidInput() {
        val text = JsonWriter.write(
            JsonWriter.arr(
                listOf(
                    JsonWriter.obj(mapOf("x" to JsonWriter.bool(false))),
                    JsonWriter.str(""),
                ),
            ),
        )
        assertNull(Json.parse("not json"))
        assertTrue(Json.parse(text) != null)
    }
}
