package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.feature.chat.components.hadPromptCacheReset
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoppedReplyTest {

    private val turn = Message(messageId = "u1", conversationId = "c1", isCreatedByUser = true)
    private val stopped = Message(messageId = "a1", conversationId = "c1", parentMessageId = "u1", unfinished = true)

    private fun path(vararg messages: Message) = messages.map { MessageNode(it, emptyList(), 0, 1) }

    private fun id(
        reply: Message,
        before: Message = turn,
        streaming: Boolean = false,
        pending: Boolean = false,
        comparing: Boolean = false,
        settled: Boolean = true,
    ) = stoppedReplyId(path(before, reply), streaming, pending, comparing, runStatusSettled = settled)

    private val parallel = listOf(
        MessageContentPart(type = ContentType.TEXT, text = "a", agentId = "openAI__gpt"),
        MessageContentPart(type = ContentType.TEXT, text = "b", agentId = "openAI__gpt____1"),
    )

    @Test
    fun aStoppedReplyCanBeContinued() {
        assertEquals("a1", id(stopped))
    }

    @Test
    fun aFinishReasonOtherThanStopCounts() {
        val cut = stopped.copy(unfinished = false, finishReason = "length")
        assertEquals("a1", id(cut))
        assertNull(id(cut.copy(finishReason = "stop")))
        assertNull(id(stopped.copy(unfinished = false)))
    }

    @Test
    fun aToolCallLimitReplyGetsNoChip() {
        // The server saves a step-limit reply unfinished; the notice offers its own ways on.
        assertNull(id(stopped.copy(finishReason = "tool_call_limit")))
        assertNull(id(stopped.copy(content = parallel, finishReason = "tool_call_limit"), comparing = true))
    }

    @Test
    fun aReplyEndedByReplyProtectionGetsNoChip() {
        // The server refuses to continue a protected reply.
        assertNull(id(stopped.copy(unfinished = false, finishReason = "assistant_output_blocked")))
        assertNull(id(stopped.copy(finishReason = "assistant_output_failed")))
        assertNull(id(stopped.copy(unfinished = false, finishReason = "content_filter")))
        assertNull(id(stopped.copy(unfinished = false, finishReason = " SAFETY ")))
    }

    @Test
    fun aToolCallLimitReplyGetsTheNotice() {
        val limited = stopped.copy(finishReason = "tool_call_limit")
        fun notice(vararg messages: Message, streaming: Boolean = false, pending: Boolean = false, settled: Boolean = true) =
            toolCallLimitReplyId(path(*messages), streaming, pending, runStatusSettled = settled)

        assertEquals("a1", notice(turn, limited))
        assertNull(notice(turn, limited, streaming = true))
        assertNull(notice(turn, limited, pending = true))
        assertNull(notice(turn, limited, settled = false))
        assertNull(notice(turn, stopped))
        assertNull(notice(turn, limited.copy(unfinished = false)))
        // Only the tail: once a turn follows it, the notice is gone.
        assertNull(notice(turn, limited, Message(messageId = "u2", conversationId = "c1", parentMessageId = "a1", isCreatedByUser = true)))
    }

    @Test
    fun nothingWhileARunIsLiveOrWaitsOnTheUser() {
        assertNull(id(stopped, streaming = true))
        // A paused run (a tool approval, a question) is also saved unfinished.
        assertNull(id(stopped, pending = true))
        // Until the run status is known, a reopened unfinished reply may be one of those.
        assertNull(id(stopped, settled = false))
    }

    @Test
    fun onlyAReplyToTheUserTurnAboveIt() {
        assertNull(id(stopped.copy(error = true)))
        assertNull(id(stopped.copy(isCreatedByUser = true)))
        // Continue replays the turn above: a chained reply has none.
        assertNull(id(stopped, before = Message(messageId = "u1", conversationId = "c1")))
        assertNull(id(stopped.copy(parentMessageId = "other")))
        assertNull(stoppedReplyId(path(stopped), isStreaming = false, hasPendingAction = false, comparing = false))
        val summary = stopped.copy(content = listOf(MessageContentPart(type = ContentType.SUMMARY)))
        assertNull(id(summary))
    }

    @Test
    fun aComparisonReplyOnlyWhileComparing() {
        val compared = stopped.copy(content = parallel)
        // A single-model Continue on it would save the primary's answer alone.
        assertNull(id(compared))
        assertEquals("a1", id(compared, comparing = true))
        assertNull(id(stopped, comparing = true))
    }

    @Test
    fun aReplyWhoseContextWasReloadedSaysSoAndAUserTurnNever() {
        val reset = buildJsonObject { put("promptCacheReset", JsonArray(listOf(JsonPrimitive("mcp_hidden")))) }
        assertTrue(stopped.copy(metadata = reset).hadPromptCacheReset())
        assertFalse(stopped.hadPromptCacheReset())
        assertFalse(turn.copy(metadata = reset).hadPromptCacheReset())
    }
}
