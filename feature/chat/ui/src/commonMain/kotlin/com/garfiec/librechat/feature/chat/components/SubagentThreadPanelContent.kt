package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerControls
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_close
import com.garfiec.librechat.feature.chat.resources.cd_exit_fullscreen
import com.garfiec.librechat.feature.chat.resources.cd_fullscreen
import com.garfiec.librechat.feature.chat.resources.retry
import com.garfiec.librechat.feature.chat.resources.subagent_thread_panel_earlier
import com.garfiec.librechat.feature.chat.resources.subagent_thread_panel_earlier_failed
import com.garfiec.librechat.feature.chat.resources.subagent_thread_panel_empty
import com.garfiec.librechat.feature.chat.resources.subagent_thread_panel_failed
import com.garfiec.librechat.feature.chat.resources.subagent_thread_panel_not_found
import com.garfiec.librechat.feature.chat.resources.subagent_thread_panel_read_only
import com.garfiec.librechat.feature.chat.resources.subagent_threads_title
import com.garfiec.librechat.feature.chat.screen.SharedChatDisplay
import com.garfiec.librechat.feature.chat.viewmodel.SubagentThreadPanelError
import com.garfiec.librechat.feature.chat.viewmodel.SubagentThreadPanelUiState
import org.jetbrains.compose.resources.stringResource

/** What the child-thread panel can ask for. */
class SubagentThreadPanelActions(
    val onClose: () -> Unit,
    val onRefresh: () -> Unit,
    val onLoadEarlier: () -> Unit,
    val onCopyMessage: (messageId: String) -> Unit,
)

/**
 * A child thread read whole (v0.9.0-rc1), in the panel the screen lays over or beside the chat: the
 * same message list the chat draws, read-only, with the pages before the loaded ones on request.
 */
@Composable
fun SubagentThreadPanelContent(
    title: String,
    state: SubagentThreadPanelUiState,
    display: SharedChatDisplay,
    controls: ArtifactViewerControls,
    actions: SubagentThreadPanelActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        PanelHeader(
            title = title.ifBlank { stringResource(Res.string.subagent_threads_title) },
            controls = controls,
            onClose = actions.onClose,
        )
        val error = state.error
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                state.isLoading -> LoadingIndicator()
                error != null -> EmptyState(
                    title = stringResource(
                        if (error == SubagentThreadPanelError.NOT_FOUND) {
                            Res.string.subagent_thread_panel_not_found
                        } else {
                            Res.string.subagent_thread_panel_failed
                        },
                    ),
                    icon = if (error == SubagentThreadPanelError.NOT_FOUND) Icons.Outlined.LinkOff else Icons.Outlined.CloudOff,
                    action = if (error == SubagentThreadPanelError.FAILED) {
                        { AdaptiveOutlinedButton(onClick = actions.onRefresh) { Text(stringResource(Res.string.retry)) } }
                    } else {
                        null
                    },
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
                state.displayMessages.isEmpty() -> EmptyState(title = stringResource(Res.string.subagent_thread_panel_empty))
                else -> Column(Modifier.fillMaxSize()) {
                    if (state.canLoadEarlier) EarlierRow(state, actions.onLoadEarlier)
                    MessageList(
                        displayMessages = state.displayMessages,
                        isStreaming = false,
                        streamingContent = { "" },
                        onSiblingNavigation = { _, _ -> },
                        onEditMessage = {},
                        onRegenerateMessage = {},
                        onCopyMessage = actions.onCopyMessage,
                        readOnly = true,
                        baseUrl = state.baseUrl,
                        fontSizeMultiplier = display.fontSizeMultiplier,
                        isRefreshing = state.isRefreshing,
                        onRefresh = actions.onRefresh,
                        showImageDescriptions = display.showImageDescriptions,
                        chatLayoutStyle = display.chatLayoutStyle,
                        showAvatars = display.showAvatars,
                        showBubbles = display.showBubbles,
                        useKatex = display.useKatex,
                        bottomContentPadding = 24.dp,
                        recordsGlassBackdrop = false,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(Res.string.subagent_thread_panel_read_only),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelHeader(title: String, controls: ArtifactViewerControls, onClose: () -> Unit) {
    val tint = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().padding(start = if (controls.inSheet) 16.dp else 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!controls.inSheet) {
            AdaptiveIconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.cd_close), tint = tint)
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val collapse = controls.onCollapse
        val expand = controls.onExpand
        when {
            collapse != null -> AdaptiveIconButton(onClick = collapse) {
                Icon(Icons.Default.FullscreenExit, contentDescription = stringResource(Res.string.cd_exit_fullscreen), tint = tint)
            }
            expand != null -> AdaptiveIconButton(onClick = expand) {
                Icon(Icons.Default.Fullscreen, contentDescription = stringResource(Res.string.cd_fullscreen), tint = tint)
            }
        }
        if (controls.inSheet) {
            AdaptiveIconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.cd_close), tint = tint)
            }
        }
    }
}

@Composable
private fun EarlierRow(state: SubagentThreadPanelUiState, onLoadEarlier: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.earlierFailed) {
            Text(
                stringResource(Res.string.subagent_thread_panel_earlier_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
        }
        AdaptiveTextButton(onClick = onLoadEarlier, enabled = !state.isLoadingEarlier) {
            Text(stringResource(if (state.earlierFailed) Res.string.retry else Res.string.subagent_thread_panel_earlier))
        }
    }
}
