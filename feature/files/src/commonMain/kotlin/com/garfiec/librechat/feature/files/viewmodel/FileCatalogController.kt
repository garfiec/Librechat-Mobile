package com.garfiec.librechat.feature.files.viewmodel

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.model.FileObject
import com.garfiec.librechat.core.model.response.FileCatalogView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The attachment picker's server-side search (`GET /api/files/catalog`, v0.8.10-rc1). One list per
 * page of [CATALOG_FILTERS] for the searched term, each loaded the first time its page settles
 * ([show]) and paged at its end ([loadMore]). Typing waits [debounceMs] and then drops every list;
 * an answer for an older term or an earlier load is dropped too.
 */
internal class FileCatalogController(
    private val scope: CoroutineScope,
    private val fileRepository: FileRepository,
    private val onError: (String?) -> Unit,
    private val debounceMs: Long = SEARCH_DEBOUNCE_MS,
) {
    private val _state = MutableStateFlow(CatalogState())
    val state: StateFlow<CatalogState> = _state.asStateFlow()

    private var searched = ""
    private var generation = 0L
    private var selected = FileTypeFilter.ALL
    private val jobs = mutableMapOf<FileTypeFilter, Job>()
    private var debounceJob: Job? = null

    /** The pager settled on [filter]; loads its list unless it has one for the searched term. */
    fun show(filter: FileTypeFilter) {
        selected = filter.takeIf { it in CATALOG_FILTERS } ?: FileTypeFilter.ALL
        if (selected !in _state.value.lists) load(selected, cursor = null)
    }

    /** The search field changed. The field shows [text] at once; the search waits for typing to pause. */
    fun setQuery(text: String) {
        _state.update { it.copy(query = text) }
        debounceJob?.cancel()
        val term = text.trim()
        if (term == searched) return
        debounceJob = scope.launch {
            delay(debounceMs)
            searched = term
            restart()
        }
    }

    /** Pull to refresh or Retry: reloads the page in view and drops the others. */
    fun refresh() {
        debounceJob?.cancel()
        searched = _state.value.query.trim()
        restart(refreshing = _state.value.lists[selected]?.files?.isNotEmpty() == true)
    }

    /** Appends the next page of the list in view; a failure stops its paging until [refresh]. */
    fun loadMore() {
        val list = _state.value.lists[selected] ?: return
        val cursor = list.nextCursor ?: return
        if (list.loading || list.loadingMore || list.loadMoreFailed) return
        load(selected, cursor)
    }

    private fun restart(refreshing: Boolean = false) {
        generation++
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        val kept = if (refreshing) _state.value.lists[selected]?.let { mapOf(selected to it.copy(refreshing = true)) } else null
        _state.update { it.copy(lists = kept.orEmpty()) }
        load(selected, cursor = null)
    }

    private fun load(filter: FileTypeFilter, cursor: String?) {
        val gen = generation
        val term = searched
        _state.update { state ->
            val list = state.lists[filter] ?: CatalogList()
            val next = if (cursor == null) list.copy(loading = !list.refreshing, failed = false) else list.copy(loadingMore = true)
            state.copy(lists = state.lists + (filter to next))
        }
        jobs[filter]?.cancel()
        jobs[filter] = scope.launch {
            val result = fileRepository.getFileCatalog(term, filter.catalogView(), cursor)
            if (gen != generation) return@launch
            when (result) {
                is Result.Success -> _state.update { state ->
                    val list = state.lists[filter] ?: CatalogList()
                    val files = if (cursor == null) {
                        result.data.files
                    } else {
                        val known = list.files.mapTo(HashSet()) { it.fileId }
                        list.files + result.data.files.filter { it.fileId !in known }
                    }
                    val done = CatalogList(files = files, nextCursor = result.data.nextCursor)
                    state.copy(lists = state.lists + (filter to done))
                }
                is Result.Error -> {
                    _state.update { state ->
                        val list = state.lists[filter] ?: CatalogList()
                        val failed = if (cursor == null) {
                            list.copy(loading = false, refreshing = false, failed = true)
                        } else {
                            list.copy(loadingMore = false, loadMoreFailed = true)
                        }
                        state.copy(lists = state.lists + (filter to failed))
                    }
                    onError(result.message)
                }
                is Result.Loading -> Unit
            }
        }
    }
}

private fun FileTypeFilter.catalogView(): FileCatalogView = when (this) {
    FileTypeFilter.IMAGES -> FileCatalogView.IMAGES
    FileTypeFilter.DOCUMENTS -> FileCatalogView.DOCUMENTS
    else -> FileCatalogView.ALL
}

private const val SEARCH_DEBOUNCE_MS = 300L

/** [query] is the field's text; [lists] hold the searched term's pages, by filter. */
internal data class CatalogState(
    val query: String = "",
    val lists: Map<FileTypeFilter, CatalogList> = emptyMap(),
)

/** One view's files, newest first, as the server pages them. */
internal data class CatalogList(
    val files: List<FileObject> = emptyList(),
    val nextCursor: String? = null,
    val loading: Boolean = false,
    /** Reloading with the old list still shown. */
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val failed: Boolean = false,
    val loadMoreFailed: Boolean = false,
)
