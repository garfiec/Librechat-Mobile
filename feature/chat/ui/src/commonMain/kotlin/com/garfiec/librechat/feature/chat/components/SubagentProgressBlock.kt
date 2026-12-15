package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.background.SubagentDigest
import com.garfiec.librechat.core.model.background.SubagentDigestKind
import com.garfiec.librechat.core.model.background.SubagentDigestNode
import com.garfiec.librechat.core.model.background.SubagentDigestStatus
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** A digest node with the children its path places under it. */
internal data class DigestTreeNode(val node: SubagentDigestNode, val children: List<DigestTreeNode>)

/** `3.2` belongs to `3`, `3.1-20` to `3`, and `1-14` to the run itself (upstream `parentPath`). */
internal fun digestParentPath(path: String): String {
    val base = path.substringBefore('-')
    val dot = base.lastIndexOf('.')
    return if (dot < 0) "" else base.substring(0, dot)
}

/** Rebuilds the tree the digest flattened into path-addressed nodes (upstream `buildDigestTree`). */
internal fun buildDigestTree(nodes: List<SubagentDigestNode>): List<DigestTreeNode> {
    class Builder(val node: SubagentDigestNode) {
        val children = mutableListOf<Builder>()
        fun build(): DigestTreeNode = DigestTreeNode(node, children.map { it.build() })
    }
    val roots = mutableListOf<Builder>()
    val byPath = mutableMapOf<String, Builder>()
    nodes.forEach { node ->
        val entry = Builder(node)
        byPath[node.path] = entry
        val parent = byPath[digestParentPath(node.path)]
        (parent?.children ?: roots).add(entry)
    }
    return roots.map { it.build() }
}

/** One line of the timeline: a folded range, a folded step, or a single call (upstream `Row`). */
internal data class DigestRow(val node: SubagentDigestNode, val nested: List<DigestRow>? = null)

/**
 * Upstream `toRows`: a turn with children reads as its calls, so the newest work is never hidden
 * behind a fold; any other node with children carries them nested beneath it.
 */
internal fun digestRows(entries: List<DigestTreeNode>): List<DigestRow> = entries.flatMap { entry ->
    when {
        entry.node.kind == SubagentDigestKind.TURN && entry.children.isNotEmpty() -> digestRows(entry.children)
        entry.children.isNotEmpty() -> listOf(DigestRow(entry.node, digestRows(entry.children)))
        else -> listOf(DigestRow(entry.node))
    }
}

/** The last segment of a range's path ("12.1-5" → "1–5"), for a folded line's heading. */
internal fun digestRangeText(path: String): String = path.substringAfterLast('.').replace('-', '–')

/** How many entries a tally counts, its "+N more" included. */
internal fun digestTallyTotal(summary: DigestSummary.Entries): Int =
    summary.entries.sumOf { it.count?.toIntOrNull() ?: 1 } + (summary.more?.toIntOrNull() ?: 0)

/**
 * The server's model-facing English tally of folded children ("bash_tool ×3, text +2 more",
 * "1 turn, 2 tools"), taken apart so every fragment but a tool name can be localized (upstream
 * `localizeDigestSummary`). MIRRORED grammar, registered in `scripts/mirrors.json`.
 */
internal sealed interface DigestSummary {
    data class Nested(val turns: String, val tools: String) : DigestSummary

    /** [name] `text` is a reply; [count] is null for a single one. */
    data class Entry(val name: String, val count: String?)

    data class Entries(val entries: List<Entry>, val more: String?) : DigestSummary
}

internal fun parseDigestSummary(summary: String): DigestSummary {
    NESTED_SUMMARY.matchEntire(summary)?.let { return DigestSummary.Nested(it.groupValues[1], it.groupValues[2]) }
    val more = MORE_SUFFIX.find(summary)
    val body = if (more == null) summary else summary.substring(0, more.range.first)
    val entries = body.split(", ").filter { it.isNotEmpty() }.map { entry ->
        val counted = COUNTED_ENTRY.matchEntire(entry)
        if (counted == null) {
            DigestSummary.Entry(entry, null)
        } else {
            DigestSummary.Entry(counted.groupValues[1], counted.groupValues[2])
        }
    }
    return DigestSummary.Entries(entries, more?.groupValues?.get(1))
}

// `[0-9]`, not `\d`: ICU widens `\d` to every Unicode digit, JavaScript's is ASCII.
private val NESTED_SUMMARY = Regex("""([0-9]+) turns?, ([0-9]+) tools?""")
private val COUNTED_ENTRY = Regex("""(.+) ×([0-9]+)""")
private val MORE_SUFFIX = Regex(""" \+([0-9]+) more\z""")

