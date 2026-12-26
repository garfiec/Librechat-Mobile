package com.garfiec.librechat.core.network.sse

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.logging.Diag
import com.garfiec.librechat.core.logging.LogOrigin
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.CreatedTurn
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.PendingAction
import com.garfiec.librechat.core.model.PendingSteer
import com.garfiec.librechat.core.model.RunStepStatus
import com.garfiec.librechat.core.model.StreamErrorCodes
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.SubagentPhase
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.content.SkillLearningStamp
import com.garfiec.librechat.core.model.mcp.actionOAuthId
import com.garfiec.librechat.core.model.mcp.mcpOAuthPromptOwnerId
import com.garfiec.librechat.core.model.mcp.mcpOAuthServerName
import com.garfiec.librechat.core.model.queuedturn.PromotedSteer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Maps raw SSE events into domain [StreamEvent]s.
 *
 * Supports both the LangGraph nested event format (used by agents endpoint)
 * and the legacy flat format. The backend sends events in this structure:
 *
 * **LangGraph events** have an `"event"` key:
 * ```json
 * {"event":"on_message_delta","data":{"id":"step_xxx","delta":{"content":[{"type":"text","text":"Hello"}]}}}
 * ```
 *
 * **Control events** have top-level flag keys:
 * ```json
 * {"final":true,"conversation":{...},"requestMessage":{...},"responseMessage":{...}}
 * {"created":{"message":{...}}}
 * {"sync":true,"resumeState":{...}}
 * ```
 *
 * NOTE: This class holds mutable state that is reset per-connection via [resetState].
 * It is NOT thread-safe. Only use from a single coroutine (as done in [SseClient.connect]).
 */
class SseEventMapper(private val json: Json) {

    // Track agent context from on_run_step for cross-event correlation.
    // on_message_delta events don't carry agentId/groupId; the server only
    // includes them on on_run_step events. We store the last values and
    // apply them to subsequent content events.
    private var activeAgentId: String? = null
    private var activeGroupId: Int? = null

    // Per-step agent attribution (step id -> agentId/groupId). Deltas carry only
    // their step `id` (data["id"]), never an agentId. In a Compare Models run two
    // agents stream in parallel and their run steps interleave, so a single
    // last-write-wins activeAgentId mis-stamps every delta with whichever agent's
    // run step arrived most recently. We record each run step's attribution here
    // and resolve deltas by their own step id (mirrors the web client's stepMap
    // in useStepHandler.ts), keeping activeAgentId only as a fallback for events
    // whose step was never announced (e.g. some handoff/subagent frames).
    private val stepAgentContext = mutableMapOf<String, Pair<String?, Int?>>()

    // Step id -> tool_call id, for `on_run_step_closed`. That frame names the STEP, while every
    // tool-call event on this side is keyed by the tool_call id, and the closure carries no
    // tool_call of its own — the announcing `on_run_step` is the only place the two ids appear
    // together.
    private val stepToolCallIds = mutableMapOf<String, String>()

    private val subagentArgs = SubagentArgsTracker(json)

    private val toolPreparation = ToolPreparationTracker()

    /** Resets tracked state. Call when starting a new SSE stream. */
    fun resetState() {
        activeAgentId = null
        activeGroupId = null
        stepAgentContext.clear()
        stepToolCallIds.clear()
        subagentArgs.clear()
        toolPreparation.clear()
    }

    /**
     * Safely extracts a string from a [JsonElement] that may be a [JsonPrimitive] (string)
     * or a [JsonObject]/[JsonArray]. Tool call args and outputs from agent SSE streams
     * (e.g. image generation) arrive as JSON objects, not string primitives.
     * Returns [JsonPrimitive.contentOrNull] for primitives, or [JsonElement.toString]
     * (the raw JSON text) for objects and arrays.
     */
    private fun JsonElement?.toStringValue(): String? = when (this) {
        null -> null
        is JsonPrimitive -> contentOrNull
        else -> toString()
    }

    /**
     * Maps a single SSE frame to at-most-one [StreamEvent]. Retained for callers
     * (and tests) that only ever produce one event per frame. The streaming
     * pipeline uses [mapFrame] instead, because the resume `sync` frame expands
     * into several events; this delegate keeps only the first and would drop a
     * sync frame's buffered events — never route the live stream through it.
     */
    fun map(event: SseEvent): StreamEvent? = mapFrame(event).firstOrNull()

    /**
     * Maps a single SSE frame to the (possibly multiple) [StreamEvent]s it carries.
     *
     * Almost every frame yields one event. The exception is the resume `sync`
     * frame, which is a composite: a state snapshot ([StreamEvent.Sync] built from
     * `resumeState.aggregatedContent`), then the live human-review pause if the run
     * reconnected into one (`resumeState.pendingAction`), then `pendingEvents` — raw
     * LangGraph events that occurred after the snapshot and are delivered here exactly
     * once (the live continuation does not replay them). The pending events are mapped
     * through the same [mapJsonObject] the live stream uses, so downstream they are
     * indistinguishable from live events. List order is significant: the snapshot
     * must be applied before the buffered deltas that build on it.
     */
    @Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
    fun mapFrame(event: SseEvent): List<StreamEvent> {
        if (event.data.isBlank() || event.data == "[DONE]") return emptyList()

        return try {
            val root = json.parseToJsonElement(event.data).jsonObject
            // Check SSE event type for attachment events sent as
            // `event: attachment\ndata: {...}` (the data object won't have
            // an "event" key — it's the raw attachment metadata).
            if (event.event == "attachment" || event.event == "librechat:attachment") {
                return listOfNotNull(mapAttachment(root))
            }
            // Resume sync frame: snapshot + buffered events. `pendingEvents` lives
            // at the frame top level (alongside `sync`/`resumeState`), not inside it.
            if (root["sync"]?.jsonPrimitive?.booleanOrNull == true) {
                val sync = mapSyncEvents(root)
                val pending = root["pendingEvents"]?.jsonArray.orEmpty()
                    .filterIsInstance<JsonObject>()
                    .mapNotNull(::mapJsonObject)
                return sync + pending
            }
            listOfNotNull(mapJsonObject(root))
        } catch (e: Exception) {
            Diag.w(
                "SSE",
                origin = LogOrigin.CLIENT,
                throwable = e,
                attrs = mapOf("event" to event.event),
            ) { "SSE parse error" }
            listOf(StreamEvent.Error(message = "Parse error: ${e.message}"))
        }
    }

