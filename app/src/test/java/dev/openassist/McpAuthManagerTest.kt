package dev.openassist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpAuthManagerTest {
    @Test
    fun `request line parsing extracts target and path`() {
        assertEquals(
            "/callback?code=abc&state=xyz",
            parseOAuthCallbackTarget("GET /callback?code=abc&state=xyz HTTP/1.1")
        )
        assertEquals("/callback", oauthCallbackPath("/callback?code=abc&state=xyz"))
        assertEquals("/", parseOAuthCallbackTarget(""))
        assertEquals("/", parseOAuthCallbackTarget("GET"))
        assertEquals("/favicon.ico", oauthCallbackPath("/favicon.ico"))
    }

    @Test
    fun `callback target validation distinguishes callback path`() {
        val valid = parseOAuthCallbackTarget("GET /callback?code=abc HTTP/1.1")
        val invalid = parseOAuthCallbackTarget("GET /other?code=abc HTTP/1.1")

        assertEquals("/callback", oauthCallbackPath(valid))
        assertFalse(oauthCallbackPath(invalid) == "/callback")
    }

    @Test
    fun `callback html reflects code error and waiting states`() {
        assertTrue(oauthCallbackHtml("/callback?code=abc").contains("Authorization complete"))
        assertTrue(oauthCallbackHtml("/callback?error=access_denied").contains("Authorization failed"))
        assertTrue(oauthCallbackHtml("/callback?state=xyz").contains("Waiting for authorization"))
    }
}
