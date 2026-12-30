package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.accountTransitions
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.BackgroundSignInRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.integration.BackgroundSignInRuns
import com.garfiec.librechat.core.model.integration.BackgroundSignInStatus
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.garfiec.librechat.core.ui.mcp.McpOAuthNavigationGate
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Settings › Account › "Background sign-in" (0.9.0-rc1, upstream `BackgroundSignIn.tsx`): the single
 * sign-on kept for runs that act for the user while they are away. The status is asked only while the
 * server advertises it, and the row shows only when the status says this user may store one.
 */
class BackgroundSignInViewModel(
    private val repository: BackgroundSignInRepository,
    private val configRepository: ConfigRepository,
    activeAccountProvider: ActiveAccountProvider,
) : ViewModel() {

    private data class Known(val status: BackgroundSignInStatus? = null, val failed: Boolean = false)

    private val known = MutableStateFlow(Known())
    private val actions = MutableStateFlow(BackgroundSignInUiState())
    private var statusJob: Job? = null
    private var actionJob: Job? = null
    private var cooldownJob: Job? = null
    private var failuresInARow = 0

    /** `connectedAt` when the sign-in started: a refresh while its page is open can already read the new one. */
    private var connectedBefore = 0L

    private val offered = configRepository.startupConfig.map { it?.backgroundSignIn == true }.distinctUntilChanged()

    val uiState: StateFlow<BackgroundSignInUiState> = combine(offered, known, actions) { offered, known, action ->
        val status = known.status
        action.copy(
            visible = offered && (known.failed || status?.enabled == true),
            status = when {
                known.failed -> BackgroundSignInRowStatus.LOAD_FAILED
                status?.connected == true -> BackgroundSignInRowStatus.ACTIVE
                else -> BackgroundSignInRowStatus.NOT_SIGNED_IN
            },
            uses = status?.runs.orEmpty().mapNotNull(::useOf).sorted(),
            expiresAt = status?.expiresAt?.let { Instant.fromEpochMilliseconds(it).toString() },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BackgroundSignInUiState())

    init {
        viewModelScope.launch { offered.collect { if (it) refresh() } }
        viewModelScope.launch {
            activeAccountProvider.accountTransitions().collect {
                listOf(statusJob, actionJob, cooldownJob).forEach { job -> job?.cancel() }
                failuresInARow = 0
                known.value = Known()
                actions.value = BackgroundSignInUiState()
                refresh()
            }
        }
    }

    /** Reads the status again: when the page opens, on every return to it, and the row's Retry. */
    fun refresh() {
        if (configRepository.startupConfig.value?.backgroundSignIn != true) return
        statusJob?.cancel()
        statusJob = viewModelScope.launch { readStatus() }
    }

    private suspend fun readStatus(): BackgroundSignInStatus? {
        val status = (repository.status() as? Result.Success)?.data
        known.update { if (status != null) Known(status) else it.copy(failed = true) }
        return status
    }

    fun signIn() {
        val action = actions.value
        if (action.busy || action.coolingDown || action.signIn != null) return
        connectedBefore = known.value.status?.connectedAt ?: 0
        actions.update { it.copy(busy = true, failure = null, browserUrl = null) }
        actionJob = viewModelScope.launch {
            val result = repository.start()
            actions.update { it.copy(busy = false, signIn = (result as? Result.Success)?.data) }
            if (result is Result.Error) {
                val refusal = (result.exception as? ApiException)?.takeIf { it.statusCode == TOO_MANY_REQUESTS }
                if (refusal != null) tooManyTries(refusal.retryAfterSeconds) else fail(BackgroundSignInFailure.START_FAILED)
            }
        }
    }

    /**
     * The sign-in page ended. The server's status decides whether a sign-in was stored, however it
     * ended: a page can be closed just after the callback ran, and a refused renewal leaves the
     * earlier sign-in connected, so only a later `connectedAt` counts.
     */
    fun onSignInOutcome(outcome: McpOAuthOutcome) {
        actions.update { it.copy(signIn = null, busy = true) }
        statusJob?.cancel()
        actionJob = viewModelScope.launch {
            val status = readStatus()
            actions.update { it.copy(busy = false) }
            when {
                status?.connected == true && (status.connectedAt ?: 0) > connectedBefore -> {
                    failuresInARow = 0
                    actions.update { it.copy(justSignedIn = true) }
                }
                outcome is McpOAuthOutcome.Error -> when (outcome.code) {
                    RATE_LIMITED -> tooManyTries(null)
                    McpOAuthNavigationGate.BACKGROUND_NOT_STORED -> fail(BackgroundSignInFailure.NOT_STORED)
                    McpOAuthNavigationGate.PAGE_NOT_LOADED, McpOAuthNavigationGate.INSECURE_CONNECTION, null ->
                        fail(BackgroundSignInFailure.PAGE_NOT_LOADED)
                    else -> fail(BackgroundSignInFailure.INTERRUPTED)
                }
                // Reported stored, but the status says otherwise. An unread status says so on the row.
                outcome == McpOAuthOutcome.Success && status != null -> fail(BackgroundSignInFailure.NOT_STORED)
            }
        }
    }

    private suspend fun fail(failure: BackgroundSignInFailure) {
        failuresInARow++
        val offerBrowser = when (failure) {
            BackgroundSignInFailure.PAGE_NOT_LOADED -> true
            BackgroundSignInFailure.NOT_STORED, BackgroundSignInFailure.INTERRUPTED -> failuresInARow > 1
            BackgroundSignInFailure.TOO_MANY_TRIES, BackgroundSignInFailure.START_FAILED -> false
        }
        val browserUrl = if (offerBrowser) repository.webPageUrl() else null
        actions.update { it.copy(failure = failure, browserUrl = browserUrl) }
    }

    /** Holds Sign in for the server's window: tries past the limit earn a ban that also ends the login. */
    private suspend fun tooManyTries(retryAfterSeconds: Long?) {
        cooldownJob?.cancel()
        cooldownJob = viewModelScope.launch {
            actions.update { it.copy(coolingDown = true) }
            delay((retryAfterSeconds ?: DEFAULT_COOLDOWN_SECONDS).seconds)
            actions.update { it.copy(coolingDown = false) }
        }
        fail(BackgroundSignInFailure.TOO_MANY_TRIES)
    }

    fun dismissFailure() {
        actions.update { it.copy(failure = null, browserUrl = null) }
    }

    fun requestRemove() {
        actions.update { it.copy(confirmingRemove = true, removeFailed = false) }
    }

    fun confirmRemove() {
        if (actions.value.removing) return
        actions.update { it.copy(removing = true, removeFailed = false) }
        actionJob = viewModelScope.launch {
            val removed = repository.remove() is Result.Success
            actions.update { it.copy(removing = false, confirmingRemove = !removed, removeFailed = !removed) }
            refresh()
        }
    }

    /** The dialog's Cancel; ignored while the request is out, as it can't be taken back. */
    fun dismissRemove() {
        if (actions.value.removing) return
        actions.update { it.copy(confirmingRemove = false, removeFailed = false) }
    }

    fun consumeSignedIn() {
        actions.update { it.copy(justSignedIn = false) }
    }

    private companion object {
        const val TOO_MANY_REQUESTS = 429

        /** Upstream `ErrorTypes.AUTH_RATE_LIMITED`. */
        const val RATE_LIMITED = "auth_rate_limited"

        /** Upstream's default `LOGIN_WINDOW`; the callback's redirect carries no `Retry-After`. */
        const val DEFAULT_COOLDOWN_SECONDS = 300L

        fun useOf(run: String): BackgroundSignInUse? = when (run) {
            BackgroundSignInRuns.AUTOMATIONS -> BackgroundSignInUse.AUTOMATIONS
            BackgroundSignInRuns.CHANNELS -> BackgroundSignInUse.CHANNELS
            BackgroundSignInRuns.API_KEYS -> BackgroundSignInUse.API_KEYS
            else -> null
        }
    }
}
