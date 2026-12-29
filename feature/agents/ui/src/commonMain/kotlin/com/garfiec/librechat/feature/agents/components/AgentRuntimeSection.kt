package com.garfiec.librechat.feature.agents.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveExposedDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveExposedDropdownMenuBox
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.agents.resources.*
import com.garfiec.librechat.feature.agents.resources.Res
import com.garfiec.librechat.feature.agents.viewmodel.AgentRuntimeView
import com.garfiec.librechat.feature.agents.viewmodel.RemoteAgentSummary
import com.garfiec.librechat.feature.agents.viewmodel.RemoteConflict
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** "Runs on": a model set up here, or a remote agent, with what picking the remote one means. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentRuntimeSection(
    view: AgentRuntimeView,
    onSelect: (remoteId: String?) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val local = stringResource(Res.string.agent_runs_on_model)
    val unlisted = view.unlistedId?.let { stringResource(Res.string.agent_remote_missing, it) }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdaptiveExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            AdaptiveOutlinedTextField(
                value = view.picked?.label ?: unlisted ?: local,
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(Res.string.agent_runs_on)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            )
            AdaptiveExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                AdaptiveDropdownMenuItem(
                    text = { Text(local) },
                    onClick = {
                        onSelect(null)
                        expanded = false
                    },
                )
                view.options.forEach { option ->
                    AdaptiveDropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            onSelect(option.id)
                            expanded = false
                        },
                    )
                }
                if (unlisted != null) {
                    AdaptiveDropdownMenuItem(text = { Text(unlisted) }, onClick = { expanded = false })
                }
            }
        }

        view.picked?.let { picked ->
            RemoteSummary(label = picked.label, summary = view.summary, onRetry = onRetry)
            Note(stringResource(Res.string.agent_remote_note))
            if (view.conflicts.isNotEmpty()) {
                val names = view.conflicts.map { stringResource(it.nameRes()) }.joinToString()
                val text = if (view.isSwitching) Res.string.agent_remote_clears else Res.string.agent_remote_refused
                Note(stringResource(text, names), isWarning = true)
            }
        }
        view.unlistedId?.let { Note(stringResource(Res.string.agent_remote_unlisted, it), isWarning = true) }
    }
}

@Composable
private fun RemoteSummary(label: String, summary: RemoteAgentSummary?, onRetry: () -> Unit) {
    when (summary) {
        null, RemoteAgentSummary.Loading -> Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AdaptiveCircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            Note(stringResource(Res.string.agent_remote_checking, label))
        }

        RemoteAgentSummary.Failed -> Column {
            Note(stringResource(Res.string.agent_remote_failed, label), isWarning = true)
            AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.agents_retry)) }
        }

        is RemoteAgentSummary.Loaded -> Column {
            val name = summary.name?.takeIf { it.isNotBlank() } ?: label
            Text(
                text = summary.host?.let { "$name ($it)" } ?: name,
                style = MaterialTheme.typography.bodyMedium,
            )
            summary.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Note(text: String, isWarning: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun RemoteConflict.nameRes(): StringResource = when (this) {
    RemoteConflict.TOOLS -> Res.string.label_tools
    RemoteConflict.SKILLS -> Res.string.label_skills
    RemoteConflict.ARTIFACTS -> Res.string.label_artifacts
    RemoteConflict.SUBAGENTS -> Res.string.label_subagents
    RemoteConflict.HANDOFFS -> Res.string.agent_remote_conflict_handoffs
    RemoteConflict.CHAIN -> Res.string.agent_remote_conflict_chain
}

/** Where other apps call this agent over A2A. They need an agent API key; the app itself never uses it. */
@Composable
fun AgentA2aAddress(address: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = stringResource(Res.string.agent_a2a_address), style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Text(text = address, style = MaterialTheme.typography.bodyMedium)
            }
            AdaptiveIconButton(onClick = onCopy) {
                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(Res.string.agent_a2a_address_copy))
            }
        }
        Note(stringResource(Res.string.agent_a2a_address_description))
    }
}
