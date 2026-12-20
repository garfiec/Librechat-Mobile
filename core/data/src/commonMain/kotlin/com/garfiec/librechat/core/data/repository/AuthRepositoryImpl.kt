package com.garfiec.librechat.core.data.repository

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.SessionManager
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.apiCallCatching
import com.garfiec.librechat.core.common.result.message
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.data.datastore.AccountRegistry
import com.garfiec.librechat.core.data.util.SessionTaskRunner
import com.garfiec.librechat.core.model.LoginOutcome
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.VerifyTwoFactorOutcome
import com.garfiec.librechat.core.model.auth.AuthCookies
import com.garfiec.librechat.core.model.auth.RequestAuth
import com.garfiec.librechat.core.model.auth.SessionCredentials
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.response.BackupCodesResponse
import com.garfiec.librechat.core.model.response.TwoFactorSetupConfirmResponse
import com.garfiec.librechat.core.model.response.TwoFactorSetupResponse
import com.garfiec.librechat.core.network.api.AuthApi
import com.garfiec.librechat.core.network.api.UserApi
import com.garfiec.librechat.core.network.api.dto.LoginResult
import com.garfiec.librechat.core.network.client.PendingRequestIdentity
import com.garfiec.librechat.core.network.client.RefreshCookieCredentials
import com.garfiec.librechat.core.network.client.RequestIdentity
import com.garfiec.librechat.core.network.client.SessionEndReason
import com.garfiec.librechat.core.network.client.SwitchGate
import com.garfiec.librechat.core.network.client.TokenManager
import io.ktor.serialization.ContentConvertException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Surfaced when a 2xx auth response yields no usable session (missing fields or unparseable). */
private const val HTTP_FORBIDDEN = 403

internal const val INCOMPLETE_AUTH_MESSAGE = "The server's sign-in response was incomplete. Please try again."

/**
 * A sign-in answered 2xx without its `refreshToken` cookie, typically because a proxy in front of
 * the server strips `Set-Cookie`. Without it the session can't be renewed, so it isn't kept.
 */
class MissingRefreshCookieException :
    IllegalStateException("The server's session cookie never reached the app. A proxy in front of the server may be removing it.")

