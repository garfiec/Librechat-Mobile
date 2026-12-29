package com.garfiec.librechat.feature.chat.screen

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.extensions.insertUserName
import com.garfiec.librechat.core.model.config.displayLabel
import com.garfiec.librechat.core.model.config.labelFor
import com.garfiec.librechat.core.model.content.Compaction
import com.garfiec.librechat.core.model.media.IconSource
import com.garfiec.librechat.core.model.media.isImageUrl
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.core.model.media.resolveIconSource
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.platform.ClipboardWriter
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.feature.chat.components.BindThreadScroll
import com.garfiec.librechat.feature.chat.components.DeletedMessagePlaceholder
import com.garfiec.librechat.feature.chat.components.LandingContent
import com.garfiec.librechat.feature.chat.components.LandingHeroIcon
import com.garfiec.librechat.feature.chat.components.MessageDeleteHost
import com.garfiec.librechat.feature.chat.components.MessageHistoryHost
import com.garfiec.librechat.feature.chat.components.MessageList
import com.garfiec.librechat.feature.chat.components.MessagesUnavailable
import com.garfiec.librechat.feature.chat.components.StoppedReplyAction
import com.garfiec.librechat.feature.chat.components.ThreadScrollTarget
import com.garfiec.librechat.feature.chat.components.ToolCallLimitNoticeAction
import com.garfiec.librechat.feature.chat.components.threadScrollTarget
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.action_continue_reply
import com.garfiec.librechat.feature.chat.resources.chat_agent_fallback_label
import com.garfiec.librechat.feature.chat.resources.sender_assistant
import com.garfiec.librechat.feature.chat.resources.tool_call_limit_answer_prompt
import com.garfiec.librechat.feature.chat.resources.tool_call_limit_continue_prompt
import com.garfiec.librechat.feature.chat.util.MessageNode
import com.garfiec.librechat.feature.chat.util.collapseParallelToPrimary
import com.garfiec.librechat.feature.chat.util.iconSource
import com.garfiec.librechat.feature.chat.util.repliesWithUsage
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.garfiec.librechat.feature.chat.viewmodel.ChatActions
import com.garfiec.librechat.feature.chat.viewmodel.ChatScreenState
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.StreamingText
import com.garfiec.librechat.feature.chat.viewmodel.canDeleteMessages
import com.garfiec.librechat.feature.chat.viewmodel.canInsertInHistory
import com.garfiec.librechat.feature.chat.viewmodel.pendingMessageDeletion
import com.garfiec.librechat.feature.chat.viewmodel.streamingText
import com.garfiec.librechat.feature.chat.viewmodel.toolCallLimitReplyId
import com.garfiec.librechat.feature.chat.viewmodel.withoutStreamingText
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource

/**
 * Renders the chat screen's main content area for each [ChatScreenState]: the
 * landing greeting, the loading spinner, or the active message list. In active
 * comparison mode it delegates to the shared [ComparisonPanes] (side-by-side on
 * wide screens, a tab pager on phones); otherwise it shows the single message
 * list. Lives in a [ColumnScope] so the panes can claim the remaining height via
 * `weight`, leaving the bottom of the box for the composer overlay.
 *
 * Collects `actions.uiState` at full rate — the one subtree that re-renders per streaming flush.
 */
