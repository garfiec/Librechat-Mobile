package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.core.model.schedule.ScheduleDisabledReason
import com.garfiec.librechat.core.model.schedule.ScheduleFrequency
import com.garfiec.librechat.core.model.schedule.ScheduleLastRun
import com.garfiec.librechat.core.model.schedule.ScheduleMcpOutcome
import com.garfiec.librechat.core.model.schedule.ScheduleMcpStatus
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInNeed
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInUiState

@PreviewNarrowScreens
@Composable
private fun ScheduleCardMaterialPreview() = PreviewSurface(UiStyle.MATERIAL) { ScheduleCardHost() }

@PreviewNarrowScreens
@Composable
private fun ScheduleCardGlassPreview() = PreviewSurface(UiStyle.LIQUID_GLASS) { ScheduleCardHost() }

@PreviewNarrowScreens
@Composable
private fun ScheduleCardFailedRunPreview() = PreviewSurface(UiStyle.MATERIAL) { FailedRunCardHost() }

@PreviewNarrowScreens
@Composable
private fun ScheduleSignInMaterialPreview() = PreviewSurface(UiStyle.MATERIAL) { SignInHost() }

@PreviewNarrowScreens
@Composable
private fun ScheduleSignInGlassPreview() = PreviewSurface(UiStyle.LIQUID_GLASS) { SignInHost() }

@Composable
private fun PreviewSurface(style: UiStyle, content: @Composable () -> Unit) {
    LibreChatTheme(darkTheme = true, uiStyle = style, content = content)
}

/** A schedule the user can manage, so Run now and Delete show. */
@Composable
private fun ScheduleCardHost() {
    Box(Modifier.padding(16.dp)) {
        ScheduleCard(
            schedule = Schedule(
                id = "s1",
                name = "Morning news digest",
                cadence = ScheduleCadence.structured(ScheduleFrequency.DAILY, hour = 8, minute = 0),
                timezone = "Europe/Paris",
                nextRunAt = "2026-10-19T06:00:00.000Z",
            ),
            canManage = true,
            isBusy = false,
            onClick = {},
            onToggle = {},
            onRunNow = {},
            onDelete = {},
            onOpenConversation = {},
        )
    }
}

/** The prompt for the sign-in, then a paused schedule before and after it. */
@Composable
private fun SignInHost() {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScheduleSignInBanner(busy = false, onSignIn = {})
        listOf(ScheduleSignInNeed.MISSING, ScheduleSignInNeed.ACTIVE).forEach { need ->
            ScheduleCard(
                schedule = Schedule(
                    id = need.name,
                    name = "Weekly report",
                    cadence = ScheduleCadence.structured(ScheduleFrequency.DAILY, hour = 8, minute = 0),
                    timezone = "Europe/Paris",
                    enabled = false,
                    disabledReason = ScheduleDisabledReason.SIGN_IN_REQUIRED,
                ),
                canManage = true,
                isBusy = false,
                onClick = {},
                onToggle = {},
                onRunNow = {},
                onDelete = {},
                onOpenConversation = {},
                signIn = ScheduleSignInUiState(need = need),
            )
        }
    }
}

/** A failed last run that opens its chat, and a run that went without a server the agent can reconnect. */
@Composable
private fun FailedRunCardHost() {
    Box(Modifier.padding(16.dp)) {
        ScheduleCard(
            schedule = Schedule(
                id = "s2",
                name = "Daily PR digest",
                agentId = "agent-1",
                cadence = ScheduleCadence.structured(ScheduleFrequency.DAILY, hour = 9, minute = 0),
                timezone = "America/Chicago",
                lastRun = ScheduleLastRun(
                    conversationId = "c1",
                    status = ScheduleRunStatus.ERROR,
                    firedAt = "2026-12-09T15:00:00.000Z",
                    mcp = listOf(ScheduleMcpOutcome(server = "github", status = ScheduleMcpStatus.REAUTH_REQUIRED, skipped = true)),
                ),
            ),
            canManage = true,
            isBusy = false,
            onClick = {},
            onToggle = {},
            onRunNow = {},
            onDelete = {},
            onOpenConversation = {},
        )
    }
}
