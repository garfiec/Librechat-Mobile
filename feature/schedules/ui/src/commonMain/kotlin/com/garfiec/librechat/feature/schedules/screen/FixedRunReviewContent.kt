package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.chat.components.PausePanelAutoAdvance
import com.garfiec.librechat.feature.chat.components.ToolApprovalPanel
import com.garfiec.librechat.feature.chat.util.ToolDecisionDraft
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.fixed_run_approval_unavailable
import com.garfiec.librechat.feature.schedules.resources.fixed_run_check
import com.garfiec.librechat.feature.schedules.resources.fixed_run_description
import com.garfiec.librechat.feature.schedules.resources.fixed_run_error
import com.garfiec.librechat.feature.schedules.resources.fixed_run_following
import com.garfiec.librechat.feature.schedules.resources.fixed_run_live_finished
import com.garfiec.librechat.feature.schedules.resources.fixed_run_live_following
import com.garfiec.librechat.feature.schedules.resources.fixed_run_live_interrupted
import com.garfiec.librechat.feature.schedules.resources.fixed_run_live_reconcile
import com.garfiec.librechat.feature.schedules.resources.fixed_run_live_reconnect
import com.garfiec.librechat.feature.schedules.resources.fixed_run_loading
import com.garfiec.librechat.feature.schedules.resources.fixed_run_open_chat
import com.garfiec.librechat.feature.schedules.resources.fixed_run_posts_into
import com.garfiec.librechat.feature.schedules.resources.fixed_run_question
import com.garfiec.librechat.feature.schedules.resources.fixed_run_retry
import com.garfiec.librechat.feature.schedules.resources.fixed_run_review_title
import com.garfiec.librechat.feature.schedules.resources.fixed_run_running
import com.garfiec.librechat.feature.schedules.resources.fixed_run_scheduled
import com.garfiec.librechat.feature.schedules.resources.fixed_run_stop
import com.garfiec.librechat.feature.schedules.resources.fixed_run_stop_done
import com.garfiec.librechat.feature.schedules.resources.fixed_run_stop_error
import com.garfiec.librechat.feature.schedules.resources.fixed_run_submitting
import com.garfiec.librechat.feature.schedules.resources.fixed_run_unavailable
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunLive
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunLiveEnd
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunReviewPhase
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunReviewUiState
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunStop
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the fixed-chat run review asks of its owner; `FixedRunReviewScreen` binds each to its ViewModel. */
class FixedRunReviewActions(
    val onBack: () -> Unit = {},
    /** Retry after a failed read, and "Check this run". */
    val onCheck: () -> Unit = {},
    val onOpenChat: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onDraftChange: (String, ToolDecisionDraft) -> Unit = { _, _ -> },
    val onPickDecision: (String, ToolDecisionDraft, PausePanelAutoAdvance) -> Unit = { _, _, _ -> },
    val onSelectCall: (String) -> Unit = {},
    val onCollapsedChange: (Boolean) -> Unit = {},
    val onCancelAutoAdvance: () -> Unit = {},
    val onSubmit: (List<ToolApprovalResolution>) -> Unit = {},
)

/**
 * One run of a schedule that appends to an existing chat, paused on its owner (web `FixedRunReview`).
 * Its pause is private to the run, so the chat can't decide it: this screen does, and can stop it.
 */
@Composable
fun FixedRunReviewContent(
    uiState: FixedRunReviewUiState,
    actions: FixedRunReviewActions,
    modifier: Modifier = Modifier,
) {
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, actions.onBack),
                    title = BarTitle(uiState.scheduleName ?: stringResource(Res.string.fixed_run_review_title)),
                    actions = emptyList(),
                ),
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            ReviewBody(uiState, actions, panelMaxHeight = maxHeight)
        }
    }
}

/**
 * The panel weights its call body and decisions inside its own height, so in this scrolling column
 * it needs a finite [panelMaxHeight]: unbounded, the weighted parts measure at zero.
 */
