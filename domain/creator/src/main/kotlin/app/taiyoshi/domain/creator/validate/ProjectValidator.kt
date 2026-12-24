package app.taiyoshi.domain.creator.validate

import app.taiyoshi.domain.creator.html.HtmlParser
import app.taiyoshi.domain.creator.net.UrlPattern
import app.taiyoshi.domain.creator.net.UrlPolicy
import app.taiyoshi.domain.creator.project.Capability
import app.taiyoshi.domain.creator.project.CreatorProject
import app.taiyoshi.domain.creator.project.Ecosystem
import app.taiyoshi.domain.creator.project.ExtractionMode
import app.taiyoshi.domain.creator.project.FieldRule
import app.taiyoshi.domain.creator.project.PaginationType
import app.taiyoshi.domain.creator.project.SourceType
import app.taiyoshi.domain.creator.selector.CssSelector

/**
 * Validation engine for creator projects.
 *
 * Three severity tiers, reported separately:
 *  - **ERROR** — blocks build-readiness. Mandatory metadata, malformed
 *    selectors, broken URL patterns, capability/config mismatches.
 *  - **WARNING** — should be fixed (untestable target, missing optional
 *    pieces) but does not block.
 *  - **INFO** — advisory (implied capabilities, missing authorship).
 *
 * [isBuildReady] is true ONLY when there are zero errors AND the
 * mandatory build inputs (extraction config for claimed capabilities)
 * are present. It is never true for an unconfigured project.
 */
enum class IssueSeverity { ERROR, WARNING, INFO }

data class ValidationIssue(
    val severity: IssueSeverity,
    /** Field/area the issue refers to, e.g. `baseUrl`, `list.title`. */
    val field: String,
    val message: String,
)

data class ValidationReport(
    val issues: List<ValidationIssue>,
    /**
     * Mandatory build inputs present (metadata + extraction config).
     * [isBuildReady] requires BOTH this and zero errors — a project can
     * never be reported build-ready while mandatory fields are missing.
     */
    val mandatoryPresent: Boolean = true,
) {
    val errors: List<ValidationIssue> get() = issues.filter { it.severity == IssueSeverity.ERROR }
    val warnings: List<ValidationIssue> get() = issues.filter { it.severity == IssueSeverity.WARNING }
    val infos: List<ValidationIssue> get() = issues.filter { it.severity == IssueSeverity.INFO }

    val hasErrors: Boolean get() = errors.isNotEmpty()

    val isBuildReady: Boolean get() = !hasErrors && mandatoryPresent
}

object ProjectValidator {

    private val PACKAGE_REGEX = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
    private val LANG_REGEX = Regex("^[a-z]{2,8}(-[A-Za-z0-9]{2,8})?$")

    fun validate(project: CreatorProject): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()

        fun error(field: String, message: String) {
            issues.add(ValidationIssue(IssueSeverity.ERROR, field, message))
        }
        fun warn(field: String, message: String) {
            issues.add(ValidationIssue(IssueSeverity.WARNING, field, message))
        }
        fun info(field: String, message: String) {
            issues.add(ValidationIssue(IssueSeverity.INFO, field, message))
        }

        // ---------------------------------------------------- identity
        if (project.id.isBlank()) error("id", "Project id is missing")
        if (project.name.isBlank()) {
            error("name", "Project name is required")
        } else if (project.name.length > 100) {
            error("name", "Project name must be 100 characters or fewer")
        }

        if (project.packageName.isBlank()) {
            error("packageName", "Package identifier is required")
        } else if (!PACKAGE_REGEX.matches(project.packageName)) {
            error(
                "packageName",
                "Package must be dot-separated lowercase identifiers, " +
                    "e.g. eu.kanade.tachiyomi.extension.en.example",
            )
        } else if (!project.packageName.contains(".extension.")) {
            warn(
                "packageName",
                "Package does not contain '.extension.' — most readers only " +
                    "recognise extension packages that do",
            )
        }

        if (project.language.isBlank()) {
            error("language", "Language is required (e.g. en, pt-BR, all)")
        } else if (!LANG_REGEX.matches(project.language)) {
            error("language", "Language must look like a BCP-47 code, e.g. en or pt-BR")
        }

        if (project.author.isBlank()) info("author", "No author set — recommended for provenance")
        if (project.description.isBlank()) info("description", "No description set")

        if (project.extensionVersionCode < 1) {
            error("extensionVersionCode", "Version code must be >= 1")
        }
        if (project.extensionVersionName.isBlank()) {
            error("extensionVersionName", "Version name is required")
        }

