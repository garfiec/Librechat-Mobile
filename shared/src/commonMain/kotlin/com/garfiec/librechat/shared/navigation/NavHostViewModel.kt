package com.garfiec.librechat.shared.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.extensions.serverHostLabel
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.AccountTransition
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.accountTransitions
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.data.datastore.AccountEntry
import com.garfiec.librechat.core.data.datastore.AccountRoster
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.gate.GateAccess
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BackgroundTaskRepository
import com.garfiec.librechat.core.data.repository.BannerRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EndpointTokenRepository
import com.garfiec.librechat.core.data.repository.FailoverResult
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.ResumePinStore
import com.garfiec.librechat.core.data.repository.ToolFavoritesRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.data.util.ForegroundRoleRefresh
import com.garfiec.librechat.core.data.util.SessionTaskRunner
import com.garfiec.librechat.core.model.Banner
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.core.network.client.AccountReadyGate
import com.garfiec.librechat.core.network.client.AuthGate
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.garfiec.librechat.core.network.client.SessionEndReason
import com.garfiec.librechat.core.network.client.SessionHealth
import com.garfiec.librechat.core.network.client.TokenManager
import com.garfiec.librechat.feature.conversations.drawer.AccountUiModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * An unannounced sign-out, or a ban. [accountLabel] is blank when the account can't be named;
 * [switchedTo] is the account the app moved to instead of signing out, or null when it routed to
 * sign-in. [banned] marks a ban, which moves nothing: the user stays where they are until the server
 * ends the session itself.
 */
data class SessionExpiredNotice(
    val accountLabel: String,
    val switchedTo: String? = null,
    val banned: Boolean = false,
)

/** A shortcut deep link targeting another signed-in account, waiting for confirmation. */
data class DeepLinkSwitchOffer(
    val accountId: String,
    val serverHost: String,
    val accountLabel: String,
    val target: androidx.navigation3.runtime.NavKey,
)

/** Where a session change sends the app. */
sealed interface SessionRoute {
    data object SignIn : SessionRoute

    /** Sign-in for the active account, still bound but without a session (expired, signed out to
     *  sign in again or set up 2FA): its Login, never the server screen, whose Connect detaches it. */
    data object SignInActiveAccount : SessionRoute

    /** The chat of the account now active. */
    data object Chat : SessionRoute

    /**
     * The server requires 2FA setup before this account may go on (v0.8.9-rc1); its session has
     * already been ended. [tempToken] is the setup credential.
     */
    data class TwoFactorSetup(val tempToken: String) : SessionRoute {
        override fun toString(): String = "TwoFactorSetup"
    }
}

/**
 * Navigation-shell ViewModel: auth/session routing, account identity + hygiene, banners, version
 * check, and sidebar mode. The drawer's conversation-list data lives in [com.garfiec.librechat
 * .feature.conversations.drawer.DrawerViewModel] (extracted so `:shared` is nav glue, not a stealth
 * feature module); this VM keeps the account *list* the drawer footer renders, but not the drawer data.
 */
