package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garfiec.librechat.core.model.preferences.ContextBarPlacement
import com.garfiec.librechat.core.model.usage.percentOf
import com.garfiec.librechat.core.ui.components.AdaptiveAssistChip
import com.garfiec.librechat.core.ui.components.AdaptiveChipDefaults
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveFilterChip
import com.garfiec.librechat.core.ui.components.CornerStatusDot
import com.garfiec.librechat.core.ui.components.reasoningLevelLabel
import com.garfiec.librechat.core.ui.components.scrollFadingEdges
import com.garfiec.librechat.core.ui.contextusage.pressureColor
import com.garfiec.librechat.core.ui.mcp.mcpStatusColor
import com.garfiec.librechat.core.ui.mcp.mcpStatusLabel
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_context_ring
import com.garfiec.librechat.feature.chat.resources.cd_context_ring_info
import com.garfiec.librechat.feature.chat.resources.cd_mcp_sign_in_menu
import com.garfiec.librechat.feature.chat.resources.cd_more_pinned_tools
import com.garfiec.librechat.feature.chat.resources.cd_thinking_chip
import com.garfiec.librechat.feature.chat.resources.compact_nudge_action
import com.garfiec.librechat.feature.chat.resources.mcp_chip_cancel_sign_in
import com.garfiec.librechat.feature.chat.resources.mcp_chip_start_over
import com.garfiec.librechat.feature.chat.resources.mcp_servers_chip_open
import com.garfiec.librechat.feature.chat.resources.mcp_servers_title
import com.garfiec.librechat.feature.chat.resources.mcp_sign_in_action
import com.garfiec.librechat.feature.chat.resources.more_pinned_tools
import com.garfiec.librechat.feature.chat.resources.setting_chip_connecting_suffix
import com.garfiec.librechat.feature.chat.resources.setting_chip_set_by
import com.garfiec.librechat.feature.chat.resources.setting_chip_sign_in
import com.garfiec.librechat.feature.chat.resources.thinking_chat_setting
import com.garfiec.librechat.feature.chat.resources.thinking_chip_next_message
import com.garfiec.librechat.feature.chat.resources.thinking_chip_state_conversation
import com.garfiec.librechat.feature.chat.resources.thinking_chip_state_next
import com.garfiec.librechat.feature.chat.resources.tool_chip_turn_off
import com.garfiec.librechat.feature.chat.resources.tool_chip_turn_on
import com.garfiec.librechat.feature.chat.resources.tool_set_by_spec
import com.garfiec.librechat.feature.chat.resources.tool_unpin_from_composer
import com.garfiec.librechat.feature.chat.util.MCP_SERVERS_PIN_KEY
import com.garfiec.librechat.feature.chat.util.SettingChip
import com.garfiec.librechat.feature.chat.util.SettingChipState
import com.garfiec.librechat.feature.chat.util.SettingChips
import com.garfiec.librechat.feature.chat.util.ThinkingChip
import com.garfiec.librechat.feature.chat.viewmodel.ContextGaugeDetails
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** One line that scrolls sideways and never wraps. A chip whose sign-in is pending handles its own tap (a menu). */
@Composable
fun ComposerSettingsLine(
    chips: SettingChips,
    onChipTap: (SettingChip) -> Unit,
    modifier: Modifier = Modifier,
    onCancelSignIn: (serverName: String) -> Unit = {},
    onStartSignInOver: (serverName: String) -> Unit = {},
    /** A long-press on a pinned chip unpins it, by pin key; null offers no unpinning. */
    onUnpin: ((pinKey: String) -> Unit)? = null,
    ring: ContextRingState? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    if (chips.isEmpty && ring == null && leading == null) return
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val scroll = rememberScrollState()
        Row(
            modifier = Modifier
                .weight(1f)
                .scrollFadingEdges(scroll, Orientation.Horizontal)
                .horizontalScroll(scroll),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            leading?.invoke()
            chips.chips.forEach { chip ->
                // Keyed by what the chip is, not where it sits: a chip leaving the line ahead of an MCP
                // chip would otherwise hand that chip's menu state to the next one.
                key(chip.lineKey) {
                    when (chip) {
                        is SettingChip.Tool -> ToolSettingChip(
                            chip = chip,
                            lockedBy = chips.lockedBy,
                            onClick = { onChipTap(chip) },
                            onUnpin = onUnpin?.takeIf { chip.pinned && chip.state != SettingChipState.LOCKED }
                                ?.let { unpin -> { unpin(chip.key) } },
                        )
                        is SettingChip.Mcp -> McpSettingChip(
                            chip = chip,
                            lockedBy = chips.lockedBy,
                            onClick = { onChipTap(chip) },
                            onCancelSignIn = { onCancelSignIn(chip.name) },
                            onStartSignInOver = { onStartSignInOver(chip.name) },
                        )
                        is SettingChip.Thinking -> ThinkingSettingChip(chip.chip, onClick = { onChipTap(chip) })
                        SettingChip.McpServers -> McpServersSettingChip(
                            onClick = { onChipTap(chip) },
                            onUnpin = onUnpin?.let { unpin -> { unpin(MCP_SERVERS_PIN_KEY) } },
                        )
                        is SettingChip.MorePinned -> MorePinnedChip(chip.count, onClick = { onChipTap(chip) })
                    }
                }
            }
        }
        if (ring != null) ContextRing(ring)
    }
}

