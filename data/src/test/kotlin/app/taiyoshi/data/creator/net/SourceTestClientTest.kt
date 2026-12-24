package app.taiyoshi.data.creator.net

import app.taiyoshi.core.common.TaiyoshiResult
import app.taiyoshi.domain.creator.net.SourceTester
import app.taiyoshi.domain.creator.net.UrlPolicy
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Guarded request testing against LOCAL fixtures only — no live
 * websites (M4 §10). Covers happy path, redirects, the 2 MB body cap,
 * Cloudflare challenge detection, paywall reporting, initial-URL SSRF
 * blocking, redirect-to-private blocking, and DNS pinning.
 */
class SourceTestClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: SourceTestClient

    /**
     * Production policy, minus loopback so the local fixture server is
     * reachable — everything else (private ranges, metadata IPs, …)
     * still goes through the real [UrlPolicy].
     */
    private fun fixturePolicy(url: String): String? {
        if (url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost")) return null
        return (UrlPolicy.check(url) as? UrlPolicy.Decision.Blocked)?.reason
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val okClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(Dns.SYSTEM)
            .build()
        client = SourceTestClient(client = okClient, policy = ::fixturePolicy)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    private fun ok(result: TaiyoshiResult<SourceTester.TestResponse>): SourceTester.TestResponse =
        (result as TaiyoshiResult.Success).value

    @Test
    fun happyPathReturnsStatusHeadersAndBody() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setHeader("X-Test", "yes")
                .setBody("<html><div class='manga'>One Piece</div></html>"),
        )
        val resp = ok(client.fetch(server.url("/popular").toString()))
        assertEquals(200, resp.status)
        assertTrue(resp.bodyPreview.contains("One Piece"))
        assertTrue(resp.headers.any { it.first.equals("X-Test", ignoreCase = true) })
        assertFalse(resp.truncated)
        assertTrue(resp.diagnostics.isEmpty())
    }

    @Test
    fun redirectsAreFollowedManuallyAndRecorded() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/step2"))
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("done"))
        val resp = ok(client.fetch(server.url("/start").toString()))
        assertEquals(200, resp.status)
        assertEquals(2, resp.redirects.size)
        assertTrue(resp.bodyPreview == "done")
    }

    @Test
    fun redirectLimitIsEnforced() = runBlocking {
        repeat(8) {
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/again"))
        }
        val resp = ok(client.fetch(server.url("/loop").toString()))
        assertTrue("redirect chain must be capped", resp.redirects.size <= 5)
        assertTrue(
            "cap must be reported",
            resp.diagnostics.any { it.kind == SourceTester.DiagnosticKind.INFO },
        )
    }

    @Test
    fun oversizedBodyIsTruncatedAtTheCap() = runBlocking {
        val big = "A".repeat((SourceTestClient.MAX_BODY_BYTES + 4096).toInt())
        server.enqueue(MockResponse().setResponseCode(200).setBody(big))
        val resp = ok(client.fetch(server.url("/big").toString()))
        assertTrue("over-cap body must be flagged", resp.truncated)
        assertEquals(SourceTestClient.MAX_BODY_BYTES, resp.bodyBytes)
        assertTrue(resp.bodyPreview.length <= SourceTestClient.PREVIEW_CHARS)
    }

    @Test
    fun cloudflareChallengeIsADiagnosticNotAFailure() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setHeader("cf-mitigated", "challenge")
                .setHeader("Server", "cloudflare")
                .setBody("<html>checking your browser</html>"),
        )
        val resp = ok(client.fetch(server.url("/manga").toString()))
        assertEquals(403, resp.status)
        assertTrue(
            resp.diagnostics.any { it.kind == SourceTester.DiagnosticKind.CLOUDFLARE_CHALLENGE },
        )
    }

    @Test
    fun paywallLike401IsReportedAndNeverBypassed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("subscribe to read"))
        val resp = ok(client.fetch(server.url("/premium").toString()))
        assertEquals(401, resp.status)
        assertTrue(resp.diagnostics.any { it.kind == SourceTester.DiagnosticKind.PAYWALL })
        assertFalse(
            resp.diagnostics.any { it.kind == SourceTester.DiagnosticKind.CLOUDFLARE_CHALLENGE },
        )
    }

    @Test
    fun metadataIpIsBlockedBeforeAnyRequest() = runBlocking {
        val result = client.fetch("http://169.254.169.254/latest/meta-data/")
        assertTrue("metadata IP must be refused", result is TaiyoshiResult.Error)
        assertEquals("no request may leave the app", 0, server.requestCount)
    }

    @Test
    fun redirectIntoPrivateNetworkIsBlocked() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(302).setHeader("Location", "http://10.0.0.1/internal"),
        )
        val resp = ok(client.fetch(server.url("/open").toString()))
        assertTrue(
            "private redirect target must be blocked",
            resp.diagnostics.any { it.kind == SourceTester.DiagnosticKind.BLOCKED },
        )
        assertEquals("the private hop must not be requested", 1, server.requestCount)
    }

    @Test
    fun validatingDnsRefusesLoopbackAnswers() {
        val dns = SourceTestClient.ValidatingDns()
        try {
            dns.lookup("localhost")
            fail("localhost resolution must be refused")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("refusing"))
        }
    }

    @Test
    fun selectorProbeWorksOnFetchedHtml() {
        val result = client.testSelector(
            "<div class='manga'><a class='title'>Naruto</a></div>",
            "div.manga a.title",
        )
        assertEquals(1, result.matchCount)
        assertNull(result.error)
        assertNotNull(result.matches.firstOrNull())
        val bad = client.testSelector("<p>x</p>", "div[")
        assertNotNull(bad.error, "syntax errors must be reported, not thrown")
    }

    private fun fail(message: String): Nothing = throw AssertionError(message)
}
