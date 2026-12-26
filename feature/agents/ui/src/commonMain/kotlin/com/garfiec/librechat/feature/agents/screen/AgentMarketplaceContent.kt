package com.garfiec.librechat.feature.agents.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.AgentCategory
import com.garfiec.librechat.core.ui.components.AdaptiveAssistChip
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveExtendedFloatingActionButton
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.InitialTile
import com.garfiec.librechat.core.ui.components.UnderBarsPullToRefreshBox
import com.garfiec.librechat.core.ui.components.UpToTwoColumns
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.components.topbar.MaterialBarStyle
import com.garfiec.librechat.core.ui.resources.agent_view_details
import com.garfiec.librechat.core.ui.theme.themeShapes
import com.garfiec.librechat.feature.agents.AgentCardDisplayData
import com.garfiec.librechat.feature.agents.components.agentCategoryLabel
import com.garfiec.librechat.feature.agents.components.categoryValueLabel
import com.garfiec.librechat.feature.agents.components.displayLabel
import com.garfiec.librechat.feature.agents.resources.*
import com.garfiec.librechat.feature.agents.resources.Res
import com.garfiec.librechat.feature.agents.viewmodel.AgentChip
import com.garfiec.librechat.feature.agents.viewmodel.AgentListState
import com.garfiec.librechat.feature.agents.viewmodel.AgentListWayOut
import com.garfiec.librechat.feature.agents.viewmodel.AgentMarketplaceUiState
import com.garfiec.librechat.feature.agents.viewmodel.AgentSort
import com.garfiec.librechat.feature.agents.viewmodel.failureText
import com.garfiec.librechat.feature.agents.viewmodel.listState
import com.garfiec.librechat.feature.agents.viewmodel.showsNewAgentFab
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.core.ui.resources.Res as CoreRes

// One column on phones; two once each would still be this wide (tablets, an unfolded Fold).
private val AgentCardMinWidth = 300.dp
private const val PLACEHOLDER_COUNT = 4

/** The Top pick star; the meta line is never shorter than it. */
private val MetaIconSize = 16.dp

/** Room under the last card for the extended FAB. */
private val FAB_CLEARANCE = 96.dp

/** The list under a chip or search that is still loading: visible, but plainly not the answer yet. */
private const val STALE_LIST_ALPHA = 0.48f

