package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFocus
import com.garfiec.librechat.feature.insights.viewmodel.InsightsUiState
import com.garfiec.librechat.feature.insights.viewmodel.InsightsViewModel
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** [focus] is what a link asked for, or null. */
@Composable
fun InsightsScreen(
    focus: InsightsFocus?,
    onBack: () -> Unit,
    onOpenPeople: (quiet: Boolean) -> Unit,
    onOpenConversations: () -> Unit,
    onOpenUsage: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: InsightsViewModel = koinViewModel { parametersOf(focus) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val offersUsage by viewModel.offersUsage.collectAsStateWithLifecycle()
    val actions = remember(viewModel, offersUsage, onBack, onOpenPeople, onOpenConversations, onOpenUsage) {
        InsightsActions(
            onBack = onBack,
            onRefresh = viewModel::refresh,
            onRetry = viewModel::retry,
            onPeriodChange = viewModel::setPeriod,
            onDatesChange = viewModel::setDates,
            onFocusChange = viewModel::setFocus,
            onOpenPeople = onOpenPeople,
            onOpenConversations = onOpenConversations,
            onOpenUsage = onOpenUsage.takeIf { offersUsage },
        )
    }
    InsightsScreenContent(uiState = uiState, figures = rememberFigures(uiState), actions = actions, modifier = modifier)
}

@Composable
internal fun rememberFigures(uiState: InsightsUiState): InsightsFigures? {
    val format = LocalDateTimeFormat.current
    val overview = uiState.overview
    val oneAgent = uiState.answered?.focus?.agentId != null
    return remember(overview, format, oneAgent) { overview?.let { insightsFigures(it, format, oneAgent) } }
}