@Composable
private fun ReviewBody(uiState: FixedRunReviewUiState, actions: FixedRunReviewActions, panelMaxHeight: Dp) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        uiState.chatTitle?.let { title -> Note(Res.string.fixed_run_posts_into, title) }
        Note(Res.string.fixed_run_description)
        uiState.scheduledFor?.let { at ->
            Note(Res.string.fixed_run_scheduled, at.asScheduleTimestamp(LocalDateTimeFormat.current))
        }
        ReviewStatus(uiState, onRetry = actions.onCheck)
        if (uiState.showsApproval) {
            val action = uiState.pendingAction
            if (action?.payload?.actionRequests.isNullOrEmpty()) {
                Note(Res.string.fixed_run_approval_unavailable, error = true)
            } else if (action != null) {
                ToolApprovalPanel(
                    modifier = Modifier.heightIn(max = panelMaxHeight),
                    pendingAction = action,
                    isResolving = uiState.isSubmitting,
                    drafts = uiState.drafts,
                    activeCallId = uiState.activeCallId,
                    collapsed = uiState.collapsed,
                    onDraftChange = actions.onDraftChange,
                    onPickDecision = actions.onPickDecision,
                    onSelectCall = actions.onSelectCall,
                    onCollapsedChange = actions.onCollapsedChange,
                    onCancelAutoAdvance = actions.onCancelAutoAdvance,
                    onSubmit = actions.onSubmit,
                )
            }
        }
        if (uiState.showsQuestion) Note(Res.string.fixed_run_question)
        Controls(uiState, actions)
    }
}

@Composable
private fun ReviewStatus(uiState: FixedRunReviewUiState, onRetry: () -> Unit) {
    if (uiState.stop == FixedRunStop.Stopped) {
        Note(Res.string.fixed_run_stop_done)
        return
    }
    val live = uiState.live
    if (live != null) {
        LiveRun(live, onReconnect = onRetry)
    } else if (uiState.running) {
        Note(Res.string.fixed_run_running)
    }
    when (uiState.phase) {
        FixedRunReviewPhase.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
            AdaptiveCircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(8.dp))
            Note(Res.string.fixed_run_loading)
        }
        FixedRunReviewPhase.Failed -> Column {
            Note(Res.string.fixed_run_error, error = true)
            AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.fixed_run_retry)) }
        }
        // A run still generating has nothing to decide; saying the review is gone would alarm.
        FixedRunReviewPhase.Unavailable -> if (!uiState.running) Note(Res.string.fixed_run_unavailable, error = true)
        FixedRunReviewPhase.Submitted -> Note(Res.string.fixed_run_following)
        FixedRunReviewPhase.Ready -> if (uiState.isSubmitting) Note(Res.string.fixed_run_submitting)
    }
    if (uiState.stop == FixedRunStop.Failed) Note(Res.string.fixed_run_stop_error, error = true)
}

/** The generating run's reply as it streams, with how the follow ended (web `LiveRun`). */
@Composable
private fun LiveRun(live: FixedRunLive, onReconnect: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(
                when (live.end) {
                    null -> Res.string.fixed_run_live_following
                    FixedRunLiveEnd.Complete -> Res.string.fixed_run_live_finished
                    FixedRunLiveEnd.Reconcile -> Res.string.fixed_run_live_reconcile
                    FixedRunLiveEnd.Interrupted -> Res.string.fixed_run_live_interrupted
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (live.output.isNotEmpty()) {
            Text(text = live.output, style = MaterialTheme.typography.bodyMedium)
        }
        if (live.end == FixedRunLiveEnd.Interrupted || live.end == FixedRunLiveEnd.Reconcile) {
            AdaptiveOutlinedButton(onClick = onReconnect) { Text(stringResource(Res.string.fixed_run_live_reconnect)) }
        }
    }
}

@Composable
private fun Controls(uiState: FixedRunReviewUiState, actions: FixedRunReviewActions) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (uiState.stop == FixedRunStop.Available || uiState.stop == FixedRunStop.Stopping) {
            AdaptiveOutlinedButton(
                onClick = actions.onStop,
                enabled = uiState.stop == FixedRunStop.Available && !uiState.isSubmitting,
                loading = uiState.stop == FixedRunStop.Stopping,
            ) { Text(stringResource(Res.string.fixed_run_stop)) }
        }
        if (uiState.offersCheck) {
            AdaptiveOutlinedButton(onClick = actions.onCheck) { Text(stringResource(Res.string.fixed_run_check)) }
        }
        AdaptiveTextButton(onClick = actions.onOpenChat) { Text(stringResource(Res.string.fixed_run_open_chat)) }
    }
}

@Composable
private fun Note(text: StringResource, vararg args: Any, error: Boolean = false) {
    Text(
        text = stringResource(text, *args),
        style = MaterialTheme.typography.bodyMedium,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
