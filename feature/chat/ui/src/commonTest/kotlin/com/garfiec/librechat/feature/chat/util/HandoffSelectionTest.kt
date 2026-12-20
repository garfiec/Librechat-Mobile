package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.request.NO_PARENT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Upstream `selectLineage`: the visible branch from its first row to its latest, as UUIDs. */
class HandoffSelectionTest {

    private val a = "11111111-1111-4111-8111-111111111111"
    private val b = "22222222-2222-4222-8222-222222222222"

    private fun message(id: String, parent: String?, convo: String = "c1") =
        Message(messageId = id, conversationId = convo, parentMessageId = parent)

    @Test
    fun the_branch_from_its_first_row_is_the_lineage_ending_at_the_latest() {
        val selection = handoffSelection(listOf(message(a, NO_PARENT), message(b, a)), "c1", isStreaming = false)
        assertEquals(HandoffSelection(anchor = b, lineage = listOf(a, b)), selection)
    }

    @Test
    fun nothing_is_selectable_while_a_reply_runs() {
        assertNull(handoffSelection(listOf(message(a, NO_PARENT)), "c1", isStreaming = true))
    }

    @Test
    fun a_partial_branch_a_non_uuid_id_or_another_chats_row_is_not_selectable() {
        assertNull(handoffSelection(listOf(message(b, a)), "c1", isStreaming = false))
        assertNull(handoffSelection(listOf(message("optimistic-1", NO_PARENT)), "c1", isStreaming = false))
        assertNull(handoffSelection(listOf(message(a, NO_PARENT, convo = "c2")), "c1", isStreaming = false))
    }

    @Test
    fun a_branch_past_the_server_bound_is_not_selectable() {
        val ids = (0..MAX_HANDOFF_LINEAGE).map { i -> "00000000-0000-4000-8000-" + (i + 1).toString().padStart(12, '0') }
        val path = ids.mapIndexed { i, id -> message(id, if (i == 0) NO_PARENT else ids[i - 1]) }
        assertNull(handoffSelection(path, "c1", isStreaming = false))
    }

    @Test
    fun only_saved_agents_are_targets() {
        val options = listOf(Agent(id = "agent_1", name = "Writer"), Agent(id = "ephemeral"), Agent(id = "agent_2"))
            .handoffAgentOptions("https://chat.example")
        assertEquals(listOf("agent_1" to "Writer", "agent_2" to "agent_2"), options.map { it.id to it.name })
    }
}
