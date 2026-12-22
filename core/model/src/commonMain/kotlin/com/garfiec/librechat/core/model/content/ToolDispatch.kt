package com.garfiec.librechat.core.model.content

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The tool a dispatcher call ran (`tool_call.dispatched`); [args] is a JSON string or object. */
@Serializable
data class DispatchedToolCall(val name: String, val args: JsonElement? = null)

/** Name of the agents SDK dispatcher tool that reaches tools added mid-conversation. */
const val TOOL_DISPATCHER_NAME = "call_tool"

/**
 * The call a card shows: a dispatcher call keeps the model's form (`name` is [TOOL_DISPATCHER_NAME]),
 * so cards route on the tool it ran: `dispatched` once complete, else the dispatcher's own
 * `{ name, arguments }`. Port of upstream `resolveDisplayToolCall` (`toolDispatch.ts`).
 */
fun AgentToolCall.displayed(): AgentToolCall {
    dispatched?.let { return copy(name = it.name, args = it.args) }
    if (name != TOOL_DISPATCHER_NAME) return this
    val target = dispatcherTarget(args) ?: return this
    return copy(name = target.first, args = JsonPrimitive(target.second))
}

/**
 * The (name, args) a live card shows for [name] and its raw [args] text: the dispatched tool once
 * the dispatcher's arguments parse, else the call as it is.
 */
fun displayedToolCall(name: String, args: String?): Pair<String, String?> {
    if (name != TOOL_DISPATCHER_NAME || args == null) return name to args
    val parsed = runCatching { Json.parseToJsonElement(args) }.getOrNull()
    return dispatcherTarget(parsed) ?: (name to args)
}

/** The dispatcher's target name and its arguments as JSON text, or null until they parse. */
private fun dispatcherTarget(args: JsonElement?): Pair<String, String>? {
    val obj = when (args) {
        is JsonObject -> args
        is JsonPrimitive -> if (args.isString) {
            runCatching { Json.parseToJsonElement(args.content) }.getOrNull() as? JsonObject
        } else {
            null
        }
        else -> null
    } ?: return null
    val target = (obj["name"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    if (target.isNullOrEmpty()) return null
    val inner = obj["arguments"]
    val text = when {
        inner is JsonPrimitive && inner.isString -> inner.content
        inner == null || inner is JsonNull -> "{}"
        else -> inner.toString()
    }
    return target to text
}
