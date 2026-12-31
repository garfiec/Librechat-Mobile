package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.ui.platform.rememberAppLinkOpener
import com.garfiec.librechat.feature.schedules.viewmodel.ActivitySubject
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunRow
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunsViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/**
 * Activity of everything, or of one [subject]; [everyone] opens it on everyone's, for a manager of events. [reloads] fires when a link opens this
 * screen while it is already on top.
 */
@Composable
fun ScheduleRunHistoryScreen(
    subject: ActivitySubject,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onReview: (ScheduleRunRow) -> Unit,
    modifier: Modifier = Modifier,
    everyone: Boolean = false,
    reloads: Flow<Unit> = emptyFlow(),
    viewModel: ScheduleRunsViewModel = koinViewModel { parametersOf(subject, everyone) },
    foregroundSignal: ForegroundSignal = koinInject(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val links = rememberAppLinkOpener()
    // Nav3 retains this ViewModel and runs move without this client: read again on a return inside
    // the app (ON_RESUME), on the app's return to the front (this entry's lifecycle doesn't follow
    // it), and on a notification's link to this entry already on top.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    LaunchedEffect(viewModel, reloads, foregroundSignal) {
        merge(foregroundSignal.isForeground.drop(1).filter { it }.map { }, reloads).collect { viewModel.refresh() }
    }

    ScheduleRunHistoryContent(
        uiState = uiState,
        actions = ScheduleRunsActions(
            onBack = onBack,
            onRetry = { viewModel.refresh() },
            onRefresh = { viewModel.refresh(isUserInitiated = true) },
            onLoadMore = viewModel::loadMore,
            onOpenConversation = onOpenConversation,
            onReview = onReview,
            onOpenLink = links::open,
            onResultFilterChange = viewModel::setResultFilter,
            onScopeChange = viewModel::setEveryone,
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
    viewModel: ScheduleRunsViewModel = koinViewModel(key = "recent-runs:$scheduleId") {
        parametersOf(ActivitySubject(scheduleId = scheduleId))
    },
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
