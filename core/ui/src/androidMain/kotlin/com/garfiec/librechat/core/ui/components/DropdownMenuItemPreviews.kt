package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

@PreviewNarrowScreens
@Composable
private fun DropdownMenuItemMaterialPreview() = DropdownMenuItemGallery(UiStyle.MATERIAL, darkTheme = false)

@PreviewNarrowScreens
@Composable
private fun DropdownMenuItemGlassPreview() = DropdownMenuItemGallery(UiStyle.LIQUID_GLASS, darkTheme = true)

@Composable
private fun DropdownMenuItemGallery(style: UiStyle, darkTheme: Boolean) {
    LibreChatTheme(darkTheme = darkTheme, uiStyle = style) {
        Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
            AdaptiveSectionHeader("Chat options")
            AdaptiveDropdownMenuItem(
                text = { Text("Rename") },
                onClick = {},
                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
            )
            AdaptiveDropdownMenuItem(
                text = { Text("Umbenennen und in ein anderes Projekt verschieben") },
                onClick = {},
                enabled = false,
                trailingIcon = { Icon(Icons.Default.Check, contentDescription = null) },
            )
            AdaptiveDropdownMenuItem(
                text = { Text("Workspace") },
                onClick = {},
                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                keepIconInGlass = true,
            )
            AdaptiveMenuGroupDivider()
            AdaptiveDropdownMenuItem(
                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                onClick = {},
                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            )
        }
    }
}
