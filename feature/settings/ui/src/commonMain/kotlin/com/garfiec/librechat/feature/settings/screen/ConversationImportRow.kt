package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import com.garfiec.librechat.core.model.ConversationImportJob
import com.garfiec.librechat.core.model.ConversationImportStates
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.settings.resources.*
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.viewmodel.ConversationImportError
import com.garfiec.librechat.feature.settings.viewmodel.ConversationImportUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the import row's buttons do; the page owns the file picker. */
class ConversationImportRowActions(
    val onChooseFile: () -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * The import row, as web Settings › Data › Import: Choose file with no job, Cancel and Import on a
 * preview, Cancel while it runs, Done or Dismiss once settled. The server keeps one job per user, so
 * a new file waits until the last one is cleared.
 */
@Composable
internal fun ConversationImportRow(state: ConversationImportUiState, actions: ConversationImportRowActions) {
    val job = state.job
    SettingsRow(
        title = stringResource(Res.string.import_conversations),
        summary = when {
            state.uploading -> stringResource(Res.string.import_uploading)
            job != null -> job.description()
            else -> stringResource(Res.string.import_conversations_help)
        },
        onClick = actions.onChooseFile.takeIf { job == null && !state.uploading },
        enabled = !state.uploading,
        showChevron = false,
        trailingContent = job?.let { { ImportControls(it, state.updating, actions) } },
    )
}

@Composable
private fun ImportControls(job: ConversationImportJob, updating: Boolean, actions: ConversationImportRowActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        when (job.state) {
            ConversationImportStates.COMPLETED, ConversationImportStates.CANCELLED, ConversationImportStates.FAILED ->
                AdaptiveTextButton(onClick = actions.onDismiss, enabled = !updating) {
                    Text(
                        stringResource(
                            if (job.state == ConversationImportStates.FAILED) Res.string.import_dismiss else Res.string.action_done,
                        ),
                    )
                }
            else -> {
                AdaptiveTextButton(
                    onClick = actions.onCancel,
                    enabled = !updating && job.state != ConversationImportStates.CANCELLING,
                ) { Text(stringResource(Res.string.action_cancel)) }
                if (job.state == ConversationImportStates.READY) {
                    AdaptiveTextButton(onClick = actions.onConfirm, enabled = !updating) {
                        Text(stringResource(Res.string.import_action))
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationImportJob.description(): String = when (state) {
    ConversationImportStates.INSPECTING -> stringResource(Res.string.import_inspecting, total)
    ConversationImportStates.READY -> pluralStringResource(Res.plurals.import_ready, total, format.orEmpty(), total)
    ConversationImportStates.IMPORTING -> stringResource(Res.string.import_progress, imported + skipped, total)
    ConversationImportStates.CANCELLING -> stringResource(Res.string.import_cancelling)
    ConversationImportStates.CANCELLED -> stringResource(Res.string.import_cancelled, imported)
    ConversationImportStates.COMPLETED -> stringResource(Res.string.import_success, imported, skipped)
    else -> stringResource(jobErrorText(error)) + " " + stringResource(Res.string.import_saved, imported)
}

private fun jobErrorText(error: String?): StringResource = when (error) {
    "invalid" -> Res.string.import_error_invalid
    "limit" -> Res.string.import_error_limit
    "blocked" -> Res.string.import_error_blocked
    "expired" -> Res.string.import_error_expired
    else -> Res.string.import_error_failed
}

/** The snackbar text for an error the row does not show itself. */
fun ConversationImportError.message(): StringResource = when (this) {
    ConversationImportError.READ_FAILED -> Res.string.import_error_read
    ConversationImportError.PREVIEWS -> Res.string.import_error_previews
    ConversationImportError.BUSY -> Res.string.import_error_busy
    ConversationImportError.LIMIT -> Res.string.import_error_limit
    ConversationImportError.INVALID -> Res.string.import_error_invalid
    ConversationImportError.UPDATE_FAILED -> Res.string.import_error_update
    ConversationImportError.FAILED -> Res.string.import_error_failed
}
