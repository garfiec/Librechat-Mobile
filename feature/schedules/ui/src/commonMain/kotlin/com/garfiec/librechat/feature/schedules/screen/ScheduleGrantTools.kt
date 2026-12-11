package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.schedule.MCP_ALL
import com.garfiec.librechat.core.model.schedule.MCP_DELIMITER
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.ui.components.AdaptiveCheckbox
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_allow_all
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_allowed
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_ask_first
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_ask_note
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_ask_unavailable
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_asking
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_changed_tools
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_everything
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_everything_allowed
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_everything_note
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_none_selected
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_other_allowed
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_other_tools
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_server_every
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_tool_changed
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_tool_code
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_tool_files
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_tool_on_server
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_tool_skills
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_tool_web
import com.garfiec.librechat.feature.schedules.resources.schedule_consent_tools_on_server
import com.garfiec.librechat.feature.schedules.viewmodel.GrantChoice
import org.jetbrains.compose.resources.stringResource

/**
 * The servers and tools of one run-grant offer as boxes to tick (0.8.10-rc1, web `GrantTools`):
 * the whole agent where the offer allows it, else each MCP tool by server, an "Ask me first" box per
 * allowed tool where a run can pause, and the agents' other tools.
 */
@Composable
internal fun GrantToolsChoice(
    view: ScheduleMcpConsentView,
    choice: GrantChoice,
    enabled: Boolean,
    onChange: (GrantChoice) -> Unit,
) {
    val standing = view.offer?.everything == true
    val canAsk = view.approval
    val note = MaterialTheme.typography.bodySmall
    val noteColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!canAsk && choice.asking.values.any { it.isNotEmpty() }) {
            Text(stringResource(Res.string.schedule_consent_ask_unavailable), style = note, color = statusColors().warning)
        }
        if (standing) {
            CheckboxRow(checked = choice.everything, enabled = enabled, onChange = { onChange(choice.withEverything(it)) }) {
                Column {
                    Text(stringResource(Res.string.schedule_consent_everything), style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(Res.string.schedule_consent_everything_note), style = note, color = noteColor)
                }
            }
        } else {
            AdaptiveOutlinedButton(onClick = { onChange(choice.allowingEverything(view)) }, enabled = enabled) {
                Text(stringResource(Res.string.schedule_consent_allow_all))
            }
        }
        if (choice.everything) return@Column
        val askable = view.targets.any { target -> GrantChoice.offeredTools(target).any { it != MCP_ALL } }
        if (canAsk && askable) Text(stringResource(Res.string.schedule_consent_ask_note), style = note, color = noteColor)
        view.targets.forEach { target ->
            val server = target.resource.serverName
            ConsentTargetCard(target, showsSelections = false) {
                ServerToolsChoice(
                    server = server,
                    offered = GrantChoice.offeredTools(target),
                    ticked = choice.allow[server].orEmpty(),
                    changed = view.changed[server].orEmpty(),
                    asking = choice.asking[server].orEmpty(),
                    // Where a run can't pause, only the stored questions can be kept or dropped.
                    askable = if (canAsk) GrantChoice.offeredTools(target) else view.asking[server].orEmpty(),
                    enabled = enabled,
                    onTick = { tool, ticked -> onChange(choice.withTool(view, server, tool, ticked)) },
                    onAsk = { tool, asks -> onChange(choice.withAsking(server, tool, asks)) },
                )
            }
        }
        if (view.tools.offered.isNotEmpty()) {
            Text(stringResource(Res.string.schedule_consent_other_tools), style = MaterialTheme.typography.labelLarge)
            view.tools.offered.forEach { tool ->
                CheckboxRow(checked = tool in choice.other, enabled = enabled, onChange = { onChange(choice.withOther(tool, it)) }) {
                    Text(otherToolLabel(tool, view.tools.servers), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (!choice.allowsSomething) {
            Text(stringResource(Res.string.schedule_consent_none_selected), style = note, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** What the stored grant allows, for a viewer who can't confirm. */
@Composable
internal fun GrantToolsSummary(view: ScheduleMcpConsentView) {
    val note = MaterialTheme.typography.bodySmall
    val noteColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (view.everything) Text(stringResource(Res.string.schedule_consent_everything_allowed), style = note, color = noteColor)
        view.targets.forEach { target ->
            val server = target.resource.serverName
            ConsentTargetCard(target, showsSelections = false) {
                val allowed = view.allowed[server].orEmpty()
                if (!view.everything && allowed.isNotEmpty()) {
                    val names = allowed.map { if (it == MCP_ALL) stringResource(Res.string.schedule_consent_server_every, server) else it }
                    Text(stringResource(Res.string.schedule_consent_allowed, names.joinToString(", ")), style = note, color = noteColor)
                }
                view.asking[server]?.takeIf { it.isNotEmpty() }?.let {
                    Text(stringResource(Res.string.schedule_consent_asking, it.joinToString(", ")), style = note, color = noteColor)
                }
                view.changed[server]?.takeIf { it.isNotEmpty() }?.let {
                    Text(
                        text = stringResource(Res.string.schedule_consent_changed_tools, it.joinToString(", ")),
                        style = note,
                        color = statusColors().warning,
                    )
                }
            }
        }
        if (view.tools.allowed.isNotEmpty()) {
            val labels = view.tools.allowed.map { otherToolLabel(it, view.tools.servers) }
            Text(stringResource(Res.string.schedule_consent_other_allowed, labels.joinToString(", ")), style = note, color = noteColor)
        }
    }
}

/** One server's tools: a box for the whole server first, then one per named tool. Unchecked is refused. */
@Composable
private fun ServerToolsChoice(
    server: String,
    offered: List<String>,
    ticked: List<String>,
    changed: List<String>,
    asking: List<String>,
    askable: List<String>,
    enabled: Boolean,
    onTick: (tool: String, ticked: Boolean) -> Unit,
    onAsk: (tool: String, asks: Boolean) -> Unit,
) {
    val covered = MCP_ALL in ticked
    val note = MaterialTheme.typography.bodySmall
    Column(Modifier.padding(top = 4.dp)) {
        // The whole server is an item of its own, listed first.
        offered.sortedBy { it != MCP_ALL }.forEach { tool ->
            val isWhole = tool == MCP_ALL
            CheckboxRow(
                checked = tool in ticked,
                enabled = enabled && (isWhole || !covered),
                onChange = { onTick(tool, it) },
            ) {
                Text(
                    text = if (isWhole) stringResource(Res.string.schedule_consent_server_every, server) else tool,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (tool in changed && tool !in ticked) {
                Text(
                    text = stringResource(Res.string.schedule_consent_tool_changed),
                    style = note,
                    color = statusColors().warning,
                    modifier = Modifier.padding(start = CHECKBOX_INSET),
                )
            }
            if (!isWhole && tool in askable && (tool in ticked || tool in asking)) {
                CheckboxRow(
                    checked = tool in asking,
                    enabled = enabled,
                    onChange = { onAsk(tool, it) },
                    modifier = Modifier.padding(start = CHECKBOX_INSET),
                ) {
                    Text(stringResource(Res.string.schedule_consent_ask_first), style = note)
                }
            }
        }
    }
}

@Composable
private fun CheckboxRow(
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
    ) {
        AdaptiveCheckbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        content()
    }
}

/**
 * A tool that is not an MCP tool by name, or an MCP key on a server the operator declared nothing
 * for. Its server name may contain the delimiter, so the key is read against [servers] first.
 */
@Composable
private fun otherToolLabel(tool: String, servers: List<String>): String {
    when (tool) {
        "execute_code" -> return stringResource(Res.string.schedule_consent_tool_code)
        "web_search" -> return stringResource(Res.string.schedule_consent_tool_web)
        "file_search" -> return stringResource(Res.string.schedule_consent_tool_files)
        "skills" -> return stringResource(Res.string.schedule_consent_tool_skills)
    }
    val server = servers.sortedByDescending { it.length }
        .firstOrNull { tool.endsWith(MCP_DELIMITER + it) && tool.length > (MCP_DELIMITER + it).length }
        ?: tool.substringAfterLast(MCP_DELIMITER, "").takeIf { it.isNotEmpty() && tool.lastIndexOf(MCP_DELIMITER) > 0 }
        ?: return tool
    val name = tool.removeSuffix(MCP_DELIMITER + server)
    return if (name == MCP_ALL) {
        stringResource(Res.string.schedule_consent_tools_on_server, server)
    } else {
        stringResource(Res.string.schedule_consent_tool_on_server, name, server)
    }
}

private val CHECKBOX_INSET = 40.dp
