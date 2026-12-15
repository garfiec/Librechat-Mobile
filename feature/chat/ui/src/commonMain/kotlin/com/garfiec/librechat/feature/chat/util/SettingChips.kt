package com.garfiec.librechat.feature.chat.util

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.mcp.McpDisplayStatus
import com.garfiec.librechat.feature.chat.model.McpServerDisplayData

/**
 * How a chip on the composer's settings line reads. [ON] is filled; [PINNED_OFF] is a pinned tool
 * ([pinnedToolKeys]) that is off, drawn outlined so it is one tap away; [LOCKED] is on because the
 * active model spec turns it on, filled with a lock.
 */
enum class SettingChipState { ON, PINNED_OFF, LOCKED }

@Immutable
sealed interface SettingChip {
    /** Null for a chip that is a button rather than a switch (Thinking). */
    val state: SettingChipState?

    /** A tool from the "+" sheet; [pinned] ([pinnedToolKeys]) keeps it on the line when it is turned off. */
    data class Tool(val key: String, override val state: SettingChipState, val pinned: Boolean) : SettingChip

    data class Mcp(val server: McpServerDisplayData, override val state: SettingChipState) : SettingChip {
        val name: String get() = server.name
        val label: String get() = server.label
        val status: McpDisplayStatus get() = server.status

        /** [McpServerDisplayData.signsInOnTap], which the "+" sheet's MCP section counts too. */
        val signsInOnTap: Boolean get() = server.signsInOnTap

        val signInPending: Boolean get() = server.signInPending

        /** A reconnect or cancel is out ([signInBusy]) and would ignore this chip's tap, so it is disabled. */
        val waitsForSignIn: Boolean
            get() = server.signInBusy && (signInPending || signsInOnTap)

        val opensMenu: Boolean
            get() = signInPending && !waitsForSignIn
    }

    data class Thinking(val chip: ThinkingChip) : SettingChip {
        override val state: SettingChipState? get() = null
    }

    /** The pinned MCP servers launcher, on the line while no server is on; a tap opens the "+" sheet's MCP list. */
    data object McpServers : SettingChip {
        override val state: SettingChipState get() = SettingChipState.PINNED_OFF
    }

    /** The pinned-off chips past [MAX_PINNED_OFF_CHIPS], folded into one "+[count]" that opens the "+" sheet. */
    data class MorePinned(val count: Int) : SettingChip {
        override val state: SettingChipState? get() = null
    }
}

/** At most this many pinned-off chips show on the line; the rest fold into [SettingChip.MorePinned]. */
const val MAX_PINNED_OFF_CHIPS = 2

/** The pin key of the MCP servers launcher: web's `defaultPinnedTools` keyword and the user's pin for it. */
const val MCP_SERVERS_PIN_KEY = "mcp"

@Immutable
data class SettingChips(
    val chips: List<SettingChip> = emptyList(),
    /** The label of the spec that locks the [SettingChipState.LOCKED] chips, for "Set by …". */
    val lockedBy: String? = null,
) {
    /** The Thinking chip, read from here rather than recomputed: this is resolved once per input change. */
    val thinking: ThinkingChip? get() = chips.firstNotNullOfOrNull { (it as? SettingChip.Thinking)?.chip }

    val isEmpty: Boolean get() = chips.isEmpty()

    companion object {
        val EMPTY = SettingChips()
    }
}

/** [openTools] are the tools whose gate is open; a tool outside it never shows, whatever its stored toggle. */
@Immutable
data class SettingChipInputs(
    /** The composer shows its tool controls (`toolbarShown`): false for an agent or a `hideBadgeRow` spec. */
    val toolbarShown: Boolean,
    /** The tools in use (`effectiveEnabledTools`). */
    val toolsOn: Set<String>,
    val openTools: Set<String>,
    /** The server's `defaultPinnedTools`, raw. */
    val pinned: List<String>,
    val lockedTools: Set<String>,
    val mcpServers: List<McpServerDisplayData>,
    /** The MCP servers in use (`effectiveMcpServerNames`). */
    val mcpOn: Set<String>,
    val lockedMcpServers: Set<String>,
    /** The role may use MCP servers; a spec's own servers show regardless. */
    val mcpAllowed: Boolean,
    val specLabel: String?,
    val thinking: ThinkingChip?,
    /** The user's own pins from the "+" sheet, by tool key; they outrank [pinned]. */
    val userPins: Map<String, Boolean> = emptyMap(),
)

