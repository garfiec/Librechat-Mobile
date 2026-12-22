package com.garfiec.librechat.feature.skills.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.messageLabel
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.model.skills.SkillDiff
import com.garfiec.librechat.core.model.skills.SkillDiffLine
import com.garfiec.librechat.core.model.skills.SkillLearningModes
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.adaptiveSection
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.skills.resources.*
import com.garfiec.librechat.feature.skills.resources.Res
import com.garfiec.librechat.feature.skills.viewmodel.SkillEditChanges
import com.garfiec.librechat.feature.skills.viewmodel.SkillEditKind
import com.garfiec.librechat.feature.skills.viewmodel.SkillEditRow
import com.garfiec.librechat.feature.skills.viewmodel.SkillLearningNotice
import com.garfiec.librechat.feature.skills.viewmodel.SkillLearningUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the learning section asks of its owner. */
class SkillLearningActions(
    val onModeChange: (String) -> Unit = {},
    val onToggle: (SkillEditRow) -> Unit = {},
    val onRetryChanges: (SkillEditRow) -> Unit = {},
    val onApprove: (SkillEditRow) -> Unit = {},
    val onDismiss: (SkillEditRow) -> Unit = {},
    val onRestore: (SkillEditRow) -> Unit = {},
    val onDelete: (SkillEditRow) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRetrySuggestions: () -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onDismissDelete: () -> Unit = {},
)

/**
 * The author's Self-improve mode, the edits an agent held for review, and the history of agent
 * edits and restores, each opening to what it changed (web skill page `Learning`, `Suggestions`,
 * `History`). Nothing shows unless [SkillLearningUiState.available].
 */
internal fun LazyListScope.skillLearningSection(state: SkillLearningUiState, actions: SkillLearningActions, enabled: Boolean) {
    if (!state.available) return
    if (state.modeOffered) {
        item(key = "learning_header", contentType = "section_header") {
            AdaptiveSectionHeader(stringResource(Res.string.skill_learning))
        }
        adaptiveSection {
            row("learning_info", contentType = "learning_message") {
                MessageRow(stringResource(Res.string.skill_learning_info))
            }
            SkillLearningModes.all.forEach { mode ->
                row("learning:$mode", contentType = "learning_mode") {
                    LearningModeRow(mode, state, enabled = enabled, onSelect = { actions.onModeChange(mode) })
                }
            }
            if (state.mode == SkillLearningModes.AUTOMATIC && state.heldReasons.isNotEmpty()) {
                row("learning_held", contentType = "learning_held") { HeldRow(state.heldReasons) }
            }
        }
    }
    if (state.suggestions.isNotEmpty() || state.suggestionsFailed) {
        item(key = "suggestions_header", contentType = "section_header") {
            AdaptiveSectionHeader(stringResource(Res.string.skill_suggestions))
        }
        adaptiveSection {
            if (state.suggestions.isEmpty()) {
                row("suggestions_failed", contentType = "learning_message") {
                    MessageRow(stringResource(Res.string.skill_suggestions_error), isError = true, onRetry = actions.onRetrySuggestions)
                }
            }
            state.suggestions.forEach { row ->
                row("suggestion:${row.id}", contentType = "learning_edit") {
                    EditRow(row, state, actions, enabled)
                }
            }
        }
    }
    item(key = "history_header", contentType = "section_header") {
        AdaptiveSectionHeader(stringResource(Res.string.skill_history))
    }
    adaptiveSection {
        when {
            state.revisionsLoading -> row("history_loading", contentType = "learning_message") {
                Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                    AdaptiveCircularProgressIndicator(Modifier.size(24.dp))
                }
            }
            state.revisionsFailed && state.revisions.isEmpty() -> row("history_failed", contentType = "learning_message") {
                MessageRow(stringResource(Res.string.skill_history_error), isError = true, onRetry = actions.onRetry)
            }
            state.revisions.isEmpty() -> row("history_empty", contentType = "learning_message") {
                MessageRow(stringResource(Res.string.skill_history_empty))
            }
            else -> state.revisions.forEach { row ->
                row("revision:${row.id}", contentType = "learning_edit") {
                    EditRow(row, state, actions, enabled)
                }
            }
        }
    }
}

