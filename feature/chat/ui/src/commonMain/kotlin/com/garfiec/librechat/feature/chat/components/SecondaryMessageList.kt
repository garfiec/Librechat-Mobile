package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.ChatLayoutConstants
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.media.IconSource
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.util.MessageNode
import com.garfiec.librechat.feature.chat.util.withPreviews
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall

/**
 * Simplified message list for the secondary comparison pane.
 * Does not support editing, forking, sibling navigation, or search highlighting.
 * Displays messages and streaming content for the comparison model; its one action is Copy.
 */
@Composable
fun SecondaryMessageList(
    displayMessages: List<MessageNode>,
    isStreaming: Boolean,
    /** The lane's live text; read only inside the streaming item, so a flush recomposes that alone. */
    streamingContent: () -> String,
    /** Copy on a bubble: the lane-B message, which the caller copies as this pane shows it. */
    onCopyMessage: (messageId: String) -> Unit,
    modifier: Modifier = Modifier,
    justSettledMessageId: String? = null,
    activeToolCalls: List<ActiveToolCall> = emptyList(),
    sandboxStartingToolCallIds: Set<String> = emptySet(),
    streamingAttachments: List<Attachment> = emptyList(),
    error: String? = null,
    baseUrl: String = "",
    fontSizeMultiplier: Float = 1.0f,
    /** The streaming reply's avatar, resolved like each node's [MessageNode.avatar]. */
    streamingAvatar: IconSource? = null,
    streamingSenderName: String = "Assistant",
    showImageDescriptions: Boolean = true,
    chatLayoutStyle: String = ChatLayoutConstants.THREAD,
    showAvatars: Boolean = true,
    showBubbles: Boolean = false,
    useKatex: Boolean = false,
    bottomContentPadding: Dp = 160.dp,
    /** Where the jump-to-bottom button floats, as in [MessageList]. */
    scrollToBottomPadding: Dp? = null,
    /** The user's own name and avatar, so pane B labels their messages as pane A does. */
    userAvatarUrl: String? = null,
    userName: String? = null,
    /** Hoisted by Compare so the pane keeps its place across layout switches. */
    listState: LazyListState = rememberLazyListState(),
    /** Compare's scroll sync is holding this pane level with the other; its tail follower stands down. */
    syncHold: () -> Boolean = { false },
    /** Reading room past the last line, as in [MessageList]. */
    extraEndSpace: Dp = 0.dp,
    /** The cut-short reply's chip, as in [MessageList]. */
    stoppedReply: StoppedReplyAction? = null,
) {
    val extraEndPx = with(LocalDensity.current) { extraEndSpace.toPx() }
    val follower = rememberTailFollowerState()
    val isNearBottom = rememberIsNearBottom(listState, extraEndPx)
    // This pane hosts no AskUserQuestionPanel, so an unanswered ask has no affordance to resolve it.
    val renderedToolCalls = remember(activeToolCalls) { activeToolCalls.withoutAnyUnansweredQuestions() }
    val replyLength = { streamingContent().length }
    // Parsed once per list; `contentType` runs on every measure pass.
    val wakeups = remember(displayMessages) { wakeupsByMessageId(displayMessages) }

    ClearExpansionStatesAfterReply(isStreaming, ExpansionPane.SECONDARY)

    // Opens at the latest message once, like the primary pane. Saveable so a restored position
    // (the pane leaving and re-entering composition) isn't overridden.
    var hasScrolledToBottom by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(displayMessages.isNotEmpty()) {
        if (!hasScrolledToBottom && displayMessages.isNotEmpty()) {
            // From the data, not layoutInfo: this can run before the list's first layout.
            val untouched = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
            if (untouched) listState.scrollToTail(displayMessages.lastIndex, extraEndPx)
            hasScrolledToBottom = true
        }
    }

    TailFollowEffects(
        listState = listState,
        state = follower,
        isNearBottom = isNearBottom,
        isStreaming = isStreaming,
        syncHold = syncHold,
        extraEndPx = extraEndPx,
    )

    Box(modifier = modifier.fillMaxSize()) {
        if (error != null) {
            Text(
                text = error,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(16.dp),
            )
        } else {
            // An empty pane stays empty, like the primary one beside it: nothing has been sent yet.
            val previewOverrides = LocalPreviewOverrides.current
            val liveAttachments = remember(streamingAttachments, previewOverrides) {
                streamingAttachments.withPreviews(previewOverrides)
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .tailFollowerTouch(follower),
                state = listState,
                // The same reading gap as the primary pane, so the two tails rest at one height.
                contentPadding = PaddingValues(top = 8.dp, bottom = bottomContentPadding + MESSAGE_LIST_BOTTOM_GAP + extraEndSpace),
            ) {
                items(
                    items = displayMessages,
                    // Keyed by conversation slot, as in MessageList, so the streaming reply (keyed to
                    // the same slot below) and its finalized message stay one in-place item.
                    key = { node -> "secondary_${node.treeParentKey}" },
                    // A wake-up renders as a system row, not a bubble; its own type keeps slot reuse
                    // from crossing the two layouts.
                    contentType = { node ->
                        when {
                            wakeups.wakeupOf(node, isEditing = false) != null -> "system"
                            eventOriginFor(node.message, isEditing = false) != null -> "origin"
                            else -> "message"
                        }
                    },
                ) { node ->
                    CompositionLocalProvider(
                        LocalSuppressGroupAutoCollapse provides
                            (node.message.messageId == justSettledMessageId),
                        // No feedback affordance in a comparison pane, but provided for the same
                        // reason as the primary list so the two cannot drift.
                        LocalFeedbackEnabled provides !isStreaming,
                        LocalExpansionScope provides
                            expansionScope(ExpansionPane.SECONDARY, node.message.parentMessageId),
                    ) {
                    // Same branch as MessageList; this pane never edits. Its bubbles copy only, with
                    // no sibling navigation; the row takes no actions.
                    val systemEvent = wakeups.wakeupOf(node, isEditing = false)
                    val origin = eventOriginFor(node.message, isEditing = false)
                    if (systemEvent != null) {
                        SystemEventRow(
                            display = systemEvent,
                            messageId = node.message.messageId,
                            fontSizeMultiplier = fontSizeMultiplier,
                            useKatex = useKatex,
                        )
                    } else if (origin != null) {
                        EventOriginRow(
                            origin = origin,
                            message = node.message,
                            fontSizeMultiplier = fontSizeMultiplier,
                            useKatex = useKatex,
                            footer = SystemEventFooter(),
                        )
                    } else {
                    MessageBubble(
                        message = node.message,
                        siblingIndex = node.siblingIndex,
                        siblingCount = node.siblingCount,
                        onSiblingNavigation = null,
                        onEdit = null,
                        onCopy = { onCopyMessage(node.message.messageId) },
                        baseUrl = baseUrl,
                        fontSizeMultiplier = fontSizeMultiplier,
                        userAvatarUrl = userAvatarUrl,
                        userName = userName,
                        showImageDescriptions = showImageDescriptions,
                        chatLayoutStyle = chatLayoutStyle,
                        showAvatars = showAvatars,
                        showBubbles = showBubbles,
                        avatar = node.avatar,
                        useKatex = useKatex,
                    )
                    if (stoppedReply?.messageId == node.message.messageId) {
                        StoppedReplyFooter(
                            action = stoppedReply,
                            modifier = Modifier.streamingContentColumnPadding(chatLayoutStyle, showAvatars, showBubbles),
                        )
                    }
                    }
                    }
                }

                if (isStreaming) {
                    val streamingWorkspace = partitionWorkspaceChanges(liveAttachments)
                    // The message the reply answers, which its saved message names as its parent.
                    val replyScope = expansionScope(
                        ExpansionPane.SECONDARY,
                        displayMessages.lastOrNull()?.message?.messageId,
                    )
                    val streamingSlotKey = displayMessages.lastOrNull()?.message?.messageId
                        ?: "streaming_message"
                    // No "Running X" stand-ins for picked skills here (MessageList draws them for
                    // the primary pane): whether the added conversation's run primes the picks
                    // was not established. Its final message still renders any skill cards.
                    item(key = "secondary_$streamingSlotKey") {
                        ProvideMarkdownMedia(liveAttachments, baseUrl) {
                            StreamingMessageBubble(
                                streamingContent = streamingContent(),
                                senderName = streamingSenderName,
                                avatar = streamingAvatar,
                                fontSizeMultiplier = fontSizeMultiplier,
                                chatLayoutStyle = chatLayoutStyle,
                                showAvatars = showAvatars,
                                showBubbles = showBubbles,
                                useKatex = useKatex,
                                toolActivity = {
                                    if (renderedToolCalls.isNotEmpty()) {
                                        CompositionLocalProvider(LocalExpansionScope provides replyScope) {
                                            Column {
                                                renderedToolCalls.forEach { toolCall ->
                                                    key(toolCall.id) {
                                                        StreamingToolCallCard(
                                                            toolCall = toolCall,
                                                            modifier = Modifier.padding(vertical = 4.dp),
                                                            baseUrl = baseUrl,
                                                            streamingAttachments = streamingWorkspace.inline,
                                                            sandboxStarting = toolCall.id in sandboxStartingToolCallIds,
                                                            isLatestStep = toolCall.id == renderedToolCalls.lastOrNull()?.id,
                                                            replyLength = replyLength,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }

                    if (streamingWorkspace.changes.isNotEmpty()) {
                        item(key = "secondary_streaming_workspace_changes", contentType = "workspace_changes") {
                            CompositionLocalProvider(LocalExpansionScope provides replyScope) {
                                WorkspaceChangesSection(
                                    changes = streamingWorkspace.changes,
                                    baseUrl = baseUrl,
                                    stateKey = "secondary_streaming",
                                    modifier = Modifier.streamingContentColumnPadding(chatLayoutStyle, showAvatars, showBubbles),
                                    live = true,
                                )
                            }
                        }
                    }
                }
            }
            ScrollToBottomButton(
                listState = listState,
                follower = follower,
                extraEndPx = extraEndPx,
                // Compare's panes don't record the glass backdrop (see MessageList's recordsGlassBackdrop).
                backdrop = null,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = scrollToBottomPadding ?: scrollToBottomButtonPadding(bottomContentPadding)),
            )
        }
    }
}
