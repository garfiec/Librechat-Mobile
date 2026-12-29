package com.garfiec.librechat.feature.chat.viewmodel.delegate

import co.touchlab.kermit.Logger
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.common.result.toSafeError
import com.garfiec.librechat.core.data.repository.ChatRepository
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.StreamErrorCodes
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.content.Compaction
import com.garfiec.librechat.core.model.error.ServerErrorCode
import com.garfiec.librechat.core.model.error.StreamErrorType
import com.garfiec.librechat.core.model.error.parseUserKeyError
import com.garfiec.librechat.core.model.response.ChatAbortResponse
import com.garfiec.librechat.core.model.response.ChatStatusResponse
import com.garfiec.librechat.core.model.response.StatusResumeUserMessage
import com.garfiec.librechat.core.model.response.TerminalOutcome
import com.garfiec.librechat.core.network.api.chatRefusalText
import com.garfiec.librechat.feature.chat.components.AttachedFile
import com.garfiec.librechat.feature.chat.util.AttachedRun
import com.garfiec.librechat.feature.chat.util.applyAbortContract
import com.garfiec.librechat.feature.chat.util.buildActiveMessagePath
import com.garfiec.librechat.feature.chat.util.changesPath
import com.garfiec.librechat.feature.chat.util.displayPath
import com.garfiec.librechat.feature.chat.util.isSpecRefusal
import com.garfiec.librechat.feature.chat.util.keyEndpointOf
import com.garfiec.librechat.feature.chat.util.resolvedResponseMessage
import com.garfiec.librechat.feature.chat.viewmodel.ChatScreenState
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.MessagesState
import com.garfiec.librechat.feature.chat.viewmodel.QueuedMessage
import com.garfiec.librechat.feature.chat.viewmodel.StreamingHandle
import com.garfiec.librechat.feature.chat.viewmodel.contentFilterNotice
import com.garfiec.librechat.feature.chat.viewmodel.isServerCopyOf
import com.garfiec.librechat.feature.chat.viewmodel.refusalErrorMarker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Owns the streaming session lifecycle: the SSE collection job, the per-event dispatch
 * ([handleStreamEvent]), stream termination ([endStream]), stream resume on app foreground, and
 * network-error auto-reconnect.
 *
 * Collaborators are injected: comparison routing, the live reply's tool calls and attachments
 * ([LiveReplyDelegate]), and send completion (the `created`/`final` milestones) are owned by their
 * own delegates; this one is the hub that drives them as events arrive. The send paths in
 * `ChatViewModel` build a request flow and hand it to [launchStream]; everything downstream lives
 * here.
 */
