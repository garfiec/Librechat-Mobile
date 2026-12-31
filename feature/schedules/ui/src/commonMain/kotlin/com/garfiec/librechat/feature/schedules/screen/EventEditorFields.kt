package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveInputChip
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.VerbatimKeyboardOptions
import com.garfiec.librechat.feature.schedules.components.eventProblemLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_limit_add
import com.garfiec.librechat.feature.schedules.resources.event_limit_remove
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftProblem
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import org.jetbrains.compose.resources.stringResource

/** Says what [problem] needs under its field once a save was refused; the first one scrolls into view. */
@Composable
internal fun Problem(problem: EventDraftProblem, uiState: EventEditorUiState) {
    if (!uiState.shows(problem)) return
    val requester = remember { BringIntoViewRequester() }
    val isFirst = uiState.problems.first() == problem
    LaunchedEffect(uiState.refusedSaves) { if (isFirst) requester.bringIntoView() }
    Note(
        eventProblemLabel(problem, uiState),
        modifier = Modifier.bringIntoViewRequester(requester).padding(top = 4.dp),
        color = MaterialTheme.colorScheme.error,
    )
}

internal fun EventEditorUiState.shows(problem: EventDraftProblem): Boolean = refusedSaves > 0 && problem in problems

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
}

/** Opens a page of the editor, with what is set there. */
@Composable
internal fun PageRow(title: String, summary: String, enabled: Boolean, onClick: () -> Unit) {
    AdaptiveCard(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Note(summary)
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** One of several choices; its rows go in a `selectableGroup`. */
@Composable
internal fun RadioChoice(text: String, selected: Boolean, onClick: () -> Unit, note: String? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 12.dp),
    ) {
        AdaptiveRadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            note?.let { Note(it) }
        }
    }
}

@Composable
internal fun SwitchRow(title: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.run { if (enabled) onSurface else onSurfaceVariant },
            )
            Note(note)
        }
        AdaptiveSwitch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** A field that adds what is typed to [values], each a chip that takes it off again. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.ValuesField(
    label: String,
    typed: String,
    values: List<String>,
    onType: (String) -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    hint: String? = null,
) {
    AdaptiveOutlinedTextField(
        value = typed,
        onValueChange = onType,
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        trailingIcon = if (typed.isBlank()) {
            null
        } else {
            { AdaptiveTextButton(onClick = onAdd) { Text(stringResource(Res.string.event_limit_add)) } }
        },
        singleLine = true,
        keyboardOptions = VerbatimKeyboardOptions.copy(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onAdd() }),
        modifier = Modifier.fillMaxWidth(),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { value ->
            AdaptiveInputChip(
                selected = true,
                onClick = { onRemove(value) },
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
}