@Suppress("LongParameterList") // debt: constructor dependencies
class AuthRepositoryImpl(
    private val authApi: AuthApi,
    private val userApi: UserApi,
    private val tokenManager: TokenManager,
    private val sessionCacheCleaner: SessionCacheCleaner,
    private val sessionTaskRunner: SessionTaskRunner,
    private val accountSessionEstablisher: AccountSessionEstablisher,
    private val accountRegistry: AccountRegistry,
    private val activeAccountProvider: ActiveAccountProvider,
    private val sessionManager: SessionManager,
    private val accountSwitcher: AccountSwitcher,
    private val switchGate: SwitchGate,
    private val serverSessionRevoker: ServerSessionRevoker,
    private val refreshCookieCredentials: RefreshCookieCredentials,
) : AuthRepository {

    /**
     * Fires session tasks when [this] represents an authenticated success. Callers pass
     * [isAuthenticated] to discriminate: for OAuth/2FA any `Result.Success` is a real
     * sign-in, but `login()`'s `LoginOutcome.TwoFactorRequired` is a pending state (user
     * isn't authenticated yet) so tasks defer to `verifyTwoFactor()`.
     */
    private fun <T> Result<T>.fireSessionTasksIfLoggedIn(
        previousAccountId: AccountId?,
        isAuthenticated: (T) -> Boolean = { true },
    ): Result<T> =
        also {
            if (it is Result.Success && isAuthenticated(it.data)) {
                // The NavHost's accountTransitions (Switched) collector already runs the session tasks
                // for any account→different-account flip — an add-completion (A→B) AND a soft-expiry
                // re-auth as a different account (A→B). Firing here too would double every post-login
                // fetch and race two writers onto the same acct: keys. Fire here only when this sign-in
                // was NOT such a transition and the collector therefore won't cover it: a fresh login
                // from logged-out (null→B) or a re-auth as the same account (A→A). [previousAccountId]
                // is captured before establishSession; the current id reflects the post-establish flip.
                // The one window where a transition could slip past the collector — the NavHost VM being
                // re-created (process death) exactly across the flip — is backstopped by the cold-start
                // path (NavHostViewModel.init calls sessionTaskRunner.runAll for the resolved account),
                // so no resolved login is ever left without its session tasks.
                val current = activeAccountProvider.currentAccountId()
                val handledByCollector =
                    previousAccountId != null && current != null && previousAccountId != current
                if (!handledByCollector) sessionTaskRunner.runAll()
            }
        }

    /**
     * Runs [block] under the pending add-account identity when an add flow is in progress, so its
     * HTTP calls target the server being added (with the staged bearer) instead of the active
     * account's server. Passes [pending] explicitly so one capture drives both the request routing
     * and the completion dispatch — the two can't disagree mid-call.
     */
    private suspend fun <T> withAuthIdentity(pending: PendingAddSession?, block: suspend () -> T): T =
        pending.withRequestIdentity(block)

    /**
     * Turns the authenticated [user] into the active account: through the add-completion (atomic
     * URL+token+roster+identity flip to the new account) when [pending] is an add flow, else through
     * the normal establish path.
     */
    private suspend fun establishSession(pending: PendingAddSession?, user: User) {
        if (pending != null) accountSwitcher.completeAdd(user) else accountSessionEstablisher.establish(user)
    }

    /**
     * Fetches the just-authenticated user's profile carrying the *staged* bearer. After
     * [TokenManager.setTokens] the fresh pair sits under the bare staging keys with no active
     * binding — but a re-login after a hard session expiry still has the previous account
     * Resolved, so the switch barrier would key this request's bearer to that account's (now
     * empty) slot and deliberately never fall back to staging ([SwitchGate.captureSnapshot]),
     * turning every OAuth re-login into a 401 loop. Route the fetch under an explicit
     * staged-bearer identity instead. In add mode the surrounding pending identity already
     * carries the staged bearer.
     */
    private suspend fun fetchAuthenticatedUser(pending: PendingAddSession?): User {
        if (pending != null) return userApi.getUser()
        val snapshot = switchGate.captureSnapshot()
        return withContext(
            PendingRequestIdentity(
                baseUrl = snapshot.baseUrl,
                // Carried over from the snapshot rather than re-read: this overrides the identity for
                // a request to the *same* server, so dropping the gateway headers here would make the
                // post-login profile fetch the one call that can't get through the gateway.
                headers = { snapshot.customHeaders },
                auth = { tokenManager.getStagedRequestAuth() },
            ),
        ) { userApi.getUser() }
    }

    private suspend fun stageAuthenticatedSession(session: AcceptedSession): User {
        tokenManager.setTokens(accessToken = session.accessToken, refreshToken = session.refreshToken)
        return session.user
    }

    override suspend fun login(email: String, password: String): Result<LoginOutcome> {
        val pending = accountSwitcher.pendingAdd
        val previousAccountId = activeAccountProvider.currentAccountId()
        return safeApiCall {
            withAuthIdentity(pending) {
                val result = authApi.login(email, password)
                // Before twoFAPending, which the enrollment answer also sets: its tempToken is a setup
                // credential, and verify-temp refuses it with a 401.
                if (result.response.isTwoFactorSetupRequired) {
                    LoginOutcome.TwoFactorSetupRequired(
                        result.response.tempToken
                            ?: throw IllegalStateException("Server required 2FA setup but tempToken was null"),
                    )
                } else if (result.response.twoFAPending) {
                    LoginOutcome.TwoFactorRequired(
                        result.response.tempToken
                            ?: throw IllegalStateException("Server indicated 2FA required but tempToken was null"),
                    )
                } else {
                    val session = acceptedSession(result)
                    LoginOutcome.Success(commitSession(pending) { stageAuthenticatedSession(session) })
                }
            }
        }.fireSessionTasksIfLoggedIn(previousAccountId) { outcome ->
            outcome is LoginOutcome.Success
        }
    }

    @Suppress("TooGenericExceptionCaught") // any failure after staging must roll the pair back
    override suspend fun loginWithOAuthToken(cookies: AuthCookies): Result<User> {
        val pending = accountSwitcher.pendingAdd
        val previousAccountId = activeAccountProvider.currentAccountId()
        return safeApiCall {
            withAuthIdentity(pending) {
                val result = authApi.refresh(cookies)
                // Only password (local/LDAP) accounts are subject to enforced 2FA, so an SSO capture
                // should never see the enrollment answer; if a server sends it anyway there is no
                // session to store.
                val token = result.response.token?.takeUnless { result.response.isTwoFactorSetupRequired }
                    ?: throw incompleteAuthResponse("token")
                tokenManager.setSession(SessionCredentials(token, result.cookies))
                val user = try {
                    fetchAuthenticatedUser(pending)
                } catch (e: Exception) { // includes cancellation: leaving the screen must roll back too
                    rollbackStagedSession(pending)
                    throw e
                }
                commitSession(pending) { user }
            }
        }.fireSessionTasksIfLoggedIn(previousAccountId)
    }

    override suspend fun verifyTwoFactor(tempToken: String, code: String, isBackupCode: Boolean): VerifyTwoFactorOutcome {
        val pending = accountSwitcher.pendingAdd
        val previousAccountId = activeAccountProvider.currentAccountId()

        // Phase 1 — the wire exchange only. safeApiCall captures its exceptions and
        // classifyVerifyFailure reads the backend's verdict off them. Nothing local mutates here,
        // so every exception the classifier sees is genuinely about the request — not a commit fault
        // misreported as a wire outcome.
        val wire = safeApiCall {
            withAuthIdentity(pending) {
                authApi.verifyTempToken(
                    tempToken = tempToken,
                    totpCode = code.takeUnless { isBackupCode },
                    backupCode = code.takeIf { isBackupCode },
                )
            }
        }
        val loginResult = when (wire) {
            is Result.Success -> wire.data
            is Result.Error -> return classifyVerifyFailure(wire)
            is Result.Loading -> error("safeApiCall never returns Loading")
        }

        // Phase 2 — the server accepted (consumed) the single-use code. Commit atomically under
        // NonCancellable so a scope death mid-commit can't leave tokens staged without the account
        // established. A fault here is NOT a wire verdict: the code is already spent, so it maps to
        // SessionIncomplete (clear the entry, honest message) — never a connectivity lie or a doomed
        // retry of a consumed code.
        return when (val committed = commitAcceptedSession(pending, previousAccountId, loginResult)) {
            is Result.Success -> VerifyTwoFactorOutcome.Success(committed.data)
            else -> VerifyTwoFactorOutcome.SessionIncomplete(
                INCOMPLETE_AUTH_MESSAGE,
                cookieMissing = (committed as? Result.Error)?.exception is MissingRefreshCookieException,
            )
        }
    }

    /**
     * Phase 2 of a 2FA sign-in (verify or setup finalize): the server has already spent the
     * credential and minted a session, so commit it atomically under NonCancellable. A fault here is
     * not a wire verdict; it rolls the staged pair back and reports [INCOMPLETE_AUTH_MESSAGE].
     */
    @Suppress("TooGenericExceptionCaught") // any commit failure must roll back the staged session
    private suspend fun commitAcceptedSession(
        pending: PendingAddSession?,
        previousAccountId: AccountId?,
        loginResult: LoginResult,
    ): Result<User> =
        try {
            val session = acceptedSession(loginResult)
            val user = commitSession(pending) { stageAuthenticatedSession(session) }
            Result.Success(user).fireSessionTasksIfLoggedIn(previousAccountId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "2FA accepted but session commit failed" }
            val cause = e as? MissingRefreshCookieException ?: IllegalStateException(INCOMPLETE_AUTH_MESSAGE)
            Result.Error(cause, INCOMPLETE_AUTH_MESSAGE)
        }

    /**
     * Stages [stage]'s session and makes it the active account under NonCancellable: the server has
     * already issued it, so stopping halfway would store tokens with no account. A failure rolls the
     * staged pair back and rethrows. Session tasks fire only after it returns, so their tenant writes
     * are stamped to the established account.
     */
    @Suppress("TooGenericExceptionCaught") // any commit failure must roll back the staged session
    private suspend fun commitSession(pending: PendingAddSession?, stage: suspend () -> User): User =
        withContext(NonCancellable) {
            try {
                val user = stage()
                establishSession(pending, user)
                user
            } catch (e: Exception) {
                rollbackStagedSession(pending)
                throw e
            }
        }

    override suspend fun startTwoFactorSetup(tempToken: String): Result<TwoFactorSetupResponse> =
        safeApiCall {
            withAuthIdentity(accountSwitcher.pendingAdd) { authApi.startTwoFactorSetup(tempToken) }
        }

    override suspend fun confirmTwoFactorSetup(tempToken: String, code: String): Result<TwoFactorSetupConfirmResponse> =
        safeApiCall {
            withAuthIdentity(accountSwitcher.pendingAdd) {
                val response = authApi.confirmTwoFactorSetup(tempToken, code)
                if (response.acknowledgementToken.isNullOrBlank() || response.backupCodes.isEmpty()) {
                    throw incompleteAuthResponse("acknowledgementToken")
                }
                response
            }
        }

    override suspend fun acknowledgeTwoFactorSetup(acknowledgementToken: String): Result<String> =
        safeApiCall {
            withAuthIdentity(accountSwitcher.pendingAdd) {
                authApi.acknowledgeTwoFactorSetup(acknowledgementToken).finalizationToken
                    ?.takeIf { it.isNotBlank() }
                    ?: throw incompleteAuthResponse("finalizationToken")
            }
        }

    override suspend fun finalizeTwoFactorSetup(finalizationToken: String): Result<User> {
        val pending = accountSwitcher.pendingAdd
        val previousAccountId = activeAccountProvider.currentAccountId()
        val wire = safeApiCall {
            withAuthIdentity(pending) { authApi.finalizeTwoFactorSetup(finalizationToken) }
        }
        return when (wire) {
            is Result.Success -> commitAcceptedSession(pending, previousAccountId, wire.data)
            is Result.Error -> wire
            is Result.Loading -> error("safeApiCall never returns Loading")
        }
    }

    override suspend fun cancelTwoFactorSetup(tempToken: String): Result<Unit> =
        safeApiCall {
            withAuthIdentity(accountSwitcher.pendingAdd) { authApi.cancelTwoFactorSetup(tempToken) }
        }

    /**
     * Undoes a staged sign-in that didn't become an account. Left behind, the staged pair is read as a
     * session on the next cold start and signs in a user who was told the sign-in failed. Best-effort
     * and NonCancellable so a scope death mid-rollback can't strand the leak.
     *
     * The primitive depends on the flow:
     * - Fresh sign-in ([pending] == null, logged-out target): the staged bare pair — or a keyed slot a
     *   partly-completed [establishSession] already re-homed via `onAccountResolved` — is the only
     *   session, so a full [TokenManager.clearTokens] teardown is both safe and complete.
     * - Add-account ([pending] != null): drop only the staged bare pair, then re-bind the live account,
     *   whose binding staging dropped; [TokenManager.clearTokens] would tear that account down.
     */
    private suspend fun rollbackStagedSession(pending: PendingAddSession?) {
        withContext(NonCancellable) {
            runCatching {
                if (pending == null) {
                    tokenManager.clearTokens()
                } else {
                    tokenManager.clearStagedTokens()
                    activeAccountProvider.currentAccountId()?.let { tokenManager.selectAccount(it.value) }
                }
            }.onFailure { Logger.w(it) { "Sign-in rollback: staged-session clear failed" } }
        }
    }

    override suspend fun register(
        name: String,
        email: String,
        username: String,
        password: String,
    ): Result<Unit> {
        return safeApiCall {
            withAuthIdentity(accountSwitcher.pendingAdd) {
                authApi.register(name, email, username, password, password)
            }
        }
    }

    override suspend fun logout(): Result<Unit> {
        return safeApiCall {
            // Let the cold-start seed resolve identity first: a logout during the warming window
            // would otherwise read a null account and skip the scoped Room purge below (the leak).
            accountRegistry.awaitReady()
            // One atomic snapshot drives both the server-side revocation and the local teardown
            // target: the POST otherwise captures its identity at request-build time, so a switch
            // landing between entry and the request would revoke the server session of the account
            // the user just switched TO (and never revoke this one). Revocation is best-effort; the
            // teardown below is what must not miss.
            signOut(switchGate.captureSnapshot())
        }
    }

    private suspend fun signOut(snapshot: RequestIdentity) {
        val account = snapshot.accountId?.let { AccountId(it) }
        // Before the revocation: once the server drops the session, a request whose refresh fails
        // would otherwise announce an expiry the user didn't have.
        tokenManager.beginSignOut(snapshot.accountId)
        try {
            serverSessionRevoker.revoke(snapshot)
        } finally {
            // Teardown must finish even if this coroutine is cancelled mid-way (e.g. the Activity
            // finishes during the WebView wipe). Without NonCancellable a cancellation could abort
            // after the identity flip but before the cookie/WebView wipe, leaving the server's OAuth
            // refreshToken cookie alive for the next resume's checkOAuthResult() to re-consume —
            // silently signing the just-logged-out user back in. The switch/remove paths already
            // run their teardown under NonCancellable; logout must too.
            withContext(NonCancellable) {
                // End the account session scope only if the captured account is still the live one.
                // A switch/add landing during the slow revocation POST flips the live identity;
                // remove() below then reaps only the captured account without touching the
                // switched-to session, so we must not end that session. NOTE: tenant writes are not
                // yet bound to Session.scope (the structural SessionWriter is deferred), so this does
                // not by itself fence a debounced/in-flight write against the purge; it is mitigated
                // per-path (draft debounce re-checks identity; cache writes capture+guard the account
                // at request time).
                if (account == null || activeAccountProvider.currentAccountId() == account) {
                    sessionManager.endCurrentSession()
                }
                if (account != null) {
                    // One teardown owner: remove() promotes the most-recently-used survivor (the user
                    // stays signed in) or, when this was the last account, tears down to logged-out
                    // and emits session-expired to route to auth — the same path the account-switcher's
                    // remove-account uses. It serializes the identity flip under the SwitchGate itself
                    // and runs the slow cache/WebView wipes after the gate reopens. The switched-away
                    // case (a switch landed mid-POST, so the captured account is no longer active) is
                    // handled inside remove(): it reaps just that account without touching the live one.
                    accountSwitcher.remove(account.value)
                } else {
                    // No account resolved, but the token store can still hold a session no roster
                    // entry names (Keychain items that outlived a reinstall, a crash mid-sign-in).
                    // Sign out must still sign out: drop it, clear the account-blind file caches, and
                    // route to sign-in, which no account transition will do here.
                    tokenManager.onAccountCleared()
                    sessionCacheCleaner.clearFileCaches()
                    tokenManager.emitSessionExpired(reason = SessionEndReason.SIGNED_OUT)
                }
            }
        }
    }

    override suspend fun revokeActiveSession(latchExpiryReport: Boolean) {
        accountRegistry.awaitReady()
        val snapshot = switchGate.captureSnapshot()
        if (latchExpiryReport) tokenManager.beginSignOut(snapshot.accountId)
        apiCallCatching({ serverSessionRevoker.revoke(snapshot) }) {
            Logger.w(it) { "Server-side revocation failed for the active account" }
        }
    }

    override suspend fun removeAccount(accountId: String) {
        accountRegistry.awaitReady()
        // Decide from the snapshot the sign-out acts on: a live-identity check followed by logout()
        // would sign out whichever account a switch landing in between made active.
        val snapshot = switchGate.captureSnapshot()
        if (snapshot.accountId == accountId) {
            safeApiCall { signOut(snapshot) }
            return
        }
        try {
            apiCallCatching({ serverSessionRevoker.revokeStored(accountId) }) {
                Logger.w(it) { "Server-side revocation failed for a removed account" }
            }
        } finally {
            withContext(NonCancellable) { accountSwitcher.remove(accountId) }
        }
    }

    override suspend fun isLoggedIn(): Boolean {
        return tokenManager.getAccessToken() != null
    }

    override suspend fun restoreAccountIfNeeded(): Boolean {
        if (!isLoggedIn()) return true
        // Let the registry's cold-start seed finish, then act only if it found no persisted account.
        accountRegistry.awaitReady()
        val state = activeAccountProvider.state.value
        if (state is AccountState.Resolved && state.id != null) return true
        // Logged in but unaccounted → fresh upgrade. Derive identity from the current user. Wrap the
        // live getUser() so a transient/offline failure returns false (retry-worthy) instead of throwing
        // and leaving the provider stuck at Resolved(null) — which would render every tenant read empty
        // for an otherwise logged-in user until a manual relaunch while online.
        val result = safeApiCall {
            val user = userApi.getUser()
            accountSessionEstablisher.establish(user)
        }
        return result is Result.Success
    }

    override suspend fun enableTwoFactor(token: String?, backupCode: String?): Result<TwoFactorSetupResponse> {
        return safeApiCall {
            authApi.enableTwoFactor(token = token, backupCode = backupCode)
        }
    }

    /**
     * The server rotates the session the refresh cookie names, so the bearer is renewed first and the
     * cookie read after it, from one generation; the rotated pair then replaces that account's slot.
     * The account's refreshes wait for the rotation to be stored, so none spends the retired token.
     */
    override suspend fun confirmTwoFactor(code: String): Result<Boolean> = safeApiCall {
        val identity = switchGate.captureSnapshot()
        val accountId = identity.accountId
        val renewed = tokenManager.ensureFreshAccessToken(accountId, identity.baseUrl, identity.bearer)
        tokenManager.withRefreshesHeld(accountId) {
            val current = accountId?.let { refreshCookieCredentials.sessionFor(it) }
            val cookies = current?.cookies ?: refreshCookieCredentials.authCookiesFor(accountId)
            val bearer = current?.accessToken ?: renewed
            val rotated = withContext(
                PendingRequestIdentity(
                    baseUrl = identity.baseUrl,
                    headers = { identity.customHeaders },
                    auth = { RequestAuth(bearer, cookies?.openId) },
                ),
            ) { authApi.confirmTwoFactor(code, cookies) }
            // Refused only when a sign-out or a new sign-in replaced the slot, which owns it now.
            if (rotated != null && accountId != null && cookies != null) {
                tokenManager.replaceSession(accountId, cookies.refreshToken, rotated)
            }
            rotated != null
        }
    }

    override suspend fun disableTwoFactor(token: String?, backupCode: String?): Result<Unit> {
        return safeApiCall {
            authApi.disableTwoFactor(token = token, backupCode = backupCode)
        }
    }

    override suspend fun regenerateBackupCodes(token: String?, backupCode: String?): Result<BackupCodesResponse> {
        return safeApiCall {
            authApi.regenerateBackupCodes(token = token, backupCode = backupCode)
        }
    }

    override suspend fun requestPasswordReset(email: String): Result<Unit> {
        return safeApiCall {
            // Reachable from an add-mode login screen too — route to the pending server when set.
            withAuthIdentity(accountSwitcher.pendingAdd) {
                authApi.requestPasswordReset(email)
            }
        }
    }

    override suspend fun resetPassword(
        userId: String,
        token: String,
        password: String,
        confirmPassword: String,
    ): Result<Unit> {
        return safeApiCall {
            withAuthIdentity(accountSwitcher.pendingAdd) {
                authApi.resetPassword(userId, token, password, confirmPassword)
            }
        }
    }
}

