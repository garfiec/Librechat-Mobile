package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.events.EventAction
import com.garfiec.librechat.core.model.events.EventActors
import com.garfiec.librechat.core.model.events.EventCap
import com.garfiec.librechat.core.model.events.EventComparison
import com.garfiec.librechat.core.model.events.EventCondition
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventGroup
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.events.EventShape
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventSuspension
import com.garfiec.librechat.core.model.events.EventTestResult
import com.garfiec.librechat.core.model.schedule.RunGrantTools
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.core.model.schedule.ScheduleFrequency
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.schedules.viewmodel.AgentChoice
import com.garfiec.librechat.feature.schedules.viewmodel.EventAttention
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationRow
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationsUiState
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraft
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import com.garfiec.librechat.feature.schedules.viewmodel.EventTestState
import com.garfiec.librechat.feature.schedules.viewmodel.EventWorkspaces
import com.garfiec.librechat.feature.schedules.viewmodel.ProjectChoice
import com.garfiec.librechat.feature.schedules.viewmodel.SchedulesListUiState

@PreviewNarrowScreens
@Composable
private fun AutomationsMaterialPreview() = AutomationsHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun AutomationsGlassPreview() = AutomationsHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun EventAutomationMaterialPreview() = EventAutomationHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun EventAutomationGlassPreview() = EventAutomationHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun EventEditorMaterialPreview() = EventEditorHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun EventEditorGlassPreview() = EventEditorHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun EventConditionsMaterialPreview() = EventConditionsHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun EventConditionsGlassPreview() = EventConditionsHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun EventDeliveryMaterialPreview() = EventDeliveryHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun EventDeliveryGlassPreview() = EventDeliveryHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun NewAutomationPreview() = LibreChatTheme(darkTheme = true) {
    NewAutomationSheet(
        connections = listOf(github),
        schedule = NewScheduleChoice(limit = null),
        onSchedule = {},
        onEvent = {},
        onConnect = null,
        onDismiss = {},
    )
}

@PreviewNarrowScreens
@Composable
private fun EventTestPreview() = LibreChatTheme(darkTheme = true) {
    EventTestSheet(
        automation = review,
        test = EventTestState(review.events.first(), EventTestResult(reason = "condition", input = review.prompt)),
        onTest = {},
        onDismiss = {},
    )
}

private val github = EventConnection("c1", EventProviders.GITHUB, "acme")

private val review = EventSubscription(
    id = "e1",
    connection = "c1",
    agentId = "a1",
    events = listOf("github.pull_request_review.submitted", "github.check_suite.completed"),
    filters = mapOf(EventLimit.REPOSITORIES to listOf("acme/storefront", "acme/api"), EventLimit.BRANCHES to listOf("main")),
    group = EventGroup(by = "item"),
    after = listOf(EventAction("reply")),
    prompt = "Read the review, fix what it asks for, and answer each comment.",
    actors = EventActors.WRITE,
    cap = EventCap(perHour = 10),
    enabled = true,
)

private val paused = review.copy(
    id = "e2",
    events = listOf("github.issues.opened"),
    suspended = EventSuspension(reason = "failures", failures = 5),
)

private val events = EventAutomationsUiState(
    usable = true,
    canWrite = true,
    isLoaded = true,
    agentNames = mapOf("a1" to "Support helper", "a2" to "Notes writer"),
    rows = listOf(
        EventAutomationRow(review, github, "Support helper"),
        EventAutomationRow(paused, github, "Support helper", EventAttention.FAILURES),
    ),
)

/** A schedule and two event automations, one of which the server turned off. */
@Composable
private fun AutomationsHost(style: UiStyle) = LibreChatTheme(darkTheme = true, uiStyle = style) {
    SchedulesListScreenContent(
        uiState = SchedulesListUiState(
            schedules = listOf(
                Schedule(
                    id = "s1",
                    name = "Morning digest",
                    agentId = "a2",
                    cadence = ScheduleCadence.structured(ScheduleFrequency.DAILY, hour = 8, minute = 0),
                    timezone = "America/Chicago",
                ),
            ),
            isLoading = false,
        ),
        actions = SchedulesListActions(),
        snackbarHostState = SnackbarHostState(),
        events = events,
    )
}

/** Tool access not allowed yet, and a run that went without it. */
@Composable
private fun EventAutomationHost(style: UiStyle) = LibreChatTheme(darkTheme = true, uiStyle = style) {
    EventAutomationContent(
        automationId = "e1",
        uiState = events.copy(
            rows = listOf(EventAutomationRow(review, github, "Support helper", EventAttention.TOOLS_NOT_ALLOWED)),
            grant = ScheduleMcpConsentView(tools = RunGrantTools(offered = listOf("execute_code"))),
            runs = listOf(
                EventRun(
                    key = "k1",
                    status = ScheduleRunStatus.SUCCESS,
                    firedAt = "2026-12-30T20:28:40.249Z",
                    withheld = "consent_missing",
                    conversationId = "chat",
                ),
            ),
            webUrl = "https://chat.example.com",
        ),
        actions = EventAutomationActions(),
        onBack = {},
        onOpenConversation = {},
        onSeeAllActivity = {},
        onOpenWeb = {},
        snackbarHostState = SnackbarHostState(),
    )
}

/** An edited automation with settings the editor only keeps, and a save that was refused. */
private val editing = EventEditorUiState(
    isEditing = true,
    provider = EventProviders.GITHUB,
    draft = EventDraft.of(review).copy(
        prompt = "",
        conditions = listOf(
            EventCondition("review.state", EventComparison.IN, values = listOf("approved", "changes_requested")),
            EventCondition("title", EventComparison.CONTAINS),
        ),
    ),
    loadedDraft = EventDraft.of(review),
    stored = review,
    connections = listOf(
        github.copy(
            shape = EventShape(
                groups = listOf(EventGroup.ITEM, "event", "repository", "single"),
                conditions = true,
                codeWorkspaces = true,
                projectSelection = true,
                reply = true,
            ),
        ),
    ),
    projects = listOf(ProjectChoice("p1", "Customer care")),
    canUseProjects = true,
    workspaces = EventWorkspaces(isOffered = true),
    agents = listOf(AgentChoice("a1", "Support helper")),
    isLoading = false,
    refusedSaves = 1,
)

@Composable
private fun EventEditorHost(style: UiStyle) = LibreChatTheme(darkTheme = true, uiStyle = style) {
    EventEditorContent(editing, EventEditorActions(), SnackbarHostState())
}

@Composable
private fun EventConditionsHost(style: UiStyle) = LibreChatTheme(darkTheme = true, uiStyle = style) {
    EventConditionsPage(editing, EventEditorActions(), onBack = {})
}

@Composable
private fun EventDeliveryHost(style: UiStyle) = LibreChatTheme(darkTheme = true, uiStyle = style) {
    EventDeliveryPage(editing, EventEditorActions(), onBack = {})
}
