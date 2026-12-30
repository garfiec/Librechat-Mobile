package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.accountTransitions
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.BackgroundSignInFlow
import com.garfiec.librechat.core.data.repository.BackgroundSignInRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.integration.BackgroundSignInFlowState
import com.garfiec.librechat.core.model.integration.BackgroundSignInRuns
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Instant

/** The background sign-in, as the schedules list and the editor offer it. Settings › Account manages it. */
class ScheduleSignInViewModel(
    repository: BackgroundSignInRepository,
    configRepository: ConfigRepository,
    activeAccountProvider: ActiveAccountProvider,
    private val userRepository: UserRepository,
) : ViewModel() {

    private val flow = BackgroundSignInFlow(repository, configRepository, activeAccountProvider, viewModelScope)
    private val account = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ScheduleSignInUiState> = combine(flow.state, account) { state, account ->
        ScheduleSignInUiState(
            need = state.need(),
            expiresAt = state.status?.expiresAt?.let(Instant::fromEpochMilliseconds),
            busy = state.busy || state.coolingDown,
            signIn = state.signIn,
            failure = state.failure,
            browserUrl = state.browserUrl,
            account = account,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ScheduleSignInUiState())

    /** Emits each time a sign-in was stored; [consumeSignedIn] acknowledges it. */
    val signedIn: Flow<Unit> = flow.state.map { it.justSignedIn }.distinctUntilChanged().filter { it }.map { }

    init {
        viewModelScope.launch { activeAccountProvider.accountTransitions().collect { account.value = null } }
    }

    fun refresh() = flow.refresh()

    /** Reads the status again after the server refused a run or a save for it: whether to offer Sign in. */
    suspend fun isMissing(): Boolean {
        flow.readStatus()
        return flow.state.value.need() == ScheduleSignInNeed.MISSING
    }

    fun signIn() {
        flow.signIn()
        if (account.value != null) return
        viewModelScope.launch {
            val user = (userRepository.getUser() as? Result.Success)?.data ?: return@launch
            account.value = user.email.ifBlank { user.username }
        }
    }

    fun onSignInOutcome(outcome: McpOAuthOutcome) = flow.onOutcome(outcome)

    fun dismissFailure() = flow.dismissFailure()

    fun consumeSignedIn() = flow.consumeSignedIn()

    private fun BackgroundSignInFlowState.need(): ScheduleSignInNeed {
        val status = status
        return when {
            !offered || statusFailed || status?.enabled != true -> ScheduleSignInNeed.NONE
            BackgroundSignInRuns.AUTOMATIONS !in status.runs -> ScheduleSignInNeed.NONE
            status.connected -> ScheduleSignInNeed.ACTIVE
            else -> ScheduleSignInNeed.MISSING
        }
    }
}
