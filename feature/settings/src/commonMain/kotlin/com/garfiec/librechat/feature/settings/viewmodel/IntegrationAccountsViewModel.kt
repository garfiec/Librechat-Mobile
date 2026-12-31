package com.garfiec.librechat.feature.settings.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.accountTransitions
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.IntegrationsRepository
import com.garfiec.librechat.core.model.events.runsAgentEvents
import com.garfiec.librechat.core.model.integration.IntegrationAccount
import com.garfiec.librechat.core.model.integration.IntegrationAccountStatuses
import com.garfiec.librechat.core.model.integration.IntegrationFeatures
import com.garfiec.librechat.core.model.integration.IntegrationList
import com.garfiec.librechat.core.model.integration.IntegrationProviders
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Settings › Account's GitHub accounts (0.9.0-rc1, upstream `Integrations/Accounts.tsx`): list,
 * add (an in-app sign-in for pull requests), pick the pull request default, reconnect, disconnect.
 * An account added here serves pull requests; the event connections page adds one for events. A server
 * without the route lists nothing, so the section stays hidden.
 */
class IntegrationAccountsViewModel(
    private val repository: IntegrationsRepository,
    private val eventSetup: EventSetupRepository,
    private val configRepository: ConfigRepository,
    activeAccountProvider: ActiveAccountProvider,
) : ViewModel() {

    private val list = MutableStateFlow<IntegrationList?>(null)
    private val actions = MutableStateFlow(IntegrationAccountsUiState())
    private var loadJob: Job? = null
    private var eventsJob: Job? = null

    val uiState: StateFlow<IntegrationAccountsUiState> = combine(list, actions) { known, action ->
        integrationAccountsState(known, action)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, IntegrationAccountsUiState())

    init {
        refresh()
        viewModelScope.launch {
            activeAccountProvider.accountTransitions().collect {
                loadJob?.cancel()
                eventsJob?.cancel()
                list.value = null
                actions.value = IntegrationAccountsUiState()
                refresh()
            }
        }
    }

    /** Reads the accounts again: on returning to the page, and after each change. */
    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            when (val result = repository.list()) {
                is Result.Success -> list.value = result.data
                // An older server has no route; a known list stays while a later read fails.
                is Result.Error -> if (list.value != null) actions.update { it.copy(notice = IntegrationAccountsNotice.LOAD_FAILED) }
                Result.Loading -> Unit
            }
        }
        eventsJob?.cancel()
        eventsJob = viewModelScope.launch {
            if (!configRepository.startupConfig.filterNotNull().first().runsAgentEvents()) return@launch
            val access = eventSetup.access().getOrNull() ?: return@launch
            actions.update { it.copy(eventConnections = access.canList) }
        }
    }

    fun addAccount() = signIn(features = listOf(IntegrationFeatures.PULLS), accountId = null)

    fun reconnect(accountId: String) {
        val account = list.value?.accounts?.firstOrNull { it.id == accountId } ?: return
        val features = reconsentFeatures(account, list.value)
        if (features.isEmpty()) return
        signIn(features, accountId)
    }

    private fun signIn(features: List<String>, accountId: String?) {
        if (actions.value.busy || actions.value.signIn != null) return
        actions.update { it.copy(busy = true) }
        viewModelScope.launch {
            when (val result = repository.connect(IntegrationProviders.GITHUB, GITHUB_NAME, features, accountId)) {
                is Result.Success -> actions.update { it.copy(busy = false, signIn = result.data) }
                is Result.Error -> actions.update { it.copy(busy = false, notice = IntegrationAccountsNotice.CONNECT_FAILED) }
                Result.Loading -> actions.update { it.copy(busy = false) }
            }
        }
    }

    /** The sign-in page ended; a closed page re-reads too, as the account may have landed first. */
    fun onSignInOutcome(outcome: McpOAuthOutcome) {
        actions.update {
            it.copy(
                signIn = null,
                notice = if (outcome is McpOAuthOutcome.Error) IntegrationAccountsNotice.CONNECT_FAILED else it.notice,
            )
        }
        repository.onSignInEnded()
        refresh()
    }

    fun usePullsDefault(accountId: String) {
        if (actions.value.busy) return
        actions.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = repository.setDefault(accountId, IntegrationFeatures.PULLS)
            actions.update {
                it.copy(busy = false, notice = if (result is Result.Error) IntegrationAccountsNotice.DEFAULT_FAILED else it.notice)
            }
            refresh()
        }
    }

    fun requestDisconnect(accountId: String) {
        val row = uiState.value.accounts.firstOrNull { it.id == accountId } ?: return
        actions.update { it.copy(confirmingDisconnect = row, disconnectFailed = false) }
    }

    fun confirmDisconnect() {
        val row = actions.value.confirmingDisconnect ?: return
        if (actions.value.disconnecting) return
        actions.update { it.copy(disconnecting = true, disconnectFailed = false) }
        viewModelScope.launch {
            if (repository.disconnect(row.id) is Result.Success) {
                actions.update { it.copy(disconnecting = false, confirmingDisconnect = null) }
            } else {
                actions.update { it.copy(disconnecting = false, disconnectFailed = true) }
            }
            refresh()
        }
    }

    /** The dialog's Cancel; ignored while the request is out. */
    fun dismissDisconnect() {
        if (actions.value.disconnecting) return
        actions.update { it.copy(confirmingDisconnect = null, disconnectFailed = false) }
    }

    fun consumeNotice() {
        actions.update { it.copy(notice = null) }
    }

    companion object {
        /** Brand name, the same in every language. */
        const val GITHUB_NAME = "GitHub"
    }
}

private fun githubFeatures(list: IntegrationList?): List<String> =
    list?.providers?.firstOrNull { it.provider == IntegrationProviders.GITHUB }?.features.orEmpty()

/** Upstream `again`: re-consent keeps the account's own features, where the deployment still offers them. */
private fun reconsentFeatures(account: IntegrationAccount, list: IntegrationList?): List<String> =
    githubFeatures(list).filter { it in reconsentable && account.features[it] == true }

private val reconsentable = listOf(IntegrationFeatures.PULLS, IntegrationFeatures.EVENTS)

internal fun integrationAccountsState(
    list: IntegrationList?,
    action: IntegrationAccountsUiState,
): IntegrationAccountsUiState {
    val accounts = list?.accounts.orEmpty().filter { it.provider == IntegrationProviders.GITHUB }
    val servesPulls = IntegrationFeatures.PULLS in githubFeatures(list)
    return action.copy(
        visible = servesPulls || accounts.isNotEmpty(),
        canAdd = servesPulls,
        accounts = accounts.map { account ->
            IntegrationAccountRow(
                id = account.id,
                name = account.displayName,
                state = when (account.status) {
                    IntegrationAccountStatuses.EXPIRED -> IntegrationAccountState.EXPIRED
                    IntegrationAccountStatuses.RECONNECT -> IntegrationAccountState.NEEDS_RECONNECT
                    IntegrationAccountStatuses.MISSING_PERMISSION -> IntegrationAccountState.MISSING_PERMISSION
                    else -> IntegrationAccountState.ACTIVE
                },
                servesPulls = servesPulls && account.features[IntegrationFeatures.PULLS] == true,
                isPullsDefault = account.defaults[IntegrationFeatures.PULLS] == true,
                canReconnect = reconsentFeatures(account, list).isNotEmpty(),
            )
        },
    )
}
