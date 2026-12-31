package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventComparison
import com.garfiec.librechat.core.model.events.EventCondition
import com.garfiec.librechat.core.model.events.EventField
import com.garfiec.librechat.core.model.events.EventFieldType
import com.garfiec.librechat.core.model.events.EventFields
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownField
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.VerbatimKeyboardOptions
import com.garfiec.librechat.feature.schedules.components.eventComparisonLabel
import com.garfiec.librechat.feature.schedules.components.eventDetailLabel
import com.garfiec.librechat.feature.schedules.components.eventValueLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_condition_add
import com.garfiec.librechat.feature.schedules.resources.event_condition_comparison
import com.garfiec.librechat.feature.schedules.resources.event_condition_field
import com.garfiec.librechat.feature.schedules.resources.event_condition_like_hint
import com.garfiec.librechat.feature.schedules.resources.event_condition_number
import com.garfiec.librechat.feature.schedules.resources.event_condition_remove
import com.garfiec.librechat.feature.schedules.resources.event_condition_value
import com.garfiec.librechat.feature.schedules.resources.event_conditions_kept
import com.garfiec.librechat.feature.schedules.resources.event_conditions_limit
import com.garfiec.librechat.feature.schedules.resources.event_conditions_match
import com.garfiec.librechat.feature.schedules.resources.event_conditions_match_all
import com.garfiec.librechat.feature.schedules.resources.event_conditions_match_any
import com.garfiec.librechat.feature.schedules.resources.event_conditions_more
import com.garfiec.librechat.feature.schedules.resources.event_conditions_more_note
import com.garfiec.librechat.feature.schedules.resources.event_conditions_pick_events
import com.garfiec.librechat.feature.schedules.resources.event_problem_condition_uncarried
import com.garfiec.librechat.feature.schedules.resources.event_problem_condition_value
import com.garfiec.librechat.feature.schedules.resources.event_workspaces_choose
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftProblem
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import org.jetbrains.compose.resources.stringResource

/** What an event's own details have to be. */
@Composable
internal fun ConditionsField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val draft = uiState.draft
    val details = EventFields.testable(draft.events)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Column {
            Text(stringResource(Res.string.event_conditions_more), style = MaterialTheme.typography.labelLarge)
            Note(stringResource(Res.string.event_conditions_more_note))
        }
        if (draft.ruleCount > 1) MatchField(draft.matchesAny, actions)
        val problems = draft.conditionProblems()
        draft.conditions.forEachIndexed { index, condition ->
            ConditionCard(
                number = index + 1,
                condition = condition,
                details = details,
                // An unfinished one is only wrong once it is saved.
                problem = problems[index].takeIf {
                    if (it == EventDraftProblem.CONDITION_UNCARRIED) draft.events.isNotEmpty() else uiState.refusedSaves > 0
                },
                onChange = { next ->
                    actions.onChange {
                        it.copy(conditions = it.conditions.mapIndexed { i, old -> if (i == index) next else old })
                    }
                },
                onRemove = { actions.onChange { it.copy(conditions = it.conditions.filterIndexed { i, _ -> i != index }) } },
            )
        }
        if (draft.keptRules.isNotEmpty()) Note(stringResource(Res.string.event_conditions_kept, draft.keptRules.size))
        when {
            details.isEmpty() -> Note(stringResource(Res.string.event_conditions_pick_events))
            draft.ruleCount >= uiState.conditionLimit ->
                Note(stringResource(Res.string.event_conditions_limit, uiState.conditionLimit))
            else -> AdaptiveOutlinedButton(
                onClick = { actions.onChange { it.copy(conditions = it.conditions + EventCondition.on(details.first())) } },
            ) { Text(stringResource(Res.string.event_condition_add)) }
        }
    }
}

@Composable
private fun MatchField(matchesAny: Boolean, actions: EventEditorActions) {
    Column(Modifier.selectableGroup()) {
        Text(stringResource(Res.string.event_conditions_match), style = MaterialTheme.typography.labelLarge)
        listOf(false to Res.string.event_conditions_match_all, true to Res.string.event_conditions_match_any).forEach { (any, label) ->
            RadioChoice(
                text = stringResource(label),
                selected = matchesAny == any,
                onClick = { actions.onChange { it.copy(matchesAny = any) } },
            )
        }
    }
}

