package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactKind
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSegmentedChoice
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_back
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
import com.garfiec.librechat.feature.chat.resources.library_archive_empty
import com.garfiec.librechat.feature.chat.resources.library_archive_empty_description
import com.garfiec.librechat.feature.chat.resources.library_archive_search
import com.garfiec.librechat.feature.chat.resources.library_archive_title
import com.garfiec.librechat.feature.chat.resources.library_empty_mine
import com.garfiec.librechat.feature.chat.resources.library_empty_mine_description
import com.garfiec.librechat.feature.chat.resources.library_empty_shared
import com.garfiec.librechat.feature.chat.resources.library_kind_diagram
import com.garfiec.librechat.feature.chat.resources.library_kind_document
import com.garfiec.librechat.feature.chat.resources.library_kind_html
import com.garfiec.librechat.feature.chat.resources.library_kind_react
import com.garfiec.librechat.feature.chat.resources.library_load_failed
import com.garfiec.librechat.feature.chat.resources.library_load_more_failed
import com.garfiec.librechat.feature.chat.resources.library_no_matches
import com.garfiec.librechat.feature.chat.resources.library_row_meta
import com.garfiec.librechat.feature.chat.resources.library_row_meta_live
import com.garfiec.librechat.feature.chat.resources.library_row_options
import com.garfiec.librechat.feature.chat.resources.library_search
import com.garfiec.librechat.feature.chat.resources.library_tab_mine
import com.garfiec.librechat.feature.chat.resources.library_tab_shared
import com.garfiec.librechat.feature.chat.resources.library_title
import com.garfiec.librechat.feature.chat.resources.library_unavailable
import com.garfiec.librechat.feature.chat.resources.retry
import org.jetbrains.compose.resources.stringResource

class ArtifactLibraryActions(
    val onBack: () -> Unit,
    val onSelectTab: (LibraryTab) -> Unit,
    val onQueryChange: (String) -> Unit,
    val onRetry: () -> Unit,
    val onLoadMore: () -> Unit,
    val onRetryLoadMore: () -> Unit,
    val onOpen: (artifactId: String) -> Unit,
    val onOpenArchive: () -> Unit = {},
    val row: LibraryRowActions = LibraryRowActions(),
)

/** The entries of a row's menu, by the artifact's id. */
class LibraryRowActions(
    val onCopyLink: (String) -> Unit = {},
    val onShare: (String) -> Unit = {},
    val onMakeCopy: (String) -> Unit = {},
    val onRename: (String, title: String) -> Unit = { _, _ -> },
    /** Archives it, or takes it out of the archive when it is there. */
    val onArchive: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
)

/** The artifact library: two tabs, a search and the list; or its archive, without tabs. */
@Composable
fun ArtifactLibraryContent(
    state: ArtifactLibraryUiState,
    actions: ArtifactLibraryActions,
    modifier: Modifier = Modifier,
    snackbarHost: @Composable () -> Unit = {},
) {
    AdaptiveScaffold(
        // The search is typed here, so the list and the snackbar end where the keyboard begins.
        modifier = modifier.imePadding(),
        snackbarHost = snackbarHost,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, stringResource(Res.string.cd_back), actions.onBack),
                    title = BarTitle(stringResource(if (state.archive) Res.string.library_archive_title else Res.string.library_title)),
                    actions = if (state.archive || state.available != true) {
                        emptyList()
                    } else {
                        val label = stringResource(Res.string.library_archive_title)
                        listOf(BarAction.Icon("archive", BarIcons.Archive, label, onClick = actions.onOpenArchive))
                    },
                ),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when (state.available) {
                null -> LoadingIndicator()
                false -> EmptyState(title = stringResource(Res.string.library_unavailable), modifier = Modifier.padding(24.dp))
                true -> LibraryBody(state, actions)
            }
        }
    }
}

@Composable
private fun LibraryBody(state: ArtifactLibraryUiState, actions: ArtifactLibraryActions) {
    val tabs = LibraryTab.entries
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!state.archive) {
                AdaptiveSegmentedChoice(
                    options = tabs.map { tabLabel(it) },
                    selectedIndex = tabs.indexOf(state.tab),
                    onSelect = { actions.onSelectTab(tabs[it]) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            AdaptiveOutlinedTextField(
                value = state.query,
                onValueChange = actions.onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(if (state.archive) Res.string.library_archive_search else Res.string.library_search)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
            )
        }
        when {
            state.rows.isEmpty() && state.loading -> LoadingIndicator()
            state.rows.isEmpty() && state.failed -> ErrorBanner(
                message = stringResource(Res.string.library_load_failed),
                modifier = Modifier.padding(16.dp),
                onRetry = actions.onRetry,
            )
            // The rows read so far are all gone, and the ones after them are being read.
            state.rows.isEmpty() && state.hasMore -> LoadingIndicator()
            state.rows.isEmpty() -> LibraryEmpty(state)
            else -> LibraryList(state, actions)
        }
    }
}

