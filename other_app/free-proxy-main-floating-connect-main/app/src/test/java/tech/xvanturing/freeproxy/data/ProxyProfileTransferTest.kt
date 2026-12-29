package tech.xvanturing.freeproxy.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.xvanturing.freeproxy.data.model.DnsMode
import tech.xvanturing.freeproxy.data.model.ProxyProfile
import tech.xvanturing.freeproxy.data.model.ProxyProfileTransfer
import tech.xvanturing.freeproxy.data.model.ProxyType

class ProxyProfileTransferTest {

    @Test
    fun roundTripsJsonBundlePreservingAllFields() {
        val original = listOf(
            ProxyProfile(
                id = "p-1",
                name = "US Residential",
                type = ProxyType.SOCKS5,
                host = "198.51.100.10",
                port = 1080,
                username = "alice",
                password = "s3cr3t:pass",
                dnsMode = DnsMode.DIRECT,
            ),
            ProxyProfile(
                id = "p-2",
                name = "DE HTTP",
                type = ProxyType.HTTP,
                host = "proxy.example.org",
                port = 8080,
                username = "",
                password = "",
                dnsMode = DnsMode.PROXY,
            ),
        )

        val exportedJson = ProxyProfileTransfer.exportToJson(original)
        val imported = ProxyProfileTransfer.parseImport(exportedJson)

        assertEquals(2, imported.size)
        assertEquals("US Residential", imported[0].name)
        assertEquals(ProxyType.SOCKS5, imported[0].type)
        assertEquals("198.51.100.10", imported[0].host)
        assertEquals(1080, imported[0].port)
        assertEquals("alice", imported[0].username)
        assertEquals("s3cr3t:pass", imported[0].password)
        assertEquals(DnsMode.DIRECT, imported[0].dnsMode)

        assertEquals("DE HTTP", imported[1].name)
        assertEquals(ProxyType.HTTP, imported[1].type)
        assertEquals("proxy.example.org", imported[1].host)
        assertEquals(8080, imported[1].port)
    }

    @Test
    fun roundTripsUriExportAndParsesMixedLineFormats() {
        val seed = listOf(
            ProxyProfile(
                id = "1",
                name = "Fast JP",
                type = ProxyType.SOCKS5,
                host = "203.0.113.5",
                port = 9050,
                username = "u1",
                password = "p@ss",
            ),
        )
        val uriText = ProxyProfileTransfer.exportToUriLines(seed)
        assertTrue(uriText.startsWith("socks5://"))

        val mixedInput = """
            # Comment line should be ignored
            $uriText
            http://198.51.100.20:3128#Office%20HTTP
            192.0.2.50:1080:bob:my:pass
            carol:pw123@192.0.2.51:8888
            http|192.0.2.52|8080|dan|secret|Pipe Proxy
            invalid_line_without_port
            192.0.2.99:99999
        """.trimIndent()

        val parsed = ProxyProfileTransfer.parseImport(mixedInput, defaultType = ProxyType.SOCKS5)
        assertEquals(5, parsed.size)

        assertEquals("Fast JP", parsed[0].name)
        assertEquals("p@ss", parsed[0].password)

        assertEquals("Office HTTP", parsed[1].name)
        assertEquals(ProxyType.HTTP, parsed[1].type)
        assertEquals(3128, parsed[1].port)

        assertEquals("192.0.2.50", parsed[2].host)
        assertEquals("bob", parsed[2].username)
        assertEquals("my:pass", parsed[2].password)

        assertEquals("192.0.2.51", parsed[3].host)
        assertEquals("carol", parsed[3].username)
        assertEquals("pw123", parsed[3].password)

        assertEquals("Pipe Proxy", parsed[4].name)
        assertEquals(ProxyType.HTTP, parsed[4].type)
        assertEquals("dan", parsed[4].username)
        assertEquals("secret", parsed[4].password)
    }

    @Test
    fun mergesProfilesSkippingDuplicatesAndAvoidingIdCollisions() {
        val existing = listOf(
            ProxyProfile(
                id = "same-id",
                name = "Existing",
                type = ProxyType.SOCKS5,
                host = "198.51.100.1",
                port = 1080,
                username = "u",
                password = "p",
            ),
        )
        val incoming = listOf(
            // Exact duplicate (case-insensitive host)
            ProxyProfile(
                id = "other-id",
                name = "Dup",
                type = ProxyType.SOCKS5,
                host = "198.51.100.1",
                port = 1080,
                username = "u",
                password = "p",
            ),
            // New profile with colliding ID -> should be assigned a new unique ID
            ProxyProfile(
                id = "same-id",
                name = "Fresh",
                type = ProxyType.HTTP,
                host = "198.51.100.2",
                port = 8080,
            ),
        )

        var counter = 0
        val (merged, result) = ProxyProfileTransfer.mergeProfiles(existing, incoming) {
            "gen-${++counter}"
        }

        assertEquals(1, result.addedCount)
        assertEquals(1, result.skippedDuplicates)
        assertEquals(2, merged.size)
        assertEquals("same-id", merged[0].id)
        assertEquals("gen-1", merged[1].id)
        assertEquals("Fresh", merged[1].name)
    }
}
