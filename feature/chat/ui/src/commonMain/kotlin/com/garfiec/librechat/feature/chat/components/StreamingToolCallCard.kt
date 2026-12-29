package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.exhibits.ArtifactToolResults
import com.garfiec.librechat.core.model.exhibits.ArtifactTools
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.util.outputToolCallIds
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.garfiec.librechat.feature.chat.viewmodel.displayed
import org.jetbrains.compose.resources.stringResource

// A dispatcher: each branch emits one card and returns. Wrapping it to satisfy the rule would
// add a layout node to every streaming tool call.
@Suppress("MultipleEmitters")
@Composable
fun StreamingToolCallCard(
    toolCall: ActiveToolCall,
    modifier: Modifier = Modifier,
    baseUrl: String = "",
    streamingAttachments: List<Attachment> = emptyList(),
    showImageDescriptions: Boolean = true,
    /** The server reported this call's sandbox is still cold-booting (`on_sandbox_starting`). */
    sandboxStarting: Boolean = false,
    /** This is the reply's most recent tool call, so a finished search may still be being read. */
    isLatestStep: Boolean = false,
    /**
     * The reply text's length so far, to tell when the model has moved past a finished search. Read
     * through [derivedStateOf], so the card recomposes when that answer flips, not on every flush.
     */
    replyLength: () -> Int = { 0 },
    /** Inside the live activity group, which draws its calls' files, Apps and artifacts itself. */
    hideAttachments: Boolean = false,
) {
    // A dispatcher (`call_tool`) call draws as the tool it ran once its arguments parse.
    val call = remember(toolCall) { toolCall.displayed() }
    // The run is holding this call for an MCP sign-in (delta.auth). Upstream shows the action only
    // while the step runs; the completion that follows the callback flips isComplete and hides it.
    val authUrl = call.authUrl
    if (authUrl != null && !call.isComplete) {
        McpSignInToolCallCard(
            serverName = call.authServerName,
            authUrl = authUrl,
            modifier = modifier,
            actionId = call.authActionId,
        )
        return
    }

    // The card the saved message draws, fed by the live trace, so the child's name, avatar and
    // brief show while it runs. Its child calls' files are adopted onto this call's id upstream of here.
    if (call.name.lowercase() == ToolConstants.SUBAGENT) {
        val subagentCall = remember(call) { call.asSavedCall() }
        val trace = LocalSubagentProgress.current[call.id]
        Column(modifier = modifier.fillMaxWidth()) {
            SubagentTraceCard(
                persistedParts = null,
                liveTrace = trace,
                modifier = Modifier.fillMaxWidth(),
                baseUrl = baseUrl,
                attachments = streamingAttachments,
                showImageDescriptions = showImageDescriptions,
                parentToolCallId = call.id,
                stateKey = call.id,
                toolCall = subagentCall,
                callComplete = call.isComplete,
                briefing = call.isPreparing,
            )
            ToolCallAttachments(
                attachments = streamingAttachments,
                toolCallId = call.id,
                baseUrl = baseUrl,
                modifier = Modifier.padding(top = 8.dp),
                live = true,
            )
            val appOwnerIds = remember(call.id, trace) {
                listOf(call.id) + outputToolCallIds(trace?.parts.orEmpty())
            }
            LocalChatContentRenderers.current.mcpAppRows?.invoke(streamingAttachments, appOwnerIds, Modifier.padding(top = 8.dp))
        }
        return
    }

    // Image-gen tool calls render as an ImageGenCard placeholder (matching web): a
    // faux-progress spinner while generating, swapping to the real image the moment
    // its attachment SSE event arrives (linked by toolCallId) — before the final reload.
    if (isImageGenToolCall(call.name.lowercase())) {
        val imageResult = remember(call, streamingAttachments, baseUrl) {
            parseStreamingImageGenResult(call, baseUrl, streamingAttachments)
        }
        if (imageResult.fallsBackToToolCard) {
            val status = failedImageCallStatus(call.output, call.closedStatus)
            GenericStreamingToolCard(call.copy(closedStatus = status), baseUrl, streamingAttachments, modifier)
        } else {
            ImageGenCard(
                result = imageResult,
                modifier = modifier,
                showDescription = showImageDescriptions,
            )
        }
        return
    }

    // An answered question renders as its Q&A record, so the exchange stays on screen for the
    // rest of the run instead of reappearing only when the message finalizes. The PAUSED one
    // never reaches here — `withoutUnansweredQuestions` drops it while the pause card owns it —
    // but a parallel sibling ask still awaiting its own pause does, and renders as the record
    // card with an empty answer: its question visible, no spinner lying about progress.
    if (isAskUserQuestionToolCall(call.name.lowercase())) {
        // A batched ask reads its questions from `questions[]` and its answers from the output's
        // `{"answers": {…}}` map; neither is visible to the single-question parse below.
        val batch = remember(call.input) { parseAskUserQuestionBatch(call.input) }
        val failed = call.inputValidationError
        if (batch.isNotEmpty()) {
            val answers = remember(call.output, failed) { askUserAnswersOrEmpty(call.output, failed) }
            AskUserQuestionBatchRecordCard(
                questions = batch,
                answers = answers,
                modifier = modifier,
                failed = failed,
            )
            return
        }
        val question = remember(call.input) { parseAskUserQuestion(call.input) }
        AskUserQuestionRecordCard(
            question = question,
            answer = call.output.orEmpty(),
            modifier = modifier,
            failed = failed,
        )
        return
    }

    // A memory write draws the card the reload draws as soon as its output or a memory attachment
    // arrives (web renders MemoryCall live and persisted alike), so a refused write is red at once
    // rather than a generic green check until the message finalizes. Before then, the generic
    // running card: empty output is not a failure.
    val memoryArtifacts = remember(call.name, call.output, call.id, streamingAttachments) {
        streamingMemoryArtifacts(call, streamingAttachments)
    }
    if (memoryArtifacts.isNotEmpty()) {
        val onManage = LocalOpenMemories.current
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            memoryArtifacts.forEachIndexed { index, artifact ->
                MemoryArtifactCard(
                    artifact = artifact,
                    onManage = onManage,
                    stateKey = memoryCardStateKey(call.id, index),
                    live = true,
                )
            }
        }
        return
    }

    // A model-invoked skill streams like any tool call; a manual pick's card only comes with the
    // final message (see PendingSkillCallRow), or with a resync after the run.
    if (isSkillToolCall(call.name)) {
        val skillName = remember(call.input) { parseSkillName(call.input) }
        val intent = remember(call.input) { parseToolIntent(call.input) }
        SkillCallCard(
            skillName = skillName,
            verdict = toolCallVerdict(call.closedStatus, call.isComplete),
            intent = intent,
            durationMs = call.durationMs,
            output = call.output,
            stateKey = call.id,
            modifier = modifier,
            live = true,
        )
        return
    }

    // The artifact row the reload draws: "Creating <title>" while it runs, its version once it answers.
    if (call.name in ArtifactTools.rows) {
        val outcome = remember(call.name, call.output) { ArtifactToolResults.outcome(call.name, call.output) }
        val title = remember(call.input) { parseArtifactTitle(call.input) }
        LibraryArtifactCallCard(
            toolName = call.name,
            outcome = outcome,
            title = title,
            modifier = modifier,
            verdict = artifactCallVerdict(outcome, call.output, call.closedStatus, settled = call.isComplete),
            opens = !hideAttachments,
        )
        return
    }

    // The card the reload draws. While the call runs its args are usually still unknown (this client
    // does not follow argument deltas), so it reads "Reading file" until the completion names it.
    val fileToolKind = FileToolKind.of(call.name)
    if (fileToolKind != null) {
        val intent = remember(call.input) { parseToolIntent(call.input) }
        val view = remember(fileToolKind, call.input, call.output, intent, call.suggestedChange) {
            fileToolView(fileToolKind, call.input, call.output, intent, call.suggestedChange)
        }
        Column(modifier = modifier.fillMaxWidth()) {
            FileToolCallCard(
                view = view,
                verdict = toolCallVerdict(call.closedStatus, call.isComplete),
                outputFailed = isToolErrorOutput(call.output),
                durationMs = call.durationMs,
                stateKey = call.id,
                live = true,
            )
            if (!hideAttachments) {
                ToolCallAttachments(
                    attachments = streamingAttachments,
                    toolCallId = call.id,
                    baseUrl = baseUrl,
                    modifier = Modifier.padding(top = 8.dp),
                    live = true,
                )
            }
        }
        return
    }

    // Status only while the step runs — the wire carries no args at step start and no progressive
    // output — then the code and output the completion reports, in the card the reload renders.
    if (isCodeExecutionToolCall(call.name.lowercase())) {
        val result = remember(call.name, call.input, call.output, call.executor) {
            parseCodeExecution(call.name, call.input, call.output)
                ?.withAttachedCommand(call.executor, call.output)
        }
        val verdict = toolCallVerdict(call.closedStatus, call.isComplete)
        Column(modifier = modifier.fillMaxWidth()) {
            CodeExecutionCard(
                result = result ?: EMPTY_CODE_RESULT,
                phase = codeExecutionPhase(verdict, sandboxStarting, result),
                durationMs = call.durationMs,
                stateKey = call.id,
                live = true,
                toolCallId = call.id,
            )
            if (!hideAttachments) {
                ToolCallAttachments(
                    attachments = streamingAttachments,
                    toolCallId = call.id,
                    baseUrl = baseUrl,
                    modifier = Modifier.padding(top = 8.dp),
                    live = true,
                )
            }
            if (!hideAttachments) {
                LocalChatContentRenderers.current.mcpAppRows?.invoke(streamingAttachments, listOf(call.id), Modifier.padding(top = 8.dp))
            }
        }
        return
    }

    val nameLower = call.name.lowercase()
    val verdict = toolCallVerdict(call.closedStatus, call.isComplete)
    // The reply's length when this call finished: text growing past it means the model has moved on.
    val replyLengthAtComplete =
        // Saveable: this is a LazyColumn item, and a plain remember re-captured on scroll-back would
        // put a settled search back to "Reading results".
        rememberSaveable(call.id, call.isComplete) { if (call.isComplete) replyLength() else -1 }
    val replyMovedOn by remember(replyLengthAtComplete, replyLength) {
        derivedStateOf { replyLengthAtComplete >= 0 && replyLength() > replyLengthAtComplete }
    }

    // Web search: the phase line while it runs ("Searching the web" → "Processing results" →
    // "Reading results"), then the same settled card the finalized message uses, with sources
    // arriving live as each `web_search` attachment re-emits.
    if (isWebSearchToolCall(nameLower)) {
        val searchData =
            remember(streamingAttachments, call.id) { webSearchData(streamingAttachments, call.id) }
        val sources =
            remember(streamingAttachments, call.id) { collectWebSearchSources(streamingAttachments, call.id) }
        val outcome = searchOutcome(verdict, call.output)
        val searchCard = claimsWebSearchCard(nameLower, hasSources = sources.isNotEmpty())
        if (searchCard && outcome == SearchOutcome.HIDDEN) return
        if (searchCard && outcome == SearchOutcome.SHOWN) {
            val phase = liveWebSearchPhase(
                isComplete = verdict != ToolCallVerdict.RUNNING,
                hasSources = sources.isNotEmpty(),
                isLatestStep = isLatestStep,
                replyMovedOn = replyMovedOn,
            )
            WebSearchCard(
                sources = sources,
                phase = phase,
                modifier = modifier,
                turn = webSearchTurn(searchData),
                intent = remember(call.input) { parseToolIntent(call.input) },
                query = remember(call.input) { parseSearchQuery(call.input) },
                answerBox = remember(searchData) { webSearchAnswerBox(searchData) },
                verticals = if (hideAttachments) {
                    SearchVerticals.Empty
                } else {
                    remember(searchData) { collectSearchVerticals(searchData) }
                },
                stateKey = call.id,
                inGroup = hideAttachments,
                live = true,
            )
            return
        }
    }

    // File search: "Searching your files" while it runs, then its sources card.
    if (isFileSearchToolCall(nameLower) && searchOutcome(verdict, call.output) != SearchOutcome.FAILED) {
        val citations = remember(streamingAttachments, call.id, call.output) {
            fileSearchResults(streamingAttachments, call.id, call.output)
        }
        // A settled search with nothing to list falls through to the generic card, so its output stays readable.
        if (citations.isNotEmpty() || verdict != ToolCallVerdict.COMPLETED) {
            val fileActions = rememberToolFileActions(baseUrl)
            FileSearchSourcesCard(
                citations = citations,
                modifier = modifier,
                stateKey = call.id,
                verdict = verdict,
                intent = remember(call.input) { parseToolIntent(call.input) },
                durationMs = call.durationMs,
                onOpen = { citation -> citation.asAttachment()?.let(fileActions::openToolFile) },
                live = true,
            )
            return
        }
    }

    GenericStreamingToolCard(
        toolCall = call,
        baseUrl = baseUrl,
        streamingAttachments = streamingAttachments,
        modifier = modifier,
        hideAttachments = hideAttachments,
    )
}

