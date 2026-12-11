package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.core.model.usage.ContextUsageTotals
import com.garfiec.librechat.core.model.usage.UsageAmount
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class ConversationInfoTest {

    private val ask = Message("u1", "c1", parentMessageId = NO_PARENT, text = "hi", isCreatedByUser = true)
    private val saved = Message(
        "a1",
        "c1",
        parentMessageId = "u1",
        text = "hello",
        metadata = buildJsonObject {
            put(
                "usage",
                buildJsonObject {
                    put("input", JsonPrimitive(120))
                    put("output", JsonPrimitive(30))
                    put("cost", JsonPrimitive(0.002))
                },
            )
        },
    )
    private val sibling = Message("a2", "c1", parentMessageId = "u1", text = "hey")

    private fun inputs(
        conversation: Conversation? = null,
        usageShown: Boolean = true,
        costShown: Boolean = true,
        total: UsageAmount = UsageAmount(input = 500, output = 90, cost = 0.01),
    ) = ConversationInfoInputs(
        conversationId = "c1",
        title = "Plans",
        conversation = conversation,
        messages = listOf(ask, saved, sibling),
        totals = ContextUsageTotals(total = total, subagent = UsageAmount(input = 40)),
        endpoint = "agents",
        model = "agent_1",
        spec = null,
        window = 128_000,
        usageShown = usageShown,
        costShown = costShown,
        currency = null,
    )

    @Test
    fun counts_cover_every_branch_and_the_settings_come_from_the_row() {
        val row = Conversation(
            conversationId = "c1",
            endpoint = "openAI",
            model = "gpt-5",
            maxContextTokens = 64_000,
            maxTokensSnake = 4_000,
            temperature = 0.3,
            topPSnake = 0.9,
            createdAt = Instant.parse("2026-12-01T00:00:00Z"),
        )

        val info = conversationInfoOf(inputs(conversation = row))

        assertEquals(3, info.messages)
        assertEquals(2, info.responses)
        assertEquals("openAI", info.endpoint)
        assertEquals("gpt-5", info.model)
        assertNull(info.agentId)
        assertEquals(64_000, info.contextLimit)
        assertEquals(4_000, info.maxOutputTokens)
        assertEquals(0.9, info.topP)
        assertEquals("2026-12-01T00:00:00Z", info.createdAt)
    }

    @Test
    fun an_uncached_agents_chat_names_its_agent_and_takes_the_gauges_window() {
        val info = conversationInfoOf(inputs())
        assertEquals("agent_1", info.agentId)
        assertNull(info.model)
        assertEquals(128_000, info.contextLimit)
        assertEquals(40, info.subagentTokens)
    }

    @Test
    fun usage_and_cost_follow_the_server_switches() {
        assertNull(conversationInfoOf(inputs(usageShown = false)).usage)
        assertNull(conversationInfoOf(inputs(costShown = false)).cost)
        assertNull(conversationInfoOf(inputs(total = UsageAmount(input = 5, cost = 0.1, costKnown = false))).cost)
        assertEquals(0.01, conversationInfoOf(inputs()).cost)
    }

    @Test
    fun turn_usage_reads_the_saved_usage_or_the_runs_when_it_named_the_reply() {
        assertEquals(UsageAmount(input = 120, output = 30, cost = 0.002), turnUsageOf(saved, PendingUsage.EMPTY, true, null).usage)
        assertNull(turnUsageOf(sibling, PendingUsage.EMPTY, true, null).usage)
        val pending = PendingUsage(usage = UsageAmount(input = 7), foldedKeys = setOf("r:1"), anchorResponseId = "a2")
        assertEquals(UsageAmount(input = 7), turnUsageOf(sibling, pending, true, null).usage)
        assertNull(turnUsageOf(saved, PendingUsage.EMPTY, costShown = false, currency = null).cost)
    }

    @Test
    fun turn_usage_is_offered_on_replies_carrying_saved_usage() {
        assertEquals(setOf("a1"), repliesWithUsage(listOf(ask, saved, sibling)))
    }
}
