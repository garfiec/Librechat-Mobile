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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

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
    /** By [EventLimit]; one this app doesn't know stays in here, so an edit can send it back. */
    val filters: Map<String, List<String>> = emptyMap(),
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
    /** The agent may follow a pull request from its chat. */
    val watch: Boolean = false,
    /** Only whether any is set is read here. */
    val codeWorkspaces: List<JsonObject> = emptyList(),
    val enabled: Boolean = false,
    /** Sent back as `expectedRevision`, so an edit from a stale copy is refused. */
    val revision: Int = 0,
    /** The server turned it off; the owner turning it on again clears this. */
    val suspended: EventSuspension? = null,
) {
    val isOn: Boolean get() = enabled && suspended == null

    val conditionCount: Int get() = conditions?.rules?.size ?: 0

    val hasCodeWorkspaces: Boolean get() = codeWorkspaces.isNotEmpty()
}

/** What an automation can be limited to: each a list of values, any of which an event may match. */
object EventLimit {
    const val REPOSITORIES = "repositories"
    const val BRANCHES = "branches"
    const val LABELS = "labels"
    const val TYPES = "types"
    const val TEAMS = "teams"
    const val STATES = "states"
}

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
    /** The deployment lets an owner start a run by hand. */
    val manualRuns: Boolean = false,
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
    /** [EventConnectionKind], where the provider has more than one. */
    val kind: String? = null,
    val shape: EventShape = EventShape(),
) {
    val isSuspended: Boolean get() = status == "suspended"

    /** Its webhooks are made for the repositories an automation names, so it has to name some. */
    val needsRepositories: Boolean get() = kind == EventConnectionKind.GITHUB_TOKEN
}

object EventConnectionKind {
    const val GITHUB_TOKEN = "github_token"
}

/**
 * What an automation on a connection may set (upstream `SubscriptionShape`): the server refuses the
 * rest. The defaults stand in for a server that doesn't say, as the web's `ASSUMED` does.
 */
@Serializable
data class EventShape(
    /** The [EventLimit]s its events carry. */
    val filters: List<String> = listOf(EventLimit.REPOSITORIES, EventLimit.BRANCHES, EventLimit.LABELS),
    /** The [EventActors] rules it accepts. */
    val actors: List<String> = listOf(EventActors.LINKED, EventActors.WRITE, EventActors.ANY),
    val bots: Boolean = true,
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
    /** Left out in an [EventActivity], which is the delivery. */
    val key: String = "",
    /** One of [ScheduleRunStatus]. */
    val status: String = "",
    val firedAt: String? = null,
    /** A code for why it ended as it did. */
    val reason: String? = null,
    /** A code for why it ran without its agent's tools. */
    val withheld: String? = null,
    val conversationId: String? = null,
    /** How posting the answer back went, for an automation that replies. */
    val reply: EventReply? = null,
) {
    /** The chat a tap opens: only a run that began has one worth opening. */
    val chatId: String? get() = conversationId?.takeIf { status in ScheduleRunStatus.CHAT_RUNS }

    /** It finished, but without tools its agent has. */
    val ranWithoutTools: Boolean get() = status == ScheduleRunStatus.SUCCESS && withheld != null
}

/** [status] is `sending`, `sent` or `failed`; [code] says why it failed. */
@Serializable
data class EventReply(val status: String = "", val code: String? = null)

/**
 * What one event did for one automation (upstream `EventActivity`). Never the event's text, only what
 * names it.
 */
@Serializable
data class EventActivity(
    val id: String,
    val type: String = "",
    val receivedAt: String = "",
    /** What it is about, such as `owner/repo#12`, and its page. */
    val label: String? = null,
    val url: String? = null,
    /** Who caused it, as the provider shows them. */
    val actor: String? = null,
    /** One of [EventOutcome]. */
    val outcome: String = "",
    /** For a skipped or failed event: a code for why. */
    val reason: String? = null,
    /** For one a condition turned away: that condition's index. */
    val rule: Int? = null,
    /** The run it started, once one is on record. */
    val run: EventRun? = null,
    /** Set only in the list across automations. */
    val agentId: String? = null,
)

object EventOutcome {
    const val PENDING = "pending"
    const val QUEUED = "queued"
    const val DUPLICATE = "duplicate"
    const val SKIPPED = "skipped"
    const val FAILED = "failed"
}

/** The [EventActivity.type] of a run the owner started by hand. */
const val MANUAL_EVENT = "subscription.manual"

/** Newest first; [next] asks for the page after it. */
@Serializable
data class EventActivityPage(val activity: List<EventActivity> = emptyList(), val next: String? = null)

/** Newest first. */
@Serializable
data class EventRunsResponse(val runs: List<EventRun> = emptyList())

/** Turns a subscription on or off, leaving everything else, its tool access included, as it is. */
@Serializable
data class SetEventEnabledRequest(val enabled: Boolean, val expectedRevision: Int)

