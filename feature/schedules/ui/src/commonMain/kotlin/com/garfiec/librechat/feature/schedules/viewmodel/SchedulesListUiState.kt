package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleLimits
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState

@Immutable
data class SchedulesListUiState(
    val schedules: List<Schedule> = emptyList(),
    val limits: ScheduleLimits = ScheduleLimits(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    /**
     * Fail-CLOSED: only true when SCHEDULES.CREATE is explicitly granted. Create, edit, delete and
     * run-now are all gated on it, matching the routes — every write requires USE **and** CREATE.
     */
    val canCreate: Boolean = false,
    /** The schedule a write is in flight for, so one row can show progress without locking the list. */
    val busyScheduleId: String? = null,
    /** True once the server has said this deployment does not have the feature on at all. */
    val isDisabledOnServer: Boolean = false,
    /** The server can't run automations (`automationsUnavailable`): schedules are read-only, delete aside. */
    val writesUnavailable: Boolean = false,
    /** A write answered `501 SCHEDULES_NOT_SUPPORTED`: the config said otherwise, but the server is clustered. */
    val serverRefusedWrites: Boolean = false,
    val notice: SchedulesListNotice? = null,
    /** The server has the MCP consent routes (v0.8.9-rc1). Unknown version: false. */
    val consentRoutesAvailable: Boolean = false,
    /** The consent routes take the owner's choice of tools (0.9.0-rc1). Unknown server: false. */
    val grantChoices: Boolean = false,
    /** The server keeps a run history (0.9.0-rc1): the bar offers Activity. Unknown server: false. */
    val runHistory: Boolean = false,
    val consent: RunGrantSheetState? = null,
    /** Schedules still paused for want of a background sign-in just after one was stored, to turn on together. */
    val turnOnOffer: List<Schedule> = emptyList(),
    /** One-shot: how many of the offered schedules the server refused to turn on. */
    val turnOnShortfall: TurnOnShortfall? = null,
) {
    val isAtLimit: Boolean
        get() = limits.maxPerUser > 0 && schedules.size >= limits.maxPerUser

    /** Schedules can be read and deleted here, never written or run. */
    val readOnly: Boolean get() = writesUnavailable || serverRefusedWrites

    /** Create, edit, pause, run and confirm consent: CREATE, on a server that can run schedules. */
    val canWrite: Boolean get() = canCreate && !readOnly

    /**
     * Whether [schedule] offers the MCP consent sheet: an rc1+ server that asks for consent on this
     * deployment, or a schedule that already carries one (web `canInspectConsent`). Anyone who can
     * see the schedule may inspect it; only Confirm needs CREATE.
     */
    fun offersConsent(schedule: Schedule): Boolean =
        consentRoutesAvailable && (limits.mcpConsent == true || schedule.hasMcpConsent == true)
}

data class TurnOnShortfall(val turnedOn: Int, val asked: Int)

/** A refused write the list words itself rather than showing the server's prose. */
enum class SchedulesListNotice {
    /** `501 SCHEDULES_NOT_SUPPORTED`. */
    CLUSTERED,

    /** A run or a switch refused with `skipped: sign_in_required`: no stored background sign-in. */
    SIGN_IN_REQUIRED,

    /** A background sign-in was just stored. */
    SIGNED_IN,

    /** Run now started nothing: a run is going, no balance, too many runs, or the message limit. */
    RUN_OVERLAP,
    RUN_BALANCE,
    RUN_CAPACITY,
    RUN_RATE_LIMITED,

    /** Run now started nothing, for a reason the list has no words for. */
    RUN_FAILED,

    /** Run now started nothing and the server turned the schedule off. */
    AGENT_DELETED,
    PERMISSION_REVOKED,
    PROJECT_DELETED,
    PROJECT_REQUIRED,
}