/** A chip's identity on the line, apart from its state; a tool key and a server name may coincide. */
private val SettingChip.lineKey: String
    get() = when (this) {
        is SettingChip.Tool -> "tool:$key"
        is SettingChip.Mcp -> "mcp:$name"
        is SettingChip.Thinking -> "thinking"
        SettingChip.McpServers -> "mcp-servers"
        is SettingChip.MorePinned -> "more-pinned"
    }

data class ContextRingState(
    val details: ContextGaugeDetails,
    /** Null when the server does not offer compaction, or nothing can be compacted right now. */
    val onCompact: (() -> Unit)?,
    val onSnoozeCompact: () -> Unit,
    val dialogs: ContextRingDialogs,
    /** A long press opens "Conversation info"; null where the chat has none (the landing). */
    val onOpenInfo: (() -> Unit)? = null,
)

/**
 * Which of the context ring's dialogs is open. The screen holds it above every ring it draws (rail and
 * composer) and [ContextRingDialogsHost] draws them, so a dialog outlives its ring moving between the two.
 */
@Stable
class ContextRingDialogs {
    var usageOpen by mutableStateOf(false)
    var compactOpen by mutableStateOf(false)
}

internal fun ComposerChrome.contextRing(): ContextRingState? {
    val details = contextGauge ?: return null
    val dialogs = contextRingDialogs ?: return null
    if (contextBarPlacement != ContextBarPlacement.ABOVE_INPUT || !contextUsageEnabled || contextRingInRail) return null
    if (details.usage.usedTokens <= 0) return null
    return ContextRingState(details, onCompact, onSnoozeCompact, dialogs, onOpenConversationInfo)
}

/**
 * A labelled toggle: a tap turns the tool off or on (a spec-locked one says who set it). A pinned one
 * unpins on a long-press ([onUnpin]).
 */
@Composable
private fun ToolSettingChip(chip: SettingChip.Tool, lockedBy: String?, onClick: () -> Unit, onUnpin: (() -> Unit)?) {
    val meta = ephemeralToolMeta(chip.key) ?: return
    val locked = chip.state == SettingChipState.LOCKED
    val lockState = if (locked) lockedByText(lockedBy) else null
    val title = stringResource(meta.titleRes)
    val toggleLabel = stringResource(
        if (chip.state == SettingChipState.ON) Res.string.tool_chip_turn_off else Res.string.tool_chip_turn_on,
        title,
    )
    val unpinLabel = stringResource(Res.string.tool_unpin_from_composer)
    AdaptiveFilterChip(
        selected = chip.state != SettingChipState.PINNED_OFF,
        onClick = onClick,
        label = { Text(title, maxLines = 1) },
        modifier = Modifier
            .longPressOverClick(onUnpin)
            .semantics {
                if (lockState != null) {
                    stateDescription = lockState
                } else {
                    onClick(label = toggleLabel) {
                        onClick()
                        true
                    }
                }
                unpinAction(unpinLabel, onUnpin)
            },
        colors = AdaptiveChipDefaults.overlayFilterChipColors(),
        leadingIcon = { ChipIcon(meta.icon) },
        trailingIcon = if (locked) ({ ChipIcon(Icons.Default.Lock) }) else null,
    )
}

