package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.grant.GrantChoice
import com.garfiec.librechat.core.ui.grant.RunGrantActions
import com.garfiec.librechat.core.ui.grant.RunGrantCopy
import com.garfiec.librechat.core.ui.grant.RunGrantSheet
import com.garfiec.librechat.feature.settings.resources.*
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.viewmodel.ApiKeyAgentOption
import com.garfiec.librechat.feature.settings.viewmodel.ApiKeyGrantUiState
import org.jetbrains.compose.resources.stringResource

/** What a key's MCP access sheet can ask of its owner. */
@Immutable
class ApiKeyGrantActions(
    val onDismiss: () -> Unit = {},
    val onRetryAgents: () -> Unit = {},
    val onSelectAgent: (String) -> Unit = {},
    val onHoursChange: (String) -> Unit = {},
    val onChoiceChange: (GrantChoice) -> Unit = {},
    val onConfirm: () -> Unit = {},
    val onRevoke: () -> Unit = {},
    val onReload: () -> Unit = {},
)

/**
 * "MCP access for this key" (web `ApiKeys/KeyGrant.tsx`): pick an agent the key could run, then grant
 * what a run started with the key may use of that agent's MCP servers and tools.
 */
@Composable
internal fun ApiKeyGrantSheet(grant: ApiKeyGrantUiState, actions: ApiKeyGrantActions) {
    RunGrantSheet(
        state = grant.consent,
        actions = RunGrantActions(
            onDismiss = actions.onDismiss,
            onHoursChange = actions.onHoursChange,
            onChoiceChange = actions.onChoiceChange,
            onConfirm = actions.onConfirm,
            onRevoke = actions.onRevoke,
            onReload = actions.onReload,
        ),
        copy = RunGrantCopy(
            title = stringResource(Res.string.api_key_grant_title),
            boundary = stringResource(Res.string.api_key_grant_boundary),
            changed = stringResource(Res.string.api_key_grant_changed),
            unsupported = stringResource(Res.string.api_key_grant_unsupported),
            confirmed = stringResource(Res.string.api_key_grant_confirmed),
            required = stringResource(Res.string.api_key_grant_required),
        ),
        header = { AgentPicker(grant, actions) },
    )
}

@Composable
internal fun AgentPicker(grant: ApiKeyGrantUiState, actions: ApiKeyGrantActions) {
    val agents = grant.agents
    val note = MaterialTheme.typography.bodyMedium
    val noteColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(grant.keyName, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        when {
            agents == null && grant.agentsLoading -> Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                AdaptiveCircularProgressIndicator()
            }
            agents == null && grant.agentsFailed -> {
                Text(stringResource(Res.string.api_key_grant_agents_error), style = note)
                AdaptiveOutlinedButton(onClick = actions.onRetryAgents) { Text(stringResource(Res.string.action_retry)) }
            }
            agents.isNullOrEmpty() -> Text(stringResource(Res.string.api_key_grant_no_agents), style = note, color = noteColor)
            else -> {
                AgentDropdown(
                    agents = agents,
                    selectedId = grant.selectedAgentId,
                    enabled = grant.consent?.isWriting != true,
                    onSelect = actions.onSelectAgent,
                )
                if (grant.selectedAgentId == null) {
                    Text(stringResource(Res.string.api_key_grant_choose_agent), style = note, color = noteColor)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentDropdown(
    agents: List<ApiKeyAgentOption>,
    selectedId: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    AdaptiveExposedDropdownMenuBox(
        expanded = expanded && enabled,
        onExpandedChange = { expanded = it && enabled },
        modifier = Modifier.fillMaxWidth(),
    ) {
        AdaptiveOutlinedTextField(
            value = agents.firstOrNull { it.id == selectedId }?.label.orEmpty(),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            label = { Text(stringResource(Res.string.api_key_grant_agent)) },
            placeholder = { Text(stringResource(Res.string.api_key_grant_select_agent)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        AdaptiveExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            agents.forEach { agent ->
                AdaptiveDropdownMenuItem(
                    text = { Text(agent.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        expanded = false
                        if (agent.id != selectedId) onSelect(agent.id)
                    },
                )
            }
        }
    }
}
