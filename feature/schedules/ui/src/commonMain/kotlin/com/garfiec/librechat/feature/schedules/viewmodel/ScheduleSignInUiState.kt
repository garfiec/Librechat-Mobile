package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.integration.BackgroundSignInFailure
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import com.garfiec.librechat.core.model.schedule.Schedule
import kotlin.time.Instant

enum class ScheduleSignInNeed {
    /** Schedules here need no background sign-in, this user can't store one, or it isn't known. */
    NONE,

    /** Every schedule pauses at its next run until the user signs in. */
    MISSING,
    ACTIVE,
}

/** The background sign-in (0.9.0-rc1) the user's schedules run with, on the servers that ask for one. */
@Immutable
data class ScheduleSignInUiState(
    val need: ScheduleSignInNeed = ScheduleSignInNeed.NONE,
    /** When it ends if nothing uses it before then. */
    val expiresAt: Instant? = null,
    /** A start, or the check after one, is out, or the server asked to wait. */
    val busy: Boolean = false,
    val signIn: McpOAuthLaunch.InApp? = null,
    val failure: BackgroundSignInFailure? = null,
    val browserUrl: String? = null,
    /** The account to sign in with, as the user knows it. */
    val account: String? = null,
) {
    /**
     * Whether the sign-in ends before any of [schedules] runs. A run in time usually moves the end
     * later (up to a fixed age the status doesn't tell), so it counts for the others.
     */
    fun endsBeforeNextRunOf(schedules: List<Schedule>): Boolean {
        if (need != ScheduleSignInNeed.ACTIVE || expiresAt == null) return false
        val next = schedules.filter { it.enabled }.mapNotNull { it.nextRunAt?.let(Instant::parseOrNull) }.minOrNull()
        return next != null && next > expiresAt
    }
}
