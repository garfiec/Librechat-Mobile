package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCheckbox
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownField
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.DiscardChangesDialog
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.grant.RunGrantActions
import com.garfiec.librechat.core.ui.grant.asConsentDeadline
import com.garfiec.librechat.core.ui.grant.grantToolLabel
import com.garfiec.librechat.feature.schedules.components.eventActorsLabel
import com.garfiec.librechat.feature.schedules.components.eventEditorErrorLabel
import com.garfiec.librechat.feature.schedules.components.eventProblemLabel
import com.garfiec.librechat.feature.schedules.components.eventProviderName
import com.garfiec.librechat.feature.schedules.components.eventTitle
import com.garfiec.librechat.feature.schedules.components.eventTypeLabel
import com.garfiec.librechat.feature.schedules.components.offeredEvents
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_access_asks_again
import com.garfiec.librechat.feature.schedules.resources.event_access_kept
import com.garfiec.librechat.feature.schedules.resources.event_access_kept_all
import com.garfiec.librechat.feature.schedules.resources.event_access_unknown
import com.garfiec.librechat.feature.schedules.resources.event_agent_choose
import com.garfiec.librechat.feature.schedules.resources.event_agent_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_checks_note
import com.garfiec.librechat.feature.schedules.resources.event_connection_choose
import com.garfiec.librechat.feature.schedules.resources.event_connection_suspended
import com.garfiec.librechat.feature.schedules.resources.event_editor_bots
import com.garfiec.librechat.feature.schedules.resources.event_editor_edit
import com.garfiec.librechat.feature.schedules.resources.event_editor_events
import com.garfiec.librechat.feature.schedules.resources.event_editor_kept
import com.garfiec.librechat.feature.schedules.resources.event_editor_new
import com.garfiec.librechat.feature.schedules.resources.event_editor_prompt_note
import com.garfiec.librechat.feature.schedules.resources.event_error_connection
import com.garfiec.librechat.feature.schedules.resources.event_field_cap
import com.garfiec.librechat.feature.schedules.resources.event_field_chats
import com.garfiec.librechat.feature.schedules.resources.event_field_conditions
import com.garfiec.librechat.feature.schedules.resources.event_field_connection
import com.garfiec.librechat.feature.schedules.resources.event_field_instructions
import com.garfiec.librechat.feature.schedules.resources.event_field_reply
import com.garfiec.librechat.feature.schedules.resources.event_field_window
import com.garfiec.librechat.feature.schedules.resources.event_gone
import com.garfiec.librechat.feature.schedules.resources.event_kept_watch
import com.garfiec.librechat.feature.schedules.resources.event_kept_workspaces
import com.garfiec.librechat.feature.schedules.resources.event_limits_none
import com.garfiec.librechat.feature.schedules.resources.event_new_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_tools_skip
import com.garfiec.librechat.feature.schedules.resources.schedule_agent
import com.garfiec.librechat.feature.schedules.resources.schedule_project
import com.garfiec.librechat.feature.schedules.resources.schedule_save
import com.garfiec.librechat.feature.schedules.viewmodel.EventAccessOnSave
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraft
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftPart
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftProblem
import com.garfiec.librechat.feature.schedules.viewmodel.EventEditorUiState
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

/** What the event automation editor asks of its owner. */
class EventEditorActions(
    val onBack: () -> Unit = {},
    val onChange: ((EventDraft) -> EventDraft) -> Unit = {},
    /** [title] names the automation in the tool access sheet that may follow. */
    val onSave: (title: String) -> Unit = {},
    val onRetry: () -> Unit = {},
    val onResolveMerge: (theirs: Set<EventDraftPart>) -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onDismissDiscard: () -> Unit = {},
    val grant: RunGrantActions = RunGrantActions(),
)

