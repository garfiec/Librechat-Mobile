package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.selection.SelectionContainer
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
import com.garfiec.librechat.core.model.events.EventAction
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.events.EventRunReceipt
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventWindow
import com.garfiec.librechat.core.model.events.manualBlock
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveConfirmation
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.grant.asConsentDeadline
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.schedules.components.eventActorsLabel
import com.garfiec.librechat.feature.schedules.components.eventAutomationTitle
import com.garfiec.librechat.feature.schedules.components.eventConditionLabel
import com.garfiec.librechat.feature.schedules.components.eventGroupLabel
import com.garfiec.librechat.feature.schedules.components.eventManualBlockLabel
import com.garfiec.librechat.feature.schedules.components.eventReplyLabel
import com.garfiec.librechat.feature.schedules.components.eventRunLabel
import com.garfiec.librechat.feature.schedules.components.eventRunReason
import com.garfiec.librechat.feature.schedules.components.eventToolAccessAction
import com.garfiec.librechat.feature.schedules.components.eventToolAccessLabel
import com.garfiec.librechat.feature.schedules.components.limits
import com.garfiec.librechat.feature.schedules.components.runStatusColor
import com.garfiec.librechat.feature.schedules.components.runStatusLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_access_unread
import com.garfiec.librechat.feature.schedules.resources.event_access_until
import com.garfiec.librechat.feature.schedules.resources.event_activity_see_all
import com.garfiec.librechat.feature.schedules.resources.event_agent_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_automation
import com.garfiec.librechat.feature.schedules.resources.event_bots_allowed
import com.garfiec.librechat.feature.schedules.resources.event_bots_ignored
import com.garfiec.librechat.feature.schedules.resources.event_cap_per_hour
import com.garfiec.librechat.feature.schedules.resources.event_conditions_kept
import com.garfiec.librechat.feature.schedules.resources.event_conditions_match_all
import com.garfiec.librechat.feature.schedules.resources.event_conditions_match_any
import com.garfiec.librechat.feature.schedules.resources.event_delete_confirm_body
import com.garfiec.librechat.feature.schedules.resources.event_delete_confirm_title
import com.garfiec.librechat.feature.schedules.resources.event_edit
import com.garfiec.librechat.feature.schedules.resources.event_edit_on_web
import com.garfiec.librechat.feature.schedules.resources.event_field_actors
import com.garfiec.librechat.feature.schedules.resources.event_field_cap
import com.garfiec.librechat.feature.schedules.resources.event_field_chats
import com.garfiec.librechat.feature.schedules.resources.event_field_conditions
import com.garfiec.librechat.feature.schedules.resources.event_field_instructions
import com.garfiec.librechat.feature.schedules.resources.event_field_reply
import com.garfiec.librechat.feature.schedules.resources.event_field_source
import com.garfiec.librechat.feature.schedules.resources.event_field_window
import com.garfiec.librechat.feature.schedules.resources.event_gone
import com.garfiec.librechat.feature.schedules.resources.event_group_only
import com.garfiec.librechat.feature.schedules.resources.event_kept_watch
import com.garfiec.librechat.feature.schedules.resources.event_kept_workspaces
import com.garfiec.librechat.feature.schedules.resources.event_load_failed
import com.garfiec.librechat.feature.schedules.resources.event_not_offered
import com.garfiec.librechat.feature.schedules.resources.event_not_recorded
import com.garfiec.librechat.feature.schedules.resources.event_reply_on
import com.garfiec.librechat.feature.schedules.resources.event_run_open
import com.garfiec.librechat.feature.schedules.resources.event_run_started
import com.garfiec.librechat.feature.schedules.resources.event_run_unconfirmed
import com.garfiec.librechat.feature.schedules.resources.event_run_waiting
import com.garfiec.librechat.feature.schedules.resources.event_runs_none
import com.garfiec.librechat.feature.schedules.resources.event_section_then
import com.garfiec.librechat.feature.schedules.resources.event_section_try
import com.garfiec.librechat.feature.schedules.resources.event_section_when
import com.garfiec.librechat.feature.schedules.resources.event_test
import com.garfiec.librechat.feature.schedules.resources.event_watch_note
import com.garfiec.librechat.feature.schedules.resources.event_window_across
import com.garfiec.librechat.feature.schedules.resources.event_window_seconds
import com.garfiec.librechat.feature.schedules.resources.schedule_agent
import com.garfiec.librechat.feature.schedules.resources.schedule_cancel
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_retry
import com.garfiec.librechat.feature.schedules.resources.schedule_delete
import com.garfiec.librechat.feature.schedules.resources.schedule_project
import com.garfiec.librechat.feature.schedules.resources.schedule_run_now
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_load_failed
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_recent
import com.garfiec.librechat.feature.schedules.resources.schedule_tool_access
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationRow
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationsUiState
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraft
import com.garfiec.librechat.feature.schedules.viewmodel.EventManualRun
import com.garfiec.librechat.feature.schedules.viewmodel.EventWorkspaces
import org.jetbrains.compose.resources.stringResource

