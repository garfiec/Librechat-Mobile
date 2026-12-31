package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_merged
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorNotice
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorOpening
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorViewModel
import org.jetbrains.compose.resources.getString
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** Creates or edits an event automation. [onDone] gets its id, once its tools are settled too. */
@Composable
fun EventEditorScreen(
    opening: EventEditorOpening,
    onBack: () -> Unit,
    onDone: (automationId: String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EventEditorViewModel = koinViewModel { parametersOf(opening) },
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val currentOnBack by rememberUpdatedState(onBack)
    val currentOnDone by rememberUpdatedState(onDone)
    LaunchedEffect(uiState.isDone) {
        if (uiState.isDone) uiState.savedId?.let { currentOnDone(it) }
    }
    LaunchedEffect(uiState.exitRequested) {
        if (uiState.exitRequested) currentOnBack()
    }
    LaunchedEffect(uiState.notice) {
        if (uiState.notice == EventEditorNotice.MERGED) {
            snackbarHostState.showSnackbar(getString(Res.string.event_merged))
            viewModel.consumeNotice()
        }
    }
    EventEditorContent(
        uiState = uiState,
        actions = EventEditorActions(
            onBack = viewModel::onBackRequested,
            onChange = viewModel::update,
            onSave = viewModel::save,
            onRetry = viewModel::load,
            onResolveMerge = viewModel::resolveMerge,
            onDiscard = viewModel::discardChanges,
            onDismissDiscard = viewModel::dismissDiscardConfirmation,
            grant = viewModel.consentActions,
            workspaces = with(viewModel.workspacePicker) {
                EventWorkspaceActions(
                    onOpen = viewModel::chooseWorkspaces,
                    onUse = viewModel::useWorkspaces,
                    onClose = ::close,
                    onBrowse = ::browse,
                    onSelect = ::select,
                    onSetCheckout = ::setCheckout,
                    onSetAdditional = ::setAdditional,
                    onRefresh = ::refresh,
                )
            },
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}
