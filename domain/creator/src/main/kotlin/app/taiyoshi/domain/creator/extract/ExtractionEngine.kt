package app.taiyoshi.domain.creator.extract

import app.taiyoshi.domain.creator.html.HtmlNode
import app.taiyoshi.domain.creator.html.HtmlParser
import app.taiyoshi.domain.creator.project.ChapterExtraction
import app.taiyoshi.domain.creator.project.DetailsExtraction
import app.taiyoshi.domain.creator.project.ExtractionConfig
import app.taiyoshi.domain.creator.project.ExtractionMode
import app.taiyoshi.domain.creator.project.FieldRule
import app.taiyoshi.domain.creator.project.ListExtraction
import app.taiyoshi.domain.creator.project.PageExtraction
import app.taiyoshi.domain.creator.selector.CssSelector
import app.taiyoshi.domain.creator.selector.SelectorMatcher
import app.taiyoshi.domain.creator.selector.SelectorSyntaxException

/**
 * Applies declarative extraction rules to HTML and reports, per field,
 * exactly what happened — match counts, values, and diagnostics — so a
 * missing or wrong field is immediately visible.
 *
 * All operations are pure and bounded (no network, no DOM mutation).
 */
class ExtractionEngine {

    // ------------------------------------------------------------ list page

    fun extractList(
        html: String,
        baseUrl: String,
        rules: ListExtraction,
    ): ListPageResult {
        val root = HtmlParser.parse(html)
        val diagnostics = mutableListOf<FieldDiagnostic>()
        val entryScope = compile(rules.entrySelector, "list.entrySelector", diagnostics)
            ?: return ListPageResult(emptyList(), diagnostics)
        val entries = SelectorMatcher.select(root, entryScope)

        val titleRule = compileRule(rules.title, "list.title", diagnostics)
        val urlRule = compileRule(rules.url, "list.url", diagnostics)
        val coverRule = rules.cover?.let { compileRule(it, "list.cover", diagnostics) }

        val out = mutableListOf<ListEntry>()
        for ((index, entry) in entries.withIndex()) {
            val title = applyRule(entry, titleRule, baseUrl, "list.title[$index]", diagnostics)
                .firstOrNull()
            val url = applyRule(entry, urlRule, baseUrl, "list.url[$index]", diagnostics)
                .firstOrNull()
            val cover = coverRule?.let {
                applyRule(entry, it, baseUrl, "list.cover[$index]", diagnostics).firstOrNull()
            }
            out += ListEntry(
                title = title ?: "",
                url = url ?: "",
                cover = cover,
                // An entry without both a title and a URL is useless and
                // must surface as a diagnostic rather than a blank row.
                complete = !title.isNullOrBlank() && !url.isNullOrBlank(),
            )
        }
        if (out.isNotEmpty() && out.none { it.complete }) {
            diagnostics += FieldDiagnostic(
                subject = "list",
                message = "No entry had both a title and a URL — check the field selectors",
            )
        }
        if (entries.isEmpty()) {
            diagnostics += FieldDiagnostic(
                subject = "list.entrySelector",
                message = "Selector matched 0 elements on this page",
            )
        }
        return ListPageResult(out, diagnostics)
    }

    // ----------------------------------------------------------- details

    fun extractDetails(
        html: String,
        baseUrl: String,
        rules: DetailsExtraction,
    ): DetailsResult {
        val root = HtmlParser.parse(html)
        val diagnostics = mutableListOf<FieldDiagnostic>()
        val scope: HtmlNode.Element = if (!rules.scopeSelector.isNullOrBlank()) {
            val compiled = compile(rules.scopeSelector, "details.scopeSelector", diagnostics)
            val found = compiled?.let { SelectorMatcher.selectFirst(root, it) }
            if (found == null) {
                diagnostics += FieldDiagnostic(
                    subject = "details.scopeSelector",
                    message = "Scope selector matched nothing — falling back to full page",
                )
            }
            found ?: root
        } else {
            root
        }

        fun field(name: String, rule: FieldRule?): String? =
            rule?.let {
                val compiled = compileRule(it, "details.$name", diagnostics) ?: return null
                applyRule(scope, compiled, baseUrl, "details.$name", diagnostics).firstOrNull()
            }

        fun fieldMultiple(name: String, rule: FieldRule?): List<String> =
            rule?.let {
                val compiled = compileRule(it, "details.$name", diagnostics) ?: return emptyList()
                applyRule(scope, compiled, baseUrl, "details.$name", diagnostics)
            } ?: emptyList()

        return DetailsResult(
            title = field("title", rules.title),
            cover = field("cover", rules.cover),
            description = field("description", rules.description),
            genres = fieldMultiple("genres", rules.genres),
            diagnostics = diagnostics,
        )
    }

