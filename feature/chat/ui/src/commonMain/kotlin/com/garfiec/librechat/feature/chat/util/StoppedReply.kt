package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.feature.chat.components.endedByOutputProtection

/** `Constants.TOOL_CALL_LIMIT_FINISH_REASON`: the server saves such a reply `unfinished` too. */
private const val TOOL_CALL_LIMIT_FINISH_REASON = "tool_call_limit"

/**
 * The reply a Continue can extend: the last one on the path, when the server saved it cut short.
 * Null when there is none.
 *
 * Web's rule (`useGenerationsByLatest.continueSupported`) needs a `finish_reason` other than `stop`,
 * which a v0.8.8 agents reply never carries except for the tool-call limit, which it excludes: that
 * reply gets the notice ([toolCallLimitReplyId]) instead. A stopped or dropped reply is saved
 * `unfinished`, so that counts too. A reply waiting on a tool approval or a question is also
 * `unfinished`; [hasPendingAction] keeps the chip off it, since the run resumes from the docked
 * panel. A reopened chat learns of that pause only from the run status check, so until
 * [runStatusSettled] there is no chip either.
 *
 * Continue replays the user turn above the reply, so a reply with none (a chained or imported one)
 * and a compaction summary get nothing. So does a comparison's reply unless [comparing]: Continue
 * on it would save the primary's answer alone and drop the second model's. While comparing, the
 * panes offer "Keep and continue" instead, since a Continue that carries both lanes makes the
 * server rewrite both from scratch.
 */
internal fun stoppedReplyId(
    displayMessages: List<MessageNode>,
    isStreaming: Boolean,
    hasPendingAction: Boolean,
    comparing: Boolean,
    runStatusSettled: Boolean = true,
): String? {
    if (isStreaming || hasPendingAction || !runStatusSettled) return null
    val reply = displayMessages.lastOrNull()?.message ?: return null
    val turn = displayMessages.getOrNull(displayMessages.lastIndex - 1)?.message ?: return null
    val replaysTurn = turn.isCreatedByUser && reply.parentMessageId == turn.messageId
    val eligible = !reply.isCreatedByUser && !reply.error && replaysTurn &&
        !reply.isSummary() && hasParallelParts(reply) == comparing
    return reply.messageId.takeIf { eligible && reply.wasCutShort() }
}

/**
 * The reply that ran out of tool-call steps, which the tool-call-limit notice sits under: the last
 * one on the path, while no run is live or waiting on the user. Its buttons send a fresh turn, so
 * unlike [stoppedReplyId] it needs no user turn above.
 */
internal fun toolCallLimitReplyId(
    displayMessages: List<MessageNode>,
    isStreaming: Boolean,
    hasPendingAction: Boolean,
    runStatusSettled: Boolean = true,
): String? {
    if (isStreaming || hasPendingAction || !runStatusSettled) return null
    val reply = displayMessages.lastOrNull()?.message ?: return null
    val hitLimit = !reply.isCreatedByUser && reply.unfinished && reply.finishReason == TOOL_CALL_LIMIT_FINISH_REASON
    return reply.messageId.takeIf { hitLimit }
}

private fun Message.wasCutShort(): Boolean = finishReason != TOOL_CALL_LIMIT_FINISH_REASON &&
    !endedByOutputProtection() &&
    (unfinished || (finishReason != null && finishReason != "stop"))

private fun Message.isSummary(): Boolean =
    content?.let { parts -> parts.isNotEmpty() && parts.all { it.type == ContentType.SUMMARY } } == true
