package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.rememberDraftField
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_stop_voice_recording
import com.garfiec.librechat.feature.chat.resources.quote_reply_add
import com.garfiec.librechat.feature.chat.resources.quote_reply_placeholder
import com.garfiec.librechat.feature.chat.resources.quote_reply_title
import com.garfiec.librechat.feature.chat.viewmodel.QuoteReplyDraft
import org.jetbrains.compose.resources.stringResource

class QuoteReplyActions(
    val onTextChange: (String) -> Unit = {},
    val onStartDictation: () -> Unit = {},
    val onStopDictation: () -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

/** Writes a reply to a passage of the chat, which goes on the next message with it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuoteReplySheet(
    reply: QuoteReplyDraft,
    isRecording: Boolean,
    isTranscribing: Boolean,
    snackbarHostState: SnackbarHostState,
    actions: QuoteReplyActions,
) {
    // Read through state: dictation starts as the sheet opens, and a glass sheet can miss a change to
    // what its content captured in the frames before it is up.
    val currentReply by rememberUpdatedState(reply)
    val currentRecording by rememberUpdatedState(isRecording)
    val currentTranscribing by rememberUpdatedState(isTranscribing)
    AdaptiveModalBottomSheet(
        onDismissRequest = actions.onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { LowProfileDragHandle() },
    ) {
        Box {
            QuoteReplySheetContent(currentReply, currentRecording, currentTranscribing, actions)
            // The screen's own snackbar is behind the sheet, and dictation reports its failures there.
            AdaptiveSnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
fun QuoteReplySheetContent(
    reply: QuoteReplyDraft,
    isRecording: Boolean,
    isTranscribing: Boolean,
    actions: QuoteReplyActions,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    // Dictating, the keyboard would cover the words arriving.
    LaunchedEffect(reply.quote) { if (!reply.dictating) focus.requestFocus() }
    val field = rememberDraftField(reply.text, resetKey = reply.quote)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
    ) {
        Text(text = stringResource(Res.string.quote_reply_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        MessageQuotes(quotes = listOf(reply.quote))
        Spacer(Modifier.height(12.dp))
        AdaptiveOutlinedTextField(
            value = field.value,
            onValueChange = { typed -> field.onValueChange(typed, actions.onTextChange) },
            placeholder = { Text(stringResource(Res.string.quote_reply_placeholder)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            minLines = 2,
            maxLines = 6,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val mine = reply.dictating
            AdaptiveIconButton(
                onClick = if (isRecording) actions.onStopDictation else actions.onStartDictation,
                // A recording the composer started keeps going there.
                enabled = !isTranscribing && (mine || !isRecording),
            ) {
                if (mine && isRecording) {
                    Icon(
                        Icons.Default.Stop,
                        contentDescription = stringResource(Res.string.cd_stop_voice_recording),
                        tint = MaterialTheme.colorScheme.error,
                    )
                } else {
                    VoiceMicIndicator(isRecording = false, isTranscribing = mine && isTranscribing)
                }
            }
            Spacer(Modifier.weight(1f))
            AdaptiveButton(onClick = actions.onSubmit, enabled = !(mine && (isRecording || isTranscribing))) {
                Text(stringResource(Res.string.quote_reply_add))
            }
        }
    }
}
