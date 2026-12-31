package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.adaptiveRowColor
import com.garfiec.librechat.core.ui.components.pullrequest.PullRequestGlyphs
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.resources.action_cancel
import com.garfiec.librechat.feature.settings.resources.integration_account_active
import com.garfiec.librechat.feature.settings.resources.integration_account_expired
import com.garfiec.librechat.feature.settings.resources.integration_account_missing_permission
import com.garfiec.librechat.feature.settings.resources.integration_account_reconnect_needed
import com.garfiec.librechat.feature.settings.resources.integration_add_github_account
import com.garfiec.librechat.feature.settings.resources.integration_default_pulls
import com.garfiec.librechat.feature.settings.resources.integration_reconnect
import com.garfiec.librechat.feature.settings.resources.integration_use_pulls
import com.garfiec.librechat.feature.settings.resources.pr_account_disconnect
import com.garfiec.librechat.feature.settings.resources.pr_account_disconnect_description
import com.garfiec.librechat.feature.settings.resources.pr_account_disconnect_error
import com.garfiec.librechat.feature.settings.resources.pr_account_disconnect_events
import com.garfiec.librechat.feature.settings.resources.pr_account_disconnect_title
import com.garfiec.librechat.feature.settings.viewmodel.IntegrationAccountRow
import com.garfiec.librechat.feature.settings.viewmodel.IntegrationAccountState
import org.jetbrains.compose.resources.stringResource

/** The callbacks of [IntegrationAccountRowItem] and [AddIntegrationAccountRow]. */
class IntegrationAccountActions(
    val add: () -> Unit,
    val usePullsDefault: (accountId: String) -> Unit,
    val reconnect: (accountId: String) -> Unit,
    val disconnect: (accountId: String) -> Unit,
)

/** One GitHub account: its name, its standing, and the actions on it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun IntegrationAccountRowItem(
    row: IntegrationAccountRow,
    busy: Boolean,
    actions: IntegrationAccountActions,
    modifier: Modifier = Modifier,
) {
    val active = row.state == IntegrationAccountState.ACTIVE
    Surface(modifier = modifier.fillMaxWidth(), color = adaptiveRowColor) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = PullRequestGlyphs.Open,
                contentDescription = null,
                modifier = Modifier.padding(top = 2.dp).size(24.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val status = buildList {
                    add(stringResource(row.state.label()))
                    if (active && row.servesPulls && row.isPullsDefault) add(stringResource(Res.string.integration_default_pulls))
                }.joinToString(" · ")
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (active) statusColors().success else MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (active && row.servesPulls && !row.isPullsDefault) {
                        AdaptiveTextButton(onClick = { actions.usePullsDefault(row.id) }, enabled = !busy) {
                            Text(stringResource(Res.string.integration_use_pulls))
                        }
                    }
                    if (!active && row.canReconnect) {
                        AdaptiveTextButton(onClick = { actions.reconnect(row.id) }, enabled = !busy) {
                            Text(stringResource(Res.string.integration_reconnect))
                        }
                    }
                    AdaptiveTextButton(onClick = { actions.disconnect(row.id) }) {
                        Text(stringResource(Res.string.pr_account_disconnect), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    AdaptiveDivider()
}

/** "Add GitHub account", a sign-in for pull request lookups. */
@Composable
internal fun AddIntegrationAccountRow(busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(adaptiveRowColor)
            .clickable(enabled = !busy, role = Role.Button, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.width(16.dp))
            Text(
                text = stringResource(Res.string.integration_add_github_account),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (busy) AdaptiveCircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        }
    }
    AdaptiveDivider()
}

/** "Disconnect @login?". A failure shows inside, and the dialog stays. */
@Composable
internal fun IntegrationDisconnectDialog(
    row: IntegrationAccountRow,
    disconnecting: Boolean,
    failed: Boolean,
    /** Removing the account takes down the event connections that run on it. */
    stopsEvents: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.pr_account_disconnect_title, row.name)) },
        text = {
            Column {
                Text(stringResource(Res.string.pr_account_disconnect_description))
                if (stopsEvents) Text(stringResource(Res.string.pr_account_disconnect_events), Modifier.padding(top = 8.dp))
                if (failed) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(Res.string.pr_account_disconnect_error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(
                onClick = onConfirm,
                enabled = !disconnecting,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                if (disconnecting) {
                    AdaptiveCircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(Res.string.pr_account_disconnect))
                }
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss, enabled = !disconnecting) {
                Text(stringResource(Res.string.action_cancel))
            }
        },
    )
}

private fun IntegrationAccountState.label() = when (this) {
    IntegrationAccountState.ACTIVE -> Res.string.integration_account_active
    IntegrationAccountState.EXPIRED -> Res.string.integration_account_expired
    IntegrationAccountState.NEEDS_RECONNECT -> Res.string.integration_account_reconnect_needed
    IntegrationAccountState.MISSING_PERMISSION -> Res.string.integration_account_missing_permission
}