@Suppress("LargeClass")
class StreamingManagerDelegate(
    private val handle: StreamingHandle,
    private val chatRepository: ChatRepository,
    private val activeAccountProvider: ActiveAccountProvider,
    connectivityObserver: ConnectivityObserver,
    private val comparisonDelegate: ComparisonModeDelegate,
    private val liveReply: LiveReplyDelegate,
    private val completionDelegate: SendCompletionDelegate,
    private val queueDelegate: MessageQueueDelegate,
    private val pendingActionDelegate: PendingActionDelegate,
    private val steeringDelegate: SteeringDelegate,
    private val host: StreamingHost,
) {

    private val scope get() = handle.scope

    private var streamJob: Job? = null
    private val buffer = StreamTextBuffer(handle, flushAlso = { comparisonDelegate.flushText() })
    private var wasStreaming = false

    private val networkRecovery = NetworkRecoveryTrigger(connectivityObserver, handle.scope, ::attemptNetworkRecovery)

    /**
     * Re-asks the run status an open's check failed to get. A stalled server times that check out
     * while the run sits there, so an answer attaches to it; a run that ended meanwhile left its
     * reply on the server, so the conversation is reloaded.
     */
    private val statusRetry = RunStatusRetry(connectivityObserver, handle.scope) {
        val state = handle.state
        val conversationId = state.conversationId
        if (!state.runStatusSettled && !state.isStreaming && conversationId != null) {
            resumeActiveStreamIfNeeded(conversationId, onInactive = { host.reloadConversation(conversationId) })
        }
    }

    /**
     * The account active when the current stream started (origin-capture provenance): its finalize —
     * message cache, conversation save, gen_title — lands minutes later, possibly after the user
     * switched accounts. Threaded to [SendCompletionDelegate] so those writes attribute to the account
     * that initiated the stream, not the live active one. Captured at every stream start ([beginStreaming],
     * [resumeStream]).
     */
    private var streamOriginAccountId: AccountId? = null

    /**
     * A retry-ceiling report (`RETRY_EXHAUSTED` / `STATUS_RETRY_EXHAUSTED`) on the current session,
     * adjudicated when its flow completes (see [StreamEndReason]). Per session.
     */
    private var retryCeiling: RetryCeiling? = null

    /**
     * What an exhausted retry ladder reported. [networkWhenUnreachable]: whether, if the status read
     * fails too, the end is a network error (the transport ladder — the connectivity observer can
     * recover it) or [message] as it stands (a persistent HTTP status — something answered).
     */
    private class RetryCeiling(val message: String, val networkWhenUnreachable: Boolean)

    /**
     * Whether the current run already re-attached after a retry ceiling. Per run, not per session —
     * the re-attach starts a new session — so a run the server calls active but that no connection
     * can reach ends with an error rather than looping status check, resume, ceiling forever. Reset
     * wherever an attach begins: [beginStreaming] for a local send, [attachToRun] for the rest.
     */
    private var reattachedAfterCeiling = false

    /**
     * A Stop has been asked for and the aborted `final` frame has not arrived yet. The stream is
     * still live and collecting throughout this window (that is what preserves the partial), so
     * `isStreaming` cannot serve as the re-entry guard for a second Stop tap.
     *
     * Cleared at every stream-session boundary — [beginStreaming], [resumeStream], [reset],
     * and [endStream] (every reason) — so a pending abort can never suppress Stop on a later stream.
     */
    private var abortRequested = false

    /**
     * Monotonic stream-session counter, bumped at every session start ([beginStreaming],
     * [resumeStream]) and at [reset]. [endStream] latches [endedSession] to it so each session
     * ends through exactly one reason: a second end (late watchdog, abort-failure racing a
     * queued Final) is a structural no-op, and an Int counter — not a boolean — means a stale
     * delayed callback from stream N can never tear down stream N+1.
     */
    private var streamSession = 0

    /** The last session [endStream] ran for; see [streamSession]. */
    private var endedSession = -1

    /**
     * Armed when an abort POST is acked: if the aborted `final` frame doesn't land within
     * [ABORT_FINAL_TIMEOUT_MS], ends the stream via [StreamEndReason.AbortFallback] so a dead
     * SSE socket can't wedge the composer in its streaming state until the 120s SSE stall
     * timeout. Cancelled by [endStream] (any reason) and at every session boundary.
     */
    private var abortWatchdogJob: Job? = null

    private val isSessionEnded get() = endedSession == streamSession

    private val titleFollower = TitleFollower(handle, chatRepository, host, liveReply)

    /** True when the current stream is from an edit, regenerate, or continue operation. */
    var isEditOrRegenerate = false
        private set

    /**
     * The messageId minted for THIS turn's optimistic user-message insert (new send, or the
     * edited sibling on an edit-user turn); null when the turn re-submitted a pre-existing
     * persisted message (regenerate / continue / edit-AI). Consumed by the early-abort un-send:
     * only a message this turn invented may be removed.
     */
    private var currentTurnOptimisticUserMessageId: String? = null

    /**
     * Every optimistic user-message id this ViewModel minted, mapped to the server's id for that
     * message once its SSE `created` frame names it (null until then). The server mints its own
     * id and never adopts the optimistic one. Kept past the turn's session, not reset with it: a
     * reconnect mid-run starts a new session while the optimistic bubble is still the tail.
     */
    private val serverUserMessageIds = mutableMapOf<String, String?>()

    /**
     * The id a queued turn may anchor to when [messageId] is the visible branch tail, or null
     * when the server's id for it is not known yet. The tail of a run this client started is
     * the optimistic user message, an id the server never stored: a queued turn anchored there is
     * dead-lettered `PARENT_NOT_FOUND` when the run ends instead of being sent. A seed handed off
     * from the landing is such a message too; its server id is the attached run's request id.
     */
    fun queueAnchorFor(messageId: String): String? {
        if (messageId in serverUserMessageIds) return serverUserMessageIds[messageId]
        val content = handle.state.content
        return if (messageId == content.pendingResumeUserMessage?.messageId) content.attachedRun?.requestId else messageId
    }

    /**
     * Whether this turn reached the server's `created` milestone. Below that line nothing is
     * persisted — not even the user message — which is what makes a failed send safe to un-send,
     * with one exception: a send the server's middleware refused (see [isTurnProbablySaved]).
     * Above it the user message is *probably* persisted, not certainly: the server emits `created`
     * before building the prompt (memory, MCP config, attachments) and saves the user message only
     * after, so a failure in between ends a created turn that the server never recorded.
     */
    private var currentTurnCreated = false

    /**
     * The server moved this turn under a newer branch tip than the one sent (its start answered a
     * different `parentMessageId`): turns this screen never loaded sit above it, so its Final reloads.
     */
    private var currentTurnReparented = false

    /**
     * The send spec the live run was dispatched with, kept so a reconnect can re-pin the config a
     * human-review pause must be resumed against (a resume's own session boundary drops the pin,
     * and a pause routinely outlives a background/foreground cycle). Null for turns that had no
     * spec — edit / regenerate / continue — and for a run this client only reconnected to, where
     * the live selection is the best available guess. Dropped when the run ends.
     */
    private var currentTurnSpec: QueuedMessage? = null

    /** The skill names a spec-less turn (regenerate / edit) replayed; re-pinned with [currentTurnSpec]. */
    private var currentTurnManualSkills: List<String>? = null

    /**
     * The endpoint whose key this turn was sent with (the agent's provider on the agents endpoint),
     * captured at [beginStreaming]. Names the endpoint of a user-key error the server sent without
     * one. Null for a run this client only reconnected to.
     */
    private var currentTurnKeyEndpoint: String? = null

    /**
     * Resets the streaming-internal session state (buffer, edit flag, traces) and starts the
     * throttled updater. Does NOT touch UI state — callers that already mutate UI state
     * for their send (e.g. the optimistic-insert path) use this; [prepareForStreaming] wraps
     * it with the standard streaming-field reset.
     *
     * [turnSpec] is the send spec this turn is dispatching, and must be the same one handed to
     * `startChat`: a human-review pause is resumed against the config the run was STARTED with,
     * and by the time the pause frame arrives the composer may hold a different model or tool
     * set (a drained queue item never matched it to begin with). Null for edit / regenerate /
     * continue, which build their request from the live selection at this same moment.
     */
    fun beginStreaming(
        isEdit: Boolean,
        optimisticUserMessageId: String? = null,
        turnSpec: QueuedMessage? = null,
        turnManualSkills: List<String>? = null,
    ) {
        isEditOrRegenerate = isEdit
        // A new turn: settle anything the previous one stranded before its records can render
        // against this run. Deliberately not called from resumeStream — that re-enters the SAME
        // turn and its records must survive for the sync frame to rejoin them.
        steeringDelegate.onTurnBoundary()
        queueDelegate.clearServerReply()
        startStreamSession()
        currentTurnSpec = turnSpec
        currentTurnManualSkills = turnManualSkills
        currentTurnKeyEndpoint = handle.state.let { state ->
            val choice = turnSpec?.choice
            keyEndpointOf(choice?.endpoint ?: state.selectedEndpoint, choice?.model ?: state.selectedModel, state.agents)
        }
        // After startStreamSession: its pendingActionDelegate.clear() drops the pin.
        pendingActionDelegate.onTurnStarted(turnSpec, turnManualSkills)
        currentTurnOptimisticUserMessageId = optimisticUserMessageId
        optimisticUserMessageId?.let { serverUserMessageIds[it] = null }
        reattachedAfterCeiling = false
        // Capture the origin account at stream start so a post-switch finalize attributes to it.
        streamOriginAccountId = activeAccountProvider.currentAccountId()
        buffer.clear()
        liveReply.onTurnStarted()
        buffer.startUpdater()
        // A turn this client started leaves nothing paused behind it that the chip could misread.
        handle.settleRunStatus(statusRetry)
    }

    /**
     * Resets streaming-related UI state and the buffer in preparation for a new stream
     * (edit, regenerate, or continue).
     */
    fun prepareForStreaming(
        isEdit: Boolean,
        optimisticUserMessageId: String? = null,
        manualSkills: List<String>? = null,
    ) {
        handle.update {
            content = content.resetLiveReply(isStreaming = true)
            error = null
        }
        beginStreaming(isEdit, optimisticUserMessageId, turnManualSkills = manualSkills)
    }

    /**
     * Cancels any in-flight stream and launches collection of [flow], and ends the session if the
     * flow completes with neither Final nor Error (see [StreamEndReason]).
     *
     * Ordering contract: callers must have called [beginStreaming]/[prepareForStreaming] first
     * (all current callers do) — that is what bumps [streamSession], so a stale [endStream]
     * from the previous stream can no longer touch this one.
     */
    fun launchStream(flow: Flow<StreamEvent>) {
        streamJob?.cancel()
        val session = streamSession
        streamJob = scope.launch {
            collectStreamSafely(flow)
            // Ended with neither Final nor Error: the SSE client's resume found the job gone (a 404 —
            // the run finished while the connection was down). A body that merely closed never gets
            // here: SseClient resumes it itself. The reply is on the server, so reconcile to it.
            // Skipped while a Stop is pending — the abort watchdog owns that ending, and nothing
            // reloads on an abort path. This is the only end for such a flow: a reload after the
            // send would fire exactly when this is skipped (a new chat, with no Room observer yet),
            // racing the save the aborted frame precedes.
            if (isResumeStale(session) || abortRequested || originAccountChanged()) return@launch
            endUnterminatedStream(session, whenGone = StreamEndReason.Reconcile)
        }
    }

    /** Cancels the active stream, stops the updater, and clears the buffer (nav reset / handoff). */
    fun reset() {
        streamJob?.cancel()
        streamJob = null
        titleFollower.stop()
        currentTurnSpec = null
        currentTurnManualSkills = null
        // Hard reset (conversation switch): the previous turn's steer records must not follow the
        // ViewModel into an unrelated conversation.
        steeringDelegate.onTurnBoundary()
        startStreamSession()
        buffer.stopUpdater()
        buffer.clear()
    }

    /**
     * Session boundary: invalidates any pending [endStream] callbacks (watchdog, delayed abort
     * failure) from the previous stream and clears the per-session stop state.
     */
    private fun startStreamSession() {
        streamSession++
        abortWatchdogJob?.cancel()
        abortWatchdogJob = null
        abortRequested = false
        // A pause belongs to the session that announced it. Clearing here keeps a stale card off
        // the new stream; a reconnect into a still-live pause gets it back from the sync frame's
        // `resumeState.pendingAction` (and the status read, which runs after this).
        pendingActionDelegate.clear()
        // Same reasoning for the steer chips: they describe one run's injection queue. A
        // reconnect into a still-live run gets them back from the sync frame's
        // `resumeState.pendingSteers`, which is authoritative.
        steeringDelegate.clear()
        // A resumed stream re-enters without beginStreaming's assignment; never let a previous
        // turn's optimistic id leak into it (the un-send would remove the wrong message).
        currentTurnOptimisticUserMessageId = null
        currentTurnCreated = false
        currentTurnReparented = false
        currentTurnKeyEndpoint = null
        retryCeiling = null
        // The next resume's sync frame names its own reply.
        if (handle.state.content.resumedReplyId != null || handle.state.content.startRefusal != null) {
            handle.update { content = content.copy(resumedReplyId = null, startRefusal = null) }
        }
    }

    private suspend fun collectStreamSafely(stream: Flow<StreamEvent>) {
        suspendRunCatching {
            stream.collect { event -> handleStreamEvent(event) }
        }.onFailure { e ->
            Logger.e(e) { "Stream collection failed" }
            // Classify rather than surfacing `e.message`: this stream is collected directly, not
            // through safeApiCall, and Ktor builds its messages out of the request URL — a gateway
            // redirect would put its `meta=` JWT in the error banner. The kind also drives
            // isNetwork, which is what arms the connectivity observer that resumes the stream.
            val safe = e.toSafeError()
            // A start POST refused for MCP authentication says which of two different repairs
            // applies; the prose under `error` does not. A project chat's start can fail the same
            // way (files changed mid-start, or the project gone).
            val mcpAuthMarker = (e as? ApiException)?.let { StreamErrorType.startFailureMarker(it.body, it.statusCode) }
            val refusal = (e as? ApiException)?.chatRefusalText
            endStream(
                StreamEndReason.StreamError(
                    refusalErrorMarker(e) ?: contentFilterNotice(e, safe.message) ?: mcpAuthMarker
                        ?: safe.message ?: "Chat request failed",
                    isNetwork = safe.kind == FailureKind.Network,
                    refusedByServer = refusal != null,
                    showInThread = mcpAuthMarker == StreamErrorType.AGENT_NOT_FOUND.marker,
                ),
            )
            if (isSpecRefusal(refusal)) host.surfaceSpecRefusal()
            if (mcpAuthMarker == StreamErrorType.AGENT_NOT_FOUND.marker) host.forgetStaleAgents()
        }
    }

    private fun handleStreamEvent(event: StreamEvent) {
        // In comparison mode the delegate fans streaming deltas/tool-calls into the dual
        // panes; if it consumed the event, skip the single-stream handling below.
        if (comparisonDelegate.routeEvent(event)) return
        when (event) {
            is StreamEvent.Created -> handleCreated(event)
            is StreamEvent.ContentDelta -> buffer.appendText(event.chunk)
            is StreamEvent.ThinkingDelta -> buffer.appendThinking(event.chunk)
            is StreamEvent.Final -> {
                // Reclaimed here, outside handleFinal, so none of its early returns can skip it.
                // Promoted steers first: the server runs those, so no re-home may touch them.
                steeringDelegate.adoptPromoted(event.promotedSteers)
                if (event.aborted) {
                    steeringDelegate.reclaimAborted(event.pendingSteers)
                } else {
                    steeringDelegate.reclaim(event.pendingSteers)
                }
                handleFinal(event)
            }
            is StreamEvent.Error -> {
                // A reconciliation is not a failure — the saved reply is sitting on the server
                // and the reload below fetches it — so it must not reach the user as an error.
                if (event.code == StreamErrorCodes.GENERATION_RECONCILE) {
                    endStream(StreamEndReason.Reconcile)
                } else if (event.code == StreamErrorCodes.RETRY_EXHAUSTED ||
                    event.code == StreamErrorCodes.STATUS_RETRY_EXHAUSTED
                ) {
                    // Not an end: the flow completes right after, and its completion asks the
                    // server what became of the run. See StreamEndReason.
                    retryCeiling = RetryCeiling(
                        message = event.message,
                        networkWhenUnreachable = event.code == StreamErrorCodes.RETRY_EXHAUSTED,
                    )
                } else {
                    completionDelegate.stampReply(event.conversation, streamOriginAccountId)
                    endStream(StreamEndReason.StreamError(event.message, event.isNetworkError))
                }
            }
            is StreamEvent.Sync -> {
                networkRecovery.disarm()
                buffer.replaceFrom(event.aggregatedContent)
                liveReply.apply(event)
                buffer.flush()
            }
            is StreamEvent.Step -> { /* no-op */ }
            is StreamEvent.PendingActionRequested -> {
                // The run stopped and is waiting on the user. Deliberately no state change to
                // isStreaming: the stream is still open and still ours, so tearing down here
                // would orphan the run server-side (it stays paused until it expires) and drop
                // the continuation when the user does decide. The chat surface distinguishes
                // "waiting on you" from "waiting on the model" via `pendingAction`, not
                // `isStreaming`.
                pendingActionDelegate.onPendingAction(event.pendingAction)
            }
            is StreamEvent.SteerApplied -> {
                // Keep the injected steer visible in the live reply at its arrival position while
                // retiring its pending chip above the composer.
                val steerText = event.text?.takeIf { it.isNotBlank() }
                    ?: steeringDelegate.textFor(event.steerId, event.clientSteerId)
                if (steerText != null) {
                    buffer.appendSteer(event.steerId, steerText)
                    buffer.flush()
                }
                steeringDelegate.onSteerApplied(event.steerId, event.quotes, event.clientSteerId)
            }
            is StreamEvent.PendingSteersSynced -> {
                steeringDelegate.onPendingSteersSynced(event.pendingSteers)
            }
            is StreamEvent.ToolCallStart -> {
                buffer.appendToolCall(event.toolCallId)
                buffer.flush()
                liveReply.apply(event)
            }
            // ArtifactVersion is answered by the chat repository, below every screen that follows the run.
            is StreamEvent.ArtifactVersion, is StreamEvent.Retrying,
            is StreamEvent.ToolCallComplete,
            is StreamEvent.ToolCallClosed,
            is StreamEvent.ToolCallAuthRequired,
            is StreamEvent.ToolCallPreparation,
            is StreamEvent.ToolCallArgs,
            is StreamEvent.SandboxStarting,
            is StreamEvent.PtcToolCall,
            is StreamEvent.AttachmentCreated,
            is StreamEvent.SubagentUpdate,
            is StreamEvent.TitleUpdate,
            is StreamEvent.ContextUsageUpdate,
            is StreamEvent.TokenUsageUpdate,
            is StreamEvent.UsageBackfill,
            is StreamEvent.SummaryDelta,
            is StreamEvent.ContextSummary,
            -> liveReply.apply(event)
        }
    }

    private fun handleCreated(event: StreamEvent.Created) {
        // Past this milestone a later failure must NOT un-send the turn outright: the server has
        // usually persisted it. See currentTurnCreated for the exception.
        currentTurnCreated = true
        // The start POST's synthetic frame carries no message; only the server's own frame does.
        val optimisticId = currentTurnOptimisticUserMessageId
        if (optimisticId != null && event.messageId.isNotEmpty()) serverUserMessageIds[optimisticId] = event.messageId
        if (event.messageId.isEmpty() && event.parentMessageId.isNotEmpty()) currentTurnReparented = true
        networkRecovery.disarm()
        // Read before the id lands: a forced-temporary new chat is temporary only while it has no
        // id (ChatUiState.isTemporaryChat), so the flag is latched into the slice here.
        val temporary = handle.state.isTemporaryChat
        val marksTurn = event.privacyRevision != null || event.manualSkills != null || event.alwaysAppliedSkills != null
        val createdTurnId = currentTurnOptimisticUserMessageId.takeIf { marksTurn }
        handle.update {
            conversation = conversation.copy(conversationId = event.conversationId, isTemporaryChat = temporary)
            if (content.retryInfo != null) {
                content = content.copy(retryInfo = null)
            }
            // What the server resolved for the live turn: its private details hidden from the model,
            // the skills it applied. In memory only, node for node: no Room write, no path rebuild,
            // so the streaming anchor stands.
            if (createdTurnId != null) {
                content = content.withCreatedTurn(createdTurnId, event)
            }
            // A run this screen attached to is placed by the shape the server states for it.
            if (content.attachedRun != null) content = content.placedBy(event)
        }
        // The conversation now has an id to key the resume pin by. A brand-new chat had none at
        // turn start, and it is precisely that chat which hands off to a different ViewModel
        // before its first human-review pause arrives.
        pendingActionDelegate.onConversationIdResolved(event.conversationId)
        pendingActionDelegate.onGenerationEpoch(event.generationCreatedAt)
        titleFollower.follow(event.conversationId)
        completionDelegate.onConversationCreated(event.conversationId, host.isNewConversation, streamOriginAccountId)
    }

    private fun handleFinal(rawEvent: StreamEvent.Final) {
        // The session already ended through another reason (e.g. a failed-abort AbortFallback
        // latched while this Final sat in the dispatcher queue) — a second finalize would
        // double-apply state and queue policy.
        if (isSessionEnded) return
        // A stopped turn arrives as an ordinary `final` frame flagged `aborted` — read it off
        // the event rather than off local stop state, so an abort issued from another client on
        // the same conversation is treated identically.
        val aborted = rawEvent.aborted
        // Note: the frame's `pendingSteers` were already claimed by the caller, outside this
        // function, so the early returns below cannot skip the hand-over.
        // Flush the tail of the buffer before it is read below; endStream repeats this
        // idempotently at the end.
        buffer.stopUpdater()
        liveReply.onStreamEnded(rawEvent.resolvedResponseMessage()?.attachments.orEmpty())
        // Early abort: the Stop landed before the server's `created` milestone, so NOTHING was
        // persisted — not even the user message. Un-send the turn (remove the optimistic bubble,
        // hand its text back to the composer, or a drained queue item back to the queue head)
        // instead of finalizing: any bubble kept here would
        // be silently dropped by the next sync. Mirrors the web client's early-abort handling.
        // No completionDelegate.onFinal — there is no conversation save, cache, title, or TTS
        // for a turn that never existed.
        if (aborted && rawEvent.earlyAbort) {
            liveReply.onFinal(responseId = null)
            host.unsendTurn(currentTurnOptimisticUserMessageId, currentTurnSpec?.attachments.orEmpty())
            endStream(StreamEndReason.Finalized(aborted = true))
            return
        }
        // Make the aborted frame agree with what the server persisted — rebuild the missing
        // `text` for a persisted response, DROP a response the server never saved — once, here,
        // before anything renders or caches it. See applyAbortContract.
        val event = if (aborted) rawEvent.applyAbortContract() else rawEvent
        // Before anything below clears isStreaming: the usage hand-over to the reply must land
        // no later than the reply itself, or Totals counts the run twice for an emission.
        liveReply.onFinal((event.responseMessage ?: event.message)?.messageId)
        val isComparison = handle.state.comparisonState.isEnabled
        val conversationId = handle.state.conversationId
            ?: event.conversation?.conversationId
        val completedResponseText = if (isComparison) comparisonDelegate.primaryAnswerText() else buffer.currentText
        // Never auto-read a reply the user just cut off.
        val shouldAutoRead = !isEditOrRegenerate && !aborted
        // Make sure the resolved conversation id is in state for the completion handlers.
        if (conversationId != null) {
            handle.update { conversation = conversation.copy(conversationId = conversationId) }
        }
        if (isComparison) {
            // Comparison panes draw the lanes' text, which onFinal freezes, so the single-stream
            // fields are cleared here rather than folded into finalizeChatDisplay.
            handle.update { content = content.resetLiveReply(isStreaming = false) }
            comparisonDelegate.onFinal(event.responseMessage ?: event.message)
        }
        // Non-comparison chats fold the streaming-clear into finalizeChatDisplay (atomic
        // bubble→message swap; see SendCompletionDelegate.onFinal).
        completionDelegate.onFinal(
            event = event,
            conversationId = conversationId,
            completedResponseText = completedResponseText,
            shouldAutoRead = shouldAutoRead,
            isNewConversation = host.isNewConversation,
            isHandedOffNewChat = host.isHandedOffNewChat,
            isComparison = isComparison,
            originAccount = streamOriginAccountId,
            aborted = aborted,
            optimisticUserMessageId = currentTurnOptimisticUserMessageId,
        )
        // Fallback for degenerate finals: a non-comparison stream that ends with no
        // conversation id (and thus nothing to finalize) never reaches finalizeChatDisplay,
        // so its streaming fields would otherwise stay set. No-op once the in-memory
        // finalize (normal/temp) or the comparison branch above has already cleared them.
        if (handle.state.isStreaming) {
            handle.update { content = content.resetLiveReply(isStreaming = false) }
        }
        // The turns the server put this one under are not on screen yet.
        if (currentTurnReparented && !aborted && conversationId != null) host.reloadConversation(conversationId)
        // Must be the LAST statement: the drain inside endStream sends the next queued item,
        // and doSendWithSpec silently no-ops while isStreaming is still true — so the finalize
        // above has to have cleared it first. A manual compaction that failed holds the queue as
        // a stop does.
        endStream(StreamEndReason.Finalized(aborted || Compaction.endedWithoutSummary(event.resolvedResponseMessage()?.content)))
    }

    /**
     * Asks the server to stop the in-flight turn, then lets the stream end itself.
     *
     * The abort POST only acks (`{ success, aborted }`) — it does NOT carry the turn. The server
     * ends the run by emitting a normal `final` frame, flagged `aborted`, over the SSE stream we
     * are already collecting, and that frame carries the partial's content parts. So the whole
     * job here is to ask and then get out of the way: [handleFinal] finalizes it through the
     * ordinary completion path (atomic bubble→message swap, id reconciliation), with the
     * stop-specific behavior keyed off the frame's own `aborted` flag.
     *
     * **Do not cancel [streamJob] here.** That was the original bug: killing the collector
     * discarded the very frame that carries the partial, leaving nothing to show and forcing a
     * refetch that raced the server's asynchronous persistence — which is why the stopped reply
     * vanished and only reappeared after enough time had passed elsewhere. The only local stop
     * left is `endStream(AbortFallback)`, for when the abort POST fails or the frame never
     * arrives (watchdog).
     *
     * Works even before the `created` milestone assigns a conversation id: the abort route falls
     * back to one of the caller's active jobs when no id resolves, so the request goes out with a
     * null key rather than silently doing nothing.
     *
     * Caveat with concurrent jobs: the server's fallback picks the *oldest* active job (the store
     * iterates in insertion order and takes the first), not the newest, and [ChatAbortResponse]
     * discards the `aborted` id the route returns — so the client cannot tell which job it hit. If
     * a second stream is live server-side (e.g. one left running in the background), a null-key Stop
     * can abort the wrong one; the still-running local stream then only stops when its watchdog
     * fires. This is a known gap, tracked for a follow-up, not a guarantee.
     */
    fun stopGeneration() {
        // Nothing to stop: no live collector and no streaming state (a dead screen's Stop must
        // not abort-by-fallback some other conversation's job).
        if (streamJob?.isActive != true && !handle.state.isStreaming) return
        // Re-entry guard: the stream keeps running (and isStreaming stays true) until the
        // aborted final lands, so isStreaming can't distinguish a second tap from a first.
        if (abortRequested) return
        abortRequested = true
        // Pin the session so the delayed failure/watchdog callbacks below can never tear down
        // a stream that started after this Stop.
        val session = streamSession
        // Read now: endStream clears it.
        val epoch = pendingActionDelegate.generationEpoch
        // A manual stop usually means "wait" — hold the queue instead of firing the next item.
        // Re-asserted in endStream, since anything queued between here and the final frame
        // arrives after this pause() has already no-opped on an empty queue.
        queueDelegate.pause()
        val unanswered = !currentTurnCreated
        scope.launch {
            val abortResult = chatRepository.abortChat(
                streamId = handle.state.conversationId,
                // SECURITY: temp-chat data-at-rest guard — without this the partial the abort
                // route persists gets no expiry. See ChatAbortRequest.isTemporary.
                isTemporary = handle.state.isTemporaryChat,
                generationCreatedAt = epoch,
                // The ack hands back the steers the stopped run never injected — the only report
                // for this ending. Claimed inside the call so it cannot be skipped.
                claimSteers = steeringDelegate::reclaimAborted,
            ).orUnansweredAbort(unanswered, chatRepository, handle.state, steeringDelegate, queueDelegate)
            // RUN_REPLACED: the stopped run had already ended and the server left the newer run
            // alone; the ended run's own Final settles the turn, with the watchdog as backstop.
            if (abortResult is Result.Error && !abortResult.isRunReplaced()) {
                Logger.w(abortResult.exception) { "Failed to abort chat: ${abortResult.message}" }
                // The server never accepted the abort (404 job-not-found, offline, legacy backend
                // with no such route), so no aborted final is coming and the stream would hang in
                // its streaming state. Stop it locally instead.
                endStream(StreamEndReason.AbortFallback, session)
            } else {
                armAbortWatchdog(session)
            }
        }
    }

    /**
     * The abort was acked, so the aborted final *should* arrive within a beat — but the SSE
     * socket can be silently dead (cell handoff, NAT timeout). Without this, `isStreaming`
     * stays true and [abortRequested] suppresses every further Stop tap until the 120s SSE
     * stall timeout. See [abortWatchdogJob].
     */
    private fun armAbortWatchdog(session: Int) {
        // A delayed abort ack can arrive after its stream ended or after a newer stream started
        // (its own boundary already re-armed). Arming here would cancel the newer stream's live
        // watchdog and bind this one to a dead session — leaving the newer stream unguarded.
        if (session != streamSession || endedSession == session) return
        abortWatchdogJob?.cancel()
        abortWatchdogJob = scope.launch {
            delay(ABORT_FINAL_TIMEOUT_MS)
            Logger.w { "Aborted final never arrived; stopping the stream locally" }
            endStream(StreamEndReason.AbortFallback, session)
        }
    }

    /**
     * Whether the failed turn's user message may be on the server, so the reload — not an
     * un-send — decides where its text goes.
     *
     * Past `created`, probably. Before it, only a refusal on an existing conversation: denyRequest
     * saves the user message and the error reply (a temporary chat's flagged temporary) whenever
     * the request named a conversation and a real parent, so the thread keeps the refused message
     * under its error, as the web does, instead of the text landing in the composer as well.
     */
    private fun isTurnProbablySaved(reason: StreamEndReason.StreamError): Boolean =
        currentTurnCreated || (reason.refusedByServer && handle.state.conversationId != null)

    /**
     * The stream-termination chokepoint for every *event-driven* end — clean or aborted Final,
     * error, failed abort, watchdog, resume-found-expired — so teardown steps can't drift apart
     * per exit path again. A flow that ends with neither Final nor Error comes here too, from
     * [launchStream] and [resumeStream] (see [StreamEndReason]); keep new teardown here.
     *
     * Latched per session: runs at most once for [session], and never for a stale session
     * (see [streamSession]). [StreamEndReason.Finalized] deliberately writes no state — the
     * atomic finalize in `finalizeChatDisplay` (and handleFinal's degenerate fallback) owns
     * that, preserving the no-completion-flash invariant (#169).
     */
    private fun endStream(reason: StreamEndReason, session: Int = streamSession) {
        if (session != streamSession) return
        if (endedSession == session) return
        endedSession = session
        abortWatchdogJob?.cancel()
        abortWatchdogJob = null
        abortRequested = false
        titleFollower.stop()
        // The run is over: its spec must not be re-pinned onto a later reconnect that finds some
        // other run (started elsewhere) still active on this conversation. Its files were cleared
        // from the composer at send, so an un-send below hands back this copy.
        val turnFiles = currentTurnSpec?.attachments.orEmpty()
        currentTurnSpec = null
        currentTurnManualSkills = null
        // Whatever ended the run usually made any human-review pause unresolvable (the job is
        // gone, so a resume can only 409) — with ONE exception: a network StreamError says
        // nothing about the server-side run, which stays parked on its pause until it expires.
        // Clearing there would discard a pause that is still perfectly resolvable, along with
        // whatever the user had typed into it, and attemptNetworkRecovery re-attaches moments
        // later to find the same pause waiting.
        val keepPause = reason is StreamEndReason.StreamError && reason.isNetwork
        // Captured before the clear below wipes it: the drain needs the ENDING run's epoch to
        // tell whether a server admission already claimed this boundary.
        val endedGenerationCreatedAt = pendingActionDelegate.generationEpoch
        if (!keepPause) pendingActionDelegate.clear()
        // Steers the ended run never injected. A `Finalized` frame reports them authoritatively
        // and handleFinal has already re-homed them; every other ending carries no report at all,
        // so the text held locally is re-homed here or it is lost. Converting on Finalized too
        // would double-send any steer whose applied event this client happened to miss.
        if (reason !is StreamEndReason.Finalized) steeringDelegate.reclaimLocalChips()
        // A Final attributed the run's usage to its reply. Any other ending leaves no reply to
        // attribute it to, except a network error, after which the run re-attaches and goes on.
        if (reason !is StreamEndReason.Finalized && !keepPause) liveReply.discardPendingUsage()
        steeringDelegate.clear()
        // Before the branch, so every ending retires it: a compaction that errors, is stopped or
        // has its resume expire would otherwise leave the action labelled "Compacting…" forever.
        // The Finalized path also clears it inside finalizeChatDisplay's atomic update, which is
        // what keeps the label and the settled message appearing in one emission.
        if (handle.state.content.compactionPending) {
            handle.update { content = content.copy(isCompacting = false, compactionQueued = false) }
        }
        when (reason) {
            is StreamEndReason.Finalized -> {
                buffer.stopUpdater()
                if (reason.aborted) {
                    // A stopped turn must not auto-drain. Re-assert the hold rather than merely
                    // skipping the drain: stopGeneration's pause() fired before the abort
                    // round-trip completed and no-ops on an empty queue, so a follow-up typed
                    // while the turn was winding down would otherwise sit with no drain trigger
                    // and no "Send queued" affordance (which renders only for a paused queue).
                    queueDelegate.pause()
                } else {
                    // Reply finished cleanly: fire the next queued follow-up (if any, and not
                    // paused). isStreaming is already false here, so the next send respects the
                    // no-Room-write-while-streaming invariant.
                    queueDelegate.drainNext(endedGenerationCreatedAt = endedGenerationCreatedAt)
                }
            }
            is StreamEndReason.StreamError -> {
                buffer.stopUpdater()
                // Track network errors so auto-reconnect can kick in when connectivity returns.
                if (reason.isNetwork) networkRecovery.arm() else networkRecovery.disarm()
                // A typed user-provided-key error surfaces as a snackbar with a Settings CTA
                // instead of the generic error banner (no double-surfacing).
                // Most key errors arrive without an endpoint; the turn's own names it.
                val keyError = parseUserKeyError(reason.message, fallbackEndpoint = currentTurnKeyEndpoint)
                val probablySaved = isTurnProbablySaved(reason)
                // A turn that may be saved (see isTurnProbablySaved) may or may not have its user
                // message on the server, and the reload below drops the optimistic bubble either
                // way, so the reload decides: no server copy means the text goes back to the
                // composer. Not on a network error — the run may still be alive server-side, and
                // the connectivity observer re-attaches to it.
                val unsavedTurn = currentTurnOptimisticUserMessageId
                    ?.takeIf { probablySaved && !reason.isNetwork }
                    ?.let { id -> handle.state.messages.firstOrNull { it.messageId == id } }
                // Any other turn is un-sent and its text handed back to the composer (a drained queue
                // item goes back to the queue head instead), exactly as an early abort does, rather
                // than stranded: the optimistic bubble is invisible on a
                // new chat anyway (screenState stays LANDING until `created`) and on an existing
                // conversation the reload below rebuilds the path without it. Either way the user's
                // typed text simply disappeared, with nothing to retry from. Null id means the turn
                // re-submitted a persisted message (regenerate / continue / edit-AI) — never remove
                // those.
                host.unsendUnlessSaved(currentTurnOptimisticUserMessageId, probablySaved, turnFiles)
                // Preserve partial content so users can read/copy what was received.
                handle.update {
                    content = content.resetLiveReply(false, buffer.currentText, buffer.currentThinking)
                        .copy(retryInfo = null, startRefusal = reason.threadError(handle.state.conversationId))
                    // A typed server error becomes a marker the UI localizes; anything
                    // unrecognized keeps the server's own text, which is the existing behaviour.
                    // Without this the payload itself is what reaches the user — a raw
                    // `{"type":"resource_recovery_required", …}` where a sentence telling them to
                    // reattach their files belongs.
                    // A key error or a thread error shows on its own; writing null here would clear
                    // every queued notice.
                    reason.sharedNotice(keyErrorShown = keyError != null, threadError = content.startRefusal)?.let { error = it }
                }
                comparisonDelegate.endStreaming()
                // Don't auto-drain into a failed turn — hold the queue for the user.
                queueDelegate.pause()
                if (keyError != null) host.emitUserKeyError(keyError)
                // If the server already created a conversation, fetch whatever it persisted.
                handle.state.conversationId?.let { conversationId ->
                    if (unsavedTurn != null) {
                        host.reloadRestoringUnsaved(conversationId, unsavedTurn, turnFiles)
                    } else {
                        host.reloadConversation(conversationId)
                    }
                }
            }
            is StreamEndReason.AbortFallback, is StreamEndReason.ResumeFailed -> {
                streamJob?.cancel()
                buffer.stopUpdater()
                if (handle.state.isStreaming) {
                    handle.update {
                        content = content.resetLiveReply(false, buffer.currentText, buffer.currentThinking)
                            .copy(retryInfo = null)
                            .withResumedReplyShown()
                    }
                }
                // Keep the partial panes too — same intent as preserving streamingContent above.
                comparisonDelegate.endStreaming(clearContent = false)
                // After the reset above, which it would skip by clearing isStreaming, and before
                // pause(), which holds a drained item only once it is back in the queue.
                host.unsendUnlessSaved(currentTurnOptimisticUserMessageId, currentTurnCreated, turnFiles)
                queueDelegate.pause()
                // NO reload — see the reason's KDoc: a refetch here races the server's
                // post-frame persistence and can lose both halves of the turn.
            }
            is StreamEndReason.Reconcile -> {
                streamJob?.cancel()
                buffer.stopUpdater()
                // Clear the partial rather than preserving it: unlike the abort paths, the
                // authoritative reply IS on the server, and the reload below is about to render
                // it. Keeping the partial would double it — once as stale streaming text, once
                // as the fetched message.
                handle.update {
                    // Deliberately does NOT set `error`. See StreamEndReason.Reconcile.
                    content = content.resetLiveReply(isStreaming = false).copy(retryInfo = null)
                }
                comparisonDelegate.endStreaming(clearContent = true)
                queueDelegate.pause()
                host.reloadAfter(reason, handle.state.conversationId, streamOriginAccountId)
            }
            is StreamEndReason.ResumeExpired -> {
                streamJob?.cancel()
                buffer.stopUpdater()
                handle.clearExpiredRun(reason, currentTurnOptimisticUserMessageId, serverUserMessageIds)
                comparisonDelegate.endStreaming(clearContent = true)
                queueDelegate.settleAfterExpiry(reason, endedGenerationCreatedAt)
                // Safe here, unlike the abort paths: "expired" means the job completed and was
                // cleaned up in the past — the resume gesture arrives at human latency, well
                // clear of the emit-then-persist window.
                host.reloadAfter(reason, handle.state.conversationId, streamOriginAccountId)
            }
        }
    }

    /** Returns whether a live reply was detached: the run goes on server-side with no one following it. */
    fun onPause(): Boolean {
        wasStreaming = handle.state.isStreaming
        if (!wasStreaming) return false
        // A Stop is in flight: the collector is carrying the aborted final that holds the
        // partial, the ViewModel scope survives backgrounding, and the watchdog is armed.
        // Cancelling here would discard the frame — the stopped reply would come back blank
        // (the exact bug this design exists to fix).
        if (abortRequested) return false
        // Normal streaming: detach as before (SSE over a backgrounded socket is unreliable);
        // onResume reconciles via the server-side stream status.
        streamJob?.cancel()
        titleFollower.stop()
        buffer.stopUpdater()
        return true
    }

    fun onResume() {
        if (!wasStreaming) return
        wasStreaming = false
        // The session ended while backgrounded (the aborted final landed in the still-live
        // collector, or an error tore down): state is already finalized — touch nothing.
        if (isSessionEnded) return
        // A Stop is pending: defer to the abort machinery (watchdog → AbortFallback), which
        // preserves the partial. Never drive resume/expire here — ResumeExpired would wipe it.
        // (Broader than a live-collector check: after onPause the collector may be dead, but the
        // abort still owns teardown.)
        if (abortRequested) return
        val conversationId = handle.state.conversationId ?: return
        // Pin the session across the status suspension, exactly as stopGeneration does: a
        // concurrent resume/stop can bump or end the session while checkStreamStatus is in flight,
        // and a stale ResumeExpired must not wipe the newer stream's partial.
        val session = streamSession
        scope.launch {
            suspendRunCatching {
                val status = chatRepository.runStatus(conversationId, steeringDelegate, queueDelegate)
                // A concurrent resume advanced the session (or it ended) while we were suspended:
                // bail rather than redundantly restart or wipe the now-current stream.
                if (isResumeStale(session)) return@launch
                // A Stop landed during the check: hand off to the abort machinery as above.
                if (abortRequested) return@launch
                if (status.active) {
                    // Same evidence as in resumeActiveStreamIfNeeded, and needed on every attach
                    // path rather than one: a live server run proves each boundary before it is
                    // closed, and this path is one of the two that recover a run which ended with
                    // NO `Final` — exactly the ending the admission fence cannot retire itself.
                    status.createdAt?.let(queueDelegate::retireAdmissionsBefore)
                    handle.update { content = content.attachedTo(status) }
                    attachToRun(conversationId)
                    pendingActionDelegate.applyStatus(status)
                } else {
                    // Server confirms the job is gone: safe to wipe and reload (past the persist race).
                    endStream(status.expiredEnd(), session)
                }
            }.onFailure { e ->
                Logger.e(e) { "Could not resume stream" }
                if (isResumeStale(session) || abortRequested) return@launch
                // A transient status-check failure is NOT proof the stream ended — preserve the
                // partial and do not reload (contrast the status==inactive branch above).
                endStream(StreamEndReason.ResumeFailed, session)
            }
        }
    }

    /** A launched resume decision is stale once a newer stream started or this session ended. */
    private fun isResumeStale(session: Int) = streamSession != session || isSessionEnded

    /**
     * Shared resume logic: clears the buffer, starts the updater, and launches
     * stream collection. Caller is responsible for setting any UI state fields
     * (e.g. isStreaming, error) before calling this.
     */
    private fun resumeStream(conversationId: String) {
        // Re-capture the origin: a resumed/reconnected stream finalizes under whoever is active now
        // (you can only resume your own conversation), so its writes attribute to that account.
        streamOriginAccountId = activeAccountProvider.currentAccountId()
        startStreamSession()
        // Same run, new session: restore the pin the session boundary just dropped, so a pause
        // that survives a reconnect still resumes against the config the run was started with.
        pendingActionDelegate.onTurnStarted(currentTurnSpec, currentTurnManualSkills)
        buffer.clear()
        buffer.startUpdater()
        streamJob?.cancel()
        val session = streamSession
        streamJob = scope.launch {
            collectStreamSafely(chatRepository.resumeStream(conversationId))
            // A resumed stream can complete with NEITHER Final NOR Error — a 404 on the stream GET
            // when the job was cleaned up between the status read and the subscribe (a body that
            // merely closes is resumed by SseClient instead). endStream never runs on those, so
            // without this the run's steer records and any pause stay live forever, and the cursor
            // never stops.
            if (isResumeStale(session) || originAccountChanged()) return@launch
            endUnterminatedStream(session, whenGone = StreamEndReason.ResumeExpired())
        }
    }

    /**
     * Attaches to a run this client did not just start or re-attach to at a ceiling: opening a
     * conversation with a live run (including the handed-off new chat and a server-admitted queued
     * turn), coming back to the foreground, or the network returning. Every such attach is a fresh
     * start for the ceiling's single re-attach — the flag is otherwise reset only by
     * [beginStreaming], so without this a run attached this way would inherit a previous turn's
     * spent re-attach and its first ceiling would end in an error instead of resuming. Not used by the ceiling's own
     * re-attach, which is what the flag bounds.
     */
    private fun attachToRun(conversationId: String) {
        reattachedAfterCeiling = false
        resumeStream(conversationId)
        titleFollower.follow(conversationId)
    }

    /**
     * The account switched since this stream started. `SseClient` stops reconnecting on a switch
     * and completes the flow, and nothing may end it with a reload: the outgoing account's
     * conversation would be read with the incoming account's credentials.
     */
    private fun originAccountChanged(): Boolean {
        val origin = streamOriginAccountId ?: return false
        return activeAccountProvider.currentAccountId() != origin
    }

    /**
     * Ends a flow that completed with neither Final nor Error: as [whenGone] when its resume found
     * the job gone, or by the run's status when the retry ladder ran out first.
     */
    private fun endUnterminatedStream(session: Int, whenGone: StreamEndReason) {
        val ceiling = retryCeiling
        retryCeiling = null
        if (ceiling == null) endStream(whenGone, session) else adjudicateRetryCeiling(ceiling, session, whenGone)
    }

    /**
     * The retry ladder ran out, which says nothing about the run: with no heartbeat upstream, a live
     * run behind an idle-timing proxy exhausts it while the device is online, and a "check your
     * network" banner there is both wrong and a dead end — the connectivity observer never fires
     * on a network that never went away. So ask, as upstream does at its ceiling: resume a run that
     * is active, end one that is not as [whenGone] (the refetch, no banner), and report a network
     * error only when the status read fails too.
     */
    private fun adjudicateRetryCeiling(ceiling: RetryCeiling, session: Int, whenGone: StreamEndReason) {
        val message = ceiling.message
        val unreachable = StreamEndReason.StreamError(message, isNetwork = ceiling.networkWhenUnreachable)
        val conversationId = handle.state.conversationId
        if (conversationId == null) {
            endStream(unreachable, session)
            return
        }
        scope.launch {
            val status = suspendRunCatching {
                chatRepository.runStatus(conversationId, steeringDelegate, queueDelegate)
            }.getOrElse { e ->
                Logger.w(e) { "Retry ceiling: could not check stream status" }
                null
            }
            // The read can take seconds: an account switch in that window must not reload or resume
            // the outgoing account's conversation with the incoming account's credentials.
            if (isResumeStale(session) || abortRequested || originAccountChanged()) return@launch
            when {
                // The status read failed too. After the transport ladder that is a real connectivity
                // failure, which the observer recovers once the network returns; after a persistent
                // HTTP status it is that status error, shown as is.
                status == null -> endStream(unreachable, session)
                !status.active -> endStream(if (whenGone is StreamEndReason.ResumeExpired) status.expiredEnd() else whenGone, session)
                // Already re-attached once this turn and still no connection reaches it.
                reattachedAfterCeiling -> endStream(StreamEndReason.StreamError(message, isNetwork = false), session)
                else -> {
                    reattachedAfterCeiling = true
                    status.createdAt?.let(queueDelegate::retireAdmissionsBefore)
                    handle.update { content = content.attachedTo(status) }
                    resumeStream(conversationId)
                    pendingActionDelegate.applyStatus(status)
                }
            }
        }
    }

    /**
     * Attaches to a run the SERVER started — it admitted a queued turn while this client sat idle.
     *
     * [onResume] cannot serve this: it is gated on `wasStreaming`, and by definition this client
     * was not. Queued turns have no push channel either, so without this the user's follow-up runs
     * to completion with nothing on screen until the conversation is reopened.
     *
     * Returns whether the attach was taken up. A refusal has to be reported, not swallowed: the
     * caller announces each owed turn exactly once and the admitted row leaves the queue as soon
     * as the poll sees it, so an announcement made into a refusal is the last one that turn will
     * ever get.
     */
    fun attachToServerStartedRun(): Boolean {
        if (handle.state.isStreaming) return false
        val conversationId = handle.state.conversationId ?: return false
        // A turn the server admitted can finish inside one poll interval, and then there is no run
        // left to attach to. Its messages are on the server either way, so load them.
        attachWithRetry(conversationId, onInactive = { host.reloadConversation(conversationId) })
        return true
    }

    /**
     * The attach when a conversation opens. A status check that fails is asked again on
     * [statusRetry]'s backoff, unless the server answered it (a 4xx, such as a server without the
     * status route): asking again would get the same answer.
     */
    fun resumeOnOpen(conversationId: String, onAttached: () -> Unit = {}) =
        resumeActiveStreamIfNeeded(conversationId, { host.reloadMissedReply(handle.state, conversationId) }, onAttached)

    /**
     * A server-started attach is announced once, so a status check that fails is retried rather
     * than dropped; after the last attempt the conversation is reloaded as if the run had finished,
     * and the status is asked again on [statusRetry]'s backoff so the Stopped chip can still settle.
     * The ladder stands in for that backoff while it runs: both would ask at once.
     */
    private fun attachWithRetry(
        conversationId: String,
        attemptsLeft: Int = ATTACH_ATTEMPTS,
        onInactive: () -> Unit = {},
    ) {
        resumeActiveStreamIfNeeded(conversationId, onInactive = onInactive) {
            scope.launch {
                if (attemptsLeft > 1) delay(ATTACH_RETRY_DELAY_MS)
                if (handle.state.isStreaming || handle.state.conversationId != conversationId) return@launch
                if (attemptsLeft > 1) {
                    attachWithRetry(conversationId, attemptsLeft - 1, onInactive)
                } else {
                    host.reloadConversation(conversationId)
                    if (!handle.state.runStatusSettled) statusRetry.schedule()
                }
            }
        }
    }

    fun resumeActiveStreamIfNeeded(
        conversationId: String,
        onInactive: () -> Unit = {},
        onAttached: () -> Unit = {},
        // Unsettled, the Stopped chip stays off a reply that may be paused for approval.
        onFailed: (Throwable) -> Unit = { e ->
            val refused = e is ApiException && e.statusCode in CLIENT_ERRORS
            if (!refused && !handle.state.runStatusSettled) statusRetry.schedule()
        },
    ) {
        // Sibling of onResume (runs on conversation open); apply the same hardening so the two
        // can't race into two resumes, and a pending Stop is never overridden by a restart.
        if (abortRequested) {
            // A Stop is pending, so this client has a run going: nothing paused for the chip to misread.
            handle.settleRunStatus(statusRetry)
            return
        }
        val session = streamSession
        // An attach usually starts from an ENDED session — the previous turn finished, which is
        // exactly when a server-admitted queued turn arrives — so "ended" cannot by itself mean
        // stale, as it does for the callers that capture a live session. What is stale: a newer
        // session started during the read (a local send won), or a session that was live at the
        // start ended during it (its Final or aborted frame landed; resuming would resurrect it).
        // Not isResumeStale: it reads the already-ended session as stale and would drop every
        // such attach.
        val endedAtStart = isSessionEnded
        scope.launch {
            suspendRunCatching {
                val status = chatRepository.runStatus(conversationId, steeringDelegate, queueDelegate)
                statusRetry.stop()
                val superseded = streamSession != session || (!endedAtStart && isSessionEnded)
                if (superseded || abortRequested) {
                    handle.settleRunStatus(statusRetry)
                    return@launch
                }
                if (status.active) {
                    // The server only starts a run once the previous turn has finished, so a live
                    // one is proof every boundary before it is done. That is the only evidence the
                    // queued-turn fence gets when a run ends without a `Final` — without it the
                    // admission stays armed and the drain refuses silently for the rest of the
                    // ViewModel's life.
                    status.createdAt?.let(queueDelegate::retireAdmissionsBefore)
                    handle.update {
                        content = content.attachedTo(status).copy(
                            screenState = ChatScreenState.ACTIVE,
                            runStatusSettled = true,
                        )
                        // The server recorded the run as temporary (v0.8.9-rc1): keep its turn out
                        // of Room and titling, as web's rebuilt submission does.
                        if (status.isTemporary) conversation = conversation.copy(isTemporaryChat = true)
                    }
                    attachToRun(conversationId)
                    pendingActionDelegate.applyStatus(status)
                    onAttached()
                } else {
                    handle.settleRunStatus(statusRetry)
                    onInactive()
                }
            }.onFailure { e ->
                Logger.d(e) { "No active stream to resume for $conversationId" }
                onFailed(e)
            }
        }
    }

    /**
     * Called when network connectivity transitions from offline to online.
     * If the last stream ended due to a network error, attempts to resume it
     * or falls back to reloading the conversation from the server.
     */
    private fun attemptNetworkRecovery() {
        if (!networkRecovery.isArmed) return
        val state = handle.state
        val conversationId = state.conversationId ?: return
        if (state.isStreaming) return

        networkRecovery.disarm()
        val session = streamSession
        val originAccount = activeAccountProvider.currentAccountId()
        Logger.d { "Network recovered, attempting to resume conversation $conversationId" }

        scope.launch {
            suspendRunCatching {
                val status = chatRepository.runStatus(conversationId, steeringDelegate, queueDelegate)
                if (
                    streamSession != session ||
                    handle.state.isStreaming ||
                    abortRequested ||
                    activeAccountProvider.currentAccountId() != originAccount ||
                    handle.state.conversationId != conversationId
                ) {
                    return@launch
                }
                if (status.active) {
                    // See resumeActiveStreamIfNeeded: a live server run is the fence's only
                    // evidence that the boundaries before it are closed, and a network drop is
                    // precisely how a run ends without the `Final` that would have retired it.
                    status.createdAt?.let(queueDelegate::retireAdmissionsBefore)
                    handle.update {
                        content = content.copy(isStreaming = true, retryInfo = null)
                        error = null
                    }
                    attachToRun(conversationId)
                    pendingActionDelegate.applyStatus(status)
                } else {
                    // Stream expired while offline — reload conversation from server
                    handle.update {
                        error = null
                        content = content.copy(retryInfo = null)
                    }
                    host.reloadAfter(status.expiredEnd(), conversationId, streamOriginAccountId)
                    // The network error held the queue; a run the server reports completed releases it.
                    queueDelegate.releaseIfCompleted(status, pendingActionDelegate.generationEpoch)
                }
            }.onFailure { e ->
                Logger.w(e) { "Network recovery: could not check stream status" }
                if (
                    streamSession == session &&
                    !handle.state.isStreaming &&
                    !abortRequested &&
                    activeAccountProvider.currentAccountId() == originAccount &&
                    handle.state.conversationId == conversationId
                ) {
                    networkRecovery.arm()
                }
            }
        }
    }
}

