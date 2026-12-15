package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

@PreviewNarrowScreens
@Composable
private fun ReadOnlyConversationNotePreview() {
    LibreChatTheme(darkTheme = false) {
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(12.dp)) {
            ReadOnlyConversationNote(onNewChat = {})
        }
    }
}