/** What a new automation is created with. What it leaves out gets the server's default. */
@Serializable
data class CreateEventAutomationRequest(
    val connection: String,
    val agentId: String,
    val events: List<String>,
    val prompt: String,
    val actors: String,
    val bots: Boolean,
    val filters: Map<String, List<String>>? = null,
)

/** Renews, in the same write, the tool access an edit would otherwise end. */
@Serializable
data class RenewEventGrant(
    val offerDigest: String,
    /** The grant's revision, not the automation's. */
    val expectedRevision: String,
    val workspaceDigest: String? = null,
)

/** Only what an edit changes; null keeps what is stored. */
data class EventAutomationEdit(
    val events: List<String>? = null,
    val prompt: String? = null,
    val actors: String? = null,
    val bots: Boolean? = null,
    /** Every limit as it will stand; empty takes them all off. */
    val filters: Map<String, List<String>>? = null,
) {
    /**
     * Body of `PATCH /api/agents/events/subscriptions/:id`, fenced by the [revision] it was made from.
     * Taking every limit off needs `"filters": null`, which `explicitNulls = false` would drop.
     */
    fun toBody(revision: Int, renewal: RenewEventGrant?): JsonObject = buildJsonObject {
        put("expectedRevision", revision)
        events?.let { types -> putJsonArray("events") { types.forEach { add(it) } } }
        prompt?.let { put("prompt", it) }
        actors?.let { put("actors", it) }
        bots?.let { put("bots", it) }
        filters?.let { limits ->
            if (limits.isEmpty()) {
                put("filters", JsonNull)
            } else {
                putJsonObject("filters") {
                    limits.forEach { (key, values) -> putJsonArray(key) { values.forEach { add(it) } } }
                }
            }
        }
        renewal?.let {
            putJsonObject("authorization") {
                put("offerDigest", it.offerDigest)
                put("expectedRevision", it.expectedRevision)
                it.workspaceDigest?.let { digest -> put("workspaceDigest", digest) }
            }
        }
    }
}

/** Body of `POST …/:id/test`: one of the automation's own event types. */
@Serializable
data class TestEventRequest(val type: String)

/** What the saved automation would do with a made-up event; nothing runs. */
@Serializable
data class EventTestResult(
    val matched: Boolean = false,
    /** A code for the rule that turned it away. */
    val reason: String? = null,
    /** False while who caused the event is still to be checked on a real one. */
    val actorChecked: Boolean = false,
    /** What the agent would be told. */
    val input: String = "",
    /** `new`, or `following` when it only continues a chat that already follows the item. */
    val target: String = "",
)

/** Body of `POST …/:id/run`. */
@Serializable
data class RunEventRequest(val expectedRevision: Int)

/** The run is on its way; [key] asks what came of it. */
@Serializable
data class EventRunQueued(val key: String = "")

/** What came of a run started by hand: `pending`, `admitted` with its chat, `unconfirmed`, `skipped_*` or `refused`. */
@Serializable
data class EventRunReceipt(val status: String = PENDING, val conversationId: String? = null) {
    companion object {
        const val PENDING = "pending"
        const val ADMITTED = "admitted"
    }
}

/** Why the server would refuse to run an automation by hand. */
enum class EventManualBlock { OFF, LIMITED, CONDITIONS, GROUPED, REPLIES, FOLLOWS, GATHERS, FIELDS, TOOLS }

/**
 * Null when it can be run by hand. MIRRORED from upstream `canRunSubscriptionManually`
 * (scripts/mirrors.json: event-manual-run); the run route also needs tool access in force.
 */
fun EventSubscription.manualBlock(grantState: String?): EventManualBlock? = when {
    !isOn -> EventManualBlock.OFF
    filters.isNotEmpty() -> EventManualBlock.LIMITED
    conditions != null -> EventManualBlock.CONDITIONS
    group?.let { it.by != "event" || it.only } == true -> EventManualBlock.GROUPED
    after.isNotEmpty() -> EventManualBlock.REPLIES
    watch -> EventManualBlock.FOLLOWS
    window != null -> EventManualBlock.GATHERS
    INSERTED_FIELD.containsMatchIn(prompt) -> EventManualBlock.FIELDS
    grantState != ScheduleMcpConsentState.ACTIVE -> EventManualBlock.TOOLS
    else -> null
}

/** Upstream `PLACEHOLDER` (scripts/mirrors.json: event-placeholder). The closing braces are escaped: Android's regex engine rejects them bare. */
private val INSERTED_FIELD = Regex("""\{\{\s*[a-z][a-z0-9_]*(?:\.[a-z][a-z0-9_]*)*\s*\}\}""")

/** The codes an event automation's own refusals carry that the app words. */
object EventErrorCode {
    const val INVALID = "subscription_invalid"
    const val PLACEHOLDER = "subscription_placeholder"
    const val REPOSITORIES = "subscription_repositories"
    const val HOOKS = "subscription_hooks"
    const val LIMIT = "subscription_limit"
    const val GRANT_CHANGED = "subscription_grant_changed"
    const val CONNECTION_UNAVAILABLE = "connection_unavailable"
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