// Emits siblings into the caller's Column, so there is no single root for a modifier to reach.
@Suppress("ModifierMissing")
@Composable
fun ColumnScope.ChatContent(
    actions: ChatActions,
    /** The ViewModel's state, collected here at full rate; the screen above reads it at chrome rate. */
    uiStateFlow: StateFlow<ChatUiState>,
    /** Compare's Sync scroll preference, collected by the panes. */
    compareSyncScroll: StateFlow<Boolean>,
    /** Acknowledges the open chat's reply once it is on screen (`ConversationSeenEffect`). */
    conversationSeenEffect: @Composable (
        conversationId: String?,
        displayMessages: List<MessageNode>,
        isStreaming: Boolean,
        nearBottom: Boolean,
    ) -> Unit,
    agentName: String?,
    fontSizeMultiplier: Float,
    showImageDescriptions: Boolean,
    chatLayoutStyle: String,
    showAvatars: Boolean,
    showBubbles: Boolean,
    useKatex: Boolean,
    /**
     * The measured bottom bar (composer and the rows above it), 0 before it is measured. Read here, not
     * by the screen: it changes every frame while the composer folds, and only the thread needs it.
     */
    bottomBarHeightPx: () -> Int,
    topContentPadding: Dp,
    onShowSecondaryModelSheet: () -> Unit,
    onComparisonTabChange: (Int) -> Unit,
    /** The phone pager's tab on screen while comparing (0 = A): the list the composer's drags scroll. */
    activeComparisonTab: Int,
    comparisonWide: Boolean,
    compareSetupPick: CompareSetupPick,
    onBrowseAllModels: () -> Unit,
    compareSetupActions: CompareSetupActions,
    /** Lane A's label in the panes: the chat's model, or "Select model". */
    primaryLaneLabel: String,
    /** The side chat pull, applied to the message list. */
    sidePull: SideChatPullState? = null,
    /** The project a new chat from this landing is filed into, while it still is. */
    projectName: String? = null,
) {
    val fullState = uiStateFlow.collectAsStateWithLifecycle()
    // One collector split in two, so both halves of an emission land in the same frame: the finalize
    // clears the text in the same update that swaps the message in.
    val uiState by remember(fullState) {
        derivedStateOf(structuralEqualityPolicy()) { fullState.value.withoutStreamingText() }
    }
    val liveText = remember(fullState) {
        derivedStateOf(structuralEqualityPolicy()) { fullState.value.streamingText() }
    }
    val streamingText: () -> StreamingText = { liveText.value }
    val barHeight = bottomBarHeightPx()
    // 160dp stands in for the bar only until it is measured: the folded bar is far shorter.
    val density = LocalDensity.current
    val bottomContentPadding = with(density) { if (barHeight > 0) barHeight.toDp() + 16.dp else 160.dp }
    // Side-by-side comparison panes are cards that stop above the composer, not lists that
    // scroll under it, so they sit on the measured bar itself. The list floor above would
    // leave a band of empty space, widest with the keyboard up (the bar loses its nav-bar inset).
    val paneBottomInset = with(density) { if (barHeight > 0) barHeight.toDp() + 8.dp else bottomContentPadding }
    // The jump-to-bottom button sits on the measured composer: the default placement, 30dp
    // into the list's reserve, overlaps a tall composer.
    val scrollToBottomPadding = with(density) { if (barHeight > 0) barHeight.toDp() + 8.dp else null }
    val clipboard = rememberClipboardWriter()
    val fallbackSenderName = stringResource(Res.string.sender_assistant)
    // Non-scrolling bodies (landing, loading, comparison panes) clear the floating bar with a
    // plain top padding; only the single active MessageList takes the inset as scrollable
    // contentPadding so its content scrolls up behind the bar's scrim.
    val topInsetModifier = Modifier
        .weight(1f)
        .padding(top = topContentPadding)
    val senderName = uiState.replySenderName(fallbackSenderName)
    // The thread's scroll position, shared by the single list and Compare's pane A: opening or
    // cancelling Compare swaps one for the other, and the reader keeps their place. A fresh one per
    // ACTIVE stretch: the landing entry outlives its chats (a handed-off new chat resets it to the
    // landing), and the next chat must not open at the last one's position. Keyed on the screen state
    // rather than the conversation, whose id arrives mid-reply on a new chat while the list is
    // composed: MessageList's scroll machinery holds the instance it first saw, so swapping it there
    // would leave the reply unfollowed. LANDING and LOADING show no list, so nothing holds the old one.
    val primaryListState = rememberSaveable(uiState.screenState, saver = LazyListState.Saver) { LazyListState() }
    // Pane B's, hoisted for the same reasons: the narrow pager disposes the off-screen pane and the
    // wide/narrow switch rebuilds both, so a pane-local state lost the reader's place on every one.
    val secondaryListState = rememberSaveable(uiState.screenState, saver = LazyListState.Saver) { LazyListState() }
    // Unread replies (v0.8.9-rc1): the open chat's reply is acknowledged once it is on screen. The
    // single list reports where it rests; Compare's panes don't, so a comparison acknowledges nothing.
    var primaryNearBottom by remember(uiState.conversationId) { mutableStateOf(false) }
    conversationSeenEffect(
        uiState.conversationId.takeIf { uiState.screenState == ChatScreenState.ACTIVE },
        uiState.displayMessages,
        uiState.isStreaming,
        primaryNearBottom && !uiState.showsComparisonPanes(comparisonWide),
    )
    val comparisonPanes: @Composable () -> Unit = {
        ComparisonPanes(
            uiState = uiState,
            streamingText = streamingText,
            actions = actions,
            compareSyncScroll = compareSyncScroll,
            senderName = senderName,
            fontSizeMultiplier = fontSizeMultiplier,
            showImageDescriptions = showImageDescriptions,
            chatLayoutStyle = chatLayoutStyle,
            showAvatars = showAvatars,
            showBubbles = showBubbles,
            useKatex = useKatex,
            bottomContentPadding = bottomContentPadding,
            paneBottomInset = paneBottomInset,
            scrollToBottomPadding = scrollToBottomPadding,
            onCopyMessage = { messageId, secondary -> copyMessageToClipboard(actions, clipboard, messageId, secondary) },
            onShowSecondaryModelSheet = onShowSecondaryModelSheet,
            onComparisonTabChange = onComparisonTabChange,
            wide = comparisonWide,
            compareSetupPick = compareSetupPick,
            onBrowseAllModels = onBrowseAllModels,
            compareSetupActions = compareSetupActions,
            primaryLaneLabel = primaryLaneLabel,
            primaryListState = primaryListState,
            secondaryListState = secondaryListState,
            modifier = topInsetModifier,
        )
    }
    val messagesUnavailable = uiState.messagesUnavailable
    // The composer's chrome scrolls the list it covers (see ThreadScrollHandle).
    val comparing = uiState.showsComparisonPanes(comparisonWide)
    if (comparing || (uiState.screenState == ChatScreenState.ACTIVE && !messagesUnavailable)) {
        val target = threadScrollTarget(comparing = comparing, wide = comparisonWide, activeTab = activeComparisonTab)
        BindThreadScroll(if (target == ThreadScrollTarget.SECONDARY) secondaryListState else primaryListState)
    }
    // One call site for the panes in both LANDING and ACTIVE: Start on a wide landing turns one into
    // the other, and a second call site would rebuild the panes (pane A's list included) right then.
    if (comparing) {
        comparisonPanes()
    } else {
        when (uiState.screenState) {
            ChatScreenState.LANDING -> {
                val text = uiState.landingText(agentName, stringResource(Res.string.chat_agent_fallback_label))
                LandingContent(
                    selectedModel = text.caption,
                    selectedAgentName = text.agentName,
                    title = text.title,
                    description = text.description,
                    temporaryAgentName = text.temporaryAgentName,
                    temporaryModel = text.temporaryCaption,
                    onSelectModel = actions::openModelSheet.takeIf { uiState.modelPickerShown },
                    projectName = projectName,
                    heroIcon = uiState.landingHeroIcon(),
                    showSubtitle = !uiState.hasLandingStarters,
                    isTemporaryChat = uiState.isTemporaryChat,
                    bottomPadding = maxOf(120.dp, paneBottomInset),
                    modifier = topInsetModifier,
                )
            }
            ChatScreenState.LOADING -> {
                LoadingIndicator(
                    modifier = topInsetModifier,
                )
            }
            ChatScreenState.ACTIVE -> {
                if (messagesUnavailable) {
                    MessagesUnavailable(
                        onRetry = actions::refreshMessages,
                        bottomContentPadding = bottomContentPadding,
                        modifier = topInsetModifier,
                    )
                } else {
                    val singleDisplayMessages = remember(uiState.displayMessages) {
                        collapseParallelToPrimary(uiState.displayMessages)
                    }
                    ChatMessageListPane(
                        listState = primaryListState,
                        onNearBottomChange = { primaryNearBottom = it },
                        uiState = uiState,
                        actions = actions,
                        clipboard = clipboard,
                        fontSizeMultiplier = fontSizeMultiplier,
                        showImageDescriptions = showImageDescriptions,
                        chatLayoutStyle = chatLayoutStyle,
                        showAvatars = showAvatars,
                        showBubbles = showBubbles,
                        useKatex = useKatex,
                        topContentPadding = topContentPadding,
                        displayMessages = singleDisplayMessages,
                        isStreaming = uiState.isStreaming,
                        streamingText = streamingText,
                        activeToolCalls = uiState.activeToolCalls,
                        streamingSenderName = senderName,
                        bottomContentPadding = bottomContentPadding,
                        scrollToBottomPadding = scrollToBottomPadding,
                        modifier = Modifier
                            .weight(1f)
                            .then(sidePull?.listModifier ?: Modifier),
                    )
                }
            }
        }
    }
}