@Composable
private fun LibraryEmpty(state: ArtifactLibraryUiState) {
    val query = state.query.trim()
    when {
        query.isNotEmpty() -> EmptyState(title = stringResource(Res.string.library_no_matches, query))
        state.archive -> EmptyState(
            title = stringResource(Res.string.library_archive_empty),
            modifier = Modifier.padding(horizontal = 24.dp),
            description = stringResource(Res.string.library_archive_empty_description),
            icon = Icons.Outlined.Archive,
        )
        state.tab == LibraryTab.MINE -> EmptyState(
            title = stringResource(Res.string.library_empty_mine),
            description = stringResource(Res.string.library_empty_mine_description),
            icon = Icons.Outlined.Description,
        )
        else -> EmptyState(title = stringResource(Res.string.library_empty_shared), icon = Icons.Outlined.Description)
    }
}

@Composable
private fun LibraryList(state: ArtifactLibraryUiState, actions: ArtifactLibraryActions) {
    val listState = rememberLazyListState()
    val current by rememberUpdatedState(state)
    val onLoadMore by rememberUpdatedState(actions.onLoadMore)
    LaunchedEffect(listState) {
        // The count and the reload, so that a list replaced while its end stays in view asks again.
        snapshotFlow {
            val layout = listState.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index
            layout.totalItemsCount.takeIf { !current.loading && last != null && last >= it - LOAD_MORE_THRESHOLD }
        }.collect { countNearEnd -> if (countNearEnd != null && current.hasMore) onLoadMore() }
    }
    // A lazy list stays on the row it showed first, so a row that lands above it (an undone archive, a
    // copy) would be out of sight. An effect that runs before the layout, not a LaunchedEffect.
    DisposableEffect(state.rows.firstOrNull()?.artifactId) {
        if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(0)
        onDispose {}
    }
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(state.rows, key = { it.artifactId }) { row ->
            LibraryRow(
                row = row,
                onClick = { actions.onOpen(row.artifactId) },
                onMenuItem = { item ->
                    when (item) {
                        LibraryMenuItem.COPY_LINK -> actions.row.onCopyLink(row.artifactId)
                        LibraryMenuItem.SHARE -> actions.row.onShare(row.artifactId)
                        LibraryMenuItem.MAKE_COPY -> actions.row.onMakeCopy(row.artifactId)
                        LibraryMenuItem.RENAME -> renaming = row.artifactId
                        LibraryMenuItem.ARCHIVE, LibraryMenuItem.UNARCHIVE -> actions.row.onArchive(row.artifactId)
                        LibraryMenuItem.VIEW_CODE -> Unit // Only in the viewer's menu.
                        LibraryMenuItem.DELETE -> deleting = row.artifactId
                    }
                },
            )
            AdaptiveDivider()
        }
        if (state.loadingMore) {
            item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    AdaptiveCircularProgressIndicator()
                }
            }
        } else if (state.loadMoreFailed) {
            item(key = "failed") {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(Res.string.library_load_more_failed), style = MaterialTheme.typography.bodyMedium)
                    AdaptiveTextButton(onClick = actions.onRetryLoadMore) { Text(stringResource(Res.string.retry)) }
                }
            }
        }
    }
    state.rows.firstOrNull { it.artifactId == renaming }?.let { row ->
        RenameDialog(row.title.orEmpty(), onDismiss = { renaming = null }, onSave = {
            renaming = null
            actions.row.onRename(row.artifactId, it)
        })
    }
    state.rows.firstOrNull { it.artifactId == deleting }?.let { row ->
        DeleteDialog(row.title, onDismiss = { deleting = null }, onDelete = {
            deleting = null
            actions.row.onDelete(row.artifactId)
        })
    }
}

@Composable
private fun LibraryRow(row: LibraryArtifactRow, onClick: () -> Unit, onMenuItem: (LibraryMenuItem) -> Unit) {
    val title = row.title ?: stringResource(Res.string.exhibit_untitled)
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = stringResource(Res.string.library_row_options, title),
                onLongClick = { if (!row.busy) expanded = true },
                onClick = onClick,
            )
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = stringResource(
                if (row.live) Res.string.library_row_meta_live else Res.string.library_row_meta,
                libraryKindLabel(row.kind),
                row.version,
            )
            Text(
                text = row.owner?.let { "$meta · ${isolated(it)}" } ?: meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LibraryRowMenu(row, title, expanded, onExpandedChange = { expanded = it }, onSelect = onMenuItem)
    }
}

@Composable
private fun tabLabel(tab: LibraryTab): String = when (tab) {
    LibraryTab.MINE -> stringResource(Res.string.library_tab_mine)
    LibraryTab.SHARED -> stringResource(Res.string.library_tab_shared)
}

/** The kind as a person would call it; an unknown kind reads as a web page. */
@Composable
fun libraryKindLabel(kind: String?): String = when (kind) {
    LibraryArtifactKind.REACT -> stringResource(Res.string.library_kind_react)
    LibraryArtifactKind.DOCUMENT -> stringResource(Res.string.library_kind_document)
    LibraryArtifactKind.DIAGRAM -> stringResource(Res.string.library_kind_diagram)
    else -> stringResource(Res.string.library_kind_html)
}

private const val LOAD_MORE_THRESHOLD = 3
