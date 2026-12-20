package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.wakeup.WakeupDisplay
import com.garfiec.librechat.core.model.wakeup.WakeupKind
import com.garfiec.librechat.core.model.wakeup.WakeupMessage
import com.garfiec.librechat.core.model.wakeup.WakeupTask
import com.garfiec.librechat.core.model.wakeup.WakeupTaskStatus
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.util.MessageNode
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * The wake-up this message is, when it should render as a system event rather than a user bubble.
 *
 * Only a user-authored message can be one (the server saves wake-ups as user turns), never one the
 * server marks `isUserSubmitted` (a user who typed a wake-up's header is still the author, upstream
 * `parseWakeupMessage`; older wake-ups omit the flag and keep the header check), and never while it
 * is being edited: the row's footer offers Edit, and upstream's `MessageRender` drops the
 * system treatment under edit too, so the ordinary bubble's edit field shows the text the user is
 * actually changing. Callers must pass the same `isEditing` to the list's `contentType` as to the
 * body, or a slot composed for one layout is reused for the other.
 */
internal fun systemEventFor(message: Message, isEditing: Boolean): WakeupDisplay? =
    if (!message.isCreatedByUser || message.isUserSubmitted == true || isEditing) {
        null
    } else {
        WakeupMessage.parse(message)
    }

/**
 * [systemEventFor] for every node of a list, parsed once per list instead of on every measure
 * pass — a LazyColumn evaluates `contentType` for each visible item whenever it lays out. Read it
 * through [wakeupOf] for both `contentType` and the body, so the edit exception is applied at one
 * place.
 */
internal fun wakeupsByMessageId(nodes: List<MessageNode>): Map<String, WakeupDisplay> = buildMap {
    for (node in nodes) {
        systemEventFor(node.message, isEditing = false)?.let { put(node.message.messageId, it) }
    }
}

/** A node's wake-up from [wakeupsByMessageId], or null while it is being edited. */
internal fun Map<String, WakeupDisplay>.wakeupOf(node: MessageNode, isEditing: Boolean): WakeupDisplay? =
    if (isEditing) null else this[node.message.messageId]

/**
 * A host-authored wake-up turn — a detached subagent or background tool task settling and
 * resuming the run — as a system event: a "System" label, an outlined header naming what settled,
 * and the durable results behind a toggle. The web renders the same turn right-aligned and
 * outlined under the same label (upstream `Wakeup.tsx` / `SystemEvent.tsx`).
 *
 * A subagent's thread is shown by id only. The web can open it in a side panel; this app has no
 * subagent-thread surface, so it is a label, not a link.
 *
 * The footer keeps what the row would have had as a user bubble — the sibling switcher and the
 * user-turn actions — as upstream's footer does (`MessageRender`'s `SiblingSwitch` + `HoverButtons`).
 * A branch that forks at a wake-up must stay reachable from it. The footer is always shown rather
 * than tap-revealed: a tap on this row toggles the results.
 *
 * [fontSizeMultiplier] and [useKatex] are the user's chat settings, required so a call site cannot
 * render results at the defaults the bubble beside them overrides.
 */