/**
 * How long after an acked abort to wait for the aborted `final` frame before stopping locally.
 * Generous vs the observed sub-second emit→deliver latency, tight vs the 120s SSE stall timeout
 * that is otherwise the only recovery.
 */
private const val ABORT_FINAL_TIMEOUT_MS = 15_000L

/** Status checks spent attaching to a run the server started, and the gap between them. */
private const val ATTACH_ATTEMPTS = 3
private const val ATTACH_RETRY_DELAY_MS = 2_000L
private val CLIENT_ERRORS = 400..499

/**
 * Why a stream session ended. Every *event-driven* termination — a Final or Error frame, a
 * failed abort, the watchdog, a resume that found the job gone — funnels through [endStream]
 * with one of these; the reason decides teardown (job cancel, state write, queue policy,
 * reload) in ONE place instead of each exit path hand-copying its own subset.
 *
 * A flow that completes with neither Final nor Error is ended here too: [launchStream] as
 * [Reconcile], [resumeStream] as [ResumeExpired]. `SseClient` completes a flow that way only
 * when its resume got a 404 — the job is gone, so the reply, if any, is on the server — or when
 * the account switched mid-stream, which ends nothing here: a reload then would read the
 * conversation with the NEW account's credentials. A body that merely closes is not that:
 * upstream sends no heartbeat, so an idle timeout closes a live run, and `SseClient` resumes it
 * on its own retry ladder rather than ending the flow. Do not read "the flow completed" as "the
 * run is over" anywhere else.
 *
 * When that ladder runs out it reports `RETRY_EXHAUSTED`, which is not an end either: the run's
 * state is unknown, so [adjudicateRetryCeiling] asks `/chat/status` — resume if active, the
 * same end as a 404 if not, a network error only if the server is unreachable too.
 */
