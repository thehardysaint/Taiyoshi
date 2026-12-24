package app.taiyoshi.core.common.json

import org.junit.Assert.assertEquals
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
}