/** The plain streaming row, for a call no specialized one claims: its name, how it is going, its
 *  output on tap, and any files it has generated so far. */
@Composable
private fun GenericStreamingToolCard(
    toolCall: ActiveToolCall,
    baseUrl: String,
    streamingAttachments: List<Attachment>,
    modifier: Modifier = Modifier,
    hideAttachments: Boolean = false,
) {
    val remoteStep = remember(toolCall) {
        a2aStep(toolCall.name, toolCall.input, toolCall.output, toolCall.closedStatus)
    }
    val intent = remember(toolCall.input) { parseToolIntent(toolCall.input) }
    val args = remember(toolCall.input, intent, remoteStep) {
        remoteStep?.input ?: if (intent == null) toolCall.input else argsWithoutIntent(toolCall.input)
    }
    val ending = if (toolCall.isComplete) plainToolEnding(toolCall.output, toolCall.rejectedByReviewer) else null
    var isExpanded by rememberCarriedExpansion("toolcall", toolCall.id, live = true, initial = LocalActionsOpenByDefault.current)
    val canExpand = toolCall.isComplete && !toolCall.output.isNullOrBlank()

    Column(modifier = modifier.fillMaxWidth()) {
        ActivityRow(
            icon = Icons.Default.Build,
            iconDescription = stringResource(Res.string.cd_tool_call),
            label = remoteStep?.title()
                ?: intent
                ?: preparingToolLabel(toolCall)?.let { stringResource(Res.string.tool_preparing, toolDisplayName(it)) }
                ?: toolDisplayName(toolCall.name),
            verdict = if (ending != null) {
                ToolCallVerdict.CANCELLED
            } else {
                toolCallVerdict(toolCall.closedStatus, toolCall.isComplete)
            },
            detail = ending ?: remoteStep?.subtitle(),
            describesVerdict = ending == null,
            expanded = isExpanded,
            onToggle = if (canExpand) ({ isExpanded = !isExpanded }) else null,
        ) {
            ToolInputOutput(args = args, output = toolCall.output)
        }

        if (hideAttachments) return@Column
        // Files this tool call has generated so far (e.g. a code-interpreter PDF/PNG), routed by
        // toolCallId. Office-preview docs are rendered separately (streaming_office_previews).
        ToolCallAttachments(
            attachments = streamingAttachments,
            toolCallId = toolCall.id,
            baseUrl = baseUrl,
            modifier = Modifier.padding(top = 8.dp),
            live = true,
        )
        // An App can be opened mid-reply: its tool has settled once the attachment arrives.
        LocalChatContentRenderers.current.mcpAppRows?.invoke(streamingAttachments, listOf(toolCall.id), Modifier.padding(top = 8.dp))
    }
}

private val EMPTY_CODE_RESULT =
    CodeExecutionResult(language = null, code = null, output = null, error = null, exitCode = null)

/**
 * The tool name to put in "Preparing {tool}" while the model is still writing the call's
 * arguments (upstream `ToolPreparation`, #16619), or null when the card shows its ordinary title.
 * An MCP or action tool keeps its own name: upstream leaves those to the integration card's own
 * name parsing rather than prefixing a raw `tool_mcp_server` string.
 */
fun preparingToolLabel(toolCall: ActiveToolCall): String? {
    if (!toolCall.isPreparing) return null
    val name = toolCall.name
    // An artifact writer names its artifact while the arguments arrive, as integrations name themselves.
    if (name.isBlank() || MCP_TOOL_DELIMITER in name || ACTION_DELIMITER in name || ArtifactTools.isWriter(name)) return null
    return name
}
