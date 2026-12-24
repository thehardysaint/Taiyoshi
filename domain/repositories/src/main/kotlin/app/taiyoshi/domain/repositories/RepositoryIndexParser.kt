package app.taiyoshi.domain.repositories

import app.taiyoshi.core.common.json.Json
import app.taiyoshi.core.common.json.JsonNode
import app.taiyoshi.domain.extensions.ContentWarning
import app.taiyoshi.domain.extensions.ExtensionSource

/**
 * Decodes every repository document format observed in the ecosystem
 * into one [ParsedRepository] shape:
 *
 *  - `index.min.json` — legacy JSON array (yuzono, older Keiyoushi).
 *  - `index.json`     — combined descriptor+index (Keiyoushi, Suwayomi,
 *                       yuzono v2; schema from Keiyoushi index.proto).
 *  - `index.pb`       — gzipped protobuf of the same schema.
 *  - `repo.json`      — descriptor only; may carry `index_v2`.
 *
 * Format selection sniffs the first significant byte after optional
 * gzip, exactly like Mihon's `ExtensionStoreService` (0x5B array,
 * 0x7B object, otherwise protobuf). Decoding failures are reported as
 * [IndexParseException]; the bounded core/common JSON parser is used
 * for all text documents.
 *
 * [FetchedIndex.url] is the document URL and is used to resolve
 * relative `apk` file names to absolute download URLs.
 */
object RepositoryIndexParser {

    fun parse(index: FetchedIndex): ParsedRepository {
        val body = RepositoryDocuments.gunzipIfNeeded(index.body)
        val baseDir = documentBaseDir(index.url)
        return when (val first = RepositoryDocuments.firstSignificantByte(body)) {
            null -> throw IndexParseException("Index document is empty")
            '['.code.toByte() -> parseLegacyArray(body, baseDir)
            '{'.code.toByte() -> parseJsonObject(body, baseDir)
            else -> ProtoIndexParser.parse(body)
        }
    }

    /**
     * Directory that relative references in the document resolve
     * against: the URL's origin when it has no path, otherwise the
     * path up to (excluding) the final segment. URI-based so bare
     * origins like `https://repo.example` never split inside the
     * scheme's `//`.
     */
    internal fun documentBaseDir(url: String): String = try {
        val uri = java.net.URI(url)
        val path = uri.path.orEmpty()
        val dir = if (path.endsWith('/')) path else path.substringBeforeLast('/', "")
        val authority = uri.authority ?: return url.substringBeforeLast('/', "")
        "${uri.scheme}://$authority$dir".trimEnd('/')
    } catch (_: Exception) {
        url.substringBeforeLast('/', "")
    }

    // --- legacy `index.min.json` ------------------------------------------

    private fun parseLegacyArray(body: ByteArray, baseDir: String): ParsedRepository {
        val root = Json.parse(body) ?: throw IndexParseException("Index is not valid JSON")
        if (root !is JsonNode.ListNode) {
            throw IndexParseException("Legacy index root must be a JSON array")
        }
        return ParsedRepository(
            format = RepositoryFormat.LEGACY_MIN_JSON,
            meta = RepositoryMeta(),
            extensions = root.items.mapNotNull { readLegacyExtension(it, baseDir) },
        )
    }

    // --- object documents: descriptor / combined / wrapper / single -------

    private fun parseJsonObject(body: ByteArray, baseDir: String): ParsedRepository {
        val root = Json.parse(body) as? JsonNode.ObjectNode
            ?: throw IndexParseException("Index root must be a JSON object")

        // Descriptor first: `repo.json` has a `meta` object and no index payload.
        val metaNode = root.fields["meta"]
        if (metaNode is JsonNode.ObjectNode && !root.fields.containsKey("extensionList")) {
            val m = metaNode.fields
            fun str(key: String): String? = (m[key] as? JsonNode.Str)?.value?.takeIf { it.isNotBlank() }
            return ParsedRepository(
                format = RepositoryFormat.REPO_DESCRIPTOR,
                meta = RepositoryMeta(
                    name = str("name"),
                    shortName = str("shortName"),
                    website = str("website"),
                    signingKeyFingerprint = str("signingKeyFingerprint"),
                ),
                extensions = emptyList(),
                indexV2Url = (root.fields["index_v2"] as? JsonNode.Str)?.value?.takeIf { it.isNotBlank() },
            )
        }

        // Combined v2 index (descriptor fields + extensionList) or a
        // descriptor-free extension list document.
        val extensionListNode = root.fields["extensionList"]
        if (extensionListNode is JsonNode.ObjectNode ||
            root.fields.containsKey("badgeLabel") ||
            root.fields.containsKey("signingKey")
        ) {
            return parseCombined(root, baseDir)
        }

        // Single-object wrapper: {"name": ..., "extensions": [...]} (or a bare entry).
        val list = root.fields["extensions"]
        val items = (list as? JsonNode.ListNode)?.items
            ?: if (root.fields.containsKey("pkg")) listOf(root) else emptyList()
        if (items.isEmpty() && list == null && !root.fields.containsKey("pkg")) {
            throw IndexParseException("Object index has no recognizable extension list")
        }
        return ParsedRepository(
            format = RepositoryFormat.COMBINED_JSON,
            meta = RepositoryMeta(name = (root.fields["name"] as? JsonNode.Str)?.value),
            extensions = items.mapNotNull { readLegacyExtension(it, baseDir) },
        )
    }

