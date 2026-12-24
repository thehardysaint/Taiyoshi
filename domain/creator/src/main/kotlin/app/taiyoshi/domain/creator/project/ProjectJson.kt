package app.taiyoshi.domain.creator.project

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.core.common.json.Json
import app.taiyoshi.core.common.json.JsonNode
import app.taiyoshi.core.common.json.JsonWriter
import app.taiyoshi.core.common.json.asLongOrNull

/**
 * Serialization for [CreatorProject] (schema v2) plus migration of the
 * legacy v1 descriptor document (`ExtensionProjectDescriptor` export).
 *
 * Parse is strict-but-tolerant: unknown fields are ignored (forward
 * compatibility), but a wrong/missing required field fails with a
 * precise message. Nothing is ever synthesized when metadata is absent.
 */
object ProjectJson {

    const val FORMAT_VERSION: Int = CREATOR_PROJECT_SCHEMA_VERSION

    // ---------------------------------------------------------------- write

    fun toJson(project: CreatorProject, pretty: Boolean = true): String =
        JsonWriter.write(toNode(project), pretty)

    fun toNode(project: CreatorProject): JsonNode = JsonWriter.obj(
        buildMap {
            put("schemaVersion", JsonWriter.num(project.schemaVersion))
            put("id", JsonWriter.str(project.id))
            put("name", JsonWriter.str(project.name))
            put("packageName", JsonWriter.str(project.packageName))
            put("language", JsonWriter.str(project.language))
            put("author", JsonWriter.str(project.author))
            put("description", JsonWriter.str(project.description))
            project.iconUrl?.let { put("iconUrl", JsonWriter.str(it)) }
            put("baseUrl", JsonWriter.str(project.baseUrl))
            put("ecosystem", JsonWriter.str(project.ecosystem.id))
            put("sourceType", JsonWriter.str(project.sourceType.id))
            put("extensionVersionCode", JsonWriter.num(project.extensionVersionCode))
            put("extensionVersionName", JsonWriter.str(project.extensionVersionName))
            put(
                "capabilities",
                JsonWriter.arr(project.capabilities.map { JsonWriter.str(it.id) }),
            )
            project.searchUrlPattern?.let { put("searchUrlPattern", JsonWriter.str(it)) }
            project.popular?.let { put("popular", listingNode(it)) }
            project.latest?.let { put("latest", listingNode(it)) }
            put("pagination", paginationNode(project.pagination))
            project.extraction?.let { put("extraction", extractionNode(it)) }
            put("createdAt", JsonWriter.num(project.createdAt))
            put("updatedAt", JsonWriter.num(project.updatedAt))
            put("revision", JsonWriter.num(project.revision))
        },
    )

    private fun listingNode(listing: ListingConfig): JsonNode =
        JsonWriter.obj(mapOf("urlPattern" to JsonWriter.str(listing.urlPattern)))

    private fun paginationNode(p: PaginationConfig): JsonNode = JsonWriter.obj(
        buildMap {
            put("type", JsonWriter.str(p.type.id))
            put("startPage", JsonWriter.num(p.startPage))
            p.nextSelector?.let { put("nextSelector", JsonWriter.str(it)) }
        },
    )

    private fun extractionNode(e: ExtractionConfig): JsonNode = JsonWriter.obj(
        buildMap {
            e.list?.let { node ->
                put(
                    "list",
                    JsonWriter.obj(
                        buildMap {
                            put("entrySelector", JsonWriter.str(node.entrySelector))
                            put("title", ruleNode(node.title))
                            put("url", ruleNode(node.url))
                            node.cover?.let { put("cover", ruleNode(it)) }
                        },
                    ),
                )
            }
            e.details?.let { node ->
                put(
                    "details",
                    JsonWriter.obj(
                        buildMap {
                            node.scopeSelector?.let { put("scopeSelector", JsonWriter.str(it)) }
                            node.title?.let { put("title", ruleNode(it)) }
                            node.cover?.let { put("cover", ruleNode(it)) }
                            node.description?.let { put("description", ruleNode(it)) }
                            node.genres?.let { put("genres", ruleNode(it)) }
                        },
                    ),
                )
            }
            e.chapters?.let { node ->
                put(
                    "chapters",
                    JsonWriter.obj(
                        buildMap {
                            put("entrySelector", JsonWriter.str(node.entrySelector))
                            put("title", ruleNode(node.title))
                            put("url", ruleNode(node.url))
                        },
                    ),
                )
            }
            e.pages?.let { node ->
                put("pages", JsonWriter.obj(mapOf("image" to ruleNode(node.image))))
            }
        },
    )

