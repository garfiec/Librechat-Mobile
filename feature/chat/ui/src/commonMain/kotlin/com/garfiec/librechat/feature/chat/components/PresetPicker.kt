package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.ListDragSelection
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.dragSelectExclude
import com.garfiec.librechat.core.ui.components.dragSelectRow
import com.garfiec.librechat.core.ui.components.listDragSelection
import com.garfiec.librechat.core.ui.components.rememberListDragSelection
import com.garfiec.librechat.feature.chat.model.PresetDisplayData
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.settings.resources.dialog_delete_preset_message
import com.garfiec.librechat.feature.settings.resources.dialog_title_delete_preset
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.feature.settings.resources.Res as SettingsRes

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetPicker(
    presets: List<PresetDisplayData>,
    onPresetSelect: (PresetDisplayData) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onEditPreset: (PresetDisplayData) -> Unit = {},
    onDeletePreset: (PresetDisplayData) -> Unit = {},
    loadFailed: Boolean = false,
    onRetry: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState()
    var pendingDelete by remember { mutableStateOf<PresetDisplayData?>(null) }

    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { LowProfileDragHandle() },
        sheetState = sheetState,
        modifier = modifier,
    ) {
        val dragSelection = rememberListDragSelection()
        // The rows run edge to edge and pad themselves, so the drag highlight has room around their text.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .listDragSelection(dragSelection, holdOnly = true),
        ) {
            Text(
                text = stringResource(Res.string.select_preset),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )

            if (presets.isEmpty() && loadFailed) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.presets_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.retry)) }
                }
            } else if (presets.isEmpty()) {
                Text(
                    text = stringResource(Res.string.no_presets_saved),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    itemsIndexed(
                        presets,
                        key = { index, preset -> preset.presetId?.let { "id:$it" } ?: "idx:$index" },
                        contentType = { _, _ -> "preset" },
                    ) { _, preset ->
                        PresetItem(
                            preset = preset,
                            onClick = { onPresetSelect(preset) },
                            onEdit = { onEditPreset(preset) },
                            onDelete = { pendingDelete = preset },
                            dragSelection = dragSelection,
                        )
                        AdaptiveDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    pendingDelete?.let { preset ->
        AdaptiveAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(SettingsRes.string.dialog_title_delete_preset)) },
            text = {
                Text(
                    text = stringResource(SettingsRes.string.dialog_delete_preset_message, preset.title),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                AdaptiveTextButton(onClick = {
                    onDeletePreset(preset)
                    pendingDelete = null
                }) {
                    Text(text = stringResource(Res.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                AdaptiveTextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetItem(
    preset: PresetDisplayData,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    dragSelection: ListDragSelection,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .dragSelectRow(dragSelection, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = preset.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val endpointLabel = preset.endpointLabel
                if (endpointLabel != null) {
                    Text(
                        text = endpointLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val model = preset.model
                if (model != null) {
                    Text(
                        text = model,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        AdaptiveIconButton(
            onClick = onEdit,
            modifier = Modifier.size(36.dp).dragSelectExclude(dragSelection),
        ) {
            Icon(
                imageVector = Icons.Default.Edit,
                contentDescription = stringResource(Res.string.cd_edit_preset, preset.title),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }

        AdaptiveIconButton(
            onClick = onDelete,
            modifier = Modifier.size(36.dp).dragSelectExclude(dragSelection),
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = stringResource(Res.string.cd_delete_preset, preset.title),
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