/** One event automation: what starts it, what it does, its tool access and last runs, with a way to edit and try it. */
@Composable
fun EventAutomationContent(
    automationId: String,
    uiState: EventAutomationsUiState,
    actions: EventAutomationActions,
    onBack: () -> Unit,
    onOpenConversation: (conversationId: String) -> Unit,
    onSeeAllActivity: () -> Unit,
    onOpenWeb: (url: String) -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val row = uiState.rows.firstOrNull { it.automation.id == automationId }
    var confirmsDelete by remember { mutableStateOf(false) }
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, onBack),
                    title = BarTitle(stringResource(Res.string.event_automation)),
                    actions = listOfNotNull(
                        BarAction.Icon(
                            id = "edit",
                            icon = BarIcons.Edit,
                            label = stringResource(Res.string.event_edit),
                            enabled = automationId !in uiState.busyIds,
                            onClick = { actions.onEdit(automationId) },
                        ).takeIf { row != null && uiState.canWrite },
                        BarAction.Icon(
                            id = "delete",
                            icon = BarIcons.Delete,
                            label = stringResource(Res.string.schedule_delete),
                            enabled = automationId !in uiState.busyIds,
                            onClick = { confirmsDelete = true },
                        ).takeIf { row != null && !uiState.notOffered },
                    ),
                ),
            )
        },
        snackbarHost = { AdaptiveSnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                uiState.notOffered -> CenteredMessage(stringResource(Res.string.event_not_offered))
                row != null -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
                ) { page(row, uiState, actions, onOpenConversation, onSeeAllActivity, onOpenWeb) }
                uiState.isLoaded -> CenteredMessage(stringResource(Res.string.event_gone))
                uiState.loadFailed -> LoadFailed(actions.onRetry, Modifier.align(Alignment.Center).padding(32.dp))
                else -> LoadingIndicator()
            }
        }
    }
    uiState.consent?.let { EventGrantSheet(it, actions.grant) }
    uiState.test?.let { test ->
        row?.automation?.let {
            EventTestSheet(it, test, onTest = { type -> actions.onTest(it, type) }, onDismiss = actions.onCloseTest)
        }
    }
    if (confirmsDelete && row != null) {
        DeleteEventDialog(
            onConfirm = {
                confirmsDelete = false
                actions.onDelete(row.automation)
            },
            onDismiss = { confirmsDelete = false },
        )
    }
}

private fun LazyListScope.page(
    row: EventAutomationRow,
    uiState: EventAutomationsUiState,
    actions: EventAutomationActions,
    onOpenConversation: (String) -> Unit,
    onSeeAllActivity: () -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val automation = row.automation
    item(key = "status") { StatusCard(row, uiState, actions) }
    item(key = "when") {
        Section(stringResource(Res.string.event_section_when)) { WhenFields(row) }
    }
    item(key = "then") {
        Section(stringResource(Res.string.event_section_then)) { ThenFields(row, uiState) }
    }
    item(key = "access") {
        Section(stringResource(Res.string.schedule_tool_access)) { ToolAccess(automation, uiState, actions) }
    }
    item(key = "try") {
        Section(stringResource(Res.string.event_section_try)) { TryIt(automation, uiState, actions, onOpenConversation) }
    }
    item(key = "runs") {
        Section(stringResource(Res.string.schedule_runs_recent)) {
            RecentRuns(uiState, onOpenConversation)
            // Events that started no run are only there.
            AdaptiveTextButton(onClick = onSeeAllActivity) { Text(stringResource(Res.string.event_activity_see_all)) }
        }
    }
    uiState.webUrl?.let { url ->
        item(key = "web") {
            AdaptiveOutlinedButton(onClick = { onOpenWeb(url) }, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
                Text(stringResource(Res.string.event_edit_on_web))
            }
        }
    }
}

