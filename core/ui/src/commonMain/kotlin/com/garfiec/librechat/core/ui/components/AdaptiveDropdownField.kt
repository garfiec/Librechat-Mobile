package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.glass.GlassControlColors
import com.garfiec.librechat.core.ui.glass.GlassDefaults
import com.garfiec.librechat.core.ui.theme.isLiquidGlass
import com.garfiec.librechat.core.ui.theme.themeShapes

/** The menu of an [AdaptiveDropdownField]: call [Option] for each choice. */
@Stable
class DropdownFieldScope internal constructor(private val close: () -> Unit) {
    /** One choice; picking it closes the menu. Liquid Glass ticks the [selected] one. */
    @Composable
    fun Option(
        text: String,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        selected: Boolean = false,
        enabled: Boolean = true,
        maxLines: Int = Int.MAX_VALUE,
        trailingIcon: @Composable (() -> Unit)? = null,
    ) {
        val ticked = selected && isLiquidGlass
        AdaptiveDropdownMenuItem(
            text = { Text(text, maxLines = maxLines, overflow = TextOverflow.Ellipsis) },
            onClick = {
                close()
                onClick()
            },
            modifier = modifier,
            enabled = enabled,
            trailingIcon = if (ticked) {
                {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        trailingIcon?.invoke()
                        Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            } else {
                trailingIcon
            },
        )
    }
}

/**
 * Picks one of a list of options. Material: a read-only outlined field over an M3 exposed dropdown
 * menu as wide as it. Liquid Glass: an iOS value row, [label] on one side and [value] with the
 * up-down chevron on the other, opening the glass menu.
 *
 * [placeholder] shows while [value] is empty.
 */
@Composable
fun AdaptiveDropdownField(
    value: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    leadingIcon: @Composable (() -> Unit)? = null,
    options: @Composable DropdownFieldScope.() -> Unit,
) {
    if (isLiquidGlass) {
        GlassDropdownField(value, label, placeholder, enabled, singleLine, leadingIcon, modifier, options)
    } else {
        // Rebuilt, not moved, when the window switches between the phone and sidebar layouts: a used
        // anchor field moved with the nav display is left half-attached, and measuring it crashes.
        key(windowUsesSidebarLayout()) {
            MaterialDropdownField(value, label, placeholder, enabled, singleLine, leadingIcon, modifier, options)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaterialDropdownField(
    value: String,
    label: String?,
    placeholder: String?,
    enabled: Boolean,
    singleLine: Boolean,
    leadingIcon: @Composable (() -> Unit)?,
    modifier: Modifier = Modifier,
    options: @Composable DropdownFieldScope.() -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val scope = remember { DropdownFieldScope(close = { open = false }) }
    val expanded = open && enabled
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { open = it && enabled },
        modifier = modifier.fillMaxWidth(),
    ) {
        AdaptiveOutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            singleLine = singleLine,
            label = label?.let { { Text(it) } },
            placeholder = placeholder?.let { { Text(it) } },
            leadingIcon = leadingIcon,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { open = false },
            shape = themeShapes().menu,
        ) { scope.options() }
    }
}

@Composable
private fun GlassDropdownField(
    value: String,
    label: String?,
    placeholder: String?,
    enabled: Boolean,
    singleLine: Boolean,
    leadingIcon: @Composable (() -> Unit)?,
    modifier: Modifier = Modifier,
    options: @Composable DropdownFieldScope.() -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val scope = remember { DropdownFieldScope(close = { open = false }) }
    val valueColor = GlassControlColors.secondaryLabel
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(GlassFieldShape)
            .background(GlassControlColors.fill)
            .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
            .heightIn(min = RowMinHeight)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .alpha(if (enabled) 1f else GlassDefaults.DISABLED_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // The value drops under a label it doesn't fit beside.
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (label != null) {
                Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(end = 12.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                leadingIcon?.invoke()
                Text(
                    text = value.ifEmpty { placeholder.orEmpty() },
                    style = MaterialTheme.typography.bodyLarge,
                    // Without a label the value is the row's only text, so it reads as one.
                    color = if (label == null && value.isNotEmpty()) MaterialTheme.colorScheme.onSurface else valueColor,
                    maxLines = if (singleLine) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // The menu hangs from the chevron, so it opens on the value's side of the row.
        Box {
            CompositionLocalProvider(LocalContentColor provides valueColor) {
                Icon(Icons.Default.UnfoldMore, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            AdaptiveDropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) { scope.options() }
        }
    }
}

private val RowMinHeight = 52.dp
