package app.taiyoshi.core.common.json

/**
 * Minimal, deterministic JSON writer paired with [Json].
 *
 * Used for project export and for persisting structured configuration.
 * Objects preserve insertion order so exported files are diff-friendly.
 * Numbers are written verbatim — callers are responsible for producing
 * well-formed numeric literals (the writer never computes values).
 */
object JsonWriter {

    fun write(node: JsonNode, pretty: Boolean = false): String {
        val sb = StringBuilder()
        writeValue(node, sb, pretty, depth = 0)
        return sb.toString()
    }

    /** Escapes a string as a JSON string body (no surrounding quotes). */
    fun escape(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch == '\b' -> sb.append("\\b")
                ch == '\u000C' -> sb.append("\\f")
                ch < ' ' -> sb.append("\\u").append(String.format("%04x", ch.code))
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun writeValue(node: JsonNode, sb: StringBuilder, pretty: Boolean, depth: Int) {
        when (node) {
            is JsonNode.Null -> sb.append("null")
            is JsonNode.Bool -> sb.append(if (node.value) "true" else "false")
            is JsonNode.Num -> sb.append(node.value)
            is JsonNode.Str -> sb.append('"').append(escape(node.value)).append('"')
            is JsonNode.ListNode -> writeArray(node.items, sb, pretty, depth)
            is JsonNode.ObjectNode -> writeObject(node.fields, sb, pretty, depth)
        }
    }

    private fun writeArray(items: List<JsonNode>, sb: StringBuilder, pretty: Boolean, depth: Int) {
        if (items.isEmpty()) {
            sb.append("[]")
            return
        }
        sb.append('[')
        items.forEachIndexed { index, item ->
            if (index > 0) sb.append(',')
            if (pretty) indent(sb, depth + 1)
            writeValue(item, sb, pretty, depth + 1)
        }
        if (pretty) indent(sb, depth)
        sb.append(']')
    }

    private fun writeObject(
        fields: Map<String, JsonNode>,
        sb: StringBuilder,
        pretty: Boolean,
        depth: Int,
    ) {
        if (fields.isEmpty()) {
            sb.append("{}")
            return
        }
        sb.append('{')
        var first = true
        for ((key, value) in fields) {
            if (!first) sb.append(',')
            first = false
            if (pretty) indent(sb, depth + 1)
            sb.append('"').append(escape(key)).append('"').append(':')
            if (pretty) sb.append(' ')
            writeValue(value, sb, pretty, depth + 1)
        }
        if (pretty) indent(sb, depth)
        sb.append('}')
    }

    private fun indent(sb: StringBuilder, depth: Int) {
        sb.append('\n')
        repeat(depth) { sb.append("  ") }
    }

    /** Convenience constructors. */
    fun str(value: String): JsonNode = JsonNode.Str(value)
    fun num(value: Long): JsonNode = JsonNode.Num(value.toString())
    fun num(value: Int): JsonNode = JsonNode.Num(value.toString())
    fun bool(value: Boolean): JsonNode = JsonNode.Bool(value)
    fun arr(items: List<JsonNode>): JsonNode = JsonNode.ListNode(items)
    fun obj(fields: Map<String, JsonNode>): JsonNode = JsonNode.ObjectNode(fields)
}
