package com.garfiec.librechat.feature.chat.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.feature.chat.components.ComparisonDualPane
import com.garfiec.librechat.feature.chat.components.ComparisonLane
import com.garfiec.librechat.feature.chat.components.ComparisonPane
import com.garfiec.librechat.feature.chat.components.ComparisonPaneEmpty
import com.garfiec.librechat.feature.chat.components.ComparisonPaneModelSelector
import com.garfiec.librechat.feature.chat.components.ComparisonTabBar
import com.garfiec.librechat.feature.chat.components.MESSAGE_LIST_BOTTOM_GAP
import com.garfiec.librechat.feature.chat.components.MessageList
import com.garfiec.librechat.feature.chat.components.SecondaryMessageList
import com.garfiec.librechat.feature.chat.components.StoppedReplyAction
import com.garfiec.librechat.feature.chat.components.comparisonSyncLead
import com.garfiec.librechat.feature.chat.components.rememberComparisonScrollSync
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.action_keep_and_continue
import com.garfiec.librechat.feature.chat.util.buildComparisonDisplayMessages
import com.garfiec.librechat.feature.chat.viewmodel.ChatActions
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.StreamingText
import kotlinx.coroutines.flow.StateFlow
import org.jetbrains.compose.resources.stringResource

/**
 * Shared Compare Models layout for both platforms. Lays out the primary/secondary
 * panes side-by-side on wide chats ([wide]) or as a tab pager on phones. On a wide chat it also
 * hosts Compare setup: the second pane is the picker until the user starts the comparison.
 * Derives each pane's content from the persisted per-agent parts (see
 * [buildComparisonDisplayMessages]). All pieces are `commonMain`; the only
 * platform-variant is [onCopyMessage] (Android writes the system clipboard, iOS
 * keeps its own copy behavior) and the [modifier] each caller supplies for sizing
 * (Android weights it in a Column, iOS fills the Box above the input overlay).
 */