/** What [AgentMarketplaceContent] can ask of its owner. */
class AgentMarketplaceActions(
    val onAgentClick: (String) -> Unit = {},
    val onStartChat: (String) -> Unit = onAgentClick,
    val onToggleFavorite: ((String) -> Unit)? = null,
    val onCreateAgent: () -> Unit = {},
    val onBack: (() -> Unit)? = null,
    val onSearchQueryChange: (String) -> Unit = {},
    val onChipSelect: (AgentChip) -> Unit = {},
    val onSortSelect: (AgentSort) -> Unit = {},
    val onMineToggle: (Boolean) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetryLoadMore: () -> Unit = {},
    val onSearchAll: () -> Unit = {},
    val onShowAll: () -> Unit = {},
    val onDismissError: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentMarketplaceContent(
    uiState: AgentMarketplaceUiState,
    actions: AgentMarketplaceActions,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val fabExpanded by remember { derivedStateOf { gridState.firstVisibleItemIndex == 0 } }
    val retryLabel = stringResource(Res.string.agents_retry)
    val loadFailed = stringResource(Res.string.agents_load_failed)
    val currentActions by rememberUpdatedState(actions)

    // With agents on screen, a failed reload is a snackbar; with none, the page itself is the error.
    LaunchedEffect(uiState.loadError, uiState.agents.isEmpty()) {
        val error = uiState.loadError ?: return@LaunchedEffect
        if (uiState.agents.isEmpty()) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(message = failureText(loadFailed, error.serverMessage), actionLabel = retryLabel)
        currentActions.onDismissError()
        if (result == SnackbarResult.ActionPerformed) currentActions.onRefresh()
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val layoutInfo = gridState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= layoutInfo.totalItemsCount - 3
        }
    }
    // Keyed on the laid-out item count too, so a page that lands with the end still in view asks for
    // the next one; read after layout, so it never judges a new page by the old count.
    LaunchedEffect(gridState) {
        snapshotFlow { gridState.layoutInfo.totalItemsCount to shouldLoadMore }
            .collect { (_, nearEnd) -> if (nearEnd) currentActions.onLoadMore() }
    }

    AdaptiveScaffold(
        // The search is typed here, so the grid and its empty state end where the keyboard begins.
        modifier = modifier.imePadding(),
        snackbarHost = { AdaptiveSnackbarHost(snackbarHostState) },
        topBar = {
            val onBack = actions.onBack
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = onBack?.let { BarNavigation(BarIcons.Back, stringResource(Res.string.cd_back), it) },
                    title = BarTitle(stringResource(Res.string.agents)),
                ),
                materialStyle = MaterialBarStyle(translucent = true),
            )
        },
        floatingActionButton = {
            // The empty server's state carries its own New agent button; two would compete.
            if (uiState.showsNewAgentFab) {
                AdaptiveExtendedFloatingActionButton(
                    text = stringResource(Res.string.agents_new_agent),
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    onClick = actions.onCreateAgent,
                    expanded = fabExpanded,
                )
            }
        },
    ) { innerPadding ->
        if (!uiState.canBrowse) {
            // The role denies AGENTS.USE or MARKETPLACE.USE. The drawer hides the entry then, so this
            // is reached only by a stale back stack or a role that changed while it was open.
            EmptyState(
                title = stringResource(Res.string.agents_not_available_title),
                description = stringResource(Res.string.agents_not_available_description),
                icon = Icons.Default.SmartToy,
                modifier = Modifier.padding(innerPadding).padding(horizontal = 32.dp),
            )
            return@AdaptiveScaffold
        }
        UnderBarsPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = actions.onRefresh,
            barPadding = innerPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
            AgentGrid(uiState = uiState, actions = actions, gridState = gridState, barPadding = innerPadding)
        }
    }
}

