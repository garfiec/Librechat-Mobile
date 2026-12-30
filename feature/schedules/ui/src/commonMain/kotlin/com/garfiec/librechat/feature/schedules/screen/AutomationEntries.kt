package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.attentionKey
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.feature.schedules.components.eventAutomationTitle
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.automations_clear_search
import com.garfiec.librechat.feature.schedules.resources.automations_events
import com.garfiec.librechat.feature.schedules.resources.automations_needs_attention
import com.garfiec.librechat.feature.schedules.resources.automations_schedules
import com.garfiec.librechat.feature.schedules.resources.automations_search
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationRow
import com.garfiec.librechat.feature.schedules.viewmodel.EventAutomationsUiState
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** A schedule or an event automation, as the one list groups and searches them. */
@Immutable
internal sealed interface AutomationEntry {
    val key: String
    val name: String
    val agentId: String
    val needsAttention: Boolean

    /** What a search reads besides [name] and the agent's name. */
    val details: String

    data class OfSchedule(val schedule: Schedule) : AutomationEntry {
        override val key get() = "schedule:${schedule.id}"
        override val name get() = schedule.name
        override val agentId get() = schedule.agentId
        override val needsAttention get() =
            schedule.attentionKey != null || (!schedule.enabled && schedule.disabledReason != null)
        override val details get() = schedule.prompt
    }

    data class OfEvent(val row: EventAutomationRow, override val name: String) : AutomationEntry {
        override val key get() = "event:${row.automation.id}"
        override val agentId get() = row.automation.agentId
        override val needsAttention get() = row.attention != null
        override val details get() = with(row.automation) {
            (listOfNotNull(prompt, row.connection?.account) + filters.repositories + filters.teams + filters.types).joinToString(" ")
        }
    }
}

internal enum class AutomationSection(val title: StringResource) {
    ATTENTION(Res.string.automations_needs_attention),
    SCHEDULES(Res.string.automations_schedules),
    EVENTS(Res.string.automations_events),
}

@Composable
internal fun automationEntries(schedules: List<Schedule>, events: EventAutomationsUiState): List<AutomationEntry> {
    val eventEntries = if (events.usable) events.rows else emptyList()
    return schedules.map { AutomationEntry.OfSchedule(it) } +
        eventEntries.map { AutomationEntry.OfEvent(it, eventAutomationTitle(it.automation)) }
}

internal fun List<AutomationEntry>.matching(
    query: String,
    agentId: String?,
    agentNames: Map<String, String>,
): List<AutomationEntry> {
    val text = query.trim()
    return filter { entry ->
        (agentId == null || entry.agentId == agentId) &&
            (
                text.isEmpty() ||
                    listOf(entry.name, entry.details, agentNames[entry.agentId].orEmpty()).any { it.contains(text, ignoreCase = true) }
                )
    }
}

/** What needs the user first, then each kind; empty sections are left out. */
internal fun List<AutomationEntry>.sections(): List<Pair<AutomationSection, List<AutomationEntry>>> =
    groupBy { entry ->
        when {
            entry.needsAttention -> AutomationSection.ATTENTION
            entry is AutomationEntry.OfSchedule -> AutomationSection.SCHEDULES
            else -> AutomationSection.EVENTS
        }
    }.entries.sortedBy { it.key }.map { it.key to it.value }

/** Search, and one chip per agent when there is more than one to tell apart. */
@Composable
internal fun FindAutomation(
    query: String,
    onQueryChange: (String) -> Unit,
    agents: List<Pair<String, String>>,
    agentId: String?,
    onAgentChange: (String?) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AdaptiveOutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(Res.string.automations_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (query.isEmpty()) {
                null
            } else {
                {
                    AdaptiveIconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.automations_clear_search))
                    }
                }
            },
            singleLine = true,
        )
        if (agents.size > 1) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            ) {
                agents.forEach { (id, name) ->
                    AdaptiveFilterChip(
                        selected = id == agentId,
                        onClick = { onAgentChange(id.takeIf { it != agentId }) },
                        label = { Text(name) },
                    )
                }
            }
        }
    }
}
