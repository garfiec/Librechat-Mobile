package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.exhibits.ArtifactTools
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.activity_running_code
import com.garfiec.librechat.feature.chat.resources.files_searching
import com.garfiec.librechat.feature.chat.resources.label_thinking
import com.garfiec.librechat.feature.chat.resources.sandbox_starting
import com.garfiec.librechat.feature.chat.resources.side_chat_running_tool
import com.garfiec.librechat.feature.chat.resources.tool_preparing
import com.garfiec.librechat.feature.chat.resources.web_searching
import com.garfiec.librechat.feature.chat.util.ContentGroup
import com.garfiec.librechat.feature.chat.util.IndexedContentPart
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.garfiec.librechat.feature.chat.viewmodel.displayed
import org.jetbrains.compose.resources.stringResource

/** The live reply's tool calls that fold into its one activity row, and what drawing them needs. */
@Immutable
class LiveWork(
    val calls: List<ActiveToolCall>,
    val attachments: List<Attachment>,
    val baseUrl: String,
    val showImageDescriptions: Boolean,
    val sandboxStartingToolCallIds: Set<String>,
    /** The reply's most recent call, folded or not. */
    val latestCallId: String?,
    val replyLength: () -> Int,
)

/**
 * Whether a running reply folds this call away. A call that waits on the user (a sign-in, a
 * question), or that is a result or a conversation of its own (an image, a subagent), stays in view.
 */
internal fun ActiveToolCall.foldsWhileLive(): Boolean {
    val name = displayed().name
    val lower = name.lowercase()
    return !(authUrl != null && !isComplete) &&
        lower != ToolConstants.SUBAGENT &&
        !isAskUserQuestionToolCall(lower) &&
        !isImageGenToolCall(lower) &&
        !name.startsWith(ToolConstants.LC_TRANSFER_TO_PREFIX)
}

/** Whether the live reply's thought and calls share one row, by the saved message's own rule. */
internal fun foldsLiveActivity(hasThinking: Boolean, calls: Int): Boolean = calls >= 2 || (calls == 1 && hasThinking)

/** Whether [LiveActivity] itself shows that the reply is still being worked on, with a spinner. */
internal fun liveActivityIsBusy(hasThinking: Boolean, calls: List<ActiveToolCall>, answering: Boolean): Boolean =
    // A lone artifact call draws a card, which has no spinner of its own.
    calls.any { it.isRunning() && (it.displayed().name !in ArtifactTools.rows || foldsLiveActivity(hasThinking, calls.size)) } ||
        (!answering && (hasThinking || calls.size >= 2))

private fun ActiveToolCall.isRunning() = toolCallVerdict(closedStatus, isComplete) == ToolCallVerdict.RUNNING

/**
 * The live reply's work above its text: a lone thought or call as its own row, more than that as one
 * [ActivityGroup] whose header says what is happening now and, once the answer is being written,
 * what happened. The saved message draws the same group in its place, so nothing moves at the end.
 */
@Composable
internal fun LiveActivity(
    thinking: String,
    work: LiveWork?,
    answering: Boolean,
    fontSizeMultiplier: Float,
    useKatex: Boolean,
    modifier: Modifier = Modifier,
) {
    val calls = work?.calls.orEmpty()
    val hasThinking = thinking.isNotBlank()
    if (!hasThinking && calls.isEmpty()) return
    val grouped = foldsLiveActivity(hasThinking, calls.size)
    val rows: @Composable () -> Unit = {
        if (hasThinking) {
            Column {
                ThinkingContentPart(
                    thinkingText = thinking,
                    fontSizeMultiplier = fontSizeMultiplier,
                    useKatex = useKatex,
                    stateKey = "streaming",
                    streaming = true,
                    busy = !grouped && !answering,
                )
            }
        }
        work?.calls?.forEach { call ->
            key(call.id) {
                Column {
                    StreamingToolCallCard(
                        toolCall = call,
                        baseUrl = work.baseUrl,
                        streamingAttachments = work.attachments,
                        showImageDescriptions = work.showImageDescriptions,
                        sandboxStarting = call.id in work.sandboxStartingToolCallIds,
                        isLatestStep = call.id == work.latestCallId,
                        replyLength = work.replyLength,
                        hideAttachments = grouped,
                    )
                }
            }
        }
    }
    Column(modifier = modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        if (!grouped || work == null) {
            rows()
            return@Column
        }
        val group = remember(calls, hasThinking) { liveGroup(calls, hasThinking) }
        val parts = remember(group) { group.entries.map { it.part } }
        val scope = LocalExpansionScope.current
        val expansions = LocalExpansionStates.current
        // The group forms around a row the user may be reading: it starts open then, not folded over it.
        val reading = remember(expansions, scope) {
            expansions?.anyOpen(scope, calls.map { it.id } + LIVE_REPLY) == true
        }
        ActivityGroup(
            group = group,
            outcome = remember(group, work.attachments) {
                val running = calls.filterNot { it.isComplete }.mapTo(HashSet()) { it.id }
                activityGroupOutcome(group, work.attachments, running)
            },
            stateKey = "live",
            live = true,
            initiallyExpanded = reading,
            liveLabel = liveLabel(calls, answering, work.sandboxStartingToolCallIds),
            searchHeader = remember(group, work.attachments) { searchGroupHeader(group, work.attachments) },
            hoistedAttachments = {
                ActivityGroupOutput(
                    parts = parts,
                    toolCallIds = calls.map { it.id },
                    attachments = work.attachments,
                    baseUrl = work.baseUrl,
                    stateKey = "live",
                    live = true,
                )
            },
            body = rows,
        )
    }
}

/** What the reply is doing now, or null once its answer is being written with nothing running. */
@Composable
private fun liveLabel(calls: List<ActiveToolCall>, answering: Boolean, sandboxStarting: Set<String>): String? {
    val running = calls.lastOrNull { it.isRunning() }?.displayed()
        ?: return if (answering) null else stringResource(Res.string.label_thinking)
    val name = running.name
    val lower = name.lowercase()
    val preparing = preparingToolLabel(running)
    return when {
        running.id in sandboxStarting -> stringResource(Res.string.sandbox_starting)
        parseToolName(name).source != null ->
            stringResource(Res.string.side_chat_running_tool, toolDisplayName(name))
        isCodeExecutionToolCall(lower) -> stringResource(Res.string.activity_running_code)
        isWebSearchToolCall(lower) -> stringResource(Res.string.web_searching)
        isFileSearchToolCall(lower) -> stringResource(Res.string.files_searching)
        preparing != null -> stringResource(Res.string.tool_preparing, toolDisplayName(preparing))
        parseToolName(name).friendlyName != null -> toolDisplayName(name)
        else -> stringResource(Res.string.side_chat_running_tool, name)
    }
}

/** The live work in the saved message's shape, so one set of rules words both headers. */
internal fun liveGroup(calls: List<ActiveToolCall>, hasThinking: Boolean): ContentGroup.Activity {
    val parts = buildList {
        if (hasThinking) add(MessageContentPart(type = ContentType.THINK))
        calls.forEach { add(MessageContentPart(type = ContentType.TOOL_CALL, toolCall = it.asSavedCall())) }
    }
    return ContentGroup.Activity(
        key = "live",
        entries = parts.mapIndexed { index, part -> IndexedContentPart(index, part) },
        labelText = "",
        labelFailed = false,
        labelPartial = false,
        toolCount = calls.size,
    )
}
