package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventActors
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.ui.components.AdaptiveInputChip
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.VerbatimKeyboardOptions
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.feature.schedules.components.eventActorsLabel
import com.garfiec.librechat.feature.schedules.components.eventLimitHint
import com.garfiec.librechat.feature.schedules.components.eventLimitLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_actors_any_note
import com.garfiec.librechat.feature.schedules.resources.event_actors_undecided
import com.garfiec.librechat.feature.schedules.resources.event_actors_webhook
import com.garfiec.librechat.feature.schedules.resources.event_bots_note_github
import com.garfiec.librechat.feature.schedules.resources.event_bots_note_linear
import com.garfiec.librechat.feature.schedules.resources.event_editor_actors
import com.garfiec.librechat.feature.schedules.resources.event_editor_bots
import com.garfiec.librechat.feature.schedules.resources.event_editor_limits
import com.garfiec.librechat.feature.schedules.resources.event_editor_limits_note
import com.garfiec.librechat.feature.schedules.resources.event_field_conditions
import com.garfiec.librechat.feature.schedules.resources.event_limit_add
import com.garfiec.librechat.feature.schedules.resources.event_limit_remove
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftProblem
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import org.jetbrains.compose.resources.stringResource

/** Who may start a run, and what its events are limited to. */
@Composable
internal fun EventConditionsPage(
    uiState: EventEditorUiState,
    actions: EventEditorActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AdaptiveScaffold(
        modifier = modifier.imePadding(),
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, onBack),
                    title = BarTitle(stringResource(Res.string.event_field_conditions)),
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            ActorsField(uiState, actions)
            if (uiState.shape.bots) BotsField(uiState, actions)
            Limits(uiState, actions)
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ActorsField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val draft = uiState.draft
    Column {
        Text(stringResource(Res.string.event_editor_actors), style = MaterialTheme.typography.labelLarge)
        if (uiState.provider == EventProviders.WEBHOOK) {
            // Its events name nobody, so there is nothing to choose.
            Note(stringResource(Res.string.event_actors_webhook), modifier = Modifier.padding(top = 4.dp))
            return@Column
        }
        Column(Modifier.selectableGroup()) {
            uiState.actorChoices.forEach { rule ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = rule == draft.actors, role = Role.RadioButton) {
                            actions.onChange { it.copy(actors = rule) }
                        }
                        .padding(vertical = 12.dp),
                ) {
                    AdaptiveRadioButton(selected = rule == draft.actors, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(eventActorsLabel(rule, uiState.provider), style = MaterialTheme.typography.bodyMedium)
                        if (rule == EventActors.ANY && uiState.provider == EventProviders.GITHUB) {
                            Note(stringResource(Res.string.event_actors_any_note))
                        }
                    }
                }
            }
        }
        if (uiState.decidedActors?.contains(draft.actors) == false) {
            Note(stringResource(Res.string.event_actors_undecided), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun BotsField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val bots = uiState.draft.bots
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().toggleable(value = bots, role = Role.Switch) { on -> actions.onChange { it.copy(bots = on) } },
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(Res.string.event_editor_bots), style = MaterialTheme.typography.bodyLarge)
            Note(
                stringResource(
                    if (uiState.provider == EventProviders.LINEAR) Res.string.event_bots_note_linear else Res.string.event_bots_note_github,
                ),
            )
        }
        AdaptiveSwitch(checked = bots, onCheckedChange = null)
    }
}

@Composable
private fun Limits(uiState: EventEditorUiState, actions: EventEditorActions) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            Text(stringResource(Res.string.event_editor_limits), style = MaterialTheme.typography.labelLarge)
            Note(stringResource(Res.string.event_editor_limits_note))
        }
        uiState.shape.filters.forEach { limit ->
            val label = eventLimitLabel(limit) ?: return@forEach
            LimitField(limit, stringResource(label), uiState, actions)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LimitField(limit: String, label: String, uiState: EventEditorUiState, actions: EventEditorActions) {
    val typed = uiState.draft.typing[limit].orEmpty()
    val add = { actions.onChange { it.withTypedAdded(limit) } }
    Column {
        AdaptiveOutlinedTextField(
            value = typed,
            onValueChange = { text -> actions.onChange { it.copy(typing = it.typing + (limit to text)) } },
            label = { Text(label) },
            supportingText = eventLimitHint(limit)?.let { hint -> { Text(stringResource(hint)) } },
            trailingIcon = if (typed.isBlank()) {
                null
            } else {
                { AdaptiveTextButton(onClick = add) { Text(stringResource(Res.string.event_limit_add)) } }
            },
            singleLine = true,
            keyboardOptions = VerbatimKeyboardOptions.copy(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            modifier = Modifier.fillMaxWidth(),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            uiState.draft.limits[limit].orEmpty().forEach { value ->
                AdaptiveInputChip(
                    selected = true,
                    onClick = {
                        actions.onChange { it.copy(limits = it.limits + (limit to it.limits[limit].orEmpty() - value)) }
                    },
                    label = { Text(value) },
                    trailingIcon = {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(Res.string.event_limit_remove, value),
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
        }
        if (limit == EventLimit.REPOSITORIES) {
            Problem(EventDraftProblem.REPOSITORIES_MISSING, uiState)
            Problem(EventDraftProblem.REPOSITORY_FORMAT, uiState)
        }
        if (limit == EventLimit.TYPES) Problem(EventDraftProblem.TYPE_FORMAT, uiState)
    }
}