    private fun mapJsonObject(root: JsonObject): StreamEvent? {
        // 1. Check for "final" control event (highest priority)
        if (root["final"]?.jsonPrimitive?.booleanOrNull == true) {
            return mapFinalEvent(root)
        }

        // 2. Check for "created" control event
        if (root.containsKey("created")) {
            return mapCreatedEvent(root)
        }

        // The "sync" control event is handled in mapFrame (it expands to a snapshot
        // plus its buffered pendingEvents) before any frame reaches here, so there is
        // deliberately no sync branch in this per-event dispatcher.

        // 3. Check for "error" field (may be a string or an object)
        val errorText = root["error"]?.toStringValue()
        if (errorText != null) {
            return StreamEvent.Error(
                message = errorText,
                code = if (errorText == GENERATION_RECONCILE_MESSAGE) StreamErrorCodes.GENERATION_RECONCILE else null,
                conversation = json.decodeFieldOrNull(Conversation.serializer(), root["conversation"]),
            )
        }

        // 4. Check for LangGraph nested event (has "event" key)
        val eventType = root["event"]?.jsonPrimitive?.contentOrNull
        if (eventType != null) {
            return mapLangGraphEvent(eventType, root)
        }

        // 5. Legacy flat format fallback
        return mapLegacyEvent(root)
    }

    // --- Control events ---

