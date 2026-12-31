package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventLimit
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.grant.RunGrantActions
import com.garfiec.librechat.core.ui.grant.RunGrantCopy
import com.garfiec.librechat.core.ui.grant.RunGrantSheet
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.schedules.components.eventAttentionAction
import com.garfiec.librechat.feature.schedules.components.eventAttentionLabel
import com.garfiec.librechat.feature.schedules.components.eventAutomationTitle
import com.garfiec.librechat.feature.schedules.components.eventIcon
import com.garfiec.librechat.feature.schedules.components.limits
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_access_nothing
import com.garfiec.librechat.feature.schedules.resources.event_grant_boundary
import com.garfiec.librechat.feature.schedules.resources.event_grant_confirmed
import com.garfiec.librechat.feature.schedules.resources.event_paused_by_you
import com.garfiec.librechat.feature.schedules.resources.event_tools_changed
import com.garfiec.librechat.feature.schedules.resources.event_tools_not_allowed
import com.garfiec.librechat.feature.schedules.resources.schedule_tool_access
import com.garfiec.librechat.feature.schedules.viewmodel.EventAttention
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationRow
import org.jetbrains.compose.resources.stringResource

/** What the list and an automation's page ask about event automations; the stateful screens bind them. */
class EventAutomationActions(
    val onOpen: (id: String) -> Unit = {},
    val onSetEnabled: (EventSubscription, Boolean) -> Unit = { _, _ -> },
    val onDelete: (EventSubscription) -> Unit = {},
    val onOpenGrant: (EventSubscription, title: String) -> Unit = { _, _ -> },
    val onRetry: () -> Unit = {},
    /** A new one on one of a provider's connections. */
    val onCreate: (provider: String) -> Unit = {},
    val onEdit: (id: String) -> Unit = {},
    val onOpenTest: (EventSubscription) -> Unit = {},
    val onTest: (EventSubscription, type: String) -> Unit = { _, _ -> },
    val onCloseTest: () -> Unit = {},
    val onRunNow: (EventSubscription) -> Unit = {},
    val grant: RunGrantActions = RunGrantActions(),
)

@Composable
internal fun EventAutomationCard(row: EventAutomationRow, canWrite: Boolean, isBusy: Boolean, actions: EventAutomationActions) {
    val automation = row.automation
    val title = eventAutomationTitle(automation)
    AdaptiveCard(onClick = { actions.onOpen(automation.id) }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    eventIcon(automation.events.firstOrNull()),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.size(12.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                EventAutomationSwitch(automation, title, canWrite, isBusy, actions)
            }
            val limits = automation.filters.limits().flatMap { (_, values) -> values }
            // A repository's name already starts with the account.
            val account = row.connection?.account?.takeIf { it.isNotBlank() && automation.filters[EventLimit.REPOSITORIES].isNullOrEmpty() }
            val source = listOfNotNull(account) + limits
            CardLine(source.joinToString(" · "))
            row.agentName?.let { CardLine(it) }
            CardLine(automation.prompt.trim(), maxLines = 2)
            EventAttentionLine(row, title, canWrite, isBusy, actions)
        }
    }
}

@Composable
internal fun EventAutomationSwitch(
    automation: EventSubscription,
    title: String,
    canWrite: Boolean,
    isBusy: Boolean,
    actions: EventAutomationActions,
) {
    if (isBusy) {
        // The switch's height, so the list doesn't move under the next tap.
        Box(Modifier.padding(start = 8.dp).size(width = 52.dp, height = 48.dp), contentAlignment = Alignment.Center) {
            AdaptiveCircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    } else if (canWrite) {
        AdaptiveSwitch(
            checked = automation.isOn,
            onCheckedChange = { actions.onSetEnabled(automation, it) },
            modifier = Modifier.padding(start = 8.dp).semantics { contentDescription = title },
        )
    }
}

/** Why it isn't working, with the one tap that fixes it, or that the user turned it off. */
@Composable
internal fun ColumnScope.EventAttentionLine(
    row: EventAutomationRow,
    title: String,
    canWrite: Boolean,
    isBusy: Boolean,
    actions: EventAutomationActions,
) {
    val automation = row.automation
    val attention = row.attention
    if (attention == null) {
        if (!automation.isOn) CardLine(stringResource(Res.string.event_paused_by_you), maxLines = Int.MAX_VALUE)
        return
    }
    Spacer(Modifier.height(4.dp))
    Text(
        text = eventAttentionLabel(attention, automation),
        style = MaterialTheme.typography.bodySmall,
        color = when (attention) {
            EventAttention.FAILURES, EventAttention.CONNECTION_GONE -> MaterialTheme.colorScheme.error
            else -> statusColors().warning
        },
    )
    val action = eventAttentionAction(attention)
    if (action != null && canWrite) {
        AdaptiveTextButton(
            onClick = {
                if (attention == EventAttention.FAILURES) {
                    actions.onSetEnabled(automation, true)
                } else {
                    actions.onOpenGrant(automation, title)
                }
            },
            enabled = !isBusy,
        ) { Text(stringResource(action)) }
    }
}

@Composable
private fun CardLine(text: String, maxLines: Int = 1) {
    if (text.isEmpty()) return
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** Tool access for an event automation, in the shared sheet (web `EventGrant.tsx`). */
@Composable
internal fun EventGrantSheet(state: RunGrantSheetState, actions: RunGrantActions, skip: String? = null) {
    RunGrantSheet(
        state = state,
        actions = actions,
        copy = RunGrantCopy(
            title = stringResource(Res.string.schedule_tool_access),
            boundary = stringResource(Res.string.event_grant_boundary),
            changed = stringResource(Res.string.event_tools_changed),
            unsupported = stringResource(Res.string.event_access_nothing),
            confirmed = stringResource(Res.string.event_grant_confirmed),
            required = stringResource(Res.string.event_tools_not_allowed),
            skip = skip,
        ),
    )
}
