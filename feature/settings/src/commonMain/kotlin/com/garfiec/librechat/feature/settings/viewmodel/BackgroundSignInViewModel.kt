package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.accountTransitions
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.BackgroundSignInFlow
import com.garfiec.librechat.core.data.repository.BackgroundSignInRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.integration.BackgroundSignInRuns
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant

/**
 * Settings › Account › "Background sign-in" (0.9.0-rc1, upstream `BackgroundSignIn.tsx`): the single
 * sign-on kept for runs that act for the user while they are away. The row shows only when the
 * server's status says this user may store one, or can't be read.
 */
class BackgroundSignInViewModel(
    private val repository: BackgroundSignInRepository,
    configRepository: ConfigRepository,
    activeAccountProvider: ActiveAccountProvider,
) : ViewModel() {

    private data class Removal(val confirming: Boolean = false, val running: Boolean = false, val failed: Boolean = false)

    private val flow = BackgroundSignInFlow(repository, configRepository, activeAccountProvider, viewModelScope)
    private val removal = MutableStateFlow(Removal())
    private var removeJob: Job? = null

    val uiState: StateFlow<BackgroundSignInUiState> = combine(flow.state, removal) { state, removal ->
        val status = state.status
        BackgroundSignInUiState(
            visible = state.offered && (state.statusFailed || status?.enabled == true),
            status = when {
                state.statusFailed -> BackgroundSignInRowStatus.LOAD_FAILED
                status?.connected == true -> BackgroundSignInRowStatus.ACTIVE
                else -> BackgroundSignInRowStatus.NOT_SIGNED_IN
            },
            uses = status?.runs.orEmpty().mapNotNull(::useOf).sorted(),
            expiresAt = status?.expiresAt?.let { Instant.fromEpochMilliseconds(it).toString() },
            busy = state.busy,
            coolingDown = state.coolingDown,
            signIn = state.signIn,
            failure = state.failure,
            browserUrl = state.browserUrl,
            confirmingRemove = removal.confirming,
            removing = removal.running,
            removeFailed = removal.failed,
            justSignedIn = state.justSignedIn,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BackgroundSignInUiState())

    init {
        viewModelScope.launch {
            activeAccountProvider.accountTransitions().collect {
                removeJob?.cancel()
                removal.value = Removal()
            }
        }
    }

    /** Reads the status again: when the page opens, on every return to it, and the row's Retry. */
    fun refresh() = flow.refresh()

    fun signIn() = flow.signIn()

    fun onSignInOutcome(outcome: McpOAuthOutcome) = flow.onOutcome(outcome)

    fun dismissFailure() = flow.dismissFailure()

    fun consumeSignedIn() = flow.consumeSignedIn()

    fun requestRemove() {
        removal.value = Removal(confirming = true)
    }

    fun confirmRemove() {
        if (removal.value.running) return
        removal.update { it.copy(running = true, failed = false) }
        removeJob = viewModelScope.launch {
            val removed = repository.remove() is Result.Success
            removal.value = Removal(confirming = !removed, failed = !removed)
            flow.refresh()
        }
    }

    /** The dialog's Cancel; ignored while the request is out, as it can't be taken back. */
    fun dismissRemove() {
        if (removal.value.running) return
        removal.value = Removal()
    }

    private companion object {
        fun useOf(run: String): BackgroundSignInUse? = when (run) {
            BackgroundSignInRuns.AUTOMATIONS -> BackgroundSignInUse.AUTOMATIONS
            BackgroundSignInRuns.CHANNELS -> BackgroundSignInUse.CHANNELS
            BackgroundSignInRuns.API_KEYS -> BackgroundSignInUse.API_KEYS
            else -> null
        }
    }
}
