package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.media.resolveAvatarUrl
import com.garfiec.librechat.core.ui.components.InitialTile
import com.garfiec.librechat.core.ui.components.scrollFadingEdges
import com.garfiec.librechat.core.ui.glass.GlassControlColors
import com.garfiec.librechat.core.ui.resources.agent_all_chip
import com.garfiec.librechat.core.ui.theme.isLiquidGlass
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.core.ui.resources.Res as CoreRes

/** Lightweight display snapshot for a chip in [LandingQuickAgentRail] or [LandingAgentMentionPopup]. */
@Immutable
internal data class QuickAgentChipData(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
    val model: String? = null,
    val isStarred: Boolean = false,
)

private val RailChipHeight = 36.dp
private val RailChipMaxWidth = 148.dp
private val MentionCardShape = RoundedCornerShape(16.dp)
private const val MAX_MENTION_SUGGESTIONS = 5

/**
 * Slim bottom-thumb-zone capsule rail of the user's starred agents docked directly above the
 * composer on an empty new-chat landing. Takes 0dp when [agents] is empty or [visible] is false.
 */
@Composable
internal fun LandingQuickAgentRail(
    agents: List<QuickAgentChipData>,
    selectedAgentId: String?,
    visible: Boolean,
    onSelectAgent: (String) -> Unit,
    onDeselectAgent: () -> Unit,
    onBrowseAgents: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible && agents.isNotEmpty(),
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier,
    ) {
        val glass = isLiquidGlass
        val scrollState = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .scrollFadingEdges(scrollState, Orientation.Horizontal)
                .horizontalScroll(scrollState)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            agents.forEach { agent ->
                val selected = agent.id == selectedAgentId
                QuickAgentChip(
                    agent = agent,
                    selected = selected,
                    glass = glass,
                    onClick = {
                        if (selected) onDeselectAgent() else onSelectAgent(agent.id)
                    },
                )
            }
            if (onBrowseAgents != null) {
                BrowseAllAgentsChip(glass = glass, onClick = onBrowseAgents)
            }
        }
    }
}

@Composable
private fun QuickAgentChip(
    agent: QuickAgentChipData,
    selected: Boolean,
    glass: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = when {
        selected && glass -> GlassControlColors.tint
        selected -> MaterialTheme.colorScheme.secondaryContainer
        glass -> GlassControlColors.fill
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }
    val contentColor = when {
        selected && glass -> GlassControlColors.onTint
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    val border = if (!selected && !glass) {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    } else {
        null
    }

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        border = border,
        modifier = Modifier
            .height(RailChipHeight)
            .widthIn(max = RailChipMaxWidth),
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            InitialTile(
                seed = agent.id,
                label = agent.name,
                imageUrl = agent.avatarUrl,
                size = 22.dp,
                modifier = Modifier.clip(CircleShape),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = agent.name,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun BrowseAllAgentsChip(
    glass: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (glass) GlassControlColors.fill else MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = if (!glass) BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        modifier = Modifier.height(RailChipHeight),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(CoreRes.string.agent_all_chip),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        }
    }
}

/**
 * Compact `@agent` autocomplete popup shown above the composer on an empty new chat when the user
 * types a leading `@` token. Starred agents rank first, followed by fuzzy substring matches.
 */
@Composable
internal fun LandingAgentMentionPopup(
    inputText: String,
    agents: List<Agent>,
    favoriteAgentIds: Set<String>,
    serverUrl: String,
    visible: Boolean,
    onSelectAgent: (agentId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val query = remember(inputText) { parseLeadingAgentMention(inputText) }
    val matches = remember(query, agents, favoriteAgentIds, serverUrl) {
        if (query == null) {
            emptyList()
        } else {
            agents.asSequence()
                .mapNotNull { agent ->
                    val name = agent.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    if (query.isNotEmpty() && !name.contains(query, ignoreCase = true)) return@mapNotNull null
                    QuickAgentChipData(
                        id = agent.id,
                        name = name,
                        avatarUrl = resolveAvatarUrl(agent.avatarUrl, serverUrl),
                        model = agent.model,
                        isStarred = agent.id in favoriteAgentIds,
                    )
                }
                .sortedWith(
                    compareByDescending<QuickAgentChipData> { it.isStarred }
                        .thenByDescending { query.isNotEmpty() && it.name.startsWith(query, ignoreCase = true) }
                        .thenBy { it.name.lowercase() },
                )
                .take(MAX_MENTION_SUGGESTIONS)
                .toList()
        }
    }

    AnimatedVisibility(
        visible = visible && query != null && matches.isNotEmpty(),
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = modifier,
    ) {
        Surface(
            shape = MentionCardShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                matches.forEach { agent ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onSelectAgent(agent.id) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        InitialTile(
                            seed = agent.id,
                            label = agent.name,
                            imageUrl = agent.avatarUrl,
                            size = 24.dp,
                            modifier = Modifier.clip(CircleShape),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = agent.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        agent.model?.takeIf { it.isNotBlank() }?.let { model ->
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = model,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 120.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Extracts the active `@query` when [inputText] is a single leading `@`-prefixed token (no spaces
 * yet), returning `null` once the user types past it or clears `@`.
 */
internal fun parseLeadingAgentMention(inputText: String): String? {
    if (!inputText.startsWith("@")) return null
    val rest = inputText.substring(1)
    if (rest.contains('\n') || rest.contains('\r') || rest.length > 64) return null
    return rest
}

/** Resolves the starred agents to display in [LandingQuickAgentRail], ordered MRU-first. */
internal fun starredQuickAgentsOf(
    agents: List<Agent>,
    favoriteAgentIds: Set<String>,
    serverUrl: String,
    recentAgentIds: List<String> = emptyList(),
): List<QuickAgentChipData> {
    if (favoriteAgentIds.isEmpty()) return emptyList()
    val mruRank = recentAgentIds.withIndex().associate { (idx, id) -> id to idx }
    return agents.mapNotNull { agent ->
        if (agent.id !in favoriteAgentIds) return@mapNotNull null
        val name = agent.name?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        QuickAgentChipData(
            id = agent.id,
            name = name,
            avatarUrl = resolveAvatarUrl(agent.avatarUrl, serverUrl),
            model = agent.model,
            isStarred = true,
        )
    }.sortedBy { mruRank[it.id] ?: Int.MAX_VALUE }
}