/**
 * Ahead of the comparison panes: with nothing to show, empty panes are less use than the failure
 * state. !isStreaming is load-bearing — a handed-off new chat is legitimately empty until the first
 * message lands.
 */
private val ChatUiState.messagesUnavailable: Boolean
    get() = screenState == ChatScreenState.ACTIVE && messagesLoadFailed && displayMessages.isEmpty() && !isStreaming

/**
 * Whether the chat area shows the comparison panes. A wide chat sets up Compare in the empty second
 * pane, so the panes show from the moment setup starts, landing included; a narrow one keeps its
 * screen under the setup sheet. Never over the loading or failure state, which is why a wide setup
 * falls back to the sheet there (ChatScreen).
 */
fun ChatUiState.showsComparisonPanes(wide: Boolean): Boolean {
    val comparing = comparisonState.isEnabled || (comparisonState.isSettingUp && wide)
    return comparing && screenState != ChatScreenState.LOADING && !messagesUnavailable
}

private fun copyMessageToClipboard(
    actions: ChatActions,
    clipboard: ClipboardWriter,
    messageId: String,
    secondary: Boolean = false,
) {
    actions.copyMessage(messageId, secondary) { text -> clipboard.copy(text, "Message") }
}

/**
 * The single (non-comparison) and comparison-primary message lists differ only in
 * their streaming source, sender label, and modifier; everything else — the action
 * callbacks, editing state, search wiring, and display prefs — is identical. This
 * wrapper holds that shared configuration so both call sites stay in sync.
 */
