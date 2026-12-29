package com.garfiec.librechat.feature.files.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.files.fileKindOf
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.FileTypeTile
import com.garfiec.librechat.core.ui.datetime.rememberAbsoluteDate
import com.garfiec.librechat.feature.files.TrashedFileDisplayData
import com.garfiec.librechat.feature.files.resources.Res
import com.garfiec.librechat.feature.files.resources.cd_restore_file
import com.garfiec.librechat.feature.files.resources.cd_trashed_file_options
import com.garfiec.librechat.feature.files.resources.could_not_load_trash
import com.garfiec.librechat.feature.files.resources.delete_permanently
import com.garfiec.librechat.feature.files.resources.restore
import com.garfiec.librechat.feature.files.resources.trash_empty
import com.garfiec.librechat.feature.files.resources.trash_empty_hint
import com.garfiec.librechat.feature.files.resources.trash_purge_date
import com.garfiec.librechat.feature.files.viewmodel.TrashUiState
import org.jetbrains.compose.resources.stringResource

/**
 * The Files pager's Trash page: each trashed file with the day the server deletes it, a Restore
 * button, and Delete permanently in the row's menu. [onPurge] is asked to confirm first; [active] is
 * the pager's settled page, the only one that pages in more.
 */
@Composable
internal fun TrashPage(
    trash: TrashUiState,
    active: Boolean,
    contentPadding: PaddingValues,
    onRestore: (fileId: String) -> Unit,
    onPurge: (TrashedFileDisplayData) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        trash.isLoading -> Box(
            modifier = modifier.fillMaxSize().padding(contentPadding),
            contentAlignment = Alignment.Center,
        ) {
            AdaptiveCircularProgressIndicator()
        }
        trash.loadFailed && trash.files.isEmpty() -> ErrorBanner(
            message = stringResource(Res.string.could_not_load_trash),
            modifier = modifier.padding(contentPadding),
            onRetry = onRetry,
        )
        trash.files.isEmpty() && !trash.canLoadMore -> EmptyState(
            title = stringResource(Res.string.trash_empty),
            description = stringResource(Res.string.trash_empty_hint),
            icon = Icons.Default.Delete,
            modifier = modifier.padding(contentPadding),
        )
        else -> LazyColumn(modifier = modifier.fillMaxSize(), contentPadding = contentPadding) {
            items(items = trash.files, key = { it.fileId }, contentType = { "trashed" }) { file ->
                TrashedFileRow(
                    file = file,
                    busy = file.fileId in trash.busyFileIds,
                    onRestore = { onRestore(file.fileId) },
                    onPurge = { onPurge(file) },
                )
            }
            if (trash.canLoadMore) {
                item(key = TRASH_LOAD_MORE_KEY, contentType = TRASH_LOAD_MORE_KEY) {
                    LoadMoreFooter(trash.isLoadingMore, active, onLoadMore)
                }
            }
        }
    }
}

@Composable
internal fun TrashedFileRow(
    file: TrashedFileDisplayData,
    busy: Boolean,
    onRestore: () -> Unit,
    onPurge: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FileTypeTile(kind = remember(file.filename, file.type) { fileKindOf(file.filename, file.type) }, size = 40.dp)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.filename,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val deadline = file.purgeAfter?.let { stringResource(Res.string.trash_purge_date, rememberAbsoluteDate(it)) }
                Text(
                    text = deadline?.let { "$it \u00B7 ${file.formattedSize}" } ?: file.formattedSize,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val restoreDescription = stringResource(Res.string.cd_restore_file, file.filename)
            AdaptiveTextButton(
                onClick = onRestore,
                enabled = !busy,
                modifier = Modifier.semantics { contentDescription = restoreDescription },
            ) {
                Text(stringResource(Res.string.restore))
            }
            var menuOpen by remember { mutableStateOf(false) }
            Box {
                AdaptiveIconButton(onClick = { menuOpen = true }, enabled = !busy) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = stringResource(Res.string.cd_trashed_file_options, file.filename),
                    )
                }
                AdaptiveDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    AdaptiveDropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(Res.string.delete_permanently),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.DeleteForever,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onPurge()
                        },
                    )
                }
            }
        }
        AdaptiveDivider()
    }
}

private const val TRASH_LOAD_MORE_KEY = "trash_load_more"
