package app.taiyoshi.domain.creator.net

/**
 * Detection for Cloudflare's *bot-check* challenge only.
 *
 * Ported from the upstream Komikku implementation (the M4 requirement
 * explicitly authorizes the komikku/keiyoshi webview bypasser): a
 * response is a solvable challenge when the `cf-mitigated` header is
 * `challenge` and the `Server` header is a known Cloudflare check
 * server. `401`/`402` mean authentication/payment is required —
 * solving those would be paywall evasion, not a bot check, so they
 * are NEVER detected here.
 *
 * Paywalls (subscription/login walls) are never bypassed anywhere in
 * this codebase — callers must treat them as hard failures.
 */
object CloudflareChallenge {

    private val CHALLENGE_SERVERS = setOf(
        "cloudflare",
        "cloudflare-nginx",
    )

    /** True when [status]/[headers] represent a solvable bot check. */
    fun isChallenge(status: Int, header: (String) -> String?): Boolean {
        // Paywall/auth statuses are never a solvable bot check, even if
        // a proxy forwards challenge headers along with them.
        if (isPaywallLike(status)) return false
        if (status !in 400..599) return false
        val mitigated = header("cf-mitigated") ?: return false
        if (!mitigated.equals("challenge", ignoreCase = true)) return false
        val server = header("server") ?: return false
        return CHALLENGE_SERVERS.any { server.equals(it, ignoreCase = true) }
    }

    /** Why a 401/403 style response must not be bypassed. */
    fun isPaywallLike(status: Int): Boolean = status == 401 || status == 402
}
