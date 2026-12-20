package com.garfiec.librechat.feature.schedules.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.schedule_run_duration_hours
import com.garfiec.librechat.feature.schedules.resources.schedule_run_duration_minutes
import com.garfiec.librechat.feature.schedules.resources.schedule_run_duration_seconds
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_error
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_interrupted
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_refused
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_skipped
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_skipped_balance
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_skipped_cap
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_started
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_success
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_unknown
import com.garfiec.librechat.feature.schedules.resources.schedule_run_status_waiting
import org.jetbrains.compose.resources.stringResource

/** A run's status in words (web `activityRunLabels`). */
@Composable
fun runStatusLabel(status: String): String = stringResource(
    when (status) {
        ScheduleRunStatus.STARTED -> Res.string.schedule_run_status_started
        ScheduleRunStatus.REQUIRES_ACTION -> Res.string.schedule_run_status_waiting
        ScheduleRunStatus.SUCCESS -> Res.string.schedule_run_status_success
        ScheduleRunStatus.ERROR -> Res.string.schedule_run_status_error
        ScheduleRunStatus.INTERRUPTED -> Res.string.schedule_run_status_interrupted
        ScheduleRunStatus.SKIPPED_OVERLAP -> Res.string.schedule_run_status_skipped
        ScheduleRunStatus.SKIPPED_BALANCE -> Res.string.schedule_run_status_skipped_balance
        ScheduleRunStatus.SKIPPED_CAP -> Res.string.schedule_run_status_skipped_cap
        ScheduleRunStatus.REFUSED -> Res.string.schedule_run_status_refused
        else -> Res.string.schedule_run_status_unknown
    },
)

/** Success green, failure red, skipped amber, anything else neutral (web `classifyRunStatus`). */
@Composable
fun runStatusColor(status: String): Color {
    val colors = statusColors()
    return when (status) {
        ScheduleRunStatus.SUCCESS -> colors.success
        ScheduleRunStatus.ERROR, ScheduleRunStatus.INTERRUPTED, ScheduleRunStatus.REFUSED -> colors.error
        ScheduleRunStatus.SKIPPED_OVERLAP, ScheduleRunStatus.SKIPPED_BALANCE, ScheduleRunStatus.SKIPPED_CAP -> colors.warning
        else -> colors.neutral
    }
}

/** How long a run took, to the second under a minute and to the minute past an hour. */
@Composable
fun runDurationLabel(durationMs: Long): String {
    val seconds = (durationMs / MILLIS_PER_SECOND).coerceAtLeast(0)
    return when {
        seconds < SECONDS_PER_MINUTE -> stringResource(Res.string.schedule_run_duration_seconds, seconds.toInt())
        seconds < SECONDS_PER_HOUR -> stringResource(
            Res.string.schedule_run_duration_minutes,
            (seconds / SECONDS_PER_MINUTE).toInt(),
            (seconds % SECONDS_PER_MINUTE).toInt(),
        )
        else -> stringResource(
            Res.string.schedule_run_duration_hours,
            (seconds / SECONDS_PER_HOUR).toInt(),
            (seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE).toInt(),
        )
    }
}

private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L