@Suppress("LongParameterList", "TooManyFunctions") // debt: constructor dependencies and shell routing methods
class NavHostViewModel(
    private val authRepository: AuthRepository,
    bannerRepository: BannerRepository,
    private val configRepository: ConfigRepository,
    private val sessionTaskRunner: SessionTaskRunner,
    private val tokenManager: TokenManager,
    private val accountReadyGate: AccountReadyGate,
    private val settingsDataStore: SettingsDataStore,
    private val serverUrlProvider: ServerUrlProvider,
    private val connectivityObserver: ConnectivityObserver,
    private val endpointTokenRepository: EndpointTokenRepository,
    private val toolFavoritesRepository: ToolFavoritesRepository,
    private val fileRepository: FileRepository,
    private val backgroundTaskRepository: BackgroundTaskRepository,
    private val resumePinStore: ResumePinStore,
    private val activeAccountProvider: ActiveAccountProvider,
    private val accountRoster: AccountRoster,
    private val accountSwitcher: AccountSwitcher,
    private val userRepository: UserRepository,
    gateAccess: GateAccess,
    foregroundRefresh: ForegroundRoleRefresh,
) : ViewModel() {

    internal val gateSession =
        GateSessionStateHolder(gateAccess, serverUrlProvider, activeAccountProvider, viewModelScope)

    private val bannerStateHolder =
        BannerStateHolder(bannerRepository, serverUrlProvider, viewModelScope)
    private val versionCheckStateHolder =
        VersionCheckStateHolder(configRepository, settingsDataStore, serverUrlProvider, viewModelScope)

    // Seeded synchronously so first-frame routing (LibreChatNavHost reads isLoggedIn.value once in a
    // LaunchedEffect to redirect to auth) gets the correct value with no flash. The init{} block below
    // re-resolves the same value asynchronously.
    //
    // Usually an in-memory null check, because TokenCacheWarmer decrypts on the IO dispatcher at
    // startKoin — but not guaranteed. The warmer only launches, so when it has not landed this falls
    // through to the store's read-through fallback and pays the keystore build plus two decrypts here,
    // on Main, during first composition. Don't gate the first frame on the warm instead: that hangs a
    // logged-out cold start, which reaches no other entry point on the store.
    private val _isLoggedIn = MutableStateFlow(tokenManager.isAuthenticated)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn.asStateFlow()

    val versionMismatch: StateFlow<VersionMismatchState?> = versionCheckStateHolder.versionMismatch

    val banner: StateFlow<Banner?> = bannerStateHolder.banner

    // The one owner of session-driven routing: nothing else may route on the token store's signal, or
    // it sends the user to auth past a failover. A channel, not the replay-0 signal: a send while no
    // NavHost is composed waits for it.
    private val _sessionRoute = Channel<SessionRoute>(Channel.CONFLATED)
    val sessionRoute: Flow<SessionRoute> = _sessionRoute.receiveAsFlow()

    /** The unannounced sign-out or ban to report, or null when there is nothing to report. Set for
     *  [SessionEndReason.EXPIRED] and [SessionEndReason.BANNED] — see [SessionEndReason]. */
    private val _sessionExpiredNotice = MutableStateFlow<SessionExpiredNotice?>(null)
    val sessionExpiredNotice: StateFlow<SessionExpiredNotice?> = _sessionExpiredNotice.asStateFlow()

    /**
     * True while the ACTIVE account's session is kept but cannot renew — its refresh is being refused
     * by something that is not LibreChat (see [SessionHealth]). Every request is 401ing meanwhile, so
     * the shell shows a banner with the one action that helps: [signInAgain]. Scoped to the active
     * account the way the expiry signal is: a straggler block on a switched-away account must not
     * banner the live one, and a switch clears it by itself.
     */
    val sessionRenewalBlocked: StateFlow<Boolean> =
        combine(tokenManager.sessionHealth, activeAccountProvider.state) { health, account ->
            val blocked = health as? SessionHealth.RenewalBlocked ?: return@combine false
            val activeId = (account as? AccountState.Resolved)?.id?.value
            blocked.accountId == null || blocked.accountId == activeId
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /**
     * The active server's host while the refresh on return to the app is slow (the shell's
     * "Reconnecting to …" banner, which clears itself); null otherwise.
     */
    val reconnectingTo: StateFlow<String?> =
        foregroundRefresh.reconnecting
            .map { slow -> if (slow) serverUrlProvider.getBaseUrl().serverHostLabel() else null }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * The user's answer to [sessionRenewalBlocked]: end the active session and go to sign-in. Not
     * the hard-expiry path — no failover and no "signed out" dialog, because the user asked for THIS
     * account and chose this. The roster entry and cached data stay, so signing back in restores
     * everything, as it does after an expiry. Under [sessionDecision] so a concurrent expiry report
     * cannot fail over from underneath it.
     */
    fun signInAgain() {
        viewModelScope.launch { endActiveSessionForSignIn() }
    }

    /**
     * Ends the active account's session and routes to sign-in, for a sign-out the user chose for THIS
     * account: no failover to another signed-in account and no "signed out" dialog. The roster entry
     * and cached data stay, so signing back in restores everything. Does nothing when [stillApplies],
     * read under [sessionDecision], says the session it was asked for is gone.
     */
    private suspend fun endActiveSessionForSignIn(stillApplies: () -> Boolean = { true }) =
        sessionDecision.withLock<Unit> {
            if (!stillApplies()) return@withLock
            termsRequirement.clear()
            tokenManager.endSessionForReauth(activeAccountId())
            sessionRevision.update { it + 1 }
            // Lowered before the route event goes out, as in [onSessionEnded].
            _isLoggedIn.value = false
            _sessionRoute.trySend(SessionRoute.SignInActiveAccount)
        }

    /**
     * The user declined the required terms. Upstream signs out; here that is this account only, as
     * [signInAgain] does: a failover would move the user onto another account they didn't pick, and
     * the declining account has to sign in (and accept) again before it can write. The server-side
     * session is revoked first, best-effort, while the slot still holds the credential to revoke it.
     */
    fun declineTerms() {
        if (!_isLoggedIn.value) return
        // The account that declined. An expiry that fails over during the revoke call moves the active
        // pointer; ending "the active account" after that would sign out an account that agreed to nothing.
        val declining = activeAccountId()
        // Undispatched so the in-flight flag is set before this returns: a second tap sees it.
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            termsRequirement.decline(
                revoke = { authRepository.revokeActiveSession(latchExpiryReport = true) },
                // Skipped when an expiry already ended it or a failover moved off the declining account.
                endSession = {
                    endActiveSessionForSignIn { _isLoggedIn.value && activeAccountId() == declining }
                },
            )
        }
    }

    // Re-reads which roster accounts still hold a session. The roster does not change on a hard
    // expiry (the entry stays, only its token slot empties), so the account list has to be told.
    private val sessionRevision = MutableStateFlow(0)

    // Serializes the cold-start route with expiry handling. Both read the active account and may fail
    // over from it; interleaved, one acts on the account the other has already left.
    private val sessionDecision = Mutex()

    // The account the last failover landed on. An expiry handled while it is active and still live was
    // reported for the account it replaced. Guarded by [sessionDecision].
    private var failoverTarget: String? = null

    // The account a ban was last announced for. Every request to a ban-checked route reports the ban
    // again, so without this the dialog would come back each time the user dismissed it.
    private var banAnnouncedFor: String? = null

    /**
     * Whether the active account still has to accept the terms. The NavHost opens the Terms screen
     * from it and clears it on acceptance. Declared before init{}: the auth-gate collector launched
     * there can run at once.
     */
    val termsRequirement = TermsRequirementStateHolder(::activeAccountId)

    fun dismissSessionExpiredNotice() {
        _sessionExpiredNotice.value = null
    }

    // The live identity for the NavHost's account hygiene (Coil cache clear + back-stack reset on
    // an account flip). Exposed as STATE rather than a transition flow so the UI can persist the
    // identity it last ran hygiene for and catch up after Activity recreation or process death — a
    // cold transition flow restarted in that gap would silently swallow a flip that landed mid-gap.
    val accountState: StateFlow<AccountState> = activeAccountProvider.state

    /** The active account's server, for UI loading what the server serves (provider art). */
    val serverUrl: StateFlow<String?> = configRepository.serverUrl
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // The signed-in accounts for the drawer chip + switcher sheet: active entry first, the rest by
    // recency (matching "switch to most-recently-active" on remove). Account identity + switching
    // stay in the nav shell; only the drawer *renders* this list ([AccountUiModel] lives with the
    // drawer feature, hence the cross-module type reference).
    val accounts: StateFlow<List<AccountUiModel>> =
        combine(
            accountRoster.entriesFlow(),
            activeAccountProvider.state,
            sessionRevision,
        ) { entries, accountState, _ ->
            val activeId = (accountState as? AccountState.Resolved)?.id?.value
            entries
                .sortedWith(
                    compareByDescending<AccountEntry> { it.accountId == activeId }
                        .thenByDescending { it.lastActiveAt },
                )
                .map { entry ->
                    val needsSignIn = !accountSwitcher.hasSession(entry.accountId)
                    AccountUiModel(
                        accountId = entry.accountId,
                        displayLabel = entry.displayLabel,
                        serverHost = entry.serverUrl.serverHostLabel(),
                        // The server hands back a RELATIVE `/images/…` path, which Coil has
                        // no fetcher for — it fails before issuing a request, and the slot
                        // draws nothing. Resolved here rather than at seed time so the
                        // persisted entry keeps what the server actually sent, and a
                        // re-pointed server URL heals on the next read.
                        avatarUrl = resolveAvatarUrl(entry.avatarUrl, entry.serverUrl),
                        isActive = entry.accountId == activeId,
                        serverIconUrl = entry.serverIconUrl,
                        needsSignIn = needsSignIn,
                        needsTwoFactorSetup = needsSignIn && accountSwitcher.needsTwoFactorSetup(entry.accountId),
                    )
                }
        }
            // hasSession reads a non-active account's slot through the encrypted store.
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Seeded `null` (= "not resolved yet") and warmed up by the Eagerly-started collector, never a
    // synchronous read — Koin instantiates the VM on the Main thread. The nullable seed lets
    // TabletLayout distinguish "unknown" from "closed" so it can snap to the persisted state on
    // first resolution instead of animating false -> true (a visible sidebar jump on every tablet
    // cold start).
    val tabletSidebarOpen: StateFlow<Boolean?> = settingsDataStore.tabletSidebarOpen
        .map<Boolean, Boolean?> { it }
        .stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            null,
        )

    val tabletSidebarGestureEnabled: StateFlow<Boolean> = settingsDataStore.tabletSidebarGestureEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val accountSwitch = AccountSwitchStateHolder(
        scope = viewModelScope,
        accounts = accounts,
        isLoggedIn = isLoggedIn,
        isLoggedInNow = { _isLoggedIn.value },
        switchAccount = accountSwitcher::switch,
        // A refusal can mean the row was stale: a straggler request's hard expiry empties a
        // non-active slot without any signal, so the list still showed it signed in. Re-read it,
        // or the tap does nothing and the row never says why.
        onSwitchRefused = { sessionRevision.update { it + 1 } },
        // A switch from a sign-in screen: enter the app on the account, as a failover does. Under
        // [sessionDecision], and only while it still holds a session, so an expiry handled
        // meanwhile keeps the user at sign-in.
        enterSwitchedAccount = {
            sessionDecision.withLock {
                val active = activeAccountId()
                if (!_isLoggedIn.value && active != null && accountSwitcher.hasSession(active)) {
                    // As after a failover: an expiry still in flight from the signed-out account
                    // must not sign this one out.
                    failoverTarget = active
                    _isLoggedIn.value = true
                    sessionRevision.update { it + 1 }
                    // The flip's own back-stack reset does not leave the sign-in flow.
                    _sessionRoute.trySend(SessionRoute.Chat)
                }
            }
        },
    )

    /** The other signed-in accounts a sign-in screen offers to switch to; see [AccountSwitchStateHolder]. */
    val signInEscapeAccounts: StateFlow<List<AccountUiModel>> = accountSwitch.signInEscape

    /** Whether the sign-in screens offer [signInEscapeAccounts]. */
    val signInEscapeAvailable: StateFlow<Boolean> = signInEscapeAccounts
        .map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    init {
        @Suppress("TooGenericExceptionCaught") // a failed startup check must not crash the root ViewModel
        viewModelScope.launch {
            try {
                // Wait for the server URL's async warm-up before any startup network work, so a
                // logged-in cold start can't fire requests (auth check, version/config fetch,
                // session tasks) at an empty base URL while ServerDataStore is still resolving.
                serverUrlProvider.awaitBaseUrl()
                // Wait for the roster seed to reconcile the token mirror to the durable active pointer
                // before deciding the route. The synchronous _isLoggedIn seed above reads the raw
                // (possibly crash-diverged) mirror; without this gate a divergence would flash the
                // wrong screen. The gate's seed also drives the server URL, so this is ordered first.
                accountReadyGate.awaitReady()
                val loggedIn = sessionDecision.withLock { resolveStartupSession() }
                if (loggedIn) {
                    // Upgrade safety net: establish the active account before any tenant reads/writes
                    // when an already-logged-in user came from a pre-tenancy build (no login fires).
                    // Isolate its failure: restore does a live getUser() on the upgrade path, and a
                    // transient error (e.g. offline first launch) must not also skip the version check
                    // and session tasks below — those are independent of account resolution.
                    val accountResolved = tryRestoreAccount()
                    versionCheckStateHolder.checkBackendVersion()
                    // Session tasks for the cold-start case (role fetch, tag refresh,
                    // favorites sync). Runs on the application scope so tasks outlive
                    // this VM's scope. Fresh logins fire these from AuthRepositoryImpl.
                    sessionTaskRunner.runAll()
                    checkTermsAcceptance()
                    // Offline-upgrade recovery: getUser() couldn't run, so the account is unresolved and
                    // every tenant read is empty for an otherwise logged-in user. Re-attempt when
                    // connectivity returns instead of stranding them until a manual relaunch.
                    if (!accountResolved) retryAccountRestoreOnReconnect()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Failed to check auth state on init" }
            }
        }
        bannerStateHolder.fetchBanner()
        // A dead session has to lower the flag, not just navigate: the 401 path produces no
        // [AccountTransition.Ended], so without this the flag stays true for the rest of the process
        // and the first-frame routing after an Activity recreation still believes the user is signed in.
        viewModelScope.launch {
            tokenManager.sessionExpiredFlow.collect { reason ->
                if (reason == SessionEndReason.BANNED) onBanned() else onSessionEnded(reason)
            }
        }
        // Required steps the server reports (v0.8.9-rc1). A state, not an event, so a gate raised
        // by a background request or a refresh before this VM existed is still acted on.
        viewModelScope.launch {
            tokenManager.authGate.filterNotNull().collect { gate -> onAuthGate(gate) }
        }
        // The active account changed underneath this Activity-scoped VM (switch / add-completion /
        // remove → Switched; remove-last → Ended; plain logout also lands here as Ended, where the
        // clears below just repeat logout()'s — idempotent). This is the nav/session half of the
        // reset; the drawer half (conversation list, tags, projects) runs in DrawerViewModel against
        // its own independent accountTransitions() subscription.
        viewModelScope.launch {
            activeAccountProvider.accountTransitions().collect { transition ->
                // The requirement belonged to the account just left; a switch re-checks below.
                termsRequirement.clear()
                endpointTokenRepository.clear()
                // Tool favorites are process-lifetime in-memory state, and refresh() deliberately
                // keeps the old set on any non-404 error, so without this drop a flaky incoming
                // server would keep rendering the previous account's pins in the tool picker.
                toolFavoritesRepository.clear()
                // Same singleton-state hazard: the usage-hold probe verdict describes the server
                // being left, and carrying its 404 over suppresses the queued-attachment TTL touch
                // on the incoming one, whose files the reaper then collects out from under a send.
                fileRepository.clear()
                // Same again for the background-tasks route: its latched 404 is the old server's.
                backgroundTaskRepository.clear()
                // A resume pin names another account's run; keeping it would replay that
                // account's agent/tool config into a resume on this one.
                resumePinStore.clear()
                // Reseed the in-memory config from the (already-flipped) server's own srv:-keyed
                // cache; other servers' caches stay for their retained accounts.
                configRepository.reloadForActiveServer()
                if (transition is AccountTransition.Switched) {
                    // The switch path never runs the login-side session machinery
                    // (AuthRepositoryImpl fires these on sign-in; logout/re-auth via onAuthComplete)
                    // so the incoming account's session state is fetched here.
                    // Drop the outgoing account's banner before fetching: until this request
                    // lands, the previous server's banner would render over the new one.
                    bannerStateHolder.clearForAccountChange()
                    bannerStateHolder.fetchBanner()
                    versionCheckStateHolder.checkBackendVersion()
                    sessionTaskRunner.runAll()
                    checkTermsAcceptance()
                } else if (transition is AccountTransition.Ended) {
                    // The last account signed out (plain logout, or remove-last): mark logged-out so
                    // first-frame routing is correct. Nav-to-auth itself rides the session-expired
                    // signal emitted by the teardown.
                    _isLoggedIn.value = false
                    // The banner belongs to the server just signed out of; the auth screens only
                    // hide it, so without this it reappears the moment the next login navigates.
                    bannerStateHolder.clearForAccountChange()
                }
            }
        }
    }

    private val sharedLinks = SharedLinkStateHolder(
        scope = viewModelScope,
        activeAccountProvider = activeAccountProvider,
        isLoggedIn = { isLoggedIn.value },
        rosterEntries = { accountRoster.snapshot().entries },
        hasSession = accountSwitcher::hasSession,
        switchAccount = accountSwitcher::switch,
        // A refusal means the row was stale: re-read which accounts still hold a session.
        onSwitchRefused = { sessionRevision.update { it + 1 } },
        ioDispatcher = Dispatchers.IO,
    )

    val sharedLinkOffer: StateFlow<SharedLinkRoute.OfferSwitch?> = sharedLinks.offer

    /** Shared links handed to the browser after an account refused the switch. */
    val browserLinks: Flow<String> = sharedLinks.browserLinks

    /** See [SharedLinkStateHolder.route]. */
    suspend fun routeSharedLink(url: String): SharedLinkRoute = sharedLinks.route(url)

    fun offerSharedLinkSwitch(offer: SharedLinkRoute.OfferSwitch) = sharedLinks.offerSwitch(offer)

    fun dismissSharedLinkOffer() = sharedLinks.dismissOffer()

    /** See [SharedLinkStateHolder.acceptSwitch]. */
    fun acceptSharedLinkSwitch() = sharedLinks.acceptSwitch()

    /** See [SharedLinkStateHolder.takePendingSharedChat]. Call on every account flip. */
    fun takePendingSharedChat(accountId: String?): String? = sharedLinks.takePendingSharedChat(accountId)

    private var pendingDeepLinkTarget: Pair<String, androidx.navigation3.runtime.NavKey>? = null
    private val _deepLinkSwitchOffer = MutableStateFlow<DeepLinkSwitchOffer?>(null)
    private val _deepLinkSwitchInProgress = MutableStateFlow(false)
    private val _deepLinkSwitchCancelled = MutableStateFlow(0)

    /** A shortcut deep link targeting another signed-in account, awaiting user confirmation. */
    val deepLinkSwitchOffer: StateFlow<DeepLinkSwitchOffer?> = _deepLinkSwitchOffer.asStateFlow()

    /** True while an accepted cross-account deep-link switch is actively switching accounts. */
    val deepLinkSwitchInProgress: StateFlow<Boolean> = _deepLinkSwitchInProgress.asStateFlow()

    /** Increments when the user explicitly dismisses a deep-link switch offer or the switch fails. */
    val deepLinkSwitchCancelled: StateFlow<Int> = _deepLinkSwitchCancelled.asStateFlow()

    fun offerDeepLinkSwitch(accountId: String, target: androidx.navigation3.runtime.NavKey) {
        viewModelScope.launch { tryOfferDeepLinkSwitch(accountId, target) }
    }

    /**
     * Checks whether [accountId] is a live signed-in account and, if so, posts the switch
     * confirmation dialog and returns `true`; returns `false` when the account is missing or
     * signed out so callers can fall back immediately.
     */
    suspend fun tryOfferDeepLinkSwitch(accountId: String, target: androidx.navigation3.runtime.NavKey): Boolean {
        val entry = accountRoster.snapshot().entries.firstOrNull { it.accountId == accountId } ?: return false
        val live = kotlinx.coroutines.withContext(Dispatchers.IO) { accountSwitcher.hasSession(accountId) }
        if (!live) return false
        val accountLabel = entry.displayLabel.takeIf { it.isNotBlank() } ?: entry.serverUrl.serverHostLabel()
        _deepLinkSwitchOffer.value = DeepLinkSwitchOffer(
            accountId = accountId,
            serverHost = entry.serverUrl.serverHostLabel(),
            accountLabel = accountLabel,
            target = target,
        )
        return true
    }

    fun dismissDeepLinkSwitchOffer() {
        _deepLinkSwitchOffer.value = null
        _deepLinkSwitchCancelled.update { it + 1 }
    }

    fun acceptDeepLinkSwitch() {
        val offer = _deepLinkSwitchOffer.value ?: return
        _deepLinkSwitchInProgress.value = true
        _deepLinkSwitchOffer.value = null
        pendingDeepLinkTarget = offer.accountId to offer.target
        viewModelScope.launch {
            try {
                if (!accountSwitcher.switch(offer.accountId)) {
                    pendingDeepLinkTarget = null
                    _deepLinkSwitchCancelled.update { it + 1 }
                    sessionRevision.update { it + 1 }
                }
            } finally {
                _deepLinkSwitchInProgress.value = false
            }
        }
    }

    /** Returns the deep-link target queued for [accountId] on an account flip, clearing it either way. */
    fun takePendingDeepLinkTarget(accountId: String?): androidx.navigation3.runtime.NavKey? {
        val pending = pendingDeepLinkTarget ?: return null
        pendingDeepLinkTarget = null
        return pending.second.takeIf { accountId != null && pending.first == accountId }
    }

    /** Switch the active account (no-op for the already-active one). Post-switch refresh and the
     *  back-stack reset ride on the [accountTransitions] collectors, not this call. An account whose
     *  session has expired is not switched to, since every request on it would 401. From a sign-in
     *  screen the switch also enters the app, as a failover does. */
    fun switchAccount(accountId: String) {
        viewModelScope.launch { accountSwitch.switchTo(accountId) }
    }

    /**
     * The cold-start route. The active account's session may have died while another one is still
     * live (it expired with the app closed, or before failover existed): start on the live one rather
     * than at sign-in. Runs under [sessionDecision], since the startup requests of a dead account
     * report its expiry through [onSessionEnded] at the same time.
     */
    private suspend fun resolveStartupSession(): Boolean {
        if (authRepository.isLoggedIn()) {
            _isLoggedIn.value = true
            return true
        }
        // Signed out to set up 2FA, not expired: stay on it, at its sign-in, which runs the setup again.
        if (accountSwitcher.awaitsTwoFactorSetup(activeAccountId())) {
            _isLoggedIn.value = false
            _sessionRoute.trySend(SessionRoute.SignInActiveAccount)
            return false
        }
        // Read before the failover moves the active pointer off the expired account.
        val expiredLabel = expiredAccountLabel().orEmpty()
        val switched = accountSwitcher.failOverFromActive() as? FailoverResult.Switched
        _isLoggedIn.value = switched != null
        // The first frame routed to the server screen; an expired account that is still bound signs
        // in again from its own sign-in screen.
        if (switched == null && activeAccountId() != null) _sessionRoute.trySend(SessionRoute.SignInActiveAccount)
        if (switched != null) {
            failoverTarget = switched.entry.accountId
            _sessionExpiredNotice.value = SessionExpiredNotice(expiredLabel, switchedTo = switched.entry.displayLabel)
            // The first frame already routed to sign-in off the dead account's seed.
            _sessionRoute.trySend(SessionRoute.Chat)
        }
        return switched != null
    }

    private suspend fun onSessionEnded(reason: SessionEndReason) = sessionDecision.withLock<Unit> {
        val wasLoggedIn = _isLoggedIn.value
        // An account signed out for 2FA setup has an empty slot, so its requests settle as expired
        // (a cold start's, say): that is not an expiry, and failing over would leave the account the
        // user has to finish. It goes to sign-in, without the "signed out" notice.
        val awaitsSetup = accountSwitcher.awaitsTwoFactorSetup(activeAccountId())
        val expired = reason == SessionEndReason.EXPIRED && !awaitsSetup
        // Read before the failover moves the active pointer off the expired account.
        val expiredLabel = if (expired) expiredAccountLabel().orEmpty() else null
        val failover = if (expired) accountSwitcher.failOverFromActive() else FailoverResult.NoLiveAccount
        sessionRevision.update { it + 1 }
        if (failover != FailoverResult.ActiveStillLive) termsRequirement.clear()
        when {
            failover is FailoverResult.Switched -> {
                failoverTarget = failover.entry.accountId
                // Another account still holds a session: stay signed in on it. The account flip resets
                // the back stack through the NavHost's account hygiene, as any switch does. Announced
                // even from the sign-in screen: the user is being moved onto an account they didn't pick.
                _isLoggedIn.value = true
                _sessionExpiredNotice.value =
                    SessionExpiredNotice(expiredLabel.orEmpty(), switchedTo = failover.entry.displayLabel)
                // For when the expiry was discovered from the sign-in screen (a cold start on the dead
                // account): the flip's own back-stack reset does not leave the auth flow.
                _sessionRoute.trySend(SessionRoute.Chat)
            }
            // The account a failover just landed on is live, so this reports the one it left: the
            // signal went out before the flip and is only being handled now.
            failover == FailoverResult.ActiveStillLive && activeAccountId() == failoverTarget -> Unit
            else -> {
                // Lowered before the route event goes out: the NavHost reads this flag to keep an
                // account flip racing this signal from routing straight back to chat on a dead session.
                _isLoggedIn.value = false
                // Only announce an expiry to someone the app believed was signed in. A logged-out cold
                // start still fires requests (banners, the drawer); each 401s with no token to refresh
                // and settles as expired, so dropping [wasLoggedIn] puts the dialog on every launch.
                if (expiredLabel != null && wasLoggedIn) {
                    _sessionExpiredNotice.value = SessionExpiredNotice(expiredLabel)
                }
                // A sign-out (logout, remove-last) cleared the active account; an expiry or ban keeps it.
                // A logged-out start already routed a bound account to its sign-in, and the channel is
                // conflated: its 401s must neither overwrite that route nor re-push Login over a server
                // screen the user backed out to.
                when {
                    activeAccountId() == null -> _sessionRoute.trySend(SessionRoute.SignIn)
                    wasLoggedIn -> _sessionRoute.trySend(SessionRoute.SignInActiveAccount)
                }
            }
        }
    }

    /**
     * A step the server requires before the active account may go on.
     *
     * 2FA enrollment ends this account's session (a refresh already did, server-side) and opens
     * setup. It is **not** an expiry: no failover to another signed-in account, which would move the
     * user off the account they have to finish, and no "signed out" dialog. Under [sessionDecision]
     * like the expiry handler, so the two cannot interleave on the active account.
     */
    private suspend fun onAuthGate(gate: AuthGate) = sessionDecision.withLock {
        tokenManager.consumeAuthGate(gate)
        val active = activeAccountId()
        if (gate.accountId != null && gate.accountId != active) return@withLock
        when (gate) {
            is AuthGate.TwoFactorSetupRequired -> {
                // Recorded with the account, so a restart before setup is done still knows why.
                tokenManager.endSessionForReauth(active, forTwoFactorSetup = true)
                sessionRevision.update { it + 1 }
                // Lowered before the route goes out, as in [onSessionEnded].
                _isLoggedIn.value = false
                _sessionRoute.trySend(SessionRoute.TwoFactorSetup(gate.tempToken))
            }
            is AuthGate.TermsNotAccepted -> if (_isLoggedIn.value) termsRequirement.raise(active)
        }
    }

    /**
     * Opens the terms when the deployment requires them (`interface.termsOfService.modalAcceptance`)
     * and this user has not accepted. From v0.8.9-rc1 the server refuses writes until then; on older
     * servers this is the acceptance the web client asks for. Best-effort: a failed read leaves the
     * server's 403 to open the screen later.
     */
    private fun checkTermsAcceptance() {
        // Captured before the reads, so an answer landing after a switch is not applied to the new account.
        val captured = activeAccountId()
        viewModelScope.launch {
            // A sign-in whose identity had not resolved by the call is still this account's check.
            val account = captured ?: activeAccountId()
            val config = configRepository.startupConfig.value ?: configRepository.fetchStartupConfig().let {
                (it as? Result.Success)?.data
            }
            if (config?.interfaceConfig?.termsOfService?.modalAcceptance != true) return@launch
            val terms = userRepository.getTerms() as? Result.Success ?: return@launch
            if (!terms.data.termsAccepted && _isLoggedIn.value) termsRequirement.raise(account)
        }
    }

    /**
     * A ban leaves the user where they are (see [SessionEndReason.BANNED]); if the server ended the
     * session, the next refresh reports EXPIRED and signs out through [onSessionEnded]. Routing to
     * sign-in here would end a session the server may not have ended, and sign-in is ban-checked too.
     * Announced once per account, only to someone signed in (the sign-in form shows the server's
     * own ban message), and never over a notice the user hasn't read yet.
     */
    private suspend fun onBanned() {
        if (!_isLoggedIn.value || _sessionExpiredNotice.value != null) return
        // Empty for a legacy session with no account id, which still needs the once-only guard.
        val accountKey = activeAccountId().orEmpty()
        if (accountKey == banAnnouncedFor) return
        banAnnouncedFor = accountKey
        _sessionExpiredNotice.value = SessionExpiredNotice(expiredAccountLabel().orEmpty(), banned = true)
    }

    private fun activeAccountId(): String? =
        (activeAccountProvider.state.value as? AccountState.Resolved)?.id?.value

    /** Sign an account out on its server and remove it with all its local data. Removing the active
     *  one switches to the most-recently-active survivor, or routes to auth when it was the last. */
    fun removeAccount(accountId: String) {
        viewModelScope.launch { authRepository.removeAccount(accountId) }
    }

    /** Abandon any in-progress add-account flow; no-op when none is pending. Driven by the NavHost
     *  when the add-flow routes leave the back stack (back-out, session expiry, completion). */
    fun cancelPendingAdd() {
        viewModelScope.launch { accountSwitcher.cancelAdd() }
    }

    /** True while an add-account flow is in progress. The NavHost checks this at composition: a
     *  back stack restored after process death can still hold add-flow routes, but the pending
     *  session is memory-only — restored add-mode screens without it would silently target the
     *  LIVE server, so the NavHost strips them. */
    fun hasPendingAdd(): Boolean = accountSwitcher.pendingAdd != null

    /**
     * Attempts the upgrade-path account restore, swallowing transient failures. Returns `true` when the
     * account is resolved (or restore wasn't needed), `false` when a logged-in upgrade user is still
     * unaccounted and should be retried on reconnect. restoreAccountIfNeeded() self-guards, so it is
     * cheap and safe to call repeatedly.
     */
    private suspend fun tryRestoreAccount(): Boolean =
        suspendRunCatching {
            authRepository.restoreAccountIfNeeded()
        }.getOrElse { e ->
            Logger.w(e) { "Account restore failed on cold start; will retry on reconnect" }
            false
        }

    /** The display label of the account whose session just ended, or null when it can't be named —
     *  a legacy pre-tenancy session, or one whose roster entry has already gone. */
    private suspend fun expiredAccountLabel(): String? {
        val activeId = activeAccountId() ?: return null
        return accountRoster.entriesFlow().firstOrNull()
            ?.firstOrNull { it.accountId == activeId }
            ?.displayLabel
    }

    private fun retryAccountRestoreOnReconnect() {
        viewModelScope.launch {
            // Suspends until a connected emission finally resolves the account, then stops collecting.
            // firstOrNull (not first) so a flow that ever completes returns null instead of throwing
            // NoSuchElementException out of this launch.
            val resolved = connectivityObserver.isConnected
                .filter { it }
                .firstOrNull { tryRestoreAccount() } != null
            // Account just resolved: tenant list Flows repopulate reactively via the active-account
            // gate, but the one-shot session fetches (roles / tags / favorites) already ran while empty,
            // so re-run them now that identity and connectivity are both available.
            if (resolved) sessionTaskRunner.runAll()
        }
    }

    fun onAuthComplete() {
        _isLoggedIn.value = true
        sessionRevision.update { it + 1 }
        // The drawer conversation list is refreshed by the nav host alongside this call
        // (DrawerViewModel.refreshConversationsAfterLogin) — accountTransitions() doesn't fire on a
        // login-from-logged-out, so that crossing is wired explicitly there. Session tasks
        // (role fetch, tag refresh, favorites sync) already fired from AuthRepositoryImpl on the
        // preceding login/OAuth/2FA success, so we don't re-run them here.
        bannerStateHolder.fetchBanner()
        versionCheckStateHolder.checkBackendVersion()
        checkTermsAcceptance()
    }

    fun setTabletSidebarOpen(open: Boolean) {
        viewModelScope.launch {
            settingsDataStore.setTabletSidebarOpen(open)
        }
    }

    // Toggles via the StateFlow, not a call-site boolean — Nav3 entry closures can capture stale state.
    fun toggleTabletSidebar() {
        setTabletSidebarOpen(tabletSidebarOpen.value != true)
    }

    fun dismissBanner(bannerId: String) {
        bannerStateHolder.dismissBanner(bannerId)
    }

    fun dismissVersionWarning() {
        versionCheckStateHolder.dismissVersionWarning()
    }

    fun dismissVersionWarningPermanently() {
        versionCheckStateHolder.dismissVersionWarningPermanently()
    }

    fun logout() {
        // Delegate to the account switcher's remove() (via the repository, which first revokes the
        // session server-side): it promotes the most-recently-used survivor — the user stays signed in
        // as that account — or, when this was the last account, tears down to logged-out and emits
        // session-expired to route to auth. Either way the accountTransitions collector above resets
        // this VM's in-memory state (config, sidebar mode, …) for both the Switched and Ended cases
        // (and DrawerViewModel resets the drawer data), so nothing is cleared imperatively here. Not
        // forcing the auth route here is what lets the successor promotion keep the user in the app.
        viewModelScope.launch { authRepository.logout() }
    }
}

/** [accountId] was signed out because its server requires 2FA setup it has not done. */
private suspend fun AccountSwitcher.awaitsTwoFactorSetup(accountId: String?): Boolean =
    accountId != null && needsTwoFactorSetup(accountId)
