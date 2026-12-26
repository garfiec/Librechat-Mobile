package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.model.EventChatSource
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.core.model.preferences.ChatHeaderAlignment
import com.garfiec.librechat.core.model.preferences.ChatHeaderContent
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AgentPinTarget
import com.garfiec.librechat.core.ui.components.LocalAddAgentToHomeScreen
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.components.consumeUnhandledTouches
import com.garfiec.librechat.core.ui.components.menuDragAnchor
import com.garfiec.librechat.core.ui.components.menuDragPressEffect
import com.garfiec.librechat.core.ui.components.pressBounce
import com.garfiec.librechat.core.ui.components.rememberMenuDragSelection
import com.garfiec.librechat.core.ui.components.rememberPressBounce
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.MaterialBarStyle
import com.garfiec.librechat.core.ui.platform.verticalBarColumn
import com.garfiec.librechat.core.ui.theme.isLiquidGlass
import com.garfiec.librechat.feature.chat.components.veil.LocalModeVeil
import com.garfiec.librechat.feature.chat.components.veil.modeVeilOrigin
import com.garfiec.librechat.feature.chat.components.veil.rememberVeilTarget
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_edit_title
import com.garfiec.librechat.feature.chat.resources.cd_more_options
import com.garfiec.librechat.feature.chat.resources.cd_open_drawer
import com.garfiec.librechat.feature.chat.resources.select_model
import com.garfiec.librechat.feature.chat.resources.title_edit_discard
import com.garfiec.librechat.feature.chat.resources.title_edit_discard_prompt
import com.garfiec.librechat.feature.chat.resources.title_edit_keep_editing
import com.garfiec.librechat.feature.chat.screen.rememberChatModelLabel
import com.garfiec.librechat.feature.chat.util.HandoffSelection
import com.garfiec.librechat.feature.chat.util.handoffAgentOptions
import com.garfiec.librechat.feature.chat.util.handoffSelection
import com.garfiec.librechat.feature.chat.viewmodel.ChatActions
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.HandoffAgentOption
import com.garfiec.librechat.feature.chat.viewmodel.sideChatTipMessageId
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource

