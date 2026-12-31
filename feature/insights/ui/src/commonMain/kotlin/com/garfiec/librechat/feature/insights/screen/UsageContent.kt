package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.listLabel
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveSegmentedChoice
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.core.ui.theme.SeriesColors
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_agent_people
import com.garfiec.librechat.feature.insights.resources.insights_last_used_at
import com.garfiec.librechat.feature.insights.resources.insights_least_used
import com.garfiec.librechat.feature.insights.resources.insights_most_used
import com.garfiec.librechat.feature.insights.resources.insights_usage
import com.garfiec.librechat.feature.insights.resources.insights_usage_about
import com.garfiec.librechat.feature.insights.resources.insights_usage_all
import com.garfiec.librechat.feature.insights.resources.insights_usage_days_help
import com.garfiec.librechat.feature.insights.resources.insights_usage_failed
import com.garfiec.librechat.feature.insights.resources.insights_usage_none
import com.garfiec.librechat.feature.insights.resources.insights_usage_too_old
import com.garfiec.librechat.feature.insights.resources.insights_usage_too_old_detail
import com.garfiec.librechat.feature.insights.viewmodel.InsightsPeriod
import com.garfiec.librechat.feature.insights.viewmodel.UsageUiState
import org.jetbrains.compose.resources.stringResource

class UsageActions(
    val onBack: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onPeriodChange: (InsightsPeriod) -> Unit = {},
    val onKindChange: (UsageKind?) -> Unit = {},
    val onReverseOrder: () -> Unit = {},
    val onOpen: (UsageItemRow) -> Unit = {},
)

/** Every item by use. [totals] are the picked kind's, null for every kind. */
@Composable
fun UsageContent(
    uiState: UsageUiState,
    rows: List<UsageItemRow>,
    totals: UsageFigures?,
    actions: UsageActions,
    modifier: Modifier = Modifier,
) {
    var showHelp by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val loadsMore by rememberUpdatedState(uiState.loadsMoreOnScroll)
    val loadMore by rememberUpdatedState(actions.onLoadMore)
    LaunchedEffect(listState) {
        snapshotFlow {
            val layout = listState.layoutInfo
            loadsMore && (layout.visibleItemsInfo.lastOrNull()?.index ?: 0) >= layout.totalItemsCount - LOAD_AHEAD
        }.collect { if (it) loadMore() }
    }
    InsightsPage(
        title = stringResource(Res.string.insights_usage),
        // Days picked in Insights match none of the periods below the bar.
        subtitle = uiState.choice.filter.dates?.let { datesLabel(it, LocalDateTimeFormat.current) },
        actions = listOf(BarAction.Icon("help", BarIcons.Info, stringResource(Res.string.insights_usage_about)) { showHelp = true }),
        isRefreshing = uiState.isRefreshing,
        onBack = actions.onBack,
        onRefresh = actions.onRefresh,
        modifier = modifier,
    ) { barPadding ->
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = barPadding + PagePadding) {
            if (uiState.noAccess) {
                item(key = "no_access") { NoAccessNotice() }
            } else {
                item(key = "filters") { UsageFilters(uiState, actions) }
                usageItems(uiState, rows, totals, actions)
            }
        }
    }
    if (showHelp) UsageHelp(onDismiss = { showHelp = false })
}

private fun LazyListScope.usageItems(
    uiState: UsageUiState,
    rows: List<UsageItemRow>,
    totals: UsageFigures?,
    actions: UsageActions,
) {
    if (rows.isEmpty() || uiState.tooOld) {
        item(key = "notice") {
            when {
                uiState.tooOld -> PageNotice(
                    title = stringResource(Res.string.insights_usage_too_old),
                    detail = stringResource(Res.string.insights_usage_too_old_detail),
                )
                uiState.loadFailed -> FailedNotice(stringResource(Res.string.insights_usage_failed), actions.onRetry)
                uiState.isLoading -> PageSpinner()
                else -> PageNotice(title = stringResource(Res.string.insights_usage_none), detail = null)
            }
        }
        return
    }
    if (uiState.loadFailed) {
        item(key = "failed") { ErrorBanner(stringResource(Res.string.insights_usage_failed), onRetry = actions.onRetry) }
    }
    val shade = Modifier.alpha(if (uiState.isStale) STALE_ALPHA else 1f)
    val kind = uiState.answered?.kind
    if (totals != null && kind != null) {
        item(key = "totals") { InsightsCard(stringResource(kind.many), shade) { UsageSummary(totals) } }
    }
    item(key = "order") {
        // The button pads its label; without the offset it would sit inside the list's edge.
        AdaptiveTextButton(onClick = actions.onReverseOrder, modifier = Modifier.offset(x = (-12).dp)) {
            Text(stringResource(if (uiState.choice.leastFirst) Res.string.insights_least_used else Res.string.insights_most_used))
            Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.padding(start = 8.dp))
        }
    }
    items(rows, key = { it.key }) { row ->
        ItemRow(row, showKind = kind == null, onClick = { actions.onOpen(row) }, modifier = shade)
        AdaptiveDivider()
    }
    if (uiState.isLoadingMore) item(key = "loading_more") { PageSpinner() }
    if (uiState.loadMoreFailed) {
        item(key = "more_failed") { ErrorBanner(stringResource(Res.string.insights_usage_failed), onRetry = actions.onLoadMore) }
    }
}

@Composable
private fun UsageFilters(uiState: UsageUiState, actions: UsageActions) {
    Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val filter = uiState.choice.filter
        AdaptiveSegmentedChoice(
            options = InsightsPeriod.entries.map { stringResource(it.label) },
            selectedIndex = if (filter.dates == null) filter.period.ordinal else -1,
            onSelect = { actions.onPeriodChange(InsightsPeriod.entries[it]) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf<UsageKind?>(null) + UsageKind.entries).forEach { kind ->
                AdaptiveFilterChip(
                    selected = uiState.choice.kind == kind,
                    onClick = { actions.onKindChange(kind) },
                    label = { Text(stringResource(kind?.many ?: Res.string.insights_usage_all)) },
                )
            }
        }
    }
}

@Composable
private fun ItemRow(row: UsageItemRow, showKind: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                row.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(row.uses, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
        }
        ShareBar(row.share, SeriesColors.slot(1))
        val lastUsed = row.lastUsed?.listLabel(LocalDateTimeFormat.current, LocalRelativeTimeReference.current)?.resolve()
        Text(
            listOfNotNull(
                row.kind?.takeIf { showKind }?.let { stringResource(it) },
                stringResource(Res.string.insights_agent_people, row.people),
                lastUsed?.let { stringResource(Res.string.insights_last_used_at, it) },
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UsageHelp(onDismiss: () -> Unit) {
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { LowProfileDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        SheetColumn {
            Text(
                stringResource(Res.string.insights_usage_about),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            UsageKind.entries.forEach { CardNote(stringResource(it.help)) }
            CardNote(stringResource(Res.string.insights_usage_days_help))
        }
    }
}

private const val LOAD_AHEAD = 5
