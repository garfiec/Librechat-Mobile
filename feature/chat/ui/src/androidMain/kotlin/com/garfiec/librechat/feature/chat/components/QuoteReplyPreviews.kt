package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.viewmodel.QuoteReplyDraft

@PreviewNarrowScreens
@Composable
private fun QuoteReplyMaterialPreview() = QuoteReplyHost(UiStyle.MATERIAL, isRecording = false)

@PreviewNarrowScreens
@Composable
private fun QuoteReplyDictatingGlassPreview() = QuoteReplyHost(UiStyle.LIQUID_GLASS, isRecording = true)

@Composable
private fun QuoteReplyHost(style: UiStyle, isRecording: Boolean) {
    LibreChatTheme(darkTheme = true, uiStyle = style) {
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
            QuoteReplySheetContent(
                reply = QuoteReplyDraft(
                    quote = "Room is a read-through cache; the server stays the source of truth.",
                    text = "What happens offline?",
                    dictating = isRecording,
                ),
                isRecording = isRecording,
                isTranscribing = false,
                actions = QuoteReplyActions(),
            )
        }
    }
}

@PreviewNarrowScreens
@Composable
private fun SelectionActionRowPreview() {
    LibreChatTheme(darkTheme = false) {
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(12.dp)) {
            SelectionActionRow(SelectionActions(onQuote = {}, onAskBeside = {}, onDictate = {}), onAct = {})
        }
    }
}
