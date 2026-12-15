package com.garfiec.librechat.feature.chat.components

import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.background.SubagentDigest
import com.garfiec.librechat.core.model.background.SubagentDigestKind
import com.garfiec.librechat.core.model.background.SubagentDigestNode
import com.garfiec.librechat.core.model.background.SubagentDigestStatus
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart

/** One line of a child's turn before it is placed: a tool call or its reply. */
private data class TurnChild(
    val kind: SubagentDigestKind,
    val status: SubagentDigestStatus,
    val name: String?,
    val label: String?,
    val ms: Long?,
    val chars: Long?,
)

/**
 * A foreground subagent call's progress as the digest a background task reports, built from the
 * child's own parts (live or saved) so its card draws the same timeline. A turn is the child's
 * reply text and the calls it made with it: text or reasoning after a call starts the next one.
 * Shaped like the server's digest: the open (last) turn lists its newest [OPEN_TURN_WINDOW] lines,
 * the [FOLDED_TURNS] turns before it read as one line each, and older turns fold into one range.
 * [settled] means the child has finished, so nothing in it is still running. Null with no parts.
 */
internal fun subagentCallDigest(parts: List<MessageContentPart>, settled: Boolean): SubagentDigest? {
    val turns = childTurns(parts, settled)
    if (turns.isEmpty()) return null
    val nodes = buildList {
        val lastIndex = turns.lastIndex
        val firstFolded = (lastIndex - FOLDED_TURNS).coerceAtLeast(0)
        if (firstFolded > 0) add(rangeNode("1-$firstFolded", turns.subList(0, firstFolded).flatten()))
        for (index in firstFolded until lastIndex) add(turnLine(index + 1, turns[index]))
        addAll(openTurn(lastIndex + 1, turns[lastIndex]))
    }
    val tools = turns.sumOf { turn -> turn.count { it.kind == SubagentDigestKind.TOOL } }
    val errors = turns.sumOf { turn -> turn.count { it.status == SubagentDigestStatus.ERROR } }
    val lastPart = parts.lastOrNull { it.type in DRAWN_TYPES }
    return SubagentDigest(
        turns = turns.size.toLong(),
        tools = tools.toLong(),
        errors = errors.toLong(),
        nodes = nodes,
        thinking = !settled && lastPart?.type == ContentType.THINK,
    )
}

private fun childTurns(parts: List<MessageContentPart>, settled: Boolean): List<List<TurnChild>> {
    val drawn = parts.filter { it.type in DRAWN_TYPES }
    val turns = mutableListOf<List<TurnChild>>()
    var current = mutableListOf<TurnChild>()
    var called = false
    drawn.forEachIndexed { index, part ->
        val live = !settled && index == drawn.lastIndex
        if (part.type != ContentType.TOOL_CALL && called) {
            turns += current
            current = mutableListOf()
            called = false
        }
        when (part.type) {
            ContentType.TOOL_CALL -> part.toolCall?.let { call ->
                current += toolChild(call, settled)
                called = true
            }
            ContentType.TEXT, ContentType.TEXT_DELTA -> part.text?.takeIf { it.isNotBlank() }?.let { text ->
                val status = if (live) SubagentDigestStatus.RUNNING else SubagentDigestStatus.OK
                current += TurnChild(SubagentDigestKind.TEXT, status, null, null, null, text.length.toLong())
            }
            else -> Unit
        }
    }
    if (current.isNotEmpty()) turns += current
    return turns
}

private fun toolChild(call: AgentToolCall, settled: Boolean): TurnChild {
    val output = call.output ?: call.function?.output
    val verdict = toolCallVerdict(call.effectiveRunStepStatus, isComplete = settled || output != null)
    val status = when {
        verdict == ToolCallVerdict.CANCELLED -> SubagentDigestStatus.CANCELLED
        verdict == ToolCallVerdict.FAILED || isToolErrorOutput(output) -> SubagentDigestStatus.ERROR
        verdict == ToolCallVerdict.RUNNING -> SubagentDigestStatus.RUNNING
        else -> SubagentDigestStatus.OK
    }
    val name = call.name ?: call.function?.name
    val label = parseToolIntent(call.args) ?: parseToolIntent(call.function?.arguments)
    return TurnChild(SubagentDigestKind.TOOL, status, name, label, call.elapsedMs, null)
}