@Composable
private fun LearningModeRow(mode: String, state: SkillLearningUiState, enabled: Boolean, onSelect: () -> Unit) {
    val limited = SkillLearningModes.all.indexOf(mode) > SkillLearningModes.all.indexOf(state.maxMode)
    val label = stringResource(modeLabel(mode))
    val selected = state.mode == mode
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                enabled = enabled && !limited && !state.savingMode,
                role = Role.RadioButton,
                onClick = onSelect,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        AdaptiveRadioButton(selected = selected, onClick = null, enabled = !limited)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(
                if (limited) stringResource(Res.string.skill_learning_limited, label) else label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (limited) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
            Text(
                stringResource(modeSummary(mode)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun HeldRow(reasons: List<String?>) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(Res.string.skill_held_title), style = MaterialTheme.typography.titleSmall)
        reasons.forEach { reason ->
            Text(
                "• " + stringResource(heldReason(reason)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EditRow(row: SkillEditRow, state: SkillLearningUiState, actions: SkillLearningActions, enabled: Boolean) {
    val changes = state.opened[row.id]
    val format = LocalDateTimeFormat.current
    val reference = LocalRelativeTimeReference.current
    val label = remember(row.createdAt, format, reference) {
        parseIsoInstantOrNull(row.createdAt)?.messageLabel(format, reference)
    }
    val kind = when (row.kind) {
        SkillEditKind.AGENT_EDIT -> stringResource(Res.string.skill_revision_actor_agent)
        SkillEditKind.RESTORE -> stringResource(Res.string.skill_revision_actor_restore)
        SkillEditKind.SUGGESTION -> "SKILL.md v${row.fromVersion}"
    }
    val heading = row.title ?: kind
    val time = label?.resolve() ?: row.createdAt
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(enabled = enabled, onClick = { actions.onToggle(row) })
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(heading, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    if (heading != kind && row.kind != SkillEditKind.SUGGESTION) "$time · $kind" else time,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                if (changes != null) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (changes != null) {
            EditChanges(row, changes, onRetry = { actions.onRetryChanges(row) })
            EditButtons(row, busy = state.busy || !enabled, actions)
        }
    }
}

@Composable
private fun EditChanges(row: SkillEditRow, changes: SkillEditChanges, onRetry: () -> Unit) {
    val suggestion = row.kind == SkillEditKind.SUGGESTION
    when (changes) {
        SkillEditChanges.Loading -> Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.Center) {
            AdaptiveCircularProgressIndicator(Modifier.size(24.dp))
        }
        SkillEditChanges.Failed -> MessageRow(
            stringResource(if (suggestion) Res.string.skill_suggestion_load_error else Res.string.skill_revision_load_error),
            isError = true,
            onRetry = onRetry,
        )
        is SkillEditChanges.Loaded -> if (changes.diff.isEmpty) {
            MessageRow(stringResource(if (suggestion) Res.string.skill_suggestion_unchanged else Res.string.skill_revision_unchanged))
        } else {
            Column(Modifier.padding(horizontal = 16.dp)) {
                if (!suggestion) {
                    Text(
                        stringResource(Res.string.skill_revision_changes),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
                SkillDiffView(changes.diff)
            }
        }
    }
}

@Composable
private fun EditButtons(row: SkillEditRow, busy: Boolean, actions: SkillLearningActions) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        if (row.kind == SkillEditKind.SUGGESTION) {
            AdaptiveTextButton(onClick = { actions.onDismiss(row) }, enabled = !busy) {
                Text(stringResource(Res.string.skill_suggestion_dismiss))
            }
            AdaptiveTextButton(onClick = { actions.onApprove(row) }, enabled = !busy) {
                Text(stringResource(Res.string.skill_suggestion_approve))
            }
        } else {
            AdaptiveTextButton(onClick = { actions.onDelete(row) }, enabled = !busy) {
                Text(stringResource(Res.string.skill_revision_delete), color = MaterialTheme.colorScheme.error)
            }
            AdaptiveTextButton(onClick = { actions.onRestore(row) }, enabled = !busy) {
                Text(stringResource(if (row.undoable) Res.string.skill_revision_undo else Res.string.skill_revision_restore))
            }
        }
    }
}

/** A change as unified-diff lines: removed lines tinted red, added green, context plain. */
@Composable
fun SkillDiffView(diff: SkillDiff, modifier: Modifier = Modifier) {
    val removed = MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
    val added = statusColors().success.copy(alpha = 0.14f)
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f), MaterialTheme.shapes.small)
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 4.dp),
    ) {
        diff.lines.forEach { line ->
            val (mark, tint) = when (line.kind) {
                SkillDiffLine.Kind.REMOVED -> "-" to removed
                SkillDiffLine.Kind.ADDED -> "+" to added
                SkillDiffLine.Kind.CONTEXT -> " " to Color.Transparent
            }
            Text(
                "$mark ${line.text}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                softWrap = false,
                modifier = Modifier.background(tint).padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun MessageRow(text: String, isError: Boolean = false, onRetry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 8.dp, bottom = if (onRetry == null) 8.dp else 0.dp),
        )
        if (onRetry != null) {
            AdaptiveTextButton(onClick = onRetry, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(Res.string.skills_retry))
            }
        }
    }
}

/** Confirms deleting a revision: the copy it kept is gone for good. */
@Composable
internal fun SkillRevisionDeleteDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.skill_revision_delete_title)) },
        text = { Text(stringResource(Res.string.skill_revision_delete_confirm)) },
        confirmButton = {
            AdaptiveTextButton(onClick = onConfirm) {
                Text(stringResource(Res.string.skill_revision_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.skill_cancel)) }
        },
    )
}

