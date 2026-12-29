package com.garfiec.librechat.feature.chat.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ArtifactsRepository
import com.garfiec.librechat.core.model.exhibits.LibraryArtifact
import com.garfiec.librechat.core.model.exhibits.LibraryScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The artifact library: the user's own artifacts or those shared with them, searched by title. */
class ArtifactLibraryViewModel(private val repository: ArtifactsRepository) : ViewModel() {
    private val _state = MutableStateFlow(ArtifactLibraryUiState())
    val state: StateFlow<ArtifactLibraryUiState> = _state.asStateFlow()

    private var load: Job? = null
    private var cursor: String? = null

    /** [load] is reading the list again behind the rows. */
    private var refreshing = false
    private var liveData = false

    init {
        viewModelScope.launch {
            repository.available.collect { available -> _state.update { it.copy(available = available) } }
        }
        viewModelScope.launch {
            repository.available.first { it == true }
            liveData = repository.liveData.first()
            reload(debounce = false)
        }
    }

    fun selectTab(tab: LibraryTab) {
        if (tab == _state.value.tab) return
        _state.update { it.copy(tab = tab) }
        reload(debounce = false)
    }

    fun setQuery(query: String) {
        if (query == _state.value.query) return
        _state.update { it.copy(query = query) }
        reload(debounce = true)
    }

    fun refresh() = reload(debounce = false)

    /**
     * Back from an artifact, which may be renamed, deleted or no longer the user's to see: reads again
     * as many rows as there are and swaps them in at once, so that the list stays where it was. A
     * next page asked for meanwhile is read along. The rows stay as they are when it fails.
     */
    fun refreshOnReturn() {
        val before = _state.value
        if (load == null || before.loading || (load?.isActive == true && !before.loadingMore)) return
        load?.cancel()
        refreshing = true
        load = viewModelScope.launch {
            val found = mutableListOf<LibraryArtifact>()
            var next: String? = null
            do {
                val after = next
                val page = (list(before, after) as? Result.Success)?.data
                if (page == null) {
                    refreshing = false
                    _state.update { it.copy(loadingMore = false, loadMoreFailed = it.loadMoreFailed || it.loadingMore) }
                    return@launch
                }
                found += page.data
                next = page.nextCursor?.takeIf { it != after }
                val wanted = before.rows.size + if (_state.value.loadingMore) 1 else 0
            } while (next != null && found.size < wanted)
            refreshing = false
            replaceRows(found.distinctBy { it.artifactId }, next)
        }
    }

    /** Every other list-replacing read goes through here; it cancels the one before, a next page's too. */
    private fun reload(debounce: Boolean) {
        if (_state.value.available != true) return
        load?.cancel()
        refreshing = false
        load = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            _state.update { it.copy(loading = true, failed = false, loadingMore = false, loadMoreFailed = false) }
            when (val result = list(_state.value, after = null)) {
                is Result.Success -> replaceRows(result.data.data, result.data.nextCursor)
                is Result.Error -> _state.update { it.copy(loading = false, failed = true, rows = emptyList(), hasMore = false) }
                Result.Loading -> Unit
            }
        }
    }

    private suspend fun list(state: ArtifactLibraryUiState, after: String?) =
        repository.list(state.tab.scope, state.query.trim().ifEmpty { null }, false, after)

    private fun replaceRows(artifacts: List<LibraryArtifact>, next: String?) {
        cursor = next
        _state.update {
            it.copy(
                rows = artifacts.map { artifact -> artifact.toRow(liveData) },
                loading = false,
                failed = false,
                hasMore = next != null,
                loadingMore = false,
                loadMoreFailed = false,
            )
        }
    }

    fun loadMore() {
        val snapshot = _state.value
        val after = cursor ?: return
        if (snapshot.loading || snapshot.loadingMore || snapshot.loadMoreFailed) return
        // A search about to replace the list; the page would belong to the old one.
        if (load?.isActive == true && !refreshing) return
        _state.update { it.copy(loadingMore = true) }
        if (refreshing) return
        load = viewModelScope.launch {
            when (val result = list(snapshot, after)) {
                is Result.Success -> {
                    // A cursor answered with itself would page for ever.
                    cursor = result.data.nextCursor?.takeIf { it != after }
                    _state.update { state ->
                        val known = state.rows.mapTo(HashSet()) { it.artifactId }
                        state.copy(
                            rows = state.rows + result.data.data.filter { it.artifactId !in known }
                                .map { it.toRow(liveData) },
                            loadingMore = false,
                            hasMore = cursor != null,
                        )
                    }
                }
                is Result.Error -> _state.update { it.copy(loadingMore = false, loadMoreFailed = true) }
                Result.Loading -> Unit
            }
        }
    }

    fun retryLoadMore() {
        _state.update { it.copy(loadMoreFailed = false) }
        loadMore()
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}

private val LibraryTab.scope: String
    get() = when (this) {
        LibraryTab.MINE -> LibraryScope.MINE
        LibraryTab.SHARED -> LibraryScope.SHARED
    }

/** [liveData]: the server has live data turned on; without it a page that declares some reads none. */
internal fun LibraryArtifact.toRow(liveData: Boolean) = LibraryArtifactRow(
    artifactId = artifactId,
    title = title.takeIf { it.isNotBlank() },
    kind = kind,
    version = currentVersion,
    live = isLive && liveData,
)
