package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.insights.viewmodel.InsightsViewModel
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun InsightsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: InsightsViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val format = LocalDateTimeFormat.current
    val overview = uiState.overview
    val oneAgent = uiState.answered?.focus?.agentId != null
    val figures = remember(overview, format, oneAgent) { overview?.let { insightsFigures(it, format, oneAgent) } }
    val actions = remember(viewModel, onBack) {
        InsightsActions(
            onBack = onBack,
            onRefresh = viewModel::refresh,
            onRetry = viewModel::retry,
            onPeriodChange = viewModel::setPeriod,
            onDatesChange = viewModel::setDates,
            onFocusChange = viewModel::setFocus,
        )
    }
    InsightsScreenContent(uiState = uiState, figures = figures, actions = actions, modifier = modifier)
}
