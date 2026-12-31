package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.code.CodeWorkspaceSelection
import com.garfiec.librechat.core.model.events.CreateEventAutomationRequest
import com.garfiec.librechat.core.model.events.EventAction
import com.garfiec.librechat.core.model.events.EventActors
import com.garfiec.librechat.core.model.events.EventAutomationEdit
import com.garfiec.librechat.core.model.events.EventChange
import com.garfiec.librechat.core.model.events.EventCondition
import com.garfiec.librechat.core.model.events.EventConditions
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventFields
import com.garfiec.librechat.core.model.events.EventGroup
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventRule
import com.garfiec.librechat.core.model.events.EventShape
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventWindow

/** What the event automation editor edits. Anything else an automation holds is never sent, so it stays. */
@Immutable
data class EventDraft(
    val connectionId: String = "",
    val agentId: String = "",
    val events: List<String> = emptyList(),
    val prompt: String = "",
    /** One of [EventActors]. */
    val actors: String = "",
    val bots: Boolean = false,
    /** Values by [EventLimit], those this app doesn't know included. */
    val limits: Map<String, List<String>> = emptyMap(),
    /** Text still in a limit's field; it counts as added when the draft is saved. */
    val typing: Map<String, String> = emptyMap(),
    /** One condition met is enough, instead of all of them. */
    val matchesAny: Boolean = false,
    val conditions: List<EventCondition> = emptyList(),
    /** Conditions this app can't show; they go back as they came, after [conditions]. */
    val keptRules: List<EventRule> = emptyList(),
    /** [EventGroup.by]. */
    val groupBy: String = EventGroup.EVENT,
    /** [EventGroup.only]. */
    val onlyContinues: Boolean = false,
    /** Seconds the first event waits for more, as typed. Empty leaves it to the server, 0 never waits. */
    val wait: String = "",
    /** [EventWindow.ACROSS]. */
    val gathersAcross: Boolean = false,
    val after: List<EventAction> = emptyList(),
    val watch: Boolean = false,
    val projectId: String? = null,
    val workspaces: List<CodeWorkspaceSelection> = emptyList(),
) {
    /** The draft as a save would send it. */
    val settled: EventDraft
        get() = with(withAllTypedAdded()) {
            copy(
                prompt = prompt.trim(),
                events = events.sorted(),
                limits = limits.filterValues(List<String>::isNotEmpty),
                matchesAny = matchesAny && ruleCount > 0,
                conditions = conditions.map { it.settled },
                wait = waitOf(wait)?.asSeconds() ?: wait.trim(),
                gathersAcross = isGatheringAcross,
                // The server takes no replies while events gather across items.
                after = if (isGatheringAcross) after - REPLY else after,
            )
        }

    val ruleCount: Int get() = conditions.size + keptRules.size

    val replies: Boolean get() = REPLY in after && !isGatheringAcross

    /** A chat shared by several items, and a wait to gather them in. */
    val canGatherAcross: Boolean get() = EventGroup.canGatherAcross(groupBy) && (waitOf(wait) ?: 0) > 0

    val isGatheringAcross: Boolean get() = gathersAcross && canGatherAcross

    fun withReply(on: Boolean): EventDraft = copy(after = if (on) after + REPLY else after - REPLY)

    /** On another [connection], keeping only what it takes. */
    fun on(connection: EventConnection): EventDraft = with(connection.shape) {
        this@EventDraft.copy(
            connectionId = connection.id,
            groupBy = groupBy.takeIf { connectionId.isNotEmpty() && it in groups.orEmpty() }
                ?: groups?.firstOrNull() ?: EventGroup.EVENT,
            onlyContinues = onlyContinues && !groups.isNullOrEmpty(),
            wait = if (window) wait else "",
            gathersAcross = gathersAcross && groupWindow,
            after = if (reply == true) after else emptyList(),
            watch = this@EventDraft.watch && watch,
            conditions = if (conditions) this@EventDraft.conditions else emptyList(),
            projectId = projectId.takeIf { projectSelection },
            workspaces = if (codeWorkspaces) workspaces else emptyList(),
        )
    }

    fun withAllTypedAdded(): EventDraft = typing.keys
        .fold(this) { draft, limit -> draft.withTypedAdded(limit) }
        .run { copy(conditions = conditions.map { it.withTypedAdded() }) }

    /** Moves what was typed for [limit] into its values. */
    fun withTypedAdded(limit: String): EventDraft {
        val typed = typing[limit].orEmpty()
        // A label or a state is named freely, so a comma can be part of it.
        val values = if (limit == EventLimit.LABELS || limit == EventLimit.STATES) listOf(typed) else typed.split(',')
        val added = values.map(String::trim).filter(String::isNotEmpty)
        return copy(
            limits = if (added.isEmpty()) limits else limits + (limit to (limits[limit].orEmpty() + added).distinct()),
            typing = typing - limit,
        )
    }

    /** [groups] says whether the connection takes a grouping at all. */
    fun toCreateRequest(groups: Boolean): CreateEventAutomationRequest = settled.run {
        CreateEventAutomationRequest(
            connection = connectionId,
            agentId = agentId,
            events = events,
            prompt = prompt,
            actors = actors,
            bots = bots,
            filters = limits.ifEmpty { null },
            conditions = toConditions(),
            group = toGroup().takeIf { groups },
            after = after.ifEmpty { null },
            window = toWindow(),
            watch = watch.takeIf { it },
            chatProjectId = projectId,
            codeWorkspaces = workspaces.ifEmpty { null },
        )
    }

    private fun toConditions(): EventConditions? = EventConditions(
        match = if (matchesAny) EventConditions.ANY else EventConditions.ALL,
        rules = conditions.mapNotNull { it.toRule() } + keptRules,
    ).takeIf { it.rules.isNotEmpty() }

    private fun toGroup() = EventGroup(groupBy, onlyContinues)

    private fun toWindow(): EventWindow? =
        waitOf(wait)?.let { EventWindow(it, scope = EventWindow.ACROSS.takeIf { isGatheringAcross }) }

    /** What a save changes of [stored]. */
    fun changesTo(stored: EventDraft): EventAutomationEdit {
        val mine = settled
        val theirs = stored.settled
        return EventAutomationEdit(
            events = mine.events.takeIf { it != theirs.events },
            prompt = mine.prompt.takeIf { it != theirs.prompt },
            actors = mine.actors.takeIf { it != theirs.actors },
            bots = mine.bots.takeIf { it != theirs.bots },
            filters = change(mine.limits.ifEmpty { null }, theirs.limits.ifEmpty { null }),
            conditions = change(mine.toConditions(), theirs.toConditions()),
            group = mine.toGroup().takeIf { it != theirs.toGroup() },
            after = change(mine.after.ifEmpty { null }, theirs.after.ifEmpty { null }),
            window = change(mine.toWindow(), theirs.toWindow()),
            watch = mine.watch.takeIf { it != theirs.watch },
            chatProjectId = change(mine.projectId, theirs.projectId),
            codeWorkspaces = change(mine.workspaces.ifEmpty { null }, theirs.workspaces.ifEmpty { null }),
        )
    }

    private fun <T : Any> change(mine: T?, theirs: T?): EventChange<T>? = if (mine == theirs) null else EventChange(mine)

    /** Whether events that start nothing under [stored] would start a run under this draft. */
    fun letsMoreInThan(stored: EventDraft): Boolean {
        val mine = settled
        val theirs = stored.settled
        // Neither of "linked" and "write access" holds everyone the other does.
        val moreActors = mine.actors != theirs.actors && theirs.actors != EventActors.ANY
        val moreValues = theirs.limits.any { (limit, values) -> mine.limits[limit]?.let { values.containsAll(it) } != true }
        return moreActors || moreValues || mine.looserThan(theirs.toConditions()) || (mine.bots && !theirs.bots) ||
            // Another way to share chats lets events continue one they had no part in.
            (theirs.onlyContinues && (!mine.onlyContinues || mine.groupBy != theirs.groupBy)) || !theirs.events.containsAll(mine.events)
    }

    /**
     * Adding to "all of these" only narrows. Taking one away never counts as narrowing, even from "any of
     * these": an event without the fields of those left meets them all.
     */
    private fun looserThan(stored: EventConditions?): Boolean {
        stored ?: return false
        val mine = toConditions() ?: return true
        val keepsAll = mine.rules.containsAll(stored.rules)
        return !keepsAll || (mine.match == EventConditions.ANY && (stored.match != mine.match || mine.rules.size != stored.rules.size))
    }

    /**
     * What stops a save, in the order the editor shows its fields. [insertsFields] is whether the server
     * fills in the fields that instructions insert.
     */
    fun problems(connection: EventConnection?, stored: EventDraft, insertsFields: Boolean = false): List<EventDraftProblem> {
        val draft = settled

        // A value that was already stored is the server's to judge: it must not hold up another edit.
        fun added(limit: String) = draft.limits[limit].orEmpty() - stored.limits[limit].orEmpty().toSet()
        return listOfNotNull(
            EventDraftProblem.CONNECTION.takeIf { connection == null },
            EventDraftProblem.EVENTS.takeIf { draft.events.isEmpty() },
            EventDraftProblem.REPOSITORIES_MISSING.takeIf {
                connection?.needsRepositories == true && draft.limits[EventLimit.REPOSITORIES].isNullOrEmpty()
            },
            EventDraftProblem.REPOSITORY_FORMAT.takeIf { added(EventLimit.REPOSITORIES).any { !REPOSITORY.matches(it) } },
            EventDraftProblem.TYPE_FORMAT.takeIf { added(EventLimit.TYPES).any { !SENDER_TYPE.matches(it) } },
            EventDraftProblem.CONDITION_UNFINISHED.takeIf { it in draft.conditionProblems() },
            EventDraftProblem.CONDITION_UNCARRIED.takeIf { it in draft.conditionProblems() },
            EventDraftProblem.AGENT.takeIf { draft.agentId.isEmpty() },
            EventDraftProblem.PROMPT.takeIf { draft.prompt.isEmpty() },
            EventDraftProblem.INSERTED_TEXT.takeIf {
                insertsFields && connection != null && EventFields.refusedIn(draft.prompt, connection.provider).isNotEmpty()
            },
            EventDraftProblem.WAIT.takeIf { draft.wait.isNotEmpty() && waitOf(draft.wait) == null },
        )
    }

    /** What is wrong with each of [conditions], null for one that is fine. */
    fun conditionProblems(): List<EventDraftProblem?> {
        val carried = EventFields.testable(events).map { it.name }
        return conditions.map {
            when {
                it.field !in carried -> EventDraftProblem.CONDITION_UNCARRIED
                it.toRule() == null -> EventDraftProblem.CONDITION_UNFINISHED
                else -> null
            }
        }
    }

    /** This draft with [part] taken from [other]. */
    fun with(part: EventDraftPart, other: EventDraft): EventDraft = when (part) {
        EventDraftPart.EVENTS -> copy(events = other.events)
        EventDraftPart.ACTORS -> copy(actors = other.actors)
        EventDraftPart.BOTS -> copy(bots = other.bots)
        EventDraftPart.LIMITS -> copy(limits = other.limits)
        EventDraftPart.CONDITIONS ->
            copy(matchesAny = other.matchesAny, conditions = other.conditions, keptRules = other.keptRules)
        EventDraftPart.PROMPT -> copy(prompt = other.prompt)
        EventDraftPart.CHATS -> copy(groupBy = other.groupBy, onlyContinues = other.onlyContinues)
        EventDraftPart.WINDOW -> copy(wait = other.wait, gathersAcross = other.gathersAcross)
        EventDraftPart.REPLY -> copy(after = other.after)
        EventDraftPart.WATCH -> copy(watch = other.watch)
        EventDraftPart.PROJECT -> copy(projectId = other.projectId)
        EventDraftPart.WORKSPACES -> copy(workspaces = other.workspaces)
    }

    companion object {
        // `owner/name`, `owner/*`, or GitHub's numeric id: anything else matches no event.
        private val REPOSITORY = Regex("""[^/\s]+/[^/\s]+|\d+""")

        /** Upstream `isSubscriptionType`, with the `*` that may end one (scripts/mirrors.json: event-sender-type). */
        private val SENDER_TYPE = Regex("""[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}\*?""")

        private val REPLY = EventAction(EventAction.REPLY)

        /** Seconds with up to three decimals, as upstream `windowFrom` reads them (scripts/mirrors.json: event-window). */
        private val WAIT = Regex("""(\d{1,6}|(?=[.,]))(?:[.,](\d{1,3})0*)?""")

        /** Milliseconds; null where [seconds] is empty or no wait the server takes. */
        fun waitOf(seconds: String): Long? {
            val (whole, decimals) = WAIT.matchEntire(seconds.trim())?.destructured ?: return null
            return (whole.ifEmpty { "0" }.toLong() * MILLIS_PER_SECOND + decimals.padEnd(3, '0').toLong())
                .takeIf { it <= EventWindow.MAX_MS }
        }

        private fun Long.asSeconds(): String {
            val decimals = (this % MILLIS_PER_SECOND).toString().padStart(3, '0').trimEnd('0')
            return "${this / MILLIS_PER_SECOND}" + if (decimals.isEmpty()) "" else ".$decimals"
        }

        private const val MILLIS_PER_SECOND = 1000L

        fun of(automation: EventSubscription) = EventDraft(
            connectionId = automation.connection,
            agentId = automation.agentId,
            events = automation.events,
            prompt = automation.prompt,
            actors = automation.actors,
            bots = automation.bots,
            limits = automation.filters,
            matchesAny = automation.conditions?.match == EventConditions.ANY,
            conditions = automation.conditions?.rules.orEmpty().mapNotNull(EventCondition::of),
            keptRules = automation.conditions?.rules.orEmpty().filter { EventCondition.of(it) == null },
            groupBy = automation.group?.by ?: EventGroup.EVENT,
            onlyContinues = automation.group?.only == true,
            wait = automation.window?.ms?.asSeconds().orEmpty(),
            gathersAcross = automation.window?.scope == EventWindow.ACROSS,
            after = automation.after,
            watch = automation.watch,
            projectId = automation.chatProjectId,
            workspaces = automation.codeWorkspaces,
        ).settled
    }
}

