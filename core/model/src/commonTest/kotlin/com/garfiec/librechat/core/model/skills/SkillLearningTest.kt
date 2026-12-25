package com.garfiec.librechat.core.model.skills

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The skill learning helpers, as upstream `skillEditTitle`, `skillChangeTitle` and the skill page's `diff` work. */
class SkillLearningTest {

    @Test
    fun aTitleIsFlattenedAndAGenericOneDropped() {
        assertEquals("Fix the steps", skillEditTitle("  Fix\nthe\u202Esteps "))
        assertNull(skillEditTitle("Suggested edit."))
        assertNull(skillEditTitle("   "))
        val long = skillEditTitle("a".repeat(100))!!
        assertEquals(SKILL_EDIT_TITLE_MAX_LENGTH, long.length)
        assertEquals('\u2026', long.last())
    }

    @Test
    fun anUntitledChangeIsNamedByItsFirstChangedLine() {
        assertEquals("Second", skillChangeTitle("# Title\nFirst", "# Title\n## Second"))
    }

    @Test
    fun aDiffKeepsThreeLinesOfContextAroundTheChangedSpan() {
        val before = (1..10).joinToString("\n") { "line $it" }
        val after = before.replace("line 5", "line five")
        val diff = skillDiff(before, after)
        assertEquals(1, diff.additions)
        assertEquals(1, diff.deletions)
        assertEquals(
            listOf("line 2", "line 3", "line 4", "line 5", "line five", "line 6", "line 7", "line 8"),
            diff.lines.map { it.text },
        )
    }

    @Test
    fun theComparedTextListsSettingsInAStableOrder() {
        val content = SkillContent(
            name = "pdf",
            description = "PDFs",
            body = "Body",
            frontmatter = buildJsonObject {
                put("name", JsonPrimitive("ignored"))
                put("user-invocable", JsonPrimitive(true))
                put("allowed-tools", JsonPrimitive("Read"))
            },
        )
        assertEquals(
            "name: pdf\ndescription: PDFs\nalways-apply: false\nallowed-tools: \"Read\"\nuser-invocable: true\n\nBody",
            content.diffText(),
        )
    }
}
