package com.garfiec.librechat.feature.conversations.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.MarkChatRead
import androidx.compose.material.icons.filled.MarkChatUnread
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.DpOffset
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveMenuGroupDivider
import com.garfiec.librechat.core.ui.components.MenuDragSelection
import com.garfiec.librechat.core.ui.components.MenuLift
import com.garfiec.librechat.core.ui.components.dragSelectRowIcon
import com.garfiec.librechat.core.ui.components.menuDragTarget
import com.garfiec.librechat.core.ui.theme.chromeColors
import com.garfiec.librechat.feature.conversations.resources.*
import com.garfiec.librechat.feature.conversations.resources.Res
import org.jetbrains.compose.resources.stringResource

/**
 * The menu's read-state item: "Mark as unread" on a chat that is read and not open, "Mark as read"
 * (Switchboard's addition, the same `/seen` call) on one that is unread.
 */
enum class ReadStateAction { MarkUnread, MarkRead }

// Rounded to match the app's other surfaces (dialogs/sheets) rather than the menu default's
// near-square corners.

/**
 * Anchored dropdown variant of [ConversationActions]. Same action set, but presented as a
 * [AdaptiveDropdownMenu] (web-style) instead of a bottom sheet — used by the navigation drawer's
 * long-press menu. Must be placed inside the anchor's layout (e.g. the conversation row's Box)
 * so the menu positions itself at the row. Bookmarks/Export are delegated to the caller (which hosts
 * the pickers), mirroring [ConversationActions].
 *
 * Rename/Delete only *request* their confirmation dialogs via [onRenameRequest]/[onDeleteRequest];
 * the caller hosts a single [ConversationActionDialogs] so the dialog survives this menu leaving
 * composition (the drawer composes the menu only for the row whose menu is open).
 */
