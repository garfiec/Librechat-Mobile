package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.schedule_needs_sign_in
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_action
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_required
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInViewModel
import org.jetbrains.compose.resources.getString

/** Binds [viewModel] and rereads its status on every return, as one stored in the browser shows only then. */
@Composable
internal fun rememberScheduleSignInActions(
    viewModel: ScheduleSignInViewModel,
    onStart: (Schedule?) -> Unit = {},
): ScheduleSignInActions {
    val uriHandler = LocalUriHandler.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    return remember(viewModel, uriHandler, onStart) {
        ScheduleSignInActions(
            signIn = { schedule ->
                onStart(schedule)
                viewModel.signIn()
            },
            tryAgain = viewModel::signIn,
            outcome = viewModel::onSignInOutcome,
            dismissFailure = viewModel::dismissFailure,
            openInBrowser = { url -> runCatching { uriHandler.openUri(url) } },
        )
    }
}

/** Says a refusal was for want of the sign-in, and offers it; where the app can't, names where it is. */
internal suspend fun SnackbarHostState.showSignInRequired(viewModel: ScheduleSignInViewModel) {
    if (!viewModel.isMissing()) {
        showSnackbar(getString(Res.string.schedule_sign_in_required))
        return
    }
    val result = showSnackbar(
        message = getString(Res.string.schedule_needs_sign_in),
        actionLabel = getString(Res.string.schedule_sign_in_action),
        duration = SnackbarDuration.Long,
    )
    if (result == SnackbarResult.ActionPerformed) viewModel.signIn()
}
