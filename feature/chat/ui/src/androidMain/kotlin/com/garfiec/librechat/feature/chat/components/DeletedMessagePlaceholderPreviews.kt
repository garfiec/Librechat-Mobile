package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

// The row left in the thread where a message waiting to be deleted was, between the turns around it.

@PreviewNarrowScreens
@Composable
private fun DeletedMessagePlaceholderPreview() = DeletedMessageSurface(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun DeletedMessagePlaceholderGlassPreview() = DeletedMessageSurface(UiStyle.LIQUID_GLASS)

@Composable
private fun DeletedMessageSurface(style: UiStyle) {
    LibreChatTheme(darkTheme = false, uiStyle = style) {
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
            Column(
                Modifier.fillMaxWidth().padding(start = 52.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Summarise the PR")
                DeletedMessagePlaceholderRow(DeletedMessagePlaceholder(id = 1, afterMessageId = "u1") {})
                Text("Here is the summary…")
            }
        }
    }
}