/** Creates or edits an event automation; its conditions are a page of their own. */
@Composable
fun EventEditorContent(
    uiState: EventEditorUiState,
    actions: EventEditorActions,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    var showsConditions by rememberSaveable { mutableStateOf(false) }
    val formScroll = rememberScrollState()
    val closeConditions = {
        actions.onChange(EventDraft::withAllTypedAdded)
        showsConditions = false
    }
    if (showsConditions && uiState.canEdit) {
        PlatformBackHandler(enabled = true, onBack = closeConditions)
        EventConditionsPage(uiState, actions, onBack = closeConditions, modifier = modifier)
    } else {
        // Only while dirty or saving, so a clean form keeps the predictive-back preview.
        PlatformBackHandler(enabled = uiState.hasUnsavedChanges || uiState.isSaving, onBack = actions.onBack)
        AdaptiveScaffold(
            // The form ends where the keyboard begins, so a focused field low on it scrolls into view.
            modifier = modifier.imePadding(),
            topBar = {
                AdaptiveTopBar(
                    spec = AdaptiveTopBarSpec(
                        navigation = BarNavigation(BarIcons.Back, null, actions.onBack),
                        title = BarTitle(
                            stringResource(if (uiState.isEditing) Res.string.event_editor_edit else Res.string.event_editor_new),
                        ),
                    ),
                )
            },
            snackbarHost = { AdaptiveSnackbarHost(snackbarHostState) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when {
                    uiState.isLoading -> LoadingIndicator()
                    uiState.loadFailed -> LoadFailed(actions.onRetry, Modifier.align(Alignment.Center).padding(32.dp))
                    uiState.isGone -> CenteredMessage(stringResource(Res.string.event_gone))
                    uiState.connectionMissing -> CenteredMessage(
                        stringResource(if (uiState.isEditing) Res.string.event_error_connection else Res.string.event_new_unavailable),
                    )
                    else -> Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(formScroll).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) { Form(uiState, actions, onOpenConditions = { showsConditions = true }) }
                }
            }
        }
    }
    if (uiState.showDiscardConfirm) DiscardChangesDialog(onDiscard = actions.onDiscard, onDismiss = actions.onDismissDiscard)
    uiState.merge?.let { EventMergeDialog(it, uiState.provider, actions.onResolveMerge) }
    uiState.consent?.let { EventGrantSheet(it, actions.grant, skip = stringResource(Res.string.event_tools_skip)) }
}

@Composable
private fun ColumnScope.Form(uiState: EventEditorUiState, actions: EventEditorActions, onOpenConditions: () -> Unit) {
    val draft = uiState.draft
    ConnectionField(uiState, actions)
    if (uiState.provider != EventProviders.WEBHOOK) EventsField(uiState, actions)
    ConditionsRow(uiState, onOpenConditions)
    AgentField(uiState, actions)
    val promptMissing = uiState.refusedSaves > 0 && EventDraftProblem.PROMPT in uiState.problems
    AdaptiveOutlinedTextField(
        value = draft.prompt,
        onValueChange = { value -> actions.onChange { it.copy(prompt = value) } },
        label = { Text(stringResource(Res.string.event_field_instructions)) },
        supportingText = {
            if (promptMissing) {
                Problem(EventDraftProblem.PROMPT, uiState)
            } else {
                Text(stringResource(Res.string.event_editor_prompt_note))
            }
        },
        isError = promptMissing,
        minLines = 4,
        enabled = uiState.canEdit,
        modifier = Modifier.fillMaxWidth(),
    )
    uiState.stored?.let { KeptSettings(it) }
    uiState.error?.let { Note(eventEditorErrorLabel(it), color = MaterialTheme.colorScheme.error) }
    val title = eventTitle(draft.events)
    AdaptiveButton(
        onClick = { actions.onSave(title) },
        enabled = uiState.canSave,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (uiState.isSaving) AdaptiveCircularProgressIndicator(strokeWidth = 2.dp) else Text(stringResource(Res.string.schedule_save))
    }
    if (uiState.hasUnsavedChanges) uiState.access?.let { AccessOnSave(it) }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun ConnectionField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val provider = eventProviderName(uiState.provider)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AdaptiveDropdownField(
            value = uiState.connection?.let { "$provider · ${it.account}" }.orEmpty(),
            label = stringResource(Res.string.event_field_connection),
            placeholder = stringResource(Res.string.event_connection_choose),
            enabled = uiState.canEdit && uiState.connections.size > 1,
            modifier = Modifier.fillMaxWidth(),
        ) {
            uiState.connections.forEach { connection ->
                Option(
                    text = connection.account,
                    onClick = { actions.onChange { it.copy(connectionId = connection.id) } },
                    selected = connection.id == uiState.draft.connectionId,
                )
            }
        }
        if (uiState.connection?.isSuspended == true) {
            Note(stringResource(Res.string.event_connection_suspended, provider), color = MaterialTheme.colorScheme.error)
        }
        Problem(EventDraftProblem.CONNECTION, uiState)
    }
}

@Composable
private fun EventsField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val chosen = uiState.draft.events
    Column {
        Text(stringResource(Res.string.event_editor_events), style = MaterialTheme.typography.labelLarge)
        offeredEvents(uiState.provider, uiState.stored?.events.orEmpty()).forEach { type ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = type in chosen, enabled = uiState.canEdit, role = Role.Checkbox) { on ->
                        actions.onChange { it.copy(events = if (on) it.events + type else it.events - type) }
                    }
                    .padding(vertical = 12.dp),
            ) {
                AdaptiveCheckbox(checked = type in chosen, onCheckedChange = null, enabled = uiState.canEdit)
                Spacer(Modifier.width(12.dp))
                Text(eventTypeLabel(type), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (CHECKS in chosen) Note(stringResource(Res.string.event_checks_note))
        Problem(EventDraftProblem.EVENTS, uiState)
    }
}

