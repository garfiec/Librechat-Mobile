package com.garfiec.librechat.feature.skills.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.feature.skills.resources.*
import com.garfiec.librechat.feature.skills.resources.Res
import com.garfiec.librechat.feature.skills.viewmodel.GitHubSkillImportError
import com.garfiec.librechat.feature.skills.viewmodel.GitHubSkillImportUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the Install from GitHub dialog asks of its owner. */
class GitHubSkillDialogActions(
    val onSourceChange: (String) -> Unit,
    val onChoose: (path: String) -> Unit,
    val onInstall: () -> Unit,
    val onDismiss: () -> Unit,
)

/** Web `GitHubSkillDialog`: a source, a pick when the repository holds several skills, Install. */
@Composable
fun GitHubSkillDialog(state: GitHubSkillImportUiState, actions: GitHubSkillDialogActions) {
    AdaptiveAlertDialog(
        onDismissRequest = actions.onDismiss,
        modifier = Modifier.clearFocusOnTap(),
        title = { Text(stringResource(Res.string.skill_github)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AdaptiveOutlinedTextField(
                    value = state.source,
                    onValueChange = actions.onSourceChange,
                    label = { Text(stringResource(Res.string.skill_github_source)) },
                    placeholder = { Text(stringResource(Res.string.skill_github_example)) },
                    enabled = !state.installing,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(
                        onGo = { if (state.source.isNotBlank() && !state.installing) actions.onInstall() },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                state.choices?.let { choices ->
                    Text(stringResource(Res.string.skill_github_choose), style = MaterialTheme.typography.labelLarge)
                    Column {
                        choices.choices.forEach { choice ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(
                                        selected = choice.path == state.selectedPath,
                                        enabled = !state.installing,
                                        role = Role.RadioButton,
                                        onClick = { actions.onChoose(choice.path) },
                                    ),
                            ) {
                                AdaptiveRadioButton(selected = choice.path == state.selectedPath, onClick = null)
                                Text(
                                    if (choice.path.isEmpty()) choice.name else "${choice.name} (${choice.path})",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
                Text(
                    stringResource(Res.string.skill_github_trust),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                state.error?.let {
                    Text(
                        stringResource(it.message()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(
                onClick = actions.onInstall,
                enabled = state.source.isNotBlank() && !state.installing,
            ) { Text(stringResource(Res.string.skill_github_install)) }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = actions.onDismiss, enabled = !state.installing) {
                Text(stringResource(Res.string.skill_cancel))
            }
        },
    )
}

private fun GitHubSkillImportError.message(): StringResource = when (this) {
    GitHubSkillImportError.INVALID_SOURCE -> Res.string.skill_github_invalid
    GitHubSkillImportError.NOT_FOUND -> Res.string.skill_github_empty
    GitHubSkillImportError.DOWNLOAD_FAILED -> Res.string.skill_github_download
    GitHubSkillImportError.BUSY -> Res.string.skill_github_busy
    GitHubSkillImportError.DUPLICATE -> Res.string.skill_github_duplicate
    GitHubSkillImportError.FAILED -> Res.string.skill_github_failed
}
