package com.garfiec.librechat.core.network.client

import io.ktor.http.Url
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The predicate every transport's gateway check routes through — these cases pin what the Ktor
 * clients and the iOS raw-socket transport agree counts as a rejection.
 */
class AccessGatewaySignalTest {

    private companion object {
        val REQUEST = Url("https://chat.example.com/api/config")
        const val ACCESS_LOGIN = "https://team.cloudflareaccess.com/cdn-cgi/access/login/chat.example.com" +
            "?kid=0123abcd&redirect_url=%2Fapi%2Fconfig&meta=eyJhbGci"
        const val AUTHELIA_PORTAL = "https://auth.example.com/?rd=https%3A%2F%2Fchat.example.com%2Fapi%2Fconfig&rm=GET"
    }

    private fun rejection(status: Int, challenge: String? = null, location: String? = null) =
        AccessGatewaySignal.rejection(status, listOfNotNull(challenge), location, REQUEST)

    @Test
    fun `the bare scheme is a challenge`() {
        assertTrue(AccessGatewaySignal.isGatewayChallenge("Cloudflare-Access"))
    }

    /** What the live rig actually sends: the scheme followed by parameters. */
    @Test
    fun `the scheme with parameters is a challenge`() {
        assertTrue(
            AccessGatewaySignal.isGatewayChallenge(
                "Cloudflare-Access resource_metadata=\"https://chat.example.com/.well-known\"",
            ),
        )
    }

    /** The header is a comma-separated list, so matching only a prefix would miss the gateway. */
    @Test
    fun `the scheme is found when it is not the first challenge listed`() {
        assertTrue(AccessGatewaySignal.isGatewayChallenge("Basic realm=\"x\", Cloudflare-Access"))
    }

    @Test
    fun `matching is case-insensitive`() {
        assertTrue(AccessGatewaySignal.isGatewayChallenge("cloudflare-access"))
    }

    /** The header is absent on every successful response, so a null must never read as a rejection. */
    @Test
    fun `an absent header is not a challenge`() {
        assertFalse(AccessGatewaySignal.isGatewayChallenge(null))
        assertFalse(AccessGatewaySignal.isGatewayChallenge(""))
    }

    /**
     * LibreChat's own 401s carry `Bearer` — treating those as a gateway block would send a user with
     * an ordinary expired session to edit headers that are fine.
     */
    @Test
    fun `an unrelated challenge is not a gateway block`() {
        assertFalse(AccessGatewaySignal.isGatewayChallenge("Bearer realm=\"api\""))
        assertFalse(AccessGatewaySignal.isGatewayChallenge("Basic realm=\"proxy\""))
    }

    private fun refusal(status: Int, vararg headers: Pair<String, String>): Boolean {
        val map = headers.toMap()
        return isAccessGatewayRefusal(status) { name -> map.entries.firstOrNull { it.key.equals(name, true) }?.value }
    }

    /** A service-token-only policy refuses a browser navigation with a 403 page and no challenge. */
    @Test
    fun `an Access 403 is a gateway refusal`() {
        assertTrue(refusal(403, "Cf-Access-Aud" to "abc123", "Cf-Access-Domain" to "team.cloudflareaccess.com"))
        assertTrue(refusal(403, "cf-access-domain" to "team.cloudflareaccess.com"))
    }

    @Test
    fun `an Access challenge is a gateway refusal`() {
        assertTrue(refusal(401, "WWW-Authenticate" to "Cloudflare-Access"))
    }

    /** Every response through Cloudflare's CDN carries `cf-ray`, so it says nothing about Access. */
    @Test
    fun `a Cloudflare response without Access headers is not a gateway refusal`() {
        assertFalse(refusal(404, "cf-ray" to "8a1b2c3d4e5f-ORD", "server" to "cloudflare"))
        assertFalse(refusal(500, "CF-RAY" to "8a1b2c3d4e5f-ORD"))
        assertFalse(refusal(401, "WWW-Authenticate" to "Bearer realm=\"api\""))
    }

    @Test
    fun `Access headers on a success are not a gateway refusal`() {
        assertFalse(refusal(200, "cf-access-aud" to "abc123"))
    }

    /** Access names its login page, where the card says the user signs in; the page itself loads the server. */
    @Test
    fun `an Access redirect is signed in at the server and names its login page`() {
        val rejection = rejection(302, challenge = "Cloudflare-Access", location = ACCESS_LOGIN)

        assertEquals(AccessGatewaySignal.Rejection(portalUrl = ACCESS_LOGIN, signInAtServer = true), rejection)
    }

    /** The login URL carries no `rd`, so the forward-auth rule alone would let it through as a download. */
    @Test
    fun `a redirect to the Access login page is a rejection without the challenge`() {
        assertEquals(
            AccessGatewaySignal.Rejection(portalUrl = ACCESS_LOGIN, signInAtServer = true),
            rejection(302, location = ACCESS_LOGIN),
        )
    }

    /** A non-browser request can get a bare challenge: the server itself is then the way in. */
    @Test
    fun `a bare Access challenge is signed in at the server`() {
        assertEquals(
            AccessGatewaySignal.Rejection(portalUrl = null, signInAtServer = true),
            rejection(401, challenge = "Cloudflare-Access"),
        )
        assertEquals(
            AccessGatewaySignal.Rejection(portalUrl = null, signInAtServer = true),
            rejection(403, challenge = "Cloudflare-Access"),
        )
    }

    @Test
    fun `a forward-auth portal is not signed in at the server`() {
        assertEquals(AccessGatewaySignal.Rejection(portalUrl = AUTHELIA_PORTAL), rejection(302, location = AUTHELIA_PORTAL))
        assertEquals(AccessGatewaySignal.Rejection(portalUrl = null), rejection(407))
    }

    /** Presigned downloads redirect to object storage; an `/cdn-cgi/access/` path on the server is Access's own. */
    @Test
    fun `other redirects are not rejections`() {
        assertNull(rejection(302, location = "https://objectstore.example.net/bucket/file.png?X-Amz-Signature=abc"))
        assertNull(rejection(302, location = "https://chat.example.com/cdn-cgi/access/login/chat.example.com"))
        assertNull(rejection(302, location = "/login"))
        assertNull(rejection(200))
    }
}
