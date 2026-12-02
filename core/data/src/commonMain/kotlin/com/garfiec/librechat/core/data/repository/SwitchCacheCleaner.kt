package com.garfiec.librechat.core.data.repository

/**
 * Clears the caches that cannot be account-partitioned when the active account changes without a
 * logout (switch / add-completion / remove-active): WebView storage and the WebView cookie jar —
 * both process-global, holding the outgoing account's artifact state and its OAuth `refreshToken`
 * cookie. Runs inside the closed switch gate (requests are parked), after the outgoing account is
 * quiesced and before the new identity publishes, so the incoming account never observes them.
 *
 * The Coil image cache is the other non-partitionable cache; it is cleared reactively in the UI
 * layer (which owns the `ImageLoader` singleton) on the same identity transition. File caches under
 * [CACHE_SUBDIRECTORIES] are NOT cleared on switch — same-owner stale content is accepted; they
 * clear on logout as before.
 */
fun interface SwitchCacheCleaner {
    suspend fun clearOnSwitch()

    /**
     * A sign-in resolved to an account other than the active one. Must clear every WebView cookie
     * and web storage (a provider session left there would be reused by the next SSO re-auth); may
     * keep an HTTP client's shared cookie store, which holds what the sign-in response just set.
     */
    suspend fun clearOnIdentityChange() = clearOnSwitch()

    /**
     * [clearOnSwitch], except for a WebView cookie jar holding nothing but what a gate page sign-in
     * for the coming sign-in just set: that page started from an empty jar, and the identity
     * provider session it left is the one the server's own sign-in reuses. Web storage still goes.
     */
    suspend fun clearOnSwitchKeepingCookies() = clearOnSwitch()
}