    private fun ruleNode(rule: FieldRule): JsonNode = JsonWriter.obj(
        buildMap {
            put("selector", JsonWriter.str(rule.selector))
            put("mode", JsonWriter.str(rule.mode.id))
            rule.attribute?.let { put("attribute", JsonWriter.str(it)) }
            if (rule.multiple) put("multiple", JsonWriter.bool(true))
            if (rule.optional) put("optional", JsonWriter.bool(true))
            if (rule.maxResults != 500) put("maxResults", JsonWriter.num(rule.maxResults))
        },
    )

    // --------------------------------------------------------------- read

    fun fromJson(text: String): TaiyoshiResult<CreatorProject> {
        if (text.length > 1_000_000) {
            return fail("Project document exceeds 1 MB")
        }
        val root = Json.parse(text) as? JsonNode.ObjectNode
            ?: return fail("Project document is not a JSON object")

        val schema = root.int("schemaVersion")
            ?: return fail("Missing schemaVersion")
        return try {
            when {
                schema == FORMAT_VERSION -> parseV2(root)
                schema == 1 -> migrateV1(root)
                else -> fail(
                    "Unsupported project schema $schema (this app supports 1 and $FORMAT_VERSION)",
                )
            }
        } catch (e: RuleSyntaxException) {
            fail(e.message ?: "Invalid extraction rule")
        }
    }

    private fun parseV2(root: JsonNode.ObjectNode): TaiyoshiResult<CreatorProject> {
        val id = root.str("id") ?: return fail("Missing id")
        val name = root.str("name") ?: return fail("Missing name")
        val packageName = root.str("packageName") ?: return fail("Missing packageName")
        val language = root.str("language") ?: return fail("Missing language")
        val baseUrl = root.str("baseUrl") ?: return fail("Missing baseUrl")
        val ecosystemId = root.str("ecosystem") ?: return fail("Missing ecosystem")
        val ecosystem = Ecosystem.fromId(ecosystemId)
            ?: return fail("Unknown ecosystem '$ecosystemId'")

        val sourceTypeId = root.str("sourceType") ?: "html"
        val sourceType = SourceType.fromId(sourceTypeId)
            ?: return fail("Unsupported source type '$sourceTypeId'")

        val capabilities = mutableSetOf<Capability>()
        when (val capsNode = root.fields["capabilities"]) {
            is JsonNode.ListNode -> for (item in capsNode.items) {
                val capId = (item as? JsonNode.Str)?.value ?: return fail("Bad capability entry")
                val cap = Capability.entries.firstOrNull { it.id == capId }
                    ?: return fail("Unknown capability '$capId'")
                capabilities += cap
            }
            null -> Unit
            else -> return fail("capabilities must be a list")
        }

        val popular = (root.fields["popular"] as? JsonNode.ObjectNode)?.let { n ->
            val pattern = n.str("urlPattern") ?: return fail("popular.urlPattern missing")
            ListingConfig(pattern)
        }
        val latest = (root.fields["latest"] as? JsonNode.ObjectNode)?.let { n ->
            val pattern = n.str("urlPattern") ?: return fail("latest.urlPattern missing")
            ListingConfig(pattern)
        }

        val pagination = (root.fields["pagination"] as? JsonNode.ObjectNode)?.let { n ->
            val typeId = n.str("type") ?: PaginationType.PAGE_PARAM.id
            val type = PaginationType.fromId(typeId)
                ?: return fail("Unknown pagination type '$typeId'")
            val startPage = n.int("startPage") ?: 1
            PaginationConfig(type = type, startPage = startPage, nextSelector = n.str("nextSelector"))
        } ?: PaginationConfig()

        val extraction = (root.fields["extraction"] as? JsonNode.ObjectNode)?.let { n ->
            parseExtraction(n)
        }

        return TaiyoshiResult.success(
            CreatorProject(
                schemaVersion = FORMAT_VERSION,
                id = id,
                name = name,
                packageName = packageName,
                language = language,
                author = root.str("author") ?: "",
                description = root.str("description") ?: "",
                iconUrl = root.str("iconUrl"),
                baseUrl = baseUrl,
                ecosystem = ecosystem,
                sourceType = sourceType,
                extensionVersionCode = root.int("extensionVersionCode") ?: 1,
                extensionVersionName = root.str("extensionVersionName") ?: "1.0",
                capabilities = capabilities,
                searchUrlPattern = root.str("searchUrlPattern"),
                popular = popular,
                latest = latest,
                pagination = pagination,
                extraction = extraction,
                createdAt = root.asLong("createdAt") ?: 0L,
                updatedAt = root.asLong("updatedAt") ?: 0L,
                revision = root.int("revision") ?: 0,
            ),
        )
    }

