package com.garfiec.librechat.feature.agents.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.feature.agents.resources.Res
import com.garfiec.librechat.feature.agents.resources.agent_automations
import com.garfiec.librechat.feature.agents.resources.agent_automations_events
import com.garfiec.librechat.feature.agents.resources.agent_automations_note
import com.garfiec.librechat.feature.agents.resources.agent_automations_schedules
import com.garfiec.librechat.feature.agents.resources.agent_scheduled_chats
import com.garfiec.librechat.feature.agents.viewmodel.AgentAutomationsUiState
import org.jetbrains.compose.resources.stringResource

/** The way into the user's own automations that run this agent. Nothing where the server offers none. */
@Composable
fun AgentAutomationsSection(uiState: AgentAutomationsUiState, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    if (!uiState.offersSchedules && !uiState.offersEvents) return
    val counts = listOfNotNull(
        uiState.schedules?.takeIf { it > 0 }?.let { stringResource(Res.string.agent_automations_schedules, it) },
        uiState.events?.takeIf { it > 0 }?.let { stringResource(Res.string.agent_automations_events, it) },
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(if (uiState.offersEvents) Res.string.agent_automations else Res.string.agent_scheduled_chats),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = counts.joinToString(" · ").ifEmpty { stringResource(Res.string.agent_automations_note) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}
