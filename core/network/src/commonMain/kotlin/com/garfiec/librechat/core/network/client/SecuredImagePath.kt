package com.garfiec.librechat.core.network.client

import io.ktor.http.URLBuilder

/** The single path segment LibreChat mounts its local image store under, directly off the base path. */
private const val IMAGES_SEGMENT = "images"

/**
 * True when [url] addresses the server's **local image mount** — `${basePath}/images/…`.
 *
 * Two plugins must agree on this, which is why it is shared rather than inlined twice:
 *
 * - [AuthInterceptorPlugin] keeps these out of the 401 refresh/session-expiry leg. Since upstream
 *   0.8.8-rc2 the mount is guarded by a middleware secured by *default* (`secureImageLinks !== false`)
 *   that authenticates on the cookie; before 0.8.10-rc1 it had no `Authorization` branch, so a 401
 *   there is no verdict on the session, and reading it as one would log the user out of a live one.
 * - [ImageCookiePlugin] uses it as the attach gate, so the refresh-token cookie goes to this mount and
 *   nowhere else.
 *
 * Deliberately **not** an entry in `AUTH_SKIP_PATHS`: that set means "takes no bearer *and* its 401 is
 * the endpoint's own verdict", it also suppresses [SwitchBarrierPlugin]'s proactive renewal, and its
 * matcher is a whole-path-suffix match for `auth/login`-shaped strings rather than a prefix.
 *
 * Matched against [baseUrl]'s **deployment root** ([deploymentRootSegments], so a pasted web-UI
 * page path is not mistaken for one), not as a bare `/images/` prefix: upstream mounts the
 * store at `${basePath}/images`, so a deployment served under `https://host/librechat` answers images
 * at `https://host/librechat/images/…` and a naive prefix match would miss every one of them. The
 * mirror case matters just as much — `https://host/images/…` on a base-path deployment is *not* the
 * mount, and must not be handed a credential. An unresolvable base URL falls back to an empty base
 * path (the overwhelmingly common host-root deployment); that fallback is inert for the cookie, which
 * is additionally gated on [isSameServerAuthority] and so fails closed on an unknown base URL anyway.
 */
internal fun isSecuredImagePath(url: URLBuilder, baseUrl: String?): Boolean {
    val requestSegments = url.encodedPathSegments.filter { it.isNotEmpty() }
    val baseSegments = deploymentRootSegments(baseUrl)
    if (requestSegments.size <= baseSegments.size) return false
    if (baseSegments.indices.any { requestSegments[it] != baseSegments[it] }) return false
    return requestSegments[baseSegments.size] == IMAGES_SEGMENT
}
