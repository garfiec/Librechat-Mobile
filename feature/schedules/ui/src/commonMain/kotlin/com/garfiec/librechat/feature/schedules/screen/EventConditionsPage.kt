package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventActors
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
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
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftProblem
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import org.jetbrains.compose.resources.stringResource

/** Who may start a run, what its events are limited to, and what they have to say. */
@Composable
internal fun EventConditionsPage(
    uiState: EventEditorUiState,
    actions: EventEditorActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EditorPage(stringResource(Res.string.event_field_conditions), onBack, modifier) {
        ActorsField(uiState, actions)
        if (uiState.shape.bots) BotsField(uiState, actions)
        Limits(uiState, actions)
        if (uiState.shape.conditions) ConditionsField(uiState, actions)
    }
}

/** A page of the editor's own, over its form. */
@Composable
internal fun EditorPage(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    AdaptiveScaffold(
        modifier = modifier.imePadding(),
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, onBack),
                    title = BarTitle(title),
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            content()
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
                RadioChoice(
                    text = eventActorsLabel(rule, uiState.provider),
                    selected = rule == draft.actors,
                    onClick = { actions.onChange { it.copy(actors = rule) } },
                    note = stringResource(Res.string.event_actors_any_note)
                        .takeIf { rule == EventActors.ANY && uiState.provider == EventProviders.GITHUB },
                )
            }
        }
        if (uiState.decidedActors?.contains(draft.actors) == false) {
            Note(stringResource(Res.string.event_actors_undecided), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun BotsField(uiState: EventEditorUiState, actions: EventEditorActions) = SwitchRow(
    title = stringResource(Res.string.event_editor_bots),
    note = stringResource(
        if (uiState.provider == EventProviders.LINEAR) Res.string.event_bots_note_linear else Res.string.event_bots_note_github,
    ),
    checked = uiState.draft.bots,
    onChange = { on -> actions.onChange { it.copy(bots = on) } },
)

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

@Composable
private fun LimitField(limit: String, label: String, uiState: EventEditorUiState, actions: EventEditorActions) {
    Column {
        ValuesField(
            label = label,
            typed = uiState.draft.typing[limit].orEmpty(),
            values = uiState.draft.limits[limit].orEmpty(),
            onType = { text -> actions.onChange { it.copy(typing = it.typing + (limit to text)) } },
            onAdd = { actions.onChange { it.withTypedAdded(limit) } },
            onRemove = { value -> actions.onChange { it.copy(limits = it.limits + (limit to it.limits[limit].orEmpty() - value)) } },
            hint = eventLimitHint(limit)?.let { stringResource(it) },
        )
        if (limit == EventLimit.REPOSITORIES) {
            Problem(EventDraftProblem.REPOSITORIES_MISSING, uiState)
            Problem(EventDraftProblem.REPOSITORY_FORMAT, uiState)
        }
        if (limit == EventLimit.TYPES) Problem(EventDraftProblem.TYPE_FORMAT, uiState)
    }
}
