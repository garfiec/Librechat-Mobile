package com.garfiec.librechat.feature.conversations.drawer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.accountTransitions
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.AgentQuickAccessStore
import com.garfiec.librechat.core.data.datastore.AppPreferences
import com.garfiec.librechat.core.data.datastore.PreferenceStore
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.FavoritesRepository
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.AgentQuickAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Owns the drawer's collapsible Starred Agents section: resolves server-synced starred agents
 * against live [AgentRepository] data and persisted [AgentQuickAccessStore] summaries, orders them
 * MRU-first, and handles collapse / unstar / default-agent actions.
 */
class DrawerAgentsViewModel(
    private val favoritesRepository: FavoritesRepository,
    private val agentRepository: AgentRepository,
    private val quickAccessStore: AgentQuickAccessStore,
    private val preferenceStore: PreferenceStore,
    private val activeAccountProvider: ActiveAccountProvider,
) : ViewModel() {

    private val liveAgents = MutableStateFlow<List<Agent>>(emptyList())
    private val activeAgentId = MutableStateFlow<String?>(null)

    val uiState: StateFlow<DrawerAgentsUiState> = combine(
        favoritesRepository.favorites,
        liveAgents,
        quickAccessStore.cachedAgents,
        quickAccessStore.recentAgentIds,
        quickAccessStore.defaultAgentId,
    ) { favorites, live, cached, recent, defaultId ->
        val resolved = AgentQuickAccess.resolveStarredAgents(
            favorites = favorites,
            liveAgents = live,
            cachedAgents = cached,
            recentAgentIds = recent,
        ).map { summary ->
            DrawerAgentDisplayData(
                id = summary.id,
                name = summary.name,
                avatarUrl = summary.avatarUrl,
                isDefault = summary.id == defaultId,
            )
        }
        resolved
    }.combine(
        combine(
            preferenceStore.observe(AppPreferences.DrawerAgentsCollapsed),
            preferenceStore.observe(AppPreferences.ShowDrawerAgents),
        ) { collapsed, shown -> collapsed to shown },
    ) { agents, (collapsed, shown) ->
        DrawerAgentsUiState(
            agents = if (shown) agents else emptyList(),
            collapsed = collapsed,
        )
    }.combine(activeAgentId) { state, activeId ->
        state.copy(activeAgentId = activeId)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = DrawerAgentsUiState(
            collapsed = preferenceStore.initial(AppPreferences.DrawerAgentsCollapsed),
        ),
    )

    init {
        viewModelScope.launch {
            activeAccountProvider.accountTransitions().collect {
                liveAgents.value = emptyList()
            }
        }
        viewModelScope.launch {
            agentRepository.revision.drop(1).collect { refreshAgents() }
        }
    }

    fun setActiveAgentId(agentId: String?) {
        activeAgentId.value = agentId
    }

    fun onDrawerShown() {
        if (activeAccountProvider.currentAccountId() == null) return
        viewModelScope.launch { favoritesRepository.refresh() }
        if (liveAgents.value.isEmpty()) {
            viewModelScope.launch { refreshAgents() }
        }
    }

    fun toggleCollapsed() {
        val next = !uiState.value.collapsed
        viewModelScope.launch { preferenceStore.set(AppPreferences.DrawerAgentsCollapsed, next) }
    }

    fun toggleDefaultAgent(agentId: String) {
        val isCurrentDefault = uiState.value.agents.firstOrNull { it.id == agentId }?.isDefault == true
        viewModelScope.launch { quickAccessStore.setDefaultAgentId(if (isCurrentDefault) null else agentId) }
    }

    fun unstar(agentId: String) {
        viewModelScope.launch {
            if (!favoritesRepository.isLoaded && favoritesRepository.refresh() !is Result.Success) return@launch
            val current = favoritesRepository.favorites.value
            val next = current.filterNot { it.agentId == agentId }
            if (next.size != current.size) {
                favoritesRepository.setFavorites(next)
            }
        }
    }

    private suspend fun refreshAgents() {
        val originAccountId = activeAccountProvider.currentAccountId() ?: return
        val result = agentRepository.getAgents()
        if (result is Result.Success && activeAccountProvider.currentAccountId() == originAccountId) {
            liveAgents.value = result.data
        }
    }
}
