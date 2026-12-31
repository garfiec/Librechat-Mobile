package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A `read_file`, `create_file` or `edit_file` call (upstream `ReadFileCall` / `FileAuthoringCall`):
 * "Reading x.py" → "Read x.py", "Creating" → "Created" (or "Updated" when the file existed),
 * "Editing" → "Edited", and behind the header's chevron the file as read, the contents written,
 * or the change as a diff — the output's own unified diff when it has one, else the edit's
 * replacements from the arguments. The tool's own summary follows when it says more than that.
 */
@Composable
internal fun FileToolCallCard(
    view: FileToolView,
    verdict: ToolCallVerdict,
    modifier: Modifier = Modifier,
    /** The output reports a failure (`isToolErrorOutput`) although the step completed. */
    outputFailed: Boolean = false,
    durationMs: Long? = null,
    stateKey: String = "",
    live: Boolean = false,
) {
    var expanded by rememberCarriedExpansion("filetool", stateKey, live, initial = LocalActionsOpenByDefault.current)
    val failed = verdict == ToolCallVerdict.FAILED || (verdict == ToolCallVerdict.COMPLETED && outputFailed)
    val running = verdict == ToolCallVerdict.RUNNING
    val localeTag = LocalDateTimeFormat.current.localeTag
    val failure = remember(view, failed) {
        if (failed) previewLine(view.outputBelowPreview(failed = true), markdown = false) else null
    }

    ActivityRow(
        icon = view.icon(),
        label = when (verdict) {
            ToolCallVerdict.CANCELLED -> stringResource(Res.string.cd_tool_cancelled)
            else -> view.label(running) ?: fileToolTitle(view, running)
        },
        modifier = modifier,
        verdict = if (failed) ToolCallVerdict.FAILED else verdict,
        detail = failure ?: view.diff?.let { "+${it.additions} −${it.deletions}" },
        detailDescription = view.diff?.takeIf { failure == null }
            ?.let { stringResource(Res.string.cd_diff_stats, it.additions, it.deletions) },
        time = durationMs?.let { formatTraceDuration(it, localeTag) },
        describesVerdict = verdict != ToolCallVerdict.CANCELLED,
        expanded = expanded,
        onToggle = if (view.preview.isNotEmpty() || view.diff != null) ({ expanded = !expanded }) else null,
    ) {
        ToolContentDisclosure(open = expanded)
        val diff = view.diff
        if (diff != null) {
            DiffView(diff)
        } else {
            CodeBlock(code = view.preview, language = view.language.takeIf { view.previewIsCode }, wrap = true)
        }
        view.outputBelowPreview(failed)?.let { output ->
            Text(
                text = output,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/**
 * "Reading x.py" / "Read x.py" and the like. A call that names no file reads as the tool's own
 * name ("Read File"), where upstream would print "Read " with nothing after it.
 */
@Composable
private fun fileToolTitle(view: FileToolView, running: Boolean): String {
    val name = view.fileName ?: return stringResource(
        when (view.kind) {
            FileToolKind.READ -> Res.string.tool_name_read_file
            FileToolKind.CREATE -> Res.string.tool_name_create_file
            FileToolKind.EDIT -> Res.string.tool_name_edit_file
        },
    )
    if (view.suggested && !running) return stringResource(Res.string.file_tool_suggested, name)
    val resource: StringResource = when (view.kind) {
        FileToolKind.READ -> if (running) Res.string.file_tool_reading else Res.string.file_tool_read
        FileToolKind.CREATE -> when {
            running -> Res.string.file_tool_creating
            view.overwrote -> Res.string.file_tool_updated
            else -> Res.string.file_tool_created
        }
        FileToolKind.EDIT -> if (running) Res.string.file_tool_editing else Res.string.file_tool_edited
    }
    return stringResource(resource, name)
}

private fun FileToolView.icon(): ImageVector = when {
    kind == FileToolKind.READ -> Icons.Default.Description
    kind == FileToolKind.CREATE && !overwrote -> Icons.AutoMirrored.Filled.NoteAdd
    else -> Icons.Default.EditNote
}

/**
 * Upstream `DiffView`: additions and removals on tinted rows with a `+` / `-` gutter, line numbers
 * when the hunk headers carried them, a rule between the edits of an args preview. Wrapped rather
 * than scrolled sideways, and capped at [DIFF_MAX_HEIGHT] with its own scroll.
 */
@Composable
internal fun DiffView(diff: ParsedDiff, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val status = statusColors()
    val addBackground = status.success.copy(alpha = DIFF_TINT_ALPHA)
    val delBackground = status.error.copy(alpha = DIFF_TINT_ALPHA)
    // Code reads from the left in every language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(colors.surfaceContainerHighest, DIFF_SHAPE)
                .heightIn(max = DIFF_MAX_HEIGHT)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
        ) {
            for (line in diff.visibleLines) {
                when (line.type) {
                    DiffLine.Type.HUNK -> if (line.text.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .fillMaxWidth()
                                .heightIn(min = 1.dp, max = 1.dp)
                                .background(colors.outlineVariant),
                        )
                    } else {
                        DisableSelection {
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp),
                            )
                        }
                    }
                    else -> DiffRow(
                        line = line,
                        hasLineNumbers = diff.hasLineNumbers,
                        background = when (line.type) {
                            DiffLine.Type.ADD -> addBackground
                            DiffLine.Type.DEL -> delBackground
                            else -> Color.Transparent
                        },
                        markerColor = when (line.type) {
                            DiffLine.Type.ADD -> status.success
                            DiffLine.Type.DEL -> status.error
                            else -> colors.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DiffRow(line: DiffLine, hasLineNumbers: Boolean, background: Color, markerColor: Color) {
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr)
    Row(modifier = Modifier.fillMaxWidth().background(background)) {
        DisableSelection {
            if (hasLineNumbers) {
                Text(
                    text = line.number?.toString().orEmpty(),
                    style = mono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(DIFF_NUMBER_WIDTH).padding(end = 4.dp),
                )
            }
            Text(
                text = when (line.type) {
                    DiffLine.Type.ADD -> "+"
                    DiffLine.Type.DEL -> "-"
                    else -> ""
                },
                style = mono.copy(fontWeight = FontWeight.SemiBold),
                color = markerColor,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(DIFF_MARKER_WIDTH),
            )
        }
        Text(
            text = line.text.ifEmpty { " " },
            style = mono,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
    }
}

private val DIFF_SHAPE = RoundedCornerShape(8.dp)
private val DIFF_MAX_HEIGHT = 300.dp
private val DIFF_NUMBER_WIDTH = 36.dp
private val DIFF_MARKER_WIDTH = 24.dp
private const val DIFF_TINT_ALPHA = 0.12f
