package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.integration.BackgroundSignInFailure
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.adaptiveRowColor
import com.garfiec.librechat.core.ui.datetime.rememberAbsoluteDate
import com.garfiec.librechat.core.ui.mcp.McpOAuthSignInDialog
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.settings.resources.*
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.viewmodel.BackgroundSignInRowStatus
import com.garfiec.librechat.feature.settings.viewmodel.BackgroundSignInUiState
import com.garfiec.librechat.feature.settings.viewmodel.BackgroundSignInUse
import org.jetbrains.compose.resources.stringResource

/** The callbacks of [BackgroundSignInRow] and [BackgroundSignInDialogs]. */
@Immutable
class BackgroundSignInActions(
    val signIn: () -> Unit = {},
    val signInOutcome: (McpOAuthOutcome) -> Unit = {},
    val dismissFailure: () -> Unit = {},
    val openInBrowser: (url: String) -> Unit = {},
    val remove: () -> Unit = {},
    val confirmRemove: () -> Unit = {},
    val dismissRemove: () -> Unit = {},
    val retry: () -> Unit = {},
)

/** The stored sign-in: what it is for, whether there is one and until when, and the actions on it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackgroundSignInRow(
    state: BackgroundSignInUiState,
    actions: BackgroundSignInActions,
    modifier: Modifier = Modifier,
) {
    Surface(modifier = modifier.fillMaxWidth(), color = adaptiveRowColor) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Default.Key,
                contentDescription = null,
                modifier = Modifier.padding(top = 2.dp).size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(Res.string.background_sign_in_title), style = MaterialTheme.typography.bodyLarge)
                if (state.uses.isNotEmpty()) {
                    Text(
                        text = stringResource(Res.string.background_sign_in_description, state.uses.joined()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                BackgroundSignInStatusLine(state)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.status == BackgroundSignInRowStatus.LOAD_FAILED) {
                        AdaptiveTextButton(onClick = actions.retry) { Text(stringResource(Res.string.action_retry)) }
                    } else {
                        val active = state.status == BackgroundSignInRowStatus.ACTIVE
                        AdaptiveTextButton(onClick = actions.signIn, enabled = !state.busy && !state.coolingDown) {
                            Text(stringResource(if (active) Res.string.background_sign_in_renew else Res.string.background_sign_in_connect))
                        }
                        if (active) {
                            AdaptiveTextButton(onClick = actions.remove, enabled = !state.busy) {
                                Text(stringResource(Res.string.background_sign_in_remove), color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (state.busy) AdaptiveCircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
    AdaptiveDivider()
}

@Composable
private fun BackgroundSignInStatusLine(state: BackgroundSignInUiState) {
    val expiresAt = state.expiresAt
    Text(
        text = when (state.status) {
            BackgroundSignInRowStatus.NOT_SIGNED_IN -> stringResource(Res.string.background_sign_in_inactive)
            BackgroundSignInRowStatus.LOAD_FAILED -> stringResource(Res.string.background_sign_in_load_error)
            BackgroundSignInRowStatus.ACTIVE -> if (expiresAt == null) {
                stringResource(Res.string.integration_account_active)
            } else {
                stringResource(Res.string.background_sign_in_active, rememberAbsoluteDate(expiresAt))
            }
        },
        style = MaterialTheme.typography.bodySmall,
        color = when (state.status) {
            BackgroundSignInRowStatus.NOT_SIGNED_IN -> MaterialTheme.colorScheme.onSurfaceVariant
            BackgroundSignInRowStatus.LOAD_FAILED -> MaterialTheme.colorScheme.error
            BackgroundSignInRowStatus.ACTIVE -> statusColors().success
        },
        modifier = Modifier.padding(top = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** The sign-in page and the dialogs around it. [account] is the one the provider must be signed in to. */
@Composable
internal fun BackgroundSignInDialogs(state: BackgroundSignInUiState, account: String?, actions: BackgroundSignInActions) {
    BackgroundSignInFlowDialogs(state.signIn, state.failure, state.browserUrl, account, actions)
    if (state.confirmingRemove) RemoveBackgroundSignInDialog(state, actions)
}

