package com.garfiec.librechat.core.ui.grant

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.code.CodeWorkspaceAgents
import com.garfiec.librechat.core.model.schedule.MCP_ALL
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduledMcpTarget

/**
 * The owner's choice from one run-grant offer (0.9.0-rc1, web `useGrantChoice` in
 * `components/MCP/GrantTools.tsx`): the whole agent, or MCP tools by server and the agents' other
 * tools one by one, and which allowed tools ask before each use. Lists are kept sorted, so a choice
 * ticked back to where it started equals [from].
 */
@Immutable
data class GrantChoice(
    val everything: Boolean,
    /** Ticked MCP tools by server; [MCP_ALL] ticked means every tool there is ticked too. */
    val allow: Map<String, List<String>>,
    /** Ticked tools that are not MCP tools (code, web search, skills, actions). */
    val other: List<String>,
    /** Tools the owner approves call by call, by server, kept apart from the ticks. */
    val asking: Map<String, List<String>>,
) {
    /** A grant allows something: the whole agent, or at least one tool. */
    val allowsSomething: Boolean get() = everything || allow.values.any { it.isNotEmpty() } || other.isNotEmpty()

    /** The subject's code workspaces need code execution, which this choice leaves out. */
    fun lacksCode(view: ScheduleMcpConsentView): Boolean =
        view.codeWorkspaces != null && !everything && CodeWorkspaceAgents.EXECUTE_CODE !in other

    /** Nothing ticked, unticked or asked about differently from where [view]'s offer starts. */
    fun isWhereItStarts(view: ScheduleMcpConsentView): Boolean = normalized() == from(view).normalized()

    private fun normalized(): GrantChoice = copy(asking = asking.filterValues { it.isNotEmpty() })

    fun withEverything(value: Boolean): GrantChoice = copy(everything = value)

    /**
     * Ticks or unticks [tool] on [server]. The whole server ticked ticks every tool there, and while
     * it is, a named tool can't be unticked alone; unticking it leaves the named tools as they are.
     */
    fun withTool(view: ScheduleMcpConsentView, server: String, tool: String, ticked: Boolean): GrantChoice {
        val current = allow[server].orEmpty()
        val next = when {
            tool == MCP_ALL && ticked -> offeredTools(view, server)
            tool == MCP_ALL -> current - MCP_ALL
            MCP_ALL in current -> current
            ticked -> current + tool
            else -> current - tool
        }
        return copy(allow = allow + (server to next.distinct().sorted()))
    }

    fun withOther(tool: String, ticked: Boolean): GrantChoice =
        copy(other = (if (ticked) other + tool else other - tool).distinct().sorted())

    fun withAsking(server: String, tool: String, asks: Boolean): GrantChoice {
        val current = asking[server].orEmpty()
        val next = (if (asks) current + tool else current - tool).distinct().sorted()
        return copy(asking = asking + (server to next))
    }

    /** One tap for an owner who trusts the agent as it is: every server, every tool. */
    fun allowingEverything(view: ScheduleMcpConsentView): GrantChoice = copy(
        allow = view.targets.associate { it.resource.serverName to offeredTools(it) },
        other = view.tools.offered.sorted(),
    )

    /**
     * Fills [base] (digest, revision, hours) with this choice. The whole agent names nothing and
     * leaves asking out, so the server keeps what the stored grant asks about. Otherwise `ask` and
     * `tools` are always sent: left out, the server would keep the stored grant's choice of both.
     */
    fun applyTo(base: ScheduleAuthorization): ScheduleAuthorization =
        if (everything) {
            base.copy(allow = emptyMap(), ask = null, tools = null, everything = true)
        } else {
            base.copy(allow = allow, ask = askedAboutAllowed(), tools = other, everything = null)
        }

    /** Of the tools allowed now, the ones asked about; the whole server allows all of its tools. */
    private fun askedAboutAllowed(): Map<String, List<String>> =
        asking.mapNotNull { (server, tools) ->
            val ticked = allow[server].orEmpty()
            val kept = tools.filter { MCP_ALL in ticked || it in ticked }
            if (kept.isEmpty()) null else server to kept
        }.toMap()

    companion object {
        /**
         * Where the offer starts. A new grant that can be made for the whole agent, or a stored one
         * that was, starts whole with every box ticked, so choosing tool by tool takes away only what
         * the owner unticks. Otherwise it starts from what the stored grant allows and is still on
         * offer; a tool whose definition changed starts unticked, so allowing it again is a decision.
         * [startsEmpty] ticks nothing for a new grant or a revoked one, which the server still
         * describes: other people's words start those runs.
         */
        fun from(view: ScheduleMcpConsentView, startsEmpty: Boolean = false): GrantChoice {
            if (startsEmpty && (view.revision == null || view.state == ScheduleMcpConsentState.REVOKED)) {
                return GrantChoice(
                    everything = false,
                    allow = view.targets.associate { it.resource.serverName to emptyList() },
                    other = emptyList(),
                    asking = emptyMap(),
                )
            }
            val standing = view.offer?.everything == true
            val whole = standing && (view.revision == null || view.everything)
            val allow = view.targets.associate { target ->
                val server = target.resource.serverName
                val offered = offeredTools(target)
                val allowed = view.allowed[server].orEmpty()
                val changed = view.changed[server].orEmpty()
                val ticked = offered.filter { tool ->
                    (whole || tool in allowed || MCP_ALL in allowed) &&
                        if (tool == MCP_ALL) changed.isEmpty() else tool !in changed
                }
                server to if (MCP_ALL in ticked) offered else ticked
            }
            val other = if (whole) view.tools.offered else view.tools.allowed.filter { it in view.tools.offered }
            return GrantChoice(
                everything = whole,
                allow = allow,
                other = other.distinct().sorted(),
                asking = view.asking.mapValues { (_, tools) -> tools.distinct().sorted() },
            )
        }

        /** Every tool on offer for a server, whichever agents selected it. */
        fun offeredTools(target: ScheduledMcpTarget): List<String> =
            target.permittedTools.flatMap { it.tools }.distinct().sorted()

        private fun offeredTools(view: ScheduleMcpConsentView, server: String): List<String> =
            view.targets.firstOrNull { it.resource.serverName == server }?.let(::offeredTools).orEmpty()
    }
}
