package com.garfiec.librechat.feature.agents.marketplace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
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
import com.garfiec.librechat.core.model.marketplace.ListingKind
import com.garfiec.librechat.core.model.marketplace.ListingState
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.InitialTile
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.feature.agents.resources.Res
import com.garfiec.librechat.feature.agents.resources.agents_retry
import com.garfiec.librechat.feature.agents.resources.cd_back
import com.garfiec.librechat.feature.agents.resources.listings_by
import com.garfiec.librechat.feature.agents.resources.listings_empty
import com.garfiec.librechat.feature.agents.resources.listings_empty_filtered
import com.garfiec.librechat.feature.agents.resources.listings_installed
import com.garfiec.librechat.feature.agents.resources.listings_installs
import com.garfiec.librechat.feature.agents.resources.listings_kind_agent
import com.garfiec.librechat.feature.agents.resources.listings_kind_agents
import com.garfiec.librechat.feature.agents.resources.listings_kind_all
import com.garfiec.librechat.feature.agents.resources.listings_kind_mcp
import com.garfiec.librechat.feature.agents.resources.listings_kind_mcps
import com.garfiec.librechat.feature.agents.resources.listings_kind_prompt
import com.garfiec.librechat.feature.agents.resources.listings_kind_prompts
import com.garfiec.librechat.feature.agents.resources.listings_kind_skill
import com.garfiec.librechat.feature.agents.resources.listings_kind_skills
import com.garfiec.librechat.feature.agents.resources.listings_load_failed
import com.garfiec.librechat.feature.agents.resources.listings_mine
import com.garfiec.librechat.feature.agents.resources.listings_popular
import com.garfiec.librechat.feature.agents.resources.listings_promoted
import com.garfiec.librechat.feature.agents.resources.listings_search
import com.garfiec.librechat.feature.agents.resources.listings_state_draft
import com.garfiec.librechat.feature.agents.resources.listings_state_pending
import com.garfiec.librechat.feature.agents.resources.listings_state_published
import com.garfiec.librechat.feature.agents.resources.listings_state_rejected
import com.garfiec.librechat.feature.agents.resources.listings_state_removed
import com.garfiec.librechat.feature.agents.resources.listings_state_unlisted
import com.garfiec.librechat.feature.agents.resources.listings_title
import com.garfiec.librechat.feature.agents.resources.listings_truncated
import com.garfiec.librechat.feature.agents.resources.listings_your_agents
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val PromotedCardWidth = 260.dp
private const val LOAD_MORE_THRESHOLD = 3

