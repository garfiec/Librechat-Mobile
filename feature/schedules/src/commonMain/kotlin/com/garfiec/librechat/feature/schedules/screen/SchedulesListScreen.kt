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
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_required
import com.garfiec.librechat.feature.schedules.resources.schedules_unavailable_clustered
import com.garfiec.librechat.feature.schedules.viewmodel.SchedulesListNotice
import com.garfiec.librechat.feature.schedules.viewmodel.SchedulesListViewModel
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
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    // Nav3 retains this ViewModel, so `init` will not run again after the editor pops. Everything
    // on a card also moves without this client acting, which is why nothing here is cached. Each
    // return also marks what the cards show as seen.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }

    ScheduledChatsNotificationAsk(available = uiState.schedules.isNotEmpty(), snackbarHostState = snackbarHostState)

    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearError()
        }
    }
    LaunchedEffect(uiState.notice) {
        when (uiState.notice) {
            SchedulesListNotice.CLUSTERED -> {
                snackbarHostState.showSnackbar(getString(Res.string.schedules_unavailable_clustered))
                viewModel.clearError()
            }
            SchedulesListNotice.SIGN_IN_REQUIRED -> {
                snackbarHostState.showSnackbar(getString(Res.string.schedule_sign_in_required))
                viewModel.clearError()
            }
            null -> Unit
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
            onCloseConsent = viewModel::closeConsent,
            onConsentHoursChange = viewModel::onConsentHoursChanged,
            onConsentChoiceChange = viewModel::onConsentChoiceChanged,
            onConfirmConsent = viewModel::confirmConsent,
            onRevokeConsent = viewModel::revokeConsent,
            onReloadConsent = viewModel::reloadConsent,
            onOpenRuns = onOpenRuns,
            onOpenAgent = onOpenAgent,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}
