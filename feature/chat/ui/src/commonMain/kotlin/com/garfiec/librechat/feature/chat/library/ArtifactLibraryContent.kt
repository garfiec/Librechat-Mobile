package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.exhibits.LibraryArtifactKind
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
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_back
import com.garfiec.librechat.feature.chat.resources.exhibit_untitled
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
)

/** The artifact library: two tabs, a search and the list. */
@Composable
fun ArtifactLibraryContent(
    state: ArtifactLibraryUiState,
    actions: ArtifactLibraryActions,
    modifier: Modifier = Modifier,
) {
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, stringResource(Res.string.cd_back), actions.onBack),
                    title = BarTitle(stringResource(Res.string.library_title)),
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
            AdaptiveSegmentedChoice(
                options = tabs.map { tabLabel(it) },
                selectedIndex = tabs.indexOf(state.tab),
                onSelect = { actions.onSelectTab(tabs[it]) },
                modifier = Modifier.fillMaxWidth(),
            )
            AdaptiveOutlinedTextField(
                value = state.query,
                onValueChange = actions.onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(Res.string.library_search)) },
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
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(state.rows, key = { it.artifactId }) { row ->
            LibraryRow(row, onClick = { actions.onOpen(row.artifactId) })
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
}

@Composable
private fun LibraryRow(row: LibraryArtifactRow, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            text = row.title ?: stringResource(Res.string.exhibit_untitled),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(
                if (row.live) Res.string.library_row_meta_live else Res.string.library_row_meta,
                libraryKindLabel(row.kind),
                row.version,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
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
