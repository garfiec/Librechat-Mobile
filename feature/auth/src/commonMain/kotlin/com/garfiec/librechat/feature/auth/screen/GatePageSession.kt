package com.garfiec.librechat.feature.auth.screen

/**
 * The identity provider session a gate page sign-in leaves, handed to the server's own sign-in that
 * follows it. A gate in front of a server and the server's SSO often use the same provider; since each
 * web view otherwise starts from an empty jar, the user would sign in to it twice. The page started
 * from an empty jar moments before, so its session is the person now signing in, on that server.
 *
 * It lives only as long as that sign-in: the next SSO round-trip on the same server takes it, and
 * whatever else ends the sign-in drops it, clearing what it holds: another server's SSO ([take]), the
 * sign-in screen going away without an SSO (a password sign-in, backing out, an abandoned add), a
 * failed reconnect or another address on the server screen ([drop]).
 */
internal object GatePageSession {
    private class Kept(val serverUrl: String, val webStore: Any?, val clear: () -> Unit)

    private var kept: Kept? = null
    private var handedStore: Any? = null

    /**
     * The page signed in to [serverUrl] and kept its jar: the process-wide one on Android, which
     * [clear] empties, or its own [webStore] (a `WKWebsiteDataStore`) on iOS, which dies unreferenced.
     */
    fun keep(serverUrl: String, webStore: Any? = null, clear: () -> Unit = {}) {
        kept = Kept(serverUrl, webStore, clear)
    }

    /** Whether a session is kept for [serverUrl], without taking it. */
    fun isKeptFor(serverUrl: String): Boolean = kept?.serverUrl == serverUrl

    /** Whether a sign-in on [serverUrl] takes the kept session. Asked once per sign-in; a miss drops it. */
    fun take(serverUrl: String): Boolean {
        val session = kept?.takeIf { it.serverUrl == serverUrl }
        if (session == null) drop() else kept = null
        handedStore = session?.webStore
        return session != null
    }

    /** The kept iOS store, for the web view of the sign-in that [take] handed the session to. */
    fun takeWebStore(): Any? = handedStore.also { handedStore = null }

    /** The sign-in it was kept for ended without taking it: clear it. A no-op once taken. */
    fun drop() {
        val session = kept ?: return
        kept = null
        session.clear()
    }
}
