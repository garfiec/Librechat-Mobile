package com.garfiec.librechat.core.notifications

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.getOrNull
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.PendingActionTypes
import com.garfiec.librechat.core.model.ToolApprovalDecisions
import com.garfiec.librechat.core.model.ToolApprovalRequest
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.model.schedule.FixedSchedulePause
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Clock

/**
 * A fixed-chat run's pause that its notification may decide: one tool call, not one of the server's
 * code tools, whose policy allows a plain approve and whose arguments fit in a line. [server] is the
 * MCP server of an MCP tool.
 */
data class QuickApproval(
    val runId: String,
    val toolCallId: String,
    val tool: String,
    val server: String?,
    val arguments: String,
    val canReject: Boolean,
)

/** What a notification's Approve or Reject acts on, carried by the action as [encode]d text. */
data class QuickDecisionTarget(
    val accountId: AccountId,
    val scheduleId: String,
    val name: String,
    val conversationId: String,
    val runId: String,
    val toolCallId: String,
) {
    fun encode(): String = buildJsonObject {
        put(KEY_ACCOUNT, accountId.value)
        put(KEY_SCHEDULE, scheduleId)
        put(KEY_NAME, name)
        put(KEY_CONVERSATION, conversationId)
        put(KEY_RUN, runId)
        put(KEY_CALL, toolCallId)
    }.toString()

    companion object {
        /** Null for text this build didn't write. */
        fun decode(text: String): QuickDecisionTarget? {
            val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
            fun field(key: String) = (obj[key] as? JsonPrimitive)?.contentOrNull
            return QuickDecisionTarget(
                accountId = AccountId(field(KEY_ACCOUNT) ?: return null),
                scheduleId = field(KEY_SCHEDULE) ?: return null,
                name = field(KEY_NAME).orEmpty(),
                conversationId = field(KEY_CONVERSATION) ?: return null,
                runId = field(KEY_RUN) ?: return null,
                toolCallId = field(KEY_CALL) ?: return null,
            )
        }

        private const val KEY_ACCOUNT = "account"
        private const val KEY_SCHEDULE = "schedule"
        private const val KEY_NAME = "name"
        private const val KEY_CONVERSATION = "conversation"
        private const val KEY_RUN = "run"
        private const val KEY_CALL = "call"
    }
}

/** Most characters of arguments a notification shows and lets the owner approve unread. */
internal const val QUICK_APPROVAL_MAX_ARGUMENTS = 200

/**
 * [pause] as a [QuickApproval], or null when it has to be read on the review screen: a question, more
 * than one call, a server code tool (it edits files or runs commands), a policy without a plain
 * approve, or arguments too long for one line.
 */
internal fun quickApprovalOf(runId: String, pause: FixedSchedulePause): QuickApproval? {
    val payload = pause.payload?.takeIf { it.type == PendingActionTypes.TOOL_APPROVAL } ?: return null
    val call = payload.actionRequests.singleOrNull()?.takeIf { it.source != ToolApprovalRequest.SOURCE_LIBRECHAT_CODE } ?: return null
    val allowed = payload.reviewConfigs.firstOrNull { it.toolCallId == call.toolCallId }?.allowedDecisions
        ?.takeIf { ToolApprovalDecisions.APPROVE in it } ?: return null
    val arguments = argumentsLine(call.arguments)?.takeIf { it.length <= QUICK_APPROVAL_MAX_ARGUMENTS } ?: return null
    val mcp = call.name.lastIndexOf(MCP_DELIMITER).takeIf { it > 0 }
    return QuickApproval(
        runId = runId,
        toolCallId = call.toolCallId,
        tool = mcp?.let { call.name.substring(0, it) } ?: call.name,
        server = mcp?.let { call.name.substring(it + MCP_DELIMITER.length) }?.takeIf { it.isNotBlank() },
        arguments = arguments,
        canReject = ToolApprovalDecisions.REJECT in allowed,
    )
}

/** Upstream `Constants.mcp_delimiter`: an MCP tool is named `<tool>_mcp_<server>`. */
private const val MCP_DELIMITER = "_mcp_"