@Composable
private fun ChatMessageListPane(
    onNearBottomChange: (Boolean) -> Unit,
    uiState: ChatUiState,
    actions: ChatActions,
    clipboard: ClipboardWriter,
    fontSizeMultiplier: Float,
    showImageDescriptions: Boolean,
    chatLayoutStyle: String,
    showAvatars: Boolean,
    showBubbles: Boolean,
    useKatex: Boolean,
    topContentPadding: Dp,
    displayMessages: List<MessageNode>,
    isStreaming: Boolean,
    streamingText: () -> StreamingText,
    activeToolCalls: List<ActiveToolCall>,
    streamingSenderName: String,
    bottomContentPadding: Dp,
    scrollToBottomPadding: Dp?,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val continueLabel = stringResource(Res.string.action_continue_reply)
    val keepGoingPrompt = stringResource(Res.string.tool_call_limit_continue_prompt)
    val answerNowPrompt = stringResource(Res.string.tool_call_limit_answer_prompt)
    val canDelete = uiState.canDeleteMessages
    val deleteHost = remember(canDelete, uiState.messages, actions) {
        if (canDelete) MessageDeleteHost(actions::deleteMessage, Compaction.coveredByCompaction(uiState.messages)) else null
    }
    val pendingDeletion = uiState.pendingMessageDeletion
    val deletedParentId = pendingDeletion?.removed?.parentMessageId
    val deletedMessage = remember(pendingDeletion?.id, deletedParentId, displayMessages, actions) {
        pendingDeletion?.let { pending ->
            val parentId = pending.removed.parentMessageId
            DeletedMessagePlaceholder(
                id = pending.id,
                afterMessageId = parentId.takeIf { id -> displayMessages.any { it.message.messageId == id } },
                onUndo = actions::undoMessageDeletion,
            )
        }
    }
    val canInsert = uiState.canInsertInHistory
    val usageShown = uiState.contextUsageEnabled
    val historyHost = remember(canInsert, usageShown, uiState.messages, actions) {
        if (canInsert || usageShown) {
            MessageHistoryHost(
                onInsertBelow = actions::startPlaygroundInsert.takeIf { canInsert },
                insertBlocked = if (canInsert) Compaction.coveredByCompaction(uiState.messages) else emptySet(),
                onTurnUsage = actions::openTurnUsage.takeIf { usageShown },
                usageReplies = if (usageShown) repliesWithUsage(uiState.messages) else emptySet(),
            )
        } else {
            null
        }
    }
    MessageList(
        listState = listState,
        deletedMessage = deletedMessage,
        startRefusal = uiState.startRefusal,
        canResubmit = uiState.canStartRun,
        readOnly = uiState.isConversationReadOnly,
        stoppedReply = uiState.continuableReplyId?.let { id ->
            StoppedReplyAction(id, continueLabel, actions::continueGeneration)
        },
        toolCallLimitNotice = uiState.toolCallLimitReplyId?.let { id ->
            ToolCallLimitNoticeAction(
                messageId = id,
                onKeepGoing = { actions.sendAppMessage(keepGoingPrompt) },
                onAnswerNow = { actions.sendAppMessage(answerNowPrompt) },
            )
        },
        displayMessages = displayMessages,
        isStreaming = isStreaming,
        justSettledMessageId = uiState.justSettledMessageId,
        streamingContent = { streamingText().content },
        // Single-stream only: comparison panes fold reasoning into their own buffers.
        streamingThinking = { streamingText().thinking },
        streamingSummary = uiState.streamingSummary,
        streamingSegments = uiState.streamingSegments,
        streamingSegmentText = { key -> streamingText().segmentTexts[key].orEmpty() },
        activeToolCalls = activeToolCalls,
        sandboxStartingToolCallIds = uiState.sandboxStartingToolCallIds,
        streamingAttachments = uiState.streamingAttachments,
        onSiblingNavigation = actions::switchBranch,
        onEditMessage = actions::startEditing,
        onRegenerateMessage = actions::regenerateMessage,
        onCopyMessage = { messageId -> copyMessageToClipboard(actions, clipboard, messageId) },
        onFeedback = actions::submitFeedback,
        feedbackEnabled = uiState.gates.feedbackEnabled,
        onReadAloud = actions::readAloud,
        // Web's `quotesSupported` rule: everything but the Assistants endpoints, which keep every
        // file upstream, so neither a retry nor a local copy leaves them behind.
        recoveryAllowed = uiState.quotesSupportedOnEndpoint,
        recoveryBranchSupported = uiState.forkExcludeFilesSupported,
        recoveryBusy = uiState.isForkInProgress || uiState.history.fileExclusionSaving,
        onRetryWithoutFiles = actions::retryWithoutFiles,
        onBranchWithoutFiles = actions::branchWithoutFiles,
        recoveryExclusionSupported = uiState.gates.fileExclusionSupported,
        recoveryExcluded = uiState.history.excludedFiles,
        onRetryWithoutOlderFiles = actions::retryWithoutOlderFiles,
        onLoadFileExclusion = actions::loadFileExclusion,
        ownerTexts = uiState.ownerTexts,
        onRetryOwnerTexts = actions::retryOwnerTexts,
        onFork = actions::showForkOptions,
        deleteHost = deleteHost,
        historyHost = historyHost,
        currentlyReadingMessageId = uiState.currentlyReadingMessageId,
        editing = uiState.editing,
        onEditTextChange = actions::onEditTextChanged,
        onEditPartTextChange = actions::onEditPartTextChanged,
        onEditSave = actions::saveEdit,
        onEditRerun = actions::rerunEdit,
        onEditCancel = actions::cancelEditing,
        baseUrl = uiState.serverUrl,
        fontSizeMultiplier = fontSizeMultiplier,
        isRefreshing = uiState.isRefreshingMessages,
        onRefresh = actions::refreshMessages,
        userAvatarUrl = uiState.userAvatarUrl,
        userName = uiState.userName,
        streamingAvatar = uiState.avatars.streaming,
        streamingSenderName = streamingSenderName,
        streamingAuthorHidden = uiState.avatars.streamingAuthorHidden,
        showImageDescriptions = showImageDescriptions,
        chatLayoutStyle = chatLayoutStyle,
        showAvatars = showAvatars,
        showBubbles = showBubbles,
        useKatex = useKatex,
        searchQuery = if (uiState.isSearchOpen) uiState.searchQuery else null,
        searchMatchIndices = uiState.searchMatchIndices,
        currentSearchMatchIndex = uiState.currentSearchMatchIndex,
        searchFocusRequest = uiState.searchFocusRequest,
        jumpFlash = uiState.jumpFlash,
        jumpPending = uiState.jumpPending,
        onSearchScrollHandle = actions::onSearchScrollHandled,
        bottomContentPadding = bottomContentPadding,
        scrollToBottomPadding = scrollToBottomPadding,
        topContentPadding = topContentPadding,
        pendingAction = uiState.renderablePendingAction,
        onNearBottomChange = onNearBottomChange,
        modifier = modifier,
    )
}