/**
 * A subagent's progress as a timeline (upstream `SubagentProgress.tsx`), under its task in a
 * `check_background_task` card, or on a foreground call's card from [subagentCallDigest]: older
 * steps fold into ranges with tool tallies, each recent step reads as the child's own one-line
 * intent, and every line carries its duration. [settled] marks the task ended, so its last settled
 * step reads as the finish. The full transcript stays in the thread viewer.
 *
 * A Column of rows, not a nested lazy list: it sits inside the message list's lazy item and is
 * bounded by the server at 200 nodes.
 */
@Composable
internal fun SubagentProgressBlock(
    digest: SubagentDigest,
    settled: Boolean,
    modifier: Modifier = Modifier,
    /** Draw each line's duration as a bar too, scaled to the longest line. */
    durationBars: Boolean = false,
) {
    val rows = remember(digest.nodes) { digestRows(buildDigestTree(digest.nodes)) }
    val barScaleMs = remember(digest.nodes, durationBars) {
        if (durationBars) digest.nodes.mapNotNull { it.ms }.maxOrNull()?.takeIf { it > 0 } else null
    }
    val thinking = digest.thinking && !settled
    Column(modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                    append(pluralStringResource(Res.plurals.subagent_progress_tool_calls, digest.tools.toPluralCount(), digest.tools))
                }
                append(' ')
                append(pluralStringResource(Res.plurals.subagent_progress_steps, digest.turns.toPluralCount(), digest.turns))
                if (digest.errors > 0) {
                    append(" · ")
                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.error)) {
                        append(pluralStringResource(Res.plurals.subagent_progress_failed, digest.errors.toPluralCount(), digest.errors))
                    }
                }
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        DigestTimeline(rows, settled = settled, thinking = thinking, barScaleMs = barScaleMs)
        if (digest.truncated) {
            Text(
                stringResource(Res.string.subagent_progress_truncated),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

private fun Long.toPluralCount(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

@Composable
private fun DigestTimeline(rows: List<DigestRow>, settled: Boolean, thinking: Boolean, barScaleMs: Long? = null) {
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, row ->
            DigestTimelineRow(
                row = row,
                first = index == 0,
                last = index == rows.lastIndex && !thinking,
                settled = settled,
                barScaleMs = barScaleMs,
            )
        }
        if (thinking) {
            TimelineLine(
                first = rows.isEmpty(),
                last = true,
                hasNested = false,
                marker = { Marker(SubagentDigestStatus.RUNNING, range = false, finish = false) },
            ) {
                Text(
                    stringResource(Res.string.subagent_progress_thinking),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// A line, its evicted note and its nested calls stack in the caller's Column.
@Suppress("MultipleEmitters")
@Composable
private fun DigestTimelineRow(row: DigestRow, first: Boolean, last: Boolean, settled: Boolean, barScaleMs: Long?) {
    val node = row.node
    val running = node.status == SubagentDigestStatus.RUNNING
    val summary = remember(node.summary) { node.summary?.let(::parseDigestSummary) }
    val localeTag = LocalDateTimeFormat.current.localeTag
    val reply = stringResource(Res.string.subagent_progress_reply)
    val label: String
    var more = 0
    var trailing: String? = null
    when (node.kind) {
        SubagentDigestKind.RANGE -> {
            val heading = stringResource(
                if ('.' in node.path) Res.string.subagent_progress_calls_range else Res.string.subagent_progress_steps_range,
                digestRangeText(node.path),
            )
            label = heading
            trailing = node.summary?.let { localizedDigestSummary(it) }
        }
        SubagentDigestKind.TURN -> {
            val entries = summary as? DigestSummary.Entries
            if (node.label != null) {
                label = node.label.orEmpty()
                more = entries?.let { (digestTallyTotal(it) - 1).coerceAtLeast(0) } ?: 0
            } else {
                label = node.summary?.let { localizedDigestSummary(it) }.orEmpty()
            }
            if (summary is DigestSummary.Nested && node.label != null) trailing = localizedDigestSummary(node.summary.orEmpty())
        }
        SubagentDigestKind.TEXT -> {
            label = stringResource(
                if (running) Res.string.subagent_progress_writing_reply else Res.string.subagent_progress_wrote_reply,
            )
            trailing = node.chars?.let { stringResource(Res.string.subagent_progress_chars, it.toString()) }
        }
        SubagentDigestKind.TOOL -> {
            label = node.label ?: node.name.orEmpty().ifEmpty { reply }
            if (summary is DigestSummary.Nested) trailing = localizedDigestSummary(node.summary.orEmpty())
        }
    }
    val failed = node.kind != SubagentDigestKind.RANGE && node.status == SubagentDigestStatus.ERROR
    TimelineLine(
        first = first,
        last = last,
        hasNested = !row.nested.isNullOrEmpty(),
        marker = { Marker(node.status, range = node.kind == SubagentDigestKind.RANGE, finish = last && settled) },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = if (node.kind == SubagentDigestKind.RANGE) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        val extras = listOfNotNull(
            stringResource(Res.string.subagent_progress_more, more.toString()).takeIf { more > 0 },
            trailing,
        )
        if (extras.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Text(
                extras.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (failed) {
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(Res.string.wakeup_status_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.weight(1f))
        val ms = node.ms
        if (barScaleMs != null && ms != null) DurationBar(ms, barScaleMs, running)
        node.ms?.let {
            Text(
                formatTraceDuration(it, localeTag),
                style = MaterialTheme.typography.labelSmall,
                color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
    if (node.evicted) {
        Text(
            stringResource(Res.string.subagent_progress_evicted),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = RAIL_WIDTH + 8.dp),
        )
    }
    row.nested?.takeIf { it.isNotEmpty() }?.let { nested ->
        val railColor = MaterialTheme.colorScheme.outlineVariant
        Column(Modifier.padding(start = 4.dp).nestedRail(railColor).padding(start = 12.dp)) {
            DigestTimeline(nested, settled = settled, thinking = false, barScaleMs = barScaleMs)
        }
    }
}

/** A line's share of the longest line's time, at most [DURATION_BAR_WIDTH] wide. */
@Composable
private fun DurationBar(ms: Long, scaleMs: Long, running: Boolean) {
    val fraction = (ms.toFloat() / scaleMs).coerceIn(0f, 1f)
    Box(
        Modifier
            .padding(start = 8.dp)
            .width(DURATION_BAR_WIDTH * fraction)
            .widthIn(min = 2.dp)
            .height(4.dp)
            .background(
                if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                RoundedCornerShape(50),
            ),
    )
}

/** One timeline line: the rail and [marker], then [content] in a row of at least 32dp. */
@Composable
private fun TimelineLine(
    first: Boolean,
    last: Boolean,
    hasNested: Boolean,
    marker: @Composable () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val railColor = MaterialTheme.colorScheme.outlineVariant
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(RAIL_WIDTH)
                .fillMaxHeight()
                .drawBehind {
                    val x = size.width / 2
                    val top = if (first) size.height / 2 else 0f
                    val bottom = if (last && !hasNested) size.height / 2 else size.height
                    if (bottom > top) drawLine(railColor, Offset(x, top), Offset(x, bottom), strokeWidth = 1.dp.toPx())
                },
            contentAlignment = Alignment.Center,
        ) { marker() }
        Spacer(Modifier.width(8.dp))
        content()
    }
}

private fun Modifier.nestedRail(color: Color): Modifier = drawBehind {
    drawLine(color, Offset(0f, 0f), Offset(0f, size.height), strokeWidth = 1.dp.toPx())
}

/** Hollow for a settled step, filled where something happened; a range is a taller pill. */
@Composable
private fun Marker(status: SubagentDigestStatus?, range: Boolean, finish: Boolean) {
    val fill = when {
        status == SubagentDigestStatus.RUNNING -> MaterialTheme.colorScheme.primary
        status == SubagentDigestStatus.ERROR -> MaterialTheme.colorScheme.error
        status == SubagentDigestStatus.CANCELLED -> statusColors().warning
        finish && status == SubagentDigestStatus.OK -> statusColors().success
        else -> null
    }
    val label = status?.let {
        stringResource(
            when (it) {
                SubagentDigestStatus.RUNNING -> Res.string.background_task_status_running
                SubagentDigestStatus.OK -> Res.string.wakeup_status_completed
                SubagentDigestStatus.ERROR -> Res.string.wakeup_status_failed
                SubagentDigestStatus.CANCELLED -> Res.string.wakeup_status_cancelled
            },
        )
    }
    val shape = RoundedCornerShape(50)
    val outline = MaterialTheme.colorScheme.outline
    Box(
        Modifier
            .size(width = 6.dp, height = if (range) 14.dp else 6.dp)
            .background(fill ?: MaterialTheme.colorScheme.surfaceContainerHigh, shape)
            .border(1.dp, fill ?: outline, shape)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
    )
}

private val RAIL_WIDTH = 12.dp
private val DURATION_BAR_WIDTH = 48.dp

@Composable
private fun localizedDigestSummary(summary: String): String =
    when (val parsed = remember(summary) { parseDigestSummary(summary) }) {
        is DigestSummary.Nested -> stringResource(Res.string.subagent_progress_nested, parsed.turns, parsed.tools)
        is DigestSummary.Entries -> {
            val reply = stringResource(Res.string.subagent_progress_reply)
            val parts = parsed.entries.map { entry ->
                val label = if (entry.name == "text") reply else entry.name
                if (entry.count == null) label else "$label ×${entry.count}"
            }
            val more = parsed.more?.let { stringResource(Res.string.subagent_progress_more, it) }
            (parts + listOfNotNull(more)).joinToString(", ")
        }
    }
