package com.garfiec.librechat.core.data.datastore

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.extensions.trimTrailingSlash
import com.garfiec.librechat.core.common.identity.cleanServerUrl
import com.garfiec.librechat.core.common.result.AccessGatewayException
import com.garfiec.librechat.core.logging.Diag
import com.garfiec.librechat.core.logging.LogOrigin
import com.garfiec.librechat.core.model.auth.AuthCookies
import com.garfiec.librechat.core.model.auth.RequestAuth
import com.garfiec.librechat.core.model.auth.SessionCredentials
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.response.RefreshResponse
import com.garfiec.librechat.core.network.client.AuthGate
import com.garfiec.librechat.core.network.client.CookieHelper
import com.garfiec.librechat.core.network.client.PinnedServerBaseUrlKey
import com.garfiec.librechat.core.network.client.RefreshCookieCredentials
import com.garfiec.librechat.core.network.client.RefreshResult
import com.garfiec.librechat.core.network.client.SessionEndReason
import com.garfiec.librechat.core.network.client.SessionHealth
import com.garfiec.librechat.core.network.client.TokenManager
import com.garfiec.librechat.core.network.client.attachAuthCookies
import com.garfiec.librechat.core.network.client.expiresAtEpochMillisOrNull
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.Clock

/**
 * Account-keyed secure token store. Tokens are namespaced by account
 * (`acct:<accountId>:access_token`) and **several accounts' tokens are retained at rest at once** —
 * the foundation for switching accounts without re-login (multi-account, issue #179). A switch
 * ([selectAccount]) repoints the active binding to another already-keyed account without touching any
 * token slot; account removal ([removeAccount]) drops exactly one account's slot; and logout
 * ([onAccountCleared]) drops only the active account's slot.
 *
 * The active account is mirrored into the same synchronously-readable secure storage (key
 * [KEY_ACTIVE_ACCOUNT]) rather than the async account registry, so the bearer for the right account is
 * available without an async account lookup — the first-frame `isAuthenticated` check and the first
 * authed request never read a blind bearer at cold start. The mirror is loaded by [warmTokenCache] on
 * the IO dispatcher at startup, with [ensureTokenLoaded] as the synchronous fallback for whoever gets
 * there first. When no account is resolved (fresh install, logged out, or a legacy pre-keying upgrade)
 * the keys fall back to their bare form, which is also how tokens from an older build are read until
 * [onAccountResolved] re-homes them.
 *
 * **Authentication staging.** An interactive sign-in ([setTokens] from login/OAuth/2FA) always writes
 * the freshly-issued pair to the **bare** keys and drops the active binding, even when another account
 * is active. [onAccountResolved] then re-homes that staged pair into the resolved account's keyed
 * slot. This makes it structurally impossible for a re-login (e.g. a soft-expiry re-auth as a
 * different user) to overwrite the currently-active account's keyed tokens or leave its slot holding
 * another account's credentials. Steady-state token rotation does **not** go through [setTokens] —
 * refresh writes the keyed slot directly.
 *
 * **Locking.** [stateMutex] guards the in-memory identity/cache and short storage reads/writes of it;
 * it is held only for brief critical sections and **never across the refresh network POST**, so a
 * switch or logout never stalls behind a slow refresh. A per-account [flightMutex] serializes
 * refreshes of the *same* account across their POST (single-flight, so a second 401 reads the rotated
 * token instead of re-POSTing a spent one). [tokenEpochs] holds a per-slot epoch bumped by every
 * operation that invalidates THAT slot's token truth (logout, clear, removal, a new authentication,
 * an identity re-home); a refresh captures its slot's epoch before its POST and discards its result
 * if it changed, so a refresh that races a teardown can never resurrect the cleared session even
 * though the POST holds no lock — while another account's changes leave it valid.
 */
