package com.garfiec.librechat.core.model.events

import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.permissions.Permission
import com.garfiec.librechat.core.model.permissions.PermissionType
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.permissions.hasAccessStrictOrDenied
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * An event automation (0.9.0-rc1, upstream `Subscription`): when [events] arrive on [connection], run
 * [agentId] with [prompt] as its owner. Wire enums stay strings, so a value a newer server adds is
 * shown as itself instead of failing the list.
 */
@Serializable
data class EventSubscription(
    val id: String,
    val connection: String = "",
    val agentId: String = "",
    val events: List<String> = emptyList(),
    val filters: EventFilters = EventFilters(),
    @SerialName("when") val conditions: EventConditions? = null,
    val group: EventGroup? = null,
    val after: List<EventAction> = emptyList(),
    val prompt: String = "",
    /** One of [EventActors]. */
    val actors: String = "",
    val bots: Boolean = false,
    val cap: EventCap? = null,
    val window: EventWindow? = null,
    val chatProjectId: String? = null,
    val enabled: Boolean = false,
    /** Sent back as `expectedRevision`, so an edit from a stale copy is refused. */
    val revision: Int = 0,
    /** The server turned it off; the owner turning it on again clears this. */
    val suspended: EventSuspension? = null,
) {
    val isOn: Boolean get() = enabled && suspended == null

    val conditionCount: Int get() = conditions?.rules?.size ?: 0
}

@Serializable
data class EventFilters(
    val repositories: List<String> = emptyList(),
    val branches: List<String> = emptyList(),
    val labels: List<String> = emptyList(),
    val types: List<String> = emptyList(),
    val teams: List<String> = emptyList(),
    val states: List<String> = emptyList(),
)

/** Only how many there are is read here. */
@Serializable
data class EventConditions(val match: String = "", val rules: List<JsonObject> = emptyList())

/** [by] is `item`, `event`, `repository` or `single`; [only] never starts a chat, it only continues one. */
@Serializable
data class EventGroup(val by: String = "", val only: Boolean = false)

@Serializable
data class EventAction(val kind: String = "")

@Serializable
data class EventCap(val perHour: Int = 0)

@Serializable
data class EventWindow(val ms: Long = 0)

/** [failures] runs in a row had failed when the server turned it off. */
@Serializable
data class EventSuspension(val reason: String = "", val at: String? = null, val failures: Int = 0)

/** Whose events may start a run. */
object EventActors {
    const val LINKED = "linked"
    const val WRITE = "write"
    const val ANY = "any"
}

@Serializable
data class EventSubscriptionsResponse(
    val subscriptions: List<EventSubscription> = emptyList(),
    /** False while the deployment can't put a run on record, and so starts none; null when it doesn't say. */
    val recorded: Boolean? = null,
    /** The [EventActors] rules the deployment can decide; null when it doesn't say, which is all of them. */
    val actors: List<String>? = null,
)

/** A source of events someone connected and shared with the caller. */
@Serializable
data class EventConnection(
    val id: String,
    /** One of [EventProviders]. */
    val provider: String = "",
    /** The account the app is installed on, or a webhook source's name. */
    val account: String = "",
    /** `active`, or `suspended` while the provider holds the install. */
    val status: String = "",
)

object EventProviders {
    const val GITHUB = "github"
    const val LINEAR = "linear"
    const val WEBHOOK = "webhook"
}

@Serializable
data class EventConnectionsResponse(val connections: List<EventConnection> = emptyList())

/** Tool access by subscription id, as [ScheduleMcpConsentState]; one that couldn't be read is absent. */
@Serializable
data class EventGrantStates(val states: Map<String, String> = emptyMap())

/** One delivery's run. [key] names the delivery. */
@Serializable
data class EventRun(
    val key: String,
    /** One of [ScheduleRunStatus]. */
    val status: String = "",
    val firedAt: String? = null,
    /** A code for why it ended as it did. */
    val reason: String? = null,
    /** A code for why it ran without its agent's tools. */
    val withheld: String? = null,
    val conversationId: String? = null,
) {
    /** The chat a tap opens: only a run that began has one worth opening. */
    val chatId: String? get() = conversationId?.takeIf { status in ScheduleRunStatus.CHAT_RUNS }

    /** It finished, but without tools its agent has. */
    val ranWithoutTools: Boolean get() = status == ScheduleRunStatus.SUCCESS && withheld != null
}

/** Newest first. */
@Serializable
data class EventRunsResponse(val runs: List<EventRun> = emptyList())

/** Turns a subscription on or off, leaving everything else, its tool access included, as it is. */
@Serializable
data class SetEventEnabledRequest(val enabled: Boolean, val expectedRevision: Int)

/** The codes an event automation's own refusals carry that the app words. */
object EventErrorCode {
    const val NOT_FOUND = "subscription_not_found"
    const val CONFLICT = "subscription_conflict"
    const val AGENT_UNAVAILABLE = "agent_unavailable"
    const val CONNECTION_NOT_FOUND = "connection_not_found"
    const val PROJECT_UNAVAILABLE = "project_unavailable"
}

/**
 * Whether event automations show in the app: the server runs them, the role may use them (strict: an
 * older server's role has no such permission), and the server isn't a clustered worker, which answers
 * every events route 501.
 */
fun StartupConfig?.offersEventAutomations(role: UserRolePermissions?): Boolean =
    this?.agentEventsEnabled == true && automationsUnavailable == null &&
        role.hasAccessStrictOrDenied(PermissionType.AGENT_EVENTS, Permission.USE)
