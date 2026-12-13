package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.model.handoff.HandoffTranscriptMessage
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.EndpointAvatar
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.handoff_action
import com.garfiec.librechat.feature.chat.resources.handoff_admitted
import com.garfiec.librechat.feature.chat.resources.handoff_agents_empty
import com.garfiec.librechat.feature.chat.resources.handoff_assistant
import com.garfiec.librechat.feature.chat.resources.handoff_back
import com.garfiec.librechat.feature.chat.resources.handoff_check
import com.garfiec.librechat.feature.chat.resources.handoff_checking
import com.garfiec.librechat.feature.chat.resources.handoff_close
import com.garfiec.librechat.feature.chat.resources.handoff_confirm
import com.garfiec.librechat.feature.chat.resources.handoff_confirming
import com.garfiec.librechat.feature.chat.resources.handoff_copied
import com.garfiec.librechat.feature.chat.resources.handoff_denied
import com.garfiec.librechat.feature.chat.resources.handoff_description
import com.garfiec.librechat.feature.chat.resources.handoff_input
import com.garfiec.librechat.feature.chat.resources.handoff_open_copy
import com.garfiec.librechat.feature.chat.resources.handoff_preparing
import com.garfiec.librechat.feature.chat.resources.handoff_receipt_denied
import com.garfiec.librechat.feature.chat.resources.handoff_review
import com.garfiec.librechat.feature.chat.resources.handoff_selection_unavailable
import com.garfiec.librechat.feature.chat.resources.handoff_settled
import com.garfiec.librechat.feature.chat.resources.handoff_start_fresh
import com.garfiec.librechat.feature.chat.resources.handoff_status_description
import com.garfiec.librechat.feature.chat.resources.handoff_target
import com.garfiec.librechat.feature.chat.resources.handoff_transcript
import com.garfiec.librechat.feature.chat.resources.handoff_transcript_mismatch
import com.garfiec.librechat.feature.chat.resources.handoff_unavailable
import com.garfiec.librechat.feature.chat.resources.handoff_unconfirmed
import com.garfiec.librechat.feature.chat.resources.handoff_user
import com.garfiec.librechat.feature.chat.viewmodel.HandoffDraftError
import com.garfiec.librechat.feature.chat.viewmodel.HandoffOutcome
import com.garfiec.librechat.feature.chat.viewmodel.HandoffReview
import com.garfiec.librechat.feature.chat.viewmodel.HandoffStatus
import com.garfiec.librechat.feature.chat.viewmodel.HandoffStatusText
import com.garfiec.librechat.feature.chat.viewmodel.MAX_HANDOFF_INPUT
import com.garfiec.librechat.feature.chat.viewmodel.SessionHandoffUiState
import org.jetbrains.compose.resources.stringResource

