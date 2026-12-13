package com.garfiec.librechat.core.model.content

import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Manual context compaction (v0.8.8-rc3): summarize the branch up to a leaf and end without a
 * reply. The summary is persisted as the boundary every later turn starts from.
 */
object Compaction {

    /**
     * MIRRORED from upstream `isCompactedLeaf` (`packages/data-provider/src/messages.ts`).
     *
     * True when [message] is a FINISHED compaction: every part is a summary and at least one
     * carries text. A part still streaming, or one that failed, contributes nothing — which is
     * what lets an interrupted compaction be retried rather than reading as already done.
     *
     * A missing `boundary` is the same signal: only the final summary block carries one, so a part
     * holding streamed deltas alone has none.
     */
    fun isCompactedLeaf(message: Message?): Boolean {
        val content = message?.content
        if (content.isNullOrEmpty()) return false
        var usable = false
        for (part in content) {
            if (part.type != ContentType.SUMMARY || part.inline == true) return false
            if (part.summarizing == true || part.failed == true || part.boundary == null) continue
            if (summaryHasText(part)) usable = true
        }
        return usable
    }

    /**
     * MIRRORED from upstream `isUserInitiatedCompaction` (`packages/data-provider/src/messages.ts`).
     *
     * True when [message] holds a summary or error part the server marked as started by the user
     * (a manual compaction, finished or failed). Compactions stored before the marker existed
     * carry none, so callers keep their own ancestry test as the fallback. An inline summary is
     * part of an ordinary reply, never a compaction of its own.
     */
    fun isUserInitiatedCompaction(message: Message?): Boolean =
        message?.content.orEmpty().any { part ->
            (part.type == ContentType.ERROR || (part.type == ContentType.SUMMARY && part.inline != true)) &&
                part.initiatedBy == "user"
        }

    /**
     * MIRRORED from upstream `endedWithoutSummary` (`packages/data-provider/src/messages.ts`).
     *
     * True when a manual compaction failed or was stopped: it recorded a user-initiated failure and
     * no successful user-initiated summary. Such a run did not complete, so nothing queued behind
     * it may drain on its own.
     */
    fun endedWithoutSummary(content: List<MessageContentPart>?): Boolean {
        var failed = false
        for (part in content.orEmpty()) {
            if (part.initiatedBy != "user" || part.inline == true) continue
            when (part.type) {
                ContentType.SUMMARY -> {
                    if (part.failed != true) return false
                    failed = true
                }
                ContentType.ERROR -> failed = true
                else -> Unit
            }
        }
        return failed
    }

    /**
     * MIRRORED from upstream `coveredByCompaction` (`packages/data-provider/src/compactionHistory.ts`).
     *
     * The ids a persisted checkpoint covers: every message holding a usable summary part, and all of
     * its ancestors. The server refuses to delete one (`compaction_history_locked`). Rows the server
     * marks `hasCheckpointSummary` without a summary part aren't decoded; its 409 covers them.
     */
    fun coveredByCompaction(messages: List<Message>): Set<String> {
        val covered = HashSet<String>()
        var parents: Map<String, String?>? = null
        for (message in messages) {
            if (message.content.orEmpty().none(::isUsableSummaryPart)) continue
            val tree = parents ?: messages.associate { it.messageId to it.parentMessageId }.also { parents = it }
            var id: String? = message.messageId
            while (id != null && id in tree && covered.add(id)) id = tree[id]
        }
        return covered
    }

    /** MIRRORED from upstream `isUsableSummaryPart`: a finished, non-empty summary. */
    private fun isUsableSummaryPart(part: MessageContentPart): Boolean =
        part.type == ContentType.SUMMARY &&
            part.failed != true &&
            part.summarizing != true &&
            !(part.content is JsonArray && part.boundary == null) &&
            summaryHasText(part)

    /**
     * MIRRORED from upstream `supportsCompaction`. An Assistants thread lives on the provider, so a
     * summary inserted into the local history would compact nothing.
     */
    fun supportsCompaction(endpoint: String?): Boolean =
        !endpoint.isNullOrBlank() &&
            !endpoint.equals("assistants", ignoreCase = true) &&
            !endpoint.equals("azureAssistants", ignoreCase = true)

    /**
     * The text a summary part carries. `content` is an array of `{type,text}` blocks, a raw
     * string, or absent — in which case the legacy top-level `text` is the fallback. Mirrors the
     * same three shapes the renderer handles.
     */
    fun summaryText(part: MessageContentPart): String {
        val content = part.content
        if (content is JsonArray) {
            return content.joinToString("") { element ->
                val item = element as? JsonObject ?: return@joinToString ""
                if ((item["type"] as? JsonPrimitive)?.contentOrNull != "text") return@joinToString ""
                (item["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            }
        }
        if (content is JsonPrimitive && content.isString) return content.content
        return part.text.orEmpty()
    }

    private fun summaryHasText(part: MessageContentPart): Boolean = summaryText(part).isNotBlank()
}
