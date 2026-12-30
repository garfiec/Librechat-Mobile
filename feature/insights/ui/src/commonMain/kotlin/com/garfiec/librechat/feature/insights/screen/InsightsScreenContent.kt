package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.insights.InsightsDates
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSegmentedChoice
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.UnderBarsPullToRefreshBox
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.components.topbar.MaterialBarStyle
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_change_down
import com.garfiec.librechat.feature.insights.resources.insights_change_new
import com.garfiec.librechat.feature.insights.resources.insights_change_none
import com.garfiec.librechat.feature.insights.resources.insights_change_up
import com.garfiec.librechat.feature.insights.resources.insights_empty
import com.garfiec.librechat.feature.insights.resources.insights_empty_detail
import com.garfiec.librechat.feature.insights.resources.insights_load_failed
import com.garfiec.librechat.feature.insights.resources.insights_new_accounts
import com.garfiec.librechat.feature.insights.resources.insights_no_access
import com.garfiec.librechat.feature.insights.resources.insights_no_access_detail
import com.garfiec.librechat.feature.insights.resources.insights_period_day
import com.garfiec.librechat.feature.insights.resources.insights_period_month
import com.garfiec.librechat.feature.insights.resources.insights_period_week
import com.garfiec.librechat.feature.insights.resources.insights_retry
import com.garfiec.librechat.feature.insights.resources.insights_stale
import com.garfiec.librechat.feature.insights.resources.insights_title
import com.garfiec.librechat.feature.insights.resources.insights_was
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFocus
import com.garfiec.librechat.feature.insights.viewmodel.InsightsPeriod
import com.garfiec.librechat.feature.insights.viewmodel.InsightsUiState
import org.jetbrains.compose.resources.stringResource

