package app.taiyoshi.domain.creator.project

/**
 * Versioned, declarative description of a visual-builder project.
 *
 * A project is DATA, never code: every field here is either metadata or
 * a declarative extraction rule. The generation pipeline
 * (validate → IR → ecosystem adapter → files) consumes it; nothing in
 * this model can ever become arbitrary executable input.
 *
 * Schema history:
 *  - v1 (`ExtensionProjectDescriptor`): display name, slug, language,
 *    namespace, sources — a scaffolding-only descriptor.
 *  - v2 (this model): full visual-builder project with identity,
 *    capabilities, source configuration and extraction rules.
 */
const val CREATOR_PROJECT_SCHEMA_VERSION = 2

/** Reader ecosystems a project can target. */
enum class Ecosystem(
    val id: String,
    val displayName: String,
    /** Human note shown in the UI — honest about support level. */
    val note: String,
) {
    TACHYOMI_API_1_6(
        id = "tachiyomi-api-1.6",
        displayName = "Tachiyomi extension API 1.6",
        note = "Mihon, Komikku, Tachiyomi-SY, J2K and other 1.6-capable forks",
    ),
    TACHYOMI_API_1_4(
        id = "tachiyomi-api-1.4",
        displayName = "Tachiyomi extension API 1.4",
        note = "Older forks that only declare lib version 1.4",
    );

    val libVersion: Double
        get() = when (this) {
            TACHYOMI_API_1_6 -> 1.6
            TACHYOMI_API_1_4 -> 1.4
        }

    companion object {
        fun fromId(id: String): Ecosystem? = entries.firstOrNull { it.id == id }
    }
}

/** Source implementation style. Only HTML is implemented today. */
enum class SourceType(val id: String, val displayName: String) {
    HTML("html", "HTML page scraping");

    companion object {
        fun fromId(id: String): SourceType? = entries.firstOrNull { it.id == id }
    }
}

/** Coarse feature tags a project claims to support. */
enum class Capability(val id: String, val displayName: String) {
    SEARCH("search", "Search"),
    POPULAR("popular", "Popular listing"),
    LATEST("latest", "Latest listing"),
    MANGA_DETAILS("details", "Manga details"),
    CHAPTER_LIST("chapters", "Chapter list"),
    PAGE_LIST("pages", "Page images"),
    PAGINATION("pagination", "Pagination"),
}

/** How a rule pulls a value out of a matched element. */
enum class ExtractionMode(val id: String, val displayName: String) {
    TEXT("text", "Element text"),
    HTML("html", "Inner HTML"),
    ATTR("attr", "Attribute value"),
    URL("url", "URL (resolved against base URL)");

    companion object {
        fun fromId(id: String): ExtractionMode? = entries.firstOrNull { it.id == id }
    }
}

/** Pagination strategy for list pages. */
enum class PaginationType(val id: String, val displayName: String) {
    PAGE_PARAM("page_param", "Page number in URL pattern ({page})"),
    NEXT_LINK("next_link", "\"Next\" link on the page");

    companion object {
        fun fromId(id: String): PaginationType? = entries.firstOrNull { it.id == id }
    }
}

/**
 * One extraction rule: a CSS selector plus how to turn matches into a
 * value. `selector` is relative to the enclosing scope (list entry or
 * optional group scope) — nested behaviour is plain scoped selection.
 */
data class FieldRule(
    val selector: String,
    val mode: ExtractionMode = ExtractionMode.TEXT,
    /** Required when [mode] is [ExtractionMode.ATTR]. */
    val attribute: String? = null,
    /** Collect every match instead of the first. */
    val multiple: Boolean = false,
    /** A missing match is a warning, not an error. */
    val optional: Boolean = false,
    /** Hard cap on collected results for [multiple] rules. */
    val maxResults: Int = 500,
) {
    init {
        require(maxResults in 1..5_000) { "maxResults must be 1..5000" }
    }
}