    @Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
    private fun mapFinalEvent(root: JsonObject): StreamEvent {
        val parseErrors = mutableListOf<String>()

        val conversation = root["conversation"]?.let {
            try { json.decodeFromJsonElement(Conversation.serializer(), it) } catch (e: Exception) {
                val msg = "Failed to parse final conversation: ${e.message}"
                Logger.w("SSE", e) { msg }
                parseErrors.add(msg)
                null
            }
        }
        val requestMessage = root["requestMessage"]?.let {
            try { json.decodeFromJsonElement(Message.serializer(), it) } catch (e: Exception) {
                val msg = "Failed to parse final requestMessage: ${e.message}"
                Logger.w("SSE", e) { msg }
                parseErrors.add(msg)
                null
            }
        }
        val responseMessage = root["responseMessage"]?.let {
            try { json.decodeFromJsonElement(Message.serializer(), it) } catch (e: Exception) {
                val msg = "Failed to parse final responseMessage: ${e.message}"
                Logger.w("SSE", e) { msg }
                parseErrors.add(msg)
                null
            }
        }
        // Legacy: some events use "message" instead of "responseMessage"
        val legacyMessage = root["message"]?.let {
            try { json.decodeFromJsonElement(Message.serializer(), it) } catch (e: Exception) {
                val msg = "Failed to parse final legacy message: ${e.message}"
                Logger.w("SSE", e) { msg }
                parseErrors.add(msg)
                null
            }
        }

        // If ALL critical fields failed to parse, emit an Error instead
        val allFieldsNull = conversation == null && requestMessage == null &&
            responseMessage == null && legacyMessage == null
        if (allFieldsNull && parseErrors.isNotEmpty()) {
            Diag.e(
                "SSE",
                origin = LogOrigin.CLIENT,
                attrs = mapOf("event" to "final", "failedFields" to parseErrors.size.toString()),
            ) { "Final event: all fields failed to parse" }
            return StreamEvent.Error(
                message = "Failed to parse final event: ${parseErrors.joinToString("; ")}",
            )
        }

        return StreamEvent.Final(
            message = legacyMessage,
            conversation = conversation,
            requestMessage = requestMessage,
            responseMessage = responseMessage,
            parseErrors = parseErrors,
            // A stopped turn ends with a `final` frame carrying these flags rather than a
            // separate event type, so Stop reaches the chat layer through the normal stream.
            // Safe casts, not `.jsonPrimitive`: that accessor throws on a non-primitive, and a
            // malformed flag must not take down an otherwise-usable final event.
            aborted = (root["aborted"] as? JsonPrimitive)?.booleanOrNull == true,
            earlyAbort = (root["earlyAbort"] as? JsonPrimitive)?.booleanOrNull == true,
            // Steers the run never injected. Claim-on-read — the server drops its copy as it
            // writes this frame — so they must be lifted off here or the text is gone.
            pendingSteers = parsePendingSteers(root["pendingSteers"]),
            promotedSteers = parsePromotedSteers(json, root["promotedSteers"]),
            settledError = (root["error"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }

    private fun mapCreatedEvent(root: JsonObject): StreamEvent.Created {
        // "created" can be either a boolean or an object containing message info
        val createdObj = root["created"]
        val messageObj = when {
            // Format: {"created": {"message": {...}}}
            createdObj is JsonObject -> createdObj["message"]?.jsonObject
            // Format: {"created": true, "message": {...}}
            else -> root["message"]?.jsonObject
        }

        return StreamEvent.Created(
            conversationId = messageObj?.get("conversationId")?.jsonPrimitive?.contentOrNull ?: "",
            messageId = messageObj?.get("messageId")?.jsonPrimitive?.contentOrNull ?: "",
            parentMessageId = messageObj?.get("parentMessageId")?.jsonPrimitive?.contentOrNull ?: "",
            // Safe-cast: a non-primitive here must not fail the frame.
            privacyRevision = (messageObj?.get("privacyRevision") as? JsonPrimitive)
                ?.takeIf { it.isString }?.content?.takeIf(String::isNotEmpty),
            manualSkills = messageObj?.stringList("manualSkills"),
            alwaysAppliedSkills = messageObj?.stringList("alwaysAppliedSkills"),
            turn = json.decodeFieldOrNull(CreatedTurn.serializer(), root["turn"]),
        )
    }

    /**
     * Expands a resume `sync` frame's `resumeState` into the events it stands for: the content
     * snapshot, the latest context-window reading, the pending action if the run reconnected into
     * a live human-review pause, and the steers still queued for injection.
     *
     * All three are independent. A run can pause before emitting any content (an
     * `ask_user_question` on the first turn), so the pending action must NOT be gated on
     * `aggregatedContent` being present; conversely a normal reconnect carries content and no
     * pause. Order matters where they coexist: the snapshot rebuilds the reply, then the pause
     * marks it as awaiting the user, then the steer snapshot repopulates the chips.
     */
    @Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
    private fun mapSyncEvents(root: JsonObject): List<StreamEvent> {
        val resumeState = root["resumeState"]?.jsonObject ?: return emptyList()

        // We intentionally do NOT replay `resumeState.runSteps`. The web client
        // replays them as on_run_step events to seed its event-sourced step-index
        // map; our client renders tool calls from a flat list keyed by id, and
        // `aggregatedContent` already carries every tool_call part (in-progress
        // with a null output, completed with its output merged in) in order — so
        // it is the authoritative snapshot. runSteps would only duplicate it; they are read only
        // to re-follow a subagent call still streaming its arguments (SubagentArgsTracker.onSync).
        // The snapshot lacks a pending MCP sign-in, which the server projects for us as
        // `pendingOAuthPrompts` (read below).
        val snapshot = resumeState["aggregatedContent"]?.jsonArray?.let { aggregatedContent ->
            // The array is sparse, indexed by step: a step that reserved its index but has no
            // content yet serializes as null. Nothing here reads parts by position.
            val contentParts = aggregatedContent.filterNot { it is JsonNull }.mapNotNull { element ->
                try {
                    json.decodeFromJsonElement(MessageContentPart.serializer(), element)
                } catch (e: Exception) {
                    Logger.w("SSE", e) { "Failed to parse sync aggregatedContent part" }
                    null
                }
            }
            StreamEvent.Sync(
                aggregatedContent = contentParts,
                responseMessageId = (resumeState["responseMessageId"] as? JsonPrimitive)?.contentOrNull,
            )
        }

        // The run's latest context snapshot. A client that attaches after the live
        // `on_context_usage` already fired (a reopened chat, or the new-chat screen handing off
        // to the conversation screen) gets no other reading until the next model call.
        val contextUsage = (resumeState["contextUsage"] as? JsonObject)?.let(::mapContextUsage)

        // The run's per-call usage so far, persisted server-side so it survives the reconnect.
        // The live `on_token_usage` events it stands for were missed by this client.
        val usageBackfill = (resumeState["collectedUsage"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.let(::decodeTokenUsage) }
            ?.takeIf { it.isNotEmpty() }
            ?.let(StreamEvent::UsageBackfill)

        val pendingAction = resumeState["pendingAction"]?.let(::parsePendingAction)

        // Steers still waiting to be injected, as an authoritative snapshot of the server-side
        // queue. Emitted UNCONDITIONALLY, including when the key is absent.
        //
        // The server OMITS the key rather than sending `[]` when its queue is empty — see
        // `pendingSteers: pendingSteers.length > 0 ? pendingSteers : undefined` in upstream's
        // GenerationJobManager, and the matching `resumeState.pendingSteers = … : undefined` on
        // the resume path. So absence means "nothing queued", not "no news": reading it as
        // `?.let { … }` emits nothing at all in the drained case. A reconnect is the only chance
        // the client gets to drop records for steers that were injected while it was away, and
        // skipping it there leaves them live forever, to be re-sent by a later run's end.
        val pendingSteers = StreamEvent.PendingSteersSynced(parsePendingSteers(resumeState["pendingSteers"]))

        subagentArgs.onSync(resumeState, stepToolCallIds)
        val oauthPrompts = mapPendingOAuthPrompts(resumeState["pendingOAuthPrompts"], snapshot, stepToolCallIds::set)
        return listOfNotNull(snapshot) + oauthPrompts + listOfNotNull(contextUsage, usageBackfill, pendingAction, pendingSteers)
    }

    /** Decodes a `TPendingSteer[]` payload, dropping entries that carry no id to cancel by. */
    @Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
    private fun parsePendingSteers(element: JsonElement?): List<PendingSteer> {
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            val steer = try {
                json.decodeFromJsonElement(PendingSteer.serializer(), item)
            } catch (e: Exception) {
                Logger.w("SSE", e) { "Failed to parse pending steer" }
                null
            }
            steer?.takeIf { !it.steerId.isNullOrBlank() }
        }
    }

    /**
     * Parses a client-safe `PendingAction` projection into its stream event. Shared by the live
     * `on_pending_action` frame and the sync frame's `resumeState.pendingAction`, which carry the
     * identical record — a client that was attached when the run paused and one that reconnected
     * into the pause must reach the same state.
     */
    @Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
    private fun parsePendingAction(element: JsonElement): StreamEvent? {
        val pendingAction = try {
            json.decodeFromJsonElement(PendingAction.serializer(), element)
        } catch (e: Exception) {
            Logger.w("SSE", e) { "Failed to parse pending action" }
            return null
        }
        // An action with no id can't be resolved (the resume route 400s without one), so a
        // card for it would be a dead end — better to leave the run rendering as streaming.
        if (pendingAction.actionId.isNullOrBlank()) return null
        return StreamEvent.PendingActionRequested(pendingAction)
    }

    // --- LangGraph events ---

    @Suppress("CyclomaticComplexMethod") // debt: complexity 38
    private fun mapLangGraphEvent(eventType: String, root: JsonObject): StreamEvent? {
        val data = root["data"]?.jsonObject ?: return null
        val metadata = data["metadata"]?.jsonObject

        // Server puts agentId/groupId at top-level of data for on_run_step,
        // and optionally in data.metadata for other events.
        val eventAgentId = data["agentId"]?.jsonPrimitive?.contentOrNull
            ?: metadata?.get("agentId")?.jsonPrimitive?.contentOrNull
        val eventGroupId = data["groupId"]?.jsonPrimitive?.intOrNull
            ?: metadata?.get("groupId")?.jsonPrimitive?.intOrNull

        // Record each run step's attribution keyed by its step id, so deltas that
        // follow (and only carry that step id, never an agentId) can be resolved
        // to the right agent even when two agents' run steps interleave.
        val stepId = data["id"]?.jsonPrimitive?.contentOrNull
        if (eventType == "on_run_step" && stepId != null) {
            if (eventAgentId != null || eventGroupId != null) {
                stepAgentContext[stepId] = eventAgentId to eventGroupId
            } else {
                mcpOAuthPromptAgentContext(data)?.let { stepAgentContext[stepId] = it }
            }
        }

        // Track agent context from run steps as a last-resort fallback for events
        // whose step was never announced (e.g. some handoff frames).
        if (eventType == "on_run_step" && (eventAgentId != null || eventGroupId != null)) {
            activeAgentId = eventAgentId
            activeGroupId = eventGroupId
        }

        // Resolve attribution: explicit event-level values win; otherwise correlate
        // by this event's step id (deltas via data["id"], completions via result.id);
        // otherwise fall back to the most recent run step.
        val stepContext = stepId?.let { stepAgentContext[it] }
            ?: data["result"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull?.let { stepAgentContext[it] }
        val agentId = eventAgentId ?: stepContext?.first ?: activeAgentId
        val groupId = eventGroupId ?: stepContext?.second ?: activeGroupId

        return when (eventType) {
            "on_message_delta" -> mapMessageDelta(data, agentId, groupId)
            "on_reasoning_delta" -> mapReasoningDelta(data, agentId, groupId)
            "on_run_step" -> mapRunStep(data, agentId, groupId)
            // A delta carrying `auth` is an MCP or action sign-in prompt; otherwise only a subagent
            // call's arguments are followed.
            "on_run_step_delta" -> mapRunStepAuthDelta(data, agentId, groupId) ?: subagentArgs.onDelta(data, stepToolCallIds)
            // A call's arguments started streaming / it was handed to execution. They drive the live
            // card's "Preparing" state; the durations they yield are stamped on the persisted call
            // (`toolPreparationDurationMs` / `toolExecutionDurationMs`) by the server.
            "on_tool_preparation" -> toolPreparation.onPreparation(data, stepToolCallIds)
            "on_tool_calls_dispatched" -> toolPreparation.onDispatched(data)
            "on_run_step_completed" -> mapRunStepCompleted(data, agentId, groupId)
            // v0.8.8-rc2: a run step reached a terminal state. The rc1 server registered no
            // handler, so this never reached the wire before.
            "on_run_step_closed" -> mapRunStepClosed(data, agentId, groupId)
            "on_sandbox_starting" -> mapSandboxStarting(data)
            "on_ptc_tool_call" -> mapPtcToolCall(data)
            "on_chat_model_end" -> null
            "on_agent_update" -> null
            "on_summarize_start" -> null // Lifecycle only; no useful payload to surface
            "on_summarize_delta" -> mapSummarizeDelta(data)
            "on_summarize_complete" -> mapSummarizeComplete(data, agentId, groupId)
            "on_subagent_update" -> mapSubagentUpdate(data, agentId, groupId)
            "attachment" -> mapAttachment(data)
            "title" -> mapTitleEvent(data)
            "on_token_usage" -> mapTokenUsage(data)
            "on_context_usage" -> mapContextUsage(data)
            // v0.8.8 HITL: the run paused for tool approval / an ask-user question. `data` is the
            // client-safe PendingAction projection — the same record the sync frame carries.
            "on_pending_action" -> parsePendingAction(data)
            // v0.8.8 steering: a queued steer was injected into the live run.
            "on_steer_applied" -> mapSteerApplied(data)
            "on_artifact_version" -> mapArtifactVersion(data)
            else -> null // Forward-compat: unknown agent-library events drop silently.
        }
    }

    /**
     * Maps `on_steer_applied`. The injected text lives on the nested `part` (a `steer` content
     * part, the same shape that is persisted into the reply), not at the top level.
     *
     * A frame with no `steerId` is dropped: the id is the only thing that ties this event back
     * to the chip it retires, and an event that cannot retire one is worse than none — it would
     * leave a pending chip up for a steer that has already gone in.
     */
    private fun mapSteerApplied(data: JsonObject): StreamEvent? {
        val part = data["part"]?.jsonObject
        val steerId = data["steerId"]?.jsonPrimitive?.contentOrNull
            ?: part?.get("steerId")?.jsonPrimitive?.contentOrNull
        if (steerId.isNullOrBlank()) return null
        return StreamEvent.SteerApplied(
            steerId = steerId,
            index = data["index"]?.jsonPrimitive?.intOrNull,
            text = part?.get("steer")?.jsonPrimitive?.contentOrNull,
            clientSteerId = data["clientSteerId"]?.jsonPrimitive?.contentOrNull
                ?: part?.get("clientSteerId")?.jsonPrimitive?.contentOrNull,
            // Read off the PART, not the envelope: it is the injected record, so its absence is
            // what says the excerpts did not survive.
            quotes = part?.get("quotes")?.jsonArray
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty(),
            responseMessageId = data["responseMessageId"]?.jsonPrimitive?.contentOrNull,
            conversationId = data["conversationId"]?.jsonPrimitive?.contentOrNull,
        )
    }

    private fun mapSummarizeComplete(
        data: JsonObject,
        agentId: String?,
        groupId: Int?,
    ): StreamEvent? {
        // {"id":"...","agentId":"...","summary":{"type":"summary","content":[{"type":"text","text":"..."}],...}}
        val summary = data["summary"]?.jsonObject ?: return null
        val text = summaryBlocksText(summary) ?: return null
        if (text.isEmpty()) return null

        return StreamEvent.ContextSummary(
            summary = text,
            agentId = agentId ?: data["agentId"]?.jsonPrimitive?.contentOrNull,
            groupId = groupId,
        )
    }

    /**
     * Maps an `on_subagent_update` envelope (v0.8.6 subagents). The outer [data]
     * is a `SubagentUpdateEvent`; its `phase` selects how the nested `data`
     * payload is interpreted. That nested payload is structurally identical to
     * the matching top-level LangGraph event, so we reuse the existing extractors
     * (e.g. [mapMessageDelta], [mapReasoningDelta], [mapRunStep],
     * [mapRunStepCompleted]) to pre-map content phases into a flat [StreamEvent].
     * Lifecycle phases (`start`, `stop`, `error`) carry no inner event and only
     * advance the trace ticker. We don't propagate the subagent's own
     * agentId/groupId onto the inner event — the parent tool_call id is the
     * correlation key for rendering the trace.
     */
    private fun mapSubagentUpdate(
        data: JsonObject,
        agentId: String?,
        groupId: Int?,
    ): StreamEvent? {
        val phase = data["phase"]?.jsonPrimitive?.contentOrNull ?: return null
        val payload = data["data"]?.jsonObject
        val inner: StreamEvent? = if (payload == null) {
            null
        } else {
            when (phase) {
                SubagentPhase.MESSAGE_DELTA -> mapMessageDelta(payload, agentId, groupId)
                SubagentPhase.REASONING_DELTA -> mapReasoningDelta(payload, agentId, groupId)
                SubagentPhase.RUN_STEP -> mapRunStep(payload, agentId, groupId)
                SubagentPhase.RUN_STEP_COMPLETED -> mapRunStepCompleted(payload, agentId, groupId)
                SubagentPhase.RUN_STEP_CLOSED -> mapRunStepClosed(payload, agentId, groupId)
                SubagentPhase.STEER_APPLIED -> mapSubagentSteer(payload)
                // Only a delta carrying `auth` maps; every other run_step_delta stays dropped.
                SubagentPhase.RUN_STEP_DELTA -> mapRunStepAuthDelta(payload, agentId, groupId)
                else -> null // start / stop / error carry no foldable content
            }
        }
        return StreamEvent.SubagentUpdate(
            phase = phase,
            parentToolCallId = data["parentToolCallId"]?.jsonPrimitive?.contentOrNull,
            subagentRunId = data["subagentRunId"]?.jsonPrimitive?.contentOrNull,
            subagentType = data["subagentType"]?.jsonPrimitive?.contentOrNull,
            subagentAgentId = data["subagentAgentId"]?.jsonPrimitive?.contentOrNull,
            label = data["label"]?.jsonPrimitive?.contentOrNull,
            inner = inner,
            activityDroppedCount = (data["activityDroppedCount"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 },
        )
    }

    private fun mapMessageDelta(
        data: JsonObject,
        agentId: String?,
        groupId: Int?,
    ): StreamEvent? {
        // {"id":"step_xxx","delta":{"content":[{"type":"text","text":"Hello"}]}}
        val delta = data["delta"]?.jsonObject ?: return null
        val contentArray = delta["content"]?.jsonArray ?: return null

        val textBuilder = StringBuilder()
        for (element in contentArray) {
            val part = element.jsonObject
            val type = part["type"]?.jsonPrimitive?.contentOrNull
            if (type == "text") {
                val text = part["text"]?.jsonPrimitive?.contentOrNull
                if (text != null) textBuilder.append(text)
            }
        }

        val text = textBuilder.toString()
        if (text.isEmpty()) return null

        return StreamEvent.ContentDelta(
            chunk = text,
            messageId = data["id"]?.jsonPrimitive?.contentOrNull,
            agentId = agentId,
            groupId = groupId,
        )
    }

    private fun mapReasoningDelta(
        data: JsonObject,
        agentId: String?,
        groupId: Int?,
    ): StreamEvent? {
        // {"id":"step_xxx","delta":{"content":[{"type":"think","think":"..."}]}}
        val delta = data["delta"]?.jsonObject ?: return null
        val contentArray = delta["content"]?.jsonArray ?: return null

        val thinkBuilder = StringBuilder()
        for (element in contentArray) {
            val part = element.jsonObject
            val type = part["type"]?.jsonPrimitive?.contentOrNull
            if (type == "think") {
                val think = part["think"]?.jsonPrimitive?.contentOrNull
                if (think != null) thinkBuilder.append(think)
            }
        }

        val text = thinkBuilder.toString()
        if (text.isEmpty()) return null

        return StreamEvent.ThinkingDelta(
            chunk = text,
            agentId = agentId,
            groupId = groupId,
        )
    }

    /**
     * A synthetic MCP sign-in step carries no agent, and in Compare two lanes can prompt at once:
     * it belongs to the agent of the call or step its `oauth:` id names, never the latest run step's.
     */
    private fun mcpOAuthPromptAgentContext(data: JsonObject): Pair<String?, Int?>? {
        val call = ((data["stepDetails"] as? JsonObject)?.get("tool_calls") as? JsonArray)?.firstOrNull() as? JsonObject
        val ownerId = mcpOAuthPromptOwnerId((call?.get("id") as? JsonPrimitive)?.contentOrNull) ?: return null
        val ownerStepId = ownerId.takeIf { it in stepAgentContext }
            ?: stepToolCallIds.entries.firstOrNull { it.value == ownerId }?.key
        return ownerStepId?.let { stepAgentContext[it] }
    }

    private fun mapRunStep(
        data: JsonObject,
        agentId: String?,
        groupId: Int?,
    ): StreamEvent? {
        // {"id":"step_xxx","stepDetails":{"type":"tool_calls","tool_calls":[{"id":"call_xxx","name":"search","args":""}]}}
        val firstToolCall = data["stepDetails"]?.jsonObject?.get("tool_calls")?.jsonArray?.firstOrNull()?.jsonObject
            ?: return null

        val toolCallId = firstToolCall["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val toolName = firstToolCall["name"]?.jsonPrimitive?.contentOrNull ?: ""
        val args = firstToolCall["args"]?.toStringValue() ?: ""

        val stepId = data["id"]?.jsonPrimitive?.contentOrNull
        stepId?.let { stepToolCallIds[it] = toolCallId }
        val preparing = toolPreparation.consumeForStart(toolCallId, stepId)
        subagentArgs.onStart(toolCallId, toolName, args)

        return StreamEvent.ToolCallStart(
            toolCallId = toolCallId,
            toolName = toolName,
            input = args,
            agentId = agentId,
            groupId = groupId,
            preparing = preparing,
        )
    }

    /**
     * Maps an `on_run_step_delta` that carries `delta.auth` (upstream `buildMCPAuthRunStepDeltaEvent`)
     * to [StreamEvent.ToolCallAuthRequired]; any other delta is left to [subagentArgs]. The call is found
     * through the step that announced it, then the delta's own tool call id.
     */
    private fun mapRunStepAuthDelta(
        data: JsonObject,
        agentId: String?,
        groupId: Int?,
    ): StreamEvent? {
        val delta = data["delta"] as? JsonObject ?: return null
        val authUrl = (delta["auth"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() } ?: return null
        val deltaCall = (delta["tool_calls"] as? JsonArray)?.firstOrNull() as? JsonObject
        val toolCallId = (data["id"] as? JsonPrimitive)?.contentOrNull?.let { stepToolCallIds[it] }
            ?: (deltaCall?.get("id") as? JsonPrimitive)?.contentOrNull
            ?: return null
        return StreamEvent.ToolCallAuthRequired(
            toolCallId = toolCallId,
            authUrl = authUrl,
            serverName = mcpOAuthServerName((deltaCall?.get("name") as? JsonPrimitive)?.contentOrNull, authUrl),
            expiresAt = (delta["expires_at"] as? JsonPrimitive)?.longOrNull,
            agentId = agentId,
            groupId = groupId,
            actionId = actionOAuthId(authUrl),
        )
    }

    private fun mapRunStepCompleted(
        data: JsonObject,
        agentId: String?,
        groupId: Int?,
    ): StreamEvent? {
        // {"result":{"id":"step_xxx","tool_call":{"id":"call_xxx","name":"search","output":"..."}}}
        val toolCall = data["result"]?.jsonObject?.get("tool_call")?.jsonObject ?: return null

        val toolCallId = toolCall["id"]?.jsonPrimitive?.contentOrNull ?: return null
        subagentArgs.onComplete(toolCallId)

        return StreamEvent.ToolCallComplete(
            toolCallId = toolCallId,
            output = toolCall["output"]?.toStringValue() ?: "",
            // The run step announced the call before its args streamed, so this is the first
            // whole copy. A JSON null or a missing key keeps the start's input.
            input = toolCall["args"]?.toStringValue(),
            inputValidationError = (toolCall["inputValidationError"] as? JsonPrimitive)?.booleanOrNull == true,
            executor = (toolCall["executor"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
            suggestedChange = ((toolCall["skillLearning"] as? JsonObject)?.get("verdict") as? JsonPrimitive)
                ?.contentOrNull == SkillLearningStamp.VERDICT_SUGGESTED,
            agentId = agentId,
            groupId = groupId,
        )
    }

    /**
     * Maps `on_run_step_closed` (v0.8.8-rc2).
     *
     * Dropped when the step was never announced on this connection — a reconnect can replay from
     * after the step was created, and `message_creation` steps have no tool call at all. Upstream
     * does the same and states why: a closure for a step this client never saw opened is not an
     * error worth surfacing.
     */
    private fun mapRunStepClosed(
        data: JsonObject,
        agentId: String?,
        groupId: Int?,
    ): StreamEvent? {
        val stepId = data["id"]?.jsonPrimitive?.contentOrNull ?: return null
        val toolCallId = stepToolCallIds[stepId] ?: return null
        val status = RunStepStatus.fromWire(data["status"]?.jsonPrimitive?.contentOrNull) ?: return null

        return StreamEvent.ToolCallClosed(
            toolCallId = toolCallId,
            status = status,
            durationMs = runStepDurationMs(data),
            agentId = agentId,
            groupId = groupId,
        )
    }

    private fun mapTitleEvent(data: JsonObject): StreamEvent? {
        // {"conversationId":"...","title":"..."} — emitted mid-stream when
        // interface.titleTiming === 'immediate' (v0.8.7).
        val conversationId = data["conversationId"]?.jsonPrimitive?.contentOrNull ?: return null
        val title = data["title"]?.jsonPrimitive?.contentOrNull ?: return null
        if (title.isBlank()) return null
        return StreamEvent.TitleUpdate(conversationId = conversationId, title = title)
    }

    private fun mapTokenUsage(data: JsonObject): StreamEvent? =
        decodeTokenUsage(data)?.let(StreamEvent::TokenUsageUpdate)

    @Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
    private fun decodeTokenUsage(data: JsonObject): com.garfiec.librechat.core.model.usage.TokenUsage? =
        // data is a TTokenUsageEvent: {input_tokens, output_tokens, input_token_details, runId, seq, cost, …}.
        try {
            json.decodeFromJsonElement(com.garfiec.librechat.core.model.usage.TokenUsage.serializer(), data)
        } catch (e: Exception) {
            Logger.w("SSE", e) { "Failed to parse token usage" }
            null
        }

    @Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
    private fun mapContextUsage(data: JsonObject): StreamEvent? {
        // data is a TContextUsageEvent: {breakdown:{...}, contextBudget?, remainingContextTokens?, ...}.
        val usage = try {
            json.decodeFromJsonElement(com.garfiec.librechat.core.model.usage.ContextUsage.serializer(), data)
        } catch (e: Exception) {
            Logger.w("SSE", e) { "Failed to parse on_context_usage" }
            return null
        }
        return StreamEvent.ContextUsageUpdate(usage)
    }

    @Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
    private fun mapAttachment(data: JsonObject): StreamEvent? {
        // Attachment events carry file metadata for tool-generated artifacts
        // (e.g., images from DALL-E / image_edit_oai). The data object has:
        //   file_id, filename, filepath, type, width, height, toolCallId, messageId, etc.
        // A code-output download fallback has no file_id and no type, only filename + filepath +
        // expiresAt; those stay null rather than "", which would give every fallback the same id.
        val fileId = data["file_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val filename = data["filename"]?.jsonPrimitive?.contentOrNull ?: ""
        val type = data["type"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        // Four attachment types ride in with no file at all, carrying a structured payload nested
        // under a key equal to the attachment's own type (upstream `TAttachmentMetadata`). All of
        // them are parsed before the file guard below, which would otherwise drop them as "empty".
        val webSearch = data["web_search"]?.let { element ->
            try {
                json.decodeFromJsonElement(com.garfiec.librechat.core.model.WebSearchData.serializer(), element)
            } catch (e: Exception) {
                Logger.w("SSE", e) { "Failed to parse web_search attachment data" }
                null
            }
        }
        val fileSearch = data["file_search"]?.let { element ->
            try {
                json.decodeFromJsonElement(com.garfiec.librechat.core.model.FileSearchData.serializer(), element)
            } catch (e: Exception) {
                Logger.w("SSE", e) { "Failed to parse file_search attachment data" }
                null
            }
        }
        val memory = data["memory"]?.let { element ->
            try {
                json.decodeFromJsonElement(com.garfiec.librechat.core.model.MemoryArtifactData.serializer(), element)
            } catch (e: Exception) {
                Logger.w("SSE", e) { "Failed to parse memory attachment data" }
                null
            }
        }
        // Raw JSON on purpose — a typed decode would discard the whole attachment. See `UiResources`.
        val uiResources = data["ui_resources"]
        val hasPayload = webSearch != null || fileSearch != null || memory != null || uiResources != null
        // Lenient on purpose: a record that fails to decode loses only its workspace badge.
        val workspaceChange = data["workspaceChange"]?.let { element ->
            try {
                json.decodeFromJsonElement(com.garfiec.librechat.core.model.WorkspaceChange.serializer(), element)
            } catch (e: Exception) {
                Logger.w("SSE", e) { "Failed to parse attachment workspaceChange" }
                null
            }
        }
        if (fileId == null && filename.isBlank() && !hasPayload) return null
        return StreamEvent.AttachmentCreated(
            fileId = fileId,
            filename = filename,
            type = type,
            filepath = data["filepath"]?.jsonPrimitive?.contentOrNull,
            toolCallId = data["toolCallId"]?.jsonPrimitive?.contentOrNull,
            // Cast, not `jsonPrimitive`: that throws on an object or array, dropping the whole frame
            // over one field this client only displays.
            messageId = (data["messageId"] as? JsonPrimitive)?.contentOrNull,
            conversationId = (data["conversationId"] as? JsonPrimitive)?.contentOrNull,
            agentId = (data["agentId"] as? JsonPrimitive)?.contentOrNull,
            stepId = (data["stepId"] as? JsonPrimitive)?.contentOrNull,
            expiresAt = (data["expiresAt"] as? JsonPrimitive)?.longOrNull,
            bytes = (data["bytes"] as? JsonPrimitive)?.longOrNull,
            workspaceChange = workspaceChange,
            width = data["width"]?.jsonPrimitive?.intOrNull,
            height = data["height"]?.jsonPrimitive?.intOrNull,
            // Deferred office-doc preview lifecycle (v0.8.6). The same attachment is
            // emitted twice (pending → ready/failed); the chat layer upserts by file_id.
            status = data["status"]?.jsonPrimitive?.contentOrNull,
            text = data["text"]?.jsonPrimitive?.contentOrNull,
            textFormat = data["textFormat"]?.jsonPrimitive?.contentOrNull,
            previewError = data["previewError"]?.jsonPrimitive?.contentOrNull,
            webSearch = webSearch,
            fileSearch = fileSearch,
            memory = memory,
            uiResources = uiResources,
        )
    }

    // --- Legacy flat format fallback ---

    private fun mapLegacyEvent(root: JsonObject): StreamEvent? {
        val type = root["type"]?.jsonPrimitive?.contentOrNull
        val metadata = root["metadata"]?.jsonObject
        val agentId = metadata?.get("agentId")?.jsonPrimitive?.contentOrNull
        val groupId = metadata?.get("groupId")?.jsonPrimitive?.intOrNull

        return when (type) {
            "content", "text" -> {
                val text = root["text"]?.jsonPrimitive?.contentOrNull ?: return null
                StreamEvent.ContentDelta(
                    chunk = text,
                    messageId = root["messageId"]?.jsonPrimitive?.contentOrNull,
                    agentId = agentId,
                    groupId = groupId,
                )
            }
            "thinking", "think" -> {
                val text = root["text"]?.jsonPrimitive?.contentOrNull ?: return null
                StreamEvent.ThinkingDelta(
                    chunk = text,
                    agentId = agentId,
                    groupId = groupId,
                )
            }
            "tool_call_start" -> {
                StreamEvent.ToolCallStart(
                    toolCallId = root["toolCallId"]?.jsonPrimitive?.contentOrNull ?: "",
                    toolName = root["toolName"]?.jsonPrimitive?.contentOrNull ?: "",
                    input = root["input"]?.toStringValue() ?: "",
                    agentId = agentId,
                    groupId = groupId,
                )
            }
            "tool_call_complete" -> {
                StreamEvent.ToolCallComplete(
                    toolCallId = root["toolCallId"]?.jsonPrimitive?.contentOrNull ?: "",
                    output = root["output"]?.toStringValue() ?: "",
                    agentId = agentId,
                    groupId = groupId,
                )
            }
            else -> {
                // Check for message property (another legacy format)
                val text = root["text"]?.jsonPrimitive?.contentOrNull
                    ?: root["response"]?.jsonPrimitive?.contentOrNull
                if (text != null) {
                    StreamEvent.ContentDelta(
                        chunk = text,
                        agentId = agentId,
                        groupId = groupId,
                    )
                } else {
                    null
                }
            }
        }
    }

    companion object {
        /**
         * MIRRORED SERVER CONSTANT — registered in `scripts/mirrors.json` as
         * `generation-reconcile-message`. Verbatim from `api/server/routes/agents/index.js`'s
         * `onDone`. Re-verify on every upstream bump; see the failure mode below.
         *
         * A run that was replaced or terminalized between the status snapshot and the attach ends
         * with a `{final:true, reconcile:true, …}` frame, which the route **rewrites to an
         * ordinary `event: error`** for protocol-v1 clients like this one. `final: true` there is
         * a `writeEvent` *option* consumed by telemetry, never a body field, so the payload
         * carries only this sentence and `generationProtocolVersion` — and the genuine-error frame
         * on the same route carries `generationProtocolVersion` too. The literal message is
         * therefore the ONLY thing on the wire that separates a benign reconciliation, whose
         * assistant reply is already saved server-side, from a real stream failure.
         *
         * Failure mode if upstream rewords it: the reply still loads (the reload runs on every
         * terminal stream error), but it loads under an alarming error banner. Silent — nothing
         * fails to decode.
         */
        const val GENERATION_RECONCILE_MESSAGE =
            "Generation state changed; reconnect to load the saved response."
    }
}

/**
 * Maps `on_ptc_tool_call` (upstream `PtcToolCallEvent`): one inner call of a programmatic
 * tool-calling program. Dropped without the card's id or the call's own id, which the settle
 * event needs to find its row.
 */
private fun mapPtcToolCall(data: JsonObject): StreamEvent? {
    fun text(key: String) = (data[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val toolCallId = text("tool_call_id")?.takeIf { it.isNotEmpty() } ?: return null
    val callId = text("call_id")?.takeIf { it.isNotEmpty() } ?: return null
    val duration = (data["durationMs"] as? JsonPrimitive)?.takeIf { !it.isString }
    return StreamEvent.PtcToolCall(
        toolCallId = toolCallId,
        callId = callId,
        name = text("name").orEmpty(),
        status = text("status") ?: return null,
        args = text("args")?.takeIf { it.isNotEmpty() },
        error = text("error")?.takeIf { it.isNotEmpty() },
        durationMs = duration?.longOrNull ?: duration?.doubleOrNull?.toLong(),
    )
}

/** Maps `on_sandbox_starting`: `{tool_call_id, runId}`, emitted per code-session tool call. */
private fun mapSandboxStarting(data: JsonObject): StreamEvent? {
    val toolCallId = (data["tool_call_id"] as? JsonPrimitive)?.contentOrNull ?: return null
    return StreamEvent.SandboxStarting(
        toolCallId = toolCallId,
        runId = (data["runId"] as? JsonPrimitive)?.contentOrNull,
    )
}

/** Decodes `TPromotedSteer[]`, dropping an entry that fails to decode rather than the frame. */
@Suppress("TooGenericExceptionCaught") // one malformed SSE frame must not end the stream
private fun parsePromotedSteers(json: Json, element: JsonElement?): List<PromotedSteer> {
    val array = element as? JsonArray ?: return emptyList()
    return array.mapNotNull { item ->
        try {
            json.decodeFromJsonElement(PromotedSteer.serializer(), item)
        } catch (e: Exception) {
            Logger.w("SSE", e) { "Failed to parse promoted steer" }
            null
        }
    }
}

/** `{"id","reset"?,"delta":{"summary":{"type":"summary","content":[{"type":"text","text"}]}}}`. */
private fun mapSummarizeDelta(data: JsonObject): StreamEvent? {
    val summary = (data["delta"] as? JsonObject)?.get("summary") as? JsonObject
    val text = summary?.let(::summaryBlocksText).orEmpty()
    val reset = (data["reset"] as? JsonPrimitive)?.booleanOrNull == true
    if (text.isEmpty() && !reset) return null
    return StreamEvent.SummaryDelta(text = text, reset = reset)
}

/** The text blocks of a summary part's `content`, joined; null when it has no content array. */
private fun summaryBlocksText(summary: JsonObject): String? {
    val content = summary["content"] as? JsonArray ?: return null
    return content.joinToString("") { element ->
        val part = element as? JsonObject ?: return@joinToString ""
        if ((part["type"] as? JsonPrimitive)?.contentOrNull != "text") return@joinToString ""
        (part["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }
}

/**
 * MIRRORED from upstream `getRunStepDurationMs` (`packages/data-provider/src/runSteps.ts`).
 * Null wherever the value would be a guess: `created_at` is optional, and a negative result
 * means the two stamps came from clocks that disagree — since a step can be opened in one
 * process and closed in another after a checkpoint resume, that is not hypothetical. A wrong
 * duration is worse than an absent one, because an absent one renders nothing.
 */
private fun runStepDurationMs(data: JsonObject): Long? {
    val createdAt = data["created_at"]?.jsonPrimitive?.longOrNull ?: return null
    val closedAt = data["closed_at"]?.jsonPrimitive?.longOrNull ?: return null
    return (closedAt - createdAt).takeIf { it >= 0 }
}

/** A list of names under [key], or null when the key is absent or not an array. */
private fun JsonObject.stringList(key: String): List<String>? =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

/** [element] decoded as [serializer], or null when absent or malformed: one field must not fail the frame. */
@Suppress("TooGenericExceptionCaught")
private fun <T> Json.decodeFieldOrNull(serializer: KSerializer<T>, element: JsonElement?): T? {
    if (element !is JsonObject) return null
    return try {
        decodeFromJsonElement(serializer, element)
    } catch (e: Exception) {
        Logger.w("SSE", e) { "Ignoring a malformed frame field" }
        null
    }
}

/** `on_artifact_version`: a run saved a version and asks how it displays; null without the ask. */
private fun mapArtifactVersion(data: JsonObject): StreamEvent? {
    val artifactId = data["artifactId"]?.jsonPrimitive?.contentOrNull ?: return null
    val version = data["version"]?.jsonPrimitive?.intOrNull ?: return null
    val ask = data["ask"]?.jsonPrimitive?.contentOrNull ?: return null
    return StreamEvent.ArtifactVersion(
        artifactId = artifactId,
        version = version,
        kind = data["kind"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        title = data["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        ask = ask,
        toolCallId = data["tool_call_id"]?.jsonPrimitive?.contentOrNull,
        messageId = data["message_id"]?.jsonPrimitive?.contentOrNull,
        inspect = data["inspect"]?.jsonPrimitive?.booleanOrNull == true,
    )
}
