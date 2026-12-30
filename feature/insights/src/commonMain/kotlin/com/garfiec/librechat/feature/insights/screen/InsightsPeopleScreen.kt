package com.garfiec.librechat.feature.insights.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.garfiec.librechat.feature.insights.viewmodel.InsightsViewModel
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun InsightsPeopleScreen(
    startQuiet: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: InsightsViewModel = koinViewModel { parametersOf(false) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var quiet by rememberSaveable { mutableStateOf(startQuiet) }
    InsightsPeopleContent(
        uiState = uiState,
        figures = rememberFigures(uiState),
        quiet = quiet,
        onQuietChange = { quiet = it },
        onBack = onBack,
        onRefresh = viewModel::refresh,
        onRetry = viewModel::retry,
        modifier = modifier,
    )
}
