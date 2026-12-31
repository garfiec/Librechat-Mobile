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
import com.garfiec.librechat.feature.schedules.resources.schedule_authorize_changed
import com.garfiec.librechat.feature.schedules.resources.schedule_paused_signed_in
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_required
import com.garfiec.librechat.feature.schedules.resources.schedule_signed_in
import com.garfiec.librechat.feature.schedules.resources.schedule_target_locked
import com.garfiec.librechat.feature.schedules.resources.schedule_target_unavailable
import com.garfiec.librechat.feature.schedules.resources.schedules_unavailable_clustered
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleEditorNotice
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleEditorOpening
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleEditorViewModel
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunRow
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInViewModel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Composable
fun ScheduleEditorScreen(
    scheduleId: String?,
    onBack: () -> Unit,
    onSaveComplete: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenConversation: (String) -> Unit = {},
    onReviewRun: (ScheduleRunRow) -> Unit = {},
    onSeeAllRuns: (scheduleId: String) -> Unit = {},
    inConversationId: String? = null,
    startingAgentId: String? = null,
    viewModel: ScheduleEditorViewModel =
        koinViewModel { parametersOf(ScheduleEditorOpening(scheduleId, inConversationId, startingAgentId)) },
    signInViewModel: ScheduleSignInViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val signIn by signInViewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val currentOnSaveComplete by rememberUpdatedState(onSaveComplete)
    val currentOnBack by rememberUpdatedState(onBack)

    LaunchedEffect(uiState.savedScheduleId) {
        if (uiState.savedScheduleId != null) currentOnSaveComplete()
    }
    LaunchedEffect(uiState.exitRequested) {
        if (uiState.exitRequested) currentOnBack()
    }
    LaunchedEffect(uiState.error) {
        // A conflict keeps its message on screen with a Reload beside it; everything else is a
        // transient report.
        if (!uiState.hasConflict) {
            uiState.error?.let {
                snackbarHostState.showSnackbar(it)
                viewModel.clearError()
            }
        }
    }

    LaunchedEffect(uiState.notice) {
        uiState.notice?.let {
            if (it == ScheduleEditorNotice.SIGN_IN_REQUIRED) {
                snackbarHostState.showSignInRequired(signInViewModel)
            } else {
                snackbarHostState.showSnackbar(getString(it.message))
            }
            viewModel.clearError()
        }
    }
    LaunchedEffect(signInViewModel) {
        signInViewModel.signedIn.collect {
            signInViewModel.consumeSignedIn()
            snackbarHostState.showSnackbar(
                getString(
                    if (viewModel.staysPausedAfterSignIn) Res.string.schedule_paused_signed_in else Res.string.schedule_signed_in,
                ),
            )
        }
    }

    ScheduleEditorScreenContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onBack = viewModel::onBackRequested,
        onDiscardChanges = viewModel::discardChanges,
        onDismissDiscard = viewModel::dismissDiscardConfirmation,
        onSave = viewModel::save,
        onReload = viewModel::reload,
        onChange = viewModel::update,
        modifier = modifier,
        signIn = signIn,
        signInActions = rememberScheduleSignInActions(signInViewModel),
        authorizationActions = AuthorizationActions(
            onChoiceChange = viewModel::onAuthorizationChoiceChanged,
            onHoursChange = viewModel::onAuthorizationHoursChanged,
            onRetry = viewModel::retryAuthorization,
        ),
        recentRuns = {
            if (scheduleId != null) {
                ScheduleRecentRunsSection(
                    scheduleId = scheduleId,
                    onOpenConversation = onOpenConversation,
                    onReview = onReviewRun,
                    onSeeAll = { onSeeAllRuns(scheduleId) },
                )
            }
        },
    )
}

private val ScheduleEditorNotice.message: StringResource
    get() = when (this) {
        ScheduleEditorNotice.FIXED_TARGET -> Res.string.schedule_target_locked
        ScheduleEditorNotice.AUTHORIZATION_CHANGED -> Res.string.schedule_authorize_changed
        ScheduleEditorNotice.CLUSTERED -> Res.string.schedules_unavailable_clustered
        ScheduleEditorNotice.TARGET_UNAVAILABLE -> Res.string.schedule_target_unavailable
        ScheduleEditorNotice.SIGN_IN_REQUIRED -> Res.string.schedule_sign_in_required
    }