private sealed interface StreamEndReason {
    /**
     * [handleFinal] already did the rich work (atomic finalize, comparison routing, state
     * writes). This reason is terminal bookkeeping plus queue policy only.
     */
    data class Finalized(val aborted: Boolean) : StreamEndReason

    /**
     * Flow-level exception or in-band [StreamEvent.Error] — the two legacy paths, unified.
     *
     * [refusedByServer] marks a send the server's middleware refused before the run started
     * (`ChatRefusal`). Unlike any other failure before `created`, the server persists that
     * turn — the user message and an error reply — whenever it names an existing conversation.
     */
    data class StreamError(
        val message: String,
        val isNetwork: Boolean,
        val refusedByServer: Boolean = false,
        /** Drawn at the end of an existing chat's thread, where a saved error reply would be. */
        val showInThread: Boolean = false,
    ) : StreamEndReason

    /**
     * The abort POST failed (offline, 404, legacy backend) or the aborted final never arrived
     * (watchdog). No frame is coming: stop locally, un-send a turn that never reached `created`,
     * otherwise keep the partial on screen, and do NOT reload — the server may not have persisted
     * yet (it saves only after emitting the frame), and the optimistic user message was never
     * written to Room, so a refetch here can lose both. The next natural open reconciles.
     */
    data object AbortFallback : StreamEndReason

