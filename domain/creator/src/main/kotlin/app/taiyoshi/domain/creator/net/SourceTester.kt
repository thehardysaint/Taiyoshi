package app.taiyoshi.domain.creator.net

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.extract.SelectorTestResult

/**
 * Port for the request/response testing pane (M4 §4). The Android
 * implementation lives in `data/creator/net/SourceTestClient` and
 * applies SSRF/redirect/size guards; tests swap in a fixture-backed
 * fake. Responses are DATA (text previews) — nothing here renders
 * untrusted content in a privileged view.
 */
interface SourceTester {

    enum class DiagnosticKind { INFO, CLOUDFLARE_CHALLENGE, PAYWALL, BLOCKED, TRUNCATED }

    data class Diagnostic(val kind: DiagnosticKind, val message: String)

    data class TestResponse(
        val url: String,
        val status: Int,
        val headers: List<Pair<String, String>>,
        val contentType: String?,
        val bodyPreview: String,
        val bodyBytes: Long,
        val truncated: Boolean,
        val redirects: List<String>,
        val elapsedMs: Long,
        val diagnostics: List<Diagnostic>,
    )

    /**
     * Fetches [rawUrl] with all guards applied. Optional bot-check
     * solving is wired inside the implementation; paywall-like
     * responses are never bypassed.
     */
    suspend fun fetch(rawUrl: String): TaiyoshiResult<TestResponse>

    /** Runs a CSS selector against [html] (diagnostic preview). */
    fun testSelector(html: String, selector: String): SelectorTestResult
}
