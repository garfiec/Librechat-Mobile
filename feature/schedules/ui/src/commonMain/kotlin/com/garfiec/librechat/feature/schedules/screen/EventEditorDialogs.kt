package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventTestResult
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownField
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.schedules.components.eventActorsLabel
import com.garfiec.librechat.feature.schedules.components.eventIcon
import com.garfiec.librechat.feature.schedules.components.eventProviderName
import com.garfiec.librechat.feature.schedules.components.eventSkipLabel
import com.garfiec.librechat.feature.schedules.components.eventTitle
import com.garfiec.librechat.feature.schedules.components.eventTypeLabel
import com.garfiec.librechat.feature.schedules.components.limits
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.automations_new
import com.garfiec.librechat.feature.schedules.resources.automations_new_schedule
import com.garfiec.librechat.feature.schedules.resources.automations_new_schedule_body
import com.garfiec.librechat.feature.schedules.resources.event_bots_allowed
import com.garfiec.librechat.feature.schedules.resources.event_bots_ignored
import com.garfiec.librechat.feature.schedules.resources.event_editor_actors
import com.garfiec.librechat.feature.schedules.resources.event_editor_bots
import com.garfiec.librechat.feature.schedules.resources.event_editor_events
import com.garfiec.librechat.feature.schedules.resources.event_editor_limits
import com.garfiec.librechat.feature.schedules.resources.event_field_instructions
import com.garfiec.librechat.feature.schedules.resources.event_limits_none
import com.garfiec.librechat.feature.schedules.resources.event_merge_body
import com.garfiec.librechat.feature.schedules.resources.event_merge_continue
import com.garfiec.librechat.feature.schedules.resources.event_merge_mine
import com.garfiec.librechat.feature.schedules.resources.event_merge_theirs
import com.garfiec.librechat.feature.schedules.resources.event_merge_title
import com.garfiec.librechat.feature.schedules.resources.event_new_github_body
import com.garfiec.librechat.feature.schedules.resources.event_new_linear_body
import com.garfiec.librechat.feature.schedules.resources.event_new_unavailable
import com.garfiec.librechat.feature.schedules.resources.event_test
import com.garfiec.librechat.feature.schedules.resources.event_test_condition
import com.garfiec.librechat.feature.schedules.resources.event_test_event
import com.garfiec.librechat.feature.schedules.resources.event_test_failed
import com.garfiec.librechat.feature.schedules.resources.event_test_following
import com.garfiec.librechat.feature.schedules.resources.event_test_input
import com.garfiec.librechat.feature.schedules.resources.event_test_matched
import com.garfiec.librechat.feature.schedules.resources.event_test_note
import com.garfiec.librechat.feature.schedules.resources.event_test_skipped
import com.garfiec.librechat.feature.schedules.resources.event_test_unchecked
import com.garfiec.librechat.feature.schedules.resources.event_type_webhook
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_retry
import com.garfiec.librechat.feature.schedules.resources.schedules_at_limit
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraft
import com.garfiec.librechat.feature.schedules.viewmodel.EventDraftPart
import com.garfiec.librechat.feature.schedules.viewmodel.EventMerge
import com.garfiec.librechat.feature.schedules.viewmodel.EventTestState
import org.jetbrains.compose.resources.stringResource

/**
 * Picks what starts a new automation. A source nobody shared with this user stays listed, saying so.
 * [connections] is null while unread, and [schedule] null for a role that can't create schedules.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewAutomationSheet(
    connections: List<EventConnection>?,
    schedule: NewScheduleChoice?,
    onSchedule: () -> Unit,
    onEvent: (provider: String) -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                stringResource(Res.string.automations_new),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            schedule?.let {
                ChoiceRow(
                    icon = Icons.Outlined.Schedule,
                    title = stringResource(Res.string.automations_new_schedule),
                    body = it.limit?.let { limit -> stringResource(Res.string.schedules_at_limit, limit) }
                        ?: stringResource(Res.string.automations_new_schedule_body),
                    enabled = it.limit == null,
                    onClick = onSchedule,
                )
            }
            listOf(
                EventProviders.GITHUB to Res.string.event_new_github_body,
                EventProviders.LINEAR to Res.string.event_new_linear_body,
                EventProviders.WEBHOOK to Res.string.event_type_webhook,
            ).forEach { (provider, body) ->
                val offered = connections == null || connections.any { it.provider == provider }
                ChoiceRow(
                    icon = eventIcon("$provider."),
                    title = eventProviderName(provider),
                    body = stringResource(if (offered) body else Res.string.event_new_unavailable),
                    enabled = offered,
                    onClick = { onEvent(provider) },
                )
            }
        }
    }
}

/** A schedule can be created, unless the deployment's [limit] is reached. */
internal class NewScheduleChoice(val limit: Int?)

@Composable
private fun ChoiceRow(icon: ImageVector, title: String, body: String, enabled: Boolean, onClick: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = muted, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else muted)
            Note(body)
        }
    }
}

