package com.garfiec.librechat.feature.conversations.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.TrashFilesOption
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.feature.conversations.resources.*
import com.garfiec.librechat.feature.conversations.resources.Res
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationActions(
    conversation: Conversation,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
    onArchive: () -> Unit,
    onDelete: (trashFiles: Boolean) -> Unit,
    // Required: a call site that leaves it out would offer Favorite and Bookmarks… to a gated user.
    bookmarksEnabled: Boolean,
    modifier: Modifier = Modifier,
    /** Opens the chat's bookmark checklist; null leaves "Bookmarks…" out. */
    onBookmarks: (() -> Unit)? = null,
    onShare: () -> Unit = {},
    onDuplicate: () -> Unit = {},
    onExport: () -> Unit = {},
    onFavoriteToggle: () -> Unit = {},
    isFavorite: Boolean = false,
    showShareAction: Boolean = false,
    canTrashFiles: Boolean = false,
) {
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    // Rename and delete hand off to a dialog this composable hosts, so only the sheet goes away:
    // dismissing here would make the caller drop the conversation and take the dialog with it.
    var sheetVisible by remember { mutableStateOf(true) }

    val sheetState = rememberModalBottomSheetState()

    if (sheetVisible) {
        AdaptiveModalBottomSheet(
            onDismissRequest = onDismiss,
            dragHandle = { LowProfileDragHandle() },
            modifier = modifier,
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 32.dp),
            ) {
                Text(
                    text = conversation.title ?: stringResource(Res.string.new_chat),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                ActionRow(
                    icon = Icons.Default.Edit,
                    label = stringResource(Res.string.rename),
                    onClick = {
                        sheetVisible = false
                        showRenameDialog = true
                    },
                )

                // The favorite star is the reserved Saved tag, so it is gated with bookmarks.
                if (bookmarksEnabled) {
                    ActionRow(
                        icon = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                        label = if (isFavorite) stringResource(Res.string.remove_favorite) else stringResource(Res.string.favorite),
                        iconTint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        onClick = {
                            onFavoriteToggle()
                            onDismiss()
                        },
                    )
                    if (onBookmarks != null) {
                        ActionRow(
                            icon = Icons.Default.Bookmark,
                            label = stringResource(Res.string.bookmarks_ellipsis),
                            onClick = {
                                onBookmarks()
                                onDismiss()
                            },
                        )
                    }
                }

                if (showShareAction) {
                    ActionRow(
                        icon = Icons.Default.Share,
                        label = stringResource(Res.string.share),
                        onClick = {
                            onShare()
                            onDismiss()
                        },
                    )
                }

                ActionRow(
                    icon = Icons.Default.ContentCopy,
                    label = stringResource(Res.string.duplicate),
                    onClick = {
                        onDuplicate()
                        onDismiss()
                    },
                )

                ActionRow(
                    icon = Icons.Default.FileDownload,
                    label = stringResource(Res.string.export),
                    onClick = {
                        onExport()
                        onDismiss()
                    },
                )

                ActionRow(
                    icon = Icons.Default.Archive,
                    label = stringResource(Res.string.archive),
                    onClick = {
                        onArchive()
                        onDismiss()
                    },
                )

                ActionRow(
                    icon = Icons.Default.Delete,
                    label = stringResource(Res.string.delete),
                    iconTint = MaterialTheme.colorScheme.error,
                    labelColor = MaterialTheme.colorScheme.error,
                    onClick = {
                        sheetVisible = false
                        showDeleteConfirmation = true
                    },
                )
            }
        }
    }

    if (showRenameDialog) {
        RenameDialog(
            currentTitle = conversation.title ?: "",
            onDismiss = {
                showRenameDialog = false
                onDismiss()
            },
            onConfirm = { newTitle ->
                showRenameDialog = false
                onRename(newTitle)
                onDismiss()
            },
        )
    }

    if (showDeleteConfirmation) {
        DeleteConfirmationDialog(
            conversationTitle = conversation.title ?: stringResource(Res.string.this_conversation),
            canTrashFiles = canTrashFiles,
            onDismiss = {
                showDeleteConfirmation = false
                onDismiss()
            },
            onConfirm = { trashFiles ->
                showDeleteConfirmation = false
                onDelete(trashFiles)
                onDismiss()
            },
        )
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    iconTint: Color = MaterialTheme.colorScheme.onSurface,
    labelColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = iconTint,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = labelColor,
        )
    }
}

@Composable
internal fun RenameDialog(
    currentTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var title by remember { mutableStateOf(currentTitle) }

    AdaptiveAlertDialog(
        modifier = Modifier.clearFocusOnTap(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.rename_conversation)) },
        text = {
            Column(modifier = Modifier.imePadding()) {
                Text(
                    text = stringResource(Res.string.rename_dialog_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(16.dp))
                AdaptiveOutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(Res.string.title_label)) },
                )
            }
        },
        confirmButton = {
            AdaptiveTextButton(
                onClick = { onConfirm(title) },
                enabled = title.isNotBlank(),
            ) {
                Text(stringResource(Res.string.rename))
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

@Composable
internal fun DeleteConfirmationDialog(
    conversationTitle: String,
    canTrashFiles: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (trashFiles: Boolean) -> Unit,
) {
    var trashFiles by remember { mutableStateOf(false) }

    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.delete_conversation)) },
        text = {
            Column {
                Text(
                    text = stringResource(Res.string.delete_confirmation_message, conversationTitle),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (canTrashFiles) {
                    TrashFilesOption(
                        checked = trashFiles,
                        onCheckedChange = { trashFiles = it },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(onClick = { onConfirm(trashFiles && canTrashFiles) }) {
                Text(
                    text = stringResource(Res.string.delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}
