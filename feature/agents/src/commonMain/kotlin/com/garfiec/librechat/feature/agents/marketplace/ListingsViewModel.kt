package com.garfiec.librechat.feature.agents.marketplace

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ListingQuery
import com.garfiec.librechat.core.data.repository.MarketplaceRepository
import com.garfiec.librechat.core.model.marketplace.ListingKind
import com.garfiec.librechat.core.model.marketplace.ListingSort
import com.garfiec.librechat.core.model.marketplace.ListingSummary
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Marketplace v2 browse (`GET /api/marketplace/listings`). [available] chooses between this page and
 * the v1 agent marketplace; nothing is read until it is true. Every list-replacing read goes
 * through [reload], which cancels the one before it; an older answer is dropped.
 */
class ListingsViewModel(private val repository: MarketplaceRepository) : ViewModel() {
    val available: StateFlow<Boolean?> = repository.available.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _uiState = MutableStateFlow(ListingsUiState())
    val uiState: StateFlow<ListingsUiState> = _uiState.asStateFlow()

    private var cursor: String? = null
    private var generation = 0L
    private var loadJob: Job? = null
    private var started = false

    /** First read, once the page is shown. */
    fun start() {
        if (started) return
        started = true
        viewModelScope.launch {
            val promoted = repository.promoted()
            if (promoted is Result.Success) _uiState.update { it.copy(promoted = promoted.data.items.map(::row)) }
        }
        reload()
    }

    fun onKind(kind: ListingKind?) {
        if (kind == _uiState.value.kind) return
        _uiState.update { it.copy(kind = kind) }
        reload()
    }

    fun onQuery(query: String) {
        _uiState.update { it.copy(query = query) }
        reload(SEARCH_DEBOUNCE_MS)
    }

    fun onPopular(popular: Boolean) {
        _uiState.update { it.copy(popular = popular) }
        reload()
    }

    fun onMine(mine: Boolean) {
        _uiState.update { it.copy(mine = mine) }
        reload()
    }

    fun retry() = reload()

    /** On return from a listing: an install or unlist there changes the rows. */
    fun refreshOnReturn() {
        if (started) reload()
    }

    fun loadMore() {
        val state = _uiState.value
        val next = cursor ?: return
        if (state.loading || state.loadingMore) return
        val gen = generation
        _uiState.update { it.copy(loadingMore = true) }
        loadJob = viewModelScope.launch {
            val result = repository.list(query(), next)
            if (gen != generation) return@launch
            when (result) {
                is Result.Success -> {
                    cursor = result.data.nextCursor?.takeIf { it != next }
                    _uiState.update {
                        it.copy(
                            items = (it.items + result.data.items.map(::row)).distinctBy { row -> row.id },
                            loadingMore = false,
                            canLoadMore = cursor != null,
                        )
                    }
                }
                is Result.Error -> _uiState.update { it.copy(loadingMore = false, canLoadMore = false) }
                Result.Loading -> Unit
            }
        }
    }

    private fun reload(delayMs: Long = 0) {
        loadJob?.cancel()
        val gen = ++generation
        _uiState.update { it.copy(loading = true, failed = false, loadingMore = false) }
        loadJob = viewModelScope.launch {
            if (delayMs > 0) delay(delayMs)
            val result = repository.list(query())
            if (gen != generation) return@launch
            when (result) {
                is Result.Success -> {
                    cursor = result.data.nextCursor
                    _uiState.update {
                        it.copy(
                            items = result.data.items.map(::row),
                            loading = false,
                            canLoadMore = cursor != null,
                            truncated = result.data.truncated,
                        )
                    }
                }
                is Result.Error -> _uiState.update { it.copy(loading = false, failed = true, items = emptyList()) }
                Result.Loading -> Unit
            }
        }
    }

    private fun query(): ListingQuery {
        val state = _uiState.value
        return ListingQuery(
            kind = state.kind,
            query = state.query,
            sort = if (state.popular) ListingSort.POPULAR else null,
            mine = state.mine,
        )
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}

internal fun row(listing: ListingSummary) = ListingRow(
    id = listing.id,
    slug = listing.slug,
    kind = listing.listingKind,
    name = listing.card.name,
    summary = listing.card.summary,
    author = listing.author?.name,
    installs = listing.installs,
    installed = listing.installed == true,
    state = listing.state,
    mine = listing.mine,
)
