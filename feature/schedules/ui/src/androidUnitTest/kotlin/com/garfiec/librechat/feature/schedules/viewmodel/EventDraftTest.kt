package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.model.events.EventActors
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventConnectionKind
import com.garfiec.librechat.core.model.events.EventLimit
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EventDraftTest {

    private val connection = EventConnection("c1", "github", "acme")
    private val stored = EventDraft(
        connectionId = "c1",
        agentId = "a1",
        events = listOf("github.issues.opened"),
        prompt = "Triage it",
        actors = EventActors.WRITE,
        limits = mapOf(EventLimit.LABELS to listOf("bug"), "newer" to listOf("x")),
    )

    @Test
    fun `an edit names only what changed, and keeps a limit the app doesn't know`() {
        assertThat(stored.copy(prompt = "Triage it ").changesTo(stored)).isEqualTo(stored.changesTo(stored))

        val edit = stored.copy(limits = stored.limits - EventLimit.LABELS).changesTo(stored)
        assertThat(edit.filters).containsExactly("newer", listOf("x"))
        assertThat(edit.prompt).isNull()
        assertThat(edit.events).isNull()
    }

    @Test
    fun `text still in a limit's field counts on save`() {
        val typed = stored.copy(typing = mapOf(EventLimit.REPOSITORIES to "acme/app, acme/api", EventLimit.LABELS to "good, first"))

        val limits = typed.toCreateRequest().filters!!
        assertThat(limits[EventLimit.REPOSITORIES]).containsExactly("acme/app", "acme/api").inOrder()
        assertThat(limits[EventLimit.LABELS]).containsExactly("bug", "good, first").inOrder()
    }

    @Test
    fun `only an edit that lets nothing more in keeps tool access`() {
        fun more(edit: EventDraft.() -> EventDraft) = stored.edit().letsMoreInThan(stored)

        assertThat(more { copy(prompt = "Else") }).isFalse()
        assertThat(more { copy(limits = limits + (EventLimit.BRANCHES to listOf("main"))) }).isFalse()
        assertThat(more { copy(events = events + "github.issues.labeled") }).isTrue()
        assertThat(more { copy(actors = EventActors.LINKED) }).isTrue()
        assertThat(more { copy(bots = true) }).isTrue()
        assertThat(more { copy(limits = limits + (EventLimit.LABELS to listOf("bug", "feature"))) }).isTrue()
        assertThat(more { copy(limits = limits - EventLimit.LABELS) }).isTrue()
    }

    @Test
    fun `what stops a save`() {
        fun repositories(vararg names: String) = stored.copy(limits = mapOf(EventLimit.REPOSITORIES to names.toList()))
        val token = connection.copy(kind = EventConnectionKind.GITHUB_TOKEN)

        assertThat(stored.problems(connection, stored)).isEmpty()
        assertThat(repositories("acme/app", "acme/*", "1234").problems(connection, stored)).isEmpty()
        assertThat(repositories("app").problems(connection, stored)).containsExactly(EventDraftProblem.REPOSITORY_FORMAT)
        // Stored that way: another edit still saves.
        assertThat(repositories("app").problems(connection, repositories("app"))).isEmpty()
        assertThat(stored.problems(token, stored)).containsExactly(EventDraftProblem.REPOSITORIES_MISSING)
        assertThat(EventDraft().problems(null, EventDraft())).containsExactly(
            EventDraftProblem.CONNECTION,
            EventDraftProblem.EVENTS,
            EventDraftProblem.AGENT,
            EventDraftProblem.PROMPT,
        ).inOrder()
    }

    @Test
    fun `a merge asks only about what both sides changed differently`() {
        val mine = stored.copy(prompt = "Mine", bots = true, actors = EventActors.ANY)
        val theirs = stored.copy(prompt = "Theirs", bots = true, events = listOf("github.issues.labeled"))

        val merge = EventMerge.of(base = stored, mine = mine, theirs = theirs)

        assertThat(merge.clashes).containsExactly(EventDraftPart.PROMPT)
        assertThat(merge.draft).isEqualTo(theirs.copy(prompt = "Mine", actors = EventActors.ANY))
        assertThat(merge.draft.with(EventDraftPart.PROMPT, merge.theirs).prompt).isEqualTo("Theirs")
    }

    @Test
    fun `a new automation starts on write access where it can be checked`() {
        val shape = connection.shape
        assertThat(firstActors(acceptedActors(shape, decided = null))).isEqualTo(EventActors.WRITE)
        assertThat(firstActors(acceptedActors(shape, decided = listOf(EventActors.LINKED)))).isEqualTo(EventActors.LINKED)
    }
}