/** The snackbar text for a [SkillLearningNotice]. */
fun SkillLearningNotice.message(): StringResource = when (this) {
    SkillLearningNotice.APPROVED -> Res.string.skill_suggestion_approved
    SkillLearningNotice.DISMISSED -> Res.string.skill_suggestion_dismissed
    SkillLearningNotice.RESTORED -> Res.string.skill_revision_restored
    SkillLearningNotice.UNDONE -> Res.string.skill_revision_undone
    SkillLearningNotice.DELETED -> Res.string.skill_revision_deleted
    SkillLearningNotice.MODE_FAILED -> Res.string.skill_learning_mode_failed
    SkillLearningNotice.MODE_CONFLICT -> Res.string.skill_update_conflict
    SkillLearningNotice.APPROVE_FAILED -> Res.string.skill_suggestion_approve_error
    SkillLearningNotice.SUGGESTION_STALE -> Res.string.skill_suggestion_stale
    SkillLearningNotice.NAME_TAKEN -> Res.string.skill_revision_name_taken
    SkillLearningNotice.DISMISS_FAILED -> Res.string.skill_suggestion_dismiss_error
    SkillLearningNotice.RESTORE_FAILED -> Res.string.skill_revision_restore_error
    SkillLearningNotice.RESTORE_STALE -> Res.string.skill_revision_stale
    SkillLearningNotice.DELETE_FAILED -> Res.string.skill_revision_delete_error
}

private fun modeLabel(mode: String): StringResource = when (mode) {
    SkillLearningModes.REVIEW -> Res.string.skill_learning_review
    SkillLearningModes.AUTOMATIC -> Res.string.skill_learning_auto
    else -> Res.string.skill_learning_off
}

private fun modeSummary(mode: String): StringResource = when (mode) {
    SkillLearningModes.REVIEW -> Res.string.skill_learning_review_summary
    SkillLearningModes.AUTOMATIC -> Res.string.skill_learning_auto_summary
    else -> Res.string.skill_learning_off_summary
}

/** Upstream `skillLearningHoldReasons`, MIRRORED; an unknown or absent code reads generically. */
private fun heldReason(code: String?): StringResource = when (code) {
    "collaborator" -> Res.string.skill_held_collaborator
    "unused" -> Res.string.skill_held_unused
    "file" -> Res.string.skill_held_file
    "frontmatter" -> Res.string.skill_held_frontmatter
    "growth" -> Res.string.skill_held_growth
    "always_apply" -> Res.string.skill_held_always_apply
    "shared" -> Res.string.skill_held_shared
    "tainted" -> Res.string.skill_held_tainted
    "subagent" -> Res.string.skill_held_subagent
    "turn_cap" -> Res.string.skill_held_turn_cap
    "daily_cap" -> Res.string.skill_held_daily_cap
    "unresolved" -> Res.string.skill_held_unresolved
    else -> Res.string.skill_held_fallback
}
