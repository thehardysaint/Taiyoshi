package app.taiyoshi.domain.creator.generate

/**
 * Escaping helpers for generated code and XML.
 *
 * The `$` escape is the critical one: without it a configuration value
 * like `${Runtime.getRuntime()...}` would become a Kotlin string
 * template - i.e. arbitrary code. Every user-supplied string that lands
 * in generated Kotlin goes through [string].
 */
object KotlinLiteral {

    fun string(value: String): String {
        val sb = StringBuilder(value.length + 8)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '$' -> sb.append("\\$")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                else -> if (ch < ' ') {
                    sb.append("\\u").append(String.format("%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    fun nullableString(value: String?): String =
        if (value == null) "null" else string(value)

    fun bool(value: Boolean): String = if (value) "true" else "false"

    fun int(value: Int): String = value.toString()

    fun xml(value: String): String = buildString(value.length + 8) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    /** Replaces `{{TOKEN}}` placeholders. Unknown tokens are left as-is. */
    fun render(template: String, tokens: Map<String, String>): String {
        var out = template
        for ((key, value) in tokens) {
            out = out.replace("{{$key}}", value)
        }
        return out
    }
}
