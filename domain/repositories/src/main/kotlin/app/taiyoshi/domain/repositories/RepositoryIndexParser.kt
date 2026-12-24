package app.taiyoshi.domain.repositories

import app.taiyoshi.core.common.json.Json
import app.taiyoshi.core.common.json.JsonNode
import app.taiyoshi.domain.extensions.ExtensionSource

/**
 * Parses the raw bytes of a repository index document.
 *
 * The canonical ecosystem format is a JSON array of extension objects
 * (`index.min.json`) with fields: name, pkg, apk, lang, code, version,
 * nsfw, sources. A single-object wrapper with an `extensions` array is
 * accepted as well so slight repo variants keep working.
 *
 * Uses the bounded parser from core/common; decoding failures are
 * reported as validation errors, never as crashes.
 */
object RepositoryIndexParser {

    data class ParsedIndex(
        val name: String?,
        val extensions: List<RepositoryIndexValidator.RawExtension>,
    )

    fun parse(index: FetchedIndex): ParsedIndex {
        val root = Json.parse(index.body)
            ?: throw IndexParseException("Index is not valid JSON")
        return when {
            root is JsonNode.ListNode -> ParsedIndex(null, root.items.mapNotNull(::readExtension))
            root is JsonNode.ObjectNode -> {
                val list = root.fields["extensions"]
                val items = (list as? JsonNode.ListNode)?.items
                    ?: if (root.fields.containsKey("pkg")) listOf(root) else emptyList()
                ParsedIndex(
                    name = (root.fields["name"] as? JsonNode.Str)?.value,
                    extensions = items.mapNotNull(::readExtension),
                )
            }
            else -> throw IndexParseException("Index root must be a JSON array or object")
        }
    }

    private fun readExtension(node: JsonNode): RepositoryIndexValidator.RawExtension? {
        if (node !is JsonNode.ObjectNode) return null
        val f = node.fields
        fun str(key: String): String = (f[key] as? JsonNode.Str)?.value.orEmpty()
        fun num(key: String): String = when (val v = f[key]) {
            is JsonNode.Num -> v.value
            is JsonNode.Str -> v.value
            else -> ""
        }

        val pkg = str("pkg")
        if (pkg.isEmpty()) return null

        val nsfwValue = f["nsfw"]
        val nsfw = when (nsfwValue) {
            is JsonNode.Bool -> nsfwValue.value
            is JsonNode.Num -> nsfwValue.value.toDoubleOrNull()?.let { it != 0.0 } ?: false
            is JsonNode.Str -> nsfwValue.value == "1" || nsfwValue.value.equals("true", true)
            else -> false
        }

        val sources = (f["sources"] as? JsonNode.ListNode)?.items.orEmpty()
            .filterIsInstance<JsonNode.ObjectNode>()
            .mapNotNull { src ->
                val id = (src.fields["id"] as? JsonNode.Num)?.value?.toLongOrNull()
                    ?: (src.fields["id"] as? JsonNode.Str)?.value?.toLongOrNull()
                    ?: return@mapNotNull null
                ExtensionSource(
                    id = id,
                    name = (src.fields["name"] as? JsonNode.Str)?.value.orEmpty(),
                    language = (src.fields["lang"] as? JsonNode.Str)?.value.orEmpty(),
                    baseUrl = (src.fields["baseUrl"] as? JsonNode.Str)?.value,
                )
            }

        return RepositoryIndexValidator.RawExtension(
            packageName = pkg,
            name = str("name"),
            language = str("lang"),
            versionName = str("version"),
            code = num("code"),
            apk = str("apk"),
            nsfw = nsfw,
            sources = sources,
        )
    }
}

class IndexParseException(message: String) : Exception(message)