    /**
     * The server-side job was gone when this client came back to it. [outcome] and [outcomeEpoch]
     * are the inactive status's `terminalOutcome` (0.9.0-rc1): how, and which, run ended there.
     * Null when no status was read or the server reports none.
     */
    data class ResumeExpired(
        val outcome: String? = null,
        val outcomeEpoch: Long? = null,
        val outcomeUserMessageId: String? = null,
        val outcomeResponseMessageId: String? = null,
    ) : StreamEndReason {
        /** The server names an ending that saved no finished reply to read back. */
        val stoppedOrFailed: Boolean
            get() = outcome == TerminalOutcome.STATUS_ABORTED || outcome == TerminalOutcome.STATUS_ERROR

        /** The run that ended at [endedEpoch] completed: a stopped or failed run, or another run's outcome, is not. */
        fun completed(endedEpoch: Long?): Boolean =
            outcome == TerminalOutcome.STATUS_COMPLETE && endedEpoch != null && outcomeEpoch == endedEpoch

        /** The outcome is [TerminalOutcome.STATUS_ERROR] for the turn of [userMessageIds] or the reply [responseId]. */
        fun failed(userMessageIds: Set<String>, responseId: String?): Boolean =
            outcome == TerminalOutcome.STATUS_ERROR &&
                (outcomeUserMessageId in userMessageIds || (responseId != null && outcomeResponseMessageId == responseId))
    }

