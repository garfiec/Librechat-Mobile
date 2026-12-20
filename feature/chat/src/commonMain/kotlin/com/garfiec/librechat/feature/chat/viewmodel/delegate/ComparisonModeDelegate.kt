package com.garfiec.librechat.feature.chat.viewmodel.delegate

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.core.model.request.AddedConversation
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.util.isEphemeralAgentId
import com.garfiec.librechat.feature.chat.util.mergeFinalMessagesInMemory
import com.garfiec.librechat.feature.chat.util.parseEphemeralAgentId
import com.garfiec.librechat.feature.chat.util.primaryAgentId
import com.garfiec.librechat.feature.chat.util.secondaryAgentId
import com.garfiec.librechat.feature.chat.util.stripAgentIdSuffix
import com.garfiec.librechat.feature.chat.util.toSeed
import com.garfiec.librechat.feature.chat.util.treeParentKeyOf
import com.garfiec.librechat.feature.chat.viewmodel.ActiveToolCall
import com.garfiec.librechat.feature.chat.viewmodel.ChatNotice
import com.garfiec.librechat.feature.chat.viewmodel.ChatScreenState
import com.garfiec.librechat.feature.chat.viewmodel.ComparisonHandle
import com.garfiec.librechat.feature.chat.viewmodel.ComparisonState
import com.garfiec.librechat.feature.chat.viewmodel.laneBSpec
import com.garfiec.librechat.feature.chat.viewmodel.resolveEndpointDispatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Owns model-comparison mode end to end: selecting the secondary model, building its
 * [AddedConversation] request, and routing the dual SSE streams into the primary/secondary
 * panes of [ComparisonState]. Keeps the comparison's 3-way streaming fan-out out of
 * `ChatViewModel.handleStreamEvent` — callers funnel streaming events through [routeEvent],
 * which returns `true` once it has consumed an event for comparison mode.
 *
 * The two [StringBuilder] buffers accumulate each pane's text independently because the
 * server interleaves both agents' deltas on one stream (distinguished via [isSecondaryEvent]).
 */
