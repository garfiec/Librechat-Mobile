package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.common.lifecycle.ForegroundSignal
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.ui.components.acl.AclSharingSheet
import com.garfiec.librechat.feature.schedules.components.eventSetupNoticeLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_connection_share
import com.garfiec.librechat.feature.schedules.resources.event_connection_share_everyone
import com.garfiec.librechat.feature.schedules.resources.event_provider_webhook
import com.garfiec.librechat.feature.schedules.viewmodel.EventConnectionsViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.EventDeadLettersViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun EventConnectionsScreen(
    onBack: () -> Unit,
    onOpenEveryone: () -> Unit,
    onOpenDeadLetters: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EventConnectionsViewModel = koinViewModel(),
    foregroundSignal: ForegroundSignal = koinInject(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val sharing by viewModel.access.state.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val uriHandler = LocalUriHandler.current
    // A connection finished in the browser shows on the return from it, which this entry's lifecycle
    // doesn't follow everywhere.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    LaunchedEffect(viewModel, foregroundSignal) {
        foregroundSignal.isForeground.drop(1).filter { it }.collect { viewModel.refresh() }
    }
    LaunchedEffect(uiState.openUrl) {
        val url = uiState.openUrl ?: return@LaunchedEffect
        viewModel.consumeUrl()
        runCatching { uriHandler.openUri(url) }.onFailure { viewModel.onBrowserFailed() }
    }
    EventSetupSnackbar(uiState.notice, snackbarHostState, viewModel::consumeNotice)

    EventConnectionsContent(
        uiState = uiState,
        actions = EventConnectionsActions(
            onBack = onBack,
            onRetry = viewModel::refresh,
            onConnect = viewModel::connect,
            onStopAwaiting = viewModel::stopAwaiting,
            onDismissArrived = viewModel::dismissArrived,
            onShare = viewModel::openAccess,
            onSetSuspended = viewModel::setSuspended,
            onRemoveConnection = viewModel::askToRemove,
            onRemoveSource = viewModel::askToRemove,
            onConfirmRemoval = viewModel::confirmRemoval,
            onCancelRemoval = viewModel::cancelRemoval,
            onAddToken = viewModel::addToken,
            onSignIn = viewModel::signIn,
            onSignInOutcome = viewModel::onSignInOutcome,
            onUseAccount = viewModel::useAccount,
            onAddSource = viewModel::addSource,
            onRotateSecret = viewModel::rotateSecret,
            onRetireSecret = viewModel::retireSecret,
            onSecretSaved = viewModel::onSecretSaved,
            onClearFormError = viewModel::clearFormError,
            onOpenEveryone = onOpenEveryone,
            onOpenDeadLetters = onOpenDeadLetters,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
    AclSharingSheet(
        state = sharing,
        title = stringResource(Res.string.event_connection_share),
        publicLabel = stringResource(Res.string.event_connection_share_everyone),
        actions = viewModel.accessActions,
        onDismiss = viewModel::closeAccess,
        selfId = uiState.userId,
    )
}

@Composable
fun EventDeadLettersScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: EventDeadLettersViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    EventSetupSnackbar(uiState.notice, snackbarHostState, viewModel::consumeNotice)
    EventDeadLettersContent(
        uiState = uiState,
        actions = EventDeadLettersActions(
            onBack = onBack,
            onRetry = viewModel::refresh,
            onLoadMore = viewModel::loadMore,
            onRepeat = viewModel::repeat,
            onDismiss = viewModel::dismiss,
        ),
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

@Composable
private fun EventSetupSnackbar(notice: EventSetupNotice?, host: SnackbarHostState, onConsume: () -> Unit) {
    val currentOnConsume by rememberUpdatedState(onConsume)
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        val name = when (notice.name) {
            EventProviders.GITHUB -> "GitHub"
            EventProviders.LINEAR -> "Linear"
            EventProviders.WEBHOOK -> getString(Res.string.event_provider_webhook)
            else -> notice.name
        }
        host.showSnackbar(getString(eventSetupNoticeLabel(notice.kind), name), duration = SnackbarDuration.Long)
        currentOnConsume()
    }
}
