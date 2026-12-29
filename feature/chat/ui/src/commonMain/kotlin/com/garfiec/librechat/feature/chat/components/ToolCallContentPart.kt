package com.garfiec.librechat.feature.chat.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.background.BackgroundTaskOutput
import com.garfiec.librechat.core.model.background.CHECK_BACKGROUND_TASK_TOOL
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.content.SkillLearningStamp
import com.garfiec.librechat.core.model.content.displayed
import com.garfiec.librechat.core.model.exhibits.ArtifactToolResults
import com.garfiec.librechat.core.model.exhibits.ArtifactTools
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.util.attachmentsOwnedByHints
import com.garfiec.librechat.feature.chat.util.omittedTranscriptCalls
import com.garfiec.librechat.feature.chat.util.outputToolCallIds
import org.jetbrains.compose.resources.stringResource

// ─── ToolCallDispatcher ─────────────────────────────────────────────

/**
 * Draws one tool call. Every card below reads the call's tool-call preview state
 * ([LocalToolPreview]) from here, so a disclosure that reveals its content can fetch it in full.
 */
@Composable
internal fun ToolCallDispatcher(
    part: MessageContentPart,
    baseUrl: String,
    attachments: List<Attachment>,
    showImageDescriptions: Boolean,
    modifier: Modifier = Modifier,
    // Scopes every expand state below this point. A tool call's own id when it has one — the card
    // then keeps its state across a reorder — falling back to the caller's per-part key.
    stateKey: String = "",
    allowSubagentCard: Boolean = true,
    // True while this call renders inside an activity group, which hoists its tool calls' files out.
    hideAttachments: Boolean = false,
    // False while the run that made this call goes on (a subagent at work), so it may still answer.
    settled: Boolean = true,
) {
    // A dispatcher (`call_tool`) call routes and draws as the tool it ran.
    val shown = remember(part) {
        val call = part.toolCall
        val displayed = call?.displayed()
        if (displayed == null || displayed == call) part else part.copy(toolCall = displayed)
    }
    CompositionLocalProvider(LocalToolPreview provides rememberToolPreviewScope(part.toolCall, part.agentId)) {
        ToolCallDispatcherContent(
            part = shown,
            baseUrl = baseUrl,
            attachments = attachments,
            showImageDescriptions = showImageDescriptions,
            modifier = modifier,
            stateKey = stateKey,
            allowSubagentCard = allowSubagentCard,
            hideAttachments = hideAttachments,
            settled = settled,
        )
    }
}

