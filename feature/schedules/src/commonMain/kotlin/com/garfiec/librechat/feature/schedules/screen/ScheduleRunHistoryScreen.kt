package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunRow
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunsViewModel
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** The run history of every schedule, or of [scheduleId]'s. */
@Composable
fun ScheduleRunHistoryScreen(
    scheduleId: String?,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onReview: (ScheduleRunRow) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ScheduleRunsViewModel = koinViewModel { parametersOf(scheduleId) },
) {
    val uiState by viewModel.uiState.collectAsState()
    // Nav3 retains this ViewModel, and runs move while a chat opened from here is on top, or while
    // the app is away: a notification's link back here finds this entry already on top.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    ScheduleRunHistoryContent(
        uiState = uiState,
        actions = ScheduleRunsActions(
            onBack = onBack,
            onRetry = { viewModel.refresh() },
            onRefresh = { viewModel.refresh(isUserInitiated = true) },
            onLoadMore = viewModel::loadMore,
            onOpenConversation = onOpenConversation,
            onReview = onReview,
        ),
        modifier = modifier,
    )
}

/** The editor's Recent runs of the saved schedule [scheduleId]. */
@Composable
fun ScheduleRecentRunsSection(
    scheduleId: String,
    onOpenConversation: (String) -> Unit,
    onReview: (ScheduleRunRow) -> Unit,
    onSeeAll: () -> Unit,
    viewModel: ScheduleRunsViewModel = koinViewModel(key = "recent-runs:$scheduleId") { parametersOf(scheduleId) },
) {
    val uiState by viewModel.uiState.collectAsState()
    LaunchedEffect(Unit) { viewModel.refresh() }
    ScheduleRecentRuns(
        uiState = uiState,
        onOpenConversation = onOpenConversation,
        onReview = onReview,
        onSeeAll = onSeeAll,
    )
}
