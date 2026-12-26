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

    /** Every list-replacing read goes through here; it cancels the one before, a next page's too. */
    private fun reload(debounce: Boolean) {
        if (_state.value.available != true) return
        load?.cancel()
        load = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            _state.update { it.copy(loading = true, failed = false, loadMoreFailed = false) }
            val snapshot = _state.value
            when (val result = repository.list(snapshot.tab.scope, snapshot.query.trim().ifEmpty { null }, false, null)) {
                is Result.Success -> {
                    cursor = result.data.nextCursor
                    _state.update {
                        it.copy(
                            rows = result.data.data.map { artifact -> artifact.toRow(liveData) },
                            loading = false,
                            hasMore = cursor != null,
                        )
                    }
                }
                is Result.Error -> _state.update { it.copy(loading = false, failed = true, rows = emptyList(), hasMore = false) }
                Result.Loading -> Unit
            }
        }
    }

    fun loadMore() {
        val snapshot = _state.value
        val after = cursor ?: return
        if (snapshot.loading || snapshot.loadingMore || snapshot.loadMoreFailed) return
        _state.update { it.copy(loadingMore = true) }
        load = viewModelScope.launch {
            when (val result = repository.list(snapshot.tab.scope, snapshot.query.trim().ifEmpty { null }, false, after)) {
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