@Composable
fun SystemEventRow(
    display: WakeupDisplay,
    messageId: String,
    fontSizeMultiplier: Float,
    useKatex: Boolean,
    modifier: Modifier = Modifier,
    siblingIndex: Int = 0,
    siblingCount: Int = 1,
    onSiblingNavigation: ((Int) -> Unit)? = null,
    onCopy: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onReadAloud: (() -> Unit)? = null,
    isReading: Boolean = false,
    onFork: (() -> Unit)? = null,
) {
    val anyFailed = display.tasks.any { it.status == WakeupTaskStatus.ERROR }
    SystemEventFrame(
        messageId = messageId,
        icon = if (display.kind == WakeupKind.SUBAGENT) Icons.Default.Groups else Icons.Default.Build,
        label = wakeupHeaderLabel(display),
        detail = wakeupNameSummary(display),
        failed = anyFailed,
        modifier = modifier,
        footer = SystemEventFooter(siblingIndex, siblingCount, onSiblingNavigation, onCopy, onEdit, onReadAloud, isReading, onFork),
    ) {
        Text(
            stringResource(Res.string.wakeup_explainer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        display.tasks.forEach { task ->
            WakeupTaskCard(task = task, kind = display.kind, fontSizeMultiplier = fontSizeMultiplier, useKatex = useKatex)
        }
    }
}

/** What a system row keeps of the user bubble it replaces: the sibling switcher and the user-turn actions. */
internal class SystemEventFooter(
    val siblingIndex: Int = 0,
    val siblingCount: Int = 1,
    val onSiblingNavigation: ((Int) -> Unit)? = null,
    val onCopy: (() -> Unit)? = null,
    val onEdit: (() -> Unit)? = null,
    val onReadAloud: (() -> Unit)? = null,
    val isReading: Boolean = false,
    val onFork: (() -> Unit)? = null,
)

/**
 * A user turn the host wrote, drawn as a system event: a "System" label, an outlined header that a
 * tap expands into [body], and [footer]. Collapsed, it reads as a chip at the user's edge.
 */
@Composable
internal fun SystemEventFrame(
    messageId: String,
    icon: ImageVector,
    label: String,
    detail: String,
    failed: Boolean,
    footer: SystemEventFooter,
    modifier: Modifier = Modifier,
    body: @Composable ColumnScope.() -> Unit,
) {
    var expanded by rememberSaveable(messageId) { mutableStateOf(false) }
    val headerColor = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    // A state description, as ActivityGroup announces its own: the header's text is already its
    // label, so a content description would read it twice.
    val expansionState = stringResource(if (expanded) Res.string.state_expanded else Res.string.state_collapsed)

    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            stringResource(Res.string.system_event_label),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        Column(
            modifier = Modifier
                .collapsedWidth(collapsed = !expanded)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics { stateDescription = expansionState },
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = headerColor)
                // Fills what is left, which is also what puts the chevron at the edge.
                WakeupHeaderText(label = label, names = detail, color = headerColor, modifier = Modifier.weight(1f))
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded) body()
        }
        val navigable = footer.siblingCount > 1 && footer.onSiblingNavigation != null
        with(footer) {
            if (navigable || onCopy != null || onEdit != null || onReadAloud != null || onFork != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 2.dp).testTag("message_actions"),
                ) {
                    ActionButtons(
                        isUser = true,
                        onFeedback = null,
                        currentFeedback = null,
                        onPickFeedbackTag = {},
                        onCopy = onCopy,
                        onEdit = onEdit,
                        onRegenerate = null,
                        onReadAloud = onReadAloud,
                        isReading = isReading,
                        onFork = onFork,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    // A user turn is right-aligned, so its sibling switcher sits at the outer edge.
                    onSiblingNavigation?.takeIf { navigable }?.let { navigate ->
                        SiblingNavigator(siblingIndex = siblingIndex, siblingCount = siblingCount, onNavigate = navigate)
                    }
                }
            }
        }
    }
}

/**
 * The header's label and name summary as one text, so the summary gives way first. One line, as long
 * as the label fits on it; a label that doesn't (German, Japanese on a small phone) wraps to a second
 * line rather than being cut mid-word.
 */
