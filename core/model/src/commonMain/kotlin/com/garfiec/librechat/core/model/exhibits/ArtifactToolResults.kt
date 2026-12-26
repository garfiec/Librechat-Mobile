package com.garfiec.librechat.core.model.exhibits

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The tools with which an agent works on library artifacts (upstream `exhibits.ts`). */
object ArtifactTools {
    const val CREATE = "create_artifact"
    const val UPDATE = "update_artifact"
    const val READ = "read_artifact"
    const val LIST = "list_artifacts"
    const val INSPECT = "inspect_artifact"
    const val GUIDE = "artifact_guide"

    val all = setOf(CREATE, UPDATE, READ, LIST, INSPECT, GUIDE)

    /** The calls a chat draws an artifact row for (upstream `ROW_TOOLS`). */
    val rows = setOf(CREATE, UPDATE, READ)

    /** Writers name their artifact while the arguments arrive, so they are never "Preparing". */
    fun isWriter(name: String?): Boolean = name == CREATE || name == UPDATE

    fun isArtifactTool(name: String?): Boolean = name in all
}

/** What the result of an artifact tool says about the one artifact it is about. */
data class ArtifactToolResult(
    /** Null in a shared chat whose artifact was not shared with it. */
    val artifactId: String?,
    val version: Int,
    val kind: String,
    val title: String,
    /** Problems found when the version was displayed to the person. */
    val problems: Int? = null,
    /** The MCP tools the page of this version may call. */
    val live: List<ArtifactLiveTool> = emptyList(),
)

data class ArtifactLiveTool(val server: String, val tool: String)

/** How an artifact call ended, read off its output. */
sealed interface ArtifactCallOutcome {
    /** It published or read [result]; [shared] is a shared chat's reader view of it. */
    data class Done(val result: ArtifactToolResult, val shared: Boolean = false) : ArtifactCallOutcome

    /** A writer was refused and saved nothing. [code] is the reason, null when none was given. */
    data class Refused(val code: String?) : ArtifactCallOutcome

    /** An answer that does not say whether anything was saved, such as after a lost connection. */
    data object Unknown : ArtifactCallOutcome

    /**
     * In a shared chat whose artifact was not shared with it: [result] is what is left to see, and
     * [ended] `failed`, `unknown` or `stopped` for a call that did not do what it was meant to.
     */
    data class Locked(val result: ArtifactToolResult?, val ended: String?) : ArtifactCallOutcome
}

/** Port of upstream `parseArtifactResult` / `parseRefusal` / `parseLockedOutcome`. */
object ArtifactToolResults {
    private val RESULT = Regex(
        "^\\{(?:(?:\"shared\":true,)?\"artifact_id\":\"([\\w-]+)\"|\"shared\":false),\"version\":(\\d+)," +
            "(?:\"live_version\":\\d+,)?\"kind\":\"(html|react|document|diagram)\"," +
            "\"title\":\"((?:[^\"\\\\\\n]|\\\\.)*)" +
            "(?:\"(?:,\"problems\":(\\d+))?" +
            "(?:,\"live\":(\\[(?:\\[\"(?:[^\"\\\\]|\\\\.)*\",\"(?:[^\"\\\\]|\\\\.)*\"\\],?)+\\]))?)?",
    )
    private val REFUSED = Regex("^\\{\"saved\":false,")
    private val REFUSED_CODE = Regex("\"error\":\\{\"code\":\"(\\w+)\"")
    private val UNKNOWN = Regex("^\\{\"error\":\\{")
    private val LOCKED_OUTCOME = Regex("^\\{\"shared\":false,\"outcome\":\"(failed|unknown|stopped)\"")
    private const val LOCKED = "{\"shared\":false"
    private const val INCLUDED = "{\"shared\":true"
    private val LOCKED_FAILURES = setOf("failed", "unknown")

    fun parse(output: String?): ArtifactToolResult? {
        val match = output?.let(RESULT::find) ?: return null
        val groups = match.groupValues
        return ArtifactToolResult(
            artifactId = groups[1].ifEmpty { null },
            version = groups[2].toIntOrNull() ?: return null,
            kind = groups[3],
            title = unquote(groups[4]),
            problems = groups[5].toIntOrNull(),
            live = readTools(groups[6]),
        )
    }

    /** Null while the call has not answered. */
    fun outcome(toolName: String?, output: String?): ArtifactCallOutcome? {
        if (output.isNullOrEmpty()) return null
        if (output.startsWith(LOCKED)) {
            val ended = LOCKED_OUTCOME.find(output)?.groupValues?.get(1)
            return ArtifactCallOutcome.Locked(parse(output), ended)
        }
        val parsed = parse(output)
        if (parsed != null) return ArtifactCallOutcome.Done(parsed, shared = output.startsWith(INCLUDED))
        if (!ArtifactTools.isWriter(toolName)) return null
        return when {
            UNKNOWN.containsMatchIn(output) -> ArtifactCallOutcome.Unknown
            REFUSED.containsMatchIn(output) -> ArtifactCallOutcome.Refused(REFUSED_CODE.find(output)?.groupValues?.get(1))
            else -> null
        }
    }

    /** A writer that did not save a version: counted as failed in its group (upstream `parseRefusal`). */
    fun isRefusal(toolName: String?, output: String?): Boolean = when (val outcome = outcome(toolName, output)) {
        is ArtifactCallOutcome.Refused, ArtifactCallOutcome.Unknown -> ArtifactTools.isWriter(toolName)
        is ArtifactCallOutcome.Locked -> ArtifactTools.isWriter(toolName) && outcome.ended in LOCKED_FAILURES
        else -> false
    }

    /** [text] is empty or a list of `[server, tool]` pairs; the pattern lets nothing else through. */
    private fun readTools(text: String): List<ArtifactLiveTool> = runCatching {
        Json.decodeFromString<List<List<String>>>(text).map { (server, tool) -> ArtifactLiveTool(server, tool) }
    }.getOrDefault(emptyList())

    private fun unquote(text: String): String =
        runCatching { (Json.parseToJsonElement("\"$text\"") as JsonPrimitive).contentOrNull }.getOrNull() ?: text
}