// A dispatcher: each branch emits one card and returns. Wrapping it to satisfy the rule would
// add a layout node to every tool call in every message.
@Suppress("MultipleEmitters")
@Composable
private fun ToolCallDispatcherContent(
    part: MessageContentPart,
    baseUrl: String,
    attachments: List<Attachment>,
    showImageDescriptions: Boolean,
    stateKey: String,
    allowSubagentCard: Boolean,
    hideAttachments: Boolean,
    settled: Boolean,
    modifier: Modifier = Modifier,
) {
    val toolCall = part.toolCall
    val cardKey = toolCall?.id?.takeIf { it.isNotEmpty() } ?: stateKey
    val namedTool = toolCall?.name ?: toolCall?.function?.name
    // Routing reads the tool's own name; the translated fallback is only ever displayed.
    val toolNameLower = namedTool.orEmpty().lowercase()
    val toolName = namedTool ?: stringResource(Res.string.tool_call_fallback)
    val output = toolCall?.output ?: toolCall?.function?.output

    // Subagent tool_call → collapsible trace card (v0.8.6). Live progress comes
    // from LocalSubagentProgress (keyed by the parent tool_call id); persisted
    // `subagentContent` (reload) takes precedence inside the card. Depth-1:
    // nested parts pass allowSubagentCard=false so this never recurses.
    //
    // The card's nested parts are drawn with hideAttachments, so the whole subtree's files — the
    // subagent's own and its nested calls' — hoist out to here instead. Both ends move together;
    // see [outputToolCallIds].
    if (allowSubagentCard && toolNameLower == ToolConstants.SUBAGENT) {
        val toolCallId = toolCall?.id
        val liveTrace = toolCallId?.let { LocalSubagentProgress.current[it] }
        val tracedParts = subagentTraceParts(toolCall?.subagentContent, liveTrace)
        Column(modifier = modifier) {
            SubagentTraceCard(
                persistedParts = toolCall?.subagentContent,
                liveTrace = liveTrace,
                modifier = Modifier.fillMaxWidth(),
                baseUrl = baseUrl,
                attachments = attachments,
                showImageDescriptions = showImageDescriptions,
                parentToolCallId = toolCallId,
                stateKey = cardKey,
                toolCall = toolCall,
            )
            if (!hideAttachments) {
                val owned = remember(attachments, toolCall, tracedParts) {
                    // With the transcript left out of a preview, the walk finds no child calls: the
                    // ones the files were saved under ride along in `subagentAttachmentCalls`.
                    val ownIds = listOfNotNull(toolCallId?.takeIf { it.isNotEmpty() }) + outputToolCallIds(tracedParts)
                    val hints = omittedTranscriptCalls(toolCall)
                    SubagentOwnedAttachments(attachmentsOwnedByHints(attachments, hints, ownIds), ownIds + hints.map { it.id })
                }
                val hoisted = remember(owned) { collectGroupAttachments(owned.attachments, owned.toolCallIds) }
                ToolAttachmentBuckets(
                    buckets = hoisted,
                    baseUrl = baseUrl,
                    modifier = Modifier.padding(top = 8.dp),
                )
                // Apps the subagent's child calls made sit beside its card, as web puts them.
                LocalChatContentRenderers.current.mcpAppRows?.invoke(owned.attachments, owned.toolCallIds, Modifier.padding(top = 8.dp))
            }
        }
        return
    }

    // A settled `ask_user_question` call is a Q&A exchange, not a tool run — render the record
    // rather than the call. Its arguments carry the question and options, its output the answer.
    if (isAskUserQuestionToolCall(toolNameLower)) {
        // A batch first: its args carry no top-level `question`, so the single-question parse
        // returns null for one and the card would render the answers map as the answer text.
        val batch = remember(toolCall) {
            parseAskUserQuestionBatch(toolCall?.args)
                .ifEmpty { parseAskUserQuestionBatch(toolCall?.function?.arguments) }
        }
        val failed = toolCall?.inputValidationError == true
        if (batch.isNotEmpty()) {
            val answers = remember(output, failed) { askUserAnswersOrEmpty(output, failed) }
            AskUserQuestionBatchRecordCard(
                questions = batch,
                answers = answers,
                modifier = modifier,
                failed = failed,
            )
            return
        }
        val question = remember(toolCall) {
            parseAskUserQuestion(toolCall?.args) ?: parseAskUserQuestion(toolCall?.function?.arguments)
        }
        AskUserQuestionRecordCard(
            question = question,
            answer = output.orEmpty(),
            modifier = modifier,
            failed = failed,
        )
        return
    }

    val intent = remember(toolCall) {
        parseToolIntent(toolCall?.args) ?: parseToolIntent(toolCall?.function?.arguments)
    }
    val displayName = intent ?: namedTool?.let { toolDisplayName(it) } ?: toolName
    // Once it is the row's label, leaving it in the expanded argument dump prints it twice.
    val displayArgs = remember(toolCall, intent) {
        val raw = toolCall?.argsText()
        if (intent == null) raw else argsWithoutIntent(raw)
    }

    val remoteStep = remember(toolCall) {
        a2aStep(namedTool, toolCall?.argsText(), output, toolCall?.effectiveRunStepStatus)
    }
    val isImageGen = isImageGenToolCall(toolNameLower)
    // Exact, case-sensitive name, as upstream routes these.
    val fileToolKind = FileToolKind.of(namedTool)

    // The card, then (for every non-image-gen tool) the files this tool call generated. Web passes
    // each tool call's attachments to every tool component; ToolCallAttachments skips the non-file
    // pseudo-types. Image-gen already consumes its attachment as the generated image.
    Column(modifier = modifier) {
        val cardModifier = Modifier.fillMaxWidth()
        when {
            remoteStep != null -> SavedToolCallCard(
                toolName = remoteStep.title(),
                args = remoteStep.input,
                output = output,
                toolCall = toolCall,
                modifier = cardModifier,
                stateKey = cardKey,
                subtitle = remoteStep.subtitle(),
            )
            // Exact name, as upstream routes it: `contains` would claim an MCP tool named
            // "find_skill". Ahead of the `contains` branches below for the same reason.
            isSkillToolCall(namedTool) -> {
                val skillName = remember(toolCall) {
                    parseSkillName(toolCall?.args) ?: parseSkillName(toolCall?.function?.arguments)
                }
                val openSkill = LocalOpenSkill.current
                val skillId = toolCall?.skillId?.takeIf { it.isNotBlank() }
                SkillCallCard(
                    skillName = skillName,
                    verdict = toolCallVerdict(toolCall?.effectiveRunStepStatus, isComplete = true),
                    intent = intent,
                    durationMs = toolCall?.runStepDurationMs,
                    output = output,
                    stateKey = cardKey,
                    modifier = cardModifier,
                    onOpenSkill = if (openSkill != null && skillId != null) ({ openSkill(skillId) }) else null,
                )
            }
            namedTool in ArtifactTools.rows -> {
                val outcome = remember(namedTool, output) { ArtifactToolResults.outcome(namedTool, output) }
                val title = remember(toolCall) {
                    parseArtifactTitle(toolCall?.args) ?: parseArtifactTitle(toolCall?.function?.arguments)
                }
                LibraryArtifactCallCard(
                    toolName = namedTool.orEmpty(),
                    outcome = outcome,
                    title = title,
                    modifier = cardModifier,
                    verdict = artifactCallVerdict(outcome, output, toolCall?.effectiveRunStepStatus, settled),
                    // A group draws the card that opens beside itself; a subagent's activity has none.
                    opens = !hideAttachments || !allowSubagentCard,
                )
            }
            toolNameLower.startsWith(ToolConstants.LC_TRANSFER_TO_PREFIX) -> {
                // Never the id: an agent not in the list reads as "Agent", as on web.
                val target = handoffTargetName(toolName, LocalAgentNames.current)
                    ?: stringResource(Res.string.chat_agent_fallback_label)
                AgentHandoffCard(
                    handoff = AgentHandoff(fromAgent = null, toAgent = target, reason = null),
                    modifier = cardModifier,
                )
            }
            fileToolKind != null -> {
                val view = remember(toolCall, fileToolKind, intent) {
                    fileToolView(
                        kind = fileToolKind,
                        args = toolCall?.argsText(),
                        output = output,
                        intent = intent,
                        suggested = toolCall?.skillLearning?.verdict == SkillLearningStamp.VERDICT_SUGGESTED,
                    )
                }
                FileToolCallCard(
                    view = view,
                    verdict = toolCallVerdict(toolCall?.effectiveRunStepStatus, isComplete = true),
                    outputFailed = isToolErrorOutput(output),
                    durationMs = toolCall?.runStepDurationMs,
                    stateKey = cardKey,
                    modifier = cardModifier,
                )
            }
            isWebSearchToolCall(toolNameLower) -> {
                // The real sources arrive as `web_search` attachments (organic + topStories),
                // not in the tool-call output — prefer them, falling back to output parsing.
                val searchData = remember(attachments, toolCall?.id) { webSearchData(attachments, toolCall?.id) }
                val results = remember(attachments, toolCall?.id, output) {
                    collectWebSearchSources(attachments, toolCall?.id)
                        .ifEmpty { parseWebSearchResults(output) }
                }
                val closedStatus = toolCall?.effectiveRunStepStatus
                val outcome = searchOutcome(
                    toolCallVerdict(closedStatus, isComplete = true),
                    output,
                    finished = closedStatus != null || !output.isNullOrBlank() || results.isNotEmpty(),
                )
                val searchCard = claimsWebSearchCard(toolNameLower, hasSources = results.isNotEmpty())
                when {
                    !searchCard || outcome == SearchOutcome.FAILED ->
                        SavedToolCallCard(displayName, displayArgs, output, toolCall, cardModifier, cardKey)
                    outcome == SearchOutcome.HIDDEN -> Unit
                    else -> {
                        val query = remember(toolCall) {
                            parseSearchQuery(toolCall?.args) ?: parseSearchQuery(toolCall?.function?.arguments)
                        }
                        WebSearchCard(
                            sources = results,
                            phase = WebSearchPhase.COMPLETE,
                            modifier = cardModifier,
                            turn = webSearchTurn(searchData),
                            intent = intent,
                            query = query,
                            answerBox = remember(searchData) { webSearchAnswerBox(searchData) },
                            // Inside a group the image, shopping and place results sit below the group.
                            verticals = if (hideAttachments) {
                                SearchVerticals.Empty
                            } else {
                                remember(searchData) { collectSearchVerticals(searchData) }
                            },
                            stateKey = cardKey,
                            inGroup = hideAttachments,
                        )
                    }
                }
            }
            isFileSearchToolCall(toolNameLower) -> {
                // Same split as web search: the citations live in the `file_search` attachment,
                // while the tool output is only a flat digest of them.
                val citations = remember(attachments, toolCall?.id, output) {
                    fileSearchResults(attachments, toolCall?.id, output)
                }
                val verdict = toolCallVerdict(toolCall?.effectiveRunStepStatus, isComplete = true)
                // A settled search with nothing to list keeps the generic card, so its output stays readable.
                val nothingToList = citations.isEmpty() && verdict == ToolCallVerdict.COMPLETED
                if (nothingToList || searchOutcome(verdict, output) == SearchOutcome.FAILED) {
                    SavedToolCallCard(displayName, displayArgs, output, toolCall, cardModifier, cardKey)
                } else {
                    val fileActions = rememberToolFileActions(baseUrl)
                    FileSearchSourcesCard(
                        citations = citations,
                        modifier = cardModifier,
                        stateKey = cardKey,
                        verdict = verdict,
                        intent = intent,
                        durationMs = toolCall?.runStepDurationMs,
                        onOpen = { citation -> citation.asAttachment()?.let(fileActions::openToolFile) },
                    )
                }
            }
            isCodeExecutionToolCall(toolNameLower) -> {
                val result = remember(toolCall) { parseCodeExecution(toolCall) }
                if (result != null) {
                    CodeExecutionCard(
                        result = result,
                        // A saved part is settled: there is no running phase to restore.
                        phase = codeExecutionPhase(
                            toolCallVerdict(toolCall?.effectiveRunStepStatus, isComplete = true),
                            sandboxStarting = false,
                            result = result,
                        ),
                        // A backgrounded call's step closed at dispatch, so its duration is not the task's.
                        durationMs = toolCall?.runStepDurationMs?.takeIf { toolCall.backgrounded != true },
                        stateKey = cardKey,
                        modifier = cardModifier,
                        toolCallId = toolCall?.id,
                    )
                } else {
                    SavedToolCallCard(displayName, displayArgs, output, toolCall, cardModifier, cardKey)
                }
            }
            isMemoryToolCall(namedTool) -> {
                // The `memory` attachment carries the key and the remembered value; the tool's own
                // output is only a sentence about them, which is all a server without the payload
                // gives us. A refusal in that sentence, or an error artifact, draws an error card.
                val artifacts = remember(namedTool, attachments, toolCall?.id, output) {
                    memoryToolArtifacts(namedTool, output, attachments, toolCall?.id)
                }
                if (artifacts.isNotEmpty()) {
                    // Spaced as the live cards are, so nothing moves when the reply is saved.
                    val onManage = LocalOpenMemories.current
                    Column(modifier = cardModifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        artifacts.forEachIndexed { index, artifact ->
                            MemoryArtifactCard(
                                artifact = artifact,
                                onManage = onManage,
                                stateKey = memoryCardStateKey(toolCall?.id, index),
                            )
                        }
                    }
                } else {
                    SavedToolCallCard(displayName, displayArgs, output, toolCall, cardModifier, cardKey)
                }
            }
            toolNameLower.contains("mcp") -> {
                val resources = remember(output) { parseMcpResources(output) }
                if (resources.isNotEmpty()) {
                    McpResourceCarousel(resources = resources, modifier = cardModifier)
                } else {
                    SavedToolCallCard(displayName, displayArgs, output, toolCall, cardModifier, cardKey)
                }
            }
            isImageGen -> {
                val imageResult = remember(toolCall, baseUrl, attachments) {
                    parseImageGenResult(toolCall, baseUrl, attachments)
                }
                if (imageResult.fallsBackToToolCard) {
                    val status = failedImageCallStatus(output, toolCall?.effectiveRunStepStatus)
                    GenericToolCallCard(displayName, displayArgs, output, cardModifier, cardKey, status)
                } else {
                    ImageGenCard(
                        result = imageResult,
                        showDescription = showImageDescriptions,
                        hideImages = hideAttachments,
                        modifier = cardModifier,
                    )
                }
            }
            toolNameLower == CHECK_BACKGROUND_TASK_TOOL -> {
                val display = remember(output) { BackgroundTaskOutput.parse(output) }
                if (display != null) {
                    BackgroundTaskCallCard(
                        display = display,
                        output = output.orEmpty(),
                        intent = intent,
                        closedStatus = toolCall?.effectiveRunStepStatus,
                        modifier = cardModifier,
                        stateKey = cardKey,
                    )
                } else {
                    SavedToolCallCard(displayName, displayArgs, output, toolCall, cardModifier, cardKey)
                }
            }
            else -> {
                SavedToolCallCard(displayName, displayArgs, output, toolCall, cardModifier, cardKey)
            }
        }

        if (!isImageGen && !hideAttachments) {
            ToolCallAttachments(
                attachments = attachments,
                toolCallId = toolCall?.id,
                baseUrl = baseUrl,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        // MCP Apps sit after the card; inside a group they hoist with its files (MessageContentAndActions).
        if (!hideAttachments) {
            LocalChatContentRenderers.current.mcpAppRows?.invoke(attachments, listOfNotNull(toolCall?.id), Modifier.padding(top = 8.dp))
        }
    }
}

// ─── GenericToolCallCard ────────────────────────────────────────────

/** [GenericToolCallCard] with the saved call's verdict: its step status, or Rejected by the reviewer. */
@Composable
private fun SavedToolCallCard(
    toolName: String,
    args: String?,
    output: String?,
    toolCall: AgentToolCall?,
    modifier: Modifier = Modifier,
    stateKey: String = "",
    subtitle: String? = null,
) = GenericToolCallCard(
    toolName = toolName,
    args = args,
    output = output,
    modifier = modifier,
    stateKey = stateKey,
    closedStatus = toolCall?.effectiveRunStepStatus,
    rejected = toolCall?.rejectedByReviewer == true,
    subtitle = subtitle,
)

@Composable
internal fun GenericToolCallCard(
    toolName: String,
    args: String?,
    output: String?,
    modifier: Modifier = Modifier,
    stateKey: String = "",
    /**
     * The run's own terminal verdict, stamped onto the persisted part by `on_run_step_closed`
     * (v0.8.8-rc2). Only the two failure states are drawn: a reloaded tool call has never carried
     * a success badge, and inventing one here would relabel every call in every old conversation.
     */
    closedStatus: RunStepStatus? = null,
    /** The reviewer rejected the call: it reads "Rejected" rather than stopped. */
    rejected: Boolean = false,
    /** A second line under the name. */
    subtitle: String? = null,
) {
    var isExpanded by rememberCarriedExpansion("toolcall", stateKey, live = false, initial = LocalActionsOpenByDefault.current)
    val ending = plainToolEnding(output, rejected)
    val hasBody = !args.isNullOrBlank() || !output.isNullOrBlank()

    ActivityRow(
        icon = Icons.Default.Build,
        label = toolName,
        modifier = modifier,
        verdict = if (ending != null) ToolCallVerdict.CANCELLED else toolCallVerdict(closedStatus, isComplete = true),
        iconDescription = stringResource(Res.string.cd_tool_call),
        detail = ending ?: subtitle,
        describesVerdict = ending == null,
        expanded = isExpanded,
        onToggle = if (hasBody) ({ isExpanded = !isExpanded }) else null,
    ) {
        ToolContentDisclosure(open = isExpanded)
        ToolInputOutput(args = args, output = output)
    }
}

@Composable
internal fun ToolInputOutput(args: String?, output: String?) {
    if (!args.isNullOrBlank()) {
        ToolBodyCaption(stringResource(Res.string.label_input))
        CodeBlock(code = args, language = "json", wrap = true)
    }
    if (!output.isNullOrBlank()) {
        if (!args.isNullOrBlank()) Spacer(modifier = Modifier.height(8.dp))
        ToolBodyCaption(stringResource(Res.string.label_output))
        // The server's own sentence, without the model-facing error wrapper.
        CodeBlock(code = if (isInterruptedToolOutput(output)) INTERRUPTED_TOOL_RESULT else output, language = null, wrap = true)
    }
}

@Composable
private fun ToolBodyCaption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 4.dp),
    )
}

/**
 * How a call ended when nothing is broken: the user's own interrupt cancelled it, or the reviewer
 * turned it down so it never ran. Neither reads as a failure. Null for any other ending.
 */
@Composable
internal fun plainToolEnding(output: String?, rejected: Boolean): String? = when {
    isInterruptedToolOutput(output) -> stringResource(Res.string.tool_interrupted_by_you)
    rejected -> stringResource(Res.string.tool_rejected_by_reviewer)
    else -> null
}

/** What a subagent card owns: its files and Apps, and the tool calls (its own and its children's) they came from. */
private class SubagentOwnedAttachments(val attachments: List<Attachment>, val toolCallIds: List<String>)
