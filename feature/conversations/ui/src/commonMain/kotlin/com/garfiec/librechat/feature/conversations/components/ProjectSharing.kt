package com.garfiec.librechat.feature.conversations.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.listLabel
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.acl.AclSharingActions
import com.garfiec.librechat.core.ui.components.acl.AclSharingSection
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.feature.conversations.resources.Res
import com.garfiec.librechat.feature.conversations.resources.cancel
import com.garfiec.librechat.feature.conversations.resources.project_chat_stop
import com.garfiec.librechat.feature.conversations.resources.project_chat_stop_mine
import com.garfiec.librechat.feature.conversations.resources.project_chat_stop_name
import com.garfiec.librechat.feature.conversations.resources.project_chat_stop_theirs
import com.garfiec.librechat.feature.conversations.resources.project_chat_stop_title
import com.garfiec.librechat.feature.conversations.resources.project_chat_untitled
import com.garfiec.librechat.feature.conversations.resources.project_chat_you
import com.garfiec.librechat.feature.conversations.resources.project_chats_empty
import com.garfiec.librechat.feature.conversations.resources.project_chats_error
import com.garfiec.librechat.feature.conversations.resources.project_chats_load_more
import com.garfiec.librechat.feature.conversations.resources.project_chats_shared
import com.garfiec.librechat.feature.conversations.resources.project_files_retry
import com.garfiec.librechat.feature.conversations.resources.project_share
import com.garfiec.librechat.feature.conversations.resources.project_share_everyone
import com.garfiec.librechat.feature.conversations.resources.project_share_notice
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectSharedChatRow
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectSharedChatsUi
import com.garfiec.librechat.feature.conversations.viewmodel.ProjectSharingActions
import org.jetbrains.compose.resources.stringResource

/** The project page's "Shared chats": what members share with it, read-only (web `SharedChats`). */
fun LazyListScope.sharedChatItems(state: ProjectSharedChatsUi, actions: ProjectSharingActions) {
    item(key = "shared_chats", contentType = "shared_chats") {
        SharedChatsSection(state, actions)
    }
}

@Composable
private fun SharedChatsSection(state: ProjectSharedChatsUi, actions: ProjectSharingActions) {
    var stopping by remember { mutableStateOf<ProjectSharedChatRow?>(null) }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            text = stringResource(Res.string.project_chats_shared),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp).semantics { heading() },
        )
        when {
            state.isLoading -> AdaptiveCircularProgressIndicator(modifier = Modifier.size(24.dp))
            state.loadFailed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.project_chats_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                AdaptiveTextButton(onClick = actions.onRetry) { Text(stringResource(Res.string.project_files_retry)) }
            }
            state.rows.isEmpty() -> Text(
                text = stringResource(Res.string.project_chats_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> state.rows.forEach { row ->
                SharedChatRow(row, onOpen = { actions.onOpenChat(row.chatId) }, onStop = { stopping = row })
            }
        }
        if (state.hasMore && !state.loadFailed) {
            AdaptiveTextButton(onClick = actions.onLoadMore, enabled = !state.isLoadingMore) {
                Text(stringResource(Res.string.project_chats_load_more))
            }
        }
    }
    stopping?.let { row ->
        StopSharingDialog(
            row = row,
            onConfirm = {
                actions.onStopChat(row.chatId)
                stopping = null
            },
            onDismiss = { stopping = null },
        )
    }
}

@Composable
private fun SharedChatRow(row: ProjectSharedChatRow, onOpen: () -> Unit, onStop: () -> Unit) {
    val title = row.title?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.project_chat_untitled)
    val author = if (row.mine) stringResource(Res.string.project_chat_you) else row.author
    val format = LocalDateTimeFormat.current
    val reference = LocalRelativeTimeReference.current
    val date = remember(row.updatedAt, format, reference) {
        row.updatedAt?.let(::parseIsoInstantOrNull)?.listLabel(format, reference)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onOpen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(author.takeIf { it.isNotEmpty() }, date?.resolve()).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (row.canStop) {
            AdaptiveIconButton(onClick = onStop) {
                Icon(
                    Icons.Outlined.StopCircle,
                    contentDescription = stringResource(Res.string.project_chat_stop_name, title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StopSharingDialog(row: ProjectSharedChatRow, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val title = row.title?.takeIf { it.isNotBlank() } ?: stringResource(Res.string.project_chat_untitled)
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.project_chat_stop_title, title)) },
        text = {
            Text(stringResource(if (row.mine) Res.string.project_chat_stop_mine else Res.string.project_chat_stop_theirs))
        },
        confirmButton = {
            AdaptiveTextButton(onClick = onConfirm) {
                Text(stringResource(Res.string.project_chat_stop), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) }
        },
    )
}

/** The owner's Share sheet for a project: who can open it, as viewer or editor (web `GenericGrantAccessDialog`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectShareSheet(state: AclState, actions: AclSharingActions, onDismiss: () -> Unit) {
    if (state == AclState.Closed) return
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(Res.string.project_share),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(Res.string.project_share_notice),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AclSharingSection(
                state = state,
                publicLabel = stringResource(Res.string.project_share_everyone),
                actions = actions,
            )
        }
    }
}