@Suppress("TooManyFunctions", "LargeClass") // debt: 51 functions; over 600 lines since the v0.8.9 enrollment arm
abstract class CommonTokenDataStore(
    private val refreshClient: Lazy<HttpClient>,
    private val ioDispatcher: CoroutineDispatcher,
) : TokenManager, RefreshCookieCredentials {

    /** The active slot's bearer and OpenID markers, one value so a reader never pairs two generations. */
    @Volatile
    private var cachedAuth = RequestAuth(null)

    /**
     * The account whose tokens are currently active, or `null` when logged out or on a legacy install
     * whose tokens still live under the bare keys. Seeded from [KEY_ACTIVE_ACCOUNT] by
     * [warmTokenCache]. All key selection reads this, so the hot-path bearer read stays keyed without
     * an async account lookup.
     */
    @Volatile
    private var activeAccountKey: String? = null

    /**
     * `@Volatile`: [warmTokenCache] loads on the IO dispatcher while [ensureTokenLoaded] can read from
     * any thread. Set *after* the two fields it guards, so a reader that observes `true` also observes
     * their values.
     */
    @Volatile
    private var tokenInitialized = false

    private fun loadCacheFromStorage() {
        activeAccountKey = readValue(KEY_ACTIVE_ACCOUNT)
        cachedAuth = storedAuth(activeAccountKey)
        tokenInitialized = true
    }

    /**
     * Load the active account + its cached access token from platform storage, off the main thread.
     * Idempotent, and driven by an eager `TokenCacheWarmer` single at `startKoin`.
     *
     * **This must be what performs the load — never something that waits for another caller to do it.**
     * A logged-out cold start touches no other entry point on this class (`AccountRegistry` takes its
     * `activeEntry == null` branch and never calls [selectAccount]), so a warm that only awaited
     * someone else's seed would never complete.
     *
     * Takes [stateMutex] so the seed can never interleave with a mutation: the load either completes
     * before one starts or begins after it has finished, and then reads back exactly what the mutation
     * just wrote through to storage. Without that, a warm landing mid-[setTokens] could revert a
     * completed login to whatever was on disk. This is the **only** writer of the cache fields outside
     * a mutation.
     */
    suspend fun warmTokenCache() = withContext(ioDispatcher) {
        stateMutex.withLock { if (!tokenInitialized) loadCacheFromStorage() }
    }

    /**
     * Synchronous fallback for the two non-suspend readers ([isAuthenticated], and [getAccessToken]'s
     * lock-free hot path), for the window before [warmTokenCache] has landed.
     *
     * **It reads through and publishes nothing.** Populating the cache fields from here would be an
     * unlocked read-read-write-write over the same two fields a mutator writes under [stateMutex]: a
     * caller that read before [setTokens] wrote and assigned after would replace the fresh bearer with
     * the pre-login disk value *and* pin it by marking the cache initialized — every later request on a
     * stale bearer until process death. Reading through costs a repeated decrypt instead.
     */
    private fun ensureTokenLoaded(): String? {
        if (tokenInitialized) return cachedAuth.bearer.nonBlankOrNull()
        return sessions.readAccess(readValue(KEY_ACTIVE_ACCOUNT)).nonBlankOrNull()
    }

    private fun String?.nonBlankOrNull(): String? = this?.takeUnless { it.isBlank() }

    private fun storedAuth(account: String?): RequestAuth =
        sessions.readSession(account)?.let { RequestAuth(it.accessToken, it.cookies.openId) } ?: RequestAuth(sessions.readAccess(account))

    private val sessions = SecureSessionRecords(::readValue, ::writeValues, ::removeValue)

    /** Guards the in-memory identity/cache + short storage reads/writes of it. Never held across a POST. */
    private val stateMutex = Mutex()

    /** Guards [flights] while a per-account single-flight lock is looked up / created. */
    private val flightMutex = Mutex()

    /** Per-account refresh single-flight locks, held across the refresh POST. Keyed by account (bare = ""). */
    private val flights = mutableMapOf<String, Mutex>()

    /**
     * Per-slot token epochs, keyed like [flights] (bare = [BARE_FLIGHT_KEY]). A slot's epoch is bumped
     * whenever ITS token truth changes (teardown, removal, an authentication's staging, an identity
     * re-home, an invalidate). A refresh captures its own slot's epoch before the POST and discards its
     * result if it changed, so a refresh racing a teardown can't resurrect a cleared session — while
     * another slot's changes (e.g. an add-account login staging B mid-flight of A's refresh, whose
     * server has already rotated A's refresh token) leave it untouched. A global epoch here would
     * discard A's rotated pair and strand A's slot on the spent pre-rotation token. A plain
     * [selectAccount] switch bumps nothing — an in-flight refresh of the outgoing account stays valid
     * because that account's tokens are retained. Guarded by [stateMutex].
     */
    private val tokenEpochs = mutableMapOf<String, Int>()

    private fun epochOf(account: String?): Int = tokenEpochs[account ?: BARE_FLIGHT_KEY] ?: 0

    private fun bumpEpoch(account: String?) {
        val key = account ?: BARE_FLIGHT_KEY
        tokenEpochs[key] = (tokenEpochs[key] ?: 0) + 1
    }

    private val _sessionExpired = MutableSharedFlow<SessionEndReason>(extraBufferCapacity = 1)
    override val sessionExpiredFlow: SharedFlow<SessionEndReason> = _sessionExpired.asSharedFlow()

    /**
     * See [SessionHealth]. Written from [recordIntermediaryBlock] (under the flight lock) and cleared
     * wherever a slot's stand-down marker is cleared, plus on a hard expiry. A plain state flow, not
     * guarded by either lock: a lost update costs a banner that lingers until the next refresh
     * outcome, never a wrong teardown.
     */
    private val _sessionHealth = MutableStateFlow<SessionHealth>(SessionHealth.Healthy)
    override val sessionHealth: StateFlow<SessionHealth> = _sessionHealth.asStateFlow()

    private val authGates = AuthGateState()
    override val authGate: StateFlow<AuthGate?> = authGates.gate

    @Volatile
    private var sessionExpiryReported = false

    /** One-entry cache for [memoizedExpiryOf], so the per-request decode is a string comparison. */
    @Volatile
    private var expiryMemo: ExpiryMemo? = null

    /**
     * When each slot may next attempt a proactive renewal ([Long.MAX_VALUE] = never again), keyed like
     * [flights] (bare = [BARE_FLIGHT_KEY]). Reactive 401 renewal is never suppressed.
     *
     * Per slot rather than process-wide: both conditions that suppress it — a refresh endpoint that
     * cannot answer, and a deployment issuing tokens already inside the skew window — are properties
     * of one server, and one account's bad deployment must not silently turn the feature off for
     * another account on a healthy one. Immutable map behind a single [Volatile] so the per-request
     * read stays lock-free.
     */
    @Volatile
    private var proactiveSuppressedUntil: Map<String, Long> = emptyMap()

    /**
     * Why the slot should not POST again yet, per slot, with the deadline after which it may.
     * Written and read **under the slot's flight lock** — see [recordProactiveOutcome] for why
     * [proactiveSuppressedUntil] cannot serve this purpose.
     *
     * Two modes, because the two stand-downs have different scopes and one map is easier to reason
     * about than two:
     *
     * - **[RejectedRefresh.refreshToken] set** — a proactive renewal had *that token* rejected.
     *   Keyed on the token's own bytes, not the slot alone: once the slot rotates, the record
     *   describes a token nobody will send again and stops matching by itself, so a fresh token is
     *   never suppressed by an older one's failure. Proactive callers only.
     * - **[RejectedRefresh.refreshToken] null** — the endpoint itself is blocked by something that is
     *   not LibreChat, so *no* token will get through and every caller stands down, reactive
     *   included. This one has to be slot-wide: the bytes are irrelevant when a bouncer is answering
     *   before the server sees the request.
     */
    @Volatile
    private var rejectedRefreshes: Map<String, RejectedRefresh> = emptyMap()

    /** A null [refreshToken] means the whole slot stands down, not just this credential. */
    private class RejectedRefresh(val refreshToken: String?, val retryAfterEpochMillis: Long)

    /**
     * The wall clock every cooldown deadline and the bearer's `exp` are judged against. Open so a
     * test can move it past a cooldown, which is the only way to show a stand-down *lapses* rather
     * than merely holds; production reads the system clock.
     */
    protected open fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()

    // Platform implementations provide a plain synchronously-readable key/value secure store.
    protected abstract fun readValue(key: String): String?
    protected abstract fun writeValue(key: String, value: String)

    /** Persist several keys in one commit, so an access+refresh pair is written all-or-nothing. */
    protected abstract fun writeValues(values: Map<String, String>)
    protected abstract fun removeValue(key: String)
    protected abstract fun onKeystoreCorruption()

    // --- TokenManager ---

    override val isAuthenticated: Boolean
        get() = ensureTokenLoaded() != null

    override suspend fun getAccessToken(): String? = ensureTokenLoaded()

    override suspend fun setTokens(accessToken: String, refreshToken: String) =
        setSession(SessionCredentials(accessToken, AuthCookies(refreshToken)))

    override suspend fun setSession(session: SessionCredentials) = stateMutex.withLock {
        val accessToken = session.accessToken
        // Authentication path only (login / OAuth / 2FA). Stage the freshly-issued pair under the bare
        // keys and drop the active binding, so a re-login while another account is active never writes
        // into that account's keyed slot. onAccountResolved re-homes the staged pair once identity is
        // known. Steady-state rotation does NOT come here — refresh writes the keyed slot directly.
        // Only the bare (staging) slot's truth changes; keyed slots (and their in-flight refreshes,
        // which write their own slot) stay valid.
        bumpEpoch(null)
        // A fresh sign-in is new truth for the bare slot: any stand-down recorded against the pair
        // being replaced must not outlive it. (Teardown clears too, but it runs under [stateMutex]
        // while a flight can still be recording, so this is the write that can't be lost.)
        clearRejectedRefresh(slotKey(null))
        clearProactiveSuppression(slotKey(null))
        resetSessionExpiryLatch()
        // Drop the persisted mirror BEFORE staging, so a crash in the staging window (before
        // onAccountResolved re-homes) can never cold-start back into the previously-active account —
        // the mirror must never outlive the in-memory identity. A crash after this remove but before
        // the stage write just cold-starts logged-out (safe), never as the wrong account.
        removeValue(KEY_ACTIVE_ACCOUNT)
        // One commit so a crash never persists a new access token with a stale/absent refresh token.
        sessions.writeSession(null, session)
        cachedAuth = RequestAuth(accessToken, session.cookies.openId)
        activeAccountKey = null
    }

    override suspend fun onAccountResolved(accountId: String) = stateMutex.withLock {
        if (activeAccountKey == accountId) return@withLock
        // Re-home the staged (bare-key) authentication tokens into this account's keyed slot. A fresh
        // sign-in is the account's new truth, so overwrite. If none are staged (a pure cold-start
        // restore of already-keyed tokens whose mirror diverged), leave the keyed slot intact.
        // Crash-safe ordering: write the keyed slot, THEN the mirror, and only then drop the staging
        // keys — an interruption before the mirror write re-stages on the next resolve.
        val staged = sessions.readSession(null)?.takeIf { it.accessToken.isNotBlank() }
        val rehomed = staged != null
        if (rehomed) {
            // Both the keyed slot (overwritten with the new truth) and the bare slot (staging
            // consumed) change; a no-staging mirror re-home changes neither, so nothing is bumped.
            bumpEpoch(accountId)
            bumpEpoch(null)
            // Same as [setTokens]: the keyed slot is being overwritten with a freshly-issued pair.
            clearRejectedRefresh(slotKey(accountId))
            clearProactiveSuppression(slotKey(accountId))
            sessions.writeSession(accountId, checkNotNull(staged))
            // A fresh sign-in got past whatever the server required: setup is done.
            removeValue(twoFactorSetupKey(accountId))
        }
        writeValue(KEY_ACTIVE_ACCOUNT, accountId)
        activeAccountKey = accountId
        // De-fanged: remove ONLY the bare staging keys, never another account's keyed slot — a
        // previously-active account's tokens are retained for a later switch back.
        sessions.removeSession(null)
        // Trust the staged access in-memory only when we actually persisted it (rehomed); otherwise
        // (torn/absent staging, e.g. a partial keychain write) read the keyed slot so the cached
        // bearer can never diverge from storage across a cold start.
        cachedAuth = if (rehomed) RequestAuth(staged?.accessToken, staged?.cookies?.openId) else storedAuth(accountId)
    }

    /**
     * Full teardown of the active session: drop its keyed tokens, purge any leftover bare staging
     * pair (an abandoned/killed login), clear the mirror + in-memory identity, and bump the epoch so
     * an in-flight refresh discards its result. Backs [clearTokens] (and thus its logout-named alias
     * [TokenManager.onAccountCleared], which delegates to it). Caller holds [stateMutex].
     */
    private fun tearDownActiveSessionLocked() {
        resetSessionExpiryLatch()
        bumpEpoch(activeAccountKey)
        // The bare staging slot is purged below too (when the active slot is keyed) — bump it so an
        // in-flight bare refresh can't resurrect the staged pair.
        if (activeAccountKey != null) bumpEpoch(null)
        // Both slots' refresh tokens are removed below, so any rejection marker for them now
        // describes a deleted credential; don't retain it.
        clearRejectedRefresh(slotKey(activeAccountKey))
        clearRejectedRefresh(slotKey(null))
        clearProactiveSuppression(slotKey(activeAccountKey))
        clearProactiveSuppression(slotKey(null))
        sessions.removeSession(activeAccountKey)
        // The 2FA setup marker stays: this teardown also starts a new sign-in (Connect on the server
        // screen), which keeps the roster entry, so the account still owes setup. A sign-in to it
        // ([onAccountResolved]) or its removal ([removeAccount]) is what clears the marker.
        if (activeAccountKey != null) {
            // The active slot is keyed, so the bare keys can only hold a stale staged pair — purge it
            // so a killed login can't be cold-started back into an apparently-authenticated state.
            sessions.removeSession(null)
        }
        removeValue(KEY_ACTIVE_ACCOUNT)
        activeAccountKey = null
        cachedAuth = RequestAuth(null)
    }

    override suspend fun getAccessTokenFor(accountId: String): String? = stateMutex.withLock {
        // Serve the active account from the in-memory cache (the per-request hot path via the switch
        // barrier's keyed bearer read); fall to storage only for a non-active account's slot. Under
        // stateMutex so the account check and the cache read can't interleave with a select/teardown.
        accessForLocked(accountId)
    }

    /** Caller holds [stateMutex]. */
    private fun accessForLocked(accountId: String): String? =
        (if (accountId == activeAccountKey) cachedAuth.bearer else sessions.readAccess(accountId)).nonBlankOrNull()

    override suspend fun hasLiveSession(accountId: String): Boolean = stateMutex.withLock {
        val access = accessForLocked(accountId) ?: return@withLock false
        val cookies = sessions.readCookies(accountId) ?: return@withLock true
        // An OpenID-reuse refresh token is the provider's, and the server can renew without it, so its
        // exp says nothing about the LibreChat session.
        if (cookies.openId != null) return@withLock true
        // LibreChat signs the refresh token with the session's fixed end, which refreshes never extend.
        val refreshEnds = expiresAtEpochMillisOrNull(cookies.refreshToken) ?: return@withLock true
        maxOf(refreshEnds, expiresAtEpochMillisOrNull(access) ?: 0L) > nowEpochMillis()
    }

    override suspend fun getStagedAccessToken(): String? = stateMutex.withLock {
        sessions.readAccess(null).nonBlankOrNull()
    }

    override suspend fun clearStagedTokens() = stateMutex.withLock {
        // Bare keys only — no keyed slot, no mirror, no epoch bump. Not bumping the epoch is
        // deliberate: an in-flight refresh of a *keyed* account (the active one, mid-add) is
        // legitimate and must not discard its result; nothing refreshes the bare slot while an
        // account binding exists (pending add-flow 401s never trigger a refresh).
        sessions.removeSession(null)
        // With no account bound the cache mirrors the bare slot, so it goes with it.
        if (activeAccountKey == null) cachedAuth = RequestAuth(null)
    }

    override suspend fun boundAccountId(): String? = stateMutex.withLock {
        // Loads rather than reading storage around the cache: a teardown that follows keys off
        // [activeAccountKey], and before the warm it would miss the bound account's slot.
        if (!tokenInitialized) loadCacheFromStorage()
        activeAccountKey
    }

    override suspend fun selectAccount(accountId: String) = stateMutex.withLock {
        if (activeAccountKey == accountId) return@withLock
        // Non-destructive switch: repoint the active binding + mirror + cached bearer to an already-keyed
        // account. Writes no token slot and deletes none; bumps no epoch (an in-flight refresh
        // of the outgoing account stays valid — its request keeps flowing to that account under the
        // switch barrier).
        writeValue(KEY_ACTIVE_ACCOUNT, accountId)
        activeAccountKey = accountId
        cachedAuth = storedAuth(activeAccountKey)
        resetSessionExpiryLatch()
    }

    override suspend fun removeAccount(accountId: String) = stateMutex.withLock {
        resetSessionExpiryLatch()
        bumpEpoch(accountId)
        sessions.removeSession(accountId)
        removeValue(twoFactorSetupKey(accountId))
        // Evict the account's single-flight lock so [flights] doesn't retain a Mutex per removed
        // account. Safe: removeAccount bumps the epoch, so any in-flight refresh of this account
        // discards its result on commit regardless.
        flightMutex.withLock { flights.remove(accountId) }
        // Same reason, and it also drops the removed account's refresh token from memory.
        clearRejectedRefresh(slotKey(accountId))
        clearProactiveSuppression(slotKey(accountId))
        if (activeAccountKey == accountId) {
            removeValue(KEY_ACTIVE_ACCOUNT)
            activeAccountKey = null
            cachedAuth = RequestAuth(null)
        }
    }

    override suspend fun refreshAccessToken(usedAccessToken: String?): RefreshResult =
        // The live active account, against the live base URL (the refresh client's ServerUrlReadyPlugin).
        performRefresh(
            accountKey = activeAccountKey,
            absoluteRefreshUrl = null,
            pinnedBaseUrl = null,
            usedAccessToken = usedAccessToken,
        )

    override suspend fun refreshAccessTokenFor(
        accountId: String,
        baseUrl: String,
        usedAccessToken: String?,
    ): RefreshResult {
        // An empty string is absence, not a base URL: concatenated it yields the RELATIVE
        // `/api/auth/refresh`, and passed on as `pinnedBaseUrl` it is a server id that names
        // nothing. Both are absorbed today — Ktor resolves the relative path against the same
        // live base an unpinned POST would use, and `ServerHeadersPlugin.resolveBaseUrl` applies
        // this identical `takeIf` before it looks a server up — so this changes no behaviour. It
        // is here because the two downstream normalizations are what make it true, and saying
        // "unpinned" once beats depending on both of them to keep saying it.
        // [ensureFreshAccessToken] normalizes at this same seam.
        val pinned = baseUrl.trimTrailingSlash().takeIf { it.isNotEmpty() }
        // URL-pinned: post to an absolute URL so a concurrent server switch can't redirect this
        // account's refresh token to another server. [pinnedBaseUrl] carries the *server* half of that
        // pin to ServerHeadersPlugin — the request URL alone can't serve as the key, because it is the
        // refresh endpoint, not the deployment root, and would derive a different serverId. It stays
        // the raw stored string for that reason, while the POST goes to the cleaned base: see
        // [refreshUrl].
        return performRefresh(
            accountKey = accountId,
            absoluteRefreshUrl = pinned?.let(::refreshUrl),
            pinnedBaseUrl = pinned,
            usedAccessToken = usedAccessToken,
        )
    }

    override suspend fun ensureFreshAccessToken(
        accountId: String?,
        baseUrl: String,
        currentAccessToken: String?,
    ): String? {
        // Everything before the refresh is pure computation on values the caller already holds: no
        // storage read, no mutex. That matters because this runs on EVERY request the barrier builds.
        // (It is no longer on the UI thread while doing so — safeApiCall now hops to the IO
        // dispatcher before the request is issued, #326 — but per-request cost still has to be nil.)
        if (currentAccessToken == null) return currentAccessToken
        if (!isNearingExpiry(currentAccessToken)) return currentAccessToken
        // Resolve the slot exactly as [performRefresh] will, so suppression is tracked against the
        // same key the refresh actually targets rather than a bare-key approximation of it.
        val accountKey = accountId ?: activeAccountKey
        val slot = accountKey ?: BARE_FLIGHT_KEY
        if (nowEpochMillis() < (proactiveSuppressedUntil[slot] ?: 0L)) {
            return currentAccessToken
        }
        Diag.d(
            "Auth",
            origin = LogOrigin.CLIENT,
            attrs = mapOf("event" to "refresh_proactive"),
        ) { "Access token is at or past its expiry; renewing before the request goes out" }
        // Pin the POST to the URL the caller snapshotted, on EVERY branch — including the
        // no-account one, where the reactive [refreshAccessToken] posts to the *live* base URL and a
        // concurrent server switch can therefore redirect this slot's refresh token to another
        // deployment. Left unpinned only when the base URL is genuinely unknown, where an empty
        // `pinnedBaseUrl` would derive the wrong serverId and cost the gateway headers.
        val pinned = baseUrl.trimTrailingSlash().takeIf { it.isNotEmpty() }
        val result = performRefresh(
            accountKey = accountKey,
            absoluteRefreshUrl = pinned?.let(::refreshUrl),
            pinnedBaseUrl = pinned,
            usedAccessToken = currentAccessToken,
            bestEffort = true,
        )
        if (result != RefreshResult.Refreshed) {
            // Negative caching, and NOT an optimization. A renewal that cannot succeed — offline, or
            // a 5xx-ing refresh endpoint — changes nothing for the coalescing check to see, so
            // without this every request in a cold-start fan-out queues behind the flight lock and
            // spends its own connect timeout BEFORE being sent, serially. Suppressed per slot; the
            // request still goes out on its old bearer and a real 401 still gets the full reactive
            // ladder.
            suppressProactiveRenewal(slot, nowEpochMillis() + PROACTIVE_RETRY_COOLDOWN_MS)
            return currentAccessToken
        }
        val renewed = (if (accountId != null) getAccessTokenFor(accountId) else getAccessToken())
        // A token that reads as stale the moment it is issued means the deadline and our clock
        // disagree — a device clock fast by more than the token's lifetime, or a deployment whose
        // SESSION_EXPIRY is shorter than the skew window. Left alone that is a refresh POST per
        // request, forever. One wasted refresh detects both causes. Suppressed per slot, not
        // process-wide: the cause is a property of one deployment, and a second account on a normal
        // server must keep the feature.
        if (renewed != null && isNearingExpiry(renewed)) {
            suppressProactiveRenewal(slot, Long.MAX_VALUE)
            Diag.w(
                "Auth",
                origin = LogOrigin.CLIENT,
                attrs = mapOf("event" to "refresh_proactive_disabled"),
            ) { "A freshly-issued access token already reads as expired; disabling proactive renewal" }
        }
        return renewed
    }

    /**
     * Joined onto the **cleaned** base, never the raw stored string: a stored web-UI URL
     * (`https://host/login?redirect_to=…`) would 4xx the refresh for ever, and an unattributed 4xx
     * keeps the session. See `core/network/CLAUDE.md`.
     */
    private fun refreshUrl(pinnedBaseUrl: String): String = "${cleanServerUrl(pinnedBaseUrl)}$REFRESH_PATH"

    /**
     * Copy-on-write so the hot-path read above needs no lock. A lost update under a race just costs a
     * redundant renewal attempt, never a wrong suppression.
     */
    private fun suppressProactiveRenewal(slot: String, untilEpochMillis: Long) {
        proactiveSuppressedUntil = proactiveSuppressedUntil + (slot to untilEpochMillis)
    }

    private fun clearProactiveSuppression(slot: String) {
        proactiveSuppressedUntil = proactiveSuppressedUntil - slot
    }

    /** The [flights] / [rejectedRefreshes] / [proactiveSuppressedUntil] key for an account slot. */
    private fun slotKey(account: String?): String = account ?: BARE_FLIGHT_KEY

    /**
     * Retire [slot]'s rejected-token marker.
     *
     * Called from the flight lock on a success, from [stateMutex] on a teardown — where the marker's
     * token has just been deleted, so leaving it behind retains a dead credential in memory for the
     * life of the process for nothing — and from [stateMutex] when a sign-in writes a new pair.
     *
     * A lost update between the two locks can restore a record. For a token-keyed one that is inert:
     * it names bytes no request will send again, which [isRecentlyRejected] never matches. A
     * slot-wide one (null token) *would* still match, which is why the sign-in path clears as well:
     * a teardown's clear that loses the race is followed by a login's clear that cannot, because no
     * flight records against a slot whose pair is being replaced under [stateMutex]. Between the two,
     * the slot holds no refresh token and nothing POSTs anyway.
     */
    private fun clearRejectedRefresh(slot: String) {
        rejectedRefreshes = rejectedRefreshes - slot
        clearRenewalBlocked(slot)
    }

    /** Back to [SessionHealth.Healthy] if the current block is [slot]'s; another slot's stays. */
    private fun clearRenewalBlocked(slot: String) {
        val blocked = _sessionHealth.value as? SessionHealth.RenewalBlocked ?: return
        if (slotKey(blocked.accountId) == slot) _sessionHealth.value = SessionHealth.Healthy
    }

    /**
     * True when [slot] is standing down and its deadline has not passed: either the endpoint is
     * blocked for everyone (a null recorded token), or [refreshToken] is the exact credential a
     * proactive renewal just had rejected.
     *
     * A reactive caller passes null and so is damped **only** by the endpoint-wide record. A
     * token-specific rejection must never suppress it, because a settled reactive ladder is what
     * drops the slot and routes the user to re-auth.
     */
    private fun isRecentlyRejected(slot: String, refreshToken: String?): Boolean {
        val rejected = rejectedRefreshes[slot] ?: return false
        if (nowEpochMillis() >= rejected.retryAfterEpochMillis) return false
        return rejected.refreshToken == null || rejected.refreshToken == refreshToken
    }

    /**
     * Stand the whole slot down for [INTERMEDIARY_BLOCK_COOLDOWN_MS] after a 403 that LibreChat did
     * not author.
     *
     * This is the burst that classifying such a 403 as [RefreshResult.Transient] would otherwise
     * reintroduce, and it is worth being explicit about because it is the same defect as #376 wearing
     * a different hat. Keeping the slot is right — a network-layer block is not a dead credential —
     * but it removes the accident that used to bound the *reactive* burst: a terminal rejection
     * dropped the slot, so waiters 2..N found nothing to send and returned without POSTing. Keep the
     * slot and every 401 in the fan-out POSTs again, on every fan-out, for as long as the block
     * lasts. Measured at 8 POSTs for a 7-wide fan-out before this existed
     * (`RefreshBurstThroughClientTest`), repeating indefinitely — aimed at the auth endpoint of a
     * deployment that has already decided it does not like this client.
     *
     * Deliberately narrow: only the `ForbiddenByIntermediary` arm records this. A 5xx ladder has the
     * same shape (N callers x 3 attempts per fan-out, slot kept) but that behaviour is older than
     * this change and retrying a 5xx is legitimate, so it is left alone rather than quietly altered
     * here.
     */
    private fun recordIntermediaryBlock(slot: String) {
        rejectedRefreshes = rejectedRefreshes + (
            slot to RejectedRefresh(
                refreshToken = null,
                retryAfterEpochMillis = nowEpochMillis() +
                    INTERMEDIARY_BLOCK_COOLDOWN_MS,
            )
            )
        // Published so the shell can offer an exit from a kept session that cannot renew — see [SessionHealth].
        _sessionHealth.value = SessionHealth.RenewalBlocked(accountId = slot.ifEmpty { null })
    }

    private suspend fun recordIntermediaryBlockIfCurrent(accountKey: String?, epochAtStart: Long) {
        stateMutex.withLock {
            if (epochOf(accountKey) == epochAtStart) recordIntermediaryBlock(slotKey(accountKey))
        }
    }

    /**
     * Record — or on success clear — [slot]'s rejected-token marker for [sentToken].
     *
     * This exists because [ensureFreshAccessToken]'s own cooldown cannot damp the burst that triggers
     * it: that gate is read at the top of the function, *before* [performRefresh] takes the flight
     * lock, and written at the bottom, *after* it is released. A request fan-out therefore passes the
     * gate N times before the first failure has landed, and every waiter then POSTs — the coalescing
     * check keys on the access token having *changed*, which is exactly what a failed refresh does
     * not do. Recording here, inside the lock, is what lets waiters 2..N of the SAME burst see it.
     *
     * Proactive callers only. A reactive caller must keep spending its full ladder, because a settled
     * ladder is what drops the slot and routes the user to re-auth; reading a cached failure there
     * would keep a dead session alive forever. Reactive waiters already coalesce for free — the first
     * ladder's `invalidateRefresh` empties the slot and the rest return without a POST.
     *
     * Copy-on-write behind one [Volatile] write, like [proactiveSuppressedUntil]: one slot's reads and
     * writes are serialized by that slot's flight lock, and a lost update across slots can only cost a
     * redundant POST.
     */
    private fun recordProactiveOutcome(slot: String, sentToken: String?, result: RefreshResult) {
        if (result == RefreshResult.Refreshed || sentToken == null) {
            clearRejectedRefresh(slot)
            return
        }
        // Never narrow an endpoint-wide stand-down into a token-keyed one while it is still in force.
        // A proactive caller is the one most likely to meet a bouncer first, and downgrading its
        // record here would un-damp every reactive waiter behind it — the whole point of
        // [recordIntermediaryBlock]. Once that deadline passes this falls through and replaces the
        // stale record, which is what should happen: the block is over, this token's rejection is the
        // current news.
        if (isRecentlyRejected(slot, null)) return
        rejectedRefreshes = rejectedRefreshes + (
            slot to RejectedRefresh(
                refreshToken = sentToken,
                retryAfterEpochMillis = nowEpochMillis() +
                    PROACTIVE_RETRY_COOLDOWN_MS,
            )
            )
    }

    /**
     * True when [token] carries a deadline at or inside [PROACTIVE_RENEWAL_SKEW_MS]. An unreadable or
     * absent `exp` is false — unknown means leave it to the reactive path.
     */
    private fun isNearingExpiry(token: String): Boolean {
        val expiresAt = memoizedExpiryOf(token) ?: return false
        return expiresAt - nowEpochMillis() <= PROACTIVE_RENEWAL_SKEW_MS
    }

    /**
     * [expiresAtEpochMillisOrNull] for [token], reusing the last result when the string is unchanged.
     *
     * This runs at the request barrier, so without the memo every request base64-decodes and
     * JSON-parses the access token — including the overwhelmingly common case where it is fresh and
     * nothing happens — on the caller's dispatcher, which for several cold-start repositories is the
     * main thread (issue #326). One immutable entry swapped under a single [Volatile] write: a race
     * can only recompute, never publish a half-built memo or pair a token with another's deadline.
     */
    private fun memoizedExpiryOf(token: String): Long? {
        expiryMemo?.let { if (it.token == token) return it.expiresAtMillis }
        val computed = expiresAtEpochMillisOrNull(token)
        expiryMemo = ExpiryMemo(token, computed)
        return computed
    }

    private class ExpiryMemo(val token: String, val expiresAtMillis: Long?)

    /**
     * Refresh [accountKey]'s tokens with a bounded retry loop, classifying the outcome so a caller can
     * tell a hard-expired session (route to re-auth) from a transient failure (keep the session).
     *
     * The whole loop runs under the per-account flight lock: same-account refreshes stay single-flight
     * across every retry+backoff, so a queued 401 waits and then reads the freshly-rotated token
     * instead of re-POSTing a spent one. [stateMutex] is still taken only for the brief epoch read and
     * the commit — never across a POST or a backoff delay — so a switch/logout never stalls behind a
     * slow or retrying refresh.
     *
     * A refresh 401 is **not** treated as immediately terminal: the backend returns the same `401`
     * ("Refresh token expired or not found") for a transiently-missed session (replica lag / lookup
     * hiccup) as for a genuinely-expired one, and the app relaunch that "fixes" such a logout proves
     * the token was fine — so an auth rejection is retried with backoff. The budget is classified
     * [HardExpired] if **any** attempt saw an auth rejection (a dead session must route to re-auth even
     * if a later attempt hit a transient blip); a purely transient run (5xx / rate-limit) stays
     * [Transient] so the session is kept. A transport failure (server unreachable) is terminal-Transient
     * rather than retried, so the flight lock is not held across repeated full request timeouts.
     *
     * A settled [HardExpired] also **drops the account's token slot** — see [settle].
     *
     * [usedAccessToken] collapses a queued burst: the flight lock serializes same-account refreshes but
     * does not *coalesce* them, so N callers each POST in turn. A waiter that arrives holding the bearer
     * its request sent can compare it against the slot once it gets the lock — if the value has already
     * moved, the holder before it rotated on its behalf and there is nothing left to do.
     *
     * [bestEffort] is the proactive-renewal mode ([ensureFreshAccessToken]) and changes two things:
     * a **single** attempt instead of the retry ladder, and **never** dropping the slot — any failure
     * returns [Transient]. Both follow from the same fact: a proactive renewal nobody is waiting on
     * must not be able to log the user out. The ladder exists because the backend answers `401`
     * identically for a dead session and a transiently-missed one, so a single attempt cannot tell
     * them apart — which is exactly why a single attempt must not be allowed to settle the question.
     * The request proceeds on its old bearer and the reactive 401 path, with its full ladder, keeps
     * sole ownership of the logout decision.
     */
    private suspend fun performRefresh(
        accountKey: String?,
        absoluteRefreshUrl: String?,
        pinnedBaseUrl: String?,
        usedAccessToken: String? = null,
        bestEffort: Boolean = false,
    ): RefreshResult =
        flightFor(accountKey).withLock {
            val slot = slotKey(accountKey)
            // Coalesce FIRST, ahead of the suppression gate below. Another caller rotated this slot
            // while we waited for the flight lock, so its POST already did our work. Only a
            // *changed* value counts — an absent one means a teardown or a hard-expiry dropped the
            // slot, which must still fall through to the ladder and settle as HardExpired rather
            // than reporting a refresh that never happened.
            //
            // The order is load-bearing: the refresh token is NOT rotated on a 2xx that took the
            // server's reuse path, so a slot can hold a rejection marker for the very token it is
            // still storing while its access token has already been renewed by someone else.
            // Checking suppression first would answer Transient there and send the caller back out
            // on a bearer that is known to be stale.
            //
            // Read outside [stateMutex], like the stored-refresh-token read in the ladder: the
            // failure mode is one-directional. A stale read can only miss a rotation, which costs a
            // redundant POST — never the reverse.
            if (usedAccessToken != null) {
                val current = sessions.readAccess(accountKey).nonBlankOrNull()
                if (current != null && current != usedAccessToken) {
                    Diag.d(
                        "Auth",
                        origin = LogOrigin.CLIENT,
                        attrs = mapOf("event" to "refresh_coalesced"),
                    ) { "Token already rotated by a concurrent refresh; skipping this POST" }
                    // No marker handling here: the flight that rotated the slot cleared it in
                    // [commitRefresh] on its way out, whichever path that flight came in on.
                    return@withLock RefreshResult.Refreshed
                }
            }
            // The exact bytes this flight would POST, read before the attempt so a rejection is
            // recorded against the token that was actually rejected. Only the proactive path needs
            // it, so the reactive path keeps its original single storage read.
            val (epochAtStart, tokenToSend) = if (bestEffort) {
                stateMutex.withLock {
                    epochOf(accountKey) to sessions.readCookies(accountKey)?.refreshToken.nonBlankOrNull()
                }
            } else {
                NO_EPOCH to null
            }
            // Evaluated for reactive callers too (they pass a null token), because an endpoint-wide
            // block damps everyone — see [recordIntermediaryBlock].
            if (isRecentlyRejected(slot, tokenToSend)) {
                Diag.d(
                    "Auth",
                    origin = LogOrigin.CLIENT,
                    attrs = mapOf("event" to "refresh_suppressed"),
                ) { "This refresh was rejected moments ago; skipping the POST" }
                return@withLock RefreshResult.Transient
            }
            val result = refreshUnderFlightLock(
                accountKey = accountKey,
                absoluteRefreshUrl = absoluteRefreshUrl,
                pinnedBaseUrl = pinnedBaseUrl,
                bestEffort = bestEffort,
            )
            if (bestEffort) {
                stateMutex.withLock {
                    if (epochOf(accountKey) == epochAtStart) recordProactiveOutcome(slot, tokenToSend, result)
                }
            }
            result
        }

    /**
     * The refresh itself: the bounded attempt ladder and the terminal classification. Split out of
     * [performRefresh] so that function can hold the flight lock across its pre-checks and its
     * post-record — see [recordProactiveOutcome] for why that has to be inside it.
     *
     * Caller owns the flight lock, and owns the coalescing check. Never takes the lock (the mutex is
     * not reentrant).
     */
    @Suppress("ReturnCount") // debt: 10 returns
    private suspend fun refreshUnderFlightLock(
        accountKey: String?,
        absoluteRefreshUrl: String?,
        pinnedBaseUrl: String?,
        bestEffort: Boolean,
    ): RefreshResult {
        // Any auth rejection ⇒ a genuinely dead session ⇒ route to re-auth, even if a later attempt
        // hit a transient blip; a purely transient run (5xx / rate-limit / transport) keeps the
        // session. This fold is the terminal classification for every non-Success exit of the loop.
        var sawHardRejection = false
        // The epoch the most recent attempt captured. [settle] drops the slot against it, so a
        // teardown that landed while the last POST was in flight still wins.
        var lastEpoch = NO_EPOCH
        suspend fun settle(): RefreshResult =
            if (sawHardRejection && !bestEffort) {
                // The session is dead, so drop the slot. `isLoggedIn()` is a token-PRESENCE check:
                // a retained dead pair is replayed on every later cold start.
                invalidateRefresh(accountKey, lastEpoch)
                Diag.w(
                    "Auth",
                    origin = LogOrigin.CLIENT,
                    attrs = mapOf("event" to "session_torn_down", "reason" to "refresh_rejected"),
                ) { "Session expired - cleared the account's tokens" }
                RefreshResult.HardExpired
            } else {
                RefreshResult.Transient
            }
        // Hoisted so the inter-attempt sleep at the bottom of the loop can be guarded on the ladder's
        // own length. Guarding it on MAX_REFRESH_ATTEMPTS instead made a best-effort renewal — whose
        // ladder is one attempt long — sleep after its *only* attempt, holding the flight lock for
        // 150-300 ms on the way out and putting that on the critical path of every request behind it.
        val attempts = if (bestEffort) 1 else MAX_REFRESH_ATTEMPTS
        repeat(attempts) { attempt ->
            // Capture the slot's epoch BEFORE the stored-token read, so any teardown of THIS slot
            // that races the POST below is detected (and its result discarded) with no lock held
            // across the network call. Re-read each attempt: a teardown or a sibling that landed
            // between retries must be seen.
            val (epochAtStart, storedCookies) = stateMutex.withLock { epochOf(accountKey) to sessions.readCookies(accountKey) }
            lastEpoch = epochAtStart
            val storedRefreshToken = storedCookies?.refreshToken
            if (storedRefreshToken.isNullOrBlank()) {
                // Attempt 0 with no token = no session at all → hard. A LATER attempt losing the
                // token means a teardown (logout/removal) landed mid-loop and already owns the
                // routing → Transient, so we don't double-emit session-expired over it. A
                // best-effort renewal never makes that call at all — see [bestEffort].
                return if (attempt == 0 && !bestEffort) {
                    Diag.w(
                        "Auth",
                        origin = LogOrigin.CLIENT,
                        attrs = mapOf("event" to "session_expired", "reason" to "no_refresh_token"),
                    ) { "No refresh token available" }
                    // Drop the slot here too, not just in [settle]. A torn pair (refresh gone,
                    // access retained) would otherwise keep `isLoggedIn()` true forever, which is
                    // the same replay this path exists to end. A no-op when the slot is empty.
                    invalidateRefresh(accountKey, epochAtStart)
                    RefreshResult.HardExpired
                } else {
                    // A best-effort renewal against an empty slot, or a teardown that landed
                    // between retries. Logged so every renewal reconciles to an outcome: this is
                    // the one arm that can return without a POST, and untraced it makes
                    // `refresh_proactive` read as a POST counter when it isn't.
                    Diag.d(
                        "Auth",
                        origin = LogOrigin.CLIENT,
                        attrs = mapOf("event" to "refresh_skipped", "reason" to "no_refresh_token"),
                    ) { "No refresh token in this slot; skipping the refresh without a POST" }
                    RefreshResult.Transient
                }
            }

            val delayMillis: Long =
                when (
                    val outcome =
                        attemptRefresh(accountKey, epochAtStart, checkNotNull(storedCookies), absoluteRefreshUrl, pinnedBaseUrl)
                ) {
                    RefreshAttempt.Success -> return RefreshResult.Refreshed
                    // A teardown/re-authentication owns the routing for this slot; never double-emit
                    // a session-expired from here and never re-persist over it.
                    RefreshAttempt.Discarded -> return RefreshResult.Transient
                    RefreshAttempt.KeystoreCleared -> return RefreshResult.HardExpired
                    // Server unreachable: retrying now only holds the flight lock across another full
                    // request timeout; stop. A session already confirmed dead by a prior 401 still
                    // routes to re-auth; otherwise keep the session (a later request/relaunch recovers).
                    RefreshAttempt.TransportError -> return settle()
                    // Never `settle()`: a gateway rejection says nothing about whether the session
                    // is alive, so it must not promote a prior 401 into a logout. See GatewayBlocked.
                    RefreshAttempt.GatewayBlocked -> return RefreshResult.Transient
                    // The server says the session is fine but it couldn't check it: retrying under the
                    // flight lock only waits on the same outage, and a prior 401 must not settle it.
                    RefreshAttempt.CheckUnavailable -> return RefreshResult.CheckUnavailable
                    RefreshAttempt.AuthRejected -> {
                        sawHardRejection = true
                        retryBackoffMillis(attempt)
                    }
                    // Unlike a 401, this one is not ambiguous — settle on the first answer instead of
                    // re-POSTing a token the server has already refused to verify. `settle()` still
                    // honours bestEffort, so a proactive renewal keeps the slot and reports Transient.
                    RefreshAttempt.AuthRejectedTerminal -> {
                        sawHardRejection = true
                        return settle()
                    }
                    // Never `settle()`: like GatewayBlocked, this says nothing about the session, so it
                    // must not promote an earlier 401 in the same ladder into a logout.
                    RefreshAttempt.ForbiddenByIntermediary -> {
                        // Stand the slot down before returning, so the reactive waiters behind this
                        // one in the same fan-out do not each spend their own POST on a bouncer that
                        // will answer all of them identically.
                        recordIntermediaryBlockIfCurrent(accountKey, epochAtStart)
                        return RefreshResult.Transient
                    }
                    // Terminal for the slot but never `settle()`: that is the expiry path, and an
                    // expiry fails over to another account. Transient leaves the routing to the
                    // shell's [authGate]; see [endSessionForTwoFactorSetup].
                    is RefreshAttempt.TwoFactorSetupRequired -> {
                        endSessionForTwoFactorSetup(accountKey, epochAtStart, outcome.tempToken)
                        return RefreshResult.Transient
                    }
                    RefreshAttempt.Retryable -> retryBackoffMillis(attempt)
                    is RefreshAttempt.RateLimited -> {
                        val wait = outcome.retryAfterMillis
                        // Honor the server's Retry-After when we can wait it out under the flight
                        // lock; if it exceeds our cap, stop retrying (keep the session) rather than
                        // re-POSTing while still rate-limited.
                        if (wait != null && wait > REFRESH_RETRY_MAX_DELAY_MS) {
                            return RefreshResult.Transient
                        }
                        wait ?: retryBackoffMillis(attempt)
                    }
                }

            if (attempt < attempts - 1) delay(delayMillis)
        }
        // Budget exhausted with no terminal outcome; classify by whether any attempt was rejected.
        return settle()
    }

    /** One refresh POST + classification. Caller owns the flight lock and the retry/backoff loop. */
    @Suppress("TooGenericExceptionCaught") // separates keystore corruption from transport failure; neither may throw
    private suspend fun attemptRefresh(
        accountKey: String?,
        epochAtStart: Int,
        storedCookies: AuthCookies,
        absoluteRefreshUrl: String?,
        pinnedBaseUrl: String?,
    ): RefreshAttempt =
        try {
            val httpResponse: HttpResponse = refreshClient.value
                .post(absoluteRefreshUrl ?: REFRESH_PATH) {
                    // Tells ServerHeadersPlugin which deployment's gateway headers this POST needs.
                    // Without it the plugin would fall back to the *live* base URL and pair server B's
                    // headers with server A's pinned refresh URL.
                    pinnedBaseUrl?.let { attributes.put(PinnedServerBaseUrlKey, it) }
                    attachAuthCookies(storedCookies, pinnedBaseUrl)
                    setBody(mapOf("refreshToken" to storedCookies.refreshToken))
                }
            // The refresh client has no response validator, so a non-2xx returns here instead of
            // throwing — inspect the status directly rather than relying on a deserialization failure.
            val status = httpResponse.status.value
            when {
                status in 200..299 -> handleSuccess(accountKey, epochAtStart, httpResponse, storedCookies)
                // 401 is the ambiguous one the ladder exists for: the backend answers it identically
                // for a dead session and a transiently-missed session lookup. Retried.
                status == 401 -> {
                    Diag.w(
                        "Auth",
                        origin = LogOrigin.SERVER,
                        attrs = mapOf("event" to "refresh_rejected", "status" to "401"),
                    ) { "Auth rejected during token refresh" }
                    RefreshAttempt.AuthRejected
                }
                status == 403 -> classifyForbidden(httpResponse)
                // Upstream's `res.status(4xx).redirect('/login')` arms reach the wire as a **302**:
                // Express's `redirect()` overwrites the status it was chained onto. This client does
                // not follow a POST's redirect, so the 302 is what arrives here, and a server-rooted
                // `/login` Location is LibreChat reporting that the credential's user no longer
                // exists — terminal. Only the OpenID arms still redirect; the local arm answers 401.
                // A gateway's 302 points at an absolute portal URL and never matches; see
                // [isLoginRedirect].
                status in 300..399 && isLoginRedirect(httpResponse.headers[HttpHeaders.Location]) -> {
                    Diag.w(
                        "Auth",
                        origin = LogOrigin.SERVER,
                        attrs = mapOf("event" to "refresh_rejected", "status" to status.toString()),
                    ) { "Auth rejected during token refresh" }
                    RefreshAttempt.AuthRejectedTerminal
                }
                status == 503 && isSessionCheckUnavailable(httpResponse) -> {
                    Diag.w(
                        "Auth",
                        origin = LogOrigin.SERVER,
                        attrs = mapOf("event" to "refresh_check_unavailable", "status" to "503"),
                    ) { "The server couldn't check the session; keeping it" }
                    RefreshAttempt.CheckUnavailable
                }
                status == 429 -> {
                    val retryAfter = parseRetryAfterMillis(httpResponse)
                    Diag.w(
                        "Auth",
                        origin = LogOrigin.SERVER,
                        attrs = mapOf("event" to "refresh_rate_limited", "status" to "429"),
                    ) { "Refresh rate-limited" }
                    RefreshAttempt.RateLimited(retryAfter)
                }
                else -> {
                    Diag.w(
                        "Auth",
                        origin = LogOrigin.SERVER,
                        attrs = mapOf("event" to "refresh_transient", "status" to status.toString()),
                    ) { "Transient server error during token refresh" }
                    RefreshAttempt.Retryable
                }
            }
        } catch (e: AccessGatewayException) {
            // This POST never reached LibreChat and no retry will change that — stop spending the
            // budget under the flight lock.
            Diag.w(
                "Auth",
                origin = LogOrigin.NETWORK,
                throwable = e,
                attrs = mapOf("event" to "refresh_gateway_blocked"),
            ) { "Access gateway rejected the token refresh" }
            RefreshAttempt.GatewayBlocked
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isKeystoreException(e)) {
                Diag.e(
                    "Auth",
                    origin = LogOrigin.CLIENT,
                    throwable = e,
                    attrs = mapOf("event" to "keystore_corruption"),
                ) { "Keystore corruption—clearing tokens" }
                onKeystoreCorruption()
                invalidateRefresh(accountKey, epochAtStart)
                RefreshAttempt.KeystoreCleared
            } else {
                // Transport failure (timeout / connection reset / DNS): the server is unreachable, so
                // immediately re-POSTing under the flight lock won't help. Keep the session (don't log
                // out) and let a later request / relaunch recover.
                Diag.w(
                    "Auth",
                    origin = LogOrigin.NETWORK,
                    throwable = e,
                    attrs = mapOf("event" to "refresh_transport_error"),
                ) { "Network error during token refresh" }
                RefreshAttempt.TransportError
            }
        }

    /**
     * Classify a `403` from the refresh endpoint by who produced it.
     *
     * LibreChat's own refresh rejections are **terminal**: every 403 body `refreshController` sends
     * is a dead credential — `jwt.verify` threw (which is also where an expired `exp` lands), the
     * OpenID grant was refused, a `?retry` found no session, or no session matched an expired
     * token — never the transient lookup miss
     * that its *401* can mean. So these settle immediately instead of spending the ladder. Three
     * more POSTs cannot rescue a token the server has already refused to verify, and the burst they
     * make is what trips a reverse proxy's brute-force detection (#376). The controller's
     * `redirect('/login')` arms are not 403s on the wire and are classified where they arrive, in
     * [attemptRefresh]'s 3xx arm.
     *
     * A 403 that carries none of those bodies **did not come from LibreChat**. A proxy bouncer, a WAF
     * or an IP ban answers 403 too, and that says nothing about whether the session is alive — so it
     * must not drop the user's tokens. Reading one as a dead session is how a network-layer block
     * becomes a logout the user cannot undo until the block lifts.
     *
     * Unrecognised therefore means [Transient][RefreshAttempt.ForbiddenByIntermediary], which fails
     * safe in the direction that matters: an unexpected LibreChat 403 costs a kept-alive session the
     * next 401 re-examines, while the opposite mistake costs a forced logout.
     */
    private suspend fun classifyForbidden(httpResponse: HttpResponse): RefreshAttempt {
        val body = try {
            httpResponse.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }
        val serverAuthored = LIBRECHAT_REFRESH_REJECTIONS.any { body.contains(it, ignoreCase = true) }
        return if (serverAuthored) {
            Diag.w(
                "Auth",
                origin = LogOrigin.SERVER,
                attrs = mapOf("event" to "refresh_rejected", "status" to "403"),
            ) { "Auth rejected during token refresh" }
            RefreshAttempt.AuthRejectedTerminal
        } else {
            Diag.w(
                "Auth",
                origin = LogOrigin.NETWORK,
                attrs = mapOf("event" to "refresh_forbidden_unattributed", "status" to "403") +
                    describeForbidden(httpResponse, body),
            ) { "A 403 not attributable to LibreChat blocked the refresh; keeping the session" }
            RefreshAttempt.ForbiddenByIntermediary
        }
    }

    /**
     * Low-cardinality facts about an unattributed 403, for the diagnostics export: status alone
     * cannot say who minted it. LibreChat's own 403 is `text/html` and 21 bytes; a block page is
     * kilobytes of HTML with a `Server` or `CF-Ray` header. Nothing here may be a credential: the
     * request's cookie is never read back, and the snippet is the body of a refused request's response.
     */
    private fun describeForbidden(httpResponse: HttpResponse, body: String): Map<String, String> = buildMap {
        // The refresh path is a constant, so anything else here is the stored base URL leaking into it.
        val requestUrl = httpResponse.call.request.url
        put("requestPath", requestUrl.encodedPath.take(FORBIDDEN_SNIPPET_MAX))
        requestUrl.encodedQuery.takeIf { it.isNotEmpty() }?.let { put("requestQuery", it.take(FORBIDDEN_HEADER_MAX)) }
        put("bodyLength", body.length.toString())
        httpResponse.headers[HttpHeaders.ContentType]?.let { put("contentType", it.take(FORBIDDEN_HEADER_MAX)) }
        httpResponse.headers[HttpHeaders.Server]?.let { put("server", it.take(FORBIDDEN_HEADER_MAX)) }
        httpResponse.headers[HttpHeaders.Via]?.let { put("via", it.take(FORBIDDEN_HEADER_MAX)) }
        // Cloudflare stamps both on every response it answers itself; their presence is the fact.
        if (httpResponse.headers.contains("CF-Ray")) put("cfRay", "present")
        if (httpResponse.headers.contains("cf-mitigated")) put("cfMitigated", "present")
        val snippet = body
            .replace(Regex("<[^>]*>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (snippet.isNotEmpty()) put("bodySnippet", snippet.take(FORBIDDEN_SNIPPET_MAX))
    }

    /**
     * True for the `Location` of upstream's `redirect('/login')` — and only that.
     *
     * **Relative only, deliberately.** A forward-auth proxy (Authelia, oauth2-proxy, a Cloudflare
     * Access rule) also answers a 302 pointing at a login page, but at an *absolute* URL on its own
     * portal — `https://auth.example.com/login?rd=…`. A substring test for `/login` accepts that and
     * reads a network-layer block as a dead LibreChat credential, which is the exact mistake the
     * provenance split exists to prevent: it would drop the user's tokens over a block they cannot
     * clear. Express's `res.redirect('/login')` emits the path verbatim, so requiring a server-rooted
     * path costs nothing and excludes every off-authority portal.
     */
    private fun isLoginRedirect(location: String?): Boolean {
        val target = location?.trim() ?: return false
        // `//host/login` is protocol-relative and therefore off-authority, despite the leading slash.
        if (!target.startsWith("/") || target.startsWith("//")) return false
        val path = target.substringBefore('?').substringBefore('#').trimEnd('/')
        return path == "/login"
    }

    private suspend fun isSessionCheckUnavailable(httpResponse: HttpResponse): Boolean {
        val body = try {
            httpResponse.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        }
        return ServerErrorCode.generationCodeOf(body) == ServerErrorCode.AUTH_SESSION_CHECK_UNAVAILABLE
    }

    /** Parse a `Retry-After` header (delta-seconds form only) into millis; null when absent/unparseable. */
    private fun parseRetryAfterMillis(httpResponse: HttpResponse): Long? =
        httpResponse.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()?.let { it * 1000 }

    /** Parse + commit a 2xx refresh. A malformed body or a discarded commit is not a hard failure. */
    @Suppress("TooGenericExceptionCaught") // a 2xx with a non-JSON body is recoverable, not a dead session
    private suspend fun handleSuccess(
        accountKey: String?,
        epochAtStart: Int,
        httpResponse: HttpResponse,
        storedCookies: AuthCookies,
    ): RefreshAttempt {
        val body: RefreshResponse = try {
            httpResponse.body()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A 2xx whose body isn't the expected JSON (e.g. an HTML interstitial from a proxy).
            // Recoverable, not a dead session.
            Diag.w(
                "Auth",
                origin = LogOrigin.SERVER,
                throwable = e,
                attrs = mapOf("event" to "refresh_malformed"),
            ) { "Refresh response body not parseable" }
            return RefreshAttempt.Retryable
        }
        // Must be decided before the cookies are read: the enrollment 200 clears the refreshToken
        // cookie, so CookieHelper.update throws, and read as Retryable that re-POSTs a deleted session
        // under the flight lock and keeps the dead slot — the refresh limbo.
        // An enrollment answer without its setup token still means the session is gone.
        if (body.isTwoFactorSetupRequired) {
            return body.tempToken?.takeIf { it.isNotBlank() }?.let(RefreshAttempt::TwoFactorSetupRequired)
                ?: RefreshAttempt.AuthRejectedTerminal
        }
        // A 2xx carrying no token at all is malformed: recoverable, like an unparseable body.
        val accessToken = body.token?.takeIf { it.isNotBlank() } ?: return RefreshAttempt.Retryable
        // The backend rotates the refresh token on a successful refresh and returns the new one via
        // Set-Cookie; persist it. A 2xx without a rotated cookie means another refresh already
        // rotated it. The stored token is then accepted only for the server's grace window
        // (`REFRESH_TOKEN_GRACE_MS`, 60 s by default), but it is still the only one held, so keep it.
        val cookies = try {
            CookieHelper.update(storedCookies, httpResponse.headers)
        } catch (_: IllegalStateException) {
            Logger.w { "Refresh response had incomplete session cookies" }
            return RefreshAttempt.Retryable
        }
        return if (commitRefresh(accountKey, epochAtStart, SessionCredentials(accessToken, cookies))) {
            RefreshAttempt.Success
        } else {
            RefreshAttempt.Discarded
        }
    }

    /** Equal-jitter exponential backoff between refresh retries, capped (half fixed + half random). */
    private fun retryBackoffMillis(attempt: Int): Long {
        val exp = (REFRESH_RETRY_BASE_DELAY_MS shl attempt).coerceAtMost(REFRESH_RETRY_MAX_DELAY_MS)
        return exp / 2 + Random.nextLong(exp / 2 + 1)
    }

    /** Persist a successful refresh — unless a teardown changed the epoch while the POST was in flight. */
    private suspend fun commitRefresh(
        accountKey: String?,
        epochAtStart: Int,
        session: SessionCredentials,
    ): Boolean = stateMutex.withLock {
        if (epochOf(accountKey) != epochAtStart) {
            // A logout / clear / removal / re-authentication of THIS slot landed mid-POST — discard so
            // the refresh can never resurrect a session that was torn down. Changes to other slots
            // (another account's login/teardown) don't invalidate this slot's rotated pair.
            Logger.d { "Token refresh discarded: session changed during refresh" }
            return@withLock false
        }
        sessions.writeSession(accountKey, session)
        if (accountKey == activeAccountKey) cachedAuth = RequestAuth(session.accessToken, session.cookies.openId)
        // A commit retires this slot's rejected-token marker on EVERY path, not just the proactive
        // one that records them. A reactive refresh's success is the same proof of life, and the
        // server's reuse path answers 2xx *without* rotating the refresh token — so a marker recorded
        // for those exact bytes would otherwise go on suppressing proactive renewal for the rest of
        // its cooldown against a token that has just demonstrably worked.
        clearRejectedRefresh(slotKey(accountKey))
        if (!isNearingExpiry(session.accessToken)) clearProactiveSuppression(slotKey(accountKey))
        Logger.d { "Token refreshed successfully" }
        true
    }

    /**
     * Drop [accountKey]'s slot after a hard auth failure — unless a teardown already owns the slot.
     *
     * Only the account's own keys go: the roster entry, the active-account mirror and
     * [activeAccountKey] all stay, so the account remains listed and re-loginable. Nulling the cached
     * bearer is what makes `isAuthenticated` (and through it `isLoggedIn()`) false.
     */
    private suspend fun invalidateRefresh(accountKey: String?, epochAtStart: Int) = stateMutex.withLock {
        if (epochOf(accountKey) != epochAtStart) return@withLock
        dropSlotLocked(accountKey)
        clearRenewalBlocked(slotKey(accountKey))
    }

    /** Empty [accountKey]'s token slot and bump its epoch. Caller holds [stateMutex]. */
    private fun dropSlotLocked(accountKey: String?) {
        bumpEpoch(accountKey)
        sessions.removeSession(accountKey)
        if (accountKey == activeAccountKey) cachedAuth = RequestAuth(null)
    }

    override suspend fun endSessionForReauth(accountId: String?, forTwoFactorSetup: Boolean) {
        stateMutex.withLock {
            dropSlotLocked(accountId)
            if (forTwoFactorSetup && accountId != null) writeValue(twoFactorSetupKey(accountId), MARKER_SET)
            // Also clears the health banner this sign-out was chosen from.
            clearRejectedRefresh(slotKey(accountId))
            // Latch the one-shot expiry report (see [TokenManager.endSessionForReauth]); [setTokens]
            // re-arms it. Active binding only — a straggler on another account keeps its own report.
            if (accountId == activeAccountKey) sessionExpiryReported = true
        }
        Diag.i(
            "Auth",
            origin = LogOrigin.CLIENT,
            attrs = mapOf("event" to "session_ended_for_reauth"),
        ) { "User chose to sign in again after a blocked renewal" }
    }

    override suspend fun replaceSession(accountId: String, sentRefreshToken: String, session: SessionCredentials): Boolean =
        stateMutex.withLock {
            if (sessions.readSession(accountId)?.cookies?.refreshToken != sentRefreshToken) return@withLock false
            // A refresh in flight on the replaced token must discard its answer.
            bumpEpoch(accountId)
            sessions.writeSession(accountId, session)
            if (accountId == activeAccountKey) cachedAuth = RequestAuth(session.accessToken, session.cookies.openId)
            clearRejectedRefresh(slotKey(accountId))
            true
        }

    // The flight lock is not reentrant: a refresh of the same slot inside [block] would deadlock.
    override suspend fun <T> withRefreshesHeld(accountId: String?, block: suspend () -> T): T =
        flightFor(accountId).withLock { block() }

    // Under [stateMutex] so a switch can't land between the active-binding check and the latch, which
    // would latch the incoming account's report instead.
    override suspend fun beginSignOut(accountId: String?) = stateMutex.withLock {
        if (!tokenInitialized) loadCacheFromStorage()
        if (accountId == activeAccountKey) sessionExpiryReported = true
    }

    private suspend fun flightFor(accountKey: String?): Mutex = flightMutex.withLock {
        flights.getOrPut(accountKey ?: BARE_FLIGHT_KEY) { Mutex() }
    }

    override suspend fun clearTokens() = stateMutex.withLock { tearDownActiveSessionLocked() }

    override fun emitSessionExpired(expiredAccountId: String?, reason: SessionEndReason) {
        // Scoped emit: only the ACTIVE binding's expiry routes the app to re-auth. A straggler
        // failure for a switched-away (retained) account is not a live-session event — its slot is
        // just stale until that account is selected again. Null = active/legacy session: always emit.
        //
        // Read the mirror through storage when the warm has not landed rather than approximating it;
        // this is not suspend, so it cannot warm the cache, and neither guess is safe. Comparing
        // against an unseeded (null) [activeAccountKey] suppresses every scoped emit and swallows a
        // genuine expiry; skipping the comparison lets a straggler 401 for a switched-away account
        // through, and [sessionExpiryReported] is one-shot — that spurious emit latches and swallows
        // the ACTIVE account's real expiry.
        val activeAccount = if (tokenInitialized) activeAccountKey else readValue(KEY_ACTIVE_ACCOUNT)
        if (expiredAccountId != null && expiredAccountId != activeAccount) return
        // One signal per dead session. A cold start fans out ~a dozen requests, each of which 401s and
        // reaches here independently, spread far enough apart by the refresh retry/backoff that the
        // flow's 1-slot buffer coalesces nothing — and every emission replays the logout navigation.
        // A racing double-emit is possible (plain @Volatile, no CAS) and deliberately tolerated: the
        // navigator's own guard absorbs it.
        if (sessionExpiryReported) return
        // Latch on DELIVERY, not on the attempt. This flow has replay 0, so an emission with no
        // subscriber is discarded — and burning the one-shot on it would consume the report the next
        // request needs, stranding the user in a logged-out shell. Unattended emitters (background
        // prefetch runs in processes where no navigation host is composed) make that an ordinary case.
        if (_sessionExpired.subscriptionCount.value == 0) {
            Diag.d("Auth") { "session expiry discovered with no subscriber - leaving the signal armed" }
            return
        }
        // A ban ends nothing by itself, but upstream deletes a violator's sessions when it bans, so the
        // next refresh fails and reports EXPIRED. Latching on the ban would swallow exactly that.
        if (reason != SessionEndReason.BANNED) sessionExpiryReported = true
        _sessionExpired.tryEmit(reason)
    }

    /**
     * Re-arm [emitSessionExpired] for a new session. Must run on every path that establishes or tears
     * one down — a latch left set silently swallows the NEXT session's expiry signal, including the
     * one `AccountSwitcher` reuses to route a remove-last-account teardown to auth.
     *
     * Deliberately **not** called from `onAccountResolved`: it is the re-home half of a sign-in
     * [setTokens] already covers, and it runs *after* the account gate opens — so re-arming there
     * would let the same dead session report itself twice mid-storm. [selectAccount] also runs on the
     * cold-start path but re-arms safely because its cold-start call happens inside the roster seed,
     * before the gate opens and therefore before any request can 401. Moving either call across that
     * gate reintroduces the double-report.
     */
    private fun resetSessionExpiryLatch() {
        sessionExpiryReported = false
        // A required step belongs to the session that raised it; every path that re-arms the latch
        // establishes, switches or tears one down, after which it no longer applies.
        authGates.clear()
    }

    // Same scoping, and the same read-through-when-unwarmed reasoning, as [emitSessionExpired]. An
    // enrollment report latches the expiry report at once, not only when the shell ends the session:
    // a 401 landing in between would otherwise announce an expiry, fail over to another account and
    // replace the setup route.
    override fun reportAuthGate(gate: AuthGate) {
        val recorded = authGates.report(gate, if (tokenInitialized) activeAccountKey else readValue(KEY_ACTIVE_ACCOUNT))
        if (recorded && gate is AuthGate.TwoFactorSetupRequired) sessionExpiryReported = true
    }

    override fun consumeAuthGate(gate: AuthGate) = authGates.consume(gate)

    override suspend fun isTwoFactorSetupRequired(accountId: String): Boolean =
        stateMutex.withLock { readValue(twoFactorSetupKey(accountId)) != null }

    private fun twoFactorSetupKey(accountId: String): String = accountScopedName(accountId, KEY_TWO_FACTOR_SETUP_REQUIRED)

    /**
     * A refresh answered the enrollment 200: the server enforces 2FA, this account has none, and it
     * has already deleted the session and cleared the `refreshToken` cookie. So the slot goes, as on
     * a hard rejection — but this is **not** an expiry and must never be routed as one: an expiry
     * fails over to another signed-in account, and the user would be moved off the account whose
     * setup they have to finish. The shell routes on [authGate] instead.
     *
     * The expiry report is latched for the active binding (exactly as [endSessionForReauth] does), so
     * the requests still in flight on the dropped bearer — each of which now finds an empty slot and
     * settles HardExpired — cannot announce an expiry or start a failover behind the setup screen.
     * [setTokens] re-arms it once setup signs the user in.
     */
    private suspend fun endSessionForTwoFactorSetup(accountKey: String?, epochAtStart: Int, tempToken: String) {
        stateMutex.withLock {
            if (epochOf(accountKey) != epochAtStart) return@withLock
            dropSlotLocked(accountKey)
            clearRenewalBlocked(slotKey(accountKey))
            // Persisted for every account, active or not: a non-active account gets no gate (the shell
            // must not leave the account the user is on), so this marker is the only record of why
            // its slot is empty, and it outlives a restart that drops the in-memory gate too.
            if (accountKey != null) writeValue(twoFactorSetupKey(accountKey), MARKER_SET)
            if (accountKey == activeAccountKey) {
                sessionExpiryReported = true
                authGates.report(AuthGate.TwoFactorSetupRequired(accountKey, tempToken), activeAccountKey)
            }
        }
        Diag.w(
            "Auth",
            origin = LogOrigin.SERVER,
            attrs = mapOf("event" to "refresh_enrollment_required"),
        ) { "Server requires 2FA setup before this session can continue" }
    }

    // --- RefreshCookieCredentials ---

    /**
     * Read directly off the account's own slot, unlocked.
     *
     * No [stateMutex]: this reads a keyed slot rather than the active-account binding the mutex
     * guards, and taking it would put a per-image keystore decrypt behind the same lock an account
     * switch flips under. The value can therefore be read either side of a concurrent rotation — which
     * is the race [RefreshCookieCredentials] documents and its caller's one-shot 403 retry resolves.
     *
     * A null [accountId] returns null rather than falling back to the bare key: that slot holds a
     * *staged* sign-in's token mid add-account flow, and the caller's gate is the only other thing
     * standing between it and a server the user has not finished authenticating to.
     */
    override suspend fun refreshTokenFor(accountId: String?): String? = authCookiesFor(accountId)?.refreshToken

    override suspend fun authCookiesFor(accountId: String?): AuthCookies? = stateMutex.withLock {
        accountId?.let { sessions.readCookies(it)?.takeIf { cookies -> cookies.refreshToken.isNotBlank() } }
    }

    override suspend fun getRequestAuthFor(accountId: String?): RequestAuth = stateMutex.withLock {
        // The per-request hot path (twice per request through the switch barrier): serve the active
        // slot from memory, like [getAccessTokenFor]. On iOS a storage read is a Keychain IPC.
        val auth = if (tokenInitialized && accountId == activeAccountKey) cachedAuth else storedAuth(accountId)
        auth.copy(bearer = auth.bearer.nonBlankOrNull())
    }

    override suspend fun getStagedRequestAuth(): RequestAuth = getRequestAuthFor(null)

    override suspend fun sessionFor(accountId: String): SessionCredentials? = stateMutex.withLock { sessions.readSession(accountId) }

    protected open fun isKeystoreException(e: Exception): Boolean = false

    /** Classification of a single refresh POST, consumed by [performRefresh]'s retry loop. */
    private sealed interface RefreshAttempt {
        /** 2xx parsed + committed. Terminal → [RefreshResult.Refreshed]. */
        data object Success : RefreshAttempt

        /** A teardown/re-auth of this slot landed mid-POST; the commit was dropped. Terminal → Transient. */
        data object Discarded : RefreshAttempt

        /** Keystore corruption cleared the slot. Terminal → HardExpired. */
        data object KeystoreCleared : RefreshAttempt

        /** 401 — the session was rejected. Retried (may be a transient server false-negative). */
        data object AuthRejected : RefreshAttempt

        /**
         * A 403 carrying one of LibreChat's own refresh rejections, or its 302 to `/login`. Terminal →
         * the session really is dead, so settle now rather than spending the ladder on it. See
         * [classifyForbidden] and [isLoginRedirect].
         */
        data object AuthRejectedTerminal : RefreshAttempt

        /**
         * A 403 that is not attributable to LibreChat — a proxy bouncer, a WAF, an IP ban, a wrong
         * path in front of the route. Terminal → Transient: it is no evidence about the session, so it
         * must never drop the slot. It does publish [SessionHealth.RenewalBlocked], because a kept
         * session that cannot renew is useless until the user is offered a way out.
         */
        data object ForbiddenByIntermediary : RefreshAttempt

        /** A received 5xx / malformed-2xx response. Retried with local backoff. */
        data object Retryable : RefreshAttempt

        /** `503 AUTH_SESSION_CHECK_UNAVAILABLE`. Terminal → [RefreshResult.CheckUnavailable], session kept. */
        data object CheckUnavailable : RefreshAttempt

        /**
         * The enrollment 200 (v0.8.9-rc1): the server deleted the session because the account must
         * set up 2FA first. Terminal for the slot, never an expiry — see `endSessionForTwoFactorSetup`.
         */
        data class TwoFactorSetupRequired(val tempToken: String) : RefreshAttempt {
            override fun toString(): String = "TwoFactorSetupRequired"
        }

        /** 429 with the server's requested delay (ms), when present. Retried honoring it. */
        data class RateLimited(val retryAfterMillis: Long?) : RefreshAttempt

        /** Transport failure (server unreachable). Terminal → Transient, so we don't retry under the lock. */
        data object TransportError : RefreshAttempt

        /**
         * An access gateway intercepted the refresh (issue #287). Terminal → Transient.
         *
         * Deliberately **not** HardExpired: the request never reached LibreChat, so it is no evidence
         * the session is dead, and logging out over it costs a re-login on top of the header fix.
         * Nor retryable — every attempt in the budget meets the same gateway.
         *
         * Accepted cost: returning directly also discards a `sawHardRejection` from an earlier
         * attempt in the same loop, so a real 401 followed by a gateway block keeps a dead session.
         */
        data object GatewayBlocked : RefreshAttempt
    }

    companion object {
        const val KEY_SESSION = SecureSessionRecords.KEY_SESSION
        const val KEY_ACCESS_TOKEN = "access_token"
        const val KEY_REFRESH_TOKEN = "refresh_token"
        private const val KEY_ACTIVE_ACCOUNT = "active_account_id"
        private const val KEY_TWO_FACTOR_SETUP_REQUIRED = "two_factor_setup_required"
        private const val MARKER_SET = "1"
        private const val REFRESH_PATH = "/api/auth/refresh"

        /** [flights] key for the bare (null-account) refresh path. */
        private const val BARE_FLIGHT_KEY = ""

        /** "No attempt has captured an epoch yet". Never equals a real epoch, so an
         *  [invalidateRefresh] against it is a no-op rather than an unguarded clear. */
        private const val NO_EPOCH = -1

        /**
         * How far ahead of an access token's `exp` a proactive renewal fires.
         *
         * **Must stay under 30 s.** On an OpenID deployment the refresh endpoint has a reuse path
         * (`OPENID_REUSE_EXPIRY_BUFFER_SECONDS = 30` in `AuthController.js`): while
         * `decoded.exp > now + 30` it answers 2xx with *the same token* and no rotation. A wider
         * window would fire inside that band, get the identical token back, and repeat on the next
         * request with nothing to coalesce against. Below 30 s the same call falls through to a
         * genuine renewal.
         *
         * Nothing is lost by keeping it small: this only governs how far *ahead* of expiry we
         * preempt, and the case the feature exists for — a cold start after idle — has an `exp`
         * already minutes in the past, which any positive threshold catches.
         */
        private const val PROACTIVE_RENEWAL_SKEW_MS = 20_000L

        /**
         * How long a slot stops attempting proactive renewal after one fails. Long enough that a
         * cold-start fan-out spends at most one failed attempt rather than one per request, and
         * costless when wrong: the request goes out on its old bearer and a real 401 still gets the
         * full reactive ladder immediately.
         */
        private const val PROACTIVE_RETRY_COOLDOWN_MS = 60_000L

        /**
         * How long a slot stops POSTing at all after a 403 something other than LibreChat minted.
         *
         * Applies to reactive callers as well as proactive ones, which is the difference from
         * [PROACTIVE_RETRY_COOLDOWN_MS] and the reason the two are not one constant. Erring long is
         * the safe direction here: the session is deliberately kept, so the cost of waiting is that
         * requests run on an expired bearer until the block lifts, while the cost of erring short is
         * hammering the auth endpoint of a deployment whose bouncer is already blocking this client.
         *
         * The price, stated plainly because it is the one place the provenance design's two halves
         * interact: while this is in force the gate is in front of *every* caller, so a credential
         * that is genuinely dead is not recognised as dead — and the user not routed to re-auth —
         * until it lapses. For a block that *lifts* that is a delay of at most this long, and
         * `a recorded block delays but does not prevent recognising a dead credential` pins it. For
         * a block that persists it is indefinite: every lapse buys one more refused POST and another
         * stand-down, with the session kept throughout. That is why the block is also published as
         * [SessionHealth.RenewalBlocked]: the shell offers the exit this cooldown cannot provide on
         * its own. See `core/data/CLAUDE.md`.
         */
        private const val INTERMEDIARY_BLOCK_COOLDOWN_MS = 60_000L

        /**
         * The bodies LibreChat's `refreshController` sends with its own `403`s. Matching one is what
         * distinguishes a dead credential from a 403 minted by something in front of the server —
         * see [classifyForbidden]. Registered in `scripts/mirrors.json`, because nothing fails to
         * decode when upstream rewords one of these: the client just silently stops recognising a
         * dead session and keeps it alive instead.
         */
        private val LIBRECHAT_REFRESH_REJECTIONS = listOf(
            "Invalid refresh token",
            "Invalid OpenID refresh token",
            "No session found",
            "Refresh token expired or not found for this user",
        )

        /** Caps on what [describeForbidden] copies out of an unattributed 403 into the log. */
        private const val FORBIDDEN_HEADER_MAX = 40
        private const val FORBIDDEN_SNIPPET_MAX = 160

        /** Total refresh attempts (initial + retries) before a persistent failure is classified. */
        private const val MAX_REFRESH_ATTEMPTS = 3
        private const val REFRESH_RETRY_BASE_DELAY_MS = 300L
        private const val REFRESH_RETRY_MAX_DELAY_MS = 2_000L
    }
}
