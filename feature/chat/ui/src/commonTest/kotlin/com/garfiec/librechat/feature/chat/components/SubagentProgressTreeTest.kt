package com.garfiec.librechat.feature.chat.components

import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.background.SubagentDigestKind
import com.garfiec.librechat.core.model.background.SubagentDigestNode
import com.garfiec.librechat.core.model.background.SubagentDigestStatus
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Upstream `SubagentProgress.tsx`'s tree, timeline-row and summary rules. */
class SubagentProgressTreeTest {

    private fun node(path: String, kind: SubagentDigestKind = SubagentDigestKind.TURN) = SubagentDigestNode(path, kind)

    @Test
    fun parent_paths() {
        assertEquals("3", digestParentPath("3.2"))
        assertEquals("3", digestParentPath("3.1-20"))
        assertEquals("", digestParentPath("1-14"))
        assertEquals("", digestParentPath("4"))
        assertEquals("3.2", digestParentPath("3.2.1"))
    }

    @Test
    fun the_tree_nests_by_path_and_keeps_order() {
        val tree = buildDigestTree(
            listOf(
                node("1-2", SubagentDigestKind.RANGE),
                node("3"),
                node("3.1", SubagentDigestKind.TOOL),
                node("3.2", SubagentDigestKind.TOOL),
                node("3.2.1"),
                node("4"),
            ),
        )
        assertEquals(listOf("1-2", "3", "4"), tree.map { it.node.path })
        assertEquals(listOf("3.1", "3.2"), tree[1].children.map { it.node.path })
        assertEquals(listOf("3.2.1"), tree[1].children[1].children.map { it.node.path })
    }

    @Test
    fun a_node_whose_parent_is_missing_is_a_root() {
        assertEquals(listOf("5.1"), buildDigestTree(listOf(node("5.1"))).map { it.node.path })
    }

    @Test
    fun a_turn_reads_as_its_calls_and_other_folds_nest_beneath_their_line() {
        val rows = digestRows(
            buildDigestTree(
                listOf(
                    node("1-2", SubagentDigestKind.RANGE),
                    node("3"),
                    node("3.1", SubagentDigestKind.TOOL),
                    node("3.2", SubagentDigestKind.TOOL),
                    node("3.2.1"),
                    node("4"),
                ),
            ),
        )
        assertEquals(listOf("1-2", "3.1", "3.2", "4"), rows.map { it.node.path })
        assertEquals(listOf("3.2.1"), rows[2].nested?.map { it.node.path })
        assertNull(rows[0].nested)
    }

    @Test
    fun a_range_heading_is_its_last_segment() {
        assertEquals("1–14", digestRangeText("1-14"))
        assertEquals("1–5", digestRangeText("12.1-5"))
    }

    @Test
    fun a_tally_counts_its_entries_and_the_rest() {
        val tally = parseDigestSummary("bash_tool ×3, text +2 more") as DigestSummary.Entries
        assertEquals(6, digestTallyTotal(tally))
    }

    @Test
    fun summaries_split_into_localizable_fragments() {
        assertEquals(DigestSummary.Nested("1", "2"), parseDigestSummary("1 turn, 2 tools"))
        assertEquals(DigestSummary.Nested("3", "1"), parseDigestSummary("3 turns, 1 tool"))
        assertEquals(
            DigestSummary.Entries(
                listOf(DigestSummary.Entry("bash_tool", "3"), DigestSummary.Entry("text", null)),
                more = "2",
            ),
            parseDigestSummary("bash_tool ×3, text +2 more"),
        )
        assertEquals(
            DigestSummary.Entries(listOf(DigestSummary.Entry("web_search", null)), more = null),
            parseDigestSummary("web_search"),
        )
        assertEquals(DigestSummary.Entries(emptyList(), more = "2"), parseDigestSummary(" +2 more"))
    }