    /**
     * The foreground resume's `checkStreamStatus` threw. Unlike [ResumeExpired], a transient
     * failure is NOT proof the stream ended, so preserve the partial and do NOT reload (a
     * refetch could race the server's still-in-flight persistence and drop it) — same teardown
     * as [AbortFallback], including the un-send of a turn that never reached `created`.
     */
    data object ResumeFailed : StreamEndReason

    /**
     * The server reconciled this generation away — it was replaced, or it terminalized
     * between the status snapshot and our attach — and told us so through a frame it
     * rewrites to `event: error` for protocol-v1 clients.
     *
     * The distinction from [StreamError] is entirely about what the user is told. The
     * assistant's reply is **already durable server-side**; the only thing missing is the
     * final frame that would have carried it. So this reloads, exactly as an error does, but
     * paints no error banner — there is nothing wrong for the user to act on, and the
     * server's own wording ("reconnect to load the saved response") describes work this
     * client is about to do rather than a failure.
     *
     * The queue is still held rather than drained. `reconcileReason` is a v2-only field, so a
     * v1 client cannot tell "your turn finished, here it is" from "your turn was replaced by
     * a newer one" — and auto-firing the next queued message into the second case sends it
     * against a parent that is not what the user saw.
     *
     * Also how [launchStream] ends a send whose flow completed with neither Final nor Error
     * (a clean EOF, or a reconnect's resume 404 after a network drop): the same situation
     * without the frame saying so — the job is gone and the reply is on the server.
     */
    data object Reconcile : StreamEndReason
}

