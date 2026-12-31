package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptivePullToRefreshBox
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSegmentedChoice
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.schedules.components.eventActivityColor
import com.garfiec.librechat.feature.schedules.components.eventActivityLabel
import com.garfiec.librechat.feature.schedules.components.eventActivityReason
import com.garfiec.librechat.feature.schedules.components.eventIcon
import com.garfiec.librechat.feature.schedules.components.eventReplyLabel
import com.garfiec.librechat.feature.schedules.components.eventTypeLabel
import com.garfiec.librechat.feature.schedules.components.runDurationLabel
import com.garfiec.librechat.feature.schedules.components.runStatusColor
import com.garfiec.librechat.feature.schedules.components.runStatusLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_activity_by
import com.garfiec.librechat.feature.schedules.resources.event_activity_empty_body
import com.garfiec.librechat.feature.schedules.resources.event_activity_looked_back
import com.garfiec.librechat.feature.schedules.resources.event_activity_partial
import com.garfiec.librechat.feature.schedules.resources.event_error_connection
import com.garfiec.librechat.feature.schedules.resources.event_outcome_skipped
import com.garfiec.librechat.feature.schedules.resources.event_runs_none
import com.garfiec.librechat.feature.schedules.resources.event_scope_everyone
import com.garfiec.librechat.feature.schedules.resources.event_scope_everyone_empty
import com.garfiec.librechat.feature.schedules.resources.event_scope_mine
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
import com.garfiec.librechat.feature.schedules.viewmodel.EventActivityRow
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
    /** The page of what an event is about. */
    val onOpenLink: (url: String) -> Unit = {},
    val onResultFilterChange: (RunResultFilter) -> Unit = {},
    val onScopeChange: (everyone: Boolean) -> Unit = {},
)

/** What the user's schedules and event automations did, newest first (web Automations "Activity"). */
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
            if (uiState.canSwitchScope) ScopeChoice(uiState.everyone, actions.onScopeChange)
            if (uiState.hasRuns) ResultFilterChips(uiState.resultFilter, actions.onResultFilterChange)
            AdaptivePullToRefreshBox(
                isRefreshing = uiState.isRefreshing,
                onRefresh = actions.onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    uiState.isLoading && uiState.rows.isEmpty() -> LoadingIndicator()
                    uiState.connectionGone && !uiState.hasRuns -> CenteredNotice(
                        title = stringResource(Res.string.event_error_connection),
                        body = null,
                        onRetry = null,
                    )
                    uiState.loadFailed && !uiState.hasRuns -> CenteredNotice(
                        title = stringResource(Res.string.schedule_runs_load_failed),
                        body = null,
                        onRetry = actions.onRetry,
                    )
                    uiState.rows.isEmpty() && !uiState.hasMore && !uiState.loadFailed && uiState.hasRuns -> CenteredNotice(
                        title = stringResource(Res.string.schedule_runs_none_match),
                        body = null,
                        onRetry = null,
                    )
                    uiState.rows.isEmpty() && !uiState.hasMore && !uiState.loadFailed -> NothingYet(uiState)
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (uiState.loadFailed) item(key = "failed") { PartlyLoaded(actions.onRetry) }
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
                            when (row) {
                                is ScheduleRunRow -> ScheduleRunCard(row, actions.onOpenConversation, actions.onReview)
                                is EventActivityRow -> EventActivityCard(
                                    row = row,
                                    onOpenConversation = actions.onOpenConversation.takeUnless { uiState.everyone },
                                    onOpenLink = actions.onOpenLink,
                                )
                            }
                        }
                        if (uiState.hasMore || uiState.isLoadingMore) {
                            item(key = "more") {
                                LoadMore(uiState, actions.onLoadMore)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopeChoice(everyone: Boolean, onChange: (Boolean) -> Unit) {
    AdaptiveSegmentedChoice(
        options = listOf(stringResource(Res.string.event_scope_mine), stringResource(Res.string.event_scope_everyone)),
        selectedIndex = if (everyone) 1 else 0,
        onSelect = { onChange(it == 1) },
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
    )
}

@Composable
private fun NothingYet(uiState: ScheduleRunsUiState) = CenteredNotice(
    title = stringResource(
        when {
            !uiState.filtered -> Res.string.schedule_runs_empty_title
            uiState.hasEvents -> Res.string.event_runs_none
            else -> Res.string.schedule_runs_empty_filtered
        },
    ),
    body = when {
        uiState.filtered -> null
        uiState.everyone -> stringResource(Res.string.event_scope_everyone_empty)
        uiState.hasEvents -> stringResource(Res.string.event_activity_empty_body)
        else -> stringResource(Res.string.schedule_runs_empty_body)
    },
    onRetry = null,
)

@Composable
private fun PartlyLoaded(onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(Res.string.event_activity_partial),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.schedule_runs_retry)) }
    }
}

/** With a filter on, also how far back it has looked: a page can hold no match while older ones do. */
@Composable
private fun LoadMore(uiState: ScheduleRunsUiState, onLoadMore: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        uiState.lookedBackTo?.let {
            Text(
                text = stringResource(
                    Res.string.event_activity_looked_back,
                    it.asScheduleTimestamp(LocalDateTimeFormat.current),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (uiState.moreFailed) {
            Text(
                text = stringResource(Res.string.schedule_runs_load_failed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        if (uiState.isLoadingMore) {
            AdaptiveCircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
        } else {
            AdaptiveTextButton(onClick = onLoadMore) { Text(stringResource(Res.string.schedule_runs_load_more)) }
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
        RunResultFilter.SKIPPED -> Res.string.event_outcome_skipped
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
    val shown = uiState.rows.filterIsInstance<ScheduleRunRow>().take(RECENT_RUNS)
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
            if (showsName) {
                ActivityTitle(
                    icon = Icons.Outlined.Schedule,
                    title = row.scheduleName ?: stringResource(Res.string.schedule_runs_deleted_schedule),
                )
            }
            Text(
                text = runStatusLabel(row.status),
                style = MaterialTheme.typography.labelMedium,
                color = runStatusColor(row.status),
            )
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
private fun EventActivityCard(row: EventActivityRow, onOpenConversation: ((String) -> Unit)?, onOpenLink: (String) -> Unit) {
    val event = row.event
    val chat = event.run?.chatId.takeIf { onOpenConversation != null }
    val url = event.url
    AdaptiveCard(
        onClick = { chat?.let { onOpenConversation?.invoke(it) } },
        enabled = chat != null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            ActivityTitle(eventIcon(event.type), eventTypeLabel(event.type))
            Text(
                text = eventActivityLabel(event),
                style = MaterialTheme.typography.labelMedium,
                color = eventActivityColor(row),
            )
            Spacer(Modifier.height(4.dp))
            ActivityDetail(eventActivityReason(event))
            ActivityDetail(event.run?.reply?.let { stringResource(eventReplyLabel(it)) })
            val about = listOfNotNull(
                event.label.takeIf { url == null },
                event.actor?.let { stringResource(Res.string.event_activity_by, it) },
                row.agentName,
            )
            ActivityDetail(about.joinToString(" · ").ifEmpty { null })
            FlowRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ActivityDetail(event.receivedAt.asScheduleTimestamp(LocalDateTimeFormat.current))
                if (url != null) {
                    AdaptiveTextButton(onClick = { onOpenLink(url) }) {
                        Text(event.label ?: url, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityTitle(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Spacer(Modifier.size(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            // A card with no chat to open isn't an unavailable one.
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ActivityDetail(text: String?) {
    if (text == null) return
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
