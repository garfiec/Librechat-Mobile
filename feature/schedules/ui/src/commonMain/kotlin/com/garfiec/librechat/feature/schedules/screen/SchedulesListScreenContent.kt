package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.datetime.ResolvedDateTimeFormat
import com.garfiec.librechat.core.model.schedule.BlockedRunRepair
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.schedule.SkippedServer
import com.garfiec.librechat.core.model.schedule.blockedRun
import com.garfiec.librechat.core.model.schedule.cadenceToCron
import com.garfiec.librechat.core.model.schedule.pausedForUnattendedMcpAuth
import com.garfiec.librechat.core.model.schedule.skippedServers
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveConfirmation
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.PrimaryAction
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.datetime.rememberAbsoluteDate
import com.garfiec.librechat.core.ui.grant.RunGrantActions
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.schedules.components.blockedRunLabel
import com.garfiec.librechat.feature.schedules.components.disabledReasonLabel
import com.garfiec.librechat.feature.schedules.components.skippedServerLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.automations
import com.garfiec.librechat.feature.schedules.resources.automations_empty_body
import com.garfiec.librechat.feature.schedules.resources.automations_empty_title
import com.garfiec.librechat.feature.schedules.resources.automations_new
import com.garfiec.librechat.feature.schedules.resources.automations_none_match
import com.garfiec.librechat.feature.schedules.resources.event_connections
import com.garfiec.librechat.feature.schedules.resources.event_for_agent
import com.garfiec.librechat.feature.schedules.resources.schedule_authorize
import com.garfiec.librechat.feature.schedules.resources.schedule_cancel
import com.garfiec.librechat.feature.schedules.resources.schedule_delete
import com.garfiec.librechat.feature.schedules.resources.schedule_delete_confirm_body
import com.garfiec.librechat.feature.schedules.resources.schedule_delete_confirm_title
import com.garfiec.librechat.feature.schedules.resources.schedule_last_run
import com.garfiec.librechat.feature.schedules.resources.schedule_last_run_failed
import com.garfiec.librechat.feature.schedules.resources.schedule_next_run
import com.garfiec.librechat.feature.schedules.resources.schedule_open_agent
import com.garfiec.librechat.feature.schedules.resources.schedule_paused_sign_in
import com.garfiec.librechat.feature.schedules.resources.schedule_paused_signed_in
import com.garfiec.librechat.feature.schedules.resources.schedule_run_now
import com.garfiec.librechat.feature.schedules.resources.schedule_running
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_open
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_action
import com.garfiec.librechat.feature.schedules.resources.schedule_sign_in_ends_first
import com.garfiec.librechat.feature.schedules.resources.schedule_turn_on
import com.garfiec.librechat.feature.schedules.resources.schedules
import com.garfiec.librechat.feature.schedules.resources.schedules_at_limit
import com.garfiec.librechat.feature.schedules.resources.schedules_create
import com.garfiec.librechat.feature.schedules.resources.schedules_disabled_on_server
import com.garfiec.librechat.feature.schedules.resources.schedules_empty_body
import com.garfiec.librechat.feature.schedules.resources.schedules_empty_title
import com.garfiec.librechat.feature.schedules.resources.schedules_unavailable_clustered
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationsUiState
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInNeed
import com.garfiec.librechat.feature.schedules.viewmodel.ScheduleSignInUiState
import com.garfiec.librechat.feature.schedules.viewmodel.SchedulesListUiState
import org.jetbrains.compose.resources.stringResource

/** What the schedules list asks of its owner; `SchedulesListScreen` binds each to its ViewModel. */
class SchedulesListActions(
    val onBack: () -> Unit = {},
    val onCreate: () -> Unit = {},
    val onEdit: (scheduleId: String) -> Unit = {},
    val onOpenConversation: (conversationId: String) -> Unit = {},
    val onSetEnabled: (Schedule, Boolean) -> Unit = { _, _ -> },
    val onRunNow: (Schedule) -> Unit = {},
    val onDelete: (Schedule) -> Unit = {},
    val onOpenConsent: (Schedule) -> Unit = {},
    val consent: RunGrantActions = RunGrantActions(),
    val onOpenRuns: () -> Unit = {},
    val onOpenConnections: () -> Unit = {},
    /** A new chat with the agent, to reconnect an MCP server a run went without. */
    val onOpenAgent: (agentId: String) -> Unit = {},
    val signIn: ScheduleSignInActions = ScheduleSignInActions(),
    val onTurnOnOffered: () -> Unit = {},
    val onDismissTurnOnOffer: () -> Unit = {},
)

