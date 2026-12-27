package com.garfiec.librechat.core.network.sse

import com.garfiec.librechat.core.model.mcp.mcpOAuthPromptOwnerId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Restores what [SseEventMapper] knows about each step from a resume `sync` frame's `runSteps`: the
 * server never sends `on_run_step` again for them, and later frames name only the step. In order,
 * because a sign-in step takes its agent from a step before it.
 */
internal fun restoreRunSteps(
    runSteps: JsonElement?,
    stepAgentContext: MutableMap<String, Pair<String?, Int?>>,
    stepToolCallIds: MutableMap<String, String>,
) {
    for (item in runSteps as? JsonArray ?: return) {
        val step = item as? JsonObject ?: continue
        val stepId = (step["id"] as? JsonPrimitive)?.contentOrNull ?: continue
        step.firstToolCallId()?.let { stepToolCallIds[stepId] = it }
        val agentId = (step["agentId"] as? JsonPrimitive)?.contentOrNull
        val groupId = (step["groupId"] as? JsonPrimitive)?.intOrNull
        val context = if (agentId != null || groupId != null) {
            agentId to groupId
        } else {
            mcpOAuthPromptAgentContext(step, stepAgentContext, stepToolCallIds)
        }
        context?.let { stepAgentContext[stepId] = it }
    }
}

/**
 * A synthetic MCP sign-in step carries no agent, and in Compare two lanes can prompt at once:
 * it belongs to the agent of the call or step its `oauth:` id names, never the latest run step's.
 */
internal fun mcpOAuthPromptAgentContext(
    step: JsonObject,
    stepAgentContext: Map<String, Pair<String?, Int?>>,
    stepToolCallIds: Map<String, String>,
): Pair<String?, Int?>? {
    val ownerId = mcpOAuthPromptOwnerId(step.firstToolCallId()) ?: return null
    val ownerStepId = ownerId.takeIf { it in stepAgentContext }
        ?: stepToolCallIds.entries.firstOrNull { it.value == ownerId }?.key
    return ownerStepId?.let { stepAgentContext[it] }
}

private fun JsonObject.firstToolCallId(): String? {
    val call = ((this["stepDetails"] as? JsonObject)?.get("tool_calls") as? JsonArray)?.firstOrNull() as? JsonObject
    return (call?.get("id") as? JsonPrimitive)?.contentOrNull
}
