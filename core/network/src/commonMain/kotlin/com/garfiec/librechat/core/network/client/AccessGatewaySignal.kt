package com.garfiec.librechat.core.network.client

import io.ktor.http.Url

/**
 * The single definition of "an access gateway answered this, not the server" (issue #287).
 *
 * Must stay the only copy: the Ktor plugin and the iOS raw-socket SSE transport share nothing else,
 * and a second copy would let one platform drift and go quietly undetected.
 */
internal object AccessGatewaySignal {

    /** The `WWW-Authenticate` scheme Cloudflare Access answers a rejected request with. */
    const val SCHEME = "Cloudflare-Access"

    /** Where Cloudflare Access sends a browser to sign in, on its team domain. */
    private const val ACCESS_LOGIN_PATH = "/cdn-cgi/access/login"

    private const val PROXY_AUTH_REQUIRED = 407
    private const val UNAUTHORIZED = 401
    private val PORTAL_REDIRECTS = setOf(302, 303, 307)

    /**
     * Whether a `WWW-Authenticate` value is a gateway challenge. Substring, not equality: the header
     * is a comma-separated list and the scheme may carry parameters.
     */
    fun isGatewayChallenge(wwwAuthenticate: String?): Boolean =
        wwwAuthenticate?.contains(SCHEME, ignoreCase = true) == true

    /**
     * Whether a response is a gateway turning the request away, and how to get past it. Both
     * transports call this once per response with every `WWW-Authenticate` line. Never reads the body.
     *
     * - **Cloudflare Access**: its challenge, or a redirect to its login page on another authority
     *   (`https://<team>.cloudflareaccess.com/cdn-cgi/access/login/<host>?…`, which carries no `rd`).
     *   Signed in by loading the server itself ([Rejection.signInAtServer]).
     * - **A forward-auth gate**: see [forwardAuthRejection].
     */
    fun rejection(status: Int, wwwAuthenticate: List<String>?, location: String?, requestUrl: Url): Rejection? {
        val accessLogin = offAuthority(location, requestUrl)?.takeIf { it.url.encodedPath.startsWith(ACCESS_LOGIN_PATH) }
        if (wwwAuthenticate?.any(::isGatewayChallenge) == true ||
            (status in PORTAL_REDIRECTS && accessLogin != null)
        ) {
            return Rejection(portalUrl = accessLogin?.raw, signInAtServer = true)
        }
        return forwardAuthRejection(status, location, requestUrl)
    }

    /**
     * A forward-auth gate (Authelia, oauth2-proxy) and its sign-in page (null when it named none, as
     * with a 407).
     *
     * - **407**: LibreChat never sends it; Authelia answers an expired or revoked bearer with it.
     * - **401 with an absolute `Location` on another authority**: LibreChat's 401s carry no `Location`;
     *   a forward-auth gate answers a non-browser request this way.
     * - **302/303/307 to another authority with an `rd` return address**: the browser-shaped answer. The
     *   `rd` requirement is what keeps a presigned download redirect to object storage out.
     */
    private fun forwardAuthRejection(status: Int, location: String?, requestUrl: Url): Rejection? {
        if (status == PROXY_AUTH_REQUIRED) return Rejection(portalUrl = null)
        if (status != UNAUTHORIZED && status !in PORTAL_REDIRECTS) return null
        val portal = offAuthority(location, requestUrl) ?: return null
        if (status != UNAUTHORIZED && portal.url.parameters["rd"] == null) return null
        return Rejection(portalUrl = portal.raw)
    }

    /** [location] when it is an absolute URL on another scheme, host or port than [requestUrl]. */
    private fun offAuthority(location: String?, requestUrl: Url): Target? {
        val target = location?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        // A relative or protocol-relative Location parses against nothing; only an absolute URL names
        // another authority with certainty.
        if (!target.startsWith("http://", ignoreCase = true) && !target.startsWith("https://", ignoreCase = true)) {
            return null
        }
        val url = runCatching { Url(target) }.getOrNull() ?: return null
        val sameAuthority = url.host.equals(requestUrl.host, ignoreCase = true) &&
            url.port == requestUrl.port &&
            url.protocol.name.equals(requestUrl.protocol.name, ignoreCase = true)
        return if (sameAuthority) null else Target(target, url)
    }

    private class Target(val raw: String, val url: Url)

    /**
     * @property portalUrl the gate's sign-in page, when the response named one.
     * @property signInAtServer the gate is Cloudflare Access: see [AccessGatewayException.signInAtServer].
     */
    data class Rejection(val portalUrl: String?, val signInAtServer: Boolean = false)
}

/**
 * Whether a response is Cloudflare Access refusing the request: its challenge, or a 401/403 carrying
 * Access's own `Cf-Access-Aud`/`Cf-Access-Domain` headers (the token-only policy's answer to a browser
 * navigation). [header] must look names up case-insensitively. Never keys on `cf-ray`, which every
 * response through Cloudflare's CDN carries.
 */
fun isAccessGatewayRefusal(status: Int, header: (String) -> String?): Boolean =
    AccessGatewaySignal.isGatewayChallenge(header("WWW-Authenticate")) ||
        (status == 401 || status == 403) && (header("cf-access-aud") != null || header("cf-access-domain") != null)

/**
 * Marker for an engine-level exception that stands for a 407 the engine refused to hand back as a
 * response (OkHttp throws on a 407 when no proxy is in use). Matched on the cause chain.
 */
interface GateChallengeSignal
