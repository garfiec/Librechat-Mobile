package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.schedule.SCHEDULE_RUN_HISTORY_LANDED
import com.garfiec.librechat.core.model.schedule.SCHEDULE_RUN_HISTORY_MIN_VERSION
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.feature.schedules.screen.RECENT_RUNS
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The run history (`GET /api/schedules/runs`), of every schedule or only [scheduleId]'s. The server
 * can't filter by schedule, so one schedule's runs are picked out of the pages as they come.
 */
class ScheduleRunsViewModel(
    private val scheduleRepository: ScheduleRepository,
    configRepository: ConfigRepository,
    private val scheduleId: String?,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScheduleRunsUiState(filtered = scheduleId != null))
    val uiState: StateFlow<ScheduleRunsUiState> = _uiState.asStateFlow()

    private var schedules: List<Schedule> = emptyList()
    private var runs: List<ScheduleRunEntry> = emptyList()
    private var next: String? = null
    private var loading: Job? = null

    init {
        viewModelScope.launch {
            configRepository.detectedBackend
                .map { BackendVersion.supportsFeature(it, SCHEDULE_RUN_HISTORY_MIN_VERSION, SCHEDULE_RUN_HISTORY_LANDED) }
                .distinctUntilChanged()
                .collect { supported ->
                    _uiState.update { it.copy(supported = supported) }
                    if (supported) refresh()
                }
        }
    }

    /**
     * Reads the newest runs again. The screen calls it on every return: runs start and end without
     * this client. A read already under way is left to finish.
     */
    fun refresh(isUserInitiated: Boolean = false) {
        if (!_uiState.value.supported || loading?.isActive == true) return
        _uiState.update { it.copy(isLoading = true, isRefreshing = isUserInitiated, loadFailed = false) }
        loading = viewModelScope.launch {
            val listed = async { scheduleRepository.listSchedules() }
            val page = readPages(before = null, wanted = if (scheduleId == null) 1 else RECENT_RUNS + 1)
            when (val names = listed.await()) {
                is Result.Success -> schedules = names.data.schedules
                // Without names every row would read "Deleted schedule".
                else -> if (schedules.isEmpty()) {
                    _uiState.update { it.copy(isLoading = false, isRefreshing = false, loadFailed = true) }
                    return@launch
                }
            }
            if (page == null) {
                _uiState.update { it.copy(isLoading = false, isRefreshing = false, loadFailed = true) }
                return@launch
            }
            runs = page.first
            next = page.second
            publish(isLoading = false)
        }
    }

    /** Narrows the loaded runs; Load more keeps reading the whole history under it. */
    fun setResultFilter(filter: RunResultFilter) {
        _uiState.update { it.copy(resultFilter = filter) }
        publish(isLoading = _uiState.value.isLoading)
    }

    /** The next page, or for one schedule the pages up to its next run. */
    fun loadMore() {
        val cursor = next ?: return
        if (loading?.isActive == true) return
        _uiState.update { it.copy(isLoadingMore = true) }
        loading = viewModelScope.launch {
            val page = readPages(before = cursor, wanted = 1)
            if (page == null) {
                _uiState.update { it.copy(isLoadingMore = false, loadFailed = true) }
                return@launch
            }
            runs = runs + page.first.filter { run -> runs.none { it.id == run.id } }
            next = page.second
            publish(isLoading = false)
        }
    }

    /**
     * Pages from [before] until [wanted] runs of this schedule are in, the history ends, or
     * [MAX_PAGES_PER_READ] pages are read. Null on a failed read.
     */
    private suspend fun readPages(before: String?, wanted: Int): Pair<List<ScheduleRunEntry>, String?>? {
        val collected = mutableListOf<ScheduleRunEntry>()
        var cursor = before
        var pages = 0
        do {
            val page = when (val result = scheduleRepository.listRunHistory(before = cursor, limit = PAGE_SIZE)) {
                is Result.Success -> result.data
                else -> return null
            }
            collected += page.runs.filter { scheduleId == null || it.scheduleId == scheduleId }
            cursor = page.next
            pages++
        } while (cursor != null && collected.size < wanted && pages < MAX_PAGES_PER_READ)
        return collected to cursor
    }

    private fun publish(isLoading: Boolean) {
        _uiState.update {
            it.copy(
                rows = scheduleRunRows(runs.filter { run -> it.resultFilter.matches(run.status) }, schedules),
                hasRuns = runs.isNotEmpty(),
                isLoading = isLoading,
                isRefreshing = false,
                isLoadingMore = false,
                loadFailed = false,
                hasMore = next != null,
            )
        }
    }

    private companion object {
        const val PAGE_SIZE = 50
        const val MAX_PAGES_PER_READ = 4
    }
}
