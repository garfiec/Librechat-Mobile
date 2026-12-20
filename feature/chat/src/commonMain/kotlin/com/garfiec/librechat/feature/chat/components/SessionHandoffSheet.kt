package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.feature.chat.util.HandoffSelection
import com.garfiec.librechat.feature.chat.viewmodel.HandoffAgentOption
import com.garfiec.librechat.feature.chat.viewmodel.SessionHandoffViewModel
import org.koin.compose.viewmodel.koinViewModel

/**
 * Session handoff for [conversationId] (0.8.10-rc1). Its view model is keyed by the chat and lives
 * as long as the chat screen, so a confirmation sent once is never offered again on reopening.
 */
@Composable
internal fun SessionHandoffSheet(
    conversationId: String,
    selection: HandoffSelection?,
    targets: List<HandoffAgentOption>,
    onOpenConversation: (String) -> Unit,
    onDismiss: () -> Unit,
    viewModel: SessionHandoffViewModel = koinViewModel(key = "session-handoff:$conversationId"),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnOpen by rememberUpdatedState(onOpenConversation)
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(viewModel, conversationId, selection, targets) {
        viewModel.bind(conversationId, selection, targets)
    }
    DisposableEffect(viewModel) { onDispose { viewModel.onSheetClosed() } }
    val pendingOpen = state.pendingOpen
    LaunchedEffect(pendingOpen) {
        if (pendingOpen != null) {
            viewModel.onOpened()
            currentOnDismiss()
            currentOnOpen(pendingOpen)
        }
    }
    val actions = remember(viewModel) {
        SessionHandoffActions(
            onSelectTarget = viewModel::selectTarget,
            onInputChange = viewModel::updateInput,
            onReview = viewModel::review,
            onBack = viewModel::backToDraft,
            onConfirm = viewModel::confirm,
            onCheckStatus = viewModel::checkStatus,
            onStartFresh = viewModel::startFresh,
            onOpenCopy = { copy ->
                currentOnDismiss()
                currentOnOpen(copy)
            },
            onDismiss = { currentOnDismiss() },
        )
    }
    SessionHandoffSheetContent(state = state, actions = actions)
}