/**
 * The selection's icon, as web's landing draws it (`ConvoIcon`): the selected spec's ([iconSource]: its
 * `iconURL`, its preset's, its agent's avatar, else its endpoint's brand), the selected agent's avatar
 * (the agents glyph without one), else the selected endpoint's configured `iconURL` (`iconURL ||
 * configured`), else its brand. Null before anything is selected. The landing hero and the "+" sheet's
 * Model cell both draw it.
 */
internal fun ChatUiState.selectionIcon(): IconSource? {
    val spec = modelSpecs?.list?.find { it.name == selectedSpec }
    return when {
        spec != null -> spec.iconSource(agents, serverUrl, endpointConfigs)
        selectedEndpoint.isBlank() -> null
        // No agent yet is the selection before seeding, not a choice to draw.
        selectedEndpoint == EndpointConstants.AGENTS -> selectedModel?.let {
            IconSource(
                endpointName = EndpointConstants.AGENTS,
                imageUrl = selectedAgent()?.avatarUrl?.let { resolveAvatarUrl(it, serverUrl) },
            )
        }
        else -> resolveIconSource(
            endpointConfigs[selectedEndpoint]?.iconURL?.takeIf(::isImageUrl),
            selectedEndpoint,
            serverUrl,
            endpointConfigs,
        )
    }
}

