package com.garfiec.librechat.feature.insights.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.InsightsRepository
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.data.repository.isInsightsRefusal
import com.garfiec.librechat.core.model.insights.InsightsDates
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.skills.toSkillViewer
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The usage overview for the picked period and scope; the latest choice wins.
 *
 * @param focus what a link asked for, in place of the last choice.
 * @param reload false for a page about the figures already shown, which asks only when there are none.
 */
class InsightsViewModel(
    private val repository: InsightsRepository,
    memory: InsightsMemory,
    usageRepository: UsageRepository,
    userRepository: UserRepository,
    focus: InsightsFocus? = null,
    reload: Boolean = true,
) : ViewModel() {
    private val _uiState = memory.state()
    val uiState: StateFlow<InsightsUiState> = _uiState.asStateFlow()

    /** The server compares items for the ADMIN role alone, while others can hold every scope here. */
    val offersUsage: StateFlow<Boolean> = usageRepository.enabled
        .map { it && (userRepository.getUser() as? Result.Success)?.data?.toSkillViewer()?.isAdmin == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)

    private var loadJob: Job? = null

    init {
        if (focus != null) remember(_uiState.value.filter.copy(focus = focus))
        if (reload || _uiState.value.overview == null) load()
    }

    fun setPeriod(period: InsightsPeriod) = choose { it.copy(period = period, dates = null) }

    fun setDates(dates: InsightsDates) = choose { it.copy(dates = dates) }

    fun setFocus(focus: InsightsFocus) = choose { it.copy(focus = focus) }

    fun retry() = load()

    fun refresh() = load(isRefresh = true)

    /** A refresh left behind never settles, and the page under this one shows the same state. */
    override fun onCleared() = _uiState.update { it.copy(isRefreshing = false) }

    private fun choose(change: (InsightsFilter) -> InsightsFilter) {
        val filter = change(_uiState.value.filter)
        if (filter == _uiState.value.filter) return
        remember(filter)
        load()
    }

    private fun remember(filter: InsightsFilter) = _uiState.update { it.copy(filter = filter) }

    private fun load(isRefresh: Boolean = false) {
        loadJob?.cancel()
        _uiState.update { it.copy(isLoading = true, isRefreshing = isRefresh, loadFailed = false) }
        loadJob = viewModelScope.launch {
            val known = _uiState.value.scopes
            var result = if (known.isEmpty()) loadAllowed() else request()
            // Access changes on the server while the screen is open: ask again what is left of it.
            if (known.isNotEmpty() && result.isRefused()) {
                remember(_uiState.value.filter.copy(focus = null))
                result = loadAllowed()
            } else if (result.isRefused() && _uiState.value.filter.focus != null) {
                remember(_uiState.value.filter.copy(focus = null))
                result = request()
            }
            show(result)
        }
    }

    /** Asks which scopes the account holds, then for the figures; null when it holds none. */
    private suspend fun loadAllowed(): Result<InsightsOverview>? = when (val access = repository.loadScopes()) {
        is Result.Success -> {
            _uiState.update { it.copy(scopes = access.data) }
            if (access.data.isEmpty()) null else request()
        }
        is Result.Error -> access
        is Result.Loading -> null
    }

    private suspend fun request(): Result<InsightsOverview> {
        val state = _uiState.value
        val focus = checkNotNull(state.focus)
        return repository.overview(state.filter.query(focus))
    }

    private fun show(result: Result<InsightsOverview>?) = _uiState.update { state ->
        val settled = state.copy(isLoading = false, isRefreshing = false)
        when {
            result is Result.Success -> settled.copy(
                overview = result.data,
                agents = result.data.agents,
                answered = state.filter,
                noAccess = false,
            )
            result == null || result.isRefused() -> settled.copy(overview = null, scopes = emptyList(), noAccess = true)
            // Figures for another choice would read as this one's.
            else -> settled.copy(
                overview = state.overview.takeIf { state.answered == state.filter },
                loadFailed = true,
                noAccess = false,
            )
        }
    }

    private fun Result<InsightsOverview>?.isRefused(): Boolean = this is Result.Error && exception.isInsightsRefusal()
}