    private fun parseCombined(root: JsonNode.ObjectNode, baseDir: String): ParsedRepository {
        val f = root.fields
        fun str(key: String): String? = (f[key] as? JsonNode.Str)?.value?.takeIf { it.isNotBlank() }

        val contact = f["contact"] as? JsonNode.ObjectNode
        val extensionListUrl = str("extensionListUrl")

        val extensions = when (val list = f["extensionList"]) {
            is JsonNode.ObjectNode -> {
                val arr = list.fields["extensions"] as? JsonNode.ListNode
                    ?: throw IndexParseException("extensionList.extensions must be an array")
                arr.items.mapNotNull { readV2Extension(it, baseDir) }
            }
            else -> emptyList()
        }

        return ParsedRepository(
            format = RepositoryFormat.COMBINED_JSON,
            meta = RepositoryMeta(
                name = str("name"),
                shortName = str("badgeLabel"),
                website = contact?.let { (it.fields["website"] as? JsonNode.Str)?.value },
                discord = contact?.let { (it.fields["discord"] as? JsonNode.Str)?.value },
                signingKeyFingerprint = str("signingKey"),
                iconUrl = str("iconUrl"),
            ),
            extensions = extensions,
            extensionListUrl = extensionListUrl,
        )
    }

    // --- v2 extension entries (index.json / index.pb) ----------------------

    private fun readV2Extension(node: JsonNode, baseDir: String): RepositoryIndexValidator.RawExtension? {
        if (node !is JsonNode.ObjectNode) return null
        val f = node.fields
        fun str(key: String): String? = (f[key] as? JsonNode.Str)?.value

        val pkg = str("packageName")?.trim().orEmpty()
        if (pkg.isEmpty()) return null

        val resources = f["resources"] as? JsonNode.ObjectNode
        val apkUrlRaw = resources?.let { (it.fields["apkUrl"] as? JsonNode.Str)?.value }?.trim()
        val iconUrl = resources?.let { (it.fields["iconUrl"] as? JsonNode.Str)?.value }?.trim()?.takeIf { it.isNotEmpty() }

        val sources = (f["sources"] as? JsonNode.ListNode)?.items.orEmpty()
            .filterIsInstance<JsonNode.ObjectNode>()
            .mapNotNull { src ->
                val id = when (val v = src.fields["id"]) {
                    is JsonNode.Num -> v.value.toLongOrNull()
                    is JsonNode.Str -> v.value.toLongOrNull()
                    else -> null
                } ?: return@mapNotNull null
                ExtensionSource(
                    id = id,
                    name = (src.fields["name"] as? JsonNode.Str)?.value.orEmpty(),
                    language = (src.fields["language"] as? JsonNode.Str)?.value
                        ?: (src.fields["lang"] as? JsonNode.Str)?.value.orEmpty(),
                    baseUrl = (src.fields["homeUrl"] as? JsonNode.Str)?.value?.ifBlank { null }
                        ?: (src.fields["baseUrl"] as? JsonNode.Str)?.value?.ifBlank { null },
                    mirrors = (src.fields["mirrorUrls"] as? JsonNode.ListNode)?.items
                        ?.filterIsInstance<JsonNode.Str>()?.map { it.value }.orEmpty(),
                    message = (src.fields["message"] as? JsonNode.Str)?.value?.ifBlank { null },
                )
            }

        val contentWarning = ContentWarning.fromLabel(
            (f["contentWarning"] as? JsonNode.Str)?.value,
        )
        val apkUrl = apkUrlRaw?.let { resolveUrl(baseDir, it) }

        return RepositoryIndexValidator.RawExtension(
            packageName = pkg,
            name = str("name")?.trim().orEmpty(),
            language = languageOf(sources),
            versionName = str("versionName")?.trim().orEmpty(),
            code = when (val v = f["versionCode"]) {
                is JsonNode.Num -> v.value
                is JsonNode.Str -> v.value
                else -> ""
            },
            apk = apkUrl?.substringAfterLast('/') ?: str("apk")?.trim().orEmpty(),
            nsfw = contentWarning == ContentWarning.NSFW,
            sources = sources,
            extensionLib = str("extensionLib")?.trim()?.takeIf { it.isNotEmpty() },
            iconUrl = iconUrl?.let { resolveUrl(baseDir, it) },
            apkUrl = apkUrl,
            contentWarning = contentWarning,
            description = str("description")?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    // --- legacy entries ----------------------------------------------------

    private fun readLegacyExtension(node: JsonNode, baseDir: String): RepositoryIndexValidator.RawExtension? {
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

        val apkFile = str("apk").trim()
        return RepositoryIndexValidator.RawExtension(
            packageName = pkg,
            name = str("name"),
            language = str("lang"),
            versionName = str("version"),
            code = num("code"),
            apk = apkFile,
            nsfw = nsfw,
            sources = sources,
            iconUrl = str("icon").trim().takeIf { it.isNotEmpty() }?.let { resolveUrl(baseDir, it) },
            apkUrl = apkFile.takeIf { it.isNotEmpty() }?.let { resolveUrl(baseDir, it) },
        )
    }

    // --- helpers -----------------------------------------------------------

    private fun languageOf(sources: List<ExtensionSource>): String {
        val langs = sources.map { it.language.trim().lowercase() }
            .filter { it.isNotEmpty() && it != "all" }
            .distinct()
        return when {
            langs.isEmpty() -> "all"
            langs.size == 1 -> langs.first()
            else -> "all"
        }
    }

    /**
     * Resolves a repository-provided reference against the document's
     * directory. Absolute http(s) URLs pass through; relative paths are
     * joined. Anything else (non-http schemes, empties) returns null.
     */
    internal fun resolveUrl(baseDir: String, ref: String): String? {
        val trimmed = ref.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (lower.startsWith("https://") || lower.startsWith("http://")) return trimmed
        if (trimmed.contains("://")) return null
        val base = baseDir.trimEnd('/')
        return if (base.isEmpty()) null else "$base/${trimmed.trimStart('/')}"
    }
}
