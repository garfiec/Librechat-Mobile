package com.garfiec.librechat.feature.agents.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.acl.AclSharingActions
import com.garfiec.librechat.core.ui.components.acl.AclSharingSheet
import com.garfiec.librechat.feature.agents.resources.Res
import com.garfiec.librechat.feature.agents.resources.acl_public_description
import com.garfiec.librechat.feature.agents.resources.acl_public_label
import com.garfiec.librechat.feature.agents.resources.acl_retry
import com.garfiec.librechat.feature.agents.resources.acl_share_check_failed
import com.garfiec.librechat.feature.agents.resources.acl_sharing_title
import com.garfiec.librechat.feature.agents.viewmodel.AgentAclUiState
import org.jetbrains.compose.resources.stringResource

/**
 * The editor's way into who can use the agent: a row that opens the shared access sheet over
 * [access]. Drawn only when the viewer may share this agent; a failed check that could be hiding a
 * yes draws a Retry in its place, since hiding the row would read as "can't share".
 */
@Composable
fun AgentAclSharingSection(
    uiState: AgentAclUiState,
    access: AclState,
    actions: AclSharingActions,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onRetryShareCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        uiState.canShare -> {
            Row(
                modifier = modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onOpen)
                    .heightIn(min = 48.dp)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.acl_sharing_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
            AclSharingSheet(
                state = access,
                title = stringResource(Res.string.acl_sharing_title),
                publicLabel = stringResource(Res.string.acl_public_label),
                publicHint = stringResource(Res.string.acl_public_description),
                actions = actions,
                onDismiss = onClose,
                selfId = uiState.viewerId,
            )
        }
        uiState.shareCheckFailed -> Column(modifier = modifier.fillMaxWidth()) {
            Text(
                text = stringResource(Res.string.acl_sharing_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            if (uiState.isCheckingShare) {
                AdaptiveCircularProgressIndicator(modifier = Modifier.size(24.dp))
            } else {
                Text(
                    text = stringResource(Res.string.acl_share_check_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                // Under the message: beside it, a long translated label leaves the message a sliver.
                AdaptiveTextButton(onClick = onRetryShareCheck, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(Res.string.acl_retry))
                }
            }
        }
    }
}