@Composable
private fun StatusCard(row: EventAutomationRow, uiState: EventAutomationsUiState, actions: EventAutomationActions) {
    val automation = row.automation
    val title = eventAutomationTitle(automation)
    val isBusy = automation.id in uiState.busyIds
    AdaptiveCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                EventAutomationSwitch(automation, title, uiState.canWrite, isBusy, actions)
            }
            if (uiState.notRecorded) NotRecordedNote(Modifier.padding(top = 4.dp))
            EventAttentionLine(row, title, uiState.canWrite, isBusy, actions)
        }
    }
}

@Composable
private fun ColumnScope.WhenFields(row: EventAutomationRow) {
    val automation = row.automation
    row.connection?.let { connection ->
        Field(stringResource(Res.string.event_field_source), connection.account)
    }
    automation.filters.limits().forEach { (label, values) -> Field(stringResource(label), values.joinToString(", ")) }
    // A webhook's events name nobody, so no bot rule applies to them.
    val bots = if (row.connection?.provider == EventProviders.WEBHOOK) {
        null
    } else {
        stringResource(if (automation.bots) Res.string.event_bots_allowed else Res.string.event_bots_ignored)
    }
    Field(stringResource(Res.string.event_field_actors), eventActorsLabel(automation.actors, row.connection?.provider), note = bots)
    val draft = remember(automation) { EventDraft.of(automation) }
    if (draft.ruleCount > 0) {
        Field(
            stringResource(Res.string.event_field_conditions),
            draft.conditions.map { eventConditionLabel(it) }.joinToString("\n").ifEmpty { null },
            note = listOfNotNull(
                stringResource(if (draft.matchesAny) Res.string.event_conditions_match_any else Res.string.event_conditions_match_all)
                    .takeIf { draft.ruleCount > 1 },
                draft.keptRules.size.takeIf { it > 0 }?.let { stringResource(Res.string.event_conditions_kept, it) },
            ).joinToString(" ").ifEmpty { null },
        )
    }
}

@Composable
private fun ColumnScope.ThenFields(row: EventAutomationRow, uiState: EventAutomationsUiState) {
    val automation = row.automation
    Field(
        stringResource(Res.string.schedule_agent),
        row.agentName ?: stringResource(Res.string.event_agent_unavailable),
    )
    Field(stringResource(Res.string.event_field_instructions), automation.prompt.trim())
    Field(
        stringResource(Res.string.event_field_chats),
        eventGroupLabel(automation.group?.by, row.connection?.provider),
        note = stringResource(Res.string.event_group_only).takeIf { automation.group?.only == true },
    )
    if (automation.after.any { it.kind == EventAction.REPLY }) {
        Field(stringResource(Res.string.event_field_reply), stringResource(Res.string.event_reply_on))
    }
    automation.cap?.let {
        Field(stringResource(Res.string.event_field_cap), stringResource(Res.string.event_cap_per_hour, it.perHour))
    }
    automation.window?.takeIf { it.ms > 0 }?.let {
        Field(
            stringResource(Res.string.event_field_window),
            stringResource(Res.string.event_window_seconds, EventDraft.of(automation).wait),
            note = stringResource(Res.string.event_window_across).takeIf { _ -> it.scope == EventWindow.ACROSS },
        )
    }
    if (automation.watch) Field(stringResource(Res.string.event_kept_watch), stringResource(Res.string.event_watch_note))
    automation.chatProjectId?.let {
        Field(stringResource(Res.string.schedule_project), eventProjectLabel(it, uiState.project))
    }
    Field(stringResource(Res.string.event_kept_workspaces), EventWorkspaces().labels(automation.codeWorkspaces).joinToString(", "))
}

@Composable
private fun ColumnScope.ToolAccess(automation: EventSubscription, uiState: EventAutomationsUiState, actions: EventAutomationActions) {
    val grant = uiState.grant
    if (grant == null) {
        Body(stringResource(Res.string.event_access_unread))
    } else {
        Body(eventToolAccessLabel(grant.shownState))
        grant.expiresAtMs?.takeIf { grant.state == ScheduleMcpConsentState.ACTIVE }?.let {
            Body(stringResource(Res.string.event_access_until, it.asConsentDeadline(LocalDateTimeFormat.current)), quiet = true)
        }
    }
    // A run by hand needs access in force even where the agent has no tools to pick from.
    val neededToRun = uiState.manualRuns && grant?.offer != null
    if (grant?.shownState != ScheduleMcpConsentState.UNSUPPORTED || neededToRun) {
        val title = eventAutomationTitle(automation)
        AdaptiveTextButton(onClick = { actions.onOpenGrant(automation, title) }) {
            Text(stringResource(eventToolAccessAction(grant?.shownState)))
        }
    }
}