        // -------------------------------------------------- source config
        when (project.sourceType) {
            SourceType.HTML -> Unit
        }

        val baseUrlProblem = checkBaseUrl(project.baseUrl)
        if (baseUrlProblem != null) error("baseUrl", baseUrlProblem)
        else {
            // Base URL passes static checks — but a private/localhost target
            // cannot be exercised by the test environment.
            val decision = UrlPolicy.check(project.baseUrl)
            if (decision is UrlPolicy.Decision.Blocked) {
                warn(
                    "baseUrl",
                    "Target is not publicly reachable (${decision.reason}) — " +
                        "the test panel will refuse to request it",
                )
            }
        }

        project.iconUrl?.let { icon ->
            if (!icon.startsWith("http://") && !icon.startsWith("https://")) {
                warn("iconUrl", "Icon must be an http(s) URL")
            }
        }

        // ------------------------------------------------ search + listings
        project.searchUrlPattern?.let { pattern ->
            val problem = UrlPattern.checkPattern(pattern, requirePage = true)
            if (problem != null) error("searchUrlPattern", problem)
            else if (!UrlPattern.hasQueryPlaceholder(pattern)) {
                error("searchUrlPattern", "Search pattern must contain {query}")
            }
        } ?: run {
            if (Capability.SEARCH in project.capabilities) {
                error(
                    "searchUrlPattern",
                    "Search is claimed as a capability but no search URL pattern is configured",
                )
            }
        }

        project.popular?.let { listing ->
            val problem = UrlPattern.checkPattern(listing.urlPattern, requirePage = false)
            if (problem != null) error("popular", problem)
        } ?: run {
            if (Capability.POPULAR in project.capabilities) {
                error("popular", "Popular listing is claimed but not configured")
            }
        }

        project.latest?.let { listing ->
            val problem = UrlPattern.checkPattern(listing.urlPattern, requirePage = false)
            if (problem != null) error("latest", problem)
        } ?: run {
            if (Capability.LATEST in project.capabilities) {
                error("latest", "Latest listing is claimed but not configured")
            }
        }

        if (project.popular == null && project.latest == null && project.searchUrlPattern == null) {
            warn(
                "endpoints",
                "No popular, latest or search endpoint configured — the source " +
                    "has nothing to browse",
            )
        }

        // ---------------------------------------------------- pagination
        when (project.pagination.type) {
            PaginationType.PAGE_PARAM -> {
                val anyPattern = listOfNotNull(
                    project.searchUrlPattern,
                    project.popular?.urlPattern,
                    project.latest?.urlPattern,
                )
                if (anyPattern.isNotEmpty() && anyPattern.none { UrlPattern.hasPagePlaceholder(it) }) {
                    warn(
                        "pagination",
                        "Page-param pagination selected but no endpoint contains {page} — " +
                            "page 1 would repeat forever",
                    )
                }
            }
            PaginationType.NEXT_LINK -> {
                val next = project.pagination.nextSelector
                if (next.isNullOrBlank()) {
                    error(
                        "pagination",
                        "Next-link pagination requires a selector for the next link",
                    )
                } else {
                    checkSelector(next, "pagination.nextSelector", ::error)
                }
            }
        }