/** Without the tool controls (an agent, `hideBadgeRow`) only Thinking is left; the request still carries the spec's tools. */
fun settingChipsOf(inputs: SettingChipInputs): SettingChips {
    val chips = buildList {
        if (inputs.toolbarShown) addAll(foldPinnedOff(toolAndMcpChips(inputs)))
        inputs.thinking?.let { add(SettingChip.Thinking(it)) }
    }
    if (chips.isEmpty()) return SettingChips.EMPTY
    val anyLocked = chips.any { it.state == SettingChipState.LOCKED }
    return SettingChips(chips, lockedBy = inputs.specLabel?.takeIf { anyLocked && it.isNotBlank() })
}

private fun toolAndMcpChips(inputs: SettingChipInputs): List<SettingChip> = buildList {
    val pinned = pinnedToolKeys(inputs.pinned, inputs.userPins)
    SETTING_TOOL_ORDER.forEach { key ->
        if (key !in inputs.openTools) return@forEach
        val isPinned = key in pinned
        val state = when {
            key in inputs.lockedTools -> SettingChipState.LOCKED
            key in inputs.toolsOn -> SettingChipState.ON
            isPinned -> SettingChipState.PINNED_OFF
            else -> return@forEach
        }
        add(SettingChip.Tool(key, state, isPinned))
    }
    inputs.mcpServers.forEach { server ->
        if (server.name !in inputs.mcpOn) return@forEach
        val locked = server.name in inputs.lockedMcpServers
        if (!locked && !inputs.mcpAllowed) return@forEach
        add(SettingChip.Mcp(server, if (locked) SettingChipState.LOCKED else SettingChipState.ON))
    }
    val mcpListed = inputs.mcpAllowed && inputs.mcpServers.isNotEmpty()
    val mcpPinned = mcpServersPinned(inputs.pinned, inputs.userPins, inputs.mcpServers.map { it.name })
    if (mcpListed && mcpPinned && none { it is SettingChip.Mcp }) add(SettingChip.McpServers)
}

/** Keeps the first [MAX_PINNED_OFF_CHIPS] pinned-off chips and folds the rest into one [SettingChip.MorePinned]. */
private fun foldPinnedOff(chips: List<SettingChip>): List<SettingChip> {
    var kept = 0
    val shown = chips.filter { chip ->
        chip.state != SettingChipState.PINNED_OFF || kept++ < MAX_PINNED_OFF_CHIPS
    }
    val folded = chips.size - shown.size
    return if (folded > 0) shown + SettingChip.MorePinned(folded) else shown
}

/**
 * Gathers the inputs only when a key (`ChatUiState.settingChipSlices`) changed, and keeps its last result
 * for equal inputs, so a streaming flush costs nothing. Keys compare by equality: a copied slice shares its
 * unchanged fields, and the branch level is re-decoded on every message reload. Not thread-safe: one collector only.
 */
class SettingChipsMemo {
    private var keys: List<Any?>? = null
    private var inputs: SettingChipInputs? = null
    private var result: SettingChips = SettingChips.EMPTY

    fun resolve(keys: List<Any?>, inputs: () -> SettingChipInputs): SettingChips {
        val last = this.keys
        if (last == keys) return result
        this.keys = keys
        val next = inputs()
        if (next != this.inputs) {
            result = settingChipsOf(next)
            this.inputs = next
        }
        return result
    }
}

/**
 * The tools kept on the settings line while off: the user's pin or unpin for a tool, else the
 * server's `defaultPinnedTools` ([serverPinned], raw). Web keeps the same per-tool choice over the default.
 */
