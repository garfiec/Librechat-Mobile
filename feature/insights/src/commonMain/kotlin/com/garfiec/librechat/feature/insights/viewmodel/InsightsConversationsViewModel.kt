package com.garfiec.librechat.feature.insights.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.InsightsRepository
import com.garfiec.librechat.core.data.repository.isInsightsRefusal
import com.garfiec.librechat.core.model.insights.InsightsConversation
import com.garfiec.librechat.core.model.insights.InsightsConversations
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The conversations behind the figures Insights showed, a page at a time. */
class InsightsConversationsViewModel(
    private val repository: InsightsRepository,
    memory: InsightsMemory,
) : ViewModel() {
    private val _uiState = MutableStateFlow(
        memory.state().value.let { InsightsConversationsUiState(filter = it.filter, focus = it.focus, agents = it.agents) },
    )
    val uiState: StateFlow<InsightsConversationsUiState> = _uiState.asStateFlow()

    /** The one request there is, a first page or a next one. */
    private var job: Job? = null
    private var pagesRead = 0

    init {
        load()
    }

    fun retry() = load()

    fun refresh() = load(isRefresh = true)

    fun setSearch(search: String) {
        val before = _uiState.value.asked
        _uiState.update { it.copy(search = search) }
        if (_uiState.value.asked != before) load(waitMillis = SEARCH_DELAY)
    }

    fun loadMore() {
        if (!_uiState.value.hasMore || job?.isActive == true) return
        val asked = _uiState.value.asked
        _uiState.update { it.copy(isLoadingMore = true, loadMoreFailed = false) }
        job = viewModelScope.launch {
            val result = request(asked, pagesRead + 1)
            if (result is Result.Success) pagesRead++
            _uiState.update { state ->
                val settled = state.copy(isLoadingMore = false)
                if (result is Result.Success) {
                    settled.copy(
                        // A conversation started since the last page moves this one's rows along.
                        conversations = (state.conversations + result.data.conversations).distinctRows(),
                        hasMore = pagesRead < result.data.pages,
                    )
                } else {
                    settled.copy(loadMoreFailed = true)
                }
            }
        }
    }

    private fun load(isRefresh: Boolean = false, waitMillis: Long = 0) {
        job?.cancel()
        _uiState.update {
            it.copy(isLoading = !isRefresh, isRefreshing = isRefresh, isLoadingMore = false, loadFailed = false, loadMoreFailed = false)
        }
        job = viewModelScope.launch {
            delay(waitMillis)
            val asked = _uiState.value.asked
            val result = request(asked, page = 1)
            if (result is Result.Success) pagesRead = 1
            show(result, asked)
        }
    }

    /** Null when the account holds no scope. */
    private suspend fun request(search: String, page: Int): Result<InsightsConversations>? {
        val focus = _uiState.value.focus ?: when (val scopes = repository.loadScopes()) {
            is Result.Success -> scopes.data.firstOrNull()?.let(::InsightsFocus) ?: return null
            is Result.Error -> return scopes
            is Result.Loading -> return null
        }
        _uiState.update { it.copy(focus = focus) }
        return repository.conversations(_uiState.value.filter.query(focus), search.ifEmpty { null }, page)
    }

    private fun show(result: Result<InsightsConversations>?, asked: String) = _uiState.update { state ->
        val settled = state.copy(isLoading = false, isRefreshing = false, noAccess = false)
        when {
            result is Result.Success -> settled.copy(
                conversations = result.data.conversations.distinctRows(),
                answered = asked,
                hasMore = result.data.pages > 1,
            )
            result == null || (result is Result.Error && result.exception.isInsightsRefusal()) ->
                settled.copy(conversations = emptyList(), hasMore = false, noAccess = true)
            // Rows for another search would read as this one's.
            state.answered != asked -> settled.copy(conversations = emptyList(), answered = null, hasMore = false, loadFailed = true)
            else -> settled.copy(loadFailed = true)
        }
    }

    private fun List<InsightsConversation>.distinctRows() = distinctBy { it.conversationId to it.userId }

    private companion object {
        const val SEARCH_DELAY = 250L
    }
}