/** Marketplace v2 browse: kinds, search, order, the caller's own listings, and the promoted rail. */
@Composable
fun ListingsContent(state: ListingsUiState, actions: ListingsActions, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - LOAD_MORE_THRESHOLD
        }.collect { nearEnd -> if (nearEnd) currentActions.onLoadMore() }
    }
    AdaptiveScaffold(
        modifier = modifier.imePadding(),
        topBar = {
            val onBack = actions.onBack
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = onBack?.let { BarNavigation(BarIcons.Back, stringResource(Res.string.cd_back), it) },
                    title = BarTitle(stringResource(Res.string.listings_title)),
                    actions = listOf(
                        BarAction.Icon(
                            id = "agents",
                            icon = BarIcons.Apps,
                            label = stringResource(Res.string.listings_your_agents),
                            onClick = actions.onOpenAgents,
                        ),
                    ),
                ),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "search") { SearchField(state.query, actions.onQuery) }
            item(key = "kinds") { KindChips(state.kind, actions.onKind) }
            item(key = "filters") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdaptiveFilterChip(
                        selected = state.popular,
                        onClick = { actions.onPopular(!state.popular) },
                        label = { Text(stringResource(Res.string.listings_popular)) },
                    )
                    AdaptiveFilterChip(
                        selected = state.mine,
                        onClick = { actions.onMine(!state.mine) },
                        label = { Text(stringResource(Res.string.listings_mine)) },
                    )
                }
            }
            if (state.showsPromoted) {
                item(key = "promoted") { PromotedRail(state.promoted, actions.onOpen) }
            }
            listBody(state, actions)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.listBody(state: ListingsUiState, actions: ListingsActions) {
    when {
        state.loading && state.items.isEmpty() -> item(key = "loading") { Spinner() }
        state.failed -> item(key = "error") {
            EmptyState(
                title = stringResource(Res.string.listings_load_failed),
                icon = Icons.Default.CloudOff,
                action = { AdaptiveButton(onClick = actions.onRetry) { Text(stringResource(Res.string.agents_retry)) } },
            )
        }
        state.items.isEmpty() -> item(key = "empty") {
            val filtered = state.kind != null || state.query.isNotBlank() || state.mine
            EmptyState(
                title = stringResource(if (filtered) Res.string.listings_empty_filtered else Res.string.listings_empty),
                icon = Icons.Default.ShoppingCart,
            )
        }
        else -> {
            if (state.truncated) {
                item(key = "truncated") {
                    Text(
                        stringResource(Res.string.listings_truncated),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(state.items, key = { it.id }, contentType = { "listing" }) { row ->
                ListingCard(row, onClick = { actions.onOpen(row.slug) })
            }
            if (state.loadingMore) item(key = "more") { Spinner() }
        }
    }
}

@Composable
private fun Spinner() {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        AdaptiveCircularProgressIndicator()
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    AdaptiveOutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(Res.string.listings_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        singleLine = true,
    )
}

private val KindTabs: List<Pair<ListingKind?, StringResource>> = listOf(
    null to Res.string.listings_kind_all,
    ListingKind.AGENT to Res.string.listings_kind_agents,
    ListingKind.PROMPT to Res.string.listings_kind_prompts,
    ListingKind.SKILL to Res.string.listings_kind_skills,
    ListingKind.MCP_SERVER to Res.string.listings_kind_mcps,
)

@Composable
private fun KindChips(selected: ListingKind?, onKind: (ListingKind?) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(KindTabs, key = { it.first?.wire ?: "all" }) { (kind, label) ->
            AdaptiveFilterChip(
                selected = kind == selected,
                onClick = { onKind(kind) },
                label = { Text(stringResource(label)) },
            )
        }
    }
}

@Composable
private fun PromotedRail(rows: List<ListingRow>, onOpen: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.listings_promoted), style = MaterialTheme.typography.titleSmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(rows, key = { it.id }) { row ->
                ListingCard(row, onClick = { onOpen(row.slug) }, modifier = Modifier.width(PromotedCardWidth))
            }
        }
    }
}

@Composable
internal fun ListingCard(row: ListingRow, onClick: () -> Unit, modifier: Modifier = Modifier) {
    AdaptiveCard(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            InitialTile(seed = row.id, label = row.name)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    row.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    minLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    metaLine(row),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun metaLine(row: ListingRow): String = buildList {
    row.kind?.let { add(stringResource(kindLabel(it))) }
    row.author?.takeIf { it.isNotBlank() }?.let { add(stringResource(Res.string.listings_by, it)) }
    add(pluralStringResource(Res.plurals.listings_installs, row.installs, row.installs))
    if (row.installed) add(stringResource(Res.string.listings_installed))
    if (row.mine) stateLabel(row.state)?.let { add(stringResource(it)) }
}.joinToString(" · ")

internal fun kindLabel(kind: ListingKind): StringResource = when (kind) {
    ListingKind.AGENT -> Res.string.listings_kind_agent
    ListingKind.PROMPT -> Res.string.listings_kind_prompt
    ListingKind.SKILL -> Res.string.listings_kind_skill
    ListingKind.MCP_SERVER -> Res.string.listings_kind_mcp
}

internal fun stateLabel(state: String): StringResource? = when (state) {
    ListingState.DRAFT -> Res.string.listings_state_draft
    ListingState.PENDING -> Res.string.listings_state_pending
    ListingState.PUBLISHED -> Res.string.listings_state_published
    ListingState.REJECTED -> Res.string.listings_state_rejected
    ListingState.UNLISTED -> Res.string.listings_state_unlisted
    ListingState.REMOVED -> Res.string.listings_state_removed
    else -> null
}
