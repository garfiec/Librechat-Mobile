package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.components.rememberDraftField
import com.garfiec.librechat.feature.settings.resources.*
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.viewmodel.delegate.DisplayNameDialogState
import com.garfiec.librechat.feature.settings.viewmodel.delegate.DisplayNameError
import org.jetbrains.compose.resources.stringResource

/**
 * "Edit display name" (web `Settings/DisplayName.tsx`). The rule is the server's, checked as the
 * user types; a refusal renders inside the dialog, which a page snackbar would draw behind.
 */
@Composable
internal fun DisplayNameDialog(
    edit: DisplayNameDialogState,
    onDraftChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val draft = rememberDraftField(edit.draft)
    LaunchedEffect(Unit) { focus.requestFocus() }

    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.clearFocusOnTap(),
        properties = DialogProperties(dismissOnBackPress = !edit.isSaving, dismissOnClickOutside = !edit.isSaving),
        title = { Text(stringResource(Res.string.display_name_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AdaptiveOutlinedTextField(
                    value = draft.value,
                    onValueChange = { draft.onValueChange(it, onDraftChange) },
                    label = { Text(stringResource(Res.string.display_name_row_title)) },
                    singleLine = true,
                    enabled = !edit.isSaving,
                    isError = edit.showsInvalid,
                    supportingText = if (edit.showsInvalid) {
                        { Text(stringResource(Res.string.display_name_invalid)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { if (edit.canSave) onSave() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus)
                        .semantics { contentType = ContentType.PersonFullName },
                )
                edit.error?.let { error ->
                    Text(
                        text = displayNameErrorText(error),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(onClick = onSave, enabled = edit.canSave) {
                if (edit.isSaving) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AdaptiveCircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(Res.string.display_name_saving))
                    }
                } else {
                    Text(stringResource(Res.string.action_save))
                }
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss, enabled = !edit.isSaving) {
                Text(stringResource(Res.string.action_cancel))
            }
        },
    )
}

@Composable
private fun displayNameErrorText(error: DisplayNameError): String = stringResource(
    when (error) {
        DisplayNameError.Invalid -> Res.string.display_name_invalid
        DisplayNameError.NotAllowed -> Res.string.display_name_error_not_allowed
        DisplayNameError.AccountGone -> Res.string.display_name_error_account_gone
        DisplayNameError.Network -> Res.string.display_name_error_network
        DisplayNameError.Unknown -> Res.string.display_name_error_unknown
    },
)
