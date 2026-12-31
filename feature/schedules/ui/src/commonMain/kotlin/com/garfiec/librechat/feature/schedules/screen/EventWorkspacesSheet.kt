package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCheckbox
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.chat.components.MachineSection
import com.garfiec.librechat.feature.chat.components.RadioRow
import com.garfiec.librechat.feature.chat.resources.code_machine
import com.garfiec.librechat.feature.chat.resources.code_workspace_refresh
import com.garfiec.librechat.feature.chat.viewmodel.CodeCheckoutMode
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_kept_workspaces
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_additional
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_empty
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_use
import com.garfiec.librechat.feature.schedules.viewmodel.EventAdditionalWorkspace
import com.garfiec.librechat.feature.schedules.viewmodel.EventWorkspacesSheet
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.feature.chat.resources.Res as ChatRes

class EventWorkspaceActions(
    val onOpen: () -> Unit = {},
    val onUse: () -> Unit = {},
    val onClose: () -> Unit = {},
    /** Shows a machine nothing is picked on yet. */
    val onBrowse: (machineId: String) -> Unit = {},
    val onSelect: (environmentId: String, workspaceId: String) -> Unit = { _, _ -> },
    val onSetCheckout: (environmentId: String, mode: CodeCheckoutMode) -> Unit = { _, _ -> },
    val onSetAdditional: (environmentId: String, workspaceId: String, on: Boolean) -> Unit = { _, _, _ -> },
    val onRefresh: () -> Unit = {},
)

/** Picks the workspaces new chats start with. Nothing changes until they are taken over. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EventWorkspacesSheet(sheet: EventWorkspacesSheet, actions: EventWorkspaceActions) {
    AdaptiveModalBottomSheet(onDismissRequest = actions.onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                stringResource(Res.string.event_kept_workspaces),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            if (sheet.machines.isEmpty() && sheet.sections.isEmpty()) {
                Note(stringResource(Res.string.event_workspaces_empty), modifier = Modifier.padding(horizontal = 24.dp))
            }
            if (sheet.machines.isNotEmpty()) {
                AdaptiveSectionHeader(stringResource(ChatRes.string.code_machine), horizontalInset = 24.dp)
                sheet.machines.forEach {
                    RadioRow(title = it.name, subtitle = null, selected = it.selected, onClick = { actions.onBrowse(it.id) })
                }
            }
            sheet.sections.forEach { section ->
                MachineSection(section.machine, onSelect = actions.onSelect, onSetCheckout = actions.onSetCheckout)
                if (section.additional.isNotEmpty()) {
                    Text(
                        stringResource(Res.string.event_workspaces_additional),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
                    )
                    section.additional.forEach { workspace ->
                        AdditionalRow(workspace) { on -> actions.onSetAdditional(section.machine.id, workspace.id, on) }
                    }
                }
            }
            AdaptiveTextButton(onClick = actions.onRefresh, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(stringResource(ChatRes.string.code_workspace_refresh))
            }
            AdaptiveButton(
                onClick = actions.onUse,
                enabled = sheet.canApply,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            ) { Text(stringResource(Res.string.event_workspaces_use)) }
        }
    }
}

@Composable
private fun AdditionalRow(workspace: EventAdditionalWorkspace, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = workspace.isOn, enabled = workspace.canChange, role = Role.Checkbox, onValueChange = onChange)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        AdaptiveCheckbox(checked = workspace.isOn, onCheckedChange = null, enabled = workspace.canChange)
        Spacer(Modifier.width(12.dp))
        Text(workspace.name, style = MaterialTheme.typography.bodyMedium)
    }
}
