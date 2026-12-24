package app.taiyoshi.data.creator.net

import app.taiyoshi.core.common.TaiyoshiFailure
import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.net.ClearanceSolver
import app.taiyoshi.domain.creator.net.CloudflareChallenge
import app.taiyoshi.domain.creator.net.SourceTester
import app.taiyoshi.domain.creator.net.UrlPolicy
import app.taiyoshi.domain.creator.extract.SelectorTestResult
import app.taiyoshi.domain.creator.extract.selectorTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

private typealias Kind = SourceTester.DiagnosticKind
private typealias Diagnostic = SourceTester.Diagnostic
private typealias TestResponse = SourceTester.TestResponse

/**
 * Request/response testing client for the Visual Builder (M4 §4).
 *
 * Hardening, all layered:
 *  - **SSRF**: [UrlPolicy] on the initial URL *and on every redirect
 *    hop*; DNS results are validated too (custom [Dns]) so a hostname
 *    can't rebind to a private address after the static check.
 *  - **Redirects**: manual loop (max [MAX_REDIRECTS]), never
 *    cross-protocol to non-https downgrade without a policy hit.
 *  - **Size/time**: read timeout + a hard [MAX_BODY_BYTES] cap; the
 *    preview is truncated and flagged, never silently cut.
 *  - **Cloudflare**: bot-check challenges are surfaced as a diagnostic
 *    (optionally solved via [CloudflareBypass]); paywall-like 401/402
 *    are reported as hard failures and NEVER bypassed.
 *  - **Content**: responses are data only — nothing here renders HTML
 *    in a privileged webview; previews are plain text.
 */
