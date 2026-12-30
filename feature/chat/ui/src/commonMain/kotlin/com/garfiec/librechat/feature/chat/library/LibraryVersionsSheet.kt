package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.datetime.rememberAbsoluteTimestamp
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.exhibit_version
import com.garfiec.librechat.feature.chat.resources.library_error_versions
import com.garfiec.librechat.feature.chat.resources.library_note_title
import com.garfiec.librechat.feature.chat.resources.library_notes_kept
import com.garfiec.librechat.feature.chat.resources.library_version_shown
import com.garfiec.librechat.feature.chat.resources.library_viewer_files
import com.garfiec.librechat.feature.chat.resources.library_viewer_versions
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

class LibraryVersionsActions(
    val onClose: () -> Unit = {},
    val onShow: (version: Int) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onEditNote: (version: Int) -> Unit = {},
    val onSaveNote: () -> Unit = {},
    val onCloseNote: () -> Unit = {},
)

/** The versions of an artifact, of which [shown] is on screen, and the note that is open over them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryVersionsSheet(versions: LibraryVersionsUi, shown: Int?, canEdit: Boolean, actions: LibraryVersionsActions) {
    AdaptiveModalBottomSheet(onDismissRequest = actions.onClose) { LibraryVersionList(versions, shown, canEdit, actions) }
    versions.note?.let { LibraryNoteDialog(it, actions.onSaveNote, actions.onCloseNote) }
}

/** What the sheet holds, apart so that a preview can draw it without a sheet. */
@Composable
internal fun LibraryVersionList(versions: LibraryVersionsUi, shown: Int?, canEdit: Boolean, actions: LibraryVersionsActions) {
    val listState = rememberLazyListState()
    LoadMoreAtEnd(listState, versions.hasMore, reloading = false, actions.onLoadMore)
    Column {
        Text(
            text = stringResource(Res.string.library_viewer_versions),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        LazyColumn(state = listState) {
            items(versions.rows, key = { it.number }) { version ->
                VersionRow(
                    version = version,
                    isShown = version.number == shown,
                    onClick = {
                        actions.onClose()
                        actions.onShow(version.number)
                    },
                    onEditNote = if (canEdit) ({ actions.onEditNote(version.number) }) else null,
                )
            }
            loadMoreFooter(versions.loading, versions.failed, Res.string.library_error_versions, actions.onRetry)
            if (canEdit && !versions.hasMore) {
                item(key = "notes") {
                    Text(
                        text = stringResource(Res.string.library_notes_kept),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VersionRow(version: LibraryVersionRow, isShown: Boolean, onClick: () -> Unit, onEditNote: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.exhibit_version, version.number),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isShown) FontWeight.SemiBold else null,
                )
                if (isShown) ShownMark()
            }
            val files = pluralStringResource(Res.plurals.library_viewer_files, version.fileCount, version.fileCount)
            Text(
                text = version.createdAt?.let { "${rememberAbsoluteTimestamp(it)} · $files" } ?: files,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            version.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        if (onEditNote != null) {
            AdaptiveIconButton(onClick = onEditNote, modifier = Modifier.padding(end = 12.dp)) {
                Icon(BarIcons.Edit.vector, contentDescription = stringResource(Res.string.library_note_title, version.number))
            }
        }
    }
}

@Composable
private fun ShownMark() = Text(
    text = stringResource(Res.string.library_version_shown),
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSecondaryContainer,
    modifier = Modifier
        .background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
        .padding(horizontal = 8.dp, vertical = 4.dp),
)
