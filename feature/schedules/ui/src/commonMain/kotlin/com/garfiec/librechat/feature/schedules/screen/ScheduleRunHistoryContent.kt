package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptivePullToRefreshBox
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.schedules.components.runDurationLabel
import com.garfiec.librechat.feature.schedules.components.runStatusColor
import com.garfiec.librechat.feature.schedules.components.runStatusLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.schedule_run_at_duration
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_deleted_schedule
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_empty_body
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_empty_filtered
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_empty_title
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_filter_all
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_filter_failed
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_filter_needs_you
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_filter_succeeded
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_load_failed
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_load_more
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_none_match
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_recent
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_retry
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_review
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_see_all
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_title
import com.garfiec.librechat.feature.schedules.viewmodel.RunResultFilter
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunRow
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunsUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the run history asks of its owner. */
class ScheduleRunsActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onOpenConversation: (conversationId: String) -> Unit = {},
    val onReview: (ScheduleRunRow) -> Unit = {},
    val onResultFilterChange: (RunResultFilter) -> Unit = {},
)

/** Every run of the user's schedules, newest first (web Automations "Activity"). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleRunHistoryContent(
    uiState: ScheduleRunsUiState,
    actions: ScheduleRunsActions,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var shownFirstId by remember { mutableStateOf<String?>(null) }
    val firstId = uiState.rows.firstOrNull()?.id
    // A keyed list holds its first row in place when rows arrive above it; a reload that adds runs
    // at the head while the list is at (or a row from) the top scrolls up so they show.
    LaunchedEffect(firstId) {
        val previousFirst = uiState.rows.indexOfFirst { it.id == shownFirstId }
        val nearTop = listState.firstVisibleItemIndex in previousFirst - 1..previousFirst + 1
        if (previousFirst > 0 && nearTop) listState.scrollToItem(0)
        shownFirstId = firstId
    }
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, actions.onBack),
                    title = BarTitle(stringResource(Res.string.schedule_runs_title)),
                    actions = emptyList(),
                ),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (uiState.hasRuns) ResultFilterChips(uiState.resultFilter, actions.onResultFilterChange)
            AdaptivePullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = actions.onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    uiState.isLoading && uiState.rows.isEmpty() -> LoadingIndicator()
                    uiState.loadFailed && uiState.rows.isEmpty() -> CenteredNotice(
                        title = stringResource(Res.string.schedule_runs_load_failed),
                        body = null,
                        onRetry = actions.onRetry,
                    )
                    uiState.rows.isEmpty() && !uiState.hasMore && uiState.hasRuns -> CenteredNotice(
                        title = stringResource(Res.string.schedule_runs_none_match),
                        body = null,
                        onRetry = null,
                    )
                    uiState.rows.isEmpty() && !uiState.hasMore -> CenteredNotice(
                        title = stringResource(
                            if (uiState.filtered) Res.string.schedule_runs_empty_filtered else Res.string.schedule_runs_empty_title,
                        ),
                        body = if (uiState.filtered) null else stringResource(Res.string.schedule_runs_empty_body),
                        onRetry = null,
                    )
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        // Older pages may still hold matches, so Load more stays under the notice.
                        if (uiState.rows.isEmpty() && uiState.hasRuns) {
                            item(key = "none_match") {
                                Text(
                                    stringResource(Res.string.schedule_runs_none_match),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                )
                            }
                        }
                        items(uiState.rows, key = { it.id }) { row ->
                            ScheduleRunCard(row, onOpenConversation = actions.onOpenConversation, onReview = actions.onReview)
                        }
                        if (uiState.hasMore || uiState.isLoadingMore) {
                            item(key = "more") {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    if (uiState.isLoadingMore) {
                                        AdaptiveCircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                    } else {
                                        AdaptiveTextButton(onClick = actions.onLoadMore) {
                                            Text(stringResource(Res.string.schedule_runs_load_more))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultFilterChips(selected: RunResultFilter, onSelect: (RunResultFilter) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        RunResultFilter.entries.forEach { filter ->
            AdaptiveFilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(filter.label)) },
            )
        }
    }
}

private val RunResultFilter.label: StringResource
    get() = when (this) {
        RunResultFilter.ALL -> Res.string.schedule_runs_filter_all
        RunResultFilter.FAILED -> Res.string.schedule_runs_filter_failed
        RunResultFilter.SUCCEEDED -> Res.string.schedule_runs_filter_succeeded
        RunResultFilter.NEEDS_YOU -> Res.string.schedule_runs_filter_needs_you
    }

/**
 * The editor's last few runs of its schedule, with See all. Draws nothing while the server keeps no
 * history.
 */
@Composable
fun ScheduleRecentRuns(
    uiState: ScheduleRunsUiState,
    onOpenConversation: (conversationId: String) -> Unit,
    onReview: (ScheduleRunRow) -> Unit,
    onSeeAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!uiState.supported) return
    val shown = uiState.rows.take(RECENT_RUNS)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(Res.string.schedule_runs_recent),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            if (uiState.rows.size > RECENT_RUNS || uiState.hasMore) {
                AdaptiveTextButton(onClick = onSeeAll) { Text(stringResource(Res.string.schedule_runs_see_all)) }
            }
        }
        when {
            uiState.isLoading && shown.isEmpty() ->
                AdaptiveCircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            uiState.loadFailed && shown.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.schedule_runs_load_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
            }
            shown.isEmpty() -> Text(
                text = stringResource(Res.string.schedule_runs_empty_filtered),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> shown.forEach { row ->
                ScheduleRunCard(row, onOpenConversation = onOpenConversation, onReview = onReview, showsName = false)
            }
        }
    }
}

/** How many runs the editor lists before See all. */
const val RECENT_RUNS = 5

@Composable
internal fun ScheduleRunCard(
    row: ScheduleRunRow,
    onOpenConversation: (String) -> Unit,
    onReview: (ScheduleRunRow) -> Unit,
    showsName: Boolean = true,
) {
    val format = LocalDateTimeFormat.current
    val at = row.at?.asScheduleTimestamp(format)
    val duration = row.durationMs?.let { runDurationLabel(it) }
    val chat = row.conversationId
    AdaptiveCard(
        onClick = { chat?.let(onOpenConversation) },
        enabled = chat != null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showsName) {
                    Text(
                        text = row.scheduleName ?: stringResource(Res.string.schedule_runs_deleted_schedule),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text(
                    text = runStatusLabel(row.status),
                    style = MaterialTheme.typography.labelMedium,
                    color = runStatusColor(row.status),
                    modifier = if (showsName) Modifier else Modifier.weight(1f),
                )
            }
            val detail = when {
                at != null && duration != null -> stringResource(Res.string.schedule_run_at_duration, at, duration)
                else -> at ?: duration
            }
            detail?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (row.reviewable) {
                AdaptiveTextButton(onClick = { onReview(row) }) {
                    Text(stringResource(Res.string.schedule_runs_review))
                }
            }
        }
    }
}

@Composable
private fun CenteredNotice(title: String, body: String?, onRetry: (() -> Unit)?) {
    // Scrollable so a pull to refresh reaches the box from here too.
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        body?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        onRetry?.let {
            Spacer(Modifier.height(8.dp))
            AdaptiveTextButton(onClick = it) { Text(stringResource(Res.string.schedule_runs_retry)) }
        }
    }
}