/**
 * The new chat's icon: [selectionIcon]; null keeps the app tile. Under `interface.landingHeading:
 * "greeting"` it is null, as web's `Landing.tsx` drops the entity icon there.
 */
internal fun ChatUiState.landingHeroIcon(): LandingHeroIcon? =
    selectionIcon()
        ?.takeUnless { gates.landingGreetingHeading }
        ?.let { LandingHeroIcon(endpointName = it.endpointName, iconUrl = it.imageUrl, provider = it.provider) }

/**
 * The name a reply in progress goes by until the server's saved one replaces it: the agent's name
 * under the agents endpoint, else the server's sender chain (`getEphemeralSender`): the custom name
 * (under `enforce`, the spec preset's, as the server sends the preset), the spec's label, the
 * endpoint's `modelDisplayLabel`. Then the model, where `getResponseSender` isn't ported.
 */
fun ChatUiState.replySenderName(fallback: String): String {
    val model = selectedModel
    if (selectedEndpoint == EndpointConstants.AGENTS && model != null) {
        return agents.find { it.id == model }?.name ?: model
    }
    val customName = if (parametersSetBySpec) {
        activeSpec?.preset?.let { it.modelLabel ?: it.chatGptLabel }
    } else {
        modelParameters.customName
    }
    return customName?.takeIf { it.isNotBlank() }
        ?: modelSpecs?.labelFor(selectedSpec)
        ?: endpointConfigs[selectedEndpoint]?.modelDisplayLabel
        ?: model
        ?: fallback
}

