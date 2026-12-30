package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveConfirmation
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.DiscardChangesDialog
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.action_continue_reply
import com.garfiec.librechat.feature.chat.resources.cancel
import com.garfiec.librechat.feature.chat.resources.library_edit_audience
import com.garfiec.librechat.feature.chat.resources.library_edit_note
import com.garfiec.librechat.feature.chat.resources.library_edit_publish
import com.garfiec.librechat.feature.chat.resources.library_edit_publish_title
import com.garfiec.librechat.feature.chat.resources.library_edit_replace_body
import com.garfiec.librechat.feature.chat.resources.library_edit_replace_confirm
import com.garfiec.librechat.feature.chat.resources.library_edit_replace_title
import com.garfiec.librechat.feature.chat.resources.library_edit_resume_body
import com.garfiec.librechat.feature.chat.resources.library_edit_resume_title
import com.garfiec.librechat.feature.chat.resources.title_edit_discard
import org.jetbrains.compose.resources.stringResource

class LibraryEditorQuestionActions(
    val onDismiss: () -> Unit = {},
    val onResume: () -> Unit = {},
    /** Throws away the draft found on opening. */
    val onDiscardDraft: () -> Unit = {},
    /** Throws away the changes on screen, and leaves. */
    val onDiscard: () -> Unit = {},
    val onPublish: () -> Unit = {},
    val onReplace: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryEditorQuestions(question: LibraryEditorQuestion, actions: LibraryEditorQuestionActions) {
    when (question) {
        is LibraryEditorQuestion.Resume -> AdaptiveAlertDialog(
            onDismissRequest = actions.onDismiss,
            title = { Text(stringResource(Res.string.library_edit_resume_title)) },
            text = { Text(stringResource(Res.string.library_edit_resume_body, question.paths.named(), question.version)) },
            confirmButton = {
                AdaptiveTextButton(onClick = actions.onResume) { Text(stringResource(Res.string.action_continue_reply)) }
            },
            dismissButton = {
                AdaptiveTextButton(onClick = actions.onDiscardDraft) {
                    Text(stringResource(Res.string.title_edit_discard), color = MaterialTheme.colorScheme.error)
                }
            },
        )
        LibraryEditorQuestion.Discard -> DiscardChangesDialog(onDiscard = actions.onDiscard, onDismiss = actions.onDismiss)
        is LibraryEditorQuestion.Publish -> AdaptiveModalBottomSheet(actions.onDismiss, Modifier.clearFocusOnTap()) {
            LibraryPublishForm(question, actions.onPublish)
        }
        is LibraryEditorQuestion.Replace -> AdaptiveConfirmation(
            title = stringResource(Res.string.library_edit_replace_title, question.paths.named(), question.version),
            confirmLabel = stringResource(Res.string.library_edit_replace_confirm),
            cancelLabel = stringResource(Res.string.cancel),
            onConfirm = actions.onReplace,
            onDismiss = actions.onDismiss,
            text = { Text(stringResource(Res.string.library_edit_replace_body, question.version)) },
        )
    }
}

/** What the publishing sheet holds, apart so that a preview can draw it without a sheet. */
@Composable
internal fun LibraryPublishForm(question: LibraryEditorQuestion.Publish, onPublish: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(Res.string.library_edit_publish_title, question.version), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(Res.string.library_edit_audience, question.paths.named()),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AdaptiveOutlinedTextField(
            state = question.note,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(Res.string.library_edit_note)) },
            supportingText = { NoteLength(question.note) },
            inputTransformation = InputTransformation.maxLength(MAX_NOTE_CHARS),
        )
        AdaptiveButton(onClick = onPublish, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.library_edit_publish)) }
    }
}

@Composable
private fun NoteLength(note: TextFieldState) = Text("${note.text.length} / $MAX_NOTE_CHARS")

/** Upstream `ARTIFACT_LABEL_MAX_LENGTH`. */
internal const val MAX_NOTE_CHARS = 100