@Composable
fun ConversationActionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    title: String,
    onRenameRequest: () -> Unit,
    onArchive: () -> Unit,
    onDeleteRequest: () -> Unit,
    // Required: a call site that leaves it out would offer Favorite and Bookmarks… to a gated user.
    bookmarksEnabled: Boolean,
    modifier: Modifier = Modifier,
    /** Opens the chat's bookmark checklist; null leaves "Bookmarks…" out. */
    onBookmarks: (() -> Unit)? = null,
    onShare: () -> Unit = {},
    onDuplicate: (String) -> Unit = {},
    onExport: () -> Unit = {},
    onFavoriteToggle: () -> Unit = {},
    isFavorite: Boolean = false,
    onPinToggle: () -> Unit = {},
    isPinned: Boolean = false,
    showPinAction: Boolean = false,
    onMoveToProject: () -> Unit = {},
    showMoveToProject: Boolean = false,
    showShareAction: Boolean = false,
    /** The read-state item under Rename (v0.8.9-rc1); null leaves it out. */
    readStateAction: ReadStateAction? = null,
    onReadStateAction: (ReadStateAction) -> Unit = {},
    // Position offset relative to the anchor; callers feed the long-press point so the menu
    // opens with its left edge under the finger.
    offset: DpOffset = DpOffset.Zero,
    dragSelection: MenuDragSelection? = null,
    /** Raises the chat's row beside the menu; see [MenuLift]. */
    lift: MenuLift? = null,
) {
    AdaptiveDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        offset = offset,
        // A step above the drawer's surfaceContainerLow so the menu reads as a distinct surface
        // floating over it instead of blending into the panel.
        containerColor = chromeColors().popover,
        modifier = modifier,
        dragSelection = dragSelection,
        lift = lift,
    ) {
        MenuActionItem(
            dragSelection = dragSelection,
            icon = Icons.Default.Edit,
            label = stringResource(Res.string.rename),
            onClick = {
                onDismiss()
                onRenameRequest()
            },
        )

        if (readStateAction != null) {
            MenuActionItem(
                dragSelection = dragSelection,
                icon = when (readStateAction) {
                    ReadStateAction.MarkUnread -> Icons.Default.MarkChatUnread
                    ReadStateAction.MarkRead -> Icons.Default.MarkChatRead
                },
                label = when (readStateAction) {
                    ReadStateAction.MarkUnread -> stringResource(Res.string.mark_as_unread)
                    ReadStateAction.MarkRead -> stringResource(Res.string.mark_as_read)
                },
                onClick = {
                    onDismiss()
                    onReadStateAction(readStateAction)
                },
            )
        }

        if (showPinAction) {
            MenuActionItem(
                dragSelection = dragSelection,
                icon = if (isPinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                label = if (isPinned) stringResource(Res.string.unpin) else stringResource(Res.string.pin),
                iconTint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                onClick = {
                    onDismiss()
                    onPinToggle()
                },
            )
        }

        // The favorite star is the reserved Saved tag, so it is gated with bookmarks.
        if (bookmarksEnabled) {
            MenuActionItem(
                dragSelection = dragSelection,
                icon = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                label = if (isFavorite) stringResource(Res.string.remove_favorite) else stringResource(Res.string.favorite),
                iconTint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                onClick = {
                    onDismiss()
                    onFavoriteToggle()
                },
            )
            if (onBookmarks != null) {
                MenuActionItem(
                    dragSelection = dragSelection,
                    icon = Icons.Default.Bookmark,
                    label = stringResource(Res.string.bookmarks_ellipsis),
                    onClick = {
                        onDismiss()
                        onBookmarks()
                    },
                )
            }
        }

        if (showMoveToProject) {
            MenuActionItem(
                dragSelection = dragSelection,
                icon = Icons.Default.DriveFileMove,
                label = stringResource(Res.string.move_to_project),
                onClick = {
                    onDismiss()
                    onMoveToProject()
                },
            )
        }

        if (showShareAction) {
            MenuActionItem(
                dragSelection = dragSelection,
                icon = Icons.Default.Share,
                label = stringResource(Res.string.share),
                onClick = {
                    onDismiss()
                    onShare()
                },
            )
        }

        val duplicateTitle = stringResource(Res.string.copy_of).replace("%1\$s", title)
        MenuActionItem(
            dragSelection = dragSelection,
            icon = Icons.Default.ContentCopy,
            label = stringResource(Res.string.duplicate),
            onClick = {
                onDismiss()
                onDuplicate(duplicateTitle)
            },
        )

        MenuActionItem(
            dragSelection = dragSelection,
            icon = Icons.Default.FileDownload,
            label = stringResource(Res.string.export),
            onClick = {
                onDismiss()
                onExport()
            },
        )

        MenuActionItem(
            dragSelection = dragSelection,
            icon = Icons.Default.Archive,
            label = stringResource(Res.string.archive),
            onClick = {
                onDismiss()
                onArchive()
            },
        )

        AdaptiveMenuGroupDivider()
        MenuActionItem(
            dragSelection = dragSelection,
            icon = Icons.Default.Delete,
            label = stringResource(Res.string.delete),
            tint = MaterialTheme.colorScheme.error,
            onClick = {
                onDismiss()
                onDeleteRequest()
            },
        )
    }
}

/**
 * Single host for the rename/delete confirmation dialogs driven by [ConversationActionsMenu].
 * Hoisted out of the menu so it survives the menu (and its row) leaving composition; a non-null
 * title shows the corresponding dialog. Lives in this module so it can reach the internal
 * [RenameDialog]/[DeleteConfirmationDialog] and their localized strings.
 */
@Composable
fun ConversationActionDialogs(
    renameTitle: String?,
    deleteTitle: String?,
    onDismissRename: () -> Unit,
    onConfirmRename: (String) -> Unit,
    onDismissDelete: () -> Unit,
    onConfirmDelete: (trashFiles: Boolean) -> Unit,
    canTrashFiles: Boolean = false,
) {
    if (renameTitle != null) {
        RenameDialog(
            currentTitle = renameTitle,
            onDismiss = onDismissRename,
            onConfirm = onConfirmRename,
        )
    }

    if (deleteTitle != null) {
        DeleteConfirmationDialog(
            conversationTitle = deleteTitle,
            canTrashFiles = canTrashFiles,
            onDismiss = onDismissDelete,
            onConfirm = onConfirmDelete,
        )
    }
}

@Composable
private fun MenuActionItem(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    dragSelection: MenuDragSelection?,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    iconTint: Color = tint,
) {
    AdaptiveDropdownMenuItem(
        text = { Text(label) },
        onClick = onClick,
        modifier = Modifier.menuDragTarget(dragSelection, onClick),
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTint,
                modifier = Modifier.dragSelectRowIcon(),
            )
        },
        colors = MenuDefaults.itemColors(
            textColor = tint,
            leadingIconColor = iconTint,
        ),
    )
}