@Composable
internal fun ComparisonPanes(
    uiState: ChatUiState,
    /** The live text of both lanes, read only by their streaming items (see ChatContent). */
    streamingText: () -> StreamingText,
    actions: ChatActions,
    compareSyncScroll: StateFlow<Boolean>,
    senderName: String,
    fontSizeMultiplier: Float,
    showImageDescriptions: Boolean,
    chatLayoutStyle: String,
    showAvatars: Boolean,
    showBubbles: Boolean,
    useKatex: Boolean,
    bottomContentPadding: Dp,
    /** Where the side-by-side cards end; see ChatScreen. */
    paneBottomInset: Dp,
    /** Where the jump-to-bottom button floats over the composer; see ChatScreen. */
    scrollToBottomPadding: Dp?,
    /** Copy on either pane's bubble; `secondary` names pane B, so a Compare reply copies the lane shown. */
    onCopyMessage: (messageId: String, secondary: Boolean) -> Unit,
    onShowSecondaryModelSheet: () -> Unit,
    onComparisonTabChange: (Int) -> Unit,
    /** Side by side (≥ [ComparisonWideBreakpoint]) rather than tabs; measured once by the screen. */
    wide: Boolean,
    compareSetupPick: CompareSetupPick,
    /** Wide setup's "Browse all models": the full setup sheet over the panes. */
    onBrowseAllModels: () -> Unit,
    compareSetupActions: CompareSetupActions,
    primaryLaneLabel: String,
    /** Pane A's scroll position, shared with the single list it replaces (see ChatContent). */
    primaryListState: LazyListState,
    /** Pane B's scroll position, hoisted beside pane A's (see ChatContent). */
    secondaryListState: LazyListState,
    modifier: Modifier = Modifier,
    /** The pull-up tools sheet's nested-scroll bridge, for the live panes (not setup). */
    listPullUpModifier: Modifier = Modifier,
    /** The pull-up sheet's direct drag, for a live pane with no messages: only its centred column scrolls. */
    emptyPanePullUpModifier: Modifier = Modifier,
) {
    val comparisonState = uiState.comparisonState

    val canBranch = comparisonState.parallelMessageId != null &&
        !comparisonState.primaryIsStreaming &&
        !comparisonState.secondaryIsStreaming

    // A cut-short comparison reply is picked up one lane at a time: each pane keeps its own answer
    // and continues it (ComparisonModeDelegate.keepAndContinue).
    val keepAndContinueLabel = stringResource(Res.string.action_keep_and_continue)
    val stoppedId = uiState.continuableReplyId?.takeIf { canBranch && uiState.canStartRun }
    fun stoppedFor(agentId: String?) = stoppedId?.let { id ->
        agentId?.let { agent -> StoppedReplyAction(id, keepAndContinueLabel) { actions.keepAndContinue(agent) } }
    }

    val primaryDisplayMessages = remember(
        uiState.displayMessages,
        comparisonState.parallelMessageId,
        comparisonState.primaryFinalContent,
        senderName,
    ) {
        buildComparisonDisplayMessages(
            uiState.displayMessages,
            secondary = false,
            comparisonState.parallelMessageId,
            comparisonState.primaryFinalContent,
            senderName,
        )
    }
    // Named like the lane everywhere else (tab, pane header, composer).
    val secondaryModelName = comparisonLaneLabel(
        comparisonState.secondaryEndpoint,
        comparisonState.secondaryModel,
        uiState.agents,
        uiState.laneBSpec,
        uiState.modelSpecs,
        uiState.endpointConfigs,
    )
    // The persisted parallel message carries only the primary's endpoint/iconURL: pane B's bubbles
    // take its own lane's avatar instead.
    val laneBAvatar = uiState.avatars.laneB
    val secondaryDisplayMessages = remember(
        uiState.displayMessages,
        comparisonState.parallelMessageId,
        comparisonState.secondaryFinalContent,
        secondaryModelName,
        laneBAvatar,
    ) {
        buildComparisonDisplayMessages(
            uiState.displayMessages,
            secondary = true,
            comparisonState.parallelMessageId,
            comparisonState.secondaryFinalContent,
            secondaryModelName,
            secondaryAvatar = laneBAvatar,
        )
    }

    // Side by side, the cards themselves end above the composer, so a list inside one needs only
    // a little room at its foot; the tab pager's lists run under the composer and need all of it.
    val listBottomPadding = if (wide) PaneListBottomPadding else bottomContentPadding
    val paneScrollToBottomPadding = if (wide) null else scrollToBottomPadding

    // Reading room past the last line, so a reply's end can be scrolled up clear of the composer.
    // The same in both panes, so their ends still meet. Measured from pane A's list; both panes are
    // the same height. In both layouts: on a phone it gives each tab the same comfortable end to
    // read into.
    val settingUp = comparisonState.isSettingUp
    val emptyPaneModifier = if (settingUp) Modifier else emptyPanePullUpModifier
    var paneListHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val extraEndSpace = with(density) { (paneListHeightPx * PaneEndSpaceFraction).toDp() }
        .minus(listBottomPadding + MESSAGE_LIST_BOTTOM_GAP)
        .coerceAtLeast(0.dp)
    val extraEndPx = with(density) { extraEndSpace.toPx() }

    val syncScrollPreferred by compareSyncScroll.collectAsState()
    val scrollSync = rememberComparisonScrollSync(
        primary = primaryListState,
        secondary = secondaryListState,
        enabled = wide && !settingUp && syncScrollPreferred &&
            primaryDisplayMessages.isNotEmpty() && secondaryDisplayMessages.isNotEmpty(),
        isStreaming = uiState.isStreaming || comparisonState.primaryIsStreaming || comparisonState.secondaryIsStreaming,
        extraEndPx = extraEndPx,
    )
    val syncHold = { scrollSync.holdingTails }
    val primaryMessageListBody: @Composable () -> Unit = {
        if (primaryDisplayMessages.isEmpty() && !comparisonState.primaryIsStreaming && !uiState.isStreaming) {
            ComparisonPaneEmpty(
                ComparisonLane.A,
                primaryLaneLabel,
                bottomPadding = listBottomPadding,
                modifier = emptyPaneModifier,
            )
        } else {
            MessageList(
                recordsGlassBackdrop = false,
                listState = primaryListState,
                displayMessages = primaryDisplayMessages,
                isStreaming = comparisonState.primaryIsStreaming || uiState.isStreaming,
                justSettledMessageId = uiState.justSettledMessageId,
                streamingContent = if (comparisonState.primaryIsStreaming) {
                    { streamingText().primary }
                } else {
                    { streamingText().content }
                },
                activeToolCalls = if (comparisonState.primaryIsStreaming) {
                    comparisonState.primaryActiveToolCalls
                } else {
                    uiState.activeToolCalls
                },
                sandboxStartingToolCallIds = uiState.sandboxStartingToolCallIds,
                streamingAttachments = uiState.streamingAttachments,
                onSiblingNavigation = actions::switchBranch,
                onEditMessage = actions::startEditing,
                onRegenerateMessage = actions::regenerateMessage,
                onCopyMessage = { messageId -> onCopyMessage(messageId, false) },
                onFeedback = actions::submitFeedback,
                feedbackEnabled = uiState.gates.feedbackEnabled,
                canResubmit = uiState.canStartRun,
                stoppedReply = stoppedFor(comparisonState.primaryAgentId),
                onReadAloud = actions::readAloud,
                onFork = actions::showForkOptions,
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
                streamingSenderName = senderName,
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
                bottomContentPadding = listBottomPadding,
                scrollToBottomPadding = paneScrollToBottomPadding,
                // The comparison container is already padded clear of the floating bar.
                topContentPadding = 0.dp,
                syncHold = syncHold,
                extraEndSpace = extraEndSpace,
                modifier = Modifier.fillMaxSize().onSizeChanged { paneListHeightPx = it.height },
            )
        }
    }
    // Movable so pane A's list (its scroll position and rendered messages) survives Start, which
    // moves it from the setup panes into the live ones.
    val latestPrimaryMessageList by rememberUpdatedState(primaryMessageListBody)
    val primaryMessageList = remember { movableContentOf { latestPrimaryMessageList() } }

    val secondaryMessageList: @Composable () -> Unit = {
        if (secondaryDisplayMessages.isEmpty() && !comparisonState.secondaryIsStreaming) {
            ComparisonPaneEmpty(
                ComparisonLane.B,
                secondaryModelName,
                bottomPadding = listBottomPadding,
                modifier = emptyPaneModifier,
            )
        } else {
            SecondaryMessageList(
                displayMessages = secondaryDisplayMessages,
                isStreaming = comparisonState.secondaryIsStreaming,
                justSettledMessageId = uiState.justSettledMessageId,
                streamingContent = { streamingText().secondary },
                onCopyMessage = { messageId -> onCopyMessage(messageId, true) },
                activeToolCalls = comparisonState.secondaryActiveToolCalls,
                sandboxStartingToolCallIds = uiState.sandboxStartingToolCallIds,
                streamingAttachments = uiState.streamingAttachments,
                error = null,
                baseUrl = uiState.serverUrl,
                fontSizeMultiplier = fontSizeMultiplier,
                streamingAvatar = uiState.avatars.laneB,
                streamingSenderName = secondaryModelName,
                showImageDescriptions = showImageDescriptions,
                chatLayoutStyle = chatLayoutStyle,
                showAvatars = showAvatars,
                showBubbles = showBubbles,
                useKatex = useKatex,
                bottomContentPadding = listBottomPadding,
                scrollToBottomPadding = paneScrollToBottomPadding,
                userAvatarUrl = uiState.userAvatarUrl,
                userName = uiState.userName,
                listState = secondaryListState,
                syncHold = syncHold,
                extraEndSpace = extraEndSpace,
                stoppedReply = stoppedFor(comparisonState.secondaryAgentId),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    val onContinuePrimary = if (canBranch && comparisonState.primaryAgentId != null) {
        { actions.branchFromComparison(comparisonState.primaryAgentId) }
    } else {
        null
    }
    val onContinueSecondary = if (canBranch && comparisonState.secondaryAgentId != null) {
        { actions.branchFromComparison(comparisonState.secondaryAgentId) }
    } else {
        null
    }

    // Setup only reaches here on a wide chat (a narrow one sets up in a sheet over its own screen).
    Box(modifier = modifier) {
        if (wide && settingUp) {
            CompareSetupPanes(
                uiState = uiState,
                pick = compareSetupPick,
                actions = compareSetupActions,
                primaryLabel = primaryLaneLabel,
                // Staged like the phone sheet's A, so Cancel leaves the chat's own model untouched.
                onChangePrimary = {
                    compareSetupPick.target = ComparisonLane.A
                    onBrowseAllModels()
                },
                onBrowseAll = {
                    compareSetupPick.target = ComparisonLane.B
                    onBrowseAllModels()
                },
                // The composer floats over the panes; the message lists inset for it, so must these.
                bottomContentPadding = paneBottomInset,
                primaryContent = primaryMessageList,
            )
        } else if (wide) {
            ComparisonDualPane(
                primaryModelSelector = {
                    ComparisonPaneModelSelector(
                        lane = ComparisonLane.A,
                        label = primaryLaneLabel,
                        onClick = actions::openModelSheet,
                    )
                },
                secondaryModelSelector = {
                    ComparisonPaneModelSelector(
                        lane = ComparisonLane.B,
                        label = secondaryModelName,
                        onClick = onShowSecondaryModelSheet,
                    )
                },
                // The lead goes to whichever pane a finger lands on; outside the movable content so
                // pane A's list itself is untouched.
                primaryContent = {
                    Box(Modifier.fillMaxSize().comparisonSyncLead(scrollSync, ComparisonPane.A)) { primaryMessageList() }
                },
                secondaryContent = {
                    Box(Modifier.fillMaxSize().comparisonSyncLead(scrollSync, ComparisonPane.B)) { secondaryMessageList() }
                },
                bottomInset = paneBottomInset,
                onContinueWithPrimary = onContinuePrimary,
                onContinueWithSecondary = onContinueSecondary,
                syncScroll = syncScrollPreferred.takeIf {
                    primaryDisplayMessages.isNotEmpty() && secondaryDisplayMessages.isNotEmpty()
                },
                onSyncScrollChange = actions::setCompareSyncScroll,
                modifier = Modifier.fillMaxSize().then(listPullUpModifier),
            )
        } else {
            ComparisonTabBar(
                primaryModelName = primaryLaneLabel,
                secondaryModelName = secondaryModelName,
                primaryContent = primaryMessageList,
                secondaryContent = secondaryMessageList,
                onContinueWithPrimary = onContinuePrimary,
                onContinueWithSecondary = onContinueSecondary,
                onTabChange = onComparisonTabChange,
                modifier = Modifier.fillMaxSize().then(listPullUpModifier),
            )
        }
    }
}

private val PaneListBottomPadding = 16.dp
private const val PaneEndSpaceFraction = 1f / 3f
