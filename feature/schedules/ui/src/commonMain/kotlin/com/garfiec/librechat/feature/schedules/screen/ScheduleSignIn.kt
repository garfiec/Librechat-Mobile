package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_action
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_banner_body
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_banner_title
import com.garfiec.librechat.feature.schedules.resources.schedule_turn_on
import com.garfiec.librechat.feature.schedules.resources.schedule_turn_on_others_body
import com.garfiec.librechat.feature.schedules.resources.schedule_turn_on_others_skip
import com.garfiec.librechat.feature.schedules.resources.schedule_turn_on_others_title
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInUiState
import com.garfiec.librechat.feature.settings.screen.BackgroundSignInActions
import com.garfiec.librechat.feature.settings.screen.BackgroundSignInFlowDialogs
import org.jetbrains.compose.resources.stringResource

/** The callbacks of a screen that offers the background sign-in; the stateful screen binds them. */
@Immutable
class ScheduleSignInActions(
    /** Starts it for one schedule, or for all of them. */
    val signIn: (Schedule?) -> Unit = {},
    /** Another try after a failure, for the same schedule. */
    val tryAgain: () -> Unit = {},
    val outcome: (McpOAuthOutcome) -> Unit = {},
    val dismissFailure: () -> Unit = {},
    val openInBrowser: (url: String) -> Unit = {},
)

/** Shown before the first pause: without the sign-in every schedule stops at its next run. */
@Composable
internal fun ScheduleSignInBanner(busy: Boolean, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    AdaptiveCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp)) {
            Text(stringResource(Res.string.schedule_sign_in_banner_title), style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(Res.string.schedule_sign_in_banner_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            AdaptiveTextButton(onClick = onSignIn, enabled = !busy) {
                Text(stringResource(Res.string.schedule_sign_in_action))
            }
        }
    }
}

/** The provider page and why a try failed, over the list or the editor. */
@Composable
internal fun ScheduleSignInDialogs(state: ScheduleSignInUiState, actions: ScheduleSignInActions) {
    BackgroundSignInFlowDialogs(
        signIn = state.signIn,
        failure = state.failure,
        browserUrl = state.browserUrl,
        account = state.account,
        actions = BackgroundSignInActions(
            signIn = actions.tryAgain,
            signInOutcome = actions.outcome,
            dismissFailure = actions.dismissFailure,
            openInBrowser = actions.openInBrowser,
        ),
    )
}

/** Signing in leaves paused schedules off: names them and asks once for all. */
@Composable
internal fun TurnOnOthersDialog(schedules: List<Schedule>, onTurnOn: () -> Unit, onDismiss: () -> Unit) {
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.schedule_turn_on_others_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.schedule_turn_on_others_body))
                schedules.forEach { Text(it.name, color = MaterialTheme.colorScheme.onSurface) }
            }
        },
        confirmButton = { AdaptiveTextButton(onClick = onTurnOn) { Text(stringResource(Res.string.schedule_turn_on)) } },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.schedule_turn_on_others_skip)) }
        },
    )
}