    // ----------------------------------------------------------- chapters

    fun extractChapters(
        html: String,
        baseUrl: String,
        rules: ChapterExtraction,
    ): ChapterListResult {
        val root = HtmlParser.parse(html)
        val diagnostics = mutableListOf<FieldDiagnostic>()
        val entryScope = compile(rules.entrySelector, "chapters.entrySelector", diagnostics)
            ?: return ChapterListResult(emptyList(), diagnostics)
        val entries = SelectorMatcher.select(root, entryScope)

        val titleRule = compileRule(rules.title, "chapters.title", diagnostics)
        val urlRule = compileRule(rules.url, "chapters.url", diagnostics)

        val out = mutableListOf<ChapterEntry>()
        for ((index, entry) in entries.withIndex()) {
            val title = applyRule(entry, titleRule, baseUrl, "chapters.title[$index]", diagnostics)
                .firstOrNull()
            val url = applyRule(entry, urlRule, baseUrl, "chapters.url[$index]", diagnostics)
                .firstOrNull()
            out += ChapterEntry(
                title = title ?: "",
                url = url ?: "",
                complete = !title.isNullOrBlank() && !url.isNullOrBlank(),
            )
        }
        if (entries.isEmpty()) {
            diagnostics += FieldDiagnostic(
                subject = "chapters.entrySelector",
                message = "Selector matched 0 elements on this page",
            )
        }
        return ChapterListResult(out, diagnostics)
    }

    // -------------------------------------------------------------- pages

    fun extractPages(
        html: String,
        baseUrl: String,
        rules: PageExtraction,
    ): PageResult {
        val root = HtmlParser.parse(html)
        val diagnostics = mutableListOf<FieldDiagnostic>()
        val rule = compileRule(rules.image, "pages.image", diagnostics)
            ?: return PageResult(emptyList(), diagnostics)
        val images = applyRule(root, rule, baseUrl, "pages.image", diagnostics)
        if (images.isEmpty()) {
            diagnostics += FieldDiagnostic(
                subject = "pages.image",
                message = "Selector matched 0 elements — no page images extracted",
            )
        }
        return PageResult(images, diagnostics)
    }

    // -------------------------------------------------------------- full

    fun extractAll(
        listHtml: String?,
        detailsHtml: String?,
        chaptersHtml: String?,
        pagesHtml: String?,
        baseUrl: String,
        config: ExtractionConfig,
    ): FullExtraction {
        val list = listHtml?.let {
            config.list?.let { r -> extractList(it, baseUrl, r) }
        }
        val details = detailsHtml?.let {
            config.details?.let { r -> extractDetails(it, baseUrl, r) }
        }
        val chapters = chaptersHtml?.let {
            config.chapters?.let { r -> extractChapters(it, baseUrl, r) }
        }
        val pages = pagesHtml?.let {
            config.pages?.let { r -> extractPages(it, baseUrl, r) }
        }
        return FullExtraction(list, details, chapters, pages)
    }

    // ----------------------------------------------------------- internals

    private data class CompiledRule(
        val groups: List<app.taiyoshi.domain.creator.selector.CompiledSelector>,
        val rule: FieldRule,
        /** Reserved for future scope-relative extensions. */
        val scope: String? = null,
    )

    private fun compile(
        selector: String,
        subject: String,
        diagnostics: MutableList<FieldDiagnostic>,
    ): List<app.taiyoshi.domain.creator.selector.CompiledSelector>? {
        if (selector.isBlank()) {
            diagnostics += FieldDiagnostic(subject, "Selector is empty")
            return null
        }
        val (groups, error) = CssSelector.tryParse(selector)
        if (groups == null) {
            diagnostics += FieldDiagnostic(subject, error ?: "Invalid selector")
            return null
        }
        return groups
    }

    private fun compileRule(
        rule: FieldRule,
        subject: String,
        diagnostics: MutableList<FieldDiagnostic>,
    ): CompiledRule? {
        val groups = compile(rule.selector, subject, diagnostics) ?: return null
        if (rule.mode == ExtractionMode.ATTR && rule.attribute.isNullOrBlank()) {
            diagnostics += FieldDiagnostic(subject, "Attribute mode needs an attribute name")
            return null
        }
        return CompiledRule(groups, rule)
    }