@Composable
private fun ConditionsRow(uiState: EventEditorUiState, onOpen: () -> Unit) {
    val draft = uiState.draft
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AdaptiveCard(onClick = onOpen, enabled = uiState.canEdit, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.event_field_conditions), style = MaterialTheme.typography.titleSmall)
                    val limits = draft.limits.values.flatten()
                    val summary = listOfNotNull(
                        eventActorsLabel(draft.actors, uiState.provider),
                        stringResource(Res.string.event_editor_bots).takeIf { draft.bots },
                        if (limits.isEmpty()) stringResource(Res.string.event_limits_none) else limits.joinToString(", "),
                    )
                    Note(summary.joinToString(" · "))
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Problem(EventDraftProblem.REPOSITORIES_MISSING, uiState)
        Problem(EventDraftProblem.REPOSITORY_FORMAT, uiState)
        Problem(EventDraftProblem.TYPE_FORMAT, uiState)
    }
}

@Composable
private fun AgentField(uiState: EventEditorUiState, actions: EventEditorActions) {
    val agentId = uiState.draft.agentId
    Column {
        AdaptiveDropdownField(
            value = uiState.agents.firstOrNull { it.id == agentId }?.name
                ?: if (uiState.isEditing) stringResource(Res.string.event_agent_unavailable) else "",
            label = stringResource(Res.string.schedule_agent),
            placeholder = stringResource(Res.string.event_agent_choose),
            // An automation keeps the agent it was created for.
            enabled = uiState.canEdit && !uiState.isEditing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            uiState.agents.forEach { agent ->
                Option(
                    text = agent.name,
                    onClick = { actions.onChange { it.copy(agentId = agent.id) } },
                    selected = agent.id == agentId,
                )
            }
        }
        Problem(EventDraftProblem.AGENT, uiState)
    }
}

/** What the automation holds that the editor doesn't show, so a save visibly leaves it alone. */
@Composable
private fun KeptSettings(automation: EventSubscription) {
    val kept = listOfNotNull(
        Res.string.event_field_conditions.takeIf { automation.conditions != null },
        Res.string.event_field_chats.takeIf { automation.group != null },
        Res.string.event_field_reply.takeIf { automation.after.isNotEmpty() },
        Res.string.event_field_cap.takeIf { automation.cap != null },
        Res.string.event_field_window.takeIf { automation.window != null },
        Res.string.schedule_project.takeIf { automation.chatProjectId != null },
        Res.string.event_kept_watch.takeIf { automation.watch },
        Res.string.event_kept_workspaces.takeIf { automation.hasCodeWorkspaces },
    )
    if (kept.isEmpty()) return
    Note(stringResource(Res.string.event_editor_kept, kept.map { stringResource(it) }.joinToString(", ")))
}

@Composable
private fun AccessOnSave(access: EventAccessOnSave) = Note(
    when (access) {
        is EventAccessOnSave.Kept -> {
            val until = remember(access) { Clock.System.now().toEpochMilliseconds() + access.renewal.lifetimeHours * MILLIS_PER_HOUR }
                .asConsentDeadline(LocalDateTimeFormat.current)
            if (access.renewal.everything) {
                stringResource(Res.string.event_access_kept_all, until)
            } else {
                val tools = access.renewal.tools.map { grantToolLabel(it, access.servers) }.distinct()
                stringResource(Res.string.event_access_kept, until, tools.joinToString(", "))
            }
        }
        EventAccessOnSave.AsksAgain -> stringResource(Res.string.event_access_asks_again)
        EventAccessOnSave.Unknown -> stringResource(Res.string.event_access_unknown)
    },
)

/** Says what [problem] needs under its field once a save was refused; the first one scrolls into view. */
@Composable
internal fun Problem(problem: EventDraftProblem, uiState: EventEditorUiState) {
    if (uiState.refusedSaves == 0 || problem !in uiState.problems) return
    val requester = remember { BringIntoViewRequester() }
    val isFirst = uiState.problems.first() == problem
    LaunchedEffect(uiState.refusedSaves) { if (isFirst) requester.bringIntoView() }
    Note(
        eventProblemLabel(problem),
        modifier = Modifier.bringIntoViewRequester(requester).padding(top = 4.dp),
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = color, modifier = modifier)
}

private const val CHECKS = "github.check_suite.completed"
private const val MILLIS_PER_HOUR = 3_600_000L