enum class EventDraftProblem {
    CONNECTION,
    EVENTS,
    REPOSITORIES_MISSING,
    REPOSITORY_FORMAT,
    TYPE_FORMAT,
    CONDITION_UNFINISHED,

    /** None of the chosen events has the field it tests. */
    CONDITION_UNCARRIED,
    AGENT,
    PROMPT,

    /** The instructions insert text people write, which the server refuses. */
    INSERTED_TEXT,
    WAIT,
}

/** What one save can change, in the editor's order. */
enum class EventDraftPart { EVENTS, ACTORS, BOTS, LIMITS, CONDITIONS, PROMPT, CHATS, WINDOW, REPLY, WATCH, PROJECT, WORKSPACES }

/**
 * My edits put back on a newer version: [draft] has everything only one side changed, and mine for
 * [clashes], which both sides changed differently.
 */
@Immutable
data class EventMerge(val draft: EventDraft, val theirs: EventDraft, val clashes: List<EventDraftPart>) {
    companion object {
        fun of(base: EventDraft, mine: EventDraft, theirs: EventDraft): EventMerge {
            val from = base.settled
            val edited = mine.settled
            val stored = theirs.settled
            val changed = EventDraftPart.entries.filter { from.with(it, edited) != from }
            return EventMerge(
                draft = changed.fold(stored) { draft, part -> draft.with(part, edited) },
                theirs = stored,
                clashes = changed.filter { from.with(it, stored) != from && edited.with(it, stored) != edited },
            )
        }
    }
}

/** The rules for who may start a run that [shape] accepts and the deployment can check; null [decided] is all of them. */
fun acceptedActors(shape: EventShape, decided: List<String>?): List<String> =
    shape.actors.filter { decided == null || it in decided }

/** What a new automation starts on (web `firstRule`, scripts/mirrors.json: event-first-rule). */
fun firstActors(accepted: List<String>): String =
    if (accepted.isEmpty() || EventActors.WRITE in accepted) EventActors.WRITE else accepted.first()