/** Both sides changed these parts: one choice each, mine to begin with. */
@Composable
internal fun EventMergeDialog(merge: EventMerge, provider: String, onResolve: (theirs: Set<EventDraftPart>) -> Unit) {
    var theirs by remember(merge) { mutableStateOf(emptySet<EventDraftPart>()) }
    AdaptiveAlertDialog(
        // Only Continue closes it: leaving would lose the question, not the changes.
        onDismissRequest = {},
        title = { Text(stringResource(Res.string.event_merge_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(Res.string.event_merge_body))
                merge.clashes.forEach { part ->
                    Column(Modifier.selectableGroup()) {
                        Text(eventPartLabel(part), style = MaterialTheme.typography.labelLarge)
                        MergeOption(
                            text = stringResource(Res.string.event_merge_mine, eventPartValue(part, merge.draft, provider)),
                            selected = part !in theirs,
                            onClick = { theirs = theirs - part },
                        )
                        MergeOption(
                            text = stringResource(Res.string.event_merge_theirs, eventPartValue(part, merge.theirs, provider)),
                            selected = part in theirs,
                            onClick = { theirs = theirs + part },
                        )
                    }
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(onClick = { onResolve(theirs) }) { Text(stringResource(Res.string.event_merge_continue)) }
        },
    )
}

@Composable
private fun MergeOption(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        AdaptiveRadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun eventPartLabel(part: EventDraftPart): String = stringResource(
    when (part) {
        EventDraftPart.EVENTS -> Res.string.event_editor_events
        EventDraftPart.ACTORS -> Res.string.event_editor_actors
        EventDraftPart.BOTS -> Res.string.event_editor_bots
        EventDraftPart.LIMITS -> Res.string.event_editor_limits
        EventDraftPart.PROMPT -> Res.string.event_field_instructions
    },
)

@Composable
private fun eventPartValue(part: EventDraftPart, draft: EventDraft, provider: String): String = when (part) {
    EventDraftPart.EVENTS -> eventTitle(draft.events)
    EventDraftPart.ACTORS -> eventActorsLabel(draft.actors, provider)
    EventDraftPart.BOTS -> stringResource(if (draft.bots) Res.string.event_bots_allowed else Res.string.event_bots_ignored)
    EventDraftPart.LIMITS -> draft.limits.limits()
        .map { (label, values) -> "${stringResource(label)}: ${values.joinToString(", ")}" }
        .joinToString(" · ")
        .ifEmpty { stringResource(Res.string.event_limits_none) }
    EventDraftPart.PROMPT -> draft.prompt
}

/** What the saved rules make of a made-up event. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EventTestSheet(automation: EventSubscription, test: EventTestState, onTest: (type: String) -> Unit, onDismiss: () -> Unit) {
    AdaptiveModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                Text(stringResource(Res.string.event_test), style = MaterialTheme.typography.titleLarge)
                Note(stringResource(Res.string.event_test_note))
            }
            AdaptiveDropdownField(
                value = eventTypeLabel(test.type),
                label = stringResource(Res.string.event_test_event),
                enabled = automation.events.size > 1,
                modifier = Modifier.fillMaxWidth(),
            ) {
                automation.events.forEach { type ->
                    Option(text = eventTypeLabel(type), onClick = { onTest(type) }, selected = type == test.type)
                }
            }
            when {
                test.result != null -> TestResult(
                    result = test.result,
                    // A webhook's events name nobody.
                    checksPeople = !test.type.startsWith("${EventProviders.WEBHOOK}.") && !(test.result.actorChecked && automation.bots),
                )
                test.failed -> Column {
                    Text(
                        stringResource(Res.string.event_test_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                    AdaptiveTextButton(onClick = { onTest(test.type) }) { Text(stringResource(Res.string.schedule_consent_retry)) }
                }
                else -> AdaptiveCircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun ColumnScope.TestResult(result: EventTestResult, checksPeople: Boolean) {
    val colors = statusColors()
    // The sample leaves out most of what a condition reads, so failing one says nothing about a real event.
    val cantTell = result.reason == "condition"
    val (text, color) = when {
        cantTell -> Res.string.event_test_condition to colors.warning
        !result.matched -> Res.string.event_test_skipped to colors.warning
        result.target == "following" -> Res.string.event_test_following to colors.success
        else -> Res.string.event_test_matched to colors.success
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(text), style = MaterialTheme.typography.titleSmall, color = color)
        result.reason?.takeUnless { cantTell }?.let { Note(eventSkipLabel(it)) }
        if (checksPeople && (result.matched || cantTell)) Note(stringResource(Res.string.event_test_unchecked))
    }
    Text(stringResource(Res.string.event_test_input), style = MaterialTheme.typography.labelLarge)
    AdaptiveCard(Modifier.fillMaxWidth()) {
        SelectionContainer { Text(result.input, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp)) }
    }
}