        // ---------------------------------------------------- extraction
        val extraction = project.extraction
        if (extraction == null) {
            error(
                "extraction",
                "No extraction configuration — the project cannot be built yet",
            )
        } else {
            val listRules = extraction.list
            if (listRules == null) {
                if (project.popular != null || project.latest != null ||
                    project.searchUrlPattern != null
                ) {
                    error(
                        "list",
                        "List endpoints are configured but list extraction (entry/title/url) is missing",
                    )
                }
            } else {
                if (listRules.entrySelector.isBlank()) {
                    error("list.entrySelector", "List entry selector is required")
                } else {
                    checkSelector(listRules.entrySelector, "list.entrySelector", ::error)
                }
                checkRule(listRules.title, "list.title", ::error)
                checkRule(listRules.url, "list.url", ::error)
                listRules.cover?.let { checkRule(it, "list.cover", ::error) }
            }

            val detailsRules = extraction.details
            if (detailsRules == null) {
                if (Capability.MANGA_DETAILS in project.capabilities) {
                    error("details", "Manga details is claimed but no details rules are configured")
                }
            } else {
                detailsRules.scopeSelector?.takeIf { it.isNotBlank() }?.let {
                    checkSelector(it, "details.scopeSelector", ::error)
                }
                detailsRules.title?.let { checkRule(it, "details.title", ::error) }
                detailsRules.cover?.let { checkRule(it, "details.cover", ::error) }
                detailsRules.description?.let { checkRule(it, "details.description", ::error) }
                detailsRules.genres?.let { checkRule(it, "details.genres", ::error) }
            }

            val chapterRules = extraction.chapters
            if (chapterRules == null) {
                if (Capability.CHAPTER_LIST in project.capabilities) {
                    error("chapters", "Chapter list is claimed but no chapter rules are configured")
                }
            } else {
                if (chapterRules.entrySelector.isBlank()) {
                    error("chapters.entrySelector", "Chapter entry selector is required")
                } else {
                    checkSelector(chapterRules.entrySelector, "chapters.entrySelector", ::error)
                }
                checkRule(chapterRules.title, "chapters.title", ::error)
                checkRule(chapterRules.url, "chapters.url", ::error)
            }

            val pageRules = extraction.pages
            if (pageRules == null) {
                if (Capability.PAGE_LIST in project.capabilities) {
                    error("pages", "Page list is claimed but no page-image rule is configured")
                }
            } else {
                checkRule(pageRules.image, "pages.image", ::error)
            }

            if (extraction.list == null && extraction.details == null &&
                extraction.chapters == null && extraction.pages == null
            ) {
                error("extraction", "Extraction section is present but contains no rules")
            }
        }

        // --------------------------------------------------- capabilities
        val derived = project.derivedCapabilities()
        for (cap in derived - project.capabilities) {
            info("capabilities", "Capability '${cap.displayName}' is implied by the configuration")
        }

        // ------------------------------------------------------ ecosystem
        when (project.ecosystem) {
            Ecosystem.TACHYOMI_API_1_6, Ecosystem.TACHYOMI_API_1_4 -> Unit
        }

        val mandatory = project.name.isNotBlank() &&
            project.packageName.isNotBlank() &&
            PACKAGE_REGEX.matches(project.packageName) &&
            project.baseUrl.startsWith("http") &&
            extraction != null

        return ValidationReport(issues, mandatoryPresent = mandatory)
    }

    private fun checkBaseUrl(baseUrl: String): String? {
        if (baseUrl.isBlank()) return "Base URL is required"
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            return "Base URL must be an http(s) URL"
        }
        val decision = UrlPolicy.check(baseUrl)
        if (decision is UrlPolicy.Decision.Blocked && !decision.reason.contains("private") &&
            !decision.reason.contains("localhost") && !decision.reason.contains("loopback")
        ) {
            // Only static hard problems (scheme/userinfo) are errors here;
            // private-network targets downgrade to warnings elsewhere.
            if (baseUrl.contains('@')) return decision.reason
        }
        try {
            val uri = java.net.URI(baseUrl)
            if (uri.host.isNullOrBlank()) return "Base URL has no host"
        } catch (_: Exception) {
            return "Base URL is not a parseable URL"
        }
        return null
    }

    private fun checkRule(rule: FieldRule, field: String, report: (String, String) -> Unit) {
        if (rule.selector.isBlank()) {
            report(field, "Selector is required")
            return
        }
        checkSelector(rule.selector, field, report)
        if (rule.mode == ExtractionMode.ATTR && rule.attribute.isNullOrBlank()) {
            report(field, "Attribute extraction needs an attribute name (e.g. src, href)")
        }
        if (rule.mode == ExtractionMode.URL) {
            // URL mode uses attribute-or-href/src fallback — no extra config.
        }
        if (rule.maxResults !in 1..5_000) {
            report(field, "maxResults must be between 1 and 5000")
        }
    }

    private fun checkSelector(
        selector: String,
        field: String,
        report: (String, String) -> Unit,
    ) {
        val (groups, error) = CssSelector.tryParse(selector)
        if (groups == null) {
            report(field, "Invalid selector: ${error ?: "unknown error"}")
        }
    }

    /** Convenience used by the UI: quick parse check for one selector. */
    fun selectorError(selector: String): String? {
        val (groups, error) = CssSelector.tryParse(selector)
        return if (groups == null) error else null
    }

    /** Parse-check a whole document — used by import validation. */
    fun sanityCheckHtml(html: String): Boolean = try {
        HtmlParser.parse(html).tag == "#root"
    } catch (_: Exception) {
        false
    }
}
