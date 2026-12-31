package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.insights.viewmodel.UsageViewModel
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun UsageScreen(onBack: () -> Unit, modifier: Modifier = Modifier, viewModel: UsageViewModel = koinViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val report by viewModel.report.state.collectAsStateWithLifecycle()
    val format = LocalDateTimeFormat.current
    val rows = remember(uiState.rows, format) { usageItemRows(uiState.rows, format.localeTag) }
    val totals = remember(uiState.totals, uiState.period, format) {
        uiState.period?.let { period -> uiState.totals?.let { usageFigures(it, period, format) } }
    }
    val actions = remember(viewModel, onBack) {
        UsageActions(
            onBack = onBack,
            onRefresh = viewModel::refresh,
            onRetry = viewModel::retry,
            onLoadMore = viewModel::loadMore,
            onPeriodChange = viewModel::setPeriod,
            onKindChange = viewModel::setKind,
            onReverseOrder = viewModel::reverseOrder,
            onOpen = { viewModel.openReport(it.source) },
        )
    }
    UsageContent(uiState = uiState, rows = rows, totals = totals, actions = actions, modifier = modifier)
    report?.let {
        ItemUsageSheet(
            state = it,
            onPeriodChange = viewModel.report::setPeriod,
            onRetry = viewModel.report::retry,
            onDismiss = viewModel.report::close,
        )
    }
}
