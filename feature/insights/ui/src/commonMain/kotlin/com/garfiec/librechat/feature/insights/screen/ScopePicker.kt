package com.garfiec.librechat.feature.insights.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.insights.InsightsAgent
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.garfiec.librechat.core.ui.components.AdaptiveAssistChip
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.feature.insights.resources.Res
import com.garfiec.librechat.feature.insights.resources.insights_no_agents
import com.garfiec.librechat.feature.insights.resources.insights_scope_agents
import com.garfiec.librechat.feature.insights.resources.insights_scope_all
import com.garfiec.librechat.feature.insights.resources.insights_scope_title
import com.garfiec.librechat.feature.insights.resources.insights_search_agents
import com.garfiec.librechat.feature.insights.viewmodel.InsightsFocus
import org.jetbrains.compose.resources.stringResource

/**
 * What the figures cover, and the way to change it. Plain text for someone who reads a single agent,
 * and nothing where there is no choice to name.
 */
@Composable
internal fun ScopePicker(
    scopes: List<String>,
    agents: List<InsightsAgent>,
    focus: InsightsFocus?,
    onSelect: (InsightsFocus) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (agents.isEmpty() || focus == null) return
    if (InsightsScope.ALL !in scopes && agents.size == 1) {
        Text(
            agents.single().name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.padding(vertical = 8.dp),
        )
        return
    }
    var open by remember { mutableStateOf(false) }
    val picked = agents.firstOrNull { it.id == focus.agentId }
    AdaptiveAssistChip(
        onClick = { open = true },
        label = { Text(picked?.name ?: scopeLabel(focus.scope), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
        modifier = modifier,
    )
    if (open) {
        ScopeSheet(
            scopes = scopes,
            agents = agents,
            focus = focus,
            onSelect = {
                open = false
                onSelect(it)
            },
            onDismiss = { open = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScopeSheet(
    scopes: List<String>,
    agents: List<InsightsAgent>,
    focus: InsightsFocus,
    onSelect: (InsightsFocus) -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveModalBottomSheet(
        modifier = Modifier.clearFocusOnTap(),
        onDismissRequest = onDismiss,
        dragHandle = { LowProfileDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        ScopeSheetContent(scopes, agents, focus, onSelect)
    }
}

@Composable
internal fun ScopeSheetContent(
    scopes: List<String>,
    agents: List<InsightsAgent>,
    focus: InsightsFocus,
    onSelect: (InsightsFocus) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val matches = remember(query, agents) { agents.filter { it.name.contains(query.trim(), ignoreCase = true) } }
    // Two agents may share a name; the end of the id tells them apart.
    val shared = remember(agents) { agents.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys }
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 16.dp),
    ) {
        Text(
            stringResource(Res.string.insights_scope_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        if (agents.size > SEARCH_FROM) {
            AdaptiveOutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(Res.string.insights_search_agents)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        LazyColumn(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            if (query.isBlank()) {
                items(scopes, key = { "scope:$it" }) { scope ->
                    val choice = InsightsFocus(scope)
                    ScopeRow(scopeLabel(scope), selected = choice == focus) { onSelect(choice) }
                }
            }
            items(matches, key = { "agent:${it.id}" }) { agent ->
                val name = if (agent.name in shared) "${agent.name} (${agent.id.takeLast(ID_TAIL)})" else agent.name
                ScopeRow(name, selected = agent.id == focus.agentId) {
                    onSelect(InsightsFocus(InsightsScope.AGENTS, agent.id))
                }
            }
            if (matches.isEmpty()) {
                item(key = "none") {
                    Text(
                        stringResource(Res.string.insights_no_agents),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ScopeRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun scopeLabel(scope: String): String =
    stringResource(if (scope == InsightsScope.ALL) Res.string.insights_scope_all else Res.string.insights_scope_agents)

private const val SEARCH_FROM = 6
private const val ID_TAIL = 6