/** A named rule inside an ordered rule list (order is preserved). */
data class NamedRule(val name: String, val rule: FieldRule)

/** Manga list (popular/latest/search results) extraction. */
data class ListExtraction(
    /** Container element repeated per manga row. */
    val entrySelector: String,
    val title: FieldRule,
    val url: FieldRule,
    val cover: FieldRule? = null,
)

/** Manga detail page extraction (scoped optionally). */
data class DetailsExtraction(
    val scopeSelector: String? = null,
    val title: FieldRule? = null,
    val cover: FieldRule? = null,
    val description: FieldRule? = null,
    val genres: FieldRule? = null,
)

/** Chapter list extraction. */
data class ChapterExtraction(
    val entrySelector: String,
    val title: FieldRule,
    val url: FieldRule,
)

/** Page-image extraction on a chapter page. */
data class PageExtraction(
    val image: FieldRule,
)

data class ExtractionConfig(
    val list: ListExtraction? = null,
    val details: DetailsExtraction? = null,
    val chapters: ChapterExtraction? = null,
    val pages: PageExtraction? = null,
)

/** A list endpoint: URL pattern with `{page}` (and `{query}`) placeholders. */
data class ListingConfig(val urlPattern: String)

data class PaginationConfig(
    val type: PaginationType = PaginationType.PAGE_PARAM,
    val startPage: Int = 1,
    /** Selector for the "next" link when type is [PaginationType.NEXT_LINK]. */
    val nextSelector: String? = null,
) {
    init {
        require(startPage in 0..10_000) { "startPage must be 0..10000" }
    }
}

/**
 * Stable, portable project document (schema v2).
 *
 * [id] is a UUID assigned at creation and preserved across
 * export/import (re-assigned only on collision) so history entries,
 * autosaves and build requests always reference the same project.
 */
data class CreatorProject(
    val schemaVersion: Int = CREATOR_PROJECT_SCHEMA_VERSION,
    val id: String,
    val name: String,
    /** Fully-qualified extension package, e.g. `eu.kanade.tachiyomi.extension.en.example`. */
    val packageName: String,
    val language: String,
    val author: String = "",
    val description: String = "",
    val iconUrl: String? = null,
    val baseUrl: String,
    val ecosystem: Ecosystem,
    val sourceType: SourceType = SourceType.HTML,
    val extensionVersionCode: Int = 1,
    val extensionVersionName: String = "1.0",
    /** Claimed capabilities — validator cross-checks them against config. */
    val capabilities: Set<Capability> = emptySet(),
    /** Search endpoint with `{query}` and `{page}` placeholders. */
    val searchUrlPattern: String? = null,
    val popular: ListingConfig? = null,
    val latest: ListingConfig? = null,
    val pagination: PaginationConfig = PaginationConfig(),
    val extraction: ExtractionConfig? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    /** Bumped on every successful save (history/autosave bookkeeping). */
    val revision: Int = 0,
) {
    /** Capabilities implied by the actual configuration. */
    fun derivedCapabilities(): Set<Capability> {
        val caps = mutableSetOf<Capability>()
        if (!searchUrlPattern.isNullOrBlank()) caps += Capability.SEARCH
        if (popular != null) caps += Capability.POPULAR
        if (latest != null) caps += Capability.LATEST
        extraction?.let { e ->
            if (e.details != null) caps += Capability.MANGA_DETAILS
            if (e.chapters != null) caps += Capability.CHAPTER_LIST
            if (e.pages != null) caps += Capability.PAGE_LIST
        }
        when (pagination.type) {
            PaginationType.PAGE_PARAM ->
                if (searchUrlPattern?.contains("{page}") == true ||
                    popular?.urlPattern?.contains("{page}") == true ||
                    latest?.urlPattern?.contains("{page}") == true
                ) {
                    caps += Capability.PAGINATION
                }
            PaginationType.NEXT_LINK ->
                if (!pagination.nextSelector.isNullOrBlank()) caps += Capability.PAGINATION
        }
        return caps
    }
}
