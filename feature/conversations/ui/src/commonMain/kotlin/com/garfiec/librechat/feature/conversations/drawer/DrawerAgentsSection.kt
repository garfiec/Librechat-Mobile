package com.garfiec.librechat.feature.conversations.drawer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.AgentPinTarget
import com.garfiec.librechat.core.ui.components.InitialTile
import com.garfiec.librechat.core.ui.components.LocalAddAgentToHomeScreen
import com.garfiec.librechat.core.ui.components.LocalServerUrl
import com.garfiec.librechat.core.ui.components.adaptiveSelectedRowColor
import com.garfiec.librechat.core.ui.resources.agent_add_to_home_screen
import com.garfiec.librechat.core.ui.resources.agent_browse_all
import com.garfiec.librechat.core.ui.resources.agent_clear_default
import com.garfiec.librechat.core.ui.resources.agent_set_default
import com.garfiec.librechat.core.ui.resources.agent_start_new_chat
import com.garfiec.librechat.core.ui.resources.agent_view_details
import com.garfiec.librechat.feature.conversations.resources.Res
import com.garfiec.librechat.feature.conversations.resources.agents
import com.garfiec.librechat.feature.conversations.resources.remove_favorite
import com.garfiec.librechat.feature.conversations.resources.show_less
import com.garfiec.librechat.feature.conversations.resources.show_more
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.core.ui.resources.Res as CoreRes

/** Display data for one starred agent row in the drawer's collapsible Agents section. */
@Immutable
data class DrawerAgentDisplayData(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
    val isDefault: Boolean = false,
)

/** State of the drawer's collapsible Starred Agents section. Empty [agents] takes 0dp. */
@Immutable
data class DrawerAgentsUiState(
    val agents: List<DrawerAgentDisplayData> = emptyList(),
    val collapsed: Boolean = false,
    val activeAgentId: String? = null,
)

private const val DRAWER_AGENTS_PREVIEW_COUNT = 4
private val DrawerAgentRowShape = RoundedCornerShape(8.dp)

/**
 * Renders the collapsible Starred Agents section inside the drawer's main scrollable [LazyColumn],
 * right above pinned chats. Renders nothing (0dp) when [state.agents] is empty, while searching, or
 * while filters are active.
 */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("LongParameterList") // one callback per row action; the drawer host wires each directly
internal fun LazyListScope.drawerAgentsSection(
    state: DrawerAgentsUiState,
    glass: Boolean,
    showBrowse: Boolean,
    onAgentClick: (String) -> Unit,
    onAgentDetailsClick: (String) -> Unit,
    onBrowseAgents: () -> Unit,
    onToggleCollapse: () -> Unit,
    onToggleDefaultAgent: (String) -> Unit,
    onUnstarAgent: (String) -> Unit,
) {
    if (state.agents.isEmpty()) return

    item(key = "drawer_agents_section", contentType = "drawer_agents") {
        var showAll by rememberSaveable { mutableStateOf(false) }
        var menuAgentId by remember { mutableStateOf<String?>(null) }

        Column(modifier = Modifier.fillMaxWidth()) {
            DrawerAgentsHeader(
                count = state.agents.size,
                collapsed = state.collapsed,
                glass = glass,
                showBrowse = showBrowse,
                onToggleCollapse = onToggleCollapse,
                onBrowseAgents = onBrowseAgents,
            )

            AnimatedVisibility(
                visible = !state.collapsed,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val visible = if (showAll) state.agents else state.agents.take(DRAWER_AGENTS_PREVIEW_COUNT)
                    visible.forEach { agent ->
                        DrawerAgentRow(
                            agent = agent,
                            isActive = agent.id == state.activeAgentId,
                            menuExpanded = menuAgentId == agent.id,
                            onClick = { onAgentClick(agent.id) },
                            onLongClick = { menuAgentId = agent.id },
                            onDismissMenu = { menuAgentId = null },
                            onViewDetails = {
                                menuAgentId = null
                                onAgentDetailsClick(agent.id)
                            },
                            onToggleDefault = {
                                menuAgentId = null
                                onToggleDefaultAgent(agent.id)
                            },
                            onUnstar = {
                                menuAgentId = null
                                onUnstarAgent(agent.id)
                            },
                        )
                    }

                    if (state.agents.size > DRAWER_AGENTS_PREVIEW_COUNT) {
                        AdaptiveTextButton(
                            onClick = { showAll = !showAll },
                            modifier = Modifier.padding(horizontal = 8.dp),
                        ) {
                            Text(
                                text = stringResource(if (showAll) Res.string.show_less else Res.string.show_more),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }

            AdaptiveDivider(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

@Composable
private fun DrawerAgentsHeader(
    count: Int,
    collapsed: Boolean,
    glass: Boolean,
    showBrowse: Boolean,
    onToggleCollapse: () -> Unit,
    onBrowseAgents: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (glass) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(start = 12.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(DrawerAgentRowShape)
                .combinedClickable(role = Role.Button, onClick = onToggleCollapse)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (collapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Default.SmartToy,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (collapsed) "${stringResource(Res.string.agents)} · $count" else stringResource(Res.string.agents),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showBrowse) {
            AdaptiveTextButton(onClick = onBrowseAgents) {
                Text(
                    text = stringResource(CoreRes.string.agent_browse_all),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerAgentRow(
    agent: DrawerAgentDisplayData,
    isActive: Boolean,
    menuExpanded: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDismissMenu: () -> Unit,
    onViewDetails: () -> Unit,
    onToggleDefault: () -> Unit,
    onUnstar: () -> Unit,
) {
    val addToHomeScreen = LocalAddAgentToHomeScreen.current
    val resolvedAvatarUrl = resolveAvatarUrl(agent.avatarUrl, LocalServerUrl.current.orEmpty())
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clip(DrawerAgentRowShape)
                .then(if (isActive) Modifier.background(adaptiveSelectedRowColor, DrawerAgentRowShape) else Modifier)
                .combinedClickable(
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InitialTile(
                seed = agent.id,
                label = agent.name,
                imageUrl = resolvedAvatarUrl,
                size = 24.dp,
                modifier = Modifier.clip(CircleShape),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = agent.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (agent.isDefault) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }

        AdaptiveDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = onDismissMenu,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(CoreRes.string.agent_start_new_chat)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Chat, contentDescription = null) },
                onClick = {
                    onDismissMenu()
                    onClick()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(CoreRes.string.agent_view_details)) },
                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                onClick = onViewDetails,
            )
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (agent.isDefault) CoreRes.string.agent_clear_default else CoreRes.string.agent_set_default,
                        ),
                    )
                },
                leadingIcon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                onClick = onToggleDefault,
            )
            if (addToHomeScreen != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(CoreRes.string.agent_add_to_home_screen)) },
                    leadingIcon = { Icon(Icons.Outlined.AddToHomeScreen, contentDescription = null) },
                    onClick = {
                        onDismissMenu()
                        addToHomeScreen(
                            AgentPinTarget(
                                agentId = agent.id,
                                name = agent.name,
                                avatarUrl = resolvedAvatarUrl,
                            ),
                        )
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.remove_favorite)) },
                leadingIcon = { Icon(Icons.Default.Star, contentDescription = null) },
                onClick = onUnstar,
            )
        }
    }
}