/**
 * The chat screen's floating top bar, shared by Android and iOS. Chips (hamburger, the configurable
 * content bubble, optional temp-chat toggle, options) are drawn over a top-down [chatTopBarScrim]
 * so chat content scrolls up *behind* a gently dimmed status-bar region rather than being capped by
 * an opaque app bar — a ChatGPT/Telegram-style header. The in-conversation search bar is pinned
 * directly beneath the chips so the overlay measures as one unit.
 *
 * The bubble is configurable along two mobile-only axes ([ChatUiState.chatHeaderContent] /
 * [ChatUiState.chatHeaderAlignment]): it shows the conversation title (long-press to edit in place),
 * the selected model (tap to open the model selector), or nothing. Showing the model here is an
 * opt-in that partially reverses the default decluttering choice of keeping model/params on the
 * composer "+" menu; the title remains the default.
 *
 * Most actions are wired straight to [actions]; only the triggers whose dialog hosting differs by
 * platform (preset load/save, rename) and the navigation callbacks are passed in.
 *
 * On a [widePane] (the chat pane, not the window, at least 600dp) the chat's pull request is a chip
 * in the bar and leaves the ⋮ menu; on a narrow one it stays in the menu (and above the composer).
 *
 * In [railMode] (an `AdaptiveRailBox`'s `RailTopBar` with vertical bars), either style draws only the
 * title here and its controls go to the side rail, in [chatBarItems]' order.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatFloatingTopBarContent(
    uiState: ChatUiState,
    actions: ChatActions,
    onLoadPreset: () -> Unit,
    onSavePreset: () -> Unit,
    onRename: () -> Unit,
    contextRingDialogs: ContextRingDialogs,
    /** MCP App sessions open outside the panel, for the ⋮ item; [onOpenApps] shows them. */
    openApps: Int,
    onOpenApps: () -> Unit,
    /** The conversation's background tasks; null for a temporary chat, which has none. */
    backgroundTasks: BackgroundTasksState?,
    /** The trace viewer sheet for a conversation, hosted here outside the ⋮ popup. */
    traceViewerSheet: @Composable (conversationId: String, isStreaming: Boolean, onDismiss: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    /** The session handoff sheet for a conversation, hosted here outside the ⋮ popup. */
    sessionHandoffSheet: @Composable (
        conversationId: String,
        selection: HandoffSelection?,
        targets: List<HandoffAgentOption>,
        onDismiss: () -> Unit,
    ) -> Unit = { _, _, _, _ -> },
    onOpenDrawer: (() -> Unit)? = null,
    onShowAllMedia: (() -> Unit)? = null,
    onOpenPromptsLibrary: (() -> Unit)? = null,
    widePane: Boolean = false,
    railMode: Boolean = false,
    onNewChat: (() -> Unit)? = null,
    /** Opens the schedule editor preset to post into this chat; null leaves the item out. */
    onScheduleInChat: ((conversationId: String) -> Unit)? = null,
) {
    var showContextSheet by remember { mutableStateOf(false) }
    var showCompactConfirm by remember { mutableStateOf(false) }
    var showTraceViewer by remember { mutableStateOf(false) }
    var showHandoff by remember { mutableStateOf(false) }
    // Exactly one of the bar chip and the ⋮ item exists at a time; the rail keeps it in ⋮.
    val showPullRequestChip = !railMode && widePane && uiState.pullRequest.pullRequest != null
    val conversationId = uiState.conversationId
    val conversationTitle = uiState.conversationTitle
    // Interactive on the new-chat landing; once a temporary chat is active it stays visible (ON) as
    // a persistent indicator. Gated on TEMPORARY_CHAT.USE.
    // Under an administrator's forced temporary mode it shows locked on, even without the role.
    val showTempChatToggle = (conversationId == null || uiState.isTemporaryChat) &&
        (uiState.temporaryChatEnabled || uiState.temporaryChatEnforced)

    // The server refuses a fixed schedule on a chat an event subscription posts into.
    val eventStarted = remember(uiState.messages) {
        uiState.messages.any { message -> message.trigger?.let(EventChatSource::of) != null }
    }
    val addAgentToHomeScreen = LocalAddAgentToHomeScreen.current
    val selectedAgentTarget =
        remember(uiState.selectedEndpoint, uiState.selectedModel, uiState.agents, uiState.serverUrl) {
            if (uiState.selectedEndpoint != EndpointConstants.AGENTS) return@remember null
            val agentId = uiState.selectedModel?.takeIf { it.isNotBlank() } ?: return@remember null
            val agent = uiState.agents.firstOrNull { it.id == agentId }
            val name = agent?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@remember null
            AgentPinTarget(
                agentId = agentId,
                name = name,
                avatarUrl = resolveAvatarUrl(agent.avatarUrl, uiState.serverUrl),
            )
        }
    // Equal gates across streamed tokens, so the menu's item lists are rebuilt only when a gate moves.
    val overflowGates = ChatOverflowGates(
        conversationId = conversationId,
        hasShowAllMedia = onShowAllMedia != null,
        presetsEnabled = uiState.presetsEnabled,
        hasPromptsLibrary = onOpenPromptsLibrary != null,
        promptsEnabled = uiState.promptsEnabled,
        // Compare is two pickers; with none to offer it has nothing to set up.
        multiConvoEnabled = uiState.multiConvoEnabled && uiState.modelPickerShown,
        traceViewerAvailable = uiState.traceViewerAvailable,
        contextUsage = uiState.contextUsage,
        contextUsageEnabled = uiState.contextUsageEnabled,
        contextBarPlacement = uiState.contextBarPlacement,
        compactNudgeVisible = uiState.compactNudge != null,
        sharedLinksEnabled = uiState.sharedLinksEnabled,
        firstTurnStreaming = uiState.isFirstTurnStreaming,
        bookmarksEnabled = uiState.bookmarksEnabled,
        isTemporaryChat = uiState.isTemporaryChat,
        hasPullRequest = uiState.pullRequest.pullRequest != null && !showPullRequestChip,
        openApps = openApps,
        findInRail = railMode,
        sessionHandoffEnabled = uiState.gates.sessionHandoffEnabled && !uiState.isConversationReadOnly,
        scheduleInChatEnabled = onScheduleInChat != null && uiState.gates.fixedSchedulesEnabled &&
            !uiState.isConversationReadOnly && uiState.selectedEndpoint == EndpointConstants.AGENTS &&
            uiState.selectedModel != null && !eventStarted,
        sideChatAvailable = uiState.sideChatTipMessageId != null,
        canAddAgentToHomeScreen = addAgentToHomeScreen != null && selectedAgentTarget != null,
    )
    val overflowSections = remember(overflowGates) { chatOverflowSections(overflowGates) }
    val onOverflowItem: (ChatOverflowItem) -> Unit = { item ->
        when (item) {
            ChatOverflowItem.OPEN_APPS -> onOpenApps()
            ChatOverflowItem.SEARCH -> actions.openSearch()
            ChatOverflowItem.SIDE_CHAT -> actions.openSideChat()
            ChatOverflowItem.SHOW_ALL_MEDIA -> onShowAllMedia?.invoke()
            ChatOverflowItem.LOAD_PRESET -> onLoadPreset()
            ChatOverflowItem.SAVE_PRESET -> onSavePreset()
            ChatOverflowItem.PROMPTS_LIBRARY -> onOpenPromptsLibrary?.invoke()
            ChatOverflowItem.COMPARE -> when {
                uiState.comparisonState.isEnabled -> actions.stopComparison()
                uiState.comparisonState.isSettingUp -> actions.cancelComparisonSetup()
                else -> actions.beginComparisonSetup()
            }
            ChatOverflowItem.TRACE -> showTraceViewer = true
            ChatOverflowItem.CONTEXT_USAGE -> showContextSheet = true
            ChatOverflowItem.COMPACT -> showCompactConfirm = true
            ChatOverflowItem.PULL_REQUEST -> actions.openPullRequestSheet()
            ChatOverflowItem.CONVERSATION_INFO -> actions.openConversationInfo()
            ChatOverflowItem.SHARE -> actions.shareConversation()
            ChatOverflowItem.BOOKMARKS -> actions.openBookmarks()
            ChatOverflowItem.RENAME -> onRename()
            ChatOverflowItem.DUPLICATE -> actions.duplicateConversation()
            ChatOverflowItem.HANDOFF -> showHandoff = true
            ChatOverflowItem.SCHEDULE_IN_CHAT -> conversationId?.let { onScheduleInChat?.invoke(it) }
            ChatOverflowItem.ADD_AGENT_TO_HOME_SCREEN -> selectedAgentTarget?.let { addAgentToHomeScreen?.invoke(it) }
            ChatOverflowItem.ARCHIVE -> actions.archiveConversation()
            ChatOverflowItem.DELETE -> actions.showDeleteConfirmation()
        }
    }

    // A tap on the toggle is the one change of the flag that sweeps the veil (see ModeVeilState);
    // the ViewModel ignores it once the conversation exists, so neither sweeps nor buzzes then.
    val veil = LocalModeVeil.current
    val haptics = LocalHapticFeedback.current
    val toggleContext = rememberUpdatedState(
        uiState.isTemporaryChat to (conversationId == null && !uiState.temporaryChatEnforced),
    )
    val currentOnNewChat by rememberUpdatedState(onNewChat)
    val hasNewChat = onNewChat != null
    val barActions = remember(actions, veil, haptics, hasNewChat) {
        ChatTopBarActions(
            onRename = actions::renameConversation,
            onOpenModelSheet = actions::openModelSheet,
            onToggleTemporaryChat = {
                val (isOn, togglable) = toggleContext.value
                if (togglable) {
                    veil?.requestUserToggle(to = !isOn)
                    haptics.performHapticFeedback(if (isOn) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                }
                actions.toggleTemporaryChat()
            },
            onSearchQueryChange = actions::onSearchQueryChanged,
            onPreviousMatch = actions::previousSearchMatch,
            onNextMatch = actions::nextSearchMatch,
            onCloseSearch = actions::closeSearch,
            onOpenPullRequest = actions::openPullRequestSheet,
            onNewChat = if (hasNewChat) ({ currentOnNewChat?.invoke() }) else null,
            onFind = actions::openSearch,
            onStopWatch = actions::stopEventWatch,
            onRetryWatches = actions::retryEventWatches,
        )
    }
    val contextRing = uiState.contextGaugeDetails?.let { details ->
        ContextRingState(
            details,
            actions::compactConversation.takeIf { uiState.canCompactNow },
            actions::snoozeCompactNudge,
            contextRingDialogs,
            actions::openConversationInfo.takeIf { uiState.conversationId != null },
        )
    }

    // Back closes find-in-page before it leaves the chat, as the bar's close button does. A sheet
    // over the chat registers later, so its own back still wins while it is up.
    val keyboardController = LocalSoftwareKeyboardController.current
    PlatformBackHandler(enabled = uiState.isSearchOpen) {
        keyboardController?.hide()
        actions.closeSearch()
    }

    if (isLiquidGlass || railMode) {
        SpecChatTopBar(
            uiState = uiState,
            actions = barActions,
            sections = overflowSections,
            onItem = onOverflowItem,
            onOpenDrawer = onOpenDrawer,
            showTempChatToggle = showTempChatToggle,
            showPullRequestChip = showPullRequestChip,
            openApps = openApps,
            rail = railMode,
            backgroundTasks = backgroundTasks,
            contextRing = contextRing,
            modifier = modifier,
        )
    } else {
        MaterialChatTopBar(
            uiState = uiState,
            actions = barActions,
            sections = overflowSections,
            onItem = onOverflowItem,
            onOpenDrawer = onOpenDrawer,
            showTempChatToggle = showTempChatToggle,
            showPullRequestChip = showPullRequestChip,
            openApps = openApps,
            backgroundTasks = backgroundTasks,
            modifier = modifier,
        )
    }
    backgroundTasks?.let { BackgroundTasksSheetHost(it) }
    // Every context ring's dialogs, the composer's included.
    contextRing?.let { ContextRingDialogsHost(it) }

    // The context-usage gauge's default home is just above the composer (Settings → Chat picks
    // its placement); see CommonChatInputCore. When the user routes it to the overflow menu, the
    // menu item hands the trigger here so the breakdown sheet opens outside the menu popup.
    // The ⋮ menu's compact suggestion confirms here, outside the popup, like the sheet above.
    val compactNudge = uiState.compactNudge
    if (showCompactConfirm && compactNudge != null) {
        CompactConfirmDialog(
            percent = compactNudge.percent,
            onDismiss = { showCompactConfirm = false },
            onNotNow = {
                showCompactConfirm = false
                actions.snoozeCompactNudge()
            },
            onCompact = {
                showCompactConfirm = false
                actions.compactConversation()
            },
        )
    }

    val sheetContextGauge = uiState.contextGaugeDetails
    if (showContextSheet && sheetContextGauge != null) {
        ContextUsageSheet(
            details = sheetContextGauge,
            onDismiss = { showContextSheet = false },
            onCompact = actions::compactConversation.takeIf { uiState.canCompactNow },
        )
    }

    // Hosted here like the context sheet, whichever surface opened it (the ⋮ item, the bar chip, the
    // composer chip). It reads the live state, so a poll that turns the checks green updates it in
    // place; it closes on its own if the pull request goes away (a chat switch, or an answer with none).
    val pullRequest = uiState.pullRequest.pullRequest
    if (uiState.pullRequest.sheetOpen && pullRequest != null) {
        PullRequestSheet(
            pullRequest = pullRequest,
            refreshFailed = uiState.pullRequest.refreshFailed,
            onRetry = actions::retryPullRequest,
            onDismiss = actions::dismissPullRequestSheet,
        )
    }

    // Hosted here rather than from the menu item, for the same reason the context sheet is:
    // a modal surface cannot open from inside the dropdown's popup.
    if (showTraceViewer && conversationId != null) {
        traceViewerSheet(conversationId, uiState.isStreaming) { showTraceViewer = false }
    }
    if (showHandoff && conversationId != null) {
        // Read as the sheet opens and again as the branch changes under it: a reply that ends
        // makes the branch available, one that starts takes it away.
        val selection = remember(uiState.displayMessages, conversationId, uiState.isStreaming) {
            handoffSelection(uiState.displayMessages.map { it.message }, conversationId, uiState.isStreaming)
        }
        val targets = remember(uiState.agents, uiState.serverUrl) {
            uiState.agents.handoffAgentOptions(uiState.serverUrl)
        }
        sessionHandoffSheet(conversationId, selection, targets) { showHandoff = false }
    }
}

/**
 * The bar drawn from [rememberChatTopBarSpec]: the Liquid Glass bar, or in either style the side rail
 * and its title heading ([rail]), with the in-conversation search field pinned beneath it.
 */
@Composable
private fun SpecChatTopBar(
    uiState: ChatUiState,
    actions: ChatTopBarActions,
    sections: List<List<ChatOverflowItem>>,
    onItem: (ChatOverflowItem) -> Unit,
    onOpenDrawer: (() -> Unit)?,
    showTempChatToggle: Boolean,
    showPullRequestChip: Boolean,
    openApps: Int,
    rail: Boolean,
    backgroundTasks: BackgroundTasksState?,
    contextRing: ContextRingState?,
    modifier: Modifier = Modifier,
) {
    val spec = rememberChatTopBarSpec(
        uiState = uiState,
        actions = actions,
        sections = sections,
        onItem = onItem,
        onOpenDrawer = onOpenDrawer,
        showTempChatToggle = showTempChatToggle,
        showPullRequestChip = showPullRequestChip,
        openApps = openApps,
        rail = rail,
        backgroundTasks = backgroundTasks,
        contextRing = contextRing,
    )
    AdaptiveTopBar(
        spec = spec,
        modifier = modifier,
        // Material's heading scrolls the thread under it, as the floating bar does.
        materialStyle = MaterialBarStyle(translucent = true),
        belowBar = {
            Column {
                AnimatedVisibility(
                    visible = uiState.isSearchOpen,
                    enter = expandVertically(),
                    exit = shrinkVertically(),
                ) {
                    InConvoSearchBar(
                        query = uiState.searchQuery,
                        onQueryChange = actions.onSearchQueryChange,
                        currentMatchIndex = uiState.currentSearchMatchIndex,
                        totalMatches = uiState.searchMatchIndices.size,
                        onPreviousMatch = actions.onPreviousMatch,
                        onNextMatch = actions.onNextMatch,
                        onClose = actions.onCloseSearch,
                    )
                }
                WatchingBanner(
                    state = uiState.history.watches,
                    onStop = actions.onStopWatch,
                    onRetry = actions.onRetryWatches,
                )
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MaterialChatTopBar(
    uiState: ChatUiState,
    actions: ChatTopBarActions,
    sections: List<List<ChatOverflowItem>>,
    onItem: (ChatOverflowItem) -> Unit,
    onOpenDrawer: (() -> Unit)?,
    showTempChatToggle: Boolean,
    showPullRequestChip: Boolean,
    openApps: Int,
    backgroundTasks: BackgroundTasksState?,
    modifier: Modifier = Modifier,
) {
    var showOverflowMenu by remember { mutableStateOf(false) }
    val conversationId = uiState.conversationId
    val conversationTitle = uiState.conversationTitle
    val fillWidth = uiState.chatHeaderAlignment == ChatHeaderAlignment.FILL
    val contentAlignment = when (uiState.chatHeaderAlignment) {
        ChatHeaderAlignment.LEFT, ChatHeaderAlignment.FILL -> Alignment.CenterStart
        ChatHeaderAlignment.CENTER -> Alignment.Center
    }

    val barVeil = rememberVeilTarget(uiState.isTemporaryChat)
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(barVeil.modifier)
                .then(rememberChatTopBarScrim(barVeil.crossed))
                .consumeUnhandledTouches()
                .statusBarsPadding()
                .windowInsetsPadding(WindowInsets.verticalBarColumn)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenDrawer != null) {
                val drawerBounce = rememberPressBounce()
                FloatingBarIconButton(
                    icon = Icons.Default.Menu,
                    contentDescription = stringResource(Res.string.cd_open_drawer),
                    onClick = onOpenDrawer,
                    modifier = Modifier.pressBounce(drawerBounce, enabled = !isLiquidGlass),
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            // The configurable content bubble. The flexible region always reserves the space between
            // the hamburger and the right-pinned controls, so the bubble can hug its content
            // (left/center) or fill the region, and `NONE` simply leaves the region empty.
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = contentAlignment,
            ) {
                when (uiState.chatHeaderContent) {
                    ChatHeaderContent.TITLE ->
                        if (conversationId != null && !conversationTitle.isNullOrBlank()) {
                            HeaderTitleChip(
                                title = conversationTitle,
                                conversationKey = conversationId,
                                fillWidth = fillWidth,
                                onCommit = actions.onRename,
                            )
                        }

                    ChatHeaderContent.MODEL -> {
                        val label = rememberChatModelLabel(
                            selectedEndpoint = uiState.selectedEndpoint,
                            selectedModel = uiState.selectedModel,
                            agents = uiState.agents,
                            selectedSpec = uiState.selectedSpec,
                            modelSpecs = uiState.modelSpecs,
                            endpointConfigs = uiState.endpointConfigs,
                        )
                        FloatingBarLabelChip(
                            text = label.displayModel ?: stringResource(Res.string.select_model),
                            fillWidth = fillWidth,
                            onClick = actions.onOpenModelSheet.takeIf { uiState.modelPickerShown },
                        )
                    }

                    ChatHeaderContent.NONE -> Unit
                }
            }
            Spacer(modifier = Modifier.width(8.dp))

            val pullRequest = uiState.pullRequest.pullRequest
            val presentation = uiState.pullRequest.presentation
            if (showPullRequestChip && pullRequest != null && presentation != null) {
                PullRequestBarChip(
                    pullRequest = pullRequest,
                    presentation = presentation,
                    onClick = actions.onOpenPullRequest,
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            backgroundTasks?.let { BackgroundTasksChip(it) }

            if (showTempChatToggle) {
                val tempChatBounce = rememberPressBounce()
                // The toggle is where the band starts, so on it turns violet first and off last.
                val toggleVeil = rememberVeilTarget(uiState.isTemporaryChat)
                FloatingBarChip(
                    modifier = Modifier
                        .size(FloatingBarChipSize)
                        .pressBounce(tempChatBounce, enabled = !isLiquidGlass)
                        .modeVeilOrigin(LocalModeVeil.current)
                        .then(toggleVeil.modifier),
                ) {
                    TempChatToggle(
                        isTemporary = uiState.isTemporaryChat,
                        onToggle = actions.onToggleTemporaryChat,
                        enforced = uiState.temporaryChatEnforced,
                        showsTemporary = toggleVeil.crossed,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
            }

            val overflowDrag = rememberMenuDragSelection()
            Box(
                modifier = Modifier.menuDragAnchor(
                    overflowDrag,
                    enabled = !isLiquidGlass,
                    onOpen = { showOverflowMenu = true },
                    onCancel = { showOverflowMenu = false },
                ),
            ) {
                // Material only: ⋮ turns into ⋯ while its menu is open.
                val moreRotation by animateFloatAsState(
                    targetValue = if (showOverflowMenu && !isLiquidGlass) 90f else 0f,
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 200f),
                    label = "moreRotation",
                )
                FloatingBarIconButton(
                    icon = Icons.Default.MoreVert,
                    contentDescription = stringResource(Res.string.cd_more_options),
                    onClick = { showOverflowMenu = true },
                    modifier = Modifier.menuDragPressEffect(overflowDrag),
                    iconRotation = { moreRotation },
                )
                ChatOverflowMenu(
                    expanded = showOverflowMenu,
                    onDismiss = { showOverflowMenu = false },
                    sections = sections,
                    isComparisonEnabled = uiState.comparisonState.isEnabled || uiState.comparisonState.isSettingUp,
                    canToggleComparison = uiState.canToggleComparison,
                    contextGauge = uiState.contextGaugeDetails,
                    shareLinkActive = uiState.shareLinkActive,
                    hasBookmark = uiState.hasBookmark,
                    pullRequest = uiState.pullRequest.pullRequest,
                    openApps = openApps,
                    onItem = onItem,
                    dragSelection = overflowDrag.takeIf { !isLiquidGlass },
                )
            }
        }

        // In-conversation search bar, pinned directly under the floating bar.
        AnimatedVisibility(
            visible = uiState.isSearchOpen,
            modifier = Modifier.windowInsetsPadding(WindowInsets.verticalBarColumn),
            enter = expandVertically(),
            exit = shrinkVertically(),
        ) {
            InConvoSearchBar(
                query = uiState.searchQuery,
                onQueryChange = actions.onSearchQueryChange,
                currentMatchIndex = uiState.currentSearchMatchIndex,
                totalMatches = uiState.searchMatchIndices.size,
                onPreviousMatch = actions.onPreviousMatch,
                onNextMatch = actions.onNextMatch,
                onClose = actions.onCloseSearch,
            )
        }
        WatchingBanner(
            state = uiState.history.watches,
            onStop = actions.onStopWatch,
            onRetry = actions.onRetryWatches,
            modifier = Modifier.windowInsetsPadding(WindowInsets.verticalBarColumn),
        )
    }
}

/**
 * The conversation-title bubble. Renders the title (ellipsized) and, on long-press, swaps in an
 * inline editor that commits via [onCommit] (the same `ChatViewModel.renameConversation` path as the
 * overflow Rename dialog). Edit state resets when [conversationKey] changes so switching chats never
 * leaves a stale editor open.
 */
@Composable
private fun HeaderTitleChip(
    title: String,
    conversationKey: String,
    fillWidth: Boolean,
    onCommit: (String) -> Unit,
) {
    var isEditing by remember(conversationKey) { mutableStateOf(false) }
    // On both chips, so the pop that opens the editor plays out on the editor.
    val holdCharge = rememberHoldCharge()

    if (isEditing) {
        FloatingBarContentChip(fillWidth = fillWidth, modifier = Modifier.holdChargeScale(holdCharge)) {
            HeaderTitleEditor(
                initial = title,
                fillWidth = fillWidth,
                onCommit = {
                    isEditing = false
                    onCommit(it)
                },
                onCancel = { isEditing = false },
            )
        }
    } else {
        FloatingBarLabelChip(
            text = title,
            fillWidth = fillWidth,
            modifier = Modifier.holdChargeScale(holdCharge),
            onLongClick = { isEditing = true },
            onLongClickLabel = stringResource(Res.string.cd_edit_title),
            holdCharge = holdCharge,
        )
    }
}

/**
 * Inline single-line title editor. Commit happens ONLY on the explicit IME Done action; any focus
 * loss (tapping the composer, opening the overflow menu, switching conversations, config change) or
 * the Escape key DISCARDS the edit. This makes a rename an explicit, confirmed action — the bar's
 * scrim ([consumeUnhandledTouches]) swallows background taps, so a commit-on-blur would otherwise
 * persist abandoned, half-typed titles. Done with an unchanged or blank value also discards, which
 * covers the case where the title updated underneath an untouched editor (e.g. async gen_title).
 * Dismissing the keyboard keeps focus, so it's watched separately: with nothing to save it ends the
 * edit, otherwise it asks before discarding, and Keep editing brings the keyboard back.
 */
@Composable
private fun HeaderTitleEditor(
    initial: String,
    fillWidth: Boolean,
    onCommit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    var settled by remember { mutableStateOf(false) }
    var everFocused by remember { mutableStateOf(false) }
    var confirmingDiscard by remember { mutableStateOf(false) }
    var reopeningKeyboard by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val windowInfo = LocalWindowInfo.current

    fun pendingTitle(): String? = value.text.trim().takeIf { it.isNotEmpty() && it != initial }

    fun commit() {
        if (settled) return
        settled = true
        pendingTitle()?.let(onCommit) ?: onCancel()
    }
    fun cancel() {
        if (settled) return
        settled = true
        onCancel()
    }

    BasicTextField(
        value = value,
        onValueChange = { value = it },
        singleLine = true,
        textStyle = MaterialTheme.typography.titleSmall.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit() }),
        modifier = Modifier
            .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier.widthIn(min = 120.dp, max = 240.dp))
            .padding(horizontal = 16.dp)
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Escape && event.type == KeyEventType.KeyUp) {
                    cancel()
                    true
                } else {
                    false
                }
            }
            .onFocusChanged { state ->
                if (state.isFocused) {
                    everFocused = true
                } else if (everFocused && !confirmingDiscard) {
                    // Focus left (composer, overflow, chat switch) — discard the unconfirmed edit.
                    cancel()
                }
            },
    )

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(ime, density) {
        // Only a keyboard that was up and went away; it isn't up yet when the editor opens. One that
        // hides because this window lost focus (app backgrounded, screen off, another window) wasn't
        // dismissed by the user.
        var shown = false
        snapshotFlow { ime.getBottom(density) > 0 }.collect { visible ->
            if (visible) {
                shown = true
            } else if (
                shown && windowInfo.isWindowFocused && !settled && !confirmingDiscard && !reopeningKeyboard
            ) {
                shown = false
                if (pendingTitle() == null) cancel() else confirmingDiscard = true
            }
        }
    }

    // A keyboard shown while the dialog's window has focus belongs to the dialog and closes with it,
    // which would read as another dismissal; wait for this window to have focus again.
    LaunchedEffect(reopeningKeyboard) {
        if (!reopeningKeyboard) return@LaunchedEffect
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        focusRequester.requestFocus()
        keyboard?.show()
        reopeningKeyboard = false
    }

    if (confirmingDiscard) {
        val keepEditing: () -> Unit = {
            confirmingDiscard = false
            reopeningKeyboard = true
        }
        AdaptiveAlertDialog(
            onDismissRequest = keepEditing,
            title = { Text(stringResource(Res.string.title_edit_discard_prompt)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingDiscard = false
                        cancel()
                    },
                ) { Text(stringResource(Res.string.title_edit_discard)) }
            },
            dismissButton = {
                TextButton(onClick = keepEditing) { Text(stringResource(Res.string.title_edit_keep_editing)) }
            },
        )
    }
}

/** The ViewModel calls the bar renderers make, so the ViewModel itself stays in [ChatFloatingTopBar]. */
@Immutable
internal class ChatTopBarActions(
    val onRename: (String) -> Unit,
    val onOpenModelSheet: () -> Unit,
    val onToggleTemporaryChat: () -> Unit,
    val onSearchQueryChange: (String) -> Unit,
    val onPreviousMatch: () -> Unit,
    val onNextMatch: () -> Unit,
    val onCloseSearch: () -> Unit,
    val onOpenPullRequest: () -> Unit,
    /** The side rail's New chat; null leaves it out. */
    val onNewChat: (() -> Unit)?,
    val onFind: () -> Unit,
    val onStopWatch: (watchId: String) -> Unit = {},
    val onRetryWatches: () -> Unit = {},
)
