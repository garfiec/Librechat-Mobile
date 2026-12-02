package com.garfiec.librechat.feature.auth.screen

/**
 * The identity provider session a gate page sign-in leaves, handed to the server's own sign-in that
 * follows it. A gate in front of a server and the server's SSO often use the same provider; since each
 * web view otherwise starts from an empty jar, the user would sign in to it twice. The page started
 * from an empty jar moments before, so its session is the person now signing in, on that server: the
 * next SSO round-trip on the same server takes it, once, and any other sign-in still starts empty.
 */
internal object GatePageSession {
    private var serverUrl: String? = null
    private var webStore: Any? = null

    /**
     * The page signed in to [serverUrl] and kept its jar: the process-wide one on Android, its own
     * [webStore] (a `WKWebsiteDataStore`) on iOS.
     */
    fun keep(serverUrl: String, webStore: Any? = null) {
        this.serverUrl = serverUrl
        this.webStore = webStore
    }

    /** Whether a sign-in on [serverUrl] takes the kept session. Asked once per sign-in; a miss drops it. */
    fun take(serverUrl: String): Boolean {
        val taken = this.serverUrl == serverUrl
        this.serverUrl = null
        if (!taken) webStore = null
        return taken
    }

    /** The kept iOS store, for the web view of the sign-in that [take] handed the session to. */
    fun takeWebStore(): Any? = webStore.also { webStore = null }
}
