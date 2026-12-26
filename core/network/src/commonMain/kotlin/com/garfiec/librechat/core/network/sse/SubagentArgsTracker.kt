package com.garfiec.librechat.core.network.sse

import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.exhibits.ArtifactTools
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
 * so its card has the brief and agent while the child runs, and a `create_artifact` call's as far as
 * its title, so its row names the artifact while the files arrive. Other tools' argument deltas are
 * not followed. Per-connection state like the mapper's own; reset with it.
 */
internal class SubagentArgsTracker(private val json: Json) {

    /** Tool_call id -> the arguments streamed so far, for subagent calls announced without whole ones. */
    private val streamed = mutableMapOf<String, StringBuilder>()

    /** Tool_call id -> the partial arguments last emitted for it, so an unchanged read is not re-emitted. */
    private val emittedPartial = mutableMapOf<String, String>()

    /** Tool_call id -> the arguments streamed so far, for artifacts whose title is not whole yet. */
    private val untitled = mutableMapOf<String, StringBuilder>()

    fun clear() {
        streamed.clear()
        untitled.clear()
        emittedPartial.clear()
    }

    /** Follows a subagent or `create_artifact` call whose [args] are not yet known: blank, a fragment, or the empty object `{}`. */
    fun onStart(toolCallId: String, toolName: String, args: String) {
        val followed = when (toolName) {
            SUBAGENT_TOOL_NAME -> streamed
            ArtifactTools.CREATE -> if (stringField(args, TITLE_KEY, closed = true) == null) untitled else return
            else -> return
        }
        val whole = args.parsedObjectOrNull()
        if (whole == null) {
            followed[toolCallId] = StringBuilder(args)
        } else if (whole.isEmpty()) {
            followed[toolCallId] = StringBuilder()
        }
    }

    /**
     * Re-follows the calls still streaming when a resume `sync` frame arrives, whose `on_run_step` may
     * have come before it. Seeds each from the arguments `aggregatedContent` has gathered so far. These
     * replace what was followed before: chunks sent during a cut are only in the snapshot.
     */
    fun onSync(resumeState: JsonObject, stepToolCallIds: MutableMap<String, String>) {
        val steps = resumeState["runSteps"] as? JsonArray ?: return
        clear()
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
            val toolName = (call["name"] as? JsonPrimitive)?.contentOrNull
            if (toolName != SUBAGENT_TOOL_NAME && toolName != ArtifactTools.CREATE) return@forEach
            stepToolCallIds[stepId] = toolCallId
            onStart(toolCallId, toolName, argsText(part?.get("args") ?: call["args"]))
        }
    }

    private fun argsText(args: JsonElement?): String = when (args) {
        null, is JsonNull -> ""
        is JsonPrimitive -> args.contentOrNull.orEmpty()
        else -> args.toString()
    }

    fun onComplete(toolCallId: String) {
        streamed.remove(toolCallId)
        untitled.remove(toolCallId)
        emittedPartial.remove(toolCallId)
    }

    /**
     * Appends a delta's argument chunk to a followed call. Once the arguments parse as a whole JSON
     * object, returns them and stops following that call; before that, returns the brief as far as it
     * has streamed (and the type once its value has closed) whenever that read changes, as web does.
     * An artifact's title comes back the same way, and following it stops once the title has closed.
     * [stepToolCallIds] maps the delta's step to its call.
     */
    fun onDelta(data: JsonObject, stepToolCallIds: Map<String, String>): StreamEvent.ToolCallArgs? {
        if (streamed.isEmpty() && untitled.isEmpty()) return null
        val deltaCall = ((data["delta"] as? JsonObject)?.get("tool_calls") as? JsonArray)?.firstOrNull() as? JsonObject
            ?: return null
        val toolCallId = (data["id"] as? JsonPrimitive)?.contentOrNull?.let { stepToolCallIds[it] }
            ?: (deltaCall["id"] as? JsonPrimitive)?.contentOrNull
            ?: return null
        val buffer = streamed[toolCallId] ?: untitled[toolCallId] ?: return null
        when (val chunk = deltaCall["args"]) {
            // An object is the whole arguments, not a fragment.
            is JsonObject -> buffer.clear().append(chunk.toString())
            is JsonPrimitive -> buffer.append(chunk.contentOrNull ?: return null)
            else -> return null
        }
        return if (toolCallId in untitled) titleEvent(toolCallId, buffer.toString()) else argsEvent(toolCallId, buffer.toString())
    }

    private fun titleEvent(toolCallId: String, input: String): StreamEvent.ToolCallArgs? {
        val title = stringField(input, TITLE_KEY, closed = false)
        val closed = stringField(input, TITLE_KEY, closed = true) != null
        if (closed || input.length > MAX_TITLE_ARGS) untitled.remove(toolCallId)
        if (title.isNullOrBlank()) return null
        val partial = buildJsonObject { put(TITLE_KEY, title) }.toString()
        if (emittedPartial.put(toolCallId, partial) == partial) return null
        return StreamEvent.ToolCallArgs(toolCallId = toolCallId, input = partial)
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

        const val TITLE_KEY = "title"

        /** Every delta re-reads the text, so a call that writes whole files before its title goes without. */
        const val MAX_TITLE_ARGS = 16 * 1024
    }
}
