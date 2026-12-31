package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventGroup
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownField
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.schedules.components.eventGroupLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_delivery
import com.garfiec.librechat.feature.schedules.resources.event_error_project_not_offered
import com.garfiec.librechat.feature.schedules.resources.event_field_chats
import com.garfiec.librechat.feature.schedules.resources.event_group_note
import com.garfiec.librechat.feature.schedules.resources.event_group_only
import com.garfiec.librechat.feature.schedules.resources.event_kept_workspaces
import com.garfiec.librechat.feature.schedules.resources.event_only_title
import com.garfiec.librechat.feature.schedules.resources.event_project_none
import com.garfiec.librechat.feature.schedules.resources.event_project_note
import com.garfiec.librechat.feature.schedules.resources.event_reply_across
import com.garfiec.librechat.feature.schedules.resources.event_reply_note
import com.garfiec.librechat.feature.schedules.resources.event_reply_note_linear
import com.garfiec.librechat.feature.schedules.resources.event_reply_nowhere
import com.garfiec.librechat.feature.schedules.resources.event_reply_title
import com.garfiec.librechat.feature.schedules.resources.event_watch_note
import com.garfiec.librechat.feature.schedules.resources.event_watch_title
import com.garfiec.librechat.feature.schedules.resources.event_window_across
import com.garfiec.librechat.feature.schedules.resources.event_window_across_note
import com.garfiec.librechat.feature.schedules.resources.event_window_note
import com.garfiec.librechat.feature.schedules.resources.event_window_title
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_choose
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_none
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_note
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_remove
import com.garfiec.librechat.feature.schedules.resources.schedule_project
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftProblem
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import org.jetbrains.compose.resources.stringResource

/** Whether the connection, or what is already set, leaves anything to choose on [EventDeliveryPage]. */
internal val EventEditorUiState.offersDelivery: Boolean
    get() = !shape.groups.isNullOrEmpty() || shape.window || shape.reply != null || shape.watch || offersProject || workspaces.isOffered

/** Which chats the runs land in, and where their answers go. */
@Composable
internal fun EventDeliveryPage(
    uiState: EventEditorUiState,
    actions: EventEditorActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = uiState.shape
    EditorPage(stringResource(Res.string.event_delivery), onBack, modifier) {
        shape.groups?.takeIf { it.isNotEmpty() }?.let { GroupField(it, uiState, actions) }
        if (shape.window) WindowField(uiState, actions)
        shape.reply?.let { ReplyField(canReply = it, uiState, actions) }
        if (shape.watch) {
            SwitchRow(
                title = stringResource(Res.string.event_watch_title),
                note = stringResource(Res.string.event_watch_note),
                checked = uiState.draft.watch,
                onChange = { on -> actions.onChange { it.copy(watch = on) } },
            )
        }
        if (uiState.offersProject) ProjectField(uiState, actions)
        if (uiState.workspaces.isOffered) WorkspacesField(uiState, actions)
    }
}

@Composable
private fun GroupField(groups: List<String>, uiState: EventEditorUiState, actions: EventEditorActions) {
    val draft = uiState.draft
    Column {
        Text(stringResource(Res.string.event_field_chats), style = MaterialTheme.typography.labelLarge)
        Column(Modifier.selectableGroup()) {
            groups.forEach { by ->
                RadioChoice(
                    text = eventGroupLabel(by, uiState.provider),
                    selected = by == draft.groupBy,
                    onClick = { actions.onChange { it.copy(groupBy = by) } },
                    note = stringResource(Res.string.event_group_note).takeIf { by == EventGroup.ITEM },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        SwitchRow(
            title = stringResource(Res.string.event_only_title),
            note = stringResource(Res.string.event_group_only),
            checked = draft.onlyContinues,
            onChange = { on -> actions.onChange { it.copy(onlyContinues = on) } },
        )
    }
}

@Composable
private fun WindowField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val draft = uiState.draft
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            AdaptiveOutlinedTextField(
                value = draft.wait,
                onValueChange = { typed -> actions.onChange { it.copy(wait = typed) } },
                label = { Text(stringResource(Res.string.event_window_title)) },
                supportingText = { Text(stringResource(Res.string.event_window_note)) },
                isError = uiState.shows(EventDraftProblem.WAIT),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
            Problem(EventDraftProblem.WAIT, uiState)
        }
        if (uiState.shape.groupWindow && EventGroup.canGatherAcross(draft.groupBy)) {
            SwitchRow(
                title = stringResource(Res.string.event_window_across),
                note = stringResource(Res.string.event_window_across_note),
                checked = draft.isGatheringAcross,
                onChange = { on -> actions.onChange { it.copy(gathersAcross = on) } },
                enabled = draft.canGatherAcross,
            )
        }
    }
}

@Composable
private fun ReplyField(canReply: Boolean, uiState: EventEditorUiState, actions: EventEditorActions) {
    val draft = uiState.draft
    SwitchRow(
        title = stringResource(Res.string.event_reply_title),
        note = stringResource(
            when {
                !canReply -> Res.string.event_reply_nowhere
                draft.isGatheringAcross -> Res.string.event_reply_across
                uiState.provider == EventProviders.LINEAR -> Res.string.event_reply_note_linear
                else -> Res.string.event_reply_note
            },
        ),
        checked = draft.replies,
        onChange = { on -> actions.onChange { it.withReply(on) } },
        // One that is on can always be taken off.
        enabled = draft.replies || (canReply && !draft.isGatheringAcross),
    )
}

@Composable
private fun ProjectField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val chosen = uiState.draft.projectId
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AdaptiveDropdownField(
            value = eventProjectLabel(chosen, uiState.projects),
            label = stringResource(Res.string.schedule_project),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Option(
                text = stringResource(Res.string.event_project_none),
                onClick = { actions.onChange { it.copy(projectId = null) } },
                selected = chosen == null,
            )
            if (uiState.canPickProject) {
                uiState.projects.orEmpty().forEach { project ->
                    Option(
                        text = project.name,
                        onClick = { actions.onChange { it.copy(projectId = project.id) } },
                        selected = project.id == chosen,
                    )
                }
            }
        }
        Note(
            stringResource(
                if (uiState.shape.projectSelection) Res.string.event_project_note else Res.string.event_error_project_not_offered,
            ),
        )
    }
}

@Composable
private fun WorkspacesField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val chosen = uiState.draft.workspaces
    Column {
        Text(stringResource(Res.string.event_kept_workspaces), style = MaterialTheme.typography.labelLarge)
        Text(
            uiState.workspaces.labels(chosen).joinToString(", ").ifEmpty { stringResource(Res.string.event_workspaces_none) },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        Note(stringResource(Res.string.event_workspaces_note))
        Row {
            AdaptiveTextButton(onClick = actions.workspaces.onOpen) { Text(stringResource(Res.string.event_workspaces_choose)) }
            if (chosen.isNotEmpty()) {
                AdaptiveTextButton(onClick = { actions.onChange { it.copy(workspaces = emptyList()) } }) {
                    Text(stringResource(Res.string.event_workspaces_remove))
                }
            }
        }
    }
}
