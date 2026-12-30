package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerControls
import com.garfiec.librechat.feature.chat.components.artifact.MermaidRenderCache
import com.garfiec.librechat.feature.chat.components.artifact.fitToVisibleHeight
import com.garfiec.librechat.feature.chat.components.mcpapp.McpApps
import com.garfiec.librechat.feature.chat.screen.rememberSharedChatDisplay
import com.garfiec.librechat.feature.chat.screen.rememberSiteIconsChoice
import com.garfiec.librechat.feature.chat.util.serializeMessageForClipboard
import com.garfiec.librechat.feature.chat.util.toAttachmentDownload
import com.garfiec.librechat.feature.chat.viewmodel.FollowedSubagentThread
import com.garfiec.librechat.feature.chat.viewmodel.SiteIconPromptSession
import com.garfiec.librechat.feature.chat.viewmodel.SubagentThreadPanelViewModel
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/**
 * A child thread read whole in the screen's panel (v0.9.0-rc1), through the chat's own renderers,
 * read-only. Its view model is keyed by the thread, so another child opened in its place starts fresh.
 */
@Composable
internal fun SubagentThreadPanel(
    thread: FollowedSubagentThread,
    controls: ArtifactViewerControls,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SubagentThreadPanelViewModel =
        koinViewModel(key = "subagent-thread:${thread.parentConversationId}:${thread.threadId}"),
) {
    LaunchedEffect(viewModel, thread) { viewModel.open(thread) }
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val toolStatuses by viewModel.toolStatuses.collectAsStateWithLifecycle()
    val display = rememberSharedChatDisplay()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = rememberClipboardWriter()
    val current by rememberUpdatedState(state)
    val toolContent = remember(toolStatuses, viewModel) {
        ToolContentHost(
            statuses = toolStatuses,
            onRequest = viewModel::requestToolPart,
            // Nothing here is evicted, so an open card holds nothing.
            onRetain = {},
            onRelease = {},
        )
    }
    val actions = remember(viewModel, onClose, clipboard) {
        SubagentThreadPanelActions(
            onClose = onClose,
            onRefresh = viewModel::refresh,
            onLoadEarlier = viewModel::loadEarlier,
            onCopyMessage = { messageId ->
                current.displayMessages.firstOrNull { it.message.messageId == messageId }
                    ?.let { serializeMessageForClipboard(it.message) }
                    ?.takeIf { it.isNotBlank() }
                    ?.let { clipboard.copy(it, "Message") }
            },
        )
    }
    ChatRoot(
        inlineArtifactPrefs = display.inlineArtifactPrefs,
        mermaidRenderCache = remember { MermaidRenderCache() },
        parsedMarkdownCache = remember { ParsedMarkdownCache() },
        subagentProgress = emptyMap(),
        ptcTraces = emptyMap(),
        previewOverrides = emptyMap(),
        // A child never spawns its own child: there are no threads to list from here.
        conversationId = null,
        subagentThreadsSupported = false,
        mediaPreview = state.mediaPreview,
        onOpenMedia = viewModel::openMedia,
        onCloseMedia = viewModel::closeMedia,
        onDownloadAttachment = { viewModel.downloadAttachment(it).toAttachmentDownload() },
        onFileNotice = { message ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message)
            }
        },
        promptLibraryRevision = 0L,
        onRefreshPrompts = {},
        siteIcons = display.siteIcons,
        onSiteIconsChoice = rememberSiteIconsChoice(),
        onSiteIconsPromptDismiss = koinInject<SiteIconPromptSession>()::dismiss,
        onOpenMemories = null,
        onOpenEventAutomation = null,
        userKeyErrors = null,
        agentNames = emptyMap(),
        mcpSignIn = null,
        mcpApps = McpApps.ReadOnly,
        legacyUiResources = null,
        thinkingOpenByDefault = display.thinkingOpenByDefault,
        collapseLongUserMessages = display.collapseLongUserMessages,
        followResponse = display.followResponse,
        actionsOpenByDefault = display.actionsOpenByDefault,
        stepLineStyle = display.stepLineStyle,
        toolContent = toolContent,
    ) {
        // At half height the sheet stands partly below the window: the newest rows and the empty
        // state belong in the part on screen.
        Box(modifier.fitToVisibleHeight(controls)) {
            SubagentThreadPanelContent(
                title = thread.title,
                state = state,
                display = display,
                controls = controls,
                actions = actions,
            )
            AdaptiveSnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter))
        }
    }
}