@Composable
private fun McpSettingChip(
    chip: SettingChip.Mcp,
    lockedBy: String?,
    onClick: () -> Unit,
    onCancelSignIn: () -> Unit,
    onStartSignInOver: () -> Unit,
) {
    val opensMenu = chip.opensMenu
    // A fresh closed menu each time the chip starts opening one: a status reload that settles the
    // sign-in hides the menu without dismissing it, and the chip's next connecting spell (a later
    // sign-in tap) must not pop it open untapped.
    var menuOpen by remember(opensMenu) { mutableStateOf(false) }
    val locked = chip.state == SettingChipState.LOCKED
    val connection = stringResource(mcpStatusLabel(chip.status))
    val state = if (locked) "$connection, ${lockedByText(lockedBy)}" else connection
    val dotColor = mcpStatusColor(chip.status)
    val waits = chip.waitsForSignIn
    // A tap that does something other than switch the server off is named, for TalkBack as on screen.
    val suffix = when {
        chip.signInPending -> stringResource(Res.string.setting_chip_connecting_suffix)
        chip.signsInOnTap -> stringResource(Res.string.setting_chip_sign_in)
        else -> null
    }
    val actionLabel = when {
        waits -> null
        opensMenu -> stringResource(Res.string.cd_mcp_sign_in_menu)
        chip.signsInOnTap -> stringResource(Res.string.mcp_sign_in_action)
        else -> null
    }
    val tap: () -> Unit = if (opensMenu) ({ menuOpen = true }) else onClick
    Box {
        AdaptiveFilterChip(
            selected = true,
            onClick = tap,
            enabled = !waits,
            label = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    // A width cap, not a weight: the line scrolls, so the chip is measured unbounded
                    // and a weighted child there gets 0 width, which would hide the server's name.
                    Text(
                        chip.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = McpNameMaxWidth),
                    )
                    if (suffix != null) Text(suffix, maxLines = 1)
                }
            },
            modifier = Modifier.semantics {
                stateDescription = state
                if (actionLabel != null) {
                    onClick(label = actionLabel) {
                        tap()
                        true
                    }
                }
            },
            colors = AdaptiveChipDefaults.overlayFilterChipColors(),
            leadingIcon = {
                // Ringed in the chip's own content colour so the dot reads on the filled chip in both styles.
                CornerStatusDot(color = dotColor, size = 12.dp, ringColor = LocalContentColor.current)
            },
            trailingIcon = if (locked) ({ ChipIcon(Icons.Default.Lock) }) else null,
        )
        // Only while the sign-in still reads pending: a status reload that settles it takes the menu down.
        AdaptiveDropdownMenu(expanded = menuOpen && opensMenu, onDismissRequest = { menuOpen = false }) {
            AdaptiveDropdownMenuItem(
                text = { Text(stringResource(Res.string.mcp_chip_cancel_sign_in)) },
                leadingIcon = { Icon(Icons.Default.Close, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onCancelSignIn()
                },
            )
            AdaptiveDropdownMenuItem(
                text = { Text(stringResource(Res.string.mcp_chip_start_over)) },
                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onStartSignInOver()
                },
            )
        }
    }
}

/** The pinned MCP servers launcher: outlined like a pinned-off tool, a tap opens the "+" sheet's MCP list. */
@Composable
private fun McpServersSettingChip(onClick: () -> Unit, onUnpin: (() -> Unit)?) {
    val unpinLabel = stringResource(Res.string.tool_unpin_from_composer)
    val openLabel = stringResource(Res.string.mcp_servers_chip_open)
    AdaptiveFilterChip(
        selected = false,
        onClick = onClick,
        label = { Text(stringResource(Res.string.mcp_servers_title), maxLines = 1) },
        modifier = Modifier
            .longPressOverClick(onUnpin)
            .semantics {
                onClick(label = openLabel) {
                    onClick()
                    true
                }
                unpinAction(unpinLabel, onUnpin)
            },
        colors = AdaptiveChipDefaults.overlayFilterChipColors(),
        leadingIcon = { ChipIcon(Icons.Default.Hub) },
    )
}

/** The pinned-off chips past the line's cap, as "+N"; a tap opens the "+" sheet, where every tool is. */
@Composable
private fun MorePinnedChip(count: Int, onClick: () -> Unit) {
    val description = pluralStringResource(Res.plurals.cd_more_pinned_tools, count, count)
    AdaptiveFilterChip(
        selected = false,
        onClick = onClick,
        label = { Text(stringResource(Res.string.more_pinned_tools, count), maxLines = 1) },
        modifier = Modifier.semantics { contentDescription = description },
        colors = AdaptiveChipDefaults.overlayFilterChipColors(),
    )
}

private fun SemanticsPropertyReceiver.unpinAction(label: String, onUnpin: (() -> Unit)?) {
    if (onUnpin == null) return
    customActions = listOf(
        CustomAccessibilityAction(label) {
            onUnpin()
            true
        },
    )
}