    private fun tool(name: String, output: String? = "ok", ms: Long? = null, intent: String? = null) = MessageContentPart(
        type = ContentType.TOOL_CALL,
        toolCall = AgentToolCall(
            name = name,
            args = intent?.let { JsonObject(mapOf("intent" to JsonPrimitive(it))) },
            output = output,
            runStepDurationMs = ms,
        ),
    )

    private fun text(value: String) = MessageContentPart(type = ContentType.TEXT, text = value)

    private fun think() = MessageContentPart(type = ContentType.THINK, think = "hmm")

    @Test
    fun a_foreground_call_with_no_parts_has_no_digest() {
        assertNull(subagentCallDigest(emptyList(), settled = false))
    }

    @Test
    fun text_or_reasoning_after_a_call_starts_the_next_turn() {
        val digest = subagentCallDigest(
            listOf(text("Looking"), tool("web_search", ms = 1200), tool("web_search"), think(), tool("fetch", output = null)),
            settled = false,
        )!!
        assertEquals(2L, digest.turns)
        assertEquals(3L, digest.tools)
        // Turn 1 reads as one line; the open turn lists its call, still running.
        assertEquals(listOf("1", "2.1"), digest.nodes.map { it.path })
        assertEquals("text, web_search ×2", digest.nodes[0].summary)
        assertEquals(1200L, digest.nodes[0].ms)
        assertEquals(SubagentDigestStatus.RUNNING, digest.nodes[1].status)
    }

    @Test
    fun the_reply_being_written_is_the_last_running_line() {
        val digest = subagentCallDigest(listOf(tool("bash"), text("Done: here is")), settled = false)!!
        val reply = digest.nodes.last()
        assertEquals(SubagentDigestKind.TEXT, reply.kind)
        assertEquals(SubagentDigestStatus.RUNNING, reply.status)
        val settled = subagentCallDigest(listOf(tool("bash"), text("Done: here is")), settled = true)!!
        assertEquals(SubagentDigestStatus.OK, settled.nodes.last().status)
    }

    @Test
    fun older_turns_fold_into_one_range_and_a_long_open_turn_into_calls() {
        val parts = buildList {
            repeat(4) { add(tool("search")); add(text("next")) }
            repeat(7) { add(tool("read", intent = "Read file $it")) }
        }
        val digest = subagentCallDigest(parts, settled = true)!!
        assertEquals(5L, digest.turns)
        assertEquals(listOf("1-2", "3", "4", "5.1-3", "5.4", "5.5", "5.6", "5.7", "5.8"), digest.nodes.map { it.path })
        assertEquals(SubagentDigestKind.RANGE, digest.nodes[0].kind)
        assertEquals("Read file 6", digest.nodes.last().label)
    }

    @Test
    fun a_saved_call_without_a_run_step_duration_shows_its_execution_time() {
        val saved = MessageContentPart(
            type = ContentType.TOOL_CALL,
            toolCall = AgentToolCall(name = "bash", output = "ok", toolExecutionDurationMs = 28),
        )
        val digest = subagentCallDigest(listOf(saved, text("Done")), settled = true)!!
        assertEquals(28L, digest.nodes.first().ms)
    }

    @Test
    fun a_failed_call_is_counted_and_marked() {
        val failed = MessageContentPart(
            type = ContentType.TOOL_CALL,
            toolCall = AgentToolCall(name = "bash", output = "x", runStepStatus = RunStepStatus.FAILED),
        )
        val digest = subagentCallDigest(listOf(failed), settled = true)!!
        assertEquals(1L, digest.errors)
        assertEquals(SubagentDigestStatus.ERROR, digest.nodes.single().status)
    }

    @Test
    fun a_tally_names_three_entries_then_counts_the_rest() {
        assertEquals("a ×2, b, c +3 more", digestTallyOf(listOf("a", "b", "a", "c", "d", "e", "e")))
        assertNull(digestTallyOf(emptyList()))
    }
}
