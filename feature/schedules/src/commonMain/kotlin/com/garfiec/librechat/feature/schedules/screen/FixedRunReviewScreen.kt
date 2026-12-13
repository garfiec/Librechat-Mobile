package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunReviewViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** The review of one fixed-chat run. [reopens] fires when a link opens this review while it is already on top. */
@Composable
fun FixedRunReviewScreen(
    target: FixedRunTarget,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    reopens: Flow<Unit> = emptyFlow(),
    viewModel: FixedRunReviewViewModel = koinViewModel { parametersOf(target) },
) {
    val uiState by viewModel.uiState.collectAsState()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onShown() }
    LaunchedEffect(viewModel, reopens) { reopens.collect { viewModel.onShown() } }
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
