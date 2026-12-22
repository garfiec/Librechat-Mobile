package com.garfiec.librechat.core.model.skills

import com.garfiec.librechat.core.model.Skill
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * How edits an agent makes to a skill are handled (0.8.10-rc1), least to most autonomous, so an
 * index comparison ranks two modes. MIRRORED from upstream `skillLearningModes`
 * (`packages/data-provider/src/types/skills.ts`).
 */
object SkillLearningModes {
    const val OFF = "off"
    const val REVIEW = "review"
    const val AUTOMATIC = "automatic"
    val all: List<String> = listOf(OFF, REVIEW, AUTOMATIC)
}

/** The 409 `code`s a restore or an approval answers with. */
object SkillLearningCodes {
    const val NAME_CONFLICT = "SKILL_NAME_CONFLICT"
    const val SUGGESTION_STALE = "SKILL_SUGGESTION_STALE"
}

/** What a revision keeps, or a suggestion would write: everything a restore puts back. */
@Serializable
data class SkillContent(
    val name: String = "",
    val description: String = "",
    val body: String = "",
    val frontmatter: JsonObject? = null,
    val alwaysApply: Boolean? = null,
)

/** One recorded edit to a skill (upstream `TSkillRevisionSummary`), newest first in a listing. */
@Serializable
data class SkillRevisionSummary(
    @SerialName("_id") val id: String,
    val fromVersion: Int = 0,
    val toVersion: Int = 0,
    /** `agent` or `restore`. */
    val actor: String = "",
    val mode: String? = null,
    val conversationId: String? = null,
    /** Model-written: plain text only. */
    val title: String? = null,
    /** Why an automatic edit was held for review first; see upstream `skillLearningHoldReasons`. */
    val held: String? = null,
    val createdAt: String = "",
)

@Serializable
data class SkillRevisionsResponse(val revisions: List<SkillRevisionSummary> = emptyList())

@Serializable
data class SkillRevision(val preImage: SkillContent)

/** An edit an agent proposed in automatic mode that waits for the author. */
@Serializable
data class SkillSuggestion(
    @SerialName("_id") val id: String,
    val fromVersion: Int = 0,
    val conversationId: String? = null,
    val title: String? = null,
    val held: String? = null,
    val createdAt: String = "",
)

@Serializable
data class SkillSuggestionsResponse(val suggestions: List<SkillSuggestion> = emptyList())

@Serializable
data class SkillSuggestionRecord(val proposed: SkillContent)

@Serializable
data class RestoreSkillRevisionRequest(val expectedVersion: Int)

/** The skill as a revision compares it. */
fun Skill.content(): SkillContent = SkillContent(name, description, body, frontmatter, alwaysApply)

/** The longest title a revision keeps. */
const val SKILL_EDIT_TITLE_MAX_LENGTH: Int = 80

private val unsafeTitleChars = Regex("[\\p{Cc}\\p{Cf}\\u2028\\u2029]+")
private val whitespaceRun = Regex("\\s+")
private val genericTitle = Regex("^suggested edit[.!]?$", RegexOption.IGNORE_CASE)

/**
 * The agent's short name for a skill edit. Model-written, so untrusted: control and format
 * characters (bidi overrides among them) become spaces, whitespace collapses, a generic
 * "Suggested edit" is dropped and a long one is cut with an ellipsis. MIRRORED from upstream
 * `skillEditTitle`.
 */
fun skillEditTitle(raw: String?): String? {
    if (raw == null) return null
    val flat = raw.replace(unsafeTitleChars, " ").replace(whitespaceRun, " ").trim()
    if (genericTitle.matches(flat)) return null
    if (flat.length <= SKILL_EDIT_TITLE_MAX_LENGTH) return flat.ifEmpty { null }
    var end = SKILL_EDIT_TITLE_MAX_LENGTH - 1
    if (flat[end - 1].isHighSurrogate()) end -= 1
    return flat.substring(0, end).trimEnd() + "…"
}

/** The title of an edit recorded without one: its first changed line. MIRRORED from upstream `skillChangeTitle`. */
fun skillChangeTitle(before: String, after: String): String? {
    val previous = before.split('\n')
    val next = after.split('\n')
    var start = 0
    while (start < previous.size && start < next.size && previous[start] == next[start]) start++
    var end = previous.size
    var stop = next.size
    while (end > start && stop > start && previous[end - 1] == next[stop - 1]) {
        end--
        stop--
    }
    for ((lines, limit) in listOf(next to stop, previous to end)) {
        for (i in start until limit) {
            val title = skillEditTitle(lines[i].replace(headingMark, ""))
            if (title != null && title != "---") return title
        }
    }
    return null
}

private val headingMark = Regex("^\\s*#+\\s+")

/** One line of a change: unchanged context, removed or added. */
data class SkillDiffLine(val kind: Kind, val text: String) {
    enum class Kind { CONTEXT, REMOVED, ADDED }
}

data class SkillDiff(val lines: List<SkillDiffLine>, val additions: Int, val deletions: Int) {
    val isEmpty: Boolean get() = additions + deletions == 0
}

/**
 * What a restore would change, as one text per side: name, description, settings as `key: value`
 * lines in a stable order, then the instructions. MIRRORED from upstream `text` in
 * `client/src/components/Skills/page/diff.ts`.
 */
fun SkillContent.diffText(): String {
    val settings = frontmatter.orEmpty()
        .filterKeys { it != "name" && it != "description" }
        .entries
        .sortedBy { it.key }
        .map { (key, value) -> "$key: $value" }
    return (
        listOf("name: $name", "description: $description", "always-apply: ${alwaysApply ?: false}") +
            settings + listOf("", body)
        ).joinToString("\n")
}

private const val DIFF_CONTEXT = 3

/**
 * How [before] became [after]: what lies between the lines both begin with and the lines both end
 * with counts as changed, with three lines of context each side. MIRRORED from upstream `diff`.
 */
fun skillDiff(before: String, after: String): SkillDiff {
    val from = before.split('\n')
    val to = after.split('\n')
    var head = 0
    while (head < from.size && head < to.size && from[head] == to[head]) head++
    var tail = 0
    while (tail < from.size - head && tail < to.size - head && from[from.size - 1 - tail] == to[to.size - 1 - tail]) tail++
    val removed = from.subList(head, from.size - tail)
    val added = to.subList(head, to.size - tail)
    val end = from.size - tail
    val lines = from.subList(maxOf(0, head - DIFF_CONTEXT), head).map { SkillDiffLine(SkillDiffLine.Kind.CONTEXT, it) } +
        removed.map { SkillDiffLine(SkillDiffLine.Kind.REMOVED, it) } +
        added.map { SkillDiffLine(SkillDiffLine.Kind.ADDED, it) } +
        from.subList(end, minOf(from.size, end + DIFF_CONTEXT)).map { SkillDiffLine(SkillDiffLine.Kind.CONTEXT, it) }
    return SkillDiff(lines, additions = added.size, deletions = removed.size)
}
