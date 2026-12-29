package com.garfiec.librechat.feature.chat.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notes
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import com.garfiec.librechat.core.model.content.reasoningDisplay
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.stringResource

/**
 * Monotonic id of the current in-conversation-search focus request (see `SearchFocusRequest`),
 * provided by `MessageList` only around the current-match bubble (0L elsewhere, so unrelated
 * bubbles never recompose on navigation). A collapsible block that holds the focused match keys
 * its auto-expand on this so re-navigating to the *same* occurrence — even after the user manually
 * collapsed it — re-opens the card; the plain occurrence index alone wouldn't change on a re-focus.
 */
internal val LocalSearchFocusNonce = compositionLocalOf { 0L }

// ─── ThinkingContentPart ────────────────────────────────────────────

@Composable
internal fun ThinkingContentPart(
    thinkingText: String,
    modifier: Modifier = Modifier,
    fontSizeMultiplier: Float = 1.0f,
    useKatex: Boolean = false,
    searchQuery: String? = null,
    searchFocusedOccurrence: Int = -1,
    onFocusedOccurrencePosition: ((LayoutCoordinates, Rect) -> Unit)? = null,
    stateKey: String = "",
    // True for the live reply's reasoning: its text changes per delta, so it must not be parsed
    // into the settled-markdown cache (see MarkdownContent / CachedMarkdown).
    streaming: Boolean = false,
    /** Nothing else shows that the reply is still being worked on, so this row does. */
    busy: Boolean = false,
) {
    // Encrypted reasoning (a provider's base64 payload in the THINK stream) is never shown as
    // thinking: the readable text around it is, and a part with none gets the marker row.
    val display = remember(thinkingText, streaming) { reasoningDisplay(thinkingText, streaming) }
    if (display.encrypted) {
        EncryptedReasoningRow(modifier)
        return
    }
    val readableText = display.text
    // The focused occurrence index is already rebased to this part; when it falls
    // inside the thinking text, pop the row open so the match can be scrolled to.
    val containsFocusedMatch = remember(readableText, searchQuery, searchFocusedOccurrence) {
        searchFocusedOccurrence >= 0 && !searchQuery.isNullOrBlank() &&
            searchFocusedOccurrence < countMarkdownOccurrences(readableText, searchQuery)
    }
    var isExpanded by rememberCarriedExpansion(
        kind = "think",
        id = stateKey,
        live = streaming,
        initial = LocalThinkingOpenByDefault.current,
        carryId = LIVE_REPLY,
    )
    // The nonce changes per focus request, so returning to the same match re-opens the row too.
    LaunchedEffect(containsFocusedMatch, LocalSearchFocusNonce.current) {
        if (containsFocusedMatch) isExpanded = true
    }
    ActivityRow(
        icon = Icons.Default.Psychology,
        label = remember(readableText) { previewLine(readableText) } ?: stringResource(Res.string.label_thinking),
        iconDescription = stringResource(Res.string.cd_thinking_indicator),
        modifier = modifier,
        verdict = if (busy) ToolCallVerdict.RUNNING else ToolCallVerdict.COMPLETED,
        expanded = isExpanded,
        onToggle = { isExpanded = !isExpanded },
    ) {
        MarkdownContent(
            readableText,
            fontSizeMultiplier = fontSizeMultiplier,
            useKatex = useKatex,
            searchQuery = searchQuery,
            searchFocusedOccurrence = searchFocusedOccurrence,
            onFocusedOccurrencePosition = onFocusedOccurrencePosition,
            streaming = streaming,
        )
    }
}

/** Reasoning the model returned encrypted, so there is nothing to open (upstream `ReasoningMarker encrypted`). */
@Composable
private fun EncryptedReasoningRow(modifier: Modifier = Modifier) {
    ActivityRow(
        icon = Icons.Default.Lock,
        label = stringResource(Res.string.label_reasoning_encrypted),
        modifier = modifier,
    )
}

// ─── SummaryContentPart ─────────────────────────────────────────────

/**
 * Collapsed "Summarized earlier messages" row rendered when the server
 * emits a SUMMARY content part. Content-compaction is triggered by long
 * agent chats (v0.8.5+); tap to expand and read the summary text.
 */
@Composable
internal fun SummaryContentPart(
    summaryText: String,
    modifier: Modifier = Modifier,
    fontSizeMultiplier: Float = 1.0f,
    useKatex: Boolean = false,
    stateKey: String = "",
) {
    if (summaryText.isBlank()) return

    // Saveable under its own key: the row is inside a LazyColumn item, which drops plain state.
    var isExpanded by rememberSaveable(key = "summary:$stateKey") { mutableStateOf(false) }
    ActivityRow(
        icon = Icons.Default.Notes,
        label = stringResource(Res.string.label_summary),
        modifier = modifier,
        expanded = isExpanded,
        onToggle = { isExpanded = !isExpanded },
    ) {
        MarkdownContent(
            summaryText,
            fontSizeMultiplier = fontSizeMultiplier,
            useKatex = useKatex,
        )
    }
}
