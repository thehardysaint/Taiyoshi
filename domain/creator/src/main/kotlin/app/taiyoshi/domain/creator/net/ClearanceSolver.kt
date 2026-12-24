package app.taiyoshi.domain.creator.net

/**
 * Port for solving a Cloudflare **bot-check** (see
 * [CloudflareChallenge]) via an isolated webview session.
 *
 * Implementations MUST refuse to run for anything that is not a real
 * challenge (paywalls, plain 401/403 login walls are never solved).
 * The Android implementation is
 * `data/creator/net/CloudflareBypass`, ported from upstream Komikku.
 */
interface ClearanceSolver {

    enum class Result { SOLVED, FAILED, INTERACTIVE, TIMEOUT }

    /**
     * Attempts a clearance solve for [url], blocking the calling
     * (background) thread for up to a bounded timeout.
     */
    fun solve(url: String): Result
}
