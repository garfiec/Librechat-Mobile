package com.garfiec.librechat.feature.chat.components

import com.garfiec.librechat.core.model.background.SubagentDigestKind
import com.garfiec.librechat.core.model.background.SubagentDigestNode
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
}