fun pinnedToolKeys(serverPinned: List<String>, userPins: Map<String, Boolean>): Set<String> {
    val byServer = serverPinned.mapNotNullTo(mutableSetOf(), ::pinnedToolKey)
    return SETTING_TOOL_ORDER.filterTo(mutableSetOf()) { userPins[it] ?: (it in byServer) }
}

/**
 * Whether the MCP servers launcher is pinned: the user's pin, else the server's `defaultPinnedTools`
 * naming the `mcp` keyword or any of [serverNames], as web's `useMCPSelect` seeds it.
 */
fun mcpServersPinned(serverPinned: List<String>, userPins: Map<String, Boolean>, serverNames: Collection<String>): Boolean =
    userPins[MCP_SERVERS_PIN_KEY] ?: (MCP_SERVERS_PIN_KEY in serverPinned || serverNames.any { it in serverPinned })

/** A pinned key as mobile names the tool (`execute_code` is the code interpreter), or null for one it has no toggle for. */
fun pinnedToolKey(key: String): String? = when (key) {
    ToolConstants.EXECUTE_CODE, ToolConstants.CODE_INTERPRETER -> ToolConstants.CODE_INTERPRETER
    in SETTING_TOOL_ORDER -> key
    else -> null
}

/** The tools the "+" sheet offers rows for and the settings line can show, in that order. */
val SETTING_TOOL_ORDER: List<String> = listOf(
    ToolConstants.WEB_SEARCH,
    ToolConstants.URL_CONTEXT,
    ToolConstants.CODE_INTERPRETER,
    ToolConstants.FILE_SEARCH,
    ToolConstants.MEMORY,
    ToolConstants.SKILLS,
    ToolConstants.ARTIFACTS,
)

/** The row the "+" sheet opens on, scrolled into view and marked, for a settings chip's tap. */
sealed interface ToolsSheetFocus {
    data class McpServer(val name: String) : ToolsSheetFocus

    /** The MCP servers section, opened (the pinned launcher's tap). */
    data object McpServers : ToolsSheetFocus
}

sealed interface SettingChipTap {
    /** A spec's own tool: say who set it ([specLabel], null when the spec has no label to name). */
    data class ExplainLock(val specLabel: String?) : SettingChipTap

    /** A tool chip is a toggle: off when on (an unpinned one then leaves the line), on when pinned and off. */
    data object Toggle : SettingChipTap

    /** Open the "+" sheet at [focus] (an MCP server's row, the MCP list), or at its top for "+N". */
    data class ShowInSheet(val focus: ToolsSheetFocus?) : SettingChipTap

    data object OpenThinking : SettingChipTap

    /** An MCP server that needs the user to sign in: start it ([serverName] is its stored name). */
    data class SignIn(val serverName: String) : SettingChipTap

    /** The chip opens its own sign-in menu; the screen ignores the tap. */
    data object SignInMenu : SettingChipTap

    /** An MCP chip whose sign-in can't start yet ([SettingChip.Mcp.waitsForSignIn]): nothing. */
    data object WaitForSignIn : SettingChipTap
}

/** Sign-in outranks a spec lock: the lock only says why the server is there, signing in makes it work. */
fun SettingChips.tapFor(chip: SettingChip): SettingChipTap {
    if (chip is SettingChip.McpServers) return SettingChipTap.ShowInSheet(ToolsSheetFocus.McpServers)
    if (chip is SettingChip.MorePinned) return SettingChipTap.ShowInSheet(null)
    val state = chip.state ?: return SettingChipTap.OpenThinking
    return when {
        chip is SettingChip.Mcp && chip.waitsForSignIn -> SettingChipTap.WaitForSignIn
        chip is SettingChip.Mcp && chip.opensMenu -> SettingChipTap.SignInMenu
        chip is SettingChip.Mcp && chip.signsInOnTap -> SettingChipTap.SignIn(chip.name)
        state == SettingChipState.LOCKED -> SettingChipTap.ExplainLock(lockedBy)
        chip is SettingChip.Tool -> SettingChipTap.Toggle
        chip is SettingChip.Mcp -> SettingChipTap.ShowInSheet(ToolsSheetFocus.McpServer(chip.name))
        else -> SettingChipTap.OpenThinking
    }
}
