package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

@PreviewNarrowScreens
@Composable
private fun SwipeRowPreview() = Host(UiStyle.MATERIAL, open = false)

@PreviewNarrowScreens
@Composable
private fun SwipeRowOpenGlassPreview() = Host(UiStyle.LIQUID_GLASS, open = true)

@Composable
private fun Host(style: UiStyle, open: Boolean) {
    LibreChatTheme(uiStyle = style) {
        val state = rememberSwipeRowsState(rememberLazyListState())
        if (open) state.openKey = "row"
        AdaptiveSwipeRow(
            key = "row",
            state = state,
            actions = listOf(
                RowAction("Unarchive", Icons.Default.Unarchive) {},
                RowAction("Delete", Icons.Default.Delete, destructive = true) {},
            ),
            actionsLabel = "Actions",
            onClick = {},
        ) {
            Text("Groundwater recharge notes", Modifier.weight(1f))
        }
    }
}