    private fun parseExtraction(n: JsonNode.ObjectNode): ExtractionConfig {
        var list: ListExtraction? = null
        (n.fields["list"] as? JsonNode.ObjectNode)?.let { node ->
            val entry = node.str("entrySelector") ?: throw RuleSyntaxException("list.entrySelector missing")
            val title = parseRule(node.fields["title"] ?: throw RuleSyntaxException("list.title missing"), "list.title")
            val url = parseRule(node.fields["url"] ?: throw RuleSyntaxException("list.url missing"), "list.url")
            val coverRule = node.fields["cover"]?.let { parseRule(it, "list.cover") }
            list = ListExtraction(entry, title, url, coverRule)
        }
        var details: DetailsExtraction? = null
        (n.fields["details"] as? JsonNode.ObjectNode)?.let { node ->
            details = DetailsExtraction(
                scopeSelector = node.str("scopeSelector"),
                title = node.fields["title"]?.let { parseRule(it, "details.title") },
                cover = node.fields["cover"]?.let { parseRule(it, "details.cover") },
                description = node.fields["description"]?.let { parseRule(it, "details.description") },
                genres = node.fields["genres"]?.let { parseRule(it, "details.genres") },
            )
        }
        var chapters: ChapterExtraction? = null
        (n.fields["chapters"] as? JsonNode.ObjectNode)?.let { node ->
            val entry = node.str("entrySelector") ?: throw RuleSyntaxException("chapters.entrySelector missing")
            val title = parseRule(node.fields["title"] ?: throw RuleSyntaxException("chapters.title missing"), "chapters.title")
            val url = parseRule(node.fields["url"] ?: throw RuleSyntaxException("chapters.url missing"), "chapters.url")
            chapters = ChapterExtraction(entry, title, url)
        }
        var pages: PageExtraction? = null
        (n.fields["pages"] as? JsonNode.ObjectNode)?.let { node ->
            pages = PageExtraction(
                parseRule(node.fields["image"] ?: throw RuleSyntaxException("pages.image missing"), "pages.image"),
            )
        }
        return ExtractionConfig(list, details, chapters, pages)
    }

    private fun parseRule(node: JsonNode, subject: String): FieldRule {
        val obj = node as? JsonNode.ObjectNode ?: throw RuleSyntaxException("$subject must be an object")
        val selector = obj.str("selector") ?: throw RuleSyntaxException("$subject.selector missing")
        val modeId = obj.str("mode") ?: ExtractionMode.TEXT.id
        val mode = ExtractionMode.fromId(modeId)
            ?: throw RuleSyntaxException("$subject: unknown mode '$modeId'")
        return FieldRule(
            selector = selector,
            mode = mode,
            attribute = obj.str("attribute"),
            multiple = (obj.fields["multiple"] as? JsonNode.Bool)?.value == true,
            optional = (obj.fields["optional"] as? JsonNode.Bool)?.value == true,
            maxResults = obj.int("maxResults") ?: 500,
        )
    }

    private class RuleSyntaxException(message: String) : RuntimeException(message)

    // ----------------------------------------------------------- migration

    /**
     * v1 descriptor document → v2 project. Carries over what is real
     * (name, language, base URL of the first source, slug-derived
     * package) and leaves everything else explicitly empty — never
     * invented.
     */
    private fun migrateV1(root: JsonNode.ObjectNode): TaiyoshiResult<CreatorProject> {
        val displayName = root.str("displayName") ?: return fail("v1: missing displayName")
        val slug = root.str("slug") ?: return fail("v1: missing slug")
        val language = root.str("language") ?: return fail("v1: missing language")
        val namespace = root.str("namespace")
            ?: "eu.kanade.tachiyomi.extension"
        val baseUrl: String
        when (val sources = root.fields["sources"]) {
            is JsonNode.ListNode -> {
                val first = sources.items.firstOrNull() as? JsonNode.ObjectNode
                    ?: return fail("v1: sources must contain at least one entry")
                baseUrl = first.str("baseUrl") ?: return fail("v1: source.baseUrl missing")
            }
            else -> return fail("v1: missing sources")
        }
        return TaiyoshiResult.success(
            CreatorProject(
                schemaVersion = FORMAT_VERSION,
                id = "migrated-$slug",
                name = displayName,
                packageName = "$namespace.$language.$slug",
                language = language,
                author = "",
                description = "",
                iconUrl = null,
                baseUrl = baseUrl,
                ecosystem = Ecosystem.TACHYOMI_API_1_6,
                sourceType = SourceType.HTML,
                extraction = null,
                createdAt = 0L,
                updatedAt = 0L,
                revision = 0,
            ),
        )
    }

    // -------------------------------------------------------------- helpers

    private fun <T> fail(message: String): TaiyoshiResult<T> =
        TaiyoshiResult.failure(TaiyoshiFailure.Validation(message))

    private fun JsonNode.ObjectNode.str(key: String): String? =
        (fields[key] as? JsonNode.Str)?.value

    private fun JsonNode.ObjectNode.int(key: String): Int? =
        (fields[key] as? JsonNode.Num)?.value?.toIntOrNull()

    private fun JsonNode.ObjectNode.asLong(key: String): Long? =
        fields[key]?.asLongOrNull()
}
