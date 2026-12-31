package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.events.CreateEventAutomationRequest
import com.garfiec.librechat.core.model.events.EventActors
import com.garfiec.librechat.core.model.events.EventAutomationEdit
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventShape
import com.garfiec.librechat.core.model.events.EventSubscription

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
) {
    /** The draft as a save would send it. */
    val settled: EventDraft
        get() = with(withAllTypedAdded()) {
            copy(prompt = prompt.trim(), events = events.sorted(), limits = limits.filterValues(List<String>::isNotEmpty))
        }

    fun withAllTypedAdded(): EventDraft = typing.keys.fold(this) { draft, limit -> draft.withTypedAdded(limit) }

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

    fun toCreateRequest(): CreateEventAutomationRequest = settled.run {
        CreateEventAutomationRequest(
            connection = connectionId,
            agentId = agentId,
            events = events,
            prompt = prompt,
            actors = actors,
            bots = bots,
            filters = limits.ifEmpty { null },
        )
    }

    /** What a save changes of [stored]. */
    fun changesTo(stored: EventDraft): EventAutomationEdit {
        val mine = settled
        val theirs = stored.settled
        return EventAutomationEdit(
            events = mine.events.takeIf { it != theirs.events },
            prompt = mine.prompt.takeIf { it != theirs.prompt },
            actors = mine.actors.takeIf { it != theirs.actors },
            bots = mine.bots.takeIf { it != theirs.bots },
            filters = mine.limits.takeIf { it != theirs.limits },
        )
    }

    /** Whether events that start nothing under [stored] would start a run under this draft. */
    fun letsMoreInThan(stored: EventDraft): Boolean {
        val mine = settled
        val theirs = stored.settled
        // Neither of "linked" and "write access" holds everyone the other does.
        val moreActors = mine.actors != theirs.actors && theirs.actors != EventActors.ANY
        val moreValues = theirs.limits.any { (limit, values) -> mine.limits[limit]?.let { values.containsAll(it) } != true }
        return moreActors || moreValues || (mine.bots && !theirs.bots) || !theirs.events.containsAll(mine.events)
    }

    /** What stops a save, in the order the editor shows its fields. */
    fun problems(connection: EventConnection?, stored: EventDraft): List<EventDraftProblem> {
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
            EventDraftProblem.AGENT.takeIf { draft.agentId.isEmpty() },
            EventDraftProblem.PROMPT.takeIf { draft.prompt.isEmpty() },
        )
    }

    /** This draft with [part] taken from [other]. */
    fun with(part: EventDraftPart, other: EventDraft): EventDraft = when (part) {
        EventDraftPart.EVENTS -> copy(events = other.events)
        EventDraftPart.ACTORS -> copy(actors = other.actors)
        EventDraftPart.BOTS -> copy(bots = other.bots)
        EventDraftPart.LIMITS -> copy(limits = other.limits)
        EventDraftPart.PROMPT -> copy(prompt = other.prompt)
    }

    companion object {
        // `owner/name`, `owner/*`, or GitHub's numeric id: anything else matches no event.
        private val REPOSITORY = Regex("""[^/\s]+/[^/\s]+|\d+""")

        /** Upstream `isSubscriptionType`, with the `*` that may end one (scripts/mirrors.json: event-sender-type). */
        private val SENDER_TYPE = Regex("""[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}\*?""")

        fun of(automation: EventSubscription) = EventDraft(
            connectionId = automation.connection,
            agentId = automation.agentId,
            events = automation.events,
            prompt = automation.prompt,
            actors = automation.actors,
            bots = automation.bots,
            limits = automation.filters,
        ).settled
    }
}

enum class EventDraftProblem { CONNECTION, EVENTS, REPOSITORIES_MISSING, REPOSITORY_FORMAT, TYPE_FORMAT, AGENT, PROMPT }

/** What one save can change, in the editor's order. */
enum class EventDraftPart { EVENTS, ACTORS, BOTS, LIMITS, PROMPT }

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
