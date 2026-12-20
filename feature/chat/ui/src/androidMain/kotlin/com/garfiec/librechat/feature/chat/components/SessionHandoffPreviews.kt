package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.garfiec.librechat.core.model.handoff.HandoffTranscriptMessage
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.viewmodel.HandoffAgentOption
import com.garfiec.librechat.feature.chat.viewmodel.HandoffOutcome
import com.garfiec.librechat.feature.chat.viewmodel.HandoffReview
import com.garfiec.librechat.feature.chat.viewmodel.HandoffStatus
import com.garfiec.librechat.feature.chat.viewmodel.SessionHandoffUiState

// The session handoff sheet's three steps: the draft (agent and input), the review of what the
// server will copy, and the status once a confirmation went out.

private val TARGETS = listOf(
    HandoffAgentOption("agent_writer", "Release notes writer", null),
    HandoffAgentOption("agent_reviewer", "Code reviewer with a rather long name for its row", null),
)

@PreviewNarrowScreens
@Composable
private fun HandoffDraftPreview() = HandoffSurface(
    UiStyle.MATERIAL,
    SessionHandoffUiState(selectionAvailable = true, targets = TARGETS, targetId = "agent_writer", input = "Turn this into release notes."),
)

@PreviewNarrowScreens
@Composable
private fun HandoffReviewGlassPreview() = HandoffSurface(
    UiStyle.LIQUID_GLASS,
    SessionHandoffUiState(
        selectionAvailable = true,
        targets = TARGETS,
        review = HandoffReview(
            proposalId = "p1",
            targetId = "agent_writer",
            targetName = "Release notes writer",
            input = "Turn this into release notes.",
            transcript = listOf(
                HandoffTranscriptMessage("m1", isCreatedByUser = true, text = "What changed in 2.3?"),
                HandoffTranscriptMessage("m2", sender = "Assistant", text = "Three fixes and a new export option."),
            ),
        ),
    ),
)

@PreviewNarrowScreens
@Composable
private fun HandoffStatusPreview() = HandoffSurface(
    UiStyle.MATERIAL,
    SessionHandoffUiState(status = HandoffStatus(id = "p1", outcome = HandoffOutcome.ADMITTED, conversationId = "c2")),
)

@Composable
private fun HandoffSurface(style: UiStyle, state: SessionHandoffUiState) {
    LibreChatTheme(darkTheme = false, uiStyle = style) {
        SessionHandoffBody(
            state = state,
            actions = SessionHandoffActions({}, {}, {}, {}, {}, {}, {}, {}, {}),
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface),
        )
    }
}
