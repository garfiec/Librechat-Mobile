package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.schedule.ScheduleTarget

/** One run as the history lists it. */
@Immutable
data class ScheduleRunRow(
    val id: String,
    val scheduleId: String,
    /** Null for a schedule deleted since. */
    val scheduleName: String?,
    /** Raw; see [ScheduleRunStatus]. */
    val status: String,
    /** ISO-8601: when it fired, else when it was due. */
    val at: String?,
    val durationMs: Long?,
    /** The chat a tap opens; null for a run that never began. */
    val conversationId: String?,
    /** A fixed-chat run waiting on the owner or still going: its review can decide or stop it. */
    val reviewable: Boolean,
)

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
    NEEDS_YOU,
    ;

    fun matches(status: String): Boolean = when (this) {
        ALL -> true
        FAILED -> status in FAILED_RUNS
        SUCCEEDED -> status == ScheduleRunStatus.SUCCESS
        NEEDS_YOU -> status == ScheduleRunStatus.REQUIRES_ACTION
    }
}

private val FAILED_RUNS = setOf(ScheduleRunStatus.ERROR, ScheduleRunStatus.INTERRUPTED, ScheduleRunStatus.REFUSED)

/** The run history, of every schedule or of one ([filtered]). */
@Immutable
data class ScheduleRunsUiState(
    /** The loaded runs [resultFilter] lets through. */
    val rows: List<ScheduleRunRow> = emptyList(),
    val resultFilter: RunResultFilter = RunResultFilter.ALL,
    /** Some run is loaded, whatever [resultFilter] lets through: the chips have something to narrow. */
    val hasRuns: Boolean = false,
    /** The server keeps a run history (0.8.10-rc1); false hides every way in. */
    val supported: Boolean = false,
    val isLoading: Boolean = false,
    /** A read the user pulled for. */
    val isRefreshing: Boolean = false,
    val loadFailed: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** A further page exists. */
    val hasMore: Boolean = false,
    /** Showing one schedule's runs. */
    val filtered: Boolean = false,
)