/** `key: value` pairs for an object of plain values, the text of a string; null for anything nested. */
private fun argumentsLine(arguments: JsonElement?): String? = when (arguments) {
    null, JsonNull -> ""
    is JsonPrimitive -> arguments.contentOrNull?.let { text ->
        runCatching { Json.parseToJsonElement(text) }.getOrNull()?.takeIf { it is JsonObject }?.let(::argumentsLine) ?: text
    }
    is JsonObject -> {
        val pairs = arguments.entries.map { (key, value) ->
            val plain = (value as? JsonPrimitive)?.takeIf { value !is JsonNull }?.contentOrNull ?: return null
            "$key: $plain"
        }
        pairs.joinToString(", ")
    }
    is JsonArray -> null
}

/**
 * Decides a fixed-chat run's pause from its notification ([ScheduledRunNotification.quickApproval]).
 * The pause is read again at the moment of the decision, so a pause decided elsewhere, moved on, or no
 * longer safe to decide unread is never answered blind; that case, like any refusal, re-posts the
 * notice without its actions, opening the review.
 */
class FixedRunQuickDecisions(
    private val scheduleRepository: ScheduleRepository,
    private val accounts: ActiveAccountProvider,
    private val notifier: PlatformNotifier,
    private val notifications: ReplyNotifications,
    private val clock: Clock = Clock.System,
) {
    private val claimed = mutableSetOf<String>()

    /**
     * Takes the notification's buttons away the moment one is tapped, before [decide] is sent; false for
     * a repeat tap on the same pause, which must send nothing. Call on the main thread.
     */
    fun claim(target: QuickDecisionTarget): Boolean {
        if (!claimed.add("${target.runId}/${target.toolCallId}")) return false
        notifier.cancel(reviewNotificationKey(target.conversationId))
        return true
    }

    /** What the notification for [scheduleId]'s run waiting in [conversationId] may decide, if anything. */
    suspend fun offerFor(scheduleId: String, conversationId: String): QuickApproval? {
        val runId = pausedRun(scheduleId, conversationId) ?: return null
        val pause = scheduleRepository.getFixedRunPause(runId).getOrNull()?.takeIf { it.conversationId == conversationId }
        return pause?.let { quickApprovalOf(runId, it) }
    }

    /** Sends [approve] or reject for [target]; false when it couldn't, which is then said. */
    suspend fun decide(target: QuickDecisionTarget, approve: Boolean): Boolean {
        // A decision is the active account's: another account's would act where the user isn't.
        accounts.state.first { it !is AccountState.Warming }
        val pause = if (accounts.currentAccountId() == target.accountId) {
            scheduleRepository.getFixedRunPause(target.runId).getOrNull()
                ?.takeIf { it.conversationId == target.conversationId && it.expiresAt > clock.now().toEpochMilliseconds() }
        } else {
            null
        }
        val offer = pause?.let { quickApprovalOf(target.runId, it) }
        val sendable = offer != null && offer.toolCallId == target.toolCallId && (approve || offer.canReject)
        val sent = sendable && pause != null && scheduleRepository.resumeFixedRun(
            pause,
            listOf(ToolApprovalResolution(target.toolCallId, if (approve) ToolApprovalDecisions.APPROVE else ToolApprovalDecisions.REJECT)),
        ) is Result.Success
        if (sent) {
            notifier.cancel(reviewNotificationKey(target.conversationId))
        } else {
            notifications.announce(
                ScheduledRunNotification(
                    accountId = target.accountId,
                    scheduleId = target.scheduleId,
                    name = target.name,
                    conversationId = target.conversationId,
                    outcome = ScheduledRunOutcome.NeedsApproval,
                    reviewsFixedRun = true,
                    decisionFailed = true,
                ),
            )
        }
        return sent
    }

    /** The schedule's run waiting in the chat, from the newest history pages. */
    private suspend fun pausedRun(scheduleId: String, conversationId: String): String? {
        var cursor: String? = null
        repeat(PAGES_SEARCHED) {
            val page = scheduleRepository.listRunHistory(before = cursor, limit = PAGE_SIZE).getOrNull() ?: return null
            page.runs.firstOrNull {
                it.scheduleId == scheduleId && it.status == ScheduleRunStatus.REQUIRES_ACTION &&
                    (it.conversationId == null || it.conversationId == conversationId)
            }?.let { return it.id }
            cursor = page.next ?: return null
        }
        return null
    }

    private companion object {
        const val PAGE_SIZE = 50
        const val PAGES_SEARCHED = 2
    }
}
