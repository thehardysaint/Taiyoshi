package app.taiyoshi.domain.creator.net

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import java.net.URLEncoder

/**
 * URL pattern handling for source endpoints.
 *
 * Patterns support two placeholders:
 *  - `{page}` — replaced with the 1-based page number
 *  - `{query}` — replaced with the URL-encoded search query
 *
 * Patterns may be absolute (`https://…`) or site paths (`/search?…`);
 * paths resolve against the project's base URL.
 */
object UrlPattern {

    const val PAGE_PLACEHOLDER = "{page}"
    const val QUERY_PLACEHOLDER = "{query}"

    fun hasPagePlaceholder(pattern: String): Boolean = pattern.contains(PAGE_PLACEHOLDER)

    fun hasQueryPlaceholder(pattern: String): Boolean = pattern.contains(QUERY_PLACEHOLDER)

    /**
     * Builds a concrete URL. Missing placeholders keep their default
     * values (page defaults to 1; a blank query fails — search patterns
     * must always be called with a query).
     */
    fun build(
        baseUrl: String,
        pattern: String,
        page: Int = 1,
        query: String? = null,
    ): TaiyoshiResult<String> {
        if (pattern.isBlank()) {
            return TaiyoshiResult.failure(TaiyoshiFailure.Validation("URL pattern is empty"))
        }
        var out = pattern
        if (hasQueryPlaceholder(pattern)) {
            val q = query?.trim()
            if (q.isNullOrEmpty()) {
                return TaiyoshiResult.failure(
                    TaiyoshiFailure.Validation("Search URL pattern requires a query"),
                )
            }
            out = out.replace(QUERY_PLACEHOLDER, encodeQuery(q))
        }
        out = out.replace(PAGE_PLACEHOLDER, page.toString())

        // Leftover placeholders indicate a malformed pattern.
        if (out.contains("{") && out.contains("}")) {
            val leftover = Regex("""\{[^}]*}""").find(out)?.value ?: "placeholder"
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Unknown placeholder '$leftover' in URL pattern"),
            )
        }

        val resolved = HtmlResolve.resolve(baseUrl, out)
        val decision = UrlPolicy.check(resolved)
        if (decision is UrlPolicy.Decision.Blocked) {
            return TaiyoshiResult.failure(
                TaiyoshiFailure.Validation("Built URL rejected: ${decision.reason}"),
            )
        }
        return TaiyoshiResult.success(resolved)
    }

    /**
     * Validates the shape of a pattern without building a URL
     * (used by the project validator).
     * Returns an error message or null when acceptable.
     */
    fun checkPattern(pattern: String, requirePage: Boolean = false): String? {
        if (pattern.isBlank()) return "Pattern is empty"
        if (pattern.any { it.isWhitespace() }) {
            return "Pattern must not contain spaces (encode the query instead)"
        }
        if (requirePage && !hasPagePlaceholder(pattern)) {
            return "Pattern never changes with {page} — pagination would loop"
        }
        val unknown = Regex("""\{[^}]*}""").findAll(pattern)
            .map { it.value }
            .filter { it != PAGE_PLACEHOLDER && it != QUERY_PLACEHOLDER }
            .firstOrNull()
        if (unknown != null) return "Unknown placeholder '$unknown'"
        if (!pattern.startsWith("http") && !pattern.startsWith("/")) {
            return "Pattern must be a site path starting with '/' or an absolute http(s) URL"
        }
        return null
    }

    fun encodeQuery(query: String): String =
        URLEncoder.encode(query, "UTF-8").replace("+", "%20")
}

/** Small helper so [UrlPattern] doesn't depend on the HTML model. */
internal object HtmlResolve {
    fun resolve(base: String, raw: String): String =
        app.taiyoshi.domain.creator.html.HtmlNode.resolveUrl(base, raw)
}