private fun ChatUiState.selectedAgent() =
    agents.takeIf { selectedEndpoint == EndpointConstants.AGENTS }?.find { it.id == selectedModel }

/** What the new-chat screen says. Null fields keep [LandingContent]'s defaults. */
internal data class LandingText(
    /** Replaces the time-of-day greeting. */
    val title: String? = null,
    /** Replaces "How can I help". */
    val description: String? = null,
    /** The prominent agent line under the greeting; only a temporary chat, whose title is fixed, uses it. */
    val agentName: String? = null,
    /** The small model label that opens the picker. */
    val caption: String? = null,
    /** [agentName] once temporary chat's fixed title has replaced [title]. */
    val temporaryAgentName: String? = null,
    /** [caption] once temporary chat's fixed title has replaced [title]: never folded into it. */
    val temporaryCaption: String? = null,
)

/**
 * The landing's words, as web's `Landing.tsx`: the selected agent's name, else the spec's label when
 * it has `showOnLanding`, is the title; the description is the agent's, then that spec's, then the
 * spec preset's `greeting` (which applies without `showOnLanding`, as a new chat carries the preset's
 * greeting), with `{{user.name}}` filled in. A temporary chat keeps its own title and subtitle: both sets are returned whatever the
 * flag, because the landing switches each line as temporary chat's band reaches it. [agentName] is the selected agent's,
 * resolved by the caller; for an agent spec it wins over the spec's label, as on web. An agent not
 * (yet) in the list is captioned [agentFallbackLabel], so the landing still opens the picker.
 * Under `interface.landingHeading: "greeting"` the greeting stays the title whatever is selected.
 */
internal fun ChatUiState.landingText(agentName: String?, agentFallbackLabel: String? = null): LandingText {
    val spec = modelSpecs?.list?.find { it.name == selectedSpec }
    val specLabel = modelSpecs?.labelFor(selectedSpec)
    // An agent's raw "model" is its id, which says nothing.
    val modelLabel = specLabel ?: when {
        selectedEndpoint != EndpointConstants.AGENTS ->
            endpointConfigs[selectedEndpoint]?.modelLabel(selectedModel) ?: selectedModel
        agentName == null && selectedModel != null -> agentFallbackLabel
        else -> null
    }
    val branded = spec?.takeIf { it.showOnLanding == true }
    val description = listOf(selectedAgent()?.description, branded?.description, spec?.preset?.greeting)
        .firstOrNull { !it.isNullOrBlank() }
        ?.insertUserName(profileName)
        ?.takeIf { it.isNotBlank() }
    // `interface.landingHeading: "greeting"`: the greeting stays the title, as web's empty `name`.
    // Web's header selector still names the agent; mobile has no header selector, so the caption
    // under the greeting names it instead.
    if (gates.landingGreetingHeading) {
        return LandingText(
            description = description,
            caption = agentName ?: modelLabel,
            temporaryAgentName = agentName,
            temporaryCaption = modelLabel,
        )
    }
    val title = agentName ?: branded?.displayLabel
    return LandingText(
        title = title,
        description = description,
        caption = modelLabel.takeUnless { it == title },
        temporaryAgentName = agentName,
        temporaryCaption = modelLabel,
    )
}
