package app.taiyoshi.domain.creator.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudflareChallengeTest {

    private fun headers(vararg pairs: Pair<String, String>): (String) -> String? {
        val map = pairs.associate { (k, v) -> k.lowercase() to v }
        return { name -> map[name.lowercase()] }
    }

    @Test
    fun classicBotCheckIsDetected() {
        val h = headers("cf-mitigated" to "challenge", "server" to "cloudflare")
        assertTrue(CloudflareChallenge.isChallenge(403, h))
        assertTrue(CloudflareChallenge.isChallenge(503, h))
    }

    @Test
    fun cloudflareNginxServerVariantCounts() {
        val h = headers("cf-mitigated" to "challenge", "server" to "cloudflare-nginx")
        assertTrue(CloudflareChallenge.isChallenge(403, h))
    }

    @Test
    fun headerComparisonIsCaseInsensitive() {
        val h = headers("CF-Mitigated" to "Challenge", "Server" to "Cloudflare")
        assertTrue(CloudflareChallenge.isChallenge(403, h))
    }

    @Test
    fun plainOkResponsesNeverCount() {
        val h = headers("cf-mitigated" to "challenge", "server" to "cloudflare")
        assertFalse(CloudflareChallenge.isChallenge(200, h))
        assertFalse(CloudflareChallenge.isChallenge(301, h))
    }

    @Test
    fun missingOrWrongHeadersDoNotCount() {
        assertFalse(CloudflareChallenge.isChallenge(403, headers("server" to "cloudflare")))
        assertFalse(
            CloudflareChallenge.isChallenge(
                403,
                headers("cf-mitigated" to "challenge", "server" to "nginx"),
            ),
        )
        assertFalse(
            CloudflareChallenge.isChallenge(
                403,
                headers("cf-mitigated" to "log", "server" to "cloudflare"),
            ),
        )
        assertFalse(CloudflareChallenge.isChallenge(403, headers()))
    }

    @Test
    fun paywallStatusesAreFlaggedAndNeverChallenge() {
        assertTrue(CloudflareChallenge.isPaywallLike(401))
        assertTrue(CloudflareChallenge.isPaywallLike(402))
        assertFalse(CloudflareChallenge.isPaywallLike(403))
        // A 401 even with challenge headers is refused for solving.
        val h = headers("cf-mitigated" to "challenge", "server" to "cloudflare")
        assertFalse(CloudflareChallenge.isChallenge(401, h))
    }
}
