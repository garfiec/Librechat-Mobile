package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveMenuGroupDivider
import com.garfiec.librechat.core.ui.components.topbar.BarIcon
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.action_archive
import com.garfiec.librechat.feature.chat.resources.delete
import com.garfiec.librechat.feature.chat.resources.library_ask_change
import com.garfiec.librechat.feature.chat.resources.library_copy_link
import com.garfiec.librechat.feature.chat.resources.library_details
import com.garfiec.librechat.feature.chat.resources.library_make_copy
import com.garfiec.librechat.feature.chat.resources.library_row_options
import com.garfiec.librechat.feature.chat.resources.library_share_title
import com.garfiec.librechat.feature.chat.resources.library_unarchive
import com.garfiec.librechat.feature.chat.resources.library_view_code
import org.jetbrains.compose.resources.stringResource

internal val LibraryMenuItem.icon: BarIcon
    get() = when (this) {
        LibraryMenuItem.COPY_LINK -> BarIcons.Link
        LibraryMenuItem.SHARE -> BarIcons.Share
        LibraryMenuItem.MAKE_COPY -> BarIcons.Duplicate
        LibraryMenuItem.ASK_CHANGE -> BarIcons.SideChat
        LibraryMenuItem.EDIT_DETAILS -> BarIcons.Edit
        LibraryMenuItem.VIEW_CODE -> BarIcons.Source
        LibraryMenuItem.ARCHIVE -> BarIcons.Archive
        LibraryMenuItem.UNARCHIVE -> BarIcons.Unarchive
        LibraryMenuItem.DELETE -> BarIcons.Delete
    }

@Composable
internal fun LibraryMenuItem.label(): String = stringResource(
    when (this) {
        LibraryMenuItem.COPY_LINK -> Res.string.library_copy_link
        LibraryMenuItem.SHARE -> Res.string.library_share_title
        LibraryMenuItem.MAKE_COPY -> Res.string.library_make_copy
        LibraryMenuItem.ASK_CHANGE -> Res.string.library_ask_change
        LibraryMenuItem.EDIT_DETAILS -> Res.string.library_details
        LibraryMenuItem.VIEW_CODE -> Res.string.library_view_code
        LibraryMenuItem.ARCHIVE -> Res.string.action_archive
        LibraryMenuItem.UNARCHIVE -> Res.string.library_unarchive
        LibraryMenuItem.DELETE -> Res.string.delete
    },
)

/** The button at the end of a row and the menu it opens, or a spinner while the row is [busy][LibraryArtifactRow.busy]. */
@Composable
internal fun LibraryRowMenu(
    row: LibraryArtifactRow,
    title: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSelect: (LibraryMenuItem) -> Unit,
) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        if (row.busy) {
            AdaptiveCircularProgressIndicator(Modifier.size(24.dp))
            return@Box
        }
        AdaptiveIconButton(onClick = { onExpandedChange(true) }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(Res.string.library_row_options, title))
        }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { onExpandedChange(false) }) {
            row.menu.forEach { item ->
                val color = if (item == LibraryMenuItem.DELETE) MaterialTheme.colorScheme.error else LocalContentColor.current
                if (item == LibraryMenuItem.DELETE) AdaptiveMenuGroupDivider()
                AdaptiveDropdownMenuItem(
                    text = { Text(item.label(), color = color) },
                    leadingIcon = { Icon(item.icon.vector, contentDescription = null, tint = color) },
                    onClick = {
                        onExpandedChange(false)
                        onSelect(item)
                    },
                )
            }
        }
    }
}
