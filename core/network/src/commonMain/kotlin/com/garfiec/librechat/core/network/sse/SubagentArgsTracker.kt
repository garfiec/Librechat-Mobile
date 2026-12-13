package com.garfiec.librechat.core.network.sse

import com.garfiec.librechat.core.model.StreamEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The tool name of a spawned subagent call (upstream `SUBAGENT_TOOL_NAME`). */
private const val SUBAGENT_TOOL_NAME = "subagent"

/**
 * Assembles a `subagent` call's arguments from its `on_run_step_delta` chunks for [SseEventMapper],
 * so its card has the brief and agent while the child runs. Other tools' argument deltas are not
 * followed. Per-connection state like the mapper's own; reset with it.
 */
internal class SubagentArgsTracker(private val json: Json) {

    /** Tool_call id -> the arguments streamed so far, for subagent calls announced without whole ones. */
    private val streamed = mutableMapOf<String, StringBuilder>()

    fun clear() = streamed.clear()

    /** Follows a subagent call whose [args] are not yet known: blank, a fragment, or the empty object `{}`. */
    fun onStart(toolCallId: String, toolName: String, args: String) {
        if (toolName != SUBAGENT_TOOL_NAME) return
        val whole = args.parsedObjectOrNull()
        if (whole == null) {
            streamed[toolCallId] = StringBuilder(args)
        } else if (whole.isEmpty()) {
            streamed[toolCallId] = StringBuilder()
        }
    }

    fun onComplete(toolCallId: String) {
        streamed.remove(toolCallId)
    }

    /**
     * Appends a delta's argument chunk to a followed call and, once the arguments parse as a whole
     * JSON object, returns them and stops following that call. [stepToolCallIds] maps the delta's
     * step to its call.
     */
    fun onDelta(data: JsonObject, stepToolCallIds: Map<String, String>): StreamEvent.ToolCallArgs? {
        if (streamed.isEmpty()) return null
        val deltaCall = ((data["delta"] as? JsonObject)?.get("tool_calls") as? JsonArray)?.firstOrNull() as? JsonObject
            ?: return null
        val toolCallId = (data["id"] as? JsonPrimitive)?.contentOrNull?.let { stepToolCallIds[it] }
            ?: (deltaCall["id"] as? JsonPrimitive)?.contentOrNull
            ?: return null
        val buffer = streamed[toolCallId] ?: return null
        when (val chunk = deltaCall["args"]) {
            // An object is the whole arguments, not a fragment.
            is JsonObject -> buffer.clear().append(chunk.toString())
            is JsonPrimitive -> buffer.append(chunk.contentOrNull ?: return null)
            else -> return null
        }
        val input = buffer.toString()
        if (input.parsedObjectOrNull() == null) return null
        streamed.remove(toolCallId)
        return StreamEvent.ToolCallArgs(toolCallId = toolCallId, input = input)
    }

    private fun String.parsedObjectOrNull(): JsonObject? =
        if (!trimEnd().endsWith('}')) null else runCatching { json.parseToJsonElement(this) as? JsonObject }.getOrNull()
}