@Composable
private fun ColumnScope.TryIt(
    automation: EventSubscription,
    uiState: EventAutomationsUiState,
    actions: EventAutomationActions,
    onOpenConversation: (String) -> Unit,
) {
    AdaptiveOutlinedButton(onClick = { actions.onOpenTest(automation) }) { Text(stringResource(Res.string.event_test)) }
    if (!uiState.manualRuns || !uiState.canWrite) return
    val block = automation.manualBlock(uiState.grant?.state)
    val run = uiState.manualRun
    AdaptiveOutlinedButton(onClick = { actions.onRunNow(automation) }, enabled = block == null && run?.isWaiting != true) {
        Text(stringResource(Res.string.schedule_run_now))
    }
    when {
        run?.isWaiting == true -> Body(stringResource(Res.string.event_run_waiting), quiet = true)
        run != null -> ManualRunResult(run, onOpenConversation)
        block != null -> Body(stringResource(eventManualBlockLabel(block)), quiet = true)
    }
}

@Composable
private fun ManualRunResult(run: EventManualRun, onOpenConversation: (String) -> Unit) {
    val chat = run.chatId
    when (run.status) {
        EventRunReceipt.ADMITTED -> Body(stringResource(Res.string.event_run_started), quiet = true)
        EventManualRun.UNCONFIRMED, null -> Body(stringResource(Res.string.event_run_unconfirmed), quiet = true)
        else -> Body(runStatusLabel(run.status), quiet = true)
    }
    if (chat != null) AdaptiveTextButton(onClick = { onOpenConversation(chat) }) { Text(stringResource(Res.string.event_run_open)) }
}

@Composable
private fun ColumnScope.RecentRuns(uiState: EventAutomationsUiState, onOpenConversation: (String) -> Unit) {
    val runs = uiState.runs
    when {
        runs == null && uiState.runsFailed -> Body(stringResource(Res.string.schedule_runs_load_failed))
        runs == null -> Unit
        runs.isEmpty() -> Body(stringResource(Res.string.event_runs_none), quiet = true)
        else -> runs.forEach { RunRow(it, onOpenConversation) }
    }
}

@Composable
private fun RunRow(run: EventRun, onOpenConversation: (String) -> Unit) {
    val chat = run.chatId
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            val color = if (run.ranWithoutTools) statusColors().warning else runStatusColor(run.status)
            Text(eventRunLabel(run), style = MaterialTheme.typography.bodyMedium, color = color)
            eventRunReason(run)?.let { Body(stringResource(it), quiet = true) }
            run.reply?.let { Body(stringResource(eventReplyLabel(it)), quiet = true) }
            run.firedAt?.let { Body(it.asScheduleTimestamp(LocalDateTimeFormat.current), quiet = true) }
        }
        if (chat != null) {
            AdaptiveTextButton(onClick = { onOpenConversation(chat) }) { Text(stringResource(Res.string.event_run_open)) }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    AdaptiveSectionHeader(title, horizontalInset = 16.dp)
    AdaptiveCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@Composable
private fun Field(label: String, value: String?, note: String? = null) {
    if (value.isNullOrEmpty() && note == null) return
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        value?.takeIf(String::isNotEmpty)?.let { SelectionContainer { Text(it, style = MaterialTheme.typography.bodyMedium) } }
        note?.let { Body(it, quiet = true) }
    }
}

@Composable
private fun Body(text: String, quiet: Boolean = false) {
    Text(
        text = text,
        style = if (quiet) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        color = if (quiet) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

/** The server can't record runs yet, so every event is turned away. */
@Composable
internal fun NotRecordedNote(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(Res.string.event_not_recorded),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = modifier,
    )
}

@Composable
internal fun LoadFailed(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(stringResource(Res.string.event_load_failed), style = MaterialTheme.typography.bodyMedium)
        AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.schedule_consent_retry)) }
    }
}

@Composable
private fun DeleteEventDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AdaptiveConfirmation(
        title = stringResource(Res.string.event_delete_confirm_title),
        confirmLabel = stringResource(Res.string.schedule_delete),
        cancelLabel = stringResource(Res.string.schedule_cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        text = { Text(stringResource(Res.string.event_delete_confirm_body)) },
    )
}
