package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventTestResult
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState

/** The user's event automations (0.9.0-rc1), as the Automations list and one automation's page show them. */
@Immutable
data class EventAutomationsUiState(
    /** The server runs event automations and the role may use them. False leaves the list to schedules. */
    val usable: Boolean = false,
    /** Known to be not [usable], rather than still unread. */
    val notOffered: Boolean = false,
    /** Turning one on or off and allowing it tools need CREATE; deleting it doesn't. */
    val canWrite: Boolean = false,
    val rows: List<EventAutomationRow> = emptyList(),
    /** A list has arrived, so an automation missing from [rows] is gone. */
    val isLoaded: Boolean = false,
    val loadFailed: Boolean = false,
    /** The server can't put runs on record yet, so no event starts one. */
    val notRecorded: Boolean = false,
    /** The connections shared with this user; null while unread. */
    val connections: List<EventConnection>? = null,
    /** The list: what this user may do with event connections. */
    val setupAccess: EventSetupAccess = EventSetupAccess(),
    /** The deployment lets an owner start a run by hand. */
    val manualRuns: Boolean = false,
    /** The agents this user can open, by id. */
    val agentNames: Map<String, String> = emptyMap(),
    /** The automations a write is in flight for. */
    val busyIds: Set<String> = emptySet(),
    val notice: EventAutomationsNotice? = null,
    val consent: RunGrantSheetState? = null,
    /** One automation's page: its last runs, null until read. */
    val runs: List<EventRun>? = null,
    val runsFailed: Boolean = false,
    /** One automation's page: its tool access, null until read. */
    val grant: ScheduleMcpConsentView? = null,
    /** One automation's page: the project its new chats go to, empty where it can't be opened and null until read. */
    val project: List<ProjectChoice>? = null,
    /** One automation's page: where the web app opens it. */
    val webUrl: String? = null,
    /** One automation's page: the open sample test. */
    val test: EventTestState? = null,
    /** One automation's page: the run started by hand, until the page closes. */
    val manualRun: EventManualRun? = null,
)

/** A made-up event of [type] put through the saved rules; neither [result] nor [failed] while it is read. */
@Immutable
data class EventTestState(val type: String, val result: EventTestResult? = null, val failed: Boolean = false)

/** A run started by hand; [status] is null until the server says what came of it. */
@Immutable
data class EventManualRun(val status: String? = null, val chatId: String? = null) {
    val isWaiting: Boolean get() = status == null

    companion object {
        const val UNCONFIRMED = "unconfirmed"
    }
}

@Immutable
data class EventAutomationRow(
    val automation: EventSubscription,
    /** Null when the connection is gone, or not shared with this user any more. */
    val connection: EventConnection? = null,
    val agentName: String? = null,
    val attention: EventAttention? = null,
)

/** Why an automation that should be working isn't, or works without its tools. */
enum class EventAttention {
    /** The server turned it off after runs failed in a row. */
    FAILURES,
    CONNECTION_GONE,

    /** The deployment can't check who caused an event, so people's events start nothing. */
    ACTORS_UNDECIDED,
    TOOLS_NOT_ALLOWED,
    TOOLS_EXPIRED,
    TOOLS_CHANGED,
}

/** What a write came to, in the screen's words. */
enum class EventAutomationsNotice {
    /** It changed elsewhere: the list now shows the current one, to try again. */
    CONFLICT,
    GONE,
    AGENT_UNAVAILABLE,
    CONNECTION_GONE,
    PROJECT_UNAVAILABLE,
    FAILED,
    DELETED,
}

/**
 * MIRRORED from upstream `eventItem` and `grantLabels` (scripts/mirrors.json: event-attention). One the
 * user turned off needs nothing from them, unlike the web's list, which still asks for its tools.
 *
 * [connected] and [decided] are null while unknown; an unknown never counts against an automation.
 */
fun EventSubscription.attention(connected: Set<String>?, decided: List<String>?, grantState: String?): EventAttention? = when {
    suspended != null -> EventAttention.FAILURES
    !enabled -> null
    connected != null && connection !in connected -> EventAttention.CONNECTION_GONE
    decided != null && actors !in decided -> EventAttention.ACTORS_UNDECIDED
    else -> when (grantState) {
        ScheduleMcpConsentState.MISSING, ScheduleMcpConsentState.REVOKED -> EventAttention.TOOLS_NOT_ALLOWED
        ScheduleMcpConsentState.EXPIRED -> EventAttention.TOOLS_EXPIRED
        ScheduleMcpConsentState.CHANGED -> EventAttention.TOOLS_CHANGED
        else -> null
    }
}
