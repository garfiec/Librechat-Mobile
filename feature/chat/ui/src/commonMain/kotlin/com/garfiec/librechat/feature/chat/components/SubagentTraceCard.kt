package com.garfiec.librechat.feature.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.EndpointAvatar
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_collapse
import com.garfiec.librechat.feature.chat.resources.cd_collapse_subagent
import com.garfiec.librechat.feature.chat.resources.cd_expand
import com.garfiec.librechat.feature.chat.resources.cd_expand_subagent
import com.garfiec.librechat.feature.chat.resources.subagent_activity_dropped
import com.garfiec.librechat.feature.chat.resources.subagent_card_briefing
import com.garfiec.librechat.feature.chat.resources.subagent_card_cancelled
import com.garfiec.librechat.feature.chat.resources.subagent_card_complete
import com.garfiec.librechat.feature.chat.resources.subagent_card_failed
import com.garfiec.librechat.feature.chat.resources.subagent_card_running
import com.garfiec.librechat.feature.chat.resources.subagent_card_starting
import com.garfiec.librechat.feature.chat.resources.subagent_card_starting_one
import com.garfiec.librechat.feature.chat.resources.subagent_threads_open
import com.garfiec.librechat.feature.chat.util.steerText
import com.garfiec.librechat.feature.chat.viewmodel.SubagentTrace
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The parts a trace card renders, in its reload precedence order: persisted content is
 * authoritative over any live buffer.
 *
 * Shared with [ToolCallDispatcher], which walks the same run for the tool-call ids it has to hoist
 * — resolve it twice by hand and the two drift into hoisting one run's ids while rendering another's.
 */
internal fun subagentTraceParts(
    persistedParts: List<MessageContentPart>?,
    liveTrace: SubagentTrace?,
): List<MessageContentPart> =
    persistedParts?.takeIf { it.isNotEmpty() } ?: liveTrace?.parts.orEmpty()

/**
 * Collapsible card rendering a child agent's run (v0.8.6 subagents). Mirrors the
 * thinking/summary cards: a tappable header with the subagent's name + a live
 * ticker (phase), an in-progress spinner until the run resolves, and an
 * expandable body that renders the child's nested content parts (reasoning /
 * tool calls / text) using the shared [ContentPartDispatcher].
 *
 * Two sources, in precedence order:
 *  - [persistedParts]: the authoritative `AgentToolCall.subagentContent` from a
 *    reloaded message. Always preferred when present.
 *  - [liveTrace]: the live buffer folded from `on_subagent_update` SSE events
 *    while streaming. Used only when no persisted content exists yet.
 *
 * Depth is capped at 1: nested parts are rendered with `allowSubagentCard=false`
 * so a subagent tool_call inside a subagent never recurses into another trace
 * card (it falls back to the generic tool-call card).
 *
 * **Nested parts render with `hideAttachments`; the files they produced are the caller's to place.**
 * [ToolCallDispatcher] hoists the whole subtree's output to a sibling below this card (or hands the
 * ids to the enclosing activity group). Dropping the flag here renders those files twice; dropping
 * the hoist renders them nowhere.
 */
