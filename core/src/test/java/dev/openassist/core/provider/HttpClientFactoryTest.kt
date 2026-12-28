package dev.openassist.core.provider

import dev.openassist.core.model.ProviderConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HttpClientFactoryTest {
    @Test
    fun `rejects plain http unless insecure connections are enabled`() {
        val config = ProviderConfig(baseUrl = "http://api.example.com/v1")
        try {
            HttpClientFactory.build(config)
            fail("Expected plain HTTP to be rejected")
        } catch (e: ProviderException) {
            assertTrue(e.kind == ErrorKind.INSECURE)
            assertTrue(e.message.contains("Plain HTTP is disabled"))
        }

        try {
            HttpClientFactory.buildForUrl("HTTP://API.EXAMPLE.COM/v1", allowInsecureTls = false)
            fail("Expected uppercase plain HTTP to be rejected")
        } catch (e: ProviderException) {
            assertTrue(e.kind == ErrorKind.INSECURE)
        }

        HttpClientFactory.buildForUrl("https://api.example.com/v1", allowInsecureTls = false)
    }

    @Test
    fun `permits cleartext only for the host the user opted into`() {
        val host = "cleartext-optin-${System.nanoTime()}.example"
        HttpClientFactory.buildForUrl("  http://${host.uppercase()}:8080/v1  ", allowInsecureTls = true)

        assertTrue(CleartextHosts.isAllowed(host))
        assertTrue(CleartextHosts.isAllowed(host.uppercase()))
        assertFalse(CleartextHosts.isAllowed("other-$host"))
        assertFalse(CleartextHosts.isAllowed(""))
        assertFalse(CleartextHosts.isAllowed("not a host"))
    }

    @Test
    fun `malformed cleartext url does not register an allowlisted host`() {
        HttpClientFactory.buildForUrl("http://", allowInsecureTls = true)
        HttpClientFactory.buildForUrl("http://bad host:99999", allowInsecureTls = true)
        assertFalse(CleartextHosts.isAllowed("bad host"))
    }

    @Test
    fun `only insecure clients trust all hostnames and certificates`() {
        val secure = HttpClientFactory.buildForUrl("https://secure.example/v1", allowInsecureTls = false)
        val insecure = HttpClientFactory.buildForUrl("https://local.example/v1", allowInsecureTls = true)

        assertTrue(insecure.hostnameVerifier.verify("anything.example", null))
        assertNotSame(secure.sslSocketFactory, insecure.sslSocketFactory)
        assertNotSame(secure.hostnameVerifier, insecure.hostnameVerifier)
    }

    @Test
    fun `clients never follow redirects`() {
        listOf(false, true).forEach { insecure ->
            val url = if (insecure) "http://redirect.example/v1" else "https://redirect.example/v1"
            val client = HttpClientFactory.buildForUrl(url, allowInsecureTls = insecure)
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
        }
    }
}