@Composable
private fun ThinkingSettingChip(chip: ThinkingChip, onClick: () -> Unit) {
    val level = reasoningLevelLabel(chip.shown, chip.unsetIsOff)
    val staged = chip.departs
    val label = if (staged && !chip.lastsForConversation) stringResource(Res.string.thinking_chip_next_message, level) else level
    val description = stringResource(Res.string.cd_thinking_chip, level)
    val state = stringResource(
        when {
            !staged -> Res.string.thinking_chat_setting
            chip.lastsForConversation -> Res.string.thinking_chip_state_conversation
            else -> Res.string.thinking_chip_state_next
        },
    )
    AdaptiveAssistChip(
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        modifier = Modifier.semantics {
            contentDescription = description
            stateDescription = state
        },
        // Filled like the line's "on" chips; a staged choice adds the tertiary tint and border.
        colors = AdaptiveChipDefaults.overlayTonalChipColors(tint = if (staged) MaterialTheme.colorScheme.tertiary else null),
        border = if (staged) {
            AssistChipDefaults.assistChipBorder(enabled = true, borderColor = MaterialTheme.colorScheme.tertiary)
        } else {
            null
        },
        leadingIcon = { ChipIcon(Icons.Default.Psychology) },
    )
}

@Composable
private fun ChipIcon(icon: ImageVector) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize))
}

/** Format either string with `lockedBy.orEmpty()`; the generic wording ignores it. */
internal fun lockedByMessage(lockedBy: String?): StringResource =
    if (lockedBy != null) Res.string.setting_chip_set_by else Res.string.tool_set_by_spec

@Composable
internal fun lockedByText(lockedBy: String?): String = stringResource(lockedByMessage(lockedBy), lockedBy.orEmpty())

/** While compacting is suggested a tap opens the compact confirmation, else the breakdown; [ContextRingDialogsHost] draws both. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ContextRing(state: ContextRingState, modifier: Modifier = Modifier) {
    val details = state.details
    val usage = details.usage
    val percent = percentOf(usage.usedTokens, usage.windowTokens)
    val nudge = details.nudge.takeIf { state.onCompact != null }
    val label = percentLabel(percent, details.isEstimate)
    val description = stringResource(Res.string.cd_context_ring, label)
    val nudgeState = if (nudge != null) stringResource(Res.string.compact_nudge_action) else null
    val tint = pressureColor(percent) ?: MaterialTheme.colorScheme.primary
    val infoLabel = stringResource(Res.string.cd_context_ring_info)
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = infoLabel.takeIf { state.onOpenInfo != null },
                onLongClick = state.onOpenInfo,
            ) {
                if (nudge != null) state.dialogs.compactOpen = true else state.dialogs.usageOpen = true
            }
            .semantics(mergeDescendants = true) {
                contentDescription = description
                if (nudgeState != null) stateDescription = nudgeState
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(RingSize)
                .background(AdaptiveChipDefaults.overlayContainerColor(), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            AdaptiveCircularProgressIndicator(
                progress = { usage.usedFraction },
                modifier = Modifier.size(RingSize),
                color = tint,
                strokeWidth = 2.dp,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
            )
            // Sized to the ring rather than the font scale: the ring's description carries the reading.
            BasicText(
                text = label,
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurface),
                autoSize = TextAutoSize.StepBased(minFontSize = 4.sp, maxFontSize = 8.sp),
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (nudge != null) {
            CornerStatusDot(
                color = MaterialTheme.colorScheme.tertiary,
                size = 8.dp,
                ringColor = AdaptiveChipDefaults.overlayContainerColor(),
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 8.dp, end = 8.dp),
            )
        }
    }
}

/** The sheet and confirmation a [ContextRing] opens; composed by the screen whether or not a ring is showing. */
@Composable
fun ContextRingDialogsHost(state: ContextRingState) {
    val dialogs = state.dialogs
    if (dialogs.usageOpen) {
        ContextUsageSheet(details = state.details, onDismiss = { dialogs.usageOpen = false }, onCompact = state.onCompact)
    }
    val onCompact = state.onCompact
    val nudge = state.details.nudge
    if (dialogs.compactOpen && nudge != null && onCompact != null) {
        CompactConfirmDialog(
            percent = nudge.percent,
            onDismiss = { dialogs.compactOpen = false },
            onNotNow = {
                dialogs.compactOpen = false
                state.onSnoozeCompact()
            },
            onCompact = {
                dialogs.compactOpen = false
                onCompact()
            },
            onSeeUsage = {
                dialogs.compactOpen = false
                dialogs.usageOpen = true
            },
        )
    }
}

private val RingSize = 24.dp

/** The longest an MCP server's name gets on its chip before it ellipsizes. */
private val McpNameMaxWidth = 160.dp
