package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.model.auth.RequestAuth
import com.garfiec.librechat.core.model.auth.SessionCredentials
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Outcome of a token refresh, so a caller can tell a **hard** failure (the session is genuinely gone
 * — route to re-auth) from a **transient** one (network blip, 5xx, a malformed response, or a server
 * session-lookup false-negative) that must NOT log the user out. The refresh implementation retries
 * transient failures — and a first-seen auth rejection, since the backend returns the same `401` for a
 * transiently-missed session as for a truly-expired one — with backoff before settling on
 * [HardExpired]. A [Transient] result leaves the stored tokens intact so a later attempt (or an app
 * relaunch) can still recover.
 */
enum class RefreshResult {
    Refreshed,
    HardExpired,
    Transient,

    /**
     * The server answered `503 AUTH_SESSION_CHECK_UNAVAILABLE`: it couldn't look the session up. Kept
     * like [Transient], but the user is told to try again, not to sign in again.
     */
    CheckUnavailable,
}

@Suppress("TooManyFunctions") // debt: 21 functions
interface TokenManager : AuthGateHolder {
    /** Non-suspend check — returns true when an access token is cached in memory. */
    val isAuthenticated: Boolean
    suspend fun getAccessToken(): String?
    suspend fun setTokens(accessToken: String, refreshToken: String)

    /** Interactive sign-in stages the entire session, including server-issued OpenID markers. */
    suspend fun setSession(session: SessionCredentials) = setTokens(session.accessToken, session.cookies.refreshToken)

    /** One coherent read, keyed to the request's account; null addresses the legacy/bare slot. */
    suspend fun getRequestAuthFor(accountId: String?): RequestAuth = RequestAuth(
        if (accountId == null) getAccessToken() else getAccessTokenFor(accountId),
    )

    suspend fun getStagedRequestAuth(): RequestAuth = RequestAuth(getStagedAccessToken())

    /**
     * Refresh the live active account against the live base URL.
     *
     * [usedAccessToken] is **the bearer the caller's failing request actually sent**. Refreshes of one
     * account are single-flighted, so a cold-start fan-out queues N callers behind one lock, all
     * holding the same stale bearer; passing it lets a waiter notice that the holder of the lock
     * already rotated the token and return [RefreshResult.Refreshed] without POSTing a second time.
     * Null (the default) disables that check and preserves the unconditional-POST behaviour.
     */
    suspend fun refreshAccessToken(usedAccessToken: String? = null): RefreshResult

    /**
     * Full teardown of the active session — keyed tokens, any bare staging keys, and the persisted
     * active-account pointer — bumping the refresh epoch so an in-flight refresh discards its result.
     * The single teardown implementation; [onAccountCleared] is the logout-named alias that delegates
     * here.
     */
    suspend fun clearTokens()

    /**
     * The access token stored in [accountId]'s keyed slot, independent of which account is active.
     * Multi-account callers (the switch barrier) read the bearer for a specific request's account
     * rather than the live active one.
     */
    suspend fun getAccessTokenFor(accountId: String): String?

    /**
     * Whether [accountId]'s keyed slot holds a session the server may still accept: stored, and not
     * past an end date the stored tokens carry. Read-only, so a wrong device clock mislabels an
     * account without signing it out.
     */
    suspend fun hasLiveSession(accountId: String): Boolean = getAccessTokenFor(accountId) != null

    /**
     * The access token currently **staged** under the bare keys by an interactive sign-in
     * ([setTokens]) that has not yet been re-homed by [onAccountResolved] — i.e. the token of an
     * account mid-authentication. Null outside that window. The add-account flow's pending request
     * identity reads its bearer from here.
     */
    suspend fun getStagedAccessToken(): String?

    /**
     * Drop any bare-key staged pair left by an abandoned or crashed sign-in, without touching any
     * account's keyed slot, the mirror, or the refresh epoch. Callers must hold a resolved active
     * account (whose real session is keyed) — when logged out or on a legacy pre-keying install the
     * bare keys ARE the live session and must not be cleared through this.
     */
    suspend fun clearStagedTokens()

