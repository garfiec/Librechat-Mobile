package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.SubagentPhase
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.garfiec.librechat.feature.chat.viewmodel.SubagentTrace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * What a subagent call's arguments say: its brief and the type it asked for (upstream `readSubagentArgs`),
 * and whether it runs detached, the only kind the server keeps a thread for.
 */
internal data class SubagentArgs(val prompt: String?, val subagentType: String?, val runInBackground: Boolean = false)

/** Upstream `PROMPT_KEYS`: the first non-blank of these is the brief. */
private val PROMPT_KEYS = listOf("prompt", "description", "task", "instructions")

@Suppress("TooGenericExceptionCaught") // untrusted tool args; a malformed shape reads as empty
internal fun readSubagentArgs(raw: String?): SubagentArgs {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return SubagentArgs(null, null)
    val parsed = try {
        toolCallJson.parseToJsonElement(text) as? JsonObject
    } catch (_: Exception) {
        null
    } ?: return SubagentArgs(null, null)
    val prompt = PROMPT_KEYS.firstNotNullOfOrNull { key -> parsed.stringField(key)?.takeIf { it.isNotBlank() } }
    return SubagentArgs(
        prompt = prompt,
        subagentType = parsed.stringField("subagent_type")?.takeIf { it.isNotEmpty() },
        runInBackground = (parsed["run_in_background"] as? JsonPrimitive)?.booleanOrNull == true,
    )
}

internal enum class SubagentCardStatus { RUNNING, COMPLETED, CANCELLED, FAILED }

/** A subagent card's header as view data: who ran (by agent id), what it was asked, and how it stands. */
@Immutable
internal data class SubagentCardHeader(
    /** The saved agent behind the child; null for a self-spawn, a graph or an agent the map lacks. */
    val agentId: String?,
    val status: SubagentCardStatus,
    /** The model's one-line intent, which titles a card that neither failed nor stopped. */
    val intent: String?,
    /** The task the parent gave, shown under the title. */
    val brief: String?,
    /** The child runs detached and so has a thread on the server to open (upstream `canOpenDurablePanel`). */
    val hasThread: Boolean = false,
)

/**
 * Upstream `SubagentCall`: a closed run step decides the status, else the live phase, else whether
 * the call has an output. A cancelled close outranks an error the abort surfaced through.
 */
internal fun subagentCardStatus(call: AgentToolCall?, trace: SubagentTrace?, isComplete: Boolean): SubagentCardStatus {
    val closed = call?.effectiveRunStepStatus
    val verdict = toolCallVerdict(closed, isComplete)
    if (verdict == ToolCallVerdict.CANCELLED) return SubagentCardStatus.CANCELLED
    val output = call?.output ?: call?.function?.output
    if (verdict == ToolCallVerdict.FAILED || trace?.phase == SubagentPhase.ERROR || isToolErrorOutput(output)) {
        return SubagentCardStatus.FAILED
    }
    return if (verdict == ToolCallVerdict.RUNNING) SubagentCardStatus.RUNNING else SubagentCardStatus.COMPLETED
}

/**
 * The saved agent a child ran as (upstream `resolveSubagentAgentId` then `resolvePendingSubagentAgentId`):
 * the live trace's agent, else the persisted identity when it is an agent, else, only before either
 * exists, a requested type that names a known agent. A self-spawn names none: it is the agent the
 * card already sits under.
 */
internal fun subagentCardAgentId(
    call: AgentToolCall?,
    trace: SubagentTrace?,
    requestedType: String?,
    knownAgents: Set<String>,
): String? {
    val type = trace?.subagentType ?: requestedType
    val identity = call?.subagentIdentity
    if (type == SELF_SPAWN && identity?.subagentKind != GRAPH_KIND) return null
    trace?.subagentAgentId?.takeIf { it.isNotEmpty() }?.let { return it }
    if (identity != null) return identity.subagentAgentId.takeIf { identity.subagentKind == AGENT_KIND }
    return requestedType?.takeIf { it in knownAgents }
}

internal fun subagentCardHeader(
    call: AgentToolCall?,
    trace: SubagentTrace?,
    isComplete: Boolean,
    knownAgents: Set<String>,
): SubagentCardHeader {
    val args = readSubagentArgs(call?.argsText())
    val intent = parseToolIntent(call?.args) ?: parseToolIntent(call?.function?.arguments)
    return SubagentCardHeader(
        agentId = subagentCardAgentId(call, trace, args.subagentType, knownAgents),
        status = subagentCardStatus(call, trace, isComplete),
        intent = intent,
        brief = args.prompt?.takeIf { it != intent },
        hasThread = args.runInBackground,
    )
}

/** A live call as the saved part it becomes, so the live and saved rows are worded by one set of rules. */
internal fun ActiveToolCall.asSavedCall(): AgentToolCall = AgentToolCall(
    id = id,
    name = name,
    args = input?.let(::JsonPrimitive),
    output = output,
    executor = executor,
    runStepStatus = closedStatus,
    runStepDurationMs = durationMs,
)

private const val SELF_SPAWN = "self"
private const val AGENT_KIND = "agent"
private const val GRAPH_KIND = "graph"
