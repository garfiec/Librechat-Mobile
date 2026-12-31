package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventActivity
import com.garfiec.librechat.core.model.events.EventOutcome
import com.garfiec.librechat.core.model.events.EventReply
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.schedules.viewmodel.EventActivityRow
import com.garfiec.librechat.feature.schedules.viewmodel.RunResultFilter
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunRow
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleRunsUiState

private val previewEvent = EventActivityRow(
    event = EventActivity(
        id = "e1", type = "github.pull_request_review.submitted", receivedAt = "2026-12-10T10:00:00.000Z",
        label = "acme/storefront#418", url = "https://github.com/acme/storefront/pull/418", actor = "mona",
        outcome = EventOutcome.QUEUED,
        run = EventRun(
            status = ScheduleRunStatus.SUCCESS,
            conversationId = "c5",
            reply = EventReply("failed", "reply_forbidden"),
        ),
    ),
    agentName = "Support helper",
)

private val previewRows = listOf(
    ScheduleRunRow(
        id = "r4", scheduleId = "s2", scheduleName = "Inbox triage", status = ScheduleRunStatus.REQUIRES_ACTION,
        at = "2026-12-10T09:00:02.000Z", durationMs = null, conversationId = "c4", reviewable = true,
    ),
    ScheduleRunRow(
        id = "r3", scheduleId = "s1", scheduleName = "Morning news digest", status = ScheduleRunStatus.SUCCESS,
        at = "2026-12-10T07:00:01.000Z", durationMs = 48_000, conversationId = "c3", reviewable = false,
    ),
    ScheduleRunRow(
        id = "r2", scheduleId = "s1", scheduleName = "Morning news digest", status = ScheduleRunStatus.ERROR,
        at = "2026-12-09T07:00:01.000Z", durationMs = 125_000, conversationId = "c2", reviewable = false,
    ),
    ScheduleRunRow(
        id = "r1", scheduleId = "s9", scheduleName = null, status = ScheduleRunStatus.SKIPPED_OVERLAP,
        at = "2026-12-08T07:00:00.000Z", durationMs = null, conversationId = null, reviewable = false,
    ),
)

@PreviewNarrowScreens
@Composable
private fun RunHistoryMaterialPreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.MATERIAL) {
    ScheduleRunHistoryContent(
        uiState = ScheduleRunsUiState(rows = listOf(previewEvent) + previewRows, supported = true, hasMore = true, hasRuns = true),
        actions = ScheduleRunsActions(),
    )
}

@PreviewNarrowScreens
@Composable
private fun RunHistoryGlassPreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.LIQUID_GLASS) {
    ScheduleRunHistoryContent(
        uiState = ScheduleRunsUiState(
            rows = previewRows.filter { RunResultFilter.FAILED.matches(it) },
            supported = true,
            hasRuns = true,
            resultFilter = RunResultFilter.FAILED,
        ),
        actions = ScheduleRunsActions(),
    )
}

@PreviewNarrowScreens
@Composable
private fun RunHistoryEmptyPreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.MATERIAL) {
    ScheduleRunHistoryContent(uiState = ScheduleRunsUiState(supported = true), actions = ScheduleRunsActions())
}

@PreviewNarrowScreens
@Composable
private fun RecentRunsPreview() = LibreChatTheme(darkTheme = true, uiStyle = UiStyle.MATERIAL) {
    Box(Modifier.padding(16.dp)) {
        ScheduleRecentRuns(
            uiState = ScheduleRunsUiState(rows = previewRows.drop(1), supported = true, hasMore = true, filtered = true),
            onOpenConversation = {},
            onReview = {},
            onSeeAll = {},
        )
    }
}
