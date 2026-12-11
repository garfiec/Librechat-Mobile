package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.model.PendingActionPayload
import com.garfiec.librechat.core.model.PendingActionTypes
import com.garfiec.librechat.core.model.ToolApprovalRequest
import com.garfiec.librechat.core.model.ToolReviewConfig
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunReviewPhase
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunReviewUiState
import com.garfiec.librechat.feature.schedules.viewmodel.FixedRunStop

private val previewPause = PendingAction(
    actionId = "a1",
    conversationId = "c1",
    payload = PendingActionPayload(
        type = PendingActionTypes.TOOL_APPROVAL,
        actionRequests = listOf(
            ToolApprovalRequest(
                name = "send_email",
                toolCallId = "call_1",
                description = ToolApprovalRequest.SCHEDULE_OWNER_APPROVAL,
            ),
        ),
        reviewConfigs = listOf(
            ToolReviewConfig(actionName = "send_email", toolCallId = "call_1", allowedDecisions = listOf("approve", "reject")),
        ),
    ),
)

@PreviewNarrowScreens
@Composable
private fun FixedRunReviewMaterialPreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.MATERIAL) {
    FixedRunReviewContent(
        uiState = FixedRunReviewUiState(
            phase = FixedRunReviewPhase.Ready,
            scheduledFor = "2026-12-10T09:00:00.000Z",
            pendingAction = previewPause,
            stop = FixedRunStop.Available,
        ),
        actions = FixedRunReviewActions(),
    )
}

@PreviewNarrowScreens
@Composable
private fun FixedRunReviewGlassPreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.LIQUID_GLASS) {
    FixedRunReviewContent(
        uiState = FixedRunReviewUiState(
            phase = FixedRunReviewPhase.Ready,
            scheduledFor = "2026-12-10T09:00:00.000Z",
            pendingAction = previewPause,
            stop = FixedRunStop.Available,
        ),
        actions = FixedRunReviewActions(),
    )
}

@PreviewNarrowScreens
@Composable
private fun FixedRunReviewUnavailablePreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.MATERIAL) {
    FixedRunReviewContent(
        uiState = FixedRunReviewUiState(phase = FixedRunReviewPhase.Unavailable),
        actions = FixedRunReviewActions(),
    )
}
