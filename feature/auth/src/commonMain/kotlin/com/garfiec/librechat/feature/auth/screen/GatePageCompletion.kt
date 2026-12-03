package com.garfiec.librechat.feature.auth.screen

/**
 * Decides when the gate page sign-in is over: at the first main-frame navigation back to the
 * server's scheme, host and port after the page has been somewhere else. Both web views feed it every
 * main-frame navigation, and stop the one it ends on before it loads.
 *
 * - **Not before the page has left the server.** Cloudflare Access is signed in to by loading the
 *   server address it refused, which Access redirects to its login page; ending on that first
 *   navigation would end the sign-in before it started.
 * - **`/cdn-cgi/access/` on the server is Access's, not the server's.** `/cdn-cgi/access/authorized`
 *   is the response that sets `CF_Authorization` on the server's host before redirecting to the page
 *   asked for: stopping it ends the sign-in with no cookie. It loads, and the navigation after it ends
 *   the sign-in.
 */
internal class GatePageCompletion(serverUrl: String) {

    private val server = Address.of(serverUrl)
    private var leftServer = false

    /** Whether the main-frame navigation to [url] ends the sign-in. */
    fun endsSignIn(url: String): Boolean {
        val target = Address.of(url) ?: return false
        val onServer = server != null && target.sameAuthority(server)
        if (!onServer || target.path.startsWith(ACCESS_PATH)) {
            leftServer = true
            return false
        }
        return leftServer
    }

    private data class Address(val scheme: String, val host: String, val port: Int, val path: String) {

        fun sameAuthority(other: Address): Boolean =
            scheme == other.scheme && host.equals(other.host, ignoreCase = true) && port == other.port

        companion object {
            /** An http(s) URL's parts, or null for anything else (`about:blank`, `data:`, a custom scheme). */
            fun of(url: String): Address? {
                val scheme = url.substringBefore("://", "").lowercase()
                val defaultPort = when (scheme) {
                    "http" -> HTTP_PORT
                    "https" -> HTTPS_PORT
                    else -> return null
                }
                val rest = url.substringAfter("://")
                val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) rest.length else it }
                val authority = rest.substring(0, end).substringAfterLast('@')
                val host = if (authority.startsWith('[')) authority.substringBefore(']') + "]" else authority.substringBefore(':')
                val portText = authority.removePrefix(host).removePrefix(":")
                val port = if (portText.isEmpty()) defaultPort else portText.toIntOrNull() ?: return null
                if (host.isEmpty()) return null
                val path = rest.substring(end).substringBefore('?').substringBefore('#').ifEmpty { "/" }
                return Address(scheme, host, port, path)
            }
        }
    }

    private companion object {
        const val ACCESS_PATH = "/cdn-cgi/access/"
        const val HTTP_PORT = 80
        const val HTTPS_PORT = 443
    }
}
