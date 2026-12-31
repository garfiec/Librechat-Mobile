package com.garfiec.librechat.feature.insights.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.data.repository.isInsightsRefusal
import com.garfiec.librechat.core.data.usage.ItemUsageController
import com.garfiec.librechat.core.model.insights.UsageItem
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.model.insights.UsagePage
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.model.insights.UsageRow
import com.garfiec.librechat.core.model.insights.UsageSection
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Every skill, prompt, MCP server and agent by use, starting from the period Insights showed. */
class UsageViewModel(
    private val repository: UsageRepository,
    memory: InsightsMemory,
) : ViewModel() {
    private val _uiState = MutableStateFlow(UsageUiState(UsageChoice(memory.state().value.filter.copy(focus = null))))
    val uiState: StateFlow<UsageUiState> = _uiState.asStateFlow()

    /** The report of the item that was tapped. */
    val report = ItemUsageController(repository, viewModelScope)

    /** The one load in flight, a first page or a next one. */
    private var job: Job? = null
    private var pagesRead = 0

    init {
        load()
    }

    fun setPeriod(period: InsightsPeriod) = choose { it.copy(filter = InsightsFilter(period)) }

    fun setKind(kind: UsageKind?) = choose { it.copy(kind = kind) }

    fun reverseOrder() = choose { it.copy(leastFirst = !it.leastFirst) }

    fun retry() = load()

    fun refresh() = load(isRefresh = true)

    fun openReport(row: UsageRow) {
        val kind = UsageKind.of(row.kind) ?: return
        report.open(UsageItem(kind, row.itemId), row.name, _uiState.value.period ?: return)
    }

    fun loadMore() {
        val state = _uiState.value
        val period = state.period ?: return
        if (!state.hasMore || state.isStale || job?.isActive == true) return
        _uiState.update { it.copy(isLoadingMore = true, loadMoreFailed = false) }
        job = viewModelScope.launch {
            val result = with(state.choice) { repository.compare(period, kind, leastFirst, pagesRead + 1) }
            if (result is Result.Success) pagesRead++
            _uiState.update {
                val settled = it.copy(isLoadingMore = false)
                if (result is Result.Success) {
                    settled.copy(rows = (it.rows + result.data.items).shown(), hasMore = result.data.hasMore)
                } else {
                    settled.copy(loadMoreFailed = true)
                }
            }
        }
    }

    private fun choose(change: (UsageChoice) -> UsageChoice) {
        val choice = change(_uiState.value.choice)
        if (choice == _uiState.value.choice) return
        _uiState.update { it.copy(choice = choice) }
        load()
    }

    private fun load(isRefresh: Boolean = false) {
        job?.cancel()
        val choice = _uiState.value.choice
        val period = choice.filter.usagePeriod(Clock.System.now(), TimeZone.currentSystemDefault())
        _uiState.update {
            it.copy(
                isLoading = !isRefresh && period != null,
                isRefreshing = isRefresh && period != null,
                isLoadingMore = false,
                loadFailed = false,
                loadMoreFailed = false,
                tooOld = period == null,
            )
        }
        if (period == null) return
        job = viewModelScope.launch {
            val (page, sections) = coroutineScope {
                val sections = async { choice.kind?.let { repository.sections(period) } }
                repository.compare(period, choice.kind, choice.leastFirst, page = 1) to sections.await()
            }
            if (page is Result.Success) pagesRead = 1
            show(choice, period, page, sections)
        }
    }

    private fun show(
        choice: UsageChoice,
        period: UsagePeriod,
        page: Result<UsagePage>,
        sections: Result<List<UsageSection>>?,
    ) = _uiState.update { state ->
        val settled = state.copy(isLoading = false, isRefreshing = false, noAccess = false)
        when {
            page is Result.Success && (sections == null || sections is Result.Success) -> settled.copy(
                rows = page.data.items.shown(),
                totals = (sections as? Result.Success)?.data?.firstOrNull { it.kind == choice.kind?.wire },
                answered = choice,
                period = period,
                hasMore = page.data.hasMore,
            )
            page is Result.Error && page.exception.isInsightsRefusal() -> settled.copy(rows = emptyList(), hasMore = false, noAccess = true)
            // Rows for another choice would read as this one's.
            state.answered != choice ->
                settled.copy(rows = emptyList(), totals = null, answered = null, hasMore = false, loadFailed = true)
            else -> settled.copy(loadFailed = true)
        }
    }

    /** An item used since the last page moves the rest along, so one can come twice. */
    private fun List<UsageRow>.shown() = filter { UsageKind.of(it.kind) != null }.distinctBy { it.kind to it.itemId }
}

/** Null for days the server no longer has, which it refuses. */
internal fun InsightsFilter.usagePeriod(now: Instant, zone: TimeZone): UsagePeriod? {
    val picked = dates ?: return when (period) {
        InsightsPeriod.DAY -> UsagePeriod.Between(now - 1.days, now)
        InsightsPeriod.WEEK -> UsagePeriod.Rolling.WEEK
        InsightsPeriod.MONTH -> UsagePeriod.Rolling.MONTH
    }
    val from = picked.start.atStartOfDayIn(zone)
    val to = picked.end.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone) - 1.milliseconds
    if (now.utcDay() - from.utcDay() >= UsagePeriod.Rolling.QUARTER.days) return null
    return UsagePeriod.Between(from, minOf(to, now))
}

private fun Instant.utcDay(): Long = toEpochMilliseconds() / 1.days.inWholeMilliseconds
