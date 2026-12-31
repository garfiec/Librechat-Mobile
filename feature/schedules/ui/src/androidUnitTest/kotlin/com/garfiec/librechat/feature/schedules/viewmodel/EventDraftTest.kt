package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.model.events.EventAction
import com.garfiec.librechat.core.model.events.EventActors
import com.garfiec.librechat.core.model.events.EventChange
import com.garfiec.librechat.core.model.events.EventCondition
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventConnectionKind
import com.garfiec.librechat.core.model.events.EventGroup
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventShape
import com.garfiec.librechat.core.model.events.EventWindow
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class EventDraftTest {

    private val review = listOf("github.pull_request_review.submitted")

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
        assertThat(edit.filters?.value).containsExactly("newer", listOf("x"))
        assertThat(edit.prompt).isNull()
        assertThat(edit.events).isNull()
    }

    @Test
    fun `text still in a limit's field counts on save`() {
        val typed = stored.copy(typing = mapOf(EventLimit.REPOSITORIES to "acme/app, acme/api", EventLimit.LABELS to "good, first"))

        val limits = typed.toCreateRequest(groups = true).filters!!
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
    fun `adding a condition narrows, taking one off or asking for any never does`() {
        val one = stored.copy(conditions = listOf(titled("bug")))
        val two = one.copy(conditions = one.conditions + titled("crash"))
        assertThat(one.letsMoreInThan(stored)).isFalse()
        assertThat(two.letsMoreInThan(one)).isFalse()
        assertThat(one.letsMoreInThan(two)).isTrue()
        assertThat(stored.letsMoreInThan(one)).isTrue()
        assertThat(two.copy(matchesAny = true).letsMoreInThan(two)).isTrue()
        assertThat(stored.letsMoreInThan(stored.copy(onlyContinues = true))).isTrue()
        val continuing = stored.copy(onlyContinues = true, groupBy = EventGroup.ITEM)
        assertThat(continuing.copy(groupBy = EventGroup.SINGLE).letsMoreInThan(continuing)).isTrue()
    }

    @Test
    fun `a condition is unfinished without a value, and uncarried once its event is gone`() {
        val draft = stored.copy(events = review, conditions = listOf(titled(""), EventCondition("review.state", "is", "approved")))
        assertThat(draft.conditionProblems()).containsExactly(EventDraftProblem.CONDITION_UNFINISHED, null).inOrder()
        assertThat(draft.copy(events = stored.events).problems(connection, stored))
            .containsExactly(EventDraftProblem.CONDITION_UNFINISHED, EventDraftProblem.CONDITION_UNCARRIED)
    }

    @Test
    fun `an inserted field that people write stops a save only where fields are filled in`() {
        val draft = stored.copy(prompt = "Look at {{title}}")
        assertThat(draft.problems(connection, stored, insertsFields = true)).containsExactly(EventDraftProblem.INSERTED_TEXT)
        assertThat(draft.problems(connection, stored)).isEmpty()
    }

    @Test
    fun `a wait is seconds, empty for the server's own and 0 for none`() {
        assertThat(EventDraft.waitOf("")).isNull()
        assertThat(EventDraft.waitOf("0")).isEqualTo(0)
        assertThat(EventDraft.waitOf("1,5")).isEqualTo(1500)
        assertThat(EventDraft.waitOf(".5")).isEqualTo(500)
        assertThat(EventDraft.waitOf(".")).isNull()
        assertThat(EventDraft.waitOf("3600")).isEqualTo(3_600_000)
        assertThat(EventDraft.waitOf("3601")).isNull()
        assertThat(stored.copy(wait = "soon").problems(connection, stored)).containsExactly(EventDraftProblem.WAIT)
        assertThat(stored.copy(wait = "60").changesTo(stored).window).isEqualTo(EventChange(EventWindow(60_000)))
        assertThat(stored.changesTo(stored.copy(wait = "60")).window).isEqualTo(EventChange(null))
    }

    @Test
    fun `gathering a whole chat needs a wait and a shared chat, and takes no replies`() {
        val gathering = stored.copy(groupBy = EventGroup.SINGLE, wait = "60", gathersAcross = true).withReply(true)
        val sent = gathering.toCreateRequest(groups = true)
        assertThat(sent.window).isEqualTo(EventWindow(60_000, EventWindow.ACROSS))
        assertThat(sent.after).isNull()

        val perItem = gathering.copy(groupBy = EventGroup.ITEM).toCreateRequest(groups = true)
        assertThat(perItem.window?.scope).isNull()
        assertThat(perItem.after).containsExactly(EventAction(EventAction.REPLY))
    }

    @Test
    fun `another connection keeps only what it takes`() {
        val full = stored.copy(
            wait = "60", watch = true, projectId = "p1", conditions = listOf(titled("bug")), groupBy = EventGroup.ITEM,
        ).withReply(true)
        val webhook = EventConnection(
            "c2", "webhook", "Billing",
            shape = EventShape(groups = listOf(EventGroup.EVENT, EventGroup.SINGLE), window = false, watch = false, reply = false),
        )
        val moved = full.on(webhook)
        assertThat(moved).isEqualTo(stored.copy(connectionId = "c2", groupBy = EventGroup.EVENT))
    }

    private fun titled(text: String) = EventCondition("title", "contains", text)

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
