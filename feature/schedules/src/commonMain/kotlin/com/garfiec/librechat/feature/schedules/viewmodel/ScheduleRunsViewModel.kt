package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.config.isSchedulesEnabled
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.events.EventActivity
import com.garfiec.librechat.core.model.events.EventActivityPage
import com.garfiec.librechat.core.model.events.EventErrorCode
import com.garfiec.librechat.core.model.events.offersEventAutomations
import com.garfiec.librechat.core.model.events.runsAgentEvents
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.hasAccessOrPermissive
import com.garfiec.librechat.core.model.schedule.SCHEDULE_RUN_HISTORY_LANDED
import com.garfiec.librechat.core.model.schedule.SCHEDULE_RUN_HISTORY_MIN_VERSION
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.feature.schedules.screen.RECENT_RUNS
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Whose activity to list: one schedule's, one event automation's, or with neither everything. */
data class ActivitySubject(val scheduleId: String? = null, val automationId: String? = null)

/**
 * Activity: the runs of schedules (`GET /api/schedules/runs`) and what events did (`GET
 * /api/agents/events/activity`), each paged by its own cursor. The server can't filter the runs by
 * schedule, so one schedule's are picked out of the pages as they come.
 */
class ScheduleRunsViewModel(
    private val scheduleRepository: ScheduleRepository,
    private val eventRepository: EventAutomationRepository,
    private val agentRepository: AgentRepository,
    configRepository: ConfigRepository,
    roleRepository: RoleRepository,
    private val setupRepository: EventSetupRepository,
    private val subject: ActivitySubject,
    startsWithEveryone: Boolean = false,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ScheduleRunsUiState(filtered = subject != ActivitySubject()))
    val uiState: StateFlow<ScheduleRunsUiState> = _uiState.asStateFlow()

    /** What is read of one source, in [read] pages; [next] asks for the following one. */
    private class Pages<T>(val items: List<T>, val next: String?, val read: Int)

    private data class Sources(val runs: Boolean, val events: Boolean) {
        val isEmpty: Boolean get() = !runs && !events
    }

    private var sources = Sources(runs = false, events = false)
    private var schedules: List<Schedule> = emptyList()
    private var agentNames: Map<String, String> = emptyMap()
    private var runs: Pages<ScheduleRunEntry>? = null
    private var events: Pages<EventActivity>? = null
    private var loading: Job? = null

    /** What the user's own feed reads, and whether they may read everyone's. */
    private var offered = Sources(runs = false, events = false)
    private var manages = false
    private var wantsEveryone = startsWithEveryone

    init {
        viewModelScope.launch {
            combine(
                configRepository.detectedBackend,
                configRepository.startupConfig,
                roleRepository.userPermissions,
            ) { backend, config, role ->
                val own = Sources(
                    runs = subject.automationId == null &&
                        BackendVersion.supportsFeature(backend, SCHEDULE_RUN_HISTORY_MIN_VERSION, SCHEDULE_RUN_HISTORY_LANDED) &&
                        isSchedulesEnabled(config?.interfaceConfig?.schedules) &&
                        role.hasAccessOrPermissive(PermissionType.SCHEDULES, Permission.USE),
                    events = subject.scheduleId == null && config.offersEventAutomations(role),
                )
                own to (subject == ActivitySubject() && config.runsAgentEvents())
            }.distinctUntilChanged().collectLatest { (own, mayBeEveryones) ->
                offered = own
                manages = false
                val asksFirst = mayBeEveryones && (wantsEveryone || own.isEmpty)
                if (asksFirst) _uiState.update { it.copy(isLoading = true) } else readScope()
                if (mayBeEveryones) {
                    manages = setupRepository.access().getOrNull()?.manage == true
                    if (asksFirst) readScope() else _uiState.update { it.copy(canSwitchScope = manages) }
                }
            }
        }
    }

    /** Whose activity to list; only offered to whoever manages events. */
    fun setEveryone(everyone: Boolean) {
        if (!manages || offered.isEmpty || everyone == _uiState.value.everyone) return
        wantsEveryone = everyone
        readScope()
    }

    /** Reads from the start: neither feed's lines belong in the other. */
    private fun readScope() {
        // Someone who has no feed of their own sees everyone's, or nothing.
        val everyone = manages && (wantsEveryone || offered.isEmpty)
        if (everyone != _uiState.value.everyone) events = null
        sources = if (everyone) Sources(runs = false, events = true) else offered
        if (!sources.runs) runs = null
        if (!sources.events) events = null
        loading?.cancel()
        publish {
            it.copy(
                supported = offered.runs,
                hasEvents = sources.events,
                canSwitchScope = manages && !offered.isEmpty,
                everyone = everyone,
                isLoading = false,
                isRefreshing = false,
                isLoadingMore = false,
                loadFailed = false,
                moreFailed = false,
            )
        }
        refresh()
    }

    private suspend fun eventPage(before: String?): Result<EventActivityPage> =
        if (_uiState.value.everyone) setupRepository.everyonesActivity(before) else eventRepository.activity(subject.automationId, before)

    /**
     * Reads the newest lines again. The screen calls it on every return: runs start and end without
     * this client. A read already under way is left to finish.
     */
    fun refresh(isUserInitiated: Boolean = false) {
        if ((!sources.runs && !sources.events) || loading?.isActive == true) return
        _uiState.update { it.copy(isLoading = true, isRefreshing = isUserInitiated) }
        loading = viewModelScope.launch { readNewest(keepsDepth = !isUserInitiated) }
    }

    /** [keepsDepth] reads as many lines again as are loaded, so coming back from a chat keeps the place. */
    private suspend fun readNewest(keepsDepth: Boolean) = coroutineScope {
        val reads = sources
        val listed = if (reads.runs) async { scheduleRepository.listSchedules() } else null
        val runsRead = if (reads.runs) {
            val least = if (subject.scheduleId == null) 1 else RECENT_RUNS + 1
            val loaded = runs.takeIf { keepsDepth }
            async {
                readRuns(
                    before = null,
                    wanted = maxOf(least, loaded?.items?.size ?: 0),
                    maxPages = maxOf(MAX_PAGES_PER_READ, loaded?.read ?: 0),
                )
            }
        } else {
            null
        }
        val agents = if (reads.events && subject.automationId == null) async { agentRepository.getAgents() } else null
        val eventsRead = if (reads.events) readEvents(wanted = events.takeIf { keepsDepth }?.items?.size ?: 0) else null

        listed?.await()?.getOrNull()?.let { schedules = it.schedules }
        agents?.await()?.getOrNull()?.let { found -> agentNames = found.associate { it.id to it.name.orEmpty() } }
        // Without names every row would read "Deleted schedule".
        val namesFailed = listed != null && listed.await() !is Result.Success && schedules.isEmpty()
        val newestRuns = runsRead?.await()?.takeUnless { namesFailed }
        val newestEvents = eventsRead?.getOrNull()
        newestRuns?.let { runs = it }
        newestEvents?.let { events = it }
        publish {
            it.copy(
                isLoading = false,
                isRefreshing = false,
                isLoadingMore = false,
                loadFailed = (reads.runs && newestRuns == null) || (reads.events && newestEvents == null),
                connectionGone = eventsRead is Result.Error &&
                    ServerErrorCode.generationCodeOf((eventsRead.exception as? ApiException)?.body) ==
                    EventErrorCode.CONNECTION_NOT_FOUND,
                moreFailed = false,
            )
        }
    }

    /** Narrows the loaded lines; Load more keeps reading everything under it. */
    fun setResultFilter(filter: RunResultFilter) = publish { it.copy(resultFilter = filter) }

    /**
     * The next page, or for one schedule the pages up to its next run. Of two sources, the one read less
     * far back: the other's older lines are waiting for it (see [mergeActivity]).
     */
    fun loadMore() {
        if (loading?.isActive == true) return
        val runsBefore = runs?.next
        val eventsBefore = events?.next
        if (runsBefore == null && eventsBefore == null) return
        val readsRuns = runsBefore != null && (eventsBefore == null || runsEnd().orEmpty() >= eventsEnd().orEmpty())
        _uiState.update { it.copy(isLoadingMore = true, moreFailed = false) }
        loading = viewModelScope.launch {
            val succeeded = if (readsRuns) appendRuns(runsBefore) else appendEvents(eventsBefore)
            publish { it.copy(isLoadingMore = false, moreFailed = !succeeded) }
        }
    }

    private suspend fun appendRuns(before: String?): Boolean {
        val page = readRuns(before, wanted = 1) ?: return false
        val known = runs?.items.orEmpty()
        runs = Pages(known + page.items.filter { run -> known.none { it.id == run.id } }, page.next, (runs?.read ?: 0) + page.read)
        return true
    }

    private suspend fun appendEvents(before: String?): Boolean {
        val page = eventPage(before).getOrNull() ?: return false
        val known = events?.items.orEmpty()
        events = Pages(known + page.activity.filter { event -> known.none { it.id == event.id } }, page.next, (events?.read ?: 0) + 1)
        return true
    }

    /**
     * Pages from [before] until [wanted] runs of this schedule are in, the history ends, or
     * [maxPages] pages are read. Null on a failed read.
     */
    private suspend fun readRuns(
        before: String?,
        wanted: Int,
        maxPages: Int = MAX_PAGES_PER_READ,
    ): Pages<ScheduleRunEntry>? {
        val collected = mutableListOf<ScheduleRunEntry>()
        var cursor = before
        var pages = 0
        do {
            val page = when (val result = scheduleRepository.listRunHistory(before = cursor, limit = PAGE_SIZE)) {
                is Result.Success -> result.data
                else -> return null
            }
            collected += page.runs.filter { subject.scheduleId == null || it.scheduleId == subject.scheduleId }
            cursor = page.next
            pages++
        } while (cursor != null && collected.size < wanted && pages < maxPages)
        return Pages(collected, cursor, pages)
    }

    /** The newest events, by as many pages as hold [wanted]. */
    private suspend fun readEvents(wanted: Int): Result<Pages<EventActivity>> {
        val collected = mutableListOf<EventActivity>()
        var cursor: String? = null
        var pages = 0
        do {
            when (val result = eventPage(cursor)) {
                is Result.Success -> {
                    collected += result.data.activity
                    cursor = result.data.next
                }
                is Result.Error -> return result
                is Result.Loading -> return result
            }
            pages++
        } while (cursor != null && collected.size < wanted)
        return Result.Success(Pages(collected.distinctBy { it.id }, cursor, pages))
    }

    private fun runsEnd(): String? = runs?.takeIf { it.next != null }?.items?.lastOrNull()?.at

    private fun eventsEnd(): String? = events?.takeIf { it.next != null }?.items?.lastOrNull()?.receivedAt

    private fun publish(change: (ScheduleRunsUiState) -> ScheduleRunsUiState) {
        val runRows = scheduleRunRows(runs?.items.orEmpty(), schedules)
        val eventRows = events?.items.orEmpty().map { event ->
            EventActivityRow(event, agentNames[event.agentId]?.takeIf { it.isNotBlank() })
        }
        val all = if (events == null) runRows else mergeActivity(runRows, eventRows, runsEnd(), eventsEnd())
        val hasMore = runs?.next != null || events?.next != null
        _uiState.update { state ->
            val next = change(state)
            next.copy(
                rows = all.filter(next.resultFilter::matches),
                hasRuns = all.isNotEmpty(),
                hasMore = hasMore,
                lookedBackTo = all.lastOrNull()?.at.takeIf { hasMore && next.resultFilter != RunResultFilter.ALL },
            )
        }
    }

    private companion object {
        const val PAGE_SIZE = 50
        const val MAX_PAGES_PER_READ = 4
    }
}