@Composable
internal fun AgentGrid(
    uiState: AgentMarketplaceUiState,
    actions: AgentMarketplaceActions,
    gridState: LazyGridState,
    barPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val categoriesByValue = remember(uiState.categories) { uiState.categories.associateBy { it.value } }
    // The card's text scales with the font, so its minimum width does too.
    val minCardWidth = AgentCardMinWidth * LocalDensity.current.fontScale
    val listState = uiState.listState()
    LazyVerticalGrid(
        columns = remember(minCardWidth) { UpToTwoColumns(minCardWidth) },
        state = gridState,
        contentPadding = barPadding + PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = FAB_CLEARANCE),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxSize(),
    ) {
        if (listState != AgentListState.ServerEmpty) {
            fullWidthItem(key = "search") {
                AgentSearchField(query = uiState.searchQuery, onQueryChange = actions.onSearchQueryChange)
            }
            fullWidthItem(key = "chips") {
                AgentChipRow(
                    chips = uiState.chips,
                    selected = uiState.selectedChip,
                    categoriesByValue = categoriesByValue,
                    onSelect = actions.onChipSelect,
                )
            }
            // Its own row: "My agents" and the order combine with any chip, and the chip row stays one-of.
            if (uiState.sortAvailable) {
                fullWidthItem(key = "sort") {
                    AgentSortRow(
                        sort = uiState.sort,
                        mineOnly = uiState.mineOnly,
                        onSortSelect = actions.onSortSelect,
                        onMineToggle = actions.onMineToggle,
                    )
                }
            }
        }

        when (listState) {
            AgentListState.Placeholders -> items(PLACEHOLDER_COUNT, key = { "placeholder_$it" }, contentType = { "placeholder" }) {
                AgentCardPlaceholder()
            }

            is AgentListState.Error -> fullWidthItem(key = "error") {
                EmptyState(
                    title = stringResource(Res.string.agents_load_failed),
                    description = listState.serverMessage,
                    icon = Icons.Default.CloudOff,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 48.dp),
                    action = { AdaptiveButton(onClick = actions.onRetry) { Text(stringResource(Res.string.agents_retry)) } },
                )
            }

            AgentListState.ServerEmpty -> fullWidthItem(key = "empty") {
                ServerEmptyState(canCreate = uiState.agentsCreateEnabled, onCreateAgent = actions.onCreateAgent)
            }

            AgentListState.MineEmpty -> fullWidthItem(key = "mine_empty") {
                EmptyState(
                    title = stringResource(Res.string.agents_mine_empty_title),
                    icon = Icons.Default.Person,
                    modifier = emptyStatePadding(),
                    action = if (uiState.agentsCreateEnabled) {
                        { NewAgentButton(onClick = actions.onCreateAgent) }
                    } else {
                        null
                    },
                )
            }

            is AgentListState.NoMatches -> fullWidthItem(key = "no_matches") {
                NoMatchesState(state = listState, categoriesByValue = categoriesByValue, actions = actions)
            }

            AgentListState.Agents -> items(uiState.agents, key = { it.id }, contentType = { "agent" }) { agent ->
                AgentCard(
                    agent = agent,
                    categoryLabel = agentCategoryLabel(agent.categoryValue, categoriesByValue),
                    onClick = { actions.onStartChat(agent.id) },
                    isFavorite = agent.id in uiState.favoriteAgentIds,
                    onToggleFavorite = actions.onToggleFavorite?.let { toggle -> { toggle(agent.id) } },
                    onDetailsClick = { actions.onAgentClick(agent.id) },
                    // A new chip or search is loading: the old answer stays readable but steps back.
                    modifier = Modifier.alpha(if (uiState.isLoading) STALE_LIST_ALPHA else 1f),
                )
            }
        }

        if (uiState.isLoadingMore) {
            fullWidthItem(key = "loading_more") {
                Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    AdaptiveCircularProgressIndicator()
                }
            }
        } else if (uiState.loadMoreFailed && uiState.agents.isNotEmpty()) {
            fullWidthItem(key = "load_more_failed") {
                LoadMoreFailedRow(onRetry = actions.onRetryLoadMore)
            }
        }
    }
}

private fun LazyGridScope.fullWidthItem(
    key: String,
    content: @Composable LazyGridItemScope.() -> Unit,
) = item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key, content = content)

@Composable
private fun AgentSearchField(query: String, onQueryChange: (String) -> Unit) {
    AdaptiveOutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text(stringResource(Res.string.search_agents_hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (query.isNotEmpty()) {
            {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.agents_clear_search))
                }
            }
        } else {
            null
        },
        singleLine = true,
    )
}

/** The chip row. Tapping the selected chip does nothing: one chip is always selected. */
@Composable
internal fun AgentChipRow(
    chips: List<AgentChip>,
    selected: AgentChip?,
    categoriesByValue: Map<String, AgentCategory>,
    onSelect: (AgentChip) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items = chips, key = { it.key }, contentType = { "chip" }) { chip ->
            AdaptiveFilterChip(
                selected = chip == selected,
                onClick = { if (chip != selected) onSelect(chip) },
                label = { Text(chip.label(categoriesByValue), maxLines = 1) },
            )
        }
    }
}

