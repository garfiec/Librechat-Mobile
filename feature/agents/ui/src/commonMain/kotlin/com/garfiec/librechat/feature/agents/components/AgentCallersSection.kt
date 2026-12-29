package com.garfiec.librechat.feature.agents.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.garfiec.librechat.feature.agents.resources.*
import com.garfiec.librechat.feature.agents.resources.Res
import org.jetbrains.compose.resources.stringResource

/** What people who use the agent may change. Null is a switch the owner never touched: it shows the default, on. */
@Composable
fun AgentCallersSection(
    allowParameterOverrides: Boolean?,
    allowCallerInstructions: Boolean?,
    onAllowParameterOverridesChange: (Boolean) -> Unit,
    onAllowCallerInstructionsChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(text = stringResource(Res.string.agent_callers_title), style = MaterialTheme.typography.titleSmall)
        CapabilityToggle(
            label = stringResource(Res.string.agent_callers_parameters),
            description = stringResource(Res.string.agent_callers_parameters_description),
            checked = allowParameterOverrides ?: CALLER_DEFAULT,
            onCheckedChange = onAllowParameterOverridesChange,
        )
        CapabilityToggle(
            label = stringResource(Res.string.agent_callers_instructions),
            description = stringResource(Res.string.agent_callers_instructions_description),
            checked = allowCallerInstructions ?: CALLER_DEFAULT,
            onCheckedChange = onAllowCallerInstructionsChange,
        )
    }
}

/** MIRRORED from upstream `CALLER_DEFAULTS` (scripts/mirrors.json): the server allows both. */
private const val CALLER_DEFAULT = true
