package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.notifications.ScheduledChatsNotificationAsk
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.schedule_disabled_agent
import com.garfiec.librechat.feature.schedules.resources.schedule_disabled_permission
import com.garfiec.librechat.feature.schedules.resources.schedule_disabled_project
import com.garfiec.librechat.feature.schedules.resources.schedule_disabled_project_required
import com.garfiec.librechat.feature.schedules.resources.schedule_run_now_failed
import com.garfiec.librechat.feature.schedules.resources.schedule_run_skipped_balance
import com.garfiec.librechat.feature.schedules.resources.schedule_run_skipped_capacity
import com.garfiec.librechat.feature.schedules.resources.schedule_run_skipped_overlap
import com.garfiec.librechat.feature.schedules.resources.schedule_run_skipped_rate_limited
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_required
import com.garfiec.librechat.feature.schedules.resources.schedule_signed_in
import com.garfiec.librechat.feature.schedules.resources.schedule_turned_on_some
import com.garfiec.librechat.feature.schedules.resources.schedules_unavailable_clustered
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationsViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.SchedulesListNotice
import com.garfiec.librechat.feature.schedules.viewmodel.SchedulesListViewModel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun SchedulesListScreen(
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onEdit: (String) -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenRuns: () -> Unit = {},
    onOpenAgent: (agentId: String) -> Unit = {},
    viewModel: SchedulesListViewModel = koinViewModel(),
    signInViewModel: ScheduleSignInViewModel = koinViewModel(),
    onOpenConnections: () -> Unit = {},
    onOpenEvent: (automationId: String) -> Unit = {},
    onCreateEvent: (provider: String) -> Unit = {},
    eventsViewModel: EventAutomationsViewModel = koinViewModel(),
    agent: AutomationsAgent? = null,
) {
    val events by eventsViewModel.uiState.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val signIn by signInViewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    // Nav3 retains this ViewModel, so `init` will not run again after the editor pops. Everything
    // on a card also moves without this client acting, which is why nothing here is cached. Each
    // return also marks what the cards show as seen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        eventsViewModel.refresh()
    }

    ScheduledChatsNotificationAsk(available = uiState.schedules.isNotEmpty(), snackbarHostState = snackbarHostState)

    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearError()
        }
    }
    LaunchedEffect(uiState.notice) {
        uiState.notice?.let {
            if (it == SchedulesListNotice.SIGN_IN_REQUIRED) {
                snackbarHostState.showSignInRequired(signInViewModel)
            } else {
                snackbarHostState.showSnackbar(getString(it.message()))
            }
            viewModel.clearError()
        }
    }
    EventNoticeSnackbar(events.notice, snackbarHostState, eventsViewModel::consumeNotice)
    LaunchedEffect(uiState.turnOnShortfall) {
        uiState.turnOnShortfall?.let {
            snackbarHostState.showSnackbar(getString(Res.string.schedule_turned_on_some, it.turnedOn, it.asked))
            viewModel.clearError()
        }
    }
    LaunchedEffect(signInViewModel, viewModel) {
        signInViewModel.signedIn.collect {
            signInViewModel.consumeSignedIn()
            viewModel.onSignedIn()
        }
    }

    SchedulesListScreenContent(
        uiState = uiState,
        actions = SchedulesListActions(
            onBack = onBack,
            onCreate = onCreate,
            onEdit = onEdit,
            onOpenConversation = onOpenConversation,
            onSetEnabled = viewModel::setEnabled,
            onRunNow = { schedule -> viewModel.runNow(schedule, onOpenConversation) },
            onDelete = viewModel::delete,
            onOpenConsent = viewModel::openConsent,
            consent = viewModel.consentActions,
            onOpenRuns = onOpenRuns,
            onOpenConnections = onOpenConnections,
            onOpenAgent = onOpenAgent,
            signIn = rememberScheduleSignInActions(signInViewModel, onStart = viewModel::signInStartedFor),
            onTurnOnOffered = viewModel::turnOnOffered,
            onDismissTurnOnOffer = viewModel::dismissTurnOnOffer,
        ),
        signIn = signIn,
        events = events,
        eventActions = eventAutomationActions(eventsViewModel, onOpen = onOpenEvent, onCreate = onCreateEvent),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
        agent = agent,
    )
}

private fun SchedulesListNotice.message(): StringResource = when (this) {
    SchedulesListNotice.CLUSTERED -> Res.string.schedules_unavailable_clustered
    SchedulesListNotice.SIGN_IN_REQUIRED -> Res.string.schedule_sign_in_required
    SchedulesListNotice.SIGNED_IN -> Res.string.schedule_signed_in
    SchedulesListNotice.RUN_OVERLAP -> Res.string.schedule_run_skipped_overlap
    SchedulesListNotice.RUN_BALANCE -> Res.string.schedule_run_skipped_balance
    SchedulesListNotice.RUN_CAPACITY -> Res.string.schedule_run_skipped_capacity
    SchedulesListNotice.RUN_RATE_LIMITED -> Res.string.schedule_run_skipped_rate_limited
    SchedulesListNotice.RUN_FAILED -> Res.string.schedule_run_now_failed
    SchedulesListNotice.AGENT_DELETED -> Res.string.schedule_disabled_agent
    SchedulesListNotice.PERMISSION_REVOKED -> Res.string.schedule_disabled_permission
    SchedulesListNotice.PROJECT_DELETED -> Res.string.schedule_disabled_project
    SchedulesListNotice.PROJECT_REQUIRED -> Res.string.schedule_disabled_project_required
}
