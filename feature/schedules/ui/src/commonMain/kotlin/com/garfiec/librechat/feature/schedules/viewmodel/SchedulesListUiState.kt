package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleLimits
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView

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
    /** The server has the MCP consent routes (v0.8.9-rc1). Unknown version: false. */
    val consentRoutesAvailable: Boolean = false,
    /** The consent routes take the owner's choice of tools (0.8.10-rc1). Unknown server: false. */
    val grantChoices: Boolean = false,
    /** The server keeps a run history (0.8.10-rc1): the bar offers Activity. Unknown server: false. */
    val runHistory: Boolean = false,
    val consent: ScheduleConsentSheetState? = null,
) {
    val isAtLimit: Boolean
        get() = limits.maxPerUser > 0 && schedules.size >= limits.maxPerUser

    /** Create, edit, pause, run and confirm consent: CREATE, on a server that can run schedules. */
    val canWrite: Boolean get() = canCreate && !writesUnavailable

    /**
     * Whether [schedule] offers the MCP consent sheet: an rc1+ server that asks for consent on this
     * deployment, or a schedule that already carries one (web `canInspectConsent`). Anyone who can
     * see the schedule may inspect it; only Confirm needs CREATE.
     */
    fun offersConsent(schedule: Schedule): Boolean =
        consentRoutesAvailable && (limits.mcpConsent == true || schedule.hasMcpConsent == true)
}

/** What the last consent write did, shown in the sheet under the controls. */
enum class ConsentMessage { CONFIRMED, REVOKED, FAILED }

/** The open MCP consent sheet for one schedule. */
@Immutable
data class ScheduleConsentSheetState(
    val scheduleId: String,
    val scheduleName: String,
    /** USE + CREATE, as the confirm route requires; inspecting and revoking need neither. */
    val canConfirm: Boolean,
    /** The server takes the owner's choice of tools (0.8.10-rc1); before, Confirm takes the offer whole. */
    val grantChoices: Boolean = false,
    val view: ScheduleMcpConsentView? = null,
    /** The owner's ticks, from [view]'s offer; set with every view read under [grantChoices]. */
    val choice: GrantChoice? = null,
    val isLoading: Boolean = true,
    /** The view could not be read: the sheet offers Retry. */
    val loadFailed: Boolean = false,
    /** A confirm or revoke is in flight. */
    val isWriting: Boolean = false,
    /** As typed; null until the owner types, which shows [defaultHours]. */
    val hoursText: String? = null,
    val message: ConsentMessage? = null,
) {
    val maxLifetimeHours: Int? get() = view?.offer?.maxLifetimeHours

    /**
     * A grant that runs out before the next run leaves the schedule without its tools, so where the
     * owner chooses tools it starts at the longest the operator allows; the older offer took 1 hour.
     */
    val defaultHours: Int get() = if (grantChoices) maxLifetimeHours ?: DEFAULT_CONSENT_HOURS else DEFAULT_CONSENT_HOURS

    val hoursShown: String get() = hoursText ?: defaultHours.toString()

    /** The typed hours, when they are a whole number the offer allows. */
    val validHours: Int?
        get() {
            val max = maxLifetimeHours ?: return null
            return hoursShown.trim().toIntOrNull()?.takeIf { it in 1..max }
        }

    val showsConfirm: Boolean get() = canConfirm && view?.offer != null

    val canSubmitConfirm: Boolean
        get() = showsConfirm && validHours != null && !isWriting && !isLoading &&
            (!grantChoices || choice?.allowsSomething == true)

    /** Web parity: any viewer may revoke a recorded authorization that isn't already revoked. */
    val showsRevoke: Boolean
        get() = view?.revision != null && view.state != ScheduleMcpConsentState.REVOKED

    companion object {
        const val DEFAULT_CONSENT_HOURS = 1
    }
}