@Composable
private fun WakeupHeaderText(label: String, names: String, color: Color, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.labelLarge
    val namesStyle = MaterialTheme.typography.bodySmall.toSpanStyle()
        .copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier = modifier) {
        val widthPx = constraints.maxWidth
        val labelFits = remember(label, style, widthPx, measurer) {
            !measurer.measure(label, style, maxLines = 1, constraints = Constraints(maxWidth = widthPx)).hasVisualOverflow
        }
        Text(
            buildAnnotatedString {
                append(label)
                if (names.isNotEmpty()) withStyle(namesStyle) { append(" · $names") }
            },
            style = style,
            color = color,
            maxLines = if (labelFits) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun WakeupTaskCard(task: WakeupTask, kind: WakeupKind, fontSizeMultiplier: Float, useKatex: Boolean) {
    val failed = task.status == WakeupTaskStatus.ERROR
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            .padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val title = if (kind == WakeupKind.SUBAGENT) task.subagentType else task.toolName
            if (!title.isNullOrEmpty()) {
                Text(
                    title,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                stringResource(
                    when (task.status) {
                        WakeupTaskStatus.COMPLETED -> Res.string.wakeup_status_completed
                        WakeupTaskStatus.ERROR -> Res.string.wakeup_status_failed
                        WakeupTaskStatus.CANCELLED -> Res.string.wakeup_status_cancelled
                    },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        task.threadId?.let { threadId ->
            Text(
                stringResource(Res.string.wakeup_subagent_thread, threadId),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (task.result.isNotBlank()) {
            // Grows with the result, like a message does. The web caps it at `max-h-96` with an
            // inner scroll, but a scrolling box inside the thread's own list is a nested same-
            // direction scroll (core/ui rule 11). What keeps a long result from taking over the
            // thread is that the row opens collapsed.
            // Selectable like a bubble's content, and only the result: the labels above are
            // chrome. The footer's Copy copies every task's result.
            SelectionContainer(Modifier.padding(top = 6.dp)) {
                MarkdownContent(text = task.result, fontSizeMultiplier = fontSizeMultiplier, useKatex = useKatex)
            }
        }
    }
}

@Composable
private fun wakeupHeaderLabel(display: WakeupDisplay): String {
    if (display.kind == WakeupKind.SUBAGENT) {
        return stringResource(
            when (display.tasks.firstOrNull()?.status ?: WakeupTaskStatus.COMPLETED) {
                WakeupTaskStatus.COMPLETED -> Res.string.wakeup_subagent_completed
                WakeupTaskStatus.ERROR -> Res.string.wakeup_subagent_failed
                WakeupTaskStatus.CANCELLED -> Res.string.wakeup_subagent_cancelled
            },
        )
    }
    if (display.tasks.size > 1) return stringResource(Res.string.wakeup_tasks_finished, display.tasks.size)
    return stringResource(
        if (display.tasks.firstOrNull()?.status == WakeupTaskStatus.ERROR) {
            Res.string.wakeup_task_failed
        } else {
            Res.string.wakeup_task_finished
        },
    )
}

/**
 * The muted detail after the header: the subagent type, or up to three distinct tool names and a
 * `+N` for the rest, as upstream's `nameSummary`. Tool names are shown raw; the web's display-label
 * lookup has no counterpart here.
 */
internal fun wakeupNameSummary(display: WakeupDisplay): String {
    if (display.kind == WakeupKind.SUBAGENT) return display.tasks.firstOrNull()?.subagentType.orEmpty()
    val names = display.tasks.mapNotNull { it.toolName?.takeIf(String::isNotEmpty) }.distinct()
    return if (names.size > MAX_SUMMARY_NAMES) {
        names.take(MAX_SUMMARY_NAMES).joinToString(", ") + ", +${names.size - MAX_SUMMARY_NAMES}"
    } else {
        names.joinToString(", ")
    }
}

/**
 * The full width while expanded, or narrower than the thread while collapsed, so it reads as an
 * outlined chip at the user's edge. Below [FULL_WIDTH_BELOW] the chip takes the full width either way:
 * on a small phone that fraction is what the header needs to read.
 */
private fun Modifier.collapsedWidth(collapsed: Boolean): Modifier = layout { measurable, constraints ->
    val fraction = if (collapsed && constraints.maxWidth >= FULL_WIDTH_BELOW.roundToPx()) COLLAPSED_WIDTH_FRACTION else 1f
    val placeable = if (constraints.hasBoundedWidth) {
        val width = (constraints.maxWidth * fraction).roundToInt()
        measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    } else {
        measurable.measure(constraints)
    }
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

private const val MAX_SUMMARY_NAMES = 3
private const val COLLAPSED_WIDTH_FRACTION = 0.85f
private val FULL_WIDTH_BELOW = 320.dp
