package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.insights.viewmodel.InsightsConversationsViewModel
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun InsightsConversationsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: InsightsConversationsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val format = LocalDateTimeFormat.current
    val rows = remember(uiState.conversations, format) {
        uiState.conversations.map { insightsConversationRow(it, format) }
    }
    val actions = remember(viewModel, onBack) {
        InsightsConversationsActions(
            onBack = onBack,
            onRefresh = viewModel::refresh,
            onRetry = viewModel::retry,
            onLoadMore = viewModel::loadMore,
            onSearchChange = viewModel::setSearch,
        )
    }
    InsightsConversationsContent(uiState = uiState, rows = rows, actions = actions, modifier = modifier)
}