class ComparisonModeDelegate(
    private val handle: ComparisonHandle,
    private val messageRepository: MessageRepository,
    /**
     * Reloads the conversation from the server after branching (VM-owned Room observer), then runs
     * the callback once the settled read is on screen. Does nothing in a temporary chat.
     */
    private val reloadConversation: (conversationId: String, onSettled: (() -> Unit)?) -> Unit,
    /**
     * The server's spec config as last fetched, read directly: a reopen can land before the
     * selection's copy is filled in.
     */
    private val currentModelSpecs: () -> ModelSpecs?,
) {

    private val primaryBuffer = StringBuilder()
    private val secondaryBuffer = StringBuilder()

    /**
     * The primary pane's answer deltas only. [primaryBuffer] also carries the reasoning (the pane
     * renders both), which auto-read must not speak.
     */
    private val primaryAnswerBuffer = StringBuilder()

    /** The primary pane's streamed answer, without its reasoning — the auto-read source on Final. */
    fun primaryAnswerText(): String = primaryAnswerBuffer.toString()

    /** Text appended since the last [flushText]. */
    private var textDirty = false

    /**
     * Publishes both panes' text. Driven by the stream's 50 ms text flush ([StreamTextBuffer]), so a
     * comparison updates its panes at the rate a single reply does rather than on every chunk.
     */
    fun flushText() {
        if (!textDirty) return
        textDirty = false
        handle.update {
            comparisonState = comparisonState.copy(
                primaryStreamingContent = primaryBuffer.toString(),
                secondaryStreamingContent = secondaryBuffer.toString(),
            )
            content = content.copy(streamingContent = primaryBuffer.toString())
        }
    }

    // ── Selection ────────────────────────────────────────────────────

    /**
     * Turning Compare on starts a setup: the user picks the second model before anything is
     * enabled (a sheet on phones, the empty second pane on wide screens). Nothing is sent and the
     * screen does not leave LANDING until [startComparison].
     */
    fun beginComparisonSetup() {
        if (handle.state.comparisonState.isEnabled) return
        handle.update { comparisonState = ComparisonState(isSettingUp = true) }
    }

    /** Ends a setup without enabling comparison. */
    fun cancelComparisonSetup() {
        if (!handle.state.comparisonState.isSettingUp) return
        handle.update { comparisonState = ComparisonState() }
    }

    /**
     * Enables comparison against [endpoint]/[model] ([spec] when it is a spec), ending any setup.
     * Refused while a reply streams: [routeEvent] reads [ComparisonState.isEnabled] per event, so
     * the rest of a single-model reply would land in the comparison buffers and its streamed text
     * would vanish.
     */
    fun startComparison(endpoint: String, model: String, spec: String? = null) {
        if (handle.state.isStreaming) return
        handle.update {
            comparisonState = ComparisonState(
                isEnabled = true,
                secondaryEndpoint = endpoint,
                secondaryModel = model,
                secondarySpec = spec,
            )
            // When enabling on LANDING, switch to ACTIVE so comparison tabs render
            content = content.copy(
                screenState = if (content.screenState == ChatScreenState.LANDING) {
                    ChatScreenState.ACTIVE
                } else {
                    content.screenState
                },
            )
        }
    }

    /**
     * Turns comparison mode off. Refused while a reply streams, for [startComparison]'s reason in
     * reverse: the rest of both agents' deltas would fall through [routeEvent] into the single
     * stream and finalize as one interleaved reply.
     *
     * A new chat with nothing sent goes back to LANDING, undoing [startComparison]'s switch: ACTIVE
     * with no messages is a blank list. An opened conversation stays ACTIVE even when empty (its
     * load failed, or it has no messages): LANDING would greet it as a new chat and hide the retry.
     */
    fun stopComparison() {
        if (handle.state.isStreaming) return
        primaryBuffer.clear()
        primaryAnswerBuffer.clear()
        secondaryBuffer.clear()
        textDirty = false
        handle.update {
            comparisonState = ComparisonState()
            if (conversation.conversationId == null &&
                content.screenState == ChatScreenState.ACTIVE &&
                content.messages.isEmpty()
            ) {
                content = content.copy(screenState = ChatScreenState.LANDING)
            }
        }
    }

    /** Sets the secondary selection to a named spec, carrying its name with the comparison's sends. */
    fun setSecondarySpec(spec: ModelSpec) {
        val seed = spec.toSeed() ?: return
        val comparison = handle.state.comparisonState
        if (!comparison.isEnabled) return
        handle.update {
            comparisonState = comparison.copy(
                secondaryEndpoint = seed.endpoint,
                secondaryModel = seed.model,
                secondarySpec = seed.spec,
                reopenedSecondaryId = null,
            )
        }
    }

    /** Updates the secondary model selection for comparison mode. */
    fun setSecondaryModel(endpoint: String, model: String) {
        val comparison = handle.state.comparisonState
        if (!comparison.isEnabled) return
        handle.update {
            comparisonState = comparison.copy(
                secondaryEndpoint = endpoint,
                secondaryModel = model,
                secondarySpec = null,
                reopenedSecondaryId = null,
            )
        }
    }

    /**
     * Builds an [AddedConversation] for the secondary agent/model in comparison mode.
     * Returns null if comparison is not enabled or secondary selection is incomplete.
     *
     * Reads the per-endpoint user-provided-key state out of `ChatUiState.endpointKeyStates`
     * (populated by `EndpointKeyStatusDelegate`) instead of issuing a per-call
     * `getKeyExpiry` GET — keeps the chat-send hot path off the network.
     *
     * A spec lane carries its preset's sampling settings (see [AddedConversation]). Not its
     * prompt: the served config leaves a spec's `promptPrefix` out, and the server applies it to
     * the primary only.
     *
     * A model lane carries the primary's custom instructions, read from [primaryModelParams] (the
     * payload the primary's own request sends). A saved-agent lane gets none (it runs its own), and
     * a saved-agent primary gives none (the server ignores its payload). [primaryEndpoint] is the
     * turn's own primary, not the live selection: a queued turn drains with the config it was
     * composed with. See "Lane B's settings" in feature/chat/CLAUDE.md.
     *
     * It must send no `modelLabel`: the server would save that as the lane's sender in place of
     * the spec's label, and [rehydrateFromMessage] reads the spec back from it.
     */
    fun buildAddedConvo(
        parentMessageId: String? = null,
        primaryEndpoint: String? = null,
        primaryModelParams: JsonObject? = null,
    ): AddedConversation? {
        val state = handle.state
        val comparison = state.comparisonState
        if (!comparison.isEnabled) return null
        val endpoint = comparison.secondaryEndpoint ?: return null
        val model = comparison.secondaryModel ?: return null
        val isAgent = endpoint == EndpointConstants.AGENTS
        val dispatch = resolveEndpointDispatch(
            endpointName = endpoint,
            endpointConfigs = state.endpointConfigs,
            endpointKeyStates = state.endpointKeyStates,
        )
        val specs = currentModelSpecs()
        val spec = comparison.laneBSpec(specs, state.endpointConfigs)
        val preset = spec?.let { name -> specs?.list?.firstOrNull { it.name == name }?.preset }
        return AddedConversation(
            conversationId = state.conversationId,
            parentMessageId = parentMessageId,
            endpoint = endpoint,
            endpointType = dispatch.endpointType,
            modelDisplayLabel = dispatch.modelDisplayLabel,
            key = dispatch.key,
            agentId = if (isAgent) model else null,
            model = if (isAgent) null else model,
            spec = spec,
            promptPrefix = if (isAgent || primaryEndpoint == EndpointConstants.AGENTS) {
                null
            } else {
                primaryModelParams.customInstructions()
            },
            temperature = preset?.temperature,
            topPSnake = preset?.topPSnake,
            topPCamel = preset?.topPCamel,
            topK = preset?.topK,
            presencePenalty = preset?.presencePenalty,
            frequencyPenalty = preset?.frequencyPenalty,
            maxOutputTokens = preset?.maxOutputTokens,
            maxTokensSnake = preset?.maxTokensSnake,
            maxTokensCamel = preset?.maxTokensCamel,
        )
    }

    /**
     * The custom instructions a primary payload carries: `promptPrefix`, or `system` where the
     * provider's parameter set names it that (Bedrock). The added convo takes them as `promptPrefix`
     * whatever its provider: that is the one name `loadAddedAgent` reads.
     */
    private fun JsonObject?.customInstructions(): String? =
        sequenceOf("promptPrefix", "system")
            .mapNotNull { key -> (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content }
            .firstOrNull { it.isNotBlank() }

    /**
     * Rebuilds comparison mode from a persisted parallel response [message] on reopen.
     * v0.8.7 stores a comparison as one message whose parts carry per-agent ids (the added
     * agent suffixed `____N`); nothing else records that a conversation was a comparison, so
     * we derive the secondary endpoint/model back out of the added agent's id — a real
     * `agent_…____1` maps to the AGENTS endpoint with the stripped id as the model, an
     * ephemeral `endpoint__model___sender____1` decodes to its endpoint/model. This restores
     * the dual-pane view, re-enables Keep this answer, and lets a follow-up send keep
     * comparing via [buildAddedConvo]. No-op if the message has no added-agent part.
     *
     * The server saves no spec for the added lane, so an ephemeral lane's spec is read back from
     * the id ([laneBSpec]) on every use, never pinned here: a reopen can land before the spec
     * config or the endpoint configs it is read against, and either can change the answer.
     */
    fun rehydrateFromMessage(message: Message) {
        val secondaryId = secondaryAgentId(message) ?: return
        val (endpoint, model) = resolveSecondarySelection(secondaryId)
        handle.update {
            comparisonState = ComparisonState(
                isEnabled = true,
                secondaryEndpoint = endpoint,
                secondaryModel = model,
                reopenedSecondaryId = secondaryId.takeIf { isEphemeralAgentId(it) },
                primaryAgentId = primaryAgentId(message),
                secondaryAgentId = secondaryId,
                parallelMessageId = message.messageId,
            )
            content = content.copy(
                screenState = if (content.screenState == ChatScreenState.LANDING) {
                    ChatScreenState.ACTIVE
                } else {
                    content.screenState
                },
            )
        }
    }

    /** Decodes the secondary agent's id into the (endpoint, model) selection [buildAddedConvo] expects. */
    private fun resolveSecondarySelection(secondaryAgentId: String): Pair<String, String> {
        val stripped = stripAgentIdSuffix(secondaryAgentId)
        if (!isEphemeralAgentId(secondaryAgentId)) {
            // Real agent id (agent_…): AGENTS endpoint, the agent id is the "model".
            return EndpointConstants.AGENTS to stripped
        }
        val parsed = parseEphemeralAgentId(secondaryAgentId)
        return if (parsed != null) parsed.endpoint to parsed.model else EndpointConstants.AGENTS to stripped
    }

    // ── Streaming lifecycle ──────────────────────────────────────────

    /**
     * Resets both panes' buffers and streaming state at the start of a comparison send.
     * No-ops when comparison is disabled, so callers can invoke it unconditionally.
     */
    fun onSendStart() {
        if (!handle.state.comparisonState.isEnabled) return
        primaryBuffer.clear()
        primaryAnswerBuffer.clear()
        secondaryBuffer.clear()
        textDirty = false
        handle.update {
            comparisonState = comparisonState.copy(
                primaryIsStreaming = true,
                secondaryIsStreaming = true,
                primaryStreamingContent = "",
                secondaryStreamingContent = "",
                primaryActiveToolCalls = emptyList(),
                secondaryActiveToolCalls = emptyList(),
                primaryAgentId = null,
                secondaryAgentId = null,
                parallelMessageId = null,
                primaryFinalContent = null,
                secondaryFinalContent = null,
            )
        }
    }

    private fun routeToolCallClosed(event: StreamEvent.ToolCallClosed) {
        if (isSecondaryEvent(event.agentId)) {
            handle.update {
                val updated = comparisonState.secondaryActiveToolCalls.settled(event.toolCallId) { it.closedBy(event) }
                comparisonState = comparisonState.copy(secondaryActiveToolCalls = updated)
            }
        } else {
            handle.update {
                val updated = comparisonState.primaryActiveToolCalls.settled(event.toolCallId) { it.closedBy(event) }
                comparisonState = comparisonState.copy(primaryActiveToolCalls = updated)
            }
        }
    }

    /**
     * An MCP sign-in is per user, not per pane, so it goes to whichever pane holds the call, found
     * as the single stream finds it: a subagent child's prompt lands on the pane's `subagent` call
     * whose trace holds the child (else [envelopeParentId]).
     */
    private fun routeToolCallAuth(event: StreamEvent.ToolCallAuthRequired, envelopeParentId: String? = null) {
        val traces = handle.state.subagentProgress
        handle.update {
            comparisonState = comparisonState.copy(
                primaryActiveToolCalls = comparisonState.primaryActiveToolCalls.withAuthRequired(event, traces, envelopeParentId),
                secondaryActiveToolCalls = comparisonState.secondaryActiveToolCalls.withAuthRequired(event, traces, envelopeParentId),
            )
        }
    }

    /** A subagent child call ended, so whichever pane's parent card carried its sign-in drops it. */
    private fun clearSubagentAuthFor(childToolCallId: String) {
        val state = handle.state.comparisonState
        if ((state.primaryActiveToolCalls + state.secondaryActiveToolCalls).none { it.authToolCallId == childToolCallId }) {
            return
        }
        handle.update {
            comparisonState = comparisonState.copy(
                primaryActiveToolCalls = comparisonState.primaryActiveToolCalls.withoutSubagentAuthFor(childToolCallId),
                secondaryActiveToolCalls = comparisonState.secondaryActiveToolCalls.withoutSubagentAuthFor(childToolCallId),
            )
        }
    }

    /** The pane half of a subagent envelope: its sign-in, and the end of the child call that held one. */
    private fun routeSubagentAuth(event: StreamEvent.SubagentUpdate) {
        when (val inner = event.inner) {
            is StreamEvent.ToolCallAuthRequired -> routeToolCallAuth(inner, event.parentToolCallId)
            is StreamEvent.ToolCallComplete -> clearSubagentAuthFor(inner.toolCallId)
            is StreamEvent.ToolCallClosed -> clearSubagentAuthFor(inner.toolCallId)
            else -> Unit
        }
    }

    /**
     * Routes a streaming event into the comparison panes. Returns `true` if the event
     * was consumed for comparison mode (so the caller skips its normal handling), `false`
     * otherwise — including when comparison is disabled, leaving the standard path intact.
     *
     * A tool-call event with no branch here falls through to the standard path, which writes the
     * non-comparison `activeToolCalls` the panes never read. That is why the closure needs one:
     * without it an aborted comparison run leaves both panes' cards spinning.
     *
     * A `subagent_update` is the one event routed here and still passed on (`false`): the panes take
     * its MCP sign-in, and the standard path still records the subagent's trace.
     */
    fun routeEvent(event: StreamEvent): Boolean {
        if (!handle.state.comparisonState.isEnabled) return false
        return when (event) {
            // Thinking and content deltas both feed the same pane buffer in comparison mode.
            is StreamEvent.ContentDelta -> { routeTextDelta(event.agentId, event.chunk, isReasoning = false); true }
            is StreamEvent.ThinkingDelta -> { routeTextDelta(event.agentId, event.chunk, isReasoning = true); true }
            is StreamEvent.ToolCallStart -> { routeToolCallStart(event); true }
            is StreamEvent.ToolCallComplete -> {
                routeToolCallComplete(event)
                clearSandboxStarting(event.toolCallId)
                clearSubagentAuthFor(event.toolCallId)
                true
            }
            is StreamEvent.ToolCallClosed -> {
                routeToolCallClosed(event)
                clearSandboxStarting(event.toolCallId)
                clearSubagentAuthFor(event.toolCallId)
                true
            }
            is StreamEvent.ToolCallAuthRequired -> { routeToolCallAuth(event); true }
            is StreamEvent.SubagentUpdate -> { routeSubagentAuth(event); false }
            // No agent on these; the ids are unique across panes, so both lists take them.
            is StreamEvent.ToolCallArgs -> {
                handle.update {
                    comparisonState = comparisonState.copy(
                        primaryActiveToolCalls = comparisonState.primaryActiveToolCalls.withArgs(event),
                        secondaryActiveToolCalls = comparisonState.secondaryActiveToolCalls.withArgs(event),
                    )
                }
                true
            }
            is StreamEvent.ToolCallPreparation -> {
                handle.update {
                    comparisonState = comparisonState.copy(
                        primaryActiveToolCalls = comparisonState.primaryActiveToolCalls.preparedBy(event),
                        secondaryActiveToolCalls = comparisonState.secondaryActiveToolCalls.preparedBy(event),
                    )
                }
                true
            }
            else -> false
        }
    }

    /**
     * `on_sandbox_starting` is not routed here: it carries no agent, and the flag set it feeds is
     * keyed by tool_call id, which is unique across both panes. But the completion that ends the
     * boot is consumed here, so this is where the flag comes off.
     */
    private fun clearSandboxStarting(toolCallId: String) {
        if (toolCallId !in handle.state.sandboxStartingToolCallIds) return
        handle.update { content = content.withoutSandboxStarting(toolCallId) }
    }

    /** Buffers the text for [flushText]; the lane's streaming flag and agent id go out at once. */
    private fun routeTextDelta(agentId: String?, chunk: String, isReasoning: Boolean) {
        val lanes = handle.state.comparisonState
        if (isSecondaryEvent(agentId)) {
            secondaryBuffer.append(chunk)
            if (!lanes.secondaryIsStreaming || (lanes.secondaryAgentId == null && agentId != null)) {
                handle.update {
                    comparisonState = comparisonState.copy(
                        secondaryIsStreaming = true,
                        secondaryAgentId = comparisonState.secondaryAgentId ?: agentId,
                    )
                }
            }
        } else {
            primaryBuffer.append(chunk)
            if (!isReasoning) primaryAnswerBuffer.append(chunk)
            if (!lanes.primaryIsStreaming || (lanes.primaryAgentId == null && agentId != null)) {
                handle.update {
                    comparisonState = comparisonState.copy(
                        primaryIsStreaming = true,
                        primaryAgentId = comparisonState.primaryAgentId ?: agentId,
                    )
                }
            }
        }
        textDirty = true
    }

    private fun routeToolCallStart(event: StreamEvent.ToolCallStart) {
        val newToolCall = ActiveToolCall(
            id = event.toolCallId,
            name = event.toolName,
            input = event.input,
            preparationStarted = event.preparing,
        )
        if (isSecondaryEvent(event.agentId)) {
            handle.update {
                comparisonState = comparisonState.copy(
                    secondaryActiveToolCalls = comparisonState.secondaryActiveToolCalls.withStarted(newToolCall),
                )
            }
        } else {
            handle.update {
                comparisonState = comparisonState.copy(
                    primaryActiveToolCalls = comparisonState.primaryActiveToolCalls.withStarted(newToolCall),
                )
            }
        }
    }

    private fun routeToolCallComplete(event: StreamEvent.ToolCallComplete) {
        if (isSecondaryEvent(event.agentId)) {
            handle.update {
                val updated = comparisonState.secondaryActiveToolCalls.settled(event.toolCallId) { it.completedBy(event) }
                comparisonState = comparisonState.copy(secondaryActiveToolCalls = updated)
            }
        } else {
            handle.update {
                val updated = comparisonState.primaryActiveToolCalls.settled(event.toolCallId) { it.completedBy(event) }
                comparisonState = comparisonState.copy(primaryActiveToolCalls = updated)
            }
        }
    }

    /**
     * Clears both panes' streaming flags and active tool calls. No-ops when comparison
     * is disabled. Pass [clearContent] = true to also wipe the in-progress pane text
     * (stream stop / abort); the default preserves it so an errored stream's partial
     * panes stay readable.
     */
    fun endStreaming(clearContent: Boolean = false) {
        if (!handle.state.comparisonState.isEnabled) return
        if (clearContent) textDirty = false else flushText()
        handle.update {
            comparisonState = comparisonState.copy(
                primaryIsStreaming = false,
                secondaryIsStreaming = false,
                primaryActiveToolCalls = emptyList(),
                secondaryActiveToolCalls = emptyList(),
                primaryStreamingContent = if (clearContent) "" else comparisonState.primaryStreamingContent,
                secondaryStreamingContent = if (clearContent) "" else comparisonState.secondaryStreamingContent,
            )
        }
    }

    /**
     * Finalizes both panes on a successful Final: freezes each buffer as the pane's final
     * content and records the parallel response message id for branch-from-comparison.
     *
     * Only text and thinking deltas name a lane's agent while streaming, so a lane stopped during
     * its first tool call has none yet; the final [message]'s parts name it (as web reads the lane
     * from each part), which is what lets that pane offer Keep. The parts win over an id learned
     * while streaming, since they are what the server branches on. A lane with no parts keeps the
     * streamed id or none: the server refuses to branch to a lane with no parts either way.
     */
    fun onFinal(message: Message?) {
        textDirty = false
        handle.update {
            comparisonState = comparisonState.copy(
                primaryAgentId = message?.let(::primaryAgentId) ?: comparisonState.primaryAgentId,
                secondaryAgentId = message?.let(::secondaryAgentId) ?: comparisonState.secondaryAgentId,
                primaryIsStreaming = false,
                secondaryIsStreaming = false,
                primaryStreamingContent = "",
                secondaryStreamingContent = "",
                primaryActiveToolCalls = emptyList(),
                secondaryActiveToolCalls = emptyList(),
                parallelMessageId = message?.messageId,
                primaryFinalContent = primaryBuffer.toString(),
                secondaryFinalContent = secondaryBuffer.toString(),
            )
        }
    }

    /**
     * Branches the conversation onto the chosen agent's response, disables comparison,
     * and reloads so the branched message surfaces. Triggers deferred navigation for new
     * chats that skipped it during comparison.
     */
    fun branchFromComparison(agentId: String) {
        branch(agentId) { armDeferredNavigation() }
    }

    /**
     * "Keep and continue" on a comparison reply that was cut short: keeps [agentId]'s answer
     * ([branchFromComparison]), then [continueReply]s it once the branched reply is the one shown.
     *
     * A comparison can't be continued as one: on v0.8.8 a Continue carrying both lanes makes the
     * server rewrite both from scratch, and one without the second lane saves the primary's
     * answer alone. A single-model Continue extends the reply, so the lane is kept first.
     *
     * A new chat's move to its own screen is held back until then: the move replaces this
     * ViewModel, which would drop the pending Continue. The Continue's `created` event moves it
     * instead, handing the live stream over as a new chat's first send does. When the reload never
     * settles or the reply never shows, the user is told and the chat moves as a plain branch
     * would; when the Continue never starts, it just moves.
     */
    fun keepAndContinue(agentId: String, continueReply: () -> Unit) {
        branch(agentId, afterReload = true) { branchedId ->
            handle.scope.launch {
                val shown = withTimeoutOrNull(KEEP_SETTLE_TIMEOUT_MS) {
                    handle.stateFlow.first { state ->
                        !state.isStreaming && state.displayMessages.lastOrNull()?.message?.messageId == branchedId
                    }
                }
                if (shown == null) {
                    handle.setError(ChatNotice.CONTINUE_RESPONSE_FAILED.marker())
                    armDeferredNavigation()
                    return@launch
                }
                continueReply()
                val started = withTimeoutOrNull(KEEP_SETTLE_TIMEOUT_MS) { handle.stateFlow.first { it.isStreaming } }
                if (started == null) armDeferredNavigation()
            }
        }
    }

    /**
     * Keeps [agentId]'s lane as the conversation's reply, then [onBranched] with the kept message's
     * id: at once, or with [afterReload] once the reload has settled.
     *
     * The server's saved message goes into the tree in the update that ends the comparison, as web
     * appends it without refetching (`useBranchMessageMutation`).
     *
     * [afterReload] holds a Continue until the reload settles: a reload that lands mid-stream writes
     * Room and the observer rebuilds the path without the streaming anchor. [KEEP_RELOAD_TIMEOUT_MS]
     * is only a backstop.
     */
    private fun branch(agentId: String, afterReload: Boolean = false, onBranched: (String) -> Unit) {
        val messageId = handle.state.comparisonState.parallelMessageId ?: return
        val conversationId = handle.state.conversationId ?: return
        handle.scope.launch {
            val result = messageRepository.branchMessage(
                conversationId = conversationId,
                messageId = messageId,
                agentId = agentId,
            )
            if (result !is Result.Success) {
                Logger.e((result as? Result.Error)?.exception) { "Failed to branch comparison message" }
                handle.setError(ChatNotice.CONTINUE_RESPONSE_FAILED.marker())
                return@launch
            }
            val kept = result.data
            // Into Room before the reload: a reload whose fetch fails settles on the cached rows, and
            // without the kept reply there the path falls back to the comparison reply, which the
            // load's rehydrate then turns back into a comparison.
            if (!handle.state.isTemporaryChat) messageRepository.cacheMessages(listOf(kept), originAccount = null)
            // Changing activeBranches re-emits the live Room observer with the pre-branch rows; the
            // reload below cancels that observer in this same dispatch, so nothing may suspend between.
            handle.update {
                val messages = mergeFinalMessagesInMemory(content.messages, listOf(kept))
                // Newest sibling wins without an override, and the kept reply is the newest. Keyed as
                // the path builder keys it, so a reply under a blank or missing parent is found too.
                val parentKey = treeParentKeyOf(messages, kept.messageId)
                val branches = parentKey?.let { content.activeBranches - it } ?: content.activeBranches
                content = content.copy(
                    messages = messages,
                    activeBranches = branches,
                    displayMessages = buildActiveMessagePath(messages, branches),
                )
                comparisonState = ComparisonState()
            }
            if (!afterReload || handle.state.isTemporaryChat) {
                reloadConversation(conversationId, null)
                onBranched(kept.messageId)
                return@launch
            }
            val reloaded = CompletableDeferred<Unit>()
            reloadConversation(conversationId) { reloaded.complete(Unit) }
            if (withTimeoutOrNull(KEEP_RELOAD_TIMEOUT_MS) { reloaded.await() } == null) {
                // Still out: a Continue now could land under it.
                handle.setError(ChatNotice.CONTINUE_RESPONSE_FAILED.marker())
                armDeferredNavigation()
                return@launch
            }
            onBranched(kept.messageId)
        }
    }

    /** Moves a new chat that stayed on its landing while comparing to its own screen. */
    private fun armDeferredNavigation() {
        val cid = handle.state.conversationId
        if (cid != null && handle.state.pendingNavigationConversationId == null) {
            handle.update { conversation = conversation.copy(pendingNavigationConversationId = cid) }
        }
    }

    /**
     * Determines whether a stream event belongs to the secondary (added) agent.
     *
     * The server gives both agents the same `groupId` (they share a parallel
     * execution group), so groupId alone cannot distinguish them. Instead, the
     * server suffixes added-agent IDs with `"____N"` (e.g. `openAI__gpt-5.2____1`).
     * The primary never has this suffix.
     */
    fun isSecondaryEvent(agentId: String?): Boolean {
        if (agentId == null) return false
        val comparison = handle.state.comparisonState
        // If we've already resolved the secondary agentId from earlier SSE events, use that
        if (comparison.secondaryAgentId != null) {
            return agentId == comparison.secondaryAgentId
        }
        // The "____N" suffix identifies the addedConvo (added/secondary) agent.
        return agentId.contains("____")
    }

    private companion object {
        /** How long Keep and continue waits for the kept reply to show, and for the Continue to start. */
        const val KEEP_SETTLE_TIMEOUT_MS = 10_000L

        /**
         * How long Keep and continue waits for the branch's reload: past a `GET /messages` that
         * retries twice on a 30s request timeout with exponential backoff (about 96s).
         */
        const val KEEP_RELOAD_TIMEOUT_MS = 100_000L
    }
}
