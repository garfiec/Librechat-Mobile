package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.events.EventActivity
import com.garfiec.librechat.core.model.events.EventOutcome
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.schedule.ScheduleTarget

/** One line of Activity. */
@Immutable
sealed interface ActivityRow {
    /** Unique in the list. */
    val id: String

    /** ISO-8601. */
    val at: String?

    /** The result chip it is listed under; null for none but All. */
    val result: RunResultFilter?
}

/** One run as the history lists it. */
@Immutable
data class ScheduleRunRow(
    override val id: String,
    val scheduleId: String,
    /** Null for a schedule deleted since. */
    val scheduleName: String?,
    /** Raw; see [ScheduleRunStatus]. */
    val status: String,
    /** ISO-8601: when it fired, else when it was due. */
    override val at: String?,
    val durationMs: Long?,
    /** The chat a tap opens; null for a run that never began. */
    val conversationId: String?,
    /** A fixed-chat run waiting on the owner or still going: its review can decide or stop it. */
    val reviewable: Boolean,
) : ActivityRow {
    override val result: RunResultFilter? get() = runResult(status)
}

/** What one event did for one of the user's automations. */
@Immutable
data class EventActivityRow(val event: EventActivity, val agentName: String? = null) : ActivityRow {
    override val id: String get() = "event:${event.id}"
    override val at: String get() = event.receivedAt

    /** MIRRORED from upstream `classifyEvent` (scripts/mirrors.json: event-activity-result). */
    override val result: RunResultFilter?
        get() {
            val run = event.run
            return when {
                run != null -> runResult(run.status)
                event.outcome == EventOutcome.FAILED -> RunResultFilter.FAILED
                event.outcome == EventOutcome.SKIPPED || event.outcome == EventOutcome.DUPLICATE -> RunResultFilter.SKIPPED
                else -> null
            }
        }
}

/** Rows for [runs], named from [schedules] (web `buildActivityRows`). */
fun scheduleRunRows(runs: List<ScheduleRunEntry>, schedules: List<Schedule>): List<ScheduleRunRow> {
    val byId = schedules.associateBy { it.id }
    return runs.map { run ->
        val schedule = byId[run.scheduleId]
        ScheduleRunRow(
            id = run.id,
            scheduleId = run.scheduleId,
            scheduleName = schedule?.name,
            status = run.status,
            at = run.at,
            durationMs = run.durationMs,
            conversationId = run.chatId,
            reviewable = schedule?.target == ScheduleTarget.FIXED && run.conversationId != null &&
                (run.status == ScheduleRunStatus.REQUIRES_ACTION || run.status == ScheduleRunStatus.STARTED),
        )
    }
}

/** Which results Activity lists (web `ActivityResultFilter`, with waiting runs as their own bucket). */
enum class RunResultFilter {
    ALL,
    FAILED,
    SUCCEEDED,
    SKIPPED,
    NEEDS_YOU,
    ;

    fun matches(row: ActivityRow): Boolean = this == ALL || row.result == this
}

private fun runResult(status: String): RunResultFilter? = when (status) {
    ScheduleRunStatus.SUCCESS -> RunResultFilter.SUCCEEDED
    ScheduleRunStatus.ERROR, ScheduleRunStatus.INTERRUPTED, ScheduleRunStatus.REFUSED -> RunResultFilter.FAILED
    ScheduleRunStatus.SKIPPED_OVERLAP, ScheduleRunStatus.SKIPPED_BALANCE, ScheduleRunStatus.SKIPPED_CAP ->
        RunResultFilter.SKIPPED
    ScheduleRunStatus.REQUIRES_ACTION -> RunResultFilter.NEEDS_YOU
    else -> null
}

/**
 * [runs] and [events] as one list, newest first. Each source is read a page at a time, so while one has
 * older pages the list stops at the oldest line read from it: [runsEnd] and [eventsEnd], null once a
 * source is read to its end. Older lines of the other source wait until both have been read that far.
 */
fun mergeActivity(
    runs: List<ScheduleRunRow>,
    events: List<EventActivityRow>,
    runsEnd: String?,
    eventsEnd: String?,
): List<ActivityRow> {
    val end = listOfNotNull(runsEnd, eventsEnd).maxOrNull()
    return (runs + events)
        .filter { end == null || it.at.orEmpty() >= end }
        .sortedByDescending { it.at.orEmpty() }
}

/** Activity: every schedule's runs and every event, or one schedule's or automation's ([filtered]). */
@Immutable
data class ScheduleRunsUiState(
    /** The loaded lines [resultFilter] lets through. */
    val rows: List<ActivityRow> = emptyList(),
    val resultFilter: RunResultFilter = RunResultFilter.ALL,
    /** Some line is loaded, whatever [resultFilter] lets through: the chips have something to narrow. */
    val hasRuns: Boolean = false,
    /** The server keeps a run history (0.9.0-rc1) the user may read; false hides the editor's recent runs. */
    val supported: Boolean = false,
    /** Events are listed too. */
    val hasEvents: Boolean = false,
    val isLoading: Boolean = false,
    /** A read the user pulled for. */
    val isRefreshing: Boolean = false,
    /** The last read failed, wholly or for one of its two sources; what was read before is kept. */
    val loadFailed: Boolean = false,
    /** One automation's events can't be read, because its connection is gone. */
    val connectionGone: Boolean = false,
    /** The last Load more failed. */
    val moreFailed: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** A further page exists. */
    val hasMore: Boolean = false,
    /** ISO-8601: how far back [resultFilter] has looked, while older pages exist. */
    val lookedBackTo: String? = null,
    /** The user manages events, so the feed can switch to what they did for [everyone]. */
    val canSwitchScope: Boolean = false,
    /** Listing what events did for everyone on the server, whose chats this user can't open. */
    val everyone: Boolean = false,
    /** Showing one schedule's runs or one automation's events. */
    val filtered: Boolean = false,
)