class InsightsActions(
    val onBack: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onPeriodChange: (InsightsPeriod) -> Unit = {},
    val onDatesChange: (InsightsDates) -> Unit = {},
    val onFocusChange: (InsightsFocus) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightsScreenContent(
    uiState: InsightsUiState,
    figures: InsightsFigures?,
    actions: InsightsActions,
    modifier: Modifier = Modifier,
) {
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, actions.onBack),
                    title = BarTitle(stringResource(Res.string.insights_title)),
                ),
                materialStyle = MaterialBarStyle(translucent = true),
            )
        },
    ) { barPadding ->
        UnderBarsPullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = actions.onRefresh,
            barPadding = barPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val direction = LocalLayoutDirection.current
                val width = maxWidth - barPadding.calculateStartPadding(direction) - barPadding.calculateEndPadding(direction)
                val wide = width >= WIDE_LAYOUT
                val columns = tileColumns(width)
                val fontScale = LocalDensity.current.fontScale
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = barPadding + PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (uiState.noAccess) {
                        item(key = "no_access") {
                            PageNotice(
                                title = stringResource(Res.string.insights_no_access),
                                detail = stringResource(Res.string.insights_no_access_detail),
                            )
                        }
                        return@LazyColumn
                    }
                    item(key = "filters") { Filters(uiState, actions, wide) }
                    when {
                        figures == null && uiState.loadFailed -> item(key = "failed") {
                            PageNotice(title = stringResource(Res.string.insights_load_failed), detail = null) {
                                AdaptiveButton(onClick = actions.onRetry) { Text(stringResource(Res.string.insights_retry)) }
                            }
                        }
                        figures == null -> item(key = "loading") { LoadingCards(columns) }
                        else -> {
                            if (uiState.loadFailed) {
                                item(key = "stale") {
                                    ErrorBanner(stringResource(Res.string.insights_stale), onRetry = actions.onRetry)
                                }
                            }
                            val shade = Modifier.alpha(if (uiState.isStale) STALE_ALPHA else 1f)
                            if (figures.isEmpty) {
                                item(key = "empty") {
                                    PageNotice(
                                        title = stringResource(Res.string.insights_empty),
                                        detail = stringResource(Res.string.insights_empty_detail),
                                        modifier = shade,
                                    )
                                }
                            } else {
                                item(key = "tiles") { Tiles(figures.tiles, columns, shade) }
                                val cardWidth = if (width / fontScale >= TWO_COLUMNS) (width - 44.dp) / 2 else width - 32.dp
                                val cards = figureCards(figures, hourly = cardWidth >= HOURLY_WEEK)
                                cards.chunked(if (width / fontScale >= TWO_COLUMNS) 2 else 1).forEach { row ->
                                    item(key = "cards_${row.first().key}") { CardRow(row, shade) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A notice in place of the figures, still inside the list so the page can be pulled to refresh. */
@Composable
private fun LazyItemScope.PageNotice(
    title: String,
    detail: String?,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    EmptyState(
        title = title,
        description = detail,
        action = action,
        modifier = modifier.fillParentMaxHeight(NOTICE_HEIGHT),
    )
}

private class FigureCard(val key: String, val content: @Composable (Modifier) -> Unit)

private fun figureCards(figures: InsightsFigures, hourly: Boolean): List<FigureCard> = listOfNotNull(
    FigureCard("activity") { ActivityCard(figures.buckets, it) },
    FigureCard("models") { SharesCard(figures.models, it) },
    figures.agents?.let { agents -> FigureCard("agents") { AgentsCard(agents, it) } },
    FigureCard("week") { WeekCard(figures.week, blockHours = if (hourly) 1 else 2, it) },
    FigureCard("quality") { QualityCard(figures.quality, it) },
    figures.endpoints?.let { endpoints -> FigureCard("endpoints") { SharesCard(endpoints, it) } },
)

@Composable
private fun CardRow(cards: List<FigureCard>, modifier: Modifier = Modifier) {
    Row(modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        cards.forEach { it.content(Modifier.weight(1f).fillMaxHeight()) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Filters(uiState: InsightsUiState, actions: InsightsActions, wide: Boolean) {
    val period: @Composable (Modifier) -> Unit = { modifier ->
        AdaptiveSegmentedChoice(
            options = listOf(
                stringResource(Res.string.insights_period_day),
                stringResource(Res.string.insights_period_week),
                stringResource(Res.string.insights_period_month),
            ),
            selectedIndex = if (uiState.filter.dates == null) uiState.filter.period.ordinal else -1,
            onSelect = { actions.onPeriodChange(InsightsPeriod.entries[it]) },
            modifier = modifier,
        )
    }
    val chips: @Composable (Modifier) -> Unit = { modifier ->
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            DatesPicker(uiState.filter.dates, actions.onDatesChange)
            ScopePicker(uiState.scopes, uiState.agents, uiState.focus, actions.onFocusChange)
        }
    }
    if (wide) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            period(Modifier.widthIn(max = PERIOD_WIDTH))
            chips(Modifier)
        }
    } else {
        Column {
            period(Modifier.fillMaxWidth())
            chips(Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun Tiles(tiles: List<InsightsTile>, columns: Int, modifier: Modifier = Modifier) {
    TileGrid(tiles, columns, modifier) { tile, cell -> Tile(tile, cell) }
}

@Composable
private fun <T> TileGrid(items: List<T>, columns: Int, modifier: Modifier = Modifier, cell: @Composable (T, Modifier) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.chunked(columns).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { cell(it, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tile(tile: InsightsTile, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    AdaptiveCard(modifier) {
        Column(Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) {}) {
            Text(stringResource(tile.label), style = MaterialTheme.typography.labelLarge, color = muted)
            Text(tile.value, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(vertical = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tile.change?.let { Change(it) }
                val note = when {
                    tile.newAccounts != null -> stringResource(Res.string.insights_new_accounts, tile.newAccounts)
                    tile.previous != null -> stringResource(Res.string.insights_was, tile.previous)
                    else -> null
                }
                note?.let { Text(it, Modifier.flowText(), style = MaterialTheme.typography.bodySmall, color = muted) }
            }
        }
    }
}

@Composable
private fun Change(change: InsightsChange) {
    val status = statusColors()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val (text, description, color) = when (change) {
        InsightsChange.New -> stringResource(Res.string.insights_change_new).let { Triple(it, it, muted) }
        is InsightsChange.By -> {
            val percent = "${change.percent}%"
            when {
                change.direction > 0 -> Triple(
                    "↑ $percent",
                    stringResource(Res.string.insights_change_up, percent),
                    if (change.neutral) muted else status.success,
                )
                change.direction < 0 -> Triple(
                    "↓ $percent",
                    stringResource(Res.string.insights_change_down, percent),
                    if (change.neutral) muted else status.error,
                )
                else -> Triple(percent, stringResource(Res.string.insights_change_none), muted)
            }
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = color,
        modifier = Modifier.flowText().semantics { contentDescription = description },
    )
}

@Composable
private fun LoadingCards(columns: Int) {
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate },
    ) {
        TileGrid(List(TILE_COUNT) { it }, columns) { _, cell ->
            AdaptiveCard(cell) { Spacer(Modifier.fillMaxWidth().height(LOADING_TILE)) }
        }
        AdaptiveCard(Modifier.fillMaxWidth()) { Spacer(Modifier.height(LOADING_CHART)) }
    }
}

/** Four across, two by two, or one a row where larger text leaves half the width too narrow for a figure. */
@Composable
private fun tileColumns(width: Dp): Int {
    val scale = LocalDensity.current.fontScale
    return when {
        width / scale >= WIDE_LAYOUT -> TILE_COUNT
        width / scale >= TWO_TILES -> 2
        else -> 1
    }
}

private val WIDE_LAYOUT = 600.dp
private val TWO_TILES = 280.dp
private val TWO_COLUMNS = 720.dp

/** A card this wide leaves each hour of a day room to be tapped. */
private val HOURLY_WEEK = 480.dp
private val PERIOD_WIDTH = 400.dp
private val LOADING_TILE = 104.dp
private val LOADING_CHART = 288.dp
private const val TILE_COUNT = 4
private const val STALE_ALPHA = 0.5f
private const val NOTICE_HEIGHT = 0.7f