@Composable
private fun ConditionCard(
    number: Int,
    condition: EventCondition,
    details: List<EventField>,
    problem: EventDraftProblem?,
    onChange: (EventCondition) -> Unit,
    onRemove: () -> Unit,
) {
    val field = EventFields.named(condition.field) ?: return
    AdaptiveCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.event_condition_number, number),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                AdaptiveIconButton(onClick = onRemove) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.event_condition_remove, number))
                }
            }
            AdaptiveDropdownField(
                value = eventDetailLabel(condition.field),
                label = stringResource(Res.string.event_condition_field),
                modifier = Modifier.fillMaxWidth(),
            ) {
                details.forEach { detail ->
                    Option(
                        text = eventDetailLabel(detail.name),
                        onClick = { if (detail.name != condition.field) onChange(EventCondition.on(detail)) },
                        selected = detail.name == condition.field,
                    )
                }
            }
            AdaptiveDropdownField(
                value = eventComparisonLabel(condition.comparison),
                label = stringResource(Res.string.event_condition_comparison),
                modifier = Modifier.fillMaxWidth(),
            ) {
                field.type.comparisons.forEach { comparison ->
                    Option(
                        text = eventComparisonLabel(comparison),
                        onClick = { onChange(condition.comparedBy(comparison)) },
                        selected = comparison == condition.comparison,
                    )
                }
            }
            if (!EventComparison.takesNoValue(condition.comparison)) ValueField(field, condition, onChange)
            problem?.let {
                Note(
                    if (it == EventDraftProblem.CONDITION_UNCARRIED) {
                        stringResource(Res.string.event_problem_condition_uncarried, eventDetailLabel(condition.field))
                    } else {
                        stringResource(Res.string.event_problem_condition_value)
                    },
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.ValueField(field: EventField, condition: EventCondition, onChange: (EventCondition) -> Unit) {
    val label = stringResource(Res.string.event_condition_value)
    val takesList = EventComparison.takesList(condition.comparison)
    when {
        field.type == EventFieldType.CHOICE && takesList -> ChoiceChips(field, condition, onChange)
        field.type == EventFieldType.CHOICE || field.type == EventFieldType.YES_NO -> AdaptiveDropdownField(
            value = if (condition.value.isEmpty()) "" else eventValueLabel(field.name, condition.value),
            label = label,
            placeholder = stringResource(Res.string.event_workspaces_choose),
            modifier = Modifier.fillMaxWidth(),
        ) {
            val values = if (field.type == EventFieldType.CHOICE) field.values else listOf(true.toString(), false.toString())
            values.forEach { value ->
                Option(
                    text = eventValueLabel(field.name, value),
                    onClick = { onChange(condition.copy(value = value)) },
                    selected = value == condition.value,
                )
            }
        }
        takesList -> ValuesField(
            label = label,
            typed = condition.value,
            values = condition.values,
            onType = { onChange(condition.copy(value = it.take(EventFields.VALUE_MAX_LENGTH))) },
            onAdd = { onChange(condition.withTypedAdded()) },
            onRemove = { onChange(condition.copy(values = condition.values - it)) },
        )
        else -> AdaptiveOutlinedTextField(
            value = condition.value,
            onValueChange = { onChange(condition.copy(value = it.take(EventFields.VALUE_MAX_LENGTH))) },
            label = { Text(label) },
            supportingText = if (condition.comparison == EventComparison.LIKE) {
                { Text(stringResource(Res.string.event_condition_like_hint)) }
            } else {
                null
            },
            singleLine = true,
            keyboardOptions = if (field.type == EventFieldType.NUMBER) {
                KeyboardOptions(keyboardType = KeyboardType.Decimal)
            } else {
                VerbatimKeyboardOptions
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceChips(field: EventField, condition: EventCondition, onChange: (EventCondition) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (field.values + condition.values).distinct().forEach { value ->
            val isOn = value in condition.values
            AdaptiveFilterChip(
                selected = isOn,
                onClick = { onChange(condition.copy(values = condition.values.run { if (isOn) minus(value) else plus(value) })) },
                label = { Text(eventValueLabel(field.name, value)) },
            )
        }
    }
}