    private fun applyRule(
        scope: HtmlNode.Element,
        compiled: CompiledRule?,
        baseUrl: String,
        subject: String,
        diagnostics: MutableList<FieldDiagnostic>,
    ): List<String> {
        if (compiled == null) return emptyList()
        val matches = SelectorMatcher.select(scope, compiled.groups)
        if (matches.isEmpty()) {
            if (!compiled.rule.optional) {
                diagnostics += FieldDiagnostic(
                    subject = subject,
                    message = "No match for '${compiled.rule.selector}' (mark the rule optional to silence)",
                )
            } else {
                diagnostics += FieldDiagnostic(
                    subject = subject,
                    message = "No match for '${compiled.rule.selector}' (optional)",
                    severity = Severity.INFO,
                )
            }
            return emptyList()
        }
        val limit = if (compiled.rule.multiple) compiled.rule.maxResults else 1
        val values = mutableListOf<String>()
        for (element in matches) {
            if (values.size >= limit) break
            val value = extractValue(element, compiled.rule, baseUrl)
            if (value.isNotEmpty()) values += value
        }
        if (values.isEmpty() && !compiled.rule.optional) {
            diagnostics += FieldDiagnostic(
                subject = subject,
                message = "Matched ${matches.size} element(s) but extracted no value",
            )
        }
        return values
    }

    private fun extractValue(
        element: HtmlNode.Element,
        rule: FieldRule,
        baseUrl: String,
    ): String = when (rule.mode) {
        ExtractionMode.TEXT -> element.text()
        ExtractionMode.HTML -> element.html()
        ExtractionMode.ATTR -> element.attr(rule.attribute ?: "")
        ExtractionMode.URL -> {
            val attrName = rule.attribute ?: "href"
            if (element.hasAttr(attrName)) {
                element.absUrl(attrName, baseUrl)
            } else if (element.hasAttr("href")) {
                element.absUrl("href", baseUrl)
            } else {
                element.absUrl("src", baseUrl)
            }
        }
    }

    /** Parse-time syntax check used by the validator. */
    fun checkSelector(selector: String): String? {
        val (groups, error) = CssSelector.tryParse(selector)
        return if (groups == null) error else null
    }
}

// ------------------------------------------------------------------ results

enum class Severity { ERROR, WARNING, INFO }

data class FieldDiagnostic(
    val subject: String,
    val message: String,
    val severity: Severity = Severity.WARNING,
)

data class ListEntry(
    val title: String,
    val url: String,
    val cover: String?,
    val complete: Boolean,
)

data class ListPageResult(
    val entries: List<ListEntry>,
    val diagnostics: List<FieldDiagnostic>,
)

data class DetailsResult(
    val title: String?,
    val cover: String?,
    val description: String?,
    val genres: List<String>,
    val diagnostics: List<FieldDiagnostic>,
)

data class ChapterEntry(
    val title: String,
    val url: String,
    val complete: Boolean,
)

data class ChapterListResult(
    val chapters: List<ChapterEntry>,
    val diagnostics: List<FieldDiagnostic>,
)

data class PageResult(
    val images: List<String>,
    val diagnostics: List<FieldDiagnostic>,
)

data class FullExtraction(
    val list: ListPageResult?,
    val details: DetailsResult?,
    val chapters: ChapterListResult?,
    val pages: PageResult?,
) {
    /** True when every provided section extracted at least one complete row. */
    val allComplete: Boolean
        get() = (list?.entries?.any { it.complete } ?: true) &&
            (chapters?.chapters?.any { it.complete } ?: true) &&
            (pages?.images?.isNotEmpty() ?: true) &&
            (details?.title != null || details == null)
}

/** Convenience: run a single selector against a document (test panel). */
fun selectorTest(html: String, selector: String): SelectorTestResult {
    val (groups, error) = CssSelector.tryParse(selector)
    if (groups == null) {
        return SelectorTestResult(
            matches = emptyList(),
            error = error,
            matchCount = 0,
        )
    }
    val root = HtmlParser.parse(html)
    val elements = SelectorMatcher.select(root, groups)
    return SelectorTestResult(
        matches = elements.take(50).map { MatchPreview(it.outerHtml().take(500), it.text().take(300)) },
        error = null,
        matchCount = elements.size,
    )
}

data class MatchPreview(val html: String, val text: String)

data class SelectorTestResult(
    val matches: List<MatchPreview>,
    val error: String?,
    val matchCount: Int,
)