/**
 * Classifies a failed 2FA verify **wire exchange** against the backend's contract
 * (`upstream/api/server/controllers/auth/TwoFactorAuthController.js`):
 * - 401 is the only status where the server evaluated the submission (wrong/expired code, or
 *   expired temp session) — the entered code is spent.
 * - Every other HTTP answer (400 malformed, 429 rate-limited, 5xx fault) refused or failed the
 *   request *before* judging the code.
 * - A 2xx whose body couldn't be decoded means the server accepted (consumed) the single-use code
 *   without yielding a usable session.
 *
 * Only wire failures reach here (the session commit is classified separately, in phase 2 of
 * [verifyTwoFactor]). Top-level and internal so unit tests exercise the mapping directly. The
 * outcome carries [Result.Error.message], which `toSafeError` has screened, never the raw
 * exception text: a responder in front of the server can put markup or a URL there.
 */
internal fun classifyVerifyFailure(error: Result.Error): VerifyTwoFactorOutcome {
    val e = error.exception
    val message = error.message ?: error.kind.message()
    return when {
        // An undecodable 2xx means the single-use code was consumed, so the entry clears. Ktor wraps
        // body decode failures in ContentConvertException, which is not a kotlinx SerializationException.
        // A proxy-truncated 2xx lands here too; clearing is still safe, as only the code is single-use
        // and the tempToken re-verifies a fresh one. A `200 text/html` throws
        // NoTransformationFoundException instead and reads as ConnectionFailure.
        e is ContentConvertException -> VerifyTwoFactorOutcome.SessionIncomplete(INCOMPLETE_AUTH_MESSAGE)
        e is ApiException && e.statusCode == 401 -> VerifyTwoFactorOutcome.CodeRejected(message)
        e is ApiException -> VerifyTwoFactorOutcome.NotEvaluated(
            message,
            code = if (e.statusCode == HTTP_FORBIDDEN) ServerErrorCode.from(e.body) else null,
        )
        else -> VerifyTwoFactorOutcome.ConnectionFailure(message)
    }
}

/**
 * The session a 2xx sign-in carries. Checked before `commitSession`: a refusal there would roll
 * back through `TokenManager.clearTokens` and unbind the account a re-auth is signing back in to.
 */
private fun acceptedSession(result: LoginResult): AcceptedSession {
    val user = result.response.user ?: throw incompleteAuthResponse("user")
    val token = result.response.token ?: throw incompleteAuthResponse("token")
    val refreshToken = result.refreshToken
    if (refreshToken.isNullOrBlank()) {
        Logger.w { "Auth response carried no refresh token; not keeping a session that cannot be renewed" }
        throw MissingRefreshCookieException()
    }
    return AcceptedSession(user, token, refreshToken)
}

// A missing user/token on a 2xx is caught by phase 2's `catch (e: Exception)` (verify) or by
// safeApiCall (login/OAuth) exactly as any other Exception — no caller ever discriminates the
// type, so a plain IllegalStateException carries the same behaviour with no bespoke class to trace.
private fun incompleteAuthResponse(missingField: String): IllegalStateException {
    Logger.w { "Auth response was missing '$missingField'" }
    return IllegalStateException(INCOMPLETE_AUTH_MESSAGE)
}

private class AcceptedSession(val user: User, val accessToken: String, val refreshToken: String)