@Composable
internal fun SubagentTraceCard(
    persistedParts: List<MessageContentPart>?,
    liveTrace: SubagentTrace?,
    modifier: Modifier = Modifier,
    baseUrl: String = "",
    attachments: List<Attachment> = emptyList(),
    showImageDescriptions: Boolean = true,
    /**
     * The `subagent` tool_call this card renders, used to jump straight to the child's own thread
     * in the viewer. NOT a `threadId` — that exists only in the parent index — so the viewer
     * fetches the index and resolves the join itself.
     */
    parentToolCallId: String? = null,
    // Scopes this card's expand state and its nested parts'. Unscoped, every subagent card's
    // first nested part shared one key — the lazy item's SaveableStateHolder is keyed by
    // conversation slot, so expansion bled between unrelated cards.
    stateKey: String = "",
    /** The `subagent` call itself: its identity, arguments and closed status lead the header. */
    toolCall: AgentToolCall? = null,
    /** Whether the call has returned, which decides the status until a live trace exists; false while it streams. */
    callComplete: Boolean = true,
    /** The parent is still writing the call's arguments (`ActiveToolCall.isPreparing`): the brief isn't sent yet. */
    briefing: Boolean = false,
) {
    val parts = subagentTraceParts(persistedParts, liveTrace)
    val isComplete = persistedParts != null || (liveTrace?.isComplete ?: callComplete)
    val digest = remember(parts, isComplete) { subagentCallDigest(parts, settled = isComplete) }
    val localeTag = LocalDateTimeFormat.current.localeTag
    val duration = toolCall?.elapsedMs?.takeIf { isComplete }?.let { formatTraceDuration(it, localeTag) }
    val agentNames = LocalAgentNames.current
    val header = remember(toolCall, liveTrace, isComplete, agentNames) {
        subagentCardHeader(toolCall, liveTrace, isComplete, agentNames.keys)
    }
    val openThreads = LocalSubagentThreads.current.takeIf { LocalSubagentThreadsAvailable.current && header.hasThread }
    val agentName = header.agentId?.let(agentNames::get)
    val agentAvatar = header.agentId?.let { LocalAgentAvatars.current[it] }
    val running = header.status == SubagentCardStatus.RUNNING
    val statusText = when (header.status) {
        SubagentCardStatus.FAILED -> stringResource(Res.string.subagent_card_failed)
        SubagentCardStatus.CANCELLED -> stringResource(Res.string.subagent_card_cancelled)
        SubagentCardStatus.RUNNING -> header.intent
            ?: stringResource(if (briefing) Res.string.subagent_card_starting_one else Res.string.subagent_card_running)
        SubagentCardStatus.COMPLETED -> header.intent ?: stringResource(Res.string.subagent_card_complete)
    }
    // What the call waits on before the child has a line of its own (upstream `briefing` / `starting`).
    val pendingText = when {
        !running || digest != null -> null
        briefing -> stringResource(Res.string.subagent_card_briefing)
        else -> stringResource(Res.string.subagent_card_starting)
    }
    val title = agentName?.let { "$it: $statusText" } ?: statusText

    var isExpanded by rememberSaveable(key = "subagent:$stateKey") { mutableStateOf(false) }
    val toggleCd =
        stringResource(if (isExpanded) Res.string.cd_collapse_subagent else Res.string.cd_expand_subagent, title)

    AdaptiveCard(
        modifier = modifier.stepCard().fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = RoundedCornerShape(8.dp),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 32.dp)
                    .clickable { isExpanded = !isExpanded }
                    .padding(12.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = toggleCd
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (agentName != null) {
                    EndpointAvatar(
                        imageUrl = agentAvatar,
                        endpointName = EndpointConstants.AGENTS,
                        provider = null,
                        fallbackText = agentName,
                        size = 20.dp,
                        contentDescription = null,
                    )
                } else {
                    Icon(
                        Icons.Default.AccountTree,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = buildAnnotatedString {
                            if (agentName != null) {
                                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(agentName) }
                                append("  ")
                                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                                    append(statusText)
                                }
                            } else {
                                append(statusText)
                            }
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = if (header.status == SubagentCardStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    header.brief?.let { brief ->
                        Text(
                            text = brief,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (!isComplete) {
                    AdaptiveCircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else if (duration != null) {
                    Text(
                        text = duration,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 4.dp),
                    )
                }
                Icon(
                    if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    stringResource(if (isExpanded) Res.string.cd_collapse else Res.string.cd_expand),
                    Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // A previewed call left its transcript out: it is asked for as soon as the card shows, so
            // the timeline draws without opening the card, and this row stands in while it loads.
            ToolContentDisclosure(open = true, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp))
            if (digest != null) {
                SubagentProgressBlock(
                    digest = digest,
                    settled = isComplete,
                    durationBars = true,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                )
            } else if (pendingText != null) {
                Text(
                    text = pendingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                )
            }

            AnimatedVisibility(visible = isExpanded, enter = expandVertically(), exit = shrinkVertically()) {
                Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                    parts.forEachIndexed { index, part ->
                        Spacer(modifier = Modifier.padding(top = 6.dp))
                        // The shared dispatcher draws no steer; the parent reply's renderer claims
                        // those itself, and in a child they are guidance, not the reader's words.
                        if (part.type == ContentType.STEER) {
                            part.steerText()?.let { SubagentGuidancePart(it) }
                            return@forEachIndexed
                        }
                        CompositionLocalProvider(LocalStepBodyInset provides 0.dp) {
                            ContentPartDispatcher(
                                part = part,
                                baseUrl = baseUrl,
                                attachments = attachments,
                                showImageDescriptions = showImageDescriptions,
                                stateKey = "$stateKey:$index",
                                // Depth-1 guard: a nested subagent renders flat, never another card.
                                allowSubagentCard = false,
                                // The caller hoists this subtree's files out — see the KDoc.
                                hideAttachments = true,
                                settled = isComplete,
                            )
                        }
                    }
                    val dropped = if (persistedParts == null) liveTrace?.droppedUpdates ?: 0 else 0
                    if (dropped > 0) {
                        Text(
                            text = pluralStringResource(Res.plurals.subagent_activity_dropped, dropped, dropped),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    // The trace above is what the parent's run saw. The viewer adds what cannot
                    // reach a tool call at all — the child's own messages, and its history across
                    // turns. Shown only where a viewer exists to open (v0.8.8-rc2 and inside the
                    // chat screen) and for a detached child (a foreground one keeps no thread), so
                    // nothing offers a dead affordance.
                    if (openThreads != null) {
                        AdaptiveTextButton(onClick = { openThreads(parentToolCallId) }) {
                            Text(stringResource(Res.string.subagent_threads_open))
                        }
                    }
                }
            }
        }
    }
}