/** "My agents" at the start, the order menu at the end. */
@Composable
internal fun AgentSortRow(
    sort: AgentSort,
    mineOnly: Boolean,
    onSortSelect: (AgentSort) -> Unit,
    onMineToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AdaptiveFilterChip(
            selected = mineOnly,
            onClick = { onMineToggle(!mineOnly) },
            label = { Text(stringResource(Res.string.agents_filter_mine), maxLines = 1) },
            leadingIcon = {
                Icon(
                    imageVector = if (mineOnly) Icons.Default.Check else Icons.Default.Person,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
        )
        Spacer(Modifier.weight(1f))
        Box {
            val sortLabel = stringResource(Res.string.agents_sort_label)
            AdaptiveAssistChip(
                onClick = { menuOpen = true },
                label = { Text(sort.label(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = sortLabel, modifier = Modifier.size(18.dp)) },
            )
            AdaptiveDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                AgentSort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.label()) },
                        trailingIcon = if (option == sort) {
                            { Icon(Icons.Default.Check, contentDescription = null) }
                        } else {
                            null
                        },
                        onClick = {
                            menuOpen = false
                            onSortSelect(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentSort.label(): String = stringResource(
    when (this) {
        AgentSort.NEWEST -> Res.string.agents_sort_newest
        AgentSort.OLDEST -> Res.string.agents_sort_oldest
        AgentSort.POPULAR -> Res.string.agents_sort_popular
        AgentSort.AUTHOR -> Res.string.agents_sort_author
    },
)

private val AgentChip.key: String
    get() = when (this) {
        AgentChip.TopPicks -> "top_picks"
        AgentChip.All -> "all"
        AgentChip.Editable -> "editable"
        // Prefixed: a category may be named like one of the chips above.
        is AgentChip.Category -> "category:$value"
    }

@Composable
private fun AgentChip.label(categoriesByValue: Map<String, AgentCategory>): String = when (this) {
    AgentChip.TopPicks -> stringResource(Res.string.agents_chip_top_picks)
    AgentChip.All -> stringResource(Res.string.agents_chip_all)
    AgentChip.Editable -> stringResource(Res.string.agents_chip_editable)
    is AgentChip.Category -> categoriesByValue[value]?.displayLabel() ?: categoryValueLabel(value)
}

private fun emptyStatePadding(): Modifier = Modifier.padding(horizontal = 16.dp, vertical = 48.dp)

/** The server has no agents this user can see: says so, and offers New agent to roles that may create. */
@Composable
private fun ServerEmptyState(canCreate: Boolean, onCreateAgent: () -> Unit) {
    EmptyState(
        title = stringResource(Res.string.agents_empty_title),
        description = stringResource(
            if (canCreate) Res.string.agents_empty_description_create else Res.string.check_back_later,
        ),
        icon = Icons.Default.SmartToy,
        modifier = emptyStatePadding(),
        action = if (canCreate) {
            { NewAgentButton(onClick = onCreateAgent) }
        } else {
            null
        },
    )
}

/** A chip or search that found nothing: names what it looked in and offers [AgentListState.NoMatches.wayOut]. */
@Composable
private fun NoMatchesState(
    state: AgentListState.NoMatches,
    categoriesByValue: Map<String, AgentCategory>,
    actions: AgentMarketplaceActions,
) {
    when (state.wayOut) {
        AgentListWayOut.ClearSearch -> EmptyState(
            title = stringResource(Res.string.no_agents_found),
            description = stringResource(Res.string.try_different_search),
            icon = Icons.Default.Search,
            modifier = emptyStatePadding(),
            action = { WayOutButton(stringResource(Res.string.agents_clear_search), actions.onShowAll) },
        )

        AgentListWayOut.SearchAll -> EmptyState(
            title = stringResource(Res.string.agents_no_matches_in, state.chip.label(categoriesByValue)),
            description = stringResource(Res.string.try_different_search),
            icon = Icons.Default.Search,
            modifier = emptyStatePadding(),
            action = { WayOutButton(stringResource(Res.string.agents_search_all), actions.onSearchAll) },
        )

        AgentListWayOut.ShowAll -> EmptyState(
            title = stringResource(Res.string.agents_none_in, state.chip.label(categoriesByValue)),
            icon = Icons.Default.SmartToy,
            modifier = emptyStatePadding(),
            action = { WayOutButton(stringResource(Res.string.agents_show_all), actions.onShowAll) },
        )
    }
}

@Composable
private fun NewAgentButton(onClick: () -> Unit) {
    AdaptiveButton(onClick = onClick) {
        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(Res.string.agents_new_agent))
    }
}

@Composable
private fun WayOutButton(label: String, onClick: () -> Unit) {
    AdaptiveButton(onClick = onClick) { Text(label, textAlign = TextAlign.Center) }
}

@Composable
private fun LoadMoreFailedRow(onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.agents_load_more_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.agents_retry)) }
    }
}