/** The provider page while [signIn] is set, and why the last try failed: all a screen needs to offer the sign-in. */
@Composable
fun BackgroundSignInFlowDialogs(
    signIn: McpOAuthLaunch.InApp?,
    failure: BackgroundSignInFailure?,
    browserUrl: String?,
    account: String?,
    actions: BackgroundSignInActions,
) {
    signIn?.let { launch ->
        McpOAuthSignInDialog(
            launch = launch,
            onOutcome = actions.signInOutcome,
            title = stringResource(Res.string.background_sign_in_title),
        )
    }
    failure?.let { BackgroundSignInFailureDialog(it, browserUrl, account, actions) }
}

@Composable
internal fun BackgroundSignInFailureDialog(
    failure: BackgroundSignInFailure,
    browserUrl: String?,
    account: String?,
    actions: BackgroundSignInActions,
) {
    AdaptiveAlertDialog(
        onDismissRequest = actions.dismissFailure,
        title = { Text(stringResource(Res.string.background_sign_in_failed_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (failure) {
                    BackgroundSignInFailure.NOT_STORED -> {
                        Text(stringResource(Res.string.background_sign_in_failed_account, account.orEmpty()))
                        Text(stringResource(Res.string.background_sign_in_failed_provider))
                    }
                    BackgroundSignInFailure.INTERRUPTED -> Text(stringResource(Res.string.background_sign_in_failed_interrupted))
                    BackgroundSignInFailure.TOO_MANY_TRIES -> Text(stringResource(Res.string.background_sign_in_failed_rate_limited))
                    BackgroundSignInFailure.PAGE_NOT_LOADED -> Text(stringResource(Res.string.background_sign_in_failed_page))
                    BackgroundSignInFailure.START_FAILED -> Text(stringResource(Res.string.background_sign_in_failed_start))
                }
                if (browserUrl != null) {
                    val host = browserUrl.substringAfter("://").substringBefore('/')
                    Text(stringResource(Res.string.background_sign_in_browser_hint, host))
                }
            }
        },
        confirmButton = {
            if (failure != BackgroundSignInFailure.TOO_MANY_TRIES) {
                AdaptiveTextButton(onClick = actions.signIn) { Text(stringResource(Res.string.background_sign_in_try_again)) }
            }
        },
        dismissButton = {
            if (browserUrl != null) {
                AdaptiveTextButton(
                    onClick = {
                        actions.dismissFailure()
                        actions.openInBrowser(browserUrl)
                    },
                ) { Text(stringResource(Res.string.background_sign_in_use_browser)) }
            }
            AdaptiveTextButton(onClick = actions.dismissFailure) { Text(stringResource(Res.string.action_close)) }
        },
    )
}

/** "Remove background sign-in?". A failure shows inside, and the dialog stays. */
@Composable
internal fun RemoveBackgroundSignInDialog(state: BackgroundSignInUiState, actions: BackgroundSignInActions) {
    AdaptiveAlertDialog(
        onDismissRequest = actions.dismissRemove,
        title = { Text(stringResource(Res.string.background_sign_in_remove_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.background_sign_in_remove_effect, state.uses.joined()))
                Text(stringResource(Res.string.background_sign_in_remove_session))
                if (state.removeFailed) {
                    Text(
                        text = stringResource(Res.string.background_sign_in_remove_error),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(
                onClick = actions.confirmRemove,
                enabled = !state.removing,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                if (state.removing) {
                    AdaptiveCircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(Res.string.background_sign_in_remove))
                }
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = actions.dismissRemove, enabled = !state.removing) {
                Text(stringResource(Res.string.action_cancel))
            }
        },
    )
}

/** "schedules and events, chat apps like Slack": the texts put it after a colon, so no grammar depends on it. */
@Composable
internal fun List<BackgroundSignInUse>.joined(): String = map { use ->
    stringResource(
        when (use) {
            BackgroundSignInUse.AUTOMATIONS -> Res.string.background_sign_in_use_automations
            BackgroundSignInUse.CHANNELS -> Res.string.background_sign_in_use_channels
            BackgroundSignInUse.API_KEYS -> Res.string.background_sign_in_use_api_keys
        },
    )
}.joinToString(", ")