/** The run step's lifetime, else the tool's own time: a saved child call carries only the latter. */
internal val AgentToolCall.elapsedMs: Long?
    get() = runStepDurationMs ?: toolExecutionDurationMs

/** The open turn's lines, its older ones folded into a "Calls 1–k" range past [OPEN_TURN_WINDOW]. */
private fun openTurn(number: Int, children: List<TurnChild>): List<SubagentDigestNode> {
    val folded = (children.size - OPEN_TURN_WINDOW).coerceAtLeast(0)
    return buildList {
        if (folded > 0) add(rangeNode("$number.1-$folded", children.subList(0, folded)))
        children.drop(folded).forEachIndexed { offset, child ->
            add(
                SubagentDigestNode(
                    path = "$number.${folded + offset + 1}",
                    kind = child.kind,
                    status = child.status,
                    name = child.name,
                    label = child.label,
                    ms = child.ms,
                    chars = child.chars,
                ),
            )
        }
    }
}

/** A finished turn as one line: its first call's intent, with the tally of what it did. */
private fun turnLine(number: Int, children: List<TurnChild>): SubagentDigestNode = SubagentDigestNode(
    path = number.toString(),
    kind = SubagentDigestKind.TURN,
    status = aggregateStatus(children),
    label = children.firstNotNullOfOrNull { it.label },
    ms = totalMs(children),
    summary = digestTally(children),
    errors = children.count { it.status == SubagentDigestStatus.ERROR }.takeIf { it > 0 },
)

private fun rangeNode(path: String, children: List<TurnChild>): SubagentDigestNode = SubagentDigestNode(
    path = path,
    kind = SubagentDigestKind.RANGE,
    status = aggregateStatus(children),
    ms = totalMs(children),
    summary = digestTally(children),
    errors = children.count { it.status == SubagentDigestStatus.ERROR }.takeIf { it > 0 },
)

private fun aggregateStatus(children: List<TurnChild>): SubagentDigestStatus = when {
    children.any { it.status == SubagentDigestStatus.RUNNING } -> SubagentDigestStatus.RUNNING
    children.any { it.status == SubagentDigestStatus.ERROR } -> SubagentDigestStatus.ERROR
    children.any { it.status == SubagentDigestStatus.CANCELLED } -> SubagentDigestStatus.CANCELLED
    else -> SubagentDigestStatus.OK
}

/** The sum of the durations known, or null when none is. */
private fun totalMs(children: List<TurnChild>): Long? =
    children.mapNotNull { it.ms }.takeIf { it.isNotEmpty() }?.sum()

/**
 * What a folded line did, in the server's tally grammar so [parseDigestSummary] localizes it:
 * `name ×n` per tool (`text` for a reply), first seen first, at most [TALLY_ENTRIES] then ` +n more`.
 */
internal fun digestTallyOf(names: List<String>): String? {
    if (names.isEmpty()) return null
    val counts = names.groupingBy { it }.eachCount()
    val entries = counts.entries.toList()
    val shown = entries.take(TALLY_ENTRIES).joinToString(", ") { (name, count) -> if (count > 1) "$name ×$count" else name }
    val more = entries.drop(TALLY_ENTRIES).sumOf { it.value }
    return if (more > 0) "$shown +$more more" else shown
}

private fun digestTally(children: List<TurnChild>): String? =
    digestTallyOf(children.map { if (it.kind == SubagentDigestKind.TEXT) "text" else it.name ?: "tool" })

private val DRAWN_TYPES = setOf(ContentType.TOOL_CALL, ContentType.TEXT, ContentType.TEXT_DELTA, ContentType.THINK)

private const val OPEN_TURN_WINDOW = 5
private const val FOLDED_TURNS = 2
private const val TALLY_ENTRIES = 3
