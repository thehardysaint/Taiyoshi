package app.taiyoshi.domain.creator.net

/**
 * SSRF guard for the request/test environment.
 *
 * Two layers:
 *  1. [check] — static analysis of the URL string (scheme, userinfo,
 *     literal IP hosts, suspicious names) before any DNS lookup.
 *  2. [isBlockedAddress] — applied to every address DNS resolves to
 *     (and to every redirect target), which catches names that *resolve*
 *     into private space (e.g. `127.0.0.1.nip.io`, internal DNS).
 *
 * Policy: only public http(s) endpoints the user is authorized to test.
 * Everything else is blocked with a human-readable reason — never a
 * silent failure.
 */
object UrlPolicy {

    private val SCHEME_LIKE = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*$")

    sealed interface Decision {
        data object Allowed : Decision
        data class Blocked(val reason: String) : Decision
    }

    /** Static check of the URL itself (no DNS). */
    fun check(url: String): Decision {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return Decision.Blocked("URL is empty")

        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) {
            // Scheme present but no authority separator (javascript:…,
            // data:…, mailto:…) — reject as unsupported scheme rather than
            // "not absolute" so the message is accurate.
            val colon = trimmed.indexOf(':')
            val bareScheme = if (colon > 0) trimmed.substring(0, colon) else ""
            if (bareScheme.isNotEmpty() && SCHEME_LIKE.matches(bareScheme)) {
                return Decision.Blocked(
                    "Scheme '$bareScheme' is not allowed — only http and https",
                )
            }
            return Decision.Blocked("URL must be absolute, e.g. https://example.com/…")
        }
        val scheme = trimmed.substring(0, schemeEnd).lowercase()
        when (scheme) {
            "http", "https" -> Unit
            else ->
                return Decision.Blocked("Scheme '$scheme' is not allowed — only http and https")
        }

