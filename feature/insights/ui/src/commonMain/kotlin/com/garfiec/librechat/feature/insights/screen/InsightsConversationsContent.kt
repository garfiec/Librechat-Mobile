package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.plus
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.common.datetime.listLabel
import com.garfiec.librechat.core.common.datetime.parseIsoInstantOrNull
import com.garfiec.librechat.core.model.insights.InsightsConversation
import com.garfiec.librechat.core.model.insights.InsightsConversations
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.LocalRelativeTimeReference
import com.garfiec.librechat.core.ui.datetime.resolve
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_clear_search
import com.garfiec.librechat.feature.insights.resources.insights_conversations
import com.garfiec.librechat.feature.insights.resources.insights_conversations_failed
import com.garfiec.librechat.feature.insights.resources.insights_empty
import com.garfiec.librechat.feature.insights.resources.insights_message_count
import com.garfiec.librechat.feature.insights.resources.insights_no_matches
import com.garfiec.librechat.feature.insights.resources.insights_no_message
import com.garfiec.librechat.feature.insights.resources.insights_search_hint
import com.garfiec.librechat.feature.insights.resources.insights_search_people
import com.garfiec.librechat.feature.insights.resources.insights_unknown_user
import com.garfiec.librechat.feature.insights.resources.insights_untitled
import com.garfiec.librechat.feature.insights.viewmodel.InsightsConversationsUiState
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

class InsightsConversationsActions(
    val onBack: () -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onSearchChange: (String) -> Unit = {},
)

/** A conversation as its row draws it; what the server doesn't know is null. */
@Immutable
data class InsightsConversationRow(
    val key: String,
    val title: String?,
    val firstMessage: String?,
    val person: String?,
    /** The agent, or else the model or endpoint, that answered. */
    val source: String?,
    val messages: String,
    val date: Instant?,
)

fun insightsConversationRow(conversation: InsightsConversation, format: ResolvedDateTimeFormat) = with(conversation) {
    InsightsConversationRow(
        // The server lists a conversation once for each person in it.
        key = "$conversationId:$userId",
        title = title.trim().ifEmpty { null },
        firstMessage = firstMessage.trim().ifEmpty { null },
        person = name.trim().ifEmpty { null },
        source = agentName.ifBlank { model }.ifBlank { endpoint }.ifBlank { null },
        messages = formatCount(messages, format.localeTag),
        date = parseIsoInstantOrNull(date),
    )
}

/** The period's conversations, newest first. The rows don't open: nobody may read another person's chat. */
@Composable
fun InsightsConversationsContent(
    uiState: InsightsConversationsUiState,
    rows: List<InsightsConversationRow>,
    actions: InsightsConversationsActions,
    modifier: Modifier = Modifier,
) {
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
        title = stringResource(Res.string.insights_conversations),
        subtitle = coverage(uiState.filter, uiState.focus, uiState.agents),
        isRefreshing = uiState.isRefreshing,
        onBack = actions.onBack,
        onRefresh = actions.onRefresh,
        modifier = modifier,
    ) { barPadding ->
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = barPadding + PagePadding) {
            if (uiState.noAccess) {
                item(key = "no_access") { NoAccessNotice() }
            } else {
                item(key = "search") { SearchField(uiState, actions.onSearchChange) }
                conversationItems(uiState, rows, actions)
            }
        }
    }
}

private fun LazyListScope.conversationItems(
    uiState: InsightsConversationsUiState,
    rows: List<InsightsConversationRow>,
    actions: InsightsConversationsActions,
) {
    if (rows.isEmpty()) {
        item(key = "notice") {
            when {
                uiState.loadFailed -> FailedNotice(stringResource(Res.string.insights_conversations_failed), actions.onRetry)
                uiState.isLoading -> PageSpinner()
                else -> PageNotice(
                    title = stringResource(if (uiState.asked.isEmpty()) Res.string.insights_empty else Res.string.insights_no_matches),
                    detail = null,
                )
            }
        }
        return
    }
    if (uiState.loadFailed) {
        item(key = "failed") { ErrorBanner(stringResource(Res.string.insights_conversations_failed), onRetry = actions.onRetry) }
    }
    val shade = Modifier.alpha(if (uiState.isStale) STALE_ALPHA else 1f)
    items(rows, key = { it.key }) { row ->
        ConversationRow(row, shade)
        AdaptiveDivider()
    }
    if (uiState.isLoadingMore) item(key = "loading_more") { PageSpinner() }
    if (uiState.loadMoreFailed) {
        item(key = "more_failed") { ErrorBanner(stringResource(Res.string.insights_conversations_failed), onRetry = actions.onLoadMore) }
    }
}

@Composable
private fun SearchField(uiState: InsightsConversationsUiState, onChange: (String) -> Unit) {
    AdaptiveOutlinedTextField(
        value = uiState.search,
        onValueChange = onChange,
        placeholder = { Text(stringResource(Res.string.insights_search_people)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = if (uiState.search.isEmpty()) {
            null
        } else {
            {
                AdaptiveIconButton(onClick = { onChange("") }) {
                    Icon(Icons.Default.Clear, contentDescription = stringResource(Res.string.insights_clear_search))
                }
            }
        },
        supportingText = if (uiState.isTooShort) {
            { Text(stringResource(Res.string.insights_search_hint, InsightsConversations.SEARCH_MIN_LENGTH.toString())) }
        } else {
            null
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    )
}

@Composable
private fun ConversationRow(row: InsightsConversationRow, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {},
    ) {
        Text(
            row.title ?: stringResource(Res.string.insights_untitled),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            row.firstMessage ?: stringResource(Res.string.insights_no_message),
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val time = row.date?.listLabel(LocalDateTimeFormat.current, LocalRelativeTimeReference.current)?.resolve()
        Text(
            listOfNotNull(
                row.person ?: stringResource(Res.string.insights_unknown_user),
                row.source,
                stringResource(Res.string.insights_message_count, row.messages),
                time,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = muted,
        )
    }
}

private const val LOAD_AHEAD = 5
