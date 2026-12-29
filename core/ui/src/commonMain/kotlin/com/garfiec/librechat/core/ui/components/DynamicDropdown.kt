package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.param_unset
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.ui.tooling.preview.Preview

/** Labeled dropdown selector: an [AdaptiveDropdownField] under its label and [description].
 *  Pass [optionLabels] to override display text per option (e.g. "" → "Unset"). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DynamicDropdown(
    label: String,
    selectedValue: String,
    options: List<String>,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    optionLabels: Map<String, String>? = null,
) {
    val unsetLabel = stringResource(Res.string.param_unset)
    val labelFor: (String) -> String = { option ->
        optionLabels?.get(option) ?: option.ifEmpty { unsetLabel }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
        )
        if (description != null) {
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        AdaptiveDropdownField(value = labelFor(selectedValue)) {
            options.forEach { option ->
                Option(text = labelFor(option), onClick = { onValueChange(option) }, selected = option == selectedValue)
            }
        }
    }
}

@Preview
@Composable
private fun DynamicDropdownPreview() {
    var selected by remember { mutableStateOf("gpt-4") }
    DynamicDropdown(
        label = "Model",
        selectedValue = selected,
        options = listOf("gpt-4", "gpt-3.5-turbo", "claude-3-opus"),
        onValueChange = { selected = it },
        description = "Select the model to use.",
    )
}