/** One agent: tile, name, inline star & details actions, a two-line description, and a meta row. */
@Composable
internal fun AgentCard(
    agent: AgentCardDisplayData,
    categoryLabel: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onDetailsClick: (() -> Unit)? = null,
) {
    val name = agent.name ?: stringResource(Res.string.agent_unnamed)
    AdaptiveCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = themeShapes().card,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            InitialTile(seed = agent.id, label = name, imageUrl = agent.avatarUrl, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (onToggleFavorite != null) {
                        IconButton(
                            onClick = onToggleFavorite,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                                contentDescription = stringResource(
                                    if (isFavorite) Res.string.agent_unpin else Res.string.agent_pin,
                                ),
                                tint = if (isFavorite) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (onDetailsClick != null) {
                        Spacer(Modifier.width(2.dp))
                        IconButton(
                            onClick = onDetailsClick,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = stringResource(CoreRes.string.agent_view_details),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                // Every slot keeps its height when empty, so cards in a grid row line up.
                Text(
                    text = agent.description.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
                AgentMetaRow(isPromoted = agent.isPromoted, details = listOfNotNull(categoryLabel, agent.contactName))
            }
        }
    }
}

/**
 * Top pick, then category and contact, on one line that is there even when empty. The details
 * ellipsize rather than wrap, so a long category or a large font doesn't make one card taller.
 */
@Composable
private fun AgentMetaRow(isPromoted: Boolean, details: List<String>) {
    val style = MaterialTheme.typography.labelMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier.padding(top = 8.dp).heightIn(min = MetaIconSize),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isPromoted) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(MetaIconSize),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(Res.string.agents_top_pick),
                    style = style,
                    color = color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = details.joinToString(" · "),
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/** First-load stand-in that mirrors the card's slots, so the grid doesn't jump on arrival. */
@Composable
internal fun AgentCardPlaceholder() {
    val block = MaterialTheme.colorScheme.surfaceContainerHighest
    val typography = MaterialTheme.typography
    val density = LocalDensity.current
    val nameLine = with(density) { typography.titleMedium.lineHeight.toDp() }
    val descriptionLine = with(density) { typography.bodyMedium.lineHeight.toDp() }
    val metaLine = maxOf(with(density) { typography.labelMedium.lineHeight.toDp() }, MetaIconSize)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(themeShapes().card)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(block))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            PlaceholderLine(block, lineHeight = nameLine, barHeight = 16.dp, widthFraction = 0.5f)
            Spacer(Modifier.height(4.dp))
            PlaceholderLine(block, lineHeight = descriptionLine, barHeight = 12.dp, widthFraction = 0.9f)
            PlaceholderLine(block, lineHeight = descriptionLine, barHeight = 12.dp, widthFraction = 0.6f)
            Spacer(Modifier.height(8.dp))
            PlaceholderLine(block, lineHeight = metaLine, barHeight = 12.dp, widthFraction = 0.4f)
        }
    }
}

@Composable
private fun PlaceholderLine(color: Color, lineHeight: Dp, barHeight: Dp, widthFraction: Float) {
    Box(Modifier.fillMaxWidth().height(lineHeight), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth(widthFraction).height(barHeight).clip(RoundedCornerShape(4.dp)).background(color))
    }
}
