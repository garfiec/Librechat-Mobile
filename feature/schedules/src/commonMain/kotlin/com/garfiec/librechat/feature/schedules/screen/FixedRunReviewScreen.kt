package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunReviewViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunTarget
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun FixedRunReviewScreen(
    target: FixedRunTarget,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: FixedRunReviewViewModel = koinViewModel { parametersOf(target) },
) {
    val uiState by viewModel.uiState.collectAsState()
    FixedRunReviewContent(
        uiState = uiState,
        actions = FixedRunReviewActions(
            onBack = onBack,
            onCheck = viewModel::check,
            onOpenChat = { onOpenConversation(target.conversationId) },
            onStop = viewModel::stop,
            onDraftChange = viewModel::onDraftChange,
            onPickDecision = viewModel::onPickDecision,
            onSelectCall = viewModel::onSelectCall,
            onCollapsedChange = viewModel::onCollapsedChange,
            onCancelAutoAdvance = viewModel::cancelAutoAdvance,
            onSubmit = viewModel::submit,
        ),
        modifier = modifier,
    )
}
