package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventDeadLetter
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveConfirmation
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.schedules.components.eventTypeLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_dead
import com.garfiec.librechat.feature.schedules.resources.event_dead_attempts
import com.garfiec.librechat.feature.schedules.resources.event_dead_body
import com.garfiec.librechat.feature.schedules.resources.event_dead_code
import com.garfiec.librechat.feature.schedules.resources.event_dead_dismiss
import com.garfiec.librechat.feature.schedules.resources.event_dead_dismiss_body
import com.garfiec.librechat.feature.schedules.resources.event_dead_dismiss_title
import com.garfiec.librechat.feature.schedules.resources.event_dead_failed
import com.garfiec.librechat.feature.schedules.resources.event_dead_none
import com.garfiec.librechat.feature.schedules.resources.event_dead_repeat
import com.garfiec.librechat.feature.schedules.resources.event_dead_repeat_body
import com.garfiec.librechat.feature.schedules.resources.event_dead_repeat_title
import com.garfiec.librechat.feature.schedules.resources.event_dead_unknown
import com.garfiec.librechat.feature.schedules.resources.schedule_cancel
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_load_more
import com.garfiec.librechat.feature.schedules.viewmodel.EventDeadLettersUiState
import org.jetbrains.compose.resources.stringResource

class EventDeadLettersActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRepeat: (EventDeadLetter) -> Unit = {},
    val onDismiss: (EventDeadLetter) -> Unit = {},
)

/** Deliveries that failed every retry (web `Letters.tsx`). */
@Composable
fun EventDeadLettersContent(
    uiState: EventDeadLettersUiState,
    actions: EventDeadLettersActions,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, actions.onBack),
                    title = BarTitle(stringResource(Res.string.event_dead)),
                    actions = emptyList(),
                ),
            )
        },
        snackbarHost = { AdaptiveSnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !uiState.isLoaded -> LoadingIndicator()
                uiState.letters.isEmpty() && !uiState.loadFailed -> CenteredMessage(stringResource(Res.string.event_dead_none))
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (uiState.loadFailed) {
                        item(key = "failed") { SetupFailed(stringResource(Res.string.event_dead_failed), actions.onRetry) }
                    }
                    item(key = "body") { Note(stringResource(Res.string.event_dead_body)) }
                    items(uiState.letters, key = { it.id }) { DeadLetterCard(it, uiState, actions) }
                    if (uiState.hasMore) {
                        item(key = "more") {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                if (uiState.isLoading) {
                                    AdaptiveCircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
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

@Composable
private fun DeadLetterCard(letter: EventDeadLetter, uiState: EventDeadLettersUiState, actions: EventDeadLettersActions) {
    var asksRepeat by remember { mutableStateOf(false) }
    var asksDismiss by remember { mutableStateOf(false) }
    val isBusy = letter.id in uiState.busyIds
    AdaptiveCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                letter.event?.let { eventTypeLabel(it) } ?: stringResource(Res.string.event_dead_unknown),
                style = MaterialTheme.typography.titleSmall,
            )
            letter.agentId?.let { id -> uiState.agentNames[id]?.takeIf { it.isNotBlank() } }?.let { Note(it) }
            Note(stringResource(Res.string.event_dead_code, letter.code), color = MaterialTheme.colorScheme.error)
            Note(stringResource(Res.string.event_dead_attempts, letter.attempts))
            Note((letter.diedAt ?: letter.createdAt).asScheduleTimestamp(LocalDateTimeFormat.current))
            if (uiState.canManage) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (letter.requeueable) {
                        AdaptiveTextButton(onClick = { asksRepeat = true }, enabled = !isBusy) {
                            Text(stringResource(Res.string.event_dead_repeat))
                        }
                    }
                    if (letter.dismissable) {
                        AdaptiveTextButton(onClick = { asksDismiss = true }, enabled = !isBusy) {
                            Text(stringResource(Res.string.event_dead_dismiss))
                        }
                    }
                }
            }
        }
    }
    if (asksRepeat) {
        AskDialog(
            title = stringResource(Res.string.event_dead_repeat_title),
            body = stringResource(Res.string.event_dead_repeat_body),
            confirmLabel = stringResource(Res.string.event_dead_repeat),
            onConfirm = {
                asksRepeat = false
                actions.onRepeat(letter)
            },
            onDismiss = { asksRepeat = false },
        )
    }
    if (asksDismiss) {
        AdaptiveConfirmation(
            title = stringResource(Res.string.event_dead_dismiss_title),
            confirmLabel = stringResource(Res.string.event_dead_dismiss),
            cancelLabel = stringResource(Res.string.schedule_cancel),
            onConfirm = {
                asksDismiss = false
                actions.onDismiss(letter)
            },
            onDismiss = { asksDismiss = false },
            text = { Text(stringResource(Res.string.event_dead_dismiss_body)) },
        )
    }
}
