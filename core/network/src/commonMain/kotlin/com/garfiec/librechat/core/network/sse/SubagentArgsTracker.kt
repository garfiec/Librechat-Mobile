package com.garfiec.librechat.core.network.sse

import com.garfiec.librechat.core.model.StreamEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The tool name of a spawned subagent call (upstream `SUBAGENT_TOOL_NAME`). */
private const val SUBAGENT_TOOL_NAME = "subagent"

/** Upstream `PROMPT_KEYS`: the first non-blank of these is the brief. */
private val PROMPT_KEYS = listOf("prompt", "description", "task", "instructions")

/** `: "value"` after a key, tolerating a missing closing quote (upstream `VALUE_REGEX`). */
private val VALUE_REGEX = Regex("""^\s*:\s*"((?:[^"\\]|\\.)*)(")?""")

/**
 * Assembles a `subagent` call's arguments from its `on_run_step_delta` chunks for [SseEventMapper],
 * so its card has the brief and agent while the child runs. Other tools' argument deltas are not
 * followed. Per-connection state like the mapper's own; reset with it.
 */
internal class SubagentArgsTracker(private val json: Json) {

    /** Tool_call id -> the arguments streamed so far, for subagent calls announced without whole ones. */
    private val streamed = mutableMapOf<String, StringBuilder>()

    /** Tool_call id -> the partial arguments last emitted for it, so an unchanged read is not re-emitted. */
    private val emittedPartial = mutableMapOf<String, String>()

    fun clear() {
        streamed.clear()
        emittedPartial.clear()
    }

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

    /**
     * Re-follows the subagent calls still streaming when a resume `sync` frame arrives: the reconnect
     * reset this tracker and [stepToolCallIds], and their `on_run_step` came before it. Seeds each from
     * the arguments `aggregatedContent` has gathered so far.
     */
    fun onSync(resumeState: JsonObject, stepToolCallIds: MutableMap<String, String>) {
        val steps = resumeState["runSteps"] as? JsonArray ?: return
        val gathered = (resumeState["aggregatedContent"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("tool_call") as? JsonObject }
            .associateBy { (it["id"] as? JsonPrimitive)?.contentOrNull }
        steps.mapNotNull { it as? JsonObject }.forEach { step ->
            val stepId = (step["id"] as? JsonPrimitive)?.contentOrNull
            val call = ((step["stepDetails"] as? JsonObject)?.get("tool_calls") as? JsonArray)?.firstOrNull() as? JsonObject
            val toolCallId = (call?.get("id") as? JsonPrimitive)?.contentOrNull
            val part = gathered[toolCallId]
            val finished = part?.get("output").let { it != null && it !is JsonNull }
            if (stepId == null || toolCallId == null || finished) return@forEach
            if ((call["name"] as? JsonPrimitive)?.contentOrNull != SUBAGENT_TOOL_NAME) return@forEach
            stepToolCallIds[stepId] = toolCallId
            onStart(toolCallId, SUBAGENT_TOOL_NAME, argsText(part?.get("args") ?: call["args"]))
        }
    }

    private fun argsText(args: JsonElement?): String = when (args) {
        null, is JsonNull -> ""
        is JsonPrimitive -> args.contentOrNull.orEmpty()
        else -> args.toString()
    }

    fun onComplete(toolCallId: String) {
        streamed.remove(toolCallId)
        emittedPartial.remove(toolCallId)
    }

    /**
     * Appends a delta's argument chunk to a followed call. Once the arguments parse as a whole JSON
     * object, returns them and stops following that call; before that, returns the brief as far as it
     * has streamed (and the type once its value has closed) whenever that read changes, as web does.
     * [stepToolCallIds] maps the delta's step to its call.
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
        return argsEvent(toolCallId, buffer.toString())
    }

    private fun argsEvent(toolCallId: String, input: String): StreamEvent.ToolCallArgs? {
        if (input.parsedObjectOrNull() == null) {
            val partial = partialArgs(input)
            if (partial == null || emittedPartial[toolCallId] == partial) return null
            emittedPartial[toolCallId] = partial
            return StreamEvent.ToolCallArgs(toolCallId = toolCallId, input = partial)
        }
        streamed.remove(toolCallId)
        emittedPartial.remove(toolCallId)
        return StreamEvent.ToolCallArgs(toolCallId = toolCallId, input = input)
    }

    /** The streamed brief and closed type of incomplete [args] as a JSON object, or null before the brief starts. */
    private fun partialArgs(args: String): String? {
        val prompt = PROMPT_KEYS.firstNotNullOfOrNull { key ->
            stringField(args, key, closed = false)?.takeIf { it.isNotBlank() }?.let { key to it }
        } ?: return null
        val type = stringField(args, "subagent_type", closed = true)?.takeIf { it.isNotEmpty() }
        return buildJsonObject {
            put(prompt.first, prompt.second)
            if (type != null) put("subagent_type", type)
        }.toString()
    }

    private fun stringField(args: String, key: String, closed: Boolean): String? {
        val at = args.indexOf("\"$key\"")
        if (at < 0) return null
        val match = VALUE_REGEX.find(args.substring(at + key.length + 2)) ?: return null
        val settled = match.groupValues[2].isNotEmpty()
        if (closed && !settled) return null
        return unescape(match.groupValues[1])
    }

    /** Decodes a JSON string body, dropping a trailing escape the stream has cut short. */
    private fun unescape(raw: String): String? {
        var body = raw
        repeat(MAX_CUT_ESCAPE) {
            runCatching { return (json.parseToJsonElement("\"$body\"") as? JsonPrimitive)?.contentOrNull }
            if (body.isEmpty()) return null
            body = body.dropLast(1)
        }
        return null
    }

    private fun String.parsedObjectOrNull(): JsonObject? =
        if (!trimEnd().endsWith('}')) null else runCatching { json.parseToJsonElement(this) as? JsonObject }.getOrNull()

    private companion object {
        /** The longest escape a cut can leave dangling: `\uXXX`. */
        const val MAX_CUT_ESCAPE = 6
    }
}
