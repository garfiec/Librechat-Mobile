package com.garfiec.librechat.feature.chat.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.TrashFilesOption
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.feature.chat.components.ConversationInfoSheet
import com.garfiec.librechat.feature.chat.components.PresetPicker
import com.garfiec.librechat.feature.chat.components.SavePresetDialog
import com.garfiec.librechat.feature.chat.components.TurnUsageSheet
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.viewmodel.ChatActions
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import org.jetbrains.compose.resources.stringResource

/**
 * Hosts the chat screen's transient dialogs and bottom sheets — preset load/save,
 * fork options, rename/delete confirmations, and the primary + secondary *standalone*
 * model selectors — so [ChatScreen] only has to declare which are open.
 * Local-only visibility (preset picker, save-preset, secondary model sheet) is
 * hoisted to the caller via the boolean flags and their setters.
 *
 * The chat options sheet — the "+" menu, with the model selector and model parameters as
 * swappable pages — is hosted separately in [ChatScreen], since two entry points open it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreenDialogs(
    uiState: ChatUiState,
    actions: ChatActions,
    sendBlockMessage: String?,
    showPresetPicker: Boolean,
    showSavePresetDialog: Boolean,
    showSecondaryModelSheet: Boolean,
    onSetShowPresetPicker: (Boolean) -> Unit,
    onSetShowSavePresetDialog: (Boolean) -> Unit,
    onSetShowSecondaryModelSheet: (Boolean) -> Unit,
    onNavigateToProviderKeys: (endpointName: String?) -> Unit,
    showCompareSetupSheet: Boolean,
    /** Null: dismissing the sheet cancels setup (a phone's only picker). Else it just closes it. */
    onCompareSetupSheetDismiss: (() -> Unit)?,
    compareSetupPick: CompareSetupPick,
    primaryModelLabel: String,
    compareSetupActions: CompareSetupActions,
) {
    if (showPresetPicker) {
        PresetPicker(
            presets = uiState.presets,
            loadFailed = uiState.presetsLoadFailed,
            onRetry = actions::refreshPresets,
            onPresetSelect = { preset ->
                actions.loadPreset(preset)
                onSetShowPresetPicker(false)
            },
            onDismiss = { onSetShowPresetPicker(false) },
            onEditPreset = { preset ->
                actions.loadPreset(preset)
                onSetShowPresetPicker(false)
            },
            onDeletePreset = { preset ->
                preset.presetId?.let { actions.deletePreset(it) }
            },
        )
    }

    if (showSavePresetDialog) {
        SavePresetDialog(
            currentEndpoint = uiState.selectedEndpoint,
            currentModel = uiState.selectedModel,
            onSave = { name ->
                actions.savePreset(name)
                onSetShowSavePresetDialog(false)
            },
            onDismiss = { onSetShowSavePresetDialog(false) },
        )
    }

    uiState.history.conversationInfo?.let { info ->
        ConversationInfoSheet(info = info, onDismiss = actions::closeConversationInfo)
    }

    uiState.history.turnUsage?.let { view ->
        TurnUsageSheet(view = view, onDismiss = actions::closeTurnUsage)
    }

    if (uiState.showRenameDialog) {
        ChatRenameDialog(
            currentTitle = uiState.conversationTitle ?: "",
            onDismiss = actions::dismissRenameDialog,
            onConfirm = actions::renameConversation,
        )
    }

    if (uiState.showDeleteConfirmation) {
        ChatDeleteConfirmationDialog(
            conversationTitle = uiState.conversationTitle?.takeIf { it.isNotBlank() },
            onDismiss = actions::dismissDeleteConfirmation,
            onConfirm = actions::deleteConversation,
            canTrashFiles = uiState.gates.canTrashFiles,
        )
    }

    if (uiState.showModelSheet) {
        PrimaryModelSelectorSheet(
            uiState = uiState,
            actions = actions,
            sendBlockMessage = sendBlockMessage,
            onNavigateToProviderKeys = onNavigateToProviderKeys,
            setupPick = compareSetupPick,
        )
    }

    // Compare setup on a narrow chat; a wide one picks in the empty second pane instead.
    if (showCompareSetupSheet) {
        CompareSetupSheet(
            uiState = uiState,
            pick = compareSetupPick,
            primaryLabel = primaryModelLabel,
            actions = compareSetupActions,
            onDismiss = onCompareSetupSheetDismiss,
            onNavigateToProviderKeys = onNavigateToProviderKeys,
        )
    }

    // Secondary model selector sheet for comparison mode
    if (showSecondaryModelSheet) {
        SecondaryModelSelectorSheet(
            uiState = uiState,
            actions = actions,
            onDismiss = { onSetShowSecondaryModelSheet(false) },
            onNavigateToProviderKeys = onNavigateToProviderKeys,
        )
    }
}

@Composable
fun ChatRenameDialog(
    currentTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var title by remember { mutableStateOf(currentTitle) }

    AdaptiveAlertDialog(
        modifier = Modifier.clearFocusOnTap(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.dialog_title_rename)) },
        text = {
            Column {
                Spacer(modifier = Modifier.height(8.dp))
                AdaptiveOutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(Res.string.hint_title)) },
                )
            }
        },
        confirmButton = {
            AdaptiveTextButton(
                onClick = { onConfirm(title) },
                enabled = title.isNotBlank(),
            ) {
                Text(stringResource(Res.string.action_rename))
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

@Composable
private fun ChatDeleteConfirmationDialog(
    conversationTitle: String?,
    onDismiss: () -> Unit,
    onConfirm: (trashFiles: Boolean) -> Unit,
    canTrashFiles: Boolean,
) {
    var trashFiles by remember { mutableStateOf(false) }

    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.dialog_title_delete_conversation)) },
        text = {
            Column {
                conversationTitle?.let { title ->
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Text(
                    text = stringResource(Res.string.dialog_delete_conversation_message),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (canTrashFiles) {
                    TrashFilesOption(
                        checked = trashFiles,
                        onCheckedChange = { trashFiles = it },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(onClick = { onConfirm(trashFiles && canTrashFiles) }) {
                Text(
                    text = stringResource(Res.string.delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}