/**
 * Streaming a run this screen attached to, without the saved copy of its reply (see
 * [MessagesState.attachedRun]). The path is rebuilt only when that changes it: otherwise the one on
 * screen stands, which may be truncated at a turn this screen sent.
 *
 * A request this screen holds no copy of (a queued turn the server ran itself) is seeded as
 * [MessagesState.pendingResumeUserMessage] until the server's row lands: nothing reloads the
 * conversation while its reply streams.
 */
internal fun MessagesState.attachedTo(status: ChatStatusResponse): MessagesState {
    val run = AttachedRun(
        requestId = status.resumeState?.userMessage?.messageId?.takeIf { it.isNotBlank() },
        responseId = status.resumeState?.responseMessageId?.takeIf { it.isNotBlank() },
        approvalMode = status.codeApprovalMode,
    )
    val unseenRequest = status.resumeState?.userMessage?.toMessage()?.takeIf { request ->
        messages.none { it.messageId == request.messageId || request.isServerCopyOf(it) }
    }
    val tree = unseenRequest?.let { messages + it } ?: messages
    return copy(
        isStreaming = true,
        attachedRun = run,
        messages = tree,
        pendingResumeUserMessage = unseenRequest ?: pendingResumeUserMessage,
        displayMessages = if (run.changesPath(tree, activeBranches)) {
            run.displayPath(tree, activeBranches)
        } else {
            displayMessages
        },
    )
}