/** The one agent a list is about. */
@Immutable
data class AutomationsAgent(val id: String, val name: String)

/** The user's schedules and event automations; with [agent], only those that run it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchedulesListScreenContent(
    uiState: SchedulesListUiState,
    actions: SchedulesListActions,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    signIn: ScheduleSignInUiState = ScheduleSignInUiState(),
    events: EventAutomationsUiState = EventAutomationsUiState(),
    eventActions: EventAutomationActions = EventAutomationActions(),
    agent: AutomationsAgent? = null,
) {
    val signInEndsFirst = remember(signIn, uiState.schedules) { signIn.endsBeforeNextRunOf(uiState.schedules) }
    var choosesNew by rememberSaveable { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Schedule?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var agentId by rememberSaveable { mutableStateOf<String?>(null) }
    val schedules = if (uiState.isDisabledOnServer) emptyList() else uiState.schedules
    val all = automationEntries(schedules, events)
    val entries = if (agent == null) all else remember(all, agent) { all.filter { it.agentId == agent.id } }
    val agents = remember(entries, events.agentNames) {
        entries.map { it.agentId }.distinct().mapNotNull { id -> events.agentNames[id]?.let { id to it } }.sortedBy { it.second }
    }
    // A filter whose control is gone (one automation left, or no agent to pick) must not hide anything.
    val shown = remember(entries, events.agentNames, events.usable, query, agentId, agents) {
        val filtered = events.usable && entries.size > 1
        val matching = entries.matching(
            query = if (filtered) query else "",
            agentId = agentId.takeIf { id -> filtered && agents.size > 1 && agents.any { it.first == id } },
            agentNames = events.agentNames,
        )
        // Schedules alone keep the server's order, under no headers.
        if (events.usable) matching.sections() else listOf(AutomationSection.SCHEDULES to matching)
    }

    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, actions.onBack),
                    title = BarTitle(stringResource(if (events.usable) Res.string.automations else Res.string.schedules)),
                    actions = buildList {
                        if (events.usable && events.setupAccess.canList && agent == null) {
                            add(
                                BarAction.Icon(
                                    id = "connections",
                                    icon = BarIcons.Link,
                                    label = stringResource(Res.string.event_connections),
                                    onClick = actions.onOpenConnections,
                                ),
                            )
                        }
                        if (events.usable || (uiState.runHistory && !uiState.isDisabledOnServer)) {
                            add(
                                BarAction.Icon(
                                    id = "activity",
                                    icon = BarIcons.History,
                                    label = stringResource(Res.string.schedule_runs_open),
                                    onClick = actions.onOpenRuns,
                                ),
                            )
                        }
                    },
                ),
            )
        },
        snackbarHost = { AdaptiveSnackbarHost(snackbarHostState) },
        // Fail-closed on CREATE, and hidden at the deployment's cap rather than offering a
        // form whose Save is a guaranteed 400.
        // With event automations there is more to create, so the button asks what first.
        primaryAction = if (events.canWrite) {
            PrimaryAction(label = stringResource(Res.string.automations_new), onClick = { choosesNew = true })
        } else {
            PrimaryAction(
                label = stringResource(Res.string.schedules_create),
                onClick = actions.onCreate,
            ).takeIf { uiState.canWrite && !uiState.isDisabledOnServer && !uiState.isAtLimit }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                uiState.isDisabledOnServer && !events.usable -> CenteredMessage(
                    stringResource(Res.string.schedules_disabled_on_server),
                )
                entries.isEmpty() && (uiState.isLoading || (events.usable && !events.isLoaded && !events.loadFailed)) ->
                    LoadingIndicator()
                entries.isEmpty() && events.usable && !events.loadFailed -> EmptyState(
                    title = stringResource(Res.string.automations_empty_title),
                    body = agent?.let { stringResource(Res.string.event_for_agent, it.name) }
                        ?: stringResource(Res.string.automations_empty_body),
                )
                entries.isEmpty() && !events.usable -> EmptyState(
                    title = stringResource(Res.string.schedules_empty_title),
                    // A clustered server offers no create button, so the invitation would point at nothing.
                    body = stringResource(
                        if (uiState.readOnly) Res.string.schedules_unavailable_clustered else Res.string.schedules_empty_body,
                    ),
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // The last card scrolls clear of the floating button.
                    contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (events.usable && entries.size > 1) {
                        item(key = "find") { FindAutomation(query, { query = it }, agents, agentId, { agentId = it }) }
                    }
                    if (agent != null) {
                        item(key = "agent") { Note(stringResource(Res.string.event_for_agent, agent.name)) }
                    }
                    if (events.notRecorded) item(key = "not_recorded") { NotRecordedNote() }
                    if (events.loadFailed) item(key = "events_failed") { LoadFailed(eventActions.onRetry) }
                    if (!uiState.isDisabledOnServer) schedulesNotes(uiState, signIn, actions)
                    if (shown.isEmpty() && entries.isNotEmpty()) {
                        item(key = "none_match") { CenteredMessage(stringResource(Res.string.automations_none_match), Modifier) }
                    }
                    shown.forEach { (section, sectionEntries) ->
                        if (events.usable) {
                            item(key = section) { AdaptiveSectionHeader(stringResource(section.title), horizontalInset = 0.dp) }
                        }
                        items(sectionEntries, key = { it.key }) { entry ->
                            when (entry) {
                                is AutomationEntry.OfEvent -> EventAutomationCard(
                                    row = entry.row,
                                    canWrite = events.canWrite,
                                    isBusy = entry.row.automation.id in events.busyIds,
                                    actions = eventActions,
                                )
                                is AutomationEntry.OfSchedule ->
                                    ListedSchedule(entry.schedule, uiState, signIn, signInEndsFirst, actions) {
                                        pendingDelete = entry.schedule
                                    }
                            }
                        }
                    }
                }
            }
        }
    }

    if (choosesNew) {
        NewAutomationSheet(
            connections = events.connections,
            schedule = NewScheduleChoice(limit = uiState.limits.maxPerUser.takeIf { uiState.isAtLimit })
                .takeIf { uiState.canWrite && !uiState.isDisabledOnServer },
            onSchedule = {
                choosesNew = false
                actions.onCreate()
            },
            onEvent = { provider ->
                choosesNew = false
                eventActions.onCreate(provider)
            },
            onConnect = if (events.setupAccess.manage) {
                {
                    choosesNew = false
                    actions.onOpenConnections()
                }
            } else {
                null
            },
            onDismiss = { choosesNew = false },
        )
    }
    events.consent?.let { EventGrantSheet(it, eventActions.grant) }
    uiState.consent?.let { consent ->
        ScheduleConsentSheet(
            state = consent,
            actions = actions.consent,
        )
    }

    ScheduleSignInDialogs(signIn, actions.signIn)
    if (uiState.turnOnOffer.isNotEmpty()) {
        TurnOnOthersDialog(uiState.turnOnOffer, onTurnOn = actions.onTurnOnOffered, onDismiss = actions.onDismissTurnOnOffer)
    }

    pendingDelete?.let { schedule ->
        AdaptiveConfirmation(
            title = stringResource(Res.string.schedule_delete_confirm_title),
            confirmLabel = stringResource(Res.string.schedule_delete),
            cancelLabel = stringResource(Res.string.schedule_cancel),
            onConfirm = {
                pendingDelete = null
                actions.onDelete(schedule)
            },
            onDismiss = { pendingDelete = null },
            text = { Text(stringResource(Res.string.schedule_delete_confirm_body)) },
        )
    }
}

@Composable
private fun EmptyState(title: String, body: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun CenteredMessage(message: String, modifier: Modifier = Modifier.fillMaxSize()) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** What applies to every schedule: read-only on a clustered server, the cap, a missing sign-in. */
private fun LazyListScope.schedulesNotes(
    uiState: SchedulesListUiState,
    signIn: ScheduleSignInUiState,
    actions: SchedulesListActions,
) {
    val note = when {
        uiState.readOnly -> Res.string.schedules_unavailable_clustered
        uiState.isAtLimit -> Res.string.schedules_at_limit
        else -> null
    }
    if (note != null) {
        item(key = "note") {
            Text(
                text = if (uiState.readOnly) stringResource(note) else stringResource(note, uiState.limits.maxPerUser),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (uiState.canWrite && signIn.need == ScheduleSignInNeed.MISSING && uiState.schedules.any { it.enabled }) {
        item(key = "sign_in") { ScheduleSignInBanner(busy = signIn.busy, onSignIn = { actions.signIn.signIn(null) }) }
    }
}

@Composable
private fun ListedSchedule(
    schedule: Schedule,
    uiState: SchedulesListUiState,
    signIn: ScheduleSignInUiState,
    signInEndsFirst: Boolean,
    actions: SchedulesListActions,
    onDelete: () -> Unit,
) {
    ScheduleCard(
        schedule = schedule,
        canManage = uiState.canWrite,
        canDelete = uiState.canCreate,
        offersConsent = uiState.offersConsent(schedule),
        isBusy = uiState.busyScheduleId == schedule.id,
        onClick = { actions.onEdit(schedule.id) },
        onToggle = { on ->
            // Turned on without the sign-in, it would only pause again at its next run.
            if (on && schedule.pausedForSignIn && signIn.need == ScheduleSignInNeed.MISSING) {
                if (!signIn.busy) actions.signIn.signIn(schedule)
            } else {
                actions.onSetEnabled(schedule, on)
            }
        },
        onRunNow = { actions.onRunNow(schedule) },
        onDelete = onDelete,
        onAuthorize = { actions.onOpenConsent(schedule) },
        onOpenConversation = actions.onOpenConversation,
        onOpenAgent = actions.onOpenAgent,
        signIn = signIn,
        signInEndsFirst = signInEndsFirst,
        onSignIn = { actions.signIn.signIn(schedule) },
    )
}

@Composable
internal fun ScheduleCard(
    schedule: Schedule,
    canManage: Boolean,
    isBusy: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onDelete: () -> Unit,
    onOpenConversation: (String) -> Unit,
    offersConsent: Boolean = false,
    onAuthorize: () -> Unit = {},
    /** Delete needs CREATE alone: a server that can't run schedules still deletes them. */
    canDelete: Boolean = canManage,
    onOpenAgent: (String) -> Unit = {},
    signIn: ScheduleSignInUiState = ScheduleSignInUiState(),
    /** The background sign-in ends before anything here runs. */
    signInEndsFirst: Boolean = false,
    onSignIn: () -> Unit = {},
) {
    // Gated on the same permission as the Switch, Run now and Delete: every write route requires
    // USE **and** CREATE, and the editor itself carries no permission gate — so a USE-only user
    // who can open it gets a fully armed Save that can only ever 403.
    AdaptiveCard(onClick = onClick, enabled = canManage, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = schedule.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isBusy) {
                    AdaptiveCircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else if (canManage) {
                    AdaptiveSwitch(checked = schedule.enabled, onCheckedChange = onToggle)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = cadenceToCron(schedule.cadence) + " · " + schedule.timezone,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            schedule.nextRunAt?.takeIf { schedule.enabled }?.let {
                Text(
                    text = stringResource(Res.string.schedule_next_run, it.asScheduleTimestamp(LocalDateTimeFormat.current)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (signInEndsFirst && schedule.enabled && schedule.nextRunAt != null) {
                Text(
                    text = stringResource(Res.string.schedule_sign_in_ends_first, rememberAbsoluteDate(signIn.expiresAt.toString())),
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColors().warning,
                )
            }
            schedule.lastRun?.let { run ->
                val firedAt = run.firedAt ?: return@let
                val failed = run.status == ScheduleRunStatus.ERROR || run.status == ScheduleRunStatus.INTERRUPTED
                LastRunLine(
                    text = stringResource(
                        if (failed) Res.string.schedule_last_run_failed else Res.string.schedule_last_run,
                        firedAt.asScheduleTimestamp(LocalDateTimeFormat.current),
                    ),
                    failed = failed,
                    // A failed run that generated opens its chat, where the error is.
                    onOpen = run.conversationId?.takeIf { failed }?.let { id -> { onOpenConversation(id) } },
                )
                // A schedule that is on names what its last run went without; a paused one says why below.
                if (schedule.enabled) SkippedServerLines(run.skippedServers(), schedule.agentId, onOpenAgent)
            }
            // A run the server refused on an MCP receipt (v0.8.9-rc1) says why and what to do. Not
            // shown under a pause, whose own sentence already names the repair.
            schedule.blockedRun()?.takeIf { schedule.disabledReason == null || schedule.enabled }?.let { blocked ->
                // A run blocked for consent opens the consent sheet from the line that states it.
                val opensConsent = offersConsent && blocked.repair == BlockedRunRepair.CONSENT
                Text(
                    text = blockedRunLabel(blocked),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = if (opensConsent) {
                        Modifier.clickable(role = Role.Button, onClick = onAuthorize).padding(vertical = 4.dp)
                    } else {
                        Modifier
                    },
                )
            }
            // A schedule the SERVER paused always says why: several of these name a different
            // repair, and one that stopped with no reason leaves the user nothing to act on.
            //
            // Keyed on the reason, not on `enabled`. `disabledReason` is "why the server turned
            // this off" and is null for a schedule the user paused with the Switch right above —
            // for which the unrecognized-reason fallback ("Paused by the server.") is both wrong
            // and in error red, blaming the server for the user's own tap.
            schedule.disabledReason?.takeIf { !schedule.enabled }?.let { reason ->
                Spacer(Modifier.height(4.dp))
                if (canManage && schedule.pausedForSignIn && signIn.need != ScheduleSignInNeed.NONE) {
                    PausedForSignIn(signIn, isBusy = isBusy, onSignIn = onSignIn, onTurnOn = { onToggle(true) })
                    return@let
                }
                Text(
                    text = disabledReasonLabel(reason, schedule.pausedForUnattendedMcpAuth),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            // The run rows name the conversation each occurrence is producing, so a chat on its
            // way is reachable before it finishes.
            schedule.inFlight.orEmpty().forEach { run ->
                AdaptiveTextButton(onClick = { onOpenConversation(run.conversationId) }) {
                    Text(stringResource(Res.string.schedule_running))
                }
            }
            // Run now and Delete need CREATE; Authorize is open to anyone who can see the schedule
            // (the sheet withholds Confirm from them instead).
            if (canManage || canDelete || offersConsent) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (canManage) {
                        AdaptiveTextButton(onClick = onRunNow, enabled = !isBusy) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(stringResource(Res.string.schedule_run_now))
                        }
                    }
                    if (offersConsent) {
                        AdaptiveTextButton(onClick = onAuthorize) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(stringResource(Res.string.schedule_authorize))
                        }
                    }
                    if (canDelete) {
                        AdaptiveTextButton(onClick = onDelete, enabled = !isBusy) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(stringResource(Res.string.schedule_delete))
                        }
                    }
                }
            }
        }
    }
}

/** Paused for want of the background sign-in, with the way out: signing in, or turning it on once signed in. */
@Composable
private fun PausedForSignIn(signIn: ScheduleSignInUiState, isBusy: Boolean, onSignIn: () -> Unit, onTurnOn: () -> Unit) {
    val signedIn = signIn.need == ScheduleSignInNeed.ACTIVE
    Text(
        text = stringResource(if (signedIn) Res.string.schedule_paused_signed_in else Res.string.schedule_paused_sign_in),
        style = MaterialTheme.typography.bodySmall,
        color = if (signedIn) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
    )
    AdaptiveTextButton(onClick = if (signedIn) onTurnOn else onSignIn, enabled = !isBusy && !signIn.busy) {
        Text(stringResource(if (signedIn) Res.string.schedule_turn_on else Res.string.schedule_sign_in_action))
    }
}

@Composable
private fun LastRunLine(text: String, failed: Boolean, onOpen: (() -> Unit)?) {
    val color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = if (onOpen != null) {
            Modifier.clickable(role = Role.Button, onClick = onOpen).padding(vertical = 4.dp)
        } else {
            Modifier
        },
    ) {
        Text(text = text, style = MaterialTheme.typography.bodySmall, color = color)
        if (onOpen != null) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        }
    }
}

/** One sentence per server the run went without, then Open agent for each agent a chat can reconnect. */
@Composable
private fun SkippedServerLines(skipped: List<SkippedServer>, scheduleAgentId: String, onOpenAgent: (String) -> Unit) {
    if (skipped.isEmpty()) return
    skipped.forEach { server ->
        Text(
            text = skippedServerLabel(server),
            style = MaterialTheme.typography.bodySmall,
            color = statusColors().warning,
        )
    }
    val agents = skipped.filter { it.opensAgent }.map { it.agentId ?: scheduleAgentId }.filter { it.isNotBlank() }.distinct()
    agents.forEach { agentId ->
        AdaptiveTextButton(onClick = { onOpenAgent(agentId) }) {
            Text(stringResource(Res.string.schedule_open_agent))
        }
    }
}

/**
 * `nextRunAt` and `firedAt` are wire values — ISO-8601 in UTC — not display ones. Rendered raw a
 * card reads "Next run 2026-09-22T14:00:23.681Z" directly under a cadence the same card states in
 * the schedule's own timezone.
 *
 * A value that will not parse falls back to itself rather than to blank, which would leave
 * "Next run " with nothing after it — worse than the raw stamp, and undiagnosable.
 */
internal fun String.asScheduleTimestamp(format: ResolvedDateTimeFormat): String =
    format.formatAbsoluteOrNull(this) ?: this