class SourceTestClient(
    private val client: OkHttpClient = defaultClient(),
    /**
     * URL gate applied to the initial URL and every redirect hop.
     * Defaults to the production [UrlPolicy]; tests inject a wrapper
     * that still delegates to it except for loopback fixtures.
     */
    private val policy: (String) -> String? = { url ->
        (UrlPolicy.check(url) as? UrlPolicy.Decision.Blocked)?.reason
    },
    /** Optional bot-check solver — only ever runs on real challenges. */
    private val solver: ClearanceSolver? = null,
) : SourceTester {

    companion object {
        const val MAX_BODY_BYTES: Long = 2L * 1024 * 1024
        const val MAX_REDIRECTS = 5
        const val PREVIEW_CHARS = 200_000

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(ValidatingDns())
            .build()

        /** DNS that refuses answers containing private/loopback/etc. */
        class ValidatingDns : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                val offending = addresses.firstOrNull { addr ->
                    UrlPolicy.blockedAddressReason(addr) != null
                }
                if (offending != null) {
                    throw IOException(
                        "refusing $hostname: resolves to ${offending.hostAddress}",
                    )
                }
                return addresses
            }
        }
    }

    /**
     * Fetches [rawUrl] with all guards applied. When a solvable
     * Cloudflare bot check is seen and a [ClearanceSolver] was wired
     * in, one solve + retry is attempted; otherwise the diagnostic is
     * returned so the UI can explain the situation.
     */
    override suspend fun fetch(rawUrl: String): TaiyoshiResult<TestResponse> =
        withContext(Dispatchers.IO) {
        policy(rawUrl)?.let {
            return@withContext TaiyoshiResult.failure(
                TaiyoshiFailure.Security(it, "blocked by URL policy"),
            )
        }
        val first = executeChain(rawUrl)
        val challenged = first.diagnostics.any { it.kind == Kind.CLOUDFLARE_CHALLENGE }
        if (challenged && solver != null) {
            when (solver.solve(rawUrl)) {
                ClearanceSolver.Result.SOLVED -> {
                    val retry = executeChain(rawUrl)
                    if (retry.diagnostics.none { it.kind == Kind.CLOUDFLARE_CHALLENGE }) {
                        return@withContext TaiyoshiResult.success(retry)
                    }
                    return@withContext TaiyoshiResult.success(
                        retry.withDiag(Diagnostic(Kind.CLOUDFLARE_CHALLENGE,
                            "clearance obtained but the challenge persists; try again shortly")),
                    )
                }
                ClearanceSolver.Result.INTERACTIVE ->
                    return@withContext TaiyoshiResult.success(
                        first.withDiag(Diagnostic(Kind.CLOUDFLARE_CHALLENGE,
                            "interactive CAPTCHA required — solve it once in the site's app/webview")),
                    )
                ClearanceSolver.Result.TIMEOUT ->
                    return@withContext TaiyoshiResult.success(
                        first.withDiag(Diagnostic(Kind.CLOUDFLARE_CHALLENGE,
                            "bypass timed out; retry later")),
                    )
                ClearanceSolver.Result.FAILED -> Unit // fall through to first response
            }
        }
        TaiyoshiResult.success(first)
    }

    /** Convenience for the selector-testing pane. */
    override fun testSelector(html: String, selector: String): SelectorTestResult =
        selectorTest(html, selector)

    // ------------------------------------------------------------------

    private fun TestResponse.withDiag(diagnostic: Diagnostic): TestResponse =
        copy(diagnostics = diagnostics + diagnostic)

    private fun executeChain(startUrl: String): TestResponse {
        val startedAt = System.currentTimeMillis()
        val redirects = mutableListOf<String>()
        val diagnostics = mutableListOf<Diagnostic>()
        var currentUrl = startUrl
        repeat(MAX_REDIRECTS + 1) { hop ->
            policy(currentUrl)?.let { reason ->
                diagnostics += Diagnostic(Kind.BLOCKED, reason)
                return errorResponse(currentUrl, redirects, diagnostics, startedAt)
            }
            val response = try {
                client.newCall(Request.Builder().url(currentUrl).build()).execute()
            } catch (e: IOException) {
                diagnostics += Diagnostic(Kind.BLOCKED, "request failed: ${e.message}")
                return errorResponse(currentUrl, redirects, diagnostics, startedAt)
            }
            response.use { resp ->
                val location = resp.header("Location")
                if (resp.code in 300..399 && location != null) {
                    if (hop == MAX_REDIRECTS) {
                        diagnostics += Diagnostic(Kind.INFO, "redirect limit hit")
                        return errorResponse(currentUrl, redirects, diagnostics, startedAt)
                    }
                    val next = URI(currentUrl).resolve(location).toString()
                    redirects += next
                    currentUrl = next
                    return@repeat
                }
                // Terminal response — classify, then read a bounded body.
                if (CloudflareChallenge.isChallenge(resp.code) { name -> resp.header(name) }) {
                    diagnostics += Diagnostic(
                        Kind.CLOUDFLARE_CHALLENGE,
                        "Cloudflare bot check (cf-mitigated: challenge) — a webview clearance solve may help",
                    )
                } else if (CloudflareChallenge.isPaywallLike(resp.code)) {
                    diagnostics += Diagnostic(
                        Kind.PAYWALL,
                        "access denied (${resp.code}) — paywalled/login-walled content is never bypassed",
                    )
                }
                val (preview, bytes, truncated) = readBounded(resp)
                return TestResponse(
                    url = currentUrl,
                    status = resp.code,
                    headers = resp.headers.names().mapNotNull { n ->
                        resp.header(n)?.let { n to it }
                    },
                    contentType = resp.header("Content-Type"),
                    bodyPreview = preview,
                    bodyBytes = bytes,
                    truncated = truncated,
                    redirects = redirects,
                    elapsedMs = System.currentTimeMillis() - startedAt,
                    diagnostics = diagnostics,
                )
            }
        }
        return errorResponse(currentUrl, redirects, diagnostics, startedAt)
    }

    private fun readBounded(response: okhttp3.Response): Triple<String, Long, Boolean> {
        val body = response.body ?: return Triple("", 0L, false)
        val stream = body.byteStream()
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        var total = 0L
        var truncated = false
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            if (total + read > MAX_BODY_BYTES) {
                out.write(buffer, 0, (MAX_BODY_BYTES - total).toInt())
                total = MAX_BODY_BYTES
                truncated = true
                break
            }
            out.write(buffer, 0, read)
            total += read
        }
        val charset = Charsets.UTF_8
        val text = out.toString(charset.name())
        val preview = if (text.length > PREVIEW_CHARS) {
            truncated = true
            text.substring(0, PREVIEW_CHARS)
        } else text
        return Triple(preview, total, truncated)
    }

    private fun errorResponse(
        url: String,
        redirects: List<String>,
        diagnostics: List<Diagnostic>,
        startedAt: Long,
    ): TestResponse = TestResponse(
        url = url,
        status = 0,
        headers = emptyList(),
        contentType = null,
        bodyPreview = "",
        bodyBytes = 0L,
        truncated = false,
        redirects = redirects,
        elapsedMs = System.currentTimeMillis() - startedAt,
        diagnostics = diagnostics,
    )
}