private fun StreamEndReason.StreamError.threadError(conversationId: String?): String? =
    StreamErrorType.markerOrText(message).takeIf { showInThread && conversationId != null }

/** The error for the shared notice, unless a key error or [threadError] already shows it. */
private fun StreamEndReason.StreamError.sharedNotice(keyErrorShown: Boolean, threadError: String?): String? =
    StreamErrorType.markerOrText(message).takeUnless { keyErrorShown || threadError != null }

private fun StreamingHost.unsendUnlessSaved(optimisticId: String?, probablySaved: Boolean, files: List<AttachedFile>) {
    optimisticId?.takeUnless { probablySaved }?.let { unsendTurn(it, files) }
}

private fun StatusResumeUserMessage.toMessage(): Message? {
    val id = messageId?.takeIf { it.isNotBlank() } ?: return null
    return Message(
        messageId = id,
        conversationId = conversationId ?: return null,
        parentMessageId = parentMessageId,
        text = text ?: return null,
        isCreatedByUser = true,
        sender = "User",
        privacyRevision = privacyRevision,
    )
}

/**
 * Only a run the server reports completed drains, as its Final would have; a stopped, failed or
 * unreported end holds, so nothing auto-fires behind a turn that didn't finish.
 */
private fun MessageQueueDelegate.settleAfterExpiry(reason: StreamEndReason.ResumeExpired, endedEpoch: Long?) {
    if (reason.completed(endedEpoch)) drainNext(endedGenerationCreatedAt = endedEpoch) else pause()
}

/** Lifts a lost stream's hold when [status] reports the run at [epoch] completed. */
private fun MessageQueueDelegate.releaseIfCompleted(status: ChatStatusResponse, epoch: Long?) {
    if (epoch != null && status.expiredEnd().completed(epoch)) resumeAfterCompletedRun(epoch)
}

/** The end of a run whose job this status found gone, with how it ended there. */
private fun ChatStatusResponse.expiredEnd() = StreamEndReason.ResumeExpired(
    outcome = terminalOutcome?.status,
    outcomeEpoch = terminalOutcome?.createdAt,
    outcomeUserMessageId = terminalOutcome?.userMessageId,
    outcomeResponseMessageId = terminalOutcome?.responseMessageId,
)

/**
 * Clears the live reply of a run found gone. One the server reports failed for the followed turn (its
 * user message, by the optimistic or server id, or the attached run's ids) shows the reply error as a
 * live failure does; a stopped one reads stopped from its saved `unfinished` reply, which the reload fetches.
 */
private fun StreamingHandle.clearExpiredRun(
    reason: StreamEndReason.ResumeExpired,
    optimisticUserMessageId: String?,
    serverUserMessageIds: Map<String, String?>,
) {
    val run = state.content.attachedRun
    val serverId = serverUserMessageIds[optimisticUserMessageId]
    val userMessageIds = setOfNotNull(optimisticUserMessageId, serverId, run?.requestId)
    val failed = reason.failed(userMessageIds, run?.responseId)
    update {
        content = content.copy(isStreaming = false, streamingContent = "", streamingThinking = "", streamingSegments = emptyList())
        if (failed) error = StreamErrorType.UNRECOGNIZED_MARKER
    }
}

/**
 * An open reads the messages beside the status check, so a run that ended between the two leaves the
 * partial that read brought on screen. Not while that read is out: a reload would cancel it.
 */
private fun StreamingHost.reloadMissedReply(state: ChatUiState, conversationId: String) {
    val tail = state.displayMessages.lastOrNull()?.message ?: return
    val cutShort = tail.unfinished || tail.isCreatedByUser
    if (cutShort && !state.isRefreshingMessages) reloadConversation(conversationId)
}

private fun StreamingHandle.settleRunStatus(statusRetry: RunStatusRetry) {
    statusRetry.stop()
    if (state.runStatusSettled) return
    update { content = content.copy(runStatusSettled = true) }
}

/**
 * Paints a human-review pause reported by `/chat/status` (v0.8.8: `active` is true while a
 * run is paused, so every resume path above can land on one).
 *
 * Without this the reconnect renders a live streaming cursor for however long it takes the
 * resumed stream's sync frame to arrive — on a run that is not producing anything and never
 * will until the user decides. The sync frame carries the same record and is authoritative;
 * this only closes the gap, so it must run AFTER [resumeStream] (whose session reset clears
 * the pause) and is harmlessly idempotent when the frame then repeats it.
 */
private fun PendingActionDelegate.applyStatus(status: ChatStatusResponse) {
    // Before the pause check on purpose: a pause can arrive later on the resumed stream's
    // sync frame, and the status read is this path's only source of the epoch.
    onGenerationEpoch(status.createdAt)
    val pendingAction = status.pendingAction ?: return
    if (pendingAction.actionId.isNullOrBlank()) return
    onPendingAction(pendingAction)
}

/**
 * `/chat/status` for [conversationId]. A finished run's outcome (0.9.0-rc1) proves a run started at
 * its epoch, so the admissions it overtook retire as a live run's epoch retires them.
 */
private suspend fun ChatRepository.runStatus(
    conversationId: String,
    steering: SteeringDelegate,
    queue: MessageQueueDelegate,
): ChatStatusResponse = checkStreamStatus(conversationId, steering::reclaimParked).also { status ->
    if (!status.active) status.terminalOutcome?.createdAt?.let(queue::retireAdmissionsBefore)
}

/**
 * A turn the server hasn't answered may not run under its conversation yet: when [unanswered] and
 * this abort missed, stops the generation `/chat/status` names there (upstream's `stopUnanswered`).
 */
private suspend fun Result<ChatAbortResponse>.orUnansweredAbort(
    unanswered: Boolean,
    repository: ChatRepository,
    state: ChatUiState,
    steering: SteeringDelegate,
    queue: MessageQueueDelegate,
): Result<ChatAbortResponse> {
    val conversationId = state.conversationId
    if (this !is Result.Error || isRunReplaced() || !unanswered || conversationId == null) return this
    val status = suspendRunCatching { repository.runStatus(conversationId, steering, queue) }.getOrNull()
    if (status?.active != true) return this
    return repository.abortChat(
        streamId = conversationId,
        isTemporary = state.isTemporaryChat,
        generationCreatedAt = status.createdAt,
        claimSteers = steering::reclaimAborted,
    )
}

/**
 * For an ending that reloads nothing: a resumed reply's saved partial, hidden while it streamed,
 * comes back now that the bubble is gone.
 */
private fun MessagesState.withResumedReplyShown(): MessagesState =
    if (resumedReplyId == null) this else copy(displayMessages = buildActiveMessagePath(messages, activeBranches))

private val MessagesState.compactionPending: Boolean get() = isCompacting || compactionQueued

/**
 * The attached run re-placed by its `created` frame's turn: the reply hangs from the frame's message
 * (a compaction's leaf, a regeneration's saved turn), and the saved reply a continued or edited turn
 * reruns stays off the path while it streams.
 */
internal fun MessagesState.placedBy(created: StreamEvent.Created): MessagesState {
    val turn = created.turn ?: return this
    val run = AttachedRun(
        requestId = created.messageId.takeIf { it.isNotBlank() } ?: attachedRun?.requestId,
        responseId = turn.liveReplyId?.takeIf { it.isNotBlank() } ?: attachedRun?.responseId,
        approvalMode = attachedRun?.approvalMode,
    )
    if (run == attachedRun) return this
    return copy(
        attachedRun = run,
        displayMessages = if (run.changesPath(messages, activeBranches)) {
            run.displayPath(messages, activeBranches)
        } else {
            displayMessages
        },
    )
}

/** [messageId] marked redacted at [revision], in both the tree and the displayed path. */
private fun MessagesState.withCreatedTurn(messageId: String, created: StreamEvent.Created): MessagesState {
    fun Message.marked() = if (this.messageId == messageId) {
        copy(
            privacyRevision = created.privacyRevision ?: privacyRevision,
            manualSkills = created.manualSkills ?: manualSkills,
            alwaysAppliedSkills = created.alwaysAppliedSkills ?: alwaysAppliedSkills,
        )
    } else {
        this
    }
    return copy(
        messages = messages.map { it.marked() },
        displayMessages = displayMessages.map { node ->
            if (node.message.messageId == messageId) node.copy(message = node.message.marked()) else node
        },
    )
}

private fun Result.Error.isRunReplaced(): Boolean =
    ServerErrorCode.generationCodeOf((exception as? ApiException)?.body) == ServerErrorCode.RUN_REPLACED

/** The reload for a run that ended out of sight, retried unless the server says it was stopped or failed. */
private fun StreamingHost.reloadAfter(reason: StreamEndReason, conversationId: String?, originAccount: AccountId?) {
    if (conversationId == null) return
    if (reason is StreamEndReason.ResumeExpired && reason.stoppedOrFailed) {
        reloadConversation(conversationId)
    } else {
        reloadEndedRun(conversationId, originAccount)
    }
}
