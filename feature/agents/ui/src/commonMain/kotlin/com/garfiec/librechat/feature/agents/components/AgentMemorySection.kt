package com.garfiec.librechat.feature.agents.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.feature.agents.resources.*
import com.garfiec.librechat.feature.agents.resources.Res
import com.garfiec.librechat.feature.agents.viewmodel.AgentMemoryChoice
import com.garfiec.librechat.feature.agents.viewmodel.MEMORY_SCOPE_AGENT
import com.garfiec.librechat.feature.agents.viewmodel.MEMORY_SCOPE_USER
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the agent does with memories, and where they are kept. [choice] null: the owner chose nothing yet. */
@Composable
fun AgentMemorySection(
    choice: AgentMemoryChoice?,
    scope: String?,
    onChoiceChange: (AgentMemoryChoice) -> Unit,
    onScopeChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = stringResource(Res.string.agent_memory_title), style = MaterialTheme.typography.titleSmall)
        Text(
            text = stringResource(if (choice == null) Res.string.agent_memory_unset else Res.string.agent_memory_info),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.selectableGroup()) {
            AgentMemoryChoice.entries.forEach { option ->
                val (title, description) = option.textRes()
                ChoiceRow(title, description, selected = option == choice, onClick = { onChoiceChange(option) })
            }
        }
        // An agent that gets no memories keeps none.
        if (choice != AgentMemoryChoice.NONE) {
            Text(
                text = stringResource(Res.string.agent_memory_scope_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 8.dp),
            )
            Column(modifier = Modifier.selectableGroup()) {
                ChoiceRow(
                    title = Res.string.agent_memory_scope_user,
                    description = Res.string.agent_memory_scope_user_description,
                    selected = scope != MEMORY_SCOPE_AGENT,
                    onClick = { onScopeChange(MEMORY_SCOPE_USER) },
                )
                ChoiceRow(
                    title = Res.string.agent_memory_scope_agent,
                    description = Res.string.agent_memory_scope_agent_description,
                    selected = scope == MEMORY_SCOPE_AGENT,
                    onClick = { onScopeChange(MEMORY_SCOPE_AGENT) },
                )
            }
        }
    }
}

private fun AgentMemoryChoice.textRes(): Pair<StringResource, StringResource> = when (this) {
    AgentMemoryChoice.UPDATE -> Res.string.agent_memory_update to Res.string.agent_memory_update_description
    AgentMemoryChoice.READ -> Res.string.agent_memory_read to Res.string.agent_memory_read_description
    AgentMemoryChoice.NONE -> Res.string.agent_memory_none to Res.string.agent_memory_none_description
}

@Composable
private fun ChoiceRow(title: StringResource, description: StringResource, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AdaptiveRadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
