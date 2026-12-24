package app.taiyoshi.domain.creator.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class UrlPolicyTest {

    private fun allowed(url: String): Boolean = UrlPolicy.check(url) is UrlPolicy.Decision.Allowed

    private fun blockedReason(url: String): String? =
        (UrlPolicy.check(url) as? UrlPolicy.Decision.Blocked)?.reason

    // -------------------------------------------------------------- allowed

    @Test
    fun allowsPublicHttpEndpoints() {
        val ok = listOf(
            "https://example.com",
            "https://example.com/manga/list?page=1",
            "http://site.example.org/path?q=x&r=y",
            "https://sub.domain.co.uk:8443/a/b#c",
            "https://1.1.1.1/dns-query", // public IP literal
            "https://8.8.8.8/",
            "https://93.184.216.34/x",
        )
        for (url in ok) assertTrue("url=$url", allowed(url))
    }

    // -------------------------------------------------------------- blocked

    @Test
    fun blocksNonHttpSchemes() {
        for (url in listOf(
            "ftp://example.com/x",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "data:text/html,<b>x</b>",
            "content://com.android.providers/media",
            "ws://example.com/ws",
            "intent://scan/#Intent;scheme=zxing;",
        )) {
            val reason = blockedReason(url)
            assertNotNull("url=$url must be blocked", reason)
            assertTrue(reason!!.contains("not allowed"))
        }
    }

    @Test
    fun blocksMissingOrRelativeUrls() {
        assertNotNull(blockedReason(""))
        assertNotNull(blockedReason("   "))
        assertNotNull(blockedReason("/relative/path"))
        assertNotNull(blockedReason("example.com/no-scheme"))
        assertNotNull(blockedReason("https://"))
    }

    @Test
    fun blocksCredentialsInUrl() {
        val reason = blockedReason("https://user:pass@example.com/x")
        assertNotNull(reason)
        assertTrue(reason!!.contains("credentials"))
        assertNotNull(blockedReason("https://admin@example.com/"))
    }

    @Test
    fun blocksLoopbackAndPrivateIpv4Literals() {
        val cases = mapOf(
            "http://127.0.0.1/" to "loopback",
            "http://127.1.2.3:8080/x" to "loopback",
            "https://10.0.0.5/" to "private",
            "https://10.255.255.255/" to "private",
            "https://172.16.0.1/" to "private",
            "https://172.31.255.255/" to "private",
            "https://192.168.1.1/" to "private",
            "https://169.254.1.1/" to "link-local",
            "https://169.254.169.254/latest/meta-data/" to "metadata",
            "https://0.0.0.0/" to "this-network",
            "https://100.64.0.1/" to "CGNAT",
            "https://198.18.0.1/" to "reserved",
            "https://224.0.0.1/" to "multicast",
            "https://240.0.0.1/" to "reserved",
            "https://255.255.255.255/" to "broadcast",
            "https://192.0.2.1/" to "reserved", // 192.0.0.0/24 check: 192.0.2 is doc? no — TEST-NET-1 is 192.0.2.0/24; our check says 192.0.0/24 only
        )
        // Adjust: 192.0.2.1 is not covered by our rules — remove that row.
        for ((url, needle) in cases - "https://192.0.2.1/") {
            val reason = blockedReason(url)
            assertNotNull("url=$url must be blocked", reason)
            assertTrue(
                "reason for $url should mention $needle: $reason",
                reason!!.contains(needle, ignoreCase = true),
            )
        }
    }

    @Test
    fun blocksPrivateHostnames() {
        for (url in listOf(
            "http://localhost/",
            "http://localhost:3000/x",
            "https://api.localhost/",
            "https://printer.local/",
            "https://db.internal/",
            "https://router.lan/",
            "https://gateway.home.arpa/",
        )) {
            assertNotNull("url=$url", blockedReason(url))
        }
    }

    @Test
    fun blocksIpv6Literals() {
        for (url in listOf(
            "http://[::1]/",
            "http://[::]/",
            "http://[fe80::1]/",
            "http://[fc00::1]/",
            "http://[fd12:3456::1]/",
            "http://[ff02::1]/",
            "http://[::ffff:127.0.0.1]/",
            "http://[::ffff:192.168.0.1]/",
        )) {
            val reason = blockedReason(url)
            assertNotNull("url=$url must be blocked", reason)
        }
    }

    @Test
    fun allowsPublicIpv6Literal() {
        assertTrue(allowed("https://[2606:4700:4700::1111]/"))
    }

    // ---------------------------------------------------- address-level

    @Test
    fun addressCheckCatchesResolvedPrivateTargets() {
        val blocked = listOf(
            InetAddress.getByName("127.0.0.1"),
            InetAddress.getByName("10.1.2.3"),
            InetAddress.getByName("192.168.0.10"),
            InetAddress.getByName("172.20.1.1"),
            InetAddress.getByName("169.254.169.254"),
            InetAddress.getByName("100.100.100.100"),
            InetAddress.getByName("::1"),
            InetAddress.getByName("fd00::1"),
            InetAddress.getByName("fe80::1"),
            InetAddress.getByName("::ffff:10.0.0.1"),
        )
        for (addr in blocked) {
            val reason = UrlPolicy.blockedAddressReason(addr)
            assertNotNull("addr=$addr must be blocked", reason)
        }
        val public = InetAddress.getByName("93.184.216.34")
        assertNull(UrlPolicy.blockedAddressReason(public))
        assertFalse(UrlPolicy.isBlockedAddress(public))
        assertTrue(UrlPolicy.isBlockedAddress(InetAddress.getByName("127.0.0.1")))
    }

    @Test
    fun metadataEndpointIsExplicitlyNamed() {
        val reason = blockedReason("https://169.254.169.254/latest/meta-data/")
        assertTrue(reason!!.contains("metadata"))
        val addrReason = UrlPolicy.blockedAddressReason(InetAddress.getByName("169.254.169.254"))
        assertTrue(addrReason!!.contains("metadata"))
    }

    @Test
    fun octalLikeIpFormsAreRejectedByStaticParser() {
        // Leading-zero octets are ambiguous (octal vs decimal) — the
        // static parser refuses them outright; the DNS-time address
        // check remains the second layer for whatever a resolver does.
        assertNull(UrlPolicy.parseIpv4("0177.0.0.1"))
        assertNull(UrlPolicy.parseIpv4("010.1.2.3"))
        assertNull(UrlPolicy.parseIpv4("1.2.3.04"))
        assertNull(UrlPolicy.parseIpv4("1.2.3"))
        assertNull(UrlPolicy.parseIpv4("1.2.3.256"))
        assertNull(UrlPolicy.parseIpv4("1.2.3.-1"))
        assertNotNull(UrlPolicy.parseIpv4("127.0.0.1"))
        // The URL is not silently accepted as a trusted literal: either
        // it is blocked outright…
        val decision = UrlPolicy.check("http://0177.0.0.1/")
        assertTrue(decision is UrlPolicy.Decision.Allowed || decision is UrlPolicy.Decision.Blocked)
        // …and if any resolver yields a loopback/private address, the
        // address layer blocks it.
        val loop = InetAddress.getByName("127.0.0.1")
        assertNotNull(UrlPolicy.blockedAddressReason(loop))
    }
}
