package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.ui.platform.rememberAppLinkOpener
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_error_agent
import com.garfiec.librechat.feature.schedules.resources.event_error_conflict
import com.garfiec.librechat.feature.schedules.resources.event_error_connection
import com.garfiec.librechat.feature.schedules.resources.event_error_generic
import com.garfiec.librechat.feature.schedules.resources.event_error_project
import com.garfiec.librechat.feature.schedules.resources.event_gone
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationsNotice
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationsViewModel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** One event automation, from the Automations list or from the event's card in a chat. */
@Composable
fun EventAutomationScreen(
    automationId: String,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    onSeeAllActivity: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EventAutomationsViewModel = koinViewModel { parametersOf(automationId) },
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val links = rememberAppLinkOpener()
    val currentOnBack by rememberUpdatedState(onBack)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    LaunchedEffect(uiState.notice) {
        if (uiState.notice == EventAutomationsNotice.DELETED) {
            viewModel.consumeNotice()
            currentOnBack()
        }
    }
    EventNoticeSnackbar(uiState.notice, snackbarHostState, viewModel::consumeNotice)
    EventAutomationContent(
        automationId = automationId,
        uiState = uiState,
        actions = eventAutomationActions(viewModel, onOpen = {}, onEdit = { onEdit() }),
        onBack = onBack,
        onOpenConversation = onOpenConversation,
        onSeeAllActivity = onSeeAllActivity,
        onOpenWeb = links::open,
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

internal fun eventAutomationActions(
    viewModel: EventAutomationsViewModel,
    onOpen: (String) -> Unit = {},
    onEdit: (String) -> Unit = {},
    onCreate: (provider: String) -> Unit = {},
) = EventAutomationActions(
    onCreate = onCreate,
    onEdit = onEdit,
    onOpenTest = viewModel::openTest,
    onTest = viewModel::test,
    onCloseTest = viewModel::closeTest,
    onRunNow = viewModel::runNow,
    onOpen = onOpen,
    onSetEnabled = viewModel::setEnabled,
    onDelete = viewModel::delete,
    onOpenGrant = viewModel::openGrant,
    onRetry = viewModel::refresh,
    grant = viewModel.consentActions,
)

/** Says a refused write in words; a delete says nothing, its automation is simply gone. */
@Composable
internal fun EventNoticeSnackbar(notice: EventAutomationsNotice?, host: SnackbarHostState, onConsume: () -> Unit) {
    val currentOnConsume by rememberUpdatedState(onConsume)
    LaunchedEffect(notice) {
        val message = notice?.message() ?: return@LaunchedEffect
        host.showSnackbar(getString(message))
        currentOnConsume()
    }
}

private fun EventAutomationsNotice.message(): StringResource? = when (this) {
    EventAutomationsNotice.CONFLICT -> Res.string.event_error_conflict
    EventAutomationsNotice.GONE -> Res.string.event_gone
    EventAutomationsNotice.AGENT_UNAVAILABLE -> Res.string.event_error_agent
    EventAutomationsNotice.CONNECTION_GONE -> Res.string.event_error_connection
    EventAutomationsNotice.PROJECT_UNAVAILABLE -> Res.string.event_error_project
    EventAutomationsNotice.FAILED -> Res.string.event_error_generic
    EventAutomationsNotice.DELETED -> null
}
