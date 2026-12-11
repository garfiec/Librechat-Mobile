package com.garfiec.librechat.feature.chat.components

import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.SubagentPhase
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.SubagentIdentity
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.garfiec.librechat.feature.chat.viewmodel.SubagentTrace
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Upstream `SubagentCall`'s header: who ran, what it was asked, and how it stands. */
class SubagentCardHeaderTest {

    private fun call(args: String? = null, identity: SubagentIdentity? = null, output: String? = null) =
        AgentToolCall(id = "c1", name = "subagent", args = args?.let(::JsonPrimitive), subagentIdentity = identity, output = output)

    @Test
    fun the_brief_is_the_first_non_blank_prompt_key() {
        val args =
            readSubagentArgs("""{"intent":"Check","description":" ","task":"Find the bug","subagent_type":"a1"}""")
        assertEquals("Find the bug", args.prompt)
        assertEquals("a1", args.subagentType)
        assertEquals(SubagentArgs(null, null), readSubagentArgs("not json"))
    }

    @Test
    fun the_live_agent_wins_then_a_persisted_agent_identity() {
        val trace = SubagentTrace(parentToolCallId = "c1", subagentAgentId = "live")
        assertEquals("live", subagentCardAgentId(call(), trace, null, emptySet()))
        val saved = call(identity = SubagentIdentity(subagentKind = "agent", subagentAgentId = "saved"))
        assertEquals("saved", subagentCardAgentId(saved, null, "a1", setOf("a1")))
        val graph = call(identity = SubagentIdentity(subagentKind = "graph", subagentAgentId = "g"))
        assertNull(subagentCardAgentId(graph, null, "a1", setOf("a1")))
    }

    @Test
    fun a_requested_type_names_an_agent_only_before_any_identity_and_only_when_known() {
        assertEquals("a1", subagentCardAgentId(call(), null, "a1", setOf("a1")))
        assertNull(subagentCardAgentId(call(), null, "researcher", setOf("a1")))
    }

    @Test
    fun a_self_spawn_names_no_agent() {
        val trace = SubagentTrace(parentToolCallId = "c1", subagentType = "self", subagentAgentId = "parent")
        assertNull(subagentCardAgentId(call(), trace, null, setOf("parent")))
    }

    @Test
    fun the_status_reads_failure_from_the_live_phase_or_the_output() {
        val failedTrace = SubagentTrace(parentToolCallId = "c1", phase = SubagentPhase.ERROR)
        assertEquals(SubagentCardStatus.FAILED, subagentCardStatus(call(), failedTrace, isComplete = true))
        assertEquals(SubagentCardStatus.RUNNING, subagentCardStatus(call(), null, isComplete = false))
        assertEquals(SubagentCardStatus.COMPLETED, subagentCardStatus(call(output = "done"), null, isComplete = true))
    }

    @Test
    fun a_brief_equal_to_the_intent_is_not_repeated() {
        val header = subagentCardHeader(
            call(args = """{"intent":"Scan the repo","prompt":"Scan the repo"}"""),
            trace = null,
            isComplete = true,
            knownAgents = emptySet(),
        )
        assertEquals("Scan the repo", header.intent)
        assertNull(header.brief)
    }

    @Test
    fun only_a_detached_child_has_a_thread_to_open() {
        fun header(args: String) = subagentCardHeader(call(args = args), null, isComplete = true, knownAgents = emptySet())
        assertTrue(header("""{"prompt":"Count","run_in_background":true}""").hasThread)
        assertFalse(header("""{"prompt":"Count"}""").hasThread)
    }

    @Test
    fun a_live_call_reads_as_the_saved_part_it_becomes() {
        val live = ActiveToolCall(
            id = "c1",
            name = "subagent",
            input = """{"intent":"Delegating","prompt":"Count to ten","subagent_type":"a1"}""",
        )
        val header = subagentCardHeader(live.asSubagentCall(), null, isComplete = false, knownAgents = setOf("a1"))
        assertEquals("a1", header.agentId)
        assertEquals(SubagentCardStatus.RUNNING, header.status)
        assertEquals("Delegating", header.intent)
        assertEquals("Count to ten", header.brief)
        val closed = live.copy(isComplete = true, closedStatus = RunStepStatus.FAILED).asSubagentCall()
        assertEquals(SubagentCardStatus.FAILED, subagentCardStatus(closed, null, isComplete = true))
    }
}
