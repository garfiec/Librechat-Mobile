package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.platform.rememberReduceMotion
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_collapse
import com.garfiec.librechat.feature.chat.resources.cd_expand
import com.garfiec.librechat.feature.chat.resources.cd_tool_cancelled
import com.garfiec.librechat.feature.chat.resources.cd_tool_failed
import com.garfiec.librechat.feature.chat.resources.state_collapsed
import com.garfiec.librechat.feature.chat.resources.state_expanded
import org.jetbrains.compose.resources.stringResource

/**
 * One step of the assistant's work — a thought, a command, a search — as a flat row: what it was,
 * how long it took, how it ended, and everything behind it on one tap. Drawn the same alone in a
 * reply and inside an [ActivityGroup].
 *
 * A result the user asked for (a file, an image, an artifact to open) is never put in [body]:
 * folding the work away must not fold the result away.
 */
@Suppress("LongParameterList")
@Composable
internal fun ActivityRow(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    verdict: ToolCallVerdict = ToolCallVerdict.COMPLETED,
    /** Says what [icon] stands for when [label] alone does not. */
    iconDescription: String? = null,
    /** A quiet second line; in the error colour when the step failed. */
    detail: String? = null,
    /** How [detail] is read aloud, when its text is symbols. */
    detailDescription: String? = null,
    time: String? = null,
    /** False when [label] or [detail] already says how the step ended, so it isn't announced twice. */
    describesVerdict: Boolean = true,
    expanded: Boolean = false,
    /** Null for a step with nothing behind it: no chevron and no tap. */
    onToggle: (() -> Unit)? = null,
    /** Replaces [icon] once the step has settled. */
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
    body: @Composable ColumnScope.() -> Unit = {},
) {
    val reduceMotion = rememberReduceMotion()
    Column(modifier = modifier.fillMaxWidth()) {
        ActivityRowHeader(
            icon = icon,
            label = label,
            verdict = verdict,
            iconDescription = iconDescription,
            detail = detail,
            detailDescription = detailDescription,
            time = time,
            describesVerdict = describesVerdict,
            expanded = expanded,
            onToggle = onToggle,
            leading = leading,
            trailing = trailing,
        )
        AnimatedVisibility(
            visible = expanded && onToggle != null,
            enter = if (reduceMotion) EnterTransition.None else expandVertically(),
            exit = if (reduceMotion) ExitTransition.None else shrinkVertically(),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(start = LocalStepBodyInset.current, top = 8.dp, bottom = 12.dp)) {
                CompositionLocalProvider(LocalStepBodyInset provides 0.dp) { body() }
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun ActivityRowHeader(
    icon: ImageVector,
    label: String,
    verdict: ToolCallVerdict,
    iconDescription: String?,
    detail: String?,
    detailDescription: String?,
    time: String?,
    describesVerdict: Boolean,
    expanded: Boolean,
    onToggle: (() -> Unit)?,
    leading: (@Composable () -> Unit)?,
    trailing: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val toggleLabel = stringResource(if (expanded) Res.string.cd_collapse else Res.string.cd_expand)
    val state = stringResource(if (expanded) Res.string.state_expanded else Res.string.state_collapsed)
    Row(
        modifier = Modifier
            .stepHeader(running = verdict == ToolCallVerdict.RUNNING)
            .outset(ROW_HIGHLIGHT_OUTSET)
            .fillMaxWidth()
            .clip(ROW_SHAPE)
            .heightIn(min = 48.dp)
            .then(
                if (onToggle != null) {
                    Modifier
                        .clickable(onClickLabel = toggleLabel, role = Role.Button, onClick = onToggle)
                        .semantics { stateDescription = state }
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .padding(horizontal = ROW_HIGHLIGHT_OUTSET, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.sizeIn(minWidth = 16.dp, minHeight = 16.dp), contentAlignment = Alignment.Center) {
            when {
                verdict == ToolCallVerdict.RUNNING -> AdaptiveCircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = colors.primary,
                )
                leading != null -> leading()
                else -> Icon(icon, iconDescription, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
            }
        }
        // The row's own words are chrome, kept out of "Select all"; the body stays selectable.
        Column(modifier = Modifier.weight(1f).padding(start = 8.dp)) {
            DisableSelection {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!detail.isNullOrBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (verdict == ToolCallVerdict.FAILED) colors.error else colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (detailDescription != null) {
                            Modifier.semantics { contentDescription = detailDescription }
                        } else {
                            Modifier
                        },
                    )
                }
            }
        }
        if (time != null) {
            DisableSelection {
                Text(
                    text = time,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        when (verdict) {
            ToolCallVerdict.FAILED -> Icon(
                Icons.Default.ErrorOutline,
                stringResource(Res.string.cd_tool_failed).takeIf { describesVerdict },
                Modifier.padding(start = 8.dp).size(16.dp),
                tint = colors.error,
            )
            ToolCallVerdict.CANCELLED -> Icon(
                Icons.Default.Block,
                stringResource(Res.string.cd_tool_cancelled).takeIf { describesVerdict },
                Modifier.padding(start = 8.dp).size(16.dp),
                tint = colors.onSurfaceVariant,
            )
            ToolCallVerdict.COMPLETED, ToolCallVerdict.RUNNING -> Unit
        }
        trailing()
        if (onToggle != null) {
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                modifier = Modifier.padding(start = 8.dp).size(16.dp),
                tint = colors.onSurfaceVariant,
            )
        }
    }
}

/** Draws wider than the space it takes, by [by] on each side. */
internal fun Modifier.outset(by: Dp): Modifier = layout { measurable, constraints ->
    val side = by.roundToPx()
    val placeable = measurable.measure(constraints.offset(horizontal = 2 * side))
    layout((placeable.width - 2 * side).coerceAtLeast(0), placeable.height) { placeable.place(-side, 0) }
}

/** A script's row label: its first line that does something, or its first line when it only imports. */
internal fun codePreviewLine(code: String?): String? =
    previewLine(code?.lineSequence()?.filterNot(IMPORT_LINE::containsMatchIn)?.joinToString("\n"), markdown = false)
        ?: previewLine(code, markdown = false)

/**
 * The opening words of a thought or a command, as its row's label: the first line that says
 * anything. A thought's loses its Markdown marks; a command keeps every character ([markdown] false).
 */
internal fun previewLine(text: String?, markdown: Boolean = true): String? = text
    ?.lineSequence()
    ?.map { line -> line.replace(THINK_TAG, "").trim() }
    ?.firstOrNull { line -> line.any(Char::isLetterOrDigit) && !line.startsWith("```") }
    ?.let { line -> if (markdown) line.replace(LEADING_MARKS, "").replace(EMPHASIS, "$2") else line }
    ?.take(PREVIEW_MAX_CHARS)

private val IMPORT_LINE = Regex("^\\s*(import|from\\s+\\S+\\s+import)\\s")
private val THINK_TAG = Regex("</?think(ing)?>")
private val LEADING_MARKS = Regex("^(#{1,6}|>|[-*+]|\\d+\\.)\\s+")

// Whole-word emphasis only, so `2 * 3` keeps its characters.
private val EMPHASIS = Regex("(?<![\\w*])(\\*\\*|\\*|`)(?=\\S)(.+?)(?<=\\S)\\1(?![\\w*])")

// Two wrapped lines never need more, and a thought can be one paragraph of any length.
private const val PREVIEW_MAX_CHARS = 200
private val ROW_SHAPE = RoundedCornerShape(8.dp)

/** How far a row's press highlight reaches past its icon and chevron, which stay in line with the text around it. */
internal val ROW_HIGHLIGHT_OUTSET = 8.dp
