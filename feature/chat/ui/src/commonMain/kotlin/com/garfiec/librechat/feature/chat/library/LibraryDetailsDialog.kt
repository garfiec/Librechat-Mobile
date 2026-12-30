package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.DiscardChangesDialog
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cancel
import com.garfiec.librechat.feature.chat.resources.library_details
import com.garfiec.librechat.feature.chat.resources.library_details_conflict
import com.garfiec.librechat.feature.chat.resources.library_details_description
import com.garfiec.librechat.feature.chat.resources.library_details_title
import com.garfiec.librechat.feature.chat.resources.library_edit_gone
import com.garfiec.librechat.feature.chat.resources.library_edit_may_not_edit
import com.garfiec.librechat.feature.chat.resources.library_note
import com.garfiec.librechat.feature.chat.resources.library_note_limit
import com.garfiec.librechat.feature.chat.resources.library_note_title
import com.garfiec.librechat.feature.chat.resources.library_save_blocked
import com.garfiec.librechat.feature.chat.resources.library_save_failed
import com.garfiec.librechat.feature.chat.resources.library_viewer_save
import org.jetbrains.compose.resources.stringResource

/** "Edit details" of an artifact. */
@Composable
fun LibraryDetailsDialog(details: LibraryDetailsUi, onSave: () -> Unit, onDismiss: () -> Unit) {
    SaveDialog(
        title = stringResource(Res.string.library_details),
        saving = details.saving,
        canSave = details.canSave,
        isChanged = details.isChanged,
        problem = details.problem,
        onSave = onSave,
        onLeave = onDismiss,
    ) {
        LimitedTextField(
            state = details.title,
            label = stringResource(Res.string.library_details_title),
            limit = MAX_TITLE_CHARS,
            enabled = !details.saving,
            lineLimits = TextFieldLineLimits.SingleLine,
        )
        LimitedTextField(
            state = details.description,
            label = stringResource(Res.string.library_details_description),
            limit = MAX_DESCRIPTION_CHARS,
            enabled = !details.saving,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 6),
        )
    }
}

@Composable
internal fun LibraryNoteDialog(note: LibraryNoteUi, onSave: () -> Unit, onDismiss: () -> Unit) {
    val title = stringResource(Res.string.library_note_title, note.version)
    SaveDialog(title, note.saving, note.canSave, note.isChanged, note.problem, onSave, onDismiss) {
        LimitedTextField(
            state = note.text,
            label = stringResource(Res.string.library_note),
            limit = MAX_NOTE_CHARS,
            enabled = !note.saving,
            lineLimits = TextFieldLineLimits.Default,
            alwaysCounts = true,
        )
    }
}

/** Stays until the server has answered, so that a refusal finds the text still there, and asks before it drops a change. */
@Composable
private fun SaveDialog(
    title: String,
    saving: Boolean,
    canSave: Boolean,
    isChanged: Boolean,
    problem: LibrarySaveProblem?,
    onSave: () -> Unit,
    onLeave: () -> Unit,
    fields: @Composable ColumnScope.() -> Unit,
) {
    var asksToDiscard by rememberSaveable { mutableStateOf(false) }
    val onDismiss = {
        when {
            saving -> Unit
            isChanged -> asksToDiscard = true
            else -> onLeave()
        }
    }
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.clearFocusOnTap(),
        // A tap beside the dialog must not throw away a long text. Back is taken even while saving: in
        // glass, one that isn't would close the screen behind.
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                fields()
                problem?.let { SaveProblem(it) }
            }
        },
        confirmButton = {
            val label = stringResource(Res.string.library_viewer_save)
            // The indicator is a node of its own, so the button has to keep its name itself.
            AdaptiveTextButton(
                onClick = onSave,
                enabled = canSave,
                modifier = Modifier.semantics { if (saving) contentDescription = label },
            ) {
                if (saving) {
                    AdaptiveCircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(label)
                }
            }
        },
        dismissButton = { AdaptiveTextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(Res.string.cancel)) } },
    )
    // After the dialog it asks about, so that it is drawn over it and takes Back first.
    if (asksToDiscard) DiscardChangesDialog(onDiscard = onLeave, onDismiss = { asksToDiscard = false })
}

@Composable
private fun SaveProblem(problem: LibrarySaveProblem) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(problem) { requester.bringIntoView() }
    Text(
        text = stringResource(
            when (problem) {
                LibrarySaveProblem.CONFLICT -> Res.string.library_details_conflict
                LibrarySaveProblem.GONE -> Res.string.library_edit_gone
                LibrarySaveProblem.MAY_NOT_EDIT -> Res.string.library_edit_may_not_edit
                LibrarySaveProblem.BLOCKED -> Res.string.library_save_blocked
                LibrarySaveProblem.NOTE_LIMIT -> Res.string.library_note_limit
                LibrarySaveProblem.FAILED -> Res.string.library_save_failed
            },
        ),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.bringIntoViewRequester(requester).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** Takes a text over its [limit] and says so, where cutting it or refusing a paste would lose some of it. */
@Composable
private fun LimitedTextField(
    state: TextFieldState,
    label: String,
    limit: Int,
    enabled: Boolean,
    lineLimits: TextFieldLineLimits,
    alwaysCounts: Boolean = false,
) {
    val fits = state.fits(limit)
    AdaptiveOutlinedTextField(
        state = state,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        supportingText = if (alwaysCounts || !fits) {
            { Text("${state.trimmed.length} / $limit") }
        } else {
            null
        },
        isError = !fits,
        lineLimits = lineLimits,
    )
}
