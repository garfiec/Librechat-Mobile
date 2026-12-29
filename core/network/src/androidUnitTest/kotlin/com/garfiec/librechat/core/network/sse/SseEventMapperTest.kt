@file:Suppress("MaxLineLength") // wire-format JSON fixtures stay on one line, as the server sends them

package com.garfiec.librechat.core.network.sse

import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.StreamEvent
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import org.junit.Before
import org.junit.Test

@Suppress("LargeClass") // debt: 948-line file
class SseEventMapperTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private lateinit var mapper: SseEventMapper

    @Before
    fun setUp() {
        mapper = SseEventMapper(json)
    }

    // --- Content Delta (LangGraph) ---

    @Test
    fun `maps on_message_delta to ContentDelta`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_message_delta","data":{"id":"step_1","delta":{"content":[{"type":"text","text":"Hello "}]}}}""",
        )
        val result = mapper.map(event)
        assertThat(result).isInstanceOf(StreamEvent.ContentDelta::class.java)
        val delta = result as StreamEvent.ContentDelta
        assertThat(delta.chunk).isEqualTo("Hello ")
        assertThat(delta.messageId).isEqualTo("step_1")
    }

    @Test
    fun `maps on_message_delta with multiple content parts`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_message_delta","data":{"id":"step_1","delta":{"content":[{"type":"text","text":"Hello "},{"type":"text","text":"world"}]}}}""",
        )
        val result = mapper.map(event) as StreamEvent.ContentDelta
        assertThat(result.chunk).isEqualTo("Hello world")
    }

    @Test
    fun `returns null for empty content delta`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_message_delta","data":{"id":"step_1","delta":{"content":[{"type":"image_url","url":"http://x.com"}]}}}""",
        )
        val result = mapper.map(event)
        assertThat(result).isNull()
    }

    // --- Thinking Delta ---

    @Test
    fun `maps on_reasoning_delta to ThinkingDelta`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_reasoning_delta","data":{"id":"step_1","delta":{"content":[{"type":"think","think":"Let me consider..."}]}}}""",
        )
        val result = mapper.map(event)
        assertThat(result).isInstanceOf(StreamEvent.ThinkingDelta::class.java)
        assertThat((result as StreamEvent.ThinkingDelta).chunk).isEqualTo("Let me consider...")
    }

    // --- Tool Calls ---

    @Test
    fun `maps on_run_step to ToolCallStart`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_run_step","data":{"id":"step_1","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"call_1","name":"web_search","args":"{\"query\":\"kotlin\"}"}]},"agentId":"agent_1","groupId":1}}""",
        )
        val result = mapper.map(event)
        assertThat(result).isInstanceOf(StreamEvent.ToolCallStart::class.java)
        val tc = result as StreamEvent.ToolCallStart
        assertThat(tc.toolCallId).isEqualTo("call_1")
        assertThat(tc.toolName).isEqualTo("web_search")
        assertThat(tc.agentId).isEqualTo("agent_1")
        assertThat(tc.groupId).isEqualTo(1)
    }

    @Test
    fun `maps on_run_step_completed to ToolCallComplete`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_run_step_completed","data":{"result":{"id":"step_1","tool_call":{"id":"call_1","name":"search","output":"Results here"}},"agentId":"agent_1","groupId":1}}""",
        )
        val result = mapper.map(event)
        assertThat(result).isInstanceOf(StreamEvent.ToolCallComplete::class.java)
        val tc = result as StreamEvent.ToolCallComplete
        assertThat(tc.toolCallId).isEqualTo("call_1")
        assertThat(tc.output).isEqualTo("Results here")
        assertThat(tc.inputValidationError).isFalse()
    }

    @Test
    fun `a completion the server rejected at schema validation carries the flag`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_run_step_completed","data":{"result":{"id":"step_1","tool_call":{"id":"call_1","name":"ask_user_question","output":"Error: Array must contain at most 4 element(s)\n Please fix your mistakes.","inputValidationError":true}}}}""",
        )

        val tc = mapper.map(event) as StreamEvent.ToolCallComplete

        assertThat(tc.inputValidationError).isTrue()
    }

    // --- on_ptc_tool_call (v0.8.9-rc1, upstream `PtcToolCallEvent` / `createPtcProgressEmitter`) ---

    @Test
    fun `an inner programmatic tool call maps start and settle`() {
        val start = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_ptc_tool_call","data":{"tool_call_id":"call_9","call_id":"c1","name":"search_code_mcp_github","status":"running","args":"q=foo","runId":"r1"}}""",
            ),
        ) as StreamEvent.PtcToolCall
        assertThat(start.toolCallId).isEqualTo("call_9")
        assertThat(start.callId).isEqualTo("c1")
        assertThat(start.name).isEqualTo("search_code_mcp_github")
        assertThat(start.status).isEqualTo(StreamEvent.PtcToolCall.STATUS_RUNNING)
        assertThat(start.args).isEqualTo("q=foo")

        val settle = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_ptc_tool_call","data":{"tool_call_id":"call_9","call_id":"c1","name":"search_code_mcp_github","status":"error","error":"rate limited","durationMs":412.7}}""",
            ),
        ) as StreamEvent.PtcToolCall
        assertThat(settle.status).isEqualTo(StreamEvent.PtcToolCall.STATUS_ERROR)
        assertThat(settle.error).isEqualTo("rate limited")
        assertThat(settle.durationMs).isEqualTo(412L)
        assertThat(settle.args).isNull()
    }

    @Test
    fun `an inner call without its ids is dropped`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_ptc_tool_call","data":{"tool_call_id":"call_9","name":"x","status":"running"}}""",
        )
        assertThat(mapper.map(event)).isNull()
    }

    @Test
    fun `a completion stamped attached_workspace carries its executor`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_run_step_completed","data":{"result":{"id":"step_1","tool_call":{"id":"call_1","name":"bash_tool","output":"stdout:\\nok\\n[exit code: 0]","executor":"attached_workspace"}}}}""",
        )
        val tc = mapper.map(event) as StreamEvent.ToolCallComplete
        assertThat(tc.executor).isEqualTo("attached_workspace")
    }

    @Test
    fun `a completion whose skill edit was held says it was only suggested`() {
        fun completed(stamp: String) = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step_completed","data":{"result":{"id":"step_1","tool_call":""" +
                    """{"id":"call_1","name":"edit_file","output":"ok"$stamp}}}}""",
            ),
        ) as StreamEvent.ToolCallComplete
        assertThat(completed(""","skillLearning":{"verdict":"suggested"}""").suggestedChange).isTrue()
        assertThat(completed(""","skillLearning":{"verdict":"applied"}""").suggestedChange).isFalse()
        assertThat(completed("").suggestedChange).isFalse()
    }

    // --- on_steer_applied quotes (v0.8.8-rc2) ---

    @Test
    fun `an applied steer carries the quotes its injected part kept`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_steer_applied","data":{"steerId":"s1","clientSteerId":"local-1",""" +
                """"index":3,"part":{"type":"steer","steer":"be brief","quotes":["excerpt a","excerpt b"]}}}""",
        )
        val applied = mapper.map(event) as StreamEvent.SteerApplied
        assertThat(applied.steerId).isEqualTo("s1")
        assertThat(applied.clientSteerId).isEqualTo("local-1")
        assertThat(applied.quotes).containsExactly("excerpt a", "excerpt b").inOrder()
    }

    @Test
    fun `a part injected without quotes reports an empty list`() {
        // Empty is the signal, not an absence to shrug at: it means a pre-quotes server injected
        // the words bare, so the client still holds the only copy of the excerpts.
        val event = SseEvent(
            event = "",
            data = """{"event":"on_steer_applied","data":{"steerId":"s1","part":{"type":"steer","steer":"be brief"}}}""",
        )
        val applied = mapper.map(event) as StreamEvent.SteerApplied
        assertThat(applied.quotes).isEmpty()
        assertThat(applied.clientSteerId).isNull()
    }

    // --- on_run_step_closed (v0.8.8-rc2) ---

    private fun runStep(stepId: String, callId: String) = SseEvent(
        event = "",
        data = """{"event":"on_run_step","data":{"id":"$stepId","stepDetails":{"type":"tool_calls",""" +
            """"tool_calls":[{"id":"$callId","name":"search","args":""}]},"agentId":"agent_1","groupId":1}}""",
    )

    private fun runStepClosed(stepId: String, status: String, stamps: String = "") = SseEvent(
        event = "",
        data = """{"event":"on_run_step_closed","data":{"id":"$stepId","index":0,"type":"tool_calls",""" +
            """"status":"$status"$stamps}}""",
    )

    @Test
    fun `maps on_run_step_closed onto the tool call its step announced`() {
        // The closure names the STEP; every tool-call event on this side is keyed by the tool_call
        // id, and only the announcing on_run_step carries both.
        mapper.map(runStep("step_1", "call_1"))

        val closed = mapper.map(runStepClosed("step_1", "cancelled")) as StreamEvent.ToolCallClosed
        assertThat(closed.toolCallId).isEqualTo("call_1")
        assertThat(closed.status).isEqualTo(RunStepStatus.CANCELLED)
        assertThat(closed.agentId).isEqualTo("agent_1")
        assertThat(closed.groupId).isEqualTo(1)
    }

    @Test
    fun `a closure for a step this connection never saw is dropped`() {
        // A reconnect can replay from after the step was created, and message_creation steps have
        // no tool call at all. Neither is an error worth surfacing.
        assertThat(mapper.map(runStepClosed("step_never_seen", "completed"))).isNull()
    }

    @Test
    fun `an unrecognized terminal status degrades to no event`() {
        mapper.map(runStep("step_1", "call_1"))
        assertThat(mapper.map(runStepClosed("step_1", "some_future_state"))).isNull()
    }

    @Test
    fun `duration is derived only when both stamps are present and ordered`() {
        mapper.map(runStep("step_a", "call_a"))
        val timed = mapper.map(
            runStepClosed("step_a", "completed", ""","created_at":1000,"closed_at":3500"""),
        ) as StreamEvent.ToolCallClosed
        assertThat(timed.durationMs).isEqualTo(2500)

        // created_at is optional upstream, so its absence means "not derivable", not "instant".
        mapper.map(runStep("step_b", "call_b"))
        val untimed = mapper.map(
            runStepClosed("step_b", "completed", ""","closed_at":3500"""),
        ) as StreamEvent.ToolCallClosed
        assertThat(untimed.durationMs).isNull()

        // A step opened in one process and closed in another after a checkpoint resume can carry
        // stamps from clocks that disagree; a wrong duration is worse than an absent one.
        mapper.map(runStep("step_c", "call_c"))
        val skewed = mapper.map(
            runStepClosed("step_c", "completed", ""","created_at":5000,"closed_at":1000"""),
        ) as StreamEvent.ToolCallClosed
        assertThat(skewed.durationMs).isNull()
    }

    @Test
    fun `resetState forgets the step to tool call mapping`() {
        mapper.map(runStep("step_1", "call_1"))
        mapper.resetState()
        assertThat(mapper.map(runStepClosed("step_1", "completed"))).isNull()
    }

    @Test
    fun `tool call output handles JSON object values`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_run_step_completed","data":{"result":{"id":"s","tool_call":{"id":"c1","output":{"url":"http://img.com/x.png"}}}}}""",
        )
        val result = mapper.map(event) as StreamEvent.ToolCallComplete
        assertThat(result.output).contains("http://img.com/x.png")
    }

    // --- Agent Context Tracking ---

    @Test
    fun `tracks agentId from on_run_step and applies to subsequent content events`() {
        // Step 1: on_run_step sets agent context
        mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step","data":{"id":"s1","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"c1","name":"search","args":""}]},"agentId":"agent_A","groupId":2}}""",
            ),
        )

        // Step 2: on_message_delta doesn't carry agentId — should inherit from step
        val delta = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_message_delta","data":{"id":"s2","delta":{"content":[{"type":"text","text":"Hi"}]}}}""",
            ),
        )

        assertThat(delta).isInstanceOf(StreamEvent.ContentDelta::class.java)
        assertThat((delta as StreamEvent.ContentDelta).agentId).isEqualTo("agent_A")
        assertThat(delta.groupId).isEqualTo(2)
    }

    @Test
    fun `resetState clears tracked agent context`() {
        mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step","data":{"id":"s1","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"c1","name":"t","args":""}]},"agentId":"agent_A","groupId":1}}""",
            ),
        )

        mapper.resetState()

        val delta = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_message_delta","data":{"id":"s2","delta":{"content":[{"type":"text","text":"Hi"}]}}}""",
            ),
        ) as StreamEvent.ContentDelta

        assertThat(delta.agentId).isNull()
        assertThat(delta.groupId).isNull()
    }

    @Test
    fun `attributes interleaved parallel deltas to their own step id, not last run step`() {
        // Compare Models: two agents stream in parallel. Their run steps arrive
        // staggered and deltas interleave per-chunk. Each delta carries only its
        // own step id, so attribution must key on that id — not a shared
        // last-write-wins that would stamp both agents with whichever ran last.
        mapper.map(runStep(stepId = "s_added", agentId = "agent_x____1", groupId = 1))
        mapper.map(runStep(stepId = "s_primary", agentId = "agent_x", groupId = 0))

        val addedDelta = mapper.map(messageDelta(stepId = "s_added", text = "sky")) as StreamEvent.ContentDelta
        val primaryDelta = mapper.map(messageDelta(stepId = "s_primary", text = "blue")) as StreamEvent.ContentDelta

        assertThat(addedDelta.agentId).isEqualTo("agent_x____1")
        assertThat(addedDelta.groupId).isEqualTo(1)
        assertThat(primaryDelta.agentId).isEqualTo("agent_x")
        assertThat(primaryDelta.groupId).isEqualTo(0)
    }

    @Test
    fun `attributes reasoning deltas by their own step id in a parallel run`() {
        mapper.map(runStep(stepId = "s_added", agentId = "agent_x____1", groupId = 1))
        mapper.map(runStep(stepId = "s_primary", agentId = "agent_x", groupId = 0))

        val addedThink = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_reasoning_delta","data":{"id":"s_added","delta":{"content":[{"type":"think","think":"hmm"}]}}}""",
            ),
        ) as StreamEvent.ThinkingDelta

        assertThat(addedThink.agentId).isEqualTo("agent_x____1")
        assertThat(addedThink.groupId).isEqualTo(1)
    }

    @Test
    fun `on_run_step_completed resolves attribution from its result step id`() {
        mapper.map(runStep(stepId = "s_added", agentId = "agent_x____1", groupId = 1))
        mapper.map(runStep(stepId = "s_primary", agentId = "agent_x", groupId = 0))

        // Completion event carries no top-level agentId; resolve via result.id.
        val completed = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step_completed","data":{"result":{"id":"s_added","tool_call":{"id":"c1","output":"done"}}}}""",
            ),
        ) as StreamEvent.ToolCallComplete

        assertThat(completed.agentId).isEqualTo("agent_x____1")
        assertThat(completed.groupId).isEqualTo(1)
    }

    @Test
    fun `resetState clears per-step attribution map`() {
        mapper.map(runStep(stepId = "s_added", agentId = "agent_x____1", groupId = 1))
        mapper.resetState()

        val delta = mapper.map(messageDelta(stepId = "s_added", text = "hi")) as StreamEvent.ContentDelta
        assertThat(delta.agentId).isNull()
        assertThat(delta.groupId).isNull()
    }

    private fun runStep(stepId: String, agentId: String, groupId: Int) = SseEvent(
        event = "",
        data = """{"event":"on_run_step","data":{"id":"$stepId","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"c_$stepId","name":"t","args":""}]},"agentId":"$agentId","groupId":$groupId}}""",
    )

    private fun messageDelta(stepId: String, text: String) = SseEvent(
        event = "",
        data = """{"event":"on_message_delta","data":{"id":"$stepId","delta":{"content":[{"type":"text","text":"$text"}]}}}""",
    )

    /** Both Compare lanes writing text in `s1` / `s2`, and the first lane's `call_t` still open in `st`. */
    private fun laneSync(pendingEvents: String = "[]") = SseEvent(
        event = "",
        data = """{"sync":true,"resumeState":{"runSteps":[{"id":"st","index":0,"agentId":"openAI__a","groupId":1,"stepDetails":{"type":"tool_calls","tool_calls":[{"id":"call_t","name":"search","args":""}]}},{"id":"s1","index":1,"agentId":"openAI__a","groupId":1,"stepDetails":{"type":"message_creation"}},{"id":"s2","index":2,"agentId":"openAI__b____1","groupId":1,"stepDetails":{"type":"message_creation"}}],"aggregatedContent":[{"type":"tool_call","tool_call":{"id":"call_t","name":"search","args":""}},{"type":"text","text":"A"},{"type":"text","text":"B"}]},"pendingEvents":$pendingEvents}""",
    )

    private fun agentOfDelta(stepId: String) =
        (mapper.map(messageDelta(stepId, "x")) as StreamEvent.ContentDelta).agentId

    @Test
    fun `a resume sync restores per-step attribution`() {
        val events = mapper.mapFrame(laneSync())

        assertThat(listOf(agentOfDelta("s1"), agentOfDelta("s2")))
            .containsExactly("openAI__a", "openAI__b____1").inOrder()
        val thinking = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_reasoning_delta","data":{"id":"s2","delta":{"content":[{"type":"think","think":"hmm"}]}}}""",
            ),
        ) as StreamEvent.ThinkingDelta
        assertThat(thinking.agentId).isEqualTo("openAI__b____1")
        assertThat(thinking.groupId).isEqualTo(1)
        val completed = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step_completed","data":{"result":{"id":"st","tool_call":{"id":"call_t","output":"done"}}}}""",
            ),
        ) as StreamEvent.ToolCallComplete
        assertThat(completed.agentId).isEqualTo("openAI__a")
        // The snapshot already holds the call; replaying its step would draw a second card.
        assertThat(events.filterIsInstance<StreamEvent.ToolCallStart>()).isEmpty()
    }

    @Test
    fun `a step opened after a resume sync does not take over the open ones`() {
        mapper.mapFrame(laneSync())
        mapper.map(runStep(stepId = "s3", agentId = "openAI__b____1", groupId = 1))

        assertThat(agentOfDelta("s1")).isEqualTo("openAI__a")
    }

    @Test
    fun `a resume sync's pending events resolve through its run steps`() {
        val events = mapper.mapFrame(
            laneSync("""[{"event":"on_message_delta","data":{"id":"s2","delta":{"content":[{"type":"text","text":"x"}]}}}]"""),
        )

        assertThat(events.filterIsInstance<StreamEvent.ContentDelta>().single().agentId).isEqualTo("openAI__b____1")
    }

    @Test
    fun `a call open at a resume sync still closes`() {
        mapper.mapFrame(laneSync())

        val closed = mapper.map(runStepClosed("st", "completed"))

        assertThat(closed).isNotNull()
        assertThat((closed as StreamEvent.ToolCallClosed).toolCallId).isEqualTo("call_t")
        assertThat(closed.agentId).isEqualTo("openAI__a")
    }

    // --- Control Events ---

    @Test
    fun `maps final event with full payload`() {
        val event = SseEvent(
            event = "",
            data = """{"final":true,"conversation":{"conversationId":"c1","title":"Chat"},"requestMessage":{"messageId":"m1","conversationId":"c1","text":"Hello","isCreatedByUser":true},"responseMessage":{"messageId":"m2","conversationId":"c1","text":"Hi there","isCreatedByUser":false}}""",
        )
        val result = mapper.map(event)
        assertThat(result).isInstanceOf(StreamEvent.Final::class.java)
        val final = result as StreamEvent.Final
        assertThat(final.conversation?.conversationId).isEqualTo("c1")
        assertThat(final.requestMessage?.text).isEqualTo("Hello")
        assertThat(final.responseMessage?.text).isEqualTo("Hi there")
        assertThat(final.hasParseErrors).isFalse()
    }

    @Test
    fun `maps final event with legacy message field`() {
        val event = SseEvent(
            event = "",
            data = """{"final":true,"message":{"messageId":"m1","conversationId":"c1","text":"Done"}}""",
        )
        val final = mapper.map(event) as StreamEvent.Final
        assertThat(final.message?.text).isEqualTo("Done")
    }

    @Test
    fun `maps a summarize delta and its reset`() {
        val delta = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_summarize_delta","data":{"id":"s1","delta":{"summary":{"type":"summary","content":[{"type":"text","text":"So far"}]}}}}""",
            ),
        ) as StreamEvent.SummaryDelta
        val reset = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_summarize_delta","data":{"id":"s1","reset":true,"delta":{"summary":{"type":"summary"}}}}""",
            ),
        ) as StreamEvent.SummaryDelta

        assertThat(delta).isEqualTo(StreamEvent.SummaryDelta("So far"))
        assertThat(reset).isEqualTo(StreamEvent.SummaryDelta("", reset = true))
    }

    @Test
    fun `final frame carries the steers the server promoted to queued turns`() {
        val final = mapper.map(
            SseEvent(
                event = "",
                data = """{"final":true,"conversation":{"conversationId":"c1"},"promotedSteers":[{"steerId":"st-1","clientSteerId":"local-1","receipt":{"queuedTurnId":"qt-1","clientRequestId":"steer-leftover:local-1","text":"be brief","status":"queued","steer":{"steerId":"st-1","clientSteerId":"local-1","owned":true},"createdAt":"t","updatedAt":"t"}},{"broken":true}]}""",
            ),
        ) as StreamEvent.Final

        val promoted = final.promotedSteers.single()
        assertThat(promoted.steerId).isEqualTo("st-1")
        assertThat(promoted.receipt.clientRequestId).isEqualTo("steer-leftover:local-1")
        assertThat(promoted.receipt.steer?.owned).isTrue()
    }

    @Test
    fun `a settled error without a reply stamp was never saved`() {
        val unsaved = mapper.map(
            SseEvent(
                event = "",
                data = """{"final":true,"error":true,"conversation":{"conversationId":"c1"},"responseMessage":{"messageId":"m2","conversationId":"c1","text":"failed","error":true}}""",
            ),
        ) as StreamEvent.Final
        val saved = mapper.map(
            SseEvent(
                event = "",
                data = """{"final":true,"error":true,"conversation":{"conversationId":"c1","lastResponseAt":"2026-11-02T00:00:00.000Z"},"responseMessage":{"messageId":"m2","conversationId":"c1","text":"failed","error":true}}""",
            ),
        ) as StreamEvent.Final

        assertThat(unsaved.isUnsavedError).isTrue()
        assertThat(saved.settledError).isTrue()
        assertThat(saved.isUnsavedError).isFalse()
    }

    @Test
    fun `maps created event with nested message object`() {
        val event = SseEvent(
            event = "",
            data = """{"created":{"message":{"conversationId":"c1","messageId":"m1","parentMessageId":"m0"}}}""",
        )
        val result = mapper.map(event) as StreamEvent.Created
        assertThat(result.conversationId).isEqualTo("c1")
        assertThat(result.messageId).isEqualTo("m1")
        assertThat(result.parentMessageId).isEqualTo("m0")
    }

    @Test
    fun `maps created event with boolean flag format`() {
        val event = SseEvent(
            event = "",
            data = """{"created":true,"message":{"conversationId":"c1","messageId":"m1","parentMessageId":"m0"}}""",
        )
        val result = mapper.map(event) as StreamEvent.Created
        assertThat(result.conversationId).isEqualTo("c1")
        assertThat(result.privacyRevision).isNull()
    }

    @Test
    fun `maps the skills the server resolved for the created turn`() {
        val event = SseEvent(
            event = "",
            data = """{"created":true,"message":{"conversationId":"c1","messageId":"m1","parentMessageId":"m0","manualSkills":["pdf"],"alwaysAppliedSkills":["house-style"]}}""",
        )
        val created = mapper.map(event) as StreamEvent.Created
        assertThat(created.manualSkills).containsExactly("pdf")
        assertThat(created.alwaysAppliedSkills).containsExactly("house-style")
    }

    @Test
    fun `maps a redacted turn's privacy revision from the created message`() {
        val event = SseEvent(
            event = "",
            data = """{"created":true,"message":{"conversationId":"c1","messageId":"m1","parentMessageId":"m0","privacyRevision":"r1","text":"[EMAIL]"}}""",
        )
        assertThat((mapper.map(event) as StreamEvent.Created).privacyRevision).isEqualTo("r1")
    }

    @Test
    fun `maps error event`() {
        val event = SseEvent(
            event = "",
            data = """{"error":"Rate limit exceeded"}""",
        )
        val result = mapper.map(event) as StreamEvent.Error
        assertThat(result.message).isEqualTo("Rate limit exceeded")
    }

    @Test
    fun `a terminal error frame carries the failed reply's read stamps`() {
        val event = SseEvent(
            event = "",
            data = """{"error":"Generation failed","conversation":{"conversationId":"c1","lastResponseAt":"2026-12-01T10:00:00.000Z","lastResponseMessageId":"r1"}}""",
        )
        val result = mapper.map(event) as StreamEvent.Error
        assertThat(result.message).isEqualTo("Generation failed")
        assertThat(result.conversation?.lastResponseMessageId).isEqualTo("r1")
        assertThat(result.conversation?.lastResponseAt).isNotNull()
    }

    @Test
    fun `a created frame carries the turn's shape`() {
        val event = SseEvent(
            event = "",
            data = """{"created":true,"message":{"conversationId":"c1","messageId":"u1","parentMessageId":"r0"},"turn":{"responseMessageId":"r1","isContinued":true,"sourceMessageId":"r1"}}""",
        )
        val turn = (mapper.map(event) as StreamEvent.Created).turn
        assertThat(turn?.isContinued).isTrue()
        assertThat(turn?.sourceMessageId).isEqualTo("r1")
    }

    @Test
    fun `maps sync event with aggregatedContent`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"Previously streamed text"}]}}""",
        )
        val result = mapper.map(event) as StreamEvent.Sync
        assertThat(result.aggregatedContent).hasSize(1)
        assertThat(result.aggregatedContent[0].text).isEqualTo("Previously streamed text")
    }

    @Test
    fun `a sync frame names the reply the run is writing`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[],"responseMessageId":"resp-1"}}""",
        )
        assertThat((mapper.map(event) as StreamEvent.Sync).responseMessageId).isEqualTo("resp-1")
        val unnamed = SseEvent(event = "", data = """{"sync":true,"resumeState":{"aggregatedContent":[]}}""")
        assertThat((mapper.map(unnamed) as StreamEvent.Sync).responseMessageId).isNull()
    }

    @Test
    fun `a sync frame drops the null slots of its sparse aggregatedContent`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"a"},null,{"type":"text","text":"b"}]}}""",
        )

        val result = mapper.map(event) as StreamEvent.Sync

        assertThat(result.aggregatedContent.map { it.text }).containsExactly("a", "b").inOrder()
    }

    /**
     * The server omits `pendingSteers` entirely when its queue is empty rather than sending `[]`
     * (upstream writes `pendingSteers.length > 0 ? pendingSteers : undefined`). Absence therefore
     * means "nothing queued", not "no news" — and the reconnect is the client's only chance to
     * drop records for steers injected while it was away. Reading the key as `?.let { … }` meant
     * the drained case emitted nothing and those records stayed live forever.
     */
    @Test
    fun `a sync frame with no pendingSteers key still emits an authoritative empty snapshot`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"hi"}]}}""",
        )

        val events = mapper.mapFrame(event)

        val synced = events.filterIsInstance<StreamEvent.PendingSteersSynced>()
        assertThat(synced).hasSize(1)
        assertThat(synced.single().pendingSteers).isEmpty()
    }

    @Test
    fun `a sync frame carrying the run's context reading emits it after the snapshot`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"hi"}],
                "contextUsage":{"breakdown":{"maxContextTokens":100000,"instructionTokens":4000,"messageTokens":6000},
                "remainingContextTokens":88000,"resumedOutputTokens":500}}}""",
        )

        val events = mapper.mapFrame(event).filterNot { it is StreamEvent.PendingSteersSynced }

        assertThat(events[0]).isInstanceOf(StreamEvent.Sync::class.java)
        val usage = (events[1] as StreamEvent.ContextUsageUpdate).usage
        assertThat(usage.remainingContextTokens).isEqualTo(88_000)
        assertThat(usage.resumedOutputTokens).isEqualTo(500)
        assertThat(usage.usedTokens).isEqualTo(12_500)
    }

    @Test
    fun `a sync frame's collected usage becomes a backfill, after the context reading`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"hi"}],
                "contextUsage":{"breakdown":{"maxContextTokens":100000}},
                "collectedUsage":[
                  {"input_tokens":4000,"output_tokens":900,"runId":"r1","seq":1,"cost":0.02,
                   "input_token_details":{"cache_creation":10,"cache_read":3000},"provider":"anthropic"},
                  {"input_tokens":30,"output_tokens":8,"runId":"r1","seq":2,"usage_type":"activity-label"}
                ]}}""",
        )

        val events = mapper.mapFrame(event).filterNot { it is StreamEvent.PendingSteersSynced }

        assertThat(events[1]).isInstanceOf(StreamEvent.ContextUsageUpdate::class.java)
        val backfill = events[2] as StreamEvent.UsageBackfill
        assertThat(backfill.usages).hasSize(2)
        val first = backfill.usages[0]
        assertThat(first.runId).isEqualTo("r1")
        assertThat(first.seq).isEqualTo(1)
        assertThat(first.cost).isEqualTo(0.02)
        assertThat(first.inputTokenDetails?.cacheRead).isEqualTo(3000)
        assertThat(first.inputTokenDetails?.cacheCreation).isEqualTo(10)
        assertThat(backfill.usages[1].usageType).isEqualTo("activity-label")
    }

    @Test
    fun `a sync frame without collected usage emits no backfill`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"hi"}],"collectedUsage":[]}}""",
        )

        assertThat(mapper.mapFrame(event).filterIsInstance<StreamEvent.UsageBackfill>()).isEmpty()
    }

    @Test
    fun `a malformed resume context reading is dropped without losing the rest of the frame`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"hi"}],
                "contextUsage":{"breakdown":"not an object"}}}""",
        )

        val events = mapper.mapFrame(event)

        assertThat(events.filterIsInstance<StreamEvent.ContextUsageUpdate>()).isEmpty()
        assertThat(events.filterIsInstance<StreamEvent.Sync>()).hasSize(1)
    }

    @Test
    fun `sync aggregatedContent carries in-progress and completed tool_call parts`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[
                {"type":"text","text":"Let me generate that now"},
                {"type":"tool_call","tool_call":{"type":"tool_call","id":"call_done","name":"web_search","args":"{}","output":"results"}},
                {"type":"tool_call","tool_call":{"type":"tool_call","id":"call_pending","name":"image_gen_oai","args":"{\"prompt\":\"a cat\"}"}}
            ]}}""",
        )
        val result = mapper.map(event) as StreamEvent.Sync
        val toolCalls = result.aggregatedContent.mapNotNull { it.toolCall }
        assertThat(toolCalls).hasSize(2)
        assertThat(toolCalls[0].id).isEqualTo("call_done")
        assertThat(toolCalls[0].output).isEqualTo("results")
        assertThat(toolCalls[1].id).isEqualTo("call_pending")
        assertThat(toolCalls[1].output).isNull() // in-progress: drives the live card
    }

    @Test
    fun `mapFrame expands sync frame into snapshot then buffered pendingEvents in order`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"hi"}]},"pendingEvents":[
                {"event":"on_message_delta","data":{"id":"s","delta":{"content":[{"type":"text","text":" there"}]}}},
                {"event":"on_run_step_completed","data":{"result":{"id":"s","tool_call":{"id":"call_pending","output":"http://img/x.png"}}}}
            ]}""",
        )
        // Filters the steer snapshot out: every sync frame carries one, and this test is about
        // the snapshot-then-buffered-events ORDER, not the full event set.
        val events = mapper.mapFrame(event)
            .filterNot { it is StreamEvent.PendingSteersSynced }
        assertThat(events).hasSize(3)
        assertThat(events[0]).isInstanceOf(StreamEvent.Sync::class.java)
        assertThat(events[1]).isInstanceOf(StreamEvent.ContentDelta::class.java)
        assertThat((events[1] as StreamEvent.ContentDelta).chunk).isEqualTo(" there")
        assertThat(events[2]).isInstanceOf(StreamEvent.ToolCallComplete::class.java)
        assertThat((events[2] as StreamEvent.ToolCallComplete).toolCallId).isEqualTo("call_pending")
    }

    // --- Human-in-the-loop pauses (v0.8.8) ---

    @Test
    fun `maps on_pending_action tool approval frame`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_pending_action","data":{"actionId":"act_1","streamId":"conv_1",
                "payload":{"type":"tool_approval",
                    "action_requests":[{"name":"web_search","tool_call_id":"call_1","arguments":{"query":"cats"}}],
                    "review_configs":[{"action_name":"web_search","tool_call_id":"call_1",
                        "allowed_decisions":["approve","reject"]}]}}}""",
        )
        val result = mapper.map(event) as StreamEvent.PendingActionRequested
        assertThat(result.pendingAction.actionId).isEqualTo("act_1")
        assertThat(result.pendingAction.isToolApproval).isTrue()
        val payload = result.pendingAction.payload!!
        assertThat(payload.actionRequests).hasSize(1)
        assertThat(payload.actionRequests[0].toolCallId).isEqualTo("call_1")
        assertThat(payload.reviewConfigs[0].allowedDecisions).containsExactly("approve", "reject")
    }

    @Test
    fun `maps on_pending_action ask_user_question frame with options`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_pending_action","data":{"actionId":"act_2",
                "payload":{"type":"ask_user_question","question":{"question":"Which one?",
                    "multiSelect":true,"options":[{"label":"First","value":"a"},{"label":"Second","value":"b"}]}}}}""",
        )
        val result = mapper.map(event) as StreamEvent.PendingActionRequested
        assertThat(result.pendingAction.isAskUserQuestion).isTrue()
        val question = result.pendingAction.payload!!.question!!
        assertThat(question.question).isEqualTo("Which one?")
        assertThat(question.multiSelect).isTrue()
        assertThat(question.options.map { it.value }).containsExactly("a", "b")
    }

    @Test
    fun `drops a pending action with no actionId`() {
        // Unresolvable: the resume route 400s without an actionId, so a card for it is a dead end.
        val event = SseEvent(
            event = "",
            data = """{"event":"on_pending_action","data":{"payload":{"type":"tool_approval"}}}""",
        )
        assertThat(mapper.mapFrame(event)).isEmpty()
    }

    @Test
    fun `sync frame carrying a pause emits the snapshot then the pending action`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"working"}],
                "pendingAction":{"actionId":"act_3","payload":{"type":"ask_user_question",
                    "question":{"question":"Which one?"}}}}}""",
        )
        val events = mapper.mapFrame(event)
            .filterNot { it is StreamEvent.PendingSteersSynced }
        assertThat(events).hasSize(2)
        assertThat(events[0]).isInstanceOf(StreamEvent.Sync::class.java)
        assertThat(events[1]).isInstanceOf(StreamEvent.PendingActionRequested::class.java)
    }

    @Test
    fun `sync frame with a pause but no aggregatedContent still emits the pending action`() {
        // A run that pauses before producing any content (an ask on the first turn) has no
        // snapshot to send — gating the pause on aggregatedContent would drop it entirely.
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"pendingAction":{"actionId":"act_4",
                "payload":{"type":"tool_approval","action_requests":[]}}}}""",
        )
        val events = mapper.mapFrame(event)
            .filterNot { it is StreamEvent.PendingSteersSynced }
        assertThat(events).hasSize(1)
        assertThat((events[0] as StreamEvent.PendingActionRequested).pendingAction.actionId).isEqualTo("act_4")
    }

    // --- Token usage ---

    @Test
    fun `carries usage_type through so the delegate can exclude bucketed events`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_token_usage","data":{"input_tokens":30,"output_tokens":8,
                "total_tokens":38,"model":"claude-haiku-4-5","usage_type":"activity-label"}}""",
        )
        val result = mapper.map(event) as StreamEvent.TokenUsageUpdate
        assertThat(result.usage.usageType).isEqualTo("activity-label")
    }

    @Test
    fun `leaves usage_type null on the turn's own model call`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_token_usage","data":{"input_tokens":4000,"output_tokens":900,
                "model":"claude-opus-5"}}""",
        )
        val result = mapper.map(event) as StreamEvent.TokenUsageUpdate
        assertThat(result.usage.usageType).isNull()
        assertThat(result.usage.inputTokens).isEqualTo(4000)
    }

    // --- Mid-run steering (v0.8.8) ---

    @Test
    fun `maps on_steer_applied taking the injected text off the nested part`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_steer_applied","data":{"steerId":"st_1","index":3,
                "responseMessageId":"msg_1","conversationId":"conv_1",
                "part":{"type":"steer","steer":"be brief","steerId":"st_1"}}}""",
        )
        val result = mapper.map(event) as StreamEvent.SteerApplied
        assertThat(result.steerId).isEqualTo("st_1")
        assertThat(result.index).isEqualTo(3)
        assertThat(result.text).isEqualTo("be brief")
        assertThat(result.responseMessageId).isEqualTo("msg_1")
    }

    @Test
    fun `reads the steer id off the part when the frame omits the top-level one`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_steer_applied","data":{"index":0,
                "part":{"type":"steer","steer":"stop","steerId":"st_2"}}}""",
        )
        assertThat((mapper.map(event) as StreamEvent.SteerApplied).steerId).isEqualTo("st_2")
    }

    @Test
    fun `drops an applied frame with no steer id`() {
        // The id is the only link back to the chip this event retires; without one the event
        // would leave a pending chip up for a steer that has already gone into the reply.
        val event = SseEvent(
            event = "",
            data = """{"event":"on_steer_applied","data":{"index":1,"part":{"type":"steer","steer":"x"}}}""",
        )
        assertThat(mapper.mapFrame(event)).isEmpty()
    }

    @Test
    fun `sync frame emits the still-queued steers after the snapshot`() {
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"aggregatedContent":[{"type":"text","text":"working"}],
                "pendingSteers":[{"steerId":"st_1","text":"be brief","createdAt":1000},
                    {"steerId":"st_2","text":"in French"}]}}""",
        )
        val events = mapper.mapFrame(event)
        assertThat(events).hasSize(2)
        assertThat(events[0]).isInstanceOf(StreamEvent.Sync::class.java)
        val steers = (events[1] as StreamEvent.PendingSteersSynced).pendingSteers
        assertThat(steers.map { it.steerId }).containsExactly("st_1", "st_2").inOrder()
        assertThat(steers[0].createdAt).isEqualTo(1000)
    }

    @Test
    fun `sync frame with an empty steer list still emits the snapshot event`() {
        // The server's list is authoritative on reconnect, so an empty one is how the client
        // learns that chips it is still showing have already been drained.
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"pendingSteers":[]}}""",
        )
        val events = mapper.mapFrame(event)
        assertThat(events).hasSize(1)
        assertThat((events[0] as StreamEvent.PendingSteersSynced).pendingSteers).isEmpty()
    }

    @Test
    fun `final frame carries the steers the run never injected`() {
        val event = SseEvent(
            event = "",
            data = """{"final":true,"conversation":{"conversationId":"conv_1"},
                "pendingSteers":[{"steerId":"st_9","text":"never made it"}]}""",
        )
        val result = mapper.map(event) as StreamEvent.Final
        assertThat(result.pendingSteers.map { it.text }).containsExactly("never made it")
    }

    @Test
    fun `drops reported steers that carry no id`() {
        // Claim-on-read hands these over exactly once, but one with no id can be neither
        // cancelled nor matched to anything — keeping it would only mint an unusable chip.
        val event = SseEvent(
            event = "",
            data = """{"sync":true,"resumeState":{"pendingSteers":[{"text":"orphan"},
                {"steerId":"st_3","text":"keep me"}]}}""",
        )
        val steers = (mapper.mapFrame(event)[0] as StreamEvent.PendingSteersSynced).pendingSteers
        assertThat(steers.map { it.steerId }).containsExactly("st_3")
    }

    @Test
    fun `mapFrame returns single-element list for an ordinary frame`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_message_delta","data":{"id":"s","delta":{"content":[{"type":"text","text":"x"}]}}}""",
        )
        assertThat(mapper.mapFrame(event)).hasSize(1)
    }

    // --- Attachment Events ---

    @Test
    fun `maps SSE-level attachment event`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"file_id":"f1","filename":"image.png","type":"image/png","filepath":"/files/image.png","width":800,"height":600}""",
        )
        val result = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(result.fileId).isEqualTo("f1")
        assertThat(result.filename).isEqualTo("image.png")
        assertThat(result.width).isEqualTo(800)
        assertThat(result.height).isEqualTo(600)
    }

    @Test
    fun `maps librechat attachment event variant`() {
        val event = SseEvent(
            event = "librechat:attachment",
            data = """{"file_id":"f2","filename":"doc.pdf","type":"application/pdf"}""",
        )
        val result = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(result.fileId).isEqualTo("f2")
    }

    @Test
    fun `maps web_search attachment carrying sources without a file`() {
        // Web-search results arrive as an attachment with no file_id/filename — the sources
        // are nested under the `web_search` key (organic + topStories).
        val event = SseEvent(
            event = "attachment",
            data = """{"type":"web_search","toolCallId":"call_ws","messageId":"m1","web_search":{"turn":0,"organic":[{"link":"https://en.wikipedia.org/wiki/Photosynthesis","title":"Photosynthesis - Wikipedia"}],"topStories":[{"link":"https://en.wiktionary.org/wiki/photosynthesis","title":"photosynthesis - Wiktionary","source":"en.wiktionary.org"}]}}""",
        )
        val result = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(result.type).isEqualTo("web_search")
        assertThat(result.toolCallId).isEqualTo("call_ws")
        assertThat(result.webSearch).isNotNull()
        assertThat(result.webSearch!!.organic).hasSize(1)
        assertThat(result.webSearch!!.organic!!.single().link)
            .isEqualTo("https://en.wikipedia.org/wiki/Photosynthesis")
        assertThat(result.webSearch!!.topStories!!.single().title).isEqualTo("photosynthesis - Wiktionary")
    }

    @Test
    fun `maps file_search attachment carrying citations without a file`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"type":"file_search","toolCallId":"call_fs","messageId":"m1","file_search":{"sources":[{"type":"file","fileId":"f1","fileName":"handbook.pdf","content":"leave policy","relevance":0.82,"pages":[4],"pageRelevance":{"4":0.82},"metadata":{"fileType":"application/pdf","fileBytes":2048}}]}}""",
        )
        val result = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(result.type).isEqualTo("file_search")
        assertThat(result.toolCallId).isEqualTo("call_fs")
        val source = result.fileSearch!!.sources!!.single()
        assertThat(source.fileId).isEqualTo("f1")
        assertThat(source.fileName).isEqualTo("handbook.pdf")
        assertThat(source.relevance).isEqualTo(0.82)
        assertThat(source.pages).containsExactly(4)
        assertThat(source.metadata!!.fileType).isEqualTo("application/pdf")
    }

    @Test
    fun `maps memory attachment carrying a write without a file`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"type":"memory","toolCallId":"call_mem","messageId":"m1","memory":{"key":"favourite_colour","value":"blue","tokenCount":3,"type":"update"}}""",
        )
        val result = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(result.type).isEqualTo("memory")
        assertThat(result.memory!!.key).isEqualTo("favourite_colour")
        assertThat(result.memory!!.value).isEqualTo("blue")
        assertThat(result.memory!!.type).isEqualTo("update")
    }

    @Test
    fun `maps ui_resources attachment, keeping the payload as raw JSON`() {
        // The server forwards `artifact.ui_resources.data` verbatim and it is not always an array,
        // so the mapper must not impose a shape on it.
        val event = SseEvent(
            event = "attachment",
            data = """{"type":"ui_resources","toolCallId":"call_ui","messageId":"m1","ui_resources":{"0":{"type":"chart","data":[]}}}""",
        )
        val result = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(result.type).isEqualTo("ui_resources")
        assertThat(result.uiResources).isNotNull()
    }

    @Test
    fun `keeps the attachment's step id, which rc1 stamps beside the agent id`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"type":"ui_resources","toolCallId":"call_ui","agentId":"agent_1","stepId":"step_9","ui_resources":[]}""",
        )
        val result = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(result.agentId).isEqualTo("agent_1")
        assertThat(result.stepId).isEqualTo("step_9")
    }

    @Test
    fun `a step id of the wrong shape drops only that field`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"type":"ui_resources","toolCallId":"call_ui","stepId":{"x":1},"ui_resources":[]}""",
        )
        val result = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(result.stepId).isNull()
        assertThat(result.toolCallId).isEqualTo("call_ui")
    }

    @Test
    fun `still drops an attachment carrying neither a file nor a payload`() {
        val event = SseEvent(event = "attachment", data = """{"type":"memory","messageId":"m1"}""")
        assertThat(mapper.map(event)).isNull()
    }

    // --- Code-interpreter outputs and sandbox lifecycle ---
    //
    // These fixtures are SYNTHESIZED from the upstream server source at the cited lines, NOT
    // captured from a live server. Real captures from a server running stateful code sessions are
    // still owed; replace these once they exist.
    //   - stored output:   `Object.assign(file, { messageId, toolCallId, agentId })`,
    //                      packages/api/src/files/code/process.ts:385,529,576
    //   - workspaceChange: `addStatefulWorkspaceChange`, api/server/controllers/agents/callbacks.js:57-74,
    //                      shape `WorkspaceChange` in packages/data-provider/src/schemas.ts:1042-1046
    //   - fallback:        `createDownloadFallback`, api/server/services/Files/Code/process.js:343-375
    //                      (no file_id, no type; expiresAt = now + 86400000, process.ts:404)
    //   - sandbox:         `{event:'on_sandbox_starting', data:{tool_call_id, runId}}`,
    //                      callbacks.js:303-306, packages/data-provider/src/types/runs.ts:52-60
    //   - completion args: the web client replaces the tool call with `result.tool_call`,
    //                      client/src/hooks/SSE/useStepHandler.ts:1450-1453

    @Test
    fun `maps a stored code output with its agent, size, ids and workspace change`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"file_id":"file_abc","filename":"report.md","filepath":"/uploads/u1/file_abc__report.md","type":"text/markdown","bytes":2048,"source":"local","conversationId":"convo_1","messageId":"run_1","toolCallId":"call_1","agentId":"agent_a","workspaceChange":{"profile":"stateful","operation":"created","path":"report.md"}}""",
        )
        val att = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(att.fileId).isEqualTo("file_abc")
        assertThat(att.agentId).isEqualTo("agent_a")
        assertThat(att.bytes).isEqualTo(2048)
        assertThat(att.messageId).isEqualTo("run_1")
        assertThat(att.conversationId).isEqualTo("convo_1")
        assertThat(att.workspaceChange!!.profile).isEqualTo("stateful")
        assertThat(att.workspaceChange!!.operation).isEqualTo("created")
        assertThat(att.workspaceChange!!.path).isEqualTo("report.md")
        assertThat(att.expiresAt).isNull()
    }

    @Test
    fun `maps an updated workspace path`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"file_id":"file_abc","filename":"data.csv","type":"text/csv","toolCallId":"call_2","workspaceChange":{"profile":"stateful","operation":"updated","path":"out/data.csv"}}""",
        )
        val change = (mapper.map(event) as StreamEvent.AttachmentCreated).workspaceChange!!
        assertThat(change.operation).isEqualTo("updated")
        assertThat(change.path).isEqualTo("out/data.csv")
    }

    @Test
    fun `a malformed workspace change drops only the change`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"file_id":"file_abc","filename":"a.txt","type":"text/plain","workspaceChange":"created"}""",
        )
        val att = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(att.fileId).isEqualTo("file_abc")
        assertThat(att.workspaceChange).isNull()
    }

    @Test
    fun `maps a download fallback with no file_id, keeping the id null`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"filename":"big.csv","filepath":"/api/files/code/download/sess_1/id_1?execution_profile=stateful","expiresAt":1760086400000,"conversationId":"convo_1","toolCallId":"call_1","messageId":"run_1","agentId":"agent_a"}""",
        )
        val att = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(att.fileId).isNull()
        assertThat(att.type).isNull()
        assertThat(att.filename).isEqualTo("big.csv")
        assertThat(att.filepath).isEqualTo("/api/files/code/download/sess_1/id_1?execution_profile=stateful")
        assertThat(att.expiresAt).isEqualTo(1_760_086_400_000)
        assertThat(att.agentId).isEqualTo("agent_a")
    }

    @Test
    fun `a non-primitive expiry or id drops only that field, not the attachment`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"filename":"big.csv","filepath":"/api/files/code/download/s/f","expiresAt":{"ms":1},"bytes":[1],"messageId":{},"conversationId":[],"agentId":{"id":"a"},"toolCallId":"call_1"}""",
        )
        val att = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(att.filename).isEqualTo("big.csv")
        assertThat(att.toolCallId).isEqualTo("call_1")
        assertThat(att.expiresAt).isNull()
        assertThat(att.bytes).isNull()
        assertThat(att.messageId).isNull()
        assertThat(att.conversationId).isNull()
        assertThat(att.agentId).isNull()
    }

    @Test
    fun `an object-valued sandbox tool call id drops the event rather than throwing`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_sandbox_starting","data":{"tool_call_id":{"id":"call_1"},"runId":["run_1"]}}""",
        )
        assertThat(mapper.map(event)).isNull()
    }

    @Test
    fun `maps on_sandbox_starting through the LangGraph data path`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_sandbox_starting","data":{"tool_call_id":"call_1","runId":"run_1"}}""",
        )
        val starting = mapper.map(event) as StreamEvent.SandboxStarting
        assertThat(starting.toolCallId).isEqualTo("call_1")
        assertThat(starting.runId).isEqualTo("run_1")
    }

    @Test
    fun `drops on_sandbox_starting without a tool call id`() {
        val event = SseEvent(event = "", data = """{"event":"on_sandbox_starting","data":{"runId":"run_1"}}""")
        assertThat(mapper.map(event)).isNull()
    }

    @Test
    fun `reads the args the completion carries`() {
        mapper.map(runStep("step_1", "call_1"))
        val event = SseEvent(
            event = "",
            data = """{"event":"on_run_step_completed","data":{"result":{"id":"step_1","index":0,"type":"tool_call","tool_call":{"id":"call_1","name":"execute_code","args":{"lang":"py","code":"print(42)"},"output":"stdout:\n42\n","progress":1,"type":"tool_call"}}}}""",
        )
        val complete = mapper.map(event) as StreamEvent.ToolCallComplete
        assertThat(complete.input).isEqualTo("""{"lang":"py","code":"print(42)"}""")
    }

    @Test
    fun `a completion without args leaves the input null`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_run_step_completed","data":{"result":{"id":"step_1","tool_call":{"id":"call_1","output":"ok"}}}}""",
        )
        assertThat((mapper.map(event) as StreamEvent.ToolCallComplete).input).isNull()
    }

    // --- Legacy Flat Format ---

    @Test
    fun `maps legacy content event`() {
        val event = SseEvent(
            event = "",
            data = """{"type":"content","text":"Legacy text","messageId":"m1"}""",
        )
        val result = mapper.map(event) as StreamEvent.ContentDelta
        assertThat(result.chunk).isEqualTo("Legacy text")
        assertThat(result.messageId).isEqualTo("m1")
    }

    @Test
    fun `maps legacy thinking event`() {
        val event = SseEvent(
            event = "",
            data = """{"type":"thinking","text":"Hmm...","metadata":{"agentId":"a1","groupId":1}}""",
        )
        val result = mapper.map(event) as StreamEvent.ThinkingDelta
        assertThat(result.chunk).isEqualTo("Hmm...")
        assertThat(result.agentId).isEqualTo("a1")
    }

    @Test
    fun `maps legacy tool_call_start event`() {
        val event = SseEvent(
            event = "",
            data = """{"type":"tool_call_start","toolCallId":"tc1","toolName":"calculator","input":"2+2"}""",
        )
        val result = mapper.map(event) as StreamEvent.ToolCallStart
        assertThat(result.toolCallId).isEqualTo("tc1")
        assertThat(result.toolName).isEqualTo("calculator")
        assertThat(result.input).isEqualTo("2+2")
    }

    @Test
    fun `maps legacy text-only fallback event`() {
        val event = SseEvent(
            event = "",
            data = """{"text":"Fallback content"}""",
        )
        val result = mapper.map(event) as StreamEvent.ContentDelta
        assertThat(result.chunk).isEqualTo("Fallback content")
    }

    // --- Edge Cases ---

    @Test
    fun `returns null for blank data`() {
        assertThat(mapper.map(SseEvent(event = "", data = ""))).isNull()
        assertThat(mapper.map(SseEvent(event = "", data = "  "))).isNull()
    }

    @Test
    fun `returns null for DONE marker`() {
        assertThat(mapper.map(SseEvent(event = "", data = "[DONE]"))).isNull()
    }

    @Test
    fun `returns Error for unparseable JSON`() {
        val result = mapper.map(SseEvent(event = "", data = "not json at all"))
        assertThat(result).isInstanceOf(StreamEvent.Error::class.java)
        assertThat((result as StreamEvent.Error).message).contains("Parse error")
    }

    @Test
    fun `ignores on_chat_model_end event`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_chat_model_end","data":{"id":"step_1"}}""",
        )
        assertThat(mapper.map(event)).isNull()
    }

    @Test
    fun `ignores on_run_step_delta event`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_run_step_delta","data":{"id":"step_1","delta":{"args":"partial"}}}""",
        )
        assertThat(mapper.map(event)).isNull()
    }

    @Test
    fun `a subagent call's streamed args are emitted once they parse while other tools' deltas stay dropped`() {
        // The server announces the call with `"args":{}`; a blank `""` is followed the same way.
        fun step(id: String, call: String, name: String, args: String = "{}") = SseEvent(
            event = "",
            data = """{"event":"on_run_step","data":{"id":"$id","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"$call","name":"$name","args":$args}]}}}""",
        )
        fun delta(id: String, args: String) = SseEvent(
            event = "",
            data = """{"event":"on_run_step_delta","data":{"id":"$id","delta":{"type":"tool_calls","tool_calls":[{"index":0,"args":${Json.encodeToString(args)}}]}}}""",
        )
        mapper.map(step("step_s", "call_s", "subagent"))
        mapper.map(step("step_w", "call_w", "web_search"))

        assertThat(mapper.map(delta("step_w", """{"query":"x"}"""))).isNull()
        assertThat(mapper.map(delta("step_s", """{"subagent_type":"researcher","""))).isNull()
        val args = mapper.map(delta("step_s", """"brief":"Find the river","run_in_background":true}"""))

        assertThat(args).isEqualTo(
            StreamEvent.ToolCallArgs(
                toolCallId = "call_s",
                input = """{"subagent_type":"researcher","brief":"Find the river","run_in_background":true}""",
            ),
        )
        assertThat(mapper.map(delta("step_s", " "))).isNull()

        mapper.map(step("step_e", "call_e", "subagent", args = "\"\""))
        assertThat(mapper.map(delta("step_e", """{"subagent_type":"counter"}""")))
            .isEqualTo(StreamEvent.ToolCallArgs(toolCallId = "call_e", input = """{"subagent_type":"counter"}"""))
    }

    @Test
    fun `a resume sync re-follows a subagent call whose arguments are still streaming`() {
        mapper.resetState()
        mapper.mapFrame(
            SseEvent(
                event = "",
                data = """{"sync":true,"resumeState":{"runSteps":[{"id":"step_r","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"call_r","name":"subagent","args":{}}]}},{"id":"step_d","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"call_d","name":"subagent","args":{}}]}}],"aggregatedContent":[{"type":"tool_call","tool_call":{"id":"call_r","name":"subagent","args":"{\"description\":\"Sum 3"}},{"type":"tool_call","tool_call":{"id":"call_d","name":"subagent","args":"{\"description\":\"x\"}","output":"done"}}]}}""",
            ),
        )
        fun delta(step: String, args: String) = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step_delta","data":{"id":"$step","delta":{"type":"tool_calls","tool_calls":[{"index":0,"args":${Json.encodeToString(args)}}]}}}""",
            ),
        )

        assertThat(delta("step_r", """ and 4"""))
            .isEqualTo(StreamEvent.ToolCallArgs(toolCallId = "call_r", input = """{"description":"Sum 3 and 4"}"""))
        assertThat(delta("step_d", """ more""")).isNull()
    }

    @Test
    fun `a resume sync goes on with the titles of two artifacts a snapshot holds half-written`() {
        mapper.resetState()
        fun step(id: String) =
            """{"id":"$id","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"call-$id","name":"create_artifact","args":{}}]}}"""
        fun part(id: String, args: String) =
            """{"type":"tool_call","tool_call":{"id":"call-$id","name":"create_artifact","args":${Json.encodeToString(args)}}}"""
        val parts = listOf(part("s0", """{"title":"One \"""), part("s1", """{"title":"Tw""")).joinToString(",")
        mapper.mapFrame(
            SseEvent(
                event = "",
                data = """{"sync":true,"resumeState":{"runSteps":[${step("s0")},${step("s1")}],"aggregatedContent":[$parts]}}""",
            ),
        )
        // A later chunk names neither the call nor the tool.
        fun delta(id: String, args: String) = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step_delta","data":{"id":"$id","delta":{"type":"tool_calls","tool_calls":[{"index":0,"args":${Json.encodeToString(args)}}]}}}""",
            ),
        )

        assertThat(delta("s1", """o","files":["""))
            .isEqualTo(StreamEvent.ToolCallArgs(toolCallId = "call-s1", input = """{"title":"Two"}"""))
        assertThat(delta("s0", """"half\""""" + "\""))
            .isEqualTo(StreamEvent.ToolCallArgs(toolCallId = "call-s0", input = """{"title":"One \"half\""}"""))
        // The title is whole, so the files are not followed.
        assertThat(delta("s1", """{"path":"index.html","content":"x"}]}""")).isNull()
    }

    @Test
    fun `a snapshot replaces the arguments followed before the cut`() {
        fun call(tool: String) =
            """{"id":"s-$tool","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"c-$tool","name":"$tool","args":{}}]}}"""
        fun delta(tool: String, text: String) = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step_delta","data":{"id":"s-$tool","delta":{"type":"tool_calls","tool_calls":[{"index":0,"args":${Json.encodeToString(text)}}]}}}""",
            ),
        )
        listOf("create_artifact", "subagent").forEach { tool ->
            mapper.map(SseEvent(event = "", data = """{"event":"on_run_step","data":${call(tool)}}"""))
        }
        delta("create_artifact", """{"title":"Review for th""")
        delta("subagent", """{"description":"Sum th""")

        fun part(tool: String, args: String) =
            """{"type":"tool_call","tool_call":{"id":"c-$tool","name":"$tool","args":${Json.encodeToString(args)}}}"""
        val parts = part("create_artifact", """{"title":"Review for the board","content":"<p>""") + "," +
            part("subagent", """{"description":"Sum three num""")
        mapper.map(
            SseEvent(
                event = "",
                data = """{"sync":true,"resumeState":{"runSteps":[${call("create_artifact")},${call("subagent")}],"aggregatedContent":[$parts]}}""",
            ),
        )

        assertThat(delta("create_artifact", "Row 9</p>")).isNull()
        assertThat((delta("subagent", "bers") as StreamEvent.ToolCallArgs).input).isEqualTo("""{"description":"Sum three numbers"}""")
    }

    @Test
    fun `a subagent call's brief is emitted as it streams and its type once the value closes`() {
        mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step","data":{"id":"step_b","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"call_b","name":"subagent","args":{}}]}}}""",
            ),
        )
        fun delta(args: String) = mapper.map(
            SseEvent(
                event = "",
                data = """{"event":"on_run_step_delta","data":{"id":"step_b","delta":{"type":"tool_calls","tool_calls":[{"index":0,"args":${Json.encodeToString(args)}}]}}}""",
            ),
        )
        fun args(input: String) = StreamEvent.ToolCallArgs(toolCallId = "call_b", input = input)

        assertThat(delta("""{"intent":"Count","description":"Add 3""")).isEqualTo(args("""{"description":"Add 3"}"""))
        // A cut escape is dropped until its rest arrives; an unchanged read is not emitted again.
        assertThat(delta(""" and 5\""")).isEqualTo(args("""{"description":"Add 3 and 5"}"""))
        assertThat(delta("""n then""")).isEqualTo(args("""{"description":"Add 3 and 5\n then"}"""))
        assertThat(delta(""" sum","subagent_type":"coun""")).isEqualTo(args("""{"description":"Add 3 and 5\n then sum"}"""))
        assertThat(delta("""ter"""")).isEqualTo(args("""{"description":"Add 3 and 5\n then sum","subagent_type":"counter"}"""))
        assertThat(delta(""","run_in_background":true}"""))
            .isEqualTo(
                args("""{"intent":"Count","description":"Add 3 and 5\n then sum","subagent_type":"counter","run_in_background":true}"""),
            )
    }

    // --- Subagent update (v0.8.6) ---

    @Test
    fun `maps on_subagent_update message_delta to SubagentUpdate with inner ContentDelta`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_subagent_update","data":{"runId":"r1","subagentRunId":"sr1","parentToolCallId":"call_42","subagentType":"researcher","subagentAgentId":"agent_x","phase":"message_delta","label":"Researching","data":{"id":"step_1","delta":{"content":[{"type":"text","text":"Found it"}]}}}}""",
        )
        val result = mapper.map(event)
        assertThat(result).isInstanceOf(StreamEvent.SubagentUpdate::class.java)
        val update = result as StreamEvent.SubagentUpdate
        assertThat(update.phase).isEqualTo("message_delta")
        assertThat(update.parentToolCallId).isEqualTo("call_42")
        assertThat(update.subagentRunId).isEqualTo("sr1")
        assertThat(update.subagentType).isEqualTo("researcher")
        assertThat(update.subagentAgentId).isEqualTo("agent_x")
        assertThat(update.label).isEqualTo("Researching")
        assertThat(update.inner).isInstanceOf(StreamEvent.ContentDelta::class.java)
        assertThat((update.inner as StreamEvent.ContentDelta).chunk).isEqualTo("Found it")
    }

    @Test
    fun `maps on_subagent_update reasoning_delta to inner ThinkingDelta`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_subagent_update","data":{"subagentRunId":"sr1","parentToolCallId":"call_1","phase":"reasoning_delta","data":{"id":"s","delta":{"content":[{"type":"think","think":"Hmm"}]}}}}""",
        )
        val update = mapper.map(event) as StreamEvent.SubagentUpdate
        assertThat(update.phase).isEqualTo("reasoning_delta")
        assertThat(update.inner).isInstanceOf(StreamEvent.ThinkingDelta::class.java)
        assertThat((update.inner as StreamEvent.ThinkingDelta).chunk).isEqualTo("Hmm")
    }

    @Test
    fun `maps on_subagent_update run_step to inner ToolCallStart`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_subagent_update","data":{"subagentRunId":"sr1","parentToolCallId":"call_1","phase":"run_step","data":{"id":"s","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"c9","name":"search","args":""}]}}}}""",
        )
        val update = mapper.map(event) as StreamEvent.SubagentUpdate
        assertThat(update.inner).isInstanceOf(StreamEvent.ToolCallStart::class.java)
        assertThat((update.inner as StreamEvent.ToolCallStart).toolName).isEqualTo("search")
    }

    @Test
    fun `maps on_subagent_update lifecycle phase to SubagentUpdate with null inner`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_subagent_update","data":{"subagentRunId":"sr1","parentToolCallId":"call_1","subagentType":"writer","phase":"start","label":"Starting"}}""",
        )
        val update = mapper.map(event) as StreamEvent.SubagentUpdate
        assertThat(update.phase).isEqualTo("start")
        assertThat(update.label).isEqualTo("Starting")
        assertThat(update.inner).isNull()
    }

    @Test
    fun `subagent_content round-trips on a persisted subagent tool_call`() {
        // Reload path: the child trace is harvested onto the parent tool_call.
        val toolCallJson = """{"type":"tool_call","name":"subagent","id":"call_1","subagent_content":[{"type":"text","text":"child output"}]}"""
        val parsed = json.decodeFromString(
            com.garfiec.librechat.core.model.content.AgentToolCall.serializer(),
            toolCallJson,
        )
        assertThat(parsed.name).isEqualTo("subagent")
        assertThat(parsed.subagentContent).hasSize(1)
        assertThat(parsed.subagentContent!![0].text).isEqualTo("child output")
    }

    // --- Office-doc attachment preview lifecycle (v0.8.6) ---

    @Test
    fun `maps pending office-doc attachment carrying status`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"file_id":"f1","filename":"report.docx","type":"application/vnd.librechat.docx-preview","status":"pending"}""",
        )
        val result = mapper.map(event)
        assertThat(result).isInstanceOf(StreamEvent.AttachmentCreated::class.java)
        val att = result as StreamEvent.AttachmentCreated
        assertThat(att.fileId).isEqualTo("f1")
        assertThat(att.type).isEqualTo("application/vnd.librechat.docx-preview")
        assertThat(att.status).isEqualTo("pending")
        assertThat(att.text).isNull()
    }

    @Test
    fun `maps ready office-doc attachment carrying text and textFormat`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"file_id":"f1","filename":"report.docx","type":"application/vnd.librechat.docx-preview","status":"ready","text":"<html><body>hi</body></html>","textFormat":"html"}""",
        )
        val att = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(att.status).isEqualTo("ready")
        assertThat(att.textFormat).isEqualTo("html")
        assertThat(att.text).isEqualTo("<html><body>hi</body></html>")
    }

    @Test
    fun `maps failed office-doc attachment carrying previewError`() {
        val event = SseEvent(
            event = "attachment",
            data = """{"file_id":"f1","filename":"report.docx","type":"application/vnd.librechat.docx-preview","status":"failed","previewError":"timeout"}""",
        )
        val att = mapper.map(event) as StreamEvent.AttachmentCreated
        assertThat(att.status).isEqualTo("failed")
        assertThat(att.previewError).isEqualTo("timeout")
    }

    @Test
    fun `maps on_artifact_version with the call it belongs to`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_artifact_version","data":{"artifactId":"a1","version":3,"kind":"html","title":"Plan",""" +
                """"ask":"ask-1","tool_call_id":"call_1","message_id":"m1"}}""",
        )
        val result = mapper.map(event)
        assertThat(result).isEqualTo(
            StreamEvent.ArtifactVersion(
                artifactId = "a1",
                version = 3,
                kind = "html",
                title = "Plan",
                ask = "ask-1",
                toolCallId = "call_1",
                messageId = "m1",
                inspect = false,
            ),
        )
    }

    @Test
    fun `drops on_artifact_version without an ask, which nothing could answer`() {
        val event = SseEvent(
            event = "",
            data = """{"event":"on_artifact_version","data":{"artifactId":"a1","version":3,"inspect":true}}""",
        )
        assertThat(mapper.map(event)).isNull()
    }
}