/** What the session handoff sheet can ask for. */
class SessionHandoffActions(
    val onSelectTarget: (String) -> Unit,
    val onInputChange: (String) -> Unit,
    val onReview: () -> Unit,
    val onBack: () -> Unit,
    val onConfirm: () -> Unit,
    val onCheckStatus: () -> Unit,
    val onStartFresh: () -> Unit,
    val onOpenCopy: (conversationId: String) -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * Session handoff (0.8.10-rc1): draft (agent and input), review (the transcript the server will
 * copy), then the confirmation's status. The sheet can't be dismissed while a request it can't
 * take back is out.
 */
@Composable
fun SessionHandoffSheetContent(
    state: SessionHandoffUiState,
    actions: SessionHandoffActions,
    modifier: Modifier = Modifier,
) {
    val status = state.status
    val busy = state.preparing || status?.confirming == true
    AdaptiveModalBottomSheet(
        onDismissRequest = { if (!busy) actions.onDismiss() },
        interceptDismiss = busy,
        dragHandle = { LowProfileDragHandle() },
        modifier = modifier.clearFocusOnTap(),
    ) {
        SessionHandoffBody(state, actions, Modifier.verticalScroll(rememberScrollState()))
    }
}

/** The sheet's body: the step the handoff is on. */
@Composable
internal fun SessionHandoffBody(state: SessionHandoffUiState, actions: SessionHandoffActions, modifier: Modifier = Modifier) {
    val status = state.status
    Column(
        modifier.padding(horizontal = 24.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(Res.string.handoff_action), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(if (status != null) Res.string.handoff_status_description else Res.string.handoff_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val review = state.review
        when {
            status != null -> StatusStep(status, actions)
            review != null -> ReviewStep(review, actions)
            !state.selectionAvailable -> Note(stringResource(Res.string.handoff_selection_unavailable))
            else -> DraftStep(state, actions)
        }
    }
}

// Each step's rows stack in the body's Column.
@Suppress("MultipleEmitters")
@Composable
private fun DraftStep(state: SessionHandoffUiState, actions: SessionHandoffActions) {
    Text(stringResource(Res.string.handoff_target), style = MaterialTheme.typography.titleSmall)
    if (state.targets.isEmpty()) {
        Note(stringResource(Res.string.handoff_agents_empty))
    } else {
        Column(Modifier.selectableGroup()) {
            state.targets.forEach { target ->
                val selected = target.id == state.targetId
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(AGENT_ROW_SHAPE)
                        .selectable(
                            selected = selected,
                            enabled = !state.preparing,
                            onClick = { actions.onSelectTarget(target.id) },
                            role = Role.RadioButton,
                        )
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AdaptiveRadioButton(selected = selected, onClick = null)
                    Spacer(Modifier.width(8.dp))
                    EndpointAvatar(
                        imageUrl = target.avatarUrl,
                        endpointName = EndpointConstants.AGENTS,
                        provider = null,
                        fallbackText = target.name,
                        size = 24.dp,
                        contentDescription = null,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(target.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    AdaptiveOutlinedTextField(
        value = state.input,
        onValueChange = { if (it.length <= MAX_HANDOFF_INPUT) actions.onInputChange(it) },
        label = { Text(stringResource(Res.string.handoff_input)) },
        enabled = !state.preparing,
        minLines = 3,
        modifier = Modifier.fillMaxWidth(),
    )
    if (state.preparing) Note(stringResource(Res.string.handoff_preparing), live = true)
    state.draftError?.let { error ->
        Note(
            stringResource(
                when (error) {
                    HandoffDraftError.DENIED -> Res.string.handoff_denied
                    HandoffDraftError.UNAVAILABLE -> Res.string.handoff_unavailable
                    HandoffDraftError.TRANSCRIPT_MISMATCH -> Res.string.handoff_transcript_mismatch
                },
            ),
            isError = true,
        )
    }
    AdaptiveButton(onClick = actions.onReview, enabled = state.canReview, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.handoff_review))
    }
}

@Suppress("MultipleEmitters")
@Composable
private fun ReviewStep(review: HandoffReview, actions: SessionHandoffActions) {
    LabeledLine(stringResource(Res.string.handoff_target), review.targetName)
    LabeledLine(stringResource(Res.string.handoff_input), review.input)
    Text(stringResource(Res.string.handoff_transcript), style = MaterialTheme.typography.titleSmall)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        review.transcript.forEach { TranscriptRow(it) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AdaptiveOutlinedButton(onClick = actions.onBack, modifier = Modifier.weight(1f)) {
            Text(stringResource(Res.string.handoff_back))
        }
        AdaptiveButton(onClick = actions.onConfirm, modifier = Modifier.weight(1f)) {
            Text(stringResource(Res.string.handoff_confirm), maxLines = 2)
        }
    }
}

@Composable
private fun TranscriptRow(message: HandoffTranscriptMessage) {
    val author = message.sender?.takeIf { it.isNotBlank() }
        ?: stringResource(if (message.isCreatedByUser) Res.string.handoff_user else Res.string.handoff_assistant)
    Column {
        Text(author, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        (listOf(message.text) + message.parts).filter { it.isNotEmpty() }.forEach { line ->
            Text(line, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Suppress("MultipleEmitters")
@Composable
private fun ColumnScope.StatusStep(status: HandoffStatus, actions: SessionHandoffActions) {
    Note(
        stringResource(
            when (status.text) {
                HandoffStatusText.CONFIRMING -> Res.string.handoff_confirming
                HandoffStatusText.CHECKING -> Res.string.handoff_checking
                HandoffStatusText.SETTLED -> Res.string.handoff_settled
                HandoffStatusText.RECEIPT_DENIED -> Res.string.handoff_receipt_denied
                HandoffStatusText.ADMITTED -> Res.string.handoff_admitted
                HandoffStatusText.COPIED -> Res.string.handoff_copied
                HandoffStatusText.REFUSED -> Res.string.handoff_denied
                HandoffStatusText.UNCONFIRMED -> Res.string.handoff_unconfirmed
            },
        ),
        live = true,
        onSurface = true,
    )
    val copy = status.conversationId
    if (copy != null && !status.confirming) {
        AdaptiveButton(onClick = { actions.onOpenCopy(copy) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.handoff_open_copy))
        }
    }
    val busy = status.confirming
    if (status.outcome == HandoffOutcome.REFUSED && !busy) {
        AdaptiveOutlinedButton(onClick = actions.onStartFresh, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.handoff_start_fresh))
        }
    }
    if (!busy && status.text != HandoffStatusText.SETTLED) {
        AdaptiveOutlinedButton(onClick = actions.onCheckStatus, enabled = !status.checking, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.handoff_check))
        }
    }
    AdaptiveTextButton(onClick = actions.onDismiss, enabled = !busy, modifier = Modifier.align(Alignment.End)) {
        Text(stringResource(Res.string.handoff_close))
    }
}

@Composable
private fun LabeledLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Note(text: String, isError: Boolean = false, live: Boolean = false, onSurface: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = when {
            isError -> MaterialTheme.colorScheme.error
            onSurface -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = if (live || isError) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
    )
}

private val AGENT_ROW_SHAPE = RoundedCornerShape(8.dp)
