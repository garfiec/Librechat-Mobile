package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.selection_ask_beside
import com.garfiec.librechat.feature.chat.resources.selection_dictate_reply
import com.garfiec.librechat.feature.chat.resources.selection_quote
import org.jetbrains.compose.resources.stringResource

/** What the chat does with a selected passage. A null action isn't offered now. */
@Immutable
data class SelectionActions(
    /** Opens a reply to the passage; left empty, the passage is quoted on its own. */
    val onQuote: (passage: String) -> Unit,
    /** Opens the side chat with the passage on its next question. */
    val onAskBeside: ((passage: String) -> Unit)? = null,
    /** Opens a reply to the passage and starts recording it. */
    val onDictate: ((passage: String) -> Unit)? = null,
)

/**
 * The text selected in the thread, where the platform's selection menu takes no items of the app's
 * and [SelectionActionBar] stands in for it. At most one message has a selection at a time.
 */
@Stable
class ThreadSelection {
    private var owner: SelectionState? = null

    var text: String by mutableStateOf("")
        private set

    internal fun report(source: SelectionState, selected: String) {
        if (selected.isNotEmpty()) {
            owner = source
            text = selected
        } else if (owner === source) {
            forget(source)
        }
    }

    internal fun forget(source: SelectionState) {
        if (owner !== source) return
        owner = null
        text = ""
    }

    fun clear() {
        owner?.clear()
    }
}

/** Null where the platform's own selection menu carries the actions. */
val LocalThreadSelection = staticCompositionLocalOf<ThreadSelection?> { null }

/** A [SelectionContainer] whose selection [LocalThreadSelection] follows. */
@Composable
internal fun ThreadSelectionContainer(content: @Composable () -> Unit) {
    val thread = LocalThreadSelection.current
    if (thread == null) {
        SelectionContainer(content = content)
        return
    }
    val state = rememberSelectionState()
    LaunchedEffect(thread, state) {
        // Line breaks between texts, as the selection's own Copy puts them.
        snapshotFlow { state.selectedTexts.joinToString("\n") { it.text } }.collect { thread.report(state, it) }
    }
    // A message scrolled away keeps its state's last text.
    DisposableEffect(thread, state) {
        onDispose { thread.forget(state) }
    }
    SelectionContainer(state = state, content = content)
}

/** The app's own row of [actions] on the selected text. */
@Composable
fun SelectionActionBar(selection: ThreadSelection, actions: SelectionActions, modifier: Modifier = Modifier) {
    val passage = selection.text
    if (passage.isBlank()) return
    SelectionActionRow(
        actions = actions,
        onAct = { act ->
            act(passage)
            selection.clear()
        },
        modifier = modifier,
    )
}

@Composable
internal fun SelectionActionRow(
    actions: SelectionActions,
    onAct: ((passage: String) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionActionButton(Icons.Default.FormatQuote, stringResource(Res.string.selection_quote)) { onAct(actions.onQuote) }
        actions.onAskBeside?.let { ask ->
            SelectionActionButton(Icons.Outlined.Forum, stringResource(Res.string.selection_ask_beside)) { onAct(ask) }
        }
        actions.onDictate?.let { dictate ->
            SelectionActionButton(Icons.Default.Mic, stringResource(Res.string.selection_dictate_reply)) { onAct(dictate) }
        }
    }
}

@Composable
private fun SelectionActionButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    AdaptiveTextButton(onClick = onClick) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Text(text = label, maxLines = 1, modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
    }
}