    /**
     * Non-destructive switch to an already-keyed account: repoints the active binding, the
     * synchronously-readable mirror, and the cached bearer to [accountId] **without writing or
     * deleting any token slot**. The previously active account's tokens are retained so a switch back
     * needs no re-login. Unlike [onAccountResolved] this does not consume staged tokens — the target
     * must already have keyed tokens.
     */
    suspend fun selectAccount(accountId: String)

    /**
     * The account the store is bound to (its persisted active mirror), or null for the bare slot. Read
     * at cold start to find a binding the roster no longer knows. Defaulted to null so test fakes
     * need not model the binding.
     */
    suspend fun boundAccountId(): String? = null

    /**
     * Delete [accountId]'s keyed tokens (account removal). When [accountId] is the active account this
     * also clears the mirror + cached bearer, like [onAccountCleared]; otherwise the active account is
     * left untouched.
     */
    suspend fun removeAccount(accountId: String)

    /**
     * Refresh [accountId]'s tokens against [baseUrl] (an **absolute** URL, so a server-URL switch that
     * races this call can never send this account's refresh token to a different server). Writes
     * [accountId]'s keyed slot and updates the cached bearer only while [accountId] is still the active
     * account. Distinct from [refreshAccessToken], which refreshes the live active account against the
     * live base URL.
     *
     * [usedAccessToken] carries the same coalescing hint as on [refreshAccessToken].
     */
    suspend fun refreshAccessTokenFor(
        accountId: String,
        baseUrl: String,
        usedAccessToken: String? = null,
    ): RefreshResult

    /**
     * Renew [accountId]'s access token **before** a request goes out, if [currentAccessToken] is at or
     * near its expiry, and return the bearer the caller should use. Returns [currentAccessToken]
     * unchanged when the token is still good, absent, carries no readable deadline, or the renewal
     * did not succeed.
     *
     * Renewal is otherwise driven entirely by failure — a token is refreshed only after a request
     * using it has come back `401`. Access tokens live 15 minutes by default, so every cold start
     * after an idle period pays a full round trip of 401-then-refresh-then-retry on the critical path
     * before anything renders (issue #323). Checking the deadline we already hold turns that into one
     * refresh with no 401 at all.
     *
     * The current bearer is passed **in** rather than re-read: this runs on every request the barrier
     * builds, and the caller has already read the identity triple under its own lock. Re-reading here
     * would both cost a second lock acquisition per request and risk pairing a token with a different
     * account than the caller snapshotted.
     *
     * **Best-effort and non-signalling.** It must never tear down a session or emit session-expired:
     * a failed renewal leaves everything as it was and the request proceeds on the old bearer, so the
     * reactive 401 path — which retries and can distinguish a dead session from a server
     * false-negative — remains the only thing that logs anyone out.
     *
     * Defaulted to returning the token unchanged, so an implementation that is not the token store
     * opts out by saying nothing rather than being forced into a stub.
     */
    suspend fun ensureFreshAccessToken(
        accountId: String?,
        baseUrl: String,
        currentAccessToken: String?,
    ): String? = currentAccessToken

    /**
     * Bind token storage to [accountId] once identity resolves (login, cold-start restore, upgrade).
     * Re-homes the staged (bare-key) authentication tokens into this account's keyed slot and repoints
     * the synchronously-readable mirror, so subsequent cold starts seed the right account's bearer with
     * no blind window. Removes only the bare staging keys — never another account's keyed slot — so a
     * previously-active account's tokens survive for a later switch. Idempotent when the account is
     * unchanged.
     */
    suspend fun onAccountResolved(accountId: String)

    /**
     * Clear the active account's tokens, any bare staging keys, and the persisted mirror on logout.
     * The semantic logout entry point; delegates to [clearTokens] — same teardown, named for the
     * identity-transition call site so implementers get one behaviour, not two that can drift.
     */
    suspend fun onAccountCleared() = clearTokens()