        val rest = trimmed.substring(schemeEnd + 3)
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty()) return Decision.Blocked("URL has no host")

        // Credentials in the URL are rejected (leak risk + phishing aid).
        if (authority.contains('@')) {
            return Decision.Blocked("URLs with embedded credentials (user@host) are not allowed")
        }

        val hostRaw = authority.substringAfterLast('@')
        val host = (if (hostRaw.startsWith("[")) {
            hostRaw.substringAfter('[').substringBefore(']')
        } else {
            hostRaw.substringBefore(':')
        }).lowercase()
        if (host.isEmpty()) return Decision.Blocked("URL has no host")

        // Literal IPs (v4 / v6 / v4-mapped) are checked directly.
        parseIpv4(host)?.let { v4 ->
            blockedIpv4Reason(v4)?.let { return Decision.Blocked(it) }
        }
        if (host.contains(':')) {
            // IPv6 literal
            if (isBlockedIpv6(host)) {
                return Decision.Blocked("IPv6 address '$host' is in a private/reserved range")
            }
        }

        // Hostname heuristics.
        if (host == "localhost" || host.endsWith(".localhost")) {
            return Decision.Blocked("'localhost' resolves to this device — not allowed")
        }
        if (host.endsWith(".local") || host.endsWith(".internal") ||
            host.endsWith(".home.arpa") || host.endsWith(".lan")
        ) {
            return Decision.Blocked("Host '$host' is in a private namespace — not allowed")
        }
        if (host.isEmpty() || host == "0.0.0.0") {
            return Decision.Blocked("Invalid host")
        }

        return Decision.Allowed
    }

    /**
     * Address-level check for DNS results and redirect targets.
     * Returns a reason when the address must not be contacted.
     */
    fun blockedAddressReason(address: java.net.InetAddress): String? {
        // Cloud metadata endpoint gets its own label before the generic
        // link-local classification (169.254.169.254 is link-local too).
        val raw = address.address
        if (raw.size == 4 &&
            (raw[0].toInt() and 0xFF) == 169 && (raw[1].toInt() and 0xFF) == 254 &&
            (raw[2].toInt() and 0xFF) == 169 && (raw[3].toInt() and 0xFF) == 254
        ) {
            return "cloud metadata endpoint (169.254.169.254)"
        }
        if (address.isAnyLocalAddress) return "wildcard address 0.0.0.0"
        if (address.isLoopbackAddress) return "loopback address"
        if (address.isLinkLocalAddress) return "link-local address (169.254.x.x / fe80::)"
        if (address.isSiteLocalAddress) return "private network address"
        if (address.isMulticastAddress) return "multicast address"
        if (address.isAnyLocalAddress) return "wildcard address"

        val bytes = address.address
        when (bytes.size) {
            4 -> {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                // 100.64.0.0/10 (CGNAT), 192.0.0.0/24, 198.18.0.0/15,
                // 198.51.100.0/24, 203.0.113.0/24, 240.0.0.0/4.
                if (b0 == 100 && b1 in 64..127) return "CGNAT address (100.64/10)"
                if (b0 == 192 && b1 == 0 && bytes[2].toInt() == 0) return "reserved (192.0.0.0/24)"
                if (b0 == 198 && (b1 == 18 || b1 == 19)) return "reserved (198.18.0.0/15)"
                if (b0 == 198 && b1 == 51 && bytes[2].toInt() == 100) return "documentation address"
                if (b0 == 203 && b1 == 0 && bytes[2].toInt() == 113) return "documentation address"
                // Cloud metadata service.
                if (b0 == 169 && b1 == 254 && bytes[2].toInt() == 169 && bytes[3].toInt() == 254) {
                    return "cloud metadata endpoint (169.254.169.254)"
                }
                if (b0 == 255 && b1 == 255 && bytes[2].toInt() == 255 && bytes[3].toInt() == 255) {
                    return "broadcast address"
                }
                if (b0 >= 240) return "reserved (240.0.0.0/4)"
            }
            16 -> {
                // IPv4-mapped (::ffff:x.x.x.x) — re-check embedded v4.
                val isV4Mapped = bytes.copyOfRange(0, 10).all { it == 0.toByte() } &&
                    bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
                if (isV4Mapped) {
                    val v4 = byteArrayOf(bytes[12], bytes[13], bytes[14], bytes[15])
                    blockedIpv4ReasonBytes(v4)?.let { return it }
                }
                // Unique local fc00::/7
                if ((bytes[0].toInt() and 0xFE) == 0xFC) return "unique-local address (fc00::/7)"
            }
        }
        return null
    }

    fun isBlockedAddress(address: java.net.InetAddress): Boolean =
        blockedAddressReason(address) != null

    // ------------------------------------------------------------- helpers

    fun parseIpv4(host: String): IntArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = IntArray(4)
        for ((i, part) in parts.withIndex()) {
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) return null
            // Reject octal/leading-zero forms (parser ambiguity).
            if (part.length > 1 && part.startsWith("0")) return null
            val v = part.toInt()
            if (v > 255) return null
            out[i] = v
        }
        return out
    }

    private fun blockedIpv4Reason(v4: IntArray): String? {
        val b0 = v4[0]
        val b1 = v4[1]
        val b2 = v4[2]
        val b3 = v4[3]
        if (b0 == 0) return "this-network address (0.0.0.0/8)"
        if (b0 == 10) return "private address (10.0.0.0/8)"
        if (b0 == 127) return "loopback address (127.0.0.0/8)"
        if (b0 == 169 && b1 == 254) {
            if (b2 == 169 && b3 == 254) return "cloud metadata endpoint (169.254.169.254)"
            return "link-local address (169.254.0.0/16)"
        }
        if (b0 == 172 && b1 in 16..31) return "private address (172.16.0.0/12)"
        if (b0 == 192 && b1 == 168) return "private address (192.168.0.0/16)"
        if (b0 == 100 && b1 in 64..127) return "CGNAT address (100.64.0.0/10)"
        if (b0 == 192 && b1 == 0 && b2 == 0) return "reserved (192.0.0.0/24)"
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return "reserved (198.18.0.0/15)"
        if (b0 == 198 && b1 == 51 && b2 == 100) return "documentation address"
        if (b0 == 203 && b1 == 0 && b2 == 113) return "documentation address"
        if (b0 == 224) return "multicast address (224.0.0.0/4)"
        if (b0 == 255 && b1 == 255 && b2 == 255 && b3 == 255) return "broadcast address"
        if (b0 >= 240) return "reserved (240.0.0.0/4)"
        return null
    }

    private fun blockedIpv4ReasonBytes(bytes: ByteArray): String? {
        val v4 = IntArray(4) { bytes[it].toInt() and 0xFF }
        return blockedIpv4Reason(v4)
    }

    fun isBlockedIpv6(host: String): Boolean {
        val normalized = host.lowercase()
        if (normalized == "::1" || normalized == "::") return true
        if (normalized.startsWith("fe8") || normalized.startsWith("fe9") ||
            normalized.startsWith("fea") || normalized.startsWith("feb")
        ) {
            return true // fe80::/10 link-local
        }
        if (normalized.startsWith("fc") || normalized.startsWith("fd")) return true // ULA
        if (normalized.startsWith("ff")) return true // multicast
        // IPv4-mapped tail check.
        val v4Mapped = Regex("""^::ffff:(\d+\.\d+\.\d+\.\d+)$""").matchEntire(normalized)
        if (v4Mapped != null) {
            parseIpv4(v4Mapped.groupValues[1])?.let {
                return blockedIpv4Reason(it) != null
            }
        }
        return false
    }
}
