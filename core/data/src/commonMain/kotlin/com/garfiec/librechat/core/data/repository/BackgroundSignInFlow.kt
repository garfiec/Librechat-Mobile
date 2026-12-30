package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.accountTransitions
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.integration.BackgroundSignInFailure
import com.garfiec.librechat.core.model.integration.BackgroundSignInFlowState
import com.garfiec.librechat.core.model.integration.BackgroundSignInStatus
import com.garfiec.librechat.core.model.mcp.McpOAuthErrorCode
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * One screen's sign-in for background runs: the server's status, asked only while its config
 * advertises the feature, and a try from start to outcome. A ViewModel creates it in its own [scope];
 * an account switch resets it.
 */
class BackgroundSignInFlow(
    private val repository: BackgroundSignInRepository,
    private val configRepository: ConfigRepository,
    activeAccountProvider: ActiveAccountProvider,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(BackgroundSignInFlowState())
    val state: StateFlow<BackgroundSignInFlowState> = _state.asStateFlow()

    private var statusJob: Job? = null
    private var actionJob: Job? = null
    private var cooldownJob: Job? = null
    private var failuresInARow = 0

    /** `connectedAt` when the sign-in started: a refresh while its page is open can already read the new one. */
    private var connectedBefore = 0L

    private val isOffered: Boolean get() = configRepository.startupConfig.value?.backgroundSignIn == true

    init {
        scope.launch {
            configRepository.startupConfig.map { it?.backgroundSignIn == true }.distinctUntilChanged().collect { offered ->
                _state.update { it.copy(offered = offered) }
                if (offered) refresh()
            }
        }
        scope.launch {
            activeAccountProvider.accountTransitions().collect {
                listOf(statusJob, actionJob, cooldownJob).forEach { job -> job?.cancel() }
                failuresInARow = 0
                _state.value = BackgroundSignInFlowState(offered = isOffered)
                refresh()
            }
        }
    }

    /** Reads the status again, on every return to the screen. */
    fun refresh() {
        if (!isOffered) return
        statusJob?.cancel()
        statusJob = scope.launch { readStatus() }
    }

    /** [refresh], for a caller that needs the answer; null when it wasn't read or isn't offered. */
    suspend fun readStatus(): BackgroundSignInStatus? {
        if (!isOffered) return null
        val status = (repository.status() as? Result.Success)?.data
        _state.update { if (status != null) it.copy(status = status, statusFailed = false) else it.copy(statusFailed = true) }
        return status
    }

    fun signIn() {
        val current = _state.value
        if (current.busy || current.coolingDown || current.signIn != null) return
        connectedBefore = current.status?.connectedAt ?: 0
        _state.update { it.copy(busy = true, failure = null, browserUrl = null) }
        actionJob = scope.launch {
            val result = repository.start()
            _state.update { it.copy(busy = false, signIn = (result as? Result.Success)?.data) }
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
    fun onOutcome(outcome: McpOAuthOutcome) {
        _state.update { it.copy(signIn = null, busy = true) }
        statusJob?.cancel()
        actionJob = scope.launch {
            val status = readStatus()
            _state.update { it.copy(busy = false) }
            when {
                status?.connected == true && (status.connectedAt ?: 0) > connectedBefore -> {
                    failuresInARow = 0
                    _state.update { it.copy(justSignedIn = true) }
                }
                outcome is McpOAuthOutcome.Error -> when (outcome.code) {
                    RATE_LIMITED -> tooManyTries(null)
                    McpOAuthErrorCode.BACKGROUND_NOT_STORED -> fail(BackgroundSignInFailure.NOT_STORED)
                    McpOAuthErrorCode.PAGE_NOT_LOADED, McpOAuthErrorCode.INSECURE_CONNECTION, null ->
                        fail(BackgroundSignInFailure.PAGE_NOT_LOADED)
                    else -> fail(BackgroundSignInFailure.INTERRUPTED)
                }
                // Reported stored, but the status says otherwise. An unread status shows as statusFailed.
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
        _state.update { it.copy(failure = failure, browserUrl = browserUrl) }
    }

    /** Holds [signIn] for the server's window: tries past the limit earn a ban that also ends the login. */
    private suspend fun tooManyTries(retryAfterSeconds: Long?) {
        cooldownJob?.cancel()
        cooldownJob = scope.launch {
            _state.update { it.copy(coolingDown = true) }
            delay((retryAfterSeconds ?: DEFAULT_COOLDOWN_SECONDS).seconds)
            _state.update { it.copy(coolingDown = false) }
        }
        fail(BackgroundSignInFailure.TOO_MANY_TRIES)
    }

    fun dismissFailure() {
        _state.update { it.copy(failure = null, browserUrl = null) }
    }

    fun consumeSignedIn() {
        _state.update { it.copy(justSignedIn = false) }
    }

    private companion object {
        const val TOO_MANY_REQUESTS = 429

        /** Upstream `ErrorTypes.AUTH_RATE_LIMITED`. */
        const val RATE_LIMITED = "auth_rate_limited"

        /** Upstream's default `LOGIN_WINDOW`; the callback's redirect carries no `Retry-After`. */
        const val DEFAULT_COOLDOWN_SECONDS = 300L
    }
}