    /**
     * Signal that a session's credentials are irrecoverably invalid (refresh failed / banned), which
     * routes the app to re-auth. [expiredAccountId] scopes the signal to the account whose request
     * failed: it emits only while that account is still the active binding, so a retained-but-inactive
     * account's failed refresh (a straggler request landing after a switch) can't tear down the *live*
     * account's session. The expired account keeps its rows and roster entry — re-auth restores it
     * without data loss. Null = the active/legacy session; always emits.
     */
    fun emitSessionExpired(
        expiredAccountId: String? = null,
        reason: SessionEndReason = SessionEndReason.EXPIRED,
    )

    /**
     * Emits once per ended session. Implementations coalesce: a cold start fans out several requests
     * and every one of them discovers the same dead session independently, and each emission replays
     * the logout navigation.
     */
    val sessionExpiredFlow: SharedFlow<SessionEndReason>

    /**
     * Whether the active session can still renew itself — see [SessionHealth]. Defaulted to always
     * healthy so an implementation that never refreshes (fakes, the SDK) says nothing rather than
     * being forced into a stub; the token store overrides it.
     */
    val sessionHealth: StateFlow<SessionHealth> get() = AlwaysHealthy

    /**
     * End [accountId]'s session at the user's request so they can sign in again: drop its token slot
     * and bump its epoch, keeping the roster entry and every cached row (re-auth restores the account
     * without data loss, exactly as a hard expiry does). Emits nothing — the caller owns the routing
     * and already knows why — and latches the one-shot expiry report, so the requests still in flight
     * on the dropped bearer cannot announce a "session expired" over a sign-out the user chose.
     *
     * [forTwoFactorSetup] is the server's 2FA enrollment 403 ending it: the account is also recorded
     * as [isTwoFactorSetupRequired] (a refresh's enrollment answer records it itself), so a restart
     * before setup is done does not read the empty slot as an expiry.
     *
     * Null is the bare (pre-account-resolution / legacy) slot. Defaulted to a no-op for the same reason
     * as [sessionHealth].
     */
    suspend fun endSessionForReauth(accountId: String?, forTwoFactorSetup: Boolean = false) = Unit

    /**
     * A user-chosen sign-out of [accountId] (null = the bare slot) is starting. Latches the expiry
     * report while that account is the active binding, before the logout POST revokes its server
     * session: a request whose refresh then fails was ended on purpose and must not announce an
     * expiry. Re-armed by whatever comes next: a sign-in ([setSession]), a switch to another account
     * ([selectAccount]) or the sign-out's own teardown. Defaulted to a no-op for the same reason as
     * [sessionHealth].
     */
    suspend fun beginSignOut(accountId: String?) = Unit

    /**
     * Stores [session], which the server minted in place of [accountId]'s session outside a refresh
     * (enabling 2FA rotates it), while that slot still holds [sentRefreshToken]. False when the slot
     * changed meanwhile (signed out, removed, re-authenticated), which keeps the change. Defaulted to
     * false for the same reason as [sessionHealth].
     */
    suspend fun replaceSession(accountId: String, sentRefreshToken: String, session: SessionCredentials): Boolean = false

    /**
     * Runs [block] with [accountId]'s refreshes held back (null = the bare slot), for a request that
     * makes the server rotate that session itself: a refresh racing it would spend the retired token
     * and end the session. A refresh that queued meanwhile then reads what [block] stored. [block]
     * must not refresh that account itself. Defaulted to running [block] for the same reason as
     * [sessionHealth].
     */
    suspend fun <T> withRefreshesHeld(accountId: String?, block: suspend () -> T): T = block()

    /**
     * True when [accountId]'s session was ended because the server now requires it to set up 2FA
     * (v0.8.9-rc1) and it has not signed in since. Persisted with the account's token slot, so it
     * survives a restart and covers an account that was not active when its refresh was refused.
     * Cleared by the next sign-in that resolves to the account, and by removing it. Defaulted to
     * false for the same reason as [sessionHealth].
     */
    suspend fun isTwoFactorSetupRequired(accountId: String): Boolean = false
}
